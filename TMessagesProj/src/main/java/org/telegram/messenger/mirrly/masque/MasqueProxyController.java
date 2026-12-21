package org.telegram.messenger.mirrly.masque;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyConfig;

import java.util.Locale;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Coordinates the isolated MASQUE Connect-IP SOCKS5/HTTP proxy engine lifecycle,
 * automatic anonymous device enrollment, physical network handoffs, and reference-counted
 * call / Mini App leases without requiring Android VpnService.
 */
public final class MasqueProxyController {

    private static final long CALL_ACQUIRE_BG_TIMEOUT_MS = 10_000L;
    private static final long CALL_ACQUIRE_UI_TIMEOUT_MS = 1_600L;
    private static final long CALL_PREPARE_WINDOW_MS = 25_000L;
    private static final long NATIVE_READY_WAIT_MS = 21_000L;
    private static final long STATUS_POLL_INTERVAL_MS = 650L;
    private static final long TRIGGER_RECONNECT_COALESCE_WINDOW_MS = 4_000L;
    private static final long NETWORK_HANDOVER_DEBOUNCE_MS = 650L;

    public interface StateListener {
        void onMasqueStateChanged();
    }

    private static final MasqueProxyController INSTANCE = new MasqueProxyController();

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MirrlyMasqueCtrl");
        t.setDaemon(true);
        return t;
    });
    private final Object lifecycleLock = new Object();
    private final Object regLock = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<StateListener> listeners = new CopyOnWriteArraySet<>();
    private final AtomicInteger activeCallLeases = new AtomicInteger(0);
    private final AtomicInteger pendingDestructiveTransitions = new AtomicInteger(0);
    private final AtomicInteger autoRecoveryFailures = new AtomicInteger(0);
    private final AtomicLong idleScheduleSeq = new AtomicLong(0L);
    private final AtomicLong recoveryScheduleSeq = new AtomicLong(0L);
    private final AtomicLong networkReconnectSeq = new AtomicLong(0L);
    private final AtomicBoolean statusPolling = new AtomicBoolean(false);

    private volatile @Nullable Context appContext;
    private volatile @Nullable MasquePhysicalNetworkMonitor networkMonitor;
    private volatile int socksPort;
    private volatile int httpPort;
    private volatile @NonNull String lastObservedPhase = "";
    private volatile @NonNull String lastObservedTransport = "";
    private volatile @NonNull String lastObservedError = "";
    private volatile boolean miniAppsLeaseActive;

    private volatile boolean registering;
    private volatile int regPercent;
    private volatile @NonNull String regStage = "";
    private volatile @NonNull String regError = "";
    private volatile @Nullable CountDownLatch activeRegLatch;
    private volatile boolean lastObservedSystemVpn;
    private volatile boolean appInForeground = !ApplicationLoader.mainInterfacePaused;
    private volatile long callPrepareDeadlineMs;
    private volatile long lastHealthyReadyElapsedMs;
    private volatile boolean pendingNetworkHandoverReconnect;
    private volatile @Nullable Runnable pendingIdleStopRunnable;
    private volatile @Nullable Runnable pendingPrepareExpiryRunnable;
    private volatile @Nullable Runnable pendingAutoRecoveryRunnable;
    private volatile @Nullable Runnable pendingNetworkReconnectRunnable;
    private static final AtomicBoolean identityWarmupQueued = new AtomicBoolean(false);

    private void onPrepareWindowElapsed() {
        if (!isCallPrepareActive() && !shouldStayAlive()) {
            scheduleIdleShutdownIfUnused();
        }
    }

    private final Runnable statusPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!statusPolling.get()) {
                return;
            }
            org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
                if (!statusPolling.get()) {
                    return;
                }
                MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
                boolean changed = false;
                if (st.socksPort > 0 && st.socksPort != socksPort) {
                    socksPort = st.socksPort;
                    changed = true;
                }
                if (st.httpPort > 0 && st.httpPort != httpPort) {
                    httpPort = st.httpPort;
                    changed = true;
                }
                if (!TextUtils.equals(st.phase, lastObservedPhase)) {
                    lastObservedPhase = st.phase;
                    changed = true;
                }
                if (!TextUtils.equals(st.transport, lastObservedTransport)) {
                    lastObservedTransport = st.transport;
                    changed = true;
                }
                if (!TextUtils.equals(st.errorCode, lastObservedError)) {
                    lastObservedError = st.errorCode;
                    changed = true;
                }
                if (changed) {
                    String logMsg = "status phase=" + st.phase
                            + " transport=" + st.transport
                            + " family=" + st.endpointFamily
                            + " v4=" + st.ipv4Available
                            + " v6=" + st.ipv6Available
                            + " socks=" + st.socksPort
                            + " tx=" + st.txBytes
                            + " rx=" + st.rxBytes
                            + " reconnects=" + st.reconnectCount
                            + " err=" + st.errorCode;
                    android.util.Log.i("MasqueProxy", logMsg);
                    if (org.telegram.messenger.BuildVars.LOGS_ENABLED) {
                        FileLog.d("MasqueProxy: " + logMsg);
                    }
                }
                if (st.isReady()) {
                    lastHealthyReadyElapsedMs = SystemClock.elapsedRealtime();
                    pendingNetworkHandoverReconnect = false;
                    autoRecoveryFailures.set(0);
                    cancelAutoRecovery();
                }
                if (!st.hasLiveSession() && !st.isConnectingOrReconnecting()) {
                    if (socksPort != 0 || httpPort != 0) {
                        socksPort = 0;
                        httpPort = 0;
                        changed = true;
                    }
                    statusPolling.set(false);
                    Context ctx = resolveContext(null);
                    if (ctx != null && MasqueLifecyclePolicy.shouldAutoRecoverAfterUnexpectedStop(
                            shouldStayAlive(),
                            MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx),
                            pendingDestructiveTransitions.get(),
                            st.phase,
                            st.socksPort
                    )) {
                        scheduleAutoRecovery(ctx, "session_ended_" + st.phase, null);
                    }
                }
                if (changed) {
                    notifyStateChanged();
                }
                if (statusPolling.get()) {
                    mainHandler.postDelayed(statusPollRunnable, STATUS_POLL_INTERVAL_MS);
                }
            });
        }
    };

    private MasqueProxyController() {
    }

    public static void init(@Nullable Context context) {
        INSTANCE.ensureContext(context);
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx == null) {
                return;
            }
            // Warm up Keystore decrypt cache off UI thread.
            boolean hasId = MasqueIdentityStore.hasIdentity(ctx);
            INSTANCE.lastObservedSystemVpn = MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx);
            boolean anyBypassEnabled = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
            if (!INSTANCE.lastObservedSystemVpn && anyBypassEnabled) {
                INSTANCE.ensureNetworkMonitorStartedLocked(ctx);
            }
            if (!INSTANCE.lastObservedSystemVpn
                    && anyBypassEnabled
                    && MirrlyConfig.isMasqueAlwaysActive()
                    && hasId) {
                INSTANCE.ensureStartedLocked(ctx);
            }
        });
    }

    public static void prewarmAsync(@Nullable Context context) {
        init(context);
    }

    public static void prewarmForCallAsync(@Nullable Context context) {
        if (!MirrlyConfig.isMasquePrewarmOnCall()) {
            return;
        }
        prepareForCallWithReconnectAsync(context);
    }

    public static void onAppForegroundChanged(boolean foreground) {
        INSTANCE.appInForeground = foreground;
        if (!foreground) {
            INSTANCE.scheduleIdleShutdownIfUnused();
            return;
        }
        INSTANCE.cancelIdleShutdown();
        INSTANCE.autoRecoveryFailures.set(0);
        if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
            return;
        }
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(null);
            if (ctx == null || MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                return;
            }
            INSTANCE.ensureNetworkMonitorStartedLocked(ctx);
            if (INSTANCE.shouldStayAlive() && MasqueIdentityStore.hasIdentity(ctx)) {
                INSTANCE.ensureStartedLocked(ctx);
            }
        });
    }

    public static void prepareForActiveCallAsync(@Nullable Context context) {
        prepareForCallWithReconnectAsync(context);
    }

    public static void prepareForCallWithReconnectAsync(@Nullable Context context) {
        INSTANCE.ensureContext(context);
        if (!MirrlyConfig.isVoipProxyEffective() || !MasqueNativeEngine.isLibraryLoaded()) {
            return;
        }
        INSTANCE.markCallPreparing(CALL_PREPARE_WINDOW_MS);
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx != null && !MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                INSTANCE.ensureFreshSessionLocked(
                        ctx,
                        true,
                        MirrlyConfig.isMasquePrewarmOnCall(),
                        false,
                        "call_trigger"
                );
            }
        });
    }

    public static void onVideoCallActivatedAsync(@Nullable Context context) {
        INSTANCE.ensureContext(context);
        if (!MirrlyConfig.isVoipProxyEffective() || !MasqueNativeEngine.isLibraryLoaded()) {
            return;
        }
        INSTANCE.markCallPreparing(CALL_PREPARE_WINDOW_MS);
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx != null && !MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                boolean preservePort = INSTANCE.activeCallLeases.get() > 0;
                INSTANCE.ensureFreshSessionLocked(
                        ctx,
                        true,
                        MirrlyConfig.isMasquePrewarmOnCall(),
                        preservePort,
                        "video_call_trigger"
                );
            }
        });
    }

    public static boolean needsPreparationBeforeCallStart() {
        if (!MirrlyConfig.isVoipProxyEffective() || !MasqueNativeEngine.isLibraryLoaded()) {
            return false;
        }
        if (INSTANCE.pendingDestructiveTransitions.get() > 0) {
            return true;
        }
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        boolean ready = st.isReady();
        if (!MirrlyConfig.isMasquePrewarmOnCall()) {
            return !ready || INSTANCE.pendingNetworkHandoverReconnect;
        }
        long elapsed = ready && INSTANCE.lastHealthyReadyElapsedMs > 0L
                ? Math.max(0L, SystemClock.elapsedRealtime() - INSTANCE.lastHealthyReadyElapsedMs)
                : -1L;
        return MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                false,
                ready,
                elapsed,
                TRIGGER_RECONNECT_COALESCE_WINDOW_MS,
                INSTANCE.pendingNetworkHandoverReconnect
        );
    }

    public static void cancelCallPreparation() {
        INSTANCE.clearCallPreparing();
        INSTANCE.scheduleIdleShutdownIfUnused();
    }

    public static void warmupIdentityAsync(@Nullable Context context) {
        INSTANCE.ensureContext(context);
        if (MasqueIdentityStore.isCacheLoaded() || !identityWarmupQueued.compareAndSet(false, true)) {
            return;
        }
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
            try {
                Context ctx = INSTANCE.resolveContext(context);
                if (ctx != null) {
                    MasqueIdentityStore.loadSummary(ctx);
                    INSTANCE.notifyStateChanged();
                }
            } finally {
                identityWarmupQueued.set(false);
            }
        });
    }

    public static void checkNeedsLaunchSetupAsync(@Nullable Context context, @NonNull Runnable onShouldPrompt) {
        INSTANCE.ensureContext(context);
        org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx == null) {
                return;
            }
            MirrlyConfig.load();
            if (MirrlyConfig.isMasqueSetupDismissed()) {
                return;
            }
            if (!MirrlyConfig.isVoipProxyEffective() && !MirrlyConfig.isMiniAppsProxyEffective()) {
                return;
            }
            if (!MasqueIdentityStore.hasIdentity(ctx)) {
                AndroidUtilities.runOnUIThread(onShouldPrompt, 450);
            }
        });
    }

    public static void ensureReadyForCallAsync(
            @Nullable Context context,
            @NonNull Utilities.Callback<Boolean> callback
    ) {
        if (!MirrlyConfig.isVoipProxyEffective() || !MasqueNativeEngine.isLibraryLoaded()) {
            AndroidUtilities.runOnUIThread(() -> callback.run(false));
            return;
        }
        Context ctx = INSTANCE.resolveContext(context);
        if (ctx == null || MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
            AndroidUtilities.runOnUIThread(() -> callback.run(false));
            return;
        }
        INSTANCE.ensureContext(ctx);
        INSTANCE.markCallPreparing(CALL_PREPARE_WINDOW_MS);
        if (!needsPreparationBeforeCallStart()) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                callback.run(true);
            } else {
                AndroidUtilities.runOnUIThread(() -> callback.run(true));
            }
            return;
        }
        INSTANCE.executor.execute(() -> {
            if (MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                INSTANCE.clearCallPreparing();
                INSTANCE.scheduleIdleShutdownIfUnused();
                AndroidUtilities.runOnUIThread(() -> callback.run(false));
                return;
            }
            INSTANCE.ensureFreshSessionLocked(
                    ctx,
                    true,
                    MirrlyConfig.isMasquePrewarmOnCall(),
                    false,
                    "call_ready_gate"
            );
            boolean ready = isRunning();
            if (!ready) {
                INSTANCE.clearCallPreparing();
                INSTANCE.scheduleIdleShutdownIfUnused();
            }
            AndroidUtilities.runOnUIThread(() -> callback.run(ready));
        });
    }

    public static boolean acquireForCall(@Nullable Context context) {
        if (!MirrlyConfig.isVoipProxyEffective()) {
            return false;
        }
        Context ctx = INSTANCE.resolveContext(context);
        if (ctx == null || MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
            return false;
        }
        INSTANCE.ensureContext(ctx);
        INSTANCE.cancelIdleShutdown();
        INSTANCE.activeCallLeases.incrementAndGet();
        INSTANCE.clearCallPreparing();
        boolean acquired = false;
        try {
            if (INSTANCE.pendingDestructiveTransitions.get() == 0) {
                MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
                if (st.isReady()) {
                    INSTANCE.socksPort = st.socksPort;
                    INSTANCE.httpPort = st.httpPort;
                    INSTANCE.startStatusPolling();
                    acquired = true;
                    return true;
                }
            }

            acquired = INSTANCE.awaitStartOnExecutor(ctx);
            if (acquired) {
                INSTANCE.startStatusPolling();
            }
            android.util.Log.i("MasqueProxy", "acquireForCall result=" + acquired
                    + " socks=" + getSocksPort()
                    + " http=" + getHttpPort()
                    + " phase=" + MasqueNativeEngine.getStatus().phase
                    + " transport=" + MasqueNativeEngine.getStatus().transport);
            return acquired;
        } finally {
            if (!acquired) {
                releaseForCall();
            }
        }
    }

    public static boolean ensureRunningForExistingLease(@Nullable Context context) {
        if (!MirrlyConfig.isVoipProxyEffective()) {
            return false;
        }
        Context ctx = INSTANCE.resolveContext(context);
        if (ctx == null || MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
            return false;
        }
        INSTANCE.ensureContext(ctx);
        INSTANCE.cancelIdleShutdown();
        if (INSTANCE.pendingDestructiveTransitions.get() == 0 && isRunning()) {
            return true;
        }
        return INSTANCE.awaitStartOnExecutor(ctx);
    }

    private void executeDestructiveTransition(@NonNull Runnable task) {
        pendingDestructiveTransitions.incrementAndGet();
        executor.execute(() -> {
            try {
                task.run();
            } finally {
                pendingDestructiveTransitions.decrementAndGet();
            }
        });
    }

    private boolean awaitStartOnExecutor(@NonNull Context ctx) {
        final CountDownLatch latch = new CountDownLatch(1);
        executor.execute(() -> {
            try {
                if (!MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                    ensureIdentityAndStartedLocked(ctx, true);
                }
            } finally {
                latch.countDown();
            }
        });
        long timeoutMs = Looper.myLooper() == Looper.getMainLooper()
                ? CALL_ACQUIRE_UI_TIMEOUT_MS
                : CALL_ACQUIRE_BG_TIMEOUT_MS;
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignore) {
            Thread.currentThread().interrupt();
        }
        return isRunning();
    }

    public static void releaseForCall() {
        INSTANCE.clearCallPreparing();
        int remaining = INSTANCE.activeCallLeases.updateAndGet(cur -> cur > 0 ? cur - 1 : 0);
        if (remaining == 0) {
            INSTANCE.scheduleIdleShutdownIfUnused();
        }
    }

    public static boolean acquireForBotApi(@Nullable Context context) {
        return acquireForBotApi(context, 8_500L);
    }

    public static boolean acquireForBotApi(@Nullable Context context, long maxWaitMs) {
        if (!MasqueNativeEngine.isLibraryLoaded()) {
            return false;
        }
        Context ctx = INSTANCE.resolveContext(context);
        if (ctx == null) {
            return false;
        }
        INSTANCE.ensureContext(ctx);
        INSTANCE.cancelIdleShutdown();
        INSTANCE.activeCallLeases.incrementAndGet();
        boolean acquired = false;
        try {
            if (isRunning()) {
                acquired = true;
                return true;
            }
            final CountDownLatch latch = new CountDownLatch(1);
            INSTANCE.executor.execute(() -> {
                try {
                    if (!MasqueIdentityStore.hasIdentity(ctx)) {
                        INSTANCE.registerBlockingLocked(ctx, false);
                    }
                    if (MasqueIdentityStore.hasIdentity(ctx)) {
                        INSTANCE.ensureStartedLocked(ctx);
                    }
                } finally {
                    latch.countDown();
                }
            });
            long clampedBgWait = Math.max(2_000L, Math.min(14_000L, maxWaitMs));
            long timeoutMs = Looper.myLooper() == Looper.getMainLooper()
                    ? CALL_ACQUIRE_UI_TIMEOUT_MS
                    : clampedBgWait;
            try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignore) {
                Thread.currentThread().interrupt();
            }
            acquired = isRunning();
            FileLog.d("MasqueProxyController: acquireForBotApi result=" + acquired
                    + " httpPort=" + getHttpPort() + " phase=" + MasqueNativeEngine.getStatus().phase);
            return acquired;
        } finally {
            if (!acquired) {
                releaseForBotApi();
            }
        }
    }

    public static void releaseForBotApi() {
        releaseForCall();
    }

    public static void setMiniAppsLease(@Nullable Context context, boolean active, @Nullable Runnable onReady) {
        setMiniAppsLease(context, active, false, onReady);
    }

    public static void setMiniAppsLease(@Nullable Context context, boolean active, boolean forceFreshOnLaunch, @Nullable Runnable onReady) {
        INSTANCE.ensureContext(context);
        INSTANCE.miniAppsLeaseActive = active;
        if (!active) {
            INSTANCE.scheduleIdleShutdownIfUnused();
            return;
        }
        INSTANCE.cancelIdleShutdown();
        boolean wantFreshReconnect = forceFreshOnLaunch && MirrlyConfig.isMasquePrewarmOnCall() && INSTANCE.activeCallLeases.get() == 0;
        long elapsed = INSTANCE.lastHealthyReadyElapsedMs > 0L
                ? Math.max(0L, SystemClock.elapsedRealtime() - INSTANCE.lastHealthyReadyElapsedMs)
                : -1L;
        MasqueNativeEngine.EngineStatus snap = MasqueNativeEngine.getStatus();
        boolean needsFresh = wantFreshReconnect
                ? MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                        false,
                        snap.isReady(),
                        elapsed,
                        TRIGGER_RECONNECT_COALESCE_WINDOW_MS,
                        INSTANCE.pendingNetworkHandoverReconnect
                )
                : (!snap.isReady() || INSTANCE.pendingNetworkHandoverReconnect);
        if (INSTANCE.pendingDestructiveTransitions.get() == 0 && !needsFresh && isRunning()) {
            if (onReady != null) {
                AndroidUtilities.runOnUIThread(onReady);
            }
            return;
        }
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx != null) {
                boolean preservePort = INSTANCE.activeCallLeases.get() > 0;
                boolean allowRestart = MirrlyConfig.isMasquePrewarmOnCall() && !preservePort;
                INSTANCE.ensureFreshSessionLocked(ctx, false, allowRestart, preservePort, "miniapp_trigger");
            }
            if (onReady != null) {
                AndroidUtilities.runOnUIThread(onReady);
            }
        });
    }

    public static void onSystemNetworkStateChanged(@Nullable Context context) {
        Context ctx = INSTANCE.resolveContext(context);
        if (ctx == null) {
            return;
        }
        boolean vpnActive = MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx);
        boolean changed = vpnActive != INSTANCE.lastObservedSystemVpn;
        INSTANCE.lastObservedSystemVpn = vpnActive;
        if (vpnActive) {
            INSTANCE.cancelNetworkReconnect();
            if (isRunning() || changed) {
                INSTANCE.executor.execute(() -> {
                    if (MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx) && !INSTANCE.shouldStayAlive()) {
                        INSTANCE.stopLocked("system_vpn_active");
                    } else if (changed) {
                        INSTANCE.notifyStateChanged();
                    }
                });
            }
            org.telegram.messenger.mirrly.voip.MiniAppsProxyController.reconcile(ctx);
            if (changed) {
                AndroidUtilities.runOnUIThread(() ->
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyCallSettingsChanged)
                );
            }
        } else {
            INSTANCE.autoRecoveryFailures.set(0);
            boolean networkUpdated = false;
            if (INSTANCE.networkMonitor != null) {
                networkUpdated = INSTANCE.networkMonitor.refreshAndNotifyIfChanged();
            } else if (MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled()) {
                INSTANCE.executor.execute(() -> {
                    if (!MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                        INSTANCE.ensureNetworkMonitorStartedLocked(ctx);
                    }
                });
            }
            if (changed || (!networkUpdated && INSTANCE.shouldStayAlive() && !isRunning())) {
                reconcileAsync(ctx);
                org.telegram.messenger.mirrly.voip.MiniAppsProxyController.reconcile(ctx);
                if (changed) {
                    AndroidUtilities.runOnUIThread(() ->
                            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyCallSettingsChanged)
                    );
                }
            }
        }
    }

    public static void reconcileAsync(@Nullable Context context) {
        INSTANCE.ensureContext(context);
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx == null) {
                return;
            }
            boolean anyBypassEnabled = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
            if (anyBypassEnabled && !MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                INSTANCE.ensureNetworkMonitorStartedLocked(ctx);
            }
            if (INSTANCE.shouldStayAlive()) {
                INSTANCE.cancelIdleShutdown();
                if (MasqueIdentityStore.hasIdentity(ctx)) {
                    INSTANCE.ensureStartedLocked(ctx);
                }
            } else {
                INSTANCE.stopLocked("reconcile_disabled", !anyBypassEnabled);
            }
        });
    }

    public static void reconnectAsync(@Nullable Context context, @Nullable Runnable onDone) {
        INSTANCE.ensureContext(context);
        INSTANCE.autoRecoveryFailures.set(0);
        INSTANCE.cancelAutoRecovery();
        INSTANCE.executeDestructiveTransition(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx != null) {
                INSTANCE.stopLocked("user_reconnect");
                if (!MasqueIdentityStore.hasIdentity(ctx)) {
                    INSTANCE.registerBlockingLocked(ctx, false);
                }
                INSTANCE.ensureStartedLocked(ctx);
            }
            if (onDone != null) {
                AndroidUtilities.runOnUIThread(onDone);
            }
        });
    }

    public static void applyConfigAndRestartIfRunningAsync(@Nullable Context context) {
        INSTANCE.ensureContext(context);
        INSTANCE.executeDestructiveTransition(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx == null) {
                return;
            }
            MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
            if ((st.hasLiveSession() || INSTANCE.shouldStayAlive()) && !MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                INSTANCE.stopLocked("config_changed");
                if (MasqueIdentityStore.hasIdentity(ctx)) {
                    INSTANCE.ensureStartedLocked(ctx);
                }
            } else if (st.hasLiveSession() && !INSTANCE.shouldStayAlive()) {
                INSTANCE.stopLocked("config_disabled");
            }
        });
    }

    public static void startRegistrationAsync(@Nullable Context context, boolean forceResetIdentity) {
        INSTANCE.ensureContext(context);
        INSTANCE.executeDestructiveTransition(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx == null) {
                return;
            }
            if (forceResetIdentity) {
                INSTANCE.stopLocked("reregister");
                MasqueIdentityStore.clear(ctx);
            }
            boolean ok = INSTANCE.registerBlockingLocked(ctx, forceResetIdentity);
            if (ok && INSTANCE.shouldStayAlive()) {
                INSTANCE.ensureStartedLocked(ctx);
            }
        });
    }

    public static boolean isRunning() {
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        if (st.isReady()) {
            INSTANCE.socksPort = st.socksPort;
            INSTANCE.httpPort = st.httpPort;
            return true;
        }
        return false;
    }

    public static int getSocksPort() {
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        if (st.socksPort > 0) {
            INSTANCE.socksPort = st.socksPort;
            return st.socksPort;
        }
        return INSTANCE.socksPort;
    }

    public static int getHttpPort() {
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        if (st.httpPort > 0) {
            INSTANCE.httpPort = st.httpPort;
            return st.httpPort;
        }
        return INSTANCE.httpPort;
    }

    @NonNull
    public static MasqueNativeEngine.EngineStatus getStatusSnapshot() {
        return MasqueNativeEngine.getStatus();
    }

    public static boolean isRegistering() {
        return INSTANCE.registering;
    }

    public static int getRegistrationPercent() {
        return INSTANCE.regPercent;
    }

    @NonNull
    public static String getRegistrationStage() {
        return INSTANCE.regStage;
    }

    @NonNull
    public static String getRegistrationError() {
        return INSTANCE.regError;
    }

    public static void addListener(@NonNull StateListener listener) {
        INSTANCE.listeners.add(listener);
    }

    public static void removeListener(@NonNull StateListener listener) {
        INSTANCE.listeners.remove(listener);
    }

    @NonNull
    public static String buildSafeDiagnosticsReport(@Nullable Context context) {
        Context ctx = INSTANCE.resolveContext(context);
        MasqueIdentityStore.StoredIdentitySummary id = ctx != null ? MasqueIdentityStore.loadSummary(ctx) : null;
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        StringBuilder sb = new StringBuilder();
        sb.append("MirrlyGram MASQUE Engine Report\n");
        sb.append("Native Loaded: ").append(MasqueNativeEngine.isLibraryLoaded()).append('\n');
        sb.append("Phase: ").append(st.phase).append('\n');
        sb.append("Calls Bypass Enabled: ").append(MirrlyConfig.isVoipProxyEnabled()).append('\n');
        sb.append("System VPN Active: ").append(MirrlyConfig.isMasqueBypassedBySystemVpn()).append('\n');
        sb.append("Mini Apps Proxy: ").append(MirrlyConfig.isMiniAppsProxyEnabled()).append('\n');
        sb.append("Transport: ").append(TextUtils.isEmpty(st.transport) ? MirrlyConfig.getMasqueTransportPolicy() : st.transport).append('\n');
        sb.append("TLS Fingerprint: ").append(MirrlyConfig.isMasqueChromeFingerprint() ? "chrome155" : "native").append('\n');
        sb.append("Congestion Control: ").append(MirrlyConfig.getMasqueCongestionControl()).append('\n');
        sb.append("IP Policy: ").append(MirrlyConfig.getMasqueIpPolicy()).append('\n');
        sb.append("MTU: ").append(MirrlyConfig.getMasqueMtu()).append('\n');
        String customSni = MirrlyConfig.getMasqueCustomSni();
        sb.append("Custom SNI: ").append(TextUtils.isEmpty(customSni) ? "default" : customSni).append('\n');
        sb.append("Always Active: ").append(MirrlyConfig.isMasqueAlwaysActive()).append('\n');
        sb.append("Reconnect On Trigger: ").append(MirrlyConfig.isMasquePrewarmOnCall()).append('\n');
        sb.append("Auto Reconnect On Network Change: ").append(MirrlyConfig.isMasqueAutoReconnectNetwork()).append('\n');
        sb.append("Idle Grace: ").append(MirrlyConfig.getMasqueIdleGraceSeconds()).append("s\n");
        sb.append("Configured Ports (SOCKS5 / HTTP): ")
                .append(MirrlyConfig.getMasqueSocksPort() > 0 ? MirrlyConfig.getMasqueSocksPort() : "auto")
                .append(" / ")
                .append(MirrlyConfig.getMasqueHttpPort() > 0 ? MirrlyConfig.getMasqueHttpPort() : "auto")
                .append('\n');
        sb.append("Endpoint Family: ").append(TextUtils.isEmpty(st.endpointFamily) ? "auto" : st.endpointFamily).append('\n');
        sb.append("SOCKS5 Port: ").append(st.socksPort > 0 ? st.socksPort : "inactive").append('\n');
        sb.append("HTTP Port: ").append(st.httpPort > 0 ? st.httpPort : "inactive").append('\n');
        sb.append("Traffic TX/RX: ").append(st.txBytes).append(" / ").append(st.rxBytes).append(" B\n");
        sb.append("Reconnects: ").append(st.reconnectCount).append('\n');
        if (id != null) {
            sb.append("Device ID: ").append(id.getRedactedDeviceId()).append('\n');
            sb.append("Account: ").append(id.accountType).append(" (").append(id.entitlement).append(")\n");
            sb.append("Virtual IPv4: ").append(id.ipv4).append('\n');
            sb.append("Virtual IPv6: ").append(id.ipv6).append('\n');
        } else {
            sb.append("Device ID: not registered\n");
        }
        if (!TextUtils.isEmpty(st.errorCode) || !TextUtils.isEmpty(st.errorMessage)) {
            sb.append("Last Error: ").append(st.errorCode).append(' ').append(st.errorMessage).append('\n');
        }
        return sb.toString();
    }

    private boolean isCallPrepareActive() {
        long deadline = callPrepareDeadlineMs;
        return deadline > 0L && SystemClock.elapsedRealtime() < deadline;
    }

    private void markCallPreparing(long windowMs) {
        long now = SystemClock.elapsedRealtime();
        long newDeadline = now + Math.max(1_000L, windowMs);
        if (newDeadline > callPrepareDeadlineMs) {
            callPrepareDeadlineMs = newDeadline;
        }
        cancelIdleShutdown();
        Runnable prevExpiry = pendingPrepareExpiryRunnable;
        if (prevExpiry != null) {
            mainHandler.removeCallbacks(prevExpiry);
        }
        Runnable expiry = this::onPrepareWindowElapsed;
        pendingPrepareExpiryRunnable = expiry;
        mainHandler.postDelayed(expiry, Math.max(1_000L, windowMs) + 50L);
    }

    private void clearCallPreparing() {
        callPrepareDeadlineMs = 0L;
        Runnable prevExpiry = pendingPrepareExpiryRunnable;
        if (prevExpiry != null) {
            mainHandler.removeCallbacks(prevExpiry);
            pendingPrepareExpiryRunnable = null;
        }
    }

    private boolean shouldStayAlive() {
        boolean anyBypassEnabled = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
        return MasqueLifecyclePolicy.shouldStayAlive(
                MirrlyConfig.isMasqueBypassedBySystemVpn(),
                anyBypassEnabled,
                activeCallLeases.get(),
                isCallPrepareActive(),
                miniAppsLeaseActive,
                MirrlyConfig.isMiniAppsProxyEnabled(),
                MirrlyConfig.isMasqueAlwaysActive()
        );
    }

    private void cancelIdleShutdown() {
        idleScheduleSeq.incrementAndGet();
        Runnable pending = pendingIdleStopRunnable;
        if (pending != null) {
            mainHandler.removeCallbacks(pending);
            pendingIdleStopRunnable = null;
        }
    }

    private void scheduleIdleShutdownIfUnused() {
        cancelIdleShutdown();
        if (!shouldStayAlive()) {
            final long scheduledSeq = idleScheduleSeq.get();
            long delayMs = Math.max(0L, MirrlyConfig.getMasqueIdleGraceSeconds() * 1000L);
            Runnable task = () -> {
                if (MasqueLifecyclePolicy.isIdleStopStillValid(scheduledSeq, idleScheduleSeq.get(), shouldStayAlive())) {
                    executor.execute(() -> {
                        if (MasqueLifecyclePolicy.isIdleStopStillValid(scheduledSeq, idleScheduleSeq.get(), shouldStayAlive())) {
                            stopLocked("idle_grace_expired", false);
                        }
                    });
                }
            };
            pendingIdleStopRunnable = task;
            mainHandler.postDelayed(task, delayMs);
        }
    }

    private void ensureIdentityAndStartedLocked(@NonNull Context ctx, boolean isCall) {
        ensureIdentityAndStartedLocked(ctx, isCall, 0, 0);
    }

    private void ensureIdentityAndStartedLocked(
            @NonNull Context ctx,
            boolean isCall,
            int preferredSocksPort,
            int preferredHttpPort
    ) {
        if (MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
            return;
        }
        if (!MasqueIdentityStore.hasIdentity(ctx)) {
            if (!registerBlockingLocked(ctx, false)) {
                return;
            }
        }
        boolean keepWarmAllowed = MirrlyConfig.isMasqueAlwaysActive();
        if (isCall || MirrlyConfig.isMiniAppsProxyEffective() || keepWarmAllowed) {
            ensureStartedLocked(ctx, preferredSocksPort, preferredHttpPort);
        }
    }

    private void ensureFreshSessionLocked(
            @NonNull Context ctx,
            boolean isCall,
            boolean allowTriggerReconnect,
            boolean preserveRuntimePort,
            @NonNull String reason
    ) {
        if (MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
            return;
        }
        ensureNetworkMonitorStartedLocked(ctx);
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        boolean ready = st.isReady();
        long elapsed = ready && lastHealthyReadyElapsedMs > 0L
                ? Math.max(0L, SystemClock.elapsedRealtime() - lastHealthyReadyElapsedMs)
                : -1L;
        boolean shouldRestart = allowTriggerReconnect && MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                false,
                ready,
                elapsed,
                TRIGGER_RECONNECT_COALESCE_WINDOW_MS,
                pendingNetworkHandoverReconnect
        );
        if (!shouldRestart && ready && pendingNetworkHandoverReconnect) {
            shouldRestart = true;
        }
        if (shouldRestart && ready) {
            int preferredSocks = preserveRuntimePort ? st.socksPort : 0;
            int preferredHttp = preserveRuntimePort ? st.httpPort : 0;
            pendingDestructiveTransitions.incrementAndGet();
            try {
                stopNativeForCleanRestartLocked(reason, false);
                ensureIdentityAndStartedLocked(ctx, isCall, preferredSocks, preferredHttp);
            } finally {
                pendingDestructiveTransitions.decrementAndGet();
            }
        } else {
            ensureIdentityAndStartedLocked(ctx, isCall, 0, 0);
        }
    }

    private boolean registerBlockingLocked(@NonNull Context ctx, boolean forceReset) {
        CountDownLatch joinLatch = null;
        synchronized (regLock) {
            if (!forceReset && MasqueIdentityStore.hasIdentity(ctx)) {
                String json = MasqueIdentityStore.loadIdentityJson(ctx);
                if (!TextUtils.isEmpty(json) && MasqueNativeEngine.inspectIdentity(json).hasPrivateKey) {
                    regPercent = 100;
                    regStage = "completed";
                    regError = "";
                    registering = false;
                    notifyStateChanged();
                    return true;
                }
            }
            if (registering && activeRegLatch != null) {
                joinLatch = activeRegLatch;
            } else {
                registering = true;
                regPercent = 4;
                regStage = "preparing";
                regError = "";
                activeRegLatch = new CountDownLatch(1);
            }
        }

        if (joinLatch != null) {
            try {
                joinLatch.await(20_000L, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignore) {
                Thread.currentThread().interrupt();
            }
            return MasqueIdentityStore.hasIdentity(ctx);
        }

        notifyStateChanged();
        boolean success = false;
        try {
            String deviceName = buildSanitizedDeviceName();
            String localeTag = resolveLocaleTag();
            MasqueNativeEngine.RegistrationResult result = MasqueNativeEngine.registerFree(
                    deviceName,
                    localeTag,
                    (percent, stage) -> {
                        regPercent = Math.max(0, Math.min(100, percent));
                        regStage = stage != null ? stage : "";
                        notifyStateChanged();
                    }
            );
            if (result.ok && MasqueIdentityStore.saveRegistration(ctx, result)) {
                regPercent = 100;
                regStage = "completed";
                regError = "";
                MirrlyConfig.setMasqueSetupDismissed(true);
                success = true;
            } else {
                regError = !TextUtils.isEmpty(result.error) ? result.error : "registration_failed";
                regStage = "failed";
                FileLog.e("MasqueProxyController: registration failed: " + regError);
            }
        } catch (Throwable t) {
            regError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            regStage = "failed";
            FileLog.e("MasqueProxyController: registration exception", t);
        } finally {
            synchronized (regLock) {
                registering = false;
                if (activeRegLatch != null) {
                    activeRegLatch.countDown();
                    activeRegLatch = null;
                }
            }
            notifyStateChanged();
        }
        return success;
    }

    private void cancelAutoRecovery() {
        recoveryScheduleSeq.incrementAndGet();
        Runnable pending = pendingAutoRecoveryRunnable;
        if (pending != null) {
            mainHandler.removeCallbacks(pending);
            pendingAutoRecoveryRunnable = null;
        }
    }

    private void scheduleAutoRecovery(@NonNull Context ctx, @NonNull String reason, @Nullable Long overrideDelayMs) {
        if (!shouldStayAlive()
                || MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)
                || pendingDestructiveTransitions.get() > 0
                || !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
            return;
        }
        cancelAutoRecovery();
        final long seq = recoveryScheduleSeq.get();
        int failures = autoRecoveryFailures.getAndIncrement();
        long delayMs = overrideDelayMs != null
                ? Math.max(100L, overrideDelayMs)
                : MasqueLifecyclePolicy.computeRecoveryBackoffMs(failures);
        FileLog.d("MasqueProxyController: scheduling auto-recovery (" + reason + ") attempt=" + (failures + 1) + " delay=" + delayMs + "ms");
        Runnable task = () -> {
            if (recoveryScheduleSeq.get() != seq) {
                return;
            }
            pendingAutoRecoveryRunnable = null;
            executor.execute(() -> {
                if (recoveryScheduleSeq.get() != seq) {
                    return;
                }
                if (!shouldStayAlive()
                        || MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)
                        || pendingDestructiveTransitions.get() > 0) {
                    return;
                }
                if (!org.telegram.messenger.mirrly.MirrlyEngineController.isNetworkAvailableForProxy()) {
                    scheduleAutoRecovery(ctx, "offline_defer", 12_000L);
                    return;
                }
                ensureStartedLocked(ctx);
            });
        };
        pendingAutoRecoveryRunnable = task;
        mainHandler.postDelayed(task, delayMs);
    }

    private void ensureNetworkMonitorStartedLocked(@NonNull Context ctx) {
        if (networkMonitor == null) {
            Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            networkMonitor = new MasquePhysicalNetworkMonitor(appCtx, (newGen, handover) ->
                    onPhysicalNetworkGenerationChanged(appCtx, newGen, handover));
        }
        networkMonitor.start();
    }

    private void cancelNetworkReconnect() {
        networkReconnectSeq.incrementAndGet();
        Runnable pending = pendingNetworkReconnectRunnable;
        if (pending != null) {
            mainHandler.removeCallbacks(pending);
            pendingNetworkReconnectRunnable = null;
        }
    }

    private void scheduleNetworkChangeReconnect(@NonNull Context ctx) {
        cancelNetworkReconnect();
        final long seq = networkReconnectSeq.get();
        Runnable task = () -> {
            if (networkReconnectSeq.get() != seq) {
                return;
            }
            pendingNetworkReconnectRunnable = null;
            executor.execute(() -> {
                if (networkReconnectSeq.get() != seq) {
                    return;
                }
                if (pendingDestructiveTransitions.get() > 0) {
                    return;
                }
                boolean anyBypass = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
                boolean networkOnline = org.telegram.messenger.mirrly.MirrlyEngineController.isNetworkAvailableForProxy();
                MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
                boolean stayAlive = shouldStayAlive();
                if (!MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                        MirrlyConfig.isMasqueBypassedBySystemVpn(),
                        anyBypass,
                        MirrlyConfig.isMasqueAutoReconnectNetwork(),
                        networkOnline,
                        stayAlive,
                        st.hasLiveSession(),
                        true
                )) {
                    if (stayAlive && !networkOnline && !MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                        scheduleAutoRecovery(ctx, "network_handover_offline", 4_000L);
                    }
                    return;
                }
                int preferredSocks = activeCallLeases.get() > 0 && st.socksPort > 0 ? st.socksPort : 0;
                int preferredHttp = activeCallLeases.get() > 0 && st.httpPort > 0 ? st.httpPort : 0;
                pendingDestructiveTransitions.incrementAndGet();
                try {
                    stopNativeForCleanRestartLocked("network_handover_reconnect", false);
                    ensureIdentityAndStartedLocked(ctx, true, preferredSocks, preferredHttp);
                } finally {
                    pendingDestructiveTransitions.decrementAndGet();
                }
                org.telegram.messenger.mirrly.voip.MiniAppsProxyController.reconcile(ctx);
                notifyStateChanged();
            });
        };
        pendingNetworkReconnectRunnable = task;
        mainHandler.postDelayed(task, NETWORK_HANDOVER_DEBOUNCE_MS);
    }

    private void onPhysicalNetworkGenerationChanged(@NonNull Context ctx, long newGeneration, boolean interfaceHandover) {
        MasqueNativeEngine.notifyNetworkChanged(newGeneration);
        autoRecoveryFailures.set(0);
        if (interfaceHandover) {
            lastHealthyReadyElapsedMs = 0L;
            pendingNetworkHandoverReconnect = true;
        }
        if (MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
            cancelNetworkReconnect();
            return;
        }
        if (interfaceHandover && MirrlyConfig.isMasqueAutoReconnectNetwork()) {
            scheduleNetworkChangeReconnect(ctx);
            return;
        }
        if (!shouldStayAlive() || pendingDestructiveTransitions.get() > 0) {
            return;
        }
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        if (st.isConnectingOrReconnecting()) {
            MasqueNativeEngine.wakeRecovery();
        } else if (!st.isReady()) {
            scheduleAutoRecovery(ctx, "physical_network_changed", 180L);
        }
    }

    private void ensureStartedLocked(@NonNull Context ctx) {
        ensureStartedLocked(ctx, 0, 0);
    }

    private void ensureStartedLocked(@NonNull Context ctx, int preferredSocksPort, int preferredHttpPort) {
        synchronized (lifecycleLock) {
            MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
            if (st.isReady()) {
                socksPort = st.socksPort;
                httpPort = st.httpPort;
                lastHealthyReadyElapsedMs = SystemClock.elapsedRealtime();
                pendingNetworkHandoverReconnect = false;
                autoRecoveryFailures.set(0);
                cancelAutoRecovery();
                ensureNetworkMonitorStartedLocked(ctx);
                startStatusPolling();
                return;
            }
            if (st.isConnectingOrReconnecting()) {
                MasqueNativeEngine.wakeRecovery();
                waitForReadyBoundedLocked();
                MasqueNativeEngine.EngineStatus afterRecovery = MasqueNativeEngine.getStatus();
                if (afterRecovery.isReady()) {
                    socksPort = afterRecovery.socksPort;
                    httpPort = afterRecovery.httpPort;
                    lastHealthyReadyElapsedMs = SystemClock.elapsedRealtime();
                    pendingNetworkHandoverReconnect = false;
                    autoRecoveryFailures.set(0);
                    cancelAutoRecovery();
                    startStatusPolling();
                    return;
                }
                stopNativeForCleanRestartLocked("recovery_timeout", false);
            } else if (MasqueLifecyclePolicy.shouldCleanRestartBeforeStart(st.phase, st.socksPort, st.isReady())) {
                stopNativeForCleanRestartLocked("stale_error_state", false);
            }
            String identityJson = MasqueIdentityStore.loadIdentityJson(ctx);
            if (TextUtils.isEmpty(identityJson)) {
                return;
            }
            if (!MasqueNativeEngine.inspectIdentity(identityJson).valid) {
                FileLog.e("MasqueProxyController: stored MASQUE identity invalid, skipping start");
                return;
            }
            ensureNetworkMonitorStartedLocked(ctx);

            String customSni = MirrlyConfig.getMasqueCustomSni();
            int configuredSocks = MirrlyConfig.getMasqueSocksPort();
            int configuredHttp = MirrlyConfig.getMasqueHttpPort();
            int requestedSocks = MasqueLifecyclePolicy.resolvePreferredSocksPortOnRestart(
                    configuredSocks,
                    preferredSocksPort,
                    preferredSocksPort > 0
            );
            int requestedHttp = configuredHttp > 0
                    ? configuredHttp
                    : (requestedSocks > 0 && preferredHttpPort > 0 && preferredHttpPort != requestedSocks ? preferredHttpPort : 0);
            String configJson = MasqueNativeEngine.buildStartConfigJson(
                    MirrlyConfig.getMasqueTransportPolicy(),
                    MirrlyConfig.isMasqueChromeFingerprint() ? "chrome155" : "native",
                    MirrlyConfig.getMasqueCongestionControl(),
                    MirrlyConfig.getMasqueIpPolicy(),
                    MirrlyConfig.getMasqueMtu(),
                    requestedSocks,
                    requestedHttp,
                    TextUtils.isEmpty(customSni) ? null : customSni
            );
            android.util.Log.i("MasqueProxy", "startProxy config=" + configJson);
            if (org.telegram.messenger.BuildVars.LOGS_ENABLED) {
                FileLog.d("MasqueProxy: startProxy config=" + configJson);
            }

            int code = MasqueNativeEngine.startProxy(identityJson, configJson, new EngineServiceCallback(ctx, networkMonitor));
            if (MasqueLifecyclePolicy.shouldRetryAfterStartResult(code, MasqueNativeEngine.getStatus().isReady())) {
                FileLog.w("MasqueProxyController: native start returned START_ALREADY_RUNNING while not ready; cleaning stale handle and retrying");
                stopNativeForCleanRestartLocked("zombie_handle_recovery", false);
                ensureNetworkMonitorStartedLocked(ctx);
                code = MasqueNativeEngine.startProxy(identityJson, configJson, new EngineServiceCallback(ctx, networkMonitor));
            }
            if (MasqueLifecyclePolicy.shouldAttemptPortFallbackOnStartFailure(code, requestedSocks, configuredSocks)) {
                FileLog.w("MasqueProxyController: preserved port " + requestedSocks + " bind failed (" + code + "), retrying ephemeral port");
                stopNativeForCleanRestartLocked("port_fallback_retry", false);
                ensureNetworkMonitorStartedLocked(ctx);
                String fallbackConfigJson = MasqueNativeEngine.buildStartConfigJson(
                        MirrlyConfig.getMasqueTransportPolicy(),
                        MirrlyConfig.isMasqueChromeFingerprint() ? "chrome155" : "native",
                        MirrlyConfig.getMasqueCongestionControl(),
                        MirrlyConfig.getMasqueIpPolicy(),
                        MirrlyConfig.getMasqueMtu(),
                        0,
                        configuredHttp,
                        TextUtils.isEmpty(customSni) ? null : customSni
                );
                code = MasqueNativeEngine.startProxy(identityJson, fallbackConfigJson, new EngineServiceCallback(ctx, networkMonitor));
            }
            android.util.Log.i("MasqueProxy", "startProxy returned code=" + code);
            if (org.telegram.messenger.BuildVars.LOGS_ENABLED) {
                FileLog.d("MasqueProxy: startProxy returned code=" + code);
            }
            boolean readyNow = false;
            if (code == MasqueNativeEngine.START_OK || code == MasqueNativeEngine.START_ALREADY_RUNNING) {
                waitForReadyBoundedLocked();
                MasqueNativeEngine.EngineStatus postStart = MasqueNativeEngine.getStatus();
                readyNow = postStart.isReady();
                if (readyNow || postStart.isConnectingOrReconnecting()) {
                    if (readyNow) {
                        lastHealthyReadyElapsedMs = SystemClock.elapsedRealtime();
                        pendingNetworkHandoverReconnect = false;
                        autoRecoveryFailures.set(0);
                        cancelAutoRecovery();
                    }
                    startStatusPolling();
                }
            } else {
                FileLog.e("MasqueProxyController: nativeStartProxy returned code " + code);
            }
            if (!readyNow && shouldStayAlive() && !MasquePhysicalNetworkMonitor.isSystemVpnActive(ctx)) {
                MasqueNativeEngine.EngineStatus postStart = MasqueNativeEngine.getStatus();
                if (!postStart.isConnectingOrReconnecting()) {
                    scheduleAutoRecovery(ctx, "start_incomplete_" + code, null);
                }
            }
            notifyStateChanged();
        }
    }

    private void stopNativeForCleanRestartLocked(@NonNull String reason, boolean stopNetworkMonitor) {
        statusPolling.set(false);
        mainHandler.removeCallbacks(statusPollRunnable);
        lastHealthyReadyElapsedMs = 0L;
        MasqueNativeEngine.stopProxy();
        if (stopNetworkMonitor && networkMonitor != null) {
            networkMonitor.stop();
        }
        socksPort = 0;
        httpPort = 0;
        if (org.telegram.messenger.BuildVars.LOGS_ENABLED) {
            FileLog.d("MasqueProxy: clean restart reset (" + reason + ")");
        }
    }

    private void waitForReadyBoundedLocked() {
        long deadline = System.currentTimeMillis() + NATIVE_READY_WAIT_MS;
        while (System.currentTimeMillis() < deadline) {
            MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
            if (st.isReady()) {
                socksPort = st.socksPort;
                httpPort = st.httpPort;
                lastHealthyReadyElapsedMs = SystemClock.elapsedRealtime();
                pendingNetworkHandoverReconnect = false;
                notifyStateChanged();
                return;
            }
            if (MasqueLifecyclePolicy.isTerminalPhase(st.phase)) {
                return;
            }
            try {
                //noinspection BusyWait
                Thread.sleep(60L);
            } catch (InterruptedException ignore) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void stopLocked(@NonNull String reason) {
        stopLocked(reason, false);
    }

    private void stopLocked(@NonNull String reason, boolean stopNetworkMonitor) {
        cancelAutoRecovery();
        cancelNetworkReconnect();
        synchronized (lifecycleLock) {
            stopNativeForCleanRestartLocked(reason, stopNetworkMonitor);
            notifyStateChanged();
        }
    }

    private void startStatusPolling() {
        if (statusPolling.compareAndSet(false, true)) {
            mainHandler.postDelayed(statusPollRunnable, STATUS_POLL_INTERVAL_MS);
        }
    }

    private void notifyStateChanged() {
        mainHandler.post(() -> {
            for (StateListener l : listeners) {
                try {
                    l.onMasqueStateChanged();
                } catch (Throwable ignore) {
                }
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyMasqueStateChanged);
        });
    }

    private void ensureContext(@Nullable Context context) {
        if (appContext == null && context != null) {
            appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        }
    }

    @Nullable
    private Context resolveContext(@Nullable Context context) {
        if (context != null) {
            Context app = context.getApplicationContext();
            return app != null ? app : context;
        }
        if (appContext != null) {
            return appContext;
        }
        return ApplicationLoader.applicationContext;
    }

    @NonNull
    private static String buildSanitizedDeviceName() {
        String model = Build.MODEL != null ? Build.MODEL.trim() : "";
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < model.length() && clean.length() < 24; i++) {
            char ch = model.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == ' ' || ch == '-') {
                clean.append(ch);
            }
        }
        String suffix = clean.toString().trim();
        return TextUtils.isEmpty(suffix) ? "MirrlyGram Android" : "MirrlyGram " + suffix;
    }

    @NonNull
    private static String resolveLocaleTag() {
        try {
            Locale locale = LocaleController.getInstance().getCurrentLocale();
            if (locale != null) {
                return locale.toLanguageTag();
            }
        } catch (Throwable ignore) {
        }
        return "en-US";
    }

    @Keep
    private static final class EngineServiceCallback implements MasqueNativeEngine.ServiceCallback {
        private final Context context;
        private final MasquePhysicalNetworkMonitor monitor;

        EngineServiceCallback(@NonNull Context context, @NonNull MasquePhysicalNetworkMonitor monitor) {
            this.context = context;
            this.monitor = monitor;
        }

        @Override
        @Keep
        public int bindSocketToUnderlyingGeneration(int fd, long expectedGeneration, boolean requireVpnProtection) {
            return monitor.bindSocketToGeneration(fd, expectedGeneration, requireVpnProtection);
        }

        @Override
        @Keep
        public int getUnderlyingFamilyMask() {
            return monitor.getFamilyMask();
        }

        @Override
        @Keep
        public long getUnderlyingNetworkGeneration() {
            return monitor.getGeneration();
        }

        @Override
        @Keep
        public long[] getUnderlyingRecoverySnapshot() {
            return monitor.getRecoverySnapshot();
        }

        @Override
        @Keep
        public String[] resolveUnderlyingHost(String host) {
            return monitor.resolveHost(host);
        }

        @Override
        @Keep
        public String[] getUnderlyingDnsServers() {
            return monitor.getDnsServers();
        }

        @Override
        @Keep
        public boolean onIdentityRefreshed(byte[] portableJsonBytes) {
            if (portableJsonBytes == null || portableJsonBytes.length == 0) {
                return false;
            }
            return MasqueIdentityStore.savePortableRefresh(context, portableJsonBytes);
        }

        @Override
        @Keep
        @Nullable
        public byte[] loadWgIdentityJson() {
            return MasqueIdentityStore.loadWgIdentityBytes(context);
        }

        @Override
        @Keep
        public boolean onWgIdentitySaved(byte[] wgJsonBytes) {
            if (wgJsonBytes == null || wgJsonBytes.length == 0) {
                return false;
            }
            return MasqueIdentityStore.saveWgIdentityBytes(context, wgJsonBytes);
        }
    }
}
