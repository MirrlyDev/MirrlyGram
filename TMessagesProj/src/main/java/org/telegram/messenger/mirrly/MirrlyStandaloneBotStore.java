package org.telegram.messenger.mirrly;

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
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotApiUserInfo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Isolated AES-256-GCM encrypted vault for standalone HTTPS Bot API tokens.
 * Tokens stored here are never connected via MTProto client sessions and are
 * omitted from drafts, intents, logs, and public UI projections.
 */
public final class MirrlyStandaloneBotStore {

    private static final String ROOT_DIR_NAME = "mirrly_bot_tokens";
    private static final String STORE_FILE_NAME = "tokens_v1.enc";
    private static final String STORE_TMP_FILE_NAME = "tokens_v1.enc.tmp";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEYSTORE_ALIAS = "mirrly_standalone_bot_vault_v1";
    private static final String CIPHER_ALGORITHM = "AES/GCM/NoPadding";
    private static final byte CONTAINER_FORMAT_VERSION = 1;
    private static final int GCM_TAG_BITS = 128;
    private static final int SCHEMA_VERSION = 1;
    private static final int MAX_STORE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_BOTS = 32;

    private static volatile MirrlyStandaloneBotStore instance;

    private final Object stateLock = new Object();
    private final Object ioLock = new Object();

    private final LinkedHashMap<Long, BotRecord> botsById = new LinkedHashMap<>();
    private final LinkedHashMap<Long, Long> channelDefaultBotIds = new LinkedHashMap<>();
    private long lastSelectedBotId;
    private volatile boolean initialized;
    private volatile boolean warmupStarted;

    private static final class BotRecord {
        long botUserId;
        @NonNull String username = "";
        @NonNull String firstName = "";
        @NonNull String token = "";
        long addedAtMs;
        long lastVerifiedAtMs;
        @NonNull final LinkedHashSet<Long> verifiedChannelIds = new LinkedHashSet<>();

        @NonNull
        StandaloneBotSummary toSummary() {
            return new StandaloneBotSummary(
                    botUserId,
                    username,
                    firstName,
                    addedAtMs,
                    lastVerifiedAtMs,
                    verifiedChannelIds
            );
        }
    }

    /** Token-free projection safe to pass across UI fragments and adapters. */
    public static final class StandaloneBotSummary {
        public final long botUserId;
        @NonNull public final String username;
        @NonNull public final String firstName;
        public final long addedAtMs;
        public final long lastVerifiedAtMs;
        @NonNull public final LinkedHashSet<Long> verifiedChannelIds;

        StandaloneBotSummary(
                long botUserId,
                @NonNull String username,
                @NonNull String firstName,
                long addedAtMs,
                long lastVerifiedAtMs,
                @NonNull LinkedHashSet<Long> verifiedChannelIds
        ) {
            this.botUserId = botUserId;
            this.username = username;
            this.firstName = firstName;
            this.addedAtMs = addedAtMs;
            this.lastVerifiedAtMs = lastVerifiedAtMs;
            this.verifiedChannelIds = new LinkedHashSet<>(verifiedChannelIds);
        }

        public boolean isVerifiedForChannel(long rawChannelId) {
            long cid = Math.abs(rawChannelId);
            return cid > 0L && verifiedChannelIds.contains(cid);
        }

        @NonNull
        public String displayHandle() {
            if (!TextUtils.isEmpty(username)) {
                return "@" + username;
            }
            if (!TextUtils.isEmpty(firstName)) {
                return firstName;
            }
            return "bot" + botUserId;
        }
    }

    private MirrlyStandaloneBotStore() {
    }

    @NonNull
    public static MirrlyStandaloneBotStore getInstance() {
        MirrlyStandaloneBotStore local = instance;
        if (local == null) {
            synchronized (MirrlyStandaloneBotStore.class) {
                local = instance;
                if (local == null) {
                    local = new MirrlyStandaloneBotStore();
                    instance = local;
                }
            }
        }
        return local;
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

    public boolean hasAnyBot() {
        if (!initialized && Looper.myLooper() == Looper.getMainLooper()) {
            warmupAsync();
            return false;
        }
        ensureInit();
        synchronized (stateLock) {
            return !botsById.isEmpty();
        }
    }

    public boolean hasBot(long botUserId) {
        if (botUserId <= 0L) {
            return false;
        }
        ensureInit();
        synchronized (stateLock) {
            BotRecord rec = botsById.get(botUserId);
            return rec != null && !TextUtils.isEmpty(rec.token);
        }
    }

    @NonNull
    public ArrayList<StandaloneBotSummary> getBotSummaries() {
        ensureInit();
        ArrayList<StandaloneBotSummary> out = new ArrayList<>();
        synchronized (stateLock) {
            for (BotRecord rec : botsById.values()) {
                out.add(rec.toSummary());
            }
        }
        Collections.reverse(out);
        return out;
    }

    @Nullable
    public StandaloneBotSummary getBotSummary(long botUserId) {
        if (botUserId <= 0L) {
            return null;
        }
        ensureInit();
        synchronized (stateLock) {
            BotRecord rec = botsById.get(botUserId);
            return rec != null ? rec.toSummary() : null;
        }
    }

    public long getSelectedBotIdForChannel(long rawChannelId) {
        long cid = Math.abs(rawChannelId);
        ensureInit();
        synchronized (stateLock) {
            if (cid > 0L) {
                Long mapped = channelDefaultBotIds.get(cid);
                if (mapped != null && botsById.containsKey(mapped)) {
                    return mapped;
                }
                for (BotRecord rec : botsById.values()) {
                    if (rec.verifiedChannelIds.contains(cid)) {
                        return rec.botUserId;
                    }
                }
            }
            if (lastSelectedBotId > 0L && botsById.containsKey(lastSelectedBotId)) {
                return lastSelectedBotId;
            }
            if (!botsById.isEmpty()) {
                Long lastKey = null;
                for (Long key : botsById.keySet()) {
                    lastKey = key;
                }
                return lastKey != null ? lastKey : 0L;
            }
            return 0L;
        }
    }

    public void setSelectedBotForChannel(long rawChannelId, long botUserId) {
        long cid = Math.abs(rawChannelId);
        ensureInit();
        boolean changed;
        synchronized (stateLock) {
            if (botUserId <= 0L || !botsById.containsKey(botUserId)) {
                return;
            }
            lastSelectedBotId = botUserId;
            if (cid > 0L) {
                Long prev = channelDefaultBotIds.put(cid, botUserId);
                changed = prev == null || prev != botUserId;
            } else {
                changed = true;
            }
            if (changed) {
                persistAsyncLocked();
            }
        }
        if (changed) {
            notifyUpdated();
        }
    }

    @NonNull
    public StandaloneBotSummary upsertVerifiedBot(
            @NonNull String rawToken,
            @NonNull BotApiUserInfo userInfo,
            long targetChannelId,
            boolean canPostInTargetChannel
    ) {
        ensureInit();
        MirrlyBotSessionHelper.ParsedBotToken parsed = MirrlyBotSessionHelper.parseToken(rawToken);
        String cleanToken = parsed != null ? parsed.token : rawToken.trim();
        long now = System.currentTimeMillis();
        long cid = Math.abs(targetChannelId);

        StandaloneBotSummary summary;
        synchronized (stateLock) {
            BotRecord rec = botsById.remove(userInfo.id);
            if (rec == null) {
                rec = new BotRecord();
                rec.botUserId = userInfo.id;
                rec.addedAtMs = now;
            }
            rec.username = userInfo.username;
            rec.firstName = userInfo.firstName;
            rec.token = cleanToken;
            rec.lastVerifiedAtMs = now;
            if (cid > 0L) {
                if (canPostInTargetChannel) {
                    rec.verifiedChannelIds.add(cid);
                } else {
                    rec.verifiedChannelIds.remove(cid);
                }
                channelDefaultBotIds.put(cid, userInfo.id);
            }
            botsById.put(userInfo.id, rec);
            while (botsById.size() > MAX_BOTS) {
                Long oldest = botsById.keySet().iterator().next();
                botsById.remove(oldest);
            }
            lastSelectedBotId = userInfo.id;
            summary = rec.toSummary();
            persistSynchronouslyLocked();
        }
        notifyUpdated();
        return summary;
    }

    public void markChannelPermission(long botUserId, long rawChannelId, boolean canPost) {
        long cid = Math.abs(rawChannelId);
        if (botUserId <= 0L || cid <= 0L) {
            return;
        }
        ensureInit();
        boolean changed;
        synchronized (stateLock) {
            BotRecord rec = botsById.get(botUserId);
            if (rec == null) {
                return;
            }
            rec.lastVerifiedAtMs = System.currentTimeMillis();
            changed = canPost ? rec.verifiedChannelIds.add(cid) : rec.verifiedChannelIds.remove(cid);
            persistAsyncLocked();
        }
        if (changed) {
            notifyUpdated();
        }
    }

    public void removeBot(long botUserId) {
        if (botUserId <= 0L) {
            return;
        }
        ensureInit();
        boolean changed;
        synchronized (stateLock) {
            changed = botsById.remove(botUserId) != null;
            if (changed) {
                ArrayList<Long> staleChannels = new ArrayList<>();
                for (Map.Entry<Long, Long> entry : channelDefaultBotIds.entrySet()) {
                    if (entry.getValue() != null && entry.getValue() == botUserId) {
                        staleChannels.add(entry.getKey());
                    }
                }
                for (int i = 0; i < staleChannels.size(); i++) {
                    channelDefaultBotIds.remove(staleChannels.get(i));
                }
                if (lastSelectedBotId == botUserId) {
                    lastSelectedBotId = 0L;
                }
                persistAsyncLocked();
            }
        }
        if (changed) {
            notifyUpdated();
        }
    }

    /** Package/dispatcher-only token lookup for outbound HTTPS Bot API calls. */
    @Nullable
    public String getTokenForDispatch(long botUserId) {
        if (botUserId <= 0L) {
            return null;
        }
        ensureInit();
        synchronized (stateLock) {
            BotRecord rec = botsById.get(botUserId);
            return rec != null && !TextUtils.isEmpty(rec.token) ? rec.token : null;
        }
    }

    private void persistAsyncLocked() {
        final String snapshot = serializeSnapshotLocked();
        Utilities.globalQueue.postRunnable(() -> {
            synchronized (ioLock) {
                writeEncryptedSnapshot(snapshot);
            }
        });
    }

    private void persistSynchronouslyLocked() {
        final String snapshot = serializeSnapshotLocked();
        synchronized (ioLock) {
            writeEncryptedSnapshot(snapshot);
        }
    }

    @NonNull
    private String serializeSnapshotLocked() {
        JsonObject root = new JsonObject();
        root.addProperty("v", SCHEMA_VERSION);
        root.addProperty("last_bot_id", lastSelectedBotId);

        JsonArray botsArr = new JsonArray();
        for (BotRecord rec : botsById.values()) {
            if (rec.botUserId <= 0L || TextUtils.isEmpty(rec.token)) {
                continue;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("id", rec.botUserId);
            obj.addProperty("username", rec.username);
            obj.addProperty("first_name", rec.firstName);
            obj.addProperty("token", rec.token);
            obj.addProperty("added_at", rec.addedAtMs);
            obj.addProperty("verified_at", rec.lastVerifiedAtMs);
            JsonArray chArr = new JsonArray();
            for (Long cid : rec.verifiedChannelIds) {
                chArr.add(cid);
            }
            obj.add("verified_channels", chArr);
            botsArr.add(obj);
        }
        root.add("bots", botsArr);

        JsonObject defaultsObj = new JsonObject();
        for (Map.Entry<Long, Long> entry : channelDefaultBotIds.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                defaultsObj.addProperty(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        root.add("channel_defaults", defaultsObj);
        return MirrlyBotPostModels.toJsonString(root);
    }

    private void loadEncryptedLocked() {
        clearInMemoryLocked();
        File storeFile = getStoreFile();
        if (storeFile == null || !storeFile.exists() || storeFile.length() == 0L) {
            return;
        }
        byte[] blob;
        synchronized (ioLock) {
            blob = readFileBytesBounded(storeFile);
        }
        if (blob == null || blob.length < 3 || blob[0] != CONTAINER_FORMAT_VERSION) {
            resetUnrecoverableLocked();
            return;
        }
        int ivLen = blob[1] & 0xFF;
        if (ivLen < 12 || 2 + ivLen >= blob.length) {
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
            FileLog.e("MirrlyStandaloneBotStore: keystore key invalidated", e);
            resetUnrecoverableLocked();
        } catch (GeneralSecurityException e) {
            FileLog.e("MirrlyStandaloneBotStore: decrypt failed", e);
            resetUnrecoverableLocked();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void parseSnapshotLocked(@Nullable String jsonStr) {
        JsonObject root = MirrlyBotPostModels.parseJsonObject(jsonStr);
        if (root == null) {
            return;
        }
        if (root.has("last_bot_id") && root.get("last_bot_id").isJsonPrimitive()) {
            try {
                lastSelectedBotId = root.get("last_bot_id").getAsLong();
            } catch (Throwable ignored) {
            }
        }
        if (root.has("bots") && root.get("bots").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("bots")) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject obj = el.getAsJsonObject();
                String rawTok = obj.has("token") && obj.get("token").isJsonPrimitive() ? obj.get("token").getAsString() : "";
                MirrlyBotSessionHelper.ParsedBotToken parsed = MirrlyBotSessionHelper.parseToken(rawTok);
                if (parsed == null) {
                    continue;
                }
                BotRecord rec = new BotRecord();
                rec.botUserId = parsed.botId;
                rec.token = parsed.token;
                rec.username = obj.has("username") && obj.get("username").isJsonPrimitive() ? obj.get("username").getAsString() : "";
                rec.firstName = obj.has("first_name") && obj.get("first_name").isJsonPrimitive() ? obj.get("first_name").getAsString() : "";
                rec.addedAtMs = obj.has("added_at") && obj.get("added_at").isJsonPrimitive() ? obj.get("added_at").getAsLong() : 0L;
                rec.lastVerifiedAtMs = obj.has("verified_at") && obj.get("verified_at").isJsonPrimitive() ? obj.get("verified_at").getAsLong() : 0L;
                if (obj.has("verified_channels") && obj.get("verified_channels").isJsonArray()) {
                    for (JsonElement cidEl : obj.getAsJsonArray("verified_channels")) {
                        if (cidEl.isJsonPrimitive()) {
                            try {
                                long cid = Math.abs(cidEl.getAsLong());
                                if (cid > 0L) {
                                    rec.verifiedChannelIds.add(cid);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
                botsById.put(rec.botUserId, rec);
            }
        }
        if (root.has("channel_defaults") && root.get("channel_defaults").isJsonObject()) {
            JsonObject defaults = root.getAsJsonObject("channel_defaults");
            for (Map.Entry<String, JsonElement> entry : defaults.entrySet()) {
                try {
                    long cid = Math.abs(Long.parseLong(entry.getKey()));
                    long bid = entry.getValue().getAsLong();
                    if (cid > 0L && botsById.containsKey(bid)) {
                        channelDefaultBotIds.put(cid, bid);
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
                    throw new IOException("Unable to replace standalone bot vault");
                }
            } else if (!dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                throw new IOException("Unable to move standalone bot vault");
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void clearInMemoryLocked() {
        botsById.clear();
        channelDefaultBotIds.clear();
        lastSelectedBotId = 0L;
    }

    private void resetUnrecoverableLocked() {
        clearInMemoryLocked();
        deleteKeyStoreAliasQuietly();
        File tmp = getStoreTempFile();
        if (tmp != null && tmp.exists()) {
            tmp.delete();
        }
        File store = getStoreFile();
        if (store != null && store.exists()) {
            store.delete();
        }
    }

    @Nullable
    private static File getRootDir() {
        File root = ApplicationLoader.getFilesDirFixed();
        if (root == null) {
            return null;
        }
        File dir = new File(root, ROOT_DIR_NAME);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    @Nullable
    private static File getStoreFile() {
        File dir = getRootDir();
        return dir != null ? new File(dir, STORE_FILE_NAME) : null;
    }

    @Nullable
    private static File getStoreTempFile() {
        File dir = getRootDir();
        return dir != null ? new File(dir, STORE_TMP_FILE_NAME) : null;
    }

    private static byte[] getAadBytes() {
        return "MirrlyStandaloneBots:1".getBytes(StandardCharsets.UTF_8);
    }

    @Nullable
    private static SecretKey getSecretKey(boolean createIfMissing) throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
        ks.load(null);
        if (ks.containsAlias(KEYSTORE_ALIAS)) {
            Key existing = ks.getKey(KEYSTORE_ALIAS, null);
            return existing instanceof SecretKey ? (SecretKey) existing : null;
        }
        if (!createIfMissing) {
            return null;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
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

    private static boolean hasKeyStoreAlias() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            return ks.containsAlias(KEYSTORE_ALIAS);
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static void deleteKeyStoreAliasQuietly() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (ks.containsAlias(KEYSTORE_ALIAS)) {
                ks.deleteEntry(KEYSTORE_ALIAS);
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
            byte[] buf = new byte[4096];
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
