package org.telegram.messenger.mirrly;

import android.annotation.TargetApi;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;

import androidx.annotation.Nullable;

/**
 * Normalizes Android {@link NetworkCapabilities} checks for {@link MirrlyEngineController} and
 * {@link MirrlyPushKeepAliveController} so external system VPNs ({@code TRANSPORT_VPN}) that omit
 * {@code NET_CAPABILITY_NOT_SUSPENDED} or {@code NET_CAPABILITY_VALIDATED} do not falsely push
 * SOCKS5 / MTProto offline.
 */
public final class MirrlyNetworkCapabilityPolicy {

    public static final int MASK_CONNECTED = 1;
    public static final int MASK_WIFI = 2;
    public static final int MASK_CELLULAR = 4;
    public static final int MASK_VPN = 8;

    private MirrlyNetworkCapabilityPolicy() {
    }

    public static boolean isEffectivelyNotSuspended(int sdkInt, boolean hasNotSuspended, boolean isVpn) {
        return sdkInt < Build.VERSION_CODES.P || isVpn || hasNotSuspended;
    }

    public static boolean isEffectivelyValidated(boolean hasInternet, boolean hasValidated, boolean isVpn) {
        return hasInternet && (isVpn || hasValidated);
    }

    public static boolean isUsableInternet(
            int sdkInt,
            boolean hasInternet,
            boolean hasValidated,
            boolean hasNotSuspended,
            boolean isVpn
    ) {
        return isEffectivelyValidated(hasInternet, hasValidated, isVpn)
                && isEffectivelyNotSuspended(sdkInt, hasNotSuspended, isVpn);
    }

    @TargetApi(Build.VERSION_CODES.M)
    public static boolean isEffectivelyValidated(int sdkInt, @Nullable NetworkCapabilities caps) {
        if (caps == null || sdkInt < Build.VERSION_CODES.M) {
            return false;
        }
        boolean hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        boolean hasValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        boolean isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        return isEffectivelyValidated(hasInternet, hasValidated, isVpn);
    }

    @TargetApi(Build.VERSION_CODES.M)
    public static boolean isUsableInternet(int sdkInt, @Nullable NetworkCapabilities caps) {
        if (caps == null || sdkInt < Build.VERSION_CODES.M) {
            return false;
        }
        boolean hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        boolean hasValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        boolean isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        boolean hasNotSuspended = sdkInt < Build.VERSION_CODES.P
                || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED);
        return isUsableInternet(sdkInt, hasInternet, hasValidated, hasNotSuspended, isVpn);
    }

    public static int evaluateTransportMask(
            int sdkInt,
            boolean hasInternet,
            boolean hasNotSuspended,
            boolean isVpn,
            boolean isWifiOrEthernet,
            boolean isCellular
    ) {
        if (!hasInternet || !isEffectivelyNotSuspended(sdkInt, hasNotSuspended, isVpn)) {
            return 0;
        }
        return MASK_CONNECTED
                | (isWifiOrEthernet ? MASK_WIFI : 0)
                | (isCellular ? MASK_CELLULAR : 0)
                | (isVpn ? MASK_VPN : 0);
    }

    @TargetApi(Build.VERSION_CODES.M)
    public static int evaluateTransportMask(int sdkInt, @Nullable NetworkCapabilities caps) {
        if (caps == null || sdkInt < Build.VERSION_CODES.M) {
            return 0;
        }
        boolean hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        boolean hasNotSuspended = sdkInt < Build.VERSION_CODES.P
                || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED);
        boolean isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        boolean isWifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        boolean isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
        return evaluateTransportMask(
                sdkInt,
                hasInternet,
                hasNotSuspended,
                isVpn,
                isWifiOrEthernet,
                isCellular
        );
    }

    public static int evaluateLegacyTypeMask(boolean isConnectedOrConnecting, int networkType) {
        if (!isConnectedOrConnecting) {
            return 0;
        }
        boolean isWifi = networkType == ConnectivityManager.TYPE_WIFI
                || networkType == ConnectivityManager.TYPE_ETHERNET;
        boolean isCellular = networkType == ConnectivityManager.TYPE_MOBILE;
        boolean isVpn = networkType == ConnectivityManager.TYPE_VPN;
        return MASK_CONNECTED
                | (isWifi ? MASK_WIFI : 0)
                | (isCellular ? MASK_CELLULAR : 0)
                | (isVpn ? MASK_VPN : 0);
    }

    public static boolean didVpnToggleWhileOnline(int prevMask, int newMask) {
        return prevMask != Integer.MIN_VALUE
                && (prevMask & MASK_CONNECTED) != 0
                && (newMask & MASK_CONNECTED) != 0
                && ((prevMask & MASK_VPN) != (newMask & MASK_VPN));
    }
}
