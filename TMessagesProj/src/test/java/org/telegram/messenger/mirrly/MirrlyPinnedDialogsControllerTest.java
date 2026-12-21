package org.telegram.messenger.mirrly;

import org.junit.Before;
import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MirrlyPinnedDialogsControllerTest {

    @Before
    public void setUp() {
        MirrlyPinnedDialogsController.resetForTests();
    }

    @Test
    public void classifyNewPinRoutesOverflowOnlyWhenEnabled() {
        assertFalse(MirrlyPinnedDialogsController.isUnlimitedPinnedEnabled());
        assertFalse(MirrlyPinnedDialogsController.classifyNewPin(0, 0, 1001L, 5, 5));
        assertFalse(MirrlyPinnedDialogsController.isLocalFolderPin(0, 0, 1001L));

        MirrlyPinnedDialogsController.setUnlimitedPinnedEnabled(true);
        assertFalse(MirrlyPinnedDialogsController.classifyNewPin(0, 0, 1001L, 4, 5));
        assertTrue(MirrlyPinnedDialogsController.classifyNewPin(0, 0, 1002L, 5, 5));
        assertTrue(MirrlyPinnedDialogsController.isLocalFolderPin(0, 0, 1002L));
        assertTrue(MirrlyPinnedDialogsController.shouldSkipFolderCloudSync(0, 0, 1002L));
        assertFalse(MirrlyPinnedDialogsController.shouldSkipFolderCloudSync(0, 1, 1002L));

        // Encrypted dialog IDs stay excluded from local overflow registry
        long encryptedId = 0x4000000000000123L;
        assertFalse(MirrlyPinnedDialogsController.classifyNewPin(0, 0, encryptedId, 10, 5));
        assertTrue(MirrlyPinnedDialogsController.shouldSkipFolderCloudSync(0, 0, encryptedId));
    }

    @Test
    public void filterCloudIdsForReorderCapsServerPayloadAndPromotesExcess() {
        MirrlyPinnedDialogsController.setUnlimitedPinnedEnabled(true);
        MirrlyPinnedDialogsController.setLocalFolderPin(0, 0, 10L, true);

        List<Long> ordered = Arrays.asList(10L, 1L, 2L, 3L, 4L, 5L, 6L, 7L);
        List<Long> cloud = MirrlyPinnedDialogsController.filterCloudIdsForReorder(0, 0, ordered, 5);

        assertEquals(Arrays.asList(1L, 2L, 3L, 4L, 5L), cloud);
        assertTrue(MirrlyPinnedDialogsController.isLocalFolderPin(0, 0, 10L));
        assertTrue(MirrlyPinnedDialogsController.isLocalFolderPin(0, 0, 6L));
        assertTrue(MirrlyPinnedDialogsController.isLocalFolderPin(0, 0, 7L));
        assertFalse(MirrlyPinnedDialogsController.isLocalFolderPin(0, 0, 1L));
    }

    @Test
    public void filterPinsAndAccountDrainStayIsolated() {
        MirrlyPinnedDialogsController.setUnlimitedPinnedEnabled(true);
        assertFalse(MirrlyPinnedDialogsController.classifyNewFilterPin(0, 12, 2001L, 4, 5));
        assertTrue(MirrlyPinnedDialogsController.classifyNewFilterPin(0, 12, 2002L, 5, 5));
        assertTrue(MirrlyPinnedDialogsController.classifyNewFilterPin(1, 12, 3001L, 5, 5));

        assertTrue(MirrlyPinnedDialogsController.shouldSkipFilterCloudSync(0, 12, 2002L));
        assertFalse(MirrlyPinnedDialogsController.shouldSkipFilterCloudSync(0, 99, 2002L));

        HashMap<Integer, List<Long>> drainedAcc0 = MirrlyPinnedDialogsController.drainAccountLocalFilterPins(0);
        assertEquals(1, drainedAcc0.size());
        assertEquals(Arrays.asList(2002L), drainedAcc0.get(12));
        assertFalse(MirrlyPinnedDialogsController.isLocalFilterPin(0, 12, 2002L));
        assertTrue(MirrlyPinnedDialogsController.isLocalFilterPin(1, 12, 3001L));
    }

    @Test
    public void errorDetectionRecognizesPinAndPeerLimits() {
        TLRPC.TL_error pinnedTooMuch = new TLRPC.TL_error();
        pinnedTooMuch.text = "PINNED_DIALOGS_TOO_MUCH";
        assertTrue(MirrlyPinnedDialogsController.isPinnedTooMuchError(pinnedTooMuch));

        TLRPC.TL_error peersTooMuch = new TLRPC.TL_error();
        peersTooMuch.text = "PEERS_TOO_MUCH";
        assertTrue(MirrlyPinnedDialogsController.isPinnedTooMuchError(peersTooMuch));

        TLRPC.TL_error other = new TLRPC.TL_error();
        other.text = "CHAT_ADMIN_REQUIRED";
        assertFalse(MirrlyPinnedDialogsController.isPinnedTooMuchError(other));
        assertFalse(MirrlyPinnedDialogsController.isPinnedTooMuchError(null));
    }
}
