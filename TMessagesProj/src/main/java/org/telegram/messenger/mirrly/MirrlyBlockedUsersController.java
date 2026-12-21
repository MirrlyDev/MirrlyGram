package org.telegram.messenger.mirrly;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-account thread-safe registry and full-sync coordinator for Telegram's blocked peers list.
 *
 * Stock Telegram populates MessagesController.blockePeers lazily (only 20 entries when Privacy ->
 * Blocked Users is opened) and does not persist it across cold starts. This controller keeps a
 * persisted, lock-free mirror synchronized from both a background paginated TL_contacts_getBlocked
 * fetch and all real-time MessagesController mutations so blocked users can be hidden reliably
 * across chats, groups, topics, comments, search, mentions, shared media, typing status, and
 * notifications from the very first frame.
 */
public final class MirrlyBlockedUsersController {

    private static final String PREFS_PREFIX = "mirrly_blocked_cache_acc_";
    private static final String KEY_PEER_IDS = "peer_ids";
    private static final String KEY_TOTAL_COUNT = "total_count";
    private static final int SYNC_PAGE_LIMIT = 100;
    private static final int SYNC_MAX_PAGES = 50;
    private static final long MIN_SYNC_INTERVAL_MS = 5 * 60 * 1000L;
    private static final long TELEGRAM_SERVICE_UID = 777000L;

    private static final MirrlyBlockedUsersController[] INSTANCES = new MirrlyBlockedUsersController[UserConfig.MAX_ACCOUNT_COUNT];

    private final int currentAccount;
    private final Set<Long> blockedPeers = ConcurrentHashMap.newKeySet();
    private final Set<String> revealedReplyKeys = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, Boolean> pendingDelta = new ConcurrentHashMap<>();
    private final Object cacheLock = new Object();

    private volatile boolean cacheLoaded = false;
    private volatile boolean syncing = false;
    private volatile long lastFullSyncElapsedMs = 0L;
    private volatile int serverTotalCount = -1;

    private MirrlyBlockedUsersController(int account) {
        this.currentAccount = account;
    }

    public static MirrlyBlockedUsersController getInstance(int account) {
        int idx = UserConfig.isValidAccount(account) ? account : UserConfig.selectedAccount;
        if (idx < 0 || idx >= INSTANCES.length) {
            idx = 0;
        }
        MirrlyBlockedUsersController local = INSTANCES[idx];
        if (local == null) {
            synchronized (INSTANCES) {
                local = INSTANCES[idx];
                if (local == null) {
                    local = new MirrlyBlockedUsersController(idx);
                    INSTANCES[idx] = local;
                }
            }
        }
        return local;
    }

    public static void warmupAllAccountsAsync() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) {
                continue;
            }
            MirrlyBlockedUsersController controller = getInstance(a);
            controller.ensureCacheLoaded();
            if (MirrlyConfig.isHideBlockedUsers()) {
                controller.syncFullBlockedList(false);
            }
        }
    }

    public static void syncAllActiveAccounts(boolean force) {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()) {
                getInstance(a).syncFullBlockedList(force);
            }
        }
    }

    private void ensureCacheLoaded() {
        if (cacheLoaded) {
            return;
        }
        synchronized (cacheLock) {
            if (cacheLoaded) {
                return;
            }
            Context context = ApplicationLoader.applicationContext;
            if (context == null) {
                return;
            }
            try {
                SharedPreferences prefs = context.getSharedPreferences(PREFS_PREFIX + currentAccount, Activity.MODE_PRIVATE);
                Set<String> stored = prefs.getStringSet(KEY_PEER_IDS, null);
                if (stored != null && !stored.isEmpty()) {
                    for (String raw : stored) {
                        if (raw == null || raw.isEmpty()) {
                            continue;
                        }
                        try {
                            long peerId = Long.parseLong(raw);
                            if (peerId != 0) {
                                blockedPeers.add(peerId);
                            }
                        } catch (NumberFormatException ignore) {
                        }
                    }
                }
                serverTotalCount = prefs.getInt(KEY_TOTAL_COUNT, -1);
            } catch (Throwable t) {
                FileLog.e(t);
            }
            cacheLoaded = true;
        }
    }

    private void saveCacheAsync() {
        final HashSet<String> snapshot = new HashSet<>(blockedPeers.size());
        for (Long peerId : blockedPeers) {
            if (peerId != null && peerId != 0L) {
                snapshot.add(Long.toString(peerId));
            }
        }
        final int totalSnapshot = serverTotalCount;
        Utilities.globalQueue.postRunnable(() -> {
            Context context = ApplicationLoader.applicationContext;
            if (context == null) {
                return;
            }
            try {
                SharedPreferences prefs = context.getSharedPreferences(PREFS_PREFIX + currentAccount, Activity.MODE_PRIVATE);
                prefs.edit()
                        .putStringSet(KEY_PEER_IDS, snapshot)
                        .putInt(KEY_TOTAL_COUNT, totalSnapshot)
                        .apply();
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private void postUpdatedNotification() {
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getGlobalInstance().postNotificationName(
                    NotificationCenter.mirrlyBlockedUsersUpdated,
                    currentAccount
            );
        });
    }

    public int getBlockedCount() {
        ensureCacheLoaded();
        int cachedSize = blockedPeers.size();
        int controllerTotal = MessagesController.getInstance(currentAccount).totalBlockedCount;
        int best = Math.max(cachedSize, serverTotalCount);
        if (controllerTotal > best) {
            best = controllerTotal;
        }
        return Math.max(0, best);
    }

    public void syncFullBlockedList(boolean force) {
        syncFullBlockedList(force, null);
    }

    public void syncFullBlockedList(boolean force, @Nullable Runnable onComplete) {
        ensureCacheLoaded();
        if (!UserConfig.getInstance(currentAccount).isClientActivated()) {
            if (onComplete != null) {
                AndroidUtilities.runOnUIThread(onComplete);
            }
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!force && lastFullSyncElapsedMs > 0 && (now - lastFullSyncElapsedMs) < MIN_SYNC_INTERVAL_MS) {
            if (onComplete != null) {
                AndroidUtilities.runOnUIThread(onComplete);
            }
            return;
        }
        synchronized (this) {
            if (syncing) {
                if (onComplete != null) {
                    AndroidUtilities.runOnUIThread(onComplete);
                }
                return;
            }
            syncing = true;
            pendingDelta.clear();
        }
        fetchBlockedPage(0, 0, new HashSet<>(), -1, onComplete);
    }

    private void fetchBlockedPage(int offset, int pageIndex, HashSet<Long> accumulated, int knownTotal, @Nullable Runnable onComplete) {
        if (!UserConfig.getInstance(currentAccount).isClientActivated()) {
            syncing = false;
            if (onComplete != null) {
                AndroidUtilities.runOnUIThread(onComplete);
            }
            return;
        }
        TLRPC.TL_contacts_getBlocked req = new TLRPC.TL_contacts_getBlocked();
        req.offset = offset;
        req.limit = SYNC_PAGE_LIMIT;
        ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) -> {
            if (error != null || !(response instanceof TLRPC.contacts_Blocked)) {
                syncing = false;
                if (onComplete != null) {
                    AndroidUtilities.runOnUIThread(onComplete);
                }
                return;
            }
            TLRPC.contacts_Blocked res = (TLRPC.contacts_Blocked) response;
            int total = Math.max(knownTotal, Math.max(res.count, res.blocked.size()));
            for (int i = 0, n = res.blocked.size(); i < n; i++) {
                TLRPC.TL_peerBlocked item = res.blocked.get(i);
                if (item != null && item.peer_id != null) {
                    long peerId = MessageObject.getPeerId(item.peer_id);
                    if (peerId != 0) {
                        accumulated.add(peerId);
                    }
                }
            }
            boolean hasMore = res.blocked.size() >= SYNC_PAGE_LIMIT
                    && (pageIndex + 1) < SYNC_MAX_PAGES
                    && (res.count <= 0 || (offset + res.blocked.size()) < res.count);
            if (hasMore) {
                fetchBlockedPage(offset + res.blocked.size(), pageIndex + 1, accumulated, total, onComplete);
                return;
            }
            boolean changed;
            synchronized (this) {
                for (Map.Entry<Long, Boolean> entry : pendingDelta.entrySet()) {
                    Long id = entry.getKey();
                    Boolean isBlocked = entry.getValue();
                    if (id == null || isBlocked == null) {
                        continue;
                    }
                    if (isBlocked) {
                        accumulated.add(id);
                    } else {
                        accumulated.remove(id);
                    }
                }
                pendingDelta.clear();
                changed = blockedPeers.size() != accumulated.size() || !blockedPeers.containsAll(accumulated);
                if (changed) {
                    blockedPeers.clear();
                    blockedPeers.addAll(accumulated);
                }
                serverTotalCount = Math.max(accumulated.size(), total);
                lastFullSyncElapsedMs = SystemClock.elapsedRealtime();
                syncing = false;
            }
            saveCacheAsync();
            if (changed) {
                postUpdatedNotification();
            }
            if (onComplete != null) {
                AndroidUtilities.runOnUIThread(onComplete);
            }
        });
    }

    public void onPeerBlockedChanged(long peerId, boolean blocked) {
        if (peerId == 0 || isSafeSystemOrSelfPeer(currentAccount, peerId)) {
            return;
        }
        ensureCacheLoaded();
        boolean changed;
        synchronized (this) {
            if (syncing) {
                pendingDelta.put(peerId, blocked);
            }
            if (blocked) {
                changed = blockedPeers.add(peerId);
                if (changed && serverTotalCount >= 0) {
                    serverTotalCount++;
                }
            } else {
                changed = blockedPeers.remove(peerId);
                if (changed && serverTotalCount > 0) {
                    serverTotalCount--;
                }
            }
        }
        if (changed) {
            saveCacheAsync();
            postUpdatedNotification();
        }
    }

    public void onBlockedSliceLoaded(@Nullable ArrayList<TLRPC.TL_peerBlocked> slice, boolean reset, boolean endReached, int totalCount) {
        ensureCacheLoaded();
        if (slice == null) {
            return;
        }
        boolean changed = false;
        synchronized (this) {
            if (reset && endReached) {
                HashSet<Long> next = new HashSet<>(slice.size());
                for (int i = 0, n = slice.size(); i < n; i++) {
                    TLRPC.TL_peerBlocked item = slice.get(i);
                    if (item != null && item.peer_id != null) {
                        long peerId = MessageObject.getPeerId(item.peer_id);
                        if (peerId != 0) {
                            next.add(peerId);
                        }
                    }
                }
                changed = blockedPeers.size() != next.size() || !blockedPeers.containsAll(next);
                if (changed) {
                    blockedPeers.clear();
                    blockedPeers.addAll(next);
                }
                serverTotalCount = Math.max(next.size(), totalCount);
                lastFullSyncElapsedMs = SystemClock.elapsedRealtime();
            } else {
                for (int i = 0, n = slice.size(); i < n; i++) {
                    TLRPC.TL_peerBlocked item = slice.get(i);
                    if (item != null && item.peer_id != null) {
                        long peerId = MessageObject.getPeerId(item.peer_id);
                        if (peerId != 0 && blockedPeers.add(peerId)) {
                            changed = true;
                        }
                    }
                }
                if (totalCount >= 0) {
                    serverTotalCount = Math.max(blockedPeers.size(), totalCount);
                }
            }
        }
        if (changed) {
            saveCacheAsync();
            postUpdatedNotification();
        }
        if (!endReached && MirrlyConfig.isHideBlockedUsers()) {
            syncFullBlockedList(false);
        }
    }

    public void onCleanup() {
        synchronized (this) {
            blockedPeers.clear();
            revealedReplyKeys.clear();
            pendingDelta.clear();
            syncing = false;
            lastFullSyncElapsedMs = 0L;
            serverTotalCount = -1;
            cacheLoaded = false;
        }
        Utilities.globalQueue.postRunnable(() -> {
            Context context = ApplicationLoader.applicationContext;
            if (context == null) {
                return;
            }
            try {
                context.getSharedPreferences(PREFS_PREFIX + currentAccount, Activity.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .apply();
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    // -------------------------------------------------------------------------
    // Lock-free query predicates (safe on UI, storageQueue, notificationsQueue)
    // -------------------------------------------------------------------------

    public static boolean isSafeSystemOrSelfPeer(int account, long peerId) {
        if (peerId == 0L || peerId == TELEGRAM_SERVICE_UID) {
            return true;
        }
        if (UserConfig.isValidAccount(account)) {
            long selfId = UserConfig.getInstance(account).getClientUserId();
            if (selfId != 0L && peerId == selfId) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPeerBlocked(int account, long peerId) {
        if (peerId == 0L || !UserConfig.isValidAccount(account) || isSafeSystemOrSelfPeer(account, peerId)) {
            return false;
        }
        MirrlyBlockedUsersController controller = getInstance(account);
        controller.ensureCacheLoaded();
        return controller.blockedPeers.contains(peerId);
    }

    public static boolean shouldHidePeer(int account, long peerId) {
        return MirrlyConfig.isHideBlockedUsers() && isPeerBlocked(account, peerId);
    }

    public static boolean shouldHideSearchObject(int account, @Nullable Object obj) {
        if (!MirrlyConfig.isHideBlockedUsers() || !MirrlyConfig.isHideBlockedInSearch() || obj == null) {
            return false;
        }
        return shouldHideObject(account, obj);
    }

    public static boolean shouldHideObject(int account, @Nullable Object obj) {
        if (!MirrlyConfig.isHideBlockedUsers() || obj == null) {
            return false;
        }
        if (obj instanceof TLRPC.User) {
            return isPeerBlocked(account, ((TLRPC.User) obj).id);
        }
        if (obj instanceof TLRPC.Chat) {
            return isPeerBlocked(account, -((TLRPC.Chat) obj).id);
        }
        if (obj instanceof TLRPC.EncryptedChat) {
            return isPeerBlocked(account, ((TLRPC.EncryptedChat) obj).user_id);
        }
        if (obj instanceof TLRPC.Peer) {
            return isPeerBlocked(account, DialogObject.getPeerDialogId((TLRPC.Peer) obj));
        }
        if (obj instanceof MessageObject) {
            return shouldHideMessage(account, (MessageObject) obj);
        }
        if (obj instanceof TLRPC.Message) {
            return shouldHideMessage(account, (TLRPC.Message) obj);
        }
        return false;
    }

    public static boolean shouldHideDialog(int account, long dialogId) {
        if (!MirrlyConfig.isHideBlockedUsers() || !MirrlyConfig.isHideBlockedDialogs() || dialogId == 0L) {
            return false;
        }
        if (DialogObject.isEncryptedDialog(dialogId)) {
            TLRPC.EncryptedChat encryptedChat = MessagesController.getInstance(account)
                    .getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
            return encryptedChat != null && isPeerBlocked(account, encryptedChat.user_id);
        }
        return isPeerBlocked(account, dialogId);
    }

    public static long resolveAuthorPeerId(@Nullable TLRPC.Message msg) {
        if (msg == null) {
            return 0L;
        }
        if (msg.from_id != null) {
            long fromPeer = DialogObject.getPeerDialogId(msg.from_id);
            if (fromPeer != 0L) {
                return fromPeer;
            }
        }
        if (!msg.out && msg.peer_id instanceof TLRPC.TL_peerUser && msg.peer_id.user_id != 0L) {
            return msg.peer_id.user_id;
        }
        return 0L;
    }

    public static boolean shouldHideMessage(int account, @Nullable MessageObject messageObject) {
        if (!MirrlyConfig.isHideBlockedUsers() || messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.isDateObject || messageObject.isSponsored()) {
            return false;
        }
        if (shouldHideMessage(account, messageObject.messageOwner)) {
            return true;
        }
        if (MirrlyConfig.getHideBlockedRepliesMode() == MirrlyConfig.BLOCKED_REPLIES_HIDE_WHOLE) {
            long selfId = UserConfig.getInstance(account).getClientUserId();
            if (selfId == 0L || messageObject.getDialogId() != selfId) {
                if (isReplyTargetBlocked(account, messageObject)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean shouldHideMessage(int account, @Nullable TLRPC.Message msg) {
        if (!MirrlyConfig.isHideBlockedUsers() || msg == null || !UserConfig.isValidAccount(account)) {
            return false;
        }
        if (msg.out) {
            return false;
        }
        long selfId = UserConfig.getInstance(account).getClientUserId();
        long dialogId = MessageObject.getDialogId(msg);
        if (selfId != 0L && dialogId == selfId) {
            return false;
        }

        long authorId = resolveAuthorPeerId(msg);
        if (authorId != 0L && isPeerBlocked(account, authorId)) {
            return true;
        }

        if (MirrlyConfig.isHideBlockedServiceActions()) {
            if (msg.action instanceof TLRPC.TL_messageActionChatAddUser) {
                TLRPC.TL_messageActionChatAddUser addAction = (TLRPC.TL_messageActionChatAddUser) msg.action;
                if (addAction.users != null) {
                    for (int i = 0, n = addAction.users.size(); i < n; i++) {
                        Long addedUid = addAction.users.get(i);
                        if (addedUid != null && isPeerBlocked(account, addedUid)) {
                            return true;
                        }
                    }
                }
            } else if (msg.action instanceof TLRPC.TL_messageActionChatDeleteUser) {
                if (isPeerBlocked(account, msg.action.user_id)) {
                    return true;
                }
            }
        }

        if (MirrlyConfig.isHideBlockedRepliesForwards()) {
            if (msg.fwd_from != null && msg.fwd_from.from_id != null) {
                long fwdAuthorId = DialogObject.getPeerDialogId(msg.fwd_from.from_id);
                if (fwdAuthorId != 0L && isPeerBlocked(account, fwdAuthorId)) {
                    return true;
                }
            }
            if (msg.media instanceof TLRPC.TL_messageMediaStory && msg.media.peer != null) {
                long storyPeerId = DialogObject.getPeerDialogId(msg.media.peer);
                if (storyPeerId != 0L && isPeerBlocked(account, storyPeerId)) {
                    return true;
                }
            }
            if (MirrlyConfig.getHideBlockedRepliesMode() == MirrlyConfig.BLOCKED_REPLIES_HIDE_WHOLE
                    && msg.reply_to != null && msg.reply_to.reply_from != null && msg.reply_to.reply_from.from_id != null) {
                long replyAuthorId = DialogObject.getPeerDialogId(msg.reply_to.reply_from.from_id);
                if (replyAuthorId != 0L && isPeerBlocked(account, replyAuthorId)) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean isReplyTargetBlocked(int account, @Nullable MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null || !UserConfig.isValidAccount(account)) {
            return false;
        }
        if (messageObject.replyMessageObject != null && shouldHideMessage(account, messageObject.replyMessageObject)) {
            return true;
        }
        TLRPC.MessageReplyHeader replyTo = messageObject.messageOwner.reply_to;
        if (replyTo != null) {
            if (replyTo.reply_from != null && replyTo.reply_from.from_id != null) {
                long replyAuthorId = DialogObject.getPeerDialogId(replyTo.reply_from.from_id);
                if (replyAuthorId != 0L && isPeerBlocked(account, replyAuthorId)) {
                    return true;
                }
            }
            if (replyTo.story_id != 0 && replyTo.peer != null) {
                long storyPeerId = DialogObject.getPeerDialogId(replyTo.peer);
                if (storyPeerId != 0L && isPeerBlocked(account, storyPeerId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String buildRevealKey(long dialogId, int msgId) {
        return dialogId + ":" + msgId;
    }

    public static boolean revealMaskedReplyOnce(int account, @Nullable MessageObject messageObject) {
        if (messageObject == null || !shouldMaskReply(account, messageObject)) {
            return false;
        }
        getInstance(account).revealedReplyKeys.add(buildRevealKey(messageObject.getDialogId(), messageObject.getId()));
        return true;
    }

    public static boolean shouldMaskReply(int account, @Nullable MessageObject messageObject) {
        if (!MirrlyConfig.isHideBlockedUsers()
                || MirrlyConfig.getHideBlockedRepliesMode() != MirrlyConfig.BLOCKED_REPLIES_MASK
                || messageObject == null || messageObject.messageOwner == null
                || !UserConfig.isValidAccount(account)) {
            return false;
        }
        long selfId = UserConfig.getInstance(account).getClientUserId();
        if (selfId != 0L && messageObject.getDialogId() == selfId) {
            return false;
        }
        if (getInstance(account).revealedReplyKeys.contains(buildRevealKey(messageObject.getDialogId(), messageObject.getId()))) {
            return false;
        }
        return isReplyTargetBlocked(account, messageObject);
    }
}
