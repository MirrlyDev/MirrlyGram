package org.telegram.messenger.mirrly.voip;

import android.os.SystemClock;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Checks live latency ONLY for the curated shortlist of verified Edge clusters (max 5),
 * mirroring MirrlyDatacenterController (DC1-DC5) without ever pinging the raw pool
 * or switching the locked sticky cluster.
 */
public final class MirrlyCallNodesController {

    public static final long CACHE_TTL_MS = 3L * 60L * 1000L;
    public static final long HIGH_LATENCY_THRESHOLD_MS = 260L;
    private static final int CONNECT_TIMEOUT_MS = 2200;

    private static final ExecutorService CHECK_EXECUTOR = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "MirrlyCallNodePing");
        t.setDaemon(true);
        return t;
    });

    private static final AtomicInteger activeChecks = new AtomicInteger(0);

    private MirrlyCallNodesController() {
    }

    public static boolean isAnyChecking() {
        if (activeChecks.get() > 0) {
            return true;
        }
        List<VoipVlessServer> list = VoipSubscriptionManager.getCuratedServers();
        for (VoipVlessServer s : list) {
            if (s.checking) {
                return true;
            }
        }
        return false;
    }

    public static void invalidateCache() {
        List<VoipVlessServer> list = VoipSubscriptionManager.getCuratedServers();
        for (VoipVlessServer s : list) {
            s.generation++;
            s.checking = false;
            s.availableCheckTime = 0;
        }
    }

    public static void checkAll(boolean force) {
        Utilities.globalQueue.postRunnable(() -> {
            List<VoipVlessServer> curated = VoipSubscriptionManager.getCuratedServers();
            if (curated.isEmpty()) {
                VoipProxyController.prewarmAsync(ApplicationLoader.applicationContext);
                return;
            }
            for (VoipVlessServer server : curated) {
                scheduleNodeCheckInternal(server, force);
            }
        });
    }

    public static void checkNode(String nodeId, boolean force) {
        if (TextUtils.isEmpty(nodeId)) {
            return;
        }
        VoipVlessServer server = VoipSubscriptionManager.getServerById(nodeId);
        if (server == null) {
            return;
        }
        scheduleNodeCheckInternal(server, force);
    }

    private static void scheduleNodeCheckInternal(final VoipVlessServer server, boolean force) {
        if (server == null || server.checking) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!force && server.availableCheckTime > 0 && (now - server.availableCheckTime) < CACHE_TTL_MS && server.pingMs > 0) {
            return;
        }
        server.checking = true;
        final long expectedGeneration = ++server.generation;
        activeChecks.incrementAndGet();
        if (force) {
            AndroidUtilities.runOnUIThread(() ->
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyVoipNodesCheckDone, server.id)
            );
        }

        CHECK_EXECUTOR.execute(() -> {
            long measuredPing = -2L;
            try {
                VoipVlessServer running = VoipProxyController.getActiveRunningServer();
                if (running != null && server.id.equals(running.id) && VoipProxyController.isRunning()) {
                    if (running.pingMs > 0) {
                        measuredPing = running.pingMs;
                    } else {
                        long udpRtt = VoipProxyController.measureActivePortUdpRttMs();
                        if (udpRtt > 0) {
                            measuredPing = udpRtt;
                        }
                    }
                }
                if (measuredPing <= 0 && server.isUdpNativeProtocol()) {
                    if (!server.e2eFailed && server.pingMs > 0) {
                        measuredPing = server.pingMs;
                    }
                }
                if (measuredPing <= 0 && !server.isUdpNativeProtocol()) {
                    long start1 = SystemClock.elapsedRealtime();
                    try (Socket sock = new Socket()) {
                        sock.setTcpNoDelay(true);
                        sock.connect(new InetSocketAddress(server.host, server.port), CONNECT_TIMEOUT_MS);
                        measuredPing = Math.max(1L, SystemClock.elapsedRealtime() - start1);
                    }
                    if (measuredPing > HIGH_LATENCY_THRESHOLD_MS) {
                        long start2 = SystemClock.elapsedRealtime();
                        try (Socket sock2 = new Socket()) {
                            sock2.setTcpNoDelay(true);
                            sock2.connect(new InetSocketAddress(server.host, server.port), CONNECT_TIMEOUT_MS);
                            long rtt2 = Math.max(1L, SystemClock.elapsedRealtime() - start2);
                            measuredPing = Math.min(measuredPing, rtt2);
                        } catch (Throwable ignore) {
                        }
                    }
                }
            } catch (Throwable t) {
                measuredPing = -2L;
            }

            final long finalPing = measuredPing;
            int remaining = activeChecks.decrementAndGet();
            if (remaining <= 0) {
                VoipSubscriptionManager.saveCache();
            }

            AndroidUtilities.runOnUIThread(() -> {
                if (server.generation != expectedGeneration) {
                    return;
                }
                server.availableCheckTime = SystemClock.elapsedRealtime();
                server.checking = false;
                if (finalPing > 0) {
                    server.pingMs = finalPing;
                    if (server.isFailed()) {
                        server.e2eFailed = false;
                        server.failedAt = 0;
                    }
                } else if (server.pingMs > 0 && !server.e2eFailed) {
                    // Retain valid ping on temporary single probe glitch
                } else {
                    server.pingMs = -2L;
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyVoipNodesCheckDone, server.id);
            });
        });
    }
}
