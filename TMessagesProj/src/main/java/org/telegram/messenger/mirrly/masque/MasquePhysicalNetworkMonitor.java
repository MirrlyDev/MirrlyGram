package org.telegram.messenger.mirrly.masque;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.FileLog;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tracks the active system default Network for libmirrlymasque so QUIC/HTTP2 sockets
 * bind to the current physical interface and cleanly detect Wi-Fi / cellular handoffs.
 */
public final class MasquePhysicalNetworkMonitor {

    private static final int ANDROID_ENONET = 64;

    public interface Listener {
        void onPhysicalNetworkChanged(long newGeneration, boolean interfaceHandover);
    }

    private final ConnectivityManager connectivityManager;
    private final Listener listener;
    private final Object lock = new Object();
    private final AtomicLong generation = new AtomicLong(1L);

    private volatile @Nullable Network activeNetwork;
    private volatile @Nullable LinkProperties activeLinkProperties;
    private volatile @Nullable NetworkCapabilities activeCapabilities;
    private volatile @NonNull String activeLinkSignature = "";
    private volatile long lastSnapshotHandle = 0L;
    private volatile long directBindDeniedGen = -1L;
    private volatile long directBindDeniedSysHandle = -1L;
    private volatile boolean registered;

    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(@NonNull Network network) {
            updateNetworkSnapshot(network, null, null, true);
        }

        @Override
        public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities networkCapabilities) {
            updateNetworkSnapshot(network, null, networkCapabilities, false);
        }

        @Override
        public void onLinkPropertiesChanged(@NonNull Network network, @NonNull LinkProperties linkProperties) {
            updateNetworkSnapshot(network, linkProperties, null, false);
        }

        @Override
        public void onLost(@NonNull Network network) {
            boolean cleared = false;
            synchronized (lock) {
                if (activeNetwork != null && activeNetwork.getNetworkHandle() == network.getNetworkHandle()) {
                    activeNetwork = null;
                    activeLinkProperties = null;
                    activeCapabilities = null;
                    activeLinkSignature = "";
                    lastSnapshotHandle = 0L;
                    cleared = true;
                }
            }
            if (cleared) {
                long nextGen = generation.incrementAndGet();
                listener.onPhysicalNetworkChanged(nextGen, true);
            }
        }
    };

    public MasquePhysicalNetworkMonitor(@NonNull Context context, @NonNull Listener listener) {
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.connectivityManager = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        this.listener = listener;
        refreshCurrentSnapshotLocked();
    }

    public void start() {
        synchronized (lock) {
            directBindDeniedGen = -1L;
            directBindDeniedSysHandle = -1L;
            refreshCurrentSnapshotLocked();
            generation.incrementAndGet();
            if (registered || connectivityManager == null) {
                return;
            }
            try {
                connectivityManager.registerDefaultNetworkCallback(networkCallback);
                registered = true;
            } catch (Throwable t) {
                FileLog.e("MasquePhysicalNetworkMonitor: registerDefaultNetworkCallback failed", t);
            }
        }
    }

    public void stop() {
        synchronized (lock) {
            if (!registered || connectivityManager == null) {
                return;
            }
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Throwable ignore) {
            } finally {
                registered = false;
            }
        }
    }

    public long getGeneration() {
        return generation.get();
    }

    public int getFamilyMask() {
        LinkProperties lp = getEffectiveLinkProperties();
        if (lp == null) {
            return 0;
        }
        int mask = 0;
        for (LinkAddress addr : lp.getLinkAddresses()) {
            InetAddress inet = addr.getAddress();
            if (inet instanceof Inet4Address && !inet.isLoopbackAddress() && !inet.isLinkLocalAddress()) {
                mask |= MasqueNativeEngine.FAMILY_IPV4;
            } else if (inet instanceof Inet6Address && !inet.isLoopbackAddress() && !inet.isLinkLocalAddress()) {
                mask |= MasqueNativeEngine.FAMILY_IPV6;
            }
        }
        if (mask != 0) {
            mask |= MasqueNativeEngine.FAMILY_AUTHORITATIVE;
        }
        return mask;
    }

    @NonNull
    public long[] getRecoverySnapshot() {
        long gen = generation.get();
        int rawMask = getFamilyMask();
        long known = (rawMask & MasqueNativeEngine.FAMILY_AUTHORITATIVE) != 0 ? 1L : 0L;
        long ipMask = rawMask & (MasqueNativeEngine.FAMILY_IPV4 | MasqueNativeEngine.FAMILY_IPV6);
        return new long[]{gen, known, ipMask};
    }

    public int bindSocketToGeneration(int fd, long expectedGeneration) {
        return bindSocketToGeneration(fd, expectedGeneration, false);
    }

    public int bindSocketToGeneration(int fd, long expectedGeneration, boolean requireVpnProtection) {
        if (fd < 0) {
            return MasqueNativeEngine.BIND_RESULT_REJECTED;
        }
        long currentGen = generation.get();
        if (expectedGeneration > 0 && currentGen != expectedGeneration) {
            return MasqueNativeEngine.BIND_RESULT_STALE;
        }
        if (!requireVpnProtection && isDirectBindCurrentlyDenied()) {
            return MasqueNativeEngine.BIND_RESULT_BOUND;
        }
        Network net = getOrRefreshActiveNetwork();
        if (net == null) {
            if (!requireVpnProtection && connectivityManager != null) {
                try {
                    if (connectivityManager.getActiveNetwork() != null) {
                        return MasqueNativeEngine.BIND_RESULT_BOUND;
                    }
                } catch (Throwable ignore) {
                }
            }
            return MasqueNativeEngine.BIND_RESULT_REJECTED;
        }
        if (expectedGeneration > 0 && generation.get() != expectedGeneration) {
            return MasqueNativeEngine.BIND_RESULT_STALE;
        }
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.fromFd(fd)) {
            net.bindSocket(pfd.getFileDescriptor());
            if (expectedGeneration > 0 && generation.get() != expectedGeneration) {
                FileLog.w("MasquePhysicalNetworkMonitor: bindSocket stale after bind fd=" + fd + " expectedGen=" + expectedGeneration + " curGen=" + generation.get());
                return MasqueNativeEngine.BIND_RESULT_STALE;
            }
            return MasqueNativeEngine.BIND_RESULT_BOUND;
        } catch (Throwable t) {
            if ((expectedGeneration > 0 && generation.get() != expectedGeneration) || isNetworkGone(t)) {
                FileLog.w("MasquePhysicalNetworkMonitor: bindSocket network gone/stale fd=" + fd + " err=" + t.getMessage());
                return MasqueNativeEngine.BIND_RESULT_STALE;
            }
            if (!requireVpnProtection && isPermissionDenied(t)) {
                markDirectBindDenied(true);
                return MasqueNativeEngine.BIND_RESULT_BOUND;
            }
            FileLog.e("MasquePhysicalNetworkMonitor: bindSocket failed fd=" + fd + " reqVpn=" + requireVpnProtection + " err=" + t.getMessage());
            return MasqueNativeEngine.BIND_RESULT_REJECTED;
        }
    }

    private long getSysActiveHandle() {
        if (connectivityManager == null) {
            return 0L;
        }
        try {
            Network sysActive = connectivityManager.getActiveNetwork();
            return sysActive != null ? sysActive.getNetworkHandle() : 0L;
        } catch (Throwable ignore) {
            return 0L;
        }
    }

    private boolean isDirectBindCurrentlyDenied() {
        return directBindDeniedGen == generation.get()
                && directBindDeniedSysHandle == getSysActiveHandle();
    }

    private void markDirectBindDenied(boolean logOnce) {
        long genNow = generation.get();
        long sysHandle = getSysActiveHandle();
        boolean changed = directBindDeniedGen != genNow || directBindDeniedSysHandle != sysHandle;
        directBindDeniedGen = genNow;
        directBindDeniedSysHandle = sysHandle;
        if (logOnce && changed) {
            FileLog.d("MasquePhysicalNetworkMonitor: direct bind denied by active VPN/policy (gen="
                    + genNow + "), falling back to system default route");
        }
    }

    private static boolean isNetworkGone(@NonNull Throwable err) {
        Throwable cur = err;
        for (int depth = 0; cur != null && depth < 4; depth++) {
            if (cur instanceof ErrnoException && ((ErrnoException) cur).errno == ANDROID_ENONET) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static boolean isPermissionDenied(@NonNull Throwable err) {
        Throwable cur = err;
        for (int depth = 0; cur != null && depth < 4; depth++) {
            if (cur instanceof SecurityException) {
                return true;
            }
            if (cur instanceof ErrnoException) {
                int errno = ((ErrnoException) cur).errno;
                if (errno == OsConstants.EPERM || errno == OsConstants.EACCES) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    @Nullable
    private LinkProperties getEffectiveLinkProperties() {
        if (isDirectBindCurrentlyDenied() && connectivityManager != null) {
            try {
                Network sysActive = connectivityManager.getActiveNetwork();
                if (sysActive != null) {
                    LinkProperties sysLp = connectivityManager.getLinkProperties(sysActive);
                    if (sysLp != null) {
                        return sysLp;
                    }
                }
            } catch (Throwable ignore) {
            }
        }
        LinkProperties lp = activeLinkProperties;
        if (lp == null && connectivityManager != null) {
            Network net = getOrRefreshActiveNetwork();
            if (net != null) {
                try {
                    lp = connectivityManager.getLinkProperties(net);
                } catch (Throwable ignore) {
                }
            }
        }
        return lp;
    }

    @NonNull
    public String[] resolveHost(@Nullable String host) {
        if (TextUtils.isEmpty(host)) {
            return new String[0];
        }
        InetAddress[] addresses = null;
        if (!isDirectBindCurrentlyDenied()) {
            Network net = getOrRefreshActiveNetwork();
            if (net != null) {
                try {
                    addresses = net.getAllByName(host);
                } catch (Throwable t) {
                    if (isPermissionDenied(t)) {
                        markDirectBindDenied(false);
                    }
                }
            }
        }
        if (addresses == null || addresses.length == 0) {
            try {
                addresses = InetAddress.getAllByName(host);
            } catch (Throwable ignore) {
            }
        }
        if (addresses == null || addresses.length == 0) {
            return new String[0];
        }
        List<String> out = new ArrayList<>(addresses.length);
        for (InetAddress address : addresses) {
            String literal = address.getHostAddress();
            if (!TextUtils.isEmpty(literal)) {
                int pct = literal.indexOf('%');
                if (pct > 0) {
                    literal = literal.substring(0, pct);
                }
                out.add(literal);
            }
        }
        return out.toArray(new String[0]);
    }

    @NonNull
    public String[] getDnsServers() {
        LinkProperties lp = getEffectiveLinkProperties();
        if (lp == null) {
            return new String[0];
        }
        List<InetAddress> servers = lp.getDnsServers();
        if (servers == null || servers.isEmpty()) {
            return new String[0];
        }
        List<String> out = new ArrayList<>(servers.size());
        for (InetAddress addr : servers) {
            String host = addr.getHostAddress();
            if (TextUtils.isEmpty(host)) {
                continue;
            }
            long scopeId = 0L;
            if (addr instanceof Inet6Address) {
                scopeId = ((Inet6Address) addr).getScopeId();
            }
            int pct = host.indexOf('%');
            if (pct > 0) {
                host = host.substring(0, pct);
            }
            out.add(scopeId > 0 ? (host + "|" + scopeId) : host);
        }
        return out.toArray(new String[0]);
    }

    @Nullable
    private Network getOrRefreshActiveNetwork() {
        Network net = activeNetwork;
        if (net != null) {
            return net;
        }
        synchronized (lock) {
            if (activeNetwork == null) {
                refreshCurrentSnapshotLocked();
            }
            return activeNetwork;
        }
    }

    private void refreshCurrentSnapshotLocked() {
        if (connectivityManager == null) {
            return;
        }
        try {
            Network net = connectivityManager.getActiveNetwork();
            activeNetwork = net;
            if (net != null) {
                lastSnapshotHandle = net.getNetworkHandle();
                activeLinkProperties = connectivityManager.getLinkProperties(net);
                activeCapabilities = connectivityManager.getNetworkCapabilities(net);
                activeLinkSignature = buildLinkSignature(activeLinkProperties);
            } else {
                lastSnapshotHandle = 0L;
                activeLinkProperties = null;
                activeCapabilities = null;
                activeLinkSignature = "";
            }
        } catch (Throwable ignore) {
        }
    }

    public boolean refreshAndNotifyIfChanged() {
        if (connectivityManager == null) {
            return false;
        }
        boolean handover = false;
        synchronized (lock) {
            try {
                Network net = connectivityManager.getActiveNetwork();
                long newHandle = net != null ? net.getNetworkHandle() : 0L;
                LinkProperties newLp = net != null ? connectivityManager.getLinkProperties(net) : null;
                NetworkCapabilities newCaps = net != null ? connectivityManager.getNetworkCapabilities(net) : null;
                String newSig = buildLinkSignature(newLp);
                if (newHandle != lastSnapshotHandle || !TextUtils.equals(newSig, activeLinkSignature)) {
                    handover = true;
                    lastSnapshotHandle = newHandle;
                    activeNetwork = net;
                    activeLinkProperties = newLp;
                    activeCapabilities = newCaps;
                    activeLinkSignature = newSig;
                } else {
                    activeNetwork = net;
                    if (newLp != null) {
                        activeLinkProperties = newLp;
                    }
                    if (newCaps != null) {
                        activeCapabilities = newCaps;
                    }
                }
            } catch (Throwable ignore) {
            }
        }
        if (handover) {
            long nextGen = generation.incrementAndGet();
            listener.onPhysicalNetworkChanged(nextGen, true);
        }
        return handover;
    }

    private void updateNetworkSnapshot(
            @NonNull Network network,
            @Nullable LinkProperties lp,
            @Nullable NetworkCapabilities caps,
            boolean availableEvent
    ) {
        boolean bumpGeneration = false;
        boolean interfaceHandover = false;
        synchronized (lock) {
            long newHandle = network.getNetworkHandle();
            long prevHandle = lastSnapshotHandle;
            if (newHandle != prevHandle) {
                activeNetwork = network;
                lastSnapshotHandle = newHandle;
                bumpGeneration = true;
                interfaceHandover = true;
                try {
                    activeLinkProperties = lp != null ? lp : connectivityManager.getLinkProperties(network);
                    activeCapabilities = caps != null ? caps : connectivityManager.getNetworkCapabilities(network);
                } catch (Throwable ignore) {
                }
                activeLinkSignature = buildLinkSignature(activeLinkProperties);
            } else {
                if (lp != null) {
                    activeLinkProperties = lp;
                    String newSig = buildLinkSignature(lp);
                    if (!TextUtils.equals(newSig, activeLinkSignature)) {
                        activeLinkSignature = newSig;
                        bumpGeneration = true;
                        interfaceHandover = true;
                    }
                }
                if (caps != null) {
                    activeCapabilities = caps;
                }
                if (availableEvent) {
                    bumpGeneration = true;
                }
            }
        }
        if (bumpGeneration) {
            long nextGen = generation.incrementAndGet();
            listener.onPhysicalNetworkChanged(nextGen, interfaceHandover);
        }
    }

    @NonNull
    private static String buildLinkSignature(@Nullable LinkProperties lp) {
        if (lp == null) {
            return "";
        }
        String iface = lp.getInterfaceName();
        List<LinkAddress> addrs = lp.getLinkAddresses();
        ArrayList<String> ipList = new ArrayList<>(addrs.size());
        for (LinkAddress addr : addrs) {
            InetAddress inet = addr.getAddress();
            if (inet != null && !inet.isLoopbackAddress() && !inet.isLinkLocalAddress()) {
                ipList.add(inet.getHostAddress());
            }
        }
        Collections.sort(ipList);
        return (iface != null ? iface : "") + "|" + TextUtils.join(",", ipList);
    }

    public static boolean isSystemVpnActive(@Nullable Context context) {
        if (context == null || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
            return false;
        }
        try {
            Context app = context.getApplicationContext();
            Context resolved = app != null ? app : context;
            ConnectivityManager cm = (ConnectivityManager) resolved.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            Network active = cm.getActiveNetwork();
            if (active == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable ignore) {
            return false;
        }
    }
}
