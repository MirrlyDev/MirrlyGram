package org.telegram.messenger.mirrly.masque;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypted-at-rest storage for the Cloudflare WARP MASQUE device identity
 * and enrollment keypair using AndroidKeyStore AES-256-GCM inside noBackupFilesDir.
 */
public final class MasqueIdentityStore {

    private static final String DIR_NAME = "mirrly_masque";
    private static final String FILE_NAME = "identity_v1.enc";
    private static final String TMP_FILE_NAME = "identity_v1.enc.tmp";
    private static final String WG_FILE_NAME = "wg_identity_v1.enc";
    private static final String WG_TMP_FILE_NAME = "wg_identity_v1.enc.tmp";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEYSTORE_ALIAS = "mirrly_masque_identity_key_v1";
    private static final String CIPHER_ALGORITHM = "AES/GCM/NoPadding";
    private static final byte FORMAT_VERSION = 1;
    private static final int SCHEMA_VERSION = 1;
    private static final int GCM_TAG_BITS = 128;
    private static final int MAX_FILE_BYTES = 512 * 1024;
    private static final byte[] AAD_BYTES = "mirrlygram-masque-identity-v1".getBytes(StandardCharsets.UTF_8);
    private static final byte[] WG_AAD_BYTES = "mirrlygram-wg-identity-v1".getBytes(StandardCharsets.UTF_8);

    private static final Object LOCK = new Object();
    private static volatile @Nullable IdentityEnvelope cachedEnvelope;
    private static volatile boolean cacheLoaded;
    private static volatile @Nullable byte[] cachedWgIdentityBytes;
    private static volatile boolean wgCacheLoaded;

    private MasqueIdentityStore() {
    }

    public static final class StoredIdentitySummary {
        public final @NonNull String deviceId;
        public final @NonNull String ipv4;
        public final @NonNull String ipv6;
        public final @NonNull String entitlement;
        public final @NonNull String accountType;
        public final boolean hasLicense;
        public final long registeredAtMs;

        public StoredIdentitySummary(
                @NonNull String deviceId,
                @NonNull String ipv4,
                @NonNull String ipv6,
                @NonNull String entitlement,
                @NonNull String accountType,
                boolean hasLicense,
                long registeredAtMs
        ) {
            this.deviceId = deviceId;
            this.ipv4 = ipv4;
            this.ipv6 = ipv6;
            this.entitlement = entitlement;
            this.accountType = accountType;
            this.hasLicense = hasLicense;
            this.registeredAtMs = registeredAtMs;
        }

        @NonNull
        public String getRedactedDeviceId() {
            if (deviceId.length() <= 10) {
                return deviceId;
            }
            return deviceId.substring(0, 6) + "..." + deviceId.substring(deviceId.length() - 4);
        }
    }

    private static final class IdentityEnvelope {
        final @NonNull String identityJson;
        final @NonNull StoredIdentitySummary summary;

        IdentityEnvelope(@NonNull String identityJson, @NonNull StoredIdentitySummary summary) {
            this.identityJson = identityJson;
            this.summary = summary;
        }
    }

    public static boolean isCacheLoaded() {
        return cacheLoaded;
    }

    public static boolean hasIdentityNonBlocking(@Nullable Context context) {
        if (cachedEnvelope != null && !TextUtils.isEmpty(cachedEnvelope.identityJson)) {
            return true;
        }
        if (cacheLoaded) {
            return false;
        }
        File file = getIdentityFile(context);
        return file != null && file.exists() && file.length() > 16;
    }

    @Nullable
    public static StoredIdentitySummary loadSummaryNonBlocking(@Nullable Context context) {
        if (cacheLoaded) {
            IdentityEnvelope env = cachedEnvelope;
            return env != null ? env.summary : null;
        }
        MasqueProxyController.warmupIdentityAsync(context);
        return null;
    }

    public static boolean hasIdentity(@Nullable Context context) {
        if (!cacheLoaded && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            boolean likelyExists = hasIdentityNonBlocking(context);
            if (likelyExists) {
                MasqueProxyController.warmupIdentityAsync(context);
            }
            return likelyExists;
        }
        synchronized (LOCK) {
            if (cachedEnvelope != null && !TextUtils.isEmpty(cachedEnvelope.identityJson)) {
                return true;
            }
            File file = getIdentityFile(context);
            if (file == null || !file.exists() || file.length() <= 16) {
                return false;
            }
            if (cacheLoaded) {
                return false;
            }
        }
        return loadIdentityJson(context) != null;
    }

    @Nullable
    public static String loadIdentityJson(@Nullable Context context) {
        synchronized (LOCK) {
            IdentityEnvelope env = loadEnvelopeLocked(context);
            return env != null ? env.identityJson : null;
        }
    }

    @Nullable
    public static StoredIdentitySummary loadSummary(@Nullable Context context) {
        synchronized (LOCK) {
            IdentityEnvelope env = loadEnvelopeLocked(context);
            return env != null ? env.summary : null;
        }
    }

    public static boolean saveRegistration(
            @Nullable Context context,
            @NonNull MasqueNativeEngine.RegistrationResult result
    ) {
        if (!result.ok || TextUtils.isEmpty(result.identityJson)) {
            return false;
        }
        long now = System.currentTimeMillis();
        StoredIdentitySummary summary = new StoredIdentitySummary(
                result.deviceId,
                result.ipv4,
                result.ipv6,
                result.entitlement,
                result.accountType,
                result.hasLicense,
                now
        );
        return saveEnvelope(context, new IdentityEnvelope(result.identityJson, summary));
    }

    public static boolean savePortableRefresh(
            @Nullable Context context,
            @NonNull byte[] portableJsonBytes
    ) {
        if (portableJsonBytes.length == 0 || portableJsonBytes.length > MAX_FILE_BYTES) {
            return false;
        }
        String json = new String(portableJsonBytes, StandardCharsets.UTF_8);
        if (TextUtils.isEmpty(json) || json.charAt(0) != '{') {
            return false;
        }
        MasqueNativeEngine.IdentityInspection inspected = MasqueNativeEngine.inspectIdentity(json);
        if (!inspected.valid || !inspected.hasPrivateKey) {
            return false;
        }
        synchronized (LOCK) {
            IdentityEnvelope existing = cachedEnvelope;
            long registeredAtMs = existing != null && existing.summary.registeredAtMs > 0
                    ? existing.summary.registeredAtMs
                    : System.currentTimeMillis();
            StoredIdentitySummary summary = new StoredIdentitySummary(
                    inspected.deviceId,
                    inspected.ipv4,
                    inspected.ipv6,
                    inspected.entitlement,
                    inspected.accountType,
                    inspected.hasLicense,
                    registeredAtMs
            );
            return saveEnvelope(context, new IdentityEnvelope(json, summary));
        }
    }

    public static void clear(@Nullable Context context) {
        synchronized (LOCK) {
            cachedEnvelope = null;
            cacheLoaded = true;
            cachedWgIdentityBytes = null;
            wgCacheLoaded = true;
            File dir = getStorageDir(context, false);
            if (dir != null) {
                for (String name : new String[]{TMP_FILE_NAME, FILE_NAME, WG_TMP_FILE_NAME, WG_FILE_NAME}) {
                    File file = new File(dir, name);
                    if (file.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                    }
                }
            }
        }
    }

    @Nullable
    public static byte[] loadWgIdentityBytes(@Nullable Context context) {
        synchronized (LOCK) {
            if (wgCacheLoaded) {
                return cachedWgIdentityBytes != null ? cachedWgIdentityBytes.clone() : null;
            }
            wgCacheLoaded = true;
            File dir = getStorageDir(context, false);
            if (dir == null) {
                return null;
            }
            File file = new File(dir, WG_FILE_NAME);
            if (!file.exists()) {
                return null;
            }
            byte[] raw = readBounded(file);
            if (raw == null || raw.length < 18 || raw[0] != FORMAT_VERSION) {
                return null;
            }
            int ivLen = raw[1] & 0xFF;
            if (ivLen == 0 || 2 + ivLen >= raw.length) {
                return null;
            }
            try {
                SecretKey key = getOrCreateSecretKey(false);
                if (key == null) {
                    return null;
                }
                byte[] iv = new byte[ivLen];
                System.arraycopy(raw, 2, iv, 0, ivLen);
                int cipherLen = raw.length - 2 - ivLen;
                byte[] ciphertext = new byte[cipherLen];
                System.arraycopy(raw, 2 + ivLen, ciphertext, 0, cipherLen);

                Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
                cipher.updateAAD(WG_AAD_BYTES);
                byte[] plain = cipher.doFinal(ciphertext);
                cachedWgIdentityBytes = plain;
                return plain.clone();
            } catch (AEADBadTagException | KeyPermanentlyInvalidatedException e) {
                FileLog.e("MasqueIdentityStore: stored WG identity corrupted, clearing");
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                cachedWgIdentityBytes = null;
                return null;
            } catch (Throwable t) {
                FileLog.e("MasqueIdentityStore: failed to load WG identity: " + t.getClass().getSimpleName());
                return null;
            }
        }
    }

    public static boolean saveWgIdentityBytes(@Nullable Context context, @Nullable byte[] wgJsonBytes) {
        if (wgJsonBytes == null || wgJsonBytes.length == 0 || wgJsonBytes.length > MAX_FILE_BYTES) {
            return false;
        }
        Context appContext = resolveContext(context);
        if (appContext == null) {
            return false;
        }
        synchronized (LOCK) {
            try {
                File dir = getStorageDir(appContext, true);
                if (dir == null) {
                    return false;
                }
                SecretKey key = getOrCreateSecretKey(true);
                if (key == null) {
                    return false;
                }
                Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
                cipher.init(Cipher.ENCRYPT_MODE, key);
                cipher.updateAAD(WG_AAD_BYTES);
                byte[] iv = cipher.getIV();
                byte[] ciphertext = cipher.doFinal(wgJsonBytes);
                if (iv == null || iv.length == 0 || iv.length > 255) {
                    throw new GeneralSecurityException("Invalid GCM IV length");
                }
                File tmpFile = new File(dir, WG_TMP_FILE_NAME);
                File dstFile = new File(dir, WG_FILE_NAME);
                try (FileOutputStream fos = new FileOutputStream(tmpFile, false)) {
                    fos.write(FORMAT_VERSION);
                    fos.write(iv.length & 0xFF);
                    fos.write(iv);
                    fos.write(ciphertext);
                    fos.flush();
                    fos.getFD().sync();
                }
                if (dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                    if (!dstFile.delete() || !tmpFile.renameTo(dstFile)) {
                        throw new IOException("Unable to replace encrypted WG identity file");
                    }
                } else if (!dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                    throw new IOException("Unable to commit encrypted WG identity file");
                }
                cachedWgIdentityBytes = wgJsonBytes.clone();
                wgCacheLoaded = true;
                return true;
            } catch (Throwable t) {
                FileLog.e("MasqueIdentityStore: failed to save encrypted WG identity: " + t.getClass().getSimpleName());
                return false;
            }
        }
    }

    private static boolean saveEnvelope(@Nullable Context context, @NonNull IdentityEnvelope envelope) {
        Context appContext = resolveContext(context);
        if (appContext == null) {
            return false;
        }
        synchronized (LOCK) {
            try {
                File dir = getStorageDir(appContext, true);
                if (dir == null) {
                    return false;
                }
                JSONObject json = new JSONObject();
                json.put("v", SCHEMA_VERSION);
                json.put("identityJson", envelope.identityJson);
                json.put("deviceId", envelope.summary.deviceId);
                json.put("ipv4", envelope.summary.ipv4);
                json.put("ipv6", envelope.summary.ipv6);
                json.put("entitlement", envelope.summary.entitlement);
                json.put("accountType", envelope.summary.accountType);
                json.put("hasLicense", envelope.summary.hasLicense);
                json.put("registeredAtMs", envelope.summary.registeredAtMs);

                byte[] plain = json.toString().getBytes(StandardCharsets.UTF_8);
                SecretKey key = getOrCreateSecretKey(true);
                if (key == null) {
                    return false;
                }
                Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
                cipher.init(Cipher.ENCRYPT_MODE, key);
                cipher.updateAAD(AAD_BYTES);
                byte[] iv = cipher.getIV();
                byte[] ciphertext = cipher.doFinal(plain);
                if (iv == null || iv.length == 0 || iv.length > 255) {
                    throw new GeneralSecurityException("Invalid GCM IV length");
                }

                File tmpFile = new File(dir, TMP_FILE_NAME);
                File dstFile = new File(dir, FILE_NAME);
                try (FileOutputStream fos = new FileOutputStream(tmpFile, false)) {
                    fos.write(FORMAT_VERSION);
                    fos.write(iv.length & 0xFF);
                    fos.write(iv);
                    fos.write(ciphertext);
                    fos.flush();
                    fos.getFD().sync();
                }
                if (dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                    if (!dstFile.delete() || !tmpFile.renameTo(dstFile)) {
                        throw new IOException("Unable to replace encrypted MASQUE identity file");
                    }
                } else if (!dstFile.exists() && !tmpFile.renameTo(dstFile)) {
                    throw new IOException("Unable to commit encrypted MASQUE identity file");
                }
                cachedEnvelope = envelope;
                cacheLoaded = true;
                return true;
            } catch (KeyPermanentlyInvalidatedException e) {
                FileLog.e("MasqueIdentityStore: keystore key invalidated on save", e);
                deleteKeystoreAliasQuietly();
                return false;
            } catch (Throwable t) {
                FileLog.e("MasqueIdentityStore: failed to save encrypted identity: " + t.getClass().getSimpleName());
                return false;
            }
        }
    }

    @Nullable
    private static IdentityEnvelope loadEnvelopeLocked(@Nullable Context context) {
        if (cacheLoaded) {
            return cachedEnvelope;
        }
        cacheLoaded = true;
        File file = getIdentityFile(context);
        if (file == null || !file.exists()) {
            return null;
        }
        byte[] raw = readBounded(file);
        if (raw == null || raw.length < 18 || raw[0] != FORMAT_VERSION) {
            return null;
        }
        int ivLen = raw[1] & 0xFF;
        if (ivLen == 0 || 2 + ivLen >= raw.length) {
            return null;
        }
        try {
            SecretKey key = getOrCreateSecretKey(false);
            if (key == null) {
                return null;
            }
            byte[] iv = new byte[ivLen];
            System.arraycopy(raw, 2, iv, 0, ivLen);
            int cipherLen = raw.length - 2 - ivLen;
            byte[] ciphertext = new byte[cipherLen];
            System.arraycopy(raw, 2 + ivLen, ciphertext, 0, cipherLen);

            Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            cipher.updateAAD(AAD_BYTES);
            byte[] plain = cipher.doFinal(ciphertext);

            JSONObject json = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            String identityJson = json.optString("identityJson", "");
            if (TextUtils.isEmpty(identityJson)) {
                return null;
            }
            StoredIdentitySummary summary = new StoredIdentitySummary(
                    json.optString("deviceId", ""),
                    json.optString("ipv4", ""),
                    json.optString("ipv6", ""),
                    json.optString("entitlement", "free"),
                    json.optString("accountType", "free"),
                    json.optBoolean("hasLicense", false),
                    json.optLong("registeredAtMs", 0L)
            );
            cachedEnvelope = new IdentityEnvelope(identityJson, summary);
            return cachedEnvelope;
        } catch (AEADBadTagException | KeyPermanentlyInvalidatedException e) {
            FileLog.e("MasqueIdentityStore: stored identity could not be verified, clearing corrupted blob: " + e.getClass().getSimpleName());
            clear(context);
            deleteKeystoreAliasQuietly();
            return null;
        } catch (Throwable t) {
            FileLog.e("MasqueIdentityStore: failed to load identity: " + t.getClass().getSimpleName());
            return null;
        }
    }

    @Nullable
    private static SecretKey getOrCreateSecretKey(boolean createIfMissing) {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (ks.containsAlias(KEYSTORE_ALIAS)) {
                Key existing = ks.getKey(KEYSTORE_ALIAS, null);
                if (existing instanceof SecretKey) {
                    return (SecretKey) existing;
                }
                ks.deleteEntry(KEYSTORE_ALIAS);
            }
            if (!createIfMissing) {
                return null;
            }
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
            )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build();
            kg.init(spec);
            return kg.generateKey();
        } catch (Throwable t) {
            FileLog.e("MasqueIdentityStore: keystore error: " + t.getClass().getSimpleName());
            return null;
        }
    }

    private static void deleteKeystoreAliasQuietly() {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
            ks.load(null);
            if (ks.containsAlias(KEYSTORE_ALIAS)) {
                ks.deleteEntry(KEYSTORE_ALIAS);
            }
        } catch (Throwable ignore) {
        }
    }

    @Nullable
    private static Context resolveContext(@Nullable Context context) {
        if (context != null) {
            return context.getApplicationContext() != null ? context.getApplicationContext() : context;
        }
        return ApplicationLoader.applicationContext;
    }

    @Nullable
    private static File getStorageDir(@Nullable Context context, boolean create) {
        Context app = resolveContext(context);
        if (app == null) {
            return null;
        }
        File base = app.getNoBackupFilesDir();
        if (base == null) {
            base = app.getFilesDir();
        }
        if (base == null) {
            return null;
        }
        File dir = new File(base, DIR_NAME);
        if (!dir.exists() && create && !dir.mkdirs() && !dir.exists()) {
            return null;
        }
        return dir;
    }

    @Nullable
    private static File getIdentityFile(@Nullable Context context) {
        File dir = getStorageDir(context, false);
        return dir != null ? new File(dir, FILE_NAME) : null;
    }

    @Nullable
    private static byte[] readBounded(@NonNull File file) {
        long len = file.length();
        if (len <= 0 || len > MAX_FILE_BYTES) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream baos = new ByteArrayOutputStream((int) len)) {
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = fis.read(buf)) != -1) {
                total += n;
                if (total > MAX_FILE_BYTES) {
                    return null;
                }
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }
}
