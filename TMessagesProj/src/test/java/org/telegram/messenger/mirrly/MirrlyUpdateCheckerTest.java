package org.telegram.messenger.mirrly;

import org.junit.Test;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateChecker;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateManager;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ApkArch;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseAsset;
import org.telegram.messenger.mirrly.updater.MirrlyUpdateModels.ReleaseInfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MirrlyUpdateCheckerTest {

    private static final String SAMPLE_ARM64_SHA =
            "0A28E37D0E4CD3F9D82F81CF666CF2A3B0780B7FC163E2A60D6093F5963C1079";
    private static final String SAMPLE_UNIVERSAL_SHA =
            "A77B9368053E43491F1142F4716051FD919A2BFBDD5B9DFF84828338E7520867";
    private static final String SAMPLE_ARMV7_SHA =
            "B152FEFC886545F98CE4D04E88F1495F547710C44F2D5FFDDCA7DA89DA555B8F";

    @Test
    public void versionComparisonHandlesSemverAndBuildCode() {
        assertTrue(MirrlyUpdateChecker.isVersionNewer("13.4.1", 0, "13.4.0", 73719));
        assertTrue(MirrlyUpdateChecker.isVersionNewer("v14.0.0", 0, "13.4.0", 73719));
        assertFalse(MirrlyUpdateChecker.isVersionNewer("v13.4.0", 0, "13.4.0", 73719));
        assertFalse(MirrlyUpdateChecker.isVersionNewer("13.3.9", 0, "13.4.0", 73719));

        // Normalized build code comparison: 7372 > (73719 / 10 == 7371)
        assertTrue(MirrlyUpdateChecker.isVersionNewer("v13.4.0+7372", 7372, "13.4.0", 73719));
        assertFalse(MirrlyUpdateChecker.isVersionNewer("v13.4.0+7371", 7371, "13.4.0", 73719));
        // Symmetric 5-digit ABI-suffixed parity: universal (9) vs arm64-v8a (5) of same release
        assertFalse(MirrlyUpdateChecker.isVersionNewer("v13.4.0+73719", 73719, "13.4.0", 73715));
        assertTrue(MirrlyUpdateChecker.isVersionNewer("v13.4.0+73725", 73725, "13.4.0", 73719));
    }

    @Test
    public void autoCheckCooldownAndNotModifiedFallbackBehaveSafely() {
        long sixHours = MirrlyUpdateManager.AUTO_CHECK_COOLDOWN_MS;
        assertFalse(MirrlyUpdateManager.shouldPerformAutoCheck(false, 0L, 100_000L, sixHours));
        assertTrue(MirrlyUpdateManager.shouldPerformAutoCheck(true, 0L, 100_000L, sixHours));
        assertFalse(MirrlyUpdateManager.shouldPerformAutoCheck(true, 100_000L, 100_000L + 60_000L, sixHours));
        assertTrue(MirrlyUpdateManager.shouldPerformAutoCheck(true, 100_000L, 100_000L + sixHours, sixHours));
        // Clock rollback protection
        assertTrue(MirrlyUpdateManager.shouldPerformAutoCheck(true, 500_000L, 100_000L, sixHours));

        // 304 fallback: missing snapshot or empty cached assets force a clean re-fetch
        assertTrue(MirrlyUpdateManager.shouldRetryWithoutEtagOnNotModified(true, false, false, true, "\"etag1\""));
        assertTrue(MirrlyUpdateManager.shouldRetryWithoutEtagOnNotModified(true, false, true, true, "\"etag1\""));
        assertFalse(MirrlyUpdateManager.shouldRetryWithoutEtagOnNotModified(true, false, true, false, "\"etag1\""));
        assertFalse(MirrlyUpdateManager.shouldRetryWithoutEtagOnNotModified(true, true, true, false, "\"etag1\""));
        assertFalse(MirrlyUpdateManager.shouldRetryWithoutEtagOnNotModified(true, false, false, true, null));
    }

    @Test
    public void shaExtractionIgnoresReleaseSigningCertAndFindsAssetHashes() {
        String body = ""
                + "Обновление клиента MirrlyGram.\n\n"
                + "---\n"
                + "## 1. Контрольные отпечатки SHA-256 и VirusTotal\n"
                + "* **MirrlyGram-13.4.1-universal-release.apk** (125.3 MB)\n"
                + "  * **SHA-256**: `" + SAMPLE_UNIVERSAL_SHA + "`\n"
                + "  * **VirusTotal**: https://www.virustotal.com/gui/file/" + SAMPLE_UNIVERSAL_SHA.toLowerCase() + " (0/66)\n"
                + "* **MirrlyGram-13.4.1-arm64-v8a-release.apk** (86.1 MB)\n"
                + "  * **SHA-256**: `" + SAMPLE_ARM64_SHA + "`\n"
                + "  * **VirusTotal**: https://www.virustotal.com/gui/file/" + SAMPLE_ARM64_SHA.toLowerCase() + " (1/66)\n"
                + "* **SHA-256 подписи (Release)**: `" + MirrlyUpdateModels.OFFICIAL_RELEASE_CERT_COLON + "`\n"
                + "\n---\n"
                + "## 3. Ключевые изменения\n"
                + "* Добавлен автоапдейтер\n";

        assertEquals(
                SAMPLE_UNIVERSAL_SHA,
                MirrlyUpdateChecker.extractSha256ForAsset(body, "MirrlyGram-13.4.1-universal-release.apk", ApkArch.UNIVERSAL)
        );
        assertEquals(
                SAMPLE_ARM64_SHA,
                MirrlyUpdateChecker.extractSha256ForAsset(body, "MirrlyGram-13.4.1-arm64-v8a-release.apk", ApkArch.ARM64)
        );
        assertNull(
                MirrlyUpdateChecker.extractSha256ForAsset(body, "MirrlyGram-13.4.1-x86_64-release.apk", ApkArch.X86_64)
        );

        MirrlyUpdateChecker.VirusTotalMatch vtArm64 = MirrlyUpdateChecker.extractVirusTotalForAsset(
                body,
                "MirrlyGram-13.4.1-arm64-v8a-release.apk",
                ApkArch.ARM64,
                SAMPLE_ARM64_SHA
        );
        assertNotNull(vtArm64);
        assertEquals("1/66", vtArm64.stats);
        assertTrue(vtArm64.url.contains(SAMPLE_ARM64_SHA.toLowerCase()));

        String clean = MirrlyUpdateChecker.buildCleanChangelog(body);
        assertTrue(clean.contains("Обновление клиента MirrlyGram."));
        assertTrue(clean.contains("Добавлен автоапдейтер"));
        assertFalse(clean.contains(SAMPLE_ARM64_SHA));
        assertFalse(clean.contains("00:32:69"));
    }

    @Test
    public void parseReleaseJsonSelectsCompatibleArchAndExcludesDebug() throws Exception {
        String json = "{"
                + "\"tag_name\":\"v13.4.1\","
                + "\"html_url\":\"https://github.com/joycecurcirt539-dot/MirrlyGram/releases/tag/v13.4.1\","
                + "\"body\":\"Краткое описание релиза.\\n\\n---\\n## 1. Контрольные отпечатки SHA-256 и VirusTotal\\n* **MirrlyGram-13.4.1-arm64-v8a-release.apk**\\n  * **SHA-256**: `" + SAMPLE_ARM64_SHA + "`\\n  * **VirusTotal**: https://www.virustotal.com/gui/file/" + SAMPLE_ARM64_SHA.toLowerCase() + " (0/65)\\n* **SHA-256 подписи (Release)**: `" + MirrlyUpdateModels.OFFICIAL_RELEASE_CERT_COLON + "`\\n\\n---\\n## 3. Ключевые изменения\\n* Улучшена стабильность\","
                + "\"assets\":["
                + "  {\"name\":\"MirrlyGram-13.4.1-arm64-v8a-debug.apk\",\"browser_download_url\":\"https://example.com/debug.apk\",\"size\":100},"
                + "  {\"name\":\"MirrlyGram-13.4.1-armeabi-v7a-release.apk\",\"browser_download_url\":\"https://example.com/v7.apk\",\"size\":84000000,\"digest\":\"sha256:" + SAMPLE_ARMV7_SHA.toLowerCase() + "\"},"
                + "  {\"name\":\"MirrlyGram-13.4.1-universal-release.apk\",\"browser_download_url\":\"https://example.com/uni.apk\",\"size\":131000000,\"digest\":\"sha256:" + SAMPLE_UNIVERSAL_SHA.toLowerCase() + "\"},"
                + "  {\"name\":\"MirrlyGram-13.4.1-arm64-v8a-release.apk\",\"browser_download_url\":\"https://example.com/arm64.apk\",\"size\":90000000}"
                + "]}";

        ReleaseInfo arm64Info = MirrlyUpdateChecker.parseReleaseJson(
                json, "13.4.0", 73719, new String[]{"arm64-v8a", "armeabi-v7a"}, "com.mirrly.gram", "\"etag1\""
        );
        assertTrue(arm64Info.isUpdateAvailable);
        assertEquals(3, arm64Info.assets.size());
        assertNotNull(arm64Info.recommendedAsset);
        assertEquals("MirrlyGram-13.4.1-arm64-v8a-release.apk", arm64Info.recommendedAsset.name);
        assertEquals(SAMPLE_ARM64_SHA, arm64Info.recommendedAsset.expectedSha256);
        assertEquals("0/65", arm64Info.recommendedAsset.virusTotalStats);
        assertEquals(
                "https://www.virustotal.com/gui/file/" + SAMPLE_ARM64_SHA.toLowerCase(),
                arm64Info.recommendedAsset.resolveVirusTotalUrl(null)
        );

        ReleaseInfo arm32Info = MirrlyUpdateChecker.parseReleaseJson(
                json, "13.4.0", 73719, new String[]{"armeabi-v7a"}, "com.mirrly.gram", null
        );
        assertNotNull(arm32Info.recommendedAsset);
        assertEquals("MirrlyGram-13.4.1-armeabi-v7a-release.apk", arm32Info.recommendedAsset.name);
        assertEquals(SAMPLE_ARMV7_SHA, arm32Info.recommendedAsset.expectedSha256);
        assertEquals(
                "https://www.virustotal.com/gui/file/" + SAMPLE_ARMV7_SHA.toLowerCase(),
                arm32Info.recommendedAsset.resolveVirusTotalUrl(null)
        );

        ReleaseAsset uniAsset = arm32Info.assets.get(1);
        assertEquals(ApkArch.UNIVERSAL, uniAsset.arch);
    }

    @Test
    public void rejectsInsecureHttpUrlsAndParsesMarkdownVtLinks() throws Exception {
        String mdBody = ""
                + "Исправления стабильности.\n\n"
                + "* **MirrlyGram-13.4.0-universal-release.apk**\n"
                + "  * [VirusTotal](https://www.virustotal.com/gui/file/" + SAMPLE_UNIVERSAL_SHA.toLowerCase() + "/detection) (0/66)\n";

        MirrlyUpdateChecker.VirusTotalMatch mdVt = MirrlyUpdateChecker.extractVirusTotalForAsset(
                mdBody,
                "MirrlyGram-13.4.0-universal-release.apk",
                ApkArch.UNIVERSAL,
                SAMPLE_UNIVERSAL_SHA
        );
        assertNotNull(mdVt);
        assertEquals("0/66", mdVt.stats);
        assertEquals(
                "https://www.virustotal.com/gui/file/" + SAMPLE_UNIVERSAL_SHA.toLowerCase() + "/detection",
                mdVt.url
        );

        String json = "{"
                + "\"tag_name\":\"v13.4.0\","
                + "\"html_url\":\"http://insecure.example.com/release\","
                + "\"body\":\"Тестовый релиз.\","
                + "\"assets\":["
                + "  {\"name\":\"MirrlyGram-13.4.0-arm64-v8a-release.apk\",\"browser_download_url\":\"http://insecure.example.com/a.apk\",\"size\":1000},"
                + "  {\"name\":\"MirrlyGram-13.4.0-universal-release.apk\",\"browser_download_url\":\"https://github.com/joycecurcirt539-dot/MirrlyGram/releases/download/v13.4.0/u.apk\",\"size\":2000}"
                + "]}";

        ReleaseInfo upToDate = MirrlyUpdateChecker.parseReleaseJson(
                json, "13.4.0", 73719, new String[]{"arm64-v8a"}, "com.mirrly.gram", null
        );
        assertFalse(upToDate.isUpdateAvailable);
        assertEquals(MirrlyUpdateModels.GITHUB_RELEASES_HTML_URL, upToDate.htmlUrl);
        assertEquals(1, upToDate.assets.size());
        assertEquals("MirrlyGram-13.4.0-universal-release.apk", upToDate.assets.get(0).name);
    }
}
