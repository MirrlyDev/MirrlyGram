package org.telegram.messenger.mirrly;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class MirrlyAutoPilotPolicyTest {

    @Test
    public void wifiSsidAndBssidProduceExactWifiKey() {
        String k1 = MirrlyNetworkIdentityHelper.buildNetworkFingerprintKey(
                "wifi",
                "Studio-5G",
                "AA:11:22:33:44:55",
                Collections.singletonList("192.168.1.1"),
                Collections.singletonList("1.1.1.1"),
                Collections.singletonList("192.168.1.0/24"),
                ""
        );
        String k2 = MirrlyNetworkIdentityHelper.buildNetworkFingerprintKey(
                "wifi",
                "Guest-Net",
                "BB:11:22:33:44:55",
                Collections.singletonList("192.168.1.1"),
                Collections.singletonList("1.1.1.1"),
                Collections.singletonList("192.168.1.0/24"),
                ""
        );
        assertTrue(k1.startsWith("wifi:"));
        assertTrue(k2.startsWith("wifi:"));
        assertNotEquals(k1, k2);
    }

    @Test
    public void withoutLocationUsesFallbackPrefixAndCellularOperator() {
        String wifiFallback = MirrlyNetworkIdentityHelper.buildNetworkFingerprintKey(
                "wifi",
                "",
                "",
                Collections.singletonList("192.168.0.1"),
                Arrays.asList("1.1.1.1", "8.8.8.8"),
                Collections.singletonList("192.168.0.0/24"),
                ""
        );
        assertTrue(wifiFallback.startsWith("wifi-fb:"));

        String cellular = MirrlyNetworkIdentityHelper.buildNetworkFingerprintKey(
                "cell",
                "",
                "",
                Collections.singletonList("10.0.0.1"),
                Collections.singletonList("10.0.0.2"),
                Collections.singletonList("10.0.0.0/24"),
                "25001"
        );
        assertTrue(cellular.startsWith("cell:"));
        assertNotEquals(wifiFallback, cellular);
    }

    @Test
    public void sanitizeWifiTokenStripsQuotesAndPlaceholders() {
        assertEquals("", MirrlyNetworkIdentityHelper.sanitizeWifiToken("<unknown ssid>"));
        assertEquals("", MirrlyNetworkIdentityHelper.sanitizeWifiToken("02:00:00:00:00:00"));
        assertEquals("HomeNet", MirrlyNetworkIdentityHelper.sanitizeWifiToken("\"HomeNet\""));
    }

    @Test
    public void adaptiveMediaConcurrencyRespectsDiagnosisAndAutoPilotToggle() {
        boolean prevAp = MirrlyConfig.autoPilotEnabled;
        boolean prevTspu = MirrlyConfig.tspu16kbDetected;
        String prevDiag = MirrlyConfig.autoPilotDiagnosisCode;
        try {
            MirrlyConfig.autoPilotEnabled = true;
            MirrlyConfig.tspu16kbDetected = false;
            MirrlyConfig.autoPilotDiagnosisCode = "OK";
            assertEquals(0, MirrlyConfig.getAdaptiveMediaConcurrencyLimit(true));

            MirrlyConfig.tspu16kbDetected = true;
            MirrlyConfig.autoPilotDiagnosisCode = "TSPU_CDN_THROTTLED";
            assertEquals(1, MirrlyConfig.getAdaptiveMediaConcurrencyLimit(true));

            MirrlyConfig.tspu16kbDetected = false;
            MirrlyConfig.autoPilotDiagnosisCode = "REGIONAL_WHITELIST";
            assertEquals(1, MirrlyConfig.getAdaptiveMediaConcurrencyLimit(true));
            assertEquals(0, MirrlyConfig.getAdaptiveMediaConcurrencyLimit(false));

            MirrlyConfig.autoPilotEnabled = false;
            assertEquals(0, MirrlyConfig.getAdaptiveMediaConcurrencyLimit(true));
        } finally {
            MirrlyConfig.autoPilotEnabled = prevAp;
            MirrlyConfig.tspu16kbDetected = prevTspu;
            MirrlyConfig.autoPilotDiagnosisCode = prevDiag;
        }
    }

    @Test
    public void thermalMonitorEscalatesOnSlopeAndDrainWithHysteresisAndCapsMedia() {
        MirrlyThermalQosMonitor.Evaluator eval = new MirrlyThermalQosMonitor.Evaluator();

        MirrlyThermalQosMonitor.SampleResult s0 = eval.evaluateSample(0L, 0, 340, 420, false);
        assertEquals(MirrlyThermalQosMonitor.QOS_NORMAL, s0.qosLevel);
        assertEquals("thermal_ok", s0.reasonCode);

        // Rapid heat rise (+2.4 C in 20s => +7.2 C/min) while already >= 36.0 C -> severe heating_slope
        MirrlyThermalQosMonitor.SampleResult s1 = eval.evaluateSample(20_000L, 0, 364, 500, false);
        assertEquals(MirrlyThermalQosMonitor.QOS_SEVERE, s1.qosLevel);
        assertEquals("heating_slope", s1.reasonCode);
        assertTrue(s1.heatRateTenthsPerMin >= 25);

        // Cool conditions inside 60s hysteresis window -> remains held at QOS_SEVERE
        MirrlyThermalQosMonitor.SampleResult s2 = eval.evaluateSample(50_000L, 0, 338, 200, false);
        assertEquals(MirrlyThermalQosMonitor.QOS_SEVERE, s2.qosLevel);

        // After 60s hysteresis expires with low drain -> de-escalates cleanly
        MirrlyThermalQosMonitor.SampleResult s3 = eval.evaluateSample(85_000L, 0, 340, 200, false);
        assertEquals(MirrlyThermalQosMonitor.QOS_NORMAL, s3.qosLevel);
        assertEquals("thermal_ok", s3.reasonCode);

        // Sustained high battery drain (avg >= 950 mA while discharging) -> moderate high_drain
        MirrlyThermalQosMonitor.Evaluator drainEval = new MirrlyThermalQosMonitor.Evaluator();
        drainEval.evaluateSample(0L, 0, 330, 1000, false);
        MirrlyThermalQosMonitor.SampleResult sDrain = drainEval.evaluateSample(20_000L, 0, 330, 1000, false);
        assertEquals(MirrlyThermalQosMonitor.QOS_MODERATE, sDrain.qosLevel);
        assertEquals("high_drain", sDrain.reasonCode);

        boolean prevAp = MirrlyConfig.autoPilotEnabled;
        boolean prevQos = MirrlyConfig.adaptiveQos;
        int prevLevel = MirrlyConfig.qosLevel;
        String prevDiag = MirrlyConfig.autoPilotDiagnosisCode;
        boolean prevTspu = MirrlyConfig.tspu16kbDetected;
        try {
            MirrlyConfig.autoPilotEnabled = true;
            MirrlyConfig.adaptiveQos = true;
            MirrlyConfig.autoPilotDiagnosisCode = "OK";
            MirrlyConfig.tspu16kbDetected = false;
            MirrlyConfig.qosLevel = 1;
            assertEquals(2, MirrlyConfig.getAdaptiveMediaConcurrencyLimit(true));
            MirrlyConfig.qosLevel = 2;
            assertEquals(1, MirrlyConfig.getAdaptiveMediaConcurrencyLimit(true));
        } finally {
            MirrlyConfig.autoPilotEnabled = prevAp;
            MirrlyConfig.adaptiveQos = prevQos;
            MirrlyConfig.qosLevel = prevLevel;
            MirrlyConfig.autoPilotDiagnosisCode = prevDiag;
            MirrlyConfig.tspu16kbDetected = prevTspu;
        }
    }

    @Test
    public void fullAutoPilotDiffersFromEmergencyRescueMode() {
        int prevMode = MirrlyConfig.autoPilotMode;
        try {
            MirrlyConfig.autoPilotMode = 0;
            assertFalse(MirrlyConfig.isFullAutoPilot());
            MirrlyConfig.autoPilotMode = 1;
            assertTrue(MirrlyConfig.isFullAutoPilot());
            MirrlyConfig.autoPilotMode = 2;
            assertFalse(MirrlyConfig.isFullAutoPilot());
        } finally {
            MirrlyConfig.autoPilotMode = prevMode;
        }
    }
}
