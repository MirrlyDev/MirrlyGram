package org.telegram.messenger.mirrly.crash;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.telegram.messenger.mirrly.MirrlyFeedbackHelper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Immutable, pre-sanitized crash report model supporting tolerant JSON persistence,
 * structured Markdown export, and length-bounded GitHub Issue URL generation.
 */
public final class MirrlyCrashReport {

    public static final String KIND_JAVA = "JAVA";
    public static final String KIND_NATIVE = "NATIVE";

    public static final int MAX_ISSUE_URL_CHARS = 5800;
    public static final int MAX_STACKTRACE_STORAGE_CHARS = 24000;

    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    @NonNull public final String id;
    @NonNull public final String crashKind;
    public final long timestampMs;
    @NonNull public final String timestampIso;
    @NonNull public final String threadName;
    public final long threadId;
    @NonNull public final String exceptionClass;
    @NonNull public final String exceptionMessage;
    @Nullable public final String causeMessage;
    @Nullable public final String suspectedPluginId;
    @NonNull public final String stackTrace;
    @NonNull public final String appVersion;
    @NonNull public final String buildType;
    @NonNull public final String deviceName;
    @NonNull public final String androidVersion;
    public final int androidSdk;
    @NonNull public final String abi;
    @NonNull public final String language;
    @NonNull public final String transportMode;
    @NonNull public final String autoPilotMode;
    @NonNull public final String masqueState;
    public final boolean batteryUnrestricted;
    @NonNull public final List<String> recentBreadcrumbs;
    @Nullable public final String reportFilePath;

    public MirrlyCrashReport(
            @NonNull String id,
            @NonNull String crashKind,
            long timestampMs,
            @NonNull String timestampIso,
            @NonNull String threadName,
            long threadId,
            @NonNull String exceptionClass,
            @NonNull String exceptionMessage,
            @Nullable String causeMessage,
            @Nullable String suspectedPluginId,
            @NonNull String stackTrace,
            @NonNull String appVersion,
            @NonNull String buildType,
            @NonNull String deviceName,
            @NonNull String androidVersion,
            int androidSdk,
            @NonNull String abi,
            @NonNull String language,
            @NonNull String transportMode,
            @NonNull String autoPilotMode,
            @NonNull String masqueState,
            boolean batteryUnrestricted,
            @Nullable List<String> recentBreadcrumbs,
            @Nullable String reportFilePath
    ) {
        this.id = MirrlyCrashSanitizer.sanitizeLine(id, 64);
        this.crashKind = KIND_NATIVE.equalsIgnoreCase(crashKind) ? KIND_NATIVE : KIND_JAVA;
        this.timestampMs = timestampMs;
        this.timestampIso = MirrlyCrashSanitizer.sanitizeLine(timestampIso, 40);
        this.threadName = MirrlyCrashSanitizer.sanitizeLine(threadName, 80);
        this.threadId = threadId;
        this.exceptionClass = MirrlyCrashSanitizer.sanitizeLine(exceptionClass, 180);
        this.exceptionMessage = MirrlyCrashSanitizer.sanitizeMultiline(exceptionMessage, 2000);
        this.causeMessage = emptyToNull(MirrlyCrashSanitizer.sanitizeMultiline(causeMessage, 600));
        this.suspectedPluginId = emptyToNull(MirrlyCrashSanitizer.sanitizeLine(suspectedPluginId, 80));
        this.stackTrace = MirrlyCrashSanitizer.sanitizeMultiline(stackTrace, MAX_STACKTRACE_STORAGE_CHARS);
        this.appVersion = MirrlyCrashSanitizer.sanitizeLine(appVersion, 64);
        this.buildType = MirrlyCrashSanitizer.sanitizeLine(buildType, 32);
        this.deviceName = MirrlyCrashSanitizer.sanitizeLine(deviceName, 80);
        this.androidVersion = MirrlyCrashSanitizer.sanitizeLine(androidVersion, 32);
        this.androidSdk = androidSdk;
        this.abi = MirrlyCrashSanitizer.sanitizeLine(abi, 32);
        this.language = MirrlyCrashSanitizer.sanitizeLine(language, 16);
        this.transportMode = MirrlyCrashSanitizer.sanitizeLine(transportMode, 40);
        this.autoPilotMode = MirrlyCrashSanitizer.sanitizeLine(autoPilotMode, 40);
        this.masqueState = MirrlyCrashSanitizer.sanitizeLine(masqueState, 48);
        this.batteryUnrestricted = batteryUnrestricted;
        List<String> cleanedLogs = new ArrayList<>();
        if (recentBreadcrumbs != null) {
            for (String line : recentBreadcrumbs) {
                String safe = MirrlyCrashSanitizer.sanitizeLine(line, MirrlyCrashBreadcrumbs.MAX_ENTRY_CHARS);
                if (!safe.isEmpty()) {
                    cleanedLogs.add(safe);
                }
            }
        }
        this.recentBreadcrumbs = Collections.unmodifiableList(cleanedLogs);
        this.reportFilePath = emptyToNull(reportFilePath);
    }

    @NonNull
    public MirrlyCrashReport withReportFilePath(@Nullable String path) {
        return new MirrlyCrashReport(
                id,
                crashKind,
                timestampMs,
                timestampIso,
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
                transportMode,
                autoPilotMode,
                masqueState,
                batteryUnrestricted,
                recentBreadcrumbs,
                path
        );
    }

    public boolean isNativeCrash() {
        return KIND_NATIVE.equals(crashKind);
    }

    @NonNull
    public String getShortExceptionClass() {
        if (exceptionClass.isEmpty()) {
            return isNativeCrash() ? "NativeCrash" : "Exception";
        }
        if (isNativeCrash() && exceptionClass.contains(" ")) {
            return exceptionClass;
        }
        int lastDot = exceptionClass.lastIndexOf('.');
        if (lastDot >= 0 && lastDot < exceptionClass.length() - 1) {
            return exceptionClass.substring(lastDot + 1);
        }
        return exceptionClass;
    }

    public int getStackTraceLineCount() {
        if (stackTrace.isEmpty()) {
            return 0;
        }
        int lines = 1;
        for (int i = 0; i < stackTrace.length(); i++) {
            if (stackTrace.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    @NonNull
    public String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("id", id);
        root.addProperty("crashKind", crashKind);
        root.addProperty("timestampMs", timestampMs);
        root.addProperty("timestampIso", timestampIso);
        root.addProperty("threadName", threadName);
        root.addProperty("threadId", threadId);
        root.addProperty("exceptionClass", exceptionClass);
        root.addProperty("exceptionMessage", exceptionMessage);
        if (causeMessage != null) {
            root.addProperty("causeMessage", causeMessage);
        }
        if (suspectedPluginId != null) {
            root.addProperty("suspectedPluginId", suspectedPluginId);
        }
        root.addProperty("stackTrace", stackTrace);
        root.addProperty("appVersion", appVersion);
        root.addProperty("buildType", buildType);
        root.addProperty("deviceName", deviceName);
        root.addProperty("androidVersion", androidVersion);
        root.addProperty("androidSdk", androidSdk);
        root.addProperty("abi", abi);
        root.addProperty("language", language);
        root.addProperty("transportMode", transportMode);
        root.addProperty("autoPilotMode", autoPilotMode);
        root.addProperty("masqueState", masqueState);
        root.addProperty("batteryUnrestricted", batteryUnrestricted);
        if (reportFilePath != null) {
            root.addProperty("reportFilePath", reportFilePath);
        }

        JsonArray logs = new JsonArray();
        for (String line : recentBreadcrumbs) {
            logs.add(line);
        }
        root.add("recentBreadcrumbs", logs);
        return PRETTY_GSON.toJson(root);
    }

    @Nullable
    public static MirrlyCrashReport fromJson(@Nullable String jsonStr) {
        if (jsonStr == null || jsonStr.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(jsonStr);
            if (!parsed.isJsonObject()) {
                return null;
            }
            JsonObject root = parsed.getAsJsonObject();
            String id = optString(root, "id", "");
            if (id.isEmpty()) {
                return null;
            }
            List<String> logs = new ArrayList<>();
            if (root.has("recentBreadcrumbs") && root.get("recentBreadcrumbs").isJsonArray()) {
                JsonArray arr = root.getAsJsonArray("recentBreadcrumbs");
                for (int i = 0; i < arr.size(); i++) {
                    JsonElement el = arr.get(i);
                    if (el != null && el.isJsonPrimitive()) {
                        logs.add(el.getAsString());
                    }
                }
            }
            return new MirrlyCrashReport(
                    id,
                    optString(root, "crashKind", KIND_JAVA),
                    optLong(root, "timestampMs", 0L),
                    optString(root, "timestampIso", ""),
                    optString(root, "threadName", "unknown"),
                    optLong(root, "threadId", 0L),
                    optString(root, "exceptionClass", "Exception"),
                    optString(root, "exceptionMessage", ""),
                    optNullableString(root, "causeMessage"),
                    optNullableString(root, "suspectedPluginId"),
                    optString(root, "stackTrace", ""),
                    optString(root, "appVersion", "MirrlyGram"),
                    optString(root, "buildType", "release"),
                    optString(root, "deviceName", "Android"),
                    optString(root, "androidVersion", ""),
                    optInt(root, "androidSdk", 0),
                    optString(root, "abi", "unknown"),
                    optString(root, "language", "en"),
                    optString(root, "transportMode", "SOCKS5"),
                    optString(root, "autoPilotMode", "Unknown"),
                    optString(root, "masqueState", "Unknown"),
                    optBoolean(root, "batteryUnrestricted", false),
                    logs,
                    optNullableString(root, "reportFilePath")
            );
        } catch (Throwable ignore) {
            return null;
        }
    }

    @NonNull
    public String toMarkdown(@Nullable String userComment) {
        String safeComment = MirrlyCrashSanitizer.sanitizeMultiline(userComment, 1500);
        StringBuilder sb = new StringBuilder(1024);
        sb.append("# MirrlyGram Crash Report\n\n");

        if (!safeComment.isEmpty()) {
            sb.append("## User Notes\n");
            sb.append(safeComment).append("\n\n");
        }

        sb.append("## Summary\n");
        sb.append("- **Type**: ").append(isNativeCrash() ? "Native Crash" : "Java Exception").append('\n');
        sb.append("- **Time (UTC)**: ").append(timestampIso).append('\n');
        sb.append("- **Exception**: `").append(exceptionClass).append("`\n");
        if (!exceptionMessage.isEmpty()) {
            sb.append("- **Message**: ").append(exceptionMessage).append('\n');
        }
        if (causeMessage != null) {
            sb.append("- **Cause**: ").append(causeMessage).append('\n');
        }
        if (suspectedPluginId != null) {
            sb.append("- **Suspected plugin**: `").append(suspectedPluginId).append("`\n");
        }
        sb.append("- **Thread**: `").append(threadName).append("` (ID: ").append(threadId).append(")\n\n");

        sb.append("## Environment\n");
        sb.append("- **App**: MirrlyGram ").append(appVersion).append(" (").append(buildType).append(")\n");
        sb.append("- **Android**: ").append(androidVersion).append(" (API ").append(androidSdk).append(")\n");
        sb.append("- **Device**: ").append(deviceName).append(" [").append(abi).append("]\n");
        sb.append("- **Language**: ").append(language).append('\n');
        sb.append("- **Transport**: ").append(transportMode).append('\n');
        sb.append("- **AutoPilot**: ").append(autoPilotMode).append('\n');
        sb.append("- **MASQUE VPN**: ").append(masqueState).append('\n');
        sb.append("- **Battery unrestricted**: ").append(batteryUnrestricted ? "Yes" : "No").append("\n\n");

        sb.append("## Stack Trace\n");
        sb.append("```\n");
        sb.append(stackTrace.isEmpty() ? "(no stack trace available)" : stackTrace);
        sb.append("\n```\n");

        if (!recentBreadcrumbs.isEmpty()) {
            sb.append("\n## Recent Error Events\n");
            sb.append("```\n");
            for (int i = 0; i < recentBreadcrumbs.size(); i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                sb.append(recentBreadcrumbs.get(i));
            }
            sb.append("\n```\n");
        }

        return sb.toString();
    }

    @NonNull
    public MirrlyFeedbackHelper.IssueLinkResult buildGitHubIssue(@Nullable String userComment) {
        String safeComment = MirrlyCrashSanitizer.sanitizeMultiline(userComment, 1200);
        String fullMarkdown = toMarkdown(safeComment);

        String shortEx = getShortExceptionClass();
        String msgPreview = MirrlyCrashSanitizer.sanitizeLine(exceptionMessage, 70);
        String title = msgPreview.isEmpty()
                ? "[Crash] " + shortEx
                : "[Crash] " + shortEx + ": " + msgPreview;
        if (title.length() > 120) {
            title = title.substring(0, 120);
        }

        String labels = "bug,crash";
        boolean trimmedOnInitial = stackTrace.length() > 2800 || recentBreadcrumbs.size() > 12;
        if (!trimmedOnInitial) {
            String initialBody = composeCompactIssueBody(safeComment, 2800, 12, false);
            String initialUrl = encodeIssueUrl(labels, title, initialBody);
            if (initialUrl.length() <= MAX_ISSUE_URL_CHARS) {
                return new MirrlyFeedbackHelper.IssueLinkResult(initialUrl, fullMarkdown, false);
            }
        }

        int[] stackBudgets = new int[]{2800, 2200, 1200, 600, 250};
        int[] logBudgets = new int[]{12, 10, 5, 0, 0};
        for (int i = 0; i < stackBudgets.length; i++) {
            String candidateBody = composeCompactIssueBody(safeComment, stackBudgets[i], logBudgets[i], true);
            String candidateUrl = encodeIssueUrl(labels, title, candidateBody);
            if (candidateUrl.length() <= MAX_ISSUE_URL_CHARS) {
                return new MirrlyFeedbackHelper.IssueLinkResult(candidateUrl, fullMarkdown, true);
            }
        }

        String fallbackBody = "### Crash Summary\n"
                + "- **Type**: " + (isNativeCrash() ? "Native Crash" : "Java Exception") + "\n"
                + "- **Exception**: `" + shortEx + "`\n"
                + "- **App**: MirrlyGram " + appVersion + " | Android " + androidVersion + " | " + deviceName + "\n\n"
                + "_(Full sanitized report copied to clipboard — paste it here)_";
        String fallbackUrl = encodeIssueUrl(labels, title, fallbackBody);
        if (fallbackUrl.length() > MAX_ISSUE_URL_CHARS) {
            String shortTitle = "[Crash] " + shortEx;
            if (shortTitle.length() > 64) {
                shortTitle = shortTitle.substring(0, 64);
            }
            fallbackUrl = encodeIssueUrl(labels, shortTitle, "_(Full sanitized report copied to clipboard)_");
        }
        return new MirrlyFeedbackHelper.IssueLinkResult(fallbackUrl, fullMarkdown, true);
    }

    @NonNull
    private String composeCompactIssueBody(
            @NonNull String safeComment,
            int maxStackChars,
            int maxLogLines,
            boolean truncatedNotice
    ) {
        StringBuilder sb = new StringBuilder(1024);
        if (!safeComment.isEmpty()) {
            sb.append("### User Notes\n");
            if (safeComment.length() > 600 && truncatedNotice) {
                sb.append(safeComment, 0, 600).append("...\n\n");
            } else {
                sb.append(safeComment).append("\n\n");
            }
        }

        sb.append("### Environment\n");
        sb.append("- **App**: MirrlyGram ").append(appVersion).append(" (").append(buildType).append(")\n");
        sb.append("- **Device**: ").append(deviceName).append(" [").append(abi).append("]\n");
        sb.append("- **Android**: ").append(androidVersion).append(" (API ").append(androidSdk).append(")\n");
        sb.append("- **Network**: ").append(transportMode).append(" | AutoPilot: ").append(autoPilotMode).append(" | MASQUE: ").append(masqueState).append('\n');
        sb.append("- **Time (UTC)**: ").append(timestampIso).append(" | **Thread**: `").append(threadName).append("`\n");
        if (suspectedPluginId != null) {
            sb.append("- **Suspected plugin**: `").append(suspectedPluginId).append("`\n");
        }
        sb.append('\n');

        sb.append("### Exception\n");
        sb.append('`').append(exceptionClass).append('`');
        if (!exceptionMessage.isEmpty()) {
            sb.append(": ").append(exceptionMessage.length() > 300 ? exceptionMessage.substring(0, 300) + "..." : exceptionMessage);
        }
        if (causeMessage != null) {
            String causeShort = causeMessage.length() > 220 ? causeMessage.substring(0, 220) + "..." : causeMessage;
            sb.append("\nCause: ").append(causeShort);
        }
        sb.append("\n\n### Stack Trace\n```\n");
        if (stackTrace.length() > maxStackChars) {
            sb.append(stackTrace, 0, maxStackChars).append("\n... [trimmed]");
        } else if (!stackTrace.isEmpty()) {
            sb.append(stackTrace);
        } else {
            sb.append("(no stack trace available)");
        }
        sb.append("\n```\n");

        if (maxLogLines > 0 && !recentBreadcrumbs.isEmpty()) {
            int start = Math.max(0, recentBreadcrumbs.size() - maxLogLines);
            sb.append("\n### Recent Error Events\n```\n");
            for (int i = start; i < recentBreadcrumbs.size(); i++) {
                if (i > start) {
                    sb.append('\n');
                }
                sb.append(recentBreadcrumbs.get(i));
            }
            sb.append("\n```\n");
        }

        if (truncatedNotice) {
            sb.append("\n_(Full sanitized report copied to clipboard)_\n");
        }
        return sb.toString();
    }

    @NonNull
    private static String encodeIssueUrl(@NonNull String labels, @NonNull String title, @NonNull String body) {
        return MirrlyFeedbackHelper.URL_ISSUES_NEW
                + "?labels=" + urlEncode(labels)
                + "&title=" + urlEncode(title)
                + "&body=" + urlEncode(body);
    }

    @NonNull
    private static String urlEncode(@NonNull String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Throwable ignore) {
            return "";
        }
    }

    @Nullable
    private static String emptyToNull(@Nullable String s) {
        return (s == null || s.isEmpty()) ? null : s;
    }

    @NonNull
    private static String optString(@NonNull JsonObject obj, @NonNull String key, @NonNull String fallback) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return obj.get(key).getAsString();
        } catch (Throwable ignore) {
            return fallback;
        }
    }

    @Nullable
    private static String optNullableString(@NonNull JsonObject obj, @NonNull String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        try {
            String value = obj.get(key).getAsString();
            return value.isEmpty() ? null : value;
        } catch (Throwable ignore) {
            return null;
        }
    }

    private static long optLong(@NonNull JsonObject obj, @NonNull String key, long fallback) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return obj.get(key).getAsLong();
        } catch (Throwable ignore) {
            return fallback;
        }
    }

    private static int optInt(@NonNull JsonObject obj, @NonNull String key, int fallback) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return obj.get(key).getAsInt();
        } catch (Throwable ignore) {
            return fallback;
        }
    }

    private static boolean optBoolean(@NonNull JsonObject obj, @NonNull String key, boolean fallback) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return obj.get(key).getAsBoolean();
        } catch (Throwable ignore) {
            return fallback;
        }
    }
}
