package org.telegram.messenger.mirrly;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

@Keep
public final class MirrlyEngineController {

    private static final String DEFAULT_DC_IP_LIST =
            "1:149.154.175.50\n" +
            "2:149.154.167.220\n" +
            "3:149.154.175.100\n" +
            "4:149.154.167.92\n" +
            "5:91.108.56.100";

    private static final Object ENGINE_LOCK = new Object();
    private static final Object CONFIG_LOCK = new Object();
    private static final DispatchQueue ENGINE_CONTROL_QUEUE = new DispatchQueue("mirrlyEngineControl");
    private static final DispatchQueue AUTO_PILOT_QUEUE = new DispatchQueue("mirrlyAutoPilot");
    private static final AtomicBoolean asyncStartQueued = new AtomicBoolean(false);
    private static final AtomicLong desiredStateGeneration = new AtomicLong(0L);
    private static final AtomicLong autoCalibrationSeq = new AtomicLong(0L);
    private static final java.util.ArrayList<Runnable> pendingReadyCallbacks = new java.util.ArrayList<>();

    private static volatile boolean libraryLoaded = false;
    private static volatile boolean baseConfigApplied = false;
    private static volatile boolean engineStarted = false;
    private static volatile boolean socks5ListenerRunning = false;
    private static volatile boolean mtprotoListenerRunning = false;
    private static volatile boolean proxyProfilesSyncedOnce = false;
    private static volatile int lastNotifiedNetMask = Integer.MIN_VALUE;
    private static volatile long lastNotifiedNetHandle = Long.MIN_VALUE;
    private static volatile String lastNotifiedNetKey = "";
    private static volatile int lastNotifiedScreenState = Integer.MIN_VALUE;
    private static final ThreadLocal<Boolean> IN_ENSURE_STARTED = new ThreadLocal<>();
    private static final java.util.concurrent.CountDownLatch bootStartLatch = new java.util.concurrent.CountDownLatch(1);
    private static final AtomicBoolean bootThreadSpawned = new AtomicBoolean(false);

    public static void prestartEarlyForBoot() {
        if (engineStarted) {
            bootStartLatch.countDown();
            return;
        }
        if (bootThreadSpawned.compareAndSet(false, true)) {
            Thread t = new Thread(() -> {
                try {
                    MirrlyConfig.load();
                    ensureStartedInternal();
                } finally {
                    bootStartLatch.countDown();
                    drainPendingReadyCallbacks();
                }
            }, "MirrlyBootEngine");
            t.setPriority(Thread.NORM_PRIORITY + 1);
            t.setDaemon(true);
            t.start();
        }
    }

    public static void awaitBootReady(long maxWaitMs) {
        if (engineStarted) {
            return;
        }
        prestartEarlyForBoot();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return;
        }
        try {
            bootStartLatch.await(maxWaitMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private MirrlyEngineController() {
    }

    public static boolean isLibraryLoaded() {
        return libraryLoaded;
    }

    public static boolean isPortAvailable(String host, int port) {
        try (java.net.ServerSocket ss = new java.net.ServerSocket()) {
            ss.setReuseAddress(true);
            ss.bind(new java.net.InetSocketAddress(host, port));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int findAvailablePort(String host, int startPort) {
        for (int p = startPort; p < startPort + 50; p++) {
            if (isPortAvailable(host, p)) {
                return p;
            }
        }
        return startPort;
    }

    public static String generateMtprotoSecret() {
        if (libraryLoaded) {
            try {
                String sec = nativeGenerateSecret("www.google.com");
                if (!TextUtils.isEmpty(sec) && sec.length() >= 34) {
                    return sec;
                }
            } catch (Throwable ignore) {
            }
        }
        java.security.SecureRandom random = new java.security.SecureRandom();
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        StringBuilder sb = new StringBuilder("ee");
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        sb.append("7777772e676f6f676c652e636f6d");
        return sb.toString();
    }

    public static void ensureStarted() {
        MirrlyConfig.load();
        if (engineStarted) {
            return;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            scheduleAsyncStartAndSync();
            return;
        }
        ensureStartedInternal();
    }

    /**
     * Ensures {@code libmirrlyengine.so} and local proxy listeners ({@code 127.0.0.1}) are
     * bound before invoking {@code onReady} on {@code Utilities.globalQueue}, eliminating
     * cold-start {@code ECONNREFUSED} races during background push wakeups.
     */
    public static void ensureStartedAndRun(@androidx.annotation.Nullable Runnable onReady) {
        MirrlyConfig.load();
        if (engineStarted) {
            if (onReady != null) {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Utilities.globalQueue.postRunnable(onReady);
                } else {
                    try {
                        onReady.run();
                    } catch (Throwable t) {
                        FileLog.e(t);
                    }
                }
            }
            return;
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            try {
                ensureStartedInternal();
                ensureDefaultProxyPreconfiguredInternal();
            } finally {
                if (onReady != null) {
                    try {
                        onReady.run();
                    } catch (Throwable t) {
                        FileLog.e(t);
                    }
                }
            }
            return;
        }
        if (onReady != null) {
            boolean alreadyStarted = false;
            synchronized (pendingReadyCallbacks) {
                if (engineStarted) {
                    alreadyStarted = true;
                } else {
                    pendingReadyCallbacks.add(onReady);
                }
            }
            if (alreadyStarted) {
                Utilities.globalQueue.postRunnable(onReady);
                return;
            }
        }
        scheduleAsyncStartAndSync();
    }

    private static void drainPendingReadyCallbacks() {
        java.util.ArrayList<Runnable> batch;
        synchronized (pendingReadyCallbacks) {
            if (pendingReadyCallbacks.isEmpty()) {
                return;
            }
            batch = new java.util.ArrayList<>(pendingReadyCallbacks);
            pendingReadyCallbacks.clear();
        }
        for (int i = 0; i < batch.size(); i++) {
            Runnable cb = batch.get(i);
            if (cb != null) {
                try {
                    cb.run();
                } catch (Throwable t) {
                    FileLog.e(t);
                }
            }
        }
    }

    private static void scheduleAsyncStartAndSync() {
        if (engineStarted) {
            drainPendingReadyCallbacks();
            return;
        }
        if (!asyncStartQueued.compareAndSet(false, true)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                ensureStartedInternal();
                ensureDefaultProxyPreconfiguredInternal();
                if (proxyProfilesSyncedOnce) {
                    org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
                        boolean updated = syncProxyProfilesInSharedConfigInternal();
                        if (updated) {
                            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
                        }
                    });
                }
            } finally {
                asyncStartQueued.set(false);
                drainPendingReadyCallbacks();
            }
        });
    }

    private static final class DesiredListeners {
        final boolean wantSocks5;
        final boolean wantMtproto;

        DesiredListeners(boolean wantSocks5, boolean wantMtproto) {
            this.wantSocks5 = wantSocks5;
            this.wantMtproto = wantMtproto;
        }
    }

    private static DesiredListeners resolveDesiredListenersFromPrefs() {
        if (MirrlyConfig.dualTransportEnabled) {
            return new DesiredListeners(true, true);
        }
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return new DesiredListeners(!MirrlyConfig.preferMtprotoTransport, MirrlyConfig.preferMtprotoTransport);
        }
        SharedPreferences preferences = context.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        boolean seeded = preferences.getBoolean("mirrly_default_proxy_v1", false);
        boolean defaultOnV2 = preferences.getBoolean("mirrly_default_proxy_on_v2", false);
        ProxySettings current = ProxySettings.fromSharedPreferences(preferences);
        boolean hasExternalCustomProxy = current.isValid() && !MirrlyConfig.LOCALHOST.equals(current.getAddress());
        boolean firstSeedLocalSocks = (!seeded || !defaultOnV2) && !hasExternalCustomProxy;
        if (firstSeedLocalSocks) {
            return new DesiredListeners(true, false);
        }
        boolean proxyEnabled = preferences.getBoolean("proxy_enabled", false);
        return resolveDesiredListenersFor(false, proxyEnabled, current);
    }

    private static DesiredListeners resolveDesiredListenersFor(
            boolean dualEnabled,
            boolean proxyEnabled,
            @Nullable ProxySettings settings
    ) {
        if (dualEnabled) {
            return new DesiredListeners(true, true);
        }
        if (!proxyEnabled || settings == null || !settings.isValid()) {
            return new DesiredListeners(false, false);
        }
        if (!MirrlyConfig.LOCALHOST.equals(settings.getAddress())) {
            return new DesiredListeners(false, false);
        }
        if (settings.getType() == ProxySettings.Type.MTPROTO) {
            return new DesiredListeners(false, true);
        }
        return new DesiredListeners(true, false);
    }

    private static boolean ensureLibraryAndBaseConfigLocked() {
        MirrlyConfig.load();
        if (!libraryLoaded) {
            try {
                System.loadLibrary("mirrlyengine");
                libraryLoaded = true;
            } catch (Throwable t) {
                FileLog.e("Failed to load libmirrlyengine.so", t);
                return false;
            }
        }
        if (!baseConfigApplied) {
            try {
                int cores = Runtime.getRuntime().availableProcessors();
                int targetThreads = Math.max(2, Math.min(4, cores > 0 ? cores / 2 : 2));
                nativeSetRuntimeWorkerThreads(targetThreads);
            } catch (UnsatisfiedLinkError ignore) {
            }
            nativeSetTlsEnabled(MirrlyConfig.tlsEnabled);
            nativeSetTlsClientHelloSplit(MirrlyConfig.tlsClientHelloSplit);
            String fp = TextUtils.isEmpty(MirrlyConfig.tlsFingerprint) ? "chrome" : MirrlyConfig.tlsFingerprint;
            int fpRes = nativeSetTlsFingerprintProfile(fp);
            if (fpRes != 0) {
                FileLog.e("MirrlyEngine: nativeSetTlsFingerprintProfile failed (" + fpRes + ")");
            }
            applyExtendedAutoPilotParamsLocked();
            try {
                if (ApplicationLoader.applicationContext != null && ApplicationLoader.applicationContext.getCacheDir() != null) {
                    nativeSetCfProxyCacheDir(ApplicationLoader.applicationContext.getCacheDir().getAbsolutePath());
                }
            } catch (UnsatisfiedLinkError ignore) {
            }
            try {
                nativeSetAutoPilotMode(MirrlyConfig.autoPilotMode);
            } catch (UnsatisfiedLinkError e) {
                try {
                    nativeSetAutoPilotEnabled(MirrlyConfig.autoPilotMode == 1);
                } catch (UnsatisfiedLinkError ignore) {
                }
            }
            try {
                nativeSetVerboseLogging(org.telegram.messenger.BuildVars.DEBUG_VERSION);
            } catch (Throwable ignore) {
            }
            try {
                nativeSetFlowsealPerDcEnabled(MirrlyConfig.flowsealPerDcEnabled);
            } catch (UnsatisfiedLinkError ignore) {
            }
            try {
                nativeSetTlsSplitAllDomainsEnabled(MirrlyConfig.tlsSplitAllDomains);
                nativeSetWsHttpFallbackEnabled(MirrlyConfig.wsHttpFallback);
                nativeSetMediaGatewayMode(MirrlyConfig.mediaGatewayMode);
                nativeSetSocks5SafeMediaHandshakeEnabled(MirrlyConfig.socks5SafeMediaHandshake);
                nativeSetMediaCdnStripeEnabled(MirrlyConfig.mediaCdnStripe);
            } catch (UnsatisfiedLinkError ignore) {
            }

            // CRITICAL: Activate Cloudflare Anycast CDN / Worker upstream tunnel in mirrlyengine!
            // When userDomain is empty, mirrlyengine uses the embedded Anycast CDN pool with Fast Anycast Race.
            // This sets CFPROXY_ENABLED=true in the Rust core so SOCKS5 and MTProto bypass RKN blocking.
            String worker = (MirrlyConfig.cfProxyEnabled && MirrlyConfig.workerDomain != null) ? MirrlyConfig.workerDomain.trim() : "";
            try {
                nativeSetSocks5UplinkMode(TextUtils.isEmpty(worker) ? 1 : 0);
            } catch (UnsatisfiedLinkError ignore) {
            }
            nativeSetCfProxyConfig(worker, "");

            String secret = MirrlyConfig.getEffectiveMtprotoSecret(generateMtprotoSecret());
            if (nativeSetSecret(secret) != 0) {
                FileLog.e("MirrlyEngine: nativeSetSecret rejected secret");
            }

            lastNotifiedNetMask = Integer.MIN_VALUE;
            lastNotifiedNetHandle = Long.MIN_VALUE;
            lastNotifiedNetKey = "";
            lastNotifiedScreenState = Integer.MIN_VALUE;
            notifyNetworkState();
            syncPowerState();
            baseConfigApplied = true;
        }
        return true;
    }

    private static int startSocks5ListenerLocked() {
        if (socks5ListenerRunning) {
            return MirrlyConfig.effectiveSocks5Port;
        }
        int targetSocksPort = MirrlyConfig.DEFAULT_SOCKS5_PORT;
        String socksErr = nativeStartSocks5(MirrlyConfig.LOCALHOST, targetSocksPort);
        if ("PORT_BUSY".equals(socksErr)) {
            for (int p = targetSocksPort + 1; p < targetSocksPort + 50; p++) {
                String err = nativeStartSocks5(MirrlyConfig.LOCALHOST, p);
                if (!"PORT_BUSY".equals(err)) {
                    targetSocksPort = p;
                    break;
                }
            }
        }
        MirrlyConfig.setEffectiveSocks5Port(targetSocksPort);
        socks5ListenerRunning = true;
        FileLog.d("MirrlyEngine SOCKS5 listening on 127.0.0.1:" + targetSocksPort);
        return targetSocksPort;
    }

    private static int startMtprotoListenerLocked(String secret) {
        if (mtprotoListenerRunning) {
            return MirrlyConfig.effectiveMtprotoPort;
        }
        if (nativeSetSecret(secret) != 0) {
            FileLog.e("MirrlyEngine: nativeSetSecret rejected secret");
        }
        int targetMtprotoPort = MirrlyConfig.DEFAULT_MTPROTO_PORT;
        String mtprotoErr = nativeStartMtproto(
                MirrlyConfig.LOCALHOST,
                targetMtprotoPort,
                secret,
                DEFAULT_DC_IP_LIST
        );
        if ("PORT_BUSY".equals(mtprotoErr)) {
            for (int p = targetMtprotoPort + 1; p < targetMtprotoPort + 50; p++) {
                String err = nativeStartMtproto(MirrlyConfig.LOCALHOST, p, secret, DEFAULT_DC_IP_LIST);
                if (!"PORT_BUSY".equals(err)) {
                    targetMtprotoPort = p;
                    break;
                }
            }
        }
        MirrlyConfig.setEffectiveMtprotoPort(targetMtprotoPort);
        mtprotoListenerRunning = true;
        FileLog.d("MirrlyEngine MTProto listening on 127.0.0.1:" + targetMtprotoPort);
        return targetMtprotoPort;
    }

    private static void stopSocks5ListenerLocked() {
        if (!libraryLoaded || !socks5ListenerRunning) {
            socks5ListenerRunning = false;
            return;
        }
        try {
            nativeStopSocks5();
            socks5ListenerRunning = false;
            FileLog.d("MirrlyEngine SOCKS5 listener stopped");
        } catch (UnsatisfiedLinkError e) {
            FileLog.e("MirrlyEngine: nativeStopSocks5 missing, falling back to nativeStopProxy", e);
            try {
                nativeStopProxy();
            } catch (Throwable ignore) {
            }
            socks5ListenerRunning = false;
            mtprotoListenerRunning = false;
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static void stopMtprotoListenerLocked() {
        if (!libraryLoaded || !mtprotoListenerRunning) {
            mtprotoListenerRunning = false;
            return;
        }
        try {
            nativeStopMtproto();
            mtprotoListenerRunning = false;
            FileLog.d("MirrlyEngine MTProto listener stopped");
        } catch (UnsatisfiedLinkError e) {
            FileLog.e("MirrlyEngine: nativeStopMtproto missing, falling back to nativeStopProxy", e);
            try {
                nativeStopProxy();
            } catch (Throwable ignore) {
            }
            socks5ListenerRunning = false;
            mtprotoListenerRunning = false;
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static void reconcileListenersLocked(boolean wantSocks5, boolean wantMtproto, boolean showPortBusyToast) {
        boolean socksBusy = false;
        int targetSocksPort = MirrlyConfig.effectiveSocks5Port;
        if (wantSocks5 && !socks5ListenerRunning) {
            targetSocksPort = startSocks5ListenerLocked();
            socksBusy = targetSocksPort != MirrlyConfig.DEFAULT_SOCKS5_PORT;
        }

        boolean mtprotoBusy = false;
        int targetMtprotoPort = MirrlyConfig.effectiveMtprotoPort;
        if (wantMtproto && !mtprotoListenerRunning) {
            String secret = MirrlyConfig.getEffectiveMtprotoSecret(generateMtprotoSecret());
            targetMtprotoPort = startMtprotoListenerLocked(secret);
            mtprotoBusy = targetMtprotoPort != MirrlyConfig.DEFAULT_MTPROTO_PORT;
        }

        if (!wantSocks5 && socks5ListenerRunning) {
            stopSocks5ListenerLocked();
        }
        if (!wantMtproto && mtprotoListenerRunning) {
            stopMtprotoListenerLocked();
        }

        // Self-heal if legacy nativeStopProxy() fallback stopped a still-wanted sibling listener.
        if (wantSocks5 && !socks5ListenerRunning) {
            targetSocksPort = startSocks5ListenerLocked();
            socksBusy = targetSocksPort != MirrlyConfig.DEFAULT_SOCKS5_PORT;
        }
        if (wantMtproto && !mtprotoListenerRunning) {
            String secret = MirrlyConfig.getEffectiveMtprotoSecret(generateMtprotoSecret());
            targetMtprotoPort = startMtprotoListenerLocked(secret);
            mtprotoBusy = targetMtprotoPort != MirrlyConfig.DEFAULT_MTPROTO_PORT;
        }

        if (showPortBusyToast && (socksBusy || mtprotoBusy)) {
            final int sPort = targetSocksPort;
            final boolean sB = socksBusy;
            final int mPort = targetMtprotoPort;
            final boolean mB = mtprotoBusy;
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
                try {
                    String msg;
                    if (sB && mB) {
                        msg = org.telegram.messenger.LocaleController.formatString(
                                org.telegram.messenger.R.string.MirrlyEnginePortsBusyBoth,
                                sPort,
                                mPort
                        );
                    } else if (sB) {
                        msg = org.telegram.messenger.LocaleController.formatString(
                                org.telegram.messenger.R.string.MirrlyEnginePortBusySocks,
                                MirrlyConfig.DEFAULT_SOCKS5_PORT,
                                sPort
                        );
                    } else {
                        msg = org.telegram.messenger.LocaleController.formatString(
                                org.telegram.messenger.R.string.MirrlyEnginePortBusyMtproto,
                                MirrlyConfig.DEFAULT_MTPROTO_PORT,
                                mPort
                        );
                    }
                    org.telegram.ui.Components.BulletinFactory.global().createSimpleBulletin(
                            org.telegram.messenger.R.raw.chats_infotip,
                            msg
                    ).show();
                } catch (Throwable t) {
                    FileLog.e(t);
                }
            }, 1000);
        }
    }

    private static void ensureStartedInternal() {
        if (Boolean.TRUE.equals(IN_ENSURE_STARTED.get())) {
            return;
        }
        synchronized (ENGINE_LOCK) {
            IN_ENSURE_STARTED.set(Boolean.TRUE);
            try {
                if (!ensureLibraryAndBaseConfigLocked()) {
                    return;
                }
                if (engineStarted) {
                    return;
                }
                // Bind local listeners immediately so Telegram connections succeed with 0ms wait;
                // Auto-Pilot runs asynchronously in parallel and applies optimal tuning cleanly afterwards.
                DesiredListeners desired = resolveDesiredListenersFromPrefs();
                reconcileListenersLocked(desired.wantSocks5, desired.wantMtproto, true);
                engineStarted = true;
                if (MirrlyConfig.autoPilotMode == 1 && isNetworkAvailableForProxy()) {
                    triggerAutoPilotAsync(false);
                }
            } catch (Throwable t) {
                FileLog.e("Failed to start MirrlyEngine", t);
            } finally {
                IN_ENSURE_STARTED.remove();
            }
        }
    }

    public static void ensureDefaultProxyPreconfigured() {
        MirrlyConfig.load();
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return;
        }
        SharedPreferences preferences = context.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        boolean seeded = preferences.getBoolean("mirrly_default_proxy_v1", false);
        boolean defaultOnV2 = preferences.getBoolean("mirrly_default_proxy_on_v2", false);
        if (!seeded || !defaultOnV2) {
            ProxySettings current = ProxySettings.fromSharedPreferences(preferences);
            boolean hasExternalCustomProxy = current.isValid() && !MirrlyConfig.LOCALHOST.equals(current.getAddress());
            SharedPreferences.Editor editor = preferences.edit();
            if (!hasExternalCustomProxy) {
                ProxySettings socks5Settings = buildSocks5Settings();
                socks5Settings.toSharedPreferences(editor);
                editor.putBoolean("proxy_enabled", true);
                ConnectionsManager.setProxySettings(true, socks5Settings);
            } else if (!preferences.getBoolean("proxy_enabled", false)) {
                editor.putBoolean("proxy_enabled", true);
                ConnectionsManager.setProxySettings(true, current);
            }
            editor.putBoolean("mirrly_default_proxy_v1", true);
            editor.putBoolean("mirrly_default_proxy_on_v2", true);
            editor.apply();
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!engineStarted) {
                scheduleAsyncStartAndSync();
                return;
            }
        } else {
            ensureStartedInternal();
        }
        ensureDefaultProxyPreconfiguredInternal();
    }

    private static void ensureDefaultProxyPreconfiguredInternal() {
        synchronized (CONFIG_LOCK) {
            Context context = ApplicationLoader.applicationContext;
            if (context == null) {
                return;
            }
            SharedPreferences preferences = context.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
            boolean seeded = preferences.getBoolean("mirrly_default_proxy_v1", false);
            ProxySettings currentSettings = ProxySettings.fromSharedPreferences(preferences);
            boolean isLocalProxy = MirrlyConfig.LOCALHOST.equals(currentSettings.getAddress());

            if (!seeded) {
                ProxySettings socks5Settings = buildSocks5Settings();
                SharedPreferences.Editor editor = preferences.edit();
                socks5Settings.toSharedPreferences(editor);
                editor.putBoolean("proxy_enabled", true);
                editor.putBoolean("mirrly_default_proxy_v1", true);
                editor.apply();
                ConnectionsManager.setProxySettings(true, socks5Settings);
            } else if (isLocalProxy) {
                ProxySettings updatedSettings = null;
                if (currentSettings.getType() == ProxySettings.Type.MTPROTO) {
                    String secret = MirrlyConfig.getEffectiveMtprotoSecret("");
                    if (currentSettings.getPort() != MirrlyConfig.effectiveMtprotoPort
                            || !secret.equals(currentSettings.getSecret())) {
                        updatedSettings = buildMtprotoSettings(secret);
                    }
                } else if (currentSettings.getType() == ProxySettings.Type.SOCKS5) {
                    if (currentSettings.getPort() != MirrlyConfig.effectiveSocks5Port) {
                        updatedSettings = buildSocks5Settings();
                    }
                }
                if (updatedSettings != null) {
                    SharedPreferences.Editor editor = preferences.edit();
                    updatedSettings.toSharedPreferences(editor);
                    editor.apply();
                    if (preferences.getBoolean("proxy_enabled", false)) {
                        ConnectionsManager.setProxySettings(true, updatedSettings);
                    }
                }
            }
        }
    }

    public static void syncProxyProfilesInSharedConfig() {
        MirrlyConfig.load();
        if (!engineStarted) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                scheduleAsyncStartAndSync();
                return;
            } else {
                ensureStartedInternal();
            }
        }
        syncProxyProfilesInSharedConfigInternal();
    }

    private static boolean syncProxyProfilesInSharedConfigInternal() {
        synchronized (CONFIG_LOCK) {
            if (ApplicationLoader.applicationContext == null) {
                return false;
            }
            proxyProfilesSyncedOnce = true;
            String secret = MirrlyConfig.getEffectiveMtprotoSecret("");

            ProxySettings socks5Settings = buildSocks5Settings();
            ProxySettings mtprotoSettings = buildMtprotoSettings(secret);

            SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
            int currentPort = preferences.getInt("proxy_port", 0);
            String currentAddress = preferences.getString("proxy_ip", "");
            String currentPrefSecret = preferences.getString("proxy_secret", "");

            boolean preferMtproto = MirrlyConfig.isPreferMtprotoTransport();
            if (SharedConfig.currentProxy != null && SharedConfig.currentProxy.settings != null
                    && MirrlyConfig.LOCALHOST.equals(SharedConfig.currentProxy.settings.getAddress())) {
                preferMtproto = SharedConfig.currentProxy.settings.getType() == ProxySettings.Type.MTPROTO;
                MirrlyConfig.setPreferMtprotoTransport(preferMtproto);
            } else if (MirrlyConfig.LOCALHOST.equals(currentAddress)) {
                ProxySettings prefSettings = ProxySettings.fromSharedPreferences(preferences);
                preferMtproto = prefSettings.getType() == ProxySettings.Type.MTPROTO;
                MirrlyConfig.setPreferMtprotoTransport(preferMtproto);
            }

            SharedConfig.ProxyInfo socks5Info = null;
            SharedConfig.ProxyInfo mtprotoInfo = null;
            int oldSocksPort = 0;
            int oldMtprotoPort = 0;
            String oldMtprotoSecret = "";
            boolean listChanged = false;

            if (MirrlyConfig.dualTransportEnabled) {
                SharedConfig.ProxyInfo existingSocks = findProxyByType(MirrlyConfig.LOCALHOST, ProxySettings.Type.SOCKS5);
                oldSocksPort = (existingSocks != null && existingSocks.settings != null) ? existingSocks.settings.getPort() : 0;
                if (existingSocks == null) {
                    listChanged = true;
                }
                socks5Info = upsertLocalProxy(ProxySettings.Type.SOCKS5, socks5Settings, 0);

                SharedConfig.ProxyInfo existingMtproto = findProxyByType(MirrlyConfig.LOCALHOST, ProxySettings.Type.MTPROTO);
                oldMtprotoPort = (existingMtproto != null && existingMtproto.settings != null) ? existingMtproto.settings.getPort() : 0;
                oldMtprotoSecret = (existingMtproto != null && existingMtproto.settings != null) ? existingMtproto.settings.getSecret() : "";
                if (existingMtproto == null) {
                    listChanged = true;
                }
                int socksIdx = SharedConfig.proxyList.indexOf(socks5Info);
                mtprotoInfo = upsertLocalProxy(ProxySettings.Type.MTPROTO, mtprotoSettings, socksIdx >= 0 ? socksIdx + 1 : 0);
            } else if (preferMtproto) {
                SharedConfig.ProxyInfo existingMtproto = findProxyByType(MirrlyConfig.LOCALHOST, ProxySettings.Type.MTPROTO);
                oldMtprotoPort = (existingMtproto != null && existingMtproto.settings != null) ? existingMtproto.settings.getPort() : 0;
                oldMtprotoSecret = (existingMtproto != null && existingMtproto.settings != null) ? existingMtproto.settings.getSecret() : "";
                if (existingMtproto == null) {
                    listChanged = true;
                }
                mtprotoInfo = upsertLocalProxy(ProxySettings.Type.MTPROTO, mtprotoSettings, 0);
                if (removeLocalProxiesByType(MirrlyConfig.LOCALHOST, ProxySettings.Type.SOCKS5, mtprotoInfo)) {
                    listChanged = true;
                }
            } else {
                SharedConfig.ProxyInfo existingSocks = findProxyByType(MirrlyConfig.LOCALHOST, ProxySettings.Type.SOCKS5);
                oldSocksPort = (existingSocks != null && existingSocks.settings != null) ? existingSocks.settings.getPort() : 0;
                if (existingSocks == null) {
                    listChanged = true;
                }
                socks5Info = upsertLocalProxy(ProxySettings.Type.SOCKS5, socks5Settings, 0);
                if (removeLocalProxiesByType(MirrlyConfig.LOCALHOST, ProxySettings.Type.MTPROTO, socks5Info)) {
                    listChanged = true;
                }
            }

            SharedConfig.ProxyInfo defaultLocalInfo = preferMtproto
                    ? (mtprotoInfo != null ? mtprotoInfo : socks5Info)
                    : (socks5Info != null ? socks5Info : mtprotoInfo);

            boolean currentUpdated = false;
            if (SharedConfig.currentProxy == null) {
                SharedConfig.currentProxy = defaultLocalInfo;
                currentUpdated = true;
            } else if (SharedConfig.currentProxy.settings != null
                    && MirrlyConfig.LOCALHOST.equals(SharedConfig.currentProxy.settings.getAddress())) {
                if (SharedConfig.currentProxy.settings.getType() == ProxySettings.Type.SOCKS5 && socks5Info != null) {
                    if (oldSocksPort != MirrlyConfig.effectiveSocks5Port || SharedConfig.currentProxy.settings.getPort() != MirrlyConfig.effectiveSocks5Port) {
                        SharedConfig.currentProxy = socks5Info;
                        currentUpdated = true;
                    }
                } else if (SharedConfig.currentProxy.settings.getType() == ProxySettings.Type.MTPROTO && mtprotoInfo != null) {
                    if (oldMtprotoPort != MirrlyConfig.effectiveMtprotoPort
                            || !secret.equals(oldMtprotoSecret)
                            || SharedConfig.currentProxy.settings.getPort() != MirrlyConfig.effectiveMtprotoPort
                            || !secret.equals(SharedConfig.currentProxy.settings.getSecret())) {
                        SharedConfig.currentProxy = mtprotoInfo;
                        currentUpdated = true;
                    }
                }
            }

            if (MirrlyConfig.LOCALHOST.equals(currentAddress) && SharedConfig.currentProxy != null && SharedConfig.currentProxy.settings != null) {
                if (currentPort != SharedConfig.currentProxy.settings.getPort()
                        || (SharedConfig.currentProxy.settings.getType() == ProxySettings.Type.MTPROTO
                        && !secret.equals(currentPrefSecret))) {
                    currentUpdated = true;
                }
            }

            boolean listSeeded = preferences.getBoolean("mirrly_proxy_list_seeded_v1", false);
            if (!listSeeded || currentUpdated) {
                if (SharedConfig.currentProxy == null) {
                    SharedConfig.currentProxy = defaultLocalInfo;
                }
                boolean shouldEnable = !listSeeded || preferences.getBoolean("proxy_enabled", true);
                SharedPreferences.Editor editor = preferences.edit();
                SharedConfig.currentProxy.settings.toSharedPreferences(editor);
                editor.putBoolean("proxy_enabled", shouldEnable);
                editor.putBoolean("mirrly_proxy_list_seeded_v1", true);
                editor.apply();
                if (shouldEnable) {
                    ConnectionsManager.setProxySettings(true, SharedConfig.currentProxy.settings);
                }
            }
            SharedConfig.saveProxyList();
            return currentUpdated || listChanged || !listSeeded;
        }
    }

    private static ProxySettings buildSocks5Settings() {
        return ProxySettings.builder()
                .setType(ProxySettings.Type.SOCKS5)
                .setAddress(MirrlyConfig.LOCALHOST)
                .setPort(MirrlyConfig.effectiveSocks5Port)
                .setUser("")
                .setPassword("")
                .build();
    }

    private static ProxySettings buildMtprotoSettings(String secret) {
        return ProxySettings.builder()
                .setType(ProxySettings.Type.MTPROTO)
                .setAddress(MirrlyConfig.LOCALHOST)
                .setPort(MirrlyConfig.effectiveMtprotoPort)
                .setSecret(secret)
                .build();
    }

    private static SharedConfig.ProxyInfo upsertLocalProxy(ProxySettings.Type type, ProxySettings targetSettings, int insertIndex) {
        SharedConfig.ProxyInfo keep = null;
        if (SharedConfig.currentProxy != null && SharedConfig.currentProxy.settings != null
                && SharedConfig.currentProxy.settings.getType() == type
                && MirrlyConfig.LOCALHOST.equals(SharedConfig.currentProxy.settings.getAddress())
                && SharedConfig.proxyList.contains(SharedConfig.currentProxy)) {
            keep = SharedConfig.currentProxy;
        } else {
            keep = findProxyByType(MirrlyConfig.LOCALHOST, type);
        }
        if (keep == null) {
            keep = new SharedConfig.ProxyInfo(targetSettings);
            int idx = Math.max(0, Math.min(insertIndex, SharedConfig.proxyList.size()));
            SharedConfig.proxyList.add(idx, keep);
        } else {
            keep.settings = targetSettings;
        }
        for (int i = SharedConfig.proxyList.size() - 1; i >= 0; i--) {
            SharedConfig.ProxyInfo info = SharedConfig.proxyList.get(i);
            if (info != keep && info != null && info.settings != null
                    && info.settings.getType() == type
                    && MirrlyConfig.LOCALHOST.equals(info.settings.getAddress())) {
                if (SharedConfig.currentProxy == info) {
                    SharedConfig.currentProxy = keep;
                }
                SharedConfig.proxyList.remove(i);
            }
        }
        return keep;
    }

    private static boolean removeLocalProxiesByType(
            String host,
            ProxySettings.Type type,
            @Nullable SharedConfig.ProxyInfo fallbackProxy
    ) {
        if (SharedConfig.proxyList == null) {
            return false;
        }
        boolean removed = false;
        for (int i = SharedConfig.proxyList.size() - 1; i >= 0; i--) {
            SharedConfig.ProxyInfo info = SharedConfig.proxyList.get(i);
            if (info != null && info.settings != null
                    && info.settings.getType() == type
                    && host.equals(info.settings.getAddress())) {
                if (SharedConfig.currentProxy == info && fallbackProxy != null) {
                    SharedConfig.currentProxy = fallbackProxy;
                }
                SharedConfig.proxyList.remove(i);
                removed = true;
            }
        }
        return removed;
    }

    private static SharedConfig.ProxyInfo findProxyByType(String host, ProxySettings.Type type) {
        if (SharedConfig.proxyList == null) {
            return null;
        }
        for (int i = 0; i < SharedConfig.proxyList.size(); i++) {
            SharedConfig.ProxyInfo info = SharedConfig.proxyList.get(i);
            if (info != null && info.settings != null
                    && info.settings.getType() == type
                    && host.equals(info.settings.getAddress())) {
                return info;
            }
        }
        return null;
    }

    public static void applyDualTransportEnabled(boolean enabled) {
        MirrlyConfig.load();
        if (ApplicationLoader.applicationContext != null) {
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
                SharedConfig.loadProxyList();
                syncProxyProfilesInSharedConfigInternal();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
            });
        }
        final long rev = desiredStateGeneration.incrementAndGet();
        ENGINE_CONTROL_QUEUE.postRunnable(() -> {
            if (desiredStateGeneration.get() != rev) {
                return;
            }
            MirrlyConfig.load();
            synchronized (ENGINE_LOCK) {
                if (!ensureLibraryAndBaseConfigLocked()) {
                    return;
                }
                DesiredListeners desired = resolveDesiredListenersFromPrefs();
                reconcileListenersLocked(desired.wantSocks5, desired.wantMtproto, false);
                engineStarted = true;
            }
        });
    }

    public static void onProxySettingsApplied(boolean enabled, @Nullable ProxySettings settings) {
        MirrlyConfig.load();
        if (settings != null && settings.isValid() && MirrlyConfig.LOCALHOST.equals(settings.getAddress())) {
            MirrlyConfig.setPreferMtprotoTransport(settings.getType() == ProxySettings.Type.MTPROTO);
        }
        if (!engineStarted && !enabled && !MirrlyConfig.dualTransportEnabled) {
            return;
        }
        final long rev = desiredStateGeneration.incrementAndGet();
        ENGINE_CONTROL_QUEUE.postRunnable(() -> {
            if (desiredStateGeneration.get() != rev) {
                return;
            }
            MirrlyConfig.load();
            synchronized (ENGINE_LOCK) {
                if (!ensureLibraryAndBaseConfigLocked()) {
                    return;
                }
                DesiredListeners desired = resolveDesiredListenersFor(
                        MirrlyConfig.dualTransportEnabled,
                        enabled,
                        settings
                );
                reconcileListenersLocked(desired.wantSocks5, desired.wantMtproto, false);
                engineStarted = true;
            }
        });
    }

    public static void switchActiveTransport(boolean useMtproto) {
        MirrlyConfig.load();
        MirrlyConfig.setPreferMtprotoTransport(useMtproto);
        if (ApplicationLoader.applicationContext == null) {
            return;
        }
        SharedConfig.loadProxyList();
        String initialSecret = MirrlyConfig.getEffectiveMtprotoSecret("");
        ProxySettings immediateSettings = useMtproto
                ? buildMtprotoSettings(initialSecret)
                : buildSocks5Settings();
        SharedConfig.ProxyInfo immediateTarget = upsertLocalProxy(
                useMtproto ? ProxySettings.Type.MTPROTO : ProxySettings.Type.SOCKS5,
                immediateSettings,
                0
        );
        SharedConfig.currentProxy = immediateTarget;
        SharedPreferences preferences = MessagesControllerPrefs();
        SharedPreferences.Editor editor = preferences.edit();
        immediateTarget.settings.toSharedPreferences(editor);
        editor.putBoolean("proxy_enabled", true);
        editor.apply();
        syncProxyProfilesInSharedConfigInternal();
        org.telegram.messenger.AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );

        final long rev = desiredStateGeneration.incrementAndGet();
        ENGINE_CONTROL_QUEUE.postRunnable(() -> {
            if (desiredStateGeneration.get() != rev) {
                return;
            }
            MirrlyConfig.load();
            String boundSecret;
            synchronized (ENGINE_LOCK) {
                if (!ensureLibraryAndBaseConfigLocked()) {
                    return;
                }
                boundSecret = MirrlyConfig.getEffectiveMtprotoSecret(generateMtprotoSecret());
                if (useMtproto) {
                    startMtprotoListenerLocked(boundSecret);
                } else {
                    startSocks5ListenerLocked();
                }
                engineStarted = true;
            }
            final ProxySettings boundSettings = useMtproto
                    ? buildMtprotoSettings(boundSecret)
                    : buildSocks5Settings();
            org.telegram.messenger.AndroidUtilities.runOnUIThread(() -> {
                if (desiredStateGeneration.get() != rev || MirrlyConfig.isPreferMtprotoTransport() != useMtproto) {
                    return;
                }
                SharedConfig.loadProxyList();
                SharedConfig.ProxyInfo target = upsertLocalProxy(
                        useMtproto ? ProxySettings.Type.MTPROTO : ProxySettings.Type.SOCKS5,
                        boundSettings,
                        0
                );
                SharedConfig.currentProxy = target;
                SharedPreferences prefs = MessagesControllerPrefs();
                SharedPreferences.Editor ed = prefs.edit();
                target.settings.toSharedPreferences(ed);
                ed.putBoolean("proxy_enabled", true);
                ed.apply();
                syncProxyProfilesInSharedConfigInternal();
                ConnectionsManager.setProxySettings(true, target.settings);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
            });
        });
    }

    public static boolean isMtprotoPreferredOrSelected() {
        return isMtprotoPreferredOrSelectedInternal(true);
    }

    private static boolean isMtprotoPreferredOrSelectedInternal(boolean allowLoadProxyList) {
        ProxySettings active = getActiveLocalProxySettings(allowLoadProxyList);
        if (active != null) {
            if (active.getType() == ProxySettings.Type.MTPROTO) {
                return true;
            }
            if (active.getType() == ProxySettings.Type.SOCKS5) {
                return false;
            }
        }
        return MirrlyConfig.isPreferMtprotoTransport();
    }

    @Nullable
    private static ProxySettings getActiveLocalProxySettings(boolean allowLoadProxyList) {
        boolean canLoad = allowLoadProxyList
                && !Boolean.TRUE.equals(IN_ENSURE_STARTED.get())
                && !Thread.holdsLock(ENGINE_LOCK);
        if (canLoad) {
            SharedConfig.loadProxyList();
            if (SharedConfig.isProxyEnabled()
                    && SharedConfig.currentProxy != null
                    && SharedConfig.currentProxy.settings != null
                    && MirrlyConfig.LOCALHOST.equals(SharedConfig.currentProxy.settings.getAddress())) {
                return SharedConfig.currentProxy.settings;
            }
            return null;
        }
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return null;
        }
        SharedPreferences preferences = context.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        if (!preferences.getBoolean("proxy_enabled", false)) {
            return null;
        }
        ProxySettings current = ProxySettings.fromSharedPreferences(preferences);
        if (current != null && current.isValid() && MirrlyConfig.LOCALHOST.equals(current.getAddress())) {
            return current;
        }
        return null;
    }

    public static boolean isLocalProxyActive() {
        return getActiveLocalProxySettings(true) != null;
    }

    public static boolean isMtprotoSelected() {
        ProxySettings active = getActiveLocalProxySettings(true);
        return active != null && active.getType() == ProxySettings.Type.MTPROTO;
    }

    public static boolean isSocks5Selected() {
        ProxySettings active = getActiveLocalProxySettings(true);
        return active != null && active.getType() == ProxySettings.Type.SOCKS5;
    }

    private static SharedPreferences MessagesControllerPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    public static void softReconnect() {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSoftReconnect();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static String getStatsJson() {
        if (!libraryLoaded) {
            return "{}";
        }
        try {
            String json = nativeGetStatsJson();
            return json != null ? json : "{}";
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static void applyTlsEnabled(boolean enabled) {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSetTlsEnabled(enabled);
            String effectiveSecret = MirrlyConfig.getEffectiveMtprotoSecret("");
            if (nativeSetSecret(effectiveSecret) != 0) {
                FileLog.e("MirrlyEngine: nativeSetSecret rejected secret in applyTlsEnabled");
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        if (ApplicationLoader.applicationContext == null) {
            return;
        }
        try {
            SharedConfig.loadProxyList();
            if (engineStarted) {
                syncProxyProfilesInSharedConfig();
            }
            boolean isLocalActive = SharedConfig.isProxyEnabled()
                    && SharedConfig.currentProxy != null
                    && SharedConfig.currentProxy.settings != null
                    && MirrlyConfig.LOCALHOST.equals(SharedConfig.currentProxy.settings.getAddress());
            if (isLocalActive) {
                ConnectionsManager.setProxySettings(true, SharedConfig.currentProxy.settings);
                org.telegram.messenger.AndroidUtilities.runOnUIThread(() ->
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
                );
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void applyTlsSplit(boolean enabled) {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSetTlsClientHelloSplit(enabled);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void applyFlowsealPerDcEnabled(boolean enabled) {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSetFlowsealPerDcEnabled(enabled);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static String getFlowsealDcConfigJson() {
        if (!libraryLoaded) {
            return "{}";
        }
        try {
            String json = nativeGetFlowsealDcConfigJson();
            return json != null ? json : "{}";
        } catch (Throwable t) {
            FileLog.e(t);
            return "{}";
        }
    }

    public static void applyTlsSplitAllDomains(boolean enabled) {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSetTlsSplitAllDomainsEnabled(enabled);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void applyWsHttpFallback(boolean enabled) {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSetWsHttpFallbackEnabled(enabled);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void applyMediaGatewayMode(int mode) {
        if (!libraryLoaded) {
            return;
        }
        int clamped = (mode >= 0 && mode <= 2) ? mode : 0;
        try {
            nativeSetMediaGatewayMode(clamped);
            nativeSoftReconnect();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void applySocks5SafeMediaHandshake(boolean enabled) {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSetSocks5SafeMediaHandshakeEnabled(enabled);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void applyMediaCdnStripe(boolean enabled) {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSetMediaCdnStripeEnabled(enabled);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static int readNetworkTransportMask() {
        if (ApplicationLoader.applicationContext == null) {
            return 0;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) ApplicationLoader.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                android.net.Network activeNetwork = cm.getActiveNetwork();
                android.net.NetworkCapabilities caps = activeNetwork != null ? cm.getNetworkCapabilities(activeNetwork) : null;
                return MirrlyNetworkCapabilityPolicy.evaluateTransportMask(android.os.Build.VERSION.SDK_INT, caps);
            } else {
                NetworkInfo info = cm != null ? cm.getActiveNetworkInfo() : null;
                return info != null
                        ? MirrlyNetworkCapabilityPolicy.evaluateLegacyTypeMask(info.isConnectedOrConnecting(), info.getType())
                        : 0;
            }
        } catch (Throwable t) {
            FileLog.e(t);
            return 0;
        }
    }

    public static boolean isNetworkAvailableForProxy() {
        return readNetworkTransportMask() != 0;
    }

    public static void forceNotifyNetworkState() {
        lastNotifiedNetMask = Integer.MIN_VALUE;
        lastNotifiedNetHandle = Long.MIN_VALUE;
        lastNotifiedNetKey = "";
        notifyNetworkState();
    }

    public static void notifyNetworkState() {
        if (ApplicationLoader.applicationContext != null) {
            org.telegram.messenger.mirrly.masque.MasqueProxyController.onSystemNetworkStateChanged(ApplicationLoader.applicationContext);
        }
        if (!libraryLoaded || ApplicationLoader.applicationContext == null) {
            return;
        }
        Context ctx = ApplicationLoader.applicationContext;
        int netMask = readNetworkTransportMask();
        int prevMask = lastNotifiedNetMask;
        long netHandle = Long.MIN_VALUE;
        NetworkCapabilities caps = null;
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                if (active != null) {
                    netHandle = active.getNetworkHandle();
                    caps = cm.getNetworkCapabilities(active);
                } else {
                    netHandle = 0L;
                }
            }
        } catch (Throwable ignore) {
        }
        boolean connected = (netMask & MirrlyNetworkCapabilityPolicy.MASK_CONNECTED) != 0;
        String netKey = connected ? MirrlyNetworkIdentityHelper.resolve(ctx).key : "offline";
        long prevHandle = lastNotifiedNetHandle;
        String prevKey = lastNotifiedNetKey;
        if (netMask == prevMask && netHandle == prevHandle && TextUtils.equals(netKey, prevKey)) {
            return;
        }
        lastNotifiedNetMask = netMask;
        lastNotifiedNetHandle = netHandle;
        lastNotifiedNetKey = netKey;

        boolean physicalCellular = (netMask & MirrlyNetworkCapabilityPolicy.MASK_CELLULAR) != 0;
        boolean physicalWifi = (netMask & MirrlyNetworkCapabilityPolicy.MASK_WIFI) != 0;
        boolean isCellular = connected && (MirrlyConfig.forceCellularProfile || physicalCellular);
        boolean isWifi = connected && !isCellular && physicalWifi;
        boolean wasOnline = prevMask != Integer.MIN_VALUE && (prevMask & MirrlyNetworkCapabilityPolicy.MASK_CONNECTED) != 0;
        boolean vpnToggled = MirrlyNetworkCapabilityPolicy.didVpnToggleWhileOnline(prevMask, netMask);
        boolean onlineInterfaceSwitched = wasOnline && connected
                && (prevMask != netMask
                || (prevHandle != Long.MIN_VALUE && netHandle != prevHandle)
                || (!TextUtils.isEmpty(prevKey) && !TextUtils.equals(prevKey, netKey)));
        try {
            long nativeGen = nativeOnNetworkStateChanged(connected, isWifi, isCellular);
            pushNetworkProfileJsonSafe(ctx, caps, connected, isWifi, isCellular, netMask, Math.max(1L, nativeGen));
            if (vpnToggled || onlineInterfaceSwitched) {
                nativeSoftReconnect();
            }
            if (connected) {
                if (ApplicationLoader.isScreenOn) {
                    warmupWsPoolSafe();
                }
                if (MirrlyConfig.autoPilotMode == 1 && engineStarted) {
                    triggerAutoPilotAsync(false);
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static void pushNetworkProfileJsonSafe(
            Context ctx,
            @Nullable NetworkCapabilities caps,
            boolean connected,
            boolean isWifi,
            boolean isCellular,
            int netMask,
            long generation
    ) {
        try {
            boolean validated = connected;
            boolean suspended = !connected;
            boolean metered = isCellular;
            boolean roaming = false;
            boolean congested = false;
            int downKbps = 0;
            int upKbps = 0;
            if (caps != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                validated = connected && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                boolean isVpn = (netMask & MirrlyNetworkCapabilityPolicy.MASK_VPN) != 0;
                boolean hasNotSuspended = Build.VERSION.SDK_INT < Build.VERSION_CODES.P
                        || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED);
                suspended = !connected || !MirrlyNetworkCapabilityPolicy.isEffectivelyNotSuspended(Build.VERSION.SDK_INT, hasNotSuspended, isVpn);
                metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    roaming = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING);
                    congested = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED);
                }
                downKbps = Math.max(0, caps.getLinkDownstreamBandwidthKbps());
                upKbps = Math.max(0, caps.getLinkUpstreamBandwidthKbps());
            } else if (ctx != null) {
                try {
                    ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                    if (cm != null) {
                        metered = cm.isActiveNetworkMetered();
                        NetworkInfo info = cm.getActiveNetworkInfo();
                        if (info != null) {
                            roaming = info.isRoaming();
                        }
                    }
                } catch (Throwable ignore) {
                }
            }
            String transport;
            if (!connected) {
                transport = "NONE";
            } else if (isCellular) {
                transport = "CELLULAR";
            } else if (isWifi) {
                transport = "WIFI";
            } else if ((netMask & MirrlyNetworkCapabilityPolicy.MASK_VPN) != 0) {
                transport = "VPN";
            } else {
                transport = "OTHER";
            }
            boolean screenOn = ApplicationLoader.isScreenOn;
            boolean powerSave = readEffectivePowerSaveMode();
            String powerMode = powerSave ? "POWER_SAVE" : (!screenOn ? "SCREEN_OFF" : "ACTIVE");

            org.json.JSONObject json = new org.json.JSONObject();
            json.put("schema_version", 1);
            json.put("generation", generation);
            json.put("validated", validated);
            json.put("suspended", suspended);
            json.put("metered", metered);
            json.put("roaming", roaming);
            json.put("congested", congested);
            json.put("transport", transport);
            json.put("cellular", isCellular);
            json.put("wifi", isWifi);
            json.put("estimated_down_kbps", downKbps);
            json.put("estimated_up_kbps", upKbps);
            json.put("screen_on", screenOn);
            json.put("power_save_mode", powerSave);
            json.put("power_mode", powerMode);
            json.put("happy_eyeballs_delay_ms", Math.max(0, MirrlyConfig.happyEyeballsDelayMs));
            json.put("ip_family_preference", TextUtils.isEmpty(MirrlyConfig.ipFamilyPreference) ? "DUAL_STACK" : MirrlyConfig.ipFamilyPreference);
            json.put("websocket_keep_alive_seconds", Math.max(15, Math.min(120, MirrlyConfig.websocketKeepAliveSeconds)));
            nativeSetNetworkProfileJson(json.toString());
        } catch (UnsatisfiedLinkError ignore) {
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static void warmupWsPoolSafe() {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeWarmupWsPool();
        } catch (UnsatisfiedLinkError ignore) {
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static boolean readEffectivePowerSaveMode() {
        boolean sysPowerSave = false;
        try {
            if (ApplicationLoader.applicationContext != null) {
                android.os.PowerManager pm = (android.os.PowerManager) ApplicationLoader.applicationContext.getSystemService(Context.POWER_SERVICE);
                if (pm != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                    sysPowerSave = pm.isPowerSaveMode();
                }
            }
        } catch (Throwable ignored) {
        }
        return sysPowerSave || MirrlyPowerPolicy.isAutoEcoActive();
    }

    private static void notifyScreenState(boolean screenOn, boolean powerSave) {
        if (!libraryLoaded) {
            return;
        }
        int stateMask = (screenOn ? 1 : 0) | (powerSave ? 2 : 0);
        if (stateMask == lastNotifiedScreenState) {
            return;
        }
        lastNotifiedScreenState = stateMask;
        try {
            nativeOnScreenStateChanged(screenOn, powerSave);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void syncPowerState() {
        if (!libraryLoaded) {
            return;
        }
        notifyScreenState(ApplicationLoader.isScreenOn, readEffectivePowerSaveMode());
    }

    public static void notifyScreenWake() {
        notifyScreenState(true, readEffectivePowerSaveMode());
        if (libraryLoaded) {
            try {
                nativeOnScreenWake();
            } catch (UnsatisfiedLinkError ignore) {
            } catch (Throwable t) {
                FileLog.e(t);
            }
            if (isNetworkAvailableForProxy()) {
                warmupWsPoolSafe();
            }
        }
    }

    public static void notifyScreenSleep(boolean powerSave) {
        notifyScreenState(false, powerSave || MirrlyPowerPolicy.isAutoEcoActive());
    }

    public static void notifyScreenSleep() {
        notifyScreenState(false, readEffectivePowerSaveMode());
    }

    public static int startBenchmark(String configJson) {
        if (!libraryLoaded) {
            return -1;
        }
        try {
            return nativeStartBenchmark(configJson != null ? configJson : "{}");
        } catch (Throwable t) {
            FileLog.e(t);
            return -1;
        }
    }

    public static String getBenchmarkStatusJson() {
        if (!libraryLoaded) {
            return "{\"state\":\"error\",\"error\":\"mirrlyengine not loaded\"}";
        }
        try {
            String json = nativeGetBenchmarkStatusJson();
            return json != null ? json : "{}";
        } catch (Throwable t) {
            FileLog.e(t);
            return "{}";
        }
    }

    public static void stopBenchmark() {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeStopBenchmark();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void setAutoPilotEnabled(boolean enabled) {
        setAutoPilotMode(enabled ? 1 : 0);
    }

    public static void setAutoPilotMode(int mode) {
        if (!libraryLoaded) {
            return;
        }
        int clamped = Math.max(0, Math.min(2, mode));
        try {
            nativeSetAutoPilotMode(clamped);
        } catch (UnsatisfiedLinkError e) {
            try {
                nativeSetAutoPilotEnabled(clamped == 1);
            } catch (Throwable ignore) {
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        if (clamped == 1 && engineStarted && isNetworkAvailableForProxy()) {
            triggerAutoPilotAsync(false);
        }
    }

    public static int getAutoPilotMode() {
        if (!libraryLoaded) {
            return MirrlyConfig.autoPilotMode;
        }
        try {
            return Math.max(0, Math.min(2, nativeGetAutoPilotMode()));
        } catch (UnsatisfiedLinkError e) {
            try {
                return nativeIsAutoPilotEnabled() ? 1 : 0;
            } catch (Throwable ignore) {
                return MirrlyConfig.autoPilotMode;
            }
        } catch (Throwable t) {
            return MirrlyConfig.autoPilotMode;
        }
    }

    public static String getEngineSettingsSchemaJson() {
        if (!libraryLoaded) {
            return "{}";
        }
        try {
            String json = nativeGetEngineSettingsSchemaJson();
            return json != null ? json : "{}";
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static String getEngineSettingsJson() {
        if (!libraryLoaded) {
            return "{}";
        }
        try {
            String json = nativeGetEngineSettingsJson();
            return json != null ? json : "{}";
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static int applyEngineSettingsJson(String json) {
        if (!libraryLoaded || TextUtils.isEmpty(json)) {
            return -1;
        }
        try {
            return nativeApplyEngineSettingsJson(json);
        } catch (Throwable t) {
            FileLog.e(t);
            return -1;
        }
    }

    public static String getAutoCalibrationStatusJson() {
        if (!libraryLoaded) {
            return "{\"enabled\":true,\"state\":\"idle\",\"phase\":\"idle\",\"progress_percent\":0}";
        }
        try {
            String json = nativeGetAutoCalibrationStatusJson();
            return json != null ? json : "{}";
        } catch (Throwable t) {
            FileLog.e(t);
            return "{}";
        }
    }

    public static void cancelAutoCalibration() {
        autoCalibrationSeq.incrementAndGet();
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeCancelAutoCalibration();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void resetAutoCalibrationCache() {
        autoCalibrationSeq.incrementAndGet();
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeCancelAutoCalibration();
            nativeResetAutoCalibrationCache();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void triggerAutoPilotAsync(boolean forceRecalibrate) {
        final long seq = autoCalibrationSeq.incrementAndGet();
        AUTO_PILOT_QUEUE.postRunnable(() -> {
            if (autoCalibrationSeq.get() != seq) {
                return;
            }
            MirrlyConfig.load();
            if (MirrlyConfig.autoPilotMode != 1) {
                return;
            }
            synchronized (ENGINE_LOCK) {
                if (!ensureLibraryAndBaseConfigLocked()) {
                    return;
                }
            }
            runAutoPilotCalibrationBackground(forceRecalibrate, seq);
        });
    }

    public static void applyExtendedAutoPilotParams() {
        ENGINE_CONTROL_QUEUE.postRunnable(() -> {
            if (!libraryLoaded) {
                return;
            }
            applyExtendedAutoPilotParamsLocked();
        });
    }

    private static void applyExtendedAutoPilotParamsLocked() {
        if (!libraryLoaded) {
            return;
        }
        try {
            nativeSetPoolSize(MirrlyConfig.mtprotoPoolSize);
            nativeSetSocketBufferSizes(MirrlyConfig.socketRecvBuf, MirrlyConfig.socketSendBuf);
            nativeSetMaxSocketBufferCeiling(MirrlyConfig.socketBufferCeiling);
            nativeSetTcpNoDelay(MirrlyConfig.tcpNodelay);
            nativeSetTlsRecordPaddingEnabled(MirrlyConfig.tlsRecordPadding);
            nativeSetDialThrottlingEnabled(MirrlyConfig.dialThrottling);
            String worker = (MirrlyConfig.cfProxyEnabled && MirrlyConfig.workerDomain != null)
                    ? MirrlyConfig.workerDomain.trim()
                    : "";
            nativeSetSocks5UplinkMode(TextUtils.isEmpty(worker) ? 1 : 0);
            nativeSetSocks5Optimistic(MirrlyConfig.socks5Optimistic);
            nativeSetTlsSplitOptions(MirrlyConfig.tlsSplitMode, MirrlyConfig.tlsSplitDelayMs, MirrlyConfig.tlsRecordFragment);
            nativeSetTcpMss(MirrlyConfig.tcpMssBytes);
            nativeSetDohMode(MirrlyConfig.dohMode);
            nativeSetZombiePoolMaxAgeSecs(MirrlyConfig.zombiePoolMaxAgeSecs);
            nativeSetBatteryQoSLevel(MirrlyConfig.adaptiveQos ? MirrlyConfig.qosLevel : 0);
            if (MirrlyConfig.deviceTempTenthsC > 0 || MirrlyConfig.currentDrawMa > 0 || MirrlyConfig.heatRateTenthsPerMin != 0) {
                nativeSetDevicePowerTelemetry(
                        MirrlyConfig.qosLevel >= 2 ? 3 : (MirrlyConfig.qosLevel == 1 ? 2 : 0),
                        MirrlyConfig.deviceTempTenthsC,
                        MirrlyConfig.currentDrawMa,
                        MirrlyConfig.heatRateTenthsPerMin,
                        false
                );
            }
            if (!TextUtils.isEmpty(MirrlyConfig.tlsFingerprint)) {
                nativeSetTlsFingerprintProfile(MirrlyConfig.tlsFingerprint);
            }
        } catch (UnsatisfiedLinkError ignore) {
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void applyBatteryQoSAndTelemetry(
            int qosLevel,
            int thermalStatus,
            int tempTenthsC,
            int currentNowMa,
            int heatRateTenthsPerMin,
            boolean isCharging
    ) {
        ENGINE_CONTROL_QUEUE.postRunnable(() -> {
            if (!libraryLoaded) {
                return;
            }
            try {
                nativeSetDevicePowerTelemetry(thermalStatus, tempTenthsC, currentNowMa, heatRateTenthsPerMin, isCharging);
                nativeSetBatteryQoSLevel(MirrlyConfig.adaptiveQos ? Math.max(0, Math.min(2, qosLevel)) : 0);
            } catch (UnsatisfiedLinkError ignore) {
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private static void runAutoPilotCalibrationBackground(boolean forceRecalibrate, long seq) {
        try {
            if (autoCalibrationSeq.get() != seq || MirrlyConfig.autoPilotMode != 1) {
                return;
            }
            if (ApplicationLoader.applicationContext != null && ApplicationLoader.applicationContext.getCacheDir() != null) {
                nativeSetCfProxyCacheDir(ApplicationLoader.applicationContext.getCacheDir().getAbsolutePath());
            }
            try {
                nativeSetAutoPilotMode(1);
            } catch (UnsatisfiedLinkError e) {
                nativeSetAutoPilotEnabled(true);
            }
            String worker = (MirrlyConfig.cfProxyEnabled && MirrlyConfig.workerDomain != null)
                    ? MirrlyConfig.workerDomain.trim()
                    : "";
            nativeSetSocks5UplinkMode(TextUtils.isEmpty(worker) ? 1 : 0);
            nativeSetCfProxyConfig(worker, "");
            MirrlyNetworkIdentityHelper.Identity id = MirrlyNetworkIdentityHelper.resolve(ApplicationLoader.applicationContext);
            MirrlyThermalQosMonitor.sampleQuickIfDue(ApplicationLoader.applicationContext, 0L);
            String mode = isMtprotoPreferredOrSelectedInternal(false) ? "mtproto" : "socks5";
            FileLog.d("MirrlyEngineAutoPilot: startAutoCalibration background key=" + id.key + " mode=" + mode + " force=" + forceRecalibrate);
            int rc = nativeStartAutoCalibration(id.key, mode, forceRecalibrate, 45000);
            FileLog.d("MirrlyEngineAutoPilot: nativeStartAutoCalibration rc=" + rc);
            String json = nativeGetAutoCalibrationStatusJson();
            if (rc == 0) {
                long deadline = android.os.SystemClock.elapsedRealtime() + 46000L;
                while (android.os.SystemClock.elapsedRealtime() < deadline) {
                    if (autoCalibrationSeq.get() != seq || MirrlyConfig.autoPilotMode != 1) {
                        return;
                    }
                    MirrlyThermalQosMonitor.sampleQuickIfDue(ApplicationLoader.applicationContext, 4000L);
                    json = nativeGetAutoCalibrationStatusJson();
                    org.telegram.messenger.AndroidUtilities.runOnUIThread(() ->
                            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
                    );
                    if (json == null || !json.contains("\"state\":\"running\"")) {
                        break;
                    }
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            if (autoCalibrationSeq.get() != seq || MirrlyConfig.autoPilotMode != 1) {
                return;
            }
            FileLog.d("MirrlyEngineAutoPilot: background finished status=" + (json != null ? json.length() : 0) + " bytes");
            MirrlyConfig.applyCalibratedProfileJson(json);
            if (!TextUtils.isEmpty(json) && !json.contains("\"state\":\"cached_ready\"") && !json.contains("\"state\":\"idle\"")) {
                ENGINE_CONTROL_QUEUE.postRunnable(() -> {
                    if (!libraryLoaded || !engineStarted) {
                        return;
                    }
                    applyExtendedAutoPilotParamsLocked();
                    try {
                        nativeSoftReconnect();
                    } catch (Throwable ignore) {
                    }
                    warmupWsPoolSafe();
                    try {
                        ConnectionsManager.getInstance(org.telegram.messenger.UserConfig.selectedAccount).resumeNetworkMaybe();
                    } catch (Throwable ignore) {
                    }
                });
            }
        } catch (Throwable t) {
            FileLog.e("MirrlyEngine Auto-Pilot calibration error", t);
        }
    }

    public static native String nativeStartSocks5(String ip, int port);
    public static native String nativeStartMtproto(String ip, int port, String secretHex, String upstreamConfig);
    public static native void nativeStopProxy();
    public static native void nativeStopSocks5();
    public static native void nativeStopMtproto();
    public static native void nativeSoftReconnect();
    public static native String nativeGetStatsJson();
    public static native String nativeGenerateSecret(String domain);
    public static native int nativeSetSecret(String secretHex);
    public static native long nativeOnNetworkStateChanged(boolean connected, boolean isWifi, boolean isCellular);
    public static native int nativeSetNetworkProfileJson(String profileJson);
    public static native void nativeWarmupWsPool();
    public static native void nativeOnScreenWake();
    public static native void nativeOnScreenStateChanged(boolean screenOn, boolean powerSave);
    public static native void nativeSetVerboseLogging(boolean enabled);
    public static native void nativeSetCfProxyConfig(String domain, String secret);
    public static native void nativeSetTlsEnabled(boolean enabled);
    public static native boolean nativeIsTlsEnabled();
    public static native void nativeSetTlsClientHelloSplit(boolean enabled);
    public static native int nativeSetTlsFingerprintProfile(String profile);
    public static native void nativeResetNetworkSockets();
    public static native void nativeSetFlowsealPerDcEnabled(boolean enabled);
    public static native boolean nativeIsFlowsealPerDcEnabled();
    public static native boolean nativeSetFlowsealDcDomain(int dcId, int isMedia, String domain);
    public static native boolean nativeSetFlowsealDcDomainsJson(String json);
    public static native void nativeClearFlowsealDcDomains();
    public static native String nativeGetFlowsealDcConfigJson();
    public static native void nativeSetTlsSplitAllDomainsEnabled(boolean enabled);
    public static native boolean nativeIsTlsSplitAllDomainsEnabled();
    public static native void nativeSetWsHttpFallbackEnabled(boolean enabled);
    public static native boolean nativeIsWsHttpFallbackEnabled();
    public static native void nativeSetMediaGatewayMode(int mode);
    public static native int nativeGetMediaGatewayMode();
    public static native void nativeSetSocks5SafeMediaHandshakeEnabled(boolean enabled);
    public static native boolean nativeIsSocks5SafeMediaHandshakeEnabled();
    public static native void nativeSetMediaCdnStripeEnabled(boolean enabled);
    public static native boolean nativeIsMediaCdnStripeEnabled();
    public static native int nativeStartBenchmark(String configJson);
    public static native String nativeGetBenchmarkStatusJson();
    public static native void nativeStopBenchmark();
    public static native void nativeSetCfProxyCacheDir(String cacheDir);
    public static native void nativeSetAutoPilotEnabled(boolean enabled);
    public static native boolean nativeIsAutoPilotEnabled();
    public static native void nativeSetAutoPilotMode(int mode);
    public static native int nativeGetAutoPilotMode();
    public static native String nativeGetEngineSettingsSchemaJson();
    public static native String nativeGetEngineSettingsJson();
    public static native int nativeApplyEngineSettingsJson(String json);
    public static native int nativeStartAutoCalibration(String networkKey, String localMode, boolean forceRecalibrate, int timeoutMs);
    public static native void nativeCancelAutoCalibration();
    public static native String nativeGetAutoCalibrationStatusJson();
    public static native void nativeResetAutoCalibrationCache();
    public static native int nativeSetPoolSize(int size);
    public static native int nativeSetSocketBufferSizes(int recvSize, int sendSize);
    public static native int nativeSetMaxSocketBufferCeiling(int ceiling);
    public static native void nativeSetTcpNoDelay(boolean enabled);
    public static native void nativeSetTlsRecordPaddingEnabled(boolean enabled);
    public static native void nativeSetDialThrottlingEnabled(boolean enabled);
    public static native void nativeSetSocks5Optimistic(boolean enabled);
    public static native void nativeSetSocks5UplinkMode(int mode);
    public static native int nativeSetRuntimeWorkerThreads(int threads);
    public static native void nativeSetTlsSplitOptions(String mode, int delayMs, boolean recordFragment);
    public static native void nativeSetTcpMss(int mssBytes);
    public static native void nativeSetDohMode(String mode);
    public static native void nativeSetZombiePoolMaxAgeSecs(int secs);
    public static native void nativeSetBatteryQoSLevel(int level);
    public static native void nativeSetDevicePowerTelemetry(int thermalStatus, int tempTenthsC, int currentNowMa, int heatRateTenthsPerMin, boolean isCharging);
}
