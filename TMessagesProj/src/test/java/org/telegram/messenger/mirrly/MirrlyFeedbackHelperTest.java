package org.telegram.messenger.mirrly;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MirrlyFeedbackHelperTest {

    private static MirrlyFeedbackHelper.EnvironmentSnapshot sampleEnv() {
        return new MirrlyFeedbackHelper.EnvironmentSnapshot(
                "13.4.0 (7371)",
                "14",
                34,
                "Xiaomi 2107113SG",
                "arm64-v8a",
                "ru",
                "SOCKS5",
                "Full Auto",
                "Ready (http3)",
                true
        );
    }

    @Test
    public void bugIssueUrlContainsBugLabelTitleAndEnvironment() {
        MirrlyFeedbackHelper.IssueLinkResult res = MirrlyFeedbackHelper.buildGitHubIssue(
                MirrlyFeedbackHelper.TYPE_BUG,
                "Crash on proxy reconnect",
                "Steps & details #42",
                sampleEnv(),
                true
        );

        assertFalse(res.bodyTruncatedForUrl);
        assertTrue(res.url.startsWith(MirrlyFeedbackHelper.URL_ISSUES_NEW + "?labels=bug"));
        assertTrue(res.url.contains("title=%5BBug%5D%3A%20Crash%20on%20proxy%20reconnect"));
        assertFalse(res.url.contains("+"));
        assertTrue(res.fullMarkdownBody.contains("Xiaomi 2107113SG [arm64-v8a]"));
        assertTrue(res.fullMarkdownBody.contains("Battery unrestricted: Yes"));
    }

    @Test
    public void featureIssueWithoutEnvironmentOmitsDeviceSection() {
        MirrlyFeedbackHelper.IssueLinkResult res = MirrlyFeedbackHelper.buildGitHubIssue(
                MirrlyFeedbackHelper.TYPE_FEATURE,
                "[Feature]: Quick toggle in drawer",
                "Please add quick folder pinning.",
                sampleEnv(),
                false
        );

        assertFalse(res.bodyTruncatedForUrl);
        assertTrue(res.url.startsWith(MirrlyFeedbackHelper.URL_ISSUES_NEW + "?labels=enhancement"));
        assertTrue(res.url.contains("title=%5BFeature%5D%3A%20Quick%20toggle%20in%20drawer"));
        assertFalse(res.fullMarkdownBody.contains("Device & MirrlyGram Environment"));
        assertFalse(res.fullMarkdownBody.contains("Xiaomi"));
    }

    @Test
    public void oversizedDescriptionBoundsUrlLengthAndPreservesFullMarkdown() {
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 120; i++) {
            huge.append("Line ").append(i).append(": Нашли баг в подключении при смене сети.\n");
        }

        MirrlyFeedbackHelper.IssueLinkResult res = MirrlyFeedbackHelper.buildGitHubIssue(
                MirrlyFeedbackHelper.TYPE_BUG,
                "",
                huge.toString(),
                sampleEnv(),
                true
        );

        assertTrue(res.bodyTruncatedForUrl);
        assertTrue(res.url.length() <= MirrlyFeedbackHelper.MAX_ISSUE_URL_CHARS);
        assertTrue(res.fullMarkdownBody.contains("Line 119"));
    }

    @Test
    public void plainTextReportFormatsPrefixAndCompactPreview() {
        String preview = MirrlyFeedbackHelper.formatCompactPreview(sampleEnv());
        assertEquals("13.4.0 (7371) • Android 14 • Xiaomi 2107113SG • SOCKS5", preview);

        String plain = MirrlyFeedbackHelper.composePlainTextReport(
                MirrlyFeedbackHelper.TYPE_FEATURE,
                "Add gesture option",
                "Long press swipe back toggle",
                sampleEnv(),
                true
        );
        assertTrue(plain.startsWith("[Feature Request] Add gesture option"));
        assertTrue(plain.contains("Long press swipe back toggle"));
        assertTrue(plain.contains("- AutoPilot: Full Auto"));
    }
}
