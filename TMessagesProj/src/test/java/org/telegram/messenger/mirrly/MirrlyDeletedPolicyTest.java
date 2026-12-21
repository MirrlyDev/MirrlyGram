package org.telegram.messenger.mirrly;

import org.junit.Assert;
import org.junit.Test;

public class MirrlyDeletedPolicyTest {

    @Test
    public void unsentOrPendingSendExcludesSendingAndErrorsButAllowsSecretSentMessages() {
        // SENDING (send_state = 1) or SEND_ERROR (send_state = 2) must never be preserved
        Assert.assertTrue(MirrlyDeletedPolicy.isUnsentOrPendingSend(123, 1, false));
        Assert.assertTrue(MirrlyDeletedPolicy.isUnsentOrPendingSend(123, 2, false));
        Assert.assertTrue(MirrlyDeletedPolicy.isUnsentOrPendingSend(123, 1, true));
        Assert.assertTrue(MirrlyDeletedPolicy.isUnsentOrPendingSend(123, 2, true));

        // Local unacked negative message ID in normal chats is unsent
        Assert.assertTrue(MirrlyDeletedPolicy.isUnsentOrPendingSend(-5, 0, false));
        Assert.assertTrue(MirrlyDeletedPolicy.isUnsentOrPendingSend(0, 0, false));

        // Secret chats legitimately assign negative IDs to already sent messages
        Assert.assertFalse(MirrlyDeletedPolicy.isUnsentOrPendingSend(-5, 0, true));
        Assert.assertFalse(MirrlyDeletedPolicy.isUnsentOrPendingSend(42, 0, false));
    }

    @Test
    public void undownloadedMediaResolutionMatrixHandlesEmptyVsCaptionedMessages() {
        // External download media kinds
        Assert.assertTrue(MirrlyDeletedPolicy.requiresExternalDownload("photo"));
        Assert.assertTrue(MirrlyDeletedPolicy.requiresExternalDownload("video"));
        Assert.assertTrue(MirrlyDeletedPolicy.requiresExternalDownload("round"));
        Assert.assertTrue(MirrlyDeletedPolicy.requiresExternalDownload("voice"));
        Assert.assertTrue(MirrlyDeletedPolicy.requiresExternalDownload("audio"));
        Assert.assertTrue(MirrlyDeletedPolicy.requiresExternalDownload("document"));
        Assert.assertTrue(MirrlyDeletedPolicy.requiresExternalDownload("sticker"));
        Assert.assertTrue(MirrlyDeletedPolicy.requiresExternalDownload("gif"));
        Assert.assertFalse(MirrlyDeletedPolicy.requiresExternalDownload(""));
        Assert.assertFalse(MirrlyDeletedPolicy.requiresExternalDownload("geo"));
        Assert.assertFalse(MirrlyDeletedPolicy.requiresExternalDownload("contact"));
        Assert.assertFalse(MirrlyDeletedPolicy.requiresExternalDownload("poll"));

        // Downloaded media always stays KEEP_MEDIA
        Assert.assertEquals(
                MirrlyDeletedPolicy.UndownloadedAction.KEEP_MEDIA,
                MirrlyDeletedPolicy.resolveUndownloadedAction("photo", true, null)
        );
        Assert.assertEquals(
                MirrlyDeletedPolicy.UndownloadedAction.KEEP_MEDIA,
                MirrlyDeletedPolicy.resolveUndownloadedAction("video", true, "caption")
        );

        // Undownloaded without meaningful text is discarded
        Assert.assertEquals(
                MirrlyDeletedPolicy.UndownloadedAction.SKIP_MESSAGE,
                MirrlyDeletedPolicy.resolveUndownloadedAction("photo", false, null)
        );
        Assert.assertEquals(
                MirrlyDeletedPolicy.UndownloadedAction.SKIP_MESSAGE,
                MirrlyDeletedPolicy.resolveUndownloadedAction("voice", false, "   \n  ")
        );

        // Undownloaded with caption converts to text-only missing media notice
        Assert.assertEquals(
                MirrlyDeletedPolicy.UndownloadedAction.KEEP_TEXT_ONLY_MISSING_MEDIA,
                MirrlyDeletedPolicy.resolveUndownloadedAction("round", false, "hello")
        );
        Assert.assertEquals(
                MirrlyDeletedPolicy.UndownloadedAction.KEEP_MEDIA,
                MirrlyDeletedPolicy.resolveUndownloadedAction("geo", false, null)
        );
    }

    @Test
    public void missingMediaKindRoundTripIsIdempotentAndSafe() {
        String missing = MirrlyDeletedPolicy.toMissingMediaKind("photo");
        Assert.assertEquals("missing:photo", missing);
        Assert.assertTrue(MirrlyDeletedPolicy.isMissingMediaKind(missing));
        Assert.assertEquals(missing, MirrlyDeletedPolicy.toMissingMediaKind(missing));
        Assert.assertEquals("photo", MirrlyDeletedPolicy.extractOrigKindFromMissing(missing));
        Assert.assertEquals("", MirrlyDeletedPolicy.extractOrigKindFromMissing("photo"));
        Assert.assertFalse(MirrlyDeletedPolicy.isMissingMediaKind("photo"));
        Assert.assertEquals("missing:", MirrlyDeletedPolicy.toMissingMediaKind(""));
        Assert.assertEquals("missing:", MirrlyDeletedPolicy.toMissingMediaKind(null));
    }

    @Test
    public void replyStripPreservesResolvedRepliesAndQuotesOnly() {
        Assert.assertFalse(MirrlyDeletedPolicy.shouldStripUnresolvedReply(true, false, false));
        Assert.assertFalse(MirrlyDeletedPolicy.shouldStripUnresolvedReply(false, true, false));
        Assert.assertFalse(MirrlyDeletedPolicy.shouldStripUnresolvedReply(false, false, true));
        Assert.assertTrue(MirrlyDeletedPolicy.shouldStripUnresolvedReply(false, false, false));
    }

    @Test
    public void paginationClampingAndOffsetCalculationEnforceBounds() {
        Assert.assertEquals(MirrlyDeletedPolicy.DEFAULT_PAGE_SIZE, MirrlyDeletedPolicy.clampPageSize(0));
        Assert.assertEquals(MirrlyDeletedPolicy.DEFAULT_PAGE_SIZE, MirrlyDeletedPolicy.clampPageSize(-10));
        Assert.assertEquals(60, MirrlyDeletedPolicy.clampPageSize(60));
        Assert.assertEquals(120, MirrlyDeletedPolicy.clampPageSize(120));
        Assert.assertEquals(1000, MirrlyDeletedPolicy.clampPageSize(99999));

        Assert.assertEquals(60, MirrlyDeletedPolicy.computeNextOffset(0, 60));
        Assert.assertEquals(75, MirrlyDeletedPolicy.computeNextOffset(60, 15));
        Assert.assertEquals(0, MirrlyDeletedPolicy.computeNextOffset(-5, -3));
        Assert.assertEquals(180, MirrlyDeletedPolicy.computeRefreshLimit(180));
        Assert.assertEquals(60, MirrlyDeletedPolicy.computeRefreshLimit(10));
    }
}
