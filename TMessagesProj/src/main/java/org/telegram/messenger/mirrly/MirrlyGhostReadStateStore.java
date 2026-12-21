package org.telegram.messenger.mirrly;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_update;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Persistent monotonic read watermarks and reaction read-shields for MirrlyGram Ghost Mode.
 * Prevents Telegram server syncs (getDialogs, getPeerDialogs, getForumTopics, LOAD_FROM_UNREAD)
 * and reaction mutation echoes (sendReaction -> TL_updateMessageReactions) from rolling back
 * locally-read cursors and re-triggering already viewed reactions.
 */
public final class MirrlyGhostReadStateStore {

    private static final String PREFS_PREFIX = "mirrly_ghost_read_state_";
    private static final String KEY_DIALOG_INBOX = "dialog_inbox_max";
    private static final String KEY_TOPIC_INBOX = "topic_inbox_max";
    private static final String KEY_REACTION_SHIELDS = "reaction_shields";
    private static final String KEY_SEEN_REACTIONS = "seen_reactions";

    private static final int MAX_INBOX_ENTRIES = 4096;
    private static final int MAX_SHIELD_ENTRIES = 2048;
    private static final int MAX_SEEN_MESSAGE_RECORDS = 1024;
    private static final int MAX_SEEN_KEYS_PER_MSG = 32;
    private static final int SEND_REACTION_CLOCK_SKEW_SEC = 2;

    private static final int DIRTY_DIALOG_INBOX = 1;
    private static final int DIRTY_TOPIC_INBOX = 2;
    private static final int DIRTY_SHIELDS = 4;
    private static final int DIRTY_SEEN_MSG = 8;

    private static final AccountState[] STATES = new AccountState[UserConfig.MAX_ACCOUNT_COUNT];

    static {
        for (int i = 0; i < STATES.length; i++) {
            STATES[i] = new AccountState();
        }
    }

    private MirrlyGhostReadStateStore() {
    }

    private static final class ScopeReactionShield {
        boolean active;
        int clearedAtServerTime;
        int lastObservedServerCount;
        int dismissedServerCount;
        boolean hasBaseline;
    }

    private static final class SeenMessageReactions {
        int seenMaxDate;
        boolean seenLegacyNoDate;
        final LinkedHashSet<String> seenKeys = new LinkedHashSet<>();

        void trimKeysIfNeeded() {
            while (seenKeys.size() > MAX_SEEN_KEYS_PER_MSG) {
                Iterator<String> it = seenKeys.iterator();
                if (!it.hasNext()) {
                    break;
                }
                it.next();
                it.remove();
            }
        }
    }

    private static final class AccountState {
        final Object lock = new Object();
        boolean loaded;
        final LinkedHashMap<Long, Integer> dialogInboxMax = new LinkedHashMap<Long, Integer>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Integer> eldest) {
                return size() > MAX_INBOX_ENTRIES;
            }
        };
        final LinkedHashMap<String, Integer> topicInboxMax = new LinkedHashMap<String, Integer>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                return size() > MAX_INBOX_ENTRIES;
            }
        };
        final LinkedHashMap<String, ScopeReactionShield> reactionShields = new LinkedHashMap<String, ScopeReactionShield>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, ScopeReactionShield> eldest) {
                return size() > MAX_SHIELD_ENTRIES;
            }
        };
        final LinkedHashMap<String, SeenMessageReactions> seenMessages = new LinkedHashMap<String, SeenMessageReactions>(128, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, SeenMessageReactions> eldest) {
                return size() > MAX_SEEN_MESSAGE_RECORDS;
            }
        };
    }

    @Nullable
    private static AccountState getAccountState(int account) {
        if (account < 0 || account >= STATES.length) {
            return null;
        }
        return STATES[account];
    }

    @Nullable
    private static SharedPreferences getPrefs(int account) {
        Context context = ApplicationLoader.applicationContext;
        if (context == null || account < 0 || account >= STATES.length) {
            return null;
        }
        return context.getSharedPreferences(PREFS_PREFIX + account, Activity.MODE_PRIVATE);
    }

    private static void ensureLoadedLocked(int account, AccountState state) {
        if (state.loaded) {
            return;
        }
        state.loaded = true;
        SharedPreferences prefs = getPrefs(account);
        if (prefs == null) {
            return;
        }
        parseDialogInboxMap(prefs.getString(KEY_DIALOG_INBOX, null), state.dialogInboxMax);
        parseTopicInboxMap(prefs.getString(KEY_TOPIC_INBOX, null), state.topicInboxMax);
        parseReactionShields(prefs.getString(KEY_REACTION_SHIELDS, null), state.reactionShields);
        parseSeenReactionsSet(prefs.getStringSet(KEY_SEEN_REACTIONS, null), state.seenMessages);
    }

    private static void persistDirtyLocked(int account, AccountState state, int dirtyMask) {
        if (dirtyMask == 0) {
            return;
        }
        SharedPreferences prefs = getPrefs(account);
        if (prefs == null) {
            return;
        }
        SharedPreferences.Editor editor = prefs.edit();
        if ((dirtyMask & DIRTY_DIALOG_INBOX) != 0) {
            editor.putString(KEY_DIALOG_INBOX, serializeDialogInboxMap(state.dialogInboxMax));
        }
        if ((dirtyMask & DIRTY_TOPIC_INBOX) != 0) {
            editor.putString(KEY_TOPIC_INBOX, serializeIntMap(state.topicInboxMax));
        }
        if ((dirtyMask & DIRTY_SHIELDS) != 0) {
            editor.putString(KEY_REACTION_SHIELDS, serializeReactionShields(state.reactionShields));
        }
        if ((dirtyMask & DIRTY_SEEN_MSG) != 0) {
            editor.putStringSet(KEY_SEEN_REACTIONS, serializeSeenReactionsSet(state.seenMessages));
        }
        editor.apply();
    }

    private static boolean shouldBlockRead(int account, long dialogId) {
        return dialogId != 0 && MirrlyGhostController.shouldBlockReadHistory(account, dialogId);
    }

    private static long getSelfUserIdSafe(int account) {
        try {
            if (ApplicationLoader.applicationContext != null) {
                return UserConfig.getInstance(account).getClientUserId();
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    private static int getServerNowSafe(int account) {
        try {
            if (ApplicationLoader.applicationContext != null) {
                return ConnectionsManager.getInstance(account).getCurrentTime();
            }
        } catch (Throwable ignored) {
        }
        return (int) (System.currentTimeMillis() / 1000L);
    }

    private static String scopeKey(long dialogId, long topicId) {
        return dialogId + ":" + topicId;
    }

    private static String messageKey(long dialogId, int msgId) {
        return dialogId + ":" + msgId;
    }

    private static long resolvePeerId(@Nullable TLRPC.Peer peer) {
        if (peer == null) {
            return 0L;
        }
        if (peer.channel_id != 0) {
            return -peer.channel_id;
        }
        if (peer.chat_id != 0) {
            return -peer.chat_id;
        }
        return peer.user_id;
    }

    @NonNull
    public static String encodeReactionKey(@Nullable TLRPC.Reaction reaction) {
        if (reaction instanceof TLRPC.TL_reactionEmoji) {
            String emoticon = ((TLRPC.TL_reactionEmoji) reaction).emoticon;
            if (emoticon == null) {
                return "e:";
            }
            byte[] bytes = emoticon.getBytes(StandardCharsets.UTF_8);
            StringBuilder hex = new StringBuilder(2 + bytes.length * 2);
            hex.append("e:");
            for (byte b : bytes) {
                int v = b & 0xFF;
                hex.append(Character.forDigit(v >>> 4, 16));
                hex.append(Character.forDigit(v & 0x0F, 16));
            }
            return hex.toString();
        }
        if (reaction instanceof TLRPC.TL_reactionCustomEmoji) {
            return "c:" + ((TLRPC.TL_reactionCustomEmoji) reaction).document_id;
        }
        if (reaction instanceof TLRPC.TL_reactionPaid) {
            return "p";
        }
        return "u";
    }

    @NonNull
    private static String buildReactionSignature(long peerId, @NonNull TLRPC.MessagePeerReaction pr) {
        return peerId + ":" + encodeReactionKey(pr.reaction) + ":" + Math.max(0, pr.date);
    }

    // -------------------------------------------------------------------------
    // Monotonic read inbox max watermarks (dialogs & topics)
    // -------------------------------------------------------------------------

    public static void recordDialogReadInboxMax(int account, long dialogId, int maxPositiveId) {
        if (!shouldBlockRead(account, dialogId)) {
            return;
        }
        recordDialogReadInboxMax(account, dialogId, maxPositiveId, true);
    }

    public static void recordDialogReadInboxMax(int account, long dialogId, int maxPositiveId, boolean blockReadHistory) {
        if (!blockReadHistory || dialogId == 0 || maxPositiveId <= 0 || maxPositiveId == Integer.MAX_VALUE) {
            return;
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return;
        }
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            Integer prev = state.dialogInboxMax.get(dialogId);
            if (prev == null || maxPositiveId > prev) {
                state.dialogInboxMax.put(dialogId, maxPositiveId);
                persistDirtyLocked(account, state, DIRTY_DIALOG_INBOX);
            }
        }
    }

    public static int getLocalDialogReadInboxMax(int account, long dialogId) {
        return getLocalDialogReadInboxMax(account, dialogId, shouldBlockRead(account, dialogId));
    }

    public static int getLocalDialogReadInboxMax(int account, long dialogId, boolean blockReadHistory) {
        if (!blockReadHistory || dialogId == 0) {
            return 0;
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return 0;
        }
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            Integer val = state.dialogInboxMax.get(dialogId);
            return val != null ? val : 0;
        }
    }

    public static int resolveEffectiveReadInboxMax(int account, long dialogId, int baseInboxMax) {
        return Math.max(baseInboxMax, getLocalDialogReadInboxMax(account, dialogId));
    }

    public static int resolveEffectiveReadInboxMax(int account, long dialogId, int baseInboxMax, boolean blockReadHistory) {
        return Math.max(baseInboxMax, getLocalDialogReadInboxMax(account, dialogId, blockReadHistory));
    }

    public static void recordTopicReadInboxMax(int account, long dialogId, long topicId, int readMaxId) {
        if (!shouldBlockRead(account, dialogId)) {
            return;
        }
        recordTopicReadInboxMax(account, dialogId, topicId, readMaxId, true);
    }

    public static void recordTopicReadInboxMax(int account, long dialogId, long topicId, int readMaxId, boolean blockReadHistory) {
        if (!blockReadHistory || dialogId == 0 || topicId == 0 || readMaxId <= 0 || readMaxId == Integer.MAX_VALUE) {
            return;
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return;
        }
        String key = scopeKey(dialogId, topicId);
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            Integer prev = state.topicInboxMax.get(key);
            if (prev == null || readMaxId > prev) {
                state.topicInboxMax.put(key, readMaxId);
                persistDirtyLocked(account, state, DIRTY_TOPIC_INBOX);
            }
        }
    }

    public static int getLocalTopicReadInboxMax(int account, long dialogId, long topicId) {
        return getLocalTopicReadInboxMax(account, dialogId, topicId, shouldBlockRead(account, dialogId));
    }

    public static int getLocalTopicReadInboxMax(int account, long dialogId, long topicId, boolean blockReadHistory) {
        if (!blockReadHistory || dialogId == 0 || topicId == 0) {
            return 0;
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return 0;
        }
        String key = scopeKey(dialogId, topicId);
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            Integer val = state.topicInboxMax.get(key);
            return val != null ? val : 0;
        }
    }

    public static void applyServerDialogState(
            int account,
            @Nullable TLRPC.Dialog dialog,
            int localUnreadAfterMaxOrNegative,
            int localUnreadReactionsOrNegative
    ) {
        if (dialog == null || dialog.id == 0) {
            return;
        }
        applyServerDialogState(
                account,
                dialog,
                shouldBlockRead(account, dialog.id),
                localUnreadAfterMaxOrNegative,
                localUnreadReactionsOrNegative
        );
    }

    public static void applyServerDialogState(
            int account,
            @Nullable TLRPC.Dialog dialog,
            boolean blockReadHistory,
            int localUnreadAfterMaxOrNegative,
            int localUnreadReactionsOrNegative
    ) {
        if (dialog == null || dialog.id == 0) {
            return;
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return;
        }
        int rawServerInbox = dialog.mirrlyGhostFromCache
                ? dialog.read_inbox_max_id
                : (dialog.mirrlyRawServerReadInboxMax >= 0 ? dialog.mirrlyRawServerReadInboxMax : (dialog.mirrlyRawServerReadInboxMax = dialog.read_inbox_max_id));
        if (!dialog.mirrlyGhostFromCache && dialog.mirrlyRawServerUnreadReactionsCount < 0) {
            dialog.mirrlyRawServerUnreadReactionsCount = Math.max(0, dialog.unread_reactions_count);
        }
        int dirty = 0;
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);

            Integer storedInbox = state.dialogInboxMax.get(dialog.id);
            if (storedInbox != null) {
                if (!dialog.mirrlyGhostFromCache && rawServerInbox >= storedInbox) {
                    state.dialogInboxMax.remove(dialog.id);
                    dirty |= DIRTY_DIALOG_INBOX;
                } else if (blockReadHistory && dialog.read_inbox_max_id < storedInbox) {
                    dialog.read_inbox_max_id = storedInbox;
                    if (!dialog.unread_mark) {
                        if (dialog.top_message > 0 && dialog.top_message <= storedInbox) {
                            dialog.unread_count = 0;
                        } else if (localUnreadAfterMaxOrNegative >= 0) {
                            dialog.unread_count = localUnreadAfterMaxOrNegative;
                        } else if (dialog.top_message > storedInbox) {
                            dialog.unread_count = Math.max(0, Math.min(dialog.unread_count, dialog.top_message - storedInbox));
                        }
                    }
                } else if (blockReadHistory && dialog.read_inbox_max_id == storedInbox && !dialog.unread_mark) {
                    if (dialog.top_message > 0 && dialog.top_message <= storedInbox) {
                        dialog.unread_count = 0;
                    } else if (localUnreadAfterMaxOrNegative >= 0 && rawServerInbox < storedInbox) {
                        dialog.unread_count = localUnreadAfterMaxOrNegative;
                    }
                }
            }

            if (!dialog.mirrlyGhostFromCache) {
                dirty |= applyScopeReactionShieldLocked(
                        state,
                        scopeKey(dialog.id, 0L),
                        dialog,
                        null,
                        blockReadHistory,
                        localUnreadReactionsOrNegative
                );
            }

            persistDirtyLocked(account, state, dirty);
        }
    }

    public static void applyServerTopicState(
            int account,
            long dialogId,
            @Nullable TLRPC.TL_forumTopic topic,
            int localUnreadAfterMaxOrNegative,
            int localUnreadReactionsOrNegative
    ) {
        if (topic == null || dialogId == 0) {
            return;
        }
        applyServerTopicState(
                account,
                dialogId,
                topic,
                shouldBlockRead(account, dialogId),
                localUnreadAfterMaxOrNegative,
                localUnreadReactionsOrNegative
        );
    }

    public static void applyServerTopicState(
            int account,
            long dialogId,
            @Nullable TLRPC.TL_forumTopic topic,
            boolean blockReadHistory,
            int localUnreadAfterMaxOrNegative,
            int localUnreadReactionsOrNegative
    ) {
        if (topic == null || dialogId == 0 || topic.id == 0) {
            return;
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return;
        }
        String key = scopeKey(dialogId, topic.id);
        int rawServerInbox = topic.mirrlyGhostFromCache
                ? topic.read_inbox_max_id
                : (topic.mirrlyRawServerReadInboxMax >= 0 ? topic.mirrlyRawServerReadInboxMax : (topic.mirrlyRawServerReadInboxMax = topic.read_inbox_max_id));
        if (!topic.mirrlyGhostFromCache && topic.mirrlyRawServerUnreadReactionsCount < 0) {
            topic.mirrlyRawServerUnreadReactionsCount = Math.max(0, topic.unread_reactions_count);
        }
        int dirty = 0;
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);

            Integer storedInbox = state.topicInboxMax.get(key);
            if (storedInbox != null) {
                if (!topic.mirrlyGhostFromCache && rawServerInbox >= storedInbox) {
                    state.topicInboxMax.remove(key);
                    dirty |= DIRTY_TOPIC_INBOX;
                } else if (blockReadHistory && topic.read_inbox_max_id < storedInbox) {
                    topic.read_inbox_max_id = storedInbox;
                    if (topic.top_message > 0 && topic.top_message <= storedInbox) {
                        topic.unread_count = 0;
                    } else if (localUnreadAfterMaxOrNegative >= 0) {
                        topic.unread_count = localUnreadAfterMaxOrNegative;
                    } else if (topic.top_message > storedInbox) {
                        topic.unread_count = Math.max(0, Math.min(topic.unread_count, topic.top_message - storedInbox));
                    }
                } else if (blockReadHistory && topic.read_inbox_max_id == storedInbox) {
                    if (topic.top_message > 0 && topic.top_message <= storedInbox) {
                        topic.unread_count = 0;
                    } else if (localUnreadAfterMaxOrNegative >= 0 && rawServerInbox < storedInbox) {
                        topic.unread_count = localUnreadAfterMaxOrNegative;
                    }
                }
            }

            if (!topic.mirrlyGhostFromCache) {
                dirty |= applyScopeReactionShieldLocked(
                        state,
                        key,
                        null,
                        topic,
                        blockReadHistory,
                        localUnreadReactionsOrNegative
                );
            }

            persistDirtyLocked(account, state, dirty);
        }
    }

    private static int applyScopeReactionShieldLocked(
            AccountState state,
            String scopeKey,
            @Nullable TLRPC.Dialog dialog,
            @Nullable TLRPC.TL_forumTopic topic,
            boolean blockReadHistory,
            int localUnreadReactionsOrNegative
    ) {
        int serverReactions = dialog != null
                ? (dialog.mirrlyRawServerUnreadReactionsCount >= 0 ? dialog.mirrlyRawServerUnreadReactionsCount : dialog.unread_reactions_count)
                : (topic != null ? (topic.mirrlyRawServerUnreadReactionsCount >= 0 ? topic.mirrlyRawServerUnreadReactionsCount : topic.unread_reactions_count) : 0);
        int normalizedServer = Math.max(0, serverReactions);
        ScopeReactionShield shield = state.reactionShields.get(scopeKey);
        if (normalizedServer == 0) {
            if (shield != null && (shield.active || shield.lastObservedServerCount != 0 || shield.dismissedServerCount != 0 || shield.hasBaseline)) {
                if (shield.clearedAtServerTime == 0) {
                    state.reactionShields.remove(scopeKey);
                } else {
                    shield.active = false;
                    shield.lastObservedServerCount = 0;
                    shield.dismissedServerCount = 0;
                    shield.hasBaseline = false;
                }
                return DIRTY_SHIELDS;
            }
            return 0;
        }

        int dirty = 0;
        if (shield == null) {
            shield = new ScopeReactionShield();
            state.reactionShields.put(scopeKey, shield);
        }
        if (shield.lastObservedServerCount != normalizedServer) {
            shield.lastObservedServerCount = normalizedServer;
            dirty |= DIRTY_SHIELDS;
        }

        if (!blockReadHistory || !shield.active) {
            return dirty;
        }

        if (!shield.hasBaseline) {
            int localBonus = localUnreadReactionsOrNegative > 0 ? localUnreadReactionsOrNegative : 0;
            shield.dismissedServerCount = Math.max(shield.dismissedServerCount, Math.max(0, normalizedServer - localBonus));
            shield.hasBaseline = true;
            dirty |= DIRTY_SHIELDS;
        } else if (localUnreadReactionsOrNegative == 0 && normalizedServer < shield.dismissedServerCount) {
            shield.dismissedServerCount = normalizedServer;
            dirty |= DIRTY_SHIELDS;
        }

        int delta = Math.max(0, normalizedServer - shield.dismissedServerCount);
        int effective = localUnreadReactionsOrNegative >= 0
                ? Math.max(localUnreadReactionsOrNegative, delta)
                : delta;

        if (dialog != null) {
            dialog.unread_reactions_count = effective;
        } else if (topic != null) {
            topic.unread_reactions_count = effective;
        }
        return dirty;
    }

    // -------------------------------------------------------------------------
    // Reactions read shield & per-message seen reaction sanitizer
    // -------------------------------------------------------------------------

    public static void recordAllReactionsCleared(int account, long dialogId, long topicId) {
        recordAllReactionsCleared(account, dialogId, topicId, getServerNowSafe(account), shouldBlockRead(account, dialogId));
    }

    public static void recordAllReactionsCleared(int account, long dialogId, long topicId, int serverNow, boolean blockReadHistory) {
        if (!blockReadHistory || dialogId == 0) {
            return;
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return;
        }
        String key = scopeKey(dialogId, topicId);
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            ScopeReactionShield shield = state.reactionShields.get(key);
            if (shield == null) {
                shield = new ScopeReactionShield();
                state.reactionShields.put(key, shield);
            }
            shield.active = true;
            if (serverNow > shield.clearedAtServerTime) {
                shield.clearedAtServerTime = serverNow;
            }
            if (shield.lastObservedServerCount > 0) {
                if (shield.lastObservedServerCount > shield.dismissedServerCount) {
                    shield.dismissedServerCount = shield.lastObservedServerCount;
                }
                shield.hasBaseline = true;
            } else {
                shield.hasBaseline = shield.dismissedServerCount > 0;
            }
            persistDirtyLocked(account, state, DIRTY_SHIELDS);
        }
    }

    public static int resolveEffectiveServerReactionsReloadCount(
            int account,
            long dialogId,
            long topicId,
            int serverReactionsCount,
            int localMentionRowsCount
    ) {
        return resolveEffectiveServerReactionsReloadCount(
                account,
                dialogId,
                topicId,
                serverReactionsCount,
                localMentionRowsCount,
                shouldBlockRead(account, dialogId)
        );
    }

    public static int resolveEffectiveServerReactionsReloadCount(
            int account,
            long dialogId,
            long topicId,
            int serverReactionsCount,
            int localMentionRowsCount,
            boolean blockReadHistory
    ) {
        int normalizedServer = Math.max(0, serverReactionsCount);
        AccountState state = getAccountState(account);
        if (state == null || dialogId == 0) {
            return normalizedServer;
        }
        String key = scopeKey(dialogId, topicId);
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            ScopeReactionShield shield = state.reactionShields.get(key);
            if (normalizedServer == 0) {
                if (shield != null && (shield.active || shield.dismissedServerCount != 0 || shield.lastObservedServerCount != 0 || shield.hasBaseline)) {
                    shield.active = false;
                    shield.lastObservedServerCount = 0;
                    shield.dismissedServerCount = 0;
                    shield.hasBaseline = false;
                    persistDirtyLocked(account, state, DIRTY_SHIELDS);
                }
                return 0;
            }
            if (shield == null) {
                shield = new ScopeReactionShield();
                state.reactionShields.put(key, shield);
            }
            int dirty = 0;
            if (shield.lastObservedServerCount != normalizedServer) {
                shield.lastObservedServerCount = normalizedServer;
                dirty |= DIRTY_SHIELDS;
            }
            if (!blockReadHistory || !shield.active) {
                persistDirtyLocked(account, state, dirty);
                return normalizedServer;
            }
            if (!shield.hasBaseline) {
                int localBonus = localMentionRowsCount > 0 ? localMentionRowsCount : 0;
                shield.dismissedServerCount = Math.max(shield.dismissedServerCount, Math.max(0, normalizedServer - localBonus));
                shield.hasBaseline = true;
                dirty |= DIRTY_SHIELDS;
            } else if (localMentionRowsCount == 0 && normalizedServer < shield.dismissedServerCount) {
                shield.dismissedServerCount = normalizedServer;
                dirty |= DIRTY_SHIELDS;
            }
            persistDirtyLocked(account, state, dirty);
            int delta = Math.max(0, normalizedServer - shield.dismissedServerCount);
            return localMentionRowsCount >= 0 ? Math.max(localMentionRowsCount, delta) : delta;
        }
    }

    public static void recordSeenMessageReactions(
            int account,
            long dialogId,
            int msgId,
            @Nullable TLRPC.TL_messageReactions reactions
    ) {
        if (!shouldBlockRead(account, dialogId)) {
            return;
        }
        recordSeenMessageReactions(account, dialogId, msgId, reactions, true, getSelfUserIdSafe(account));
    }

    public static void recordSeenMessageReactions(
            int account,
            long dialogId,
            int msgId,
            @Nullable TLRPC.TL_messageReactions reactions,
            boolean blockReadHistory,
            long selfUserId
    ) {
        if (!blockReadHistory || dialogId == 0 || msgId <= 0 || reactions == null || reactions.recent_reactions == null || reactions.recent_reactions.isEmpty()) {
            return;
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return;
        }
        String msgKey = messageKey(dialogId, msgId);
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            SeenMessageReactions rec = state.seenMessages.get(msgKey);
            if (rec == null) {
                rec = new SeenMessageReactions();
                state.seenMessages.put(msgKey, rec);
            }
            boolean changed = false;
            for (int i = 0; i < reactions.recent_reactions.size(); i++) {
                TLRPC.MessagePeerReaction pr = reactions.recent_reactions.get(i);
                if (pr == null) {
                    continue;
                }
                long peerId = resolvePeerId(pr.peer_id);
                if (selfUserId > 0 && peerId == selfUserId) {
                    continue;
                }
                if (pr.date > rec.seenMaxDate) {
                    rec.seenMaxDate = pr.date;
                    changed = true;
                } else if (pr.date == 0 && !rec.seenLegacyNoDate) {
                    rec.seenLegacyNoDate = true;
                    changed = true;
                }
                if (rec.seenKeys.add(buildReactionSignature(peerId, pr))) {
                    changed = true;
                }
            }
            if (changed) {
                rec.trimKeysIfNeeded();
                persistDirtyLocked(account, state, DIRTY_SEEN_MSG);
            }
        }
    }

    public static boolean sanitizeMessageReactions(
            int account,
            long dialogId,
            long topicId,
            int msgId,
            @Nullable TLRPC.TL_messageReactions reactions
    ) {
        return sanitizeMessageReactions(
                account,
                dialogId,
                topicId,
                msgId,
                reactions,
                shouldBlockRead(account, dialogId),
                getSelfUserIdSafe(account),
                0
        );
    }

    public static boolean sanitizeMessageReactions(
            int account,
            long dialogId,
            long topicId,
            int msgId,
            @Nullable TLRPC.TL_messageReactions reactions,
            boolean blockReadHistory,
            long selfUserId,
            int tapServerTimeCutoff
    ) {
        if (reactions == null || reactions.recent_reactions == null || reactions.recent_reactions.isEmpty()) {
            return false;
        }
        if (!blockReadHistory || dialogId == 0) {
            return MessageObject.hasUnreadReactions(reactions);
        }
        AccountState state = getAccountState(account);
        if (state == null) {
            return MessageObject.hasUnreadReactions(reactions);
        }
        String mKey = messageKey(dialogId, msgId);
        String sKey = scopeKey(dialogId, topicId);
        String rootKey = scopeKey(dialogId, 0L);

        boolean hasRemainingUnread = false;
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            SeenMessageReactions rec = msgId > 0 ? state.seenMessages.get(mKey) : null;
            ScopeReactionShield shield = state.reactionShields.get(sKey);
            if (shield == null && topicId != 0L) {
                shield = state.reactionShields.get(rootKey);
            }
            int clearedTime = shield != null && shield.active ? shield.clearedAtServerTime : 0;

            for (int i = 0; i < reactions.recent_reactions.size(); i++) {
                TLRPC.MessagePeerReaction pr = reactions.recent_reactions.get(i);
                if (pr == null || !pr.unread) {
                    continue;
                }
                long peerId = resolvePeerId(pr.peer_id);
                boolean shouldSilence = false;
                if (selfUserId > 0 && peerId == selfUserId) {
                    shouldSilence = true;
                } else if (tapServerTimeCutoff > 0 && (pr.date <= 0 || pr.date <= tapServerTimeCutoff)) {
                    shouldSilence = true;
                } else if (clearedTime > 0 && pr.date > 0 && pr.date <= clearedTime) {
                    shouldSilence = true;
                } else if (rec != null) {
                    if (pr.date > 0 && rec.seenMaxDate > 0 && pr.date <= rec.seenMaxDate) {
                        shouldSilence = true;
                    } else if (pr.date == 0 && rec.seenLegacyNoDate) {
                        shouldSilence = true;
                    } else if (rec.seenKeys.contains(buildReactionSignature(peerId, pr))) {
                        shouldSilence = true;
                    }
                }
                if (shouldSilence) {
                    pr.unread = false;
                } else {
                    hasRemainingUnread = true;
                }
            }
        }
        return hasRemainingUnread;
    }

    public static void sanitizeSendReactionUpdates(
            int account,
            long dialogId,
            int targetMsgId,
            int sentTapServerTime,
            @Nullable TLRPC.Updates updates
    ) {
        sanitizeSendReactionUpdates(
                account,
                dialogId,
                targetMsgId,
                sentTapServerTime,
                updates,
                shouldBlockRead(account, dialogId),
                getSelfUserIdSafe(account)
        );
    }

    public static void sanitizeSendReactionUpdates(
            int account,
            long dialogId,
            int targetMsgId,
            int sentTapServerTime,
            @Nullable TLRPC.Updates updates,
            boolean blockReadHistory,
            long selfUserId
    ) {
        if (!blockReadHistory || updates == null || updates.updates == null || updates.updates.isEmpty()) {
            return;
        }
        int cutoff = sentTapServerTime > SEND_REACTION_CLOCK_SKEW_SEC
                ? sentTapServerTime - SEND_REACTION_CLOCK_SKEW_SEC
                : 0;
        for (int i = 0; i < updates.updates.size(); i++) {
            TLRPC.Update u = updates.updates.get(i);
            if (!(u instanceof TL_update.TL_updateMessageReactions)) {
                continue;
            }
            TL_update.TL_updateMessageReactions upd = (TL_update.TL_updateMessageReactions) u;
            long updDialogId = resolvePeerId(upd.peer);
            if (updDialogId == 0) {
                updDialogId = dialogId;
            }
            int msgCutoff = upd.msg_id == targetMsgId ? cutoff : 0;
            boolean remainingUnread = sanitizeMessageReactions(
                    account,
                    updDialogId,
                    upd.top_msg_id,
                    upd.msg_id,
                    upd.reactions,
                    true,
                    selfUserId,
                    msgCutoff
            );
            if (!remainingUnread) {
                upd.updateUnreadState = false;
            }
        }
    }

    public static void sanitizeMessagesListReactions(
            int account,
            long dialogId,
            long topicId,
            @Nullable java.util.List<TLRPC.Message> messages
    ) {
        if (messages == null || messages.isEmpty() || !shouldBlockRead(account, dialogId)) {
            return;
        }
        long selfId = getSelfUserIdSafe(account);
        for (int i = 0; i < messages.size(); i++) {
            TLRPC.Message msg = messages.get(i);
            if (msg != null && msg.reactions != null) {
                long msgDid = msg.dialog_id != 0 ? msg.dialog_id : dialogId;
                sanitizeMessageReactions(account, msgDid, topicId, msg.id, msg.reactions, true, selfId, 0);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Server sync reset, dialog deletion & account cleanup
    // -------------------------------------------------------------------------

    public static void onServerHistoryReadSynced(int account, long dialogId, int syncedMaxId, long topicId) {
        AccountState state = getAccountState(account);
        if (state == null || dialogId == 0) {
            return;
        }
        int dirty = 0;
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            if (topicId == 0) {
                Integer stored = state.dialogInboxMax.get(dialogId);
                if (stored != null && (syncedMaxId <= 0 || syncedMaxId >= stored)) {
                    state.dialogInboxMax.remove(dialogId);
                    dirty |= DIRTY_DIALOG_INBOX;
                }
            } else {
                String tKey = scopeKey(dialogId, topicId);
                Integer storedTopic = state.topicInboxMax.get(tKey);
                if (storedTopic != null && (syncedMaxId <= 0 || syncedMaxId >= storedTopic)) {
                    state.topicInboxMax.remove(tKey);
                    dirty |= DIRTY_TOPIC_INBOX;
                }
            }
            String sKey = scopeKey(dialogId, topicId);
            if (syncedMaxId <= 0 && state.reactionShields.remove(sKey) != null) {
                dirty |= DIRTY_SHIELDS;
            }
            persistDirtyLocked(account, state, dirty);
        }
    }

    public static void onServerReactionsSynced(int account, long dialogId, long topicId) {
        AccountState state = getAccountState(account);
        if (state == null || dialogId == 0) {
            return;
        }
        String sKey = scopeKey(dialogId, topicId);
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            if (state.reactionShields.remove(sKey) != null) {
                persistDirtyLocked(account, state, DIRTY_SHIELDS);
            }
        }
    }

    public static void clearDialog(int account, long dialogId) {
        AccountState state = getAccountState(account);
        if (state == null || dialogId == 0) {
            return;
        }
        String prefix = dialogId + ":";
        int dirty = 0;
        synchronized (state.lock) {
            ensureLoadedLocked(account, state);
            if (state.dialogInboxMax.remove(dialogId) != null) {
                dirty |= DIRTY_DIALOG_INBOX;
            }
            if (removeByPrefixLocked(state.topicInboxMax, prefix)) {
                dirty |= DIRTY_TOPIC_INBOX;
            }
            if (removeByPrefixLocked(state.reactionShields, prefix)) {
                dirty |= DIRTY_SHIELDS;
            }
            if (removeByPrefixLocked(state.seenMessages, prefix)) {
                dirty |= DIRTY_SEEN_MSG;
            }
            persistDirtyLocked(account, state, dirty);
        }
    }

    public static void clearAccount(int account) {
        AccountState state = getAccountState(account);
        if (state == null) {
            return;
        }
        synchronized (state.lock) {
            state.dialogInboxMax.clear();
            state.topicInboxMax.clear();
            state.reactionShields.clear();
            state.seenMessages.clear();
            state.loaded = true;
            SharedPreferences prefs = getPrefs(account);
            if (prefs != null) {
                prefs.edit().clear().apply();
            }
        }
    }

    static void resetForTests() {
        for (AccountState state : STATES) {
            synchronized (state.lock) {
                state.dialogInboxMax.clear();
                state.topicInboxMax.clear();
                state.reactionShields.clear();
                state.seenMessages.clear();
                state.loaded = false;
            }
        }
    }

    private static <V> boolean removeByPrefixLocked(Map<String, V> map, String prefix) {
        boolean removed = false;
        Iterator<String> it = map.keySet().iterator();
        while (it.hasNext()) {
            if (it.next().startsWith(prefix)) {
                it.remove();
                removed = true;
            }
        }
        return removed;
    }

    // -------------------------------------------------------------------------
    // Compact string codecs (SharedPreferences-safe, zero Android JSON deps)
    // -------------------------------------------------------------------------

    private static String serializeDialogInboxMap(Map<Long, Integer> map) {
        if (map.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Long, Integer> entry : map.entrySet()) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static void parseDialogInboxMap(@Nullable String raw, Map<Long, Integer> out) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String[] entries = raw.split(";");
        for (String entry : entries) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || eq >= entry.length() - 1) {
                continue;
            }
            try {
                long did = Long.parseLong(entry.substring(0, eq));
                int val = Integer.parseInt(entry.substring(eq + 1));
                if (did != 0 && val > 0) {
                    out.put(did, val);
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private static String serializeIntMap(Map<String, Integer> map) {
        if (map.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> entry : map.entrySet()) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static void parseTopicInboxMap(@Nullable String raw, Map<String, Integer> out) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String[] entries = raw.split(";");
        for (String entry : entries) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || eq >= entry.length() - 1) {
                continue;
            }
            try {
                int val = Integer.parseInt(entry.substring(eq + 1));
                if (val > 0) {
                    out.put(entry.substring(0, eq), val);
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private static String serializeReactionShields(Map<String, ScopeReactionShield> map) {
        if (map.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ScopeReactionShield> entry : map.entrySet()) {
            ScopeReactionShield s = entry.getValue();
            if (s == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(entry.getKey())
                    .append('=')
                    .append(s.active ? 1 : 0).append(',')
                    .append(s.clearedAtServerTime).append(',')
                    .append(s.lastObservedServerCount).append(',')
                    .append(s.dismissedServerCount).append(',')
                    .append(s.hasBaseline ? 1 : 0);
        }
        return sb.toString();
    }

    private static void parseReactionShields(@Nullable String raw, Map<String, ScopeReactionShield> out) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String[] entries = raw.split(";");
        for (String entry : entries) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || eq >= entry.length() - 1) {
                continue;
            }
            String key = entry.substring(0, eq);
            String[] parts = entry.substring(eq + 1).split(",");
            if (parts.length < 4) {
                continue;
            }
            try {
                ScopeReactionShield s = new ScopeReactionShield();
                s.active = Integer.parseInt(parts[0]) == 1;
                s.clearedAtServerTime = Integer.parseInt(parts[1]);
                s.lastObservedServerCount = Integer.parseInt(parts[2]);
                s.dismissedServerCount = Integer.parseInt(parts[3]);
                s.hasBaseline = parts.length >= 5 ? Integer.parseInt(parts[4]) == 1 : s.dismissedServerCount > 0;
                out.put(key, s);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private static Set<String> serializeSeenReactionsSet(Map<String, SeenMessageReactions> map) {
        HashSet<String> result = new HashSet<>(map.size());
        for (Map.Entry<String, SeenMessageReactions> entry : map.entrySet()) {
            SeenMessageReactions rec = entry.getValue();
            if (rec == null) {
                continue;
            }
            StringBuilder sb = new StringBuilder();
            sb.append(entry.getKey())
                    .append('=')
                    .append(rec.seenMaxDate)
                    .append(',')
                    .append(rec.seenLegacyNoDate ? 1 : 0)
                    .append(',');
            boolean first = true;
            for (String sig : rec.seenKeys) {
                if (!first) {
                    sb.append('|');
                }
                first = false;
                sb.append(sig);
            }
            result.add(sb.toString());
        }
        return result;
    }

    private static void parseSeenReactionsSet(@Nullable Set<String> rawSet, Map<String, SeenMessageReactions> out) {
        if (rawSet == null || rawSet.isEmpty()) {
            return;
        }
        for (String entry : rawSet) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || eq >= entry.length() - 1) {
                continue;
            }
            String mKey = entry.substring(0, eq);
            String payload = entry.substring(eq + 1);
            int c1 = payload.indexOf(',');
            if (c1 <= 0) {
                continue;
            }
            int c2 = payload.indexOf(',', c1 + 1);
            if (c2 <= c1) {
                continue;
            }
            try {
                SeenMessageReactions rec = new SeenMessageReactions();
                rec.seenMaxDate = Integer.parseInt(payload.substring(0, c1));
                rec.seenLegacyNoDate = Integer.parseInt(payload.substring(c1 + 1, c2)) == 1;
                if (c2 + 1 < payload.length()) {
                    String[] keys = payload.substring(c2 + 1).split("\\|");
                    for (String k : keys) {
                        if (!k.isEmpty()) {
                            rec.seenKeys.add(k);
                        }
                    }
                    rec.trimKeysIfNeeded();
                }
                out.put(mKey, rec);
            } catch (NumberFormatException ignored) {
            }
        }
    }
}
