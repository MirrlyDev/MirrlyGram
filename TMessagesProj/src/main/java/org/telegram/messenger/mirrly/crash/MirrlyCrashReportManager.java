package org.telegram.messenger.mirrly.crash;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.exteragram.messenger.ExteraConfig;
import com.exteragram.messenger.plugins.PluginsController;

import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyFeedbackHelper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Captures uncaught Java exceptions and OS-reported native crashes (API 30+),
 * persists sanitized pending/last-crash snapshots atomically, and handles .log export.
 */
public final class MirrlyCrashReportManager {

    private static final String CRASH_DIR_NAME = "crash_reports";
    private static final String PENDING_FILENAME = "crash_pending.json";
    private static final String LAST_CRASH_FILENAME = "last_crash.json";
    private static final String PREFS_NAME = "mirrly_crash_prefs";
    private static final String KEY_LAST_NATIVE_EXIT_TS = "last_handled_native_exit_ts";
    private static final String KEY_LAST_SHOWN_CRASH_ID = "last_shown_crash_id";

    private static final int MAX_EXPORT_FILES = 3;
    private static final int MAX_NATIVE_TRACE_BYTES = 16 * 1024;
    static final long NATIVE_JAVA_DEDUP_WINDOW_MS = 15_000L;

    private static final AtomicBoolean initialized = new AtomicBoolean(false);
    private static final AtomicBoolean handlingCrash = new AtomicBoolean(false);

    private static volatile Context appContext;
    private static volatile MirrlyCrashReport pendingCrash;
    private static volatile MirrlyCrashReport lastCrash;

    private MirrlyCrashReportManager() {
    }

    public static void init(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && Process.isIsolated()) {
            return;
        }
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        Context ctx = context.getApplicationContext();
        appContext = ctx != null ? ctx : context;

        final Thread.UncaughtExceptionHandler previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                if (handlingCrash.compareAndSet(false, true)) {
                    recordCrashSynchronously(appContext, thread, throwable);
                }
            } catch (Throwable ignore) {
            } finally {
                handlingCrash.set(false);
                if (previousHandler != null) {
                    previousHandler.uncaughtException(thread, throwable);
                }
            }
        });

        try {
            loadPersistedState(appContext);
            checkNativeExitReasons(appContext);
        } catch (Throwable ignore) {
        }
    }

    public static boolean shouldAcceptNativeExit(long exitTs, long lastHandledTs, long pendingJavaTs) {
        if (exitTs <= 0L || exitTs <= lastHandledTs) {
            return false;
        }
        if (pendingJavaTs > 0L && Math.abs(exitTs - pendingJavaTs) < NATIVE_JAVA_DEDUP_WINDOW_MS) {
            return false;
        }
        return true;
    }

    public static boolean hasPendingCrash() {
        return pendingCrash != null;
    }

    @Nullable
    public static MirrlyCrashReport getPendingCrash(@Nullable Context context) {
        MirrlyCrashReport cached = pendingCrash;
        if (cached != null) {
            return cached;
        }
        Context ctx = resolveContext(context);
        if (ctx != null && !initialized.get()) {
            loadPersistedState(ctx);
        }
        return pendingCrash;
    }

    public static boolean hasSavedLastCrash(@Nullable Context context) {
        return getLastCrash(context) != null;
    }

    @Nullable
    public static MirrlyCrashReport getLastCrash(@Nullable Context context) {
        MirrlyCrashReport cached = lastCrash;
        if (cached != null) {
            return cached;
        }
        Context ctx = resolveContext(context);
        if (ctx == null) {
            return null;
        }
        File file = new File(getStorageDir(ctx), LAST_CRASH_FILENAME);
        MirrlyCrashReport loaded = readReportFromFile(file);
        if (loaded != null) {
            lastCrash = loaded;
        }
        return loaded;
    }

    public static void markPendingCrashHandled(@Nullable Context context, @Nullable String crashId) {
        pendingCrash = null;
        Context ctx = resolveContext(context);
        if (ctx == null) {
            return;
        }
        try {
            File pendingFile = new File(getStorageDir(ctx), PENDING_FILENAME);
            if (pendingFile.exists()) {
                pendingFile.delete();
            }
            if (!TextUtils.isEmpty(crashId)) {
                getPrefs(ctx).edit().putString(KEY_LAST_SHOWN_CRASH_ID, crashId).apply();
            }
        } catch (Throwable ignore) {
        }
    }

    public static void deleteSavedCrashReports(@Nullable Context context) {
        pendingCrash = null;
        lastCrash = null;
        Context ctx = resolveContext(context);
        if (ctx == null) {
            return;
        }
        try {
            File storageDir = getStorageDir(ctx);
            deleteIfExists(new File(storageDir, PENDING_FILENAME));
            deleteIfExists(new File(storageDir, LAST_CRASH_FILENAME));
            File exportDir = getExportDir(ctx);
            File[] files = exportDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    deleteIfExists(f);
                }
            }
        } catch (Throwable ignore) {
        }
    }

    @Nullable
    public static File exportReportFile(
            @NonNull Context context,
            @NonNull MirrlyCrashReport report,
            @Nullable String userComment
    ) {
        try {
            File dir = getExportDir(context);
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            String fileName = "mirrlygram_crash_" + (report.timestampMs > 0L ? report.timestampMs : System.currentTimeMillis()) + ".log";
            File outFile = new File(dir, fileName);
            byte[] bytes = report.toMarkdown(userComment).getBytes(StandardCharsets.UTF_8);
            if (!writeFileAtomically(outFile, bytes)) {
                return null;
            }
            pruneOldExports(dir);
            return outFile;
        } catch (Throwable e) {
            FileLog.e("MirrlyCrashReportManager.exportReportFile failed", e);
            return null;
        }
    }

    public static boolean shareReportFile(
            @NonNull Context context,
            @NonNull MirrlyCrashReport report,
            @Nullable String userComment
    ) {
        try {
            File file = exportReportFile(context, report, userComment);
            if (file == null || !file.exists()) {
                return false;
            }
            Uri uri = FileProvider.getUriForFile(
                    context,
                    context.getPackageName() + ".provider",
                    file
            );
            Intent sendIntent = new Intent(Intent.ACTION_SEND);
            sendIntent.setType("text/plain");
            sendIntent.putExtra(Intent.EXTRA_STREAM, uri);
            sendIntent.putExtra(Intent.EXTRA_SUBJECT, "MirrlyGram Crash Report - " + report.getShortExceptionClass());
            sendIntent.putExtra(Intent.EXTRA_TEXT, "MirrlyGram Crash Report (" + report.getShortExceptionClass() + ")\nFile: " + file.getName());
            sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            sendIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            Intent chooser = Intent.createChooser(sendIntent, LocaleController.getString(R.string.MirrlyCrashShareFileBtn));
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(chooser);
            return true;
        } catch (Throwable e) {
            FileLog.e("MirrlyCrashReportManager.shareReportFile failed", e);
            return false;
        }
    }

    private static void loadPersistedState(@NonNull Context context) {
        File storageDir = getStorageDir(context);
        File lastFile = new File(storageDir, LAST_CRASH_FILENAME);
        MirrlyCrashReport loadedLast = readReportFromFile(lastFile);
        if (loadedLast != null) {
            lastCrash = loadedLast;
        }

        File pendingFile = new File(storageDir, PENDING_FILENAME);
        MirrlyCrashReport loadedPending = readReportFromFile(pendingFile);
        if (loadedPending != null) {
            String lastShownId = getPrefs(context).getString(KEY_LAST_SHOWN_CRASH_ID, "");
            if (loadedPending.id.equals(lastShownId)) {
                // Crash-loop protection: do not auto-open a report that was already opened once.
                deleteIfExists(pendingFile);
                pendingCrash = null;
            } else {
                pendingCrash = loadedPending;
                if (lastCrash == null || loadedPending.timestampMs >= lastCrash.timestampMs) {
                    lastCrash = loadedPending;
                }
            }
        }
    }

    private static void checkNativeExitReasons(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return;
            }
            List<ApplicationExitInfo> reasons = am.getHistoricalProcessExitReasons(context.getPackageName(), 0, 5);
            if (reasons == null || reasons.isEmpty()) {
                return;
            }
            SharedPreferences prefs = getPrefs(context);
            long lastHandledTs = prefs.getLong(KEY_LAST_NATIVE_EXIT_TS, 0L);
            long pendingJavaTs = pendingCrash != null && !pendingCrash.isNativeCrash()
                    ? pendingCrash.timestampMs
                    : 0L;
            String mainProcess = context.getPackageName();

            ApplicationExitInfo newestNative = null;
            for (ApplicationExitInfo info : reasons) {
                if (info == null || info.getReason() != ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    continue;
                }
                if (!mainProcess.equals(info.getProcessName())) {
                    continue;
                }
                if (!shouldAcceptNativeExit(info.getTimestamp(), lastHandledTs, pendingJavaTs)) {
                    continue;
                }
                if (newestNative == null || info.getTimestamp() > newestNative.getTimestamp()) {
                    newestNative = info;
                }
            }
            if (newestNative == null) {
                return;
            }

            prefs.edit().putLong(KEY_LAST_NATIVE_EXIT_TS, newestNative.getTimestamp()).apply();

            String description = newestNative.getDescription();
            int signalStatus = newestNative.getStatus();
            String traceExcerpt = readBoundedStream(newestNative.getTraceInputStream(), MAX_NATIVE_TRACE_BYTES);
            StringBuilder stackBuilder = new StringBuilder(512);
            stackBuilder.append("Process: ").append(newestNative.getProcessName()).append('\n');
            stackBuilder.append("Exit reason: REASON_CRASH_NATIVE (status=").append(signalStatus).append(")\n");
            stackBuilder.append("Importance: ").append(newestNative.getImportance())
                    .append(" | PSS: ").append(newestNative.getPss()).append(" KiB")
                    .append(" | RSS: ").append(newestNative.getRss()).append(" KiB\n");
            if (!TextUtils.isEmpty(description)) {
                stackBuilder.append("Description: ").append(description).append('\n');
            }
            if (!traceExcerpt.isEmpty()) {
                stackBuilder.append("\n").append(traceExcerpt);
            }

            String exceptionTitle = "Native Crash (signal " + signalStatus + ")";
            String msg = !TextUtils.isEmpty(description) ? description : "Process terminated by native crash";
            MirrlyCrashReport report = buildReport(
                    context,
                    MirrlyCrashReport.KIND_NATIVE,
                    newestNative.getTimestamp(),
                    newestNative.getProcessName(),
                    newestNative.getPid(),
                    exceptionTitle,
                    msg,
                    null,
                    null,
                    stackBuilder.toString(),
                    MirrlyCrashBreadcrumbs.snapshot()
            );
            persistReport(context, report);
            pendingCrash = report;
            lastCrash = report;
        } catch (Throwable ignore) {
        }
    }

    private static void recordCrashSynchronously(
            @Nullable Context context,
            @Nullable Thread thread,
            @Nullable Throwable throwable
    ) {
        if (context == null || throwable == null) {
            return;
        }
        long now = System.currentTimeMillis();
        String rawStack = captureBoundedStackTrace(throwable, MirrlyCrashReport.MAX_STACKTRACE_STORAGE_CHARS);
        String suspectedPlugin = detectSuspectedPlugin(rawStack);
        Throwable cause = throwable.getCause();
        String causeMsg = cause != null
                ? cause.getClass().getName() + (cause.getMessage() != null ? ": " + cause.getMessage() : "")
                : null;
        String threadName = thread != null && thread.getName() != null ? thread.getName() : "unknown";
        @SuppressWarnings("deprecation")
        long threadId = thread != null ? thread.getId() : 0L;
        String exClass = throwable.getClass().getName();
        String exMsg = throwable.getMessage() != null ? throwable.getMessage() : "";

        MirrlyCrashReport report = buildReport(
                context,
                MirrlyCrashReport.KIND_JAVA,
                now,
                threadName,
                threadId,
                exClass,
                exMsg,
                causeMsg,
                suspectedPlugin,
                rawStack,
                MirrlyCrashBreadcrumbs.snapshot()
        );
        persistReport(context, report);
    }

    @NonNull
    private static MirrlyCrashReport buildReport(
            @NonNull Context context,
            @NonNull String kind,
            long timestampMs,
            @NonNull String threadName,
            long threadId,
            @NonNull String exceptionClass,
            @NonNull String exceptionMessage,
            @Nullable String causeMessage,
            @Nullable String suspectedPluginId,
            @NonNull String stackTrace,
            @NonNull List<String> breadcrumbs
    ) {
        MirrlyFeedbackHelper.EnvironmentSnapshot env = null;
        try {
            env = MirrlyFeedbackHelper.captureEnvironmentSnapshot(context);
        } catch (Throwable ignore) {
        }

        String appVersion = env != null ? env.appVersion : safeAppVersion();
        String deviceName = env != null ? env.deviceName : safeDeviceName();
        String androidVersion = env != null ? env.androidVersion : (Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : String.valueOf(Build.VERSION.SDK_INT));
        int androidSdk = env != null ? env.sdkInt : Build.VERSION.SDK_INT;
        String abi = env != null ? env.abi : safeAbi();
        String language = env != null ? env.language : Locale.getDefault().getLanguage();
        String transport = env != null ? env.transportMode : "Unknown";
        String autoPilot = env != null ? env.autoPilotMode : "Unknown";
        String masque = env != null ? env.masqueState : "Unknown";
        boolean batteryUnrestricted = env != null && env.batteryUnrestricted;

        String buildType = BuildConfig.DEBUG_VERSION ? "debug" : "release";

        return new MirrlyCrashReport(
                UUID.randomUUID().toString(),
                kind,
                timestampMs,
                formatUtcIso(timestampMs),
                threadName,
                threadId,
                exceptionClass,
                exceptionMessage,
                causeMessage,
                suspectedPluginId,
                stackTrace,
                appVersion,
                buildType,
                deviceName,
                androidVersion,
                androidSdk,
                abi,
                language,
                transport,
                autoPilot,
                masque,
                batteryUnrestricted,
                breadcrumbs,
                null
        );
    }

    private static void persistReport(@NonNull Context context, @NonNull MirrlyCrashReport report) {
        File dir = getStorageDir(context);
        if (!dir.exists() && !dir.mkdirs()) {
            return;
        }
        byte[] jsonBytes = report.toJson().getBytes(StandardCharsets.UTF_8);
        writeFileAtomically(new File(dir, PENDING_FILENAME), jsonBytes);
        writeFileAtomically(new File(dir, LAST_CRASH_FILENAME), jsonBytes);
    }

    private static boolean writeFileAtomically(@NonNull File target, @NonNull byte[] bytes) {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(bytes);
            fos.flush();
            try {
                fos.getFD().sync();
            } catch (Throwable ignore) {
            }
        } catch (Throwable e) {
            deleteIfExists(tmp);
            return false;
        }
        if (tmp.renameTo(target)) {
            return true;
        }
        // Fallback when atomic rename across an existing target fails on some filesystems.
        try (FileOutputStream fos = new FileOutputStream(target)) {
            fos.write(bytes);
            fos.flush();
            try {
                fos.getFD().sync();
            } catch (Throwable ignore) {
            }
            return true;
        } catch (Throwable ignore) {
            return false;
        } finally {
            deleteIfExists(tmp);
        }
    }

    @Nullable
    private static MirrlyCrashReport readReportFromFile(@NonNull File file) {
        if (!file.exists() || file.length() <= 0L || file.length() > 512 * 1024) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            String json = readBoundedStream(fis, 512 * 1024);
            return MirrlyCrashReport.fromJson(json);
        } catch (Throwable ignore) {
            return null;
        }
    }

    @NonNull
    private static String captureBoundedStackTrace(@NonNull Throwable throwable, int maxChars) {
        BoundedStringWriter sw = new BoundedStringWriter(maxChars);
        try (PrintWriter pw = new PrintWriter(sw)) {
            throwable.printStackTrace(pw);
            pw.flush();
        } catch (Throwable ignore) {
        }
        return sw.toString();
    }

    @Nullable
    private static String detectSuspectedPlugin(@NonNull String stackTrace) {
        try {
            if (!ExteraConfig.INSTANCE.getPluginsEngine()) {
                return null;
            }
            for (String pluginId : PluginsController.getInstance().getPlugins().keySet()) {
                if (pluginId != null && !pluginId.isEmpty() && stackTrace.contains(pluginId)) {
                    return pluginId;
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    @NonNull
    private static String readBoundedStream(@Nullable InputStream in, int maxBytes) {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[2048];
            int total = 0;
            int read;
            while (total < maxBytes && (read = stream.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
                out.write(buf, 0, read);
                total += read;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignore) {
            return "";
        }
    }

    private static void pruneOldExports(@NonNull File dir) {
        File[] files = dir.listFiles((d, name) -> name.startsWith("mirrlygram_crash_") && name.endsWith(".log"));
        if (files == null || files.length <= MAX_EXPORT_FILES) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        for (int i = MAX_EXPORT_FILES; i < files.length; i++) {
            deleteIfExists(files[i]);
        }
    }

    @NonNull
    private static String formatUtcIso(long timestampMs) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(timestampMs));
    }

    @NonNull
    private static String safeAppVersion() {
        return !TextUtils.isEmpty(BuildVars.BUILD_VERSION_STRING) ? BuildVars.BUILD_VERSION_STRING : "MirrlyGram";
    }

    @NonNull
    private static String safeDeviceName() {
        String m = Build.MANUFACTURER != null ? Build.MANUFACTURER.trim() : "";
        String model = Build.MODEL != null ? Build.MODEL.trim() : "";
        if (!m.isEmpty() && !model.isEmpty()) {
            return model.toLowerCase(Locale.US).startsWith(m.toLowerCase(Locale.US)) ? model : m + " " + model;
        }
        return !model.isEmpty() ? model : (!m.isEmpty() ? m : "Android");
    }

    @NonNull
    private static String safeAbi() {
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0 && !TextUtils.isEmpty(Build.SUPPORTED_ABIS[0])) {
            return Build.SUPPORTED_ABIS[0];
        }
        return "unknown";
    }

    @NonNull
    private static File getStorageDir(@NonNull Context context) {
        return new File(context.getFilesDir(), CRASH_DIR_NAME);
    }

    @NonNull
    private static File getExportDir(@NonNull Context context) {
        return new File(context.getCacheDir(), CRASH_DIR_NAME);
    }

    @NonNull
    private static SharedPreferences getPrefs(@NonNull Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    @Nullable
    private static Context resolveContext(@Nullable Context context) {
        if (context != null) {
            Context app = context.getApplicationContext();
            return app != null ? app : context;
        }
        return appContext;
    }

    private static void deleteIfExists(@Nullable File file) {
        if (file != null && file.exists()) {
            try {
                file.delete();
            } catch (Throwable ignore) {
            }
        }
    }

    private static final class BoundedStringWriter extends Writer {
        private final StringWriter delegate = new StringWriter(1024);
        private final int maxChars;
        private boolean capped;

        BoundedStringWriter(int maxChars) {
            this.maxChars = maxChars;
        }

        @Override
        public void write(@NonNull char[] cbuf, int off, int len) {
            if (capped) {
                return;
            }
            int remaining = maxChars - delegate.getBuffer().length();
            if (remaining <= 0) {
                capped = true;
                return;
            }
            if (len >= remaining) {
                delegate.write(cbuf, off, remaining);
                capped = true;
            } else {
                delegate.write(cbuf, off, len);
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        @NonNull
        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}
