package org.telegram.messenger.mirrly;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe persistent configuration for MirrlyGram Ghost Mode.
 * Supports global (shared across accounts) and per-account profiles,
 * five core stealth toggles, and per-option lock pins that protect individual
 * flags from being modified when toggling the master Ghost Mode switch.
 */
public final class MirrlyGhostConfig {

    private static final String PREFS_NAME = "mirrly_ghost_config";
    private static final String SCOPE_GLOBAL = "global";

    private static final String KEY_USE_GLOBAL_PROFILE = "use_global_profile";
    private static final String KEY_SEEDED_PREFIX = "seeded_";

    public static final int OPTION_DONT_READ_MESSAGES = 0;
    public static final int OPTION_DONT_READ_STORIES = 1;
    public static final int OPTION_DONT_SEND_ONLINE = 2;
    public static final int OPTION_DONT_SEND_TYPING = 3;
    public static final int OPTION_SEND_OFFLINE_AFTER_ONLINE = 4;
    public static final int CORE_OPTIONS_COUNT = 5;

    public static final int SILENT_SEND_NEVER = 0;
    public static final int SILENT_SEND_IN_GHOST = 1;
    public static final int SILENT_SEND_ALWAYS = 2;

    // Module 7: Per-Chat Dialog Exceptions
    public static final int EXCLUSION_DEFAULT = 0;
    public static final int EXCLUSION_ALWAYS = 1;
    public static final int EXCLUSION_NEVER = 2;

    private static final Object LOCK = new Object();
    private static final ConcurrentHashMap<String, GhostProfile> PROFILE_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ConcurrentHashMap<Long, DialogExclusion>> DIALOG_EXCLUSIONS_CACHE = new ConcurrentHashMap<>();

    private static volatile boolean loaded = false;
    private static volatile boolean useGlobalProfile = true;

    /**
     * Immutable snapshot of Ghost Mode core flags and lock states for one scope.
     */
    public static final class GhostProfile {
        public static final GhostProfile DEFAULT = new GhostProfile(
                false, false, false, false, false,
                false, false, false, false, false,
                false, false, false, SILENT_SEND_NEVER, false,
                true,
                false, false, true,
                false, false
        );

        public final boolean dontReadMessages;
        public final boolean dontReadStories;
        public final boolean dontSendOnline;
        public final boolean dontSendTyping;
        public final boolean sendOfflineAfterOnline;

        public final boolean dontReadMessagesLocked;
        public final boolean dontReadStoriesLocked;
        public final boolean dontSendOnlineLocked;
        public final boolean dontSendTypingLocked;
        public final boolean sendOfflineAfterOnlineLocked;

        // Module 5: Read on Interact, Silent Send, Auto-Schedule
        public final boolean readOnSend;
        public final boolean readOnReaction;
        public final boolean readOnPoll;
        public final int silentSendMode;
        public final boolean scheduleMessages;

        // Module 6: Stories Invisible Viewing & Pre-Open Warning
        public final boolean storyOpenWarning;

        // Extended AyuGram parity: Local unread preservation, upload hiding, cloud draft blocking
        public final boolean keepLocalUnread;
        public final boolean dontSendUpload;
        public final boolean dontSaveDrafts;

        // Content Protection bypass (opt-in)
        public final boolean bypassNoForwards;
        public final boolean disableScreenshotProtection;

        public GhostProfile(
                boolean dontReadMessages,
                boolean dontReadStories,
                boolean dontSendOnline,
                boolean dontSendTyping,
                boolean sendOfflineAfterOnline,
                boolean dontReadMessagesLocked,
                boolean dontReadStoriesLocked,
                boolean dontSendOnlineLocked,
                boolean dontSendTypingLocked,
                boolean sendOfflineAfterOnlineLocked
        ) {
            this(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    false, false, false, SILENT_SEND_NEVER, false, true, false, false, true
            );
        }

        public GhostProfile(
                boolean dontReadMessages,
                boolean dontReadStories,
                boolean dontSendOnline,
                boolean dontSendTyping,
                boolean sendOfflineAfterOnline,
                boolean dontReadMessagesLocked,
                boolean dontReadStoriesLocked,
                boolean dontSendOnlineLocked,
                boolean dontSendTypingLocked,
                boolean sendOfflineAfterOnlineLocked,
                boolean readOnSend,
                boolean readOnReaction,
                boolean readOnPoll,
                int silentSendMode,
                boolean scheduleMessages
        ) {
            this(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, true, false, false, true
            );
        }

        public GhostProfile(
                boolean dontReadMessages,
                boolean dontReadStories,
                boolean dontSendOnline,
                boolean dontSendTyping,
                boolean sendOfflineAfterOnline,
                boolean dontReadMessagesLocked,
                boolean dontReadStoriesLocked,
                boolean dontSendOnlineLocked,
                boolean dontSendTypingLocked,
                boolean sendOfflineAfterOnlineLocked,
                boolean readOnSend,
                boolean readOnReaction,
                boolean readOnPoll,
                int silentSendMode,
                boolean scheduleMessages,
                boolean storyOpenWarning
        ) {
            this(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    false, false, true
            );
        }

        public GhostProfile(
                boolean dontReadMessages,
                boolean dontReadStories,
                boolean dontSendOnline,
                boolean dontSendTyping,
                boolean sendOfflineAfterOnline,
                boolean dontReadMessagesLocked,
                boolean dontReadStoriesLocked,
                boolean dontSendOnlineLocked,
                boolean dontSendTypingLocked,
                boolean sendOfflineAfterOnlineLocked,
                boolean readOnSend,
                boolean readOnReaction,
                boolean readOnPoll,
                int silentSendMode,
                boolean scheduleMessages,
                boolean storyOpenWarning,
                boolean keepLocalUnread,
                boolean dontSendUpload,
                boolean dontSaveDrafts
        ) {
            this(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, false, false
            );
        }

        public GhostProfile(
                boolean dontReadMessages,
                boolean dontReadStories,
                boolean dontSendOnline,
                boolean dontSendTyping,
                boolean sendOfflineAfterOnline,
                boolean dontReadMessagesLocked,
                boolean dontReadStoriesLocked,
                boolean dontSendOnlineLocked,
                boolean dontSendTypingLocked,
                boolean sendOfflineAfterOnlineLocked,
                boolean readOnSend,
                boolean readOnReaction,
                boolean readOnPoll,
                int silentSendMode,
                boolean scheduleMessages,
                boolean storyOpenWarning,
                boolean keepLocalUnread,
                boolean dontSendUpload,
                boolean dontSaveDrafts,
                boolean bypassNoForwards,
                boolean disableScreenshotProtection
        ) {
            this.dontReadMessages = dontReadMessages;
            this.dontReadStories = dontReadStories;
            this.dontSendOnline = dontSendOnline;
            this.dontSendTyping = dontSendTyping;
            this.sendOfflineAfterOnline = sendOfflineAfterOnline;
            this.dontReadMessagesLocked = dontReadMessagesLocked;
            this.dontReadStoriesLocked = dontReadStoriesLocked;
            this.dontSendOnlineLocked = dontSendOnlineLocked;
            this.dontSendTypingLocked = dontSendTypingLocked;
            this.sendOfflineAfterOnlineLocked = sendOfflineAfterOnlineLocked;
            this.readOnSend = readOnSend;
            this.readOnReaction = readOnReaction;
            this.readOnPoll = readOnPoll;
            this.silentSendMode = silentSendMode;
            this.scheduleMessages = scheduleMessages;
            this.storyOpenWarning = storyOpenWarning;
            this.keepLocalUnread = keepLocalUnread;
            this.dontSendUpload = dontSendUpload;
            this.dontSaveDrafts = dontSaveDrafts;
            this.bypassNoForwards = bypassNoForwards;
            this.disableScreenshotProtection = disableScreenshotProtection;
        }

        public boolean isOptionEnabled(int option) {
            switch (option) {
                case OPTION_DONT_READ_MESSAGES:
                    return dontReadMessages;
                case OPTION_DONT_READ_STORIES:
                    return dontReadStories;
                case OPTION_DONT_SEND_ONLINE:
                    return dontSendOnline;
                case OPTION_DONT_SEND_TYPING:
                    return dontSendTyping;
                case OPTION_SEND_OFFLINE_AFTER_ONLINE:
                    return sendOfflineAfterOnline;
                default:
                    return false;
            }
        }

        public boolean isOptionLocked(int option) {
            switch (option) {
                case OPTION_DONT_READ_MESSAGES:
                    return dontReadMessagesLocked;
                case OPTION_DONT_READ_STORIES:
                    return dontReadStoriesLocked;
                case OPTION_DONT_SEND_ONLINE:
                    return dontSendOnlineLocked;
                case OPTION_DONT_SEND_TYPING:
                    return dontSendTypingLocked;
                case OPTION_SEND_OFFLINE_AFTER_ONLINE:
                    return sendOfflineAfterOnlineLocked;
                default:
                    return false;
            }
        }

        public int getActiveCoreCount() {
            int count = 0;
            if (dontReadMessages) count++;
            if (dontReadStories) count++;
            if (dontSendOnline) count++;
            if (dontSendTyping) count++;
            if (sendOfflineAfterOnline) count++;
            return count;
        }

        public int getLockedCount() {
            int count = 0;
            if (dontReadMessagesLocked) count++;
            if (dontReadStoriesLocked) count++;
            if (dontSendOnlineLocked) count++;
            if (dontSendTypingLocked) count++;
            if (sendOfflineAfterOnlineLocked) count++;
            return count;
        }

        public boolean areAllCoreOptionsLocked() {
            return dontReadMessagesLocked
                    && dontReadStoriesLocked
                    && dontSendOnlineLocked
                    && dontSendTypingLocked
                    && sendOfflineAfterOnlineLocked;
        }

        /**
         * Returns true when every unlocked core option is enabled (or if all 5 are locked,
         * at least one core option is enabled).
         */
        public boolean isMasterGhostActive() {
            if (areAllCoreOptionsLocked()) {
                return getActiveCoreCount() > 0;
            }
            return (dontReadMessagesLocked || dontReadMessages)
                    && (dontReadStoriesLocked || dontReadStories)
                    && (dontSendOnlineLocked || dontSendOnline)
                    && (dontSendTypingLocked || dontSendTyping)
                    && (sendOfflineAfterOnlineLocked || sendOfflineAfterOnline);
        }

        public boolean isPartiallyActive() {
            return !isMasterGhostActive() && getActiveCoreCount() > 0;
        }

        public boolean isDefault() {
            return getActiveCoreCount() == 0
                    && getLockedCount() == 0
                    && !readOnSend
                    && !readOnReaction
                    && !readOnPoll
                    && silentSendMode == SILENT_SEND_NEVER
                    && !scheduleMessages
                    && storyOpenWarning
                    && !keepLocalUnread
                    && !dontSendUpload
                    && dontSaveDrafts
                    && !bypassNoForwards
                    && !disableScreenshotProtection;
        }

        public GhostProfile withOption(int option, boolean enabled) {
            return new GhostProfile(
                    option == OPTION_DONT_READ_MESSAGES ? enabled : dontReadMessages,
                    option == OPTION_DONT_READ_STORIES ? enabled : dontReadStories,
                    option == OPTION_DONT_SEND_ONLINE ? enabled : dontSendOnline,
                    option == OPTION_DONT_SEND_TYPING ? enabled : dontSendTyping,
                    option == OPTION_SEND_OFFLINE_AFTER_ONLINE ? enabled : sendOfflineAfterOnline,
                    dontReadMessagesLocked,
                    dontReadStoriesLocked,
                    dontSendOnlineLocked,
                    dontSendTypingLocked,
                    sendOfflineAfterOnlineLocked,
                    readOnSend,
                    readOnReaction,
                    readOnPoll,
                    silentSendMode,
                    scheduleMessages,
                    storyOpenWarning,
                    keepLocalUnread,
                    dontSendUpload,
                    dontSaveDrafts,
                    bypassNoForwards,
                    disableScreenshotProtection
            );
        }

        public GhostProfile withOptionLocked(int option, boolean locked) {
            return new GhostProfile(
                    dontReadMessages,
                    dontReadStories,
                    dontSendOnline,
                    dontSendTyping,
                    sendOfflineAfterOnline,
                    option == OPTION_DONT_READ_MESSAGES ? locked : dontReadMessagesLocked,
                    option == OPTION_DONT_READ_STORIES ? locked : dontReadStoriesLocked,
                    option == OPTION_DONT_SEND_ONLINE ? locked : dontSendOnlineLocked,
                    option == OPTION_DONT_SEND_TYPING ? locked : dontSendTypingLocked,
                    option == OPTION_SEND_OFFLINE_AFTER_ONLINE ? locked : sendOfflineAfterOnlineLocked,
                    readOnSend,
                    readOnReaction,
                    readOnPoll,
                    silentSendMode,
                    scheduleMessages,
                    storyOpenWarning,
                    keepLocalUnread,
                    dontSendUpload,
                    dontSaveDrafts,
                    bypassNoForwards,
                    disableScreenshotProtection
            );
        }

        public GhostProfile withMasterApplied(boolean enabled) {
            return new GhostProfile(
                    dontReadMessagesLocked ? dontReadMessages : enabled,
                    dontReadStoriesLocked ? dontReadStories : enabled,
                    dontSendOnlineLocked ? dontSendOnline : enabled,
                    dontSendTypingLocked ? dontSendTyping : enabled,
                    sendOfflineAfterOnlineLocked ? sendOfflineAfterOnline : enabled,
                    dontReadMessagesLocked,
                    dontReadStoriesLocked,
                    dontSendOnlineLocked,
                    dontSendTypingLocked,
                    sendOfflineAfterOnlineLocked,
                    readOnSend,
                    readOnReaction,
                    readOnPoll,
                    silentSendMode,
                    scheduleMessages,
                    storyOpenWarning,
                    keepLocalUnread,
                    dontSendUpload,
                    dontSaveDrafts,
                    bypassNoForwards,
                    disableScreenshotProtection
            );
        }

        public GhostProfile withReadOnSend(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    value, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withReadOnReaction(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, value, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withReadOnPoll(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, value, silentSendMode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withSilentSendMode(int mode) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, mode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withScheduleMessages(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, value, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withStoryOpenWarning(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, value,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withKeepLocalUnread(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    value, dontSendUpload, dontSaveDrafts, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withDontSendUpload(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, value, dontSaveDrafts, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withDontSaveDrafts(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, value, bypassNoForwards, disableScreenshotProtection
            );
        }

        public GhostProfile withBypassNoForwards(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, value, disableScreenshotProtection
            );
        }

        public GhostProfile withDisableScreenshotProtection(boolean value) {
            return new GhostProfile(
                    dontReadMessages, dontReadStories, dontSendOnline, dontSendTyping, sendOfflineAfterOnline,
                    dontReadMessagesLocked, dontReadStoriesLocked, dontSendOnlineLocked, dontSendTypingLocked, sendOfflineAfterOnlineLocked,
                    readOnSend, readOnReaction, readOnPoll, silentSendMode, scheduleMessages, storyOpenWarning,
                    keepLocalUnread, dontSendUpload, dontSaveDrafts, bypassNoForwards, value
            );
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof GhostProfile)) return false;
            GhostProfile that = (GhostProfile) o;
            return dontReadMessages == that.dontReadMessages
                    && dontReadStories == that.dontReadStories
                    && dontSendOnline == that.dontSendOnline
                    && dontSendTyping == that.dontSendTyping
                    && sendOfflineAfterOnline == that.sendOfflineAfterOnline
                    && dontReadMessagesLocked == that.dontReadMessagesLocked
                    && dontReadStoriesLocked == that.dontReadStoriesLocked
                    && dontSendOnlineLocked == that.dontSendOnlineLocked
                    && dontSendTypingLocked == that.dontSendTypingLocked
                    && sendOfflineAfterOnlineLocked == that.sendOfflineAfterOnlineLocked
                    && readOnSend == that.readOnSend
                    && readOnReaction == that.readOnReaction
                    && readOnPoll == that.readOnPoll
                    && silentSendMode == that.silentSendMode
                    && scheduleMessages == that.scheduleMessages
                    && storyOpenWarning == that.storyOpenWarning
                    && keepLocalUnread == that.keepLocalUnread
                    && dontSendUpload == that.dontSendUpload
                    && dontSaveDrafts == that.dontSaveDrafts
                    && bypassNoForwards == that.bypassNoForwards
                    && disableScreenshotProtection == that.disableScreenshotProtection;
        }

        @Override
        public int hashCode() {
            return Objects.hash(
                    dontReadMessages,
                    dontReadStories,
                    dontSendOnline,
                    dontSendTyping,
                    sendOfflineAfterOnline,
                    dontReadMessagesLocked,
                    dontReadStoriesLocked,
                    dontSendOnlineLocked,
                    dontSendTypingLocked,
                    sendOfflineAfterOnlineLocked,
                    readOnSend,
                    readOnReaction,
                    readOnPoll,
                    silentSendMode,
                    scheduleMessages,
                    storyOpenWarning,
                    keepLocalUnread,
                    dontSendUpload,
                    dontSaveDrafts,
                    bypassNoForwards,
                    disableScreenshotProtection
            );
        }
    }

    /**
     * Immutable snapshot of per-dialog Ghost Mode rules (read and typing overrides).
     */
    public static final class DialogExclusion {
        public final long dialogId;
        public final int readState;
        public final int typingState;

        public DialogExclusion(long dialogId, int readState, int typingState) {
            this.dialogId = dialogId;
            this.readState = readState;
            this.typingState = typingState;
        }

        public boolean isDefault() {
            return readState == EXCLUSION_DEFAULT && typingState == EXCLUSION_DEFAULT;
        }

        public boolean hasCustomRead() {
            return readState != EXCLUSION_DEFAULT;
        }

        public boolean hasCustomTyping() {
            return typingState != EXCLUSION_DEFAULT;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof DialogExclusion)) return false;
            DialogExclusion that = (DialogExclusion) o;
            return dialogId == that.dialogId && readState == that.readState && typingState == that.typingState;
        }

        @Override
        public int hashCode() {
            return Objects.hash(dialogId, readState, typingState);
        }
    }

    private MirrlyGhostConfig() {
    }

    @Nullable
    private static SharedPreferences getPrefs() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return null;
        }
        return context.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE);
    }

    public static void load() {
        if (loaded) {
            return;
        }
        synchronized (LOCK) {
            if (loaded) {
                return;
            }
            SharedPreferences prefs = getPrefs();
            if (prefs == null) {
                return;
            }
            useGlobalProfile = prefs.getBoolean(KEY_USE_GLOBAL_PROFILE, true);
            PROFILE_CACHE.put(SCOPE_GLOBAL, readProfileFromPrefsLocked(prefs, SCOPE_GLOBAL));
            loaded = true;
        }
    }

    public static boolean isUseGlobalProfile() {
        load();
        return useGlobalProfile;
    }

    /**
     * Switches between shared global Ghost settings and individual per-account settings.
     * When switching to individual mode, any unseeded account inherits the current global profile
     * so active protections are not lost unexpectedly.
     */
    public static void setUseGlobalProfile(boolean global, int referenceAccount) {
        setUseGlobalProfile(global, referenceAccount, false);
    }

    private static void setUseGlobalProfile(boolean global, int referenceAccount, boolean copyReferenceToGlobal) {
        load();
        boolean changed;
        synchronized (LOCK) {
            changed = useGlobalProfile != global;
            SharedPreferences prefs = getPrefs();
            if (!global && prefs != null) {
                GhostProfile globalSnap = getProfileForScopeLocked(prefs, SCOPE_GLOBAL);
                for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
                    if (UserConfig.getInstance(i).isClientActivated()) {
                        String scope = buildAccountScopeKey(i);
                        if (!prefs.getBoolean(KEY_SEEDED_PREFIX + scope, false)) {
                            writeProfileToPrefsLocked(prefs, scope, globalSnap);
                            PROFILE_CACHE.put(scope, globalSnap);
                        }
                    }
                }
            } else if (global && copyReferenceToGlobal && prefs != null && UserConfig.isValidAccount(referenceAccount)) {
                String refScope = buildAccountScopeKey(referenceAccount);
                if (changed && prefs.getBoolean(KEY_SEEDED_PREFIX + refScope, false)) {
                    GhostProfile refSnap = getProfileForScopeLocked(prefs, refScope);
                    writeProfileToPrefsLocked(prefs, SCOPE_GLOBAL, refSnap);
                    PROFILE_CACHE.put(SCOPE_GLOBAL, refSnap);
                }
            }
            useGlobalProfile = global;
            if (prefs != null) {
                prefs.edit().putBoolean(KEY_USE_GLOBAL_PROFILE, global).apply();
            }
        }
        if (changed) {
            notifyChanged(referenceAccount);
        }
    }

    /**
     * Collapses back to global mode if only a single account remains activated,
     * preserving that account's active profile seamlessly.
     */
    public static void normalizeSingleAccountProfileIfNeeded(int activeAccount) {
        load();
        if (useGlobalProfile) {
            return;
        }
        if (MirrlyGhostController.getActiveAccountCount() <= 1) {
            setUseGlobalProfile(true, activeAccount, true);
        }
    }

    @NonNull
    public static String resolveEffectiveScopeKey(int account) {
        load();
        if (useGlobalProfile) {
            return SCOPE_GLOBAL;
        }
        return buildAccountScopeKey(account);
    }

    @NonNull
    public static String buildAccountScopeKey(int account) {
        if (!UserConfig.isValidAccount(account)) {
            return SCOPE_GLOBAL;
        }
        long userId = UserConfig.getInstance(account).getClientUserId();
        if (userId > 0) {
            return "u_" + userId;
        }
        return "slot_" + account;
    }

    @NonNull
    public static GhostProfile getProfile(int account) {
        load();
        String scope = resolveEffectiveScopeKey(account);
        return getProfileForScope(scope);
    }

    @NonNull
    public static GhostProfile getProfileForAccountDirect(int account) {
        load();
        return getProfileForScope(buildAccountScopeKey(account));
    }

    @NonNull
    public static GhostProfile getGlobalProfile() {
        load();
        return getProfileForScope(SCOPE_GLOBAL);
    }

    @NonNull
    private static GhostProfile getProfileForScope(@NonNull String scope) {
        GhostProfile cached = PROFILE_CACHE.get(scope);
        if (cached != null) {
            return cached;
        }
        synchronized (LOCK) {
            cached = PROFILE_CACHE.get(scope);
            if (cached != null) {
                return cached;
            }
            SharedPreferences prefs = getPrefs();
            if (prefs == null) {
                return GhostProfile.DEFAULT;
            }
            GhostProfile loadedProfile = getProfileForScopeLocked(prefs, scope);
            PROFILE_CACHE.put(scope, loadedProfile);
            return loadedProfile;
        }
    }

    @NonNull
    private static GhostProfile getProfileForScopeLocked(@NonNull SharedPreferences prefs, @NonNull String scope) {
        if (!SCOPE_GLOBAL.equals(scope) && !prefs.getBoolean(KEY_SEEDED_PREFIX + scope, false)) {
            GhostProfile base = PROFILE_CACHE.get(SCOPE_GLOBAL);
            if (base == null) {
                base = readProfileFromPrefsLocked(prefs, SCOPE_GLOBAL);
                PROFILE_CACHE.put(SCOPE_GLOBAL, base);
            }
            return base;
        }
        return readProfileFromPrefsLocked(prefs, scope);
    }

    @NonNull
    private static ConcurrentHashMap<Long, DialogExclusion> getExclusionsForScopeLocked(@NonNull SharedPreferences prefs, @NonNull String scope) {
        ConcurrentHashMap<Long, DialogExclusion> map = DIALOG_EXCLUSIONS_CACHE.get(scope);
        if (map != null) {
            return map;
        }
        map = new ConcurrentHashMap<>();
        String prefix = scope + "_ex_";
        java.util.Set<String> didStrings = prefs.getStringSet(prefix + "dids", null);
        if (didStrings != null) {
            for (String didStr : didStrings) {
                try {
                    long did = Long.parseLong(didStr);
                    int read = prefs.getInt(prefix + "r_" + did, EXCLUSION_DEFAULT);
                    int typing = prefs.getInt(prefix + "t_" + did, EXCLUSION_DEFAULT);
                    if (read != EXCLUSION_DEFAULT || typing != EXCLUSION_DEFAULT) {
                        map.put(did, new DialogExclusion(did, read, typing));
                    }
                } catch (Exception ignore) {}
            }
        }
        DIALOG_EXCLUSIONS_CACHE.put(scope, map);
        return map;
    }

    @NonNull
    private static GhostProfile readProfileFromPrefsLocked(@NonNull SharedPreferences prefs, @NonNull String scope) {
        String p = scope + "_";
        return new GhostProfile(
                prefs.getBoolean(p + "dont_read_messages", false),
                prefs.getBoolean(p + "dont_read_stories", false),
                prefs.getBoolean(p + "dont_send_online", false),
                prefs.getBoolean(p + "dont_send_typing", false),
                prefs.getBoolean(p + "send_offline_after_online", false),
                prefs.getBoolean(p + "lock_dont_read_messages", false),
                prefs.getBoolean(p + "lock_dont_read_stories", false),
                prefs.getBoolean(p + "lock_dont_send_online", false),
                prefs.getBoolean(p + "lock_dont_send_typing", false),
                prefs.getBoolean(p + "lock_send_offline_after_online", false),
                prefs.getBoolean(p + "read_on_send", false),
                prefs.getBoolean(p + "read_on_reaction", false),
                prefs.getBoolean(p + "read_on_poll", false),
                prefs.getInt(p + "silent_send_mode", SILENT_SEND_NEVER),
                prefs.getBoolean(p + "schedule_messages", false),
                prefs.getBoolean(p + "story_open_warning", true),
                prefs.getBoolean(p + "keep_local_unread", false),
                prefs.getBoolean(p + "dont_send_upload", false),
                prefs.getBoolean(p + "dont_save_drafts", true),
                prefs.getBoolean(p + "bypass_noforwards", false),
                prefs.getBoolean(p + "disable_screenshot_protection", false)
        );
    }

    private static void writeProfileToPrefsLocked(
            @NonNull SharedPreferences prefs,
            @NonNull String scope,
            @NonNull GhostProfile profile
    ) {
        String p = scope + "_";
        SharedPreferences.Editor editor = prefs.edit()
                .putBoolean(p + "dont_read_messages", profile.dontReadMessages)
                .putBoolean(p + "dont_read_stories", profile.dontReadStories)
                .putBoolean(p + "dont_send_online", profile.dontSendOnline)
                .putBoolean(p + "dont_send_typing", profile.dontSendTyping)
                .putBoolean(p + "send_offline_after_online", profile.sendOfflineAfterOnline)
                .putBoolean(p + "lock_dont_read_messages", profile.dontReadMessagesLocked)
                .putBoolean(p + "lock_dont_read_stories", profile.dontReadStoriesLocked)
                .putBoolean(p + "lock_dont_send_online", profile.dontSendOnlineLocked)
                .putBoolean(p + "lock_dont_send_typing", profile.dontSendTypingLocked)
                .putBoolean(p + "lock_send_offline_after_online", profile.sendOfflineAfterOnlineLocked)
                .putBoolean(p + "read_on_send", profile.readOnSend)
                .putBoolean(p + "read_on_reaction", profile.readOnReaction)
                .putBoolean(p + "read_on_poll", profile.readOnPoll)
                .putInt(p + "silent_send_mode", profile.silentSendMode)
                .putBoolean(p + "schedule_messages", profile.scheduleMessages)
                .putBoolean(p + "story_open_warning", profile.storyOpenWarning)
                .putBoolean(p + "keep_local_unread", profile.keepLocalUnread)
                .putBoolean(p + "dont_send_upload", profile.dontSendUpload)
                .putBoolean(p + "dont_save_drafts", profile.dontSaveDrafts)
                .putBoolean(p + "bypass_noforwards", profile.bypassNoForwards)
                .putBoolean(p + "disable_screenshot_protection", profile.disableScreenshotProtection);
        if (!SCOPE_GLOBAL.equals(scope)) {
            editor.putBoolean(KEY_SEEDED_PREFIX + scope, true);
        }
        editor.apply();
    }

    private static boolean updateScopeProfile(
            @NonNull String scope,
            int notifyAccount,
            @NonNull ProfileMutator mutator
    ) {
        load();
        boolean changed;
        synchronized (LOCK) {
            SharedPreferences prefs = getPrefs();
            if (prefs == null) {
                return false;
            }
            GhostProfile current = getProfileForScopeLocked(prefs, scope);
            GhostProfile next = mutator.apply(current);
            if (current.equals(next)) {
                return false;
            }
            writeProfileToPrefsLocked(prefs, scope, next);
            PROFILE_CACHE.put(scope, next);
            changed = true;
        }
        if (changed) {
            notifyChanged(notifyAccount);
        }
        return changed;
    }

    private interface ProfileMutator {
        GhostProfile apply(GhostProfile current);
    }

    // -------------------------------------------------------------------------
    // Public getters (hot-path safe, lock-free cache hit)
    // -------------------------------------------------------------------------

    public static boolean isMasterGhostActive(int account) {
        return getProfile(account).isMasterGhostActive();
    }

    public static boolean isDontReadMessages(int account) {
        return getProfile(account).dontReadMessages;
    }

    public static boolean isDontReadStories(int account) {
        return getProfile(account).dontReadStories;
    }

    public static boolean isDontSendOnline(int account) {
        return getProfile(account).dontSendOnline;
    }

    public static boolean isDontSendTyping(int account) {
        return getProfile(account).dontSendTyping;
    }

    public static boolean isSendOfflineAfterOnline(int account) {
        return getProfile(account).sendOfflineAfterOnline;
    }

    public static boolean isGhostModeActive(int account) {
        return isMasterGhostActive(account);
    }

    public static boolean isReadOnSend(int account) {
        return getProfile(account).readOnSend;
    }

    public static boolean isReadOnReaction(int account) {
        return getProfile(account).readOnReaction;
    }

    public static boolean isReadOnPoll(int account) {
        return getProfile(account).readOnPoll;
    }

    public static int getSilentSendMode(int account) {
        return getProfile(account).silentSendMode;
    }

    public static boolean isSilentSend(int account) {
        int mode = getSilentSendMode(account);
        if (mode == SILENT_SEND_ALWAYS) {
            return true;
        }
        if (mode == SILENT_SEND_IN_GHOST) {
            return getProfile(account).getActiveCoreCount() > 0;
        }
        return false;
    }

    public static boolean isScheduleMessages(int account) {
        return getProfile(account).scheduleMessages;
    }

    public static boolean isStoryOpenWarning(int account) {
        return getProfile(account).storyOpenWarning;
    }

    public static boolean isKeepLocalUnread(int account) {
        return getProfile(account).keepLocalUnread;
    }

    public static boolean isDontSendUpload(int account) {
        return getProfile(account).dontSendUpload;
    }

    public static boolean isDontSaveDrafts(int account) {
        return getProfile(account).dontSaveDrafts;
    }

    public static boolean isBypassNoForwards(int account) {
        return getProfile(account).bypassNoForwards;
    }

    public static boolean isDisableScreenshotProtection(int account) {
        return getProfile(account).disableScreenshotProtection;
    }

    public static boolean shouldAutoSchedule(int account, long dialogId) {
        if (!isScheduleMessages(account)) {
            return false;
        }
        if (!isDontSendOnline(account)) {
            return false;
        }
        if (org.telegram.messenger.DialogObject.isEncryptedDialog(dialogId)) {
            return false;
        }
        long myId = UserConfig.getInstance(account).getClientUserId();
        if (dialogId == myId) {
            return false;
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Mutations (effective scope for account, or explicit scope for settings UI)
    // -------------------------------------------------------------------------

    public static boolean setReadOnSend(int account, boolean value) {
        return setReadOnSendForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setReadOnSendForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withReadOnSend(value));
    }

    public static boolean setReadOnReaction(int account, boolean value) {
        return setReadOnReactionForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setReadOnReactionForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withReadOnReaction(value));
    }

    public static boolean setReadOnPoll(int account, boolean value) {
        return setReadOnPollForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setReadOnPollForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withReadOnPoll(value));
    }

    public static boolean setSilentSendMode(int account, int mode) {
        return setSilentSendModeForScope(resolveEffectiveScopeKey(account), account, mode);
    }

    public static boolean setSilentSendModeForScope(@NonNull String scope, int notifyAccount, int mode) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withSilentSendMode(mode));
    }

    public static boolean setScheduleMessages(int account, boolean value) {
        return setScheduleMessagesForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setScheduleMessagesForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withScheduleMessages(value));
    }

    public static boolean setStoryOpenWarning(int account, boolean value) {
        return setStoryOpenWarningForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setStoryOpenWarningForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withStoryOpenWarning(value));
    }

    public static boolean setKeepLocalUnread(int account, boolean value) {
        return setKeepLocalUnreadForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setKeepLocalUnreadForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withKeepLocalUnread(value));
    }

    public static boolean setDontSendUpload(int account, boolean value) {
        return setDontSendUploadForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setDontSendUploadForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withDontSendUpload(value));
    }

    public static boolean setDontSaveDrafts(int account, boolean value) {
        return setDontSaveDraftsForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setDontSaveDraftsForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withDontSaveDrafts(value));
    }

    public static boolean setBypassNoForwards(int account, boolean value) {
        return setBypassNoForwardsForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setBypassNoForwardsForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withBypassNoForwards(value));
    }

    public static boolean setDisableScreenshotProtection(int account, boolean value) {
        return setDisableScreenshotProtectionForScope(resolveEffectiveScopeKey(account), account, value);
    }

    public static boolean setDisableScreenshotProtectionForScope(@NonNull String scope, int notifyAccount, boolean value) {
        return updateScopeProfile(scope, notifyAccount, p -> p.withDisableScreenshotProtection(value));
    }

    public static boolean setOption(int account, int option, boolean enabled) {
        return setOptionForScope(resolveEffectiveScopeKey(account), account, option, enabled);
    }

    public static boolean setOptionForScope(@NonNull String scope, int notifyAccount, int option, boolean enabled) {
        return updateScopeProfile(scope, notifyAccount, current -> current.withOption(option, enabled));
    }

    public static boolean setOptionLocked(int account, int option, boolean locked) {
        return setOptionLockedForScope(resolveEffectiveScopeKey(account), account, option, locked);
    }

    public static boolean setOptionLockedForScope(@NonNull String scope, int notifyAccount, int option, boolean locked) {
        return updateScopeProfile(scope, notifyAccount, current -> current.withOptionLocked(option, locked));
    }

    /**
     * Applies the master Ghost toggle to all unlocked options in the given scope.
     * Returns false if all 5 options are locked and nothing could be changed.
     */
    public static boolean setMasterGhost(int account, boolean enabled) {
        return setMasterGhostForScope(resolveEffectiveScopeKey(account), account, enabled);
    }

    public static boolean setMasterGhostForScope(@NonNull String scope, int notifyAccount, boolean enabled) {
        GhostProfile current = getProfileForScope(scope);
        if (current.areAllCoreOptionsLocked()) {
            return false;
        }
        return updateScopeProfile(scope, notifyAccount, p -> p.withMasterApplied(enabled));
    }

    public static boolean resetScopeToDefaults(@NonNull String scope, int notifyAccount) {
        return updateScopeProfile(scope, notifyAccount, current -> GhostProfile.DEFAULT);
    }

    @NonNull
    public static String getGlobalScopeKey() {
        return SCOPE_GLOBAL;
    }

    @NonNull
    public static GhostProfile getProfileByScopeKey(@NonNull String scope) {
        load();
        return getProfileForScope(scope);
    }

    // -------------------------------------------------------------------------
    // Module 7: Per-Dialog Exceptions
    // -------------------------------------------------------------------------

    public static int getDialogReadExclusion(int account, long dialogId) {
        DialogExclusion ex = getDialogExclusion(account, dialogId);
        return ex != null ? ex.readState : EXCLUSION_DEFAULT;
    }

    public static int getDialogTypingExclusion(int account, long dialogId) {
        DialogExclusion ex = getDialogExclusion(account, dialogId);
        return ex != null ? ex.typingState : EXCLUSION_DEFAULT;
    }

    @Nullable
    public static DialogExclusion getDialogExclusion(int account, long dialogId) {
        if (dialogId == 0) {
            return null;
        }
        load();
        String scope = resolveEffectiveScopeKey(account);
        ConcurrentHashMap<Long, DialogExclusion> map = DIALOG_EXCLUSIONS_CACHE.get(scope);
        if (map == null) {
            synchronized (LOCK) {
                SharedPreferences prefs = getPrefs();
                if (prefs == null) {
                    return null;
                }
                map = getExclusionsForScopeLocked(prefs, scope);
            }
        }
        return map.get(dialogId);
    }

    @NonNull
    public static java.util.List<DialogExclusion> getDialogExclusionsList(int account) {
        load();
        String scope = resolveEffectiveScopeKey(account);
        ConcurrentHashMap<Long, DialogExclusion> map = DIALOG_EXCLUSIONS_CACHE.get(scope);
        if (map == null) {
            synchronized (LOCK) {
                SharedPreferences prefs = getPrefs();
                if (prefs == null) {
                    return java.util.Collections.emptyList();
                }
                map = getExclusionsForScopeLocked(prefs, scope);
            }
        }
        return new java.util.ArrayList<>(map.values());
    }

    public static boolean setDialogExclusion(int account, long dialogId, int readState, int typingState) {
        if (dialogId == 0) {
            return false;
        }
        load();
        String scope = resolveEffectiveScopeKey(account);
        boolean changed = false;
        synchronized (LOCK) {
            SharedPreferences prefs = getPrefs();
            if (prefs == null) {
                return false;
            }
            ConcurrentHashMap<Long, DialogExclusion> map = getExclusionsForScopeLocked(prefs, scope);
            String prefix = scope + "_ex_";
            java.util.Set<String> didStrings = new java.util.HashSet<>(prefs.getStringSet(prefix + "dids", java.util.Collections.emptySet()));
            String didStr = String.valueOf(dialogId);
            if (readState == EXCLUSION_DEFAULT && typingState == EXCLUSION_DEFAULT) {
                if (map.remove(dialogId) != null) {
                    didStrings.remove(didStr);
                    prefs.edit()
                            .putStringSet(prefix + "dids", didStrings)
                            .remove(prefix + "r_" + dialogId)
                            .remove(prefix + "t_" + dialogId)
                            .apply();
                    changed = true;
                }
            } else {
                DialogExclusion newEx = new DialogExclusion(dialogId, readState, typingState);
                DialogExclusion old = map.put(dialogId, newEx);
                if (!Objects.equals(old, newEx)) {
                    didStrings.add(didStr);
                    prefs.edit()
                            .putStringSet(prefix + "dids", didStrings)
                            .putInt(prefix + "r_" + dialogId, readState)
                            .putInt(prefix + "t_" + dialogId, typingState)
                            .apply();
                    changed = true;
                }
            }
        }
        if (changed) {
            notifyChanged(account);
        }
        return changed;
    }

    public static boolean removeDialogExclusion(int account, long dialogId) {
        return setDialogExclusion(account, dialogId, EXCLUSION_DEFAULT, EXCLUSION_DEFAULT);
    }

    public static boolean clearAllDialogExclusions(int account) {
        load();
        String scope = resolveEffectiveScopeKey(account);
        boolean changed = false;
        synchronized (LOCK) {
            SharedPreferences prefs = getPrefs();
            if (prefs == null) {
                return false;
            }
            ConcurrentHashMap<Long, DialogExclusion> map = getExclusionsForScopeLocked(prefs, scope);
            if (!map.isEmpty()) {
                String prefix = scope + "_ex_";
                SharedPreferences.Editor editor = prefs.edit();
                for (Long did : map.keySet()) {
                    editor.remove(prefix + "r_" + did);
                    editor.remove(prefix + "t_" + did);
                }
                editor.remove(prefix + "dids");
                editor.apply();
                map.clear();
                changed = true;
            }
        }
        if (changed) {
            notifyChanged(account);
        }
        return changed;
    }

    // -------------------------------------------------------------------------
    // UI summary helpers
    // -------------------------------------------------------------------------

    @NonNull
    public static String getHubShortBadge(int account) {
        GhostProfile profile = getProfile(account);
        if (profile.isMasterGhostActive()) {
            return LocaleController.getString(R.string.MirrlyGhostStateOn);
        }
        int active = profile.getActiveCoreCount();
        if (active > 0) {
            return active + "/" + CORE_OPTIONS_COUNT;
        }
        return LocaleController.getString(R.string.MirrlyGhostStateOff);
    }

    private static void notifyChanged(int account) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGhostModeChanged, account);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.updateInterfaces, org.telegram.messenger.MessagesController.UPDATE_MASK_STATUS);
        } else {
            AndroidUtilities.runOnUIThread(() -> {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyGhostModeChanged, account);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.updateInterfaces, org.telegram.messenger.MessagesController.UPDATE_MASK_STATUS);
            });
        }
    }
}
