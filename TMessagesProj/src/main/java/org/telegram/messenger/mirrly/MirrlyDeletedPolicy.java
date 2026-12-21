package org.telegram.messenger.mirrly;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.MessageObject;

/**
 * Pure filtering, retention, undownloaded-media, reply-sanitization, and pagination policies
 * for MirrlyGram deleted-message interception and archive rendering.
 */
public final class MirrlyDeletedPolicy {

    public static final String MEDIA_MISSING_PREFIX = "missing:";
    public static final int DEFAULT_PAGE_SIZE = 60;

    public enum UndownloadedAction {
        KEEP_MEDIA,
        SKIP_MESSAGE,
        KEEP_TEXT_ONLY_MISSING_MEDIA
    }

    private MirrlyDeletedPolicy() {
    }

    /**
     * Returns true when a message is still sending, failed to send, or is an unacknowledged
     * local message in a non-secret dialog, so cancelling/deleting it must never archive it.
     */
    public static boolean isUnsentOrPendingSend(int msgId, int sendState, boolean isEncryptedDialog) {
        if (sendState == MessageObject.MESSAGE_SEND_STATE_SENDING
                || sendState == MessageObject.MESSAGE_SEND_STATE_SEND_ERROR) {
            return true;
        }
        return msgId == 0 || (!isEncryptedDialog && msgId < 0);
    }

    /**
     * Returns true when the given media kind requires a local file download from Telegram servers
     * (photos, videos, round videos, voice/audio notes, files, stickers, GIFs).
     */
    public static boolean requiresExternalDownload(@Nullable String mediaKind) {
        if (mediaKind == null || mediaKind.isEmpty() || isMissingMediaKind(mediaKind)) {
            return false;
        }
        switch (mediaKind) {
            case MirrlyDeletedStorage.MEDIA_PHOTO:
            case MirrlyDeletedStorage.MEDIA_VIDEO:
            case MirrlyDeletedStorage.MEDIA_ROUND:
            case MirrlyDeletedStorage.MEDIA_VOICE:
            case MirrlyDeletedStorage.MEDIA_AUDIO:
            case MirrlyDeletedStorage.MEDIA_DOCUMENT:
            case MirrlyDeletedStorage.MEDIA_STICKER:
            case MirrlyDeletedStorage.MEDIA_GIF:
                return true;
            default:
                return false;
        }
    }

    public static boolean isMissingMediaKind(@Nullable String mediaKind) {
        return mediaKind != null && mediaKind.startsWith(MEDIA_MISSING_PREFIX);
    }

    @NonNull
    public static String toMissingMediaKind(@Nullable String origKind) {
        if (origKind == null || origKind.isEmpty()) {
            return MEDIA_MISSING_PREFIX;
        }
        if (isMissingMediaKind(origKind)) {
            return origKind;
        }
        return MEDIA_MISSING_PREFIX + origKind;
    }

    @NonNull
    public static String extractOrigKindFromMissing(@Nullable String mediaKind) {
        if (!isMissingMediaKind(mediaKind)) {
            return "";
        }
        return mediaKind.substring(MEDIA_MISSING_PREFIX.length());
    }

    /**
     * Determines what to do when a deleted message contains downloadable media:
     * keep media if cached locally; otherwise keep text only with missing-media note
     * if caption/text exists, or discard completely when no text is attached.
     */
    @NonNull
    public static UndownloadedAction resolveUndownloadedAction(
            @Nullable String mediaKind,
            boolean hasLocalMedia,
            @Nullable String text
    ) {
        if (!requiresExternalDownload(mediaKind) || hasLocalMedia) {
            return UndownloadedAction.KEEP_MEDIA;
        }
        if (text != null && !text.trim().isEmpty()) {
            return UndownloadedAction.KEEP_TEXT_ONLY_MISSING_MEDIA;
        }
        return UndownloadedAction.SKIP_MESSAGE;
    }

    /**
     * Returns true when an archived message has reply metadata that cannot be resolved
     * locally and has no preserved quote or sender header, avoiding broken spinners.
     */
    public static boolean shouldStripUnresolvedReply(
            boolean hasResolvedReplyObject,
            boolean hasQuoteText,
            boolean hasReplyFrom
    ) {
        return !hasResolvedReplyObject && !hasQuoteText && !hasReplyFrom;
    }

    public static int clampPageSize(int requested) {
        return requested > 0 ? Math.min(requested, 1000) : DEFAULT_PAGE_SIZE;
    }

    public static int computeNextOffset(int currentOffset, int fetchedCount) {
        return Math.max(0, currentOffset) + Math.max(0, fetchedCount);
    }

    public static int computeRefreshLimit(int loadedRecordCount) {
        return Math.max(DEFAULT_PAGE_SIZE, clampPageSize(loadedRecordCount));
    }
}
