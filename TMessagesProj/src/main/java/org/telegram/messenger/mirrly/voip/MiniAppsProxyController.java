package org.telegram.messenger.mirrly.voip;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Configures AndroidX WebView ProxyController for Telegram Mini Apps (BotWebViewContainer)
 * over the isolated local MASQUE Connect-IP proxy endpoint without touching main MTProto sockets.
 */
public final class MiniAppsProxyController {

    private static final long READY_TIMEOUT_MS = 1_600L;
    private static final Executor DIRECT_EXECUTOR = Runnable::run;

    private static volatile boolean initialized;
    private static final AtomicBoolean masqueListenerRegistered = new AtomicBoolean(false);
    private static volatile int appliedHttpPort = -1;
    private static volatile int appliedSocksPort = -1;
    private static final java.util.concurrent.atomic.AtomicInteger attachedContainers = new java.util.concurrent.atomic.AtomicInteger(0);
    private static final MasqueProxyController.StateListener MASQUE_STATE_LISTENER = MiniAppsProxyController::syncOverrideWithMasqueState;

    private MiniAppsProxyController() {
    }

    private static void syncOverrideWithMasqueState() {
        if (!MirrlyConfig.isMiniAppsProxyEnabled() || !isProxyOverrideSupported()) {
            if (appliedHttpPort > 0 || appliedSocksPort > 0) {
                clearOverrideOnUiThread(null);
            }
            return;
        }
        if (MasqueProxyController.isRunning()) {
            int httpPort = MasqueProxyController.getHttpPort();
            int socksPort = MasqueProxyController.getSocksPort();
            if (httpPort > 0 || socksPort > 0) {
                applyOverrideOnUiThread(httpPort, socksPort, null);
            }
        } else if (appliedHttpPort > 0 || appliedSocksPort > 0) {
            clearOverrideOnUiThread(null);
        }
    }

    public static void onContainerAttached() {
        attachedContainers.incrementAndGet();
        Context appCtx = resolveContext(null);
        if (appCtx != null && MirrlyConfig.isMiniAppsProxyEnabled()) {
            MasqueProxyController.setMiniAppsLease(appCtx, true, null);
        }
    }

    public static void onContainerDetached(@Nullable Context context) {
        int remaining = attachedContainers.updateAndGet(cur -> cur > 0 ? cur - 1 : 0);
        if (remaining == 0 && !MirrlyConfig.isMasqueKeepWarm()) {
            Context appCtx = resolveContext(context);
            if (appCtx != null) {
                MasqueProxyController.setMiniAppsLease(appCtx, false, null);
            }
        }
    }

    public static void init(@Nullable Context context) {
        Context appCtx = resolveContext(context);
        if (appCtx == null) {
            return;
        }
        initialized = true;
        if (masqueListenerRegistered.compareAndSet(false, true)) {
            MasqueProxyController.addListener(MASQUE_STATE_LISTENER);
        }
        reconcile(appCtx);
    }

    public static void reconcile(@Nullable Context context) {
        Context appCtx = resolveContext(context);
        if (appCtx == null) {
            return;
        }
        if (!MirrlyConfig.isMiniAppsProxyEnabled()) {
            MasqueProxyController.setMiniAppsLease(appCtx, false, null);
            clearOverrideOnUiThread(null);
            return;
        }
        boolean wantLease = attachedContainers.get() > 0 || MirrlyConfig.isMasqueKeepWarm();
        if (wantLease) {
            MasqueProxyController.setMiniAppsLease(appCtx, true, () -> {
                if (MirrlyConfig.isMiniAppsProxyEnabled() && MasqueProxyController.isRunning()) {
                    applyOverrideOnUiThread(MasqueProxyController.getHttpPort(), MasqueProxyController.getSocksPort(), null);
                }
            });
        } else {
            MasqueProxyController.setMiniAppsLease(appCtx, false, null);
        }
        if (MasqueProxyController.isRunning()) {
            applyOverrideOnUiThread(MasqueProxyController.getHttpPort(), MasqueProxyController.getSocksPort(), null);
        }
    }

    public static void ensureReadyBeforeLoad(@Nullable Context context, @NonNull Runnable onProceed) {
        if (!initialized) {
            init(context);
        }
        if (!MirrlyConfig.isMiniAppsProxyEnabled() || !isProxyOverrideSupported()) {
            clearOverrideOnUiThread(onProceed);
            return;
        }
        Context appCtx = resolveContext(context);
        int curHttp = MasqueProxyController.getHttpPort();
        int curSocks = MasqueProxyController.getSocksPort();
        if (MasqueProxyController.isRunning()
                && ((curHttp > 0 && curHttp == appliedHttpPort) || (curSocks > 0 && curSocks == appliedSocksPort))) {
            if (appCtx != null) {
                MasqueProxyController.setMiniAppsLease(appCtx, true, null);
            }
            AndroidUtilities.runOnUIThread(onProceed);
            return;
        }

        final AtomicBoolean fired = new AtomicBoolean(false);
        final Runnable[] timeoutRef = new Runnable[1];
        Runnable fireOnce = () -> {
            if (fired.compareAndSet(false, true)) {
                if (timeoutRef[0] != null) {
                    AndroidUtilities.cancelRunOnUIThread(timeoutRef[0]);
                }
                AndroidUtilities.runOnUIThread(onProceed);
            }
        };
        timeoutRef[0] = fireOnce;

        AndroidUtilities.runOnUIThread(fireOnce, READY_TIMEOUT_MS);

        if (appCtx == null) {
            fireOnce.run();
            return;
        }

        MasqueProxyController.setMiniAppsLease(appCtx, true, () -> {
            if (MirrlyConfig.isMiniAppsProxyEnabled() && MasqueProxyController.isRunning()) {
                applyOverrideOnUiThread(MasqueProxyController.getHttpPort(), MasqueProxyController.getSocksPort(), fireOnce);
            } else if (appliedHttpPort > 0 || appliedSocksPort > 0) {
                clearOverrideOnUiThread(fireOnce);
            } else {
                fireOnce.run();
            }
        });
    }

    public static boolean isMiniAppsProxyActive() {
        return MirrlyConfig.isMiniAppsProxyEnabled()
                && MasqueProxyController.isRunning()
                && (MasqueProxyController.getHttpPort() > 0 || MasqueProxyController.getSocksPort() > 0);
    }

    private static void applyOverrideOnUiThread(int httpPort, int socksPort, @Nullable Runnable after) {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                if (!MirrlyConfig.isMiniAppsProxyEnabled() || !isProxyOverrideSupported() || (httpPort <= 0 && socksPort <= 0)) {
                    if (after != null) {
                        after.run();
                    }
                    return;
                }
                if (appliedHttpPort == httpPort && appliedSocksPort == socksPort) {
                    if (after != null) {
                        after.run();
                    }
                    return;
                }
                ProxyConfig.Builder builder = new ProxyConfig.Builder();
                if (httpPort > 0) {
                    builder.addProxyRule("http://127.0.0.1:" + httpPort);
                }
                if (socksPort > 0) {
                    builder.addProxyRule("socks5://127.0.0.1:" + socksPort);
                }
                builder.addBypassRule("<local>");
                ProxyController.getInstance().setProxyOverride(builder.build(), DIRECT_EXECUTOR, () -> {
                    appliedHttpPort = httpPort;
                    appliedSocksPort = socksPort;
                    if (after != null) {
                        after.run();
                    }
                });
            } catch (Throwable t) {
                FileLog.e("MiniAppsProxyController: setProxyOverride failed", t);
                if (after != null) {
                    after.run();
                }
            }
        });
    }

    private static void clearOverrideOnUiThread(@Nullable Runnable after) {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                if ((appliedHttpPort <= 0 && appliedSocksPort <= 0) || !isProxyOverrideSupported()) {
                    appliedHttpPort = -1;
                    appliedSocksPort = -1;
                    if (after != null) {
                        after.run();
                    }
                    return;
                }
                ProxyController.getInstance().clearProxyOverride(DIRECT_EXECUTOR, () -> {
                    appliedHttpPort = -1;
                    appliedSocksPort = -1;
                    if (after != null) {
                        after.run();
                    }
                });
            } catch (Throwable t) {
                appliedHttpPort = -1;
                appliedSocksPort = -1;
                if (after != null) {
                    after.run();
                }
            }
        });
    }

    private static boolean isProxyOverrideSupported() {
        try {
            return WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE);
        } catch (Throwable ignore) {
            return false;
        }
    }

    @Nullable
    private static Context resolveContext(@Nullable Context context) {
        if (context != null) {
            Context app = context.getApplicationContext();
            return app != null ? app : context;
        }
        return ApplicationLoader.applicationContext;
    }
}
