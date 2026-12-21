package org.telegram.messenger.mirrly;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MirrlyBotSessionHelperTest {

    @Test
    public void parseTokenAcceptsValidBotFatherTokens() {
        MirrlyBotSessionHelper.ParsedBotToken parsed = MirrlyBotSessionHelper.parseToken("  123456789:AAH_abcdefghijklmnopqrstuvwxyz-12345  ");
        assertNotNull(parsed);
        assertEquals(123456789L, parsed.botId);
        assertEquals("123456789:AAH_abcdefghijklmnopqrstuvwxyz-12345", parsed.token);
        assertEquals("123456789:***", MirrlyBotSessionHelper.redactToken(parsed.token));
    }

    @Test
    public void parseTokenRejectsMalformedOrZeroTokens() {
        assertNull(MirrlyBotSessionHelper.parseToken(null));
        assertNull(MirrlyBotSessionHelper.parseToken(""));
        assertNull(MirrlyBotSessionHelper.parseToken("00000:AAH_abcdefghijklmnopqrstuvwxyz-12345"));
        assertNull(MirrlyBotSessionHelper.parseToken("12345:short"));
        assertNull(MirrlyBotSessionHelper.parseToken("not_a_token"));
        assertNull(MirrlyBotSessionHelper.parseToken("123456789:bad token spaces 123456789012"));
        assertEquals("<invalid>", MirrlyBotSessionHelper.redactToken("bad"));
    }

    @Test
    public void parseTargetInputParsesUsernamesLinksAndNumericIds() {
        MirrlyBotSessionHelper.ParsedPeerTarget atUser = MirrlyBotSessionHelper.parseTargetInput(" @BotFather ");
        assertNotNull(atUser);
        assertEquals(MirrlyBotSessionHelper.TargetKind.USERNAME, atUser.kind);
        assertEquals("BotFather", atUser.username);

        MirrlyBotSessionHelper.ParsedPeerTarget tmeLink = MirrlyBotSessionHelper.parseTargetInput("https://t.me/mirrly_chat?start=1");
        assertNotNull(tmeLink);
        assertEquals(MirrlyBotSessionHelper.TargetKind.USERNAME, tmeLink.kind);
        assertEquals("mirrly_chat", tmeLink.username);

        MirrlyBotSessionHelper.ParsedPeerTarget user = MirrlyBotSessionHelper.parseTargetInput("987654321");
        assertNotNull(user);
        assertEquals(MirrlyBotSessionHelper.TargetKind.USER_OR_BOT_ID, user.kind);
        assertEquals(987654321L, user.entityId);

        MirrlyBotSessionHelper.ParsedPeerTarget channel = MirrlyBotSessionHelper.parseTargetInput("-1001987654321");
        assertNotNull(channel);
        assertEquals(MirrlyBotSessionHelper.TargetKind.CHANNEL_OR_SUPERGROUP_ID, channel.kind);
        assertEquals(1987654321L, channel.entityId);

        MirrlyBotSessionHelper.ParsedPeerTarget basicChat = MirrlyBotSessionHelper.parseTargetInput("-456789");
        assertNotNull(basicChat);
        assertEquals(MirrlyBotSessionHelper.TargetKind.BASIC_CHAT_ID, basicChat.kind);
        assertEquals(456789L, basicChat.entityId);

        assertNull(MirrlyBotSessionHelper.parseTargetInput("0"));
        assertNull(MirrlyBotSessionHelper.parseTargetInput("-100"));
        assertNull(MirrlyBotSessionHelper.parseTargetInput("ab"));
        assertNull(MirrlyBotSessionHelper.parseTargetInput(""));
    }

    @Test
    public void botAuthorizationAndStubDetectionBehaveSafely() {
        TLRPC.TL_user botUser = new TLRPC.TL_user();
        botUser.bot = true;
        assertTrue(MirrlyBotSessionHelper.isBotAuthorization(botUser));

        TLRPC.TL_user regularUser = new TLRPC.TL_user();
        regularUser.bot = false;
        assertFalse(MirrlyBotSessionHelper.isBotAuthorization(regularUser));
        assertFalse(MirrlyBotSessionHelper.isBotAuthorization(null));

        assertTrue(MirrlyBotSessionHelper.isSensitiveAuthRequest(new TLRPC.TL_auth_importBotAuthorization()));
        assertFalse(MirrlyBotSessionHelper.isSensitiveAuthRequest(new TL_account.updateStatus()));

        TLRPC.TL_error botErr = new TLRPC.TL_error();
        botErr.code = 400;
        botErr.text = "BOT_METHOD_INVALID";
        assertTrue(MirrlyBotSessionHelper.isBotMethodInvalid(botErr));

        TLRPC.TL_messages_readHistory readHistory = new TLRPC.TL_messages_readHistory();
        assertTrue(MirrlyBotSessionHelper.createStubResponse(readHistory, 42) instanceof TLRPC.TL_messages_affectedMessages);
        assertEquals(42, ((TLRPC.TL_messages_affectedMessages) MirrlyBotSessionHelper.createStubResponse(readHistory, 42)).pts);
    }
}
