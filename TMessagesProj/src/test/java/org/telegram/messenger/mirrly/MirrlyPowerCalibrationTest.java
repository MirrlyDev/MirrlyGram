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
        // Baseline screenOn = 290 mA. If real device drain is 540 mA -> observed Mirrly = 250 mA (> 156 mA predicted), weights must increase
        for (int i = 0; i < 6; i++) {
            MirrlyPowerCalibrator.observeDischargingWindow(
                    60_000L, 60_000L, 0L, true, 9_000L, cpuHeavy // 9000 uAh / 60s = 540 mA
            );
        }
        MirrlyPowerCalibrator.CalibrationSnapshot up = MirrlyPowerCalibrator.getSnapshot();
        assertTrue("Expected wCpu > 1.05, got " + up.wCpu, up.wCpu > 1.05);
        assertTrue(up.confidencePercent > 0);
        assertEquals(6, up.samplesCount);

        double wCpuBeforeBg = up.wCpu;
        // Screen-on while ANOTHER app is in foreground (appForeground == false) must NOT mutate weights
        MirrlyPowerCalibrator.observeDischargingWindow(
                60_000L, 60_000L, 0L, false, 18_000L, cpuHeavy
        );
        assertEquals(wCpuBeforeBg, MirrlyPowerCalibrator.getSnapshot().wCpu, 1e-6);

        // Reset and test downward adaptation (real device drain = 340 mA -> observed ~50 mA < 156 mA predicted)
        MirrlyPowerCalibrator.resetLearning();
        for (int i = 0; i < 6; i++) {
            MirrlyPowerCalibrator.observeDischargingWindow(
                    60_000L, 60_000L, 0L, true, 5_667L, cpuHeavy // ~340 mA total
            );
        }
        MirrlyPowerCalibrator.CalibrationSnapshot down = MirrlyPowerCalibrator.getSnapshot();
        assertTrue("Expected wCpu < 0.95, got " + down.wCpu, down.wCpu < 0.95);
    }
}
