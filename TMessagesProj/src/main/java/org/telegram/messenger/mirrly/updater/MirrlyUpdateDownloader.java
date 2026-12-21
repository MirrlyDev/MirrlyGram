package org.telegram.messenger.mirrly.updater;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.DownloadStatus;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseAsset;
import org.telegram.ui.Components.AlertsCreator;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class MirrlyUpdateDownloader {

    private static final String STAGING_DIR = "mirrly_updates";
    private static final String PUBLIC_DOWNLOADS_SUBDIR = "MirrlyGram";
    private static final long MAX_APK_SIZE_BYTES = 350L * 1024L * 1024L;

    private static final Object LOCK = new Object();
    private static volatile boolean cancelled = false;
    private static volatile Call activeCall = null;
    private static volatile File activeTempFile = null;
    private static volatile DownloadStatus currentStatus = DownloadStatus.idle();
    private static volatile OkHttpClient downloadClient;

    private MirrlyUpdateDownloader() {
    }

    @NonNull
    public static DownloadStatus getStatus() {
        return currentStatus;
    }

    private static void emitStatus(@NonNull DownloadStatus status) {
        currentStatus = status;
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyUpdateDownloadProgress)
        );
    }

    public static void cancelDownload() {
        synchronized (LOCK) {
            cancelled = true;
            if (activeCall != null) {
                try {
                    activeCall.cancel();
                } catch (Throwable ignore) {
                }
                activeCall = null;
            }
            if (activeTempFile != null) {
                try {
                    //noinspection ResultOfMethodCallIgnored
                    activeTempFile.delete();
                } catch (Throwable ignore) {
                }
                activeTempFile = null;
            }
            emitStatus(DownloadStatus.idle());
        }
    }

    public static void cleanupStagingDir(@Nullable Context context, @Nullable File keepFile) {
        if (context == null) {
            return;
        }
        try {
            File dir = new File(context.getCacheDir(), STAGING_DIR);
            File[] files = dir.listFiles();
            if (files == null) {
                return;
            }
            for (File f : files) {
                if (f != null && f.isFile() && (keepFile == null || !f.equals(keepFile))) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Throwable ignore) {
        }
    }

    @NonNull
    private static OkHttpClient getDownloadClient() {
        OkHttpClient client = downloadClient;
        if (client == null) {
            synchronized (MirrlyUpdateDownloader.class) {
                client = downloadClient;
                if (client == null) {
                    client = new OkHttpClient.Builder()
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(60, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .build();
                    downloadClient = client;
                }
            }
        }
        return client;
    }

    public static void startDownload(@NonNull Context context, @NonNull ReleaseAsset asset) {
        final Context appCtx = context.getApplicationContext();
        synchronized (LOCK) {
            if (currentStatus.phase == MirrlyUpdateModels.DownloadPhase.DOWNLOADING
                    || currentStatus.phase == MirrlyUpdateModels.DownloadPhase.VERIFYING) {
                return;
            }
            cancelled = false;
            emitStatus(DownloadStatus.downloading(asset.name, 0f, 0L, Math.max(0L, asset.sizeBytes), 0L, -1L));
        }

        Utilities.globalQueue.postRunnable(() -> runDownloadInternal(appCtx, asset));
    }

    private static void runDownloadInternal(@NonNull Context context, @NonNull ReleaseAsset asset) {
        String safeName = sanitizeApkFileName(asset.name);
        File stagingDir = new File(context.getCacheDir(), STAGING_DIR);
        if (!stagingDir.exists() && !stagingDir.mkdirs() && !stagingDir.isDirectory()) {
            emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrStorage)));
            return;
        }
        File stagedFile = new File(stagingDir, safeName);
        File tempFile = new File(stagingDir, safeName + ".part");

        try {
            // Fast cache hit if already downloaded and verified
            if (stagedFile.exists() && stagedFile.length() > 0 && !cancelled) {
                emitStatus(DownloadStatus.verifying(asset.name, stagedFile.length()));
                String cachedSha = calculateSha256(stagedFile);
                boolean shaMatches = asset.expectedSha256 == null
                        || asset.expectedSha256.equalsIgnoreCase(cachedSha);
                if (shaMatches && verifyApkArchiveAndSignature(context, stagedFile)) {
                    Uri publicUri = saveToPublicDownloads(context, stagedFile, safeName);
                    String displayPath = publicUri != null ? ("Download/" + PUBLIC_DOWNLOADS_SUBDIR + "/" + safeName) : null;
                    cleanupStagingDir(context, stagedFile);
                    emitStatus(DownloadStatus.ready(
                            safeName,
                            stagedFile.length(),
                            stagedFile.getAbsolutePath(),
                            publicUri,
                            displayPath,
                            cachedSha
                    ));
                    return;
                }
                //noinspection ResultOfMethodCallIgnored
                stagedFile.delete();
            }

            cleanupStagingDir(context, null);

            Request request = new Request.Builder()
                    .url(asset.downloadUrl)
                    .header("User-Agent", "MirrlyGram-Updater/1.0")
                    .build();

            Response response = executeWithSocksFallback(request, tempFile);
            if (response == null) {
                if (!cancelled) {
                    emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrNetwork)));
                }
                return;
            }

            try (Response resp = response) {
                if (!resp.isSuccessful()) {
                    if (!cancelled) {
                        emitStatus(DownloadStatus.error(asset.name, LocaleController.formatString(R.string.MirrlyUpdateErrHttp, resp.code())));
                    }
                    return;
                }
                ResponseBody body = resp.body();
                if (body == null) {
                    if (!cancelled) {
                        emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrNetwork)));
                    }
                    return;
                }
                long totalBytes = body.contentLength();
                if (totalBytes <= 0 && asset.sizeBytes > 0) {
                    totalBytes = asset.sizeBytes;
                }
                if (totalBytes > MAX_APK_SIZE_BYTES) {
                    emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrSize)));
                    return;
                }

                long downloaded = 0L;
                long lastEmit = 0L;
                long lastSpeedCalc = System.currentTimeMillis();
                long bytesSinceCalc = 0L;
                long emaSpeed = 0L;
                byte[] buffer = new byte[32 * 1024];

                try (InputStream in = body.byteStream();
                     FileOutputStream out = new FileOutputStream(tempFile)) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        if (cancelled) {
                            return;
                        }
                        downloaded += read;
                        bytesSinceCalc += read;
                        if (downloaded > MAX_APK_SIZE_BYTES) {
                            emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrSize)));
                            return;
                        }
                        out.write(buffer, 0, read);

                        long now = System.currentTimeMillis();
                        long dt = now - lastSpeedCalc;
                        if (dt >= 250L) {
                            long instant = (bytesSinceCalc * 1000L) / dt;
                            emaSpeed = emaSpeed == 0L ? instant : (long) (0.65f * instant + 0.35f * emaSpeed);
                            lastSpeedCalc = now;
                            bytesSinceCalc = 0L;
                        }
                        if (now - lastEmit >= 160L || (totalBytes > 0 && downloaded >= totalBytes)) {
                            lastEmit = now;
                            float progress = totalBytes > 0 ? Math.min(1f, (float) downloaded / (float) totalBytes) : 0f;
                            long eta = (totalBytes > 0 && emaSpeed > 0)
                                    ? Math.max(0L, (totalBytes - downloaded) / emaSpeed)
                                    : -1L;
                            emitStatus(DownloadStatus.downloading(asset.name, progress, downloaded, totalBytes, emaSpeed, eta));
                        }
                    }
                    out.flush();
                }
            }

            if (cancelled) {
                return;
            }

            if (!tempFile.exists() || tempFile.length() <= 0) {
                emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrCorrupt)));
                return;
            }

            emitStatus(DownloadStatus.verifying(asset.name, tempFile.length()));

            String actualSha256 = calculateSha256(tempFile);
            if (asset.expectedSha256 != null && !asset.expectedSha256.equalsIgnoreCase(actualSha256)) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
                emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrChecksum)));
                return;
            }

            if (!verifyApkArchiveAndSignature(context, tempFile)) {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
                emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrSignature)));
                return;
            }

            if (stagedFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                stagedFile.delete();
            }
            if (!tempFile.renameTo(stagedFile)) {
                copyFile(tempFile, stagedFile);
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            }

            Uri publicUri = saveToPublicDownloads(context, stagedFile, safeName);
            String displayPath = publicUri != null ? ("Download/" + PUBLIC_DOWNLOADS_SUBDIR + "/" + safeName) : null;

            if (!cancelled) {
                emitStatus(DownloadStatus.ready(
                        safeName,
                        stagedFile.length(),
                        stagedFile.getAbsolutePath(),
                        publicUri,
                        displayPath,
                        actualSha256
                ));
            }
        } catch (Throwable t) {
            FileLog.e(t);
            try {
                //noinspection ResultOfMethodCallIgnored
                tempFile.delete();
            } catch (Throwable ignore) {
            }
            if (!cancelled) {
                emitStatus(DownloadStatus.error(asset.name, LocaleController.getString(R.string.MirrlyUpdateErrNetwork)));
            } else {
                emitStatus(DownloadStatus.idle());
            }
        } finally {
            synchronized (LOCK) {
                activeCall = null;
                activeTempFile = null;
                if (cancelled) {
                    try {
                        //noinspection ResultOfMethodCallIgnored
                        tempFile.delete();
                    } catch (Throwable ignore) {
                    }
                }
            }
        }
    }

    @Nullable
    private static Response executeWithSocksFallback(@NonNull Request request, @NonNull File tempFile) {
        Response directResp = executeSingleCall(getDownloadClient(), request, tempFile);
        if (directResp != null || cancelled) {
            return directResp;
        }
        OkHttpClient socksClient = MirrlyUpdateChecker.createLocalSocksFallbackClient();
        if (socksClient != null && !cancelled) {
            return executeSingleCall(socksClient, request, tempFile);
        }
        return null;
    }

    @Nullable
    private static Response executeSingleCall(@NonNull OkHttpClient client, @NonNull Request request, @NonNull File tempFile) {
        Call call = client.newCall(request);
        synchronized (LOCK) {
            if (cancelled) {
                return null;
            }
            activeCall = call;
            activeTempFile = tempFile;
        }
        try {
            return call.execute();
        } catch (IOException e) {
            if (!cancelled) {
                FileLog.e(e);
            }
            return null;
        }
    }

    @NonNull
    public static String sanitizeApkFileName(@Nullable String name) {
        String raw = name == null ? "MirrlyGram-update.apk" : name.trim();
        int slash = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\'));
        if (slash >= 0) {
            raw = raw.substring(slash + 1);
        }
        String sanitized = raw.replaceAll("[^a-zA-Z0-9._-]", "_");
        while (sanitized.contains("..")) {
            sanitized = sanitized.replace("..", "_");
        }
        if (sanitized.isEmpty() || ".".equals(sanitized)) {
            sanitized = "MirrlyGram-update.apk";
        }
        if (!sanitized.toLowerCase(Locale.US).endsWith(".apk")) {
            sanitized = sanitized + ".apk";
        }
        return sanitized;
    }

    @NonNull
    public static String calculateSha256(@NonNull File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[32 * 1024];
        try (InputStream in = new FileInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        byte[] hash = digest.digest();
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            sb.append(String.format(Locale.US, "%02X", b));
        }
        return sb.toString();
    }

    public static boolean verifyApkArchiveAndSignature(@NonNull Context context, @NonNull File apkFile) {
        try {
            PackageManager pm = context.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo archiveInfo = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), flags);
            if (archiveInfo == null) {
                return false;
            }
            String expectedPkg = context.getPackageName();
            if (!expectedPkg.equals(archiveInfo.packageName)) {
                return false;
            }
            List<byte[]> certs = extractCertBytes(archiveInfo);
            if (certs.isEmpty()) {
                return false;
            }
            String certHex = sha256Hex(certs.get(0));
            if (MirrlyUpdateModels.OFFICIAL_RELEASE_CERT_SHA256.equalsIgnoreCase(certHex)) {
                return true;
            }
            boolean isCurrentDebug = (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0 || BuildVars.DEBUG_VERSION;
            if (isCurrentDebug) {
                PackageInfo installed = pm.getPackageInfo(expectedPkg, flags);
                List<byte[]> installedCerts = extractCertBytes(installed);
                if (!installedCerts.isEmpty() && sha256Hex(installedCerts.get(0)).equalsIgnoreCase(certHex)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            FileLog.e(t);
            return false;
        }
    }

    @NonNull
    private static List<byte[]> extractCertBytes(@Nullable PackageInfo info) {
        List<byte[]> out = new ArrayList<>();
        if (info == null) {
            return out;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.signingInfo != null) {
            SigningInfo si = info.signingInfo;
            Signature[] sigs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
            if (sigs != null) {
                for (Signature s : sigs) {
                    if (s != null) {
                        out.add(s.toByteArray());
                    }
                }
            }
            return out;
        }
        if (info.signatures != null) {
            for (Signature s : info.signatures) {
                if (s != null) {
                    out.add(s.toByteArray());
                }
            }
        }
        return out;
    }

    @NonNull
    private static String sha256Hex(@NonNull byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(bytes);
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            sb.append(String.format(Locale.US, "%02X", b));
        }
        return sb.toString();
    }

    @Nullable
    public static Uri saveToPublicDownloads(@NonNull Context context, @NonNull File sourceFile, @NonNull String displayName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = context.getContentResolver();
                Uri collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                String relPath = Environment.DIRECTORY_DOWNLOADS + "/" + PUBLIC_DOWNLOADS_SUBDIR + "/";
                try (Cursor existing = resolver.query(
                        collection,
                        new String[]{MediaStore.Downloads._ID, MediaStore.MediaColumns.SIZE},
                        MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " = ?",
                        new String[]{"%" + PUBLIC_DOWNLOADS_SUBDIR + "%", displayName},
                        null
                )) {
                    if (existing != null && existing.moveToFirst()) {
                        long id = existing.getLong(0);
                        long sz = existing.getLong(1);
                        Uri existingUri = ContentUris.withAppendedId(collection, id);
                        if (sz == sourceFile.length()) {
                            return existingUri;
                        }
                        try {
                            resolver.delete(existingUri, null, null);
                        } catch (Throwable ignore) {
                        }
                    }
                } catch (Throwable ignore) {
                }

                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath);
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);

                Uri dstUri = resolver.insert(collection, cv);
                if (dstUri == null) {
                    return null;
                }
                boolean copied = false;
                try (InputStream in = new FileInputStream(sourceFile);
                     OutputStream out = resolver.openOutputStream(dstUri)) {
                    if (out != null) {
                        byte[] buf = new byte[64 * 1024];
                        int read;
                        while ((read = in.read(buf)) != -1) {
                            out.write(buf, 0, read);
                        }
                        out.flush();
                        copied = true;
                    }
                } catch (Throwable t) {
                    FileLog.e(t);
                }
                if (!copied) {
                    try {
                        resolver.delete(dstUri, null, null);
                    } catch (Throwable ignore) {
                    }
                    return null;
                }
                ContentValues doneCv = new ContentValues();
                doneCv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                resolver.update(dstUri, doneCv, null, null);
                return dstUri;
            }

            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED) {
                File downloadsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                File mirrlyDir = new File(downloadsRoot, PUBLIC_DOWNLOADS_SUBDIR);
                if (mirrlyDir.exists() || mirrlyDir.mkdirs()) {
                    File dst = new File(mirrlyDir, displayName);
                    if (!dst.exists() || dst.length() != sourceFile.length()) {
                        copyFile(sourceFile, dst);
                    }
                    return Uri.fromFile(dst);
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return null;
    }

    private static void copyFile(@NonNull File src, @NonNull File dst) throws IOException {
        byte[] buf = new byte[64 * 1024];
        try (InputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            int r;
            while ((r = in.read(buf)) != -1) {
                out.write(buf, 0, r);
            }
            out.flush();
        }
    }

    public static boolean triggerInstall(@Nullable Activity activity, @NonNull String stagedFilePath) {
        File apkFile = new File(stagedFilePath);
        if (!apkFile.exists()) {
            return false;
        }
        Context ctx = activity != null ? activity : ApplicationLoader.applicationContext;
        if (ctx == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.getPackageManager().canRequestPackageInstalls()) {
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                AlertsCreator.createApkRestrictedDialog(activity, null).show();
            }
            return false;
        }
        try {
            Uri uri = FileProvider.getUriForFile(ctx, ApplicationLoader.getApplicationId() + ".provider", apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                activity.startActivityForResult(intent, 500);
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
            }
            return true;
        } catch (Throwable t) {
            FileLog.e(t);
            return false;
        }
    }

    public static boolean openDownloadsFolder(@Nullable Context context) {
        if (context == null) {
            return false;
        }
        try {
            Intent intent = new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS);
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
            return true;
        } catch (Throwable t) {
            FileLog.e(t);
            return false;
        }
    }
}
