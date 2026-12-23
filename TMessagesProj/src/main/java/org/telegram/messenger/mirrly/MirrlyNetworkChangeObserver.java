package org.telegram.messenger.mirrly;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.FileLog;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Single authoritative ConnectivityManager.NetworkCallback state machine for MirrlyGram.
 *
 * State transitions:
 *   UNAVAILABLE -> AVAILABLE_UNVALIDATED  (onAvailable: quiet, no false reconnect)
 *   AVAILABLE_UNVALIDATED -> VALIDATED_STABLE  (INTERNET + VALIDATED + effective NOT_SUSPENDED)
 *   VALIDATED_STABLE -> SUSPENDED  (loss of NOT_SUSPENDED on non-VPN networks)
 *   VALIDATED_STABLE / SUSPENDED -> UNAVAILABLE  (debounced disconnect grace)
 *
 * All callbacks run strictly off the UI thread and outside {@code stateLock} to prevent
 * deadlocks or ANRs during JNI calls into {@code libmirrlyengine.so}.
 */
public final class MirrlyNetworkChangeObserver {

    public enum NetworkState {
        UNAVAILABLE,
        AVAILABLE_UNVALIDATED,
        VALIDATED_STABLE,
        SUSPENDED
    }

    public interface Listener {
        void onNetworkValidated(@NonNull Network network, @NonNull NetworkCapabilities caps, boolean isInitial, boolean interfaceChanged);
        default void onNetworkUnvalidatedFallback(@NonNull Network network, @NonNull NetworkCapabilities caps, boolean isInitial, boolean interfaceChanged) {
            onNetworkValidated(network, caps, isInitial, interfaceChanged);
        }
        void onNetworkSuspended();
        void onNetworkLost();
        void onLinkPropertiesStable(@NonNull Network network, @NonNull NetworkCapabilities caps);
    }

    public static boolean shouldScheduleUnvalidatedFallback(
            boolean hasInternet,
            boolean hasNotSuspended,
            boolean validated,
            boolean isVpn
    ) {
        return hasInternet && hasNotSuspended && !validated && !isVpn;
    }

    private static final long WIFI_TO_CELLULAR_HANDOVER_DELAY_MS = 2_500L;
    private static final long UNVALIDATED_FALLBACK_DELAY_MS = 3_000L;
    private static final long DISCONNECT_GRACE_DELAY_MS = 7_000L;
    private static final long LINK_PROPS_SETTLE_DELAY_MS = 600L;

    private final Context appContext;
    @Nullable
    private final ConnectivityManager connectivityManager;
    private final Listener listener;
    private final HandlerThread workerThread;
    private final Handler workerHandler;
    private final Object stateLock = new Object();
    private final AtomicLong generationCounter = new AtomicLong(0L);

    @Nullable
    private ConnectivityManager.NetworkCallback networkCallback;
    @Nullable
    private Network currentDefaultNetwork;
    @Nullable
    private NetworkCapabilities currentCapabilities;
    @Nullable
    private LinkProperties currentLinkProperties;
    @Nullable
    private Network lastReportedNetwork;
    private int lastReportedMask = Integer.MIN_VALUE;
    private boolean hasReportedUsableNetwork = false;
    private boolean promotedUnvalidated = false;
    private NetworkState currentState = NetworkState.UNAVAILABLE;

    @Nullable
    private Runnable pendingDisconnectRunnable;
    @Nullable
    private Runnable pendingHandoverRunnable;
    @Nullable
    private Runnable pendingUnvalidatedRunnable;
    @Nullable
    private Runnable pendingLinkPropsRunnable;

    public MirrlyNetworkChangeObserver(@NonNull Context context, @NonNull Listener listener) {
        this.appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.connectivityManager = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        this.listener = listener;
        this.workerThread = new HandlerThread("mirrlyNetObserver");
        this.workerThread.start();
        this.workerHandler = new Handler(this.workerThread.getLooper());
    }

    public void start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || connectivityManager == null) {
            return;
        }
        synchronized (stateLock) {
            if (networkCallback != null) {
                return;
            }
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    boolean notifySuspended = false;
                    synchronized (stateLock) {
                        boolean hadStableNetwork = lastReportedNetwork != null
                                && currentState == NetworkState.VALIDATED_STABLE;
                        if (!network.equals(currentDefaultNetwork)) {
                            currentCapabilities = null;
                            currentLinkProperties = null;
                            promotedUnvalidated = false;
                            cancelPendingLinkPropsLocked();
                            cancelPendingUnvalidatedLocked();
                        }
                        currentDefaultNetwork = network;
                        currentState = NetworkState.AVAILABLE_UNVALIDATED;
                        if (hadStableNetwork && !network.equals(lastReportedNetwork)) {
                            MirrlyConnectionDiagnostics.recordEvent("net_obs", "onAvailable switch -> grace");
                            notifySuspended = true;
                            schedulePendingDisconnectLocked(DISCONNECT_GRACE_DELAY_MS);
                        } else {
                            MirrlyConnectionDiagnostics.recordEvent("net_obs", "onAvailable");
                        }
                    }
                    if (notifySuspended) {
                        dispatchSuspended();
                    }
                }

                @Override
                public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                    boolean notifyValidated = false;
                    boolean notifyInitial = false;
                    boolean notifyInterfaceChanged = false;
                    boolean notifySuspended = false;

                    synchronized (stateLock) {
                        if (currentDefaultNetwork != null && !currentDefaultNetwork.equals(network)) {
                            return;
                        }
                        currentDefaultNetwork = network;
                        currentCapabilities = caps;
                        if (currentLinkProperties == null && connectivityManager != null) {
                            try {
                                currentLinkProperties = connectivityManager.getLinkProperties(network);
                            } catch (Throwable ignore) {
                            }
                        }

                        boolean validated = MirrlyNetworkCapabilityPolicy.isEffectivelyValidated(Build.VERSION.SDK_INT, caps);
                        int mask = MirrlyNetworkCapabilityPolicy.evaluateTransportMask(Build.VERSION.SDK_INT, caps);
                        boolean usable = MirrlyNetworkCapabilityPolicy.isUsableInternet(Build.VERSION.SDK_INT, caps);

                        if (usable) {
                            promotedUnvalidated = false;
                            cancelPendingDisconnectLocked();
                            cancelPendingUnvalidatedLocked();
                            NetworkState oldState = currentState;
                            boolean sameReportedNetwork = network.equals(lastReportedNetwork);
                            int prevMask = lastReportedMask;
                            boolean wasWifiOrEth = prevMask != Integer.MIN_VALUE
                                    && (prevMask & MirrlyNetworkCapabilityPolicy.MASK_WIFI) != 0
                                    && (prevMask & MirrlyNetworkCapabilityPolicy.MASK_CELLULAR) == 0;
                            boolean isPureCellular = (mask & MirrlyNetworkCapabilityPolicy.MASK_CELLULAR) != 0
                                    && (mask & MirrlyNetworkCapabilityPolicy.MASK_WIFI) == 0;
                            boolean isDowngradeToCellular = hasReportedUsableNetwork && wasWifiOrEth && isPureCellular
                                    && (mask & MirrlyNetworkCapabilityPolicy.MASK_VPN) == 0;

                            if (isDowngradeToCellular) {
                                currentState = NetworkState.AVAILABLE_UNVALIDATED;
                                if (pendingHandoverRunnable == null) {
                                    final long expectedGen = generationCounter.incrementAndGet();
                                    final Network targetNet = network;
                                    final NetworkCapabilities targetCaps = caps;
                                    final int targetMask = mask;
                                    Runnable r = () -> {
                                        boolean fire = false;
                                        synchronized (stateLock) {
                                            if (generationCounter.get() != expectedGen) {
                                                return;
                                            }
                                            pendingHandoverRunnable = null;
                                            if (targetNet.equals(currentDefaultNetwork)) {
                                                currentState = NetworkState.VALIDATED_STABLE;
                promotedUnvalidated = true;
                                                lastReportedNetwork = targetNet;
                                                lastReportedMask = targetMask;
                                                hasReportedUsableNetwork = true;
                                                fire = true;
                                            }
                                        }
                                        if (fire) {
                                            dispatchValidated(targetNet, targetCaps, false, true);
                                        }
                                    };
                                    pendingHandoverRunnable = r;
                                    workerHandler.postDelayed(r, WIFI_TO_CELLULAR_HANDOVER_DELAY_MS);
                                }
                            } else {
                                cancelPendingHandoverLocked();
                                currentState = NetworkState.VALIDATED_STABLE;
                promotedUnvalidated = true;
                                if (sameReportedNetwork
                                        && (oldState == NetworkState.SUSPENDED || oldState == NetworkState.AVAILABLE_UNVALIDATED)
                                        && prevMask == mask) {
                                    notifyValidated = true;
                                    notifyInitial = false;
                                    notifyInterfaceChanged = false;
                                } else if (!sameReportedNetwork || prevMask != mask) {
                                    notifyInitial = !hasReportedUsableNetwork;
                                    notifyInterfaceChanged = hasReportedUsableNetwork && (!sameReportedNetwork || prevMask != mask);
                                    hasReportedUsableNetwork = true;
                                    lastReportedNetwork = network;
                                    lastReportedMask = mask;
                                    notifyValidated = true;
                                }
                            }
                        } else if (validated) {
                            // Validated but suspended (radio temporarily paused).
                            if (currentState != NetworkState.SUSPENDED) {
                                currentState = NetworkState.SUSPENDED;
                                notifySuspended = true;
                                schedulePendingDisconnectLocked(DISCONNECT_GRACE_DELAY_MS);
                            }
                        } else {
                            // Unvalidated (captive portal, DHCP pending, or blocked connectivity check).
                            boolean hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
                            boolean isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
                            boolean hasNotSuspended = Build.VERSION.SDK_INT < Build.VERSION_CODES.P
                                    || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED);
                            boolean eligibleFallback = shouldScheduleUnvalidatedFallback(hasInternet, hasNotSuspended, validated, isVpn)
                                    && (mask & MirrlyNetworkCapabilityPolicy.MASK_CONNECTED) != 0;
                            if (eligibleFallback
                                    && promotedUnvalidated
                                    && currentState == NetworkState.VALIDATED_STABLE
                                    && network.equals(lastReportedNetwork)
                                    && mask == lastReportedMask) {
                                // Keep already-promoted unvalidated link active without suspend/reconnect churn.
                                cancelPendingDisconnectLocked();
                            } else {
                                if (currentState == NetworkState.VALIDATED_STABLE || currentState == NetworkState.SUSPENDED) {
                                    currentState = NetworkState.AVAILABLE_UNVALIDATED;
                                    promotedUnvalidated = false;
                                    notifySuspended = true;
                                    schedulePendingDisconnectLocked(DISCONNECT_GRACE_DELAY_MS);
                                }
                                if (eligibleFallback) {
                                    scheduleUnvalidatedFallbackLocked(network, caps, mask);
                                } else {
                                    cancelPendingUnvalidatedLocked();
                                }
                            }
                        }
                    }

                    if (notifyValidated) {
                        dispatchValidated(network, caps, notifyInitial, notifyInterfaceChanged);
                    }
                    if (notifySuspended) {
                        dispatchSuspended();
                    }
                }

                @Override
                public void onLinkPropertiesChanged(@NonNull Network network, @NonNull LinkProperties linkProperties) {
                    synchronized (stateLock) {
                        if (!network.equals(currentDefaultNetwork)) {
                            return;
                        }
                        currentLinkProperties = linkProperties;
                        if (currentState != NetworkState.VALIDATED_STABLE || currentCapabilities == null) {
                            return;
                        }
                        cancelPendingLinkPropsLocked();
                        final Network targetNet = network;
                        final NetworkCapabilities targetCaps = currentCapabilities;
                        final long expectedGen = generationCounter.get();
                        Runnable r = () -> {
                            boolean fire = false;
                            synchronized (stateLock) {
                                if (generationCounter.get() != expectedGen) {
                                    return;
                                }
                                pendingLinkPropsRunnable = null;
                                if (targetNet.equals(currentDefaultNetwork) && currentState == NetworkState.VALIDATED_STABLE) {
                                    fire = true;
                                }
                            }
                            if (fire) {
                                workerHandler.post(() -> {
                                    try {
                                        listener.onLinkPropertiesStable(targetNet, targetCaps);
                                    } catch (Throwable t) {
                                        FileLog.e(t);
                                    }
                                });
                            }
                        };
                        pendingLinkPropsRunnable = r;
                        workerHandler.postDelayed(r, LINK_PROPS_SETTLE_DELAY_MS);
                    }
                }

                @Override
                public void onLost(@NonNull Network network) {
                    synchronized (stateLock) {
                        if (currentDefaultNetwork != null && !network.equals(currentDefaultNetwork)) {
                            return;
                        }
                        cancelPendingHandoverLocked();
                        cancelPendingUnvalidatedLocked();
                        cancelPendingLinkPropsLocked();
                        if (currentState != NetworkState.UNAVAILABLE) {
                            currentState = NetworkState.AVAILABLE_UNVALIDATED;
                            schedulePendingDisconnectLocked(DISCONNECT_GRACE_DELAY_MS);
                        }
                    }
                }

                @Override
                public void onUnavailable() {
                    synchronized (stateLock) {
                        cancelPendingHandoverLocked();
                        cancelPendingUnvalidatedLocked();
                        cancelPendingLinkPropsLocked();
                        if (currentState != NetworkState.UNAVAILABLE) {
                            schedulePendingDisconnectLocked(DISCONNECT_GRACE_DELAY_MS);
                        }
                    }
                }
            };
            try {
                connectivityManager.registerDefaultNetworkCallback(networkCallback);
            } catch (Throwable t) {
                FileLog.e(t);
                networkCallback = null;
            }
        }
    }

    public boolean isRunning() {
        synchronized (stateLock) {
            return networkCallback != null;
        }
    }

    public NetworkState getCurrentState() {
        synchronized (stateLock) {
            return currentState;
        }
    }

    public void post(@NonNull Runnable runnable) {
        workerHandler.post(runnable);
    }

    private void dispatchValidated(@NonNull Network network, @NonNull NetworkCapabilities caps, boolean isInitial, boolean interfaceChanged) {
        int mask = MirrlyNetworkCapabilityPolicy.evaluateTransportMask(Build.VERSION.SDK_INT, caps);
        boolean isVpn = (mask & MirrlyNetworkCapabilityPolicy.MASK_VPN) != 0;
        MirrlyConnectionDiagnostics.recordEvent(
                "net_valid",
                "initial=" + isInitial + " ifaceChg=" + interfaceChanged + " vpn=" + isVpn + " mask=" + mask
        );
        workerHandler.post(() -> {
            try {
                listener.onNetworkValidated(network, caps, isInitial, interfaceChanged);
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private void dispatchSuspended() {
        MirrlyConnectionDiagnostics.recordEvent("net_susp", "suspended");
        workerHandler.post(() -> {
            try {
                listener.onNetworkSuspended();
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private void schedulePendingDisconnectLocked(long delayMs) {
        if (pendingDisconnectRunnable != null) {
            return;
        }
        final long expectedGen = generationCounter.incrementAndGet();
        Runnable r = () -> {
            boolean shouldNotify;
            synchronized (stateLock) {
                if (generationCounter.get() != expectedGen) {
                    return;
                }
                pendingDisconnectRunnable = null;
                cancelPendingHandoverLocked();
                cancelPendingLinkPropsLocked();
                shouldNotify = hasReportedUsableNetwork || currentState != NetworkState.UNAVAILABLE;
                currentState = NetworkState.UNAVAILABLE;
                currentDefaultNetwork = null;
                currentCapabilities = null;
                currentLinkProperties = null;
                lastReportedNetwork = null;
                lastReportedMask = Integer.MIN_VALUE;
                promotedUnvalidated = false;
            }
            if (shouldNotify) {
                MirrlyConnectionDiagnostics.recordEvent("net_lost", "confirmed lost after grace");
                try {
                    listener.onNetworkLost();
                } catch (Throwable t) {
                    FileLog.e(t);
                }
            }
        };
        pendingDisconnectRunnable = r;
        workerHandler.postDelayed(r, delayMs);
    }

    private void cancelPendingDisconnectLocked() {
        if (pendingDisconnectRunnable != null) {
            workerHandler.removeCallbacks(pendingDisconnectRunnable);
            pendingDisconnectRunnable = null;
            generationCounter.incrementAndGet();
        }
    }

    private void cancelPendingHandoverLocked() {
        if (pendingHandoverRunnable != null) {
            workerHandler.removeCallbacks(pendingHandoverRunnable);
            pendingHandoverRunnable = null;
            generationCounter.incrementAndGet();
        }
    }

    private void dispatchUnvalidatedFallback(@NonNull Network network, @NonNull NetworkCapabilities caps, boolean isInitial, boolean interfaceChanged) {
        int mask = MirrlyNetworkCapabilityPolicy.evaluateTransportMask(Build.VERSION.SDK_INT, caps);
        boolean isVpn = (mask & MirrlyNetworkCapabilityPolicy.MASK_VPN) != 0;
        MirrlyConnectionDiagnostics.recordEvent(
                "net_unval_fb",
                "initial=" + isInitial + " ifaceChg=" + interfaceChanged + " vpn=" + isVpn + " mask=" + mask
        );
        workerHandler.post(() -> {
            try {
                listener.onNetworkUnvalidatedFallback(network, caps, isInitial, interfaceChanged);
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private void scheduleUnvalidatedFallbackLocked(
            @NonNull Network targetNet,
            @NonNull NetworkCapabilities targetCaps,
            int targetMask
    ) {
        if (pendingUnvalidatedRunnable != null) {
            return;
        }
        final long expectedGen = generationCounter.incrementAndGet();
        Runnable r = () -> {
            boolean fire = false;
            boolean notifyInitial = false;
            boolean notifyInterfaceChanged = false;
            synchronized (stateLock) {
                if (generationCounter.get() != expectedGen) {
                    return;
                }
                pendingUnvalidatedRunnable = null;
                if (!targetNet.equals(currentDefaultNetwork)) {
                    return;
                }
                cancelPendingDisconnectLocked();
                cancelPendingHandoverLocked();
                boolean sameReportedNetwork = targetNet.equals(lastReportedNetwork);
                int prevMask = lastReportedMask;
                currentState = NetworkState.VALIDATED_STABLE;
                promotedUnvalidated = true;
                notifyInitial = !hasReportedUsableNetwork;
                notifyInterfaceChanged = hasReportedUsableNetwork && (!sameReportedNetwork || prevMask != targetMask);
                hasReportedUsableNetwork = true;
                lastReportedNetwork = targetNet;
                lastReportedMask = targetMask;
                fire = true;
            }
            if (fire) {
                dispatchUnvalidatedFallback(targetNet, targetCaps, notifyInitial, notifyInterfaceChanged);
            }
        };
        pendingUnvalidatedRunnable = r;
        workerHandler.postDelayed(r, UNVALIDATED_FALLBACK_DELAY_MS);
    }

    private void cancelPendingUnvalidatedLocked() {
        if (pendingUnvalidatedRunnable != null) {
            workerHandler.removeCallbacks(pendingUnvalidatedRunnable);
            pendingUnvalidatedRunnable = null;
            generationCounter.incrementAndGet();
        }
    }

    private void cancelPendingLinkPropsLocked() {
        if (pendingLinkPropsRunnable != null) {
            workerHandler.removeCallbacks(pendingLinkPropsRunnable);
            pendingLinkPropsRunnable = null;
        }
    }
}
