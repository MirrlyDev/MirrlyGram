package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe persistent configuration for MirrlyGram folder shortcuts,
 * tab display modes, unread counter filtering, and per-folder custom icons/emojis.
 */
public final class MirrlyFoldersConfig {

    private static final String PREFS_NAME = "mirrly_folders_config";

    private static final String KEY_CHAT_MENU_ADD = "chat_menu_add_to_folder";
    private static final String KEY_TAB_STYLE = "tab_style";
    private static final String KEY_AUTO_ICON_FALLBACK = "auto_icon_fallback";
    private static final String KEY_HIDE_ALL_CHATS = "hide_all_chats_tab";
    private static final String KEY_COUNTER_MODE = "counter_mode";
    private static final String KEY_ICON_PREFIX = "acc_";

    public static final int DEFAULT_FILTER_ID = 0;

    public static final int TAB_STYLE_TEXT = 0;
    public static final int TAB_STYLE_ICON_AND_TEXT = 1;
    public static final int TAB_STYLE_ICON_ONLY = 2;

    public static final int COUNTER_ALL = 0;
    public static final int COUNTER_UNMUTED = 1;
    public static final int COUNTER_HIDE = 2;

    public static final class FolderIconPreset {
        public final String key;
        @DrawableRes
        public final int drawableRes;
        @StringRes
        public final int labelRes;

        public FolderIconPreset(@NonNull String key, @DrawableRes int drawableRes, @StringRes int labelRes) {
            this.key = key;
            this.drawableRes = drawableRes;
            this.labelRes = labelRes;
        }
    }

    public static final class IconChoice {
        public static final int TYPE_NONE = 0;
        public static final int TYPE_VECTOR = 1;
        public static final int TYPE_EMOJI = 2;

        public static final IconChoice NONE = new IconChoice(TYPE_NONE, "", "", 0);

        public final int type;
        public final String key;
        public final String emoji;
        @DrawableRes
        public final int drawableRes;

        private IconChoice(int type, String key, String emoji, @DrawableRes int drawableRes) {
            this.type = type;
            this.key = key != null ? key : "";
            this.emoji = emoji != null ? emoji : "";
            this.drawableRes = drawableRes;
        }

        public static IconChoice vector(@NonNull FolderIconPreset preset) {
            return new IconChoice(TYPE_VECTOR, preset.key, "", preset.drawableRes);
        }

        public static IconChoice emoji(@NonNull String emoji) {
            return new IconChoice(TYPE_EMOJI, "", emoji, 0);
        }

        public boolean isNone() {
            return type == TYPE_NONE;
        }

        public boolean isVector() {
            return type == TYPE_VECTOR && drawableRes != 0;
        }

        public boolean isEmoji() {
            return type == TYPE_EMOJI && !TextUtils.isEmpty(emoji);
        }
    }

    public static final class TabPresentation {
        public final String title;
        @Nullable
        public final ArrayList<TLRPC.MessageEntity> entities;
        @DrawableRes
        public final int vectorIconResId;
        public final boolean hideTitle;
        public final boolean lockTitle;
        public final CharSequence contentDescription;

        public TabPresentation(
                String title,
                @Nullable ArrayList<TLRPC.MessageEntity> entities,
                @DrawableRes int vectorIconResId,
                boolean hideTitle,
                boolean lockTitle,
                CharSequence contentDescription
        ) {
            this.title = title != null ? title : "";
            this.entities = entities;
            this.vectorIconResId = vectorIconResId;
            this.hideTitle = hideTitle;
            this.lockTitle = lockTitle;
            this.contentDescription = contentDescription != null ? contentDescription : "";
        }
    }

    public static final List<FolderIconPreset> ICON_PRESETS;
    private static final ConcurrentHashMap<String, FolderIconPreset> PRESET_BY_KEY = new ConcurrentHashMap<>();

    static {
        ArrayList<FolderIconPreset> list = new ArrayList<>(20);
        list.add(new FolderIconPreset("all", R.drawable.mirrly_folder_all, R.string.MirrlyFoldersIconAll));
        list.add(new FolderIconPreset("folder", R.drawable.mirrly_folder_folder, R.string.MirrlyFoldersIconFolder));
        list.add(new FolderIconPreset("channels", R.drawable.mirrly_folder_channels, R.string.MirrlyFoldersIconChannels));
        list.add(new FolderIconPreset("groups", R.drawable.mirrly_folder_groups, R.string.MirrlyFoldersIconGroups));
        list.add(new FolderIconPreset("personal", R.drawable.mirrly_folder_personal, R.string.MirrlyFoldersIconPersonal));
        list.add(new FolderIconPreset("bots", R.drawable.mirrly_folder_bots, R.string.MirrlyFoldersIconBots));
        list.add(new FolderIconPreset("unread", R.drawable.mirrly_folder_unread, R.string.MirrlyFoldersIconUnread));
        list.add(new FolderIconPreset("work", R.drawable.mirrly_folder_work, R.string.MirrlyFoldersIconWork));
        list.add(new FolderIconPreset("study", R.drawable.mirrly_folder_study, R.string.MirrlyFoldersIconStudy));
        list.add(new FolderIconPreset("news", R.drawable.mirrly_folder_news, R.string.MirrlyFoldersIconNews));
        list.add(new FolderIconPreset("star", R.drawable.mirrly_folder_star, R.string.MirrlyFoldersIconStar));
        list.add(new FolderIconPreset("games", R.drawable.mirrly_folder_games, R.string.MirrlyFoldersIconGames));
        list.add(new FolderIconPreset("music", R.drawable.mirrly_folder_music, R.string.MirrlyFoldersIconMusic));
        list.add(new FolderIconPreset("media", R.drawable.mirrly_folder_media, R.string.MirrlyFoldersIconMedia));
        list.add(new FolderIconPreset("finance", R.drawable.mirrly_folder_finance, R.string.MirrlyFoldersIconFinance));
        list.add(new FolderIconPreset("shop", R.drawable.mirrly_folder_shop, R.string.MirrlyFoldersIconShop));
        list.add(new FolderIconPreset("travel", R.drawable.mirrly_folder_travel, R.string.MirrlyFoldersIconTravel));
        list.add(new FolderIconPreset("home", R.drawable.mirrly_folder_home, R.string.MirrlyFoldersIconHome));
        list.add(new FolderIconPreset("code", R.drawable.mirrly_folder_code, R.string.MirrlyFoldersIconCode));
        list.add(new FolderIconPreset("archive", R.drawable.mirrly_folder_archive, R.string.MirrlyFoldersIconArchive));
        ICON_PRESETS = Collections.unmodifiableList(list);
        for (FolderIconPreset p : ICON_PRESETS) {
            PRESET_BY_KEY.put(p.key, p);
        }
    }

    private static final Object LOCK = new Object();
    private static final ConcurrentHashMap<String, IconChoice> ICON_CACHE = new ConcurrentHashMap<>();

    private static volatile boolean loaded = false;
    private static volatile boolean chatMenuAddToFolderEnabled = true;
    private static volatile int tabStyle = TAB_STYLE_TEXT;
    private static volatile boolean autoIconFallbackEnabled = true;
    private static volatile boolean hideAllChatsTab = false;
    private static volatile int counterMode = COUNTER_ALL;

    private MirrlyFoldersConfig() {
    }

    @Nullable
    private static SharedPreferences getPrefs() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return null;
        }
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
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
            if (prefs != null) {
                chatMenuAddToFolderEnabled = prefs.getBoolean(KEY_CHAT_MENU_ADD, true);
                tabStyle = clampTabStyle(prefs.getInt(KEY_TAB_STYLE, TAB_STYLE_TEXT));
                autoIconFallbackEnabled = prefs.getBoolean(KEY_AUTO_ICON_FALLBACK, true);
                hideAllChatsTab = prefs.getBoolean(KEY_HIDE_ALL_CHATS, false);
                counterMode = clampCounterMode(prefs.getInt(KEY_COUNTER_MODE, COUNTER_ALL));

                Map<String, ?> all = prefs.getAll();
                if (all != null) {
                    for (Map.Entry<String, ?> entry : all.entrySet()) {
                        String key = entry.getKey();
                        if (key != null && key.startsWith(KEY_ICON_PREFIX) && entry.getValue() instanceof String) {
                            IconChoice parsed = parseChoice((String) entry.getValue());
                            if (!parsed.isNone()) {
                                ICON_CACHE.put(key, parsed);
                            }
                        }
                    }
                }
            }
            loaded = true;
        }
    }

    private static int clampTabStyle(int value) {
        if (value < TAB_STYLE_TEXT || value > TAB_STYLE_ICON_ONLY) {
            return TAB_STYLE_TEXT;
        }
        return value;
    }

    private static int clampCounterMode(int value) {
        if (value < COUNTER_ALL || value > COUNTER_HIDE) {
            return COUNTER_ALL;
        }
        return value;
    }

    private static String iconPrefKey(int account, int filterId) {
        return KEY_ICON_PREFIX + account + "_icon_" + filterId;
    }

    private static IconChoice parseChoice(@Nullable String raw) {
        if (TextUtils.isEmpty(raw)) {
            return IconChoice.NONE;
        }
        if (raw.startsWith("v:")) {
            String key = raw.substring(2);
            FolderIconPreset preset = PRESET_BY_KEY.get(key);
            if (preset != null) {
                return IconChoice.vector(preset);
            }
        } else if (raw.startsWith("e:")) {
            String emoji = raw.substring(2).trim();
            if (!TextUtils.isEmpty(emoji)) {
                return IconChoice.emoji(emoji);
            }
        }
        return IconChoice.NONE;
    }

    @Nullable
    public static FolderIconPreset findPreset(@Nullable String key) {
        if (TextUtils.isEmpty(key)) {
            return null;
        }
        return PRESET_BY_KEY.get(key);
    }

    public static boolean isChatMenuAddToFolderEnabled() {
        load();
        return chatMenuAddToFolderEnabled;
    }

    public static void setChatMenuAddToFolderEnabled(boolean enabled) {
        load();
        if (chatMenuAddToFolderEnabled == enabled) {
            return;
        }
        chatMenuAddToFolderEnabled = enabled;
        SharedPreferences prefs = getPrefs();
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_CHAT_MENU_ADD, enabled).apply();
        }
        notifyChanged();
    }

    public static int getTabStyle() {
        load();
        return tabStyle;
    }

    public static void setTabStyle(int style) {
        load();
        int clamped = clampTabStyle(style);
        if (tabStyle == clamped) {
            return;
        }
        tabStyle = clamped;
        SharedPreferences prefs = getPrefs();
        if (prefs != null) {
            prefs.edit().putInt(KEY_TAB_STYLE, clamped).apply();
        }
        notifyChanged();
    }

    public static boolean isAutoIconFallbackEnabled() {
        load();
        return autoIconFallbackEnabled;
    }

    public static void setAutoIconFallbackEnabled(boolean enabled) {
        load();
        if (autoIconFallbackEnabled == enabled) {
            return;
        }
        autoIconFallbackEnabled = enabled;
        SharedPreferences prefs = getPrefs();
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_AUTO_ICON_FALLBACK, enabled).apply();
        }
        notifyChanged();
    }

    public static boolean isHideAllChats() {
        load();
        return hideAllChatsTab;
    }

    public static void setHideAllChats(boolean hide) {
        load();
        if (hideAllChatsTab == hide) {
            return;
        }
        hideAllChatsTab = hide;
        SharedPreferences prefs = getPrefs();
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_HIDE_ALL_CHATS, hide).apply();
        }
        notifyChanged();
    }

    public static int getCounterMode() {
        load();
        return counterMode;
    }

    public static void setCounterMode(int mode) {
        load();
        int clamped = clampCounterMode(mode);
        if (counterMode == clamped) {
            return;
        }
        counterMode = clamped;
        SharedPreferences prefs = getPrefs();
        if (prefs != null) {
            prefs.edit().putInt(KEY_COUNTER_MODE, clamped).apply();
        }
        notifyChanged();
    }

    @NonNull
    public static IconChoice getFolderIcon(int account, int filterId) {
        load();
        IconChoice choice = ICON_CACHE.get(iconPrefKey(account, filterId));
        return choice != null ? choice : IconChoice.NONE;
    }

    public static void setFolderVectorIcon(int account, int filterId, @NonNull String key) {
        load();
        FolderIconPreset preset = PRESET_BY_KEY.get(key);
        if (preset == null) {
            return;
        }
        String prefKey = iconPrefKey(account, filterId);
        ICON_CACHE.put(prefKey, IconChoice.vector(preset));
        SharedPreferences prefs = getPrefs();
        SharedPreferences.Editor editor = prefs != null ? prefs.edit() : null;
        if (editor != null) {
            editor.putString(prefKey, "v:" + preset.key);
            if (tabStyle == TAB_STYLE_TEXT) {
                tabStyle = TAB_STYLE_ICON_ONLY;
                editor.putInt(KEY_TAB_STYLE, TAB_STYLE_ICON_ONLY);
            }
            editor.apply();
        } else if (tabStyle == TAB_STYLE_TEXT) {
            tabStyle = TAB_STYLE_ICON_ONLY;
        }
        notifyChanged();
    }

    public static void setFolderEmoji(int account, int filterId, @NonNull String emoji) {
        load();
        String trimmed = emoji.trim();
        if (TextUtils.isEmpty(trimmed)) {
            return;
        }
        String prefKey = iconPrefKey(account, filterId);
        ICON_CACHE.put(prefKey, IconChoice.emoji(trimmed));
        SharedPreferences prefs = getPrefs();
        SharedPreferences.Editor editor = prefs != null ? prefs.edit() : null;
        if (editor != null) {
            editor.putString(prefKey, "e:" + trimmed);
            if (tabStyle == TAB_STYLE_TEXT) {
                tabStyle = TAB_STYLE_ICON_ONLY;
                editor.putInt(KEY_TAB_STYLE, TAB_STYLE_ICON_ONLY);
            }
            editor.apply();
        } else if (tabStyle == TAB_STYLE_TEXT) {
            tabStyle = TAB_STYLE_ICON_ONLY;
        }
        notifyChanged();
    }

    public static void clearFolderIcon(int account, int filterId) {
        load();
        String prefKey = iconPrefKey(account, filterId);
        if (ICON_CACHE.remove(prefKey) == null) {
            return;
        }
        SharedPreferences prefs = getPrefs();
        if (prefs != null) {
            prefs.edit().remove(prefKey).apply();
        }
        notifyChanged();
    }

    public static void clearAllFolderIcons(int account) {
        load();
        String prefix = KEY_ICON_PREFIX + account + "_icon_";
        boolean removedAny = false;
        SharedPreferences prefs = getPrefs();
        SharedPreferences.Editor editor = prefs != null ? prefs.edit() : null;
        for (String key : new ArrayList<>(ICON_CACHE.keySet())) {
            if (key.startsWith(prefix)) {
                ICON_CACHE.remove(key);
                if (editor != null) {
                    editor.remove(key);
                }
                removedAny = true;
            }
        }
        if (editor != null && removedAny) {
            editor.apply();
        }
        if (removedAny) {
            notifyChanged();
        }
    }

    public static int getCustomIconCount(int account) {
        load();
        String prefix = KEY_ICON_PREFIX + account + "_icon_";
        int count = 0;
        for (String key : ICON_CACHE.keySet()) {
            if (key.startsWith(prefix)) {
                count++;
            }
        }
        return count;
    }

    @DrawableRes
    public static int resolveAutoIconRes(@Nullable MessagesController.DialogFilter filter, boolean isDefault) {
        if (isDefault || filter == null) {
            return R.drawable.mirrly_folder_all;
        }
        int flags = filter.flags;
        if ((flags & MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_READ) != 0
                && (flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) {
            return R.drawable.mirrly_folder_unread;
        }
        int chatMask = flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS;
        if (chatMask == MessagesController.DIALOG_FILTER_FLAG_CHANNELS) {
            return R.drawable.mirrly_folder_channels;
        }
        if (chatMask == MessagesController.DIALOG_FILTER_FLAG_GROUPS) {
            return R.drawable.mirrly_folder_groups;
        }
        if (chatMask == MessagesController.DIALOG_FILTER_FLAG_BOTS) {
            return R.drawable.mirrly_folder_bots;
        }
        if (chatMask == MessagesController.DIALOG_FILTER_FLAG_CONTACTS
                || chatMask == (MessagesController.DIALOG_FILTER_FLAG_CONTACTS | MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS)) {
            return R.drawable.mirrly_folder_personal;
        }
        if ((flags & MessagesController.DIALOG_FILTER_FLAG_ONLY_ARCHIVED) != 0) {
            return R.drawable.mirrly_folder_archive;
        }
        return R.drawable.mirrly_folder_folder;
    }

    @NonNull
    public static TabPresentation resolveTabPresentation(
            int account,
            @Nullable MessagesController.DialogFilter filter,
            boolean isDefault,
            @Nullable String originalTitle,
            @Nullable ArrayList<TLRPC.MessageEntity> originalEntities
    ) {
        load();
        String safeTitle = originalTitle != null ? originalTitle : "";
        int style = tabStyle;
        if (style == TAB_STYLE_TEXT) {
            return new TabPresentation(safeTitle, originalEntities, 0, false, false, safeTitle);
        }

        int filterId = (isDefault || filter == null) ? DEFAULT_FILTER_ID : filter.id;
        IconChoice choice = getFolderIcon(account, filterId);

        if (style == TAB_STYLE_ICON_ONLY) {
            if (choice.isVector()) {
                return new TabPresentation("", null, choice.drawableRes, true, true, safeTitle);
            }
            if (choice.isEmoji()) {
                return new TabPresentation(choice.emoji, null, 0, false, true, safeTitle);
            }
            if (autoIconFallbackEnabled) {
                int autoRes = resolveAutoIconRes(filter, isDefault);
                return new TabPresentation("", null, autoRes, true, true, safeTitle);
            }
            return new TabPresentation(safeTitle, originalEntities, 0, false, false, safeTitle);
        }

        // TAB_STYLE_ICON_AND_TEXT
        if (choice.isVector()) {
            return new TabPresentation(safeTitle, originalEntities, choice.drawableRes, false, false, safeTitle);
        }
        if (choice.isEmoji()) {
            String prefix = choice.emoji + " ";
            String combined = prefix + safeTitle;
            ArrayList<TLRPC.MessageEntity> shifted = shiftCustomEntities(originalEntities, prefix.length());
            return new TabPresentation(combined, shifted, 0, false, isDefault, safeTitle);
        }
        if (autoIconFallbackEnabled) {
            int autoRes = resolveAutoIconRes(filter, isDefault);
            return new TabPresentation(safeTitle, originalEntities, autoRes, false, false, safeTitle);
        }
        return new TabPresentation(safeTitle, originalEntities, 0, false, false, safeTitle);
    }

    @Nullable
    private static ArrayList<TLRPC.MessageEntity> shiftCustomEntities(@Nullable ArrayList<TLRPC.MessageEntity> src, int delta) {
        if (src == null || src.isEmpty()) {
            return null;
        }
        ArrayList<TLRPC.MessageEntity> copy = new ArrayList<>(src.size());
        for (int i = 0; i < src.size(); i++) {
            TLRPC.MessageEntity e = src.get(i);
            if (e instanceof TLRPC.TL_messageEntityCustomEmoji) {
                TLRPC.TL_messageEntityCustomEmoji srcEmoji = (TLRPC.TL_messageEntityCustomEmoji) e;
                TLRPC.TL_messageEntityCustomEmoji dst = new TLRPC.TL_messageEntityCustomEmoji();
                dst.flags = srcEmoji.flags;
                dst.document_id = srcEmoji.document_id;
                dst.document = srcEmoji.document;
                dst.offset = srcEmoji.offset + delta;
                dst.length = srcEmoji.length;
                copy.add(dst);
            }
        }
        return copy;
    }

    @NonNull
    public static String getShortHubBadge(int account) {
        load();
        if (tabStyle == TAB_STYLE_ICON_ONLY) {
            return LocaleController.getString(R.string.MirrlyFoldersBadgeIcons);
        }
        if (tabStyle == TAB_STYLE_ICON_AND_TEXT) {
            return LocaleController.getString(R.string.MirrlyFoldersBadgeIconsPlus);
        }
        int customCount = getCustomIconCount(account);
        if (customCount > 0) {
            return String.valueOf(customCount);
        }
        return "";
    }

    private static void notifyChanged() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyFoldersSettingsChanged)
        );
    }
}
