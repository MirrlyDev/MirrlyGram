package org.telegram.messenger.mirrly.voip;

import android.content.Context;
import android.os.SystemClock;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyConfig;

import java.io.File;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.nekohasekai.libbox.BridgeOptions;
import io.nekohasekai.libbox.BridgeSession;
import io.nekohasekai.libbox.CommandServer;
import io.nekohasekai.libbox.CommandServerHandler;
import io.nekohasekai.libbox.ConnectionOwner;
import io.nekohasekai.libbox.InterfaceUpdateListener;
import io.nekohasekai.libbox.Libbox;
import io.nekohasekai.libbox.LocalDNSTransport;
import io.nekohasekai.libbox.NeighborUpdateListener;
import io.nekohasekai.libbox.NetworkInterfaceIterator;
import io.nekohasekai.libbox.Notification;
import io.nekohasekai.libbox.OverrideOptions;
import io.nekohasekai.libbox.PlatformInterface;
import io.nekohasekai.libbox.PlatformUser;
import io.nekohasekai.libbox.SetupOptions;
import io.nekohasekai.libbox.ShellSession;
import io.nekohasekai.libbox.StringIterator;
import io.nekohasekai.libbox.SystemProxyStatus;
import io.nekohasekai.libbox.TunOptions;
import io.nekohasekai.libbox.WIFIState;

public final class VoipProxyController {

    public static final int DEFAULT_VOIP_PORT = 10850;

    private static final int MICRO_BATCH_SOCKETS = 24;
    private static final int FAST_TCP_CONNECT_TIMEOUT_MS = 950;
    private static final int RELAXED_TCP_CONNECT_TIMEOUT_MS = 1450;
    private static final int MAX_SOCKET_SCANS = 120;
    private static final int PARALLEL_BATCH_SIZE = 20;
    private static final int MAX_PARALLEL_BATCHES = 4;

    private static final long VERIFIED_FRESH_TTL_MS = 10L * 60_000L;
    private static final SecureRandom STUN_RNG = new SecureRandom();

    private static final ExecutorService PROXY_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MirrlyVlessProxyThread");
        t.setDaemon(true);
        return t;
    });

    private static final AtomicInteger activeCallRefs = new AtomicInteger(0);

    private static CommandServer commandServer = null;
    private static volatile boolean isRunning = false;
    private static volatile boolean libboxSetupDone = false;
    private static volatile int activePort = DEFAULT_VOIP_PORT;
    private static volatile VoipVlessServer activeServer = null;
    private static volatile boolean activeVerified = false;
    private static volatile boolean activeUdpVerified = false;
    private static volatile long lastVerifiedAtRealtimeMs = 0L;

    private VoipProxyController() {
    }

    public static boolean isRunning() {
        return isRunning;
    }

    public static int getPort() {
        return activePort;
    }

    public static VoipVlessServer getActiveRunningServer() {
        return activeServer;
    }

    public static boolean isActiveVerified() {
        return isRunning && activeVerified;
    }

    public static boolean isActiveUdpVerified() {
        return isRunning && activeVerified && activeUdpVerified;
    }

    private static boolean isPortAvailable(int port) {
        try (ServerSocket ss = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
            ss.setReuseAddress(true);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static int findAvailablePort(int start) {
        for (int p = start; p < start + 50; p++) {
            if (isPortAvailable(p)) {
                return p;
            }
        }
        return start;
    }

    private static android.net.ConnectivityManager.NetworkCallback networkCallback = null;
    private static final android.os.Handler networkDebounceHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Runnable networkDebounceRunnable = () -> PROXY_EXECUTOR.execute(() -> {
        android.util.Log.d("VoipProxyController", "network debounce expired -> re-verifying cluster for new network");
        if (!ApplicationLoader.isNetworkOnline()) {
            android.util.Log.d("VoipProxyController", "network debounce: device offline, skipping verify");
            return;
        }
        if (isRunning && commandServer != null && activeCallRefs.get() == 0) {
            verifyAndFailoverInternal();
        }
    });

    private static synchronized void registerNetworkCallbackIfNeeded(Context context) {
        if (networkCallback != null || context == null) {
            return;
        }
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                networkCallback = new android.net.ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(android.net.Network network) {
                        android.util.Log.d("VoipProxyController", "network changed/available, scheduling debounced verify (1500ms)");
                        networkDebounceHandler.removeCallbacks(networkDebounceRunnable);
                        networkDebounceHandler.postDelayed(networkDebounceRunnable, 1500L);
                    }

                    @Override
                    public void onLost(android.net.Network network) {
                        android.util.Log.d("VoipProxyController", "network lost");
                        networkDebounceHandler.removeCallbacks(networkDebounceRunnable);
                    }
                };
                cm.registerDefaultNetworkCallback(networkCallback);
            }
        } catch (Throwable t) {
            FileLog.w("VoipProxyController: could not register NetworkCallback: " + t.getMessage());
        }
    }

    private static void ensureSetup(Context context) {
        if (context != null) {
            registerNetworkCallbackIfNeeded(context);
        }
        if (libboxSetupDone || context == null) {
            return;
        }
        try {
            File baseDir = context.getFilesDir();
            File cacheDir = context.getCacheDir();
            SetupOptions options = new SetupOptions();
            options.setBasePath(baseDir.getAbsolutePath());
            options.setWorkingPath(baseDir.getAbsolutePath());
            options.setTempPath(cacheDir.getAbsolutePath());
            options.setDebug(false);
            Libbox.setup(options);
            libboxSetupDone = true;
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static String buildConfigJson(int port, VoipVlessServer server) {
        return buildConfigJson(port, server, server != null ? server.preferredPacketEncoding : "xudp");
    }

    private static JSONObject buildOutboundObject(String tag, VoipVlessServer server, String packetEncoding) throws Exception {
        if (VoipVlessServer.PROTO_HYSTERIA2.equals(server.protocol)) {
            JSONObject hy2 = new JSONObject();
            hy2.put("type", "hysteria2");
            hy2.put("tag", tag);
            hy2.put("server", server.host);
            hy2.put("server_port", server.port);
            hy2.put("password", server.uuid);
            hy2.put("domain_resolver", "dns-direct");

            JSONObject tls = new JSONObject();
            tls.put("enabled", true);
            String sniVal = !TextUtils.isEmpty(server.sni) ? server.sni : server.host;
            tls.put("server_name", sniVal);
            if (server.allowInsecure || TextUtils.isEmpty(server.sni)) {
                tls.put("insecure", true);
            }
            hy2.put("tls", tls);

            if ("salamander".equalsIgnoreCase(server.obfsType) && !TextUtils.isEmpty(server.obfsPassword)) {
                JSONObject obfs = new JSONObject();
                obfs.put("type", "salamander");
                obfs.put("password", server.obfsPassword);
                hy2.put("obfs", obfs);
            }
            return hy2;
        }

        if (VoipVlessServer.PROTO_SHADOWSOCKS.equals(server.protocol)) {
            JSONObject ss = new JSONObject();
            ss.put("type", "shadowsocks");
            ss.put("tag", tag);
            ss.put("server", server.host);
            ss.put("server_port", server.port);
            ss.put("method", server.ssMethod);
            ss.put("password", server.uuid);
            ss.put("domain_resolver", "dns-direct");
            return ss;
        }

        JSONObject outboundVless = new JSONObject();
        outboundVless.put("type", "vless");
        outboundVless.put("tag", tag);
        outboundVless.put("server", server.host);
        outboundVless.put("server_port", server.port);
        outboundVless.put("uuid", server.uuid);
        String enc = !TextUtils.isEmpty(packetEncoding) ? packetEncoding : "xudp";
        if (!"none".equalsIgnoreCase(enc)) {
            outboundVless.put("packet_encoding", enc);
        }
        outboundVless.put("domain_resolver", "dns-direct");

        if ("tcp".equalsIgnoreCase(server.transport) && !TextUtils.isEmpty(server.flow)) {
            outboundVless.put("flow", server.flow);
        }

        boolean isReality = "reality".equalsIgnoreCase(server.security);
        boolean isTls = isReality || "tls".equalsIgnoreCase(server.security);
        if (isTls) {
            JSONObject tls = new JSONObject();
            tls.put("enabled", true);
            if (!TextUtils.isEmpty(server.sni)) {
                tls.put("server_name", server.sni);
            }
            if (!isReality && server.allowInsecure) {
                tls.put("insecure", true);
            }

            if (isReality) {
                JSONObject reality = new JSONObject();
                reality.put("enabled", true);
                if (!TextUtils.isEmpty(server.pbk)) {
                    reality.put("public_key", server.pbk);
                }
                if (!TextUtils.isEmpty(server.sid)) {
                    reality.put("short_id", server.sid);
                }
                tls.put("reality", reality);
            }

            JSONObject utls = new JSONObject();
            utls.put("enabled", true);
            utls.put("fingerprint", !TextUtils.isEmpty(server.fp) ? server.fp : "chrome");
            tls.put("utls", utls);

            outboundVless.put("tls", tls);
        }

        if (!TextUtils.isEmpty(server.transport) && !"tcp".equalsIgnoreCase(server.transport)) {
            String trType = server.transport;
            if ("http".equalsIgnoreCase(trType) || "xhttp".equalsIgnoreCase(trType) || "h2".equalsIgnoreCase(trType)) {
                trType = "httpupgrade";
            }
            JSONObject transport = new JSONObject();
            transport.put("type", trType);
            if ("ws".equalsIgnoreCase(trType)) {
                if (!TextUtils.isEmpty(server.path)) {
                    transport.put("path", server.path);
                }
                if (!TextUtils.isEmpty(server.hostHeader)) {
                    JSONObject headers = new JSONObject();
                    headers.put("Host", server.hostHeader);
                    transport.put("headers", headers);
                }
            } else if ("httpupgrade".equalsIgnoreCase(trType)) {
                if (!TextUtils.isEmpty(server.path)) {
                    transport.put("path", server.path);
                }
                if (!TextUtils.isEmpty(server.hostHeader)) {
                    transport.put("host", server.hostHeader);
                }
            } else if ("grpc".equalsIgnoreCase(trType)) {
                if (!TextUtils.isEmpty(server.serviceName)) {
                    transport.put("service_name", server.serviceName);
                }
            } else if (!TextUtils.isEmpty(server.path)) {
                transport.put("path", server.path);
            }
            outboundVless.put("transport", transport);
        }
        return outboundVless;
    }

    public static String buildConfigJson(int port, VoipVlessServer server, String packetEncoding) {
        try {
            JSONObject root = new JSONObject();

            JSONObject log = new JSONObject();
            log.put("level", "info");
            root.put("log", log);

            JSONObject dns = new JSONObject();
            JSONArray dnsServers = new JSONArray();
            JSONObject dnsDirect = new JSONObject();
            dnsDirect.put("tag", "dns-direct");
            dnsDirect.put("type", "udp");
            dnsDirect.put("server", "77.88.8.8");
            dnsServers.put(dnsDirect);

            JSONObject dnsFallback = new JSONObject();
            dnsFallback.put("tag", "dns-fallback");
            dnsFallback.put("type", "tcp");
            dnsFallback.put("server", "77.88.8.8");
            dnsFallback.put("server_port", 53);
            dnsServers.put(dnsFallback);
            dns.put("servers", dnsServers);
            root.put("dns", dns);

            JSONArray inbounds = new JSONArray();
            JSONObject inboundSocks = new JSONObject();
            inboundSocks.put("type", "socks");
            inboundSocks.put("tag", "socks-in");
            inboundSocks.put("listen", "127.0.0.1");
            inboundSocks.put("listen_port", port);
            inbounds.put(inboundSocks);
            root.put("inbounds", inbounds);

            JSONArray outbounds = new JSONArray();
            outbounds.put(buildOutboundObject("proxy-out", server, packetEncoding));

            JSONObject directOut = new JSONObject();
            directOut.put("type", "direct");
            directOut.put("tag", "direct");
            outbounds.put(directOut);
            root.put("outbounds", outbounds);

            JSONObject route = new JSONObject();
            JSONObject defaultResolver = new JSONObject();
            defaultResolver.put("server", "dns-direct");
            defaultResolver.put("strategy", "prefer_ipv4");
            route.put("default_domain_resolver", defaultResolver);

            JSONArray rules = new JSONArray();
            JSONObject dnsRule = new JSONObject();
            dnsRule.put("protocol", "dns");
            dnsRule.put("outbound", "direct");
            rules.put(dnsRule);
            route.put("rules", rules);
            route.put("final", "proxy-out");
            root.put("route", route);

            return root.toString();
        } catch (Throwable t) {
            FileLog.e(t);
            return "{}";
        }
    }

    private static String buildValidatedMultiProbeConfig(int mainPort, VoipVlessServer mainServer, List<VoipVlessServer> batch, int[] probePorts) {
        try {
            JSONObject root = new JSONObject();
            JSONObject log = new JSONObject();
            log.put("level", "info");
            root.put("log", log);

            JSONObject dns = new JSONObject();
            JSONArray dnsServers = new JSONArray();
            JSONObject dnsDirect = new JSONObject();
            dnsDirect.put("tag", "dns-direct");
            dnsDirect.put("type", "udp");
            dnsDirect.put("server", "77.88.8.8");
            dnsServers.put(dnsDirect);
            dns.put("servers", dnsServers);
            root.put("dns", dns);

            JSONArray inbounds = new JSONArray();
            JSONObject mainInbound = new JSONObject();
            mainInbound.put("type", "socks");
            mainInbound.put("tag", "socks-in");
            mainInbound.put("listen", "127.0.0.1");
            mainInbound.put("listen_port", mainPort);
            inbounds.put(mainInbound);

            JSONArray outbounds = new JSONArray();
            VoipVlessServer effectiveMain = mainServer != null ? mainServer : batch.get(0);
            outbounds.put(buildOutboundObject("proxy-main", effectiveMain, effectiveMain.preferredPacketEncoding));

            JSONArray rules = new JSONArray();
            for (int i = 0; i < batch.size(); i++) {
                String inTag = "probe-in-" + i;
                String outTag = "proxy-probe-" + i;

                JSONObject probeIn = new JSONObject();
                probeIn.put("type", "socks");
                probeIn.put("tag", inTag);
                probeIn.put("listen", "127.0.0.1");
                probeIn.put("listen_port", probePorts[i]);
                inbounds.put(probeIn);

                VoipVlessServer srv = batch.get(i);
                outbounds.put(buildOutboundObject(outTag, srv, srv.preferredPacketEncoding));

                JSONObject rule = new JSONObject();
                JSONArray ruleInbounds = new JSONArray();
                ruleInbounds.put(inTag);
                rule.put("inbound", ruleInbounds);
                rule.put("outbound", outTag);
                rules.put(rule);
            }

            JSONObject directOut = new JSONObject();
            directOut.put("type", "direct");
            directOut.put("tag", "direct");
            outbounds.put(directOut);

            root.put("inbounds", inbounds);
            root.put("outbounds", outbounds);

            JSONObject route = new JSONObject();
            JSONObject defaultResolver = new JSONObject();
            defaultResolver.put("server", "dns-direct");
            defaultResolver.put("strategy", "prefer_ipv4");
            route.put("default_domain_resolver", defaultResolver);
            route.put("rules", rules);
            route.put("final", "proxy-main");
            root.put("route", route);

            String json = root.toString();
            Libbox.checkConfig(json);
            return json;
        } catch (Throwable t) {
            FileLog.w("VoipProxyController: multi-probe config failed: " + t.getMessage());
            return null;
        }
    }

    private static String buildValidatedConfig(int port, VoipVlessServer server) {
        return buildValidatedConfig(port, server, server != null ? server.preferredPacketEncoding : "xudp");
    }

    private static String buildValidatedConfig(int port, VoipVlessServer server, String packetEncoding) {
        if (server == null || !server.isValid()) {
            return null;
        }
        String json = buildConfigJson(port, server, packetEncoding);
        try {
            Libbox.checkConfig(json);
            return json;
        } catch (Throwable t) {
            FileLog.w("VoipProxyController: checkConfig rejected " + server.getDisplayName() + ": " + t.getMessage());
            return null;
        }
    }

    private static final StringIterator EMPTY_STRING_ITERATOR = new StringIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        @Override
        public int len() {
            return 0;
        }

        @Override
        public String next() {
            return "";
        }
    };

    private static final NetworkInterfaceIterator EMPTY_NETWORK_INTERFACE_ITERATOR = new NetworkInterfaceIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        @Override
        public io.nekohasekai.libbox.NetworkInterface next() {
            return null;
        }
    };

    private static CommandServer createCommandServer() {
        CommandServerHandler handler = new CommandServerHandler() {
            @Override
            public int connectSSHAgent() throws Exception {
                throw new Exception("SSH agent not supported");
            }

            @Override
            public SystemProxyStatus getSystemProxyStatus() {
                SystemProxyStatus status = new SystemProxyStatus();
                status.setAvailable(false);
                status.setEnabled(false);
                return status;
            }

            @Override
            public void serviceReload() {}

            @Override
            public void serviceStop() {
                PROXY_EXECUTOR.execute(VoipProxyController::stopProxyInternal);
            }

            @Override
            public void setSystemProxyEnabled(boolean enabled) {}

            @Override
            public void triggerNativeCrash() {}

            @Override
            public void writeDebugMessage(String message) {
                android.util.Log.d("libbox", message);
            }
        };

        PlatformInterface platformInterface = new PlatformInterface() {
            @Override
            public void autoDetectInterfaceControl(int fd) {}

            @Override
            public void cancelNotification(String tag, int id) {}

            @Override
            public void checkPlatformShell() throws Exception {
                throw new Exception("Platform shell not supported");
            }

            @Override
            public void clearDNSCache() {}

            @Override
            public void closeDefaultInterfaceMonitor(InterfaceUpdateListener listener) {}

            @Override
            public void closeNeighborMonitor(NeighborUpdateListener listener) {}

            @Override
            public BridgeSession createBridge(BridgeOptions options) throws Exception {
                throw new Exception("Bridge not supported");
            }

            @Override
            public ConnectionOwner findConnectionOwner(int ipProtocol, String srcIp, int srcPort, String dstIp, int dstPort) {
                ConnectionOwner owner = new ConnectionOwner();
                owner.setUserId(android.os.Process.myUid());
                owner.setUserName("");
                owner.setProcessPath("");
                owner.setAndroidPackageNames(EMPTY_STRING_ITERATOR);
                return owner;
            }

            @Override
            public NetworkInterfaceIterator getInterfaces() {
                return EMPTY_NETWORK_INTERFACE_ITERATOR;
            }

            @Override
            public boolean includeAllNetworks() {
                return false;
            }

            @Override
            public LocalDNSTransport localDNSTransport() {
                return null;
            }

            @Override
            public String lookupSFTPServer() throws Exception {
                throw new Exception("SFTP not supported");
            }

            @Override
            public PlatformUser lookupUser(String name) throws Exception {
                throw new Exception("lookupUser not supported");
            }

            @Override
            public ShellSession openShellSession(PlatformUser user, String path, StringIterator args, String workingDir, int rows, int cols) throws Exception {
                throw new Exception("Shell session not supported");
            }

            @Override
            public int openTun(TunOptions options) throws Exception {
                throw new Exception("TUN not supported");
            }

            @Override
            public String readSystemSSHHostKey() throws Exception {
                throw new Exception("SSH host key not supported");
            }

            @Override
            public WIFIState readWIFIState() {
                return new WIFIState("", "");
            }

            @Override
            public void registerMyInterface(String name) {}

            @Override
            public void sendNotification(Notification notification) {}

            @Override
            public void startDefaultInterfaceMonitor(InterfaceUpdateListener listener) {}

            @Override
            public void startNeighborMonitor(NeighborUpdateListener listener) {}

            @Override
            public String tailscaleHostname() {
                return "";
            }

            @Override
            public boolean underNetworkExtension() {
                return false;
            }

            @Override
            public boolean usePlatformAutoDetectInterfaceControl() {
                return false;
            }

            @Override
            public boolean usePlatformBridge() {
                return false;
            }

            @Override
            public boolean usePlatformShell() {
                return false;
            }
        };

        return new CommandServer(handler, platformInterface);
    }

    private static boolean startSingleServerInternal(int targetPort, VoipVlessServer server) {
        if (server == null || !server.isValid()) {
            return false;
        }
        String configJson = buildValidatedConfig(targetPort, server);
        if (configJson == null) {
            VoipSubscriptionManager.markServerFailed(server.id);
            return false;
        }
        try {
            if (commandServer == null) {
                commandServer = createCommandServer();
                commandServer.start();
            }
            commandServer.startOrReloadService(configJson, new OverrideOptions());
            activePort = targetPort;
            activeServer = server;
            activeVerified = false;
            activeUdpVerified = false;
            isRunning = true;
            FileLog.d("VoipProxyController: bound call relay 127.0.0.1:" + activePort + " -> "
                    + server.getDisplayName() + " (" + server.protocol + ")");
            return true;
        } catch (Throwable t) {
            FileLog.e("VoipProxyController: startOrReloadService failed for " + server.getDisplayName(), t);
            VoipSubscriptionManager.markServerFailed(server.id);
            stopProxyInternal();
            return false;
        }
    }

    private static boolean startInternal(Context context) {
        if (context == null) {
            context = ApplicationLoader.applicationContext;
        }
        if (context == null) {
            return false;
        }
        if (isRunning && commandServer != null && activeVerified) {
            return true;
        }

        ensureSetup(context);
        // Loads cached pool or bundled APK seed in <10ms with ZERO network blocking!
        VoipSubscriptionManager.load();

        int targetPort = (commandServer != null && activePort > 0)
                ? activePort
                : findAvailablePort(DEFAULT_VOIP_PORT);

        int filterMode = MirrlyConfig.getVoipNodeFilterMode();
        String selectedId = VoipSubscriptionManager.getSelectedServerId();
        String stickyId = VoipSubscriptionManager.getStickyAutoServerId();

        // 1. Pinned or previously verified sticky fast-path:
        VoipVlessServer fastCandidate = null;
        if (!TextUtils.isEmpty(selectedId)) {
            fastCandidate = VoipSubscriptionManager.getServerById(selectedId);
        } else if (!TextUtils.isEmpty(stickyId)) {
            fastCandidate = VoipSubscriptionManager.getServerById(stickyId);
        }

        if (fastCandidate != null && fastCandidate.isValid() && !fastCandidate.isFailed()
                && fastCandidate.matchesFilter(filterMode)) {
            if (startSingleServerInternal(targetPort, fastCandidate)) {
                long fastTcpRtt = verifySocks5ConnectFast(targetPort, 550);
                if (fastTcpRtt > 0) {
                    fastCandidate.e2eFailed = false;
                    fastCandidate.pingMs = fastTcpRtt;
                    fastCandidate.availableCheckTime = SystemClock.elapsedRealtime();
                    activeVerified = true;
                    activeUdpVerified = (fastCandidate.udpState == 1);
                    lastVerifiedAtRealtimeMs = SystemClock.elapsedRealtime();
                    android.util.Log.d("VoipProxyController", "fastCandidate verified & locked -> "
                            + fastCandidate.getDisplayName() + " (" + fastTcpRtt + " ms)");
                    notifyProxyStateChanged();
                    scheduleGentleIdleHealthCheck();
                    return true;
                } else {
                    VoipSubscriptionManager.markServerFailed(fastCandidate.id);
                }
            }
        }

        // 2. Tournament: race the bundled/cached pool from THIS user's network to lock the fastest working cluster!
        activePort = targetPort;
        return selectAndLockBestClusterInternal(null);
    }

    private static void scheduleGentleIdleHealthCheck() {
        AndroidUtilities.runOnUIThread(() -> PROXY_EXECUTOR.execute(() -> {
            if (!isRunning || commandServer == null || activeCallRefs.get() > 0) {
                return;
            }
            VoipVlessServer current = activeServer;
            if (current == null) {
                return;
            }
            UdpProbeResult r1 = verifySocks5UdpWarmupAndBurst(activePort, 2600);
            if (r1.handshakeAlive) {
                if (r1.medianRttMs > 0) {
                    current.pingMs = r1.medianRttMs;
                    current.availableCheckTime = SystemClock.elapsedRealtime();
                    VoipSubscriptionManager.saveCache();
                }
                lastVerifiedAtRealtimeMs = SystemClock.elapsedRealtime();
                notifyProxyStateChanged();
                return;
            }
            if (activeCallRefs.get() > 0) {
                return;
            }
            UdpProbeResult r2 = verifySocks5UdpWarmupAndBurst(activePort, 2800);
            if (r2.handshakeAlive) {
                if (r2.medianRttMs > 0) {
                    current.pingMs = r2.medianRttMs;
                    current.availableCheckTime = SystemClock.elapsedRealtime();
                    VoipSubscriptionManager.saveCache();
                }
                lastVerifiedAtRealtimeMs = SystemClock.elapsedRealtime();
                notifyProxyStateChanged();
                return;
            }
            if (activeCallRefs.get() > 0) {
                return;
            }
            long fallbackTcp = verifySocks5ConnectFast(activePort, 1200);
            if (fallbackTcp > 0) {
                current.e2eFailed = false;
                current.pingMs = fallbackTcp;
                current.availableCheckTime = SystemClock.elapsedRealtime();
                VoipSubscriptionManager.saveCache();
                lastVerifiedAtRealtimeMs = SystemClock.elapsedRealtime();
                notifyProxyStateChanged();
                return;
            }
            String manualSelectedId = VoipSubscriptionManager.getSelectedServerId();
            boolean isManualPin = !TextUtils.isEmpty(manualSelectedId) && manualSelectedId.equals(current.id);
            if (isManualPin && !MirrlyConfig.isVoipAutoFailoverEnabled()) {
                return;
            }
            if (!ApplicationLoader.isNetworkOnline()) {
                android.util.Log.d("VoipProxyController", "Device network offline in idle check -> keeping cluster: " + current.getDisplayName());
                return;
            }
            android.util.Log.w("VoipProxyController", "idle check confirmed sticky cluster unreachable to Telegram: " + current.getDisplayName());
            VoipSubscriptionManager.markServerFailed(current.id);
            activeVerified = false;
            activeUdpVerified = false;
            selectAndLockBestClusterInternal(null);
        }), 12_000L);
    }

    private static void stopProxyInternal() {
        if (commandServer != null) {
            try {
                commandServer.closeService();
            } catch (Throwable t) {
                FileLog.e(t);
            }
            try {
                commandServer.close();
            } catch (Throwable t) {
                FileLog.e(t);
            }
            commandServer = null;
        }
        isRunning = false;
        activeVerified = false;
        activeUdpVerified = false;
        lastVerifiedAtRealtimeMs = 0L;
        activeServer = null;
    }

    private static int[] findDistinctAvailablePorts(int start, int count, int excludePort) {
        int[] ports = new int[count];
        int found = 0;
        int p = start;
        while (found < count && p < start + 400) {
            if (p != excludePort && isPortAvailable(p)) {
                ports[found++] = p;
            }
            p++;
        }
        while (found < count) {
            ports[found] = start + 400 + found;
            found++;
        }
        return ports;
    }

    private static boolean isAnycastOrCdnTransport(VoipVlessServer s) {
        if (s == null) {
            return false;
        }
        if (!"tcp".equalsIgnoreCase(s.transport)) {
            return true;
        }
        String h = s.host != null ? s.host : "";
        return h.startsWith("104.1") || h.startsWith("104.2") || h.startsWith("104.31.")
                || h.startsWith("172.64.") || h.startsWith("172.65.") || h.startsWith("172.66.") || h.startsWith("172.67.")
                || h.startsWith("188.114.") || h.startsWith("162.159.") || h.startsWith("198.41.");
    }

    private static final class TcpCandidate implements Comparable<TcpCandidate> {
        final VoipVlessServer server;
        final long tcpRttMs;
        final long sortRankMs;

        TcpCandidate(VoipVlessServer server, long tcpRttMs) {
            this.server = server;
            this.tcpRttMs = tcpRttMs;
            boolean isMobile = !ApplicationLoader.isConnectedOrConnectingToWiFi();
            long rank = tcpRttMs;
            if (isMobile) {
                if (server.isWhiteList) {
                    rank -= 45L;
                }
                if (server.isRussianNode) {
                    rank -= 25L;
                }
                if (VoipVlessServer.PROTO_HYSTERIA2.equals(server.protocol)) {
                    rank += 60L;
                }
                if ("xtls-rprx-vision".equalsIgnoreCase(server.flow)) {
                    rank -= 35L;
                }
            } else {
                if (server.isRussianNode) {
                    rank -= 20L;
                }
            }
            if (isAnycastOrCdnTransport(server)) {
                rank += 40L;
            }
            this.sortRankMs = Math.max(1L, rank);
        }

        @Override
        public int compareTo(TcpCandidate other) {
            return Long.compare(this.sortRankMs, other.sortRankMs);
        }
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return Math.abs(a);
    }

    private static void appendStrided(List<VoipVlessServer> dst, List<VoipVlessServer> src) {
        int n = src.size();
        if (n <= 1) {
            dst.addAll(src);
            return;
        }
        boolean[] taken = new boolean[n];
        int step = Math.max(1, (int) Math.round(n * 0.61803398875));
        while (gcd(step, n) != 1) {
            step++;
        }
        int idx = (int) ((SystemClock.elapsedRealtime() / 1000L) % n);
        for (int k = 0; k < n; k++) {
            if (!taken[idx]) {
                taken[idx] = true;
                dst.add(src.get(idx));
            }
            idx = (idx + step) % n;
        }
    }

    /**
     * Region-agnostic Stage 1: Measures live RTT directly from the user's device across
     * Shadowsocks & VLESS endpoints (all regions: RU cascade bridges, Europe, CIS, Asia)
     * plus includes UDP-native Hysteria2 candidates for Stage 2 E2E racing.
     */
    private static List<VoipVlessServer> collectNearestCandidatesForUserNetwork() {
        List<VoipVlessServer> rawPool = VoipSubscriptionManager.getRawPool();
        if (rawPool.isEmpty()) {
            return Collections.emptyList();
        }

        List<VoipVlessServer> hy2Pool = new ArrayList<>();
        List<VoipVlessServer> tcpTestablePool = new ArrayList<>();
        HashSet<String> seenEndpoints = new HashSet<>();
        int filterMode = MirrlyConfig.getVoipNodeFilterMode();

        for (VoipVlessServer curated : VoipSubscriptionManager.getCuratedServers()) {
            if (curated != null && curated.isValid() && !curated.isFailed() && curated.matchesFilter(filterMode)
                    && seenEndpoints.add(curated.protocol + ":" + curated.host + ":" + curated.port)) {
                if (curated.isUdpNativeProtocol()) {
                    hy2Pool.add(curated);
                } else {
                    tcpTestablePool.add(curated);
                }
            }
        }

        List<VoipVlessServer> rawHy2 = new ArrayList<>();
        List<VoipVlessServer> rawSs = new ArrayList<>();
        List<VoipVlessServer> rawVless = new ArrayList<>();
        for (VoipVlessServer s : rawPool) {
            if (s == null || !s.isValid() || s.isFailed() || !s.matchesFilter(filterMode)
                    || !seenEndpoints.add(s.protocol + ":" + s.host + ":" + s.port)) {
                continue;
            }
            if (VoipVlessServer.PROTO_HYSTERIA2.equals(s.protocol)) {
                rawHy2.add(s);
            } else if (VoipVlessServer.PROTO_SHADOWSOCKS.equals(s.protocol)) {
                rawSs.add(s);
            } else {
                rawVless.add(s);
            }
        }

        if (hy2Pool.isEmpty() && tcpTestablePool.isEmpty() && rawHy2.isEmpty() && rawSs.isEmpty() && rawVless.isEmpty()) {
            VoipSubscriptionManager.resetAllE2eFailures();
            seenEndpoints.clear();
            for (VoipVlessServer s : VoipSubscriptionManager.getRawPool()) {
                if (s != null && s.isValid() && s.matchesFilter(filterMode) && seenEndpoints.add(s.protocol + ":" + s.host + ":" + s.port)) {
                    if (VoipVlessServer.PROTO_HYSTERIA2.equals(s.protocol)) {
                        rawHy2.add(s);
                    } else if (VoipVlessServer.PROTO_SHADOWSOCKS.equals(s.protocol)) {
                        rawSs.add(s);
                    } else {
                        rawVless.add(s);
                    }
                }
            }
        }

        appendStrided(hy2Pool, rawHy2);
        List<VoipVlessServer> ssStrided = new ArrayList<>();
        List<VoipVlessServer> vlStrided = new ArrayList<>();
        for (VoipVlessServer cs : tcpTestablePool) {
            if (VoipVlessServer.PROTO_SHADOWSOCKS.equals(cs.protocol)) {
                ssStrided.add(cs);
            } else {
                vlStrided.add(cs);
            }
        }
        appendStrided(ssStrided, rawSs);
        appendStrided(vlStrided, rawVless);

        // Scan VLESS and Shadowsocks separately so CDN/Anycast TCP-only SS endpoints never crowd out UDP-capable VLESS Reality!
        List<TcpCandidate> bestVlessTcp = scanMicroBatches(vlStrided, 72, FAST_TCP_CONNECT_TIMEOUT_MS, 28);
        if (bestVlessTcp.size() < 12 && !vlStrided.isEmpty()) {
            List<TcpCandidate> relaxedVl = scanMicroBatches(vlStrided, 48, RELAXED_TCP_CONNECT_TIMEOUT_MS, 16);
            HashSet<String> haveIds = new HashSet<>();
            for (TcpCandidate tc : bestVlessTcp) {
                haveIds.add(tc.server.id);
            }
            for (TcpCandidate tc : relaxedVl) {
                if (haveIds.add(tc.server.id)) {
                    bestVlessTcp.add(tc);
                }
            }
        }
        Collections.sort(bestVlessTcp);

        List<TcpCandidate> bestSsTcp = ssStrided.isEmpty()
                ? Collections.emptyList()
                : scanMicroBatches(ssStrided, 24, FAST_TCP_CONNECT_TIMEOUT_MS, 6);
        if (!bestSsTcp.isEmpty()) {
            Collections.sort(bestSsTcp);
        }

        int maxTotal = PARALLEL_BATCH_SIZE * MAX_PARALLEL_BATCHES;
        List<VoipVlessServer> out = new ArrayList<>(maxTotal);
        int vlIdx = 0;
        int ssIdx = 0;
        int hyIdx = 0;

        for (int b = 0; b < MAX_PARALLEL_BATCHES && out.size() < maxTotal; b++) {
            int batchTargetEnd = Math.min(maxTotal, (b + 1) * PARALLEL_BATCH_SIZE);
            // High-concurrency 20-outbound batch: 15 nearest VLESS Reality + 2 nearest SS + 3 Hysteria2 QUIC
            int vlQuota = 15;
            while (vlQuota > 0 && vlIdx < bestVlessTcp.size() && out.size() < batchTargetEnd) {
                out.add(bestVlessTcp.get(vlIdx++).server);
                vlQuota--;
            }
            int ssQuota = 2;
            while (ssQuota > 0 && ssIdx < bestSsTcp.size() && out.size() < batchTargetEnd) {
                out.add(bestSsTcp.get(ssIdx++).server);
                ssQuota--;
            }
            int hyQuota = 3;
            while (hyQuota > 0 && hyIdx < hy2Pool.size() && out.size() < batchTargetEnd) {
                out.add(hy2Pool.get(hyIdx++));
                hyQuota--;
            }
            // Fill any remaining slots in this batch with fastest remaining VLESS -> SS -> HY2
            while (out.size() < batchTargetEnd && vlIdx < bestVlessTcp.size()) {
                out.add(bestVlessTcp.get(vlIdx++).server);
            }
            while (out.size() < batchTargetEnd && ssIdx < bestSsTcp.size()) {
                out.add(bestSsTcp.get(ssIdx++).server);
            }
            while (out.size() < batchTargetEnd && hyIdx < hy2Pool.size()) {
                out.add(hy2Pool.get(hyIdx++));
            }
        }

        if (out.isEmpty()) {
            android.util.Log.w("VoipProxyController", "Micro-batches produced 0 candidates, falling back directly to filtered pool for mode " + filterMode);
            List<VoipVlessServer> filteredPool = VoipSubscriptionManager.getFilteredRawPool(filterMode);
            for (VoipVlessServer s : filteredPool) {
                if (s != null && s.isValid() && out.size() < maxTotal) {
                    out.add(s);
                }
            }
            if (out.isEmpty()) {
                for (VoipVlessServer s : rawPool) {
                    if (s != null && s.isValid() && out.size() < maxTotal) {
                        out.add(s);
                    }
                }
            }
        }

        return out;
    }

    private static List<TcpCandidate> scanMicroBatches(List<VoipVlessServer> pool, int maxScans, int timeoutMs, int targetCount) {
        List<TcpCandidate> fastFound = new ArrayList<>();
        int limit = Math.min(maxScans, pool.size());

        for (int offset = 0; offset < limit; offset += MICRO_BATCH_SOCKETS) {
            int end = Math.min(limit, offset + MICRO_BATCH_SOCKETS);
            int sliceLen = end - offset;
            final long[] rtts = new long[sliceLen];
            Arrays.fill(rtts, -1L);

            ExecutorService exec = Executors.newFixedThreadPool(sliceLen);
            for (int i = 0; i < sliceLen; i++) {
                final int slot = i;
                final VoipVlessServer srv = pool.get(offset + i);
                exec.submit(() -> {
                    long t0 = SystemClock.elapsedRealtime();
                    try (Socket s = new Socket()) {
                        s.setTcpNoDelay(true);
                        s.connect(new InetSocketAddress(srv.host, srv.port), timeoutMs);
                        rtts[slot] = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                    } catch (Throwable ignore) {
                        rtts[slot] = -1L;
                    }
                });
            }
            exec.shutdown();
            try {
                exec.awaitTermination(timeoutMs + 70L, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            } finally {
                exec.shutdownNow();
            }

            for (int i = 0; i < sliceLen; i++) {
                if (rtts[i] > 0 && rtts[i] <= timeoutMs) {
                    fastFound.add(new TcpCandidate(pool.get(offset + i), rtts[i]));
                }
            }

            if (fastFound.size() >= targetCount) {
                break;
            }
        }
        return fastFound;
    }

    private static final byte[] TLS_PROBE_CLIENT_HELLO = new byte[]{
            0x16, 0x03, 0x01, 0x00, 0x2a,
            0x01, 0x00, 0x00, 0x26,
            0x03, 0x03,
            0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07,
            0x08, 0x09, 0x0a, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f,
            0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17,
            0x18, 0x19, 0x1a, 0x1b, 0x1c, 0x1d, 0x1e, 0x1f,
            0x00,
            0x00, 0x02, 0x13, 0x01,
            0x01, 0x00
    };

    /**
     * True End-to-End SOCKS5 connection probe directly to Yandex and Cloudflare TLS endpoints.
     * Transmits a live TLS ClientHello through the VLESS tunnel and awaits real TLS response bytes (0x15 Alert / 0x16 Handshake).
     * This completely prevents false positives where local sing-box sends 0x05 0x00 before remote dialing.
     */
    private static long verifySocks5ConnectFast(int socksPort, int timeoutMs) {
        long t0 = SystemClock.elapsedRealtime();
        int budget = Math.max(1200, timeoutMs);
        // 1. Primary Yandex: 77.88.55.242:443 (Direct IPv4, ultra-low latency in Russia)
        if (probeSocks5ConnectIpv4(socksPort, (byte) 77, (byte) 88, (byte) 55, (byte) 242, 443, budget)) {
            long rtt = Math.max(10L, SystemClock.elapsedRealtime() - t0);
            android.util.Log.d("VoipProxyController", "verifySocks5ConnectFast E2E success: Yandex 77.88.55.242:443 in " + rtt + " ms");
            return rtt;
        }
        // 2. Secondary Cloudflare: 1.1.1.1:443 (Direct IPv4, global anycast)
        if (probeSocks5ConnectIpv4(socksPort, (byte) 1, (byte) 1, (byte) 1, (byte) 1, 443, budget)) {
            long rtt = Math.max(10L, SystemClock.elapsedRealtime() - t0);
            android.util.Log.d("VoipProxyController", "verifySocks5ConnectFast E2E success: CF 1.1.1.1:443 in " + rtt + " ms");
            return rtt;
        }
        return -1L;
    }

    private static boolean probeSocks5ConnectIpv4(int socksPort, byte a, byte b, byte c, byte d, int dstPort, int timeoutMs) {
        try (Socket raw = new Socket()) {
            raw.setTcpNoDelay(true);
            raw.connect(new InetSocketAddress("127.0.0.1", socksPort), 450);
            raw.setSoTimeout(timeoutMs);

            OutputStream rawOut = raw.getOutputStream();
            java.io.InputStream rawIn = raw.getInputStream();

            // SOCKS5 Greeting: VER=5, NMETHODS=1, METHOD=0
            rawOut.write(new byte[]{0x05, 0x01, 0x00});
            rawOut.flush();
            byte[] helloResp = new byte[2];
            if (readFully(rawIn, helloResp, 2) < 2 || helloResp[0] != 0x05 || helloResp[1] != 0x00) {
                return false;
            }

            // SOCKS5 CONNECT request: VER=5, CMD=1, RSV=0, ATYP=1 (IPv4)
            byte[] connReq = new byte[]{
                    0x05, 0x01, 0x00, 0x01,
                    a, b, c, d,
                    (byte) ((dstPort >> 8) & 0xff), (byte) (dstPort & 0xff)
            };
            rawOut.write(connReq);
            rawOut.flush();

            // SOCKS5 Response: VER=5, REP, RSV=0, ATYP
            byte[] resp = new byte[4];
            if (readFully(rawIn, resp, 4) < 4 || resp[0] != 0x05 || resp[1] != 0x00) {
                return false;
            }

            int bndLen = (resp[3] == 0x01) ? 6 : (resp[3] == 0x04 ? 18 : 0);
            if (resp[3] == 0x03) {
                int dlen = rawIn.read();
                if (dlen < 0) {
                    return false;
                }
                bndLen = dlen + 2;
            }
            if (bndLen > 0) {
                byte[] bndBuf = new byte[bndLen];
                if (readFully(rawIn, bndBuf, bndLen) < bndLen) {
                    return false;
                }
            }

            // TRUE E2E DATA VERIFICATION:
            // Send TLS ClientHello through the proxy tunnel to port 443!
            rawOut.write(TLS_PROBE_CLIENT_HELLO);
            rawOut.flush();

            // Await remote TLS response (0x15 Alert or 0x16 Handshake)
            // If the proxy tunnel is dead, sing-box immediately closes the socket and read() returns -1!
            int firstByte = rawIn.read();
            if (firstByte != 0x15 && firstByte != 0x16 && firstByte <= 0) {
                android.util.Log.w("VoipProxyController", "probeSocks5ConnectIpv4 firstByte=" + firstByte);
                return false;
            }
            return true;
        } catch (Throwable t) {
            android.util.Log.w("VoipProxyController", "probeSocks5ConnectIpv4 error: " + t.getMessage());
            return false;
        }
    }

    private static byte[] buildSocks5Ipv4StunPacket(byte a, byte b, byte c, byte d, int dstPort, byte[] outTxId) {
        byte[] pkt = new byte[10 + 20];
        pkt[0] = 0x00;
        pkt[1] = 0x00;
        pkt[2] = 0x00;
        pkt[3] = 0x01;
        pkt[4] = a;
        pkt[5] = b;
        pkt[6] = c;
        pkt[7] = d;
        pkt[8] = (byte) ((dstPort >> 8) & 0xff);
        pkt[9] = (byte) (dstPort & 0xff);

        pkt[10] = 0x00;
        pkt[11] = 0x01;
        pkt[12] = 0x00;
        pkt[13] = 0x00;
        pkt[14] = 0x21;
        pkt[15] = 0x12;
        pkt[16] = (byte) 0xA4;
        pkt[17] = 0x42;
        STUN_RNG.nextBytes(outTxId);
        System.arraycopy(outTxId, 0, pkt, 18, 12);
        return pkt;
    }

    private static int parseSocks5StunHeaderOffset(byte[] buf, int len) {
        if (len < 30 || buf[2] != 0x00) {
            return -1;
        }
        int hdrLen;
        int atyp = buf[3] & 0xff;
        if (atyp == 0x01) {
            hdrLen = 10;
        } else if (atyp == 0x04) {
            hdrLen = 22;
        } else if (atyp == 0x03) {
            if (len < 5) {
                return -1;
            }
            hdrLen = 7 + (buf[4] & 0xff);
        } else {
            return -1;
        }
        if (len < hdrLen + 20) {
            return -1;
        }
        boolean magicOk = buf[hdrLen] == 0x01
                && buf[hdrLen + 1] == 0x01
                && buf[hdrLen + 4] == 0x21
                && buf[hdrLen + 5] == 0x12
                && buf[hdrLen + 6] == (byte) 0xA4
                && buf[hdrLen + 7] == 0x42;
        return magicOk ? hdrLen : -1;
    }

    private static boolean txIdMatches(byte[] buf, int txOffset, byte[] expectedTxId) {
        for (int i = 0; i < 12; i++) {
            if (buf[txOffset + i] != expectedTxId[i]) {
                return false;
            }
        }
        return true;
    }

    private static final class UdpProbeResult {
        final boolean handshakeAlive;
        final int receivedCount;
        final long medianRttMs;
        final long maxRttMs;

        UdpProbeResult(boolean handshakeAlive, int receivedCount, long medianRttMs, long maxRttMs) {
            this.handshakeAlive = handshakeAlive;
            this.receivedCount = receivedCount;
            this.medianRttMs = medianRttMs;
            this.maxRttMs = maxRttMs;
        }

        boolean isCleanUdp() {
            return handshakeAlive && receivedCount >= 3 && medianRttMs > 0 && medianRttMs <= 650L;
        }

        boolean isStickyHealthy() {
            return handshakeAlive && receivedCount >= 2 && medianRttMs > 0 && medianRttMs <= 750L;
        }
    }

    /**
     * Two-phase multi-port SOCKS5 UDP ASSOCIATE probe:
     * Phase 1 warms the tunnel; Phase 2 sends 4 paced UDP packets across distinct ports
     * (19302, 3478, 19305) at 20ms Opus intervals to measure true warm VoIP UDP RTT and loss.
     */
    private static UdpProbeResult verifySocks5UdpWarmupAndBurst(int port, int coldBudgetMs) {
        try (Socket ctrl = new Socket()) {
            ctrl.setTcpNoDelay(true);
            ctrl.connect(new InetSocketAddress("127.0.0.1", port), 600);
            ctrl.setSoTimeout(1000);

            OutputStream out = ctrl.getOutputStream();
            java.io.InputStream in = ctrl.getInputStream();

            out.write(new byte[]{0x05, 0x01, 0x00});
            out.flush();
            byte[] helloResp = new byte[2];
            if (readFully(in, helloResp, 2) < 2 || helloResp[0] != 0x05 || helloResp[1] != 0x00) {
                return new UdpProbeResult(false, 0, 0L, 0L);
            }

            out.write(new byte[]{0x05, 0x03, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
            out.flush();

            byte[] hdr = new byte[4];
            if (readFully(in, hdr, 4) < 4 || hdr[0] != 0x05 || hdr[1] != 0x00) {
                return new UdpProbeResult(false, 0, 0L, 0L);
            }

            InetAddress relayIp = InetAddress.getByName("127.0.0.1");
            int relayPort;
            if (hdr[3] == 0x01) {
                byte[] addrPort = new byte[6];
                if (readFully(in, addrPort, 6) < 6) {
                    return new UdpProbeResult(false, 0, 0L, 0L);
                }
                if ((addrPort[0] | addrPort[1] | addrPort[2] | addrPort[3]) != 0) {
                    relayIp = InetAddress.getByAddress(new byte[]{addrPort[0], addrPort[1], addrPort[2], addrPort[3]});
                }
                relayPort = ((addrPort[4] & 0xff) << 8) | (addrPort[5] & 0xff);
            } else if (hdr[3] == 0x04) {
                byte[] addrPort = new byte[18];
                if (readFully(in, addrPort, 18) < 18) {
                    return new UdpProbeResult(false, 0, 0L, 0L);
                }
                relayPort = ((addrPort[16] & 0xff) << 8) | (addrPort[17] & 0xff);
            } else if (hdr[3] == 0x03) {
                int dlen = in.read();
                if (dlen < 0) {
                    return new UdpProbeResult(false, 0, 0L, 0L);
                }
                byte[] addrPort = new byte[dlen + 2];
                if (readFully(in, addrPort, dlen + 2) < dlen + 2) {
                    return new UdpProbeResult(false, 0, 0L, 0L);
                }
                relayPort = ((addrPort[dlen] & 0xff) << 8) | (addrPort[dlen + 1] & 0xff);
            } else {
                return new UdpProbeResult(false, 0, 0L, 0L);
            }
            if (relayPort <= 0) {
                return new UdpProbeResult(false, 0, 0L, 0L);
            }

            InetSocketAddress relayAddr = new InetSocketAddress(relayIp, relayPort);
            try (DatagramSocket udp = new DatagramSocket(new InetSocketAddress("127.0.0.1", 0))) {
                byte[] recvBuf = new byte[512];

                byte[] warmTxGoogle = new byte[12];
                byte[] warmTxCf = new byte[12];
                byte[] warmPktGoogle = buildSocks5Ipv4StunPacket((byte) 74, (byte) 125, (byte) 250, (byte) 129, 19302, warmTxGoogle);
                byte[] warmPktCf = buildSocks5Ipv4StunPacket((byte) 162, (byte) 159, (byte) 207, (byte) 0, 3478, warmTxCf);

                long warmStart = SystemClock.elapsedRealtime();
                long warmDeadline = warmStart + coldBudgetMs;
                // Race BOTH global STUN endpoints simultaneously at t=0 so VPS firewalls dropping 162.159.207.0 never add a 600ms penalty!
                udp.send(new DatagramPacket(warmPktGoogle, warmPktGoogle.length, relayAddr));
                udp.send(new DatagramPacket(warmPktCf, warmPktCf.length, relayAddr));
                boolean retriedWarm = false;
                boolean warmDone = false;
                boolean useCfForBurst = false;
                long warmFallbackRtt = 0L;

                while (!warmDone) {
                    long rem = warmDeadline - SystemClock.elapsedRealtime();
                    if (rem <= 0) {
                        break;
                    }
                    int waitSlice = !retriedWarm ? (int) Math.min(rem, 650L) : (int) rem;
                    udp.setSoTimeout(Math.max(20, waitSlice));
                    DatagramPacket resp = new DatagramPacket(recvBuf, recvBuf.length);
                    try {
                        udp.receive(resp);
                        int hdrOffset = parseSocks5StunHeaderOffset(resp.getData(), resp.getLength());
                        if (hdrOffset >= 0) {
                            boolean hitGoogle = txIdMatches(resp.getData(), hdrOffset + 8, warmTxGoogle);
                            boolean hitCf = !hitGoogle && txIdMatches(resp.getData(), hdrOffset + 8, warmTxCf);
                            if (hitGoogle || hitCf) {
                                warmDone = true;
                                useCfForBurst = hitCf;
                                warmFallbackRtt = Math.max(1L, SystemClock.elapsedRealtime() - warmStart);
                            }
                        }
                    } catch (java.net.SocketTimeoutException ste) {
                        if (!retriedWarm && SystemClock.elapsedRealtime() + 250L < warmDeadline) {
                            retriedWarm = true;
                            udp.send(new DatagramPacket(warmPktGoogle, warmPktGoogle.length, relayAddr));
                        } else {
                            break;
                        }
                    }
                }

                if (!warmDone) {
                    return new UdpProbeResult(false, 0, 0L, 0L);
                }

                final int burstCount = 4;
                byte[][] txIds = new byte[burstCount][12];
                long[] sentAt = new long[burstCount];
                boolean[] seen = new boolean[burstCount];
                long[] sampleRtts = new long[burstCount];
                int received = 0;

                for (int k = 0; k < burstCount; k++) {
                    byte[] pkt = useCfForBurst
                            ? buildSocks5Ipv4StunPacket((byte) 162, (byte) 159, (byte) 207, (byte) 0, 3478, txIds[k])
                            : buildSocks5Ipv4StunPacket((byte) 74, (byte) 125, (byte) 250, (byte) 129, 19302, txIds[k]);
                    sentAt[k] = SystemClock.elapsedRealtime();
                    udp.send(new DatagramPacket(pkt, pkt.length, relayAddr));

                    if (k < burstCount - 1) {
                        long paceDeadline = sentAt[k] + 20L;
                        while (true) {
                            long waitMs = paceDeadline - SystemClock.elapsedRealtime();
                            if (waitMs <= 0) {
                                break;
                            }
                            udp.setSoTimeout((int) waitMs);
                            DatagramPacket resp = new DatagramPacket(recvBuf, recvBuf.length);
                            try {
                                udp.receive(resp);
                                received += recordStunReply(resp, txIds, sentAt, seen, sampleRtts, received);
                            } catch (java.net.SocketTimeoutException ste) {
                                break;
                            }
                        }
                    }
                }

                long finalDeadline = sentAt[burstCount - 1] + 420L;
                while (received < burstCount) {
                    long rem = finalDeadline - SystemClock.elapsedRealtime();
                    if (rem <= 0) {
                        break;
                    }
                    udp.setSoTimeout((int) Math.min(rem, 200L));
                    DatagramPacket resp = new DatagramPacket(recvBuf, recvBuf.length);
                    try {
                        udp.receive(resp);
                        received += recordStunReply(resp, txIds, sentAt, seen, sampleRtts, received);
                    } catch (java.net.SocketTimeoutException ste) {
                        break;
                    }
                }

                if (received <= 0) {
                    return new UdpProbeResult(true, 1, warmFallbackRtt, warmFallbackRtt);
                }
                long[] valid = Arrays.copyOf(sampleRtts, received);
                Arrays.sort(valid);
                long median = valid[received / 2];
                long max = valid[received - 1];
                return new UdpProbeResult(true, received, median, max);
            }
        } catch (Throwable t) {
            return new UdpProbeResult(false, 0, 0L, 0L);
        }
    }

    private static int recordStunReply(DatagramPacket resp, byte[][] txIds, long[] sentAt, boolean[] seen, long[] sampleRtts, int currentCount) {
        int hdrOffset = parseSocks5StunHeaderOffset(resp.getData(), resp.getLength());
        if (hdrOffset < 0) {
            return 0;
        }
        long now = SystemClock.elapsedRealtime();
        for (int k = 0; k < txIds.length; k++) {
            if (!seen[k] && sentAt[k] > 0 && txIdMatches(resp.getData(), hdrOffset + 8, txIds[k])) {
                seen[k] = true;
                sampleRtts[currentCount] = Math.max(1L, now - sentAt[k]);
                return 1;
            }
        }
        return 0;
    }

    public static long measureActivePortUdpRttMs() {
        if (!isRunning || commandServer == null || activePort <= 0) {
            return -1L;
        }
        UdpProbeResult res = verifySocks5UdpWarmupAndBurst(activePort, 1000);
        return res.handshakeAlive && res.medianRttMs > 0 ? res.medianRttMs : -2L;
    }

    private static int readFully(java.io.InputStream in, byte[] buf, int len) throws java.io.IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) {
                return off;
            }
            off += n;
        }
        return off;
    }

    private static UdpProbeResult probeActiveServerUdpWithFallback(VoipVlessServer server) {
        UdpProbeResult udpRes = verifySocks5UdpWarmupAndBurst(activePort, 1650);
        if (udpRes.isStickyHealthy() || !VoipVlessServer.PROTO_VLESS.equals(server.protocol)) {
            return udpRes;
        }
        String currentEnc = !TextUtils.isEmpty(server.preferredPacketEncoding) ? server.preferredPacketEncoding : "xudp";
        String altEnc = "xudp".equals(currentEnc) ? "packetaddr" : "xudp";
        String altJson = buildValidatedConfig(activePort, server, altEnc);
        if (altJson != null) {
            try {
                commandServer.startOrReloadService(altJson, new OverrideOptions());
                UdpProbeResult altRes = verifySocks5UdpWarmupAndBurst(activePort, 1650);
                if (altRes.isStickyHealthy() || altRes.receivedCount > udpRes.receivedCount) {
                    server.preferredPacketEncoding = altEnc;
                    return altRes;
                }
                String origJson = buildValidatedConfig(activePort, server, currentEnc);
                if (origJson != null) {
                    commandServer.startOrReloadService(origJson, new OverrideOptions());
                }
            } catch (Throwable ignore) {
            }
        }
        return udpRes;
    }

    private static final class ScoredWinner implements Comparable<ScoredWinner> {
        final VoipVlessServer server;
        final long tgDcRttMs;
        final UdpProbeResult udp;
        final long compositeRttMs;
        final long score;

        ScoredWinner(VoipVlessServer server, long tgDcRttMs, UdpProbeResult udp) {
            this.server = server;
            this.tgDcRttMs = tgDcRttMs;
            this.udp = udp;
            this.compositeRttMs = Math.max(1L, (udp.medianRttMs * 2L + tgDcRttMs) / 3L);
            long lossPenalty = Math.max(0, 4 - udp.receivedCount) * 32L;
            long jitterPenalty = Math.max(0L, (udp.maxRttMs - udp.medianRttMs) / 3L);
            boolean isMobile = !ApplicationLoader.isConnectedOrConnectingToWiFi();
            long smartBonus = 0L;
            if (isMobile) {
                if (server.isWhiteList) {
                    smartBonus += 45L;
                }
                if (server.isRussianNode) {
                    smartBonus += 30L;
                }
                if ("xtls-rprx-vision".equalsIgnoreCase(server.flow)) {
                    smartBonus += 35L;
                }
            } else {
                if (server.isRussianNode) {
                    smartBonus += 20L;
                }
            }
            long udpNativeBonus = (server.isUdpNativeProtocol() || VoipVlessServer.PROTO_SHADOWSOCKS.equals(server.protocol)) ? 8L : 0L;
            this.score = compositeRttMs + lossPenalty + jitterPenalty - udpNativeBonus - smartBonus;
        }

        @Override
        public int compareTo(ScoredWinner other) {
            int cmp = Long.compare(this.score, other.score);
            if (cmp != 0) {
                return cmp;
            }
            return Long.compare(this.compositeRttMs, other.compositeRttMs);
        }
    }

    /**
     * Selects the fastest verified path from THIS user's network to Telegram DC2 + multi-port UDP,
     * locks it in sticky_auto_id_v3, populates up to 5 curated clusters, and binds 127.0.0.1:10850.
     */
    private static boolean selectAndLockBestClusterInternal(VoipVlessServer fallbackKeepAlive) {
        int filterMode = MirrlyConfig.getVoipNodeFilterMode();
        if (activeCallRefs.get() > 0 && isRunning && commandServer != null && activeVerified
                && activeServer != null && activeServer.matchesFilter(filterMode)) {
            return true;
        }
        int targetPort = activePort > 0 ? activePort : findAvailablePort(DEFAULT_VOIP_PORT);
        activePort = targetPort;

        List<VoipVlessServer> candidates = collectNearestCandidatesForUserNetwork();
        if (candidates.isEmpty()) {
            FileLog.e("VoipProxyController: no reachable relay candidates found");
            stopProxyInternal();
            notifyProxyStateChanged();
            return false;
        }

        List<VoipVlessServer> verifiedPool = new ArrayList<>();

        int testLimit = Math.min(candidates.size(), 30);
        for (int i = 0; i < testLimit; i++) {
            VoipVlessServer cand = candidates.get(i);
            if (cand == null || !cand.isValid()) {
                continue;
            }
            if (buildValidatedConfig(targetPort, cand) == null) {
                VoipSubscriptionManager.markServerFailed(cand.id);
                continue;
            }

            if (!startSingleServerInternal(targetPort, cand)) {
                VoipSubscriptionManager.markServerFailed(cand.id);
                continue;
            }

            long tcpRtt = verifySocks5ConnectFast(targetPort, 650);
            if (tcpRtt <= 0) {
                android.util.Log.w("VoipProxyController", "candidate failed SOCKS5 DC verify: " + cand.getDisplayName());
                VoipSubscriptionManager.markServerFailed(cand.id);
                continue;
            }

            // TCP succeeded! Quick non-blocking UDP check (max 300ms budget)
            UdpProbeResult uRes = verifySocks5UdpWarmupAndBurst(targetPort, 300);
            boolean udpOk = uRes != null && uRes.handshakeAlive;
            cand.e2eFailed = false;
            cand.pingMs = (udpOk && uRes.medianRttMs > 0) ? uRes.medianRttMs : tcpRtt;
            cand.udpState = udpOk ? 1 : -1;
            cand.availableCheckTime = SystemClock.elapsedRealtime();
            verifiedPool.add(cand);

            // FAST-LOCK: Lock the verified candidate immediately!
            activeVerified = true;
            activeUdpVerified = udpOk;
            lastVerifiedAtRealtimeMs = SystemClock.elapsedRealtime();

            // Populate curated clusters using winner + best remaining candidates
            VoipSubscriptionManager.updateCuratedAndSticky(cand, candidates);

            android.util.Log.d("VoipProxyController", "FAST-LOCKED verified cluster -> "
                    + cand.getDisplayName() + " [" + cand.protocol + "] (tcp=" + tcpRtt + " ms, udp=" + udpOk + ")");
            notifyProxyStateChanged();
            return true;
        }

        if (fallbackKeepAlive != null && fallbackKeepAlive.isValid() && startSingleServerInternal(targetPort, fallbackKeepAlive)) {
            activeVerified = true;
            activeUdpVerified = false;
            lastVerifiedAtRealtimeMs = SystemClock.elapsedRealtime();
            android.util.Log.w("VoipProxyController", "retained fallbackKeepAlive -> " + fallbackKeepAlive.getDisplayName());
            notifyProxyStateChanged();
            return true;
        }

        FileLog.e("VoipProxyController: tournament found 0 Telegram-reachable clusters");
        stopProxyInternal();
        notifyProxyStateChanged();
        return false;
    }

    private static boolean verifyAndFailoverInternal() {
        if (!isRunning || commandServer == null) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        if (activeVerified && activeUdpVerified && (activeCallRefs.get() > 0 || (now - lastVerifiedAtRealtimeMs) < VERIFIED_FRESH_TTL_MS)) {
            return true;
        }
        if (activeCallRefs.get() > 0 && activeVerified) {
            return true;
        }

        VoipVlessServer current = activeServer;
        String manualSelectedId = VoipSubscriptionManager.getSelectedServerId();
        boolean isManualPin = !TextUtils.isEmpty(manualSelectedId) && current != null && manualSelectedId.equals(current.id);
        boolean autoFailoverAllowed = MirrlyConfig.isVoipAutoFailoverEnabled();

        if (current != null) {
            // Check TCP first! Direct, non-disruptive verify to Telegram DC2/DC5/CF in < 650ms:
            long tcpRtt = verifySocks5ConnectFast(activePort, 650);
            if (tcpRtt > 0) {
                // Node is confirmed alive! Quick non-blocking UDP check (max 300ms, zero service reloads):
                UdpProbeResult udpRes = verifySocks5UdpWarmupAndBurst(activePort, 300);
                boolean udpOk = udpRes != null && udpRes.handshakeAlive;
                current.e2eFailed = false;
                current.pingMs = (udpOk && udpRes.medianRttMs > 0) ? udpRes.medianRttMs : tcpRtt;
                current.udpState = udpOk ? 1 : -1;
                current.availableCheckTime = SystemClock.elapsedRealtime();
                if (TextUtils.isEmpty(manualSelectedId)) {
                    VoipSubscriptionManager.setStickyAutoServerId(current.id);
                }
                activeVerified = true;
                activeUdpVerified = udpOk;
                lastVerifiedAtRealtimeMs = SystemClock.elapsedRealtime();
                VoipSubscriptionManager.saveCache();
                android.util.Log.d("VoipProxyController", "cluster verified -> " + current.getDisplayName() + " (" + current.pingMs + " ms, udp=" + activeUdpVerified + ")");
                notifyProxyStateChanged();
                return true;
            }

            if (!ApplicationLoader.isNetworkOnline()) {
                android.util.Log.w("VoipProxyController", "Device network offline -> keeping cluster without marking failed: " + current.getDisplayName());
                return false;
            }

            android.util.Log.w("VoipProxyController", "cluster failed TCP verification: " + current.getDisplayName());
            VoipSubscriptionManager.markServerFailed(current.id);
            if (isManualPin && !autoFailoverAllowed) {
                activeVerified = false;
                activeUdpVerified = false;
                notifyProxyStateChanged();
                return false;
            }
        }

        if (!autoFailoverAllowed && isManualPin) {
            return false;
        }
        if (isManualPin && autoFailoverAllowed) {
            VoipSubscriptionManager.setSelectedServerId("");
        }
        return selectAndLockBestClusterInternal(current);
    }

    private static void notifyProxyStateChanged() {
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyVoipNodesCheckDone, "");
        });
    }

    public static void prewarmAsync(Context context) {
        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        PROXY_EXECUTOR.execute(() -> {
            if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
                return;
            }
            if (startInternal(appCtx) && (!activeVerified || !activeUdpVerified)) {
                verifyAndFailoverInternal();
            }
        });
    }

    public static boolean acquireForCall(Context context) {
        if (!MirrlyConfig.isVoipProxyEnabled()) {
            return false;
        }
        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        if (isRunning && commandServer != null && activeVerified && activeUdpVerified) {
            activeCallRefs.incrementAndGet();
            return true;
        }

        final AtomicBoolean refClaimed = new AtomicBoolean(false);
        Future<Boolean> future = PROXY_EXECUTOR.submit(() -> {
            boolean ok = startInternal(appCtx);
            if (ok && (!activeVerified || !activeUdpVerified)) {
                verifyAndFailoverInternal();
            }
            if (refClaimed.compareAndSet(false, true)) {
                activeCallRefs.incrementAndGet();
            }
            return isRunning;
        });
        try {
            return future.get(3800, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            if (refClaimed.compareAndSet(false, true)) {
                activeCallRefs.incrementAndGet();
            }
            FileLog.w("VoipProxyController: acquireForCall wait: " + t.getMessage());
            return isRunning;
        }
    }

    public static void releaseForCall() {
        int remaining = activeCallRefs.updateAndGet(v -> Math.max(0, v - 1));
        if (remaining <= 0) {
            reconcileAsync(ApplicationLoader.applicationContext);
        }
    }

    public static void ensureStartedForMiniAppsAsync(Context context, Utilities.Callback<Boolean> callback) {
        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        PROXY_EXECUTOR.execute(() -> {
            if (!MirrlyConfig.isMiniAppsProxyEnabled()) {
                if (callback != null) {
                    AndroidUtilities.runOnUIThread(() -> callback.run(false));
                }
                return;
            }
            boolean ok = startInternal(appCtx);
            if (ok && !activeVerified) {
                verifyAndFailoverInternal();
            }
            final boolean result = isRunning && activeVerified;
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.run(result));
            }
        });
    }

    public static void reloadActiveServerAsync(Context context) {
        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        PROXY_EXECUTOR.execute(() -> {
            boolean needProxy = activeCallRefs.get() > 0
                    || MirrlyConfig.isVoipProxyEnabled()
                    || MirrlyConfig.isMiniAppsProxyEnabled();
            if (!needProxy) {
                stopProxyInternal();
                return;
            }
            if (!isRunning || commandServer == null) {
                if (startInternal(appCtx)) {
                    verifyAndFailoverInternal();
                }
                return;
            }
            if (activeCallRefs.get() > 0 && activeVerified) {
                return;
            }
            int filterMode = MirrlyConfig.getVoipNodeFilterMode();
            VoipVlessServer target = VoipSubscriptionManager.getActiveServer();
            if (target == null || !target.matchesFilter(filterMode)) {
                selectAndLockBestClusterInternal(null);
                return;
            }
            if (activeServer != null && activeServer.id.equals(target.id) && activeVerified) {
                notifyProxyStateChanged();
                return;
            }
            if (startSingleServerInternal(activePort, target)) {
                long tcpRtt = verifySocks5ConnectFast(activePort, 650);
                if (tcpRtt > 0) {
                    UdpProbeResult udpRes = verifySocks5UdpWarmupAndBurst(activePort, 300);
                    boolean udpOk = udpRes != null && udpRes.handshakeAlive;
                    activeVerified = true;
                    activeUdpVerified = udpOk;
                    target.e2eFailed = false;
                    target.pingMs = (udpOk && udpRes.medianRttMs > 0) ? udpRes.medianRttMs : tcpRtt;
                    target.udpState = udpOk ? 1 : -1;
                    target.availableCheckTime = SystemClock.elapsedRealtime();
                    lastVerifiedAtRealtimeMs = SystemClock.elapsedRealtime();
                    VoipSubscriptionManager.saveCache();
                    notifyProxyStateChanged();
                } else {
                    VoipSubscriptionManager.markServerFailed(target.id);
                    selectAndLockBestClusterInternal(null);
                }
            } else {
                selectAndLockBestClusterInternal(null);
            }
        });
    }

    public static void reconcileAsync(Context context) {
        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        PROXY_EXECUTOR.execute(() -> {
            boolean needProxy = activeCallRefs.get() > 0
                    || MirrlyConfig.isVoipProxyEnabled()
                    || MirrlyConfig.isMiniAppsProxyEnabled();
            if (needProxy) {
                if (!isRunning || commandServer == null) {
                    if (startInternal(appCtx)) {
                        verifyAndFailoverInternal();
                    }
                } else if (activeCallRefs.get() == 0 && (!activeVerified || (MirrlyConfig.isVoipProxyEnabled() && !activeUdpVerified))) {
                    verifyAndFailoverInternal();
                }
            } else {
                stopProxyInternal();
            }
        });
    }

    public static boolean startProxy(Context context) {
        if (isRunning && commandServer != null) {
            return true;
        }
        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        Future<Boolean> future = PROXY_EXECUTOR.submit(() -> startInternal(appCtx));
        try {
            return future.get(2500, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            return isRunning;
        }
    }

    public static void stopProxy() {
        PROXY_EXECUTOR.execute(VoipProxyController::stopProxyInternal);
    }

    public static boolean ensureStartedForCall(Context context) {
        return acquireForCall(context);
    }
}
