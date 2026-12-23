package org.telegram.messenger.mirrly;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.tgnet.ConnectionsManager;

import java.util.Collections;

public class MirrlyConnectionDiagnosticsAndWatchdogTest {

    @Test
    public void sanitizeForExportRedactsSecretsLocalIpsWifiTokensAndCustomHosts() {
        String raw = "err secret=mySuperSecret123 ee0123456789abcdef0123456789abcdef0123 "
                + "socks5://alice:bobpass@192.168.1.42:1080 "
                + "v4:10.22.33.44 v6:fd00::1234 fe80::1%wlan0 "
                + "cgnat=100.64.12.99 ssid=\"HomeWiFi\" bssid=aa:bb:cc:dd:ee:ff "
                + "worker=my-edge.workers.dev proxy=ext.example.org dc=149.154.167.50";
        String out = MirrlyConnectionDiagnostics.sanitizeForExport(
                raw,
                "my-edge.workers.dev",
                "ext.example.org"
        );
        assertFalse(out.contains("mySuperSecret123"));
        assertFalse(out.contains("ee0123456789abcdef0123456789abcdef0123"));
        assertFalse(out.contains("alice:bobpass"));
        assertFalse(out.contains("192.168.1.42"));
        assertFalse(out.contains("10.22.33.44"));
        assertFalse(out.contains("fd00::1234"));
        assertFalse(out.contains("fe80::1"));
        assertFalse(out.contains("100.64.12.99"));
        assertFalse(out.contains("HomeWiFi"));
        assertFalse(out.contains("aa:bb:cc:dd:ee:ff"));
        assertFalse(out.contains("my-edge.workers.dev"));
        assertFalse(out.contains("ext.example.org"));
        assertTrue(out.contains("149.154.167.50"));
        assertTrue(out.contains("<custom-worker>"));
        assertTrue(out.contains("<external-proxy>"));
        assertTrue(out.contains("<local-ip>"));
        assertTrue(out.contains("<local-ipv6>"));
        assertTrue(out.contains("<secret>"));
        assertTrue(out.contains("<auth>"));
    }

    @Test
    public void diagnosticRingIsBoundedAt180Events() {
        MirrlyConnectionDiagnostics.clearForTests();
        for (int i = 0; i < 240; i++) {
            MirrlyConnectionDiagnostics.recordEvent("evt", "msg-" + i);
        }
        assertEquals(180, MirrlyConnectionDiagnostics.snapshotEvents().size());
        assertEquals("msg-60", MirrlyConnectionDiagnostics.snapshotEvents().get(0).message);
        assertEquals("msg-239", MirrlyConnectionDiagnostics.snapshotEvents().get(179).message);
        MirrlyConnectionDiagnostics.clearForTests();
    }

    @Test
    public void watchdogPolicyGatesEvaluationThresholdPopupCooldownAndDiagnosis() {
        assertTrue(MirrlyConnectionWatchdog.WatchdogPolicy.shouldEvaluate(
                true, true, true, true, false, ConnectionsManager.ConnectionStateConnectingToProxy
        ));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldEvaluate(
                false, true, true, true, false, ConnectionsManager.ConnectionStateConnectingToProxy
        ));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldEvaluate(
                true, false, true, true, false, ConnectionsManager.ConnectionStateConnectingToProxy
        ));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldEvaluate(
                true, true, true, false, false, ConnectionsManager.ConnectionStateConnectingToProxy
        ));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldEvaluate(
                true, true, true, true, true, ConnectionsManager.ConnectionStateConnectingToProxy
        ));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldEvaluate(
                true, true, true, true, false, ConnectionsManager.ConnectionStateConnected
        ));

        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.hasExceededThreshold(1000L, 12999L, 12000L));
        assertTrue(MirrlyConnectionWatchdog.WatchdogPolicy.hasExceededThreshold(1000L, 13000L, 12000L));
        assertTrue(MirrlyConnectionWatchdog.WatchdogPolicy.shouldPopupForKey("1|s5:10889:true|vpn=false", "2|s5:10889:true|vpn=true"));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldPopupForKey("2|s5:10889:true|vpn=true", "2|s5:10889:true|vpn=true"));

        assertEquals("PORT_BUSY", MirrlyConnectionWatchdog.WatchdogPolicy.classifyDiagnosisCode(
                "PORT_BUSY", true, "OFFLINE", "dns", "e", "d", true
        ));
        assertEquals("REGIONAL_WHITELIST", MirrlyConnectionWatchdog.WatchdogPolicy.classifyDiagnosisCode(
                "", true, "REGIONAL_WHITELIST", "tls_fail", "", "", false
        ));
        assertEquals("VPN_CONFLICT", MirrlyConnectionWatchdog.WatchdogPolicy.classifyDiagnosisCode(
                "", true, "OK", "tls_fail", "", "", false
        ));
        assertEquals("DNS_FAIL", MirrlyConnectionWatchdog.WatchdogPolicy.classifyDiagnosisCode(
                "", false, "OK", "dns", "", "no host", false
        ));
        assertEquals("TLS_FAIL", MirrlyConnectionWatchdog.WatchdogPolicy.classifyDiagnosisCode(
                "", false, "OK", "tls_timeout", "timeout", "", false
        ));
        assertEquals("RATE_LIMITED_429", MirrlyConnectionWatchdog.WatchdogPolicy.classifyDiagnosisCode(
                "", false, "OK", "ws_429", "429", "", false
        ));
        assertEquals("RESCUE_FAILED", MirrlyConnectionWatchdog.WatchdogPolicy.classifyDiagnosisCode(
                "", false, "OK", "", "", "", true
        ));

        assertTrue(MirrlyConnectionWatchdog.WatchdogPolicy.isCalibrationDiagnosisFresh(13L, 13L));
        assertTrue(MirrlyConnectionWatchdog.WatchdogPolicy.isCalibrationDiagnosisFresh(9L, 0L));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.isCalibrationDiagnosisFresh(9L, 13L));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.isCalibrationDiagnosisFresh(0L, 13L));

        assertTrue(MirrlyConnectionWatchdog.WatchdogPolicy.shouldAutoRevertManualDefaults(0, true));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldAutoRevertManualDefaults(0, false));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldAutoRevertManualDefaults(1, true));
        assertFalse(MirrlyConnectionWatchdog.WatchdogPolicy.shouldAutoRevertManualDefaults(2, true));
    }

    @Test
    public void vpnFingerprintPrefixIsDistinctFromWifiAndCellular() {
        String vpn = MirrlyNetworkIdentityHelper.buildNetworkFingerprintKey(
                "vpn",
                "IgnoreMe",
                "AA:BB:CC:DD:EE:FF",
                Collections.singletonList("10.8.0.1"),
                Collections.singletonList("1.1.1.1"),
                Collections.singletonList("10.8.0.0/24"),
                "25001"
        );
        String wifi = MirrlyNetworkIdentityHelper.buildNetworkFingerprintKey(
                "wifi",
                "IgnoreMe",
                "AA:BB:CC:DD:EE:FF",
                Collections.singletonList("10.8.0.1"),
                Collections.singletonList("1.1.1.1"),
                Collections.singletonList("10.8.0.0/24"),
                "25001"
        );
        assertTrue(vpn.startsWith("vpn:"));
        assertTrue(wifi.startsWith("wifi:"));
        assertNotEquals(vpn, wifi);
    }

    @Test
    public void developerDefaultsMatchMirrlyConfigLoadedDefaults() {
        MirrlyConfig.applyDeveloperNetworkDefaultsFields();
        assertFalse(MirrlyConfig.areManualSettingsModifiedFromDefaults());

        MirrlyConfig.tlsEnabled = true;
        assertTrue(MirrlyConfig.areManualSettingsModifiedFromDefaults());
        MirrlyConfig.applyDeveloperNetworkDefaultsFields();
        assertFalse(MirrlyConfig.areManualSettingsModifiedFromDefaults());

        MirrlyConfig.tlsClientHelloSplit = false;
        assertTrue(MirrlyConfig.areManualSettingsModifiedFromDefaults());
        MirrlyConfig.applyDeveloperNetworkDefaultsFields();
        assertFalse(MirrlyConfig.areManualSettingsModifiedFromDefaults());

        MirrlyConfig.tlsSplitDelayMs = 25;
        assertTrue(MirrlyConfig.areManualSettingsModifiedFromDefaults());
        MirrlyConfig.applyDeveloperNetworkDefaultsFields();
        assertFalse(MirrlyConfig.areManualSettingsModifiedFromDefaults());
    }

    @Test
    public void sanitizeForExportPreservesJsonQuotesOnRouteFingerprint() {
        String json = "{\"route_fingerprint\":\"v4:192.168.1.42|v6:\",\"ok\":true}";
        String out = MirrlyConnectionDiagnostics.sanitizeForExport(json, null, null);
        assertEquals("{\"route_fingerprint\":\"v4:<ip>|v6:\",\"ok\":true}", out);

        String dualJson = "{\"route_fingerprint\":\"v4:10.0.0.2|v6:fd00::1234\",\"ok\":true}";
        String dualOut = MirrlyConnectionDiagnostics.sanitizeForExport(dualJson, null, null);
        assertEquals("{\"route_fingerprint\":\"v4:<ip>|v6:<ip>\",\"ok\":true}", dualOut);
    }

    @Test
    public void wifiFallbackFlipOnSameHandleIsSuppressed() {
        assertTrue(MirrlyNetworkIdentityHelper.isWifiFallbackFlipSameHandle(
                42L, 42L, 3, 3, "wifi:b08d8ae7f9a77098", "wifi-fb:f0327dc1aafca842"
        ));
        assertTrue(MirrlyNetworkIdentityHelper.isWifiFallbackFlipSameHandle(
                42L, 42L, 3, 3, "wifi-fb:f0327dc1aafca842", "wifi:b08d8ae7f9a77098"
        ));
        assertFalse(MirrlyNetworkIdentityHelper.isWifiFallbackFlipSameHandle(
                42L, 99L, 3, 3, "wifi:b08d8ae7f9a77098", "wifi-fb:f0327dc1aafca842"
        ));
        assertFalse(MirrlyNetworkIdentityHelper.isWifiFallbackFlipSameHandle(
                42L, 42L, 3, 5, "wifi:b08d8ae7f9a77098", "cell:8279e4fad194a5c1"
        ));
        assertFalse(MirrlyNetworkIdentityHelper.isWifiFallbackFlipSameHandle(
                0L, 0L, 3, 3, "wifi:b08d8ae7f9a77098", "wifi-fb:f0327dc1aafca842"
        ));
    }

    @Test
    public void unvalidatedFallbackPolicyAppliesOnlyToNonVpnInternetLinks() {
        assertTrue(MirrlyNetworkChangeObserver.shouldScheduleUnvalidatedFallback(true, true, false, false));
        assertFalse(MirrlyNetworkChangeObserver.shouldScheduleUnvalidatedFallback(true, true, true, false));
        assertFalse(MirrlyNetworkChangeObserver.shouldScheduleUnvalidatedFallback(true, true, false, true));
        assertFalse(MirrlyNetworkChangeObserver.shouldScheduleUnvalidatedFallback(false, true, false, false));
        assertFalse(MirrlyNetworkChangeObserver.shouldScheduleUnvalidatedFallback(true, false, false, false));
    }

    @Test
    public void formatMasqueStateSurfacesConnectingAndStoppedProperly() {
        assertEquals("Bypassed (System VPN)", MirrlyFeedbackHelper.formatMasqueState(true, true, null));
        assertEquals("Disabled", MirrlyFeedbackHelper.formatMasqueState(false, false, null));
        assertEquals("Standby", MirrlyFeedbackHelper.formatMasqueState(false, true, null));
    }
}
