package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * Deterministic timed thermal & battery-drain monitor for MirrlyGram V2.
 * Measures 60-second sliding-window temperature slope (+C/min), discharge current (mA),
 * and hardware thermal status, applies 60s hysteresis on de-escalation, and pushes
 * telemetry + QoS throttle levels into mirrlyengine.
 */
public final class MirrlyThermalQosMonitor {

    public static final int TEMP_MODERATE_TENTHS_C = 390; // 39.0 C
    public static final int TEMP_SEVERE_TENTHS_C = 420;   // 42.0 C
    public static final int HEAT_RATE_MODERATE_TENTHS_PER_MIN = 12; // +1.2 C/min
    public static final int HEAT_RATE_SEVERE_TENTHS_PER_MIN = 25;   // +2.5 C/min
    public static final int DISCHARGE_MODERATE_MA = 900;
    public static final int DISCHARGE_SEVERE_MA = 1400;
    public static final long SLOPE_WINDOW_MS = 60_000L;
    public static final long MIN_SLOPE_ELAPSED_MS = 15_000L;
    public static final long DEESCALATION_HYSTERESIS_MS = 60_000L;

    public static final int QOS_NORMAL = 0;
    public static final int QOS_MODERATE = 1;
    public static final int QOS_SEVERE = 2;

    public static final class SampleResult {
        public final int qosLevel;
        public final int heatRateTenthsPerMin;
        public final int avgDischargeMa;
        @NonNull
        public final String reasonCode;

        SampleResult(int qosLevel, int heatRateTenthsPerMin, int avgDischargeMa, @NonNull String reasonCode) {
            this.qosLevel = qosLevel;
            this.heatRateTenthsPerMin = heatRateTenthsPerMin;
            this.avgDischargeMa = avgDischargeMa;
            this.reasonCode = reasonCode;
        }
    }

    public static final class Evaluator {
        private static final class WindowPoint {
            final long elapsedMs;
            final int tempTenthsC;
            final int dischargeMa;

            WindowPoint(long elapsedMs, int tempTenthsC, int dischargeMa) {
                this.elapsedMs = elapsedMs;
                this.tempTenthsC = tempTenthsC;
                this.dischargeMa = dischargeMa;
            }
        }

        private final ArrayDeque<WindowPoint> window = new ArrayDeque<>();
        private int currentLevel = QOS_NORMAL;
        @NonNull
        private String currentReason = "thermal_ok";
        private long lastElevatedElapsedMs = 0L;

        public synchronized SampleResult evaluateSample(
                long elapsedMs,
                int thermalStatus,
                int tempTenthsC,
                int dischargeMa,
                boolean isCharging
        ) {
            int cleanDischargeMa = isCharging ? 0 : Math.max(0, dischargeMa);
            if (tempTenthsC > 0 || cleanDischargeMa > 0) {
                window.addLast(new WindowPoint(elapsedMs, tempTenthsC, cleanDischargeMa));
            }
            while (window.size() > 12 || (!window.isEmpty() && (elapsedMs - window.peekFirst().elapsedMs) > SLOPE_WINDOW_MS)) {
                window.removeFirst();
            }

            int heatRateTenthsPerMin = 0;
            if (tempTenthsC > 0 && window.size() >= 2) {
                WindowPoint oldestValid = null;
                for (WindowPoint pt : window) {
                    if (pt.tempTenthsC > 0) {
                        oldestValid = pt;
                        break;
                    }
                }
                if (oldestValid != null) {
                    long dt = elapsedMs - oldestValid.elapsedMs;
                    if (dt >= MIN_SLOPE_ELAPSED_MS) {
                        heatRateTenthsPerMin = (int) Math.round(((double) (tempTenthsC - oldestValid.tempTenthsC) * 60_000.0) / (double) dt);
                    }
                }
            }

            int avgDischargeMa = cleanDischargeMa;
            if (!isCharging && !window.isEmpty()) {
                long sum = 0L;
                int count = 0;
                Iterator<WindowPoint> it = window.iterator();
                while (it.hasNext()) {
                    WindowPoint pt = it.next();
                    if (pt.dischargeMa > 0) {
                        sum += pt.dischargeMa;
                        count++;
                    }
                }
                if (count > 0) {
                    avgDischargeMa = (int) (sum / count);
                }
            }

            final int rawLevel;
            final String rawReason;
            if (tempTenthsC >= TEMP_SEVERE_TENTHS_C || thermalStatus >= 3) {
                rawLevel = QOS_SEVERE;
                rawReason = "thermal_severe";
            } else if (heatRateTenthsPerMin >= HEAT_RATE_SEVERE_TENTHS_PER_MIN && tempTenthsC >= 360) {
                rawLevel = QOS_SEVERE;
                rawReason = "heating_slope";
            } else if (!isCharging && avgDischargeMa >= DISCHARGE_SEVERE_MA) {
                rawLevel = QOS_SEVERE;
                rawReason = "drain_severe";
            } else if (tempTenthsC >= TEMP_MODERATE_TENTHS_C || thermalStatus >= 2) {
                rawLevel = QOS_MODERATE;
                rawReason = "thermal_moderate";
            } else if (heatRateTenthsPerMin >= HEAT_RATE_MODERATE_TENTHS_PER_MIN && tempTenthsC >= 350) {
                rawLevel = QOS_MODERATE;
                rawReason = "heating_slope";
            } else if (!isCharging && avgDischargeMa >= DISCHARGE_MODERATE_MA) {
                rawLevel = QOS_MODERATE;
                rawReason = "high_drain";
            } else {
                rawLevel = QOS_NORMAL;
                rawReason = "thermal_ok";
            }

            if (rawLevel > QOS_NORMAL) {
                lastElevatedElapsedMs = elapsedMs;
            }

            if (rawLevel > currentLevel) {
                currentLevel = rawLevel;
                currentReason = rawReason;
            } else if (rawLevel == currentLevel && rawLevel > QOS_NORMAL) {
                currentReason = rawReason;
            } else if (rawLevel < currentLevel) {
                if (elapsedMs - lastElevatedElapsedMs >= DEESCALATION_HYSTERESIS_MS) {
                    currentLevel = rawLevel;
                    currentReason = rawReason;
                }
            } else {
                currentReason = rawReason;
            }

            return new SampleResult(currentLevel, heatRateTenthsPerMin, avgDischargeMa, currentReason);
        }

        public synchronized void reset() {
            window.clear();
            currentLevel = QOS_NORMAL;
            currentReason = "thermal_ok";
            lastElevatedElapsedMs = 0L;
        }
    }

    private static final Evaluator EVALUATOR = new Evaluator();
    private static volatile long lastQuickSampleElapsedMs = 0L;

    private MirrlyThermalQosMonitor() {
    }

    public static void onSystemSnapshot(@Nullable MirrlyPowerTelemetry.SystemPowerSnapshot snap) {
        if (snap == null) {
            return;
        }
        float rawMa = snap.currentNowMa != 0f ? snap.currentNowMa : snap.currentAvgMa;
        int dischargeMa = snap.isCharging ? 0 : Math.round(Math.abs(rawMa));
        pushSample(
                SystemClock.elapsedRealtime(),
                snap.thermalStatus,
                snap.tempTenthsC,
                dischargeMa,
                snap.isCharging
        );
    }

    public static void sampleQuickIfDue(@Nullable Context ctx, long minIntervalMs) {
        if (ctx == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (minIntervalMs > 0 && (now - lastQuickSampleElapsedMs) < minIntervalMs) {
            return;
        }
        lastQuickSampleElapsedMs = now;
        try {
            Intent batteryIntent = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int tempTenthsC = 0;
            int status = BatteryManager.BATTERY_STATUS_UNKNOWN;
            int plugged = 0;
            if (batteryIntent != null) {
                tempTenthsC = batteryIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
                status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
                plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            }
            boolean isCharging = plugged != 0
                    || status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;

            int dischargeMa = 0;
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null && !isCharging) {
                int rawNow = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                if (rawNow == 0 || rawNow == Integer.MIN_VALUE || rawNow == Integer.MAX_VALUE) {
                    rawNow = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
                }
                if (rawNow != 0 && rawNow != Integer.MIN_VALUE && rawNow != Integer.MAX_VALUE) {
                    int abs = Math.abs(rawNow);
                    int ma = abs > 10_000 ? (abs / 1000) : abs;
                    if (ma <= 15_000) {
                        dischargeMa = ma;
                    }
                }
            }

            int thermalStatus = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    thermalStatus = pm.getCurrentThermalStatus();
                }
            }
            pushSample(now, thermalStatus, tempTenthsC, dischargeMa, isCharging);
        } catch (Throwable ignore) {
        }
    }

    private static void pushSample(
            long elapsedMs,
            int thermalStatus,
            int tempTenthsC,
            int dischargeMa,
            boolean isCharging
    ) {
        SampleResult res = EVALUATOR.evaluateSample(elapsedMs, thermalStatus, tempTenthsC, dischargeMa, isCharging);
        int effectiveLevel = MirrlyConfig.adaptiveQos ? res.qosLevel : QOS_NORMAL;
        MirrlyConfig.qosLevel = effectiveLevel;
        MirrlyConfig.adaptiveQosTriggerReason = res.reasonCode;
        MirrlyConfig.deviceTempTenthsC = tempTenthsC;
        MirrlyConfig.currentDrawMa = dischargeMa;
        MirrlyConfig.heatRateTenthsPerMin = res.heatRateTenthsPerMin;
        MirrlyConfig.deviceIsCharging = isCharging;
        MirrlyEngineController.applyBatteryQoSAndTelemetry(
                effectiveLevel,
                thermalStatus,
                tempTenthsC,
                dischargeMa,
                res.heatRateTenthsPerMin,
                isCharging
        );
    }
}
