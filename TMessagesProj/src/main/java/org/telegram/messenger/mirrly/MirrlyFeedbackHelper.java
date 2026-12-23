package org.telegram.messenger.mirrly;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Sanitizes client/engine runtime metadata and builds pre-filled GitHub Issue links
 * and plain-text reports without leaking user secrets, accounts, or private endpoints.
 */
public final class MirrlyFeedbackHelper {

    public static final int TYPE_BUG = 0;
    public static final int TYPE_FEATURE = 1;

    public static final String URL_CLIENT_REPO = "https://github.com/MirrlyDev/MirrlyGram";
    public static final String URL_ISSUES_NEW = URL_CLIENT_REPO + "/issues/new";
    public static final String URL_ISSUES_CHOOSE = URL_CLIENT_REPO + "/issues/new/choose";
    public static final String URL_ISSUES_LIST = URL_CLIENT_REPO + "/issues";
    public static final String URL_PROXY_REPO = "https://github.com/MirrlyDev/Mirrly-TG-Proxy";
    public static final String URL_TG_CHANNEL = "https://t.me/WhyOKyHb";
    public static final String URL_GITHUB_PROFILE = "https://github.com/joycecurcirt539-dot";
    public static final String URL_GPL_V3 = "https://www.gnu.org/licenses/gpl-3.0.html";

    static final int MAX_ISSUE_URL_CHARS = 5800;

    private MirrlyFeedbackHelper() {
    }

    public static final class EnvironmentSnapshot {
        public final String appVersion;
        public final String androidVersion;
        public final int sdkInt;
        public final String deviceName;
        public final String abi;
        public final String language;
        public final String transportMode;
        public final String autoPilotMode;
        public final String masqueState;
        public final boolean batteryUnrestricted;

        public EnvironmentSnapshot(
                @NonNull String appVersion,
                @NonNull String androidVersion,
                int sdkInt,
                @NonNull String deviceName,
                @NonNull String abi,
                @NonNull String language,
                @NonNull String transportMode,
                @NonNull String autoPilotMode,
                @NonNull String masqueState,
                boolean batteryUnrestricted
        ) {
            this.appVersion = appVersion;
            this.androidVersion = androidVersion;
            this.sdkInt = sdkInt;
            this.deviceName = deviceName;
            this.abi = abi;
            this.language = language;
            this.transportMode = transportMode;
            this.autoPilotMode = autoPilotMode;
            this.masqueState = masqueState;
            this.batteryUnrestricted = batteryUnrestricted;
        }
    }

    public static final class IssueLinkResult {
        @NonNull public final String url;
        @NonNull public final String fullMarkdownBody;
        public final boolean bodyTruncatedForUrl;

        public IssueLinkResult(@NonNull String url, @NonNull String fullMarkdownBody, boolean bodyTruncatedForUrl) {
            this.url = url;
            this.fullMarkdownBody = fullMarkdownBody;
            this.bodyTruncatedForUrl = bodyTruncatedForUrl;
        }
    }

    @NonNull
    public static EnvironmentSnapshot captureEnvironmentSnapshot(@Nullable Context context) {
        Context ctx = context != null ? context : ApplicationLoader.applicationContext;
        MirrlyConfig.load();

        String appVersion = BuildVars.BUILD_VERSION_STRING;
        if (ctx != null) {
            try {
                PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
                if (info != null && !TextUtils.isEmpty(info.versionName)) {
                    long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                            ? info.getLongVersionCode()
                            : info.versionCode;
                    appVersion = info.versionName + " (" + code + ")";
                }
            } catch (Throwable ignore) {
            }
        }
        if (TextUtils.isEmpty(appVersion)) {
            appVersion = "MirrlyGram";
        }

        String manufacturer = safePart(Build.MANUFACTURER);
        String model = safePart(Build.MODEL);
        String deviceName;
        if (!manufacturer.isEmpty() && !model.isEmpty()) {
            deviceName = model.toLowerCase(Locale.US).startsWith(manufacturer.toLowerCase(Locale.US))
                    ? model
                    : manufacturer + " " + model;
        } else if (!model.isEmpty()) {
            deviceName = model;
        } else if (!manufacturer.isEmpty()) {
            deviceName = manufacturer;
        } else {
            deviceName = "Android";
        }

        String abi = "unknown";
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0 && !TextUtils.isEmpty(Build.SUPPORTED_ABIS[0])) {
            abi = Build.SUPPORTED_ABIS[0];
        }

        String lang = Locale.getDefault().getLanguage();
        try {
            String currentLang = LocaleController.getInstance().getCurrentLocale().getLanguage();
            if (!TextUtils.isEmpty(currentLang)) {
                lang = currentLang;
            }
        } catch (Throwable ignore) {
        }
        if (TextUtils.isEmpty(lang)) {
            lang = "en";
        }

        int apMode = MirrlyConfig.autoPilotMode;
        String transport = MirrlyEngineController.isMtprotoSelected() ? "MTProto" : "SOCKS5";
        if (apMode == 2) {
            transport += " (Rescue)";
        }

        String autoPilotState = apMode == 1 ? "Full Auto" : (apMode == 2 ? "Emergency Rescue" : "Manual / Off");

        String masqueState = formatMasqueState(
                MirrlyConfig.isMasqueBypassedBySystemVpn(),
                MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled(),
                (MirrlyConfig.isMasqueBypassedBySystemVpn()
                        || (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()))
                        ? null
                        : MasqueNativeEngine.getStatus()
        );

        boolean batteryUnrestricted = MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(ctx);
        String release = !TextUtils.isEmpty(Build.VERSION.RELEASE) ? Build.VERSION.RELEASE : String.valueOf(Build.VERSION.SDK_INT);

        return new EnvironmentSnapshot(
                appVersion,
                release,
                Build.VERSION.SDK_INT,
                deviceName,
                abi,
                lang,
                transport,
                autoPilotState,
                masqueState,
                batteryUnrestricted
        );
    }

    static String formatMasqueState(
            boolean bypassedBySystemVpn,
            boolean featureEnabled,
            @Nullable MasqueNativeEngine.EngineStatus st
    ) {
        if (bypassedBySystemVpn) {
            return "Bypassed (System VPN)";
        }
        if (!featureEnabled) {
            return "Disabled";
        }
        if (st == null) {
            return "Standby";
        }
        if (st.isReady()) {
            return "Ready (" + st.transport + ")";
        }
        String phase = st.phase != null ? st.phase.trim() : "";
        if (phase.isEmpty()
                || "disconnected".equalsIgnoreCase(phase)
                || "stopped".equalsIgnoreCase(phase)
                || "idle".equalsIgnoreCase(phase)) {
            return "Standby";
        }
        if ("error".equalsIgnoreCase(phase) && !TextUtils.isEmpty(st.errorCode)) {
            return "Error (" + sanitizeSingleLine(st.errorCode, 24) + ")";
        }
        return "Pending (" + sanitizeSingleLine(phase, 24) + ")";
    }

    @NonNull
    public static String formatEnvironmentSummary(@NonNull EnvironmentSnapshot env) {
        return "- App: MirrlyGram " + sanitizeSingleLine(env.appVersion, 64) + "\n"
                + "- Android: " + sanitizeSingleLine(env.androidVersion, 32) + " (API " + env.sdkInt + ")\n"
                + "- Device: " + sanitizeSingleLine(env.deviceName, 64) + " [" + sanitizeSingleLine(env.abi, 24) + "]\n"
                + "- Language: " + sanitizeSingleLine(env.language, 16) + "\n"
                + "- Transport: " + sanitizeSingleLine(env.transportMode, 32) + "\n"
                + "- AutoPilot: " + sanitizeSingleLine(env.autoPilotMode, 32) + "\n"
                + "- MASQUE VPN: " + sanitizeSingleLine(env.masqueState, 40) + "\n"
                + "- Battery unrestricted: " + (env.batteryUnrestricted ? "Yes" : "No");
    }

    @NonNull
    public static String formatCompactPreview(@NonNull EnvironmentSnapshot env) {
        return sanitizeSingleLine(env.appVersion, 32)
                + " • Android " + sanitizeSingleLine(env.androidVersion, 16)
                + " • " + sanitizeSingleLine(env.deviceName, 28)
                + " • " + sanitizeSingleLine(env.transportMode, 20);
    }

    @NonNull
    public static IssueLinkResult buildGitHubIssue(
            int type,
            @Nullable String userTitle,
            @Nullable String userDetails,
            @Nullable EnvironmentSnapshot env,
            boolean includeEnv
    ) {
        boolean isFeature = (type == TYPE_FEATURE);
        String label = isFeature ? "enhancement" : "bug";
        String cleanTitle = sanitizeSingleLine(userTitle, 120);
        if (cleanTitle.isEmpty()) {
            cleanTitle = isFeature ? "[Feature]: " : "[Bug]: ";
        } else if (isFeature && !cleanTitle.toLowerCase(Locale.US).startsWith("[feature]")) {
            cleanTitle = "[Feature]: " + cleanTitle;
        } else if (!isFeature && !cleanTitle.toLowerCase(Locale.US).startsWith("[bug]")) {
            cleanTitle = "[Bug]: " + cleanTitle;
        }

        String cleanBodyText = sanitizeMultiline(userDetails, 12000);
        String fullMarkdown = composeIssueMarkdown(isFeature, cleanBodyText, env, includeEnv);

        String fullUrl = encodeIssueUrl(label, cleanTitle, fullMarkdown);
        if (fullUrl.length() <= MAX_ISSUE_URL_CHARS) {
            return new IssueLinkResult(fullUrl, fullMarkdown, false);
        }

        String compactEnvNote = includeEnv && env != null
                ? "\n\n### Environment\n- App: MirrlyGram " + sanitizeSingleLine(env.appVersion, 40)
                        + " | Android " + sanitizeSingleLine(env.androidVersion, 16)
                        + " | " + sanitizeSingleLine(env.deviceName, 36)
                        + "\n_(Full details copied to clipboard if needed)_"
                : "";
        int budget = 1400;
        String truncatedDetails = cleanBodyText.length() > budget
                ? cleanBodyText.substring(0, budget) + "\n..."
                : cleanBodyText;
        String compactMarkdown = composeIssueMarkdown(isFeature, truncatedDetails, null, false) + compactEnvNote;
        String compactUrl = encodeIssueUrl(label, cleanTitle, compactMarkdown);
        if (compactUrl.length() > MAX_ISSUE_URL_CHARS) {
            String fallbackBody = isFeature
                    ? "### Request type\nFeature proposal\n\n### Details\n(Pasted from clipboard)"
                    : "### Report type\nBug report\n\n### Details\n(Pasted from clipboard)";
            compactUrl = encodeIssueUrl(label, cleanTitle, fallbackBody);
        }
        return new IssueLinkResult(compactUrl, fullMarkdown, true);
    }

    @NonNull
    public static String composePlainTextReport(
            int type,
            @Nullable String userTitle,
            @Nullable String userDetails,
            @Nullable EnvironmentSnapshot env,
            boolean includeEnv
    ) {
        boolean isFeature = (type == TYPE_FEATURE);
        StringBuilder sb = new StringBuilder();
        sb.append(isFeature ? "[Feature Request]" : "[Bug Report]");
        String cleanTitle = sanitizeSingleLine(userTitle, 140);
        if (!cleanTitle.isEmpty()) {
            sb.append(' ').append(cleanTitle);
        }
        sb.append("\n\n");
        String cleanDetails = sanitizeMultiline(userDetails, 12000);
        if (!cleanDetails.isEmpty()) {
            sb.append(cleanDetails).append("\n\n");
        }
        if (includeEnv && env != null) {
            sb.append(formatEnvironmentSummary(env));
        }
        return sb.toString().trim();
    }

    @NonNull
    private static String composeIssueMarkdown(
            boolean isFeature,
            @NonNull String details,
            @Nullable EnvironmentSnapshot env,
            boolean includeEnv
    ) {
        StringBuilder body = new StringBuilder();
        if (isFeature) {
            body.append("### Request type\nFeature / Enhancement suggestion\n\n");
            body.append("### What would you like to add or improve?\n");
            body.append(details.isEmpty() ? "_Describe your idea here..._\n" : details + "\n");
        } else {
            body.append("### Report type\nBug report\n\n");
            body.append("### What happened & steps to reproduce?\n");
            body.append(details.isEmpty() ? "_Describe what went wrong and how to reproduce it..._\n\n### Expected behavior\n_What should happen instead?_\n" : details + "\n");
        }
        if (includeEnv && env != null) {
            body.append("\n### Device & MirrlyGram Environment\n");
            body.append(formatEnvironmentSummary(env)).append('\n');
        }
        return body.toString();
    }

    @NonNull
    private static String encodeIssueUrl(@NonNull String label, @NonNull String title, @NonNull String body) {
        return URL_ISSUES_NEW
                + "?labels=" + urlEncode(label)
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

    @NonNull
    private static String safePart(@Nullable String s) {
        return s == null ? "" : s.trim();
    }

    @NonNull
    private static String sanitizeSingleLine(@Nullable String s, int maxLen) {
        if (s == null) {
            return "";
        }
        String trimmed = s.replace('\r', ' ').replace('\n', ' ').trim();
        if (trimmed.length() > maxLen) {
            return trimmed.substring(0, maxLen);
        }
        return trimmed;
    }

    @NonNull
    private static String sanitizeMultiline(@Nullable String s, int maxLen) {
        if (s == null) {
            return "";
        }
        String normalized = s.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (normalized.length() > maxLen) {
            return normalized.substring(0, maxLen);
        }
        return normalized;
    }
}
