package org.telegram.messenger.mirrly;

import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.utils.glass.GlassEngine;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Persistent configuration store, preset manager, and JSON serializer
 * for MirrlyGram adaptive text contrast and studio appearance profiles.
 */
public final class GlassContrastConfig {

    public static final int STUDIO_PRESET_CUSTOM = -1;
    public static final int STUDIO_PRESET_BALANCED = 0;
    public static final int STUDIO_PRESET_ULTRA_CLEAR = 1;
    public static final int STUDIO_PRESET_FROSTED_SOFT = 2;
    public static final int STUDIO_PRESET_HIGH_CONTRAST = 3;
    public static final int STUDIO_PRESET_STOCK = 4;

    public static final int CONTRAST_MODE_SOFT = 0;
    public static final int CONTRAST_MODE_BALANCED = 1;
    public static final int CONTRAST_MODE_STRICT = 2;
    public static final int CONTRAST_MODE_CUSTOM = 3;

    public static final int HALO_MODE_OFF = 0;
    public static final int HALO_MODE_DARK_AND_MIXED = 1;
    public static final int HALO_MODE_AUTO = 2;
    public static final int HALO_MODE_ALWAYS = 3;

    public static final int ZONE_DIALOGS_HEADER = 1 << 0;
    public static final int ZONE_BOTTOM_TABS = 1 << 1;
    public static final int ZONE_FOLDER_TABS = 1 << 2;
    public static final int ZONE_CHAT_TOP_BARS = 1 << 3;
    public static final int ZONE_CHAT_INPUT = 1 << 4;
    public static final int ZONE_PROFILE_AND_SETTINGS = 1 << 5;
    public static final int ZONES_ALL = ZONE_DIALOGS_HEADER
            | ZONE_BOTTOM_TABS
            | ZONE_FOLDER_TABS
            | ZONE_CHAT_TOP_BARS
            | ZONE_CHAT_INPUT
            | ZONE_PROFILE_AND_SETTINGS;

    private static final String KEY_ENABLED = "gc_enabled";
    private static final String KEY_MODE = "gc_mode";
    private static final String KEY_CROSSOVER = "gc_crossover";
    private static final String KEY_BIAS = "gc_polarity_bias";
    private static final String KEY_MIN_RATIO = "gc_min_ratio";
    private static final String KEY_ALPHA_INFLUENCE = "gc_alpha_influence";
    private static final String KEY_HW_SAMPLING = "gc_hw_sampling";
    private static final String KEY_WORK_WITHOUT_BLUR = "gc_work_no_blur";
    private static final String KEY_GRADIENT_ENABLED = "gc_grad_enabled";
    private static final String KEY_GRADIENT_DELTA = "gc_grad_delta";
    private static final String KEY_GRADIENT_SPAN_DP = "gc_grad_span_dp";
    private static final String KEY_GRADIENT_SOFTNESS = "gc_grad_softness";
    private static final String KEY_HALO_MODE = "gc_halo_mode";
    private static final String KEY_HALO_STRENGTH = "gc_halo_strength";
    private static final String KEY_HALO_RADIUS_DP = "gc_halo_radius_dp";
    private static final String KEY_HALO_SUPPRESS_MIXED = "gc_halo_suppress_mixed";
    private static final String KEY_HYSTERESIS = "gc_hysteresis";
    private static final String KEY_SMOOTH_MS = "gc_smooth_ms";
    private static final String KEY_ACCENT_PRESERVE = "gc_accent_preserve";
    private static final String KEY_ZONES_MASK = "gc_zones_mask";

    private static volatile boolean loaded = false;
    private static final AtomicInteger GENERATION_ID = new AtomicInteger(1);

    private static volatile boolean enabled = true;
    private static volatile int contrastMode = CONTRAST_MODE_BALANCED;
    private static volatile float crossoverWcag = 0.179f;
    private static volatile float polarityBias = 0.0f;
    private static volatile float minContrastRatio = 4.5f;
    private static volatile float alphaInfluence = 1.0f;
    private static volatile boolean hardwareBitmapSampling = true;
    private static volatile boolean workWithoutBlur = true;

    private static volatile boolean gradientEnabled = true;
    private static volatile float gradientSensitivityDelta = 0.08f;
    private static volatile int gradientMinSpanDp = 22;
    private static volatile float gradientSoftness = 0.50f;

    private static volatile int haloMode = HALO_MODE_AUTO;
    private static volatile float haloStrength = 0.65f;
    private static volatile float haloRadiusDp = 1.35f;
    private static volatile boolean suppressMixedHalo = true;

    private static volatile float hysteresisStrength = 0.60f;
    private static volatile int transitionSmoothMs = 140;
    private static volatile float accentPreservation = 0.75f;
    private static volatile int zonesMask = ZONES_ALL;

    private GlassContrastConfig() {
    }

    public static void ensureLoaded() {
        if (loaded || ApplicationLoader.applicationContext == null) {
            return;
        }
        synchronized (GlassContrastConfig.class) {
            if (loaded || ApplicationLoader.applicationContext == null) {
                return;
            }
            SharedPreferences prefs = MirrlyConfig.getPrefs();
            enabled = prefs.getBoolean(KEY_ENABLED, true);
            contrastMode = normalizeContrastMode(prefs.getInt(KEY_MODE, CONTRAST_MODE_BALANCED));
            crossoverWcag = Utilities.clamp(prefs.getFloat(KEY_CROSSOVER, 0.179f), 0.30f, 0.10f);
            polarityBias = Utilities.clamp(prefs.getFloat(KEY_BIAS, 0.0f), 1.0f, -1.0f);
            minContrastRatio = Utilities.clamp(prefs.getFloat(KEY_MIN_RATIO, 4.5f), 7.0f, 3.0f);
            alphaInfluence = Utilities.clamp(prefs.getFloat(KEY_ALPHA_INFLUENCE, 1.0f), 1.0f, 0.0f);
            hardwareBitmapSampling = prefs.getBoolean(KEY_HW_SAMPLING, true);
            workWithoutBlur = prefs.getBoolean(KEY_WORK_WITHOUT_BLUR, true);

            gradientEnabled = prefs.getBoolean(KEY_GRADIENT_ENABLED, true);
            gradientSensitivityDelta = Utilities.clamp(prefs.getFloat(KEY_GRADIENT_DELTA, 0.08f), 0.25f, 0.02f);
            gradientMinSpanDp = Math.max(12, Math.min(48, prefs.getInt(KEY_GRADIENT_SPAN_DP, 22)));
            gradientSoftness = Utilities.clamp(prefs.getFloat(KEY_GRADIENT_SOFTNESS, 0.50f), 1.0f, 0.0f);

            haloMode = normalizeHaloMode(prefs.getInt(KEY_HALO_MODE, HALO_MODE_AUTO));
            haloStrength = Utilities.clamp(prefs.getFloat(KEY_HALO_STRENGTH, 0.65f), 1.0f, 0.0f);
            haloRadiusDp = Utilities.clamp(prefs.getFloat(KEY_HALO_RADIUS_DP, 1.35f), 2.5f, 0.5f);
            suppressMixedHalo = prefs.getBoolean(KEY_HALO_SUPPRESS_MIXED, true);

            hysteresisStrength = Utilities.clamp(prefs.getFloat(KEY_HYSTERESIS, 0.60f), 1.0f, 0.0f);
            transitionSmoothMs = Math.max(0, Math.min(350, prefs.getInt(KEY_SMOOTH_MS, 140)));
            accentPreservation = Utilities.clamp(prefs.getFloat(KEY_ACCENT_PRESERVE, 0.75f), 1.0f, 0.0f);
            zonesMask = prefs.getInt(KEY_ZONES_MASK, ZONES_ALL) & ZONES_ALL;

            loaded = true;
        }
    }

    public static int getGenerationId() {
        ensureLoaded();
        return GENERATION_ID.get();
    }

    private static void bumpGeneration(boolean notifyGlobal) {
        GENERATION_ID.incrementAndGet();
        GlassEngine.notifyGlassSettingsChanged();
        if (notifyGlobal) {
            AndroidUtilities.runOnUIThread(() ->
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGlassSettingsDidChange)
            );
        }
    }

    private static void markCustomMode() {
        if (contrastMode != CONTRAST_MODE_CUSTOM) {
            contrastMode = CONTRAST_MODE_CUSTOM;
            if (ApplicationLoader.applicationContext != null) {
                MirrlyConfig.getPrefs().edit().putInt(KEY_MODE, CONTRAST_MODE_CUSTOM).apply();
            }
        }
    }

    public static int normalizeContrastMode(int mode) {
        if (mode < CONTRAST_MODE_SOFT || mode > CONTRAST_MODE_CUSTOM) {
            return CONTRAST_MODE_BALANCED;
        }
        return mode;
    }

    public static int normalizeHaloMode(int mode) {
        if (mode < HALO_MODE_OFF || mode > HALO_MODE_ALWAYS) {
            return HALO_MODE_AUTO;
        }
        return mode;
    }

    public static boolean isEnabled() {
        ensureLoaded();
        return enabled;
    }

    public static boolean isZoneEnabled(int zoneFlag) {
        ensureLoaded();
        return enabled && (zonesMask & zoneFlag) != 0;
    }

    public static boolean isZoneChecked(int zoneFlag) {
        ensureLoaded();
        return (zonesMask & zoneFlag) != 0;
    }

    public static int getZonesMask() {
        ensureLoaded();
        return zonesMask;
    }

    public static void setEnabled(boolean value) {
        ensureLoaded();
        enabled = value;
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putBoolean(KEY_ENABLED, value).apply();
        }
        bumpGeneration(true);
    }

    public static void setZoneEnabled(int zoneFlag, boolean value) {
        ensureLoaded();
        int next = value ? (zonesMask | zoneFlag) : (zonesMask & ~zoneFlag);
        zonesMask = next & ZONES_ALL;
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putInt(KEY_ZONES_MASK, zonesMask).apply();
        }
        bumpGeneration(true);
    }

    public static int getContrastMode() {
        ensureLoaded();
        return contrastMode;
    }

    public static float getCrossoverWcag() {
        ensureLoaded();
        return crossoverWcag;
    }

    /**
     * Effective WCAG crossover shifted by user polarity bias.
     * Negative bias lowers crossover (prefers dark ink earlier); positive bias raises it (keeps light ink longer).
     */
    public static float getEffectiveCrossoverWcag() {
        ensureLoaded();
        float shifted = crossoverWcag + polarityBias * 0.075f;
        return Utilities.clamp(shifted, 0.36f, 0.06f);
    }

    public static void setCrossoverWcag(float value, boolean save) {
        ensureLoaded();
        crossoverWcag = Utilities.clamp(value, 0.30f, 0.10f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_CROSSOVER, crossoverWcag).apply();
        }
        bumpGeneration(save);
    }

    public static float getPolarityBias() {
        ensureLoaded();
        return polarityBias;
    }

    public static void setPolarityBias(float value, boolean save) {
        ensureLoaded();
        polarityBias = Utilities.clamp(value, 1.0f, -1.0f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_BIAS, polarityBias).apply();
        }
        bumpGeneration(save);
    }

    public static float getMinContrastRatio() {
        ensureLoaded();
        return minContrastRatio;
    }

    public static void setMinContrastRatio(float value, boolean save) {
        ensureLoaded();
        minContrastRatio = Utilities.clamp(value, 7.0f, 3.0f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_MIN_RATIO, minContrastRatio).apply();
        }
        bumpGeneration(save);
    }

    public static float getAlphaInfluence() {
        ensureLoaded();
        return alphaInfluence;
    }

    public static void setAlphaInfluence(float value, boolean save) {
        ensureLoaded();
        alphaInfluence = Utilities.clamp(value, 1.0f, 0.0f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_ALPHA_INFLUENCE, alphaInfluence).apply();
        }
        bumpGeneration(save);
    }

    public static boolean isHardwareBitmapSampling() {
        ensureLoaded();
        return hardwareBitmapSampling;
    }

    public static void setHardwareBitmapSampling(boolean value) {
        ensureLoaded();
        hardwareBitmapSampling = value;
        markCustomMode();
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putBoolean(KEY_HW_SAMPLING, value).apply();
        }
        bumpGeneration(true);
    }

    public static boolean isWorkWithoutBlur() {
        ensureLoaded();
        return workWithoutBlur;
    }

    public static void setWorkWithoutBlur(boolean value) {
        ensureLoaded();
        workWithoutBlur = value;
        markCustomMode();
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putBoolean(KEY_WORK_WITHOUT_BLUR, value).apply();
        }
        bumpGeneration(true);
    }

    public static boolean isGradientEnabled() {
        ensureLoaded();
        return gradientEnabled;
    }

    public static void setGradientEnabled(boolean value) {
        ensureLoaded();
        gradientEnabled = value;
        markCustomMode();
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putBoolean(KEY_GRADIENT_ENABLED, value).apply();
        }
        bumpGeneration(true);
    }

    public static float getGradientSensitivityDelta() {
        ensureLoaded();
        return gradientSensitivityDelta;
    }

    public static void setGradientSensitivityDelta(float value, boolean save) {
        ensureLoaded();
        gradientSensitivityDelta = Utilities.clamp(value, 0.25f, 0.02f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_GRADIENT_DELTA, gradientSensitivityDelta).apply();
        }
        bumpGeneration(save);
    }

    public static int getGradientMinSpanDp() {
        ensureLoaded();
        return gradientMinSpanDp;
    }

    public static void setGradientMinSpanDp(int value, boolean save) {
        ensureLoaded();
        gradientMinSpanDp = Math.max(12, Math.min(48, value));
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putInt(KEY_GRADIENT_SPAN_DP, gradientMinSpanDp).apply();
        }
        bumpGeneration(save);
    }

    public static float getGradientSoftness() {
        ensureLoaded();
        return gradientSoftness;
    }

    public static void setGradientSoftness(float value, boolean save) {
        ensureLoaded();
        gradientSoftness = Utilities.clamp(value, 1.0f, 0.0f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_GRADIENT_SOFTNESS, gradientSoftness).apply();
        }
        bumpGeneration(save);
    }

    public static int getHaloMode() {
        ensureLoaded();
        return haloMode;
    }

    public static void setHaloMode(int mode) {
        ensureLoaded();
        haloMode = normalizeHaloMode(mode);
        markCustomMode();
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putInt(KEY_HALO_MODE, haloMode).apply();
        }
        bumpGeneration(true);
    }

    public static float getHaloStrength() {
        ensureLoaded();
        return haloStrength;
    }

    public static void setHaloStrength(float value, boolean save) {
        ensureLoaded();
        haloStrength = Utilities.clamp(value, 1.0f, 0.0f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_HALO_STRENGTH, haloStrength).apply();
        }
        bumpGeneration(save);
    }

    public static float getHaloRadiusDp() {
        ensureLoaded();
        return haloRadiusDp;
    }

    public static void setHaloRadiusDp(float value, boolean save) {
        ensureLoaded();
        haloRadiusDp = Utilities.clamp(value, 2.5f, 0.5f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_HALO_RADIUS_DP, haloRadiusDp).apply();
        }
        bumpGeneration(save);
    }

    public static boolean isSuppressMixedHalo() {
        ensureLoaded();
        return suppressMixedHalo;
    }

    public static void setSuppressMixedHalo(boolean value) {
        ensureLoaded();
        suppressMixedHalo = value;
        markCustomMode();
        if (ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putBoolean(KEY_HALO_SUPPRESS_MIXED, value).apply();
        }
        bumpGeneration(true);
    }

    public static float getHysteresisStrength() {
        ensureLoaded();
        return hysteresisStrength;
    }

    public static float getHysteresisHalfBand() {
        ensureLoaded();
        return 0.055f * hysteresisStrength;
    }

    public static void setHysteresisStrength(float value, boolean save) {
        ensureLoaded();
        hysteresisStrength = Utilities.clamp(value, 1.0f, 0.0f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_HYSTERESIS, hysteresisStrength).apply();
        }
        bumpGeneration(save);
    }

    public static int getTransitionSmoothMs() {
        ensureLoaded();
        return transitionSmoothMs;
    }

    public static void setTransitionSmoothMs(int ms, boolean save) {
        ensureLoaded();
        transitionSmoothMs = Math.max(0, Math.min(350, ms));
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putInt(KEY_SMOOTH_MS, transitionSmoothMs).apply();
        }
        bumpGeneration(save);
    }

    public static float getAccentPreservation() {
        ensureLoaded();
        return accentPreservation;
    }

    public static void setAccentPreservation(float value, boolean save) {
        ensureLoaded();
        accentPreservation = Utilities.clamp(value, 1.0f, 0.0f);
        markCustomMode();
        if (save && ApplicationLoader.applicationContext != null) {
            MirrlyConfig.getPrefs().edit().putFloat(KEY_ACCENT_PRESERVE, accentPreservation).apply();
        }
        bumpGeneration(save);
    }

    public static void saveAll() {
        ensureLoaded();
        if (ApplicationLoader.applicationContext == null) {
            return;
        }
        MirrlyConfig.getPrefs().edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putInt(KEY_MODE, contrastMode)
                .putFloat(KEY_CROSSOVER, crossoverWcag)
                .putFloat(KEY_BIAS, polarityBias)
                .putFloat(KEY_MIN_RATIO, minContrastRatio)
                .putFloat(KEY_ALPHA_INFLUENCE, alphaInfluence)
                .putBoolean(KEY_HW_SAMPLING, hardwareBitmapSampling)
                .putBoolean(KEY_WORK_WITHOUT_BLUR, workWithoutBlur)
                .putBoolean(KEY_GRADIENT_ENABLED, gradientEnabled)
                .putFloat(KEY_GRADIENT_DELTA, gradientSensitivityDelta)
                .putInt(KEY_GRADIENT_SPAN_DP, gradientMinSpanDp)
                .putFloat(KEY_GRADIENT_SOFTNESS, gradientSoftness)
                .putInt(KEY_HALO_MODE, haloMode)
                .putFloat(KEY_HALO_STRENGTH, haloStrength)
                .putFloat(KEY_HALO_RADIUS_DP, haloRadiusDp)
                .putBoolean(KEY_HALO_SUPPRESS_MIXED, suppressMixedHalo)
                .putFloat(KEY_HYSTERESIS, hysteresisStrength)
                .putInt(KEY_SMOOTH_MS, transitionSmoothMs)
                .putFloat(KEY_ACCENT_PRESERVE, accentPreservation)
                .putInt(KEY_ZONES_MASK, zonesMask)
                .apply();
    }

    public static void applyContrastPreset(int mode) {
        ensureLoaded();
        enabled = true;
        contrastMode = normalizeContrastMode(mode);
        if (contrastMode == CONTRAST_MODE_SOFT) {
            crossoverWcag = 0.175f;
            polarityBias = 0.0f;
            minContrastRatio = 3.8f;
            alphaInfluence = 1.0f;
            hardwareBitmapSampling = true;
            workWithoutBlur = true;
            gradientEnabled = true;
            gradientSensitivityDelta = 0.105f;
            gradientMinSpanDp = 26;
            gradientSoftness = 0.70f;
            haloMode = HALO_MODE_DARK_AND_MIXED;
            haloStrength = 0.48f;
            haloRadiusDp = 1.20f;
            suppressMixedHalo = true;
            hysteresisStrength = 0.75f;
            transitionSmoothMs = 240;
            accentPreservation = 0.85f;
        } else if (contrastMode == CONTRAST_MODE_STRICT) {
            crossoverWcag = 0.195f;
            polarityBias = 0.0f;
            minContrastRatio = 6.5f;
            alphaInfluence = 0.85f;
            hardwareBitmapSampling = true;
            workWithoutBlur = true;
            gradientEnabled = true;
            gradientSensitivityDelta = 0.050f;
            gradientMinSpanDp = 16;
            gradientSoftness = 0.35f;
            haloMode = HALO_MODE_ALWAYS;
            haloStrength = 0.85f;
            haloRadiusDp = 1.55f;
            suppressMixedHalo = true;
            hysteresisStrength = 0.78f;
            transitionSmoothMs = 95;
            accentPreservation = 0.50f;
        } else {
            contrastMode = CONTRAST_MODE_BALANCED;
            crossoverWcag = 0.179f;
            polarityBias = 0.0f;
            minContrastRatio = 4.5f;
            alphaInfluence = 1.0f;
            hardwareBitmapSampling = true;
            workWithoutBlur = true;
            gradientEnabled = true;
            gradientSensitivityDelta = 0.080f;
            gradientMinSpanDp = 22;
            gradientSoftness = 0.50f;
            haloMode = HALO_MODE_AUTO;
            haloStrength = 0.65f;
            haloRadiusDp = 1.35f;
            suppressMixedHalo = true;
            hysteresisStrength = 0.60f;
            transitionSmoothMs = 140;
            accentPreservation = 0.75f;
        }
        saveAll();
        bumpGeneration(true);
    }

    public static void resetContrastDefaults() {
        ensureLoaded();
        zonesMask = ZONES_ALL;
        applyContrastPreset(CONTRAST_MODE_BALANCED);
    }

    public static void applyStudioPreset(int preset) {
        ensureLoaded();
        MirrlyConfig.load();
        zonesMask = ZONES_ALL;
        switch (preset) {
            case STUDIO_PRESET_ULTRA_CLEAR:
                MirrlyConfig.applyStudioGlassBatch(
                        true, Build.VERSION.SDK_INT >= 33, true, true,
                        0.80f, 0.45f, -0.05f, 1.25f, 1.35f, 1.18f, 13, 1.40f, 1.15f,
                        MirrlyConfig.GLASS_QUALITY_BALANCED
                );
                enabled = true;
                contrastMode = CONTRAST_MODE_CUSTOM;
                crossoverWcag = 0.185f;
                polarityBias = 0.0f;
                minContrastRatio = 5.2f;
                alphaInfluence = 0.65f;
                hardwareBitmapSampling = true;
                workWithoutBlur = true;
                gradientEnabled = true;
                gradientSensitivityDelta = 0.055f;
                gradientMinSpanDp = 18;
                gradientSoftness = 0.45f;
                haloMode = HALO_MODE_AUTO;
                haloStrength = 0.78f;
                haloRadiusDp = 1.45f;
                suppressMixedHalo = true;
                hysteresisStrength = 0.55f;
                transitionSmoothMs = 110;
                accentPreservation = 0.82f;
                break;
            case STUDIO_PRESET_FROSTED_SOFT:
                MirrlyConfig.applyStudioGlassBatch(
                        true, Build.VERSION.SDK_INT >= 33, true, true,
                        1.55f, 1.05f, 0.05f, 0.85f, 0.55f, 0.92f, 10, 0.80f, 0.90f,
                        MirrlyConfig.GLASS_QUALITY_BALANCED
                );
                applyContrastPreset(CONTRAST_MODE_SOFT);
                return;
            case STUDIO_PRESET_HIGH_CONTRAST:
                MirrlyConfig.applyStudioGlassBatch(
                        true, Build.VERSION.SDK_INT >= 33, true, true,
                        1.20f, 1.15f, 0.12f, 0.95f, 0.80f, 0.95f, 10, 1.10f, 1.35f,
                        MirrlyConfig.GLASS_QUALITY_BALANCED
                );
                enabled = true;
                contrastMode = CONTRAST_MODE_STRICT;
                crossoverWcag = 0.195f;
                polarityBias = 0.0f;
                minContrastRatio = 7.0f;
                alphaInfluence = 0.90f;
                hardwareBitmapSampling = true;
                workWithoutBlur = true;
                gradientEnabled = true;
                gradientSensitivityDelta = 0.045f;
                gradientMinSpanDp = 16;
                gradientSoftness = 0.35f;
                haloMode = HALO_MODE_ALWAYS;
                haloStrength = 0.90f;
                haloRadiusDp = 1.60f;
                suppressMixedHalo = true;
                hysteresisStrength = 0.80f;
                transitionSmoothMs = 90;
                accentPreservation = 0.45f;
                break;
            case STUDIO_PRESET_STOCK:
                MirrlyConfig.applyStudioGlassBatch(
                        true, Build.VERSION.SDK_INT >= 33, true, false,
                        1.0f, 1.0f, 0.0f, 1.0f, 1.0f, 1.0f, 11, 1.0f, 1.0f,
                        MirrlyConfig.GLASS_QUALITY_BALANCED
                );
                enabled = true;
                contrastMode = CONTRAST_MODE_CUSTOM;
                crossoverWcag = 0.179f;
                polarityBias = 0.0f;
                minContrastRatio = 4.2f;
                alphaInfluence = 1.0f;
                hardwareBitmapSampling = false;
                workWithoutBlur = false;
                gradientEnabled = false;
                gradientSensitivityDelta = 0.10f;
                gradientMinSpanDp = 24;
                gradientSoftness = 0.60f;
                haloMode = HALO_MODE_OFF;
                haloStrength = 0.0f;
                haloRadiusDp = 1.10f;
                suppressMixedHalo = true;
                hysteresisStrength = 0.50f;
                transitionSmoothMs = 120;
                accentPreservation = 1.0f;
                break;
            case STUDIO_PRESET_BALANCED:
            default:
                MirrlyConfig.applyStudioGlassBatch(
                        true, Build.VERSION.SDK_INT >= 33, true, true,
                        1.0f, 1.0f, 0.0f, 1.0f, 1.0f, 1.0f, 11, 1.0f, 1.0f,
                        MirrlyConfig.GLASS_QUALITY_BALANCED
                );
                applyContrastPreset(CONTRAST_MODE_BALANCED);
                return;
        }
        saveAll();
        bumpGeneration(true);
    }

    public static int detectStudioPreset() {
        ensureLoaded();
        if (matchesBalanced()) {
            return STUDIO_PRESET_BALANCED;
        }
        if (matchesUltraClear()) {
            return STUDIO_PRESET_ULTRA_CLEAR;
        }
        if (matchesFrostedSoft()) {
            return STUDIO_PRESET_FROSTED_SOFT;
        }
        if (matchesHighContrast()) {
            return STUDIO_PRESET_HIGH_CONTRAST;
        }
        if (matchesStock()) {
            return STUDIO_PRESET_STOCK;
        }
        return STUDIO_PRESET_CUSTOM;
    }

    private static boolean eq(float a, float b) {
        return Math.abs(a - b) < 0.015f;
    }

    private static boolean matchesBalanced() {
        return eq(MirrlyConfig.getGlassBlurScale(), 1.0f)
                && eq(MirrlyConfig.getGlassOpacityScale(), 1.0f)
                && eq(MirrlyConfig.getGlassDarkOpacityBoost(), 0.0f)
                && eq(MirrlyConfig.getGlassSaturationScale(), 1.0f)
                && eq(MirrlyConfig.getGlassRefractScale(), 1.0f)
                && eq(MirrlyConfig.getGlassRefractIndexScale(), 1.0f)
                && MirrlyConfig.getGlassThicknessDp() == 11
                && eq(MirrlyConfig.getGlassRimScale(), 1.0f)
                && eq(MirrlyConfig.getGlassShadowScale(), 1.0f)
                && MirrlyConfig.isLiquidGlassEverywhere()
                && enabled && contrastMode == CONTRAST_MODE_BALANCED && zonesMask == ZONES_ALL;
    }

    private static boolean matchesUltraClear() {
        return eq(MirrlyConfig.getGlassBlurScale(), 0.80f)
                && eq(MirrlyConfig.getGlassOpacityScale(), 0.45f)
                && eq(MirrlyConfig.getGlassRefractScale(), 1.35f)
                && eq(MirrlyConfig.getGlassRefractIndexScale(), 1.18f)
                && eq(MirrlyConfig.getGlassRimScale(), 1.40f)
                && enabled && eq(alphaInfluence, 0.65f) && haloMode == HALO_MODE_AUTO;
    }

    private static boolean matchesFrostedSoft() {
        return eq(MirrlyConfig.getGlassBlurScale(), 1.55f)
                && eq(MirrlyConfig.getGlassOpacityScale(), 1.05f)
                && eq(MirrlyConfig.getGlassSaturationScale(), 0.85f)
                && eq(MirrlyConfig.getGlassRefractScale(), 0.55f)
                && enabled && contrastMode == CONTRAST_MODE_SOFT;
    }

    private static boolean matchesHighContrast() {
        return eq(MirrlyConfig.getGlassBlurScale(), 1.20f)
                && eq(MirrlyConfig.getGlassOpacityScale(), 1.15f)
                && eq(MirrlyConfig.getGlassDarkOpacityBoost(), 0.12f)
                && enabled && contrastMode == CONTRAST_MODE_STRICT && eq(minContrastRatio, 7.0f);
    }

    private static boolean matchesStock() {
        return eq(MirrlyConfig.getGlassBlurScale(), 1.0f)
                && eq(MirrlyConfig.getGlassOpacityScale(), 1.0f)
                && !MirrlyConfig.isLiquidGlassEverywhere()
                && enabled && !gradientEnabled && haloMode == HALO_MODE_OFF;
    }

    public static String exportPresetJson() {
        ensureLoaded();
        try {
            JSONObject obj = new JSONObject();
            obj.put("mirrlyPresetVersion", 1);
            obj.put("glassBlurEnabled", MirrlyConfig.isGlassBlurEnabled());
            obj.put("glassLiquidEnabled", MirrlyConfig.isGlassLiquidEnabled());
            obj.put("dialogsGlassHeader", MirrlyConfig.isDialogsGlassHeader());
            obj.put("glassLiquidEverywhere", MirrlyConfig.isLiquidGlassEverywhere());
            obj.put("glassQualityProfile", MirrlyConfig.getGlassQualityProfile());
            obj.put("glassBlurScale", MirrlyConfig.getGlassBlurScale());
            obj.put("glassOpacityScale", MirrlyConfig.getGlassOpacityScale());
            obj.put("glassDarkOpacityBoost", MirrlyConfig.getGlassDarkOpacityBoost());
            obj.put("glassSaturationScale", MirrlyConfig.getGlassSaturationScale());
            obj.put("glassRefractScale", MirrlyConfig.getGlassRefractScale());
            obj.put("glassRefractIndexScale", MirrlyConfig.getGlassRefractIndexScale());
            obj.put("glassThicknessDp", MirrlyConfig.getGlassThicknessDp());
            obj.put("glassRimScale", MirrlyConfig.getGlassRimScale());
            obj.put("glassShadowScale", MirrlyConfig.getGlassShadowScale());

            obj.put("contrastEnabled", enabled);
            obj.put("contrastMode", contrastMode);
            obj.put("crossoverWcag", crossoverWcag);
            obj.put("polarityBias", polarityBias);
            obj.put("minContrastRatio", minContrastRatio);
            obj.put("alphaInfluence", alphaInfluence);
            obj.put("hardwareBitmapSampling", hardwareBitmapSampling);
            obj.put("workWithoutBlur", workWithoutBlur);
            obj.put("gradientEnabled", gradientEnabled);
            obj.put("gradientSensitivityDelta", gradientSensitivityDelta);
            obj.put("gradientMinSpanDp", gradientMinSpanDp);
            obj.put("gradientSoftness", gradientSoftness);
            obj.put("haloMode", haloMode);
            obj.put("haloStrength", haloStrength);
            obj.put("haloRadiusDp", haloRadiusDp);
            obj.put("suppressMixedHalo", suppressMixedHalo);
            obj.put("hysteresisStrength", hysteresisStrength);
            obj.put("transitionSmoothMs", transitionSmoothMs);
            obj.put("accentPreservation", accentPreservation);
            obj.put("zonesMask", zonesMask);
            return obj.toString();
        } catch (Throwable t) {
            FileLog.e(t);
            return "";
        }
    }

    public static boolean importPresetJson(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return false;
        }
        String trimmed = raw.trim();
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return false;
        }
        try {
            JSONObject obj = new JSONObject(trimmed.substring(start, end + 1));
            if (!obj.has("mirrlyPresetVersion") && !obj.has("glassBlurScale") && !obj.has("contrastEnabled")) {
                return false;
            }
            ensureLoaded();
            MirrlyConfig.load();

            MirrlyConfig.applyStudioGlassBatch(
                    obj.optBoolean("glassBlurEnabled", MirrlyConfig.isGlassBlurEnabled()),
                    obj.optBoolean("glassLiquidEnabled", MirrlyConfig.isGlassLiquidEnabled()),
                    obj.optBoolean("dialogsGlassHeader", MirrlyConfig.isDialogsGlassHeader()),
                    obj.optBoolean("glassLiquidEverywhere", MirrlyConfig.isLiquidGlassEverywhere()),
                    (float) obj.optDouble("glassBlurScale", MirrlyConfig.getGlassBlurScale()),
                    (float) obj.optDouble("glassOpacityScale", MirrlyConfig.getGlassOpacityScale()),
                    (float) obj.optDouble("glassDarkOpacityBoost", MirrlyConfig.getGlassDarkOpacityBoost()),
                    (float) obj.optDouble("glassSaturationScale", MirrlyConfig.getGlassSaturationScale()),
                    (float) obj.optDouble("glassRefractScale", MirrlyConfig.getGlassRefractScale()),
                    (float) obj.optDouble("glassRefractIndexScale", MirrlyConfig.getGlassRefractIndexScale()),
                    obj.optInt("glassThicknessDp", MirrlyConfig.getGlassThicknessDp()),
                    (float) obj.optDouble("glassRimScale", MirrlyConfig.getGlassRimScale()),
                    (float) obj.optDouble("glassShadowScale", MirrlyConfig.getGlassShadowScale()),
                    obj.optInt("glassQualityProfile", MirrlyConfig.getGlassQualityProfile())
            );

            enabled = obj.optBoolean("contrastEnabled", enabled);
            contrastMode = normalizeContrastMode(obj.optInt("contrastMode", contrastMode));
            crossoverWcag = Utilities.clamp((float) obj.optDouble("crossoverWcag", crossoverWcag), 0.30f, 0.10f);
            polarityBias = Utilities.clamp((float) obj.optDouble("polarityBias", polarityBias), 1.0f, -1.0f);
            minContrastRatio = Utilities.clamp((float) obj.optDouble("minContrastRatio", minContrastRatio), 7.0f, 3.0f);
            alphaInfluence = Utilities.clamp((float) obj.optDouble("alphaInfluence", alphaInfluence), 1.0f, 0.0f);
            hardwareBitmapSampling = obj.optBoolean("hardwareBitmapSampling", hardwareBitmapSampling);
            workWithoutBlur = obj.optBoolean("workWithoutBlur", workWithoutBlur);
            gradientEnabled = obj.optBoolean("gradientEnabled", gradientEnabled);
            gradientSensitivityDelta = Utilities.clamp((float) obj.optDouble("gradientSensitivityDelta", gradientSensitivityDelta), 0.25f, 0.02f);
            gradientMinSpanDp = Math.max(12, Math.min(48, obj.optInt("gradientMinSpanDp", gradientMinSpanDp)));
            gradientSoftness = Utilities.clamp((float) obj.optDouble("gradientSoftness", gradientSoftness), 1.0f, 0.0f);
            haloMode = normalizeHaloMode(obj.optInt("haloMode", haloMode));
            haloStrength = Utilities.clamp((float) obj.optDouble("haloStrength", haloStrength), 1.0f, 0.0f);
            haloRadiusDp = Utilities.clamp((float) obj.optDouble("haloRadiusDp", haloRadiusDp), 2.5f, 0.5f);
            suppressMixedHalo = obj.optBoolean("suppressMixedHalo", suppressMixedHalo);
            hysteresisStrength = Utilities.clamp((float) obj.optDouble("hysteresisStrength", hysteresisStrength), 1.0f, 0.0f);
            transitionSmoothMs = Math.max(0, Math.min(350, obj.optInt("transitionSmoothMs", transitionSmoothMs)));
            accentPreservation = Utilities.clamp((float) obj.optDouble("accentPreservation", accentPreservation), 1.0f, 0.0f);
            zonesMask = obj.optInt("zonesMask", zonesMask) & ZONES_ALL;

            saveAll();
            bumpGeneration(true);
            return true;
        } catch (Throwable t) {
            FileLog.e(t);
            return false;
        }
    }
}
