package org.telegram.messenger.mirrly.media;

import androidx.annotation.Nullable;

import java.util.Arrays;

public final class MirrlyMediaPlatformUtils {

    private MirrlyMediaPlatformUtils() {
    }

    @Nullable
    public static String getPhotoPlatform(@Nullable JpegFingerprint jpeg) {
        if (jpeg == null || jpeg.jfifUnits < 0) {
            return null;
        }

        boolean skia = jpeg.iccVersion == 0x0430 && jpeg.iccYear == 2016
                || jpeg.iccDescription != null && jpeg.iccDescription.startsWith("Google/Skia/");

        if (jpeg.jfifUnits == 0) {
            if (jpeg.jfifDensityX != 1) {
                return null;
            }
            if (skia) {
                return "Android";
            }
            if (jpeg.iccLength == 0) {
                if (jpeg.quality == 72) {
                    return "iOS";
                }
                if (jpeg.quality == 75) {
                    return "macOS";
                }
            }
            return null;
        }

        if (jpeg.jfifUnits == 1 && jpeg.jfifDensityX == 72) {
            if (skia) {
                return "Android";
            }
            if (jpeg.iccVersion == 0x0240) {
                return "macOS";
            }
            return jpeg.iccVersion == 0x0440 && jpeg.iccLength == 480 ? "Desktop" : null;
        }

        return jpeg.iccVersion == 0x0240 ? "macOS" : "Desktop";
    }

    @Nullable
    public static String getVoicePlatform(@Nullable OpusFingerprint opus) {
        if (opus == null) {
            return null;
        }
        if (opus.vendor == null) {
            return null;
        }
        switch (opus.vendor) {
            case "libopus unknown-fixed":
                return "Android";
            case "libopus 1.5.1":
                return "iOS";
            case "libopus 1.3.1-fixed":
                return "macOS";
            case "libopus unknown":
                return "Telegram X";
            case "tweb":
                return "Web K";
            case "telegram-web-a":
                return "Web A";
            default:
                return opus.vendor.matches("Lavf[0-9]+\\.[0-9]+\\.[0-9]+") ? "Desktop" : null;
        }
    }

    @Nullable
    public static String getRoundVideoPlatform(@Nullable Mp4Fingerprint mp4) {
        if (mp4 == null || mp4.fragmented) {
            return null;
        }
        if ("isom".equals(mp4.majorBrand) && mp4.minorVersion == 512
                && mp4.compatibleBrands.size() == 4
                && mp4.compatibleBrands.containsAll(Arrays.asList("isom", "iso2", "avc1", "mp41"))) {
            if (mp4.encoder == null
                    && "VideoHandle".equals(mp4.videoHandler) && "SoundHandle".equals(mp4.audioHandler)
                    && "eng".equals(mp4.videoLanguage) && "eng".equals(mp4.audioLanguage)) {
                return "Android";
            }
            if (mp4.encoder != null && mp4.encoder.matches("Lavf[0-9]+\\.[0-9]+\\.[0-9]+")
                    && "VideoHandler".equals(mp4.videoHandler) && "SoundHandler".equals(mp4.audioHandler)
                    && "und".equals(mp4.videoLanguage) && "und".equals(mp4.audioLanguage)) {
                return "Desktop";
            }
        }
        if (mp4.encoder == null && "mp42".equals(mp4.majorBrand) && mp4.minorVersion == 1
                && mp4.compatibleBrands.size() == 3
                && mp4.compatibleBrands.containsAll(Arrays.asList("isom", "mp41", "mp42"))
                && "Core Media Video".equals(mp4.videoHandler) && "Core Media Audio".equals(mp4.audioHandler)
                && "und".equals(mp4.videoLanguage) && "und".equals(mp4.audioLanguage)) {
            return "iOS";
        }
        return null;
    }
}
