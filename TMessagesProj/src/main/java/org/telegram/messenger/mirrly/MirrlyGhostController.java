package org.telegram.messenger.mirrly;

import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_phone;
import org.telegram.tgnet.tl.TL_stories;

import java.io.File;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Central runtime coordinator for MirrlyGram Ghost Mode.
 * Manages:
 * - Master toggle & per-option transitions across global/per-account scopes
 * - Presence hiding (TL_account.updateStatus) and event-driven debounced auto-offline
 *   with multi-client anti-blink backoff and zero background Doze polling
 * - Typing/upload activity suppression (TL_messages_setTyping / TL_messages_setEncryptedTyping)
 * - Thread-safe request-scoped read permits for Modules 3-5
 */
public final class MirrlyGhostController {

    private static final int MAX_PERMITTED_REQUESTS = 128;
    private static final long PERMIT_TTL_MS = 15_000L;

    private static final long AUTO_OFFLINE_AFTER_ACTION_DELAY_MS = 2_500L;
    private static final long AUTO_OFFLINE_IMMEDIATE_DELAY_MS = 350L;
    private static final long AUTO_OFFLINE_MIN_INTERVAL_MS = 2_000L;
    private static final long EXTERNAL_BLINK_WINDOW_MS = 20_000L;
    private static final int EXTERNAL_BLINK_BURST_LIMIT = 3;
    private static final long EXTERNAL_BLINK_BACKOFF_MS = 15_000L;

    private static final Object PERMIT_LOCK = new Object();
    private static final IdentityHashMap<TLObject, Long> PERMITTED_READ_REQUESTS = new IdentityHashMap<>();

    private static final ThreadLocal<Integer> THREAD_READ_PERMIT_DEPTH = new ThreadLocal<>();

    private static final Object AUTO_OFFLINE_LOCK = new Object();
    private static final AutoOfflineSlot[] AUTO_OFFLINE_SLOTS = new AutoOfflineSlot[UserConfig.MAX_ACCOUNT_COUNT];

    // Module 6: Stories Stealth & Warning Session State
    private static final boolean[] TEMPORARY_STORY_STEALTH = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static final boolean[] TEMPORARY_STORY_REVEAL = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static final boolean[] STORY_BYPASS_ONCE = new boolean[UserConfig.MAX_ACCOUNT_COUNT];

    public static final int TOGGLE_RESULT_ENABLED = 1;
    public static final int TOGGLE_RESULT_DISABLED = 0;
    public static final int TOGGLE_RESULT_ALL_LOCKED = -1;

    private static final class AutoOfflineSlot {
        Runnable pendingTask;
        long lastSentElapsedMs;
        long externalWindowStartMs;
        int externalTriggerCount;
        long externalBackoffUntilMs;
    }

    private MirrlyGhostController() {
    }

    // -------------------------------------------------------------------------
    // Master toggle, option toggle & reset entry points
    // -------------------------------------------------------------------------

    public static boolean isGhostModeActive(int account) {
        return MirrlyGhostConfig.isGhostModeActive(account);
    }

    public static int toggleMasterGhost(int account) {
        MirrlyGhostConfig.GhostProfile profile = MirrlyGhostConfig.getProfile(account);
        if (profile.areAllCoreOptionsLocked()) {
            return TOGGLE_RESULT_ALL_LOCKED;
        }
        boolean target = !profile.isMasterGhostActive();
        return setMasterGhost(account, target);
    }

    public static int setMasterGhost(int account, boolean enabled) {
        String scope = MirrlyGhostConfig.resolveEffectiveScopeKey(account);
        return setMasterGhostForScope(scope, account, enabled);
    }

    public static int setMasterGhostForScope(@NonNull String scope, int notifyAccount, boolean enabled) {
        MirrlyGhostConfig.GhostProfile current = MirrlyGhostConfig.getProfileByScopeKey(scope);
        if (current.areAllCoreOptionsLocked()) {
            return TOGGLE_RESULT_ALL_LOCKED;
        }
        MirrlyGhostConfig.setMasterGhostForScope(scope, notifyAccount, enabled);
        applyPresenceSideEffectsForScope(scope, notifyAccount);
        return enabled ? TOGGLE_RESULT_ENABLED : TOGGLE_RESULT_DISABLED;
    }

    public static boolean setOptionForScope(@NonNull String scope, int notifyAccount, int option, boolean enabled) {
        boolean changed = MirrlyGhostConfig.setOptionForScope(scope, notifyAccount, option, enabled);
        if (changed && (option == MirrlyGhostConfig.OPTION_DONT_SEND_ONLINE
                || option == MirrlyGhostConfig.OPTION_SEND_OFFLINE_AFTER_ONLINE)) {
            applyPresenceSideEffectsForScope(scope, notifyAccount);
        }
        return changed;
    }

    public static boolean resetScopeToDefaults(@NonNull String scope, int notifyAccount) {
        boolean changed = MirrlyGhostConfig.resetScopeToDefaults(scope, notifyAccount);
        if (changed) {
            applyPresenceSideEffectsForScope(scope, notifyAccount);
        }
        return changed;
    }

    public static void onScopeModeChanged(int referenceAccount) {
        List<Integer> accounts = getActiveAccounts();
        for (int acc : accounts) {
            applyPresenceSideEffectsForAccount(acc);
        }
    }

    private static void applyPresenceSideEffectsForScope(@NonNull String scope, int notifyAccount) {
        if (MirrlyGhostConfig.getGlobalScopeKey().equals(scope) && MirrlyGhostConfig.isUseGlobalProfile()) {
            for (int acc : getActiveAccounts()) {
                applyPresenceSideEffectsForAccount(acc);
            }
        } else if (UserConfig.isValidAccount(notifyAccount) && UserConfig.getInstance(notifyAccount).isClientActivated()) {
            applyPresenceSideEffectsForAccount(notifyAccount);
        }
    }

    private static void applyPresenceSideEffectsForAccount(int account) {
        if (!UserConfig.isValidAccount(account) || !UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        MirrlyGhostConfig.GhostProfile profile = MirrlyGhostConfig.getProfile(account);
        MessagesController.getInstance(account).onMirrlyOnlineGhostChanged(profile.dontSendOnline);
        if (profile.dontSendOnline || profile.sendOfflineAfterOnline) {
            scheduleAutoOfflineInternal(account, AUTO_OFFLINE_IMMEDIATE_DELAY_MS, true, false);
        } else {
            cancelPendingAutoOffline(account);
        }
    }

    // -------------------------------------------------------------------------
    // Module 2: Presence hiding (dontSendOnline) & event-driven Auto-Offline
    // -------------------------------------------------------------------------

    public static boolean shouldRewriteStatusToOffline(int account, @Nullable TL_account.updateStatus req) {
        return req != null && !req.offline && MirrlyGhostConfig.isDontSendOnline(account);
    }

    /**
     * Returns true if the given outgoing request causes Telegram servers to implicitly
     * transition the account into an online state (excluding scheduled sends).
     */
    public static boolean shouldTriggerAutoOfflineAfterRequest(int account, @Nullable TLObject request) {
        if (request == null || !MirrlyGhostConfig.isSendOfflineAfterOnline(account)) {
            return false;
        }
        if (request instanceof TLRPC.TL_messages_sendMessage) {
            return ((TLRPC.TL_messages_sendMessage) request).schedule_date == 0;
        }
        if (request instanceof TLRPC.TL_messages_sendMedia) {
            return ((TLRPC.TL_messages_sendMedia) request).schedule_date == 0;
        }
        if (request instanceof TLRPC.TL_messages_sendMultiMedia) {
            return ((TLRPC.TL_messages_sendMultiMedia) request).schedule_date == 0;
        }
        if (request instanceof TLRPC.TL_messages_forwardMessages) {
            return ((TLRPC.TL_messages_forwardMessages) request).schedule_date == 0;
        }
        if (request instanceof TLRPC.TL_messages_sendInlineBotResult) {
            return ((TLRPC.TL_messages_sendInlineBotResult) request).schedule_date == 0;
        }
        return request instanceof TLRPC.TL_messages_editMessage
                || request instanceof TLRPC.TL_messages_setTyping
                || request instanceof TLRPC.TL_messages_setEncryptedTyping
                || request instanceof TLRPC.TL_messages_saveDraft
                || request instanceof TLRPC.TL_messages_sendReaction
                || request instanceof TLRPC.TL_messages_sendPaidReaction
                || request instanceof TLRPC.TL_messages_sendVote
                || request instanceof TLRPC.TL_messages_getBotCallbackAnswer
                || request instanceof TLRPC.TL_messages_toggleTodoCompleted
                || request instanceof TLRPC.TL_messages_sendScreenshotNotification
                || request instanceof TLRPC.TL_messages_transcribeAudio
                || request instanceof TLRPC.TL_messages_deleteMessages
                || request instanceof TLRPC.TL_messages_deleteHistory
                || request instanceof TLRPC.TL_messages_updatePinnedMessage
                || request instanceof TLRPC.TL_messages_sendQuickReplyMessages
                || request instanceof TLRPC.TL_messages_sendEncrypted
                || request instanceof TLRPC.TL_messages_sendEncryptedFile
                || request instanceof TLRPC.TL_messages_sendEncryptedMultiMedia
                || request instanceof TLRPC.TL_messages_sendEncryptedService
                || request instanceof TLRPC.TL_messages_readHistory
                || request instanceof TLRPC.TL_channels_readHistory
                || request instanceof TLRPC.TL_messages_readDiscussion
                || request instanceof TLRPC.TL_messages_readMentions
                || request instanceof TLRPC.TL_messages_readReactions
                || request instanceof TLRPC.TL_messages_readPollVotes
                || request instanceof TLRPC.TL_messages_readEncryptedHistory
                || request instanceof org.telegram.tgnet.tl.TL_phone.requestCall
                || request instanceof org.telegram.tgnet.tl.TL_phone.acceptCall
                || request instanceof TL_stories.TL_stories_readStories
                || request instanceof TL_stories.TL_stories_sendReaction;
    }

    /**
     * Called on stageQueue after an online-triggering request succeeds.
     */
    public static void onOnlineTriggeringRequestCompleted(int account) {
        if (!MirrlyGhostConfig.isSendOfflineAfterOnline(account)) {
            return;
        }
        scheduleAutoOfflineInternal(account, AUTO_OFFLINE_AFTER_ACTION_DELAY_MS, false, false);
    }

    /**
     * Called when Telegram pushes TL_updateUserStatus for our own account becoming online.
     * Only fires while the app is in foreground (to avoid Doze wakeups and fighting another
     * device while the phone is idle) and includes a multi-client anti-blink circuit breaker.
     */
    public static void onSelfUserStatusUpdate(int account, @Nullable TLRPC.UserStatus status) {
        if (!(status instanceof TLRPC.TL_userStatusOnline)) {
            return;
        }
        if (!MirrlyGhostConfig.isSendOfflineAfterOnline(account)) {
            return;
        }
        if (ApplicationLoader.mainInterfacePaused || !ApplicationLoader.isScreenOn) {
            return;
        }
        scheduleAutoOfflineInternal(account, AUTO_OFFLINE_AFTER_ACTION_DELAY_MS, false, true);
    }

    public static void cancelPendingAutoOffline(int account) {
        if (!UserConfig.isValidAccount(account)) {
            return;
        }
        synchronized (AUTO_OFFLINE_LOCK) {
            AutoOfflineSlot slot = AUTO_OFFLINE_SLOTS[account];
            if (slot != null && slot.pendingTask != null) {
                Utilities.stageQueue.cancelRunnable(slot.pendingTask);
                slot.pendingTask = null;
            }
        }
    }

    private static void scheduleAutoOfflineInternal(
            int account,
            long delayMs,
            boolean allowWhenOnlyDontSendOnline,
            boolean fromExternalStatusUpdate
    ) {
        if (!UserConfig.isValidAccount(account) || !UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        long effectiveDelay = Math.max(250L, delayMs);
        Runnable taskToSchedule;

        synchronized (AUTO_OFFLINE_LOCK) {
            AutoOfflineSlot slot = AUTO_OFFLINE_SLOTS[account];
            if (slot == null) {
                slot = new AutoOfflineSlot();
                AUTO_OFFLINE_SLOTS[account] = slot;
            }

            if (fromExternalStatusUpdate) {
                if (now < slot.externalBackoffUntilMs) {
                    return;
                }
                if (now - slot.externalWindowStartMs > EXTERNAL_BLINK_WINDOW_MS) {
                    slot.externalWindowStartMs = now;
                    slot.externalTriggerCount = 1;
                } else {
                    slot.externalTriggerCount++;
                    if (slot.externalTriggerCount > EXTERNAL_BLINK_BURST_LIMIT) {
                        // Another Telegram session is actively pushing online; pause to avoid
                        // status blinking and FLOOD_WAIT.
                        slot.externalBackoffUntilMs = now + EXTERNAL_BLINK_BACKOFF_MS;
                        slot.externalTriggerCount = 0;
                        return;
                    }
                }
            } else {
                // Local MirrlyGram action resets external blink counter.
                slot.externalTriggerCount = 0;
                slot.externalBackoffUntilMs = 0L;
            }

            long sinceLastSent = now - slot.lastSentElapsedMs;
            if (slot.lastSentElapsedMs > 0 && sinceLastSent < AUTO_OFFLINE_MIN_INTERVAL_MS) {
                effectiveDelay = Math.max(effectiveDelay, AUTO_OFFLINE_MIN_INTERVAL_MS - sinceLastSent);
            }

            if (slot.pendingTask != null) {
                Utilities.stageQueue.cancelRunnable(slot.pendingTask);
                slot.pendingTask = null;
            }

            final AutoOfflineSlot targetSlot = slot;
            taskToSchedule = new Runnable() {
                @Override
                public void run() {
                    synchronized (AUTO_OFFLINE_LOCK) {
                        if (targetSlot.pendingTask != this) {
                            return;
                        }
                        targetSlot.pendingTask = null;
                    }
                    if (!UserConfig.isValidAccount(account) || !UserConfig.getInstance(account).isClientActivated()) {
                        return;
                    }
                    boolean shouldSend = MirrlyGhostConfig.isSendOfflineAfterOnline(account)
                            || (allowWhenOnlyDontSendOnline && MirrlyGhostConfig.isDontSendOnline(account));
                    if (!shouldSend) {
                        return;
                    }
                    synchronized (AUTO_OFFLINE_LOCK) {
                        targetSlot.lastSentElapsedMs = SystemClock.elapsedRealtime();
                    }
                    TL_account.updateStatus req = new TL_account.updateStatus();
                    req.offline = true;
                    ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> {
                        if (error == null) {
                            MessagesController.getInstance(account).markMirrlyOfflineSent();
                        }
                    });
                }
            };
            slot.pendingTask = taskToSchedule;
        }

        Utilities.stageQueue.postRunnable(taskToSchedule, effectiveDelay);
    }

    // -------------------------------------------------------------------------
    // Module 2: Typing & upload progress suppression (dontSendTyping)
    // -------------------------------------------------------------------------

    /**
     * Central predicate for typing/activity suppression.
     * Module 7 layers per-dialog TypingExclusion overrides directly inside this method.
     */
    public static boolean shouldBlockTyping(int account, long dialogId) {
        return shouldBlockTyping(account, dialogId, -1);
    }

    public static boolean shouldBlockTyping(int account, long dialogId, int action) {
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        int ex = MirrlyGhostConfig.getDialogTypingExclusion(account, dialogId);
        if (ex == MirrlyGhostConfig.EXCLUSION_ALWAYS) {
            return false;
        }
        if (ex == MirrlyGhostConfig.EXCLUSION_NEVER) {
            return true;
        }
        if (MirrlyGhostConfig.isDontSendTyping(account) || MirrlyGhostConfig.isDontSendOnline(account)) {
            return true;
        }
        return isUploadOrRecordAction(action) && MirrlyGhostConfig.isDontSendUpload(account);
    }

    public static boolean isUploadOrRecordAction(int action) {
        return action == 1 || action == 3 || action == 4 || action == 5 || action == 7 || action == 8 || action == 9;
    }

    public static boolean isUploadOrRecordSendMessageAction(@Nullable TLRPC.SendMessageAction action) {
        return action instanceof TLRPC.TL_sendMessageUploadDocumentAction
                || action instanceof TLRPC.TL_sendMessageUploadPhotoAction
                || action instanceof TLRPC.TL_sendMessageUploadVideoAction
                || action instanceof TLRPC.TL_sendMessageUploadRoundAction
                || action instanceof TLRPC.TL_sendMessageUploadAudioAction
                || action instanceof TLRPC.TL_sendMessageRecordAudioAction
                || action instanceof TLRPC.TL_sendMessageRecordRoundAction;
    }

    /**
     * Preserves non-typing control actions such as TL_sendMessageStopDraftAction
     * (used to stop streaming AI bot responses in Telegram 13.2.2+).
     */
    public static boolean isSuppressibleTypingAction(@Nullable TLRPC.SendMessageAction action) {
        if (action instanceof TLRPC.TL_sendMessageStopDraftAction) {
            return false;
        }
        return true;
    }

    /**
     * Defense-in-depth interceptor for ConnectionsManager.sendRequestInternal.
     */
    public static boolean shouldInterceptTypingRequest(int account, @Nullable TLObject request) {
        if (request instanceof TLRPC.TL_messages_setTyping) {
            TLRPC.TL_messages_setTyping typing = (TLRPC.TL_messages_setTyping) request;
            if (!isSuppressibleTypingAction(typing.action)) {
                return false;
            }
            long dialogId = resolveDialogId(account, typing.peer);
            int mappedAction = isUploadOrRecordSendMessageAction(typing.action) ? 3 : 0;
            return shouldBlockTyping(account, dialogId, mappedAction);
        }
        if (request instanceof TLRPC.TL_messages_setEncryptedTyping) {
            TLRPC.TL_messages_setEncryptedTyping encTyping = (TLRPC.TL_messages_setEncryptedTyping) request;
            long dialogId = encTyping.peer != null
                    ? DialogObject.makeEncryptedDialogId(encTyping.peer.chat_id)
                    : 0L;
            return shouldBlockTyping(account, dialogId, 0);
        }
        return false;
    }

    public static boolean shouldBlockSaveDraft(int account, long dialogId) {
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        if (!MirrlyGhostConfig.isDontSaveDrafts(account)) {
            return false;
        }
        return shouldBlockTyping(account, dialogId, 0);
    }

    public static boolean shouldInterceptDraftRequest(int account, @Nullable TLObject request) {
        if (request instanceof TLRPC.TL_messages_saveDraft) {
            TLRPC.TL_messages_saveDraft draft = (TLRPC.TL_messages_saveDraft) request;
            long dialogId = resolveDialogId(account, draft.peer);
            return shouldBlockSaveDraft(account, dialogId);
        }
        return false;
    }

    public static long resolveDialogId(int account, @Nullable TLRPC.InputPeer peer) {
        if (peer == null) {
            return 0L;
        }
        if (peer instanceof TLRPC.TL_inputPeerSelf) {
            return UserConfig.isValidAccount(account) ? UserConfig.getInstance(account).getClientUserId() : 0L;
        }
        if (peer.channel_id != 0) {
            return -peer.channel_id;
        }
        if (peer.chat_id != 0) {
            return -peer.chat_id;
        }
        return peer.user_id;
    }

    public static long resolveDialogId(@Nullable TLRPC.InputChannel channel) {
        return channel != null && channel.channel_id != 0 ? -channel.channel_id : 0L;
    }

    // -------------------------------------------------------------------------
    // Module 3: Read receipts suppression (dontReadMessages) & views suppression
    // -------------------------------------------------------------------------

    public static boolean shouldBlockReadHistory(int account, long dialogId) {
        if (isThreadReadPermitActive()) {
            return false;
        }
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        int ex = MirrlyGhostConfig.getDialogReadExclusion(account, dialogId);
        if (ex == MirrlyGhostConfig.EXCLUSION_ALWAYS) {
            return false;
        }
        if (ex == MirrlyGhostConfig.EXCLUSION_NEVER) {
            return true;
        }
        return MirrlyGhostConfig.isDontReadMessages(account);
    }

    public static boolean shouldBlockReadMessageContents(int account, long dialogId) {
        if (isThreadReadPermitActive()) {
            return false;
        }
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        int ex = MirrlyGhostConfig.getDialogReadExclusion(account, dialogId);
        if (ex == MirrlyGhostConfig.EXCLUSION_ALWAYS) {
            return false;
        }
        if (ex == MirrlyGhostConfig.EXCLUSION_NEVER) {
            return true;
        }
        return MirrlyGhostConfig.isDontReadMessages(account);
    }

    public static boolean shouldBlockSecretChatRead(int account, long dialogId) {
        if (isThreadReadPermitActive()) {
            return false;
        }
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        int ex = MirrlyGhostConfig.getDialogReadExclusion(account, dialogId);
        if (ex == MirrlyGhostConfig.EXCLUSION_ALWAYS) {
            return false;
        }
        if (ex == MirrlyGhostConfig.EXCLUSION_NEVER) {
            return true;
        }
        return MirrlyGhostConfig.isDontReadMessages(account);
    }

    public static boolean shouldSuppressViewsIncrement(int account, long dialogId) {
        if (isThreadReadPermitActive()) {
            return false;
        }
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        int ex = MirrlyGhostConfig.getDialogReadExclusion(account, dialogId);
        if (ex == MirrlyGhostConfig.EXCLUSION_ALWAYS) {
            return false;
        }
        if (ex == MirrlyGhostConfig.EXCLUSION_NEVER) {
            return true;
        }
        return MirrlyGhostConfig.isDontReadMessages(account);
    }

    // -------------------------------------------------------------------------
    // Module 6: Stories invisible viewing & temporary stealth controls
    // -------------------------------------------------------------------------

    public static boolean shouldBlockStoryRead(int account) {
        if (isThreadReadPermitActive()) {
            return false;
        }
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        if (TEMPORARY_STORY_REVEAL[account]) {
            return false;
        }
        if (TEMPORARY_STORY_STEALTH[account]) {
            return true;
        }
        return MirrlyGhostConfig.isDontReadStories(account);
    }

    public static boolean isTemporaryStoryStealthActive(int account) {
        return UserConfig.isValidAccount(account) && TEMPORARY_STORY_STEALTH[account];
    }

    public static void setTemporaryStoryStealthActive(int account, boolean active) {
        if (UserConfig.isValidAccount(account)) {
            TEMPORARY_STORY_STEALTH[account] = active;
            if (active) {
                TEMPORARY_STORY_REVEAL[account] = false;
            }
        }
    }

    public static boolean isStoryBypassOnce(int account) {
        return UserConfig.isValidAccount(account) && STORY_BYPASS_ONCE[account];
    }

    public static void setStoryBypassOnce(int account, boolean bypass) {
        if (UserConfig.isValidAccount(account)) {
            STORY_BYPASS_ONCE[account] = bypass;
        }
    }

    public static boolean toggleStoryStealth(int account) {
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        boolean currentlyBlocked = shouldBlockStoryRead(account);
        boolean nextBlocked = !currentlyBlocked;
        if (nextBlocked) {
            TEMPORARY_STORY_REVEAL[account] = false;
            TEMPORARY_STORY_STEALTH[account] = true;
        } else {
            TEMPORARY_STORY_STEALTH[account] = false;
            TEMPORARY_STORY_REVEAL[account] = true;
        }
        return nextBlocked;
    }

    public static void resetStoryStealthSession(int account) {
        if (UserConfig.isValidAccount(account)) {
            TEMPORARY_STORY_STEALTH[account] = false;
            TEMPORARY_STORY_REVEAL[account] = false;
            STORY_BYPASS_ONCE[account] = false;
        }
    }

    public static boolean isReadRequest(@Nullable TLObject request) {
        return request instanceof TLRPC.TL_messages_readHistory
                || request instanceof TLRPC.TL_channels_readHistory
                || request instanceof TLRPC.TL_messages_readDiscussion
                || request instanceof TLRPC.TL_messages_readSavedHistory
                || request instanceof TLRPC.TL_messages_readEncryptedHistory
                || request instanceof TLRPC.TL_messages_readMessageContents
                || request instanceof TLRPC.TL_channels_readMessageContents
                || request instanceof TLRPC.TL_messages_readMentions
                || request instanceof TLRPC.TL_messages_readReactions
                || request instanceof TLRPC.TL_messages_readPollVotes
                || request instanceof TL_stories.TL_stories_readStories
                || request instanceof TL_stories.TL_stories_incrementStoryViews;
    }

    public static boolean shouldInterceptReadRequest(int account, @Nullable TLObject request) {
        if (!isReadRequest(request)) {
            return false;
        }
        if (consumeReadPermit(request)) {
            return false;
        }
        if (request instanceof TL_stories.TL_stories_readStories
                || request instanceof TL_stories.TL_stories_incrementStoryViews) {
            return shouldBlockStoryRead(account);
        }
        long dialogId = 0L;
        if (request instanceof TLRPC.TL_messages_readHistory) {
            dialogId = resolveDialogId(account, ((TLRPC.TL_messages_readHistory) request).peer);
        } else if (request instanceof TLRPC.TL_channels_readHistory) {
            dialogId = resolveDialogId(((TLRPC.TL_channels_readHistory) request).channel);
        } else if (request instanceof TLRPC.TL_messages_readDiscussion) {
            dialogId = resolveDialogId(account, ((TLRPC.TL_messages_readDiscussion) request).peer);
        } else if (request instanceof TLRPC.TL_messages_readSavedHistory) {
            dialogId = resolveDialogId(account, ((TLRPC.TL_messages_readSavedHistory) request).parent_peer);
        } else if (request instanceof TLRPC.TL_messages_readEncryptedHistory) {
            TLRPC.TL_messages_readEncryptedHistory enc = (TLRPC.TL_messages_readEncryptedHistory) request;
            dialogId = enc.peer != null ? DialogObject.makeEncryptedDialogId(enc.peer.chat_id) : 0L;
        } else if (request instanceof TLRPC.TL_channels_readMessageContents) {
            dialogId = resolveDialogId(((TLRPC.TL_channels_readMessageContents) request).channel);
            return shouldBlockReadMessageContents(account, dialogId);
        } else if (request instanceof TLRPC.TL_messages_readMessageContents) {
            return shouldBlockReadMessageContents(account, 0L);
        } else if (request instanceof TLRPC.TL_messages_readMentions) {
            dialogId = resolveDialogId(account, ((TLRPC.TL_messages_readMentions) request).peer);
        } else if (request instanceof TLRPC.TL_messages_readReactions) {
            dialogId = resolveDialogId(account, ((TLRPC.TL_messages_readReactions) request).peer);
        } else if (request instanceof TLRPC.TL_messages_readPollVotes) {
            dialogId = resolveDialogId(account, ((TLRPC.TL_messages_readPollVotes) request).peer);
        }
        return shouldBlockReadHistory(account, dialogId);
    }

    // -------------------------------------------------------------------------
    // Thread-safe scoped read permits (for explicit Read Until / Read on Server /
    // Read on Interact flows in Modules 3-5 without global counter races)
    // -------------------------------------------------------------------------

    public static void permitReadRequest(@Nullable TLObject request) {
        if (request == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (PERMIT_LOCK) {
            pruneExpiredPermitsLocked(now);
            if (PERMITTED_READ_REQUESTS.size() >= MAX_PERMITTED_REQUESTS) {
                PERMITTED_READ_REQUESTS.clear();
            }
            PERMITTED_READ_REQUESTS.put(request, now);
        }
    }

    public static void propagateThreadReadPermitIfActive(@Nullable TLObject request) {
        if (request == null) {
            return;
        }
        if (isThreadReadPermitActive()) {
            permitReadRequest(request);
        }
    }

    public static boolean consumeReadPermit(@Nullable TLObject request) {
        if (isThreadReadPermitActive()) {
            if (request != null) {
                synchronized (PERMIT_LOCK) {
                    PERMITTED_READ_REQUESTS.remove(request);
                }
            }
            return true;
        }
        if (request == null) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (PERMIT_LOCK) {
            Long grantedAt = PERMITTED_READ_REQUESTS.remove(request);
            if (!PERMITTED_READ_REQUESTS.isEmpty()) {
                pruneExpiredPermitsLocked(now);
            }
            return grantedAt != null && (now - grantedAt) <= PERMIT_TTL_MS;
        }
    }

    private static void pruneExpiredPermitsLocked(long now) {
        Iterator<Map.Entry<TLObject, Long>> it = PERMITTED_READ_REQUESTS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<TLObject, Long> entry = it.next();
            Long ts = entry.getValue();
            if (ts == null || (now - ts) > PERMIT_TTL_MS) {
                it.remove();
            }
        }
    }

    public static boolean isThreadReadPermitActive() {
        Integer depth = THREAD_READ_PERMIT_DEPTH.get();
        return depth != null && depth > 0;
    }

    public static void runWithReadPermit(@NonNull Runnable action) {
        Integer prev = THREAD_READ_PERMIT_DEPTH.get();
        int nextDepth = (prev != null ? prev : 0) + 1;
        THREAD_READ_PERMIT_DEPTH.set(nextDepth);
        try {
            action.run();
        } finally {
            if (nextDepth <= 1) {
                THREAD_READ_PERMIT_DEPTH.remove();
            } else {
                THREAD_READ_PERMIT_DEPTH.set(nextDepth - 1);
            }
        }
    }

    private static final class DialogReadPermit {
        final int account;
        final long dialogId;
        final int maxId;
        final boolean allowMultiple;
        final long grantedAtElapsedMs;

        DialogReadPermit(int account, long dialogId, int maxId, boolean allowMultiple, long grantedAtElapsedMs) {
            this.account = account;
            this.dialogId = dialogId;
            this.maxId = maxId;
            this.allowMultiple = allowMultiple;
            this.grantedAtElapsedMs = grantedAtElapsedMs;
        }
    }

    private static final ArrayList<DialogReadPermit> DIALOG_READ_PERMITS = new ArrayList<>();
    private static final ArrayList<DialogReadPermit> DIALOG_LOCAL_READ_PERMITS = new ArrayList<>();

    public static void grantDialogReadPermit(int account, long dialogId, int maxId) {
        grantDialogReadPermit(account, dialogId, maxId, false);
    }

    public static void grantDialogReadPermit(int account, long dialogId, int maxId, boolean allowMultiple) {
        long now = SystemClock.elapsedRealtime();
        synchronized (PERMIT_LOCK) {
            pruneExpiredDialogPermitsLocked(DIALOG_READ_PERMITS, now);
            DIALOG_READ_PERMITS.add(new DialogReadPermit(account, dialogId, maxId, allowMultiple, now));
        }
    }

    public static void grantLocalReadPermit(int account, long dialogId) {
        long now = SystemClock.elapsedRealtime();
        synchronized (PERMIT_LOCK) {
            pruneExpiredDialogPermitsLocked(DIALOG_LOCAL_READ_PERMITS, now);
            DIALOG_LOCAL_READ_PERMITS.add(new DialogReadPermit(account, dialogId, 0, true, now));
        }
    }

    public static boolean consumeDialogReadPermit(int account, long dialogId, int maxId) {
        if (isThreadReadPermitActive()) {
            return true;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (PERMIT_LOCK) {
            Iterator<DialogReadPermit> it = DIALOG_READ_PERMITS.iterator();
            while (it.hasNext()) {
                DialogReadPermit permit = it.next();
                if ((now - permit.grantedAtElapsedMs) > PERMIT_TTL_MS) {
                    it.remove();
                    continue;
                }
                if (permit.account == account && permit.dialogId == dialogId && (permit.maxId <= 0 || maxId <= permit.maxId)) {
                    if (!permit.allowMultiple) {
                        it.remove();
                    }
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean shouldKeepLocalUnread(int account, long dialogId) {
        if (isThreadReadPermitActive()) {
            return false;
        }
        if (!UserConfig.isValidAccount(account)) {
            return false;
        }
        if (!MirrlyGhostConfig.isKeepLocalUnread(account) || !shouldBlockReadHistory(account, dialogId)) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (PERMIT_LOCK) {
            Iterator<DialogReadPermit> it = DIALOG_LOCAL_READ_PERMITS.iterator();
            while (it.hasNext()) {
                DialogReadPermit permit = it.next();
                if ((now - permit.grantedAtElapsedMs) > PERMIT_TTL_MS) {
                    it.remove();
                    continue;
                }
                if (permit.account == account && permit.dialogId == dialogId) {
                    return false;
                }
            }
        }
        return true;
    }

    public static boolean hasServerUnreadMessages(int account, long dialogId) {
        if (!UserConfig.isValidAccount(account) || dialogId == 0) {
            return false;
        }
        MessagesController mc = MessagesController.getInstance(account);
        TLRPC.Dialog dialog = mc.dialogs_dict.get(dialogId);
        if (dialog == null) {
            return false;
        }
        if (dialog.unread_count > 0 || dialog.unread_mark) {
            return true;
        }
        if (dialog.top_message > 0 && dialog.read_inbox_max_id < dialog.top_message) {
            ArrayList<org.telegram.messenger.MessageObject> msgs = mc.dialogMessage.get(dialogId);
            if (msgs != null && !msgs.isEmpty()) {
                org.telegram.messenger.MessageObject last = msgs.get(0);
                if (last != null && !last.isOut() && last.getId() > dialog.read_inbox_max_id) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void pruneExpiredDialogPermitsLocked(ArrayList<DialogReadPermit> list, long now) {
        Iterator<DialogReadPermit> it = list.iterator();
        while (it.hasNext()) {
            DialogReadPermit permit = it.next();
            if ((now - permit.grantedAtElapsedMs) > PERMIT_TTL_MS) {
                it.remove();
            }
        }
    }

    // -------------------------------------------------------------------------
    // Module 4: Manual read actions (Read Until, LRead, SRead)
    // -------------------------------------------------------------------------

    public static void sendServerReadUntil(int account, long dialogId, int maxId, int date, long threadId) {
        if (!UserConfig.isValidAccount(account) || maxId <= 0) {
            return;
        }
        MirrlyGhostReadStateStore.onServerHistoryReadSynced(account, dialogId, maxId, threadId);
        grantLocalReadPermit(account, dialogId);
        grantDialogReadPermit(account, dialogId, maxId, threadId != 0);
        MessagesController mc = MessagesController.getInstance(account);
        int readDate = date > 0 ? date : (int) (System.currentTimeMillis() / 1000);
        mc.markDialogAsRead(dialogId, maxId, maxId, readDate, false, threadId, 0, true, 0);
    }

    public static void sendServerRead(int account, long dialogId) {
        if (!UserConfig.isValidAccount(account) || dialogId == 0) {
            return;
        }
        MessagesController mc = MessagesController.getInstance(account);
        TLRPC.Dialog dialog = mc.dialogs_dict.get(dialogId);
        if (dialog != null && (dialog.top_message > 0 || (DialogObject.isEncryptedDialog(dialogId) && dialog.last_message_date > 0))) {
            executeServerRead(account, dialogId, dialog.top_message, dialog.last_message_date);
            return;
        }
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> {
            int[] resolved = new int[2];
            MessagesStorage.getInstance(account).getLatestDialogMessageIdAndDateSync(dialogId, resolved);
            AndroidUtilities.runOnUIThread(() -> {
                if (resolved[0] != 0 || resolved[1] > 0) {
                    executeServerRead(account, dialogId, resolved[0], resolved[1]);
                } else {
                    sendFallbackServerReadZero(account, dialogId);
                }
            });
        });
    }

    private static void executeServerRead(int account, long dialogId, int topMessage, int maxDate) {
        MessagesController mc = MessagesController.getInstance(account);
        int resolvedDate = maxDate > 0 ? maxDate : (int) (System.currentTimeMillis() / 1000);
        MirrlyGhostReadStateStore.onServerHistoryReadSynced(account, dialogId, topMessage, 0L);
        MirrlyGhostReadStateStore.onServerReactionsSynced(account, dialogId, 0L);
        grantLocalReadPermit(account, dialogId);
        grantDialogReadPermit(account, dialogId, topMessage > 0 ? topMessage : 0, true);
        runWithReadPermit(() -> {
            mc.markMentionsAsRead(dialogId, 0);
            mc.markReactionsAsRead(dialogId, 0);
            mc.markPollVotesAsRead(dialogId, 0);
            if (mc.isForum(dialogId) || mc.isMonoForumWithManageRights(dialogId)) {
                mc.markAllTopicsAsRead(dialogId);
            }
            if (topMessage != 0 || (DialogObject.isEncryptedDialog(dialogId) && resolvedDate > 0)) {
                mc.markDialogAsRead(dialogId, topMessage, topMessage, resolvedDate, false, 0, 0, true, 0);
            } else {
                sendFallbackServerReadZero(account, dialogId);
            }
        });
    }

    private static void sendFallbackServerReadZero(int account, long dialogId) {
        MessagesController mc = MessagesController.getInstance(account);
        MirrlyGhostReadStateStore.onServerHistoryReadSynced(account, dialogId, 0, 0L);
        MirrlyGhostReadStateStore.onServerReactionsSynced(account, dialogId, 0L);
        runWithReadPermit(() -> {
            mc.markMentionsAsRead(dialogId, 0);
            mc.markReactionsAsRead(dialogId, 0);
            mc.markPollVotesAsRead(dialogId, 0);
            if (!DialogObject.isEncryptedDialog(dialogId)) {
                TLRPC.InputPeer inputPeer = mc.getInputPeer(dialogId);
                TLObject req;
                if (inputPeer instanceof TLRPC.TL_inputPeerChannel) {
                    TLRPC.TL_channels_readHistory chReq = new TLRPC.TL_channels_readHistory();
                    chReq.channel = mc.getInputChannel(-dialogId);
                    chReq.max_id = 0;
                    req = chReq;
                } else {
                    TLRPC.TL_messages_readHistory msgReq = new TLRPC.TL_messages_readHistory();
                    msgReq.peer = inputPeer;
                    msgReq.max_id = 0;
                    req = msgReq;
                }
                permitReadRequest(req);
                ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> {
                    if (error == null && response instanceof TLRPC.TL_messages_affectedMessages) {
                        TLRPC.TL_messages_affectedMessages res = (TLRPC.TL_messages_affectedMessages) response;
                        mc.processNewDifferenceParams(-1, res.pts, -1, res.pts_count);
                    }
                });
            }
        });
    }

    public static void markDialogAsReadLocally(int account, long dialogId) {
        if (!UserConfig.isValidAccount(account) || dialogId == 0) {
            return;
        }
        grantLocalReadPermit(account, dialogId);
        MessagesController mc = MessagesController.getInstance(account);
        TLRPC.Dialog dialog = mc.dialogs_dict.get(dialogId);
        int topMessage = dialog != null ? dialog.top_message : Integer.MAX_VALUE;
        int maxDate = dialog != null ? dialog.last_message_date : (int) (System.currentTimeMillis() / 1000);
        mc.markMentionsAsRead(dialogId, 0);
        mc.markReactionsAsRead(dialogId, 0);
        mc.markPollVotesAsRead(dialogId, 0);
        if (mc.isForum(dialogId) || mc.isMonoForumWithManageRights(dialogId)) {
            mc.markAllTopicsAsRead(dialogId);
        }
        // Without grantDialogReadPermit, completeReadTask skips sending to server,
        // while markDialogAsRead clears badge and updates local SQLite and notifications.
        mc.markDialogAsRead(dialogId, topMessage, topMessage, maxDate, false, 0, 0, true, 0);
    }

    public static void markDialogIdsAsReadOnServer(int account, @Nullable List<Long> dialogIds) {
        if (!UserConfig.isValidAccount(account) || dialogIds == null || dialogIds.isEmpty()) {
            return;
        }
        for (int i = 0; i < dialogIds.size(); i++) {
            Long did = dialogIds.get(i);
            if (did != null && did != 0L) {
                sendServerRead(account, did);
            }
        }
    }

    public static void markDialogIdsAsReadLocally(int account, @Nullable List<Long> dialogIds) {
        if (!UserConfig.isValidAccount(account) || dialogIds == null || dialogIds.isEmpty()) {
            return;
        }
        for (int i = 0; i < dialogIds.size(); i++) {
            Long did = dialogIds.get(i);
            if (did != null && did != 0L) {
                markDialogAsReadLocally(account, did);
            }
        }
    }

    public static void markDialogsAsReadOnServer(int account, @Nullable List<TLRPC.Dialog> dialogs) {
        if (!UserConfig.isValidAccount(account) || dialogs == null || dialogs.isEmpty()) {
            return;
        }
        for (int i = 0; i < dialogs.size(); i++) {
            TLRPC.Dialog d = dialogs.get(i);
            if (d != null) {
                sendServerRead(account, d.id);
            }
        }
    }

    public static void markDialogsAsReadLocally(int account, @Nullable List<TLRPC.Dialog> dialogs) {
        if (!UserConfig.isValidAccount(account) || dialogs == null || dialogs.isEmpty()) {
            return;
        }
        for (int i = 0; i < dialogs.size(); i++) {
            TLRPC.Dialog d = dialogs.get(i);
            if (d != null) {
                markDialogAsReadLocally(account, d.id);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Multi-account helpers
    // -------------------------------------------------------------------------

    @NonNull
    public static List<Integer> getActiveAccounts() {
        ArrayList<Integer> accounts = new ArrayList<>(UserConfig.MAX_ACCOUNT_COUNT);
        for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
            if (UserConfig.getInstance(i).isClientActivated()) {
                accounts.add(i);
            }
        }
        return accounts;
    }

    public static int getActiveAccountCount() {
        int count = 0;
        for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
            if (UserConfig.getInstance(i).isClientActivated()) {
                count++;
            }
        }
        return count;
    }

    @NonNull
    public static String resolveAccountDisplayName(int account) {
        if (!UserConfig.isValidAccount(account)) {
            return LocaleController.getString(R.string.MirrlyGhostScopeGlobal);
        }
        TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
        if (user == null) {
            long uid = UserConfig.getInstance(account).getClientUserId();
            if (uid > 0) {
                user = MessagesController.getInstance(account).getUser(uid);
            }
        }
        if (user != null) {
            String fullName = UserObject.getUserName(user);
            if (!TextUtils.isEmpty(fullName)) {
                return fullName.trim();
            }
            String username = UserObject.getPublicUsername(user);
            if (!TextUtils.isEmpty(username)) {
                return "@" + username;
            }
        }
        long uid = UserConfig.getInstance(account).getClientUserId();
        return uid > 0 ? ("ID " + uid) : ("#" + (account + 1));
    }

    // -------------------------------------------------------------------------
    // Module 5: Read on Interact & Auto-Schedule
    // -------------------------------------------------------------------------

    public static void onMessageSent(int account, long dialogId) {
        if (!UserConfig.isValidAccount(account) || dialogId == 0) {
            return;
        }
        if (MirrlyGhostConfig.isReadOnSend(account) && shouldBlockReadHistory(account, dialogId)) {
            sendServerRead(account, dialogId);
        }
    }

    public static void onReactionSent(int account, long dialogId) {
        if (!UserConfig.isValidAccount(account) || dialogId == 0) {
            return;
        }
        if (MirrlyGhostConfig.isReadOnReaction(account) && shouldBlockReadHistory(account, dialogId)) {
            sendServerRead(account, dialogId);
        }
    }

    public static void onPollVoted(int account, long dialogId) {
        if (!UserConfig.isValidAccount(account) || dialogId == 0) {
            return;
        }
        if (MirrlyGhostConfig.isReadOnPoll(account) && shouldBlockReadHistory(account, dialogId)) {
            sendServerRead(account, dialogId);
        }
    }

    private static volatile long lastAutoScheduledDialogId = 0;
    private static volatile long lastAutoScheduledTime = 0;
    private static volatile int lastAutoScheduledDelaySec = 12;

    public static int calculateAutoScheduleDate(int account, long dialogId, @Nullable SendMessagesHelper.SendMessageParams params) {
        int now = ConnectionsManager.getInstance(account).getCurrentTime();
        int delay = 12;
        if (params != null) {
            if (params.videoEditedInfo != null || params.photo != null || params.document != null) {
                long size = 0;
                if (params.videoEditedInfo != null) {
                    size = params.videoEditedInfo.estimatedSize;
                } else if (params.path != null) {
                    try {
                        size = new File(params.path).length();
                    } catch (Throwable ignore) {}
                }
                delay = computeMediaDelaySeconds(size);
            }
        }
        recordAutoScheduledSend(dialogId, delay);
        return now + delay;
    }

    public static int calculateAutoScheduleDateForMedia(int account, long dialogId, @Nullable ArrayList<SendMessagesHelper.SendingMediaInfo> media) {
        int now = ConnectionsManager.getInstance(account).getCurrentTime();
        long totalSize = 0;
        if (media != null && !media.isEmpty()) {
            for (int i = 0; i < media.size(); i++) {
                SendMessagesHelper.SendingMediaInfo info = media.get(i);
                if (info == null) {
                    continue;
                }
                if (info.videoEditedInfo != null && info.videoEditedInfo.estimatedSize > 0) {
                    totalSize += info.videoEditedInfo.estimatedSize;
                } else if (info.path != null) {
                    try {
                        totalSize += new File(info.path).length();
                    } catch (Throwable ignore) {}
                }
            }
        }
        int delay = computeMediaDelaySeconds(totalSize);
        recordAutoScheduledSend(dialogId, delay);
        return now + delay;
    }

    public static int calculateAutoScheduleDateForFiles(int account, long dialogId, @Nullable ArrayList<String> paths, @Nullable ArrayList<org.telegram.messenger.MessageObject> audioMessages) {
        int now = ConnectionsManager.getInstance(account).getCurrentTime();
        long totalSize = 0;
        if (paths != null) {
            for (int i = 0; i < paths.size(); i++) {
                String p = paths.get(i);
                if (p != null) {
                    try {
                        totalSize += new File(p).length();
                    } catch (Throwable ignore) {}
                }
            }
        }
        if (audioMessages != null) {
            for (int i = 0; i < audioMessages.size(); i++) {
                org.telegram.messenger.MessageObject mo = audioMessages.get(i);
                if (mo != null && mo.messageOwner != null && mo.messageOwner.attachPath != null) {
                    try {
                        totalSize += new File(mo.messageOwner.attachPath).length();
                    } catch (Throwable ignore) {}
                }
            }
        }
        int delay = computeMediaDelaySeconds(totalSize);
        recordAutoScheduledSend(dialogId, delay);
        return now + delay;
    }

    private static int computeMediaDelaySeconds(long totalBytes) {
        if (totalBytes <= 0) {
            return 12;
        }
        double mb = totalBytes / (1024.0 * 1024.0);
        int ayuEstimate = (int) Math.ceil(mb * 4.5);
        return Math.max(8, Math.min(180, Math.max(12, ayuEstimate)));
    }

    public static void recordAutoScheduledSend(long dialogId, int delaySeconds) {
        lastAutoScheduledDialogId = dialogId;
        lastAutoScheduledTime = SystemClock.elapsedRealtime();
        lastAutoScheduledDelaySec = Math.max(6, delaySeconds);
    }

    public static boolean isRecentAutoScheduledSend(long dialogId) {
        long elapsed = SystemClock.elapsedRealtime() - lastAutoScheduledTime;
        return dialogId == lastAutoScheduledDialogId && elapsed >= 0 && elapsed <= 7000L;
    }

    public static int getLastAutoScheduledDelaySec() {
        return Math.max(12, lastAutoScheduledDelaySec);
    }

    /**
     * Queries live online status for target user across all active logged-in accounts
     * (preferring another account if exact status is visible there) without forcing
     * the current account online. Calls callback on the main thread.
     */
    public interface PeekOnlineCallback {
        void onResult(boolean exactFound, int sourceAccount, @Nullable TLRPC.User updatedUser, @Nullable String formattedStatus);
    }

    public static void peekUserOnlineAcrossAccounts(int primaryAccount, long userId, @NonNull PeekOnlineCallback callback) {
        if (!UserConfig.isValidAccount(primaryAccount) || userId <= 0) {
            AndroidUtilities.runOnUIThread(() -> callback.onResult(false, primaryAccount, null, null));
            return;
        }
        List<Integer> accounts = getActiveAccounts();
        if (accounts.isEmpty()) {
            AndroidUtilities.runOnUIThread(() -> callback.onResult(false, primaryAccount, null, null));
            return;
        }
        // Order: secondary accounts first (if any), then primary account, so we see if another session has exact visibility.
        ArrayList<Integer> ordered = new ArrayList<>(accounts.size());
        for (int acc : accounts) {
            if (acc != primaryAccount) {
                ordered.add(acc);
            }
        }
        ordered.add(primaryAccount);

        final AtomicInteger remaining = new AtomicInteger(ordered.size());
        final TLRPC.User[] bestUser = new TLRPC.User[1];
        final int[] bestAccount = new int[] { primaryAccount };
        final boolean[] bestIsExact = new boolean[1];

        for (int acc : ordered) {
            TLRPC.InputUser inputUser = MessagesController.getInstance(acc).getInputUser(userId);
            if (inputUser == null || inputUser instanceof TLRPC.TL_inputUserEmpty) {
                TLRPC.User localUser = MessagesController.getInstance(acc).getUser(userId);
                if (localUser != null) {
                    inputUser = MessagesController.getInstance(acc).getInputUser(localUser);
                }
            }
            if (inputUser == null || inputUser instanceof TLRPC.TL_inputUserEmpty) {
                if (remaining.decrementAndGet() == 0) {
                    dispatchPeekResult(primaryAccount, bestIsExact[0], bestAccount[0], bestUser[0], callback);
                }
                continue;
            }
            TLRPC.TL_users_getUsers req = new TLRPC.TL_users_getUsers();
            req.id.add(inputUser);
            ConnectionsManager.getInstance(acc).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (error == null && response instanceof Vector) {
                    Vector<?> vec = (Vector<?>) response;
                    for (int i = 0; i < vec.objects.size(); i++) {
                        Object obj = vec.objects.get(i);
                        if (obj instanceof TLRPC.User) {
                            TLRPC.User u = (TLRPC.User) obj;
                            boolean exact = hasExactOnlineStatus(u.status);
                            synchronized (bestUser) {
                                if (exact && !bestIsExact[0]) {
                                    bestIsExact[0] = true;
                                    bestUser[0] = u;
                                    bestAccount[0] = acc;
                                } else if (bestUser[0] == null && acc == primaryAccount) {
                                    bestUser[0] = u;
                                    bestAccount[0] = acc;
                                }
                            }
                        }
                    }
                }
                if (remaining.decrementAndGet() == 0) {
                    dispatchPeekResult(primaryAccount, bestIsExact[0], bestAccount[0], bestUser[0], callback);
                }
            }));
        }
    }

    public static boolean hasExactOnlineStatus(@Nullable TLRPC.UserStatus status) {
        return status instanceof TLRPC.TL_userStatusOnline
                || (status instanceof TLRPC.TL_userStatusOffline && status.expires > 10000);
    }

    private static void dispatchPeekResult(
            int primaryAccount,
            boolean exactFound,
            int sourceAccount,
            @Nullable TLRPC.User user,
            @NonNull PeekOnlineCallback callback
    ) {
        if (user == null) {
            callback.onResult(false, sourceAccount, null, null);
            return;
        }
        if (exactFound) {
            TLRPC.User existing = MessagesController.getInstance(primaryAccount).getUser(user.id);
            if (existing != null) {
                existing.status = user.status;
                ArrayList<TLRPC.User> list = new ArrayList<>(1);
                list.add(existing);
                MessagesController.getInstance(primaryAccount).putUsers(list, false);
                MessagesStorage.getInstance(primaryAccount).updateUsers(list, true, true, true);
                NotificationCenter.getInstance(primaryAccount).postNotificationName(NotificationCenter.updateInterfaces, MessagesController.UPDATE_MASK_STATUS);
            }
        }
        String formatted = LocaleController.formatUserStatus(sourceAccount, user, null, null);
        callback.onResult(exactFound, sourceAccount, user, formatted);
    }
}
