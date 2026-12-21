package org.telegram.messenger.mirrly.updater;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateChecker.CheckResult;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseInfo;
import org.telegram.ui.MirrlyUpdateSheet;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MirrlyUpdateManager {

    private static final String PREFS_NAME = "mirrly_update_prefs";
    private static final String KEY_LAST_CHECK_MS = "last_check_ms";
    private static final String KEY_LAST_AUTO_CHECK_MS = "last_auto_check_ms";
    private static final String KEY_CACHED_ETAG = "cached_etag";
    private static final String KEY_CACHED_JSON = "cached_release_json";
    private static final String KEY_IGNORED_VERSION = "ignored_version";
    private static final String KEY_LAST_INSTALLED_VER = "last_installed_ver";
    private static final String KEY_LAST_INSTALLED_CODE = "last_installed_code";

    public static final long AUTO_CHECK_COOLDOWN_MS = 6L * 60L * 60L * 1000L;

    private static volatile MirrlyUpdateManager instance;

    private final AtomicBoolean checking = new AtomicBoolean(false);
    private final Object callbackLock = new Object();
    private final List<CheckCallback> pendingCallbacks = new ArrayList<>();
    private volatile boolean initialized = false;
    private volatile boolean shownOnLaunchThisSession = false;
    @Nullable private volatile ReleaseInfo latestRelease;
    @Nullable private volatile ReleaseInfo cachedSnapshot;

    public interface CheckCallback {
        void onComplete(boolean success, @Nullable ReleaseInfo info, @Nullable String errorMessage);
    }

    private MirrlyUpdateManager() {
    }

    @NonNull
    public static MirrlyUpdateManager getInstance() {
        MirrlyUpdateManager inst = instance;
        if (inst == null) {
            synchronized (MirrlyUpdateManager.class) {
                inst = instance;
                if (inst == null) {
                    inst = new MirrlyUpdateManager();
                    instance = inst;
                }
            }
        }
        return inst;
    }

    public void initIfNeeded(@Nullable Context context) {
        if (initialized || context == null) {
            return;
        }
        synchronized (this) {
            if (initialized) {
                return;
            }
            initialized = true;
            try {
                Context appCtx = context.getApplicationContext();
                SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                String currentVer = getCurrentVersionName(appCtx);
                int currentCode = getCurrentVersionCode(appCtx);
                String lastVer = prefs.getString(KEY_LAST_INSTALLED_VER, "");
                int lastCode = prefs.getInt(KEY_LAST_INSTALLED_CODE, 0);

                if (!currentVer.equals(lastVer) || currentCode != lastCode) {
                    prefs.edit()
                            .putString(KEY_LAST_INSTALLED_VER, currentVer)
                            .putInt(KEY_LAST_INSTALLED_CODE, currentCode)
                            .remove(KEY_IGNORED_VERSION)
                            .remove(KEY_CACHED_ETAG)
                            .remove(KEY_CACHED_JSON)
                            .apply();
                    MirrlyUpdateDownloader.cleanupStagingDir(appCtx, null);
                }

                String cachedJson = prefs.getString(KEY_CACHED_JSON, null);
                if (!TextUtils.isEmpty(cachedJson)) {
                    try {
                        ReleaseInfo restored = MirrlyUpdateChecker.parseReleaseJson(
                                cachedJson,
                                currentVer,
                                currentCode,
                                getSupportedAbis(),
                                appCtx.getPackageName(),
                                prefs.getString(KEY_CACHED_ETAG, null)
                        );
                        cachedSnapshot = restored;
                        if (restored.isUpdateAvailable) {
                            latestRelease = restored;
                        }
                    } catch (Throwable ignore) {
                        prefs.edit().remove(KEY_CACHED_JSON).remove(KEY_CACHED_ETAG).apply();
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
    }

    @Nullable
    public ReleaseInfo getCachedReleaseInfo() {
        return latestRelease;
    }

    public boolean isChecking() {
        return checking.get();
    }

    public void maybeAutoCheckOnLaunch(@Nullable Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        MirrlyConfig.load();
        if (!MirrlyConfig.isAutoCheckUpdates()) {
            return;
        }
        Context appCtx = activity.getApplicationContext();
        initIfNeeded(appCtx);

        if (shownOnLaunchThisSession) {
            return;
        }

        SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long lastAutoCheckMs = prefs.getLong(KEY_LAST_AUTO_CHECK_MS, 0L);
        long nowMs = System.currentTimeMillis();

        ReleaseInfo cached = latestRelease;
        if (!shouldPerformAutoCheck(true, lastAutoCheckMs, nowMs, AUTO_CHECK_COOLDOWN_MS)) {
            if (cached != null && cached.isUpdateAvailable && !isVersionIgnored(appCtx, cached.versionName)) {
                if (org.telegram.ui.MirrlyCrashReportSheet.isShowing()
                        || org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager.hasPendingCrash()) {
                    return;
                }
                shownOnLaunchThisSession = true;
                MirrlyUpdateSheet.show(activity, cached, null);
            }
            return;
        }

        prefs.edit().putLong(KEY_LAST_AUTO_CHECK_MS, nowMs).apply();
        checkForUpdates(appCtx, false, (success, info, error) -> {
            if (success && info != null && info.isUpdateAvailable && !isVersionIgnored(appCtx, info.versionName)) {
                if (!shownOnLaunchThisSession && !activity.isFinishing() && !activity.isDestroyed()
                        && !org.telegram.ui.MirrlyCrashReportSheet.isShowing()
                        && !org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager.hasPendingCrash()) {
                    shownOnLaunchThisSession = true;
                    MirrlyUpdateSheet.show(activity, info, null);
                }
            }
        });
    }

    /**
     * Called when the user toggles auto-update checks from settings: enabling clears the auto-check
     * cooldown and performs an immediate background check so state and badges reflect reality.
     */
    public void onAutoCheckSettingToggled(@Nullable Context context, boolean enabled) {
        if (context == null || !enabled) {
            return;
        }
        Context appCtx = context.getApplicationContext();
        initIfNeeded(appCtx);
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_LAST_AUTO_CHECK_MS)
                .apply();
        checkForUpdates(appCtx, false, null);
    }

    public static boolean shouldPerformAutoCheck(
            boolean autoCheckEnabled,
            long lastAutoCheckMs,
            long nowMs,
            long cooldownMs
    ) {
        if (!autoCheckEnabled) {
            return false;
        }
        if (lastAutoCheckMs <= 0L) {
            return true;
        }
        long elapsed = nowMs - lastAutoCheckMs;
        return elapsed < 0L || elapsed >= cooldownMs;
    }

    public static boolean shouldRetryWithoutEtagOnNotModified(
            boolean isNotModified,
            boolean hasActiveUpdate,
            boolean hasValidSnapshot,
            boolean cachedAssetsEmpty,
            @Nullable String cachedEtag
    ) {
        if (!isNotModified || cachedEtag == null || cachedEtag.trim().isEmpty()) {
            return false;
        }
        if (hasActiveUpdate && !cachedAssetsEmpty) {
            return false;
        }
        return !hasValidSnapshot || cachedAssetsEmpty;
    }

    public void checkForUpdates(
            @NonNull Context context,
            boolean forceRefresh,
            @Nullable CheckCallback callback
    ) {
        final Context appCtx = context.getApplicationContext();
        initIfNeeded(appCtx);

        synchronized (callbackLock) {
            if (callback != null) {
                pendingCallbacks.add(callback);
            }
            if (!checking.compareAndSet(false, true)) {
                return;
            }
        }
        notifyUpdateStateChanged();

        Utilities.globalQueue.postRunnable(() -> {
            boolean resultSuccess = false;
            ReleaseInfo resultInfo = null;
            String resultError = null;
            try {
                SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                String cachedEtag = forceRefresh ? null : prefs.getString(KEY_CACHED_ETAG, null);
                String currentVer = getCurrentVersionName(appCtx);
                int currentCode = getCurrentVersionCode(appCtx);

                CheckResult result = MirrlyUpdateChecker.fetchLatestRelease(
                        currentVer,
                        currentCode,
                        getSupportedAbis(),
                        appCtx.getPackageName(),
                        cachedEtag
                );

                if (result.success && result.releaseInfo != null && result.releaseInfo.isNotModified) {
                    ReleaseInfo snapshot = cachedSnapshot;
                    boolean hasUpdate = latestRelease != null && latestRelease.isUpdateAvailable;
                    boolean hasSnapshot = snapshot != null && !TextUtils.isEmpty(snapshot.tagName);
                    boolean emptyAssets = (latestRelease != null ? latestRelease.assets.isEmpty() : (snapshot == null || snapshot.assets.isEmpty()));
                    if (shouldRetryWithoutEtagOnNotModified(true, hasUpdate, hasSnapshot, emptyAssets, cachedEtag)) {
                        prefs.edit().remove(KEY_CACHED_ETAG).apply();
                        result = MirrlyUpdateChecker.fetchLatestRelease(
                                currentVer,
                                currentCode,
                                getSupportedAbis(),
                                appCtx.getPackageName(),
                                null
                        );
                    }
                }

                if (result.success && result.releaseInfo != null) {
                    ReleaseInfo info = result.releaseInfo;
                    long nowMs = System.currentTimeMillis();
                    SharedPreferences.Editor editor = prefs.edit();
                    editor.putLong(KEY_LAST_CHECK_MS, nowMs);
                    if (!forceRefresh) {
                        editor.putLong(KEY_LAST_AUTO_CHECK_MS, nowMs);
                    }
                    if (info.isNotModified) {
                        ReleaseInfo existing = latestRelease != null ? latestRelease : cachedSnapshot;
                        editor.apply();
                        resultSuccess = true;
                        resultInfo = existing != null ? existing : info;
                    } else {
                        if (!TextUtils.isEmpty(info.etag)) {
                            editor.putString(KEY_CACHED_ETAG, info.etag);
                        }
                        cachedSnapshot = info;
                        editor.putString(KEY_CACHED_JSON, buildMinimalCacheJson(info));
                        if (info.isUpdateAvailable) {
                            latestRelease = info;
                        } else {
                            latestRelease = null;
                        }
                        editor.apply();
                        resultSuccess = true;
                        resultInfo = info;
                    }
                } else {
                    resultError = result.errorMessage != null ? result.errorMessage : "Error";
                }
            } catch (Throwable t) {
                FileLog.e(t);
                resultError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            } finally {
                final List<CheckCallback> toNotify;
                synchronized (callbackLock) {
                    toNotify = new ArrayList<>(pendingCallbacks);
                    pendingCallbacks.clear();
                    checking.set(false);
                }
                notifyUpdateStateChanged();
                if (!toNotify.isEmpty()) {
                    final boolean finalSuccess = resultSuccess;
                    final ReleaseInfo finalInfo = resultInfo;
                    final String finalError = resultError;
                    AndroidUtilities.runOnUIThread(() -> {
                        for (CheckCallback cb : toNotify) {
                            cb.onComplete(finalSuccess, finalInfo, finalError);
                        }
                    });
                }
            }
        });
    }

    public void ignoreVersion(@Nullable Context context, @Nullable String versionName) {
        if (context == null || TextUtils.isEmpty(versionName)) {
            return;
        }
        String clean = MirrlyUpdateChecker.cleanVersionString(versionName);
        context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_IGNORED_VERSION, clean)
                .apply();
    }

    public boolean isVersionIgnored(@Nullable Context context, @Nullable String versionName) {
        if (context == null || TextUtils.isEmpty(versionName)) {
            return false;
        }
        String ignored = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_IGNORED_VERSION, "");
        return !TextUtils.isEmpty(ignored)
                && ignored.equals(MirrlyUpdateChecker.cleanVersionString(versionName));
    }

    @NonNull
    public static String getCurrentVersionName(@Nullable Context context) {
        if (context != null) {
            try {
                PackageInfo pInfo = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                if (pInfo != null && !TextUtils.isEmpty(pInfo.versionName)) {
                    return MirrlyUpdateChecker.cleanVersionString(pInfo.versionName);
                }
            } catch (Throwable ignore) {
            }
        }
        return MirrlyUpdateChecker.cleanVersionString(BuildVars.BUILD_VERSION_STRING);
    }

    public static int getCurrentVersionCode(@Nullable Context context) {
        if (context != null) {
            try {
                PackageInfo pInfo = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                if (pInfo != null) {
                    return pInfo.versionCode;
                }
            } catch (Throwable ignore) {
            }
        }
        return 0;
    }

    @NonNull
    private static String[] getSupportedAbis() {
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
            return Build.SUPPORTED_ABIS;
        }
        return new String[]{"arm64-v8a", "armeabi-v7a"};
    }

    private static void notifyUpdateStateChanged() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyUpdateStateChanged)
        );
    }

    @NonNull
    private static String buildMinimalCacheJson(@NonNull ReleaseInfo info) {
        try {
            com.google.gson.JsonObject root = new com.google.gson.JsonObject();
            root.addProperty("tag_name", info.tagName);
            root.addProperty("html_url", info.htmlUrl);
            root.addProperty("body", info.releaseNotes);
            com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
            for (MirrlyUpdateModels.ReleaseAsset asset : info.assets) {
                com.google.gson.JsonObject a = new com.google.gson.JsonObject();
                a.addProperty("name", asset.name);
                a.addProperty("browser_download_url", asset.downloadUrl);
                a.addProperty("size", asset.sizeBytes);
                if (!TextUtils.isEmpty(asset.expectedSha256)) {
                    a.addProperty("digest", "sha256:" + asset.expectedSha256.toLowerCase(java.util.Locale.US));
                }
                arr.add(a);
            }
            root.add("assets", arr);
            return root.toString();
        } catch (Throwable ignore) {
            return "{}";
        }
    }
}
