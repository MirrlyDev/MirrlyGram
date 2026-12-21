package org.telegram.messenger.mirrly;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_keyboard;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Pure data models, Telegram protocol limits, URL validation, and TL/BotAPI
 * serialization for channel posts with colored inline URL buttons.
 */
public final class MirrlyBotPostModels {

    public static final int STYLE_DEFAULT = 0;
    public static final int STYLE_PRIMARY = 1;
    public static final int STYLE_SUCCESS = 2;
    public static final int STYLE_DANGER = 3;

    public static final int MAX_TEXT_LENGTH = 4096;
    public static final int MAX_CAPTION_LENGTH = 1024;
    public static final int MAX_BUTTONS_PER_ROW = 8;
    public static final int MAX_TOTAL_BUTTONS = 100;
    public static final int MAX_BUTTON_TEXT_LENGTH = 64;
    public static final int MAX_URL_LENGTH = 2048;
    public static final long BOT_API_MAX_UPLOAD_BYTES = 50L * 1024L * 1024L;
    public static final int BOT_ACCOUNT_STANDALONE = -1;

    private static final Pattern BOT_URL_SECRET_PATTERN = Pattern.compile("bot\\d{5,16}:[A-Za-z0-9_-]{10,}");
    private static final Pattern BOT_TOKEN_INLINE_PATTERN = Pattern.compile("\\b\\d{5,16}:[A-Za-z0-9_-]{20,}");

    public static final int MEDIA_NONE = 0;
    public static final int MEDIA_PHOTO = 1;
    public static final int MEDIA_VIDEO = 2;
    public static final int MEDIA_DOCUMENT = 3;
    public static final int MEDIA_GIF = 4;
    public static final int MEDIA_AUDIO = 5;

    public static final int STATE_PENDING = 0;
    public static final int STATE_WAITING_NETWORK = 1;
    public static final int STATE_SENDING = 2;
    public static final int STATE_MISSED_OVERDUE = 3;
    public static final int STATE_FAILED = 4;

    public static final String PRESET_OPEN_CHANNEL = "open_channel";
    public static final String PRESET_READ_MORE = "read_more";
    public static final String PRESET_DISCUSS_SHARE = "discuss_share";
    public static final String PRESET_PROMO = "promo";
    public static final String PRESET_IMPORTANT = "important";
    public static final String CHANNEL_PLACEHOLDER = "{channel}";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private MirrlyBotPostModels() {
    }

    public static final class PresetLabels {
        @NonNull public final String openChannelTitle;
        @NonNull public final String readMoreTitle;
        @NonNull public final String discussShareTitle;
        @NonNull public final String promoTitle;
        @NonNull public final String importantTitle;
        @NonNull public final String btnOpenChannel;
        @NonNull public final String btnDetails;
        @NonNull public final String btnDiscuss;
        @NonNull public final String btnShare;
        @NonNull public final String btnJoin;
        @NonNull public final String btnImportant;

        public PresetLabels(
                @NonNull String openChannelTitle,
                @NonNull String readMoreTitle,
                @NonNull String discussShareTitle,
                @NonNull String promoTitle,
                @NonNull String importantTitle,
                @NonNull String btnOpenChannel,
                @NonNull String btnDetails,
                @NonNull String btnDiscuss,
                @NonNull String btnShare,
                @NonNull String btnJoin,
                @NonNull String btnImportant
        ) {
            this.openChannelTitle = openChannelTitle;
            this.readMoreTitle = readMoreTitle;
            this.discussShareTitle = discussShareTitle;
            this.promoTitle = promoTitle;
            this.importantTitle = importantTitle;
            this.btnOpenChannel = btnOpenChannel;
            this.btnDetails = btnDetails;
            this.btnDiscuss = btnDiscuss;
            this.btnShare = btnShare;
            this.btnJoin = btnJoin;
            this.btnImportant = btnImportant;
        }

        @NonNull
        public static PresetLabels defaults() {
            return new PresetLabels(
                    "Channel",
                    "Details",
                    "Discuss + Share",
                    "Join + Link",
                    "Important",
                    "Open channel",
                    "Details",
                    "Discuss",
                    "Share",
                    "Join",
                    "Important"
            );
        }
    }

    public static final class BuiltinButtonPreset {
        @NonNull
        public final String id;
        @NonNull
        public final String title;
        @NonNull
        public final ArrayList<BotButtonRowSpec> rows = new ArrayList<>();

        public BuiltinButtonPreset(@NonNull String id, @NonNull String title, @NonNull List<BotButtonRowSpec> sourceRows) {
            this.id = id;
            this.title = title;
            for (int i = 0; i < sourceRows.size(); i++) {
                BotButtonRowSpec r = sourceRows.get(i);
                if (r != null && !r.buttons.isEmpty()) {
                    this.rows.add(r.copy());
                }
            }
        }
    }

    @NonNull
    public static ArrayList<BuiltinButtonPreset> buildBuiltinButtonPresets(
            @Nullable String channelUsername,
            @Nullable PresetLabels customLabels
    ) {
        PresetLabels l = customLabels != null ? customLabels : PresetLabels.defaults();
        String channelUrl = resolveChannelPresetUrl(channelUsername);
        String shareUrl = "https://t.me/share/url?url=" + channelUrl;

        ArrayList<BuiltinButtonPreset> out = new ArrayList<>(5);

        ArrayList<BotButtonRowSpec> openRows = new ArrayList<>(1);
        BotButtonRowSpec openRow = new BotButtonRowSpec();
        openRow.buttons.add(new BotButtonSpec(l.btnOpenChannel, channelUrl, STYLE_PRIMARY));
        openRows.add(openRow);
        out.add(new BuiltinButtonPreset(PRESET_OPEN_CHANNEL, l.openChannelTitle, openRows));

        ArrayList<BotButtonRowSpec> detailsRows = new ArrayList<>(1);
        BotButtonRowSpec detailsRow = new BotButtonRowSpec();
        detailsRow.buttons.add(new BotButtonSpec(l.btnDetails, channelUrl, STYLE_DEFAULT));
        detailsRows.add(detailsRow);
        out.add(new BuiltinButtonPreset(PRESET_READ_MORE, l.readMoreTitle, detailsRows));

        ArrayList<BotButtonRowSpec> discussRows = new ArrayList<>(1);
        BotButtonRowSpec discussRow = new BotButtonRowSpec();
        discussRow.buttons.add(new BotButtonSpec(l.btnDiscuss, channelUrl, STYLE_DEFAULT));
        discussRow.buttons.add(new BotButtonSpec(l.btnShare, shareUrl, STYLE_PRIMARY));
        discussRows.add(discussRow);
        out.add(new BuiltinButtonPreset(PRESET_DISCUSS_SHARE, l.discussShareTitle, discussRows));

        ArrayList<BotButtonRowSpec> promoRows = new ArrayList<>(1);
        BotButtonRowSpec promoRow = new BotButtonRowSpec();
        promoRow.buttons.add(new BotButtonSpec(l.btnJoin, channelUrl, STYLE_SUCCESS));
        promoRow.buttons.add(new BotButtonSpec(l.btnDetails, channelUrl, STYLE_PRIMARY));
        promoRows.add(promoRow);
        out.add(new BuiltinButtonPreset(PRESET_PROMO, l.promoTitle, promoRows));

        ArrayList<BotButtonRowSpec> importantRows = new ArrayList<>(1);
        BotButtonRowSpec importantRow = new BotButtonRowSpec();
        importantRow.buttons.add(new BotButtonSpec(l.btnImportant, channelUrl, STYLE_DANGER));
        importantRows.add(importantRow);
        out.add(new BuiltinButtonPreset(PRESET_IMPORTANT, l.importantTitle, importantRows));

        return out;
    }

    @NonNull
    public static String extractCleanChannelHandle(@Nullable String channelUsername) {
        if (!isNullOrBlank(channelUsername)) {
            String clean = channelUsername.trim();
            while (clean.startsWith("@")) {
                clean = clean.substring(1).trim();
            }
            if (!clean.isEmpty() && clean.matches("[A-Za-z0-9_]{3,64}")) {
                return clean;
            }
        }
        return "telegram";
    }

    @NonNull
    public static String resolveChannelPresetUrl(@Nullable String channelUsername) {
        String candidate = "https://t.me/" + extractCleanChannelHandle(channelUsername);
        return normalizeAndValidateUrl(candidate) != null ? candidate : "https://t.me/telegram";
    }

    @Nullable
    public static String normalizeAndValidatePresetUrl(@Nullable String rawInput) {
        if (rawInput == null) {
            return null;
        }
        String trimmed = rawInput.trim();
        if (!trimmed.contains(CHANNEL_PLACEHOLDER)) {
            return normalizeAndValidateUrl(trimmed);
        }
        String substituted = trimmed.replace(CHANNEL_PLACEHOLDER, "telegram");
        if (normalizeAndValidateUrl(substituted) == null) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("t.me/") || lower.startsWith("telegram.me/") || lower.startsWith("telegram.dog/")
                || (!lower.contains("://") && lower.indexOf('.') > 0)) {
            trimmed = "https://" + trimmed;
        }
        return trimmed.length() <= MAX_URL_LENGTH ? trimmed : null;
    }

    @Nullable
    public static String resolvePresetUrl(@Nullable String rawUrl, @Nullable String channelUsername) {
        if (rawUrl == null) {
            return null;
        }
        String trimmed = rawUrl.trim();
        if (trimmed.contains(CHANNEL_PLACEHOLDER)) {
            trimmed = trimmed.replace(CHANNEL_PLACEHOLDER, extractCleanChannelHandle(channelUsername));
        }
        return normalizeAndValidateUrl(trimmed);
    }

    @NonNull
    public static ArrayList<BotButtonRowSpec> resolvePresetRows(
            @Nullable List<BotButtonRowSpec> sourceRows,
            @Nullable String channelUsername
    ) {
        ArrayList<BotButtonRowSpec> out = new ArrayList<>();
        if (sourceRows == null) {
            return out;
        }
        for (int r = 0; r < sourceRows.size(); r++) {
            BotButtonRowSpec src = sourceRows.get(r);
            if (src == null || src.buttons.isEmpty()) {
                continue;
            }
            BotButtonRowSpec dst = new BotButtonRowSpec();
            for (int c = 0; c < src.buttons.size(); c++) {
                BotButtonSpec btn = src.buttons.get(c);
                if (btn == null || isNullOrBlank(btn.text)) {
                    continue;
                }
                String resolved = resolvePresetUrl(btn.url, channelUsername);
                if (resolved != null) {
                    dst.buttons.add(new BotButtonSpec(btn.text.trim(), resolved, btn.style));
                }
            }
            if (!dst.buttons.isEmpty()) {
                out.add(dst);
            }
        }
        return out;
    }

    public static final class BotButtonSpec {
        @NonNull
        public String text;
        @NonNull
        public String url;
        public int style;

        public BotButtonSpec(@NonNull String text, @NonNull String url, int style) {
            this.text = text;
            this.url = url;
            this.style = clampStyle(style);
        }

        @NonNull
        public BotButtonSpec copy() {
            return new BotButtonSpec(text, url, style);
        }
    }

    public static final class BotButtonRowSpec {
        @NonNull
        public final ArrayList<BotButtonSpec> buttons = new ArrayList<>();

        public BotButtonRowSpec() {
        }

        public BotButtonRowSpec(@NonNull List<BotButtonSpec> initial) {
            for (int i = 0; i < initial.size(); i++) {
                BotButtonSpec b = initial.get(i);
                if (b != null) {
                    buttons.add(b.copy());
                }
            }
        }

        @NonNull
        public BotButtonRowSpec copy() {
            return new BotButtonRowSpec(buttons);
        }
    }

    public static final class ButtonTemplate {
        @NonNull
        public String id;
        @NonNull
        public String name;
        @NonNull
        public final ArrayList<BotButtonRowSpec> rows = new ArrayList<>();
        public long createdAtMs;

        public ButtonTemplate(@NonNull String id, @NonNull String name, @NonNull List<BotButtonRowSpec> rows, long createdAtMs) {
            this.id = id;
            this.name = name;
            for (int i = 0; i < rows.size(); i++) {
                BotButtonRowSpec r = rows.get(i);
                if (r != null && !r.buttons.isEmpty()) {
                    this.rows.add(r.copy());
                }
            }
            this.createdAtMs = createdAtMs;
        }
    }

    public static final class LinkedChannelRef {
        public long channelId;
        @NonNull
        public String title = "";
        @NonNull
        public String username = "";
        public long accessHash;
        public long lastOpenedAtMs;
        public boolean fromPersonalSync;

        public LinkedChannelRef() {
        }

        public LinkedChannelRef(long channelId, @Nullable String title, @Nullable String username, long accessHash, long lastOpenedAtMs, boolean fromPersonalSync) {
            this.channelId = Math.abs(channelId);
            this.title = title != null ? title : "";
            this.username = username != null ? username : "";
            this.accessHash = accessHash;
            this.lastOpenedAtMs = lastOpenedAtMs;
            this.fromPersonalSync = fromPersonalSync;
        }

        @NonNull
        public LinkedChannelRef copy() {
            return new LinkedChannelRef(channelId, title, username, accessHash, lastOpenedAtMs, fromPersonalSync);
        }
    }

    public static final class BotChannelPostDraft {
        public int botAccountId;
        public long standaloneBotId;
        public long channelId;
        @NonNull
        public String channelTitle = "";
        @NonNull
        public String channelUsername = "";
        @NonNull
        public String text = "";
        @NonNull
        public String entitiesBase64 = "";
        @NonNull
        public String mediaPath = "";
        public int mediaType = MEDIA_NONE;
        @NonNull
        public String mediaMimeType = "";
        @NonNull
        public String mediaFileName = "";
        public long mediaSizeBytes;
        public int mediaDurationSec;
        public int mediaWidth;
        public int mediaHeight;
        @NonNull
        public final ArrayList<BotButtonRowSpec> rows = new ArrayList<>();
        public boolean silent;
        public boolean noWebpage;
        public boolean noForwards;
        public int editingMessageId;
        public long updatedAtMs;

        public boolean hasMedia() {
            return mediaType != MEDIA_NONE && !isNullOrEmpty(mediaPath);
        }

        public boolean isStandaloneBot() {
            return standaloneBotId > 0L || botAccountId == BOT_ACCOUNT_STANDALONE;
        }

        public int getMaxAllowedTextLength() {
            return hasMedia() ? MAX_CAPTION_LENGTH : MAX_TEXT_LENGTH;
        }

        public int getTotalButtonCount() {
            int total = 0;
            for (int i = 0; i < rows.size(); i++) {
                total += rows.get(i).buttons.size();
            }
            return total;
        }

        @NonNull
        public BotChannelPostDraft copy() {
            BotChannelPostDraft copy = new BotChannelPostDraft();
            copy.botAccountId = botAccountId;
            copy.standaloneBotId = standaloneBotId;
            copy.channelId = channelId;
            copy.channelTitle = channelTitle;
            copy.channelUsername = channelUsername;
            copy.text = text;
            copy.entitiesBase64 = entitiesBase64;
            copy.mediaPath = mediaPath;
            copy.mediaType = mediaType;
            copy.mediaMimeType = mediaMimeType;
            copy.mediaFileName = mediaFileName;
            copy.mediaSizeBytes = mediaSizeBytes;
            copy.mediaDurationSec = mediaDurationSec;
            copy.mediaWidth = mediaWidth;
            copy.mediaHeight = mediaHeight;
            for (int i = 0; i < rows.size(); i++) {
                copy.rows.add(rows.get(i).copy());
            }
            copy.silent = silent;
            copy.noWebpage = noWebpage;
            copy.noForwards = noForwards;
            copy.editingMessageId = editingMessageId;
            copy.updatedAtMs = updatedAtMs;
            return copy;
        }
    }

    public static final class ScheduledBotPost {
        @NonNull
        public String id = UUID.randomUUID().toString();
        @NonNull
        public BotChannelPostDraft draft = new BotChannelPostDraft();
        public long scheduledAtMillis;
        public long originalTargetMillis;
        public boolean prettySlot;
        public int state = STATE_PENDING;
        @NonNull
        public String lastError = "";
        public int retryAttempt;

        @NonNull
        public ScheduledBotPost copy() {
            ScheduledBotPost copy = new ScheduledBotPost();
            copy.id = id;
            copy.draft = draft.copy();
            copy.scheduledAtMillis = scheduledAtMillis;
            copy.originalTargetMillis = originalTargetMillis;
            copy.prettySlot = prettySlot;
            copy.state = state;
            copy.lastError = lastError;
            copy.retryAttempt = retryAttempt;
            return copy;
        }
    }

    public enum ValidationError {
        OK,
        EMPTY_CONTENT,
        TEXT_TOO_LONG,
        TOO_MANY_BUTTONS,
        ROW_TOO_WIDE,
        EMPTY_BUTTON_TEXT,
        BUTTON_TEXT_TOO_LONG,
        INVALID_BUTTON_URL
    }

    public static int clampStyle(int style) {
        if (style < STYLE_DEFAULT || style > STYLE_DANGER) {
            return STYLE_DEFAULT;
        }
        return style;
    }

    public static boolean isNullOrEmpty(@Nullable String s) {
        return s == null || s.isEmpty();
    }

    public static boolean isNullOrBlank(@Nullable String s) {
        return s == null || s.trim().isEmpty();
    }

    /**
     * Normalizes and validates an inline button URL.
     * Only https://, http://, and tg:// schemes are permitted; unsafe schemes
     * (javascript:, intent:, file:, content:, data:, etc.) and malformed URIs are rejected.
     */
    @Nullable
    public static String normalizeAndValidateUrl(@Nullable String rawInput) {
        if (rawInput == null) {
            return null;
        }
        String candidate = rawInput.trim();
        if (candidate.isEmpty() || candidate.length() > MAX_URL_LENGTH) {
            return null;
        }
        for (int i = 0; i < candidate.length(); i++) {
            char c = candidate.charAt(i);
            if (c <= 0x20 || c == 0x7F) {
                return null;
            }
        }
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (lower.startsWith("t.me/") || lower.startsWith("telegram.me/") || lower.startsWith("telegram.dog/")) {
            candidate = "https://" + candidate;
            lower = candidate.toLowerCase(Locale.ROOT);
        } else if (!lower.contains("://")) {
            int colonIdx = lower.indexOf(':');
            if (colonIdx >= 0) {
                // Explicit scheme without authority (e.g. javascript:alert(1), tel:, data:) -> reject.
                return null;
            }
            if (lower.indexOf('.') > 0) {
                candidate = "https://" + candidate;
                lower = candidate.toLowerCase(Locale.ROOT);
            } else {
                return null;
            }
        }

        final String normalizedPrefix;
        if (lower.startsWith("https://")) {
            normalizedPrefix = "https://";
        } else if (lower.startsWith("http://")) {
            normalizedPrefix = "http://";
        } else if (lower.startsWith("tg://")) {
            normalizedPrefix = "tg://";
        } else {
            return null;
        }
        int schemeEnd = candidate.indexOf("://");
        candidate = normalizedPrefix + candidate.substring(schemeEnd + 3);
        if (candidate.length() > MAX_URL_LENGTH) {
            return null;
        }
        try {
            URI uri = URI.create(candidate);
            String scheme = uri.getScheme();
            if (scheme == null) {
                return null;
            }
            if ("tg".equalsIgnoreCase(scheme)) {
                String host = uri.getHost();
                String ssp = uri.getSchemeSpecificPart();
                if (isNullOrBlank(host) && isNullOrBlank(ssp)) {
                    return null;
                }
            } else {
                String host = uri.getHost();
                if (isNullOrBlank(host) || !host.contains(".")) {
                    // Allow localhost only when explicitly using http://localhost? Keep strict for channel buttons: require valid domain/IP.
                    if (!"localhost".equalsIgnoreCase(host)) {
                        return null;
                    }
                }
            }
            return candidate;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @NonNull
    public static ValidationError validateDraft(@Nullable BotChannelPostDraft draft) {
        if (draft == null) {
            return ValidationError.EMPTY_CONTENT;
        }
        String text = draft.text != null ? draft.text : "";
        boolean hasText = !text.trim().isEmpty();
        boolean hasMedia = draft.hasMedia();
        if (!hasText && !hasMedia) {
            return ValidationError.EMPTY_CONTENT;
        }
        int limit = draft.getMaxAllowedTextLength();
        if (text.length() > limit) {
            return ValidationError.TEXT_TOO_LONG;
        }
        return validateRows(draft.rows);
    }

    @NonNull
    public static ValidationError validateRows(@Nullable List<BotButtonRowSpec> rows) {
        return validateRowsInternal(rows, false);
    }

    @NonNull
    public static ValidationError validatePresetRows(@Nullable List<BotButtonRowSpec> rows) {
        return validateRowsInternal(rows, true);
    }

    @NonNull
    private static ValidationError validateRowsInternal(@Nullable List<BotButtonRowSpec> rows, boolean allowPlaceholder) {
        if (rows == null || rows.isEmpty()) {
            return ValidationError.OK;
        }
        int total = 0;
        for (int r = 0; r < rows.size(); r++) {
            BotButtonRowSpec row = rows.get(r);
            if (row == null || row.buttons.isEmpty()) {
                continue;
            }
            if (row.buttons.size() > MAX_BUTTONS_PER_ROW) {
                return ValidationError.ROW_TOO_WIDE;
            }
            for (int c = 0; c < row.buttons.size(); c++) {
                BotButtonSpec btn = row.buttons.get(c);
                if (btn == null || isNullOrBlank(btn.text)) {
                    return ValidationError.EMPTY_BUTTON_TEXT;
                }
                if (btn.text.trim().length() > MAX_BUTTON_TEXT_LENGTH) {
                    return ValidationError.BUTTON_TEXT_TOO_LONG;
                }
                String validUrl = allowPlaceholder
                        ? normalizeAndValidatePresetUrl(btn.url)
                        : normalizeAndValidateUrl(btn.url);
                if (validUrl == null) {
                    return ValidationError.INVALID_BUTTON_URL;
                }
                total++;
                if (total > MAX_TOTAL_BUTTONS) {
                    return ValidationError.TOO_MANY_BUTTONS;
                }
            }
        }
        return ValidationError.OK;
    }

    /**
     * Converts button rows to Layer 235 {@link TLRPC.TL_replyInlineMarkup}.
     * Returns {@code null} when there are no valid buttons.
     */
    @Nullable
    public static TLRPC.TL_replyInlineMarkup toReplyInlineMarkup(@Nullable List<BotButtonRowSpec> rows) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        TLRPC.TL_replyInlineMarkup markup = new TLRPC.TL_replyInlineMarkup();
        int total = 0;
        for (int r = 0; r < rows.size(); r++) {
            BotButtonRowSpec rowSpec = rows.get(r);
            if (rowSpec == null || rowSpec.buttons.isEmpty()) {
                continue;
            }
            TL_keyboard.TL_keyboardInlineButtonRow tlRow = new TL_keyboard.TL_keyboardInlineButtonRow();
            for (int c = 0; c < rowSpec.buttons.size() && c < MAX_BUTTONS_PER_ROW; c++) {
                if (total >= MAX_TOTAL_BUTTONS) {
                    break;
                }
                BotButtonSpec spec = rowSpec.buttons.get(c);
                if (spec == null || isNullOrBlank(spec.text)) {
                    continue;
                }
                String safeUrl = normalizeAndValidateUrl(spec.url);
                if (safeUrl == null) {
                    continue;
                }
                TL_keyboard.TL_keyboardInlineButton tlBtn = new TL_keyboard.TL_keyboardInlineButton();
                tlBtn.text = spec.text.trim();
                TL_keyboard.TL_inlineButtonTypeUrl urlType = new TL_keyboard.TL_inlineButtonTypeUrl();
                urlType.url = safeUrl;
                tlBtn.type = urlType;

                int style = clampStyle(spec.style);
                if (style != STYLE_DEFAULT) {
                    TL_keyboard.KeyboardButtonStyle tlStyle = new TL_keyboard.KeyboardButtonStyle();
                    tlStyle.bg_primary = style == STYLE_PRIMARY;
                    tlStyle.bg_success = style == STYLE_SUCCESS;
                    tlStyle.bg_danger = style == STYLE_DANGER;
                    tlBtn.style = tlStyle;
                    tlBtn.flags |= 1024; // FLAG_10
                }
                tlRow.buttons.add(tlBtn);
                total++;
            }
            if (!tlRow.buttons.isEmpty()) {
                markup.rows.add(tlRow);
            }
        }
        return markup.rows.isEmpty() ? null : markup;
    }

    /**
     * Parses existing {@link TLRPC.ReplyMarkup} into editable URL button rows.
     */
    @NonNull
    public static ArrayList<BotButtonRowSpec> fromReplyMarkup(@Nullable TLRPC.ReplyMarkup replyMarkup) {
        ArrayList<BotButtonRowSpec> result = new ArrayList<>();
        if (!(replyMarkup instanceof TLRPC.TL_replyInlineMarkup)) {
            return result;
        }
        TLRPC.TL_replyInlineMarkup inlineMarkup = (TLRPC.TL_replyInlineMarkup) replyMarkup;
        if (inlineMarkup.rows == null) {
            return result;
        }
        for (int r = 0; r < inlineMarkup.rows.size(); r++) {
            TL_keyboard.KeyboardInlineButtonRow tlRow = inlineMarkup.rows.get(r);
            if (tlRow == null || tlRow.buttons == null || tlRow.buttons.isEmpty()) {
                continue;
            }
            BotButtonRowSpec rowSpec = new BotButtonRowSpec();
            for (int c = 0; c < tlRow.buttons.size(); c++) {
                TL_keyboard.KeyboardInlineButton btn = tlRow.buttons.get(c);
                if (btn == null || !(btn.type instanceof TL_keyboard.TL_inlineButtonTypeUrl)) {
                    continue;
                }
                String label = btn.text != null ? btn.text : "";
                String url = ((TL_keyboard.TL_inlineButtonTypeUrl) btn.type).url;
                int style = STYLE_DEFAULT;
                if (btn.style != null) {
                    if (btn.style.bg_primary) {
                        style = STYLE_PRIMARY;
                    } else if (btn.style.bg_success) {
                        style = STYLE_SUCCESS;
                    } else if (btn.style.bg_danger) {
                        style = STYLE_DANGER;
                    }
                }
                rowSpec.buttons.add(new BotButtonSpec(label, url != null ? url : "", style));
            }
            if (!rowSpec.buttons.isEmpty()) {
                result.add(rowSpec);
            }
        }
        return result;
    }

    /**
     * Serializes button rows to Bot API {@code InlineKeyboardMarkup} JSON string.
     */
    @Nullable
    public static String toBotApiReplyMarkupJson(@Nullable List<BotButtonRowSpec> rows) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        JsonArray keyboard = new JsonArray();
        int total = 0;
        for (int r = 0; r < rows.size(); r++) {
            BotButtonRowSpec rowSpec = rows.get(r);
            if (rowSpec == null || rowSpec.buttons.isEmpty()) {
                continue;
            }
            JsonArray rowArr = new JsonArray();
            for (int c = 0; c < rowSpec.buttons.size() && c < MAX_BUTTONS_PER_ROW; c++) {
                if (total >= MAX_TOTAL_BUTTONS) {
                    break;
                }
                BotButtonSpec spec = rowSpec.buttons.get(c);
                if (spec == null || isNullOrBlank(spec.text)) {
                    continue;
                }
                String safeUrl = normalizeAndValidateUrl(spec.url);
                if (safeUrl == null) {
                    continue;
                }
                JsonObject obj = new JsonObject();
                obj.addProperty("text", spec.text.trim());
                obj.addProperty("url", safeUrl);
                int style = clampStyle(spec.style);
                if (style == STYLE_PRIMARY) {
                    obj.addProperty("style", "primary");
                } else if (style == STYLE_SUCCESS) {
                    obj.addProperty("style", "success");
                } else if (style == STYLE_DANGER) {
                    obj.addProperty("style", "danger");
                }
                rowArr.add(obj);
                total++;
            }
            if (rowArr.size() > 0) {
                keyboard.add(rowArr);
            }
        }
        if (keyboard.size() == 0) {
            return null;
        }
        JsonObject root = new JsonObject();
        root.add("inline_keyboard", keyboard);
        return GSON.toJson(root);
    }

    @NonNull
    public static JsonArray rowsToJson(@Nullable List<BotButtonRowSpec> rows) {
        JsonArray arr = new JsonArray();
        if (rows == null) {
            return arr;
        }
        for (int r = 0; r < rows.size(); r++) {
            BotButtonRowSpec row = rows.get(r);
            if (row == null || row.buttons.isEmpty()) {
                continue;
            }
            JsonArray rowArr = new JsonArray();
            for (int c = 0; c < row.buttons.size(); c++) {
                BotButtonSpec btn = row.buttons.get(c);
                if (btn == null) {
                    continue;
                }
                JsonObject o = new JsonObject();
                o.addProperty("t", btn.text);
                o.addProperty("u", btn.url);
                if (btn.style != STYLE_DEFAULT) {
                    o.addProperty("s", clampStyle(btn.style));
                }
                rowArr.add(o);
            }
            if (rowArr.size() > 0) {
                arr.add(rowArr);
            }
        }
        return arr;
    }

    @NonNull
    public static ArrayList<BotButtonRowSpec> rowsFromJson(@Nullable JsonArray arr) {
        ArrayList<BotButtonRowSpec> out = new ArrayList<>();
        if (arr == null) {
            return out;
        }
        for (int r = 0; r < arr.size(); r++) {
            JsonElement rowEl = arr.get(r);
            if (!rowEl.isJsonArray()) {
                continue;
            }
            JsonArray rowArr = rowEl.getAsJsonArray();
            BotButtonRowSpec row = new BotButtonRowSpec();
            for (int c = 0; c < rowArr.size(); c++) {
                JsonElement btnEl = rowArr.get(c);
                if (!btnEl.isJsonObject()) {
                    continue;
                }
                JsonObject o = btnEl.getAsJsonObject();
                String text = o.has("t") ? o.get("t").getAsString() : "";
                String url = o.has("u") ? o.get("u").getAsString() : "";
                int style = o.has("s") ? o.get("s").getAsInt() : STYLE_DEFAULT;
                row.buttons.add(new BotButtonSpec(text, url, style));
            }
            if (!row.buttons.isEmpty()) {
                out.add(row);
            }
        }
        return out;
    }

    @NonNull
    public static JsonObject draftToJson(@NonNull BotChannelPostDraft d) {
        JsonObject o = new JsonObject();
        o.addProperty("botAccountId", d.botAccountId);
        if (d.standaloneBotId > 0L) {
            o.addProperty("standaloneBotId", d.standaloneBotId);
        }
        o.addProperty("channelId", d.channelId);
        o.addProperty("channelTitle", d.channelTitle);
        o.addProperty("channelUsername", d.channelUsername);
        o.addProperty("text", d.text);
        o.addProperty("entitiesBase64", d.entitiesBase64);
        o.addProperty("mediaPath", d.mediaPath);
        o.addProperty("mediaType", d.mediaType);
        o.addProperty("mediaMimeType", d.mediaMimeType);
        o.addProperty("mediaFileName", d.mediaFileName);
        o.addProperty("mediaSizeBytes", d.mediaSizeBytes);
        o.addProperty("mediaDurationSec", d.mediaDurationSec);
        o.addProperty("mediaWidth", d.mediaWidth);
        o.addProperty("mediaHeight", d.mediaHeight);
        o.add("rows", rowsToJson(d.rows));
        o.addProperty("silent", d.silent);
        o.addProperty("noWebpage", d.noWebpage);
        o.addProperty("noForwards", d.noForwards);
        o.addProperty("editingMessageId", d.editingMessageId);
        o.addProperty("updatedAtMs", d.updatedAtMs);
        return o;
    }

    @Nullable
    public static BotChannelPostDraft draftFromJson(@Nullable JsonObject o) {
        if (o == null) {
            return null;
        }
        BotChannelPostDraft d = new BotChannelPostDraft();
        d.botAccountId = getInt(o, "botAccountId", 0);
        d.standaloneBotId = getLong(o, "standaloneBotId", 0L);
        d.channelId = getLong(o, "channelId", 0L);
        d.channelTitle = getStr(o, "channelTitle");
        d.channelUsername = getStr(o, "channelUsername");
        d.text = getStr(o, "text");
        d.entitiesBase64 = getStr(o, "entitiesBase64");
        d.mediaPath = getStr(o, "mediaPath");
        d.mediaType = getInt(o, "mediaType", MEDIA_NONE);
        d.mediaMimeType = getStr(o, "mediaMimeType");
        d.mediaFileName = getStr(o, "mediaFileName");
        d.mediaSizeBytes = getLong(o, "mediaSizeBytes", 0L);
        d.mediaDurationSec = getInt(o, "mediaDurationSec", 0);
        d.mediaWidth = getInt(o, "mediaWidth", 0);
        d.mediaHeight = getInt(o, "mediaHeight", 0);
        if (o.has("rows") && o.get("rows").isJsonArray()) {
            d.rows.addAll(rowsFromJson(o.getAsJsonArray("rows")));
        }
        d.silent = getBool(o, "silent", false);
        d.noWebpage = getBool(o, "noWebpage", false);
        d.noForwards = getBool(o, "noForwards", false);
        d.editingMessageId = getInt(o, "editingMessageId", 0);
        d.updatedAtMs = getLong(o, "updatedAtMs", 0L);
        return d;
    }

    @NonNull
    public static JsonObject scheduledPostToJson(@NonNull ScheduledBotPost p) {
        JsonObject o = new JsonObject();
        o.addProperty("id", p.id);
        o.add("draft", draftToJson(p.draft));
        o.addProperty("scheduledAtMillis", p.scheduledAtMillis);
        o.addProperty("originalTargetMillis", p.originalTargetMillis);
        o.addProperty("prettySlot", p.prettySlot);
        o.addProperty("state", p.state);
        o.addProperty("lastError", p.lastError);
        o.addProperty("retryAttempt", p.retryAttempt);
        return o;
    }

    @Nullable
    public static ScheduledBotPost scheduledPostFromJson(@Nullable JsonObject o) {
        if (o == null) {
            return null;
        }
        String id = getStr(o, "id");
        if (isNullOrBlank(id)) {
            return null;
        }
        BotChannelPostDraft draft = o.has("draft") && o.get("draft").isJsonObject()
                ? draftFromJson(o.getAsJsonObject("draft"))
                : null;
        if (draft == null) {
            return null;
        }
        ScheduledBotPost p = new ScheduledBotPost();
        p.id = id;
        p.draft = draft;
        p.scheduledAtMillis = getLong(o, "scheduledAtMillis", 0L);
        p.originalTargetMillis = getLong(o, "originalTargetMillis", p.scheduledAtMillis);
        p.prettySlot = getBool(o, "prettySlot", false);
        p.state = getInt(o, "state", STATE_PENDING);
        p.lastError = getStr(o, "lastError");
        p.retryAttempt = getInt(o, "retryAttempt", 0);
        return p;
    }

    @NonNull
    public static JsonObject linkedChannelToJson(@NonNull LinkedChannelRef ref) {
        JsonObject o = new JsonObject();
        o.addProperty("channelId", ref.channelId);
        o.addProperty("title", ref.title);
        o.addProperty("username", ref.username);
        o.addProperty("accessHash", ref.accessHash);
        o.addProperty("lastOpenedAtMs", ref.lastOpenedAtMs);
        o.addProperty("fromPersonalSync", ref.fromPersonalSync);
        return o;
    }

    @Nullable
    public static LinkedChannelRef linkedChannelFromJson(@Nullable JsonObject o) {
        if (o == null) {
            return null;
        }
        long id = getLong(o, "channelId", 0L);
        if (id <= 0L) {
            return null;
        }
        return new LinkedChannelRef(
                id,
                getStr(o, "title"),
                getStr(o, "username"),
                getLong(o, "accessHash", 0L),
                getLong(o, "lastOpenedAtMs", 0L),
                getBool(o, "fromPersonalSync", false)
        );
    }

    @NonNull
    public static JsonObject templateToJson(@NonNull ButtonTemplate t) {
        JsonObject o = new JsonObject();
        o.addProperty("id", t.id);
        o.addProperty("name", t.name);
        o.add("rows", rowsToJson(t.rows));
        o.addProperty("createdAtMs", t.createdAtMs);
        return o;
    }

    @Nullable
    public static ButtonTemplate templateFromJson(@Nullable JsonObject o) {
        if (o == null) {
            return null;
        }
        String id = getStr(o, "id");
        String name = getStr(o, "name");
        if (isNullOrBlank(id) || isNullOrBlank(name)) {
            return null;
        }
        ArrayList<BotButtonRowSpec> rows = o.has("rows") && o.get("rows").isJsonArray()
                ? rowsFromJson(o.getAsJsonArray("rows"))
                : new ArrayList<>();
        if (rows.isEmpty()) {
            return null;
        }
        return new ButtonTemplate(id, name, rows, getLong(o, "createdAtMs", 0L));
    }

    @Nullable
    public static JsonObject parseJsonObject(@Nullable String raw) {
        if (isNullOrBlank(raw)) {
            return null;
        }
        try {
            JsonElement el = JsonParser.parseString(raw);
            return el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @NonNull
    public static String toJsonString(@NonNull JsonObject obj) {
        return GSON.toJson(obj);
    }

    private static String getStr(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }

    private static int getInt(JsonObject o, String key, int def) {
        try {
            return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsInt() : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static long getLong(JsonObject o, String key, long def) {
        try {
            return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsLong() : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    public static final class BotApiUserInfo {
        public final long id;
        @NonNull public final String username;
        @NonNull public final String firstName;
        public final boolean isBot;

        public BotApiUserInfo(long id, @Nullable String username, @Nullable String firstName, boolean isBot) {
            this.id = id;
            this.username = username != null ? username : "";
            this.firstName = firstName != null ? firstName : "";
            this.isBot = isBot;
        }
    }

    public static final class BotApiMemberInfo {
        @NonNull public final String status;
        public final boolean isAdmin;
        public final boolean canPostMessages;
        public final boolean canEditMessages;

        public BotApiMemberInfo(@Nullable String status, boolean isAdmin, boolean canPostMessages, boolean canEditMessages) {
            this.status = status != null ? status : "";
            this.isAdmin = isAdmin;
            this.canPostMessages = canPostMessages;
            this.canEditMessages = canEditMessages;
        }
    }

    @Nullable
    public static BotApiUserInfo parseBotApiGetMeResponse(@Nullable String rawJson) {
        JsonObject root = parseJsonObject(rawJson);
        if (root == null || !getBool(root, "ok", false) || !root.has("result") || !root.get("result").isJsonObject()) {
            return null;
        }
        JsonObject res = root.getAsJsonObject("result");
        long id = getLong(res, "id", 0L);
        boolean isBot = getBool(res, "is_bot", false);
        if (id <= 0L || !isBot) {
            return null;
        }
        String username = getStr(res, "username");
        String firstName = getStr(res, "first_name");
        return new BotApiUserInfo(id, username, firstName, true);
    }

    @Nullable
    public static BotApiMemberInfo parseBotApiGetChatMemberResponse(@Nullable String rawJson) {
        JsonObject root = parseJsonObject(rawJson);
        if (root == null || !getBool(root, "ok", false) || !root.has("result") || !root.get("result").isJsonObject()) {
            return null;
        }
        JsonObject res = root.getAsJsonObject("result");
        String status = getStr(res, "status").trim().toLowerCase(Locale.ROOT);
        if ("creator".equals(status)) {
            return new BotApiMemberInfo(status, true, true, true);
        }
        if ("administrator".equals(status)) {
            boolean canPost = getBool(res, "can_post_messages", false);
            boolean canEdit = getBool(res, "can_edit_messages", false);
            return new BotApiMemberInfo(status, true, canPost, canEdit);
        }
        return new BotApiMemberInfo(status, false, false, false);
    }

    @NonNull
    public static String redactBotTokensInText(@Nullable String rawText, @Nullable String explicitToken) {
        if (rawText == null || rawText.isEmpty()) {
            return "";
        }
        String sanitized = rawText;
        if (explicitToken != null && !explicitToken.isEmpty() && sanitized.contains(explicitToken)) {
            sanitized = sanitized.replace(explicitToken, "[REDACTED]");
        }
        sanitized = BOT_URL_SECRET_PATTERN.matcher(sanitized).replaceAll("bot[REDACTED]");
        sanitized = BOT_TOKEN_INLINE_PATTERN.matcher(sanitized).replaceAll("[REDACTED]");
        return sanitized;
    }

    public static boolean isLoopbackAddress(@Nullable String host) {
        if (host == null) {
            return false;
        }
        String h = host.trim().toLowerCase(Locale.ROOT);
        return "127.0.0.1".equals(h)
                || h.startsWith("127.")
                || "localhost".equals(h)
                || "::1".equals(h)
                || "[::1]".equals(h);
    }

    @NonNull
    public static List<InetAddress> orderAddressesIpv4First(@Nullable List<InetAddress> addresses) {
        if (addresses == null || addresses.isEmpty()) {
            return new ArrayList<>();
        }
        LinkedHashSet<InetAddress> ipv4 = new LinkedHashSet<>();
        LinkedHashSet<InetAddress> others = new LinkedHashSet<>();
        for (int i = 0; i < addresses.size(); i++) {
            InetAddress addr = addresses.get(i);
            if (addr == null) {
                continue;
            }
            if (addr instanceof Inet4Address) {
                ipv4.add(addr);
            } else {
                others.add(addr);
            }
        }
        ArrayList<InetAddress> ordered = new ArrayList<>(ipv4.size() + others.size());
        ordered.addAll(ipv4);
        ordered.addAll(others);
        return ordered;
    }

    private static boolean getBool(JsonObject o, String key, boolean def) {
        try {
            return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsBoolean() : def;
        } catch (Throwable ignored) {
            return def;
        }
    }
}
