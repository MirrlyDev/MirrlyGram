package org.telegram.messenger.mirrly;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MirrlyForwardOptionsPolicyTest {

    @Test
    public void normalize_enforcesHideAuthorWhenCaptionHidden() {
        MirrlyForwardOptionsPolicy.ForwardFlags flags = MirrlyForwardOptionsPolicy.normalize(false, true);
        assertTrue(flags.hideAuthor);
        assertTrue(flags.hideCaption);

        MirrlyForwardOptionsPolicy.ForwardFlags plain = MirrlyForwardOptionsPolicy.normalize(false, false);
        assertFalse(plain.hideAuthor);
        assertFalse(plain.hideCaption);

        MirrlyForwardOptionsPolicy.ForwardFlags authorOnly = MirrlyForwardOptionsPolicy.normalize(true, false);
        assertTrue(authorOnly.hideAuthor);
        assertFalse(authorOnly.hideCaption);
    }

    @Test
    public void toggles_maintainHideAuthorAndHideCaptionInvariant() {
        MirrlyForwardOptionsPolicy.ForwardFlags hidden = MirrlyForwardOptionsPolicy.toggleHideAuthor(false, false);
        assertTrue(hidden.hideAuthor);
        assertFalse(hidden.hideCaption);

        MirrlyForwardOptionsPolicy.ForwardFlags captionHidden = MirrlyForwardOptionsPolicy.toggleHideCaption(false, false);
        assertTrue(captionHidden.hideAuthor);
        assertTrue(captionHidden.hideCaption);

        MirrlyForwardOptionsPolicy.ForwardFlags shownAgain = MirrlyForwardOptionsPolicy.toggleHideAuthor(true, true);
        assertFalse(shownAgain.hideAuthor);
        assertFalse(shownAgain.hideCaption);

        MirrlyForwardOptionsPolicy.ForwardFlags captionShown = MirrlyForwardOptionsPolicy.toggleHideCaption(true, true);
        assertTrue(captionShown.hideAuthor);
        assertFalse(captionShown.hideCaption);
    }

    @Test
    public void shouldStayInDialogList_respectsMultiSelectAndForwardFlags() {
        assertTrue(MirrlyForwardOptionsPolicy.shouldStayInDialogList(2, false, false, false, false, 0, true));
        assertTrue(MirrlyForwardOptionsPolicy.shouldStayInDialogList(1, true, false, false, false, 0, true));
        assertTrue(MirrlyForwardOptionsPolicy.shouldStayInDialogList(1, false, true, false, false, 0, true));
        assertTrue(MirrlyForwardOptionsPolicy.shouldStayInDialogList(1, false, false, false, true, 0, true));
        assertTrue(MirrlyForwardOptionsPolicy.shouldStayInDialogList(1, false, false, false, false, 12345, true));
        assertTrue(MirrlyForwardOptionsPolicy.shouldStayInDialogList(1, false, false, false, false, 0, false));
        assertFalse(MirrlyForwardOptionsPolicy.shouldStayInDialogList(2, true, true, true, true, 12345, false));
        assertFalse(MirrlyForwardOptionsPolicy.shouldStayInDialogList(1, false, false, false, false, 0, true));
    }

    @Test
    public void isContainerSelectionBlocked_blocksForumsAndCommunitiesUnlessAllowed() {
        assertFalse(MirrlyForwardOptionsPolicy.isContainerSelectionBlocked(false, true, true, false));
        assertTrue(MirrlyForwardOptionsPolicy.isContainerSelectionBlocked(true, true, false, false));
        assertTrue(MirrlyForwardOptionsPolicy.isContainerSelectionBlocked(true, true, false, true));
        assertTrue(MirrlyForwardOptionsPolicy.isContainerSelectionBlocked(true, false, true, false));
        assertFalse(MirrlyForwardOptionsPolicy.isContainerSelectionBlocked(true, false, true, true));
        assertFalse(MirrlyForwardOptionsPolicy.isContainerSelectionBlocked(true, false, false, false));
        assertTrue(MirrlyForwardOptionsPolicy.isCommunityForwardTargetBlocked(true));
        assertFalse(MirrlyForwardOptionsPolicy.isCommunityForwardTargetBlocked(false));
    }
}
