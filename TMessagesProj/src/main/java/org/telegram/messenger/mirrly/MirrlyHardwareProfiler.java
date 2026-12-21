package org.telegram.messenger.mirrly;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Probes real device hardware capabilities without root:
 * <ul>
 *     <li>Multi-cluster OEM {@code PowerProfile} parsing (Android 8–16+)</li>
 *     <li>Live CPU cluster topology &amp; DVFS frequency reading from {@code /sys/devices/system/cpu/}</li>
 *     <li>Display refresh rate (60/90/120/144 Hz) &amp; Android 11+ {@code ThermalHeadroom}</li>
 * </ul>
 */
public final class MirrlyHardwareProfiler {

    private static final long THERMAL_HEADROOM_MIN_POLL_MS = 15_000L;
    private static final long DISPLAY_REFRESH_MIN_POLL_MS = 20_000L;
    private static final byte[] SMALL_READ_BUF = new byte[128];

    private MirrlyHardwareProfiler() {
    }

    public static final class CpuClusterSpec {
        public final int clusterIndex;
        public final int leadCpuId;
        public final int coreCount;
        public final long minFreqKhz;
        public final long maxFreqKhz;
        public final double oemClusterBaseMa;
        public final double oemMinCoreMa;
        public final double oemMaxCoreMa;

        CpuClusterSpec(
                int clusterIndex,
                int leadCpuId,
                int coreCount,
                long minFreqKhz,
                long maxFreqKhz,
                double oemClusterBaseMa,
                double oemMinCoreMa,
                double oemMaxCoreMa
        ) {
            this.clusterIndex = clusterIndex;
            this.leadCpuId = leadCpuId;
            this.coreCount = coreCount;
            this.minFreqKhz = minFreqKhz;
            this.maxFreqKhz = maxFreqKhz;
            this.oemClusterBaseMa = oemClusterBaseMa;
            this.oemMinCoreMa = oemMinCoreMa;
            this.oemMaxCoreMa = oemMaxCoreMa;
        }
    }

    public static final class HardwareProfile {
        public final boolean oemProfileLoaded;
        public final double oemBatteryCapacityMah;
        public final double cpuActiveNominalMa;
        public final double wifiActiveMa;
        public final double radioActiveMa;
        public final double screenOnMa;
        public final int cpuCoreCount;
        public final int cpuClusterCount;
        @NonNull public final List<CpuClusterSpec> clusters;

        HardwareProfile(
                boolean oemProfileLoaded,
                double oemBatteryCapacityMah,
                double cpuActiveNominalMa,
                double wifiActiveMa,
                double radioActiveMa,
                double screenOnMa,
                int cpuCoreCount,
                int cpuClusterCount,
                @NonNull List<CpuClusterSpec> clusters
        ) {
            this.oemProfileLoaded = oemProfileLoaded;
            this.oemBatteryCapacityMah = oemBatteryCapacityMah;
            this.cpuActiveNominalMa = cpuActiveNominalMa;
            this.wifiActiveMa = wifiActiveMa;
            this.radioActiveMa = radioActiveMa;
            this.screenOnMa = screenOnMa;
            this.cpuCoreCount = cpuCoreCount;
            this.cpuClusterCount = cpuClusterCount;
            this.clusters = clusters;
        }
    }

    public static final class LiveHardwareState {
        public final float cpuFrequencyFactor;     // ~0.25..2.80 relative to nominal
        public final float displayRefreshHz;       // 60..144 Hz
        public final float displayGpuMultiplier;   // 1.0 @ 60Hz .. 1.5 @ 144Hz
        public final float thermalHeadroom;        // NaN if unavailable; 0..1+ (1.0 = throttling threshold)
        public final float thermalLeakageFactor;   // 1.0..1.18 under heat
        public final long avgClusterFreqMhz;       // Readable live average MHz across clusters

        LiveHardwareState(
                float cpuFrequencyFactor,
                float displayRefreshHz,
                float displayGpuMultiplier,
                float thermalHeadroom,
                float thermalLeakageFactor,
                long avgClusterFreqMhz
        ) {
            this.cpuFrequencyFactor = cpuFrequencyFactor;
            this.displayRefreshHz = displayRefreshHz;
            this.displayGpuMultiplier = displayGpuMultiplier;
            this.thermalHeadroom = thermalHeadroom;
            this.thermalLeakageFactor = thermalLeakageFactor;
            this.avgClusterFreqMhz = avgClusterFreqMhz;
        }
    }

    private static volatile HardwareProfile cachedProfile;
    private static final Object INIT_LOCK = new Object();

    private static volatile long lastThermalHeadroomPollMs = 0L;
    private static volatile float cachedThermalHeadroom = Float.NaN;
    private static volatile long lastDisplayPollMs = 0L;
    private static volatile float cachedDisplayHz = 60f;

    @NonNull
    public static HardwareProfile getOrLoadProfile(@NonNull Context ctx) {
        HardwareProfile p = cachedProfile;
        if (p != null) {
            return p;
        }
        synchronized (INIT_LOCK) {
            if (cachedProfile != null) {
                return cachedProfile;
            }
            cachedProfile = probeHardwareProfile(ctx.getApplicationContext());
            return cachedProfile;
        }
    }

    @NonNull
    private static HardwareProfile probeHardwareProfile(@NonNull Context ctx) {
        boolean oemLoaded = false;
        double oemCapMah = 0.0;
        double cpuNominalMa = 165.0;
        double wifiMa = 130.0;
        double radioMa = 255.0;
        double screenOnMa = 95.0;

        int oemClusterCount = 0;
        double[] oemClusterPower = null;
        double[] oemClusterMinCore = null;
        double[] oemClusterMaxCore = null;

        try {
            Class<?> ppClass = Class.forName("com.android.internal.os.PowerProfile");
            Object instance = ppClass.getConstructor(Context.class).newInstance(ctx);

            try {
                Method getCap = ppClass.getMethod("getBatteryCapacity");
                Object capObj = getCap.invoke(instance);
                if (capObj instanceof Number) {
                    double cap = ((Number) capObj).doubleValue();
                    if (cap >= 1500.0 && cap <= 14_000.0) {
                        oemCapMah = cap;
                        oemLoaded = true;
                    }
                }
            } catch (Throwable ignore) {
            }

            // Modern multi-cluster PowerProfile API (Android 8–16)
            try {
                Method getNumClusters = ppClass.getMethod("getNumCpuClusters");
                Method getNumSteps = ppClass.getMethod("getNumSpeedStepsInCpuCluster", int.class);
                Method getAvgCore = ppClass.getMethod("getAveragePowerForCpuCore", int.class, int.class);
                Method getAvgCluster = null;
                try {
                    getAvgCluster = ppClass.getMethod("getAveragePowerForCpuCluster", int.class);
                } catch (Throwable ignore) {
                }

                Object numClustersObj = getNumClusters.invoke(instance);
                int nClusters = numClustersObj instanceof Number ? ((Number) numClustersObj).intValue() : 0;
                if (nClusters > 0 && nClusters <= 8) {
                    oemClusterCount = nClusters;
                    oemClusterPower = new double[nClusters];
                    oemClusterMinCore = new double[nClusters];
                    oemClusterMaxCore = new double[nClusters];
                    double weightedNominalSum = 0.0;
                    int validClusters = 0;

                    for (int c = 0; c < nClusters; c++) {
                        double cBase = 0.0;
                        if (getAvgCluster != null) {
                            Object cb = getAvgCluster.invoke(instance, c);
                            if (cb instanceof Number) {
                                cBase = Math.max(0.0, ((Number) cb).doubleValue());
                            }
                        }
                        oemClusterPower[c] = cBase;

                        Object stepsObj = getNumSteps.invoke(instance, c);
                        int steps = stepsObj instanceof Number ? ((Number) stepsObj).intValue() : 0;
                        double minMa = Double.MAX_VALUE;
                        double maxMa = 0.0;
                        double sumSteps = 0.0;
                        int validSteps = 0;
                        for (int s = 0; s < steps; s++) {
                            Object pObj = getAvgCore.invoke(instance, c, s);
                            if (pObj instanceof Number) {
                                double val = ((Number) pObj).doubleValue();
                                if (val > 0.0 && val <= 1500.0) {
                                    minMa = Math.min(minMa, val);
                                    maxMa = Math.max(maxMa, val);
                                    sumSteps += val;
                                    validSteps++;
                                }
                            }
                        }
                        if (validSteps > 0) {
                            oemClusterMinCore[c] = minMa;
                            oemClusterMaxCore[c] = maxMa;
                            double mid = sumSteps / validSteps;
                            // Weight higher clusters appropriately for active app threads
                            weightedNominalSum += cBase + mid * 1.4;
                            validClusters++;
                            oemLoaded = true;
                        }
                    }
                    if (validClusters > 0) {
                        double avgNominal = weightedNominalSum / validClusters;
                        if (avgNominal >= 35.0 && avgNominal <= 550.0) {
                            cpuNominalMa = avgNominal;
                        }
                    }
                }
            } catch (Throwable ignore) {
            }

            // Legacy / scalar keys fallback
            try {
                Method getAvg = ppClass.getMethod("getAveragePower", String.class);
                if (oemClusterCount == 0) {
                    double cpuAct = readPowerProfileDouble(getAvg, instance, "cpu.active");
                    if (cpuAct <= 0.0) {
                        cpuAct = readPowerProfileDouble(getAvg, instance, "cpu.cluster_power.big");
                    }
                    if (cpuAct >= 35.0 && cpuAct <= 500.0) {
                        cpuNominalMa = cpuAct;
                        oemLoaded = true;
                    }
                }

                double wifiAct = readPowerProfileDouble(getAvg, instance, "wifi.active");
                if (wifiAct <= 0.0) {
                    double wifiRx = readPowerProfileDouble(getAvg, instance, "wifi.controller.rx");
                    double wifiTx = readPowerProfileDouble(getAvg, instance, "wifi.controller.tx");
                    if (wifiRx > 0.0 || wifiTx > 0.0) {
                        wifiAct = Math.max(wifiRx, 0.0) * 0.4 + Math.max(wifiTx, 0.0) * 0.6;
                    }
                }
                if (wifiAct >= 25.0 && wifiAct <= 450.0) {
                    wifiMa = wifiAct;
                    oemLoaded = true;
                }

                double radioAct = readPowerProfileDouble(getAvg, instance, "radio.active");
                if (radioAct <= 0.0) {
                    double modRx = readPowerProfileDouble(getAvg, instance, "modem.controller.rx");
                    double modTx = readPowerProfileDouble(getAvg, instance, "modem.controller.tx");
                    if (modRx > 0.0 || modTx > 0.0) {
                        radioAct = Math.max(modRx, 0.0) * 0.45 + Math.max(modTx, 0.0) * 0.55;
                    }
                }
                if (radioAct >= 50.0 && radioAct <= 650.0) {
                    radioMa = radioAct;
                    oemLoaded = true;
                }

                double scrOn = readPowerProfileDouble(getAvg, instance, "screen.on");
                double scrFull = readPowerProfileDouble(getAvg, instance, "screen.full");
                if (scrOn >= 20.0 && scrOn <= 400.0) {
                    screenOnMa = scrOn + Math.max(0.0, scrFull) * 0.35;
                }
            } catch (Throwable ignore) {
            }
        } catch (Throwable ignore) {
        }

        // Scan /sys/devices/system/cpu/cpu*/cpufreq for real cluster topology
        List<CpuClusterSpec> clusters = probeSysfsCpuClusters(oemClusterPower, oemClusterMinCore, oemClusterMaxCore);
        int totalCores = Math.max(1, Runtime.getRuntime().availableProcessors());
        return new HardwareProfile(
                oemLoaded,
                oemCapMah,
                cpuNominalMa,
                wifiMa,
                radioMa,
                screenOnMa,
                totalCores,
                clusters.size(),
                Collections.unmodifiableList(clusters)
        );
    }

    @NonNull
    private static List<CpuClusterSpec> probeSysfsCpuClusters(
            @Nullable double[] oemClusterPower,
            @Nullable double[] oemClusterMinCore,
            @Nullable double[] oemClusterMaxCore
    ) {
        ArrayList<CpuClusterSpec> result = new ArrayList<>();
        int maxScan = Math.min(16, Math.max(4, Runtime.getRuntime().availableProcessors()));
        boolean[] visited = new boolean[maxScan];

        for (int cpu = 0; cpu < maxScan; cpu++) {
            if (visited[cpu]) {
                continue;
            }
            File cpufreqDir = new File("/sys/devices/system/cpu/cpu" + cpu + "/cpufreq");
            if (!cpufreqDir.isDirectory()) {
                continue;
            }
            int[] related = readIntListFile(new File(cpufreqDir, "related_cpus"));
            int coreCount = 1;
            if (related != null && related.length > 0) {
                coreCount = related.length;
                for (int r : related) {
                    if (r >= 0 && r < maxScan) {
                        visited[r] = true;
                    }
                }
            } else {
                visited[cpu] = true;
            }

            long minKhz = readLongFile(new File(cpufreqDir, "cpuinfo_min_freq"));
            long maxKhz = readLongFile(new File(cpufreqDir, "cpuinfo_max_freq"));
            if (maxKhz <= 0) {
                maxKhz = readLongFile(new File(cpufreqDir, "scaling_max_freq"));
            }
            if (minKhz <= 0) {
                minKhz = maxKhz > 0 ? maxKhz / 4 : 300_000L;
            }
            if (maxKhz < minKhz) {
                maxKhz = minKhz;
            }

            int idx = result.size();
            double cBase = (oemClusterPower != null && idx < oemClusterPower.length) ? oemClusterPower[idx] : 0.0;
            double cMin = (oemClusterMinCore != null && idx < oemClusterMinCore.length) ? oemClusterMinCore[idx] : 0.0;
            double cMax = (oemClusterMaxCore != null && idx < oemClusterMaxCore.length) ? oemClusterMaxCore[idx] : 0.0;
            result.add(new CpuClusterSpec(idx, cpu, coreCount, minKhz, maxKhz, cBase, cMin, cMax));
        }

        if (result.isEmpty()) {
            result.add(new CpuClusterSpec(0, 0, Math.max(1, Runtime.getRuntime().availableProcessors()), 300_000L, 2_000_000L, 0.0, 0.0, 0.0));
        }
        return result;
    }

    @NonNull
    public static LiveHardwareState sampleLiveState(
            @NonNull Context ctx,
            @NonNull HardwareProfile profile,
            int tempTenthsC,
            int thermalStatus
    ) {
        // 1. Live CPU cluster frequency factor
        double powerRatioSum = 0.0;
        double weightSum = 0.0;
        long mhzSum = 0L;
        int mhzCount = 0;

        for (int i = 0; i < profile.clusters.size(); i++) {
            CpuClusterSpec cl = profile.clusters.get(i);
            long curKhz = readLongFile(new File("/sys/devices/system/cpu/cpu" + cl.leadCpuId + "/cpufreq/scaling_cur_freq"));
            if (curKhz <= 0) {
                continue;
            }
            mhzSum += curKhz / 1000L;
            mhzCount++;

            double normFreq = cl.maxFreqKhz > cl.minFreqKhz
                    ? Math.max(0.0, Math.min(1.0, (double) (curKhz - cl.minFreqKhz) / (double) (cl.maxFreqKhz - cl.minFreqKhz)))
                    : 0.5;
            double clusterWeight = (i == 0) ? 1.0 : (i == 1 ? 1.4 : 1.8);
            double relPower;
            if (cl.oemMaxCoreMa > cl.oemMinCoreMa && cl.oemMaxCoreMa > 5.0) {
                // Interpolate along OEM power curve (superlinear DVFS ~ f^2)
                double curved = Math.pow(normFreq, 1.85);
                double curCoreMa = cl.oemMinCoreMa + (cl.oemMaxCoreMa - cl.oemMinCoreMa) * curved;
                double midMa = (cl.oemMinCoreMa + cl.oemMaxCoreMa) * 0.45;
                relPower = midMa > 1.0 ? (curCoreMa / midMa) : 1.0;
            } else {
                // Universal DVFS approximation: P ~ 0.35 + 1.65 * (f / f_max)^2.1
                double fRatio = cl.maxFreqKhz > 0 ? Math.max(0.15, Math.min(1.15, (double) curKhz / (double) cl.maxFreqKhz)) : 0.6;
                relPower = 0.35 + 1.65 * Math.pow(fRatio, 2.1);
            }
            powerRatioSum += relPower * clusterWeight;
            weightSum += clusterWeight;
        }

        float cpuFreqFactor = weightSum > 0.0
                ? (float) Math.max(0.35, Math.min(2.60, powerRatioSum / weightSum))
                : 1.0f;
        long avgMhz = mhzCount > 0 ? (mhzSum / mhzCount) : 0L;

        // 2. Display refresh rate
        long nowMs = SystemClock.elapsedRealtime();
        if (nowMs - lastDisplayPollMs >= DISPLAY_REFRESH_MIN_POLL_MS) {
            lastDisplayPollMs = nowMs;
            cachedDisplayHz = readDisplayRefreshRate(ctx);
        }
        float hz = cachedDisplayHz;
        float gpuMult = hz >= 135f ? 1.48f : (hz >= 110f ? 1.32f : (hz >= 85f ? 1.16f : 1.0f));

        // 3. Thermal headroom (API 30+, throttled to avoid framework rate-limit warnings)
        float headroom = cachedThermalHeadroom;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (nowMs - lastThermalHeadroomPollMs) >= THERMAL_HEADROOM_MIN_POLL_MS) {
            lastThermalHeadroomPollMs = nowMs;
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    float h = pm.getThermalHeadroom(10);
                    if (!Float.isNaN(h) && h >= 0f && h <= 5f) {
                        headroom = h;
                        cachedThermalHeadroom = h;
                    }
                }
            } catch (Throwable ignore) {
            }
        }

        float leakage = 1.0f;
        if (tempTenthsC >= 390 || thermalStatus >= 2 || (!Float.isNaN(headroom) && headroom >= 0.85f)) {
            float tempExcess = Math.max(0f, (tempTenthsC - 370) / 100f);
            float hrExcess = !Float.isNaN(headroom) ? Math.max(0f, headroom - 0.75f) * 0.18f : 0f;
            leakage = Math.min(1.18f, 1.0f + tempExcess * 0.08f + hrExcess);
        }

        return new LiveHardwareState(cpuFreqFactor, hz, gpuMult, headroom, leakage, avgMhz);
    }

    private static float readDisplayRefreshRate(@NonNull Context ctx) {
        try {
            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
                if (d != null) {
                    float rr = d.getRefreshRate();
                    if (rr >= 30f && rr <= 240f) {
                        return rr;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return 60f;
    }

    private static double readPowerProfileDouble(
            @NonNull Method method,
            @NonNull Object instance,
            @NonNull String item
    ) {
        try {
            Object val = method.invoke(instance, item);
            if (val instanceof Number) {
                return ((Number) val).doubleValue();
            }
        } catch (Throwable ignore) {
        }
        return -1.0;
    }

    private static long readLongFile(@NonNull File file) {
        String s = readSmallFile(file);
        if (s == null) {
            return -1L;
        }
        long val = 0L;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                val = val * 10L + (c - '0');
                any = true;
            } else if (any) {
                break;
            }
        }
        return any ? val : -1L;
    }

    @Nullable
    private static int[] readIntListFile(@NonNull File file) {
        String s = readSmallFile(file);
        if (s == null) {
            return null;
        }
        String[] parts = s.trim().split("\\s+");
        if (parts.length == 0) {
            return null;
        }
        int[] out = new int[parts.length];
        int count = 0;
        for (String part : parts) {
            try {
                out[count++] = Integer.parseInt(part);
            } catch (Throwable ignore) {
            }
        }
        return count > 0 ? Arrays.copyOf(out, count) : null;
    }

    @Nullable
    private static String readSmallFile(@NonNull File file) {
        if (!file.canRead()) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            int n = fis.read(SMALL_READ_BUF);
            if (n <= 0) {
                return null;
            }
            return new String(SMALL_READ_BUF, 0, n);
        } catch (Throwable ignore) {
            return null;
        }
    }
}
