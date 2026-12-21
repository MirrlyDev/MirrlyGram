package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;

/**
 * Coordinates MirrlyGram's own automatic power-saving (Auto-Eco) profile,
 * adaptive background push keep-alive interval, and lossless backup/restore
 * of user settings when entering or leaving Eco mode.
 */
public final class MirrlyPowerPolicy {

    private static final String KEY_ECO_ACTIVE = "power_eco_active_v1";
    private static final String KEY_SAVED_LIQUID_EVERYWHERE = "power_eco_saved_liquid_everywhere";
    private static final String KEY_SAVED_LIQUID_LENS = "power_eco_saved_liquid_lens";
    private static final String KEY_SAVED_GLASS_BLUR = "power_eco_saved_glass_blur";
    private static final String KEY_SAVED_VIBRATIONS = "power_eco_saved_vibrations";
    private static final String KEY_SAVED_DUAL_TRANSPORT = "power_eco_saved_dual_transport";
    private static final String KEY_SAVED_FLOWSEAL = "power_eco_saved_flowseal";
    private static final String KEY_SAVED_LITEMODE_FLAGS = "power_eco_saved_litemode_flags";
    private static final String KEY_APPLIED_MASK = "power_eco_applied_mask";

    private static final int ECO_LITE_FLAGS_MASK =
            LiteMode.FLAG_PARTICLES
                    | LiteMode.FLAG_CHAT_THANOS
                    | LiteMode.FLAG_AUTOPLAY_VIDEOS
                    | LiteMode.FLAG_AUTOPLAY_GIFS;

    private static final int HYSTERESIS_PERCENT = 3;
    private static final int BATTERY_THERMAL_NONE = 0;
    private static final int BATTERY_THERMAL_LIGHT = 1;
    private static final int BATTERY_THERMAL_MODERATE = 2;
    private static final int BATTERY_THERMAL_SEVERE = 3;

    private static final Object LOCK = new Object();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static volatile boolean ecoActive = false;
    private static volatile boolean loaded = false;
    private static volatile int lastThermalStatus = 0;
    private static volatile boolean benchmarkThermalHold = false;

    public static void setBenchmarkThermalHold(boolean hold) {
        benchmarkThermalHold = hold;
    }

    private MirrlyPowerPolicy() {
    }

    private static void ensureLoadedLocked() {
        if (loaded || ApplicationLoader.applicationContext == null) {
            return;
        }
        try {
            SharedPreferences prefs = MirrlyConfig.getPowerPrefs();
            ecoActive = prefs.getBoolean(KEY_ECO_ACTIVE, false);
            loaded = true;
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static boolean isAutoEcoArmed() {
        return MirrlyConfig.getPowerAutoEcoLevel() > 0
                || MirrlyConfig.isPowerFollowSystemSaver()
                || MirrlyConfig.getPowerEcoThermalLevel() > MirrlyConfig.POWER_THERMAL_ECO_OFF;
    }

    /**
     * Maps Android battery temperature (tenths of C) to PowerManager-compatible thermal tiers
     * so devices whose vendor HAL keeps {@code getCurrentThermalStatus()} at 0 still trigger
     * thermal protections cleanly. Charging allows a +2.0 C safety margin.
     */
    public static int mapBatteryTempToThermalStatus(int tempTenthsC, boolean isCharging) {
        if (tempTenthsC <= 0) {
            return BATTERY_THERMAL_NONE;
        }
        int chargeMargin = isCharging ? 20 : 0;
        if (tempTenthsC >= 425 + chargeMargin) {
            return BATTERY_THERMAL_SEVERE;
        }
        if (tempTenthsC >= 410 + chargeMargin) {
            return BATTERY_THERMAL_MODERATE;
        }
        if (tempTenthsC >= 390 + chargeMargin) {
            return BATTERY_THERMAL_LIGHT;
        }
        return BATTERY_THERMAL_NONE;
    }

    public static void onThermalStatusChanged(int thermalStatus) {
        lastThermalStatus = thermalStatus;
        MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
        evaluate(snap.batteryLevel, snap.isCharging, snap.systemPowerSaveMode, thermalStatus);
    }

    public static boolean isAutoEcoActive() {
        if (!loaded) {
            synchronized (LOCK) {
                ensureLoadedLocked();
            }
        }
        return ecoActive;
    }

    public static boolean isCurrentlyOnWifi() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return false;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
                if (caps != null) {
                    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
                }
            }
            if (cm != null) {
                NetworkInfo info = cm.getActiveNetworkInfo();
                if (info != null && info.isConnectedOrConnecting()) {
                    int type = info.getType();
                    return type == ConnectivityManager.TYPE_WIFI || type == ConnectivityManager.TYPE_ETHERNET;
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    /**
     * Returns the effective interval (in milliseconds) for background push keep-alive alarms,
     * respecting split Wi-Fi / Mobile profiles, charging state, and active Auto-Eco override.
     */
    public static long getEffectivePushKeepAliveIntervalMs() {
        boolean onWifi = isCurrentlyOnWifi();
        int userMinutes = onWifi
                ? MirrlyConfig.getPowerPushWifiIntervalMinutes()
                : MirrlyConfig.getPowerPushMobileIntervalMinutes();
        int effectiveMinutes = userMinutes;
        boolean ecoOverride = isAutoEcoActive()
                && ((MirrlyConfig.getPowerEcoMask() & MirrlyConfig.POWER_ECO_FLAG_PUSH_INTERVAL) != 0)
                && MirrlyConfig.isPushRespectEcoInterval();
        if (ecoOverride) {
            effectiveMinutes = Math.max(userMinutes, onWifi ? 20 : 10);
        } else if (MirrlyConfig.isPushChargeBoost()) {
            MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
            if (snap.isCharging) {
                effectiveMinutes = Math.min(userMinutes, onWifi ? 5 : 2);
            }
        }
        return Math.max(1, effectiveMinutes) * 60_000L;
    }

    /**
     * Returns the upper safety timeout (in milliseconds) for partial WakeLocks during
     * background push ticks. {@link MirrlyPushKeepAliveController} releases the lock early
     * (~650 ms) once sockets sync, so this cap acts only as a worst-case ceiling.
     */
    public static long getEffectivePushWakeLockTimeoutMs() {
        int customMs = MirrlyConfig.getPushWakeLockTimeoutMs();
        if (customMs > 0) {
            return isAutoEcoActive() ? Math.min(customMs, 2_500L) : customMs;
        }
        if (isAutoEcoActive()) {
            return 2_500L;
        }
        if (isCurrentlyOnWifi()) {
            return 3_500L;
        }
        return 5_000L;
    }

    public static int getEffectivePushKeepAliveMinutes() {
        return (int) Math.max(1L, getEffectivePushKeepAliveIntervalMs() / 60_000L);
    }

    public static void onPushIntervalConfigChanged() {
        reschedulePushAlarmIfNeeded();
        if (ApplicationLoader.applicationContext != null) {
            org.telegram.messenger.NotificationsService.refreshForegroundNotification(ApplicationLoader.applicationContext);
        }
    }

    public static void evaluateAsync() {
        MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
        evaluate(snap.batteryLevel, snap.isCharging, snap.systemPowerSaveMode, Math.max(snap.thermalStatus, lastThermalStatus));
    }

    public static void evaluate(int batteryLevel, boolean isCharging, boolean systemPowerSave) {
        MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
        evaluate(batteryLevel, isCharging, systemPowerSave, Math.max(snap.thermalStatus, lastThermalStatus));
    }

    private static void runOnMainThread(@NonNull Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else if (ApplicationLoader.applicationHandler != null) {
            AndroidUtilities.runOnUIThread(task);
        } else {
            MAIN_HANDLER.post(task);
        }
    }

    public static void evaluate(int batteryLevel, boolean isCharging, boolean systemPowerSave, int thermalStatus) {
        if (ApplicationLoader.applicationContext == null) {
            return;
        }
        runOnMainThread(() -> evaluateInternal(batteryLevel, isCharging, systemPowerSave, thermalStatus));
    }

    private static void evaluateInternal(int batteryLevel, boolean isCharging, boolean systemPowerSave, int thermalStatus) {
        if (ApplicationLoader.applicationContext == null || benchmarkThermalHold) {
            return;
        }
        MirrlyConfig.load();
        int effectiveThermal = thermalStatus;
        try {
            MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
            if (snap != null) {
                effectiveThermal = Math.max(effectiveThermal, mapBatteryTempToThermalStatus(snap.tempTenthsC, isCharging));
            }
        } catch (Throwable ignore) {
        }
        lastThermalStatus = effectiveThermal > 0 ? effectiveThermal : 0;
        int threshold = MirrlyConfig.getPowerAutoEcoLevel();
        boolean followSystem = MirrlyConfig.isPowerFollowSystemSaver();
        int thermalTrigger = MirrlyConfig.getPowerEcoThermalLevel();
        boolean pauseOnCharge = MirrlyConfig.isPowerEcoPauseOnCharge();

        boolean changed = false;
        Boolean pendingDualTransport = null;
        Boolean pendingFlowseal = null;
        synchronized (LOCK) {
            ensureLoadedLocked();
            boolean shouldBeActive = computeTargetState(
                    threshold,
                    followSystem,
                    thermalTrigger,
                    pauseOnCharge,
                    batteryLevel,
                    isCharging,
                    systemPowerSave,
                    effectiveThermal,
                    ecoActive
            );
            if (shouldBeActive != ecoActive) {
                if (shouldBeActive) {
                    engageEcoLocked();
                } else {
                    disengageEcoLocked();
                }
                changed = true;
                pendingDualTransport = MirrlyConfig.dualTransportEnabled;
                pendingFlowseal = MirrlyConfig.flowsealPerDcEnabled;
            }
        }
        if (changed) {
            applyDeferredEngineChanges(pendingDualTransport, pendingFlowseal);
            reschedulePushAlarmIfNeeded();
            MirrlyEngineController.syncPowerState();
            org.telegram.utils.glass.GlassEngine.notifyGlassSettingsChanged();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerPolicyChanged);
        }
    }

    /**
     * Reconciles applied flags if the user toggled individual eco rules while Auto-Eco is active.
     */
    public static void reconcileIfActive() {
        if (ApplicationLoader.applicationContext == null) {
            return;
        }
        runOnMainThread(MirrlyPowerPolicy::reconcileIfActiveInternal);
    }

    private static void reconcileIfActiveInternal() {
        if (ApplicationLoader.applicationContext == null) {
            return;
        }
        boolean changed = false;
        Boolean pendingDualTransport = null;
        Boolean pendingFlowseal = null;
        synchronized (LOCK) {
            ensureLoadedLocked();
            if (!ecoActive) {
                return;
            }
            changed = reconcileMaskLocked();
            if (changed) {
                pendingDualTransport = MirrlyConfig.dualTransportEnabled;
                pendingFlowseal = MirrlyConfig.flowsealPerDcEnabled;
            }
        }
        if (changed) {
            applyDeferredEngineChanges(pendingDualTransport, pendingFlowseal);
            reschedulePushAlarmIfNeeded();
            MirrlyEngineController.syncPowerState();
            org.telegram.utils.glass.GlassEngine.notifyGlassSettingsChanged();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerPolicyChanged);
        }
    }

    private static void applyDeferredEngineChanges(@Nullable Boolean dualTransport, @Nullable Boolean flowseal) {
        if (dualTransport != null) {
            try {
                MirrlyEngineController.applyDualTransportEnabled(dualTransport);
            } catch (Throwable ignore) {
            }
        }
        if (flowseal != null) {
            try {
                MirrlyEngineController.applyFlowsealPerDcEnabled(flowseal);
            } catch (Throwable ignore) {
            }
        }
    }

    private static boolean computeTargetState(
            int threshold,
            boolean followSystem,
            int thermalTrigger,
            boolean pauseOnCharge,
            int batteryLevel,
            boolean isCharging,
            boolean systemPowerSave,
            int thermalStatus,
            boolean currentlyActive
    ) {
        if (threshold >= 100) {
            return true;
        }
        if (isCharging && pauseOnCharge) {
            return false;
        }
        if (followSystem && systemPowerSave) {
            return true;
        }
        if (thermalTrigger > MirrlyConfig.POWER_THERMAL_ECO_OFF) {
            int requiredStatus = thermalTrigger == MirrlyConfig.POWER_THERMAL_ECO_LIGHT
                    ? BATTERY_THERMAL_LIGHT
                    : (thermalTrigger == MirrlyConfig.POWER_THERMAL_ECO_SEVERE
                    ? BATTERY_THERMAL_SEVERE
                    : BATTERY_THERMAL_MODERATE);
            if (thermalStatus >= requiredStatus) {
                return true;
            }
        }
        if (threshold <= 0 || batteryLevel < 0) {
            return false;
        }
        if (currentlyActive) {
            int disengageLevel = Math.min(100, threshold + HYSTERESIS_PERCENT);
            return batteryLevel < disengageLevel;
        }
        return batteryLevel <= threshold;
    }

    private static void saveLiteModeEcoStateLocked(@NonNull SharedPreferences.Editor editor) {
        int current = LiteMode.getValue(true);
        editor.putInt(KEY_SAVED_LITEMODE_FLAGS, current & ECO_LITE_FLAGS_MASK);
        if ((current & ECO_LITE_FLAGS_MASK) != 0) {
            LiteMode.setAllFlags(current & ~ECO_LITE_FLAGS_MASK);
        }
    }

    private static void restoreLiteModeEcoStateLocked(@NonNull SharedPreferences prefs, @Nullable SharedPreferences.Editor editor) {
        if (!prefs.contains(KEY_SAVED_LITEMODE_FLAGS)) {
            return;
        }
        int savedBits = prefs.getInt(KEY_SAVED_LITEMODE_FLAGS, 0) & ECO_LITE_FLAGS_MASK;
        int current = LiteMode.getValue(true);
        int next = (current & ~ECO_LITE_FLAGS_MASK) | savedBits;
        if (next != current) {
            LiteMode.setAllFlags(next);
        }
        if (editor != null) {
            editor.remove(KEY_SAVED_LITEMODE_FLAGS);
        }
    }

    private static void setDualTransportConfigOnly(boolean enabled) {
        MirrlyConfig.dualTransportEnabled = enabled;
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPowerPrefs().edit().putBoolean("dual_transport_enabled", enabled).apply();
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    private static void setFlowsealConfigOnly(boolean enabled) {
        MirrlyConfig.flowsealPerDcEnabled = enabled;
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPowerPrefs().edit().putBoolean("flowseal_per_dc_enabled", enabled).apply();
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        );
    }

    private static void engageEcoLocked() {
        SharedPreferences prefs = MirrlyConfig.getPowerPrefs();
        int targetMask = MirrlyConfig.getPowerEcoMask();
        int appliedMask = 0;

        SharedPreferences.Editor editor = prefs.edit();
        editor.putBoolean(KEY_ECO_ACTIVE, true);

        if ((targetMask & MirrlyConfig.POWER_ECO_FLAG_LIQUID_EVERYWHERE) != 0) {
            boolean prev = MirrlyConfig.isLiquidGlassEverywhere();
            editor.putBoolean(KEY_SAVED_LIQUID_EVERYWHERE, prev);
            if (prev) {
                MirrlyConfig.setLiquidGlassEverywhere(false);
            }
            appliedMask |= MirrlyConfig.POWER_ECO_FLAG_LIQUID_EVERYWHERE;
        }
        if ((targetMask & MirrlyConfig.POWER_ECO_FLAG_GLASS_BLUR) != 0) {
            boolean prevBlur = MirrlyConfig.isGlassBlurEnabled();
            boolean prevLens = MirrlyConfig.isGlassLiquidEnabled();
            editor.putBoolean(KEY_SAVED_GLASS_BLUR, prevBlur);
            editor.putBoolean(KEY_SAVED_LIQUID_LENS, prevLens);
            if (prevLens) {
                MirrlyConfig.setGlassLiquidEnabled(false);
            }
            if (prevBlur) {
                MirrlyConfig.setGlassBlurEnabled(false);
            }
            appliedMask |= MirrlyConfig.POWER_ECO_FLAG_GLASS_BLUR;
        }
        if ((targetMask & MirrlyConfig.POWER_ECO_FLAG_VIBRATIONS) != 0) {
            boolean prev = MirrlyConfig.isDisableAllVibrations();
            editor.putBoolean(KEY_SAVED_VIBRATIONS, prev);
            if (!prev) {
                MirrlyConfig.setDisableAllVibrations(true);
            }
            appliedMask |= MirrlyConfig.POWER_ECO_FLAG_VIBRATIONS;
        }
        if ((targetMask & MirrlyConfig.POWER_ECO_FLAG_GLASS_QUALITY) != 0) {
            appliedMask |= MirrlyConfig.POWER_ECO_FLAG_GLASS_QUALITY;
        }
        if ((targetMask & MirrlyConfig.POWER_ECO_FLAG_LITEMODE) != 0) {
            saveLiteModeEcoStateLocked(editor);
            appliedMask |= MirrlyConfig.POWER_ECO_FLAG_LITEMODE;
        }
        if ((targetMask & MirrlyConfig.POWER_ECO_FLAG_PUSH_INTERVAL) != 0) {
            appliedMask |= MirrlyConfig.POWER_ECO_FLAG_PUSH_INTERVAL;
        }

        editor.putInt(KEY_APPLIED_MASK, appliedMask);
        editor.apply();
        ecoActive = true;
    }

    private static void disengageEcoLocked() {
        SharedPreferences prefs = MirrlyConfig.getPowerPrefs();
        int appliedMask = prefs.getInt(KEY_APPLIED_MASK, 0);

        if ((appliedMask & MirrlyConfig.POWER_ECO_FLAG_LIQUID_EVERYWHERE) != 0 && prefs.contains(KEY_SAVED_LIQUID_EVERYWHERE)) {
            boolean saved = prefs.getBoolean(KEY_SAVED_LIQUID_EVERYWHERE, true);
            MirrlyConfig.setLiquidGlassEverywhere(saved);
        }
        if ((appliedMask & MirrlyConfig.POWER_ECO_FLAG_GLASS_BLUR) != 0) {
            if (prefs.contains(KEY_SAVED_LIQUID_LENS)) {
                MirrlyConfig.setGlassLiquidEnabled(prefs.getBoolean(KEY_SAVED_LIQUID_LENS, true));
            }
            if (prefs.contains(KEY_SAVED_GLASS_BLUR)) {
                MirrlyConfig.setGlassBlurEnabled(prefs.getBoolean(KEY_SAVED_GLASS_BLUR, true));
            }
        }
        if ((appliedMask & MirrlyConfig.POWER_ECO_FLAG_VIBRATIONS) != 0 && prefs.contains(KEY_SAVED_VIBRATIONS)) {
            boolean saved = prefs.getBoolean(KEY_SAVED_VIBRATIONS, false);
            MirrlyConfig.setDisableAllVibrations(saved);
        }
        if ((appliedMask & MirrlyConfig.POWER_ECO_FLAG_DUAL_TRANSPORT) != 0 && prefs.contains(KEY_SAVED_DUAL_TRANSPORT)) {
            setDualTransportConfigOnly(prefs.getBoolean(KEY_SAVED_DUAL_TRANSPORT, false));
        }
        if ((appliedMask & MirrlyConfig.POWER_ECO_FLAG_FLOWSEAL) != 0 && prefs.contains(KEY_SAVED_FLOWSEAL)) {
            setFlowsealConfigOnly(prefs.getBoolean(KEY_SAVED_FLOWSEAL, false));
        }
        if ((appliedMask & MirrlyConfig.POWER_ECO_FLAG_LITEMODE) != 0) {
            restoreLiteModeEcoStateLocked(prefs, null);
        }

        prefs.edit()
                .putBoolean(KEY_ECO_ACTIVE, false)
                .putInt(KEY_APPLIED_MASK, 0)
                .remove(KEY_SAVED_LIQUID_EVERYWHERE)
                .remove(KEY_SAVED_LIQUID_LENS)
                .remove(KEY_SAVED_GLASS_BLUR)
                .remove(KEY_SAVED_VIBRATIONS)
                .remove(KEY_SAVED_DUAL_TRANSPORT)
                .remove(KEY_SAVED_FLOWSEAL)
                .remove(KEY_SAVED_LITEMODE_FLAGS)
                .apply();
        ecoActive = false;
    }

    private static boolean reconcileMaskLocked() {
        SharedPreferences prefs = MirrlyConfig.getPowerPrefs();
        int targetMask = MirrlyConfig.getPowerEcoMask();
        int appliedMask = prefs.getInt(KEY_APPLIED_MASK, 0);
        if (targetMask == appliedMask) {
            return false;
        }

        SharedPreferences.Editor editor = prefs.edit();
        int nextApplied = appliedMask;

        // Liquid glass everywhere
        boolean wantLiquid = (targetMask & MirrlyConfig.POWER_ECO_FLAG_LIQUID_EVERYWHERE) != 0;
        boolean hadLiquid = (appliedMask & MirrlyConfig.POWER_ECO_FLAG_LIQUID_EVERYWHERE) != 0;
        if (wantLiquid && !hadLiquid) {
            boolean prev = MirrlyConfig.isLiquidGlassEverywhere();
            editor.putBoolean(KEY_SAVED_LIQUID_EVERYWHERE, prev);
            if (prev) {
                MirrlyConfig.setLiquidGlassEverywhere(false);
            }
            nextApplied |= MirrlyConfig.POWER_ECO_FLAG_LIQUID_EVERYWHERE;
        } else if (!wantLiquid && hadLiquid) {
            if (prefs.contains(KEY_SAVED_LIQUID_EVERYWHERE)) {
                MirrlyConfig.setLiquidGlassEverywhere(prefs.getBoolean(KEY_SAVED_LIQUID_EVERYWHERE, true));
                editor.remove(KEY_SAVED_LIQUID_EVERYWHERE);
            }
            nextApplied &= ~MirrlyConfig.POWER_ECO_FLAG_LIQUID_EVERYWHERE;
        }

        // Glass blur & liquid lens
        boolean wantBlur = (targetMask & MirrlyConfig.POWER_ECO_FLAG_GLASS_BLUR) != 0;
        boolean hadBlur = (appliedMask & MirrlyConfig.POWER_ECO_FLAG_GLASS_BLUR) != 0;
        if (wantBlur && !hadBlur) {
            boolean prevBlur = MirrlyConfig.isGlassBlurEnabled();
            boolean prevLens = MirrlyConfig.isGlassLiquidEnabled();
            editor.putBoolean(KEY_SAVED_GLASS_BLUR, prevBlur);
            editor.putBoolean(KEY_SAVED_LIQUID_LENS, prevLens);
            if (prevLens) {
                MirrlyConfig.setGlassLiquidEnabled(false);
            }
            if (prevBlur) {
                MirrlyConfig.setGlassBlurEnabled(false);
            }
            nextApplied |= MirrlyConfig.POWER_ECO_FLAG_GLASS_BLUR;
        } else if (!wantBlur && hadBlur) {
            if (prefs.contains(KEY_SAVED_LIQUID_LENS)) {
                MirrlyConfig.setGlassLiquidEnabled(prefs.getBoolean(KEY_SAVED_LIQUID_LENS, true));
                editor.remove(KEY_SAVED_LIQUID_LENS);
            }
            if (prefs.contains(KEY_SAVED_GLASS_BLUR)) {
                MirrlyConfig.setGlassBlurEnabled(prefs.getBoolean(KEY_SAVED_GLASS_BLUR, true));
                editor.remove(KEY_SAVED_GLASS_BLUR);
            }
            nextApplied &= ~MirrlyConfig.POWER_ECO_FLAG_GLASS_BLUR;
        }

        // Vibrations
        boolean wantVib = (targetMask & MirrlyConfig.POWER_ECO_FLAG_VIBRATIONS) != 0;
        boolean hadVib = (appliedMask & MirrlyConfig.POWER_ECO_FLAG_VIBRATIONS) != 0;
        if (wantVib && !hadVib) {
            boolean prev = MirrlyConfig.isDisableAllVibrations();
            editor.putBoolean(KEY_SAVED_VIBRATIONS, prev);
            if (!prev) {
                MirrlyConfig.setDisableAllVibrations(true);
            }
            nextApplied |= MirrlyConfig.POWER_ECO_FLAG_VIBRATIONS;
        } else if (!wantVib && hadVib) {
            if (prefs.contains(KEY_SAVED_VIBRATIONS)) {
                MirrlyConfig.setDisableAllVibrations(prefs.getBoolean(KEY_SAVED_VIBRATIONS, false));
                editor.remove(KEY_SAVED_VIBRATIONS);
            }
            nextApplied &= ~MirrlyConfig.POWER_ECO_FLAG_VIBRATIONS;
        }

        // Dual transport & Flowseal per-DC: never overridden by power eco
        if (prefs.contains(KEY_SAVED_DUAL_TRANSPORT)) {
            editor.remove(KEY_SAVED_DUAL_TRANSPORT);
        }
        nextApplied &= ~MirrlyConfig.POWER_ECO_FLAG_DUAL_TRANSPORT;

        if (prefs.contains(KEY_SAVED_FLOWSEAL)) {
            editor.remove(KEY_SAVED_FLOWSEAL);
        }
        nextApplied &= ~MirrlyConfig.POWER_ECO_FLAG_FLOWSEAL;

        // Glass quality (read dynamically in GlassPowerController)
        if ((targetMask & MirrlyConfig.POWER_ECO_FLAG_GLASS_QUALITY) != 0) {
            nextApplied |= MirrlyConfig.POWER_ECO_FLAG_GLASS_QUALITY;
        } else {
            nextApplied &= ~MirrlyConfig.POWER_ECO_FLAG_GLASS_QUALITY;
        }

        // LiteMode heavy animations
        boolean wantLite = (targetMask & MirrlyConfig.POWER_ECO_FLAG_LITEMODE) != 0;
        boolean hadLite = (appliedMask & MirrlyConfig.POWER_ECO_FLAG_LITEMODE) != 0;
        if (wantLite && !hadLite) {
            saveLiteModeEcoStateLocked(editor);
            nextApplied |= MirrlyConfig.POWER_ECO_FLAG_LITEMODE;
        } else if (!wantLite && hadLite) {
            restoreLiteModeEcoStateLocked(prefs, editor);
            nextApplied &= ~MirrlyConfig.POWER_ECO_FLAG_LITEMODE;
        }

        // Push interval
        if ((targetMask & MirrlyConfig.POWER_ECO_FLAG_PUSH_INTERVAL) != 0) {
            nextApplied |= MirrlyConfig.POWER_ECO_FLAG_PUSH_INTERVAL;
        } else {
            nextApplied &= ~MirrlyConfig.POWER_ECO_FLAG_PUSH_INTERVAL;
        }

        editor.putInt(KEY_APPLIED_MASK, nextApplied);
        editor.apply();
        return true;
    }

    private static void reschedulePushAlarmIfNeeded() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return;
        }
        try {
            boolean pushEnabled = MessagesController.getGlobalNotificationsSettings().getBoolean("pushService", true);
            if (pushEnabled) {
                MirrlyPushKeepAliveController.scheduleKeepAliveAlarm(ctx, true);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }
}
