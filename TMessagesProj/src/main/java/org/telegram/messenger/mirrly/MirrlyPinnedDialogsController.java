package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Coordinates toggleable unlimited pinned chats across the main dialog list,
 * Archive, and custom dialog filters. Pinned chats up to Telegram's cloud limit
 * stay synced with the server; additional pins are tracked locally per account
 * and preserved across server syncs without sending overflow RPCs.
 */
public final class MirrlyPinnedDialogsController {

    private static final String PREFS_NAME = "mirrly_pinned_dialogs_v1";
    private static final String KEY_ENABLED = "unlimited_pinned_enabled";
    private static final String KEY_FOLDER_PREFIX = "local_folder_";
    private static final String KEY_FILTER_PREFIX = "local_filter_";

    private static final Object LOCK = new Object();
    private static volatile boolean loaded;
    private static volatile boolean unlimitedPinnedEnabled;
    private static final HashMap<String, LinkedHashSet<Long>> localFolderPins = new HashMap<>();
    private static final HashMap<String, LinkedHashSet<Long>> localFilterPins = new HashMap<>();

    private MirrlyPinnedDialogsController() {
    }

    public static void resetForTests() {
        synchronized (LOCK) {
            loaded = true;
            unlimitedPinnedEnabled = false;
            localFolderPins.clear();
            localFilterPins.clear();
        }
    }

    public static boolean isUnlimitedPinnedEnabled() {
        ensureLoaded();
        return unlimitedPinnedEnabled;
    }

    public static void setUnlimitedPinnedEnabled(boolean enabled) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            if (unlimitedPinnedEnabled == enabled) {
                return;
            }
            unlimitedPinnedEnabled = enabled;
            SharedPreferences prefs = getPrefs();
            if (prefs != null) {
                prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
            }
        }
    }

    public static boolean isLocalFolderPin(int account, int folderId, long dialogId) {
        if (dialogId == 0L || isEncryptedDialogId(dialogId)) {
            return false;
        }
        synchronized (LOCK) {
            ensureLoadedLocked();
            LinkedHashSet<Long> ids = localFolderPins.get(folderKey(account, folderId));
            return ids != null && ids.contains(dialogId);
        }
    }

    public static boolean shouldSkipFolderCloudSync(int account, int folderId, long dialogId) {
        if (isEncryptedDialogId(dialogId)) {
            return true;
        }
        return isUnlimitedPinnedEnabled() && isLocalFolderPin(account, folderId, dialogId);
    }

    public static boolean setLocalFolderPin(int account, int folderId, long dialogId, boolean local) {
        if (dialogId == 0L || isEncryptedDialogId(dialogId)) {
            return false;
        }
        synchronized (LOCK) {
            ensureLoadedLocked();
            return setPinLocked(localFolderPins, folderKey(account, folderId), KEY_FOLDER_PREFIX + folderKey(account, folderId), dialogId, local);
        }
    }

    @NonNull
    public static List<Long> getLocalFolderPinIds(int account, int folderId) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            LinkedHashSet<Long> ids = localFolderPins.get(folderKey(account, folderId));
            return ids == null ? new ArrayList<>() : new ArrayList<>(ids);
        }
    }

    public static boolean isLocalFilterPin(int account, int filterId, long dialogId) {
        if (dialogId == 0L || isEncryptedDialogId(dialogId)) {
            return false;
        }
        synchronized (LOCK) {
            ensureLoadedLocked();
            LinkedHashSet<Long> ids = localFilterPins.get(filterKey(account, filterId));
            return ids != null && ids.contains(dialogId);
        }
    }

    public static boolean shouldSkipFilterCloudSync(int account, int filterId, long dialogId) {
        if (isEncryptedDialogId(dialogId)) {
            return true;
        }
        return isUnlimitedPinnedEnabled() && isLocalFilterPin(account, filterId, dialogId);
    }

    public static boolean setLocalFilterPin(int account, int filterId, long dialogId, boolean local) {
        if (dialogId == 0L || isEncryptedDialogId(dialogId)) {
            return false;
        }
        synchronized (LOCK) {
            ensureLoadedLocked();
            return setPinLocked(localFilterPins, filterKey(account, filterId), KEY_FILTER_PREFIX + filterKey(account, filterId), dialogId, local);
        }
    }

    @NonNull
    public static List<Long> getLocalFilterPinIds(int account, int filterId) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            LinkedHashSet<Long> ids = localFilterPins.get(filterKey(account, filterId));
            return ids == null ? new ArrayList<>() : new ArrayList<>(ids);
        }
    }

    @NonNull
    public static HashMap<Integer, List<Long>> drainAccountLocalFolderPins(int account) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            return drainAccountPinsLocked(localFolderPins, account + "_", KEY_FOLDER_PREFIX);
        }
    }

    @NonNull
    public static HashMap<Integer, List<Long>> drainAccountLocalFilterPins(int account) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            return drainAccountPinsLocked(localFilterPins, account + "_", KEY_FILTER_PREFIX);
        }
    }

    /**
     * Classifies a newly pinned dialog in main/archive list as local overflow when
     * cloud slots are full and unlimited pinning is enabled.
     */
    public static boolean classifyNewPin(int account, int folderId, long dialogId, int currentCloudPinnedCount, int cloudLimit) {
        if (!isUnlimitedPinnedEnabled() || dialogId == 0L || isEncryptedDialogId(dialogId)) {
            return false;
        }
        if (isLocalFolderPin(account, folderId, dialogId)) {
            return true;
        }
        if (currentCloudPinnedCount >= Math.max(0, cloudLimit)) {
            setLocalFolderPin(account, folderId, dialogId, true);
            return true;
        }
        return false;
    }

    /**
     * Classifies a newly pinned dialog inside a folder filter as local overflow
     * once the folder's server limit or include limit is reached.
     */
    public static boolean classifyNewFilterPin(int account, int filterId, long dialogId, int currentCloudFilterPinnedCount, int cloudFilterPinnedLimit) {
        if (!isUnlimitedPinnedEnabled() || dialogId == 0L || isEncryptedDialogId(dialogId)) {
            return false;
        }
        if (isLocalFilterPin(account, filterId, dialogId)) {
            return true;
        }
        if (currentCloudFilterPinnedCount >= Math.max(0, cloudFilterPinnedLimit)) {
            setLocalFilterPin(account, filterId, dialogId, true);
            return true;
        }
        return false;
    }

    /**
     * Ensures ordered pinned dialogs never exceed cloudLimit in server reorder payloads
     * by promoting any excess regular dialogs to local overflow pins.
     */
    @NonNull
    public static List<Long> filterCloudIdsForReorder(int account, int folderId, @NonNull List<Long> orderedPinnedIds, int cloudLimit) {
        ArrayList<Long> cloudIds = new ArrayList<>();
        boolean unlimited = isUnlimitedPinnedEnabled();
        int cap = Math.max(0, cloudLimit);
        for (int i = 0, n = orderedPinnedIds.size(); i < n; i++) {
            long did = orderedPinnedIds.get(i);
            if (did == 0L || isEncryptedDialogId(did)) {
                continue;
            }
            if (unlimited && isLocalFolderPin(account, folderId, did)) {
                continue;
            }
            if (unlimited && cloudIds.size() >= cap) {
                setLocalFolderPin(account, folderId, did, true);
                continue;
            }
            cloudIds.add(did);
        }
        return cloudIds;
    }

    public static int getCloudPinnedLimit(int account, @NonNull MessagesController mc, int folderId) {
        boolean premium = UserConfig.getInstance(account).isPremium();
        if (folderId == 0) {
            int limit = premium
                    ? Math.max(mc.config.maxPinnedDialogsCountPremium.get(), mc.config.dialogFiltersPinnedLimitPremium.get())
                    : Math.max(mc.config.maxPinnedDialogsCountDefault.get(), mc.config.dialogFiltersPinnedLimitDefault.get());
            return Math.max(5, limit);
        }
        int folderLimit = premium ? mc.maxFolderPinnedDialogsCountPremium : mc.maxFolderPinnedDialogsCountDefault;
        return Math.max(5, folderLimit);
    }

    public static int getCloudFilterPinnedLimit(int account, @NonNull MessagesController mc) {
        boolean premium = UserConfig.getInstance(account).isPremium();
        int pinLimit = premium ? mc.maxFolderPinnedDialogsCountPremium : mc.maxFolderPinnedDialogsCountDefault;
        int includeLimit = getCloudFilterIncludeLimit(account, mc);
        return Math.max(5, Math.min(pinLimit, includeLimit));
    }

    public static int getCloudFilterIncludeLimit(int account, @NonNull MessagesController mc) {
        boolean premium = UserConfig.getInstance(account).isPremium();
        int includeLimit = premium ? mc.config.dialogFiltersChatsLimitPremium.get() : mc.config.dialogFiltersChatsLimitDefault.get();
        return Math.max(100, includeLimit);
    }

    public static boolean isPinnedTooMuchError(@Nullable TLRPC.TL_error error) {
        if (error == null || error.text == null) {
            return false;
        }
        return "PINNED_DIALOGS_TOO_MUCH".equals(error.text) || "PEERS_TOO_MUCH".equals(error.text);
    }

    private static boolean isEncryptedDialogId(long dialogId) {
        return (dialogId & 0x4000000000000000L) != 0 && (dialogId & 0x8000000000000000L) == 0;
    }

    private static String folderKey(int account, int folderId) {
        return account + "_" + folderId;
    }

    private static String filterKey(int account, int filterId) {
        return account + "_" + filterId;
    }

    @Nullable
    private static SharedPreferences getPrefs() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return null;
        }
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        synchronized (LOCK) {
            ensureLoadedLocked();
        }
    }

    private static void ensureLoadedLocked() {
        if (loaded) {
            return;
        }
        loaded = true;
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return;
        }
        unlimitedPinnedEnabled = prefs.getBoolean(KEY_ENABLED, false);
        Map<String, ?> all = prefs.getAll();
        if (all == null) {
            return;
        }
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            Object rawVal = entry.getValue();
            if (!(rawVal instanceof String)) {
                continue;
            }
            if (key.startsWith(KEY_FOLDER_PREFIX)) {
                String mapKey = key.substring(KEY_FOLDER_PREFIX.length());
                LinkedHashSet<Long> parsed = parseIds((String) rawVal);
                if (!parsed.isEmpty()) {
                    localFolderPins.put(mapKey, parsed);
                }
            } else if (key.startsWith(KEY_FILTER_PREFIX)) {
                String mapKey = key.substring(KEY_FILTER_PREFIX.length());
                LinkedHashSet<Long> parsed = parseIds((String) rawVal);
                if (!parsed.isEmpty()) {
                    localFilterPins.put(mapKey, parsed);
                }
            }
        }
    }

    private static boolean setPinLocked(
            HashMap<String, LinkedHashSet<Long>> map,
            String mapKey,
            String prefKey,
            long dialogId,
            boolean local
    ) {
        LinkedHashSet<Long> set = map.get(mapKey);
        boolean changed;
        if (local) {
            if (set == null) {
                set = new LinkedHashSet<>();
                map.put(mapKey, set);
            }
            changed = set.add(dialogId);
        } else {
            if (set == null) {
                return false;
            }
            changed = set.remove(dialogId);
            if (set.isEmpty()) {
                map.remove(mapKey);
                set = null;
            }
        }
        if (changed) {
            persistSetLocked(prefKey, set);
        }
        return changed;
    }

    private static HashMap<Integer, List<Long>> drainAccountPinsLocked(
            HashMap<String, LinkedHashSet<Long>> map,
            String accountPrefix,
            String prefPrefix
    ) {
        HashMap<Integer, List<Long>> drained = new HashMap<>();
        SharedPreferences prefs = getPrefs();
        SharedPreferences.Editor editor = prefs != null ? prefs.edit() : null;
        Iterator<Map.Entry<String, LinkedHashSet<Long>>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, LinkedHashSet<Long>> entry = it.next();
            String mapKey = entry.getKey();
            if (!mapKey.startsWith(accountPrefix)) {
                continue;
            }
            int scopeId;
            try {
                scopeId = Integer.parseInt(mapKey.substring(accountPrefix.length()));
            } catch (NumberFormatException ignored) {
                scopeId = 0;
            }
            LinkedHashSet<Long> values = entry.getValue();
            if (values != null && !values.isEmpty()) {
                drained.put(scopeId, new ArrayList<>(values));
            }
            it.remove();
            if (editor != null) {
                editor.remove(prefPrefix + mapKey);
            }
        }
        if (editor != null && !drained.isEmpty()) {
            editor.apply();
        }
        return drained;
    }

    private static void persistSetLocked(String prefKey, @Nullable Set<Long> set) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return;
        }
        if (set == null || set.isEmpty()) {
            prefs.edit().remove(prefKey).apply();
        } else {
            prefs.edit().putString(prefKey, serializeIds(set)).apply();
        }
    }

    private static String serializeIds(Collection<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (id == null || id == 0L) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }

    private static LinkedHashSet<Long> parseIds(@Nullable String raw) {
        LinkedHashSet<Long> result = new LinkedHashSet<>();
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        String[] parts = raw.split(",");
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                long value = Long.parseLong(trimmed);
                if (value != 0L) {
                    result.add(value);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }
}
