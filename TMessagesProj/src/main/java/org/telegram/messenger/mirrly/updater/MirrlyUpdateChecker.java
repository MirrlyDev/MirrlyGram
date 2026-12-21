package org.telegram.messenger.mirrly.updater;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ApkArch;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseAsset;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseInfo;
import org.telegram.utils.proxy.ProxySettings;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class MirrlyUpdateChecker {

    private static final Pattern VERSION_CORE_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)+)");
    private static final Pattern VERSION_CODE_PATTERN = Pattern.compile("(?:\\+|\\(|build\\s*|code\\s*)(\\d{4,6})\\)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEX64_PATTERN = Pattern.compile("\\b([a-fA-F0-9]{64})\\b");
    private static final Pattern VT_URL_PATTERN = Pattern.compile(
            "(https://(?:www\\.)?virustotal\\.com/gui/file/([a-fA-F0-9]{64})(?:/[a-zA-Z0-9_-]+)?)(?:\\)?\\s*\\((\\d+/\\d+)\\))?",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern DIGEST_SHA256_PATTERN = Pattern.compile("^sha256:([a-fA-F0-9]{64})$", Pattern.CASE_INSENSITIVE);

    private static volatile OkHttpClient directClient;

    private MirrlyUpdateChecker() {
    }

    public static final class CheckResult {
        public final boolean success;
        @Nullable public final ReleaseInfo releaseInfo;
        @Nullable public final String errorMessage;

        private CheckResult(boolean success, @Nullable ReleaseInfo releaseInfo, @Nullable String errorMessage) {
            this.success = success;
            this.releaseInfo = releaseInfo;
            this.errorMessage = errorMessage;
        }

        public static CheckResult ok(@NonNull ReleaseInfo info) {
            return new CheckResult(true, info, null);
        }

        public static CheckResult fail(@NonNull String message) {
            return new CheckResult(false, null, message);
        }
    }

    @NonNull
    private static OkHttpClient getDirectClient() {
        OkHttpClient client = directClient;
        if (client == null) {
            synchronized (MirrlyUpdateChecker.class) {
                client = directClient;
                if (client == null) {
                    client = new OkHttpClient.Builder()
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(20, TimeUnit.SECONDS)
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .retryOnConnectionFailure(true)
                            .build();
                    directClient = client;
                }
            }
        }
        return client;
    }

    @Nullable
    public static OkHttpClient createLocalSocksFallbackClient() {
        try {
            if (MirrlyEngineController.isLibraryLoaded()
                    && MirrlyEngineController.isLocalProxyActive()
                    && (MirrlyEngineController.isSocks5Selected() || MirrlyConfig.isDualTransportEnabled())
                    && MirrlyConfig.effectiveSocks5Port > 0) {
                return getDirectClient().newBuilder()
                        .proxy(new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(MirrlyConfig.LOCALHOST, MirrlyConfig.effectiveSocks5Port)))
                        .build();
            }
        } catch (Throwable ignore) {
        }
        try {
            if (MasqueProxyController.isRunning()) {
                int httpPort = MasqueProxyController.getHttpPort();
                if (httpPort > 0) {
                    return getDirectClient().newBuilder()
                            .proxy(new Proxy(Proxy.Type.HTTP, new InetSocketAddress(MirrlyConfig.LOCALHOST, httpPort)))
                            .build();
                }
                int socksPort = MasqueProxyController.getSocksPort();
                if (socksPort > 0) {
                    return getDirectClient().newBuilder()
                            .proxy(new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(MirrlyConfig.LOCALHOST, socksPort)))
                            .build();
                }
            }
        } catch (Throwable ignore) {
        }
        try {
            if (SharedConfig.isProxyEnabled() && SharedConfig.currentProxy != null) {
                ProxySettings settings = SharedConfig.currentProxy.settings;
                if (settings.getType() == ProxySettings.Type.SOCKS5
                        && settings.isValid()
                        && settings.getPort() > 0
                        && settings.getUser().isEmpty()) {
                    return getDirectClient().newBuilder()
                            .proxy(new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(settings.getAddress(), settings.getPort())))
                            .build();
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    @NonNull
    public static CheckResult fetchLatestRelease(
            @NonNull String currentVersionName,
            int currentVersionCode,
            @Nullable String[] supportedAbis,
            @Nullable String packageName,
            @Nullable String cachedEtag
    ) {
        Request.Builder rb = new Request.Builder()
                .url(MirrlyUpdateModels.GITHUB_API_LATEST_URL)
                .header("User-Agent", "MirrlyGram-Android/" + currentVersionName)
                .header("Accept", "application/vnd.github+json");
        if (cachedEtag != null && !cachedEtag.trim().isEmpty()) {
            rb.header("If-None-Match", cachedEtag.trim());
        } else {
            rb.header("Cache-Control", "no-cache");
        }
        Request request = rb.build();

        Response response = null;
        IOException directError = null;
        try {
            response = getDirectClient().newCall(request).execute();
        } catch (IOException e) {
            directError = e;
        }

        if (response == null) {
            OkHttpClient proxyClient = createLocalSocksFallbackClient();
            if (proxyClient != null) {
                try {
                    response = proxyClient.newCall(request).execute();
                } catch (IOException proxyErr) {
                    directError = proxyErr;
                }
            }
        }

        if (response == null) {
            String msg = directError != null && directError.getMessage() != null
                    ? directError.getMessage()
                    : "Network error";
            return CheckResult.fail(msg);
        }

        try (Response resp = response) {
            int code = resp.code();
            if (code == 304) {
                ReleaseInfo notModified = new ReleaseInfo(
                        "",
                        cleanVersionString(currentVersionName),
                        currentVersionCode,
                        MirrlyUpdateModels.GITHUB_RELEASES_HTML_URL,
                        "",
                        "",
                        false,
                        true,
                        cachedEtag,
                        Collections.emptyList(),
                        null
                );
                return CheckResult.ok(notModified);
            }
            if (code == 403 || code == 429) {
                return CheckResult.fail("GitHub API rate limit (HTTP " + code + ")");
            }
            if (code < 200 || code >= 300) {
                return CheckResult.fail("GitHub HTTP " + code);
            }
            ResponseBody body = resp.body();
            String jsonStr = body != null ? body.string() : "";
            if (jsonStr.trim().isEmpty()) {
                return CheckResult.fail("Empty GitHub response");
            }
            String etag = resp.header("ETag");
            if (etag == null) {
                etag = resp.header("etag");
            }
            ReleaseInfo info = parseReleaseJson(
                    jsonStr,
                    currentVersionName,
                    currentVersionCode,
                    supportedAbis,
                    packageName,
                    etag
            );
            return CheckResult.ok(info);
        } catch (Exception e) {
            return CheckResult.fail(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    @NonNull
    private static String optString(@NonNull JsonObject obj, @NonNull String key) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return "";
        }
        try {
            return el.getAsString();
        } catch (Throwable ignore) {
            return "";
        }
    }

    private static long optLong(@NonNull JsonObject obj, @NonNull String key, long fallback) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return el.getAsLong();
        } catch (Throwable ignore) {
            return fallback;
        }
    }

    @NonNull
    public static ReleaseInfo parseReleaseJson(
            @NonNull String jsonString,
            @NonNull String currentVersionName,
            int currentVersionCode,
            @Nullable String[] supportedAbis,
            @Nullable String packageName,
            @Nullable String etag
    ) throws Exception {
        JsonElement rootEl = JsonParser.parseString(jsonString);
        if (rootEl == null || !rootEl.isJsonObject()) {
            throw new IllegalArgumentException("Invalid GitHub release JSON");
        }
        JsonObject json = rootEl.getAsJsonObject();
        String tagName = optString(json, "tag_name").trim();
        String releaseName = optString(json, "name").trim();
        String htmlUrl = optString(json, "html_url").trim();
        if (!htmlUrl.toLowerCase(Locale.US).startsWith("https://")) {
            htmlUrl = MirrlyUpdateModels.GITHUB_RELEASES_HTML_URL;
        }
        String bodyText = optString(json, "body");

        String latestVersion = cleanVersionString(!tagName.isEmpty() ? tagName : releaseName);
        if (latestVersion.isEmpty() && !releaseName.isEmpty()) {
            latestVersion = cleanVersionString(releaseName);
        }
        int latestCode = extractVersionCode(!tagName.isEmpty() ? tagName : releaseName);
        if (latestCode <= 0 && !releaseName.isEmpty()) {
            latestCode = extractVersionCode(releaseName);
        }
        if (latestCode <= 0 && !bodyText.isEmpty()) {
            latestCode = extractVersionCode(bodyText);
        }

        boolean isStandalonePkg = packageName != null && packageName.endsWith(".web");
        List<ReleaseAsset> assets = new ArrayList<>();
        JsonElement assetsEl = json.get("assets");
        JsonArray assetsArray = (assetsEl != null && assetsEl.isJsonArray()) ? assetsEl.getAsJsonArray() : null;
        if (assetsArray != null) {
            for (int i = 0; i < assetsArray.size(); i++) {
                JsonElement itemEl = assetsArray.get(i);
                if (itemEl == null || !itemEl.isJsonObject()) {
                    continue;
                }
                JsonObject obj = itemEl.getAsJsonObject();
                String name = optString(obj, "name").trim();
                String url = optString(obj, "browser_download_url").trim();
                long size = optLong(obj, "size", 0L);
                if (name.isEmpty() || !url.toLowerCase(Locale.US).startsWith("https://")) {
                    continue;
                }
                String lowerName = name.toLowerCase(Locale.US);
                if (!lowerName.endsWith(".apk") || lowerName.contains("debug")) {
                    continue;
                }
                boolean isSpecialVariant = lowerName.contains("-standalone")
                        || lowerName.contains("-huawei")
                        || lowerName.contains("-ha-");
                if (!isStandalonePkg && isSpecialVariant) {
                    continue;
                }
                if (isStandalonePkg && !lowerName.contains("standalone")) {
                    continue;
                }

                ApkArch arch = ApkArch.fromAssetName(name);
                String sha = extractDigestSha256(optString(obj, "digest"));
                if (sha == null) {
                    sha = extractSha256ForAsset(bodyText, name, arch);
                }
                VirusTotalMatch vtMatch = extractVirusTotalForAsset(bodyText, name, arch, sha);
                if (sha == null && vtMatch != null && vtMatch.sha256Upper != null) {
                    sha = vtMatch.sha256Upper;
                }
                String vtUrl = vtMatch != null
                        ? vtMatch.url
                        : (sha != null ? "https://www.virustotal.com/gui/file/" + sha.toLowerCase(Locale.US) : null);
                String vtStats = vtMatch != null ? vtMatch.stats : null;

                assets.add(new ReleaseAsset(name, url, size, arch, sha, vtUrl, vtStats));
            }
        }

        Collections.sort(assets, new Comparator<ReleaseAsset>() {
            @Override
            public int compare(ReleaseAsset a, ReleaseAsset b) {
                int rankCmp = Integer.compare(
                        ApkArch.rankForDevice(a.arch, supportedAbis),
                        ApkArch.rankForDevice(b.arch, supportedAbis)
                );
                if (rankCmp != 0) {
                    return rankCmp;
                }
                return a.name.compareToIgnoreCase(b.name);
            }
        });

        ReleaseAsset recommended = null;
        for (ReleaseAsset asset : assets) {
            if (ApkArch.isCompatibleWithDevice(asset.arch, supportedAbis)) {
                recommended = asset;
                break;
            }
        }
        if (recommended == null && !assets.isEmpty()) {
            recommended = assets.get(0);
        }

        boolean isUpdateAvailable = !assets.isEmpty()
                && isVersionNewer(latestVersion, latestCode, currentVersionName, currentVersionCode);
        String cleanChangelog = buildCleanChangelog(bodyText);

        return new ReleaseInfo(
                tagName.isEmpty() ? ("v" + latestVersion) : tagName,
                latestVersion,
                latestCode,
                htmlUrl,
                bodyText,
                cleanChangelog,
                isUpdateAvailable,
                false,
                etag,
                assets,
                recommended
        );
    }

    @Nullable
    private static String extractDigestSha256(@Nullable String digest) {
        if (digest == null) {
            return null;
        }
        Matcher m = DIGEST_SHA256_PATTERN.matcher(digest.trim());
        if (m.matches()) {
            String hex = m.group(1).toUpperCase(Locale.US);
            if (!MirrlyUpdateModels.OFFICIAL_RELEASE_CERT_SHA256.equals(hex)) {
                return hex;
            }
        }
        return null;
    }

    private static boolean isSigningCertLine(@NonNull String line) {
        String lower = line.toLowerCase(Locale.US);
        return lower.contains("подписи")
                || lower.contains("keystore")
                || lower.contains("certificate")
                || lower.contains("signing")
                || lower.contains("keytool")
                || lower.contains("apksigner")
                || lower.replace(":", "").contains(MirrlyUpdateModels.OFFICIAL_RELEASE_CERT_SHA256.toLowerCase(Locale.US));
    }

    @Nullable
    public static String extractSha256ForAsset(
            @Nullable String bodyText,
            @Nullable String assetName,
            @NonNull ApkArch arch
    ) {
        if (bodyText == null || bodyText.trim().isEmpty() || assetName == null || assetName.trim().isEmpty()) {
            return null;
        }
        String[] lines = bodyText.split("\\r?\\n");
        String lowerAsset = assetName.toLowerCase(Locale.US);
        String archToken = arch.abiName.toLowerCase(Locale.US);

        String byExactAsset = findShaInSection(lines, lowerAsset);
        if (byExactAsset != null) {
            return byExactAsset;
        }
        return findShaInSection(lines, archToken);
    }

    @Nullable
    private static String findShaInSection(@NonNull String[] lines, @NonNull String needleLower) {
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (isSigningCertLine(line)) {
                continue;
            }
            if (!line.toLowerCase(Locale.US).contains(needleLower)) {
                continue;
            }
            String sameLineHex = extractNonCertHex64(line);
            if (sameLineHex != null) {
                return sameLineHex;
            }
            for (int j = i + 1; j < Math.min(lines.length, i + 5); j++) {
                String sub = lines[j];
                String trimmed = sub.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("##") || trimmed.startsWith("---")) {
                    break;
                }
                if (sub.startsWith("* ") && !sub.toLowerCase(Locale.US).contains(needleLower)) {
                    break;
                }
                if (isSigningCertLine(sub)) {
                    continue;
                }
                if (trimmed.toLowerCase(Locale.US).contains("sha-256") || trimmed.toLowerCase(Locale.US).contains("sha256")) {
                    String subHex = extractNonCertHex64(sub);
                    if (subHex != null) {
                        return subHex;
                    }
                }
            }
        }
        return null;
    }

    @Nullable
    private static String extractNonCertHex64(@NonNull String line) {
        Matcher m = HEX64_PATTERN.matcher(line);
        while (m.find()) {
            String hex = m.group(1).toUpperCase(Locale.US);
            if (!MirrlyUpdateModels.OFFICIAL_RELEASE_CERT_SHA256.equals(hex)) {
                return hex;
            }
        }
        return null;
    }

    public static final class VirusTotalMatch {
        @NonNull public final String url;
        @NonNull public final String sha256Upper;
        @Nullable public final String stats;

        VirusTotalMatch(@NonNull String url, @NonNull String sha256Upper, @Nullable String stats) {
            this.url = url;
            this.sha256Upper = sha256Upper;
            this.stats = stats;
        }
    }

    @Nullable
    public static VirusTotalMatch extractVirusTotalForAsset(
            @Nullable String bodyText,
            @Nullable String assetName,
            @NonNull ApkArch arch,
            @Nullable String expectedSha256
    ) {
        if (bodyText != null && !bodyText.trim().isEmpty()) {
            String[] lines = bodyText.split("\\r?\\n");
            if (assetName != null && !assetName.trim().isEmpty()) {
                VirusTotalMatch byName = findVtInSection(lines, assetName.toLowerCase(Locale.US));
                if (byName != null) {
                    return byName;
                }
            }
            VirusTotalMatch byArch = findVtInSection(lines, arch.abiName.toLowerCase(Locale.US));
            if (byArch != null) {
                return byArch;
            }
            if (expectedSha256 != null && expectedSha256.length() == 64) {
                String expectedLower = expectedSha256.toLowerCase(Locale.US);
                for (String line : lines) {
                    Matcher m = VT_URL_PATTERN.matcher(line);
                    if (m.find() && expectedLower.equalsIgnoreCase(m.group(2))) {
                        return new VirusTotalMatch(m.group(1), expectedSha256.toUpperCase(Locale.US), m.group(3));
                    }
                }
            }
        }
        if (expectedSha256 != null && expectedSha256.length() == 64) {
            return new VirusTotalMatch(
                    "https://www.virustotal.com/gui/file/" + expectedSha256.toLowerCase(Locale.US),
                    expectedSha256.toUpperCase(Locale.US),
                    null
            );
        }
        return null;
    }

    @Nullable
    private static VirusTotalMatch findVtInSection(@NonNull String[] lines, @NonNull String needleLower) {
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (!line.toLowerCase(Locale.US).contains(needleLower)) {
                continue;
            }
            Matcher same = VT_URL_PATTERN.matcher(line);
            if (same.find()) {
                return new VirusTotalMatch(same.group(1), same.group(2).toUpperCase(Locale.US), same.group(3));
            }
            for (int j = i + 1; j < Math.min(lines.length, i + 6); j++) {
                String sub = lines[j];
                String trimmed = sub.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("##") || trimmed.startsWith("---")) {
                    break;
                }
                if (sub.startsWith("* ") && !sub.toLowerCase(Locale.US).contains(needleLower)) {
                    break;
                }
                Matcher subMatch = VT_URL_PATTERN.matcher(sub);
                if (subMatch.find()) {
                    return new VirusTotalMatch(
                            subMatch.group(1),
                            subMatch.group(2).toUpperCase(Locale.US),
                            subMatch.group(3)
                    );
                }
            }
        }
        return null;
    }

    @NonNull
    public static String buildCleanChangelog(@Nullable String bodyText) {
        if (bodyText == null || bodyText.trim().isEmpty()) {
            return "";
        }
        String[] lines = bodyText.split("\\r?\\n");
        StringBuilder out = new StringBuilder();
        boolean skippingTechnicalSection = false;
        for (String raw : lines) {
            String trimmed = raw.trim();
            String lower = trimmed.toLowerCase(Locale.US);

            if (trimmed.startsWith("## ")) {
                if (lower.contains("контрольн")
                        || lower.contains("sha-256")
                        || lower.contains("sha256")
                        || lower.contains("virustotal")
                        || lower.contains("назначение установочн")
                        || lower.contains("checksum")) {
                    skippingTechnicalSection = true;
                    continue;
                }
                skippingTechnicalSection = false;
                String heading = trimmed.substring(3).trim();
                if (heading.matches("^\\d+\\.\\s+.*")) {
                    heading = heading.replaceFirst("^\\d+\\.\\s+", "");
                }
                if (out.length() > 0) {
                    out.append('\n');
                }
                out.append(heading).append('\n');
                continue;
            }
            if (trimmed.equals("---") || trimmed.equals("***")) {
                skippingTechnicalSection = false;
                continue;
            }
            if (skippingTechnicalSection) {
                continue;
            }
            if (isSigningCertLine(trimmed)
                    || lower.contains("sha-256")
                    || lower.contains("sha256")
                    || lower.contains("virustotal.com/gui/file/")) {
                continue;
            }
            String cleanLine = trimmed.replaceAll("\\*\\*([^*]+)\\*\\*", "$1").replace("`", "");
            if (cleanLine.isEmpty()) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
                    out.append('\n');
                }
                continue;
            }
            if (cleanLine.startsWith("* ")) {
                cleanLine = "• " + cleanLine.substring(2);
            } else if (cleanLine.startsWith("- ")) {
                cleanLine = "• " + cleanLine.substring(2);
            }
            if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
                out.append('\n');
            }
            out.append(cleanLine);
        }
        return out.toString().replaceAll("\\n{3,}", "\n\n").trim();
    }

    @NonNull
    public static String cleanVersionString(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        Matcher m = VERSION_CORE_PATTERN.matcher(trimmed);
        if (m.find()) {
            return m.group(1);
        }
        if (trimmed.startsWith("v") || trimmed.startsWith("V")) {
            trimmed = trimmed.substring(1).trim();
        }
        int dash = trimmed.indexOf('-');
        if (dash > 0) {
            trimmed = trimmed.substring(0, dash);
        }
        return trimmed;
    }

    public static int extractVersionCode(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0;
        }
        Matcher m = VERSION_CODE_PATTERN.matcher(raw);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignore) {
                return 0;
            }
        }
        return 0;
    }

    public static boolean isVersionNewer(
            @Nullable String latestVersion,
            int latestCode,
            @Nullable String currentVersion,
            int currentCode
    ) {
        String cleanLatest = cleanVersionString(latestVersion);
        String cleanCurrent = cleanVersionString(currentVersion);
        if (cleanLatest.isEmpty() || cleanCurrent.isEmpty()) {
            return false;
        }
        String[] lParts = cleanLatest.split("\\.");
        String[] cParts = cleanCurrent.split("\\.");
        int maxLen = Math.max(lParts.length, cParts.length);
        for (int i = 0; i < maxLen; i++) {
            int l = i < lParts.length ? parseIntSafe(lParts[i]) : 0;
            int c = i < cParts.length ? parseIntSafe(cParts[i]) : 0;
            if (l > c) {
                return true;
            }
            if (l < c) {
                return false;
            }
        }
        if (latestCode > 0 && currentCode > 0) {
            return normalizeBuildCode(latestCode) > normalizeBuildCode(currentCode);
        }
        return false;
    }

    /**
     * Release APK variants encode ABI in the trailing digit (e.g. 73715 for arm64-v8a,
     * 73719 for universal), so 5-digit build codes normalize back to their shared base code.
     */
    public static int normalizeBuildCode(int code) {
        return code >= 10000 ? (code / 10) : code;
    }

    private static int parseIntSafe(@NonNull String part) {
        try {
            return Integer.parseInt(part.trim());
        } catch (NumberFormatException ignore) {
            return 0;
        }
    }
}
