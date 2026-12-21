package org.telegram.messenger.mirrly.updater;

import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class MirrlyUpdateModels {

    public static final String GITHUB_OWNER = "joycecurcirt539-dot";
    public static final String GITHUB_REPO = "MirrlyGram";
    public static final String GITHUB_API_LATEST_URL =
            "https://api.github.com/repos/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/latest";
    public static final String GITHUB_RELEASES_HTML_URL =
            "https://github.com/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases";

    public static final String OFFICIAL_RELEASE_CERT_SHA256 =
            "003269CB7012DF3761E7D392795CC355024339A4B21B3FB575A4C92BCCDD2516";
    public static final String OFFICIAL_RELEASE_CERT_COLON =
            "00:32:69:CB:70:12:DF:37:61:E7:D3:92:79:5C:C3:55:02:43:39:A4:B2:1B:3F:B5:75:A4:C9:2B:CC:DD:25:16";

    private MirrlyUpdateModels() {
    }

    public enum ApkArch {
        ARM64("arm64-v8a"),
        ARM_V7("armeabi-v7a"),
        X86_64("x86_64"),
        X86("x86"),
        UNIVERSAL("universal");

        public final String abiName;

        ApkArch(String abiName) {
            this.abiName = abiName;
        }

        @NonNull
        public static ApkArch fromAssetName(@Nullable String name) {
            if (name == null) {
                return UNIVERSAL;
            }
            String lower = name.toLowerCase(Locale.US);
            if (lower.contains("arm64-v8a") || lower.contains("arm64")) {
                return ARM64;
            }
            if (lower.contains("armeabi-v7a") || lower.contains("armv7")) {
                return ARM_V7;
            }
            if (lower.contains("x86_64") || lower.contains("x86-64") || lower.contains("amd64")) {
                return X86_64;
            }
            if (lower.contains("x86")) {
                return X86;
            }
            return UNIVERSAL;
        }

        public static boolean isCompatibleWithDevice(@NonNull ApkArch arch, @Nullable String[] supportedAbis) {
            if (arch == UNIVERSAL) {
                return true;
            }
            if (supportedAbis == null || supportedAbis.length == 0) {
                return arch == ARM64 || arch == ARM_V7;
            }
            for (String raw : supportedAbis) {
                if (raw == null) {
                    continue;
                }
                String lower = raw.trim().toLowerCase(Locale.US);
                if (arch == ARM64 && lower.contains("arm64")) {
                    return true;
                }
                if (arch == ARM_V7 && (lower.contains("armeabi-v7a") || lower.contains("armv7") || lower.contains("arm64"))) {
                    return true;
                }
                if (arch == X86_64 && (lower.contains("x86_64") || lower.contains("amd64"))) {
                    return true;
                }
                if (arch == X86 && (lower.equals("x86") || lower.contains("x86_64"))) {
                    return true;
                }
            }
            return false;
        }

        public static int rankForDevice(@NonNull ApkArch arch, @Nullable String[] supportedAbis) {
            if (!isCompatibleWithDevice(arch, supportedAbis)) {
                return 100;
            }
            String primary = (supportedAbis != null && supportedAbis.length > 0 && supportedAbis[0] != null)
                    ? supportedAbis[0].trim().toLowerCase(Locale.US)
                    : "";
            if (primary.contains("arm64")) {
                switch (arch) {
                    case ARM64:
                        return 0;
                    case UNIVERSAL:
                        return 1;
                    case ARM_V7:
                        return 2;
                    default:
                        return 50;
                }
            }
            if (primary.contains("armeabi") || primary.contains("armv7")) {
                switch (arch) {
                    case ARM_V7:
                        return 0;
                    case UNIVERSAL:
                        return 1;
                    default:
                        return 50;
                }
            }
            if (primary.contains("x86_64") || primary.contains("amd64")) {
                switch (arch) {
                    case X86_64:
                        return 0;
                    case UNIVERSAL:
                        return 1;
                    case X86:
                        return 2;
                    default:
                        return 50;
                }
            }
            if (primary.contains("x86")) {
                switch (arch) {
                    case X86:
                        return 0;
                    case UNIVERSAL:
                        return 1;
                    default:
                        return 50;
                }
            }
            return arch == UNIVERSAL ? 0 : 10;
        }
    }

    public static final class ReleaseAsset {
        @NonNull public final String name;
        @NonNull public final String downloadUrl;
        public final long sizeBytes;
        @NonNull public final ApkArch arch;
        @Nullable public final String expectedSha256;
        @Nullable public final String virusTotalUrl;
        @Nullable public final String virusTotalStats;

        public ReleaseAsset(
                @NonNull String name,
                @NonNull String downloadUrl,
                long sizeBytes,
                @NonNull ApkArch arch,
                @Nullable String expectedSha256,
                @Nullable String virusTotalUrl,
                @Nullable String virusTotalStats
        ) {
            this.name = name;
            this.downloadUrl = downloadUrl;
            this.sizeBytes = sizeBytes;
            this.arch = arch;
            this.expectedSha256 = expectedSha256;
            this.virusTotalUrl = virusTotalUrl;
            this.virusTotalStats = virusTotalStats;
        }

        @NonNull
        public String resolveVirusTotalUrl(@Nullable String fallbackVerifiedSha256) {
            if (virusTotalUrl != null && !virusTotalUrl.trim().isEmpty()) {
                return virusTotalUrl;
            }
            String sha = (fallbackVerifiedSha256 != null && !fallbackVerifiedSha256.trim().isEmpty())
                    ? fallbackVerifiedSha256
                    : expectedSha256;
            if (sha != null && sha.trim().length() == 64) {
                return "https://www.virustotal.com/gui/file/" + sha.trim().toLowerCase(Locale.US);
            }
            return "https://www.virustotal.com/gui/home/search";
        }
    }

    public static final class ReleaseInfo {
        @NonNull public final String tagName;
        @NonNull public final String versionName;
        public final int versionCode;
        @NonNull public final String htmlUrl;
        @NonNull public final String releaseNotes;
        @NonNull public final String cleanChangelog;
        public final boolean isUpdateAvailable;
        public final boolean isNotModified;
        @Nullable public final String etag;
        @NonNull public final List<ReleaseAsset> assets;
        @Nullable public final ReleaseAsset recommendedAsset;

        public ReleaseInfo(
                @NonNull String tagName,
                @NonNull String versionName,
                int versionCode,
                @NonNull String htmlUrl,
                @NonNull String releaseNotes,
                @NonNull String cleanChangelog,
                boolean isUpdateAvailable,
                boolean isNotModified,
                @Nullable String etag,
                @NonNull List<ReleaseAsset> assets,
                @Nullable ReleaseAsset recommendedAsset
        ) {
            this.tagName = tagName;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.htmlUrl = htmlUrl;
            this.releaseNotes = releaseNotes;
            this.cleanChangelog = cleanChangelog;
            this.isUpdateAvailable = isUpdateAvailable;
            this.isNotModified = isNotModified;
            this.etag = etag;
            this.assets = Collections.unmodifiableList(new ArrayList<>(assets));
            this.recommendedAsset = recommendedAsset;
        }
    }

    public enum DownloadPhase {
        IDLE,
        DOWNLOADING,
        VERIFYING,
        READY,
        ERROR
    }

    public static final class DownloadStatus {
        @NonNull public final DownloadPhase phase;
        @Nullable public final String assetName;
        public final float progress;
        public final long downloadedBytes;
        public final long totalBytes;
        public final long speedBytesPerSec;
        public final long etaSeconds;
        @Nullable public final String stagedFilePath;
        @Nullable public final Uri publicDownloadsUri;
        @Nullable public final String publicDisplayPath;
        @Nullable public final String verifiedSha256;
        @Nullable public final String errorMessage;

        private DownloadStatus(
                @NonNull DownloadPhase phase,
                @Nullable String assetName,
                float progress,
                long downloadedBytes,
                long totalBytes,
                long speedBytesPerSec,
                long etaSeconds,
                @Nullable String stagedFilePath,
                @Nullable Uri publicDownloadsUri,
                @Nullable String publicDisplayPath,
                @Nullable String verifiedSha256,
                @Nullable String errorMessage
        ) {
            this.phase = phase;
            this.assetName = assetName;
            this.progress = progress;
            this.downloadedBytes = downloadedBytes;
            this.totalBytes = totalBytes;
            this.speedBytesPerSec = speedBytesPerSec;
            this.etaSeconds = etaSeconds;
            this.stagedFilePath = stagedFilePath;
            this.publicDownloadsUri = publicDownloadsUri;
            this.publicDisplayPath = publicDisplayPath;
            this.verifiedSha256 = verifiedSha256;
            this.errorMessage = errorMessage;
        }

        public static DownloadStatus idle() {
            return new DownloadStatus(DownloadPhase.IDLE, null, 0f, 0L, 0L, 0L, -1L, null, null, null, null, null);
        }

        public static DownloadStatus downloading(
                @NonNull String assetName,
                float progress,
                long downloadedBytes,
                long totalBytes,
                long speedBytesPerSec,
                long etaSeconds
        ) {
            return new DownloadStatus(DownloadPhase.DOWNLOADING, assetName, progress, downloadedBytes, totalBytes, speedBytesPerSec, etaSeconds, null, null, null, null, null);
        }

        public static DownloadStatus verifying(@NonNull String assetName, long totalBytes) {
            return new DownloadStatus(DownloadPhase.VERIFYING, assetName, 1f, totalBytes, totalBytes, 0L, 0L, null, null, null, null, null);
        }

        public static DownloadStatus ready(
                @NonNull String assetName,
                long totalBytes,
                @NonNull String stagedFilePath,
                @Nullable Uri publicDownloadsUri,
                @Nullable String publicDisplayPath,
                @NonNull String verifiedSha256
        ) {
            return new DownloadStatus(DownloadPhase.READY, assetName, 1f, totalBytes, totalBytes, 0L, 0L, stagedFilePath, publicDownloadsUri, publicDisplayPath, verifiedSha256, null);
        }

        public static DownloadStatus error(@Nullable String assetName, @NonNull String message) {
            return new DownloadStatus(DownloadPhase.ERROR, assetName, 0f, 0L, 0L, 0L, -1L, null, null, null, null, message);
        }
    }
}
