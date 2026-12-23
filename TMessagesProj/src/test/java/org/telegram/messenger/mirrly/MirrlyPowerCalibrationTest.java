package org.telegram.messenger.mirrly;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

public class MirrlyPowerCalibrationTest {

    @Before
    public void resetState() {
        MirrlyBatteryProfiler.resetLearnedSoh();
        MirrlyPowerCalibrator.resetLearning();
    }

    @Test
    public void detectsSingleCellBatteryAndSoh() {
        MirrlyBatteryProfiler.BatteryHardwareInfo info = MirrlyBatteryProfiler.inspect(
                null,
                50,
                false,
                3920,
                -350f,
                2_250_000L, // 2250 mAh at 50% -> 4500 mAh full
                0L,
                5000.0
        );
        assertEquals(1, info.cellCount);
        assertEquals(MirrlyBatteryProfiler.TOPOLOGY_1S, info.topology);
        assertEquals(3920, info.energyVoltageMv);
        assertEquals(1, info.counterMultiplier);
        assertEquals(4500.0, info.estimatedFullMah, 1.0);
        assertEquals(90.0f, info.sohPercent, 0.5f);
    }

    @Test
    public void detectsDualCell2SWith1sScaledCoulombCounter() {
        // Simulates Xiaomi 2S pack (~8.14V) where ENERGY_COUNTER / CHARGE_COUNTER ≈ 4070 mV (1S-equivalent HAL)
        long chargeCounterUah = 2_210_000L; // at 61% -> 3623 mAh
        long energyCounterNwh = chargeCounterUah * 4070L; // 4.07 V per 1S-equivalent mAh
        MirrlyBatteryProfiler.BatteryHardwareInfo info = MirrlyBatteryProfiler.inspect(
                null,
                61,
                false,
                8140,
                -420f,
                chargeCounterUah,
                energyCounterNwh,
                3874.0
        );
        assertEquals(2, info.cellCount);
        assertEquals(MirrlyBatteryProfiler.TOPOLOGY_2S, info.topology);
        assertEquals(4070, info.cellVoltageMv);
        assertEquals(4070, info.energyVoltageMv);
        assertEquals(1, info.counterMultiplier);
        assertTrue(info.sohPercent > 90f && info.sohPercent < 96f);
    }

    @Test
    public void detectsDualCell2SWithHalfCellCoulombCounter() {
        // Simulates OnePlus/Oppo 2S pack (~8.20V) where CHARGE_COUNTER reports single-string ~1350 mAh at 60% (=2250 mAh per cell)
        MirrlyBatteryProfiler.BatteryHardwareInfo info = MirrlyBatteryProfiler.inspect(
                null,
                60,
                false,
                8200,
                -300f,
                1_350_000L,
                0L,
                4500.0
        );
        assertEquals(2, info.cellCount);
        assertEquals(MirrlyBatteryProfiler.TOPOLOGY_2S, info.topology);
        assertEquals(2, info.counterMultiplier);
        assertEquals(8200, info.energyVoltageMv);
        assertEquals(4500.0, info.estimatedFullMah, 2.0);
        assertEquals(100.0f, info.sohPercent, 0.5f);
    }

    @Test
    public void autoCalibratorAdaptsBothUpAndDownAndGuardsExternalApps() {
        double[] cpuHeavy = new double[]{2_000.0, 200.0, 300.0, 0.0, 100.0}; // in 60s -> 120 mA CPU, 12 mA GPU, 18 mA Wi-Fi, 6 mA BG (raw total 156 mA)
        // Baseline screenOn = 420 mA. If real device drain is 670 mA -> observed Mirrly = 250 mA (> 156 mA predicted), weights must increase
        for (int i = 0; i < 6; i++) {
            MirrlyPowerCalibrator.observeDischargingWindow(
                    60_000L, 60_000L, 0L, true, 11_167L, cpuHeavy // 11167 uAh / 60s = 670 mA
            );
        }
        MirrlyPowerCalibrator.CalibrationSnapshot up = MirrlyPowerCalibrator.getSnapshot();
        assertTrue("Expected wCpu > 1.02, got " + up.wCpu, up.wCpu > 1.02);
        assertTrue("Expected wCpu <= 1.25, got " + up.wCpu, up.wCpu <= 1.25);
        assertTrue(up.confidencePercent > 0);
        assertEquals(6, up.samplesCount);

        double wCpuBeforeBg = up.wCpu;
        // Screen-on while ANOTHER app is in foreground (appForeground == false) must NOT mutate weights
        MirrlyPowerCalibrator.observeDischargingWindow(
                60_000L, 60_000L, 0L, false, 18_000L, cpuHeavy
        );
        assertEquals(wCpuBeforeBg, MirrlyPowerCalibrator.getSnapshot().wCpu, 1e-6);

        // Reset and test downward adaptation (real device drain = 470 mA -> observed ~50 mA < 156 mA predicted)
        MirrlyPowerCalibrator.resetLearning();
        for (int i = 0; i < 6; i++) {
            MirrlyPowerCalibrator.observeDischargingWindow(
                    60_000L, 60_000L, 0L, true, 7_833L, cpuHeavy // ~470 mA total
            );
        }
        MirrlyPowerCalibrator.CalibrationSnapshot down = MirrlyPowerCalibrator.getSnapshot();
        assertTrue("Expected wCpu < 0.98, got " + down.wCpu, down.wCpu < 0.98);
        assertTrue("Expected wCpu >= 0.70, got " + down.wCpu, down.wCpu >= 0.70);
    }

    @Test
    public void netDrainTrackerCancelsFuelGaugeReboundsAndLevelJitter() {
        MirrlyPowerTelemetry.NetDrainTracker tracker = new MirrlyPowerTelemetry.NetDrainTracker();
        // Seed at 3000 mAh, 60%
        assertEquals(0L, tracker.observeCoulomb(3_000_000L, false, 30_000L));
        assertEquals(0L, tracker.observeLevelDrop(60, false, 5000.0));

        // Drop 50 mAh -> rebound +40 mAh -> drop 50 mAh => net 60 mAh (NOT 100 mAh)
        long d1 = tracker.observeCoulomb(2_950_000L, false, 30_000L);
        long d2 = tracker.observeCoulomb(2_990_000L, false, 30_000L);
        long d3 = tracker.observeCoulomb(2_940_000L, false, 30_000L);
        assertEquals(60_000L, d1 + d2 + d3);

        // Level jitter 60 -> 59 -> 60 -> 59 => net 1% (50 mAh), NOT 2% (100 mAh)
        long l1 = tracker.observeLevelDrop(59, false, 5000.0);
        long l2 = tracker.observeLevelDrop(60, false, 5000.0);
        long l3 = tracker.observeLevelDrop(59, false, 5000.0);
        assertEquals(50_000L, l1 + l2 + l3);
    }

    @Test
    public void engineTrafficModelDoesNotExplodeOnManyLocalhostSockets() {
        // Simulates 127,450 localhost SOCKS5 connections and 746 MB over Wi-Fi (from real user log)
        long bytes = 746L * 1024L * 1024L;
        double uahWifi = MirrlyPowerTelemetry.EngineCostModel.computeTrafficUah(bytes, 127_450L, 5L, MirrlyPowerTelemetry.NET_WIFI);
        double mahWifi = uahWifi / 1000.0;
        assertTrue("Expected realistic Wi-Fi engine overhead (< 25 mAh), got " + mahWifi, mahWifi > 5.0 && mahWifi < 25.0);

        // Cellular should stay bounded even under a huge 429/error storm
        double uahCellStorm = MirrlyPowerTelemetry.EngineCostModel.computeTrafficUah(bytes, 10_000L, 500L, MirrlyPowerTelemetry.NET_CELLULAR);
        double mahCellStorm = uahCellStorm / 1000.0;
        assertTrue("Expected bounded cellular overhead (< 10 mAh), got " + mahCellStorm, mahCellStorm < 10.0);
    }
}
