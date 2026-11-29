package org.telegram.messenger.mirrly.voip;

import android.content.Context;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyConfig;

import java.util.concurrent.atomic.AtomicBoolean;

public final class MiniAppsProxyController {

    private static volatile int appliedPort = -1;

    private MiniAppsProxyController() {
    }

    public static void init(Context context) {
        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        MirrlyConfig.load();
        if (MirrlyConfig.isMiniAppsProxyEnabled()) {
            reconcile(appCtx);
        }
    }

    public static void reconcile(Context context) {
        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        if (!MirrlyConfig.isMiniAppsProxyEnabled()) {
            appliedPort = -1;
            AndroidUtilities.runOnUIThread(() -> {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                    try {
                        ProxyController.getInstance().clearProxyOverride(Runnable::run, () ->
                                FileLog.d("MiniAppsProxyController: cleared WebView proxy override"));
                    } catch (Throwable t) {
                        FileLog.e(t);
                    }
                }
            });
            VoipProxyController.reconcileAsync(appCtx);
            return;
        }

        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            FileLog.w("MiniAppsProxyController: WebView PROXY_OVERRIDE feature not supported");
            return;
        }

        VoipProxyController.ensureStartedForMiniAppsAsync(appCtx, ok -> {
            if (Boolean.TRUE.equals(ok) && MirrlyConfig.isMiniAppsProxyEnabled()) {
                applyOverrideOnUiThread(VoipProxyController.getPort(), null);
            }
        });
    }

    public static void ensureReadyBeforeLoad(Context context, Runnable onReady) {
        if (onReady == null) {
            return;
        }
        if (!MirrlyConfig.isMiniAppsProxyEnabled()
                || !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            onReady.run();
            return;
        }
        int currentPort = VoipProxyController.getPort();
        if (VoipProxyController.isActiveVerified() && appliedPort == currentPort && currentPort > 0) {
            onReady.run();
            return;
        }

        final Context appCtx = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        final AtomicBoolean fired = new AtomicBoolean(false);
        final Runnable fireOnce = () -> {
            if (fired.compareAndSet(false, true)) {
                AndroidUtilities.runOnUIThread(onReady);
            }
        };
        AndroidUtilities.runOnUIThread(fireOnce, 3000);

        VoipProxyController.ensureStartedForMiniAppsAsync(appCtx, ok -> {
            if (Boolean.TRUE.equals(ok) && MirrlyConfig.isMiniAppsProxyEnabled()) {
                applyOverrideOnUiThread(VoipProxyController.getPort(), fireOnce);
            } else {
                fireOnce.run();
            }
        });
    }

    private static void applyOverrideOnUiThread(int port, Runnable afterApplied) {
        AndroidUtilities.runOnUIThread(() -> {
            if (!MirrlyConfig.isMiniAppsProxyEnabled()
                    || !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
                    || port <= 0) {
                if (afterApplied != null) {
                    afterApplied.run();
                }
                return;
            }
            if (appliedPort == port) {
                if (afterApplied != null) {
                    afterApplied.run();
                }
                return;
            }
            try {
                ProxyConfig proxyConfig = new ProxyConfig.Builder()
                        .addProxyRule("socks5://127.0.0.1:" + port)
                        .addBypassRule("<local>")
                        .build();
                ProxyController.getInstance().setProxyOverride(proxyConfig, AndroidUtilities::runOnUIThread, () -> {
                    appliedPort = port;
                    FileLog.d("MiniAppsProxyController: applied WebView SOCKS5 127.0.0.1:" + port);
                    if (afterApplied != null) {
                        afterApplied.run();
                    }
                });
            } catch (Throwable t) {
                FileLog.e("MiniAppsProxyController: setProxyOverride failed", t);
                if (afterApplied != null) {
                    afterApplied.run();
                }
            }
        });
    }
}
