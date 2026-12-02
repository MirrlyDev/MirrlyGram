package org.telegram.messenger.mirrly.masque;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.mirrly.MirrlyConfig;

import java.util.Locale;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Coordinates the isolated MASQUE Connect-IP SOCKS5/HTTP proxy engine lifecycle,
 * automatic anonymous device enrollment, physical network handoffs, and reference-counted
 * call / Mini App leases without requiring Android VpnService.
 */
public final class MasqueProxyController {

    private static final long IDLE_SHUTDOWN_GRACE_MS = 25_000L;
    private static final long CALL_ACQUIRE_BG_TIMEOUT_MS = 10_000L;
    private static final long CALL_ACQUIRE_UI_TIMEOUT_MS = 1_600L;
    private static final long STATUS_POLL_INTERVAL_MS = 650L;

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
    private static final AtomicBoolean identityWarmupQueued = new AtomicBoolean(false);

    private final Runnable delayedIdleStopRunnable = () -> {
        if (!shouldStayAlive()) {
            executor.execute(() -> stopLocked("idle_grace_expired"));
        }
    };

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
                if (!st.hasLiveSession() && !st.isConnectingOrReconnecting()) {
                    if (socksPort != 0 || httpPort != 0) {
                        socksPort = 0;
                        httpPort = 0;
                        changed = true;
                    }
                    statusPolling.set(false);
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
            MasqueIdentityStore.hasIdentity(ctx);
            if (MirrlyConfig.isMasqueKeepWarm()
                    && (MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled())
                    && MasqueIdentityStore.hasIdentity(ctx)) {
                INSTANCE.ensureStartedLocked(ctx);
            }
        });
    }

    public static void prewarmAsync(@Nullable Context context) {
        init(context);
    }

    public static void prewarmForCallAsync(@Nullable Context context) {
        INSTANCE.ensureContext(context);
        if (!MirrlyConfig.isVoipProxyEnabled()) {
            return;
        }
        INSTANCE.cancelIdleShutdown();
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx != null) {
                INSTANCE.ensureIdentityAndStartedLocked(ctx, true);
            }
        });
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
            if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
                return;
            }
            if (!MasqueIdentityStore.hasIdentity(ctx)) {
                AndroidUtilities.runOnUIThread(onShouldPrompt, 450);
            }
        });
    }

    public static boolean acquireForCall(@Nullable Context context) {
        if (!MirrlyConfig.isVoipProxyEnabled()) {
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
            MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
            if (st.isReady()) {
                INSTANCE.socksPort = st.socksPort;
                INSTANCE.httpPort = st.httpPort;
                acquired = true;
                return true;
            }

            final CountDownLatch latch = new CountDownLatch(1);
            INSTANCE.executor.execute(() -> {
                try {
                    INSTANCE.ensureIdentityAndStartedLocked(ctx, true);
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
            acquired = isRunning();
            return acquired;
        } finally {
            if (!acquired) {
                releaseForCall();
            }
        }
    }

    public static boolean ensureRunningForExistingLease(@Nullable Context context) {
        if (!MirrlyConfig.isVoipProxyEnabled()) {
            return false;
        }
        Context ctx = INSTANCE.resolveContext(context);
        if (ctx == null) {
            return false;
        }
        INSTANCE.ensureContext(ctx);
        INSTANCE.cancelIdleShutdown();
        if (isRunning()) {
            return true;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        INSTANCE.executor.execute(() -> {
            try {
                INSTANCE.ensureIdentityAndStartedLocked(ctx, true);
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
        int remaining = INSTANCE.activeCallLeases.updateAndGet(cur -> cur > 0 ? cur - 1 : 0);
        if (remaining == 0) {
            INSTANCE.scheduleIdleShutdownIfUnused();
        }
    }

    public static void setMiniAppsLease(@Nullable Context context, boolean active, @Nullable Runnable onReady) {
        INSTANCE.ensureContext(context);
        INSTANCE.miniAppsLeaseActive = active;
        if (!active) {
            INSTANCE.scheduleIdleShutdownIfUnused();
            return;
        }
        INSTANCE.cancelIdleShutdown();
        if (isRunning()) {
            if (onReady != null) {
                AndroidUtilities.runOnUIThread(onReady);
            }
            return;
        }
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx != null) {
                INSTANCE.ensureIdentityAndStartedLocked(ctx, false);
            }
            if (onReady != null) {
                AndroidUtilities.runOnUIThread(onReady);
            }
        });
    }

    public static void reconcileAsync(@Nullable Context context) {
        INSTANCE.ensureContext(context);
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx == null) {
                return;
            }
            if (INSTANCE.shouldStayAlive()) {
                INSTANCE.cancelIdleShutdown();
                if (MasqueIdentityStore.hasIdentity(ctx)) {
                    INSTANCE.ensureStartedLocked(ctx);
                }
            } else {
                INSTANCE.stopLocked("reconcile_disabled");
            }
        });
    }

    public static void reconnectAsync(@Nullable Context context, @Nullable Runnable onDone) {
        INSTANCE.ensureContext(context);
        INSTANCE.executor.execute(() -> {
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
        INSTANCE.executor.execute(() -> {
            Context ctx = INSTANCE.resolveContext(context);
            if (ctx == null) {
                return;
            }
            MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
            if (st.hasLiveSession() || INSTANCE.shouldStayAlive()) {
                INSTANCE.stopLocked("config_changed");
                if (MasqueIdentityStore.hasIdentity(ctx)) {
                    INSTANCE.ensureStartedLocked(ctx);
                }
            }
        });
    }

    public static void startRegistrationAsync(@Nullable Context context, boolean forceResetIdentity) {
        INSTANCE.ensureContext(context);
        INSTANCE.executor.execute(() -> {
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
        sb.append("Transport: ").append(TextUtils.isEmpty(st.transport) ? MirrlyConfig.getMasqueTransportPolicy() : st.transport).append('\n');
        sb.append("TLS Fingerprint: ").append(MirrlyConfig.isMasqueChromeFingerprint() ? "chrome155" : "native").append('\n');
        sb.append("Congestion Control: ").append(MirrlyConfig.getMasqueCongestionControl()).append('\n');
        sb.append("IP Policy: ").append(MirrlyConfig.getMasqueIpPolicy()).append('\n');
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

    private boolean shouldStayAlive() {
        boolean anyBypassEnabled = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
        if (!anyBypassEnabled) {
            return false;
        }
        if (activeCallLeases.get() > 0) {
            return true;
        }
        if (miniAppsLeaseActive && MirrlyConfig.isMiniAppsProxyEnabled()) {
            return true;
        }
        return MirrlyConfig.isMasqueKeepWarm();
    }

    private void cancelIdleShutdown() {
        mainHandler.removeCallbacks(delayedIdleStopRunnable);
    }

    private void scheduleIdleShutdownIfUnused() {
        cancelIdleShutdown();
        if (!shouldStayAlive()) {
            mainHandler.postDelayed(delayedIdleStopRunnable, IDLE_SHUTDOWN_GRACE_MS);
        }
    }

    private void ensureIdentityAndStartedLocked(@NonNull Context ctx, boolean isCall) {
        if (!MasqueIdentityStore.hasIdentity(ctx)) {
            if (!registerBlockingLocked(ctx, false)) {
                return;
            }
        }
        if (isCall || MirrlyConfig.isMiniAppsProxyEnabled() || MirrlyConfig.isMasqueKeepWarm()) {
            ensureStartedLocked(ctx);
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

    private void ensureStartedLocked(@NonNull Context ctx) {
        synchronized (lifecycleLock) {
            MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
            if (st.isReady()) {
                socksPort = st.socksPort;
                httpPort = st.httpPort;
                startStatusPolling();
                return;
            }
            if (st.isConnectingOrReconnecting()) {
                MasqueNativeEngine.wakeRecovery();
                waitForReadyBoundedLocked();
                return;
            }
            String identityJson = MasqueIdentityStore.loadIdentityJson(ctx);
            if (TextUtils.isEmpty(identityJson)) {
                return;
            }
            if (!MasqueNativeEngine.inspectIdentity(identityJson).valid) {
                FileLog.e("MasqueProxyController: stored MASQUE identity invalid, skipping start");
                return;
            }
            if (networkMonitor == null) {
                networkMonitor = new MasquePhysicalNetworkMonitor(ctx, MasqueNativeEngine::notifyNetworkChanged);
            }
            networkMonitor.start();

            String configJson = MasqueNativeEngine.buildStartConfigJson(
                    MirrlyConfig.getMasqueTransportPolicy(),
                    MirrlyConfig.isMasqueChromeFingerprint() ? "chrome155" : "native",
                    MirrlyConfig.getMasqueCongestionControl(),
                    MirrlyConfig.getMasqueIpPolicy(),
                    1280,
                    0,
                    0
            );

            int code = MasqueNativeEngine.startProxy(identityJson, configJson, new EngineServiceCallback(ctx, networkMonitor));
            if (code == MasqueNativeEngine.START_OK || code == MasqueNativeEngine.START_ALREADY_RUNNING) {
                waitForReadyBoundedLocked();
                startStatusPolling();
            } else {
                FileLog.e("MasqueProxyController: nativeStartProxy returned code " + code);
            }
            notifyStateChanged();
        }
    }

    private void waitForReadyBoundedLocked() {
        long deadline = System.currentTimeMillis() + 6_500L;
        while (System.currentTimeMillis() < deadline) {
            MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
            if (st.isReady()) {
                socksPort = st.socksPort;
                httpPort = st.httpPort;
                notifyStateChanged();
                return;
            }
            if ("error".equals(st.phase) || "stopped".equals(st.phase)) {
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
        synchronized (lifecycleLock) {
            statusPolling.set(false);
            mainHandler.removeCallbacks(statusPollRunnable);
            MasqueNativeEngine.stopProxy();
            if (networkMonitor != null) {
                networkMonitor.stop();
            }
            socksPort = 0;
            httpPort = 0;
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
    }
}
