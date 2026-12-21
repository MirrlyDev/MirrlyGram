package org.telegram.messenger.mirrly.masque;

import androidx.annotation.Nullable;

/**
 * Pure lifecycle and recovery predicates for {@link MasqueProxyController}.
 */
final class MasqueLifecyclePolicy {

    private MasqueLifecyclePolicy() {
    }

    static boolean shouldStayAlive(
            boolean bypassedBySystemVpn,
            boolean anyBypassEnabled,
            int activeCallLeases,
            boolean callPrepareActive,
            boolean miniAppsLeaseActive,
            boolean miniAppsProxyEnabled,
            boolean keepWarm
    ) {
        if (bypassedBySystemVpn || !anyBypassEnabled) {
            return false;
        }
        if (activeCallLeases > 0 || callPrepareActive) {
            return true;
        }
        if (miniAppsLeaseActive && miniAppsProxyEnabled) {
            return true;
        }
        return keepWarm;
    }

    static boolean isTerminalPhase(@Nullable String phase) {
        return "error".equals(phase)
                || "stopped".equals(phase)
                || "disconnected".equals(phase);
    }

    static boolean shouldCleanRestartBeforeStart(
            @Nullable String phase,
            int socksPort,
            boolean ready
    ) {
        return !ready && ("error".equals(phase) || socksPort > 0);
    }

    static boolean shouldRetryAfterStartResult(int startResultCode, boolean ready) {
        return !ready && startResultCode == MasqueNativeEngine.START_ALREADY_RUNNING;
    }

    static boolean isIdleStopStillValid(
            long scheduledSeq,
            long currentSeq,
            boolean shouldStayAlive
    ) {
        return scheduledSeq == currentSeq && !shouldStayAlive;
    }

    static boolean shouldAutoRecoverAfterUnexpectedStop(
            boolean shouldStayAlive,
            boolean isSystemVpnActive,
            int pendingDestructiveTransitions,
            @Nullable String phase,
            int socksPort
    ) {
        if (!shouldStayAlive || isSystemVpnActive || pendingDestructiveTransitions > 0) {
            return false;
        }
        return isTerminalPhase(phase) || socksPort <= 0;
    }

    static boolean shouldReconnectOnTrigger(
            boolean isSystemVpnActive,
            boolean tunnelReady,
            long millisSinceLastReady,
            long coalesceWindowMs,
            boolean pendingNetworkHandover
    ) {
        if (isSystemVpnActive) {
            return false;
        }
        if (!tunnelReady || pendingNetworkHandover) {
            return true;
        }
        return millisSinceLastReady < 0L || millisSinceLastReady >= coalesceWindowMs;
    }

    static boolean shouldAutoReconnectOnNetworkChange(
            boolean bypassedBySystemVpn,
            boolean anyBypassEnabled,
            boolean autoReconnectEnabled,
            boolean networkOnline,
            boolean shouldStayAlive,
            boolean hasLiveSession,
            boolean interfaceHandover
    ) {
        if (bypassedBySystemVpn || !anyBypassEnabled || !autoReconnectEnabled || !networkOnline) {
            return false;
        }
        return interfaceHandover && (shouldStayAlive || hasLiveSession);
    }

    static int resolvePreferredSocksPortOnRestart(
            int configuredPort,
            int activeRuntimePort,
            boolean preserveRuntimePort
    ) {
        if (configuredPort > 0 && configuredPort <= 65535) {
            return configuredPort;
        }
        if (preserveRuntimePort && activeRuntimePort > 0 && activeRuntimePort <= 65535) {
            return activeRuntimePort;
        }
        return 0;
    }

    static boolean shouldAttemptPortFallbackOnStartFailure(
            int startResultCode,
            int requestedSocksPort,
            int configuredPort
    ) {
        return requestedSocksPort > 0
                && configuredPort <= 0
                && startResultCode != MasqueNativeEngine.START_OK
                && startResultCode != MasqueNativeEngine.START_ALREADY_RUNNING;
    }

    static long computeRecoveryBackoffMs(int consecutiveFailures) {
        int clamped = Math.max(0, Math.min(consecutiveFailures, 6));
        long delay = 1_500L << clamped;
        return Math.min(25_000L, delay);
    }
}
