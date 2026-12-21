package org.telegram.utils.glass;

import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyPowerPolicy;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Adaptive GPU/thermal governor for MirrlyGram glass and Liquid Glass rendering.
 * Keeps visuals sharp while reducing capture fill-rate, backdrop refresh pacing,
 * and overscroll GPU spikes according to user profile, GPU performance tier,
 * display refresh rate, and Android thermal headroom.
 */
public final class GlassPowerController {

    public static final int THERMAL_NORMAL = 0;
    public static final int THERMAL_LIGHT = 1;
    public static final int THERMAL_MODERATE = 2;
    public static final int THERMAL_SEVERE = 3;

    private static final AtomicBoolean THERMAL_REGISTERED = new AtomicBoolean(false);
    private static volatile int currentThermalTier = THERMAL_NORMAL;

    private GlassPowerController() {
    }

    public static void ensureInitialized() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return;
        }
        if (!THERMAL_REGISTERED.compareAndSet(false, true)) {
            return;
        }
        final Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            THERMAL_REGISTERED.set(false);
            return;
        }
        try {
            registerThermalListenerApi29(context);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    private static void registerThermalListenerApi29(Context context) {
        final PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (pm == null) {
            return;
        }
        currentThermalTier = mapThermalStatus(pm.getCurrentThermalStatus());
        pm.addThermalStatusListener(status -> {
            final int nextTier = mapThermalStatus(status);
            if (nextTier != currentThermalTier) {
                currentThermalTier = nextTier;
                AndroidUtilities.runOnUIThread(GlassEngine::notifyGlassSettingsChanged);
            }
            MirrlyPowerPolicy.onThermalStatusChanged(status);
        });
    }

    private static int mapThermalStatus(int status) {
        if (status >= PowerManager.THERMAL_STATUS_SEVERE) {
            return THERMAL_SEVERE;
        }
        if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
            return THERMAL_MODERATE;
        }
        if (status >= PowerManager.THERMAL_STATUS_LIGHT) {
            return THERMAL_LIGHT;
        }
        return THERMAL_NORMAL;
    }

    public static int getThermalTier() {
        ensureInitialized();
        int tier = currentThermalTier;
        try {
            final MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
            if (snap != null) {
                final int batTier = MirrlyPowerPolicy.mapBatteryTempToThermalStatus(snap.tempTenthsC, snap.isCharging);
                if (batTier > tier) {
                    tier = batTier;
                }
            }
        } catch (Throwable ignore) {
        }
        return tier;
    }

    public static int getEffectiveQualityProfile() {
        final int configured = MirrlyConfig.getGlassQualityProfile();
        if (MirrlyPowerPolicy.isAutoEcoActive()
                && MirrlyConfig.isPowerEcoFlagEnabled(MirrlyConfig.POWER_ECO_FLAG_GLASS_QUALITY)
                && configured > MirrlyConfig.GLASS_QUALITY_ECO) {
            return MirrlyConfig.GLASS_QUALITY_ECO;
        }
        return configured;
    }

    /**
     * Minimum interval (ms) between backdrop GPU captures during continuous scroll/animation.
     * Position changes, theme/setting changes, and trailing scroll-idle flushes always bypass pacing.
     */
    public static long getCaptureMinIntervalMs() {
        final int profile = getEffectiveQualityProfile();
        final int thermal = getThermalTier();
        final int perf = SharedConfig.getDevicePerformanceClass();
        final float hz = AndroidUtilities.screenRefreshRate > 0f ? AndroidUtilities.screenRefreshRate : 60f;
        final boolean highRefresh = hz > 65f;

        if (profile == MirrlyConfig.GLASS_QUALITY_MAX) {
            if (thermal >= THERMAL_SEVERE) {
                return 31L;
            }
            if (thermal >= THERMAL_MODERATE) {
                return highRefresh ? 14L : 0L;
            }
            return 0L;
        }

        if (profile == MirrlyConfig.GLASS_QUALITY_ECO) {
            if (thermal >= THERMAL_SEVERE) {
                return 62L;
            }
            if (thermal >= THERMAL_MODERATE) {
                return 48L;
            }
            return 33L;
        }

        // BALANCED (default): native UI stays 60/90/120 FPS; blurred backdrop updates smoothly at 30-40 Hz.
        long baseMs;
        if (perf >= SharedConfig.PERFORMANCE_CLASS_HIGH) {
            baseMs = highRefresh ? 24L : 31L;
        } else if (perf == SharedConfig.PERFORMANCE_CLASS_AVERAGE) {
            baseMs = highRefresh ? 31L : 33L;
        } else {
            // Keep Liquid Glass enabled on LOW devices, aggressively pace backdrop refresh to ~24 Hz.
            baseMs = 42L;
        }

        if (thermal >= THERMAL_SEVERE) {
            return Math.max(baseMs, 75L);
        }
        if (thermal >= THERMAL_MODERATE) {
            return Math.max(baseMs, 55L);
        }
        if (thermal == THERMAL_LIGHT) {
            return Math.max(baseMs, 42L);
        }
        return baseMs;
    }

    /**
     * Downsample factor for GlassCaptureSourceCanvas glass pass (never drops to 1x even on overscroll).
     */
    public static int getCanvasGlassDownsample(boolean overscroll) {
        final int profile = getEffectiveQualityProfile();
        final int thermal = getThermalTier();
        final int perf = SharedConfig.getDevicePerformanceClass();

        if (profile == MirrlyConfig.GLASS_QUALITY_MAX) {
            if (overscroll) {
                return thermal >= THERMAL_MODERATE ? 3 : 2;
            }
            return thermal >= THERMAL_SEVERE ? 6 : 5;
        }

        if (profile == MirrlyConfig.GLASS_QUALITY_ECO) {
            return overscroll ? 4 : (thermal >= THERMAL_MODERATE ? 8 : 7);
        }

        // BALANCED
        if (perf >= SharedConfig.PERFORMANCE_CLASS_HIGH) {
            if (overscroll) {
                return thermal >= THERMAL_MODERATE ? 4 : 3;
            }
            return thermal >= THERMAL_MODERATE ? 7 : 6;
        }
        if (perf == SharedConfig.PERFORMANCE_CLASS_AVERAGE) {
            if (overscroll) {
                return thermal >= THERMAL_MODERATE ? 4 : 3;
            }
            return thermal >= THERMAL_MODERATE ? 8 : 7;
        }
        // LOW tier: aggressive downsampling keeps visuals smooth through blur while saving >60% GPU fill-rate.
        return overscroll ? 4 : 8;
    }

    /**
     * Downsample factor for GlassCaptureSourceCanvas heavy frosted blur (36dp).
     */
    public static int getCanvasFrostedDownsample(boolean overscroll) {
        final int glassDownsample = getCanvasGlassDownsample(overscroll);
        return Math.min(16, Math.max(5, glassDownsample * 2));
    }

    /**
     * Downsample factor for DownscaleScrollableNoiseSuppressor glass pass (also governs AGSL lens resolution).
     */
    public static int getNoiseSuppressorGlassDownsample() {
        final int profile = getEffectiveQualityProfile();
        final int thermal = getThermalTier();
        final int perf = SharedConfig.getDevicePerformanceClass();

        if (profile == MirrlyConfig.GLASS_QUALITY_MAX) {
            return thermal >= THERMAL_SEVERE ? 5 : 4;
        }
        if (profile == MirrlyConfig.GLASS_QUALITY_ECO) {
            return thermal >= THERMAL_MODERATE ? 8 : 7;
        }

        // BALANCED
        if (perf >= SharedConfig.PERFORMANCE_CLASS_HIGH) {
            return thermal >= THERMAL_MODERATE ? 6 : 5;
        }
        if (perf == SharedConfig.PERFORMANCE_CLASS_AVERAGE) {
            return thermal >= THERMAL_MODERATE ? 7 : 6;
        }
        // LOW tier: aggressive 7x-8x downsampling keeps Liquid Glass on without GPU overheating.
        return thermal >= THERMAL_MODERATE ? 8 : 7;
    }

    /**
     * Downsample factor for DownscaleScrollableNoiseSuppressor heavy frosted blur (40dp).
     */
    public static int getNoiseSuppressorBlurDownsample(boolean simpleMode, boolean allowNoiseSuppress, boolean isLiquidGlassEnabled) {
        final int profile = getEffectiveQualityProfile();
        final int thermal = getThermalTier();
        final int perf = SharedConfig.getDevicePerformanceClass();

        if (!isLiquidGlassEnabled) {
            if (simpleMode && allowNoiseSuppress) {
                return 16;
            }
            if (profile == MirrlyConfig.GLASS_QUALITY_MAX && thermal < THERMAL_MODERATE) {
                return 8;
            }
            return perf <= SharedConfig.PERFORMANCE_CLASS_LOW || profile == MirrlyConfig.GLASS_QUALITY_ECO ? 14 : 12;
        }

        if (profile == MirrlyConfig.GLASS_QUALITY_MAX) {
            return thermal >= THERMAL_MODERATE ? 10 : 8;
        }
        if (profile == MirrlyConfig.GLASS_QUALITY_ECO) {
            return thermal >= THERMAL_MODERATE ? 16 : 14;
        }

        int scale;
        if (perf >= SharedConfig.PERFORMANCE_CLASS_HIGH) {
            scale = 10;
        } else if (perf == SharedConfig.PERFORMANCE_CLASS_AVERAGE) {
            scale = 12;
        } else {
            scale = 14;
        }
        if (thermal >= THERMAL_MODERATE) {
            scale = Math.min(16, scale + 2);
        }
        return scale;
    }

    /**
     * Primary capture divisor {@code k} in DownscaleScrollableNoiseSuppressor.
     * Avoids full 1:1 (k=1) capture while keeping subpixel scroll noise suppression exact.
     */
    public static int getNoiseSuppressorCaptureDivisor(boolean allowNoiseSuppress, boolean isLiquidGlassEnabled) {
        if (!isLiquidGlassEnabled && !allowNoiseSuppress) {
            return 8;
        }
        if (!allowNoiseSuppress) {
            // In ChatActivity (allowNoiseSuppress=false), glass downsample is always >= 4,
            // so capturing at k=4 cuts capture pixel area by 16x with zero sharpness loss.
            return 4;
        }
        final int profile = getEffectiveQualityProfile();
        final int perf = SharedConfig.getDevicePerformanceClass();
        final int thermal = getThermalTier();
        if (profile == MirrlyConfig.GLASS_QUALITY_ECO
                || perf <= SharedConfig.PERFORMANCE_CLASS_LOW
                || thermal >= THERMAL_MODERATE) {
            return 4;
        }
        return 2;
    }

    /**
     * Temporarily suspends extra AGSL lens shaders on non-primary ("everywhere") surfaces only under
     * severe device overheating so primary bars stay smooth and the SoC can cool down.
     */
    public static boolean isSecondaryLiquidLensSuspended() {
        final int thermal = getThermalTier();
        if (thermal >= THERMAL_SEVERE) {
            return true;
        }
        return getEffectiveQualityProfile() == MirrlyConfig.GLASS_QUALITY_ECO && thermal >= THERMAL_MODERATE;
    }

    /**
     * Relative GPU fill-rate factor (vs legacy 4x unoptimized baseline) for honest power telemetry.
     */
    public static double getTelemetryGpuLoadFactor() {
        final int glassDownsample = getNoiseSuppressorGlassDownsample();
        final double areaRatio = (4.0 * 4.0) / (double) (glassDownsample * glassDownsample);
        return Math.max(0.20, Math.min(0.85, areaRatio * 0.72));
    }
}
