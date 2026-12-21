package org.telegram.messenger.mirrly;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotChannelPostDraft;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.ButtonTemplate;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.LinkedChannelRef;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.ScheduledBotPost;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Per-bot-account encrypted local store for channel post drafts, button templates,
 * scheduled post queue, linked channels, published post IDs, and optional bot API token fallback.
 *
 * Protected at rest via AndroidKeyStore AES-256-GCM with AAD account binding, isolated from
 * standard exported SharedPreferences, and wiped automatically on account logout.
 */
public final class MirrlyBotPostStore {

    private static final String ROOT_DIR_NAME = "mirrly_bot_posts";
    private static final String STORE_FILE_NAME = "bot_posts_v1.enc";
    private static final String STORE_TMP_FILE_NAME = "bot_posts_v1.enc.tmp";
    private static final String MEDIA_DIR_NAME = "media";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEYSTORE_ALIAS_PREFIX = "mirrly_bot_posts_key_v1_a";
    private static final String CIPHER_ALGORITHM = "AES/GCM/NoPadding";
    private static final byte CONTAINER_FORMAT_VERSION = 1;
    private static final int GCM_TAG_BITS = 128;
    private static final int SCHEMA_VERSION = 1;
    private static final int MAX_STORE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_PUBLISHED_IDS = 500;
    private static final int MAX_TEMPLATES = 50;

    public static final int STANDALONE_STORE_SLOT = MirrlyBotPostModels.BOT_ACCOUNT_STANDALONE;

    private static final MirrlyBotPostStore[] INSTANCES = new MirrlyBotPostStore[UserConfig.MAX_ACCOUNT_COUNT];
    private static volatile MirrlyBotPostStore standaloneInstance;

    private final int botAccountId;
    private final String keyAlias;
    private final Object stateLock = new Object();
    private final Object ioLock = new Object();

    private final ConcurrentHashMap<Long, BotChannelPostDraft> draftsByChannel = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ScheduledBotPost> scheduledById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, LinkedChannelRef> linkedChannelsById = new ConcurrentHashMap<>();
    private final ArrayList<ButtonTemplate> templates = new ArrayList<>();
    private final LinkedHashSet<String> hiddenBuiltinPresetIds = new LinkedHashSet<>();
    private final LinkedHashMap<String, ButtonTemplate> builtinPresetOverrides = new LinkedHashMap<>();
    private final LinkedHashSet<String> publishedMessageKeys = new LinkedHashSet<>();
    private final ConcurrentHashMap<String, Long> publishedPublisherBotIds = new ConcurrentHashMap<>();

    public static final class EffectivePreset {
        @NonNull public final String id;
        @NonNull public final String title;
        @NonNull public final ArrayList<MirrlyBotPostModels.BotButtonRowSpec> rawRows;
        public final boolean isBuiltin;
        public final boolean isCustomized;

        public EffectivePreset(
                @NonNull String id,
                @NonNull String title,
                @NonNull List<MirrlyBotPostModels.BotButtonRowSpec> rawRows,
                boolean isBuiltin,
                boolean isCustomized
        ) {
            this.id = id;
            this.title = title;
            this.rawRows = new ArrayList<>(rawRows.size());
            for (int i = 0; i < rawRows.size(); i++) {
                MirrlyBotPostModels.BotButtonRowSpec row = rawRows.get(i);
                if (row != null && !row.buttons.isEmpty()) {
                    this.rawRows.add(row.copy());
                }
            }
            this.isBuiltin = isBuiltin;
            this.isCustomized = isCustomized;
        }
    }

    @Nullable
    private String encryptedScopedBotToken;
    private long ownerBotUserId;
    private volatile boolean initialized;
    private volatile boolean warmupStarted;

    private MirrlyBotPostStore(int botAccountId) {
        this.botAccountId = botAccountId;
        this.keyAlias = botAccountId == STANDALONE_STORE_SLOT
                ? "mirrly_bot_posts_key_v1_standalone"
                : (KEYSTORE_ALIAS_PREFIX + botAccountId);
    }

    @NonNull
    public static MirrlyBotPostStore getStandaloneInstance() {
        MirrlyBotPostStore local = standaloneInstance;
        if (local == null) {
            synchronized (MirrlyBotPostStore.class) {
                local = standaloneInstance;
                if (local == null) {
                    local = new MirrlyBotPostStore(STANDALONE_STORE_SLOT);
                    standaloneInstance = local;
                }
            }
        }
        return local;
    }

    @NonNull
    public static MirrlyBotPostStore getForContext(int botAccountId, long standaloneBotId) {
        if (standaloneBotId > 0L || botAccountId == STANDALONE_STORE_SLOT) {
            return getStandaloneInstance();
        }
        return getInstance(botAccountId);
    }

    @NonNull
    public static MirrlyBotPostStore getForDraft(@Nullable BotChannelPostDraft draft) {
        if (draft != null && draft.isStandaloneBot()) {
            return getStandaloneInstance();
        }
        return getInstance(draft != null ? draft.botAccountId : 0);
    }

    @NonNull
    public static MirrlyBotPostStore getInstance(int botAccountId) {
        if (botAccountId == STANDALONE_STORE_SLOT) {
            return getStandaloneInstance();
        }
        int safeAccount = botAccountId >= 0 && botAccountId < UserConfig.MAX_ACCOUNT_COUNT ? botAccountId : 0;
        MirrlyBotPostStore instance = INSTANCES[safeAccount];
        if (instance == null) {
            synchronized (MirrlyBotPostStore.class) {
                instance = INSTANCES[safeAccount];
                if (instance == null) {
                    instance = new MirrlyBotPostStore(safeAccount);
                    INSTANCES[safeAccount] = instance;
                }
            }
        }
        return instance;
    }

    public static void wipeAccount(int account) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            return;
        }
        getInstance(account).wipeAllAccountData();
    }

    public static void warmupAllAuthorizedBots() {
        getStandaloneInstance().warmupAsync();
        MirrlyStandaloneBotStore.getInstance().warmupAsync();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (MirrlyBotSessionHelper.isBotSession(a)) {
                getInstance(a).warmupAsync();
            }
        }
    }

    @NonNull
    public static ArrayList<Integer> getAuthorizedBotAccounts() {
        ArrayList<Integer> accounts = new ArrayList<>();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (MirrlyBotSessionHelper.isBotSession(a)) {
                accounts.add(a);
            }
        }
        return accounts;
    }

    @NonNull
    public static ArrayList<ScheduledBotPost> getAllScheduledPostsAcrossAccounts() {
        ArrayList<ScheduledBotPost> all = new ArrayList<>();
        all.addAll(getStandaloneInstance().getScheduledPosts());
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (MirrlyBotSessionHelper.isBotSession(a)) {
                all.addAll(getInstance(a).getScheduledPosts());
            }
        }
        Collections.sort(all, (a, b) -> Long.compare(a.scheduledAtMillis, b.scheduledAtMillis));
        return all;
    }

    @NonNull
    public static ArrayList<ScheduledBotPost> getScheduledPostsForChannelAcrossBots(long rawChannelId) {
        long cid = Math.abs(rawChannelId);
        ArrayList<ScheduledBotPost> out = new ArrayList<>();
        if (cid <= 0L) {
            return out;
        }
        out.addAll(getStandaloneInstance().getScheduledPostsForChannel(cid));
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!MirrlyBotSessionHelper.isBotSession(a)) {
                continue;
            }
            out.addAll(getInstance(a).getScheduledPostsForChannel(cid));
        }
        Collections.sort(out, (a, b) -> Long.compare(a.scheduledAtMillis, b.scheduledAtMillis));
        return out;
    }

    public static boolean isMessagePublishedByAnyAuthorizedBot(long rawChannelId, int msgId) {
        return findPublisherBotAccountForMessage(rawChannelId, msgId) >= 0;
    }

    public static int findPublisherBotAccountForMessage(long rawChannelId, int msgId) {
        long cid = Math.abs(rawChannelId);
        if (cid <= 0L || msgId <= 0) {
            return -1;
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!MirrlyBotSessionHelper.isBotSession(a)) {
                continue;
            }
            if (getInstance(a).wasPublishedByThisBot(cid, msgId)) {
                return a;
            }
        }
        return -1;
    }

    public void warmupAsync() {
        if (initialized || warmupStarted) {
            return;
        }
        warmupStarted = true;
        Utilities.globalQueue.postRunnable(this::ensureInit);
    }

    public void ensureInit() {
        if (initialized) {
            return;
        }
        synchronized (stateLock) {
            if (initialized) {
                return;
            }
            if (ApplicationLoader.applicationContext != null) {
                loadEncryptedLocked();
            }
            initialized = true;
        }
    }

    public int getBotAccountId() {
        return botAccountId;
    }

    public void setBotToken(@Nullable String rawToken) {
        ensureInit();
        MirrlyBotSessionHelper.ParsedBotToken parsed = MirrlyBotSessionHelper.parseToken(rawToken);
        synchronized (stateLock) {
            encryptedScopedBotToken = parsed != null ? parsed.token : null;
            if (parsed != null && ownerBotUserId == 0L) {
                ownerBotUserId = parsed.botId;
            }
            persistAsyncLocked();
        }
        MirrlyBotPostDispatcher.clearAllAdminCaches();
        notifyUpdated();
    }

    @Nullable
    public String getBotToken() {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return null;
        }
        ensureInit();
        synchronized (stateLock) {
            return encryptedScopedBotToken;
        }
    }

    public boolean hasBotToken() {
        return !TextUtils.isEmpty(getBotToken());
    }

    public void upsertLinkedChannel(@NonNull LinkedChannelRef ref) {
        if (ref.channelId <= 0L) {
            return;
        }
        ensureInit();
        synchronized (stateLock) {
            LinkedChannelRef existing = linkedChannelsById.get(ref.channelId);
            LinkedChannelRef merged = ref.copy();
            if (existing != null) {
                if (TextUtils.isEmpty(merged.title)) {
                    merged.title = existing.title;
                }
                if (TextUtils.isEmpty(merged.username)) {
                    merged.username = existing.username;
                }
                if (merged.accessHash == 0L) {
                    merged.accessHash = existing.accessHash;
                }
                if (merged.lastOpenedAtMs == 0L) {
                    merged.lastOpenedAtMs = existing.lastOpenedAtMs;
                }
            }
            linkedChannelsById.put(merged.channelId, merged);
            persistAsyncLocked();
        }
        notifyUpdated();
    }

    @Nullable
    public LinkedChannelRef getLinkedChannel(long rawChannelId) {
        long cid = Math.abs(rawChannelId);
        if (cid <= 0L) {
            return null;
        }
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return null;
        }
        ensureInit();
        synchronized (stateLock) {
            LinkedChannelRef ref = linkedChannelsById.get(cid);
            return ref != null ? ref.copy() : null;
        }
    }

    @NonNull
    public ArrayList<LinkedChannelRef> getLinkedChannels() {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return new ArrayList<>();
        }
        ensureInit();
        ArrayList<LinkedChannelRef> out = new ArrayList<>();
        synchronized (stateLock) {
            for (LinkedChannelRef ref : linkedChannelsById.values()) {
                out.add(ref.copy());
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.lastOpenedAtMs, a.lastOpenedAtMs));
        return out;
    }

    public void removeLinkedChannel(long rawChannelId) {
        long cid = Math.abs(rawChannelId);
        ensureInit();
        synchronized (stateLock) {
            if (linkedChannelsById.remove(cid) != null) {
                persistAsyncLocked();
            }
        }
        notifyUpdated();
    }

    @Nullable
    public BotChannelPostDraft getDraft(long rawChannelId) {
        long cid = Math.abs(rawChannelId);
        if (cid <= 0L) {
            return null;
        }
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return null;
        }
        ensureInit();
        synchronized (stateLock) {
            BotChannelPostDraft draft = draftsByChannel.get(cid);
            return draft != null ? draft.copy() : null;
        }
    }

    public void saveDraft(@NonNull BotChannelPostDraft draft) {
        if (draft.channelId <= 0L) {
            return;
        }
        ensureInit();
        BotChannelPostDraft copy = draft.copy();
        copy.botAccountId = botAccountId;
        copy.updatedAtMs = System.currentTimeMillis();
        synchronized (stateLock) {
            draftsByChannel.put(copy.channelId, copy);
            persistAsyncLocked();
        }
    }

    public void clearDraft(long rawChannelId) {
        long cid = Math.abs(rawChannelId);
        ensureInit();
        synchronized (stateLock) {
            BotChannelPostDraft removed = draftsByChannel.remove(cid);
            if (removed != null) {
                if (!isMediaPathReferencedByScheduleLocked(removed.mediaPath)) {
                    deleteOwnedMediaFileQuietly(removed.mediaPath);
                }
                persistAsyncLocked();
            }
        }
    }

    @NonNull
    public ArrayList<ButtonTemplate> getTemplates() {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return new ArrayList<>();
        }
        ensureInit();
        ArrayList<ButtonTemplate> out = new ArrayList<>();
        synchronized (stateLock) {
            for (int i = 0; i < templates.size(); i++) {
                ButtonTemplate t = templates.get(i);
                out.add(new ButtonTemplate(t.id, t.name, t.rows, t.createdAtMs));
            }
        }
        return out;
    }

    public void saveTemplate(@NonNull String name, @NonNull List<MirrlyBotPostModels.BotButtonRowSpec> rows) {
        saveOrUpdateTemplate(null, name, rows);
    }

    @NonNull
    public String saveOrUpdateTemplate(
            @Nullable String existingId,
            @NonNull String name,
            @NonNull List<MirrlyBotPostModels.BotButtonRowSpec> rows
    ) {
        String trimmed = name.trim();
        if (trimmed.isEmpty() || rows.isEmpty()) {
            return "";
        }
        ensureInit();
        String resultId;
        synchronized (stateLock) {
            int existingIdx = -1;
            if (!TextUtils.isEmpty(existingId)) {
                for (int i = 0; i < templates.size(); i++) {
                    if (existingId.equals(templates.get(i).id)) {
                        existingIdx = i;
                        break;
                    }
                }
            }
            if (existingIdx >= 0) {
                ButtonTemplate updated = new ButtonTemplate(existingId, trimmed, rows, templates.get(existingIdx).createdAtMs);
                templates.set(existingIdx, updated);
                resultId = existingId;
            } else {
                for (int i = 0; i < templates.size(); i++) {
                    if (trimmed.equalsIgnoreCase(templates.get(i).name)) {
                        templates.remove(i);
                        break;
                    }
                }
                resultId = UUID.randomUUID().toString();
                templates.add(0, new ButtonTemplate(resultId, trimmed, rows, System.currentTimeMillis()));
                while (templates.size() > MAX_TEMPLATES) {
                    templates.remove(templates.size() - 1);
                }
            }
            persistAsyncLocked();
        }
        notifyUpdated();
        return resultId;
    }

    public void saveBuiltinPresetOverride(
            @NonNull String builtinId,
            @NonNull String name,
            @NonNull List<MirrlyBotPostModels.BotButtonRowSpec> rows
    ) {
        String trimmed = name.trim();
        if (TextUtils.isEmpty(builtinId) || trimmed.isEmpty() || rows.isEmpty()) {
            return;
        }
        ensureInit();
        synchronized (stateLock) {
            hiddenBuiltinPresetIds.remove(builtinId);
            builtinPresetOverrides.put(builtinId, new ButtonTemplate(builtinId, trimmed, rows, System.currentTimeMillis()));
            persistAsyncLocked();
        }
        notifyUpdated();
    }

    public void hideBuiltinPreset(@NonNull String builtinId) {
        if (TextUtils.isEmpty(builtinId)) {
            return;
        }
        ensureInit();
        synchronized (stateLock) {
            builtinPresetOverrides.remove(builtinId);
            hiddenBuiltinPresetIds.add(builtinId);
            persistAsyncLocked();
        }
        notifyUpdated();
    }

    public void resetBuiltinPreset(@NonNull String builtinId) {
        if (TextUtils.isEmpty(builtinId)) {
            return;
        }
        ensureInit();
        boolean changed;
        synchronized (stateLock) {
            boolean removedOverride = builtinPresetOverrides.remove(builtinId) != null;
            boolean removedHidden = hiddenBuiltinPresetIds.remove(builtinId);
            changed = removedOverride || removedHidden;
            if (changed) {
                persistAsyncLocked();
            }
        }
        if (changed) {
            notifyUpdated();
        }
    }

    public void restoreDefaultBuiltinPresets() {
        ensureInit();
        boolean changed;
        synchronized (stateLock) {
            changed = !hiddenBuiltinPresetIds.isEmpty() || !builtinPresetOverrides.isEmpty();
            hiddenBuiltinPresetIds.clear();
            builtinPresetOverrides.clear();
            if (changed) {
                persistAsyncLocked();
            }
        }
        if (changed) {
            notifyUpdated();
        }
    }

    public boolean hasCustomizedBuiltins() {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return false;
        }
        ensureInit();
        synchronized (stateLock) {
            return !hiddenBuiltinPresetIds.isEmpty() || !builtinPresetOverrides.isEmpty();
        }
    }

    @NonNull
    public ArrayList<EffectivePreset> buildEffectivePresets(
            @Nullable String channelUsername,
            @Nullable MirrlyBotPostModels.PresetLabels labels
    ) {
        ensureInit();
        ArrayList<EffectivePreset> out = new ArrayList<>();
        ArrayList<MirrlyBotPostModels.BuiltinButtonPreset> defaults =
                MirrlyBotPostModels.buildBuiltinButtonPresets(channelUsername, labels);
        synchronized (stateLock) {
            for (int i = 0; i < templates.size(); i++) {
                ButtonTemplate t = templates.get(i);
                out.add(new EffectivePreset(t.id, t.name, t.rows, false, true));
            }
            for (int i = 0; i < defaults.size(); i++) {
                MirrlyBotPostModels.BuiltinButtonPreset def = defaults.get(i);
                if (hiddenBuiltinPresetIds.contains(def.id)) {
                    continue;
                }
                ButtonTemplate ov = builtinPresetOverrides.get(def.id);
                if (ov != null && !ov.rows.isEmpty()) {
                    out.add(new EffectivePreset(def.id, ov.name, ov.rows, true, true));
                } else {
                    out.add(new EffectivePreset(def.id, def.title, def.rows, true, false));
                }
            }
        }
        return out;
    }

    public void deleteTemplate(@NonNull String id) {
        ensureInit();
        boolean changed = false;
        synchronized (stateLock) {
            for (int i = 0; i < templates.size(); i++) {
                if (id.equals(templates.get(i).id)) {
                    templates.remove(i);
                    changed = true;
                    break;
                }
            }
            if (changed) {
                persistAsyncLocked();
            }
        }
        if (changed) {
            notifyUpdated();
        }
    }

    public void recordPublishedMessage(long rawChannelId, int messageId) {
        recordPublishedMessage(rawChannelId, messageId, 0L);
    }

    public void recordPublishedMessage(long rawChannelId, int messageId, long publisherBotId) {
        long cid = Math.abs(rawChannelId);
        if (cid <= 0L || messageId <= 0) {
            return;
        }
        ensureInit();
        String key = cid + "_" + messageId;
        synchronized (stateLock) {
            publishedMessageKeys.remove(key);
            publishedMessageKeys.add(key);
            if (publisherBotId > 0L) {
                publishedPublisherBotIds.put(key, publisherBotId);
            }
            while (publishedMessageKeys.size() > MAX_PUBLISHED_IDS) {
                Iterator<String> it = publishedMessageKeys.iterator();
                if (it.hasNext()) {
                    String evicted = it.next();
                    it.remove();
                    publishedPublisherBotIds.remove(evicted);
                }
            }
            persistAsyncLocked();
        }
    }

    public long findPublishedStandaloneBotId(long rawChannelId, int messageId) {
        long cid = Math.abs(rawChannelId);
        if (cid <= 0L || messageId <= 0) {
            return 0L;
        }
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return 0L;
        }
        ensureInit();
        synchronized (stateLock) {
            Long id = publishedPublisherBotIds.get(cid + "_" + messageId);
            return id != null ? id : 0L;
        }
    }

    public boolean wasPublishedByThisBot(long rawChannelId, int messageId) {
        long cid = Math.abs(rawChannelId);
        if (cid <= 0L || messageId <= 0) {
            return false;
        }
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return false;
        }
        ensureInit();
        synchronized (stateLock) {
            return publishedMessageKeys.contains(cid + "_" + messageId);
        }
    }

    public void upsertScheduledPost(@NonNull ScheduledBotPost post) {
        ensureInit();
        ScheduledBotPost copy = post.copy();
        copy.draft.botAccountId = botAccountId;
        synchronized (stateLock) {
            scheduledById.put(copy.id, copy);
            persistSynchronouslyLocked();
        }
        notifyUpdated();
    }

    @Nullable
    public ScheduledBotPost getScheduledPost(@Nullable String id) {
        if (TextUtils.isEmpty(id)) {
            return null;
        }
        ensureInit();
        synchronized (stateLock) {
            ScheduledBotPost post = scheduledById.get(id);
            return post != null ? post.copy() : null;
        }
    }

    @NonNull
    public ArrayList<ScheduledBotPost> getScheduledPosts() {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return new ArrayList<>();
        }
        ensureInit();
        ArrayList<ScheduledBotPost> out = new ArrayList<>();
        synchronized (stateLock) {
            for (ScheduledBotPost post : scheduledById.values()) {
                out.add(post.copy());
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(a.scheduledAtMillis, b.scheduledAtMillis));
        return out;
    }

    @NonNull
    public ArrayList<ScheduledBotPost> getScheduledPostsForChannel(long rawChannelId) {
        long cid = Math.abs(rawChannelId);
        ArrayList<ScheduledBotPost> all = getScheduledPosts();
        ArrayList<ScheduledBotPost> filtered = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            ScheduledBotPost post = all.get(i);
            if (post.draft.channelId == cid) {
                filtered.add(post);
            }
        }
        return filtered;
    }

    public void removeScheduledPost(@Nullable String id) {
        if (TextUtils.isEmpty(id)) {
            return;
        }
        ensureInit();
        ScheduledBotPost removed;
        synchronized (stateLock) {
            removed = scheduledById.remove(id);
            if (removed != null) {
                if (!isMediaPathReferencedByDraftOrScheduleLocked(removed.draft.mediaPath)) {
                    deleteOwnedMediaFileQuietly(removed.draft.mediaPath);
                }
                persistSynchronouslyLocked();
            }
        }
        if (removed != null) {
            notifyUpdated();
        }
    }

    /**
     * Copies external user-picked media into this bot account's private storage directory
     * so scheduled posts survive URI permission expiry and device reboots.
     */
    @Nullable
    public String copyMediaToPrivateStore(@Nullable Context context, @Nullable String sourcePathOrUri) {
        if (TextUtils.isEmpty(sourcePathOrUri)) {
            return null;
        }
        File mediaDir = getMediaDir();
        if (mediaDir == null) {
            return null;
        }
        try {
            File canonicalMediaDir = mediaDir.getCanonicalFile();
            if (!sourcePathOrUri.startsWith("content://") && !sourcePathOrUri.startsWith("file://")) {
                File srcFile = new File(sourcePathOrUri);
                if (srcFile.exists() && srcFile.isFile()) {
                    if (isInsideDir(canonicalMediaDir, srcFile.getCanonicalFile())) {
                        return srcFile.getAbsolutePath();
                    }
                    String ext = extractSafeExtension(srcFile.getName());
                    File dst = new File(canonicalMediaDir, "media_" + UUID.randomUUID().toString() + ext);
                    File tmp = new File(canonicalMediaDir, dst.getName() + ".tmp");
                    try (FileInputStream in = new FileInputStream(srcFile);
                         FileOutputStream out = new FileOutputStream(tmp, false)) {
                        copyStreamBounded(in, out, 2L * 1024L * 1024L * 1024L);
                        out.flush();
                        out.getFD().sync();
                    }
                    if (!tmp.renameTo(dst)) {
                        tmp.delete();
                        return null;
                    }
                    return dst.getAbsolutePath();
                }
            } else if (context != null) {
                Uri uri = Uri.parse(sourcePathOrUri);
                if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
                    return copyMediaToPrivateStore(context, uri.getPath());
                }
                ContentResolver cr = context.getContentResolver();
                if (cr == null) {
                    return null;
                }
                String ext = "";
                String mime = cr.getType(uri);
                if (!TextUtils.isEmpty(mime) && mime.contains("/")) {
                    String sub = mime.substring(mime.indexOf('/') + 1).replaceAll("[^A-Za-z0-9]", "");
                    if (!sub.isEmpty() && sub.length() <= 8) {
                        ext = "." + sub;
                    }
                }
                File dst = new File(canonicalMediaDir, "media_" + UUID.randomUUID().toString() + ext);
                File tmp = new File(canonicalMediaDir, dst.getName() + ".tmp");
                try (InputStream in = cr.openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(tmp, false)) {
                    if (in == null) {
                        return null;
                    }
                    copyStreamBounded(in, out, 2L * 1024L * 1024L * 1024L);
                    out.flush();
                    out.getFD().sync();
                }
                if (!tmp.renameTo(dst)) {
                    tmp.delete();
                    return null;
                }
                return dst.getAbsolutePath();
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return null;
    }

    public void deleteOwnedMediaFileQuietly(@Nullable String path) {
        if (TextUtils.isEmpty(path)) {
            return;
        }
        File mediaDir = getMediaDir();
        if (mediaDir == null) {
            return;
        }
        try {
            File dirCanon = mediaDir.getCanonicalFile();
            File target = new File(path).getCanonicalFile();
            if (target.exists() && target.isFile() && isInsideDir(dirCanon, target)) {
                target.delete();
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public void wipeAllAccountData() {
        synchronized (stateLock) {
            wipeStateLocked();
            initialized = false;
            warmupStarted = false;
        }
        notifyUpdated();
    }

    private boolean isMediaPathReferencedByScheduleLocked(@Nullable String mediaPath) {
        if (TextUtils.isEmpty(mediaPath)) {
            return false;
        }
        for (ScheduledBotPost post : scheduledById.values()) {
            if (TextUtils.equals(mediaPath, post.draft.mediaPath)) {
                return true;
            }
        }
        return false;
    }

    private boolean isMediaPathReferencedByDraftOrScheduleLocked(@Nullable String mediaPath) {
        if (TextUtils.isEmpty(mediaPath)) {
            return false;
        }
        for (BotChannelPostDraft draft : draftsByChannel.values()) {
            if (TextUtils.equals(mediaPath, draft.mediaPath)) {
                return true;
            }
        }
        return isMediaPathReferencedByScheduleLocked(mediaPath);
    }

    private static boolean isInsideDir(@NonNull File parentCanon, @NonNull File childCanon) {
        String parentPath = parentCanon.getPath();
        String childPath = childCanon.getPath();
        if (!parentPath.endsWith(File.separator)) {
            parentPath = parentPath + File.separator;
        }
        return childPath.startsWith(parentPath);
    }

    private static String extractSafeExtension(@Nullable String fileName) {
        if (TextUtils.isEmpty(fileName)) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot >= fileName.length() - 1) {
            return "";
        }
        String rawExt = fileName.substring(dot + 1).replaceAll("[^A-Za-z0-9]", "");
        if (rawExt.isEmpty() || rawExt.length() > 8) {
            return "";
        }
        return "." + rawExt;
    }

    private static void copyStreamBounded(@NonNull InputStream in, @NonNull FileOutputStream out, long maxBytes) throws IOException {
        byte[] buf = new byte[16384];
        long total = 0L;
        int read;
        while ((read = in.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Media exceeds max bounded size");
            }
            out.write(buf, 0, read);
        }
    }

    private void persistAsyncLocked() {
        final String jsonSnapshot = serializeSnapshotLocked();
        Utilities.globalQueue.postRunnable(() -> {
            synchronized (ioLock) {
                writeEncryptedSnapshot(jsonSnapshot);
            }
        });
    }

    private void persistSynchronouslyLocked() {
        final String jsonSnapshot = serializeSnapshotLocked();
        synchronized (ioLock) {
            writeEncryptedSnapshot(jsonSnapshot);
        }
    }

    @NonNull
    private String serializeSnapshotLocked() {
        long activeUid = getActiveUserId();
        if (ownerBotUserId == 0L && activeUid != 0L) {
            ownerBotUserId = activeUid;
        }
        JsonObject root = new JsonObject();
        root.addProperty("v", SCHEMA_VERSION);
        root.addProperty("account", botAccountId);
        root.addProperty("owner_bot_user_id", ownerBotUserId);
        if (!TextUtils.isEmpty(encryptedScopedBotToken)) {
            root.addProperty("bot_token", encryptedScopedBotToken);
        }

        JsonArray linkedArr = new JsonArray();
        for (LinkedChannelRef ref : linkedChannelsById.values()) {
            linkedArr.add(MirrlyBotPostModels.linkedChannelToJson(ref));
        }
        root.add("linked_channels", linkedArr);

        JsonArray draftsArr = new JsonArray();
        for (BotChannelPostDraft draft : draftsByChannel.values()) {
            draftsArr.add(MirrlyBotPostModels.draftToJson(draft));
        }
        root.add("drafts", draftsArr);

        JsonArray templatesArr = new JsonArray();
        for (int i = 0; i < templates.size(); i++) {
            templatesArr.add(MirrlyBotPostModels.templateToJson(templates.get(i)));
        }
        root.add("templates", templatesArr);

        JsonArray hiddenBuiltinsArr = new JsonArray();
        for (String id : hiddenBuiltinPresetIds) {
            hiddenBuiltinsArr.add(id);
        }
        root.add("hidden_builtin_presets", hiddenBuiltinsArr);

        JsonArray overridesArr = new JsonArray();
        for (ButtonTemplate ov : builtinPresetOverrides.values()) {
            overridesArr.add(MirrlyBotPostModels.templateToJson(ov));
        }
        root.add("builtin_preset_overrides", overridesArr);

        JsonArray scheduledArr = new JsonArray();
        for (ScheduledBotPost post : scheduledById.values()) {
            scheduledArr.add(MirrlyBotPostModels.scheduledPostToJson(post));
        }
        root.add("scheduled", scheduledArr);

        JsonArray publishedArr = new JsonArray();
        for (String key : publishedMessageKeys) {
            publishedArr.add(key);
        }
        root.add("published_ids", publishedArr);

        JsonObject pubsObj = new JsonObject();
        for (Map.Entry<String, Long> entry : publishedPublisherBotIds.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0L) {
                pubsObj.addProperty(entry.getKey(), entry.getValue());
            }
        }
        root.add("published_publishers", pubsObj);

        return MirrlyBotPostModels.toJsonString(root);
    }

    private void loadEncryptedLocked() {
        clearInMemoryLocked();
        File storeFile = getStoreFile();
        if (storeFile == null || !storeFile.exists() || storeFile.length() == 0L) {
            ownerBotUserId = getActiveUserId();
            return;
        }
        byte[] blob;
        synchronized (ioLock) {
            blob = readFileBytesBounded(storeFile);
        }
        if (blob == null || blob.length < 3 || blob[0] != CONTAINER_FORMAT_VERSION) {
            FileLog.e("MirrlyBotPostStore: invalid header for account " + botAccountId);
            resetUnrecoverableLocked();
            return;
        }
        int ivLen = blob[1] & 0xFF;
        if (ivLen < 12 || 2 + ivLen >= blob.length) {
            FileLog.e("MirrlyBotPostStore: invalid IV length for account " + botAccountId);
            resetUnrecoverableLocked();
            return;
        }
        byte[] iv = new byte[ivLen];
        byte[] ciphertext = new byte[blob.length - 2 - ivLen];
        System.arraycopy(blob, 2, iv, 0, ivLen);
        System.arraycopy(blob, 2 + ivLen, ciphertext, 0, ciphertext.length);

        try {
            SecretKey key = getSecretKey(false);
            if (key == null) {
                if (!hasKeyStoreAlias()) {
                    resetUnrecoverableLocked();
                }
                return;
            }
            Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(getAadBytes());
            byte[] plain = cipher.doFinal(ciphertext);
            parseSnapshotLocked(new String(plain, StandardCharsets.UTF_8));
        } catch (KeyPermanentlyInvalidatedException e) {
            FileLog.e("MirrlyBotPostStore: Keystore key invalidated for account " + botAccountId, e);
            resetUnrecoverableLocked();
        } catch (GeneralSecurityException e) {
            FileLog.e("MirrlyBotPostStore: failed to decrypt store for account " + botAccountId, e);
            resetUnrecoverableLocked();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void parseSnapshotLocked(@Nullable String jsonStr) {
        JsonObject root = MirrlyBotPostModels.parseJsonObject(jsonStr);
        if (root == null) {
            ownerBotUserId = getActiveUserId();
            return;
        }
        long storedOwner = root.has("owner_bot_user_id") ? root.get("owner_bot_user_id").getAsLong() : 0L;
        long activeUid = getActiveUserId();
        if (storedOwner != 0L && activeUid != 0L && storedOwner != activeUid) {
            FileLog.w("MirrlyBotPostStore: userId mismatch on account " + botAccountId + ", wiping foreign store");
            wipeStateLocked();
            ownerBotUserId = activeUid;
            return;
        }
        ownerBotUserId = storedOwner != 0L ? storedOwner : activeUid;

        if (root.has("bot_token") && root.get("bot_token").isJsonPrimitive()) {
            MirrlyBotSessionHelper.ParsedBotToken parsed = MirrlyBotSessionHelper.parseToken(root.get("bot_token").getAsString());
            if (parsed != null && (ownerBotUserId == 0L || parsed.botId == ownerBotUserId)) {
                encryptedScopedBotToken = parsed.token;
            }
        }

        if (root.has("linked_channels") && root.get("linked_channels").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("linked_channels")) {
                if (el.isJsonObject()) {
                    LinkedChannelRef ref = MirrlyBotPostModels.linkedChannelFromJson(el.getAsJsonObject());
                    if (ref != null) {
                        linkedChannelsById.put(ref.channelId, ref);
                    }
                }
            }
        }

        if (root.has("drafts") && root.get("drafts").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("drafts")) {
                if (el.isJsonObject()) {
                    BotChannelPostDraft d = MirrlyBotPostModels.draftFromJson(el.getAsJsonObject());
                    if (d != null && d.channelId > 0L) {
                        draftsByChannel.put(d.channelId, d);
                    }
                }
            }
        }

        if (root.has("templates") && root.get("templates").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("templates")) {
                if (el.isJsonObject()) {
                    ButtonTemplate t = MirrlyBotPostModels.templateFromJson(el.getAsJsonObject());
                    if (t != null) {
                        templates.add(t);
                    }
                }
            }
        }

        if (root.has("hidden_builtin_presets") && root.get("hidden_builtin_presets").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("hidden_builtin_presets")) {
                if (el.isJsonPrimitive()) {
                    String hid = el.getAsString();
                    if (!TextUtils.isEmpty(hid)) {
                        hiddenBuiltinPresetIds.add(hid);
                    }
                }
            }
        }

        if (root.has("builtin_preset_overrides") && root.get("builtin_preset_overrides").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("builtin_preset_overrides")) {
                if (el.isJsonObject()) {
                    ButtonTemplate ov = MirrlyBotPostModels.templateFromJson(el.getAsJsonObject());
                    if (ov != null && !TextUtils.isEmpty(ov.id)) {
                        builtinPresetOverrides.put(ov.id, ov);
                    }
                }
            }
        }

        if (root.has("scheduled") && root.get("scheduled").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("scheduled")) {
                if (el.isJsonObject()) {
                    ScheduledBotPost p = MirrlyBotPostModels.scheduledPostFromJson(el.getAsJsonObject());
                    if (p != null) {
                        if (p.state == MirrlyBotPostModels.STATE_SENDING) {
                            p.state = MirrlyBotPostModels.STATE_PENDING;
                        }
                        scheduledById.put(p.id, p);
                    }
                }
            }
        }

        if (root.has("published_ids") && root.get("published_ids").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("published_ids")) {
                if (el.isJsonPrimitive()) {
                    publishedMessageKeys.add(el.getAsString());
                }
            }
        }

        if (root.has("published_publishers") && root.get("published_publishers").isJsonObject()) {
            JsonObject pubsObj = root.getAsJsonObject("published_publishers");
            for (Map.Entry<String, JsonElement> entry : pubsObj.entrySet()) {
                try {
                    long bid = entry.getValue().getAsLong();
                    if (bid > 0L && !TextUtils.isEmpty(entry.getKey())) {
                        publishedPublisherBotIds.put(entry.getKey(), bid);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void writeEncryptedSnapshot(@NonNull String jsonSnapshot) {
        if (ApplicationLoader.applicationContext == null) {
            return;
        }
        File dstFile = getStoreFile();
        File tmpFile = getStoreTempFile();
        if (dstFile == null || tmpFile == null) {
            return;
        }
        try {
            SecretKey key = getSecretKey(true);
            if (key == null) {
                return;
            }
            byte[] plain = jsonSnapshot.getBytes(StandardCharsets.UTF_8);
            Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            cipher.updateAAD(getAadBytes());
            byte[] iv = cipher.getIV();
            byte[] ciphertext = cipher.doFinal(plain);
            if (iv == null || iv.length == 0 || iv.length > 255) {
                throw new GeneralSecurityException("Invalid GCM IV length");
            }
            try (FileOutputStream fos = new FileOutputStream(tmpFile, false)) {
                fos.write(CONTAINER_FORMAT_VERSION);
                fos.write(iv.length & 0xFF);
                fos.write(iv);
                fos.write(ciphertext);
                fos.flush();
                fos.getFD().sync();
            }
            if (dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                if (!dstFile.delete() || !tmpFile.renameTo(dstFile)) {
                    throw new IOException("Unable to replace bot posts encrypted store");
                }
            } else if (!dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                throw new IOException("Unable to move bot posts encrypted store");
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void clearInMemoryLocked() {
        draftsByChannel.clear();
        scheduledById.clear();
        linkedChannelsById.clear();
        templates.clear();
        hiddenBuiltinPresetIds.clear();
        builtinPresetOverrides.clear();
        publishedMessageKeys.clear();
        publishedPublisherBotIds.clear();
        encryptedScopedBotToken = null;
    }

    private void resetUnrecoverableLocked() {
        clearInMemoryLocked();
        ownerBotUserId = getActiveUserId();
        deleteKeyStoreAliasQuietly();
        deleteAccountFilesQuietly();
    }

    private void wipeStateLocked() {
        clearInMemoryLocked();
        ownerBotUserId = 0L;
        if (ApplicationLoader.applicationContext != null) {
            synchronized (ioLock) {
                deleteKeyStoreAliasQuietly();
                deleteAccountFilesQuietly();
            }
        }
    }

    private void deleteAccountFilesQuietly() {
        File tmp = getStoreTempFile();
        if (tmp != null && tmp.exists()) {
            tmp.delete();
        }
        File store = getStoreFile();
        if (store != null && store.exists()) {
            store.delete();
        }
        File mediaDir = getMediaDir();
        if (mediaDir != null && mediaDir.exists()) {
            deleteDirectoryFilesQuietly(mediaDir);
        }
    }

    private static void deleteDirectoryFilesQuietly(@Nullable File dir) {
        if (dir == null || !dir.exists()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) {
                    deleteDirectoryFilesQuietly(f);
                }
                f.delete();
            }
        }
    }

    @Nullable
    private File getAccountDir() {
        File root = ApplicationLoader.getFilesDirFixed();
        if (root == null) {
            return null;
        }
        String subDir = botAccountId == STANDALONE_STORE_SLOT ? "standalone" : ("a" + botAccountId);
        File dir = new File(new File(root, ROOT_DIR_NAME), subDir);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    @Nullable
    private File getStoreFile() {
        File dir = getAccountDir();
        return dir != null ? new File(dir, STORE_FILE_NAME) : null;
    }

    @Nullable
    private File getStoreTempFile() {
        File dir = getAccountDir();
        return dir != null ? new File(dir, STORE_TMP_FILE_NAME) : null;
    }

    @Nullable
    public File getMediaDir() {
        File dir = getAccountDir();
        if (dir == null) {
            return null;
        }
        File mediaDir = new File(dir, MEDIA_DIR_NAME);
        if (!mediaDir.exists()) {
            mediaDir.mkdirs();
        }
        return mediaDir;
    }

    private long getActiveUserId() {
        if (botAccountId < 0) {
            return 0L;
        }
        try {
            return UserConfig.getInstance(botAccountId).getClientUserId();
        } catch (Throwable ignore) {
            return 0L;
        }
    }

    private byte[] getAadBytes() {
        String suffix = botAccountId == STANDALONE_STORE_SLOT ? "standalone" : String.valueOf(botAccountId);
        return ("MirrlyBotPosts:1:" + suffix).getBytes(StandardCharsets.UTF_8);
    }

    @Nullable
    private SecretKey getSecretKey(boolean createIfMissing) throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
        ks.load(null);
        if (ks.containsAlias(keyAlias)) {
            Key existing = ks.getKey(keyAlias, null);
            return existing instanceof SecretKey ? (SecretKey) existing : null;
        }
        if (!createIfMissing) {
            return null;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build();
        generator.init(spec);
        return generator.generateKey();
    }

    private boolean hasKeyStoreAlias() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            return ks.containsAlias(keyAlias);
        } catch (Throwable ignore) {
            return false;
        }
    }

    private void deleteKeyStoreAliasQuietly() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (ks.containsAlias(keyAlias)) {
                ks.deleteEntry(keyAlias);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    @Nullable
    private static byte[] readFileBytesBounded(@NonNull File file) {
        long len = file.length();
        if (len <= 0 || len > MAX_STORE_BYTES) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream baos = new ByteArrayOutputStream((int) len)) {
            byte[] buf = new byte[8192];
            int read;
            while ((read = fis.read(buf)) != -1) {
                baos.write(buf, 0, read);
            }
            return baos.toByteArray();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static void notifyUpdated() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyBotPostStoreDidUpdate)
        );
    }
}
