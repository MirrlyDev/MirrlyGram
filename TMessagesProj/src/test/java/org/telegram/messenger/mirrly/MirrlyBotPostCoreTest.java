package org.telegram.messenger.mirrly;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_keyboard;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MirrlyBotPostCoreTest {

    @Test
    public void urlValidationAcceptsSafeUrlsAndRejectsDangerousSchemes() {
        assertEquals("https://t.me/mirrlygram", MirrlyBotPostModels.normalizeAndValidateUrl("t.me/mirrlygram"));
        assertEquals("https://example.com/path?a=1", MirrlyBotPostModels.normalizeAndValidateUrl("  HTTPS://example.com/path?a=1  "));
        assertEquals("http://example.org", MirrlyBotPostModels.normalizeAndValidateUrl("http://example.org"));
        assertEquals("tg://resolve?domain=mirrly", MirrlyBotPostModels.normalizeAndValidateUrl("tg://resolve?domain=mirrly"));
        assertEquals("https://mirrly.dev", MirrlyBotPostModels.normalizeAndValidateUrl("mirrly.dev"));

        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl(null));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("   "));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("javascript:alert(1)"));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("intent://scan/#Intent;end"));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("file:///etc/passwd"));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("content://media/external/1"));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("data:text/html,<b>hi</b>"));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("https://bad url.com"));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("https://example.com\nnewline"));
        assertNull(MirrlyBotPostModels.normalizeAndValidateUrl("not_a_domain"));
    }

    @Test
    public void draftLimitsEnforceCaption1024AndText4096AndButtonGridCaps() {
        MirrlyBotPostModels.BotChannelPostDraft draft = new MirrlyBotPostModels.BotChannelPostDraft();
        assertEquals(MirrlyBotPostModels.ValidationError.EMPTY_CONTENT, MirrlyBotPostModels.validateDraft(draft));

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 1025; i++) {
            sb.append('a');
        }
        draft.text = sb.toString();
        assertEquals(MirrlyBotPostModels.ValidationError.OK, MirrlyBotPostModels.validateDraft(draft));

        draft.mediaType = MirrlyBotPostModels.MEDIA_PHOTO;
        draft.mediaPath = "/tmp/fake.jpg";
        assertEquals(MirrlyBotPostModels.ValidationError.TEXT_TOO_LONG, MirrlyBotPostModels.validateDraft(draft));

        draft.text = sb.substring(0, 1024);
        assertEquals(MirrlyBotPostModels.ValidationError.OK, MirrlyBotPostModels.validateDraft(draft));

        draft.mediaType = MirrlyBotPostModels.MEDIA_NONE;
        draft.mediaPath = "";
        while (sb.length() < 4097) {
            sb.append('b');
        }
        draft.text = sb.toString();
        assertEquals(MirrlyBotPostModels.ValidationError.TEXT_TOO_LONG, MirrlyBotPostModels.validateDraft(draft));

        draft.text = "Hello channel";
        MirrlyBotPostModels.BotButtonRowSpec wideRow = new MirrlyBotPostModels.BotButtonRowSpec();
        for (int i = 0; i < 9; i++) {
            wideRow.buttons.add(new MirrlyBotPostModels.BotButtonSpec("Btn" + i, "https://example.com/" + i, MirrlyBotPostModels.STYLE_DEFAULT));
        }
        draft.rows.add(wideRow);
        assertEquals(MirrlyBotPostModels.ValidationError.ROW_TOO_WIDE, MirrlyBotPostModels.validateDraft(draft));
    }

    @Test
    public void replyMarkupRoundTripAndBotApiJsonPreserveButtonStyles() {
        ArrayList<MirrlyBotPostModels.BotButtonRowSpec> rows = new ArrayList<>();
        MirrlyBotPostModels.BotButtonRowSpec r1 = new MirrlyBotPostModels.BotButtonRowSpec();
        r1.buttons.add(new MirrlyBotPostModels.BotButtonSpec("Site", "https://mirrly.dev", MirrlyBotPostModels.STYLE_PRIMARY));
        r1.buttons.add(new MirrlyBotPostModels.BotButtonSpec("Join", "t.me/mirrlygram", MirrlyBotPostModels.STYLE_SUCCESS));
        MirrlyBotPostModels.BotButtonRowSpec r2 = new MirrlyBotPostModels.BotButtonRowSpec();
        r2.buttons.add(new MirrlyBotPostModels.BotButtonSpec("Alert", "https://example.org", MirrlyBotPostModels.STYLE_DANGER));
        rows.add(r1);
        rows.add(r2);

        TLRPC.TL_replyInlineMarkup tl = MirrlyBotPostModels.toReplyInlineMarkup(rows);
        assertNotNull(tl);
        assertEquals(2, tl.rows.size());
        TL_keyboard.KeyboardInlineButton b0 = tl.rows.get(0).buttons.get(0);
        assertEquals("Site", b0.text);
        assertTrue(b0.style.bg_primary);
        assertEquals("https://mirrly.dev", ((TL_keyboard.TL_inlineButtonTypeUrl) b0.type).url);

        ArrayList<MirrlyBotPostModels.BotButtonRowSpec> parsed = MirrlyBotPostModels.fromReplyMarkup(tl);
        assertEquals(2, parsed.size());
        assertEquals(MirrlyBotPostModels.STYLE_PRIMARY, parsed.get(0).buttons.get(0).style);
        assertEquals(MirrlyBotPostModels.STYLE_SUCCESS, parsed.get(0).buttons.get(1).style);
        assertEquals("https://t.me/mirrlygram", parsed.get(0).buttons.get(1).url);
        assertEquals(MirrlyBotPostModels.STYLE_DANGER, parsed.get(1).buttons.get(0).style);

        String botApiJson = MirrlyBotPostModels.toBotApiReplyMarkupJson(rows);
        assertNotNull(botApiJson);
        assertTrue(botApiJson.contains("\"style\":\"primary\""));
        assertTrue(botApiJson.contains("\"style\":\"success\""));
        assertTrue(botApiJson.contains("\"style\":\"danger\""));
    }

    @Test
    public void jsonDraftAndScheduleSerializationRoundTripsCleanly() {
        MirrlyBotPostModels.ScheduledBotPost post = new MirrlyBotPostModels.ScheduledBotPost();
        post.id = "job-1";
        post.scheduledAtMillis = 1_700_000_000_000L;
        post.originalTargetMillis = 1_700_000_000_000L;
        post.prettySlot = true;
        post.state = MirrlyBotPostModels.STATE_PENDING;
        post.draft.botAccountId = 1;
        post.draft.channelId = 1234567890L;
        post.draft.channelTitle = "Mirrly News";
        post.draft.channelUsername = "mirrlynews";
        post.draft.text = "Post body";
        post.draft.silent = true;
        post.draft.noForwards = true;
        MirrlyBotPostModels.BotButtonRowSpec row = new MirrlyBotPostModels.BotButtonRowSpec();
        row.buttons.add(new MirrlyBotPostModels.BotButtonSpec("Open", "https://t.me/mirrly", MirrlyBotPostModels.STYLE_PRIMARY));
        post.draft.rows.add(row);

        String raw = MirrlyBotPostModels.toJsonString(MirrlyBotPostModels.scheduledPostToJson(post));
        MirrlyBotPostModels.ScheduledBotPost decoded = MirrlyBotPostModels.scheduledPostFromJson(MirrlyBotPostModels.parseJsonObject(raw));
        assertNotNull(decoded);
        assertEquals("job-1", decoded.id);
        assertTrue(decoded.prettySlot);
        assertEquals(1234567890L, decoded.draft.channelId);
        assertEquals("Post body", decoded.draft.text);
        assertTrue(decoded.draft.silent);
        assertTrue(decoded.draft.noForwards);
        assertEquals(1, decoded.draft.rows.size());
        assertEquals(MirrlyBotPostModels.STYLE_PRIMARY, decoded.draft.rows.get(0).buttons.get(0).style);
    }

    @Test
    public void scheduleMathHandlesPrettySlotsAndHalfHourTimezonesAndOverdueWindow() {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        TimeZone ist = TimeZone.getTimeZone("Asia/Kolkata"); // UTC+05:30

        long at1400Utc = time(utc, 2026, 5, 10, 14, 0, 0);
        long at1417Utc = time(utc, 2026, 5, 10, 14, 17, 0);
        assertTrue(MirrlyBotPostScheduleMath.isPrettyTimeSlot(at1400Utc, utc));
        assertFalse(MirrlyBotPostScheduleMath.isPrettyTimeSlot(at1417Utc, utc));

        // 14:00 UTC is 19:30 IST -> still a pretty :30 slot in IST!
        assertTrue(MirrlyBotPostScheduleMath.isPrettyTimeSlot(at1400Utc, ist));
        // 14:15 UTC is 19:45 IST -> not pretty in IST
        assertFalse(MirrlyBotPostScheduleMath.isPrettyTimeSlot(time(utc, 2026, 5, 10, 14, 15, 0), ist));

        // Scenario 1: Pretty slot 14:00, network lost until 14:12 -> reschedules to 14:30.
        MirrlyBotPostModels.ScheduledBotPost prettyPost = new MirrlyBotPostModels.ScheduledBotPost();
        prettyPost.scheduledAtMillis = at1400Utc;
        prettyPost.originalTargetMillis = at1400Utc;
        prettyPost.prettySlot = true;

        MirrlyBotPostScheduleMath.ScheduleEvaluation before = MirrlyBotPostScheduleMath.evaluate(
                prettyPost, at1400Utc - 10_000L, true, utc);
        assertEquals(MirrlyBotPostScheduleMath.Decision.WAIT_UNTIL, before.decision);

        MirrlyBotPostScheduleMath.ScheduleEvaluation offlineAt1400 = MirrlyBotPostScheduleMath.evaluate(
                prettyPost, at1400Utc + 15_000L, false, utc);
        assertEquals(MirrlyBotPostScheduleMath.Decision.WAIT_FOR_NETWORK, offlineAt1400.decision);

        long at1412Utc = time(utc, 2026, 5, 10, 14, 12, 0);
        MirrlyBotPostScheduleMath.ScheduleEvaluation recoveredAt1412 = MirrlyBotPostScheduleMath.evaluate(
                prettyPost, at1412Utc, true, utc);
        long at1430Utc = time(utc, 2026, 5, 10, 14, 30, 0);
        assertEquals(MirrlyBotPostScheduleMath.Decision.RESCHEDULE_PRETTY, recoveredAt1412.decision);
        assertEquals(at1430Utc, recoveredAt1412.targetMillis);

        // Once rescheduled to 14:30, small wakeup jitter (14:30:15) MUST still fire SEND_NOW!
        prettyPost.scheduledAtMillis = recoveredAt1412.targetMillis;
        MirrlyBotPostScheduleMath.ScheduleEvaluation fireAt1430 = MirrlyBotPostScheduleMath.evaluate(
                prettyPost, at1430Utc + 15_000L, true, utc);
        assertEquals(MirrlyBotPostScheduleMath.Decision.SEND_NOW, fireAt1430.decision);

        // If 14:30 slot was also missed until 14:35 (> 30m after original 14:00) -> MARK_MISSED_OVERDUE!
        long at1435Utc = time(utc, 2026, 5, 10, 14, 35, 0);
        MirrlyBotPostScheduleMath.ScheduleEvaluation overduePretty = MirrlyBotPostScheduleMath.evaluate(
                prettyPost, at1435Utc, true, utc);
        assertEquals(MirrlyBotPostScheduleMath.Decision.MARK_MISSED_OVERDUE, overduePretty.decision);

        // Scenario 2: Non-pretty slot 14:17, recovers at 14:38 (21m <= 30m) -> SEND_NOW!
        MirrlyBotPostModels.ScheduledBotPost regularPost = new MirrlyBotPostModels.ScheduledBotPost();
        regularPost.scheduledAtMillis = at1417Utc;
        regularPost.originalTargetMillis = at1417Utc;
        regularPost.prettySlot = false;

        long at1438Utc = time(utc, 2026, 5, 10, 14, 38, 0);
        assertEquals(MirrlyBotPostScheduleMath.Decision.SEND_NOW,
                MirrlyBotPostScheduleMath.evaluate(regularPost, at1438Utc, true, utc).decision);

        // Over 30m (14:48) -> MARK_MISSED_OVERDUE!
        long at1448Utc = time(utc, 2026, 5, 10, 14, 48, 0);
        assertEquals(MirrlyBotPostScheduleMath.Decision.MARK_MISSED_OVERDUE,
                MirrlyBotPostScheduleMath.evaluate(regularPost, at1448Utc, true, utc).decision);
    }

    @Test
    public void extractPublishingAdminUserIdReadsPeerAndLegacyFieldsAndChecksPostRights() {
        assertEquals(0L, MirrlyBotPostDispatcher.extractPublishingAdminUserId(null));
        assertEquals(0L, MirrlyBotPostDispatcher.extractPublishingAdminUserId(new TLRPC.TL_channelParticipant()));

        TLRPC.TL_channelParticipantAdmin peerOnlyAdmin = new TLRPC.TL_channelParticipantAdmin();
        peerOnlyAdmin.peer = new TLRPC.TL_peerUser();
        peerOnlyAdmin.peer.user_id = 777001L;
        peerOnlyAdmin.user_id = 0L;
        peerOnlyAdmin.admin_rights = new TLRPC.TL_chatAdminRights();
        peerOnlyAdmin.admin_rights.post_messages = true;
        assertEquals(777001L, MirrlyBotPostDispatcher.extractPublishingAdminUserId(peerOnlyAdmin));

        TLRPC.TL_channelParticipantAdmin legacyAdmin = new TLRPC.TL_channelParticipantAdmin();
        legacyAdmin.user_id = 777002L;
        legacyAdmin.admin_rights = new TLRPC.TL_chatAdminRights();
        legacyAdmin.admin_rights.post_messages = true;
        assertEquals(777002L, MirrlyBotPostDispatcher.extractPublishingAdminUserId(legacyAdmin));

        TLRPC.TL_channelParticipantAdmin withoutPostRight = new TLRPC.TL_channelParticipantAdmin();
        withoutPostRight.peer = new TLRPC.TL_peerUser();
        withoutPostRight.peer.user_id = 777003L;
        withoutPostRight.admin_rights = new TLRPC.TL_chatAdminRights();
        withoutPostRight.admin_rights.post_messages = false;
        assertEquals(0L, MirrlyBotPostDispatcher.extractPublishingAdminUserId(withoutPostRight));

        TLRPC.TL_channelParticipantAdmin nullRights = new TLRPC.TL_channelParticipantAdmin();
        nullRights.peer = new TLRPC.TL_peerUser();
        nullRights.peer.user_id = 777004L;
        assertEquals(0L, MirrlyBotPostDispatcher.extractPublishingAdminUserId(nullRights));
    }

    @Test
    public void builtinButtonPresetsGenerateValidRowsAndUrls() {
        java.util.List<MirrlyBotPostModels.BuiltinButtonPreset> withUsername =
                MirrlyBotPostModels.buildBuiltinButtonPresets("@mirrlynews", null);
        assertEquals(5, withUsername.size());
        for (int i = 0; i < withUsername.size(); i++) {
            MirrlyBotPostModels.BuiltinButtonPreset preset = withUsername.get(i);
            assertFalse(preset.id.isEmpty());
            assertFalse(preset.title.isEmpty());
            assertFalse(preset.rows.isEmpty());
            assertEquals(MirrlyBotPostModels.ValidationError.OK, MirrlyBotPostModels.validateRows(preset.rows));
            for (int r = 0; r < preset.rows.size(); r++) {
                for (int c = 0; c < preset.rows.get(r).buttons.size(); c++) {
                    String url = preset.rows.get(r).buttons.get(c).url;
                    assertTrue(url.startsWith("https://t.me/"));
                    assertTrue(url.contains("mirrlynews"));
                }
            }
        }

        java.util.List<MirrlyBotPostModels.BuiltinButtonPreset> fallbackPresets =
                MirrlyBotPostModels.buildBuiltinButtonPresets(null, null);
        assertEquals(5, fallbackPresets.size());
        for (int i = 0; i < fallbackPresets.size(); i++) {
            assertEquals(MirrlyBotPostModels.ValidationError.OK, MirrlyBotPostModels.validateRows(fallbackPresets.get(i).rows));
            assertEquals("https://t.me/telegram", fallbackPresets.get(i).rows.get(0).buttons.get(0).url);
        }
    }

    @Test
    public void presetPlaceholderValidationAndResolutionWorkCleanly() {
        assertEquals("https://t.me/{channel}",
                MirrlyBotPostModels.normalizeAndValidatePresetUrl("t.me/{channel}"));
        assertEquals("https://shop.example.org/promo",
                MirrlyBotPostModels.normalizeAndValidatePresetUrl("shop.example.org/promo"));
        assertNull(MirrlyBotPostModels.normalizeAndValidatePresetUrl("javascript:alert(1)"));
        assertNull(MirrlyBotPostModels.normalizeAndValidatePresetUrl("{channel}"));

        MirrlyBotPostModels.BotButtonRowSpec row = new MirrlyBotPostModels.BotButtonRowSpec();
        row.buttons.add(new MirrlyBotPostModels.BotButtonSpec("Join", "https://t.me/{channel}", MirrlyBotPostModels.STYLE_SUCCESS));
        row.buttons.add(new MirrlyBotPostModels.BotButtonSpec("Site", "https://custom.site/go", MirrlyBotPostModels.STYLE_PRIMARY));

        java.util.ArrayList<MirrlyBotPostModels.BotButtonRowSpec> rawRows = new java.util.ArrayList<>();
        rawRows.add(row);
        assertEquals(MirrlyBotPostModels.ValidationError.OK, MirrlyBotPostModels.validatePresetRows(rawRows));

        java.util.ArrayList<MirrlyBotPostModels.BotButtonRowSpec> resolved =
                MirrlyBotPostModels.resolvePresetRows(rawRows, "@my_channel");
        assertEquals(MirrlyBotPostModels.ValidationError.OK, MirrlyBotPostModels.validateRows(resolved));
        assertEquals("https://t.me/my_channel", resolved.get(0).buttons.get(0).url);
        assertEquals("https://custom.site/go", resolved.get(0).buttons.get(1).url);

        MirrlyBotPostModels.ButtonTemplate tpl = new MirrlyBotPostModels.ButtonTemplate("id1", "Custom", rawRows, 12345L);
        MirrlyBotPostModels.ButtonTemplate decoded =
                MirrlyBotPostModels.templateFromJson(MirrlyBotPostModels.templateToJson(tpl));
        assertNotNull(decoded);
        assertEquals("id1", decoded.id);
        assertEquals("Custom", decoded.name);
        assertEquals("https://t.me/{channel}", decoded.rows.get(0).buttons.get(0).url);
    }

    @Test
    public void standaloneBotDraftSerializationAndBotApiParsersAndRedactionWork() {
        MirrlyBotPostModels.BotChannelPostDraft draft = new MirrlyBotPostModels.BotChannelPostDraft();
        draft.botAccountId = MirrlyBotPostModels.BOT_ACCOUNT_STANDALONE;
        draft.standaloneBotId = 987654321L;
        draft.channelId = 100123456L;
        draft.text = "Hello";
        assertTrue(draft.isStandaloneBot());

        String serialized = MirrlyBotPostModels.toJsonString(MirrlyBotPostModels.draftToJson(draft));
        assertFalse(serialized.contains(":AA"));
        MirrlyBotPostModels.BotChannelPostDraft parsedDraft = MirrlyBotPostModels.draftFromJson(
                MirrlyBotPostModels.parseJsonObject(serialized));
        assertNotNull(parsedDraft);
        assertTrue(parsedDraft.isStandaloneBot());
        assertEquals(MirrlyBotPostModels.BOT_ACCOUNT_STANDALONE, parsedDraft.botAccountId);
        assertEquals(987654321L, parsedDraft.standaloneBotId);

        MirrlyBotPostModels.BotApiUserInfo validBot = MirrlyBotPostModels.parseBotApiGetMeResponse(
                "{\"ok\":true,\"result\":{\"id\":987654321,\"is_bot\":true,\"first_name\":\"PostHelper\",\"username\":\"post_helper_bot\"}}");
        assertNotNull(validBot);
        assertEquals(987654321L, validBot.id);
        assertEquals("post_helper_bot", validBot.username);
        assertEquals("PostHelper", validBot.firstName);
        assertTrue(validBot.isBot);

        assertNull(MirrlyBotPostModels.parseBotApiGetMeResponse(
                "{\"ok\":true,\"result\":{\"id\":111,\"is_bot\":false,\"first_name\":\"Human\"}}"));
        assertNull(MirrlyBotPostModels.parseBotApiGetMeResponse(
                "{\"ok\":false,\"error_code\":401,\"description\":\"Unauthorized\"}"));

        MirrlyBotPostModels.BotApiMemberInfo creator = MirrlyBotPostModels.parseBotApiGetChatMemberResponse(
                "{\"ok\":true,\"result\":{\"status\":\"creator\"}}");
        assertNotNull(creator);
        assertTrue(creator.isAdmin);
        assertTrue(creator.canPostMessages);

        MirrlyBotPostModels.BotApiMemberInfo adminCanPost = MirrlyBotPostModels.parseBotApiGetChatMemberResponse(
                "{\"ok\":true,\"result\":{\"status\":\"administrator\",\"can_post_messages\":true,\"can_edit_messages\":false}}");
        assertNotNull(adminCanPost);
        assertTrue(adminCanPost.isAdmin);
        assertTrue(adminCanPost.canPostMessages);
        assertFalse(adminCanPost.canEditMessages);

        MirrlyBotPostModels.BotApiMemberInfo adminNoPost = MirrlyBotPostModels.parseBotApiGetChatMemberResponse(
                "{\"ok\":true,\"result\":{\"status\":\"administrator\",\"can_post_messages\":false}}");
        assertNotNull(adminNoPost);
        assertTrue(adminNoPost.isAdmin);
        assertFalse(adminNoPost.canPostMessages);

        MirrlyBotPostModels.BotApiMemberInfo member = MirrlyBotPostModels.parseBotApiGetChatMemberResponse(
                "{\"ok\":true,\"result\":{\"status\":\"member\"}}");
        assertNotNull(member);
        assertFalse(member.isAdmin);
        assertFalse(member.canPostMessages);

        String sampleTok = "987654321:AAH_1234567890_secretTokenExample";
        String leakyMsg = "Failed connecting to https://api.telegram.org/bot" + sampleTok + "/sendMessage for " + sampleTok;
        String redacted = MirrlyBotPostModels.redactBotTokensInText(leakyMsg, sampleTok);
        assertFalse(redacted.contains("AAH_1234567890"));
        assertTrue(redacted.contains("[REDACTED]"));

        assertTrue(MirrlyBotPostModels.isLoopbackAddress("127.0.0.1"));
        assertTrue(MirrlyBotPostModels.isLoopbackAddress("127.0.0.2"));
        assertTrue(MirrlyBotPostModels.isLoopbackAddress("localhost"));
        assertTrue(MirrlyBotPostModels.isLoopbackAddress("::1"));
        assertFalse(MirrlyBotPostModels.isLoopbackAddress("192.168.1.1"));
        assertFalse(MirrlyBotPostModels.isLoopbackAddress("socks.example.com"));

        try {
            java.net.InetAddress v6 = java.net.InetAddress.getByAddress("api.telegram.org", new byte[16]);
            java.net.InetAddress v4a = java.net.InetAddress.getByAddress("api.telegram.org", new byte[]{(byte) 149, (byte) 154, (byte) 167, (byte) 220});
            java.net.InetAddress v4b = java.net.InetAddress.getByAddress("api.telegram.org", new byte[]{(byte) 149, (byte) 154, (byte) 167, (byte) 221});
            java.util.List<java.net.InetAddress> ordered = MirrlyBotPostModels.orderAddressesIpv4First(
                    java.util.Arrays.asList(v6, v4a, v6, v4b));
            assertEquals(3, ordered.size());
            assertEquals(v4a, ordered.get(0));
            assertEquals(v4b, ordered.get(1));
            assertEquals(v6, ordered.get(2));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static long time(TimeZone tz, int year, int month, int day, int hour, int min, int sec) {
        Calendar c = Calendar.getInstance(tz);
        c.set(Calendar.YEAR, year);
        c.set(Calendar.MONTH, month);
        c.set(Calendar.DAY_OF_MONTH, day);
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, min);
        c.set(Calendar.SECOND, sec);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
}
