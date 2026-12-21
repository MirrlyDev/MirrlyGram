package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Universal, hardware-agnostic Android battery profiler.
 * Detects chemistry/technology, cell topology (1S vs 2S series packs),
 * effective energy voltage alignment between pack voltage and HAL coulomb counters,
 * charging capabilities, cycle count (API 34+), and real State-of-Health (SoH)
 * without hardcoding device-specific assumptions.
 */
public final class MirrlyBatteryProfiler {

    public static final int TOPOLOGY_UNKNOWN = 0;
    public static final int TOPOLOGY_1S = 1;
    public static final int TOPOLOGY_2S = 2;

    private static final String PREF_SOH_FULL_MAH = "batt_soh_full_mah_v1";
    private static final String PREF_SOH_SAMPLES = "batt_soh_samples_v1";
    private static final String PREF_COUNTER_MULTIPLIER = "batt_cc_mult_v1";

    private static final Object LOCK = new Object();
    private static boolean loaded = false;
    private static double emaFullCapacityMah = 0.0;
    private static int sohSamples = 0;
    private static int learnedCounterMultiplier = 1;

    private MirrlyBatteryProfiler() {
    }

    public static final class BatteryHardwareInfo {
        @NonNull public final String technology;
        public final int cellCount;           // 1 or 2 (or 1 fallback)
        public final int topology;            // TOPOLOGY_1S / TOPOLOGY_2S / TOPOLOGY_UNKNOWN
        public final int packVoltageMv;       // Raw pack voltage (e.g. 8140 mV on 2S, 3890 mV on 1S)
        public final int cellVoltageMv;       // Estimated per-cell voltage (packVoltageMv / cellCount)
        public final int energyVoltageMv;     // Effective voltage matching CHARGE_COUNTER units for mW/mWh
        public final int counterMultiplier;   // 1 if CHARGE_COUNTER is 1S-equivalent, 2 if half-cell 2S
        public final int cycleCount;          // -1 if unavailable on this OS/PMIC
        public final int chargingStatusApi34; // -1 if < API 34
        public final int maxChargingCurrentMa;
        public final int maxChargingVoltageMv;
        public final float maxChargingWatts;
        public final double estimatedFullMah; // Coulomb-derived full capacity (0 if not yet estimated)
        public final double designCapacityMah;// OEM PowerProfile or fallback capacity
        public final float sohPercent;        // 0 if unknown, else 30..105%
        public final int sohSamples;

        BatteryHardwareInfo(
                @NonNull String technology,
                int cellCount,
                int topology,
                int packVoltageMv,
                int cellVoltageMv,
                int energyVoltageMv,
                int counterMultiplier,
                int cycleCount,
                int chargingStatusApi34,
                int maxChargingCurrentMa,
                int maxChargingVoltageMv,
                float maxChargingWatts,
                double estimatedFullMah,
                double designCapacityMah,
                float sohPercent,
                int sohSamples
        ) {
            this.technology = technology;
            this.cellCount = cellCount;
            this.topology = topology;
            this.packVoltageMv = packVoltageMv;
            this.cellVoltageMv = cellVoltageMv;
            this.energyVoltageMv = energyVoltageMv;
            this.counterMultiplier = counterMultiplier;
            this.cycleCount = cycleCount;
            this.chargingStatusApi34 = chargingStatusApi34;
            this.maxChargingCurrentMa = maxChargingCurrentMa;
            this.maxChargingVoltageMv = maxChargingVoltageMv;
            this.maxChargingWatts = maxChargingWatts;
            this.estimatedFullMah = estimatedFullMah;
            this.designCapacityMah = designCapacityMah;
            this.sohPercent = sohPercent;
            this.sohSamples = sohSamples;
        }
    }

    private static void ensureLoadedLocked() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            SharedPreferences prefs = MirrlyConfig.getPowerPrefs();
            float savedFull = prefs.getFloat(PREF_SOH_FULL_MAH, 0f);
            if (savedFull >= 1200f && savedFull <= 15000f) {
                emaFullCapacityMah = savedFull;
            }
            sohSamples = Math.max(0, prefs.getInt(PREF_SOH_SAMPLES, 0));
            int mult = prefs.getInt(PREF_COUNTER_MULTIPLIER, 1);
            learnedCounterMultiplier = (mult == 2) ? 2 : 1;
        } catch (Throwable ignore) {
        }
    }

    public static void resetLearnedSoh() {
        synchronized (LOCK) {
            emaFullCapacityMah = 0.0;
            sohSamples = 0;
            learnedCounterMultiplier = 1;
            loaded = true;
            try {
                MirrlyConfig.getPowerPrefs().edit()
                        .remove(PREF_SOH_FULL_MAH)
                        .remove(PREF_SOH_SAMPLES)
                        .remove(PREF_COUNTER_MULTIPLIER)
                        .apply();
            } catch (Throwable ignore) {
            }
        }
    }

    @NonNull
    public static BatteryHardwareInfo inspect(
            @Nullable Intent batteryIntent,
            int levelPct,
            boolean isCharging,
            int rawVoltageMv,
            float currentNowMa,
            long rawChargeCounterUah,
            long rawEnergyCounterNwh,
            double oemDesignCapacityMah
    ) {
        synchronized (LOCK) {
            ensureLoadedLocked();
        }

        String technology = "";
        int cycleCount = -1;
        int chargingStatusApi34 = -1;
        int maxChargeCurrentMa = 0;
        int maxChargeVoltageMv = 0;

        if (batteryIntent != null) {
            try {
                String tech = batteryIntent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY);
                if (!TextUtils.isEmpty(tech)) {
                    technology = normalizeTechnology(tech);
                }
            } catch (Throwable ignore) {
            }
            if (Build.VERSION.SDK_INT >= 34) {
                try {
                    int cycles = batteryIntent.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1);
                    if (cycles >= 0 && cycles < 50_000) {
                        cycleCount = cycles;
                    }
                } catch (Throwable ignore) {
                }
                try {
                    int chStatus = batteryIntent.getIntExtra("android.os.extra.CHARGING_STATUS", -1);
                    if (chStatus >= 0) {
                        chargingStatusApi34 = chStatus;
                    }
                } catch (Throwable ignore) {
                }
            }
            try {
                int maxCurrUa = batteryIntent.getIntExtra("max_charging_current", 0);
                if (maxCurrUa > 10_000) {
                    maxChargeCurrentMa = maxCurrUa / 1000;
                } else if (maxCurrUa > 0) {
                    maxChargeCurrentMa = maxCurrUa;
                }
                int maxVoltUv = batteryIntent.getIntExtra("max_charging_voltage", 0);
                if (maxVoltUv > 100_000) {
                    maxChargeVoltageMv = maxVoltUv / 1000;
                } else if (maxVoltUv > 0 && maxVoltUv < 100) {
                    maxChargeVoltageMv = maxVoltUv * 1000;
                } else if (maxVoltUv > 0) {
                    maxChargeVoltageMv = maxVoltUv;
                }
            } catch (Throwable ignore) {
            }
        }

        float maxChargingWatts = (maxChargeCurrentMa > 0 && maxChargeVoltageMv > 0)
                ? (maxChargeCurrentMa / 1000f) * (maxChargeVoltageMv / 1000f)
                : 0f;

        // Cell topology (1S vs 2S series) from pack voltage
        int packMv = rawVoltageMv > 0 ? rawVoltageMv : 3850;
        int topology;
        int cellCount;
        if (packMv >= 5500 && packMv <= 10_500) {
            topology = TOPOLOGY_2S;
            cellCount = 2;
        } else if (packMv >= 2400 && packMv <= 5200) {
            topology = TOPOLOGY_1S;
            cellCount = 1;
        } else {
            topology = TOPOLOGY_UNKNOWN;
            cellCount = 1;
        }
        int cellVoltageMv = Math.max(2500, packMv / cellCount);

        // Determine whether CHARGE_COUNTER on a 2S pack is reported per-string (half-cell) or 1S-equivalent.
        int counterMult = 1;
        int energyVoltageMv = cellVoltageMv;
        if (cellCount == 2) {
            boolean decidedByEnergyRatio = false;
            if (rawEnergyCounterNwh > 0 && rawChargeCounterUah > 0) {
                // 1 nWh / 1 uAh = 1 mV
                double ratioMv = (double) rawEnergyCounterNwh / (double) rawChargeCounterUah;
                if (ratioMv >= 5400.0 && ratioMv <= 10_000.0) {
                    // Energy and Charge counters share the 2S pack voltage (~7.7V..8.8V)
                    energyVoltageMv = packMv;
                    if (oemDesignCapacityMah >= 3500.0 && levelPct >= 20 && levelPct <= 98) {
                        double impliedFull = (rawChargeCounterUah / 1000.0) / (levelPct / 100.0);
                        if (impliedFull < oemDesignCapacityMah * 0.62) {
                            counterMult = 2;
                        }
                    }
                    decidedByEnergyRatio = true;
                } else if (ratioMv >= 2400.0 && ratioMv <= 5000.0) {
                    // HAL scales CHARGE_COUNTER to 1S-equivalent (~3.85V) while reporting pack voltage ~8.1V
                    energyVoltageMv = cellVoltageMv;
                    counterMult = 1;
                    decidedByEnergyRatio = true;
                }
            }
            if (!decidedByEnergyRatio && rawChargeCounterUah > 0 && levelPct >= 25 && levelPct <= 95 && oemDesignCapacityMah >= 3500.0) {
                double impliedFull = (rawChargeCounterUah / 1000.0) / (levelPct / 100.0);
                if (impliedFull >= 1100.0 && impliedFull < oemDesignCapacityMah * 0.62) {
                    counterMult = 2;
                    energyVoltageMv = packMv;
                }
            }
        } else {
            energyVoltageMv = packMv;
        }

        synchronized (LOCK) {
            if (cellCount == 2 && counterMult == 2 && learnedCounterMultiplier != 2) {
                learnedCounterMultiplier = 2;
                try {
                    MirrlyConfig.getPowerPrefs().edit().putInt(PREF_COUNTER_MULTIPLIER, 2).apply();
                } catch (Throwable ignore) {
                }
            } else if (cellCount == 2 && learnedCounterMultiplier == 2 && counterMult == 1) {
                // Keep learned 2x multiplier only if energy ratio didn't prove 1S-scaled HAL
                if (rawEnergyCounterNwh <= 0 || rawChargeCounterUah <= 0) {
                    counterMult = 2;
                    energyVoltageMv = packMv;
                }
            }
        }

        // Update robust State-of-Health (SoH) estimate from calm discharging/idle coulomb points
        double estFullMah;
        int currentSohSamples;
        synchronized (LOCK) {
            if (rawChargeCounterUah > 0 && levelPct >= 25 && levelPct <= 95 && !isCharging) {
                float absMa = Math.abs(currentNowMa);
                // Avoid heavy voltage sag windows (> 1400 mA) when estimating full capacity
                if (absMa <= 1400f) {
                    double equivalentChargeMah = (rawChargeCounterUah * counterMult) / 1000.0;
                    double sampleFull = equivalentChargeMah / (levelPct / 100.0);
                    if (sampleFull >= 1400.0 && sampleFull <= 14_000.0) {
                        if (emaFullCapacityMah <= 0.0 || sohSamples == 0) {
                            emaFullCapacityMah = sampleFull;
                        } else {
                            // Reject sudden outliers (> 25% jump)
                            double relDiff = Math.abs(sampleFull - emaFullCapacityMah) / emaFullCapacityMah;
                            if (relDiff <= 0.25) {
                                double alpha = sohSamples < 8 ? 0.25 : 0.08;
                                emaFullCapacityMah = emaFullCapacityMah * (1.0 - alpha) + sampleFull * alpha;
                            }
                        }
                        sohSamples = Math.min(100_000, sohSamples + 1);
                        try {
                            MirrlyConfig.getPowerPrefs().edit()
                                    .putFloat(PREF_SOH_FULL_MAH, (float) emaFullCapacityMah)
                                    .putInt(PREF_SOH_SAMPLES, sohSamples)
                                    .apply();
                        } catch (Throwable ignore) {
                        }
                    }
                }
            }
            estFullMah = emaFullCapacityMah;
            currentSohSamples = sohSamples;
        }

        double designMah = oemDesignCapacityMah >= 1500.0 ? oemDesignCapacityMah : 0.0;
        float sohPercent = 0f;
        if (estFullMah >= 1400.0 && designMah >= 1500.0) {
            double rawSoh = (estFullMah / designMah) * 100.0;
            sohPercent = (float) Math.max(30.0, Math.min(105.0, rawSoh));
        }

        return new BatteryHardwareInfo(
                technology,
                cellCount,
                topology,
                packMv,
                cellVoltageMv,
                energyVoltageMv,
                counterMult,
                cycleCount,
                chargingStatusApi34,
                maxChargeCurrentMa,
                maxChargeVoltageMv,
                maxChargingWatts,
                estFullMah,
                designMah,
                sohPercent,
                currentSohSamples
        );
    }

    @NonNull
    private static String normalizeTechnology(@NonNull String raw) {
        String s = raw.trim();
        if (s.equalsIgnoreCase("li-poly") || s.equalsIgnoreCase("lipoly") || s.equalsIgnoreCase("li-pol")) {
            return "Li-poly";
        }
        if (s.equalsIgnoreCase("li-ion") || s.equalsIgnoreCase("liion")) {
            return "Li-ion";
        }
        if (s.equalsIgnoreCase("lifepo4")) {
            return "LiFePO4";
        }
        return s;
    }
}
