package org.telegram.messenger.mirrly.masque;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MasqueLifecyclePolicyTest {

    @Test
    public void shouldStayAlive_keepsTunnelWarmDuringCallPreparationEvenWithoutKeepWarm() {
        assertTrue(MasqueLifecyclePolicy.shouldStayAlive(
                false, true, 0, true, false, true, false
        ));
        assertTrue(MasqueLifecyclePolicy.shouldStayAlive(
                false, true, 1, false, false, true, false
        ));
        assertFalse(MasqueLifecyclePolicy.shouldStayAlive(
                false, true, 0, false, false, true, false
        ));
    }

    @Test
    public void shouldStayAlive_respectsSystemVpnAndMiniAppsLease() {
        assertFalse(MasqueLifecyclePolicy.shouldStayAlive(
                true, true, 1, true, true, true, true
        ));
        assertTrue(MasqueLifecyclePolicy.shouldStayAlive(
                false, true, 0, false, true, true, false
        ));
        assertFalse(MasqueLifecyclePolicy.shouldStayAlive(
                false, true, 0, false, true, false, false
        ));
    }

    @Test
    public void terminalPhaseAndStaleHandleRecoveryPredicatesBehaveDeterministically() {
        assertTrue(MasqueLifecyclePolicy.isTerminalPhase("error"));
        assertTrue(MasqueLifecyclePolicy.isTerminalPhase("stopped"));
        assertTrue(MasqueLifecyclePolicy.isTerminalPhase("disconnected"));
        assertFalse(MasqueLifecyclePolicy.isTerminalPhase("connecting_wg"));
        assertFalse(MasqueLifecyclePolicy.isTerminalPhase("connected"));

        assertTrue(MasqueLifecyclePolicy.shouldCleanRestartBeforeStart("error", 0, false));
        assertTrue(MasqueLifecyclePolicy.shouldCleanRestartBeforeStart("disconnected", 10891, false));
        assertFalse(MasqueLifecyclePolicy.shouldCleanRestartBeforeStart("connected", 10891, true));
        assertFalse(MasqueLifecyclePolicy.shouldCleanRestartBeforeStart("disconnected", 0, false));

        assertTrue(MasqueLifecyclePolicy.shouldRetryAfterStartResult(MasqueNativeEngine.START_ALREADY_RUNNING, false));
        assertFalse(MasqueLifecyclePolicy.shouldRetryAfterStartResult(MasqueNativeEngine.START_ALREADY_RUNNING, true));
        assertFalse(MasqueLifecyclePolicy.shouldRetryAfterStartResult(MasqueNativeEngine.START_OK, false));
    }

    @Test
    public void isIdleStopStillValid_invalidatesStaleIdleStopAfterCallCancel() {
        assertTrue(MasqueLifecyclePolicy.isIdleStopStillValid(3L, 3L, false));
        assertFalse(MasqueLifecyclePolicy.isIdleStopStillValid(3L, 4L, false));
        assertFalse(MasqueLifecyclePolicy.isIdleStopStillValid(3L, 3L, true));
    }

    @Test
    public void autoRecoveryPolicy_schedulesBackedOffRestartsWhenStayAliveActive() {
        assertTrue(MasqueLifecyclePolicy.shouldAutoRecoverAfterUnexpectedStop(
                true, false, 0, "error", 0
        ));
        assertTrue(MasqueLifecyclePolicy.shouldAutoRecoverAfterUnexpectedStop(
                true, false, 0, "disconnected", 0
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAutoRecoverAfterUnexpectedStop(
                false, false, 0, "error", 0
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAutoRecoverAfterUnexpectedStop(
                true, true, 0, "error", 0
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAutoRecoverAfterUnexpectedStop(
                true, false, 1, "error", 0
        ));
        assertEquals(1_500L, MasqueLifecyclePolicy.computeRecoveryBackoffMs(0));
        assertEquals(3_000L, MasqueLifecyclePolicy.computeRecoveryBackoffMs(1));
        assertEquals(6_000L, MasqueLifecyclePolicy.computeRecoveryBackoffMs(2));
        assertEquals(12_000L, MasqueLifecyclePolicy.computeRecoveryBackoffMs(3));
        assertEquals(24_000L, MasqueLifecyclePolicy.computeRecoveryBackoffMs(4));
        assertEquals(25_000L, MasqueLifecyclePolicy.computeRecoveryBackoffMs(5));
        assertEquals(25_000L, MasqueLifecyclePolicy.computeRecoveryBackoffMs(10));
    }

    @Test
    public void shouldReconnectOnTrigger_enforcesCoalesceWindowHandoverAndVpn() {
        assertFalse(MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                true, false, -1L, 4_000L, true
        ));
        assertTrue(MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                false, false, 100L, 4_000L, false
        ));
        assertTrue(MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                false, true, 500L, 4_000L, true
        ));
        assertFalse(MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                false, true, 3_999L, 4_000L, false
        ));
        assertTrue(MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                false, true, 4_000L, 4_000L, false
        ));
        assertTrue(MasqueLifecyclePolicy.shouldReconnectOnTrigger(
                false, true, -1L, 4_000L, false
        ));
    }

    @Test
    public void shouldAutoReconnectOnNetworkChange_requiresOnlineHandoverAndActiveOrLiveSession() {
        assertFalse(MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                true, true, true, true, true, true, true
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                false, false, true, true, true, true, true
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                false, true, false, true, true, true, true
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                false, true, true, false, true, true, true
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                false, true, true, true, true, true, false
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                false, true, true, true, false, false, true
        ));
        assertTrue(MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                false, true, true, true, true, false, true
        ));
        assertTrue(MasqueLifecyclePolicy.shouldAutoReconnectOnNetworkChange(
                false, true, true, true, false, true, true
        ));
    }

    @Test
    public void restartPortResolutionAndFallback_preservesInCallPortButFallsBackOnAutoFailure() {
        assertEquals(20443, MasqueLifecyclePolicy.resolvePreferredSocksPortOnRestart(20443, 18080, true));
        assertEquals(18080, MasqueLifecyclePolicy.resolvePreferredSocksPortOnRestart(0, 18080, true));
        assertEquals(0, MasqueLifecyclePolicy.resolvePreferredSocksPortOnRestart(0, 18080, false));
        assertEquals(0, MasqueLifecyclePolicy.resolvePreferredSocksPortOnRestart(-1, 0, true));

        assertTrue(MasqueLifecyclePolicy.shouldAttemptPortFallbackOnStartFailure(
                MasqueNativeEngine.START_INVALID_CONFIG, 18080, 0
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAttemptPortFallbackOnStartFailure(
                MasqueNativeEngine.START_OK, 18080, 0
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAttemptPortFallbackOnStartFailure(
                MasqueNativeEngine.START_ALREADY_RUNNING, 18080, 0
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAttemptPortFallbackOnStartFailure(
                MasqueNativeEngine.START_INVALID_CONFIG, 18080, 18080
        ));
        assertFalse(MasqueLifecyclePolicy.shouldAttemptPortFallbackOnStartFailure(
                MasqueNativeEngine.START_INVALID_CONFIG, 0, 0
        ));
    }
}
