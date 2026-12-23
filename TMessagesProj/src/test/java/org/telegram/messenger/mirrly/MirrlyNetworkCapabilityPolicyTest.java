package org.telegram.messenger.mirrly;

import android.net.ConnectivityManager;
import android.os.Build;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MirrlyNetworkCapabilityPolicyTest {

    @Test
    public void externalVpnWithoutNotSuspendedStaysOnline() {
        int mask = MirrlyNetworkCapabilityPolicy.evaluateTransportMask(
                Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                true,
                false,
                true,
                true,
                false
        );
        assertEquals(
                MirrlyNetworkCapabilityPolicy.MASK_CONNECTED
                        | MirrlyNetworkCapabilityPolicy.MASK_WIFI
                        | MirrlyNetworkCapabilityPolicy.MASK_VPN,
                mask
        );
    }

    @Test
    public void externalVpnWithoutUnderlyingTransportsStaysOnlineWithVpnBit() {
        int mask = MirrlyNetworkCapabilityPolicy.evaluateTransportMask(
                Build.VERSION_CODES.TIRAMISU,
                true,
                false,
                true,
                false,
                false
        );
        assertEquals(
                MirrlyNetworkCapabilityPolicy.MASK_CONNECTED
                        | MirrlyNetworkCapabilityPolicy.MASK_VPN,
                mask
        );
    }

    @Test
    public void physicalSuspendedNetworkWithoutVpnDropsOfflineOnApi28Plus() {
        int mask = MirrlyNetworkCapabilityPolicy.evaluateTransportMask(
                Build.VERSION_CODES.P,
                true,
                false,
                false,
                false,
                true
        );
        assertEquals(0, mask);
    }

    @Test
    public void missingInternetDropsOfflineEvenOnVpn() {
        int mask = MirrlyNetworkCapabilityPolicy.evaluateTransportMask(
                Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                false,
                true,
                true,
                true,
                false
        );
        assertEquals(0, mask);
    }

    @Test
    public void vpnToggleWhileOnlineDetectedEvenWhenWifiUnchanged() {
        int wifiOnly = MirrlyNetworkCapabilityPolicy.MASK_CONNECTED | MirrlyNetworkCapabilityPolicy.MASK_WIFI;
        int wifiPlusVpn = wifiOnly | MirrlyNetworkCapabilityPolicy.MASK_VPN;

        assertTrue(MirrlyNetworkCapabilityPolicy.didVpnToggleWhileOnline(wifiOnly, wifiPlusVpn));
        assertTrue(MirrlyNetworkCapabilityPolicy.didVpnToggleWhileOnline(wifiPlusVpn, wifiOnly));
        assertFalse(MirrlyNetworkCapabilityPolicy.didVpnToggleWhileOnline(Integer.MIN_VALUE, wifiPlusVpn));
        assertFalse(MirrlyNetworkCapabilityPolicy.didVpnToggleWhileOnline(0, wifiPlusVpn));
        assertFalse(MirrlyNetworkCapabilityPolicy.didVpnToggleWhileOnline(wifiPlusVpn, wifiPlusVpn));
    }

    @Test
    public void legacyVpnNetworkTypeMarksConnectedAndVpn() {
        int mask = MirrlyNetworkCapabilityPolicy.evaluateLegacyTypeMask(true, ConnectivityManager.TYPE_VPN);
        assertEquals(
                MirrlyNetworkCapabilityPolicy.MASK_CONNECTED | MirrlyNetworkCapabilityPolicy.MASK_VPN,
                mask
        );
    }

    @Test
    public void unvalidatedPhysicalNetworkIsRejectedButExternalVpnIsAllowed() {
        assertFalse(MirrlyNetworkCapabilityPolicy.isEffectivelyValidated(true, false, false));
        assertTrue(MirrlyNetworkCapabilityPolicy.isEffectivelyValidated(true, true, false));
        assertTrue(MirrlyNetworkCapabilityPolicy.isEffectivelyValidated(true, false, true));
        assertFalse(MirrlyNetworkCapabilityPolicy.isEffectivelyValidated(false, true, true));

        assertFalse(MirrlyNetworkCapabilityPolicy.isUsableInternet(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, true, false, true, false));
        assertFalse(MirrlyNetworkCapabilityPolicy.isUsableInternet(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, true, true, false, false));
        assertTrue(MirrlyNetworkCapabilityPolicy.isUsableInternet(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, true, true, true, false));
        assertTrue(MirrlyNetworkCapabilityPolicy.isUsableInternet(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, true, false, false, true));
    }
}
