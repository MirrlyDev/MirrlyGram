package org.telegram.messenger.mirrly;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;
import org.telegram.messenger.mirrly.crash.MirrlyCrashBreadcrumbs;
import org.telegram.messenger.mirrly.crash.MirrlyCrashReport;
import org.telegram.messenger.mirrly.crash.MirrlyCrashReportManager;
import org.telegram.messenger.mirrly.crash.MirrlyCrashSanitizer;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class MirrlyCrashReportTest {

    @After
    public void tearDown() {
        MirrlyCrashBreadcrumbs.clear();
    }

    @Test
    public void sanitizerRedactsSecretsAndPiiWhilePreservingLoopback() {
        String raw = "bot=123456789:ABCdefGHIjklMNOpqrsTUVwxyz0123 "
                + "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig "
                + "url=https://my-proxy.example.workers.dev/ws?token=s3cr3tVal&access_hash=99887766 "
                + "mtproto=ee0123456789abcdef0123456789abcdef "
                + "email=user@example.com phone=+7 999 123-45-67 "
                + "public=185.76.151.10 local=127.0.0.1 bind=0.0.0.0 "
                + "path=/storage/emulated/0/Download/a.log data=/data/user/0/com.mirrly.gram/files";

        String clean = MirrlyCrashSanitizer.sanitizeLine(raw, 2000);

        assertFalse(clean.contains("123456789:ABCdefGHIjklMNOpqrsTUVwxyz0123"));
        assertTrue(clean.contains("[REDACTED_BOT_TOKEN]"));
        assertFalse(clean.contains("eyJhbGciOiJIUzI1NiJ9"));
        assertFalse(clean.contains("my-proxy.example.workers.dev"));
        assertTrue(clean.contains("[REDACTED].workers.dev"));
        assertFalse(clean.contains("s3cr3tVal"));
        assertFalse(clean.contains("99887766"));
        assertFalse(clean.contains("ee0123456789abcdef0123456789abcdef"));
        assertTrue(clean.contains("[REDACTED_HEX]"));
        assertFalse(clean.contains("user@example.com"));
        assertTrue(clean.contains("[REDACTED_EMAIL]"));
        assertFalse(clean.contains("+7 999 123-45-67"));
        assertTrue(clean.contains("[REDACTED_PHONE]"));
        assertFalse(clean.contains("185.76.151.10"));
        assertTrue(clean.contains("[REDACTED_IP]"));
        assertTrue(clean.contains("127.0.0.1"));
        assertTrue(clean.contains("0.0.0.0"));
        assertFalse(clean.contains("/storage/emulated/0/"));
        assertTrue(clean.contains("/storage/emulated/[USER]/"));
        assertFalse(clean.contains("/data/user/0/"));
        assertTrue(clean.contains("/data/user/[USER]/"));
    }

    @Test
    public void breadcrumbsKeepBoundedChronologicalRingAndSanitize() {
        MirrlyCrashBreadcrumbs.clear();
        for (int i = 0; i < MirrlyCrashBreadcrumbs.MAX_ENTRIES + 10; i++) {
            MirrlyCrashBreadcrumbs.record("E", "event-" + i + " token=secret" + i);
        }
        List<String> snap = MirrlyCrashBreadcrumbs.snapshot();
        assertEquals(MirrlyCrashBreadcrumbs.MAX_ENTRIES, snap.size());
        assertTrue(snap.get(0).contains("event-10"));
        assertTrue(snap.get(snap.size() - 1).contains("event-49"));
        assertFalse(snap.get(0).contains("secret10"));
        assertTrue(snap.get(0).contains("token=[REDACTED]"));
    }

    @Test
    public void reportJsonRoundTripAndLegacyDefaultsWork() {
        MirrlyCrashReport original = new MirrlyCrashReport(
                "crash-1",
                MirrlyCrashReport.KIND_NATIVE,
                1700000000000L,
                "2026-12-20T15:00:00Z",
                "com.mirrly.gram",
                4242L,
                "Native Crash (signal 11)",
                "SIGSEGV at 185.76.151.10",
                null,
                "sample_plugin",
                "frame #00 libtg.so\nframe #01 libmirrly.so",
                "13.4.0 (7371)",
                "release",
                "Pixel 8",
                "15",
                35,
                "arm64-v8a",
                "ru",
                "SOCKS5",
                "Full Auto",
                "Ready (http3)",
                true,
                Arrays.asList("15:00:00.001 [E] test error"),
                "/cache/mirrlygram_crash.log"
        );

        String json = original.toJson();
        assertFalse(json.contains("185.76.151.10"));

        MirrlyCrashReport restored = MirrlyCrashReport.fromJson(json);
        assertNotNull(restored);
        assertEquals("crash-1", restored.id);
        assertTrue(restored.isNativeCrash());
        assertEquals("sample_plugin", restored.suspectedPluginId);
        assertEquals(2, restored.getStackTraceLineCount());
        assertEquals(1, restored.recentBreadcrumbs.size());
        assertEquals(true, restored.batteryUnrestricted);

        // Minimal legacy JSON with missing optional fields should deserialize safely.
        MirrlyCrashReport legacy = MirrlyCrashReport.fromJson("{\"id\":\"legacy-id\"}");
        assertNotNull(legacy);
        assertEquals("legacy-id", legacy.id);
        assertFalse(legacy.isNativeCrash());
        assertEquals("Exception", legacy.exceptionClass);
        assertNull(legacy.suspectedPluginId);
    }

    @Test
    public void githubIssueUrlFormatsLabelsAndCapsOversizedPayloads() {
        StringBuilder bigStack = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            bigStack.append("at org.telegram.ui.LaunchActivity.step").append(i)
                    .append("(LaunchActivity.java:").append(i + 10).append(")\n");
        }
        MirrlyCrashReport report = new MirrlyCrashReport(
                "crash-big",
                MirrlyCrashReport.KIND_JAVA,
                1700000000000L,
                "2026-12-20T15:00:00Z",
                "main",
                1L,
                "java.lang.IllegalStateException",
                "Failed with token=abc12345",
                "java.io.IOException: reset",
                null,
                bigStack.toString(),
                "13.4.0 (7371)",
                "release",
                "Xiaomi 2107113SG",
                "14",
                34,
                "arm64-v8a",
                "ru",
                "MTProto",
                "Manual / Off",
                "Standby",
                false,
                Collections.singletonList("14:59:59.000 [E] network drop"),
                null
        );

        String md = report.toMarkdown("Opened chat and scrolled fast");
        assertTrue(md.contains("## User Notes"));
        assertTrue(md.contains("Opened chat and scrolled fast"));
        assertFalse(md.contains("abc12345"));

        MirrlyFeedbackHelper.IssueLinkResult issue = report.buildGitHubIssue("Opened chat");
        assertTrue(issue.bodyTruncatedForUrl);
        assertTrue(issue.url.startsWith(MirrlyFeedbackHelper.URL_ISSUES_NEW + "?labels=bug%2Ccrash"));
        assertTrue(issue.url.contains("title=%5BCrash%5D%20IllegalStateException"));
        assertFalse(issue.url.contains("+"));
        assertTrue(issue.url.length() <= MirrlyCrashReport.MAX_ISSUE_URL_CHARS);
        assertTrue(issue.fullMarkdownBody.contains("step199"));
        assertTrue(issue.url.contains("Full%20sanitized%20report%20copied%20to%20clipboard"));

        MirrlyCrashReport smallReport = new MirrlyCrashReport(
                "crash-small",
                MirrlyCrashReport.KIND_JAVA,
                1700000000000L,
                "2026-12-20T15:00:00Z",
                "main",
                1L,
                "java.lang.NullPointerException",
                "view is null",
                null,
                null,
                "at org.telegram.ui.LaunchActivity.onResume(LaunchActivity.java:100)",
                "13.4.0 (7371)",
                "debug",
                "Pixel 8",
                "15",
                35,
                "arm64-v8a",
                "en",
                "SOCKS5",
                "Full Auto",
                "Ready (http3)",
                true,
                Collections.singletonList("15:00:00.000 [E] minor warning"),
                null
        );
        MirrlyFeedbackHelper.IssueLinkResult smallIssue = smallReport.buildGitHubIssue(null);
        assertFalse(smallIssue.bodyTruncatedForUrl);
        assertTrue(smallIssue.url.length() <= MirrlyCrashReport.MAX_ISSUE_URL_CHARS);
    }

    @Test
    public void shouldAcceptNativeExitHandlesDedupAndTimestamps() {
        long base = 1_700_000_000_000L;
        assertTrue(MirrlyCrashReportManager.shouldAcceptNativeExit(base + 50_000L, base, 0L));
        assertFalse(MirrlyCrashReportManager.shouldAcceptNativeExit(base, base, 0L));
        assertFalse(MirrlyCrashReportManager.shouldAcceptNativeExit(base - 1000L, base, 0L));
        assertFalse(MirrlyCrashReportManager.shouldAcceptNativeExit(0L, 0L, 0L));
        // Deduplicate against pending Java crash within 15 seconds.
        assertFalse(MirrlyCrashReportManager.shouldAcceptNativeExit(base + 20_000L, base, base + 25_000L));
        assertTrue(MirrlyCrashReportManager.shouldAcceptNativeExit(base + 40_000L, base, base + 10_000L));
    }
}
