package org.telegram.messenger.mirrly;

import org.junit.Before;
import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_update;

import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class MirrlyGhostReadStateTest {

    private static final long SELF_USER_ID = 777000L;
    private static final long PEER_ALEX = 1001L;
    private static final long PEER_BOB = 1002L;
    private static final long CHAT_ID = -1001234567L;
    private static final long TOPIC_ID = 42L;

    @Before
    public void setUp() {
        MirrlyGhostReadStateStore.resetForTests();
    }

    private static TLRPC.TL_peerUser peerUser(long uid) {
        TLRPC.TL_peerUser peer = new TLRPC.TL_peerUser();
        peer.user_id = uid;
        return peer;
    }

    private static TLRPC.TL_reactionEmoji emojiReaction(String emoji) {
        TLRPC.TL_reactionEmoji r = new TLRPC.TL_reactionEmoji();
        r.emoticon = emoji;
        return r;
    }

    private static TLRPC.TL_messagePeerReaction peerReaction(long uid, String emoji, int date, boolean unread) {
        TLRPC.TL_messagePeerReaction pr = new TLRPC.TL_messagePeerReaction();
        pr.peer_id = peerUser(uid);
        pr.reaction = emojiReaction(emoji);
        pr.date = date;
        pr.unread = unread;
        return pr;
    }

    private static TLRPC.TL_dialog serverDialog(long id, int topMsg, int readInboxMax, int unreadCount) {
        TLRPC.TL_dialog d = new TLRPC.TL_dialog();
        d.id = id;
        d.top_message = topMsg;
        d.read_inbox_max_id = readInboxMax;
        d.unread_count = unreadCount;
        return d;
    }

    private static TLRPC.TL_forumTopic serverTopic(long id, int topMsg, int readInboxMax, int unreadCount) {
        TLRPC.TL_forumTopic t = new TLRPC.TL_forumTopic();
        t.id = (int) id;
        t.top_message = topMsg;
        t.read_inbox_max_id = readInboxMax;
        t.unread_count = unreadCount;
        return t;
    }

    @Test
    public void dialogInboxWatermarkIsMonotonicAndRejectsInvalidBounds() {
        MirrlyGhostReadStateStore.recordDialogReadInboxMax(0, PEER_ALEX, 0, true);
        MirrlyGhostReadStateStore.recordDialogReadInboxMax(0, PEER_ALEX, Integer.MAX_VALUE, true);
        assertEquals(0, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(0, PEER_ALEX, true));

        MirrlyGhostReadStateStore.recordDialogReadInboxMax(0, PEER_ALEX, 500, true);
        MirrlyGhostReadStateStore.recordDialogReadInboxMax(0, PEER_ALEX, 320, true);
        assertEquals(500, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(0, PEER_ALEX, true));
        assertEquals(500, MirrlyGhostReadStateStore.resolveEffectiveReadInboxMax(0, PEER_ALEX, 200, true));

        // Disabled Ghost mode stops clamping and recording
        assertEquals(0, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(0, PEER_ALEX, false));
        assertEquals(200, MirrlyGhostReadStateStore.resolveEffectiveReadInboxMax(0, PEER_ALEX, 200, false));
    }

    @Test
    public void serverDialogSyncDoesNotRollbackInboxOrReloadOldUnreadMessages() {
        MirrlyGhostReadStateStore.recordDialogReadInboxMax(0, PEER_ALEX, 500, true);

        // Stale server sync reports only up to 100 read while top_message is 500
        TLRPC.TL_dialog allRead = serverDialog(PEER_ALEX, 500, 100, 42);
        MirrlyGhostReadStateStore.applyServerDialogState(0, allRead, true, -1, -1);
        assertEquals(500, allRead.read_inbox_max_id);
        assertEquals(0, allRead.unread_count);

        // Second pass on the SAME dialog object (e.g. MessagesController -> putDialogsInternal) stays idempotent
        MirrlyGhostReadStateStore.applyServerDialogState(0, allRead, true, 0, -1);
        assertEquals(500, allRead.read_inbox_max_id);
        assertEquals(0, allRead.unread_count);
        assertEquals(500, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(0, PEER_ALEX, true));

        // Genuinely new unread messages after watermark (501..503) are bounded cleanly
        TLRPC.TL_dialog newMessagesUpperBound = serverDialog(PEER_ALEX, 503, 100, 20);
        MirrlyGhostReadStateStore.applyServerDialogState(0, newMessagesUpperBound, true, -1, -1);
        assertEquals(500, newMessagesUpperBound.read_inbox_max_id);
        assertEquals(3, newMessagesUpperBound.unread_count);

        // Second pass from SQLite refines count to exact SQLite unread messages (e.g. 2)
        MirrlyGhostReadStateStore.applyServerDialogState(0, newMessagesUpperBound, true, 2, -1);
        assertEquals(2, newMessagesUpperBound.unread_count);

        // Manual unread_mark is respected even when top_message <= localInbox
        TLRPC.TL_dialog markedUnread = serverDialog(PEER_ALEX, 500, 100, 0);
        markedUnread.unread_mark = true;
        MirrlyGhostReadStateStore.applyServerDialogState(0, markedUnread, true, -1, -1);
        assertEquals(500, markedUnread.read_inbox_max_id);
        assertTrue(markedUnread.unread_mark);

        // Fresh server sync beyond stored watermark cleans up watermark
        TLRPC.TL_dialog caughtUp = serverDialog(PEER_ALEX, 505, 505, 0);
        MirrlyGhostReadStateStore.applyServerDialogState(0, caughtUp, true, -1, -1);
        assertEquals(0, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(0, PEER_ALEX, true));
    }

    @Test
    public void forumTopicWatermarkAndReactionShieldSurviveDoubleApplyAndServerCatchup() {
        MirrlyGhostReadStateStore.recordTopicReadInboxMax(0, CHAT_ID, TOPIC_ID, 250, true);
        MirrlyGhostReadStateStore.recordAllReactionsCleared(0, CHAT_ID, TOPIC_ID, 1700000100, true);

        TLRPC.TL_forumTopic staleTopic = serverTopic(TOPIC_ID, 250, 90, 12);
        staleTopic.unread_reactions_count = 4;

        // Pass 1 (TopicsController) + Pass 2 (saveTopicsInternal): must suppress 4 old server reactions on first call,
        // and when 1 new reaction arrives (5 total) Pass 2 must NOT zero it out!
        MirrlyGhostReadStateStore.applyServerTopicState(0, CHAT_ID, staleTopic, true, -1, -1);
        assertEquals(250, staleTopic.read_inbox_max_id);
        assertEquals(0, staleTopic.unread_count);
        assertEquals(0, staleTopic.unread_reactions_count);

        TLRPC.TL_forumTopic topicWithOneNewReaction = serverTopic(TOPIC_ID, 250, 90, 12);
        topicWithOneNewReaction.unread_reactions_count = 5;
        MirrlyGhostReadStateStore.applyServerTopicState(0, CHAT_ID, topicWithOneNewReaction, true, -1, -1);
        assertEquals(1, topicWithOneNewReaction.unread_reactions_count);

        // Repeated call on the same topic object preserves delta = 1 instead of wiping it to 0
        MirrlyGhostReadStateStore.applyServerTopicState(0, CHAT_ID, topicWithOneNewReaction, true, 0, -1);
        assertEquals(1, topicWithOneNewReaction.unread_reactions_count);

        // When explicit server read sync runs, shield and watermark reset cleanly
        MirrlyGhostReadStateStore.onServerHistoryReadSynced(0, CHAT_ID, 250, TOPIC_ID);
        MirrlyGhostReadStateStore.onServerReactionsSynced(0, CHAT_ID, TOPIC_ID);
        assertEquals(0, MirrlyGhostReadStateStore.getLocalTopicReadInboxMax(0, CHAT_ID, TOPIC_ID, true));
    }

    @Test
    public void reactionShieldSuppressesOldPeerDialogsCountWhileSurfacingNewOnes() {
        MirrlyGhostReadStateStore.recordAllReactionsCleared(0, PEER_ALEX, 0L, 1700000000, true);

        TLRPC.TL_dialog firstSync = serverDialog(PEER_ALEX, 100, 100, 0);
        firstSync.unread_reactions_count = 7;
        MirrlyGhostReadStateStore.applyServerDialogState(0, firstSync, true, -1, -1);
        assertEquals(0, firstSync.unread_reactions_count);

        // checkUnreadReactionsInternal2 getPeerDialogs still reports 7 stale server reactions -> clamped to 0
        int reloadCount = MirrlyGhostReadStateStore.resolveEffectiveServerReactionsReloadCount(
                0, PEER_ALEX, 0L, 7, 0, true);
        assertEquals(0, reloadCount);

        // New reaction from peer pushes server count from 7 to 8 -> delta 1 is preserved across repeated passes
        TLRPC.TL_dialog secondSync = serverDialog(PEER_ALEX, 100, 100, 0);
        secondSync.unread_reactions_count = 8;
        MirrlyGhostReadStateStore.applyServerDialogState(0, secondSync, true, -1, -1);
        assertEquals(1, secondSync.unread_reactions_count);
        MirrlyGhostReadStateStore.applyServerDialogState(0, secondSync, true, -1, -1);
        assertEquals(1, secondSync.unread_reactions_count);

        int reloadWithNew = MirrlyGhostReadStateStore.resolveEffectiveServerReactionsReloadCount(
                0, PEER_ALEX, 0L, 8, 1, true);
        assertEquals(1, reloadWithNew);
    }

    @Test
    public void ownSendReactionEchoSilencesOldUnreadReactionsButAllowsBrandNewReaction() {
        int seenTime = 1700001000;
        int tapTime = 1700002000;

        TLRPC.TL_messageReactions beforeTap = new TLRPC.TL_messageReactions();
        beforeTap.recent_reactions = new ArrayList<>();
        beforeTap.recent_reactions.add(peerReaction(PEER_ALEX, "\u2764", seenTime, false));
        MirrlyGhostReadStateStore.recordSeenMessageReactions(0, PEER_ALEX, 88, beforeTap, true, SELF_USER_ID);

        // Server echo on sendReaction includes old unread reactions (Alex at seenTime + Bob legacy date=0) + self reaction
        TL_update.TL_updateMessageReactions echo = new TL_update.TL_updateMessageReactions();
        echo.peer = peerUser(PEER_ALEX);
        echo.msg_id = 88;
        echo.updateUnreadState = true;
        echo.reactions = new TLRPC.TL_messageReactions();
        echo.reactions.recent_reactions = new ArrayList<>();
        echo.reactions.recent_reactions.add(peerReaction(PEER_ALEX, "\u2764", seenTime, true));
        echo.reactions.recent_reactions.add(peerReaction(PEER_BOB, "\uD83D\uDC4D", 0, true));
        echo.reactions.recent_reactions.add(peerReaction(SELF_USER_ID, "\uD83D\uDD25", tapTime, true));

        TLRPC.TL_updates updates = new TLRPC.TL_updates();
        updates.updates = new ArrayList<>();
        updates.updates.add(echo);

        MirrlyGhostReadStateStore.sanitizeSendReactionUpdates(0, PEER_ALEX, 88, tapTime, updates, true, SELF_USER_ID);
        assertFalse(echo.reactions.recent_reactions.get(0).unread);
        assertFalse(echo.reactions.recent_reactions.get(1).unread);
        assertFalse(echo.reactions.recent_reactions.get(2).unread);
        assertFalse(echo.updateUnreadState);

        // Later a peer adds a brand new reaction strictly after tapTime -> kept unread!
        TL_update.TL_updateMessageReactions freshUpdate = new TL_update.TL_updateMessageReactions();
        freshUpdate.peer = peerUser(PEER_ALEX);
        freshUpdate.msg_id = 88;
        freshUpdate.updateUnreadState = true;
        freshUpdate.reactions = new TLRPC.TL_messageReactions();
        freshUpdate.reactions.recent_reactions = new ArrayList<>();
        freshUpdate.reactions.recent_reactions.add(peerReaction(PEER_ALEX, "\u2764", seenTime, true));
        freshUpdate.reactions.recent_reactions.add(peerReaction(PEER_BOB, "\uD83C\uDF89", tapTime + 15, true));

        boolean hasUnread = MirrlyGhostReadStateStore.sanitizeMessageReactions(
                0, PEER_ALEX, 0L, 88, freshUpdate.reactions, true, SELF_USER_ID, 0);
        assertTrue(hasUnread);
        assertFalse(freshUpdate.reactions.recent_reactions.get(0).unread);
        assertTrue(freshUpdate.reactions.recent_reactions.get(1).unread);
    }

    @Test
    public void reactionKeyEncodingAvoidsDelimitersAndDistinguishesVariants() {
        String heart = MirrlyGhostReadStateStore.encodeReactionKey(emojiReaction("\u2764"));
        String thumbs = MirrlyGhostReadStateStore.encodeReactionKey(emojiReaction("\uD83D\uDC4D"));
        TLRPC.TL_reactionCustomEmoji custom = new TLRPC.TL_reactionCustomEmoji();
        custom.document_id = 999999L;
        String customKey = MirrlyGhostReadStateStore.encodeReactionKey(custom);
        String paidKey = MirrlyGhostReadStateStore.encodeReactionKey(new TLRPC.TL_reactionPaid());

        assertFalse(heart.contains(";"));
        assertFalse(heart.contains("="));
        assertFalse(heart.contains("|"));
        assertNotEquals(heart, thumbs);
        assertEquals("c:999999", customKey);
        assertEquals("p", paidKey);
    }

    @Test
    public void clearDialogAndClearAccountStayIsolated() {
        MirrlyGhostReadStateStore.recordDialogReadInboxMax(0, PEER_ALEX, 100, true);
        MirrlyGhostReadStateStore.recordTopicReadInboxMax(0, PEER_ALEX, 5L, 50, true);
        MirrlyGhostReadStateStore.recordDialogReadInboxMax(0, PEER_BOB, 200, true);
        MirrlyGhostReadStateStore.recordDialogReadInboxMax(1, PEER_ALEX, 300, true);

        MirrlyGhostReadStateStore.clearDialog(0, PEER_ALEX);
        assertEquals(0, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(0, PEER_ALEX, true));
        assertEquals(0, MirrlyGhostReadStateStore.getLocalTopicReadInboxMax(0, PEER_ALEX, 5L, true));
        assertEquals(200, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(0, PEER_BOB, true));
        assertEquals(300, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(1, PEER_ALEX, true));

        MirrlyGhostReadStateStore.clearAccount(0);
        assertEquals(0, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(0, PEER_BOB, true));
        assertEquals(300, MirrlyGhostReadStateStore.getLocalDialogReadInboxMax(1, PEER_ALEX, true));
    }
}
