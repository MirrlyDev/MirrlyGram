package org.telegram.messenger.mirrly;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Coordinates Telegram Bot Token authorization and MTProto session guards.
 * Telegram servers reject user-only RPCs on bot accounts with BOT_METHOD_INVALID,
 * so bot sessions operate purely over live updates, explicit peer resolution,
 * and locally cached SQLite dialogs/history.
 */
public final class MirrlyBotSessionHelper {

    private static final Pattern BOT_TOKEN_PATTERN = Pattern.compile("^(\\d{5,16}):([A-Za-z0-9_-]{20,128})$");
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{3,31}$");
    private static final Pattern NUMERIC_ID_PATTERN = Pattern.compile("^-?\\d{1,19}$");

    private MirrlyBotSessionHelper() {
    }

    public static final class ParsedBotToken {
        public final long botId;
        public final String token;

        public ParsedBotToken(long botId, @NonNull String token) {
            this.botId = botId;
            this.token = token;
        }
    }

    public enum TargetKind {
        USERNAME,
        USER_OR_BOT_ID,
        BASIC_CHAT_ID,
        CHANNEL_OR_SUPERGROUP_ID
    }

    public static final class ParsedPeerTarget {
        public final TargetKind kind;
        public final String username;
        public final long entityId;

        private ParsedPeerTarget(TargetKind kind, @Nullable String username, long entityId) {
            this.kind = kind;
            this.username = username;
            this.entityId = entityId;
        }

        public static ParsedPeerTarget username(@NonNull String username) {
            return new ParsedPeerTarget(TargetKind.USERNAME, username, 0L);
        }

        public static ParsedPeerTarget userId(long userId) {
            return new ParsedPeerTarget(TargetKind.USER_OR_BOT_ID, null, userId);
        }

        public static ParsedPeerTarget basicChatId(long chatId) {
            return new ParsedPeerTarget(TargetKind.BASIC_CHAT_ID, null, chatId);
        }

        public static ParsedPeerTarget channelId(long channelId) {
            return new ParsedPeerTarget(TargetKind.CHANNEL_OR_SUPERGROUP_ID, null, channelId);
        }
    }

    /**
     * Parses and validates a BotFather token of the form {@code <bot_id>:<secret>}.
     * Returns {@code null} when the format is invalid or {@code bot_id <= 0}.
     */
    @Nullable
    public static ParsedBotToken parseToken(@Nullable String rawInput) {
        if (rawInput == null) {
            return null;
        }
        String trimmed = rawInput.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        Matcher matcher = BOT_TOKEN_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            return null;
        }
        long botId;
        try {
            botId = Long.parseLong(matcher.group(1));
        } catch (NumberFormatException ignored) {
            return null;
        }
        if (botId <= 0L) {
            return null;
        }
        return new ParsedBotToken(botId, trimmed);
    }

    /**
     * Redacts the secret half of a bot token for safe diagnostics without leaking credentials.
     */
    @NonNull
    public static String redactToken(@Nullable String rawInput) {
        ParsedBotToken parsed = parseToken(rawInput);
        if (parsed == null) {
            return "<invalid>";
        }
        return parsed.botId + ":***";
    }

    /**
     * Parses an open-chat target entered by the operator of a bot session:
     * {@code @username}, {@code t.me/username}, {@code https://t.me/username},
     * positive user/bot ID, {@code -100<channel_id>}, or negative basic group ID.
     */
    @Nullable
    public static ParsedPeerTarget parseTargetInput(@Nullable String rawInput) {
        if (rawInput == null) {
            return null;
        }
        String text = rawInput.trim();
        if (text.isEmpty()) {
            return null;
        }

        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://")) {
            text = text.substring("https://".length());
            lower = text.toLowerCase(Locale.ROOT);
        } else if (lower.startsWith("http://")) {
            text = text.substring("http://".length());
            lower = text.toLowerCase(Locale.ROOT);
        }

        if (lower.startsWith("t.me/")) {
            text = text.substring("t.me/".length());
        } else if (lower.startsWith("telegram.me/")) {
            text = text.substring("telegram.me/".length());
        } else if (lower.startsWith("telegram.dog/")) {
            text = text.substring("telegram.dog/".length());
        }

        int queryIdx = text.indexOf('?');
        if (queryIdx >= 0) {
            text = text.substring(0, queryIdx);
        }
        int slashIdx = text.indexOf('/');
        if (slashIdx >= 0) {
            text = text.substring(0, slashIdx);
        }
        text = text.trim();
        if (text.startsWith("@")) {
            text = text.substring(1).trim();
        }
        if (text.isEmpty()) {
            return null;
        }

        if (NUMERIC_ID_PATTERN.matcher(text).matches()) {
            if (text.startsWith("-100")) {
                if (text.length() <= 4) {
                    return null;
                }
                try {
                    long channelId = Long.parseLong(text.substring(4));
                    return channelId > 0L ? ParsedPeerTarget.channelId(channelId) : null;
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
            try {
                long signedId = Long.parseLong(text);
                if (signedId == 0L) {
                    return null;
                }
                if (signedId > 0L) {
                    return ParsedPeerTarget.userId(signedId);
                }
                return ParsedPeerTarget.basicChatId(-signedId);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }

        if (USERNAME_PATTERN.matcher(text).matches()) {
            return ParsedPeerTarget.username(text);
        }
        return null;
    }

    public static boolean isBotSession(int account) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            return false;
        }
        UserConfig config = UserConfig.getInstance(account);
        if (!config.isClientActivated()) {
            return false;
        }
        return UserObject.isBot(config.getCurrentUser());
    }

    public static boolean isBotAuthorization(@Nullable TLRPC.User user) {
        return UserObject.isBot(user);
    }

    /**
     * Suppresses background user-only RPCs that Telegram rejects for bots with BOT_METHOD_INVALID.
     */
    public static boolean shouldSuppressBackgroundRequest(int account, @Nullable TLObject request) {
        if (request == null || !isBotSession(account)) {
            return false;
        }
        return request instanceof TL_account.updateStatus
                || request instanceof TL_account.registerDevice
                || request instanceof TL_account.unregisterDevice
                || request instanceof TLRPC.TL_messages_readHistory
                || request instanceof TLRPC.TL_channels_readHistory
                || request instanceof TLRPC.TL_messages_readMessageContents;
    }

    @NonNull
    public static TLObject createStubResponse(@NonNull TLObject request, int lastPts) {
        if (request instanceof TLRPC.TL_messages_readHistory || request instanceof TLRPC.TL_messages_readMessageContents) {
            TLRPC.TL_messages_affectedMessages affected = new TLRPC.TL_messages_affectedMessages();
            affected.pts = lastPts;
            affected.pts_count = 0;
            return affected;
        }
        return new TLRPC.TL_boolTrue();
    }

    public static boolean isSensitiveAuthRequest(@Nullable TLObject request) {
        return request instanceof TLRPC.TL_auth_importBotAuthorization;
    }

    public static boolean isBotMethodInvalid(@Nullable TLRPC.TL_error error) {
        return error != null && Objects.equals("BOT_METHOD_INVALID", error.text);
    }
}
