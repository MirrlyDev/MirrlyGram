package org.telegram.messenger.mirrly;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.telephony.TelephonyManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Computes an anonymized SHA-256 fingerprint for the current active network
 * so mirrlyengine Auto-Pilot caches calibrated parameters per network.
 * Uses Wi-Fi SSID+BSSID when location permission is granted; otherwise falls
 * back to transport, gateway, DNS, IP prefix, and cellular MCC+MNC.
 */
public final class MirrlyNetworkIdentityHelper {

    public static final class Identity {
        public final String key;
        public final String transportLabel;
        public final boolean isWifi;
        public final boolean hasLocationPermission;
        public final boolean exactWifiFingerprint;

        public Identity(String key, String transportLabel, boolean isWifi, boolean hasLocationPermission, boolean exactWifiFingerprint) {
            this.key = key;
            this.transportLabel = transportLabel;
            this.isWifi = isWifi;
            this.hasLocationPermission = hasLocationPermission;
            this.exactWifiFingerprint = exactWifiFingerprint;
        }
    }

    private MirrlyNetworkIdentityHelper() {
    }

    public static boolean hasLocationPermission(@Nullable Context context) {
        if (context == null) {
            return false;
        }
        int fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION);
        if (fine == PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        int coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION);
        return coarse == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint({"MissingPermission", "HardwareIds"})
    @NonNull
    public static Identity resolve(@Nullable Context context) {
        if (context == null) {
            return new Identity("net:default", "net", false, false, false);
        }
        Context appCtx = context.getApplicationContext();
        boolean hasLoc = hasLocationPermission(appCtx);
        ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network active = cm != null ? cm.getActiveNetwork() : null;
        NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
        LinkProperties linkProps = active != null ? cm.getLinkProperties(active) : null;

        boolean isWifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        boolean isCellular = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
        boolean isEthernet = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        boolean isVpn = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);

        String ssid = "";
        String bssid = "";
        if (isWifi && hasLoc) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && caps.getTransportInfo() instanceof WifiInfo) {
                WifiInfo ti = (WifiInfo) caps.getTransportInfo();
                ssid = sanitizeWifiToken(ti.getSSID());
                bssid = sanitizeWifiToken(ti.getBSSID());
            }
            if (ssid.isEmpty() && bssid.isEmpty()) {
                try {
                    WifiManager wm = (WifiManager) appCtx.getSystemService(Context.WIFI_SERVICE);
                    WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
                    if (info != null) {
                        ssid = sanitizeWifiToken(info.getSSID());
                        bssid = sanitizeWifiToken(info.getBSSID());
                    }
                } catch (Throwable ignore) {
                }
            }
        }

        List<String> dnsServers = new ArrayList<>();
        List<String> gateways = new ArrayList<>();
        List<String> prefixes = new ArrayList<>();
        if (linkProps != null) {
            for (InetAddress dns : linkProps.getDnsServers()) {
                if (dns != null && dns.getHostAddress() != null) {
                    dnsServers.add(dns.getHostAddress());
                }
            }
            for (RouteInfo route : linkProps.getRoutes()) {
                if (route != null && route.isDefaultRoute() && route.getGateway() != null && route.getGateway().getHostAddress() != null) {
                    gateways.add(route.getGateway().getHostAddress());
                }
            }
            for (LinkAddress la : linkProps.getLinkAddresses()) {
                InetAddress addr = la != null ? la.getAddress() : null;
                if (addr == null || addr.getHostAddress() == null) {
                    continue;
                }
                String host = addr.getHostAddress();
                if (addr instanceof Inet4Address) {
                    int dot = host.lastIndexOf('.');
                    if (dot > 0) {
                        prefixes.add(host.substring(0, dot) + ".0/24");
                    }
                } else if (addr instanceof Inet6Address) {
                    String[] parts = host.split(":");
                    StringBuilder sb = new StringBuilder();
                    int limit = Math.min(4, parts.length);
                    for (int i = 0; i < limit; i++) {
                        if (i > 0) sb.append(':');
                        sb.append(parts[i]);
                    }
                    sb.append("::/64");
                    prefixes.add(sb.toString());
                }
            }
        }
        Collections.sort(dnsServers);
        Collections.sort(gateways);
        Collections.sort(prefixes);

        String operator = "";
        if (isCellular) {
            try {
                TelephonyManager tm = (TelephonyManager) appCtx.getSystemService(Context.TELEPHONY_SERVICE);
                if (tm != null && tm.getNetworkOperator() != null) {
                    operator = tm.getNetworkOperator();
                }
            } catch (Throwable ignore) {
            }
        }

        String transport = isVpn ? "vpn" : (isWifi ? "wifi" : (isCellular ? "cell" : (isEthernet ? "eth" : "net")));
        String key = buildNetworkFingerprintKey(transport, ssid, bssid, gateways, dnsServers, prefixes, operator);
        boolean exactWifi = "wifi".equals(transport) && (!ssid.isEmpty() || !bssid.isEmpty());
        return new Identity(key, transport, isWifi, hasLoc, exactWifi);
    }

    @NonNull
    public static String describeSanitizedCapabilities(@Nullable Context context) {
        if (context == null) {
            return "context=null";
        }
        try {
            Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return "cm=null";
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                return "legacy_api=" + Build.VERSION.SDK_INT;
            }
            Network active = cm.getActiveNetwork();
            if (active == null) {
                return "activeNetwork=none";
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            LinkProperties lp = cm.getLinkProperties(active);
            boolean hasV4 = false;
            boolean hasV6 = false;
            int dnsCount = 0;
            boolean hasDefaultRoute = false;
            int mtu = 0;
            if (lp != null) {
                dnsCount = lp.getDnsServers().size();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    mtu = lp.getMtu();
                }
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress addr = la != null ? la.getAddress() : null;
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        hasV4 = true;
                    } else if (addr instanceof Inet6Address && !addr.isLinkLocalAddress() && !addr.isLoopbackAddress()) {
                        hasV6 = true;
                    }
                }
                for (RouteInfo r : lp.getRoutes()) {
                    if (r != null && r.isDefaultRoute()) {
                        hasDefaultRoute = true;
                        break;
                    }
                }
            }
            if (caps == null) {
                return "caps=null hasV4=" + hasV4 + " hasV6=" + hasV6 + " dnsCount=" + dnsCount;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("transports=");
            boolean any = false;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                sb.append("VPN"); any = true;
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                if (any) sb.append('+');
                sb.append("WIFI"); any = true;
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                if (any) sb.append('+');
                sb.append("CELL"); any = true;
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                if (any) sb.append('+');
                sb.append("ETH"); any = true;
            }
            if (!any) {
                sb.append("OTHER");
            }
            sb.append(" internet=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
            sb.append(" validated=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            sb.append(" notVpn=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN));
            sb.append(" notMetered=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                sb.append(" notSuspended=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED));
                sb.append(" notRoaming=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING));
                sb.append(" notCongested=").append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED));
            }
            sb.append(" downKbps=").append(Math.max(0, caps.getLinkDownstreamBandwidthKbps()));
            sb.append(" upKbps=").append(Math.max(0, caps.getLinkUpstreamBandwidthKbps()));
            sb.append(" hasV4=").append(hasV4);
            sb.append(" hasV6=").append(hasV6);
            sb.append(" defaultRoute=").append(hasDefaultRoute);
            sb.append(" dnsCount=").append(dnsCount);
            if (mtu > 0) {
                sb.append(" mtu=").append(mtu);
            }
            return sb.toString();
        } catch (Throwable t) {
            return "cap_err=" + t.getClass().getSimpleName();
        }
    }

    public static String sanitizeWifiToken(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.trim();
        if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length() >= 2) {
            cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
        }
        if (cleaned.isEmpty()
                || "<unknown ssid>".equalsIgnoreCase(cleaned)
                || "02:00:00:00:00:00".equals(cleaned)) {
            return "";
        }
        return cleaned;
    }

    public static String buildNetworkFingerprintKey(
            String transport,
            String wifiSsid,
            String wifiBssid,
            List<String> gateways,
            List<String> dnsServers,
            List<String> ipPrefixes,
            String cellularOperator
    ) {
        String normTransport = transport == null ? "net" : transport.trim().toLowerCase(Locale.US);
        if (normTransport.isEmpty()) {
            normTransport = "net";
        }
        String cleanSsid = wifiSsid == null ? "" : wifiSsid.trim();
        String cleanBssid = wifiBssid == null ? "" : wifiBssid.trim().toLowerCase(Locale.US);
        if ("wifi".equals(normTransport) && (!cleanSsid.isEmpty() || !cleanBssid.isEmpty())) {
            String raw = "wifi|ssid=" + cleanSsid + "|bssid=" + cleanBssid;
            return "wifi:" + sha256Short(raw);
        }
        if ("vpn".equals(normTransport)) {
            StringBuilder vpnSb = new StringBuilder("vpn");
            vpnSb.append("|gw=").append(joinCsv(gateways));
            vpnSb.append("|dns=").append(joinCsv(dnsServers));
            vpnSb.append("|pfx=").append(joinCsv(ipPrefixes));
            return "vpn:" + sha256Short(vpnSb.toString());
        }
        StringBuilder sb = new StringBuilder();
        sb.append(normTransport);
        sb.append("|op=").append(cellularOperator == null ? "" : cellularOperator.trim());
        sb.append("|gw=").append(joinCsv(gateways));
        sb.append("|dns=").append(joinCsv(dnsServers));
        sb.append("|pfx=").append(joinCsv(ipPrefixes));
        String prefix = "wifi".equals(normTransport) ? "wifi-fb" : normTransport;
        return prefix + ":" + sha256Short(sb.toString());
    }

    /**
     * Detects transient SSID/BSSID visibility flickers on the exact same Android {@link Network}
     * handle (e.g., {@code wifi:<hash>} <-> {@code wifi-fb:<hash>}) so they do not trigger false
     * interface handovers or duplicate calibration restarts.
     */
    public static boolean isWifiFallbackFlipSameHandle(
            long prevHandle,
            long newHandle,
            int prevMask,
            int newMask,
            @Nullable String prevKey,
            @Nullable String newKey
    ) {
        if (prevHandle == Long.MIN_VALUE || prevHandle == 0L || prevHandle != newHandle || prevMask != newMask) {
            return false;
        }
        if (prevKey == null || newKey == null) {
            return false;
        }
        return (prevKey.startsWith("wifi:") && newKey.startsWith("wifi-fb:"))
                || (prevKey.startsWith("wifi-fb:") && newKey.startsWith("wifi:"));
    }

    private static String joinCsv(@Nullable List<String> items) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static String sha256Short(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8 && i < digest.length; i++) {
                hex.append(String.format(Locale.US, "%02x", digest[i] & 0xFF));
            }
            return hex.toString();
        } catch (Throwable t) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
