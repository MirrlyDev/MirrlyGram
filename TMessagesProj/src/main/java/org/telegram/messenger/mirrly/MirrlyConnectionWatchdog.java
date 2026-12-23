package org.telegram.messenger.mirrly;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.voip.VoIPService;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.MirrlyConnectionErrorSheet;
import org.telegram.utils.proxy.ProxySettings;

import java.lang.ref.WeakReference;

/**
 * Foreground-only proxy connection stall watchdog.
 * - Zero background or screen-off wakeups/polling.
 * - Detects continuous Connecting/ConnectingToProxy >= 12s while Android reports usable internet
 *   and no VoIP call is active, plus immediate hard local bind errors.
 * - Automatically reverts broken customized manual settings to developer defaults once per cycle.
 * - Pops up a native explanation sheet at most once per (networkGeneration, proxySignature),
 *   while exposing live stuck state for ProxyListActivity's "Send log to GitHub Issues" CTA.
 */
public final class MirrlyConnectionWatchdog {

    public static final long STUCK_THRESHOLD_MS = 12_000L;
    public static final long POST_CALIBRATION_VERIFY_MS = 14_000L;

    public static final class WatchdogPolicy {
        private WatchdogPolicy() {
        }

        public static boolean shouldEvaluate(
                boolean appForeground,
                boolean screenOn,
                boolean proxyEnabled,
                boolean networkUsable,
                boolean inCall,
                int connectionState
        ) {
            if (!appForeground || !screenOn || !proxyEnabled || !networkUsable || inCall) {
                return false;
            }
            return connectionState != ConnectionsManager.ConnectionStateConnected
                    && connectionState != ConnectionsManager.ConnectionStateUpdating;
        }

        public static boolean hasExceededThreshold(long stuckSinceElapsedMs, long nowElapsedMs, long thresholdMs) {
            if (stuckSinceElapsedMs <= 0L || nowElapsedMs < stuckSinceElapsedMs) {
                return false;
            }
            return (nowElapsedMs - stuckSinceElapsedMs) >= thresholdMs;
        }

        public static boolean shouldPopupForKey(@Nullable String lastShownKey, @NonNull String currentKey) {
            return !currentKey.equals(lastShownKey);
        }

        public static boolean isCalibrationDiagnosisFresh(long calGeneration, long currentNetworkGeneration) {
            if (calGeneration <= 0L) {
                return false;
            }
            return currentNetworkGeneration <= 0L || calGeneration == currentNetworkGeneration;
        }

        public static boolean shouldAutoRevertManualDefaults(int autoPilotMode, boolean manualModifiedFromDefaults) {
            // Only revert customized settings in explicit manual mode (0); never wipe settings
            // out from under FULL_AUTO (1) or EMERGENCY_RESCUE (2).
            return autoPilotMode == 0 && manualModifiedFromDefaults;
        }

        private static boolean isEmpty(@Nullable String s) {
            return s == null || s.isEmpty();
        }

        @NonNull
        public static String classifyDiagnosisCode(
                @Nullable String bindError,
                boolean systemVpnActive,
                @Nullable String calDiagCode,
                @Nullable String lastConnectStage,
                @Nullable String lastConnectError,
                @Nullable String lastDnsError,
                boolean rescueApplied
        ) {
            if (!isEmpty(bindError)) {
                return "PORT_BUSY";
            }
            if ("REGIONAL_WHITELIST".equals(calDiagCode)) {
                return "REGIONAL_WHITELIST";
            }
            if ("TSPU_CDN_THROTTLED".equals(calDiagCode)) {
                return "TSPU_CDN_THROTTLED";
            }
            if ("OFFLINE".equals(calDiagCode)) {
                return "ENGINE_OFFLINE";
            }
            if (systemVpnActive) {
                return "VPN_CONFLICT";
            }
            if (!isEmpty(lastDnsError) || "dns".equals(lastConnectStage)) {
                return "DNS_FAIL";
            }
            if ("tls_fail".equals(lastConnectStage) || "tls_timeout".equals(lastConnectStage)) {
                return "TLS_FAIL";
            }
            if ("ws_429".equals(lastConnectStage)) {
                return "RATE_LIMITED_429";
            }
            if ("ws_upgrade_fail".equals(lastConnectStage)) {
                return "WS_UPGRADE_FAIL";
            }
            if ("tcp_fail".equals(lastConnectStage)) {
                return "TCP_FAIL";
            }
            if (rescueApplied) {
                return "RESCUE_FAILED";
            }
            if (!isEmpty(lastConnectError)) {
                return "CONNECT_ERROR";
            }
            return "STUCK_UNKNOWN";
        }
    }

    public static final class DiagnosisSnapshot {
        @NonNull public final String code;
        @NonNull public final String title;
        @NonNull public final String detail;
        @NonNull public final String stageLine;
        public final boolean vpnActive;
        public final boolean revertedToDefaults;
        public final boolean calibrationFailedAfterApply;
        public final long stuckDurationMs;

        public DiagnosisSnapshot(
                @NonNull String code,
                @NonNull String title,
                @NonNull String detail,
                @NonNull String stageLine,
                boolean vpnActive,
                boolean revertedToDefaults,
                boolean calibrationFailedAfterApply,
                long stuckDurationMs
        ) {
            this.code = code;
            this.title = title;
            this.detail = detail;
            this.stageLine = stageLine;
            this.vpnActive = vpnActive;
            this.revertedToDefaults = revertedToDefaults;
            this.calibrationFailedAfterApply = calibrationFailedAfterApply;
            this.stuckDurationMs = stuckDurationMs;
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean appForeground = false;
    private static volatile WeakReference<Activity> activityRef = new WeakReference<>(null);
    private static volatile long stuckSinceElapsedMs = 0L;
    private static volatile long activeCheckToken = 0L;
    private static volatile boolean stuckForUi = false;
    private static volatile long networkGeneration = 1L;
    private static volatile String lastPopupKey = "";
    private static volatile String lastRevertedKey = "";
    private static volatile boolean awaitingPostCalibrationCheck = false;
    private static volatile long postCalibrationDeadlineElapsedMs = 0L;
    private static volatile boolean autoRecalRetriedThisGen = false;
    @Nullable
    private static volatile DiagnosisSnapshot lastDiagnosis = null;

    private static final Runnable checkRunnable = () -> {
        final long token = activeCheckToken;
        if (!appForeground || !ApplicationLoader.isScreenOn) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> evaluateBackground(token, false));
    };

    private MirrlyConnectionWatchdog() {
    }

    public static void onActivityResume(@Nullable Activity activity) {
        activityRef = new WeakReference<>(activity);
        appForeground = true;
        armOrEvaluate(0L);
    }

    public static void onActivityPause() {
        appForeground = false;
        MAIN.removeCallbacks(checkRunnable);
    }

    public static void onScreenSleep() {
        MAIN.removeCallbacks(checkRunnable);
    }

    public static void onScreenWake() {
        if (appForeground) {
            armOrEvaluate(800L);
        }
    }

    public static void onNetworkGenerationChanged(long generation) {
        networkGeneration = generation;
        stuckSinceElapsedMs = 0L;
        lastPopupKey = "";
        lastRevertedKey = "";
        autoRecalRetriedThisGen = false;
        awaitingPostCalibrationCheck = false;
        MirrlyConnectionDiagnostics.setLastRevertedToDefaults(false);
        if (stuckForUi) {
            stuckForUi = false;
            notifyDiagnosticsUiChanged();
        }
        if (appForeground && ApplicationLoader.isScreenOn) {
            armOrEvaluate(1200L);
        }
    }

    public static void onHardBindError(@NonNull String errorCode) {
        MirrlyConnectionDiagnostics.recordBindError(errorCode);
        stuckForUi = true;
        notifyDiagnosticsUiChanged();
        if (appForeground && ApplicationLoader.isScreenOn) {
            final long token = ++activeCheckToken;
            Utilities.globalQueue.postRunnable(() -> evaluateBackground(token, true));
        }
    }

    public static void onCalibrationAppliedStartedVerify() {
        awaitingPostCalibrationCheck = true;
        postCalibrationDeadlineElapsedMs = SystemClock.elapsedRealtime() + POST_CALIBRATION_VERIFY_MS;
        stuckSinceElapsedMs = SystemClock.elapsedRealtime();
        lastPopupKey = "";
        if (appForeground && ApplicationLoader.isScreenOn) {
            armOrEvaluate(POST_CALIBRATION_VERIFY_MS);
        }
    }

    public static void resetCooldownForUserRetry() {
        lastPopupKey = "";
        stuckSinceElapsedMs = SystemClock.elapsedRealtime();
        if (appForeground && ApplicationLoader.isScreenOn) {
            armOrEvaluate(STUCK_THRESHOLD_MS);
        }
    }

    public static void onConnectionStateChanged(int account, int state) {
        if (account != UserConfig.selectedAccount) {
            return;
        }
        if (state == ConnectionsManager.ConnectionStateConnected
                || state == ConnectionsManager.ConnectionStateUpdating) {
            stuckSinceElapsedMs = 0L;
            awaitingPostCalibrationCheck = false;
            postCalibrationDeadlineElapsedMs = 0L;
            MirrlyConnectionDiagnostics.clearBindError();
            if (stuckForUi || lastDiagnosis != null) {
                stuckForUi = false;
                lastDiagnosis = null;
                notifyDiagnosticsUiChanged();
            }
            MAIN.removeCallbacks(checkRunnable);
            return;
        }
        if (!appForeground || !ApplicationLoader.isScreenOn) {
            return;
        }
        if (stuckSinceElapsedMs == 0L) {
            stuckSinceElapsedMs = SystemClock.elapsedRealtime();
        }
        long elapsed = SystemClock.elapsedRealtime() - stuckSinceElapsedMs;
        long wait = Math.max(200L, STUCK_THRESHOLD_MS - elapsed);
        armOrEvaluate(wait);
    }

    public static boolean isTelegramConnectedAnyAccount() {
        try {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (UserConfig.getInstance(a).isClientActivated()) {
                    int st = ConnectionsManager.getInstance(a).getConnectionState();
                    if (st == ConnectionsManager.ConnectionStateConnected
                            || st == ConnectionsManager.ConnectionStateUpdating) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    public static boolean isStuckForUi() {
        return stuckForUi;
    }

    public static long getCurrentStuckDurationMs() {
        long s = stuckSinceElapsedMs;
        if (s <= 0L) {
            return 0L;
        }
        return Math.max(0L, SystemClock.elapsedRealtime() - s);
    }

    @Nullable
    public static DiagnosisSnapshot getLastDiagnosis() {
        return lastDiagnosis;
    }

    @NonNull
    public static DiagnosisSnapshot buildSnapshotNow() {
        DiagnosisSnapshot existing = lastDiagnosis;
        if (existing != null && stuckForUi) {
            return existing;
        }
        return captureDiagnosisInternal(getCurrentStuckDurationMs(), false, false);
    }

    private static void armOrEvaluate(long delayMs) {
        MAIN.removeCallbacks(checkRunnable);
        if (!appForeground || !ApplicationLoader.isScreenOn) {
            return;
        }
        activeCheckToken++;
        MAIN.postDelayed(checkRunnable, Math.max(100L, delayMs));
    }

    private static void evaluateBackground(long token, boolean forceHardError) {
        if (token != activeCheckToken || !appForeground || !ApplicationLoader.isScreenOn) {
            return;
        }
        boolean proxyEnabled = SharedConfig.isProxyEnabled() && SharedConfig.currentProxy != null;
        boolean usableNet = MirrlyEngineController.isNetworkAvailableForProxy();
        boolean inCall = VoIPService.getSharedInstance() != null;
        int state = ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();

        if (!forceHardError && !WatchdogPolicy.shouldEvaluate(appForeground, ApplicationLoader.isScreenOn, proxyEnabled, usableNet, inCall, state)) {
            if (!proxyEnabled || state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating) {
                stuckSinceElapsedMs = 0L;
                if (stuckForUi) {
                    stuckForUi = false;
                    notifyDiagnosticsUiChanged();
                }
            }
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (stuckSinceElapsedMs == 0L) {
            stuckSinceElapsedMs = now;
        }
        long threshold = awaitingPostCalibrationCheck ? POST_CALIBRATION_VERIFY_MS : STUCK_THRESHOLD_MS;
        if (!forceHardError && !WatchdogPolicy.hasExceededThreshold(stuckSinceElapsedMs, now, threshold)) {
            long wait = Math.max(500L, threshold - (now - stuckSinceElapsedMs));
            MAIN.postDelayed(checkRunnable, wait);
            return;
        }

        boolean isLocal = SharedConfig.currentProxy != null
                && SharedConfig.currentProxy.settings != null
                && MirrlyConfig.LOCALHOST.equals(SharedConfig.currentProxy.settings.getAddress());
        boolean vpnActive = MirrlyConnectionDiagnostics.isSystemVpnActive(ApplicationLoader.applicationContext);
        String cycleKey = buildCycleKey(vpnActive);

        boolean revertedNow = false;
        boolean calibrationFailed = false;

        // Q2 rule: If customized manual settings fail (stuck >= 12s online) in manual mode (0),
        // revert permanently to developer defaults once.
        if (!forceHardError
                && isLocal
                && WatchdogPolicy.shouldAutoRevertManualDefaults(
                        MirrlyConfig.autoPilotMode,
                        MirrlyConfig.areManualSettingsModifiedFromDefaults())
                && !cycleKey.equals(lastRevertedKey)) {
            lastRevertedKey = cycleKey;
            revertedNow = true;
            MirrlyConnectionDiagnostics.setLastRevertedToDefaults(true);
            MirrlyConnectionDiagnostics.recordEvent("fallback_defaults", "Custom manual settings stuck >= 12s; applying developer defaults");
            MirrlyConfig.applyDeveloperNetworkDefaultsAndRestart();
        } else if (awaitingPostCalibrationCheck) {
            awaitingPostCalibrationCheck = false;
            calibrationFailed = true;
            MirrlyConnectionDiagnostics.recordEvent("autopilot_verify_fail", "Calibrated profile did not connect within 14s");
            if (!autoRecalRetriedThisGen && MirrlyConfig.autoPilotMode == 1) {
                autoRecalRetriedThisGen = true;
                MirrlyEngineController.triggerAutoPilotAsync(true);
            }
        }

        long stuckMs = Math.max(threshold, now - stuckSinceElapsedMs);
        DiagnosisSnapshot snap = captureDiagnosisInternal(stuckMs, revertedNow, calibrationFailed);
        lastDiagnosis = snap;
        stuckForUi = true;
        MirrlyConnectionDiagnostics.recordEvent("watchdog_trip", snap.code + " stuckMs=" + stuckMs + " vpn=" + vpnActive);
        notifyDiagnosticsUiChanged();

        if (WatchdogPolicy.shouldPopupForKey(lastPopupKey, cycleKey) || forceHardError) {
            lastPopupKey = cycleKey;
            AndroidUtilities.runOnUIThread(() -> {
                Activity act = activityRef.get();
                if (act == null || act.isFinishing() || act.isDestroyed() || !appForeground) {
                    return;
                }
                if (VoIPService.getSharedInstance() != null) {
                    return;
                }
                MirrlyConnectionErrorSheet.show(act, snap);
            });
        }
    }

    @NonNull
    private static String buildCycleKey(boolean vpnActive) {
        String proxySig = "none";
        if (SharedConfig.currentProxy != null && SharedConfig.currentProxy.settings != null) {
            ProxySettings ps = SharedConfig.currentProxy.settings;
            boolean local = MirrlyConfig.LOCALHOST.equals(ps.getAddress());
            proxySig = ps.getType() + ":" + (local ? ps.getPort() : "ext") + ":" + local;
        }
        return networkGeneration + "|" + proxySig + "|vpn=" + vpnActive;
    }

    @NonNull
    private static DiagnosisSnapshot captureDiagnosisInternal(
            long stuckMs,
            boolean revertedNow,
            boolean calibrationFailed
    ) {
        String bindErr = MirrlyConnectionDiagnostics.getLastBindError();
        boolean vpnActive = MirrlyConnectionDiagnostics.isSystemVpnActive(ApplicationLoader.applicationContext);
        String calDiag = "";
        String rescueReason = "";
        boolean rescueApplied = false;
        boolean rescueRecovered = false;
        String lastStage = "";
        String lastErr = "";
        String lastDnsErr = "";
        String lastPktErr = "";

        try {
            String calJson = MirrlyEngineController.getAutoCalibrationStatusJson();
            if (!TextUtils.isEmpty(calJson)) {
                JSONObject obj = new JSONObject(calJson);
                long calGen = obj.optLong("generation", 0L);
                boolean calFresh = WatchdogPolicy.isCalibrationDiagnosisFresh(calGen, networkGeneration);
                if (calFresh) {
                    rescueApplied = obj.optBoolean("emergency_rescue_applied", false);
                    rescueReason = obj.optString("emergency_rescue_reason", "");
                    rescueRecovered = obj.optBoolean("emergency_rescue_recovered", false);
                    JSONObject prof = obj.optJSONObject("applied_profile");
                    if (prof != null) {
                        calDiag = prof.optString("diagnosis_code", "");
                    }
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }

        try {
            String statsJson = MirrlyEngineController.getStatsJson();
            if (!TextUtils.isEmpty(statsJson)) {
                JSONObject st = new JSONObject(statsJson);
                lastStage = st.optString("last_connect_stage", "");
                lastErr = st.optString("last_connect_error", "");
                lastDnsErr = st.optString("last_dns_error", "");
                lastPktErr = st.optString("last_packet_error", "");
            }
        } catch (Throwable ignore) {
        }

        String code = WatchdogPolicy.classifyDiagnosisCode(
                bindErr, vpnActive, calDiag, lastStage, lastErr, lastDnsErr, rescueApplied && !rescueRecovered
        );
        String title;
        String detail;
        switch (code) {
            case "PORT_BUSY":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitlePortBusy);
                detail = LocaleController.formatString(R.string.MirrlyConnDiagDescPortBusy, bindErr);
                break;
            case "REGIONAL_WHITELIST":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitleWhitelist);
                detail = LocaleController.getString(R.string.MirrlyConnDiagDescWhitelist);
                break;
            case "TSPU_CDN_THROTTLED":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitleTspu);
                detail = LocaleController.getString(R.string.MirrlyConnDiagDescTspu);
                break;
            case "ENGINE_OFFLINE":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitleEngineOffline);
                detail = LocaleController.getString(R.string.MirrlyConnDiagDescEngineOffline);
                break;
            case "VPN_CONFLICT":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitleVpn);
                detail = LocaleController.getString(R.string.MirrlyConnDiagDescVpn);
                break;
            case "DNS_FAIL":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitleDns);
                detail = LocaleController.getString(R.string.MirrlyConnDiagDescDns);
                break;
            case "TLS_FAIL":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitleTls);
                detail = LocaleController.getString(R.string.MirrlyConnDiagDescTls);
                break;
            case "RATE_LIMITED_429":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitle429);
                detail = LocaleController.getString(R.string.MirrlyConnDiagDesc429);
                break;
            case "RESCUE_FAILED":
                title = LocaleController.getString(R.string.MirrlyConnDiagTitleRescue);
                detail = LocaleController.formatString(R.string.MirrlyConnDiagDescRescue, TextUtils.isEmpty(rescueReason) ? "active" : rescueReason);
                break;
            default:
                title = LocaleController.getString(R.string.MirrlyConnDiagTitleGeneric);
                detail = LocaleController.getString(R.string.MirrlyConnDiagDescGeneric);
                break;
        }

        if (revertedNow) {
            detail = LocaleController.getString(R.string.MirrlyConnDiagRevertedBanner) + "\n" + detail;
        } else if (calibrationFailed) {
            detail = LocaleController.getString(R.string.MirrlyConnDiagCalFailedBanner) + "\n" + detail;
        }

        StringBuilder stageSb = new StringBuilder();
        boolean nonErrorStage = "tcp_ok".equals(lastStage)
                || "ws_101".equals(lastStage)
                || "autopilot_done".equals(lastStage)
                || "autopilot_applied".equals(lastStage);
        if (!TextUtils.isEmpty(lastStage) && (!nonErrorStage || (TextUtils.isEmpty(lastErr) && TextUtils.isEmpty(lastPktErr)))) {
            stageSb.append(lastStage);
        }
        if (!TextUtils.isEmpty(lastErr)) {
            if (stageSb.length() > 0) stageSb.append(": ");
            stageSb.append(MirrlyConnectionDiagnostics.sanitizeForExport(lastErr, MirrlyConfig.workerDomain, null));
        } else if (!TextUtils.isEmpty(lastPktErr)) {
            if (stageSb.length() > 0) stageSb.append(": ");
            stageSb.append(MirrlyConnectionDiagnostics.sanitizeForExport(lastPktErr, MirrlyConfig.workerDomain, null));
        }
        if (stageSb.length() == 0) {
            stageSb.append(MirrlyConnectionDiagnostics.formatConnectionState(
                    ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState()
            ));
        }

        return new DiagnosisSnapshot(
                code,
                title,
                detail,
                stageSb.toString(),
                vpnActive,
                revertedNow || MirrlyConnectionDiagnostics.wasLastRevertedToDefaults(),
                calibrationFailed,
                stuckMs
        );
    }

    private static void notifyDiagnosticsUiChanged() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyProxyDiagnosticsChanged)
        );
    }
}
