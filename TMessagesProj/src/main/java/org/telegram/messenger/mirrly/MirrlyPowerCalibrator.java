package org.telegram.messenger.mirrly;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import java.util.Locale;

/**
 * Fully automatic, online per-component hardware calibrator (Normalized LMS with L2 anchor).
 * <p>
 * Learns independent multipliers for CPU, GPU/Glass, Wi-Fi, Cellular, and Background/Push
 * against real discharging hardware deltas ({@code CHARGE_COUNTER} / {@code CURRENT_NOW})
 * while isolating MirrlyGram foreground or screen-off windows so external apps do not
 * corrupt the learned device profile.
 */
public final class MirrlyPowerCalibrator {

    public static final int COMP_CPU = 0;
    public static final int COMP_GPU_GLASS = 1;
    public static final int COMP_NET_WIFI = 2;
    public static final int COMP_NET_CELL = 3;
    public static final int COMP_BG_PUSH = 4;
    public static final int COMP_COUNT = 5;

    private static final float MIN_WEIGHT = 0.70f;
    private static final float MAX_WEIGHT = 1.25f;

    private static final String PREF_W_PREFIX = "cal_w_v2_";
    private static final String PREF_BASE_ON_MA = "cal_base_on_ma_v2";
    private static final String PREF_BASE_OFF_MA = "cal_base_off_ma_v2";
    private static final String PREF_SAMPLES = "cal_samples_v2";
    private static final String PREF_EMA_ERR_PCT = "cal_ema_err_v2";

    private static final Object LOCK = new Object();
    private static boolean loaded = false;

    private static final double[] weights = new double[]{1.0, 1.0, 1.0, 1.0, 1.0};
    private static double baselineScreenOnMa = 420.0;
    private static double baselineScreenOffMa = 18.0;
    private static int samplesCount = 0;
    private static double emaAbsErrorPct = 28.0;
    private static boolean baselineSeededFromOem = false;

    private MirrlyPowerCalibrator() {
    }

    public static final class CalibrationSnapshot {
        public final double wCpu;
        public final double wGpuGlass;
        public final double wNetWifi;
        public final double wNetCell;
        public final double wBgPush;
        public final double compositeFactor;
        public final double baselineScreenOnMa;
        public final double baselineScreenOffMa;
        public final int samplesCount;
        public final int confidencePercent;
        public final double emaErrorPercent;

        CalibrationSnapshot(
                double wCpu,
                double wGpuGlass,
                double wNetWifi,
                double wNetCell,
                double wBgPush,
                double compositeFactor,
                double baselineScreenOnMa,
                double baselineScreenOffMa,
                int samplesCount,
                int confidencePercent,
                double emaErrorPercent
        ) {
            this.wCpu = wCpu;
            this.wGpuGlass = wGpuGlass;
            this.wNetWifi = wNetWifi;
            this.wNetCell = wNetCell;
            this.wBgPush = wBgPush;
            this.compositeFactor = compositeFactor;
            this.baselineScreenOnMa = baselineScreenOnMa;
            this.baselineScreenOffMa = baselineScreenOffMa;
            this.samplesCount = samplesCount;
            this.confidencePercent = confidencePercent;
            this.emaErrorPercent = emaErrorPercent;
        }

        @NonNull
        public String formatWeightsCompact() {
            return String.format(
                    Locale.US,
                    "CPU %.2fx • GPU %.2fx • Wi-Fi %.2fx • Cell %.2fx • BG %.2fx",
                    wCpu, wGpuGlass, wNetWifi, wNetCell, wBgPush
            );
        }
    }

    private static void ensureLoadedLocked() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            SharedPreferences prefs = MirrlyConfig.getPowerPrefs();
            for (int i = 0; i < COMP_COUNT; i++) {
                float w = prefs.getFloat(PREF_W_PREFIX + i, 1.0f);
                weights[i] = clampWeight(w);
            }
            float bOn = prefs.getFloat(PREF_BASE_ON_MA, -1f);
            if (bOn >= 60f && bOn <= 1400f) {
                baselineScreenOnMa = bOn;
                baselineSeededFromOem = true;
            }
            float bOff = prefs.getFloat(PREF_BASE_OFF_MA, -1f);
            if (bOff >= 3f && bOff <= 180f) {
                baselineScreenOffMa = bOff;
            }
            samplesCount = Math.max(0, prefs.getInt(PREF_SAMPLES, 0));
            float err = prefs.getFloat(PREF_EMA_ERR_PCT, 28f);
            if (err >= 1f && err <= 100f) {
                emaAbsErrorPct = err;
            }
        } catch (Throwable ignore) {
        }
    }

    public static void seedBaselineFromHardwareProfile(@NonNull MirrlyHardwareProfiler.HardwareProfile profile) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            if (!baselineSeededFromOem && profile.screenOnMa >= 40.0) {
                baselineScreenOnMa = Math.max(250.0, Math.min(850.0, profile.screenOnMa * 2.5));
                baselineSeededFromOem = true;
            }
        }
    }

    public static void resetLearning() {
        synchronized (LOCK) {
            for (int i = 0; i < COMP_COUNT; i++) {
                weights[i] = 1.0;
            }
            baselineScreenOnMa = 420.0;
            baselineScreenOffMa = 18.0;
            samplesCount = 0;
            emaAbsErrorPct = 28.0;
            baselineSeededFromOem = false;
            loaded = true;
            try {
                SharedPreferences.Editor ed = MirrlyConfig.getPowerPrefs().edit();
                for (int i = 0; i < COMP_COUNT; i++) {
                    ed.remove(PREF_W_PREFIX + i);
                }
                ed.remove(PREF_BASE_ON_MA)
                        .remove(PREF_BASE_OFF_MA)
                        .remove(PREF_SAMPLES)
                        .remove(PREF_EMA_ERR_PCT)
                        .apply();
            } catch (Throwable ignore) {
            }
        }
    }

    @NonNull
    public static CalibrationSnapshot getSnapshot() {
        synchronized (LOCK) {
            ensureLoadedLocked();
            double comp = (weights[COMP_CPU] * 0.30
                    + weights[COMP_GPU_GLASS] * 0.22
                    + weights[COMP_NET_WIFI] * 0.16
                    + weights[COMP_NET_CELL] * 0.18
                    + weights[COMP_BG_PUSH] * 0.14);
            int conf = computeConfidencePercentLocked();
            return new CalibrationSnapshot(
                    weights[COMP_CPU],
                    weights[COMP_GPU_GLASS],
                    weights[COMP_NET_WIFI],
                    weights[COMP_NET_CELL],
                    weights[COMP_BG_PUSH],
                    comp,
                    baselineScreenOnMa,
                    baselineScreenOffMa,
                    samplesCount,
                    conf,
                    emaAbsErrorPct
            );
        }
    }

    public static double getWeight(int componentIndex) {
        if (componentIndex < 0 || componentIndex >= COMP_COUNT) {
            return 1.0;
        }
        synchronized (LOCK) {
            ensureLoadedLocked();
            return weights[componentIndex];
        }
    }

    /**
     * Observes a completed discharging window and updates device-specific component weights
     * and device idle baselines using bounded Normalized LMS with L2 regularization.
     */
    public static void observeDischargingWindow(
            long dtMs,
            long dScreenOnMs,
            long dScreenOffMs,
            boolean appForeground,
            long hwTruthDrainUah,
            @NonNull double[] rawCompUah
    ) {
        if (dtMs < 20_000L || dtMs > 30 * 60_000L || hwTruthDrainUah < 500L || rawCompUah.length < COMP_COUNT) {
            return;
        }
        double hours = dtMs / 3_600_000.0;
        double deviceTotalMa = (hwTruthDrainUah / 1000.0) / hours;
        if (deviceTotalMa < 3.0 || deviceTotalMa > 4800.0) {
            return;
        }

        double onFrac = Math.max(0.0, Math.min(1.0, (double) dScreenOnMs / (double) dtMs));
        boolean pureScreenOn = onFrac >= 0.80;
        boolean pureScreenOff = onFrac <= 0.20;
        if (!pureScreenOn && !pureScreenOff) {
            return;
        }
        // Only learn during screen-on when MirrlyGram itself is in foreground (avoid other apps polluting)
        if (pureScreenOn && !appForeground) {
            return;
        }

        double[] x = new double[COMP_COUNT];
        double rawMirrlyMa = 0.0;
        for (int i = 0; i < COMP_COUNT; i++) {
            x[i] = Math.max(0.0, (rawCompUah[i] / 1000.0) / hours);
            rawMirrlyMa += x[i];
        }

        synchronized (LOCK) {
            ensureLoadedLocked();

            double predMirrlyMa = 0.0;
            for (int i = 0; i < COMP_COUNT; i++) {
                predMirrlyMa += weights[i] * x[i];
            }

            // Update idle/screen baseline during low-activity windows
            if (rawMirrlyMa < 12.0) {
                double residualBase = deviceTotalMa - predMirrlyMa;
                if (pureScreenOn && residualBase >= 65.0 && residualBase <= 1350.0) {
                    baselineScreenOnMa = baselineScreenOnMa * 0.90 + residualBase * 0.10;
                    persistLocked(false);
                } else if (pureScreenOff && residualBase >= 3.0 && residualBase <= 180.0) {
                    baselineScreenOffMa = baselineScreenOffMa * 0.90 + residualBase * 0.10;
                    persistLocked(false);
                }
            }

            // Need meaningful MirrlyGram load to separate signal from OS baseline noise
            if (rawMirrlyMa < 8.0) {
                return;
            }

            double activeBaseMa = pureScreenOn ? baselineScreenOnMa : baselineScreenOffMa;
            // Reject windows where an external spike (e.g. background system update or video) dominates
            if (deviceTotalMa > activeBaseMa * 1.6 + predMirrlyMa * 2.0 + 120.0) {
                return;
            }

            double observedMirrlyMa = Math.max(1.0, deviceTotalMa - activeBaseMa);
            // If deviceTotalMa is below baseline, gently pull baseline down in foreground
            if (deviceTotalMa < activeBaseMa && pureScreenOn && deviceTotalMa >= 90.0) {
                baselineScreenOnMa = baselineScreenOnMa * 0.85 + Math.max(90.0, deviceTotalMa - predMirrlyMa * 0.5) * 0.15;
                observedMirrlyMa = Math.max(1.0, deviceTotalMa - baselineScreenOnMa);
            }

            double rawErr = observedMirrlyMa - predMirrlyMa;
            double maxStepErr = Math.max(12.0, predMirrlyMa * 0.25);
            double clampedErr = Math.max(-maxStepErr, Math.min(maxStepErr, rawErr));

            double normSq = 36.0;
            for (int i = 0; i < COMP_COUNT; i++) {
                normSq += x[i] * x[i];
            }
            double lr = samplesCount < 12 ? 0.10 : (samplesCount < 40 ? 0.06 : 0.04);

            for (int i = 0; i < COMP_COUNT; i++) {
                if (x[i] <= 0.1) {
                    continue;
                }
                double deltaW = lr * clampedErr * x[i] / normSq;
                // Stronger L2 pull toward 1.0 prevents runaway drift from unrelated phone loads
                double regPull = 0.015 * (weights[i] - 1.0);
                weights[i] = clampWeight(weights[i] + deltaW - regPull);
            }

            double relErrPct = Math.min(100.0, (Math.abs(rawErr) / Math.max(10.0, observedMirrlyMa)) * 100.0);
            emaAbsErrorPct = emaAbsErrorPct * 0.88 + relErrPct * 0.12;
            samplesCount = Math.min(100_000, samplesCount + 1);
            persistLocked(true);
        }
    }

    private static int computeConfidencePercentLocked() {
        if (samplesCount <= 0) {
            return 0;
        }
        double sampleFactor = Math.min(1.0, samplesCount / 16.0);
        double accuracyFactor = Math.max(0.25, Math.min(1.0, 1.0 - (emaAbsErrorPct - 8.0) / 70.0));
        return (int) Math.max(5, Math.min(99, Math.round(sampleFactor * accuracyFactor * 100.0)));
    }

    private static double clampWeight(double w) {
        if (Double.isNaN(w) || Double.isInfinite(w)) {
            return 1.0;
        }
        return Math.max(MIN_WEIGHT, Math.min(MAX_WEIGHT, w));
    }

    private static void persistLocked(boolean includeWeights) {
        try {
            SharedPreferences.Editor ed = MirrlyConfig.getPowerPrefs().edit();
            if (includeWeights) {
                for (int i = 0; i < COMP_COUNT; i++) {
                    ed.putFloat(PREF_W_PREFIX + i, (float) weights[i]);
                }
                ed.putInt(PREF_SAMPLES, samplesCount);
                ed.putFloat(PREF_EMA_ERR_PCT, (float) emaAbsErrorPct);
            }
            ed.putFloat(PREF_BASE_ON_MA, (float) baselineScreenOnMa);
            ed.putFloat(PREF_BASE_OFF_MA, (float) baselineScreenOffMa);
            ed.apply();
        } catch (Throwable ignore) {
        }
    }
}
