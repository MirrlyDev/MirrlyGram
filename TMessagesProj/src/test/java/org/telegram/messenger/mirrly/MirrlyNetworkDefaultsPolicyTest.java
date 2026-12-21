package org.telegram.messenger.mirrly;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MirrlyNetworkDefaultsPolicyTest {

    @Test
    public void freshInstallReceivesOptimalDefaultsWithoutNotice() {
        MirrlyNetworkDefaultsPolicy.StartupEvaluation eval = MirrlyNetworkDefaultsPolicy.evaluateStartup(
                false,
                MirrlyNetworkDefaultsPolicy.STATE_UNSET,
                false,
                false,
                MirrlyNetworkDefaultsPolicy.Snapshot.legacyPreV3Defaults()
        );

        assertEquals(MirrlyNetworkDefaultsPolicy.STATE_ACCEPTED, eval.nextNoticeState);
        assertTrue(eval.applyOptimalDefaults);
        assertNull(eval.saveBackupSnapshot);
        assertFalse(MirrlyNetworkDefaultsPolicy.Snapshot.optimalDefaults().forceCellularProfile);
    }

    @Test
    public void existingInstallResetsTargetDefaultsAndSavesSnapshot() {
        MirrlyNetworkDefaultsPolicy.Snapshot previous = new MirrlyNetworkDefaultsPolicy.Snapshot(
                false, false, true, false, false, false
        );

        MirrlyNetworkDefaultsPolicy.StartupEvaluation eval = MirrlyNetworkDefaultsPolicy.evaluateStartup(
                true,
                MirrlyNetworkDefaultsPolicy.STATE_UNSET,
                false,
                false,
                previous
        );

        assertEquals(MirrlyNetworkDefaultsPolicy.STATE_PENDING, eval.nextNoticeState);
        assertTrue(eval.applyOptimalDefaults);
        assertNotNull(eval.saveBackupSnapshot);
        assertEquals(previous.serialize(), eval.saveBackupSnapshot.serialize());
    }

    @Test
    public void existingInstallAfterV3WithoutBackupStillShowsNotice() {
        MirrlyNetworkDefaultsPolicy.StartupEvaluation eval = MirrlyNetworkDefaultsPolicy.evaluateStartup(
                true,
                MirrlyNetworkDefaultsPolicy.STATE_UNSET,
                true,
                false,
                MirrlyNetworkDefaultsPolicy.Snapshot.optimalDefaults()
        );

        assertEquals(MirrlyNetworkDefaultsPolicy.STATE_PENDING, eval.nextNoticeState);
        assertFalse(eval.applyOptimalDefaults);
        assertNotNull(eval.saveBackupSnapshot);
        assertEquals(
                MirrlyNetworkDefaultsPolicy.Snapshot.legacyPreV3Defaults().serialize(),
                eval.saveBackupSnapshot.serialize()
        );
    }

    @Test
    public void declinedStateIsIdempotentAcrossRestarts() {
        MirrlyNetworkDefaultsPolicy.StartupEvaluation eval = MirrlyNetworkDefaultsPolicy.evaluateStartup(
                true,
                MirrlyNetworkDefaultsPolicy.STATE_DECLINED,
                true,
                false,
                MirrlyNetworkDefaultsPolicy.Snapshot.optimalDefaults()
        );

        assertEquals(MirrlyNetworkDefaultsPolicy.STATE_DECLINED, eval.nextNoticeState);
        assertFalse(eval.applyOptimalDefaults);
        assertNull(eval.saveBackupSnapshot);
    }

    @Test
    public void snapshotRoundTripPreservesEveryField() {
        MirrlyNetworkDefaultsPolicy.Snapshot original = new MirrlyNetworkDefaultsPolicy.Snapshot(
                true, false, true, false, true, false
        );
        MirrlyNetworkDefaultsPolicy.Snapshot restored =
                MirrlyNetworkDefaultsPolicy.Snapshot.deserialize(original.serialize());

        assertEquals(original.serialize(), restored.serialize());
    }
}
