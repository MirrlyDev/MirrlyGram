package org.telegram.messenger.mirrly;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.webkit.MimeTypeMap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.secretmedia.EncryptedFileInputStream;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-account persistent archive and interceptor state for deleted, temporary, and one-time messages.
 * Stores serialized TLRPC payloads in a dedicated SQLite WAL database and rescues media files
 * (including encrypted view-once/TTL caches) into {@code MirrlyGram/saved attachments}.
 */
public final class MirrlyDeletedStorage {

    public static final int FILTER_ALL = 0;
    public static final int FILTER_TEXT = 1;
    public static final int FILTER_MEDIA = 2;
    public static final int FILTER_VOICE_ROUND = 3;
    public static final int FILTER_FILES = 4;
    public static final int FILTER_EPHEMERAL = 5;
    public static final int FILTER_BY_ME = 6;

    public static final String MEDIA_NONE = "";
    public static final String MEDIA_PHOTO = "photo";
    public static final String MEDIA_VIDEO = "video";
    public static final String MEDIA_ROUND = "round";
    public static final String MEDIA_VOICE = "voice";
    public static final String MEDIA_AUDIO = "audio";
    public static final String MEDIA_DOCUMENT = "document";
    public static final String MEDIA_STICKER = "sticker";
    public static final String MEDIA_GIF = "gif";
    public static final String MEDIA_GEO = "geo";
    public static final String MEDIA_CONTACT = "contact";
    public static final String MEDIA_POLL = "poll";
    public static final String MEDIA_MISSING_PREFIX = MirrlyDeletedPolicy.MEDIA_MISSING_PREFIX;

    private static final String TABLE_DELETED = "deleted_messages";
    private static final int DB_VERSION = 2;
    private static final int MAX_CACHED_KEYS = 50000;

    private static final AtomicBoolean NOTIFY_SCHEDULED = new AtomicBoolean(false);
    private static final Runnable NOTIFY_RUNNABLE = () -> {
        NOTIFY_SCHEDULED.set(false);
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyDeletedDidUpdate);
    };

    private static final MirrlyDeletedStorage[] INSTANCES = new MirrlyDeletedStorage[UserConfig.MAX_ACCOUNT_COUNT];

    public static MirrlyDeletedStorage getInstance(int account) {
        int safeAccount = account >= 0 && account < INSTANCES.length ? account : 0;
        MirrlyDeletedStorage local = INSTANCES[safeAccount];
        if (local == null) {
            synchronized (MirrlyDeletedStorage.class) {
                local = INSTANCES[safeAccount];
                if (local == null) {
                    local = new MirrlyDeletedStorage(safeAccount);
                    INSTANCES[safeAccount] = local;
                }
            }
        }
        return local;
    }

    public static final class DeletedRecord {
        public final String uid;
        public final long dialogId;
        public final int msgId;
        public final long groupedId;
        public final long senderId;
        public final String peerTitle;
        public final String senderName;
        public final String text;
        public final int sendDate;
        public final int deletedAt;
        public final boolean deletedByMe;
        public final boolean ephemeral;
        public final String mediaKind;
        public final String fileName;
        public final String mimeType;
        public final int mediaDuration;
        public final long mediaSize;
        public final int mediaWidth;
        public final int mediaHeight;
        public final String localMediaPath;
        public final String localThumbPath;
        public final byte[] msgTlBlob;

        public DeletedRecord(
                String uid,
                long dialogId,
                int msgId,
                long groupedId,
                long senderId,
                String peerTitle,
                String senderName,
                String text,
                int sendDate,
                int deletedAt,
                boolean deletedByMe,
                boolean ephemeral,
                String mediaKind,
                String fileName,
                String mimeType,
                int mediaDuration,
                long mediaSize,
                int mediaWidth,
                int mediaHeight,
                String localMediaPath,
                String localThumbPath,
                byte[] msgTlBlob
        ) {
            this.uid = uid;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.groupedId = groupedId;
            this.senderId = senderId;
            this.peerTitle = peerTitle != null ? peerTitle : "";
            this.senderName = senderName != null ? senderName : "";
            this.text = text != null ? text : "";
            this.sendDate = sendDate;
            this.deletedAt = deletedAt;
            this.deletedByMe = deletedByMe;
            this.ephemeral = ephemeral;
            this.mediaKind = mediaKind != null ? mediaKind : MEDIA_NONE;
            this.fileName = fileName != null ? fileName : "";
            this.mimeType = mimeType != null ? mimeType : "";
            this.mediaDuration = Math.max(0, mediaDuration);
            this.mediaSize = Math.max(0L, mediaSize);
            this.mediaWidth = Math.max(0, mediaWidth);
            this.mediaHeight = Math.max(0, mediaHeight);
            this.localMediaPath = localMediaPath != null ? localMediaPath : "";
            this.localThumbPath = localThumbPath != null ? localThumbPath : "";
            this.msgTlBlob = msgTlBlob;
        }

        public boolean isMissingMedia() {
            return MirrlyDeletedPolicy.isMissingMediaKind(mediaKind);
        }

        public boolean hasMedia() {
            return !TextUtils.isEmpty(mediaKind) && !isMissingMedia();
        }

        public boolean hasLocalFile() {
            if (TextUtils.isEmpty(localMediaPath)) {
                return false;
            }
            File f = new File(localMediaPath);
            return f.exists() && f.length() > 0;
        }

        public boolean isVisualMediaFilterGroup() {
            return MEDIA_PHOTO.equals(mediaKind)
                    || MEDIA_VIDEO.equals(mediaKind)
                    || MEDIA_STICKER.equals(mediaKind)
                    || MEDIA_GIF.equals(mediaKind)
                    || MEDIA_GEO.equals(mediaKind)
                    || MEDIA_CONTACT.equals(mediaKind)
                    || MEDIA_POLL.equals(mediaKind);
        }

        public boolean isVoiceRoundFilterGroup() {
            return MEDIA_VOICE.equals(mediaKind) || MEDIA_ROUND.equals(mediaKind);
        }

        public boolean isFilesFilterGroup() {
            return MEDIA_DOCUMENT.equals(mediaKind) || MEDIA_AUDIO.equals(mediaKind);
        }

        @Nullable
        public TLRPC.Message decodeMessage(int account) {
            if (msgTlBlob == null || msgTlBlob.length == 0) {
                return null;
            }
            SerializedData data = null;
            try {
                data = new SerializedData(msgTlBlob);
                int constructor = data.readInt32(false);
                TLRPC.Message msg = TLRPC.Message.TLdeserialize(data, constructor, false);
                if (msg != null) {
                    msg.dialog_id = dialogId;
                    msg.id = msgId;
                    if (msg.date == 0) {
                        msg.date = sendDate;
                    }
                    msg.mirrlyDeleted = true;
                    msg.mirrlyDeletedAt = deletedAt;
                    msg.mirrlyDeletedByMe = deletedByMe;
                    msg.ttl = 0;
                    msg.destroyTime = 0;
                    msg.destroyTimeMillis = 0;
                    msg.noforwards = false;
                    if (isMissingMedia()) {
                        msg.media = new TLRPC.TL_messageMediaEmpty();
                        msg.flags &= ~TLRPC.MESSAGE_FLAG_HAS_MEDIA;
                        msg.grouped_id = 0;
                        msg.flags &= ~131072;
                        msg.attachPath = "";
                        msg.mirrlySavedAttachPath = "";
                        msg.mirrlyMediaMissingKind = MirrlyDeletedPolicy.extractOrigKindFromMissing(mediaKind);
                    } else {
                        if (msg.media != null) {
                            msg.media.ttl_seconds = 0;
                        }
                        ensurePlayableMedia(
                                account,
                                msg,
                                localMediaPath,
                                localThumbPath,
                                mediaKind,
                                mimeType,
                                fileName,
                                mediaWidth,
                                mediaHeight,
                                mediaDuration,
                                mediaSize,
                                false
                        );
                    }
                }
                return msg;
            } catch (Throwable t) {
                FileLog.e(t);
                return null;
            } finally {
                if (data != null) {
                    data.cleanup();
                }
            }
        }
    }

    public static final class DeletedMeta {
        public final long dialogId;
        public final int msgId;
        public final int deletedAt;
        public final boolean deletedByMe;
        public final String localMediaPath;

        public DeletedMeta(long dialogId, int msgId, int deletedAt, boolean deletedByMe, @Nullable String localMediaPath) {
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.deletedAt = deletedAt;
            this.deletedByMe = deletedByMe;
            this.localMediaPath = localMediaPath != null ? localMediaPath : "";
        }
    }

    public static final class CaptureItem {
        public final TLRPC.Message message;
        public final long fallbackDialogId;
        public final boolean deletedByMe;
        public final boolean forceEphemeral;

        public CaptureItem(@NonNull TLRPC.Message message, long fallbackDialogId, boolean deletedByMe, boolean forceEphemeral) {
            this.message = message;
            this.fallbackDialogId = fallbackDialogId;
            this.deletedByMe = deletedByMe;
            this.forceEphemeral = forceEphemeral;
        }
    }

    private final int currentAccount;
    private final Object dbLock = new Object();
    private final ConcurrentHashMap<String, DeletedMeta> deletedIndex = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, AtomicInteger> dialogCounts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> precachedMediaPaths = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, byte[]> precachedMediaBlobs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Boolean> forcePhysicalDeleteKeys = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Boolean> pendingByMeKeepKeys = new ConcurrentHashMap<>();
    private final AtomicInteger totalCount = new AtomicInteger(0);
    private static final Set<String> EXPORTED_PUBLIC_KEYS = Collections.newSetFromMap(new ConcurrentHashMap<>());

    @Nullable
    private DbHelper dbHelper;
    private volatile boolean warmedUp = false;
    private volatile boolean warmupQueued = false;
    private final AtomicBoolean legacySanitizeStarted = new AtomicBoolean(false);

    private MirrlyDeletedStorage(int account) {
        this.currentAccount = account;
    }

    private void adjustDialogCountLocked(long dialogId, int delta) {
        if (dialogId == 0 || delta == 0) {
            return;
        }
        AtomicInteger counter = dialogCounts.get(dialogId);
        if (counter == null) {
            if (delta <= 0) {
                return;
            }
            counter = new AtomicInteger(0);
            dialogCounts.put(dialogId, counter);
        }
        int next = counter.updateAndGet(v -> Math.max(0, v + delta));
        if (next <= 0) {
            dialogCounts.remove(dialogId);
        }
    }

    private static final class DbHelper extends SQLiteOpenHelper {
        DbHelper(Context context, int account) {
            super(context, "mirrly_deleted_" + account + ".db", null, DB_VERSION);
            setWriteAheadLoggingEnabled(true);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_DELETED + " ("
                    + "uid TEXT PRIMARY KEY,"
                    + "dialog_id INTEGER NOT NULL,"
                    + "msg_id INTEGER NOT NULL,"
                    + "grouped_id INTEGER NOT NULL DEFAULT 0,"
                    + "sender_id INTEGER NOT NULL DEFAULT 0,"
                    + "peer_title TEXT,"
                    + "sender_name TEXT,"
                    + "msg_text TEXT,"
                    + "send_date INTEGER NOT NULL DEFAULT 0,"
                    + "deleted_at INTEGER NOT NULL DEFAULT 0,"
                    + "deleted_by_me INTEGER NOT NULL DEFAULT 0,"
                    + "is_ephemeral INTEGER NOT NULL DEFAULT 0,"
                    + "media_kind TEXT,"
                    + "file_name TEXT,"
                    + "mime_type TEXT,"
                    + "media_duration INTEGER NOT NULL DEFAULT 0,"
                    + "media_size INTEGER NOT NULL DEFAULT 0,"
                    + "media_w INTEGER NOT NULL DEFAULT 0,"
                    + "media_h INTEGER NOT NULL DEFAULT 0,"
                    + "local_media_path TEXT,"
                    + "local_thumb_path TEXT,"
                    + "msg_tl_blob BLOB"
                    + ")");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_deleted_at ON " + TABLE_DELETED + " (deleted_at DESC, msg_id DESC)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_dialog_msg ON " + TABLE_DELETED + " (dialog_id, msg_id)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_dialog_date_msg ON " + TABLE_DELETED + " (dialog_id, send_date DESC, msg_id DESC)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            onCreate(db);
        }
    }

    @Nullable
    private SQLiteDatabase getDbLocked(boolean writable) {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return null;
        }
        if (dbHelper == null) {
            dbHelper = new DbHelper(ctx, currentAccount);
        }
        try {
            return writable ? dbHelper.getWritableDatabase() : dbHelper.getReadableDatabase();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    public static void warmupAllAccountsAsync() {
        for (int i = 0; i < UserConfig.MAX_ACCOUNT_COUNT; i++) {
            if (UserConfig.getInstance(i).isClientActivated()) {
                getInstance(i).warmupAsync();
            }
        }
        MirrlyDeletedChatsStorage.warmupAllAccountsAsync();
    }

    public void warmupAsync() {
        if (warmedUp || warmupQueued || ApplicationLoader.applicationContext == null) {
            return;
        }
        warmupQueued = true;
        Utilities.globalQueue.postRunnable(() -> {
            boolean wasWarmed = warmedUp;
            ensureLoaded();
            sanitizeLegacyUndownloadedRecordsAsync();
            syncExistingAttachmentsToPublicDownloadsAsync();
            if (!wasWarmed && warmedUp && totalCount.get() > 0) {
                notifyDeletedUpdated();
            }
        });
    }

    private void ensureLoaded() {
        if (warmedUp) {
            return;
        }
        synchronized (dbLock) {
            if (warmedUp) {
                return;
            }
            SQLiteDatabase db = getDbLocked(false);
            if (db == null) {
                return;
            }
            try (Cursor c = db.rawQuery(
                    "SELECT uid, dialog_id, msg_id, deleted_at, deleted_by_me, local_media_path FROM " + TABLE_DELETED + " ORDER BY deleted_at DESC LIMIT " + MAX_CACHED_KEYS,
                    null
            )) {
                while (c.moveToNext()) {
                    String uid = c.getString(0);
                    if (!TextUtils.isEmpty(uid)) {
                        deletedIndex.put(uid, new DeletedMeta(
                                c.getLong(1),
                                c.getInt(2),
                                c.getInt(3),
                                c.getInt(4) != 0,
                                c.getString(5)
                        ));
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
            int count = 0;
            dialogCounts.clear();
            try (Cursor c2 = db.rawQuery("SELECT dialog_id, COUNT(*) FROM " + TABLE_DELETED + " GROUP BY dialog_id", null)) {
                while (c2.moveToNext()) {
                    long did = c2.getLong(0);
                    int dc = c2.getInt(1);
                    if (did != 0 && dc > 0) {
                        dialogCounts.put(did, new AtomicInteger(dc));
                    }
                    count += Math.max(0, dc);
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
            totalCount.set(count);
            warmedUp = true;
        }
    }

    public static String buildUid(long dialogId, int msgId) {
        return dialogId + "_" + msgId;
    }

    public int getCount() {
        if (!warmedUp) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                warmupAsync();
                return totalCount.get();
            }
            ensureLoaded();
        }
        return totalCount.get();
    }

    public boolean hasDeletedRecord(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return false;
        }
        if (!warmedUp) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                warmupAsync();
                return deletedIndex.containsKey(buildUid(dialogId, msgId));
            }
            ensureLoaded();
        }
        return deletedIndex.containsKey(buildUid(dialogId, msgId));
    }

    @Nullable
    public DeletedMeta getDeletedMeta(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return null;
        }
        if (!warmedUp) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                warmupAsync();
                return deletedIndex.get(buildUid(dialogId, msgId));
            }
            ensureLoaded();
        }
        return deletedIndex.get(buildUid(dialogId, msgId));
    }

    @Nullable
    public DeletedRecord getRecordByUid(@Nullable String uid) {
        if (TextUtils.isEmpty(uid)) {
            return null;
        }
        ensureLoaded();
        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(false);
            if (db == null) {
                return null;
            }
            try (Cursor c = db.rawQuery(
                    "SELECT uid, dialog_id, msg_id, grouped_id, sender_id, peer_title, sender_name, msg_text, send_date, deleted_at, deleted_by_me, is_ephemeral, media_kind, file_name, mime_type, media_duration, media_size, media_w, media_h, local_media_path, local_thumb_path, msg_tl_blob FROM " + TABLE_DELETED + " WHERE uid = ? LIMIT 1",
                    new String[]{uid}
            )) {
                if (c.moveToFirst()) {
                    return readRecordFromCursor(c);
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        return null;
    }

    /**
     * Restores {@code mirrlyDeleted} metadata onto an incoming or reloaded {@link TLRPC.Message}
     * if it is already recorded in the deleted archive and not pending physical deletion.
     * Also restores live media payload if Telegram server replaced an expired TTL/view-once
     * attachment with {@code TL_photoEmpty} / {@code TL_documentEmpty} / {@code TL_messageMediaEmpty}.
     */
    /**
     * Returns true when a message is still sending, failed to send, or is an unacknowledged
     * local message in a non-secret dialog, so deleting/cancelling it must never archive it.
     */
    public static boolean isUnsentOrPendingSendMessage(@Nullable TLRPC.Message message, long fallbackDialogId) {
        if (message == null) {
            return true;
        }
        long did = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
        if (did == 0) {
            did = fallbackDialogId;
        }
        boolean isSecret = did != 0 ? DialogObject.isEncryptedDialog(did) : (message instanceof TLRPC.TL_message_secret);
        return MirrlyDeletedPolicy.isUnsentOrPendingSend(message.id, message.send_state, isSecret);
    }

    public static boolean requiresExternalDownload(@Nullable String mediaKind) {
        return MirrlyDeletedPolicy.requiresExternalDownload(mediaKind);
    }

    public static boolean requiresExternalDownload(@Nullable TLRPC.Message message) {
        if (message == null) {
            return false;
        }
        return requiresExternalDownload(resolveMediaKind(message));
    }

    public static boolean hasTrimmedText(@Nullable TLRPC.Message message) {
        return message != null && message.message != null && !message.message.trim().isEmpty();
    }

    @NonNull
    public static String formatMissingMediaBanner(@Nullable String origKind) {
        String label = resolveLocalizedMediaKindLabel(origKind);
        if (!TextUtils.isEmpty(label)) {
            return LocaleController.formatString(R.string.MirrlyMediaNotDownloadedFormat, label);
        }
        return LocaleController.getString(R.string.MirrlyMediaNotDownloadedGeneric);
    }

    @NonNull
    private static String resolveLocalizedMediaKindLabel(@Nullable String origKind) {
        if (origKind == null || origKind.isEmpty()) {
            return "";
        }
        switch (origKind) {
            case MEDIA_PHOTO:
                return LocaleController.getString(R.string.MirrlyMediaKindPhoto);
            case MEDIA_VIDEO:
                return LocaleController.getString(R.string.MirrlyMediaKindVideo);
            case MEDIA_ROUND:
                return LocaleController.getString(R.string.MirrlyMediaKindRound);
            case MEDIA_VOICE:
                return LocaleController.getString(R.string.MirrlyMediaKindVoice);
            case MEDIA_AUDIO:
                return LocaleController.getString(R.string.MirrlyMediaKindAudio);
            case MEDIA_DOCUMENT:
                return LocaleController.getString(R.string.MirrlyMediaKindFile);
            case MEDIA_STICKER:
                return LocaleController.getString(R.string.MirrlyMediaKindSticker);
            case MEDIA_GIF:
                return LocaleController.getString(R.string.MirrlyMediaKindGif);
            default:
                return "";
        }
    }

    public boolean hasFastLocalMedia(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return false;
        }
        String uid = buildUid(dialogId, msgId);
        String precached = precachedMediaPaths.get(uid);
        if (!TextUtils.isEmpty(precached)) {
            return true;
        }
        DeletedMeta meta = deletedIndex.get(uid);
        return meta != null && !TextUtils.isEmpty(meta.localMediaPath);
    }

    /**
     * Fast UI/Stage check used when a message is deleted in live chat: returns true if the
     * message carries external media with no local copy and no caption text (should be purged).
     */
    public boolean shouldDiscardEmptyUndownloadedOnDelete(@Nullable MessageObject obj, long fallbackDialogId) {
        if (obj == null || obj.messageOwner == null) {
            return false;
        }
        TLRPC.Message msg = obj.messageOwner;
        if (isUnsentOrPendingSendMessage(msg, fallbackDialogId)) {
            return true;
        }
        String kind = resolveMediaKind(msg);
        if (!requiresExternalDownload(kind)) {
            return false;
        }
        if (hasKnownLocalFileFast(obj, fallbackDialogId)) {
            return false;
        }
        return !hasTrimmedText(msg);
    }

    /**
     * Fast UI/Stage helper: when an undownloaded media message WITH caption text is deleted,
     * returns the original media kind so the live chat bubble converts cleanly to a missing-media notice.
     */
    @Nullable
    public String resolveMissingMediaKindIfTextOnlyOnDelete(@Nullable MessageObject obj, long fallbackDialogId) {
        if (obj == null || obj.messageOwner == null) {
            return null;
        }
        TLRPC.Message msg = obj.messageOwner;
        String kind = resolveMediaKind(msg);
        if (!requiresExternalDownload(kind) || !hasTrimmedText(msg)) {
            return null;
        }
        if (hasKnownLocalFileFast(obj, fallbackDialogId)) {
            return null;
        }
        return kind;
    }

    private boolean hasKnownLocalFileFast(@NonNull MessageObject obj, long fallbackDialogId) {
        if (obj.mediaExists || obj.attachPathExists || obj.hasLocalSavedAttachFile()) {
            return true;
        }
        long did = obj.getDialogId() != 0 ? obj.getDialogId() : fallbackDialogId;
        if (did != 0 && hasFastLocalMedia(did, obj.getId())) {
            return true;
        }
        File f = FileLoader.getInstance(currentAccount).getPathToMessage(obj.messageOwner, true);
        if (f != null && f.exists() && f.length() > 0 && !isTempDownloadFile(f)) {
            return true;
        }
        File fc = FileLoader.getInstance(currentAccount).getPathToMessage(obj.messageOwner, true, true);
        return fc != null && fc.exists() && fc.length() > 0 && !isTempDownloadFile(fc);
    }

    public static boolean isTempDownloadFile(@Nullable File file) {
        if (file == null) {
            return false;
        }
        String n = file.getName().toLowerCase(Locale.ROOT);
        return n.endsWith(".temp") || n.endsWith(".preload") || n.endsWith(".part");
    }

    public static void cancelActiveDownloadIfNeeded(int account, @NonNull TLRPC.Message message) {
        try {
            TLRPC.Document doc = MessageObject.getDocument(message);
            if (doc != null && !(doc instanceof TLRPC.TL_documentEmpty)) {
                FileLoader.getInstance(account).cancelLoadFile(doc, true);
            }
            TLRPC.Photo photo = MessageObject.getPhoto(message);
            if (photo != null && photo.sizes != null) {
                for (int i = 0; i < photo.sizes.size(); i++) {
                    TLRPC.PhotoSize sz = photo.sizes.get(i);
                    if (sz != null && !(sz instanceof TLRPC.TL_photoStrippedSize)) {
                        FileLoader.getInstance(account).cancelLoadFile(sz);
                    }
                }
            }
        } catch (Throwable ignore) {
        }
    }

    public boolean restoreDeletedFlagsIfKnown(@Nullable TLRPC.Message message, long fallbackDialogId) {
        if (message == null) {
            return false;
        }
        long did = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
        if (did == 0) {
            did = fallbackDialogId;
        }
        if (did == 0 || message.id == 0 || peekForcePhysicalDelete(did, message.id)) {
            return false;
        }
        DeletedMeta meta = getDeletedMeta(did, message.id);
        if (meta == null) {
            return false;
        }
        message.mirrlyDeleted = true;
        if (message.mirrlyDeletedAt == 0) {
            message.mirrlyDeletedAt = meta.deletedAt != 0 ? meta.deletedAt : (int) (System.currentTimeMillis() / 1000L);
        }
        if (meta.deletedByMe) {
            message.mirrlyDeletedByMe = true;
        }
        message.ttl = 0;
        message.destroyTime = 0;
        message.destroyTimeMillis = 0;
        message.noforwards = false;
        if (message.media != null) {
            message.media.ttl_seconds = 0;
        }
        if (!TextUtils.isEmpty(meta.localMediaPath)) {
            message.mirrlySavedAttachPath = meta.localMediaPath;
            message.attachPath = meta.localMediaPath;
        }
        if (isBurnedMediaPlaceholder(message) && Looper.myLooper() != Looper.getMainLooper()) {
            DeletedRecord rec = getRecordByUid(buildUid(did, message.id));
            if (rec != null) {
                TLRPC.Message archived = rec.decodeMessage(currentAccount);
                if (archived != null && archived.media != null && !isBurnedMediaPlaceholder(archived)) {
                    message.media = archived.media;
                    if (!TextUtils.isEmpty(archived.attachPath)) {
                        message.attachPath = archived.attachPath;
                        message.mirrlySavedAttachPath = archived.attachPath;
                    }
                } else if (!TextUtils.isEmpty(rec.localMediaPath)) {
                    ensurePlayableMedia(
                            currentAccount,
                            message,
                            rec.localMediaPath,
                            rec.localThumbPath,
                            rec.mediaKind,
                            rec.mimeType,
                            rec.fileName,
                            rec.mediaWidth,
                            rec.mediaHeight,
                            rec.mediaDuration,
                            rec.mediaSize,
                            false
                    );
                }
            }
        }
        return true;
    }

    /**
     * Returns the {@code MirrlyGram/saved attachments} directory inside app media/files storage
     * with a {@code .nomedia} file so deleted/one-time media stays invisible to system Gallery.
     */
    @NonNull
    public static File getSavedAttachmentsDir() {
        Context ctx = ApplicationLoader.applicationContext;
        File base = null;
        if (ctx != null) {
            base = ctx.getExternalFilesDir(null);
        }
        if (base == null) {
            base = ApplicationLoader.getFilesDirFixed();
        }
        File mirrlyRoot = new File(base, "MirrlyGram");
        if (!mirrlyRoot.exists()) {
            mirrlyRoot.mkdirs();
        }
        File dir = new File(mirrlyRoot, "saved attachments");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        AndroidUtilities.createEmptyFile(new File(dir, ".nomedia"));
        try {
            getPublicSavedAttachmentsDir();
        } catch (Throwable ignore) {
        }
        return dir;
    }

    /**
     * Returns the public {@code Download/MirrlyGram/saved attachments} directory
     * with a {@code .nomedia} file so saved attachments stay invisible to system Gallery,
     * while remaining fully browsable and accessible in standard file managers / Downloads.
     */
    @NonNull
    public static File getPublicSavedAttachmentsDir() {
        File downloadsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File mirrlyDir = new File(downloadsRoot, "MirrlyGram");
        if (!mirrlyDir.exists()) {
            mirrlyDir.mkdirs();
        }
        File targetDir = new File(mirrlyDir, "saved attachments");
        if (!targetDir.exists()) {
            targetDir.mkdirs();
        }
        AndroidUtilities.createEmptyFile(new File(targetDir, ".nomedia"));
        return targetDir;
    }

    private static final long PENDING_INTENT_TTL_MS = 120_000L;
    private final ConcurrentHashMap<String, Long> forcePhysicalDeleteTimestamps = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> pendingByMeKeepTimestamps = new ConcurrentHashMap<>();

    private static void pruneExpiredIntents(@NonNull ConcurrentHashMap<String, Long> map, long nowMs) {
        if (map.size() <= 128) {
            return;
        }
        map.entrySet().removeIf(entry -> entry.getValue() == null || (nowMs - entry.getValue()) >= PENDING_INTENT_TTL_MS);
    }

    private static boolean hasActiveIntent(@NonNull ConcurrentHashMap<String, Long> map, @Nullable ConcurrentHashMap<String, Boolean> legacyMap, String uid) {
        Long ts = map.get(uid);
        if (ts != null) {
            if (System.currentTimeMillis() - ts < PENDING_INTENT_TTL_MS) {
                return true;
            }
            map.remove(uid, ts);
        }
        return legacyMap != null && Boolean.TRUE.equals(legacyMap.get(uid));
    }

    public void markForcePhysicalDelete(long dialogId, int msgId) {
        if (dialogId != 0 && msgId != 0) {
            String uid = buildUid(dialogId, msgId);
            long now = System.currentTimeMillis();
            forcePhysicalDeleteTimestamps.put(uid, now);
            forcePhysicalDeleteKeys.put(uid, Boolean.TRUE);
            pruneExpiredIntents(forcePhysicalDeleteTimestamps, now);
        }
    }

    public boolean peekForcePhysicalDelete(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return false;
        }
        return hasActiveIntent(forcePhysicalDeleteTimestamps, forcePhysicalDeleteKeys, buildUid(dialogId, msgId));
    }

    public boolean consumeForcePhysicalDelete(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return false;
        }
        String uid = buildUid(dialogId, msgId);
        // Keep timestamped intent active across UI and storageQueue threads to prevent race conditions.
        forcePhysicalDeleteKeys.remove(uid);
        return hasActiveIntent(forcePhysicalDeleteTimestamps, null, uid);
    }

    public void markPendingLocalDeleteAsKeepByMe(long dialogId, int msgId) {
        if (dialogId != 0 && msgId != 0) {
            String uid = buildUid(dialogId, msgId);
            long now = System.currentTimeMillis();
            pendingByMeKeepTimestamps.put(uid, now);
            pendingByMeKeepKeys.put(uid, Boolean.TRUE);
            pruneExpiredIntents(pendingByMeKeepTimestamps, now);
        }
    }

    public boolean peekPendingKeepByMe(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return false;
        }
        return hasActiveIntent(pendingByMeKeepTimestamps, pendingByMeKeepKeys, buildUid(dialogId, msgId));
    }

    public boolean consumePendingKeepByMe(long dialogId, int msgId) {
        if (dialogId == 0 || msgId == 0) {
            return false;
        }
        String uid = buildUid(dialogId, msgId);
        pendingByMeKeepKeys.remove(uid);
        return hasActiveIntent(pendingByMeKeepTimestamps, null, uid);
    }

    private void snapshotLiveMediaIfNeeded(@NonNull TLRPC.Message message, long dialogId) {
        if (dialogId == 0 || message.id == 0 || message.media == null || isBurnedMediaPlaceholder(message)) {
            return;
        }
        String uid = buildUid(dialogId, message.id);
        if (!precachedMediaBlobs.containsKey(uid)) {
            byte[] mediaBlob = serializeTlObject(message.media);
            if (mediaBlob != null && mediaBlob.length > 0) {
                if (precachedMediaBlobs.size() > 4096) {
                    precachedMediaBlobs.clear();
                }
                precachedMediaBlobs.put(uid, mediaBlob);
            }
        }
    }

    @Nullable
    private static TLRPC.MessageMedia deserializeMessageMedia(@Nullable byte[] blob) {
        if (blob == null || blob.length == 0) {
            return null;
        }
        SerializedData data = null;
        try {
            data = new SerializedData(blob);
            int constructor = data.readInt32(false);
            return TLRPC.MessageMedia.TLdeserialize(data, constructor, false);
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        } finally {
            if (data != null) {
                data.cleanup();
            }
        }
    }

    @NonNull
    public String precacheEphemeralMediaSync(@Nullable TLRPC.Message message) {
        if (message == null || !MirrlyConfig.isSaveDeletedMessages() || !isEphemeralOrOnce(message)) {
            return "";
        }
        try {
            long dialogId = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
            if (dialogId == 0 || message.id == 0 || MirrlyConfig.isDialogExcludedFromDeletedMessages(dialogId)) {
                return "";
            }
            snapshotLiveMediaIfNeeded(message, dialogId);
            String uid = buildUid(dialogId, message.id);
            String existing = precachedMediaPaths.get(uid);
            if (!TextUtils.isEmpty(existing) && new File(existing).exists()) {
                return existing;
            }
            String savedPath = rescueMessageMediaFile(message, dialogId, message.id);
            if (!TextUtils.isEmpty(savedPath)) {
                precachedMediaPaths.put(uid, savedPath);
                return savedPath;
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return "";
    }

    public void precacheEphemeralMediaAsync(@Nullable TLRPC.Message message) {
        if (message == null || !MirrlyConfig.isSaveDeletedMessages()) {
            return;
        }
        if (!isEphemeralOrOnce(message)) {
            return;
        }
        long did = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
        if (did != 0 && MirrlyConfig.isDialogExcludedFromDeletedMessages(did)) {
            return;
        }
        if (did != 0 && message.id != 0) {
            snapshotLiveMediaIfNeeded(message, did);
        }
        final TLRPC.Message copy = message;
        Utilities.globalQueue.postRunnable(() -> precacheEphemeralMediaSync(copy));
    }

    public void precacheEphemeralMediaAsync(@Nullable MessageObject messageObject) {
        if (messageObject != null && messageObject.messageOwner != null) {
            precacheEphemeralMediaAsync(messageObject.messageOwner);
        }
    }

    /**
     * Proactively triggers background download of incoming view-once / TTL photos, round videos,
     * videos, and voice notes when {@code saveDeletedMessages} is enabled so the payload is cached
     * and rescued even before the user taps to open it or before the peer deletes it.
     */
    public void triggerEphemeralAutoDownloadIfNeeded(@Nullable TLRPC.Message message) {
        if (message == null || message.out || !MirrlyConfig.isSaveDeletedMessages() || !isEphemeralOrOnce(message)) {
            return;
        }
        if (isBurnedMediaPlaceholder(message)) {
            return;
        }
        final long dialogId = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
        if (dialogId == 0 || message.id == 0 || dialogId == UserConfig.getInstance(currentAccount).getClientUserId() || MirrlyConfig.isDialogExcludedFromDeletedMessages(dialogId)) {
            return;
        }
        snapshotLiveMediaIfNeeded(message, dialogId);
        precacheEphemeralMediaAsync(message);
        AndroidUtilities.runOnUIThread(() -> {
            try {
                if (!MirrlyConfig.isSaveDeletedMessages()) {
                    return;
                }
                String uid = buildUid(dialogId, message.id);
                String alreadySaved = precachedMediaPaths.get(uid);
                if (!TextUtils.isEmpty(alreadySaved) && new File(alreadySaved).exists()) {
                    return;
                }
                MessageObject msgObj = new MessageObject(currentAccount, message, false, false);
                FileLoader fileLoader = FileLoader.getInstance(currentAccount);
                TLRPC.Document doc = MessageObject.getDocument(message);
                if (doc != null && !(doc instanceof TLRPC.TL_documentEmpty)) {
                    int cacheType = (MessageObject.isVideoDocument(doc) || msgObj.isVoiceOnce() || msgObj.isRoundOnce())
                            && msgObj.shouldEncryptPhotoOrVideo() ? 2 : 0;
                    fileLoader.loadFile(doc, msgObj, FileLoader.PRIORITY_NORMAL_UP, cacheType);
                    return;
                }
                TLRPC.Photo photo = MessageObject.getPhoto(message);
                if (photo != null && !(photo instanceof TLRPC.TL_photoEmpty) && photo.sizes != null && !photo.sizes.isEmpty()) {
                    TLRPC.PhotoSize fullSize = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true);
                    if (fullSize != null) {
                        int cacheType = (msgObj.shouldEncryptPhotoOrVideo() || (message.media != null && message.media.ttl_seconds != 0)) ? 2 : 1;
                        fileLoader.loadFile(ImageLocation.getForPhoto(fullSize, photo), msgObj, null, FileLoader.PRIORITY_NORMAL_UP, cacheType);
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private static final class PreparedCaptureRow {
        final String uid;
        final long dialogId;
        final int msgId;
        final int deletedAt;
        final boolean deletedByMe;
        final String localMediaPath;
        final ContentValues cv;
        final long estBytes;

        PreparedCaptureRow(
                String uid,
                long dialogId,
                int msgId,
                int deletedAt,
                boolean deletedByMe,
                String localMediaPath,
                ContentValues cv,
                long estBytes
        ) {
            this.uid = uid;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.deletedAt = deletedAt;
            this.deletedByMe = deletedByMe;
            this.localMediaPath = localMediaPath;
            this.cv = cv;
            this.estBytes = estBytes;
        }
    }

    /**
     * Synchronously archives a message on the caller background thread before Telegram destroys
     * the local cache file or deletes/empties the row from {@code messages_v2}.
     * Mutates {@code message} with {@code mirrlyDeleted} metadata and restored {@code attachPath}.
     */
    public boolean captureDeletedMessageSync(@Nullable TLRPC.Message message, long fallbackDialogId, boolean deletedByMe, boolean forceEphemeral) {
        if (message == null || !MirrlyConfig.isSaveDeletedMessages()) {
            return false;
        }
        long did = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
        if (did == 0) {
            did = fallbackDialogId;
        }
        if (did != 0 && MirrlyConfig.isDialogExcludedFromDeletedMessages(did)) {
            return false;
        }
        return captureDeletedMessagesBatchSync(
                Collections.singletonList(new CaptureItem(message, fallbackDialogId, deletedByMe, forceEphemeral))
        ) > 0;
    }

    /**
     * Archives a batch of deleted messages inside a single non-exclusive WAL transaction,
     * caching peer/sender metadata and emitting a single coalesced UI notification.
     */
    public int captureDeletedMessagesBatchSync(@Nullable List<CaptureItem> batch) {
        return captureDeletedMessagesBatchSync(batch, null);
    }

    /**
     * Archives a batch of deleted messages inside a single non-exclusive WAL transaction,
     * caching peer/sender metadata and emitting a single coalesced UI notification.
     * Any archived or retained UIDs are optionally recorded in {@code outRetainedUids}.
     */
    public int captureDeletedMessagesBatchSync(@Nullable List<CaptureItem> batch, @Nullable Set<String> outRetainedUids) {
        if (batch == null || batch.isEmpty() || !MirrlyConfig.isSaveDeletedMessages()) {
            return 0;
        }
        ensureLoaded();
        final int baseDeletedAt = (int) (System.currentTimeMillis() / 1000L);
        final Map<Long, String> peerTitleCache = new HashMap<>();
        final Map<Long, String> senderNameCache = new HashMap<>();
        final ArrayList<PreparedCaptureRow> prepared = new ArrayList<>(batch.size());
        final ArrayList<String> uidsToPurge = new ArrayList<>();

        for (int i = 0, n = batch.size(); i < n; i++) {
            CaptureItem item = batch.get(i);
            if (item == null || item.message == null) {
                continue;
            }
            TLRPC.Message message = item.message;
            if (message instanceof TLRPC.TL_messageService && !(message.action instanceof TLRPC.TL_messageActionPhoneCall)) {
                continue;
            }
            long dialogId = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
            if (dialogId == 0) {
                dialogId = item.fallbackDialogId;
            }
            if (dialogId == 0 || message.id == 0 || MirrlyConfig.isDialogExcludedFromDeletedMessages(dialogId)) {
                continue;
            }

            String uid = buildUid(dialogId, message.id);
            if (isUnsentOrPendingSendMessage(message, dialogId)) {
                cancelActiveDownloadIfNeeded(currentAccount, message);
                precachedMediaPaths.remove(uid);
                precachedMediaBlobs.remove(uid);
                if (deletedIndex.containsKey(uid)) {
                    uidsToPurge.add(uid);
                }
                continue;
            }
            DeletedRecord existingRec = deletedIndex.containsKey(uid) ? getRecordByUid(uid) : null;

            if (isBurnedMediaPlaceholder(message)) {
                byte[] snapBlob = precachedMediaBlobs.get(uid);
                TLRPC.MessageMedia snapMedia = deserializeMessageMedia(snapBlob);
                if (snapMedia != null) {
                    message.media = snapMedia;
                    message.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA;
                } else if (existingRec != null) {
                    TLRPC.Message existingDecoded = existingRec.decodeMessage(currentAccount);
                    if (existingDecoded != null && existingDecoded.media != null && !isBurnedMediaPlaceholder(existingDecoded)) {
                        message.media = existingDecoded.media;
                        message.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA;
                    }
                }
            } else {
                snapshotLiveMediaIfNeeded(message, dialogId);
            }

            int deletedAt = message.mirrlyDeletedAt > 0
                    ? message.mirrlyDeletedAt
                    : (existingRec != null && existingRec.deletedAt > 0 ? existingRec.deletedAt : baseDeletedAt);
            boolean deletedByMe = item.deletedByMe || message.mirrlyDeletedByMe || (existingRec != null && existingRec.deletedByMe);
            boolean isEphemeral = item.forceEphemeral || isEphemeralOrOnce(message) || (existingRec != null && existingRec.ephemeral);

            String rescuedMedia = rescueMessageMediaFile(message, dialogId, message.id);
            if (TextUtils.isEmpty(rescuedMedia) && existingRec != null && existingRec.hasLocalFile()) {
                rescuedMedia = existingRec.localMediaPath;
            }
            String rescuedThumb = rescueMessageThumbFile(message, dialogId, message.id);
            if (TextUtils.isEmpty(rescuedThumb) && existingRec != null && !TextUtils.isEmpty(existingRec.localThumbPath) && new File(existingRec.localThumbPath).exists()) {
                rescuedThumb = existingRec.localThumbPath;
            }

            String mediaKind = resolveMediaKind(message);
            if ((TextUtils.isEmpty(mediaKind) || MEDIA_DOCUMENT.equals(mediaKind) && isBurnedMediaPlaceholder(message))
                    && existingRec != null && !TextUtils.isEmpty(existingRec.mediaKind)) {
                mediaKind = existingRec.mediaKind;
            }
            if ((TextUtils.isEmpty(mediaKind) || MEDIA_DOCUMENT.equals(mediaKind) && isBurnedMediaPlaceholder(message))
                    && !TextUtils.isEmpty(rescuedMedia)) {
                String inferred = inferMediaKindFromPath(rescuedMedia);
                if (!TextUtils.isEmpty(inferred)) {
                    mediaKind = inferred;
                }
            }
            if (TextUtils.isEmpty(mediaKind) && !TextUtils.isEmpty(message.mirrlyMediaMissingKind)) {
                mediaKind = MirrlyDeletedPolicy.toMissingMediaKind(message.mirrlyMediaMissingKind);
            }

            String fileName = resolveFileName(message);
            if (TextUtils.isEmpty(fileName) && existingRec != null && !TextUtils.isEmpty(existingRec.fileName)) {
                fileName = existingRec.fileName;
            }
            String mimeType = resolveMimeType(message);
            if (TextUtils.isEmpty(mimeType) && existingRec != null && !TextUtils.isEmpty(existingRec.mimeType)) {
                mimeType = existingRec.mimeType;
            }
            int[] whd = resolveMediaDimsAndDuration(message);
            if (existingRec != null) {
                if (whd[0] <= 0) whd[0] = existingRec.mediaWidth;
                if (whd[1] <= 0) whd[1] = existingRec.mediaHeight;
                if (whd[2] <= 0) whd[2] = existingRec.mediaDuration;
            }
            long mediaSize = resolveMediaSize(message, rescuedMedia);
            if (mediaSize <= 0 && existingRec != null) {
                mediaSize = existingRec.mediaSize;
            }

            if (isEphemeral) {
                message.ttl = 0;
                message.destroyTime = 0;
                message.destroyTimeMillis = 0;
                if (message.media != null) {
                    message.media.ttl_seconds = 0;
                }
            }
            message.noforwards = false;

            boolean isMissingAlready = MirrlyDeletedPolicy.isMissingMediaKind(mediaKind);
            String origKindForCheck = isMissingAlready ? MirrlyDeletedPolicy.extractOrigKindFromMissing(mediaKind) : mediaKind;
            MirrlyDeletedPolicy.UndownloadedAction undownloadedAction = isMissingAlready
                    ? (hasTrimmedText(message)
                    ? MirrlyDeletedPolicy.UndownloadedAction.KEEP_TEXT_ONLY_MISSING_MEDIA
                    : MirrlyDeletedPolicy.UndownloadedAction.SKIP_MESSAGE)
                    : MirrlyDeletedPolicy.resolveUndownloadedAction(mediaKind, !TextUtils.isEmpty(rescuedMedia), message.message);

            if (undownloadedAction == MirrlyDeletedPolicy.UndownloadedAction.SKIP_MESSAGE) {
                cancelActiveDownloadIfNeeded(currentAccount, message);
                precachedMediaPaths.remove(uid);
                precachedMediaBlobs.remove(uid);
                if (deletedIndex.containsKey(uid)) {
                    uidsToPurge.add(uid);
                }
                continue;
            }

            if (undownloadedAction == MirrlyDeletedPolicy.UndownloadedAction.KEEP_TEXT_ONLY_MISSING_MEDIA) {
                cancelActiveDownloadIfNeeded(currentAccount, message);
                precachedMediaPaths.remove(uid);
                precachedMediaBlobs.remove(uid);
                String strippedKind = !TextUtils.isEmpty(origKindForCheck) ? origKindForCheck : MEDIA_DOCUMENT;
                message.media = new TLRPC.TL_messageMediaEmpty();
                message.flags &= ~TLRPC.MESSAGE_FLAG_HAS_MEDIA;
                message.grouped_id = 0;
                message.flags &= ~131072;
                message.attachPath = "";
                message.mirrlySavedAttachPath = "";
                message.mirrlyMediaMissingKind = strippedKind;
                mediaKind = MirrlyDeletedPolicy.toMissingMediaKind(strippedKind);
                rescuedMedia = "";
                rescuedThumb = "";
                fileName = "";
                mimeType = "";
                mediaSize = 0L;
                whd[0] = 0;
                whd[1] = 0;
                whd[2] = 0;
            } else if (!TextUtils.isEmpty(rescuedMedia)) {
                message.mirrlySavedAttachPath = rescuedMedia;
                message.attachPath = rescuedMedia;
                message.mirrlyMediaMissingKind = null;
                precachedMediaPaths.remove(uid);
                precachedMediaBlobs.remove(uid);
                ensurePlayableMedia(
                        currentAccount,
                        message,
                        rescuedMedia,
                        rescuedThumb,
                        mediaKind,
                        mimeType,
                        fileName,
                        whd[0],
                        whd[1],
                        whd[2],
                        mediaSize,
                        true
                );
                int[] updatedWhd = resolveMediaDimsAndDuration(message);
                if (whd[0] <= 0) whd[0] = updatedWhd[0];
                if (whd[1] <= 0) whd[1] = updatedWhd[1];
                if (whd[2] <= 0) whd[2] = updatedWhd[2];
                if (TextUtils.isEmpty(mimeType)) {
                    mimeType = resolveMimeType(message);
                }
                if (TextUtils.isEmpty(mediaKind)) {
                    mediaKind = resolveMediaKind(message);
                }
                if (TextUtils.isEmpty(rescuedThumb) && (MEDIA_VIDEO.equals(mediaKind) || MEDIA_ROUND.equals(mediaKind) || MEDIA_GIF.equals(mediaKind))) {
                    rescuedThumb = ensureSavedVideoThumbFile(dialogId, message.id, rescuedMedia, rescuedThumb);
                }
                exportSavedAttachmentToPublicDownloadsAsync(rescuedMedia, mediaKind, fileName, mimeType, message.date, dialogId, message.id);
            }

            message.mirrlyDeleted = true;
            message.mirrlyDeletedAt = deletedAt;
            message.mirrlyDeletedByMe = deletedByMe;

            byte[] blob = serializeMessage(message);
            long senderId = resolveSenderId(message, dialogId);
            String peerTitle = peerTitleCache.get(dialogId);
            if (peerTitle == null) {
                peerTitle = resolvePeerTitle(dialogId);
                peerTitleCache.put(dialogId, peerTitle);
            }
            String senderName;
            if (message.out) {
                senderName = resolveSenderName(message, senderId, dialogId);
            } else {
                senderName = senderNameCache.get(senderId);
                if (senderName == null) {
                    senderName = resolveSenderName(message, senderId, dialogId);
                    senderNameCache.put(senderId, senderName);
                }
            }

            ContentValues cv = new ContentValues();
            cv.put("uid", uid);
            cv.put("dialog_id", dialogId);
            cv.put("msg_id", message.id);
            cv.put("grouped_id", (message.flags & 131072) != 0 ? message.grouped_id : 0L);
            cv.put("sender_id", senderId);
            cv.put("peer_title", peerTitle);
            cv.put("sender_name", senderName);
            cv.put("msg_text", message.message != null ? message.message : "");
            cv.put("send_date", message.date);
            cv.put("deleted_at", deletedAt);
            cv.put("deleted_by_me", deletedByMe ? 1 : 0);
            cv.put("is_ephemeral", isEphemeral ? 1 : 0);
            cv.put("media_kind", mediaKind);
            cv.put("file_name", fileName);
            cv.put("mime_type", mimeType);
            cv.put("media_duration", whd[2]);
            cv.put("media_size", mediaSize);
            cv.put("media_w", whd[0]);
            cv.put("media_h", whd[1]);
            cv.put("local_media_path", rescuedMedia);
            cv.put("local_thumb_path", rescuedThumb);
            cv.put("msg_tl_blob", blob);

            long estBytes = (blob != null ? blob.length : 0L) + (message.message != null ? message.message.length() * 2L : 0L) + 256L;
            prepared.add(new PreparedCaptureRow(uid, dialogId, message.id, deletedAt, deletedByMe, rescuedMedia, cv, estBytes));
        }

        if (prepared.isEmpty()) {
            if (!uidsToPurge.isEmpty()) {
                deleteRecordsByUids(uidsToPurge, true);
            }
            return 0;
        }

        long saveStartNs = System.nanoTime();
        long totalEstBytes = 0L;
        int savedCount = 0;
        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(true);
            if (db == null) {
                return 0;
            }
            db.beginTransactionNonExclusive();
            try {
                for (int i = 0, n = prepared.size(); i < n; i++) {
                    PreparedCaptureRow row = prepared.get(i);
                    boolean isNew = !deletedIndex.containsKey(row.uid);
                    if (isNew && deletedIndex.size() >= MAX_CACHED_KEYS) {
                        try (Cursor ex = db.rawQuery("SELECT 1 FROM " + TABLE_DELETED + " WHERE uid = ? LIMIT 1", new String[]{row.uid})) {
                            isNew = !ex.moveToFirst();
                        }
                    }
                    db.insertWithOnConflict(TABLE_DELETED, null, row.cv, SQLiteDatabase.CONFLICT_REPLACE);
                    deletedIndex.put(row.uid, new DeletedMeta(row.dialogId, row.msgId, row.deletedAt, row.deletedByMe, row.localMediaPath));
                    if (outRetainedUids != null) {
                        outRetainedUids.add(row.uid);
                    }
                    if (isNew) {
                        totalCount.incrementAndGet();
                        adjustDialogCountLocked(row.dialogId, 1);
                    }
                    totalEstBytes += row.estBytes;
                    savedCount++;
                }
                db.setTransactionSuccessful();
            } catch (Throwable t) {
                FileLog.e(t);
            } finally {
                db.endTransaction();
            }
        }
        if (!uidsToPurge.isEmpty()) {
            deleteRecordsByUids(uidsToPurge, true);
        }
        if (savedCount > 0) {
            MirrlyPowerTelemetry.recordVaultIo(MirrlyPowerTelemetry.VAULT_KIND_DELETED_MSG, totalEstBytes, System.nanoTime() - saveStartNs);
            notifyDeletedUpdated();
        }
        return savedCount;
    }

    public static void notifyDeletedUpdated() {
        if (NOTIFY_SCHEDULED.compareAndSet(false, true)) {
            AndroidUtilities.runOnUIThread(NOTIFY_RUNNABLE);
        }
    }

    private static boolean matchesFilterAndQuery(@NonNull DeletedRecord rec, int filter, String normalizedQuery, boolean hasQuery) {
        if (filter == FILTER_TEXT && rec.hasMedia()) {
            return false;
        } else if (filter == FILTER_MEDIA && !rec.isVisualMediaFilterGroup()) {
            return false;
        } else if (filter == FILTER_VOICE_ROUND && !rec.isVoiceRoundFilterGroup()) {
            return false;
        } else if (filter == FILTER_FILES && !rec.isFilesFilterGroup()) {
            return false;
        } else if (filter == FILTER_EPHEMERAL && !rec.ephemeral) {
            return false;
        } else if (filter == FILTER_BY_ME && !rec.deletedByMe) {
            return false;
        }
        if (hasQuery) {
            return rec.text.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                    || rec.peerTitle.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                    || rec.senderName.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                    || rec.fileName.toLowerCase(Locale.ROOT).contains(normalizedQuery)
                    || rec.mediaKind.toLowerCase(Locale.ROOT).contains(normalizedQuery);
        }
        return true;
    }

    public List<DeletedRecord> searchRecords(@Nullable String query, int filter) {
        ensureLoaded();
        List<DeletedRecord> result = new ArrayList<>();
        String normalizedQuery = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        boolean hasQuery = !TextUtils.isEmpty(normalizedQuery);

        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(false);
            if (db == null) {
                return result;
            }
            try (Cursor c = db.rawQuery("SELECT uid, dialog_id, msg_id, grouped_id, sender_id, peer_title, sender_name, msg_text, send_date, deleted_at, deleted_by_me, is_ephemeral, media_kind, file_name, mime_type, media_duration, media_size, media_w, media_h, local_media_path, local_thumb_path, msg_tl_blob FROM " + TABLE_DELETED + " ORDER BY deleted_at DESC, msg_id DESC", null)) {
                while (c.moveToNext()) {
                    DeletedRecord rec = readRecordFromCursor(c);
                    if (matchesFilterAndQuery(rec, filter, normalizedQuery, hasQuery)) {
                        result.add(rec);
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        return result;
    }

    @NonNull
    public List<DeletedRecord> getRecordsForDialog(long dialogId) {
        return getRecordsForDialog(dialogId, null, FILTER_ALL);
    }

    @NonNull
    public List<DeletedRecord> getRecordsForDialog(long dialogId, @Nullable String query, int filter) {
        ensureLoaded();
        List<DeletedRecord> result = new ArrayList<>();
        if (dialogId == 0) {
            return result;
        }
        String normalizedQuery = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        boolean hasQuery = !TextUtils.isEmpty(normalizedQuery);
        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(false);
            if (db == null) {
                return result;
            }
            try (Cursor c = db.rawQuery("SELECT uid, dialog_id, msg_id, grouped_id, sender_id, peer_title, sender_name, msg_text, send_date, deleted_at, deleted_by_me, is_ephemeral, media_kind, file_name, mime_type, media_duration, media_size, media_w, media_h, local_media_path, local_thumb_path, msg_tl_blob FROM " + TABLE_DELETED + " WHERE dialog_id = ? ORDER BY send_date ASC, msg_id ASC", new String[]{String.valueOf(dialogId)})) {
                while (c.moveToNext()) {
                    DeletedRecord rec = readRecordFromCursor(c);
                    if (matchesFilterAndQuery(rec, filter, normalizedQuery, hasQuery)) {
                        result.add(rec);
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        return result;
    }

    public int getCountForDialog(long dialogId) {
        if (dialogId == 0) {
            return 0;
        }
        if (!warmedUp) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                warmupAsync();
                AtomicInteger fast = dialogCounts.get(dialogId);
                return fast != null ? Math.max(0, fast.get()) : 0;
            }
            ensureLoaded();
        }
        AtomicInteger counter = dialogCounts.get(dialogId);
        return counter != null ? Math.max(0, counter.get()) : 0;
    }

    @NonNull
    private static DeletedRecord readRecordFromCursor(@NonNull Cursor c) {
        return new DeletedRecord(
                c.getString(0),
                c.getLong(1),
                c.getInt(2),
                c.getLong(3),
                c.getLong(4),
                c.getString(5),
                c.getString(6),
                c.getString(7),
                c.getInt(8),
                c.getInt(9),
                c.getInt(10) != 0,
                c.getInt(11) != 0,
                c.getString(12),
                c.getString(13),
                c.getString(14),
                c.getInt(15),
                c.getLong(16),
                c.getInt(17),
                c.getInt(18),
                c.getString(19),
                c.getString(20),
                c.getBlob(21)
        );
    }

    public void deleteRecordByUid(@Nullable String uid) {
        deleteRecordByUid(uid, true);
    }

    public void deleteRecordByUid(@Nullable String uid, boolean deleteFilesImmediately) {
        if (TextUtils.isEmpty(uid)) {
            return;
        }
        deleteRecordsByUids(Collections.singletonList(uid), deleteFilesImmediately);
    }

    public void deleteRecordsByUids(@Nullable List<String> uids) {
        deleteRecordsByUids(uids, true);
    }

    public void deleteRecordsByUids(@Nullable List<String> uids, boolean deleteFilesImmediately) {
        if (uids == null || uids.isEmpty()) {
            return;
        }
        ensureLoaded();
        List<String> filesToDelete = new ArrayList<>();
        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(true);
            if (db == null) {
                return;
            }
            db.beginTransactionNonExclusive();
            try {
                for (int i = 0; i < uids.size(); i++) {
                    String uid = uids.get(i);
                    if (TextUtils.isEmpty(uid)) {
                        continue;
                    }
                    long rowDialogId = 0L;
                    try (Cursor c = db.rawQuery("SELECT dialog_id, local_media_path, local_thumb_path FROM " + TABLE_DELETED + " WHERE uid = ?", new String[]{uid})) {
                        if (c.moveToFirst()) {
                            rowDialogId = c.getLong(0);
                            addPathIfOwned(filesToDelete, c.getString(1));
                            addPathIfOwned(filesToDelete, c.getString(2));
                        }
                    }
                    int deleted = db.delete(TABLE_DELETED, "uid = ?", new String[]{uid});
                    DeletedMeta removedMeta = deletedIndex.remove(uid);
                    if (deleted > 0) {
                        totalCount.updateAndGet(v -> Math.max(0, v - deleted));
                        long effectiveDid = rowDialogId != 0 ? rowDialogId : (removedMeta != null ? removedMeta.dialogId : 0L);
                        adjustDialogCountLocked(effectiveDid, -deleted);
                    }
                }
                db.setTransactionSuccessful();
            } catch (Throwable t) {
                FileLog.e(t);
            } finally {
                db.endTransaction();
            }
        }
        if (!filesToDelete.isEmpty()) {
            Runnable deleteFilesTask = () -> {
                try {
                    Set<String> referenced = collectAllReferencedAttachmentPathsAcrossAccounts();
                    for (int i = 0; i < filesToDelete.size(); i++) {
                        String path = filesToDelete.get(i);
                        if (!TextUtils.isEmpty(path) && !referenced.contains(path)) {
                            try {
                                new File(path).delete();
                            } catch (Throwable ignore) {
                            }
                        }
                    }
                } catch (Throwable t) {
                    FileLog.e(t);
                }
            };
            if (deleteFilesImmediately) {
                Utilities.globalQueue.postRunnable(deleteFilesTask);
            } else {
                Utilities.globalQueue.postRunnable(deleteFilesTask, 10_000L);
            }
        }
        notifyDeletedUpdated();
    }

    public void restoreRecord(@Nullable DeletedRecord rec) {
        if (rec == null || TextUtils.isEmpty(rec.uid)) {
            return;
        }
        restoreRecords(Collections.singletonList(rec));
    }

    public void restoreRecords(@Nullable List<DeletedRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        ensureLoaded();
        int restored = 0;
        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(true);
            if (db != null) {
                db.beginTransactionNonExclusive();
                try {
                    for (int i = 0, n = records.size(); i < n; i++) {
                        DeletedRecord rec = records.get(i);
                        if (rec == null || TextUtils.isEmpty(rec.uid)) {
                            continue;
                        }
                        ContentValues cv = new ContentValues();
                        cv.put("uid", rec.uid);
                        cv.put("dialog_id", rec.dialogId);
                        cv.put("msg_id", rec.msgId);
                        cv.put("grouped_id", rec.groupedId);
                        cv.put("sender_id", rec.senderId);
                        cv.put("peer_title", rec.peerTitle);
                        cv.put("sender_name", rec.senderName);
                        cv.put("msg_text", rec.text);
                        cv.put("send_date", rec.sendDate);
                        cv.put("deleted_at", rec.deletedAt);
                        cv.put("deleted_by_me", rec.deletedByMe ? 1 : 0);
                        cv.put("is_ephemeral", rec.ephemeral ? 1 : 0);
                        cv.put("media_kind", rec.mediaKind);
                        cv.put("file_name", rec.fileName);
                        cv.put("mime_type", rec.mimeType);
                        cv.put("media_duration", rec.mediaDuration);
                        cv.put("media_size", rec.mediaSize);
                        cv.put("media_w", rec.mediaWidth);
                        cv.put("media_h", rec.mediaHeight);
                        cv.put("local_media_path", rec.localMediaPath);
                        cv.put("local_thumb_path", rec.localThumbPath);
                        cv.put("msg_tl_blob", rec.msgTlBlob);

                        boolean isNew = !deletedIndex.containsKey(rec.uid);
                        if (isNew && deletedIndex.size() >= MAX_CACHED_KEYS) {
                            try (Cursor ex = db.rawQuery("SELECT 1 FROM " + TABLE_DELETED + " WHERE uid = ? LIMIT 1", new String[]{rec.uid})) {
                                isNew = !ex.moveToFirst();
                            }
                        }
                        db.insertWithOnConflict(TABLE_DELETED, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                        deletedIndex.put(rec.uid, new DeletedMeta(rec.dialogId, rec.msgId, rec.deletedAt, rec.deletedByMe, rec.localMediaPath));
                        if (isNew) {
                            totalCount.incrementAndGet();
                            adjustDialogCountLocked(rec.dialogId, 1);
                        }
                        restored++;
                    }
                    db.setTransactionSuccessful();
                } catch (Throwable t) {
                    FileLog.e(t);
                } finally {
                    db.endTransaction();
                }
            }
        }
        if (restored > 0) {
            notifyDeletedUpdated();
        }
    }

    public void clearAll() {
        ensureLoaded();
        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(true);
            if (db != null) {
                db.beginTransactionNonExclusive();
                try {
                    db.delete(TABLE_DELETED, null, null);
                    db.setTransactionSuccessful();
                } catch (Throwable t) {
                    FileLog.e(t);
                } finally {
                    db.endTransaction();
                }
            }
            deletedIndex.clear();
            dialogCounts.clear();
            precachedMediaPaths.clear();
            totalCount.set(0);
        }
        cleanupUnusedAttachmentFilesAsync();
        notifyDeletedUpdated();
    }

    public void clearDialogRecords(long dialogId) {
        if (dialogId == 0) {
            return;
        }
        ensureLoaded();
        List<String> uidsToRemove = new ArrayList<>();
        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(true);
            if (db == null) {
                return;
            }
            db.beginTransactionNonExclusive();
            try {
                try (Cursor c = db.rawQuery("SELECT uid FROM " + TABLE_DELETED + " WHERE dialog_id = ?", new String[]{String.valueOf(dialogId)})) {
                    while (c.moveToNext()) {
                        String uid = c.getString(0);
                        if (!TextUtils.isEmpty(uid)) {
                            uidsToRemove.add(uid);
                        }
                    }
                }
                int deleted = db.delete(TABLE_DELETED, "dialog_id = ?", new String[]{String.valueOf(dialogId)});
                for (int i = 0; i < uidsToRemove.size(); i++) {
                    String uid = uidsToRemove.get(i);
                    deletedIndex.remove(uid);
                    precachedMediaPaths.remove(uid);
                }
                dialogCounts.remove(dialogId);
                if (deleted > 0) {
                    totalCount.updateAndGet(v -> Math.max(0, v - deleted));
                }
                db.setTransactionSuccessful();
            } catch (Throwable t) {
                FileLog.e(t);
            } finally {
                db.endTransaction();
            }
        }
        cleanupUnusedAttachmentFilesAsync();
        notifyDeletedUpdated();
    }

    public void cleanupUnusedAttachmentFilesAsync() {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File dir = getSavedAttachmentsDir();
                File[] files = dir.listFiles();
                if (files == null || files.length == 0) {
                    return;
                }
                Set<String> referenced = collectAllReferencedAttachmentPathsAcrossAccounts();
                long nowMs = System.currentTimeMillis();
                for (File f : files) {
                    if (f == null || !f.isFile()) {
                        continue;
                    }
                    String name = f.getName();
                    if (".nomedia".equals(name)) {
                        continue;
                    }
                    if (!referenced.contains(f.getAbsolutePath()) && nowMs - f.lastModified() > 30_000L) {
                        f.delete();
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private static Set<String> collectAllReferencedAttachmentPathsAcrossAccounts() {
        HashSet<String> set = new HashSet<>();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            MirrlyDeletedChatsStorage.collectReferencedAttachmentPaths(a, set);
            MirrlyDeletedStorage inst = INSTANCES[a];
            if (inst == null && UserConfig.getInstance(a).isClientActivated()) {
                inst = getInstance(a);
            }
            if (inst == null) {
                continue;
            }
            set.addAll(inst.precachedMediaPaths.values());
            synchronized (inst.dbLock) {
                SQLiteDatabase db = inst.getDbLocked(false);
                if (db == null) {
                    continue;
                }
                try (Cursor c = db.rawQuery("SELECT local_media_path, local_thumb_path FROM " + TABLE_DELETED, null)) {
                    while (c.moveToNext()) {
                        String p1 = c.getString(0);
                        String p2 = c.getString(1);
                        if (!TextUtils.isEmpty(p1)) {
                            set.add(p1);
                        }
                        if (!TextUtils.isEmpty(p2)) {
                            set.add(p2);
                        }
                    }
                } catch (Throwable t) {
                    FileLog.e(t);
                }
            }
        }
        return set;
    }

    private static void addPathIfOwned(List<String> list, @Nullable String path) {
        if (TextUtils.isEmpty(path)) {
            return;
        }
        try {
            File f = new File(path);
            File dir = getSavedAttachmentsDir();
            if (f.getParentFile() != null && f.getParentFile().equals(dir)) {
                list.add(f.getAbsolutePath());
            }
        } catch (Throwable ignore) {
        }
    }

    public static boolean isEphemeralOrOnceMessage(@Nullable TLRPC.Message message) {
        return message != null && isEphemeralOrOnce(message);
    }

    public static boolean isBurnedMediaPlaceholder(@Nullable TLRPC.Message message) {
        if (message == null || message.media == null || message.media instanceof TLRPC.TL_messageMediaEmpty) {
            return true;
        }
        if (message.media instanceof TLRPC.TL_messageMediaPhoto) {
            return message.media.photo == null || message.media.photo instanceof TLRPC.TL_photoEmpty;
        }
        if (message.media instanceof TLRPC.TL_messageMediaDocument) {
            return message.media.document == null || message.media.document instanceof TLRPC.TL_documentEmpty;
        }
        return false;
    }

    private static boolean isEphemeralOrOnce(@NonNull TLRPC.Message message) {
        if (message.ttl > 0 || message.destroyTime > 0 || message instanceof TLRPC.TL_message_secret) {
            return true;
        }
        return message.media != null && message.media.ttl_seconds != 0;
    }

    @NonNull
    private String rescueMessageMediaFile(@NonNull TLRPC.Message message, long dialogId, int msgId) {
        String uid = buildUid(dialogId, msgId);
        String precached = precachedMediaPaths.get(uid);
        if (!TextUtils.isEmpty(precached) && new File(precached).exists()) {
            return precached;
        }
        File savedDir = getSavedAttachmentsDir();
        if (!TextUtils.isEmpty(message.mirrlySavedAttachPath)) {
            File savedFile = new File(message.mirrlySavedAttachPath);
            if (savedFile.exists() && savedFile.isFile() && savedFile.length() > 0) {
                return savedFile.getAbsolutePath();
            }
        }
        String prefix = buildPrefix(message, dialogId, msgId);
        String fallbackExt = resolveFallbackExtension(message);
        String docName = resolveFileName(message);

        if (!TextUtils.isEmpty(message.attachPath)) {
            File attach = new File(message.attachPath);
            if (attach.exists() && attach.isFile() && attach.length() > 0) {
                if (attach.getParentFile() != null && attach.getParentFile().equals(savedDir)) {
                    return attach.getAbsolutePath();
                }
                String rescuedAttach = tryRescueCandidateFile(attach, prefix, fallbackExt, docName);
                if (!TextUtils.isEmpty(rescuedAttach)) {
                    return rescuedAttach;
                }
            } else {
                File attachEnc = new File(message.attachPath + ".enc");
                if (attachEnc.exists() && attachEnc.length() > 0) {
                    String rescuedEnc = tryRescueCandidateFile(attach, prefix, fallbackExt, docName);
                    if (!TextUtils.isEmpty(rescuedEnc)) {
                        return rescuedEnc;
                    }
                }
            }
        }

        FileLoader fileLoader = FileLoader.getInstance(currentAccount);

        File cacheCandidate = fileLoader.getPathToMessage(message, true, true);
        String rescued = tryRescueCandidateFile(cacheCandidate, prefix, fallbackExt, docName);
        if (!TextUtils.isEmpty(rescued)) {
            return rescued;
        }

        File normalCandidate = fileLoader.getPathToMessage(message, false, true);
        if (normalCandidate != null && !normalCandidate.equals(cacheCandidate)) {
            rescued = tryRescueCandidateFile(normalCandidate, prefix, fallbackExt, docName);
            if (!TextUtils.isEmpty(rescued)) {
                return rescued;
            }
        }

        File normalNoQueue = fileLoader.getPathToMessage(message, false, false);
        if (normalNoQueue != null && !normalNoQueue.equals(normalCandidate) && !normalNoQueue.equals(cacheCandidate)) {
            rescued = tryRescueCandidateFile(normalNoQueue, prefix, fallbackExt, docName);
            if (!TextUtils.isEmpty(rescued)) {
                return rescued;
            }
        }

        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null && !(doc instanceof TLRPC.TL_documentEmpty)) {
            rescued = tryRescueDocumentFromLoader(fileLoader, doc, prefix, fallbackExt, docName);
            if (!TextUtils.isEmpty(rescued)) {
                return rescued;
            }
        }
        if (message.media != null && message.media.alt_documents != null && !message.media.alt_documents.isEmpty()) {
            for (int i = 0; i < message.media.alt_documents.size(); i++) {
                TLRPC.Document alt = message.media.alt_documents.get(i);
                if (alt == null || alt instanceof TLRPC.TL_documentEmpty || alt == doc) {
                    continue;
                }
                rescued = tryRescueDocumentFromLoader(fileLoader, alt, prefix, fallbackExt, docName);
                if (!TextUtils.isEmpty(rescued)) {
                    return rescued;
                }
            }
        }

        TLRPC.Photo photo = MessageObject.getPhoto(message);
        if (photo != null && !(photo instanceof TLRPC.TL_photoEmpty) && photo.sizes != null && !photo.sizes.isEmpty()) {
            TLRPC.PhotoSize big = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true);
            if (big != null) {
                rescued = tryRescuePhotoSizeFromLoader(fileLoader, big, prefix);
                if (!TextUtils.isEmpty(rescued)) {
                    return rescued;
                }
            }
            for (int i = photo.sizes.size() - 1; i >= 0; i--) {
                TLRPC.PhotoSize sz = photo.sizes.get(i);
                if (sz == null || sz == big || sz instanceof TLRPC.TL_photoStrippedSize || sz instanceof TLRPC.TL_photoPathSize) {
                    continue;
                }
                rescued = tryRescuePhotoSizeFromLoader(fileLoader, sz, prefix);
                if (!TextUtils.isEmpty(rescued)) {
                    return rescued;
                }
            }
        }
        return "";
    }

    @NonNull
    private String tryRescueDocumentFromLoader(
            @NonNull FileLoader fileLoader,
            @NonNull TLRPC.Document doc,
            @NonNull String prefix,
            @NonNull String fallbackExt,
            @Nullable String docName
    ) {
        String res = tryRescueCandidateFile(fileLoader.getPathToAttach(doc, null, true, true), prefix, fallbackExt, docName);
        if (!TextUtils.isEmpty(res)) return res;
        res = tryRescueCandidateFile(fileLoader.getPathToAttach(doc, null, false, true), prefix, fallbackExt, docName);
        if (!TextUtils.isEmpty(res)) return res;
        res = tryRescueCandidateFile(fileLoader.getPathToAttach(doc, null, true, false), prefix, fallbackExt, docName);
        if (!TextUtils.isEmpty(res)) return res;
        res = tryRescueCandidateFile(fileLoader.getPathToAttach(doc, null, false, false), prefix, fallbackExt, docName);
        if (!TextUtils.isEmpty(res)) return res;
        String attachName = FileLoader.getAttachFileName(doc);
        if (!TextUtils.isEmpty(attachName)) {
            res = tryRescueCandidateFile(new File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), attachName), prefix, fallbackExt, docName);
            if (!TextUtils.isEmpty(res)) return res;
        }
        return "";
    }

    @NonNull
    private String tryRescuePhotoSizeFromLoader(
            @NonNull FileLoader fileLoader,
            @NonNull TLRPC.PhotoSize sz,
            @NonNull String prefix
    ) {
        String res = tryRescueCandidateFile(fileLoader.getPathToAttach(sz, null, true, true), prefix, "jpg", null);
        if (!TextUtils.isEmpty(res)) return res;
        res = tryRescueCandidateFile(fileLoader.getPathToAttach(sz, null, false, true), prefix, "jpg", null);
        if (!TextUtils.isEmpty(res)) return res;
        res = tryRescueCandidateFile(fileLoader.getPathToAttach(sz, null, true, false), prefix, "jpg", null);
        if (!TextUtils.isEmpty(res)) return res;
        res = tryRescueCandidateFile(fileLoader.getPathToAttach(sz, null, false, false), prefix, "jpg", null);
        if (!TextUtils.isEmpty(res)) return res;
        String attachName = FileLoader.getAttachFileName(sz);
        if (!TextUtils.isEmpty(attachName)) {
            res = tryRescueCandidateFile(new File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), attachName), prefix, "jpg", null);
            if (!TextUtils.isEmpty(res)) return res;
        }
        return "";
    }

    @NonNull
    private String rescueMessageThumbFile(@NonNull TLRPC.Message message, long dialogId, int msgId) {
        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null && doc.thumbs != null && !doc.thumbs.isEmpty()) {
            TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(doc.thumbs, 320, false, null, true);
            if (thumb != null) {
                File f = FileLoader.getInstance(currentAccount).getPathToAttach(thumb, null, true, true);
                String res = tryRescueCandidateFile(f, "thumb_" + dialogId + "_" + msgId, "jpg", null);
                if (!TextUtils.isEmpty(res)) {
                    return res;
                }
                File f2 = FileLoader.getInstance(currentAccount).getPathToAttach(thumb, null, false, true);
                if (f2 != null && !f2.equals(f)) {
                    res = tryRescueCandidateFile(f2, "thumb_" + dialogId + "_" + msgId, "jpg", null);
                    if (!TextUtils.isEmpty(res)) {
                        return res;
                    }
                }
            }
        }
        return "";
    }

    @NonNull
    public String rescueMessageMediaForArchive(@NonNull TLRPC.Message message, long dialogId, int msgId) {
        String path = rescueMessageMediaFile(message, dialogId, msgId);
        if (!TextUtils.isEmpty(path)) {
            exportSavedAttachmentToPublicDownloadsAsync(
                    path,
                    resolveMediaKind(message),
                    resolveFileName(message),
                    resolveMimeType(message),
                    message.date,
                    dialogId,
                    msgId
            );
        }
        return path;
    }

    @Nullable
    public static File resolveReadableFileForMessage(int account, @Nullable MessageObject msgObj) {
        if (msgObj == null || msgObj.messageOwner == null) {
            return null;
        }
        TLRPC.Message m = msgObj.messageOwner;
        if (!TextUtils.isEmpty(m.mirrlySavedAttachPath)) {
            File f = new File(m.mirrlySavedAttachPath);
            if (f.exists() && f.isFile() && f.length() > 0) {
                return f;
            }
        }
        if (!TextUtils.isEmpty(m.attachPath)) {
            File f = new File(m.attachPath);
            if (f.exists() && f.isFile() && f.length() > 0) {
                return f;
            }
            File fEnc = new File(m.attachPath + ".enc");
            if (fEnc.exists() && fEnc.length() > 0) {
                String dec = rescueOrDecryptToSavedIfNeeded(f, "dl_" + m.dialog_id + "_" + m.id, resolveFallbackExtension(m), resolveFileName(m));
                if (!TextUtils.isEmpty(dec)) {
                    File decFile = new File(dec);
                    if (decFile.exists() && decFile.length() > 0) {
                        return decFile;
                    }
                }
            }
        }
        long did = m.dialog_id != 0 ? m.dialog_id : msgObj.getDialogId();
        if (did != 0 && m.id != 0) {
            MirrlyDeletedStorage storage = getInstance(account);
            String precached = storage.precachedMediaPaths.get(buildUid(did, m.id));
            if (!TextUtils.isEmpty(precached)) {
                File pf = new File(precached);
                if (pf.exists() && pf.length() > 0) {
                    return pf;
                }
            }
            DeletedMeta meta = storage.deletedIndex.get(buildUid(did, m.id));
            if (meta != null && !TextUtils.isEmpty(meta.localMediaPath)) {
                File mf = new File(meta.localMediaPath);
                if (mf.exists() && mf.length() > 0) {
                    return mf;
                }
            }
        }
        File fl = FileLoader.getInstance(account).getPathToMessage(m);
        if (fl != null) {
            if (fl.exists() && fl.length() > 0) {
                return fl;
            }
            File flEnc = new File(fl.getAbsolutePath() + ".enc");
            if (flEnc.exists() && flEnc.length() > 0) {
                String dec = rescueOrDecryptToSavedIfNeeded(fl, "dl_" + did + "_" + m.id, resolveFallbackExtension(m), resolveFileName(m));
                if (!TextUtils.isEmpty(dec)) {
                    File decFile = new File(dec);
                    if (decFile.exists() && decFile.length() > 0) {
                        return decFile;
                    }
                }
            }
            File cacheFallback = new File(FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE), fl.getName());
            if (cacheFallback.exists() && cacheFallback.length() > 0) {
                return cacheFallback;
            }
            File cacheFallbackEnc = new File(cacheFallback.getAbsolutePath() + ".enc");
            if (cacheFallbackEnc.exists() && cacheFallbackEnc.length() > 0) {
                String dec = rescueOrDecryptToSavedIfNeeded(cacheFallback, "dl_" + did + "_" + m.id, resolveFallbackExtension(m), resolveFileName(m));
                if (!TextUtils.isEmpty(dec)) {
                    File decFile = new File(dec);
                    if (decFile.exists() && decFile.length() > 0) {
                        return decFile;
                    }
                }
            }
        }
        return null;
    }

    @NonNull
    public String rescueMessageThumbForArchive(@NonNull TLRPC.Message message, long dialogId, int msgId) {
        return rescueMessageThumbFile(message, dialogId, msgId);
    }

    @NonNull
    public String rescueAvatarForArchive(@Nullable TLRPC.User user, @Nullable TLRPC.Chat chat, long dialogId) {
        try {
            TLRPC.FileLocation loc = null;
            if (user != null && user.photo != null) {
                loc = user.photo.photo_small != null ? user.photo.photo_small : user.photo.photo_big;
            } else if (chat != null && chat.photo != null) {
                loc = chat.photo.photo_small != null ? chat.photo.photo_small : chat.photo.photo_big;
            }
            if (loc != null) {
                File f = FileLoader.getInstance(currentAccount).getPathToAttach(loc, null, true, true);
                String res = tryRescueCandidateFile(f, "avatar_" + dialogId, "jpg", null);
                if (!TextUtils.isEmpty(res)) {
                    return res;
                }
                File f2 = FileLoader.getInstance(currentAccount).getPathToAttach(loc, null, false, true);
                if (f2 != null && !f2.equals(f)) {
                    return tryRescueCandidateFile(f2, "avatar_" + dialogId, "jpg", null);
                }
            }
        } catch (Throwable ignore) {
        }
        return "";
    }

    @NonNull
    public static String rescueOrDecryptToSavedIfNeeded(@Nullable File candidate, @NonNull String prefix, @NonNull String fallbackExt, @Nullable String preferredName) {
        if (candidate == null || TextUtils.isEmpty(candidate.getPath()) || isTempDownloadFile(candidate)) {
            return "";
        }
        try {
            File encFile = candidate.getName().endsWith(".enc") ? candidate : new File(candidate.getAbsolutePath() + ".enc");
            String rawBaseName = candidate.getName().endsWith(".enc")
                    ? candidate.getName().substring(0, candidate.getName().length() - 4)
                    : candidate.getName();
            File keyFile = new File(FileLoader.getInternalCacheDir(), rawBaseName + ".enc.key");
            if (encFile.exists() && encFile.length() > 0 && keyFile.exists()) {
                String res = copyOrDecryptToSavedAttachments(encFile, keyFile, prefix, fallbackExt, preferredName);
                if (!TextUtils.isEmpty(res)) {
                    return res;
                }
            }
            if (candidate.exists() && candidate.isFile() && candidate.length() > 0 && !candidate.getName().endsWith(".enc")) {
                File savedDir = getSavedAttachmentsDir();
                if (candidate.getParentFile() != null && candidate.getParentFile().equals(savedDir)) {
                    return candidate.getAbsolutePath();
                }
                return copyOrDecryptToSavedAttachments(candidate, null, prefix, fallbackExt, preferredName);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return "";
    }

    @NonNull
    private String tryRescueCandidateFile(@Nullable File baseFile, String prefix, String fallbackExt, @Nullable String preferredName) {
        return rescueOrDecryptToSavedIfNeeded(baseFile, prefix, fallbackExt, preferredName);
    }

    @NonNull
    private static String copyOrDecryptToSavedAttachments(
            @NonNull File sourceFile,
            @Nullable File encKeyFile,
            @NonNull String prefix,
            @Nullable String fallbackExt,
            @Nullable String preferredName
    ) {
        try {
            File dir = getSavedAttachmentsDir();
            String ext = fallbackExt != null ? fallbackExt : "";
            String nameForExt = !TextUtils.isEmpty(preferredName) ? preferredName : sourceFile.getName();
            if (nameForExt.endsWith(".enc")) {
                nameForExt = nameForExt.substring(0, nameForExt.length() - 4);
            }
            int dot = nameForExt.lastIndexOf('.');
            if (dot >= 0 && dot < nameForExt.length() - 1) {
                String cand = nameForExt.substring(dot + 1).replaceAll("[^A-Za-z0-9]", "");
                if (!TextUtils.isEmpty(cand) && cand.length() <= 8) {
                    ext = cand;
                }
            }
            String safeExt = TextUtils.isEmpty(ext) ? "dat" : ext;
            String shortUuid = UUID.randomUUID().toString().substring(0, 8);
            File dst = new File(dir, prefix + "_" + shortUuid + "." + safeExt);

            long copyStartNs = System.nanoTime();
            long copiedBytes = 0L;
            try (InputStream in = (encKeyFile != null && encKeyFile.exists())
                    ? new EncryptedFileInputStream(sourceFile, encKeyFile)
                    : new FileInputStream(sourceFile);
                 FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[16384];
                int read;
                while ((read = in.read(buf)) != -1) {
                    out.write(buf, 0, read);
                    copiedBytes += read;
                }
                out.flush();
            }
            if (copiedBytes > 0) {
                MirrlyPowerTelemetry.recordVaultIo(MirrlyPowerTelemetry.VAULT_KIND_DELETED_MSG, copiedBytes, System.nanoTime() - copyStartNs);
            }
            return dst.getAbsolutePath();
        } catch (Throwable t) {
            FileLog.e(t);
            return "";
        }
    }

    @NonNull
    private static String buildPrefix(@NonNull TLRPC.Message message, long fallbackDialogId, int fallbackMsgId) {
        long did = message.dialog_id != 0 ? message.dialog_id : MessageObject.getDialogId(message);
        if (did == 0) {
            did = fallbackDialogId;
        }
        int mid = message.id != 0 ? message.id : fallbackMsgId;
        String kind = resolveMediaKind(message);
        if (TextUtils.isEmpty(kind)) {
            kind = "media";
        }
        return kind + "_" + did + "_" + mid;
    }

    @NonNull
    private static String inferMediaKindFromPath(@Nullable String path) {
        if (TextUtils.isEmpty(path)) {
            return MEDIA_NONE;
        }
        String name = new File(path).getName().toLowerCase(Locale.ROOT);
        if (name.startsWith("round_")) {
            return MEDIA_ROUND;
        }
        if (name.startsWith("video_")) {
            return MEDIA_VIDEO;
        }
        if (name.startsWith("photo_")) {
            return MEDIA_PHOTO;
        }
        if (name.startsWith("voice_")) {
            return MEDIA_VOICE;
        }
        if (name.startsWith("gif_")) {
            return MEDIA_GIF;
        }
        if (name.startsWith("audio_")) {
            return MEDIA_AUDIO;
        }
        if (name.startsWith("sticker_")) {
            return MEDIA_STICKER;
        }
        if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")) {
            return MEDIA_PHOTO;
        }
        if (name.endsWith(".ogg") || name.endsWith(".opus")) {
            return MEDIA_VOICE;
        }
        if (name.endsWith(".mp4") || name.endsWith(".mov") || name.endsWith(".webm")) {
            return MEDIA_VIDEO;
        }
        return MEDIA_DOCUMENT;
    }

    /**
     * Ensures {@code msg.media} holds a playable {@code TL_photo} or {@code TL_document}
     * (including round videos, disappearing videos, and voice notes whose server payload
     * became {@code TL_photoEmpty} / {@code TL_documentEmpty} / {@code TL_messageMediaEmpty}).
     */
    public static void ensurePlayableMedia(
            int account,
            @Nullable TLRPC.Message msg,
            @Nullable String localMediaPath,
            @Nullable String localThumbPath,
            @Nullable String mediaKindHint,
            @Nullable String mimeHint,
            @Nullable String fileNameHint,
            int widthHint,
            int heightHint,
            int durationHint,
            long sizeHint
    ) {
        ensurePlayableMedia(
                account,
                msg,
                localMediaPath,
                localThumbPath,
                mediaKindHint,
                mimeHint,
                fileNameHint,
                widthHint,
                heightHint,
                durationHint,
                sizeHint,
                true
        );
    }

    public static void ensurePlayableMedia(
            int account,
            @Nullable TLRPC.Message msg,
            @Nullable String localMediaPath,
            @Nullable String localThumbPath,
            @Nullable String mediaKindHint,
            @Nullable String mimeHint,
            @Nullable String fileNameHint,
            int widthHint,
            int heightHint,
            int durationHint,
            long sizeHint,
            boolean generateThumbIfMissing
    ) {
        if (msg == null || TextUtils.isEmpty(localMediaPath)) {
            return;
        }
        File mediaFile = new File(localMediaPath);
        if (!mediaFile.exists() || !mediaFile.isFile() || mediaFile.length() <= 0 || isTempDownloadFile(mediaFile)) {
            return;
        }
        msg.attachPath = localMediaPath;
        msg.mirrlySavedAttachPath = localMediaPath;
        msg.ttl = 0;
        msg.destroyTime = 0;
        msg.destroyTimeMillis = 0;
        msg.noforwards = false;
        if (msg.media != null) {
            msg.media.ttl_seconds = 0;
        }

        String kind = !TextUtils.isEmpty(mediaKindHint) ? mediaKindHint : resolveMediaKind(msg);
        if (TextUtils.isEmpty(kind) || (MEDIA_DOCUMENT.equals(kind) && isBurnedMediaPlaceholder(msg))) {
            String fromPath = inferMediaKindFromPath(localMediaPath);
            if (!TextUtils.isEmpty(fromPath)) {
                kind = fromPath;
            }
        }

        if (MEDIA_PHOTO.equals(kind)) {
            boolean needPhoto = !(msg.media instanceof TLRPC.TL_messageMediaPhoto)
                    || msg.media.photo == null
                    || msg.media.photo instanceof TLRPC.TL_photoEmpty
                    || msg.media.photo.sizes == null
                    || msg.media.photo.sizes.isEmpty();
            if (needPhoto) {
                TLRPC.TL_photo regenerated = generateThumbIfMissing
                        ? SendMessagesHelper.getInstance(account).generatePhotoSizes(localMediaPath, null)
                        : null;
                if (regenerated == null) {
                    regenerated = new TLRPC.TL_photo();
                    regenerated.date = msg.date != 0 ? msg.date : (int) (System.currentTimeMillis() / 1000L);
                    regenerated.sizes = new ArrayList<>();
                    TLRPC.TL_photoSize ps = new TLRPC.TL_photoSize();
                    ps.type = "y";
                    ps.w = widthHint > 0 ? widthHint : 1280;
                    ps.h = heightHint > 0 ? heightHint : 1280;
                    ps.size = (int) Math.min(Integer.MAX_VALUE, Math.max(1L, mediaFile.length()));
                    ps.location = new TLRPC.TL_fileLocationUnavailable();
                    regenerated.sizes.add(ps);
                }
                if (!(msg.media instanceof TLRPC.TL_messageMediaPhoto)) {
                    TLRPC.TL_messageMediaPhoto mp = new TLRPC.TL_messageMediaPhoto();
                    mp.flags |= 1;
                    mp.photo = regenerated;
                    msg.media = mp;
                } else {
                    msg.media.photo = regenerated;
                    msg.media.flags |= 1;
                }
                msg.media.ttl_seconds = 0;
                msg.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA;
            }
            return;
        }

        if (MEDIA_NONE.equals(kind) || MirrlyDeletedPolicy.isMissingMediaKind(kind) || MEDIA_GEO.equals(kind) || MEDIA_CONTACT.equals(kind) || MEDIA_POLL.equals(kind)) {
            return;
        }

        boolean isVideoLike = MEDIA_VIDEO.equals(kind) || MEDIA_ROUND.equals(kind) || MEDIA_GIF.equals(kind);
        boolean isAudioLike = MEDIA_VOICE.equals(kind) || MEDIA_AUDIO.equals(kind);

        boolean needDoc = !(msg.media instanceof TLRPC.TL_messageMediaDocument)
                || msg.media.document == null
                || msg.media.document instanceof TLRPC.TL_documentEmpty
                || msg.media.document.attributes == null
                || msg.media.document.attributes.isEmpty();
        if (!needDoc) {
            msg.media.document.localPath = localMediaPath;
            if (generateThumbIfMissing && isVideoLike && (msg.media.document.thumbs == null || msg.media.document.thumbs.isEmpty())) {
                try {
                    Bitmap thumbBmp = null;
                    if (!TextUtils.isEmpty(localThumbPath) && new File(localThumbPath).exists()) {
                        thumbBmp = ImageLoader.loadBitmap(localThumbPath, null, 320, 320, true);
                    }
                    if (thumbBmp == null) {
                        thumbBmp = SendMessagesHelper.createVideoThumbnail(localMediaPath, MediaStore.Video.Thumbnails.MINI_KIND);
                    }
                    if (thumbBmp != null) {
                        TLRPC.PhotoSize ps = ImageLoader.scaleAndSaveImage(thumbBmp, 320, 320, 80, false);
                        if (ps != null) {
                            if (msg.media.document.thumbs == null) {
                                msg.media.document.thumbs = new ArrayList<>();
                            }
                            msg.media.document.thumbs.add(ps);
                            msg.media.document.flags |= 1;
                        }
                        thumbBmp.recycle();
                    }
                } catch (Throwable ignore) {
                }
            }
            return;
        }

        int w = Math.max(0, widthHint);
        int h = Math.max(0, heightHint);
        double durationSec = Math.max(0, durationHint);

        if (generateThumbIfMissing && ((isVideoLike && (w <= 0 || h <= 0 || durationSec <= 0)) || (isAudioLike && durationSec <= 0))) {
            MediaMetadataRetriever mmr = null;
            try {
                mmr = new MediaMetadataRetriever();
                mmr.setDataSource(localMediaPath);
                String durStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (!TextUtils.isEmpty(durStr)) {
                    durationSec = Math.max(durationSec, Long.parseLong(durStr) / 1000.0);
                }
                if (isVideoLike) {
                    String wStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                    String hStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                    String rotStr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                    int vw = !TextUtils.isEmpty(wStr) ? Integer.parseInt(wStr) : 0;
                    int vh = !TextUtils.isEmpty(hStr) ? Integer.parseInt(hStr) : 0;
                    int rot = !TextUtils.isEmpty(rotStr) ? Integer.parseInt(rotStr) : 0;
                    if (rot == 90 || rot == 270) {
                        int tmp = vw;
                        vw = vh;
                        vh = tmp;
                    }
                    if (vw > 0 && vh > 0) {
                        w = vw;
                        h = vh;
                    }
                }
            } catch (Throwable ignore) {
            } finally {
                if (mmr != null) {
                    try {
                        mmr.release();
                    } catch (Throwable ignore) {
                    }
                }
            }
        }

        TLRPC.TL_document doc = new TLRPC.TL_document();
        doc.id = 0;
        doc.access_hash = 0;
        doc.file_reference = new byte[0];
        doc.date = msg.date != 0 ? msg.date : (int) (System.currentTimeMillis() / 1000L);
        doc.size = mediaFile.length() > 0 ? mediaFile.length() : Math.max(0L, sizeHint);
        doc.localPath = localMediaPath;

        String mime = !TextUtils.isEmpty(mimeHint) ? mimeHint : "";
        if (TextUtils.isEmpty(mime)) {
            if (isVideoLike) {
                mime = "video/mp4";
            } else if (MEDIA_VOICE.equals(kind)) {
                mime = "audio/ogg";
            } else if (MEDIA_AUDIO.equals(kind)) {
                mime = "audio/mpeg";
            } else if (MEDIA_STICKER.equals(kind)) {
                mime = "image/webp";
            } else {
                String ext = FileLoader.getFileExtension(mediaFile);
                if (!TextUtils.isEmpty(ext)) {
                    String mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT));
                    if (!TextUtils.isEmpty(mapped)) {
                        mime = mapped;
                    }
                }
                if (TextUtils.isEmpty(mime)) {
                    mime = "application/octet-stream";
                }
            }
        }
        doc.mime_type = mime;

        if (isVideoLike) {
            TLRPC.TL_documentAttributeVideo attrVideo = new TLRPC.TL_documentAttributeVideo();
            attrVideo.round_message = MEDIA_ROUND.equals(kind);
            attrVideo.supports_streaming = true;
            if (attrVideo.round_message) {
                int side = w > 0 ? Math.min(w, h > 0 ? h : w) : 384;
                attrVideo.w = side;
                attrVideo.h = side;
            } else {
                attrVideo.w = w > 0 ? w : 720;
                attrVideo.h = h > 0 ? h : 1280;
            }
            attrVideo.duration = durationSec > 0 ? durationSec : 1.0;
            doc.attributes.add(attrVideo);
            if (MEDIA_GIF.equals(kind)) {
                doc.attributes.add(new TLRPC.TL_documentAttributeAnimated());
            }
            if (generateThumbIfMissing) {
                try {
                    Bitmap thumbBmp = null;
                    if (!TextUtils.isEmpty(localThumbPath) && new File(localThumbPath).exists()) {
                        thumbBmp = ImageLoader.loadBitmap(localThumbPath, null, 320, 320, true);
                    }
                    if (thumbBmp == null) {
                        thumbBmp = SendMessagesHelper.createVideoThumbnail(localMediaPath, MediaStore.Video.Thumbnails.MINI_KIND);
                    }
                    if (thumbBmp != null) {
                        TLRPC.PhotoSize ps = ImageLoader.scaleAndSaveImage(thumbBmp, 320, 320, 80, false);
                        if (ps != null) {
                            doc.thumbs.add(ps);
                            doc.flags |= 1;
                        }
                        thumbBmp.recycle();
                    }
                } catch (Throwable ignore) {
                }
            }
        } else if (isAudioLike) {
            TLRPC.TL_documentAttributeAudio attrAudio = new TLRPC.TL_documentAttributeAudio();
            attrAudio.voice = MEDIA_VOICE.equals(kind);
            attrAudio.duration = durationSec > 0 ? durationSec : 1.0;
            doc.attributes.add(attrAudio);
        } else if (MEDIA_STICKER.equals(kind)) {
            TLRPC.TL_documentAttributeSticker attrSticker = new TLRPC.TL_documentAttributeSticker();
            attrSticker.alt = "";
            attrSticker.stickerset = new TLRPC.TL_inputStickerSetEmpty();
            doc.attributes.add(attrSticker);
        }

        String displayName = !TextUtils.isEmpty(fileNameHint) ? fileNameHint : mediaFile.getName();
        if (!TextUtils.isEmpty(displayName)) {
            TLRPC.TL_documentAttributeFilename attrName = new TLRPC.TL_documentAttributeFilename();
            attrName.file_name = displayName;
            doc.attributes.add(attrName);
        }

        TLRPC.TL_messageMediaDocument mediaDoc = (msg.media instanceof TLRPC.TL_messageMediaDocument)
                ? (TLRPC.TL_messageMediaDocument) msg.media
                : new TLRPC.TL_messageMediaDocument();
        mediaDoc.flags |= 1;
        mediaDoc.document = doc;
        mediaDoc.ttl_seconds = 0;
        if (MEDIA_ROUND.equals(kind) || MEDIA_VIDEO.equals(kind)) {
            mediaDoc.video = MEDIA_VIDEO.equals(kind);
            mediaDoc.round = MEDIA_ROUND.equals(kind);
        } else if (MEDIA_VOICE.equals(kind)) {
            mediaDoc.voice = true;
        }
        msg.media = mediaDoc;
        msg.flags |= TLRPC.MESSAGE_FLAG_HAS_MEDIA;
    }

    // =============================================================================================
    // Public Downloads directory mirroring: Download/MirrlyGram/saved attachments/
    // =============================================================================================

    public static final String PUBLIC_SAVED_SUBDIR = "MirrlyGram/saved attachments";

    @NonNull
    private static String buildPublicDisplayName(
            @NonNull File srcFile,
            @Nullable String mediaKind,
            @Nullable String originalFileName,
            int sendDateSec,
            long dialogId,
            int msgId
    ) {
        String ext = FileLoader.getFileExtension(srcFile);
        if (TextUtils.isEmpty(ext) || "dat".equalsIgnoreCase(ext) || "bin".equalsIgnoreCase(ext)) {
            if (MEDIA_PHOTO.equals(mediaKind)) {
                ext = "jpg";
            } else if (MEDIA_VIDEO.equals(mediaKind) || MEDIA_ROUND.equals(mediaKind) || MEDIA_GIF.equals(mediaKind)) {
                ext = "mp4";
            } else if (MEDIA_VOICE.equals(mediaKind)) {
                ext = "ogg";
            } else if (MEDIA_AUDIO.equals(mediaKind)) {
                ext = "mp3";
            } else if (MEDIA_STICKER.equals(mediaKind)) {
                ext = "webp";
            } else if (TextUtils.isEmpty(ext)) {
                ext = "bin";
            }
        }
        String tag = Math.abs(dialogId) + "_" + Math.abs(msgId);
        if (!TextUtils.isEmpty(originalFileName)) {
            String clean = originalFileName.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            if (!TextUtils.isEmpty(clean)) {
                int dot = clean.lastIndexOf('.');
                if (dot > 0) {
                    return clean.substring(0, dot) + "_" + tag + clean.substring(dot);
                }
                return clean + "_" + tag + "." + ext;
            }
        }
        String prefix = "FILE";
        if (MEDIA_PHOTO.equals(mediaKind)) {
            prefix = "IMG";
        } else if (MEDIA_ROUND.equals(mediaKind)) {
            prefix = "ROUND";
        } else if (MEDIA_VIDEO.equals(mediaKind)) {
            prefix = "VID";
        } else if (MEDIA_VOICE.equals(mediaKind)) {
            prefix = "VOICE";
        } else if (MEDIA_AUDIO.equals(mediaKind)) {
            prefix = "AUDIO";
        } else if (MEDIA_GIF.equals(mediaKind)) {
            prefix = "GIF";
        } else if (MEDIA_STICKER.equals(mediaKind)) {
            prefix = "STICKER";
        }
        long ts = sendDateSec > 0 ? sendDateSec * 1000L : srcFile.lastModified();
        String datePart = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new java.util.Date(ts));
        return prefix + "_" + datePart + "_" + tag + "." + ext;
    }

    @NonNull
    private static String resolveSafeMimeType(@NonNull File file, @Nullable String mimeHint, @Nullable String mediaKind) {
        if (!TextUtils.isEmpty(mimeHint) && !"application/octet-stream".equalsIgnoreCase(mimeHint)) {
            return mimeHint;
        }
        if (MEDIA_PHOTO.equals(mediaKind)) {
            return "image/jpeg";
        }
        if (MEDIA_VIDEO.equals(mediaKind) || MEDIA_ROUND.equals(mediaKind) || MEDIA_GIF.equals(mediaKind)) {
            return "video/mp4";
        }
        if (MEDIA_VOICE.equals(mediaKind)) {
            return "audio/ogg";
        }
        if (MEDIA_AUDIO.equals(mediaKind)) {
            return "audio/mpeg";
        }
        if (MEDIA_STICKER.equals(mediaKind)) {
            return "image/webp";
        }
        String ext = FileLoader.getFileExtension(file);
        if (!TextUtils.isEmpty(ext)) {
            String mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT));
            if (!TextUtils.isEmpty(mapped)) {
                return mapped;
            }
        }
        return "application/octet-stream";
    }

    @Nullable
    public static Uri exportFileToPublicSavedAttachments(
            @NonNull File sourceFile,
            @Nullable String preferredDisplayName,
            @Nullable String mimeType,
            boolean overwriteOrDeduplicate
    ) {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null || !sourceFile.exists() || !sourceFile.isFile() || sourceFile.length() <= 0) {
            return null;
        }
        String displayName = !TextUtils.isEmpty(preferredDisplayName)
                ? preferredDisplayName.replaceAll("[\\\\/:*?\"<>|]", "_").trim()
                : sourceFile.getName();
        if (TextUtils.isEmpty(displayName)) {
            displayName = sourceFile.getName();
        }

        try {
            File targetDir = getPublicSavedAttachmentsDir();
            File dstFile = new File(targetDir, displayName);
            if (overwriteOrDeduplicate && dstFile.exists() && dstFile.length() > 0) {
                return Uri.fromFile(dstFile);
            }
            if (!overwriteOrDeduplicate && dstFile.exists()) {
                int dot = displayName.lastIndexOf('.');
                String stem = dot > 0 ? displayName.substring(0, dot) : displayName;
                String extPart = dot > 0 ? displayName.substring(dot) : "";
                for (int n = 1; n <= 50; n++) {
                    File cand = new File(targetDir, stem + " (" + n + ")" + extPart);
                    if (!cand.exists()) {
                        dstFile = cand;
                        break;
                    }
                }
            }

            boolean directCopied = false;
            try (InputStream in = new FileInputStream(sourceFile);
                 FileOutputStream out = new FileOutputStream(dstFile)) {
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) != -1) {
                    out.write(buf, 0, r);
                }
                out.flush();
                directCopied = true;
            } catch (Throwable t) {
                FileLog.e(t);
            }

            if (directCopied && dstFile.exists() && dstFile.length() > 0) {
                AndroidUtilities.createEmptyFile(new File(targetDir, ".nomedia"));
                return Uri.fromFile(dstFile);
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = ctx.getContentResolver();
                Uri collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                String relPath = Environment.DIRECTORY_DOWNLOADS + "/" + PUBLIC_SAVED_SUBDIR + "/";
                if (overwriteOrDeduplicate) {
                    try (Cursor existing = resolver.query(
                            collection,
                            new String[]{MediaStore.Downloads._ID, MediaStore.MediaColumns.SIZE},
                            MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " = ?",
                            new String[]{"%" + PUBLIC_SAVED_SUBDIR + "%", displayName},
                            null
                    )) {
                        if (existing != null && existing.moveToFirst()) {
                            long id = existing.getLong(0);
                            long sz = existing.getLong(1);
                            if (sz > 0) {
                                return ContentUris.withAppendedId(collection, id);
                            }
                        }
                    } catch (Throwable ignore) {
                    }
                }
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
                // Safe non-media MIME type: prevents MediaStore from treating saved attachments as gallery pictures/videos
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath);
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);

                Uri dstUri = resolver.insert(collection, cv);
                if (dstUri == null) {
                    return null;
                }
                boolean copied = false;
                try (InputStream in = new FileInputStream(sourceFile);
                     OutputStream out = resolver.openOutputStream(dstUri)) {
                    if (out != null) {
                        byte[] buf = new byte[65536];
                        int r;
                        while ((r = in.read(buf)) != -1) {
                            out.write(buf, 0, r);
                        }
                        out.flush();
                        copied = true;
                    }
                } catch (Throwable t) {
                    FileLog.e(t);
                }
                if (!copied) {
                    try {
                        resolver.delete(dstUri, null, null);
                    } catch (Throwable ignore) {
                    }
                    return null;
                }
                ContentValues doneCv = new ContentValues();
                doneCv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                resolver.update(dstUri, doneCv, null, null);
                try {
                    AndroidUtilities.createEmptyFile(new File(targetDir, ".nomedia"));
                } catch (Throwable ignore) {
                }
                return dstUri;
            }
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
        return null;
    }

    public static void exportSavedAttachmentToPublicDownloadsAsync(
            @Nullable String localMediaPath,
            @Nullable String mediaKind,
            @Nullable String originalFileName,
            @Nullable String mimeType,
            int sendDateSec,
            long dialogId,
            int msgId
    ) {
        if (TextUtils.isEmpty(localMediaPath)) {
            return;
        }
        final String dedupeKey = dialogId + "_" + msgId + "_" + localMediaPath;
        if (!EXPORTED_PUBLIC_KEYS.add(dedupeKey)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            File f = new File(localMediaPath);
            if (!f.exists() || f.length() <= 0) {
                EXPORTED_PUBLIC_KEYS.remove(dedupeKey);
                return;
            }
            String pubName = buildPublicDisplayName(f, mediaKind, originalFileName, sendDateSec, dialogId, msgId);
            Uri uri = exportFileToPublicSavedAttachments(f, pubName, mimeType, true);
            if (uri == null) {
                EXPORTED_PUBLIC_KEYS.remove(dedupeKey);
            }
        });
    }

    public static void saveFileToPublicSavedAttachmentsAsync(
            @Nullable String localMediaPath,
            @Nullable String mediaKind,
            @Nullable String preferredName,
            @Nullable String mimeType,
            int sendDateSec,
            long dialogId,
            int msgId,
            @Nullable Utilities.Callback<Uri> onSavedUi
    ) {
        if (TextUtils.isEmpty(localMediaPath)) {
            if (onSavedUi != null) {
                AndroidUtilities.runOnUIThread(() -> onSavedUi.run(null));
            }
            return;
        }
        new Thread(() -> {
            File f = new File(localMediaPath);
            String pubName = buildPublicDisplayName(f, mediaKind, preferredName, sendDateSec, dialogId, msgId);
            Uri uri = exportFileToPublicSavedAttachments(f, pubName, mimeType, true);
            if (onSavedUi != null) {
                AndroidUtilities.runOnUIThread(() -> onSavedUi.run(uri));
            }
        }).start();
    }

    private void syncExistingAttachmentsToPublicDownloadsAsync() {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                List<DeletedRecord> all;
                synchronized (dbLock) {
                    SQLiteDatabase db = getDbLocked(false);
                    if (db == null) {
                        return;
                    }
                    all = new ArrayList<>();
                    try (Cursor c = db.rawQuery(
                            "SELECT uid, dialog_id, msg_id, grouped_id, sender_id, peer_title, sender_name, msg_text, send_date, deleted_at, deleted_by_me, is_ephemeral, media_kind, file_name, mime_type, media_duration, media_size, media_w, media_h, local_media_path, local_thumb_path, msg_tl_blob FROM " + TABLE_DELETED + " WHERE local_media_path IS NOT NULL AND local_media_path != '' ORDER BY deleted_at DESC LIMIT 300",
                            null
                    )) {
                        while (c.moveToNext()) {
                            all.add(readRecordFromCursor(c));
                        }
                    }
                }
                for (int i = 0; i < all.size(); i++) {
                    DeletedRecord rec = all.get(i);
                    if (rec.hasLocalFile()) {
                        String key = rec.dialogId + "_" + rec.msgId + "_" + rec.localMediaPath;
                        if (EXPORTED_PUBLIC_KEYS.add(key)) {
                            File src = new File(rec.localMediaPath);
                            String pubName = buildPublicDisplayName(src, rec.mediaKind, rec.fileName, rec.sendDate > 0 ? rec.sendDate : rec.deletedAt, rec.dialogId, rec.msgId);
                            exportFileToPublicSavedAttachments(src, pubName, rec.mimeType, true);
                        }
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    // =============================================================================================
    // Reliable Forwarding / Resending for Deleted & Ephemeral Records (Text, Photo, Video, Round, Voice, Docs)
    // =============================================================================================

    private static void ensureTargetPeerLoaded(int account, long targetDialogId) {
        MessagesController mc = MessagesController.getInstance(account);
        MessagesStorage ms = MessagesStorage.getInstance(account);
        MirrlyDeletedChatsStorage.getInstance(account).hydratePeersIntoMemory();
        if (DialogObject.isEncryptedDialog(targetDialogId)) {
            return;
        }
        if (DialogObject.isUserDialog(targetDialogId)) {
            if (targetDialogId == UserConfig.getInstance(account).getClientUserId()) {
                TLRPC.User self = UserConfig.getInstance(account).getCurrentUser();
                if (self != null) {
                    mc.putUser(self, true);
                }
                return;
            }
            if (mc.getUser(targetDialogId) == null) {
                TLRPC.User u = ms.getUserSync(targetDialogId);
                if (u != null) {
                    mc.putUser(u, true);
                }
            }
        } else if (DialogObject.isChatDialog(targetDialogId)) {
            long chatId = -targetDialogId;
            if (mc.getChat(chatId) == null) {
                TLRPC.Chat c = ms.getChatSync(chatId);
                if (c != null) {
                    mc.putChat(c, true);
                }
            }
        }
    }

    @Nullable
    public static MessageObject buildTopicReplyTopMessage(int account, long targetDialogId, long topicId) {
        if (topicId == 0 || !DialogObject.isChatDialog(targetDialogId)) {
            return null;
        }
        TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-targetDialogId);
        if (chat == null || !chat.forum) {
            return null;
        }
        TLRPC.TL_forumTopic topic = MessagesController.getInstance(account).getTopicsController().findTopic(-targetDialogId, topicId);
        if (topic != null && topic.topicStartMessage != null) {
            return new MessageObject(account, topic.topicStartMessage, false, false);
        }
        TLRPC.TL_messageService syntheticTop = new TLRPC.TL_messageService();
        syntheticTop.id = (int) topicId;
        syntheticTop.dialog_id = targetDialogId;
        syntheticTop.peer_id = MessagesController.getInstance(account).getPeer(targetDialogId);
        TLRPC.TL_messageActionTopicCreate action = new TLRPC.TL_messageActionTopicCreate();
        action.title = topic != null && topic.title != null ? topic.title : "";
        syntheticTop.action = action;
        return new MessageObject(account, syntheticTop, false, false);
    }

    public static void forwardRecordsToDialog(
            int account,
            long targetDialogId,
            long topicId,
            @NonNull List<DeletedRecord> records,
            @Nullable CharSequence commentMessage,
            boolean notify,
            int scheduleDate
    ) {
        if (targetDialogId == 0 || records.isEmpty()) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            ensureTargetPeerLoaded(account, targetDialogId);
            AndroidUtilities.runOnUIThread(() -> {
                MessageObject replyTop = buildTopicReplyTopMessage(account, targetDialogId, topicId);
                if (!TextUtils.isEmpty(commentMessage)) {
                    SendMessagesHelper.SendMessageParams commentParams = SendMessagesHelper.SendMessageParams.of(
                            commentMessage.toString(), targetDialogId, replyTop, replyTop, null, true, null, null, null, notify, scheduleDate, 0, null, false
                    );
                    SendMessagesHelper.getInstance(account).sendMessage(commentParams);
                }
                for (int i = 0; i < records.size(); i++) {
                    DeletedRecord rec = records.get(i);
                    if (rec != null) {
                        sendDeletedRecordInternalOnUi(account, targetDialogId, replyTop, rec, notify, scheduleDate);
                    }
                }
            });
        });
    }

    private static boolean hasDownloadableFileMedia(@Nullable TLRPC.Message m) {
        if (m == null || m.media == null || m.media instanceof TLRPC.TL_messageMediaEmpty) {
            return false;
        }
        if (m.media instanceof TLRPC.TL_messageMediaPhoto && m.media.photo != null
                && m.media.photo.sizes != null && !m.media.photo.sizes.isEmpty()) {
            return true;
        }
        TLRPC.Document doc = MessageObject.getDocument(m);
        if (doc != null) {
            return !MessageObject.isStickerDocument(doc) && !MessageObject.isAnimatedStickerDocument(doc, true);
        }
        return false;
    }

    public static boolean forwardProtectedMessageObject(
            int account,
            @Nullable MessageObject msgObj,
            long targetDialogId,
            @Nullable MessageObject replyTop,
            boolean hideCaption,
            boolean notify,
            int scheduleDate
    ) {
        if (msgObj == null || msgObj.messageOwner == null || targetDialogId == 0) {
            return false;
        }
        if (msgObj.isMirrlyDeleted()
                || (msgObj.getId() < 0 && !TextUtils.isEmpty(msgObj.messageOwner.mirrlySavedAttachPath))) {
            return forwardDeletedMessageObject(account, msgObj, targetDialogId, replyTop, hideCaption, notify, scheduleDate);
        }
        TLRPC.Message m = msgObj.messageOwner;
        if (!hasDownloadableFileMedia(m)) {
            if (m.media instanceof TLRPC.TL_messageMediaPoll && ((TLRPC.TL_messageMediaPoll) m.media).poll != null) {
                TLRPC.Poll poll = ((TLRPC.TL_messageMediaPoll) m.media).poll;
                StringBuilder sb = new StringBuilder();
                if (poll.question != null && !TextUtils.isEmpty(poll.question.text)) {
                    sb.append(poll.question.text);
                }
                if (poll.answers != null) {
                    for (int i = 0; i < poll.answers.size(); i++) {
                        TLRPC.PollAnswer ans = poll.answers.get(i);
                        if (ans != null && ans.text != null && !TextUtils.isEmpty(ans.text.text)) {
                            if (sb.length() > 0) sb.append('\n');
                            sb.append("- ").append(ans.text.text);
                        }
                    }
                }
                String pollText = sb.toString();
                if (!TextUtils.isEmpty(pollText)) {
                    Utilities.globalQueue.postRunnable(() -> {
                        ensureTargetPeerLoaded(account, targetDialogId);
                        AndroidUtilities.runOnUIThread(() -> {
                            SendMessagesHelper.SendMessageParams p = SendMessagesHelper.SendMessageParams.of(
                                    pollText, targetDialogId, replyTop, replyTop, null, true, null, null, null, notify, scheduleDate, 0, null, false
                            );
                            SendMessagesHelper.getInstance(account).sendMessage(p);
                        });
                    });
                    return true;
                }
            }
            return forwardDeletedMessageObject(account, msgObj, targetDialogId, replyTop, hideCaption, notify, scheduleDate);
        }

        String existingPath = !TextUtils.isEmpty(m.mirrlySavedAttachPath) && new File(m.mirrlySavedAttachPath).exists()
                ? m.mirrlySavedAttachPath
                : (!TextUtils.isEmpty(m.attachPath) && new File(m.attachPath).exists() ? m.attachPath : "");
        if (TextUtils.isEmpty(existingPath)) {
            File resolved = FileLoader.getInstance(account).getPathToMessage(m);
            if (resolved != null && resolved.exists() && resolved.length() > 0) {
                existingPath = rescueOrDecryptToSavedIfNeeded(resolved, "fwd_" + m.dialog_id + "_" + m.id, resolveFallbackExtension(m), resolveFileName(m));
            }
        }
        if (!TextUtils.isEmpty(existingPath) && new File(existingPath).exists() && new File(existingPath).length() > 0) {
            return forwardDeletedMessageObject(account, msgObj, targetDialogId, replyTop, hideCaption, notify, scheduleDate);
        }

        downloadAndForwardProtectedMedia(account, msgObj, targetDialogId, replyTop, hideCaption, notify, scheduleDate);
        return true;
    }

    private static void downloadAndForwardProtectedMedia(
            int account,
            @NonNull MessageObject msgObj,
            long targetDialogId,
            @Nullable MessageObject replyTop,
            boolean hideCaption,
            boolean notify,
            int scheduleDate
    ) {
        final TLRPC.Message m = msgObj.messageOwner;
        final String attachName;
        final TLRPC.PhotoSize photoSize;
        final ImageLocation photoLoc;
        final TLRPC.Document doc;

        if (m.media instanceof TLRPC.TL_messageMediaPhoto && m.media.photo != null) {
            photoSize = FileLoader.getClosestPhotoSizeWithSize(m.media.photo.sizes, AndroidUtilities.getPhotoSize());
            photoLoc = photoSize != null ? ImageLocation.getForPhoto(photoSize, m.media.photo) : null;
            doc = null;
            attachName = photoSize != null ? FileLoader.getAttachFileName(photoSize) : null;
        } else {
            photoSize = null;
            photoLoc = null;
            doc = MessageObject.getDocument(m);
            attachName = doc != null ? FileLoader.getAttachFileName(doc) : null;
        }

        if (TextUtils.isEmpty(attachName)) {
            forwardDeletedMessageObject(account, msgObj, targetDialogId, replyTop, hideCaption, notify, scheduleDate);
            return;
        }

        AndroidUtilities.runOnUIThread(() -> {
            File existing = photoSize != null
                    ? FileLoader.getInstance(account).getPathToAttach(photoSize, true)
                    : FileLoader.getInstance(account).getPathToAttach(doc, true);
            if (existing != null && existing.exists() && existing.length() > 0) {
                sendProtectedResolvedFile(account, m, existing, targetDialogId, replyTop, hideCaption, notify, scheduleDate);
                return;
            }

            try {
                org.telegram.ui.Components.BulletinFactory.global()
                        .createSimpleBulletin(
                                org.telegram.messenger.R.raw.info,
                                org.telegram.messenger.LocaleController.getString(org.telegram.messenger.R.string.MirrlyForwardPreparingMedia)
                        )
                        .show();
            } catch (Throwable ignore) {
            }

            final NotificationCenter nc = NotificationCenter.getInstance(account);
            final boolean[] completed = new boolean[1];
            final NotificationCenter.NotificationCenterDelegate[] holder = new NotificationCenter.NotificationCenterDelegate[1];
            final Runnable timeoutRunnable = () -> {
                if (completed[0]) return;
                completed[0] = true;
                if (holder[0] != null) {
                    nc.removeObserver(holder[0], NotificationCenter.fileLoaded);
                    nc.removeObserver(holder[0], NotificationCenter.fileLoadFailed);
                }
            };
            holder[0] = (id, acc, args) -> {
                if (completed[0] || args == null || args.length == 0 || !(args[0] instanceof String)) {
                    return;
                }
                if (!TextUtils.equals(attachName, (String) args[0])) {
                    return;
                }
                completed[0] = true;
                AndroidUtilities.cancelRunOnUIThread(timeoutRunnable);
                nc.removeObserver(holder[0], NotificationCenter.fileLoaded);
                nc.removeObserver(holder[0], NotificationCenter.fileLoadFailed);
                if (id == NotificationCenter.fileLoaded) {
                    File loadedFile = (args.length > 1 && args[1] instanceof File) ? (File) args[1] : FileLoader.getInstance(account).getPathToMessage(m);
                    if (loadedFile != null && loadedFile.exists() && loadedFile.length() > 0) {
                        sendProtectedResolvedFile(account, m, loadedFile, targetDialogId, replyTop, hideCaption, notify, scheduleDate);
                    }
                }
            };
            nc.addObserver(holder[0], NotificationCenter.fileLoaded);
            nc.addObserver(holder[0], NotificationCenter.fileLoadFailed);
            AndroidUtilities.runOnUIThread(timeoutRunnable, 90_000L);

            if (photoLoc != null) {
                FileLoader.getInstance(account).loadFile(photoLoc, msgObj, "jpg", FileLoader.PRIORITY_HIGH, 1);
            } else if (doc != null) {
                FileLoader.getInstance(account).loadFile(doc, msgObj, FileLoader.PRIORITY_HIGH, 1);
            }
        });
    }

    private static void sendProtectedResolvedFile(
            int account,
            @NonNull TLRPC.Message m,
            @NonNull File resolved,
            long targetDialogId,
            @Nullable MessageObject replyTop,
            boolean hideCaption,
            boolean notify,
            int scheduleDate
    ) {
        Utilities.globalQueue.postRunnable(() -> {
            String localPath = rescueOrDecryptToSavedIfNeeded(resolved, "fwd_" + m.dialog_id + "_" + m.id, resolveFallbackExtension(m), resolveFileName(m));
            int[] whd = resolveMediaDimsAndDuration(m);
            DeletedRecord tempRec = new DeletedRecord(
                    "fwd_" + m.dialog_id + "_" + m.id,
                    m.dialog_id,
                    m.id,
                    m.grouped_id,
                    resolveSenderId(m, m.dialog_id),
                    "",
                    "",
                    hideCaption ? "" : (m.message != null ? m.message : ""),
                    m.date,
                    m.mirrlyDeletedAt,
                    m.mirrlyDeletedByMe,
                    isEphemeralOrOnce(m),
                    resolveMediaKind(m),
                    resolveFileName(m),
                    resolveMimeType(m),
                    whd[2],
                    resolveMediaSize(m, localPath),
                    whd[0],
                    whd[1],
                    localPath,
                    "",
                    serializeTlObject(m)
            );
            ensureTargetPeerLoaded(account, targetDialogId);
            AndroidUtilities.runOnUIThread(() -> sendDeletedRecordInternalOnUi(account, targetDialogId, replyTop, tempRec, notify, scheduleDate));
        });
    }

    public static boolean forwardDeletedMessageObject(
            int account,
            @Nullable MessageObject msgObj,
            long targetDialogId,
            @Nullable MessageObject replyTop,
            boolean hideCaption,
            boolean notify,
            int scheduleDate
    ) {
        if (msgObj == null || msgObj.messageOwner == null || targetDialogId == 0) {
            return false;
        }
        TLRPC.Message m = msgObj.messageOwner;
        String localPath = !TextUtils.isEmpty(m.mirrlySavedAttachPath) && new File(m.mirrlySavedAttachPath).exists()
                ? m.mirrlySavedAttachPath
                : (!TextUtils.isEmpty(m.attachPath) && new File(m.attachPath).exists() ? m.attachPath : "");
        if (TextUtils.isEmpty(localPath)) {
            File resolved = FileLoader.getInstance(account).getPathToMessage(m);
            if (resolved != null) {
                localPath = rescueOrDecryptToSavedIfNeeded(resolved, "fwd_" + m.dialog_id + "_" + m.id, resolveFallbackExtension(m), resolveFileName(m));
            }
        }
        int[] whd = resolveMediaDimsAndDuration(m);
        DeletedRecord tempRec = new DeletedRecord(
                "fwd_" + m.dialog_id + "_" + m.id,
                m.dialog_id,
                m.id,
                m.grouped_id,
                resolveSenderId(m, m.dialog_id),
                "",
                "",
                hideCaption ? "" : (m.message != null ? m.message : ""),
                m.date,
                m.mirrlyDeletedAt,
                m.mirrlyDeletedByMe,
                isEphemeralOrOnce(m),
                resolveMediaKind(m),
                resolveFileName(m),
                resolveMimeType(m),
                whd[2],
                resolveMediaSize(m, localPath),
                whd[0],
                whd[1],
                localPath,
                "",
                serializeTlObject(m)
        );
        Utilities.globalQueue.postRunnable(() -> {
            ensureTargetPeerLoaded(account, targetDialogId);
            AndroidUtilities.runOnUIThread(() -> sendDeletedRecordInternalOnUi(account, targetDialogId, replyTop, tempRec, notify, scheduleDate));
        });
        return true;
    }

    private static void sendDeletedRecordInternalOnUi(
            int account,
            long targetDialogId,
            @Nullable MessageObject replyTop,
            @NonNull DeletedRecord rec,
            boolean notify,
            int scheduleDate
    ) {
        AccountInstance accountInstance = AccountInstance.getInstance(account);
        SendMessagesHelper smh = SendMessagesHelper.getInstance(account);
        TLRPC.Message decoded = rec.decodeMessage(account);
        ArrayList<TLRPC.MessageEntity> entities = (decoded != null && decoded.entities != null && !decoded.entities.isEmpty())
                ? new ArrayList<>(decoded.entities)
                : null;
        String text = !TextUtils.isEmpty(rec.text) ? rec.text : (decoded != null && !TextUtils.isEmpty(decoded.message) ? decoded.message : null);

        String localPath = rec.localMediaPath;
        if ((TextUtils.isEmpty(localPath) || !new File(localPath).exists()) && decoded != null) {
            localPath = getInstance(account).rescueMessageMediaFile(decoded, rec.dialogId, rec.msgId);
        }
        boolean hasFile = !TextUtils.isEmpty(localPath) && new File(localPath).exists() && new File(localPath).length() > 0;

        String kind = !TextUtils.isEmpty(rec.mediaKind) ? rec.mediaKind : (decoded != null ? resolveMediaKind(decoded) : MEDIA_NONE);
        if (hasFile && (TextUtils.isEmpty(kind) || (MEDIA_DOCUMENT.equals(kind) && decoded != null && isBurnedMediaPlaceholder(decoded)))) {
            String inferred = inferMediaKindFromPath(localPath);
            if (!TextUtils.isEmpty(inferred)) {
                kind = inferred;
            }
        }

        if (!hasFile) {
            if (decoded != null && decoded.media != null) {
                if (decoded.media instanceof TLRPC.TL_messageMediaPhoto
                        && decoded.media.photo instanceof TLRPC.TL_photo
                        && decoded.media.photo.id != 0) {
                    SendMessagesHelper.SendMessageParams p = SendMessagesHelper.SendMessageParams.of(
                            (TLRPC.TL_photo) decoded.media.photo, null, targetDialogId, replyTop, replyTop, text, entities, null, null, notify, scheduleDate, 0, 0, decoded, false, false
                    );
                    smh.sendMessage(p);
                    return;
                }
                if (decoded.media instanceof TLRPC.TL_messageMediaDocument
                        && decoded.media.document instanceof TLRPC.TL_document
                        && decoded.media.document.id != 0) {
                    SendMessagesHelper.SendMessageParams p = SendMessagesHelper.SendMessageParams.of(
                            (TLRPC.TL_document) decoded.media.document, null, null, targetDialogId, replyTop, replyTop, text, entities, null, null, notify, scheduleDate, 0, 0, decoded, null, false, false
                    );
                    smh.sendMessage(p);
                    return;
                }
                if (decoded.media instanceof TLRPC.TL_messageMediaGeo
                        || decoded.media instanceof TLRPC.TL_messageMediaVenue) {
                    SendMessagesHelper.SendMessageParams p = SendMessagesHelper.SendMessageParams.of(
                            decoded.media, targetDialogId, replyTop, replyTop, null, null, notify, scheduleDate, 0
                    );
                    smh.sendMessage(p);
                    return;
                }
                if (decoded.media instanceof TLRPC.TL_messageMediaContact) {
                    TLRPC.User contactUser = new TLRPC.TL_user();
                    contactUser.first_name = decoded.media.first_name;
                    contactUser.last_name = decoded.media.last_name;
                    contactUser.phone = decoded.media.phone_number;
                    contactUser.id = decoded.media.user_id;
                    SendMessagesHelper.SendMessageParams p = SendMessagesHelper.SendMessageParams.of(
                            contactUser, targetDialogId, replyTop, replyTop, null, null, notify, scheduleDate, 0
                    );
                    smh.sendMessage(p);
                    return;
                }
            }
            if (!TextUtils.isEmpty(text)) {
                TLRPC.WebPage webPage = (decoded != null && decoded.media instanceof TLRPC.TL_messageMediaWebPage) ? decoded.media.webpage : null;
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                        text, targetDialogId, replyTop, replyTop, webPage, webPage != null, entities, null, null, notify, scheduleDate, 0, null, false
                );
                smh.sendMessage(params);
            }
            return;
        }

        final String finalLocalPath = localPath;
        final String finalThumbPath = (!TextUtils.isEmpty(rec.localThumbPath) && new File(rec.localThumbPath).exists()) ? rec.localThumbPath : null;
        final String finalKind = kind;

        switch (finalKind) {
            case MEDIA_PHOTO: {
                SendMessagesHelper.prepareSendingPhoto(
                        accountInstance, finalLocalPath, null, null, targetDialogId, replyTop, replyTop, null, null, entities, null, null, 0, null, null, notify, scheduleDate, 0, 0, false, text, null, 0, 0, 0, null
                );
                break;
            }
            case MEDIA_VIDEO: {
                SendMessagesHelper.prepareSendingVideo(
                        accountInstance, finalLocalPath, null, finalThumbPath, null, targetDialogId, replyTop, replyTop, null, null, entities, 0, null, notify, scheduleDate, 0, false, false, text, null, 0, 0, 0, null
                );
                break;
            }
            case MEDIA_ROUND: {
                Utilities.globalQueue.postRunnable(() -> {
                    File src = new File(finalLocalPath);
                    TLRPC.TL_document roundDoc = new TLRPC.TL_document();
                    roundDoc.id = 0;
                    roundDoc.access_hash = 0;
                    roundDoc.file_reference = new byte[0];
                    roundDoc.date = AccountInstance.getInstance(account).getConnectionsManager().getCurrentTime();
                    roundDoc.size = src.length();
                    roundDoc.mime_type = "video/mp4";

                    int side = rec.mediaWidth > 0 ? rec.mediaWidth : 384;
                    double dur = rec.mediaDuration > 0 ? rec.mediaDuration : 0;
                    if (dur <= 0 || rec.mediaWidth <= 0) {
                        MediaMetadataRetriever mmr = null;
                        try {
                            mmr = new MediaMetadataRetriever();
                            mmr.setDataSource(finalLocalPath);
                            String ds = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                            if (!TextUtils.isEmpty(ds)) {
                                dur = Math.max(1.0, Long.parseLong(ds) / 1000.0);
                            }
                            String ws = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                            if (!TextUtils.isEmpty(ws)) {
                                int parsedW = Integer.parseInt(ws);
                                if (parsedW > 0) {
                                    side = parsedW;
                                }
                            }
                        } catch (Throwable ignore) {
                        } finally {
                            if (mmr != null) {
                                try {
                                    mmr.release();
                                } catch (Throwable ignore) {
                                }
                            }
                        }
                    }
                    if (dur <= 0) {
                        dur = 1.0;
                    }
                    try {
                        Bitmap thumb = finalThumbPath != null
                                ? ImageLoader.loadBitmap(finalThumbPath, null, 320, 320, true)
                                : SendMessagesHelper.createVideoThumbnail(finalLocalPath, MediaStore.Video.Thumbnails.MINI_KIND);
                        if (thumb != null) {
                            TLRPC.PhotoSize ps = ImageLoader.scaleAndSaveImage(thumb, 320, 320, 80, DialogObject.isEncryptedDialog(targetDialogId));
                            if (ps != null) {
                                roundDoc.thumbs.add(ps);
                                roundDoc.flags |= 1;
                            }
                            thumb.recycle();
                        }
                    } catch (Throwable ignore) {
                    }

                    TLRPC.TL_documentAttributeVideo attrVideo = DialogObject.isEncryptedDialog(targetDialogId)
                            ? new TLRPC.TL_documentAttributeVideo_layer159()
                            : new TLRPC.TL_documentAttributeVideo();
                    attrVideo.round_message = true;
                    attrVideo.supports_streaming = true;
                    attrVideo.w = side;
                    attrVideo.h = side;
                    attrVideo.duration = dur;
                    roundDoc.attributes.add(attrVideo);

                    HashMap<String, String> paramsMap = new HashMap<>();
                    paramsMap.put("originalPath", finalLocalPath);
                    AndroidUtilities.runOnUIThread(() -> {
                        SendMessagesHelper.SendMessageParams p = SendMessagesHelper.SendMessageParams.of(
                                roundDoc, null, finalLocalPath, targetDialogId, replyTop, replyTop, null, null, null, paramsMap, notify, scheduleDate, 0, 0, null, null, false, false
                        );
                        SendMessagesHelper.getInstance(account).sendMessage(p);
                        if (!TextUtils.isEmpty(text)) {
                            SendMessagesHelper.SendMessageParams tp = SendMessagesHelper.SendMessageParams.of(
                                    text, targetDialogId, replyTop, replyTop, null, true, entities, null, null, notify, scheduleDate, 0, null, false
                            );
                            SendMessagesHelper.getInstance(account).sendMessage(tp);
                        }
                    });
                });
                break;
            }
            case MEDIA_VOICE: {
                Utilities.globalQueue.postRunnable(() -> {
                    File src = new File(finalLocalPath);
                    TLRPC.TL_document voiceDoc = new TLRPC.TL_document();
                    voiceDoc.id = 0;
                    voiceDoc.access_hash = 0;
                    voiceDoc.file_reference = new byte[0];
                    voiceDoc.date = AccountInstance.getInstance(account).getConnectionsManager().getCurrentTime();
                    voiceDoc.size = src.length();
                    voiceDoc.mime_type = "audio/ogg";

                    double dur = rec.mediaDuration > 0 ? rec.mediaDuration : 0;
                    byte[] waveform = null;
                    if (decoded != null) {
                        TLRPC.Document origDoc = MessageObject.getDocument(decoded);
                        if (origDoc != null && origDoc.attributes != null) {
                            for (int i = 0; i < origDoc.attributes.size(); i++) {
                                TLRPC.DocumentAttribute a = origDoc.attributes.get(i);
                                if (a instanceof TLRPC.TL_documentAttributeAudio) {
                                    if (a.duration > 0) {
                                        dur = a.duration;
                                    }
                                    waveform = a.waveform;
                                    break;
                                }
                            }
                        }
                    }
                    if (dur <= 0) {
                        MediaMetadataRetriever mmr = null;
                        try {
                            mmr = new MediaMetadataRetriever();
                            mmr.setDataSource(finalLocalPath);
                            String ds = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                            if (!TextUtils.isEmpty(ds)) {
                                dur = Math.max(1.0, Long.parseLong(ds) / 1000.0);
                            }
                        } catch (Throwable ignore) {
                        } finally {
                            if (mmr != null) {
                                try {
                                    mmr.release();
                                } catch (Throwable ignore) {
                                }
                            }
                        }
                    }
                    if (dur <= 0) {
                        dur = 1.0;
                    }
                    TLRPC.TL_documentAttributeAudio attrAudio = new TLRPC.TL_documentAttributeAudio();
                    attrAudio.voice = true;
                    attrAudio.duration = dur;
                    if (waveform != null && waveform.length > 0) {
                        attrAudio.waveform = waveform;
                        attrAudio.flags |= 4;
                    }
                    voiceDoc.attributes.add(attrAudio);

                    HashMap<String, String> paramsMap = new HashMap<>();
                    paramsMap.put("originalPath", finalLocalPath);
                    AndroidUtilities.runOnUIThread(() -> {
                        SendMessagesHelper.SendMessageParams p = SendMessagesHelper.SendMessageParams.of(
                                voiceDoc, null, finalLocalPath, targetDialogId, replyTop, replyTop, text, entities, null, paramsMap, notify, scheduleDate, 0, 0, null, null, false, false
                        );
                        SendMessagesHelper.getInstance(account).sendMessage(p);
                    });
                });
                break;
            }
            default: {
                ArrayList<String> files = new ArrayList<>(1);
                files.add(finalLocalPath);
                String sendMime = !TextUtils.isEmpty(rec.mimeType) ? rec.mimeType : resolveSafeMimeType(new File(finalLocalPath), null, finalKind);
                SendMessagesHelper.prepareSendingDocuments(
                        accountInstance, files, files, null, text, entities, sendMime, targetDialogId, replyTop, replyTop, null, null, null, notify, scheduleDate, 0, null, null, 0, false, 0, 0, null
                );
                break;
            }
        }
    }

    @NonNull
    public static String resolveMediaKind(@NonNull TLRPC.Message message) {
        TLRPC.MessageMedia media = message.media;
        if (media == null || media instanceof TLRPC.TL_messageMediaEmpty) {
            return MEDIA_NONE;
        }
        if (media instanceof TLRPC.TL_messageMediaPhoto) {
            return MEDIA_PHOTO;
        }
        if (media instanceof TLRPC.TL_messageMediaGeo || media instanceof TLRPC.TL_messageMediaGeoLive || media instanceof TLRPC.TL_messageMediaVenue) {
            return MEDIA_GEO;
        }
        if (media instanceof TLRPC.TL_messageMediaContact) {
            return MEDIA_CONTACT;
        }
        if (media instanceof TLRPC.TL_messageMediaPoll) {
            return MEDIA_POLL;
        }
        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null) {
            if (MessageObject.isRoundVideoDocument(doc)) {
                return MEDIA_ROUND;
            }
            if (MessageObject.isVoiceDocument(doc)) {
                return MEDIA_VOICE;
            }
            if (MessageObject.isStickerDocument(doc) || MessageObject.isAnimatedStickerDocument(doc, true)) {
                return MEDIA_STICKER;
            }
            if (MessageObject.isGifDocument(doc)) {
                return MEDIA_GIF;
            }
            if (MessageObject.isVideoDocument(doc)) {
                return MEDIA_VIDEO;
            }
            if (MessageObject.isMusicDocument(doc)) {
                return MEDIA_AUDIO;
            }
            return MEDIA_DOCUMENT;
        }
        if (media instanceof TLRPC.TL_messageMediaDocument) {
            return MEDIA_DOCUMENT;
        }
        return MEDIA_NONE;
    }

    @NonNull
    private static String resolveFallbackExtension(@NonNull TLRPC.Message message) {
        String kind = resolveMediaKind(message);
        switch (kind) {
            case MEDIA_PHOTO:
                return "jpg";
            case MEDIA_VIDEO:
            case MEDIA_ROUND:
            case MEDIA_GIF:
                return "mp4";
            case MEDIA_VOICE:
                return "ogg";
            case MEDIA_AUDIO:
                return "mp3";
            case MEDIA_STICKER:
                return "webp";
            default:
                return "bin";
        }
    }

    @NonNull
    public static String resolveFileName(@NonNull TLRPC.Message message) {
        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null) {
            String name = FileLoader.getDocumentFileName(doc);
            if (!TextUtils.isEmpty(name)) {
                return name;
            }
        }
        return "";
    }

    @NonNull
    private static String resolveMimeType(@NonNull TLRPC.Message message) {
        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null && !TextUtils.isEmpty(doc.mime_type)) {
            return doc.mime_type;
        }
        if (MEDIA_PHOTO.equals(resolveMediaKind(message))) {
            return "image/jpeg";
        }
        return "";
    }

    private static int[] resolveMediaDimsAndDuration(@NonNull TLRPC.Message message) {
        int w = 0;
        int h = 0;
        int duration = 0;
        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null && doc.attributes != null) {
            for (int i = 0; i < doc.attributes.size(); i++) {
                TLRPC.DocumentAttribute attr = doc.attributes.get(i);
                if (attr instanceof TLRPC.TL_documentAttributeVideo) {
                    w = attr.w;
                    h = attr.h;
                    duration = (int) Math.round(attr.duration);
                } else if (attr instanceof TLRPC.TL_documentAttributeAudio) {
                    duration = (int) Math.round(attr.duration);
                } else if (attr instanceof TLRPC.TL_documentAttributeImageSize) {
                    w = attr.w;
                    h = attr.h;
                }
            }
        } else {
            TLRPC.Photo photo = MessageObject.getPhoto(message);
            if (photo != null && photo.sizes != null && !photo.sizes.isEmpty()) {
                TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize(true));
                if (size != null) {
                    w = size.w;
                    h = size.h;
                }
            }
        }
        return new int[]{w, h, duration};
    }

    private static long resolveMediaSize(@NonNull TLRPC.Message message, @Nullable String rescuedPath) {
        if (!TextUtils.isEmpty(rescuedPath)) {
            File f = new File(rescuedPath);
            if (f.exists()) {
                return f.length();
            }
        }
        TLRPC.Document doc = MessageObject.getDocument(message);
        if (doc != null && doc.size > 0) {
            return doc.size;
        }
        return 0L;
    }

    private static long resolveSenderId(@NonNull TLRPC.Message message, long dialogId) {
        if (message.from_id != null) {
            if (message.from_id.user_id != 0) {
                return message.from_id.user_id;
            }
            if (message.from_id.channel_id != 0) {
                return -message.from_id.channel_id;
            }
            if (message.from_id.chat_id != 0) {
                return -message.from_id.chat_id;
            }
        }
        return dialogId;
    }

    @NonNull
    private String resolvePeerTitle(long dialogId) {
        try {
            MessagesController mc = MessagesController.getInstance(currentAccount);
            if (DialogObject.isEncryptedDialog(dialogId)) {
                TLRPC.EncryptedChat ec = mc.getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
                if (ec != null) {
                    TLRPC.User u = mc.getUser(ec.user_id);
                    if (u != null) {
                        return UserObject.getUserName(u);
                    }
                }
                return "";
            }
            if (dialogId >= 0) {
                TLRPC.User u = mc.getUser(dialogId);
                if (u != null) {
                    return UserObject.getUserName(u);
                }
            } else {
                TLRPC.Chat chat = mc.getChat(-dialogId);
                if (chat != null && !TextUtils.isEmpty(chat.title)) {
                    return chat.title;
                }
            }
        } catch (Throwable ignore) {
        }
        return "";
    }

    @NonNull
    private String resolveSenderName(@NonNull TLRPC.Message message, long senderId, long dialogId) {
        try {
            MessagesController mc = MessagesController.getInstance(currentAccount);
            if (message.out) {
                TLRPC.User me = UserConfig.getInstance(currentAccount).getCurrentUser();
                if (me != null) {
                    return UserObject.getUserName(me);
                }
            }
            if (senderId > 0) {
                TLRPC.User u = mc.getUser(senderId);
                if (u != null) {
                    return UserObject.getUserName(u);
                }
            } else if (senderId < 0) {
                TLRPC.Chat c = mc.getChat(-senderId);
                if (c != null && !TextUtils.isEmpty(c.title)) {
                    return c.title;
                }
            }
            if (DialogObject.isEncryptedDialog(dialogId)) {
                return resolvePeerTitle(dialogId);
            }
        } catch (Throwable ignore) {
        }
        return "";
    }

    @Nullable
    public static byte[] serializeTlObject(@Nullable org.telegram.tgnet.TLObject obj) {
        if (obj == null) {
            return null;
        }
        SerializedData data = new SerializedData();
        try {
            obj.serializeToStream(data);
            return data.toByteArray();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        } finally {
            data.cleanup();
        }
    }

    @Nullable
    private static byte[] serializeMessage(@NonNull TLRPC.Message message) {
        return serializeTlObject(message);
    }

    public static final class PageResult {
        public final List<DeletedRecord> records;
        public final boolean hasMore;
        public final int nextOffset;

        public PageResult(@NonNull List<DeletedRecord> records, boolean hasMore, int nextOffset) {
            this.records = records;
            this.hasMore = hasMore;
            this.nextOffset = nextOffset;
        }
    }

    private static final String SELECT_FULL_COLUMNS =
            "uid, dialog_id, msg_id, grouped_id, sender_id, peer_title, sender_name, msg_text, "
                    + "send_date, deleted_at, deleted_by_me, is_ephemeral, media_kind, file_name, "
                    + "mime_type, media_duration, media_size, media_w, media_h, local_media_path, "
                    + "local_thumb_path, msg_tl_blob";

    private static void appendFilterSqlWhere(@NonNull StringBuilder where, int filter) {
        if (filter == FILTER_TEXT) {
            where.append("(media_kind IS NULL OR media_kind = '' OR media_kind LIKE 'missing:%')");
        } else if (filter == FILTER_MEDIA) {
            where.append("media_kind IN ('photo','video','sticker','gif','geo','contact','poll')");
        } else if (filter == FILTER_VOICE_ROUND) {
            where.append("media_kind IN ('voice','round')");
        } else if (filter == FILTER_FILES) {
            where.append("media_kind IN ('document','audio')");
        } else if (filter == FILTER_EPHEMERAL) {
            where.append("is_ephemeral != 0");
        } else if (filter == FILTER_BY_ME) {
            where.append("deleted_by_me != 0");
        }
    }

    @NonNull
    public PageResult searchRecordsPaged(@Nullable String query, int filter, int limit, int offset) {
        ensureLoaded();
        return queryPagedInternal(0L, query, filter, limit, offset);
    }

    @NonNull
    public PageResult getRecordsForDialogPaged(long dialogId, @Nullable String query, int filter, int limit, int offset) {
        ensureLoaded();
        if (dialogId == 0) {
            return new PageResult(Collections.emptyList(), false, Math.max(0, offset));
        }
        return queryPagedInternal(dialogId, query, filter, limit, offset);
    }

    @NonNull
    private PageResult queryPagedInternal(long dialogId, @Nullable String query, int filter, int limit, int offset) {
        int safeLimit = MirrlyDeletedPolicy.clampPageSize(limit);
        int safeOffset = Math.max(0, offset);
        String normalizedQuery = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        boolean hasQuery = !TextUtils.isEmpty(normalizedQuery);
        String orderBy = dialogId != 0 ? "send_date DESC, msg_id DESC" : "deleted_at DESC, msg_id DESC";

        List<DeletedRecord> result = new ArrayList<>(safeLimit);
        boolean hasMore = false;
        int nextOffset = safeOffset;

        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(false);
            if (db == null) {
                return new PageResult(result, false, safeOffset);
            }
            StringBuilder where = new StringBuilder();
            List<String> args = new ArrayList<>();
            if (dialogId != 0) {
                where.append("dialog_id = ?");
                args.add(String.valueOf(dialogId));
            }
            if (filter != FILTER_ALL) {
                if (where.length() > 0) {
                    where.append(" AND ");
                }
                appendFilterSqlWhere(where, filter);
            }
            String whereClause = where.length() > 0 ? (" WHERE " + where) : "";

            if (!hasQuery) {
                args.add(String.valueOf(safeLimit + 1));
                args.add(String.valueOf(safeOffset));
                String sql = "SELECT " + SELECT_FULL_COLUMNS + " FROM " + TABLE_DELETED
                        + whereClause + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?";
                try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
                    while (c.moveToNext()) {
                        if (result.size() >= safeLimit) {
                            hasMore = true;
                            break;
                        }
                        result.add(readRecordFromCursor(c));
                    }
                } catch (Throwable t) {
                    FileLog.e(t);
                }
                nextOffset = MirrlyDeletedPolicy.computeNextOffset(safeOffset, result.size());
                return new PageResult(result, hasMore, nextOffset);
            }

            // Text search uses lightweight column projection so huge BLOBs are hydrated only for matched page rows.
            ArrayList<String> matchedUids = new ArrayList<>(safeLimit + 1);
            String scanSql = "SELECT uid, msg_text, peer_title, sender_name, file_name, media_kind FROM "
                    + TABLE_DELETED + whereClause + " ORDER BY " + orderBy;
            int seenMatches = 0;
            try (Cursor c = db.rawQuery(scanSql, args.toArray(new String[0]))) {
                while (c.moveToNext()) {
                    String uid = c.getString(0);
                    String txt = c.getString(1);
                    String pTitle = c.getString(2);
                    String sName = c.getString(3);
                    String fName = c.getString(4);
                    String mKind = c.getString(5);
                    boolean match = (txt != null && txt.toLowerCase(Locale.ROOT).contains(normalizedQuery))
                            || (pTitle != null && pTitle.toLowerCase(Locale.ROOT).contains(normalizedQuery))
                            || (sName != null && sName.toLowerCase(Locale.ROOT).contains(normalizedQuery))
                            || (fName != null && fName.toLowerCase(Locale.ROOT).contains(normalizedQuery))
                            || (mKind != null && mKind.toLowerCase(Locale.ROOT).contains(normalizedQuery));
                    if (!match) {
                        continue;
                    }
                    if (seenMatches >= safeOffset) {
                        if (matchedUids.size() < safeLimit) {
                            if (!TextUtils.isEmpty(uid)) {
                                matchedUids.add(uid);
                            }
                        } else {
                            hasMore = true;
                            break;
                        }
                    }
                    seenMatches++;
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
            if (!matchedUids.isEmpty()) {
                Map<String, DeletedRecord> hydrated = getRecordsByUidsLocked(db, matchedUids);
                for (int i = 0; i < matchedUids.size(); i++) {
                    DeletedRecord rec = hydrated.get(matchedUids.get(i));
                    if (rec != null) {
                        result.add(rec);
                    }
                }
            }
            nextOffset = MirrlyDeletedPolicy.computeNextOffset(safeOffset, result.size());
        }
        return new PageResult(result, hasMore, nextOffset);
    }

    @NonNull
    public Map<String, DeletedRecord> getRecordsByUids(@Nullable List<String> uids) {
        if (uids == null || uids.isEmpty()) {
            return Collections.emptyMap();
        }
        ensureLoaded();
        synchronized (dbLock) {
            SQLiteDatabase db = getDbLocked(false);
            if (db == null) {
                return Collections.emptyMap();
            }
            return getRecordsByUidsLocked(db, uids);
        }
    }

    @NonNull
    private static Map<String, DeletedRecord> getRecordsByUidsLocked(@NonNull SQLiteDatabase db, @NonNull List<String> uids) {
        Map<String, DeletedRecord> map = new HashMap<>(uids.size());
        final int chunkSize = 400;
        for (int start = 0; start < uids.size(); start += chunkSize) {
            int end = Math.min(uids.size(), start + chunkSize);
            StringBuilder sb = new StringBuilder();
            ArrayList<String> chunkArgs = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                String uid = uids.get(i);
                if (TextUtils.isEmpty(uid)) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append('?');
                chunkArgs.add(uid);
            }
            if (chunkArgs.isEmpty()) {
                continue;
            }
            String sql = "SELECT " + SELECT_FULL_COLUMNS + " FROM " + TABLE_DELETED + " WHERE uid IN (" + sb + ")";
            try (Cursor c = db.rawQuery(sql, chunkArgs.toArray(new String[0]))) {
                while (c.moveToNext()) {
                    DeletedRecord rec = readRecordFromCursor(c);
                    if (!TextUtils.isEmpty(rec.uid)) {
                        map.put(rec.uid, rec);
                    }
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        return map;
    }

    @NonNull
    public Map<Integer, DeletedRecord> getRecordsByDialogAndMsgIds(long dialogId, @Nullable List<Integer> msgIds) {
        if (dialogId == 0 || msgIds == null || msgIds.isEmpty()) {
            return Collections.emptyMap();
        }
        ArrayList<String> uids = new ArrayList<>(msgIds.size());
        for (int i = 0; i < msgIds.size(); i++) {
            Integer mid = msgIds.get(i);
            if (mid != null && mid != 0) {
                uids.add(buildUid(dialogId, mid));
            }
        }
        Map<String, DeletedRecord> byUid = getRecordsByUids(uids);
        Map<Integer, DeletedRecord> result = new HashMap<>(byUid.size());
        for (DeletedRecord rec : byUid.values()) {
            if (rec != null) {
                result.put(rec.msgId, rec);
            }
        }
        return result;
    }

    @NonNull
    private static String ensureSavedVideoThumbFile(long dialogId, int msgId, @NonNull String localMediaPath, @Nullable String currentThumbPath) {
        if (!TextUtils.isEmpty(currentThumbPath)) {
            File cur = new File(currentThumbPath);
            if (cur.exists() && cur.length() > 0) {
                return currentThumbPath;
            }
        }
        File mediaFile = new File(localMediaPath);
        if (!mediaFile.exists() || !mediaFile.isFile() || mediaFile.length() <= 0 || isTempDownloadFile(mediaFile)) {
            return "";
        }
        Bitmap bmp = null;
        try {
            bmp = SendMessagesHelper.createVideoThumbnail(localMediaPath, MediaStore.Video.Thumbnails.MINI_KIND);
            if (bmp == null) {
                return "";
            }
            File outFile = new File(getSavedAttachmentsDir(), "vthumb_" + dialogId + "_" + msgId + ".jpg");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                if (bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos)) {
                    fos.flush();
                    if (outFile.exists() && outFile.length() > 0) {
                        return outFile.getAbsolutePath();
                    }
                }
            }
        } catch (Throwable ignore) {
        } finally {
            if (bmp != null) {
                try {
                    bmp.recycle();
                } catch (Throwable ignore) {
                }
            }
        }
        return "";
    }

    public void sanitizeLegacyUndownloadedRecordsAsync() {
        if (!legacySanitizeStarted.compareAndSet(false, true)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                ensureLoaded();
                boolean changedAny = false;
                while (true) {
                    ArrayList<String> purgeUids = new ArrayList<>();
                    ArrayList<ContentValues> updateMissingRows = new ArrayList<>();
                    ArrayList<String> updateMissingUids = new ArrayList<>();
                    ArrayList<ContentValues> healRows = new ArrayList<>();
                    ArrayList<String> healUids = new ArrayList<>();

                    int scanned = 0;
                    synchronized (dbLock) {
                        SQLiteDatabase db = getDbLocked(false);
                        if (db == null) {
                            break;
                        }
                        try (Cursor c = db.rawQuery(
                                "SELECT uid, dialog_id, msg_id, msg_text, media_kind, file_name, mime_type, media_w, media_h, media_duration, media_size, msg_tl_blob FROM "
                                        + TABLE_DELETED
                                        + " WHERE (local_media_path IS NULL OR local_media_path = '') "
                                        + "AND media_kind IN ('photo','video','round','voice','audio','document','sticker','gif') LIMIT 200",
                                null
                        )) {
                            while (c.moveToNext()) {
                                scanned++;
                                String uid = c.getString(0);
                                long dialogId = c.getLong(1);
                                int msgId = c.getInt(2);
                                String msgText = c.getString(3);
                                String mediaKind = c.getString(4);
                                String fileName = c.getString(5);
                                String mimeType = c.getString(6);
                                int mw = c.getInt(7);
                                int mh = c.getInt(8);
                                int mdur = c.getInt(9);
                                long msize = c.getLong(10);
                                byte[] blob = c.getBlob(11);

                                TLRPC.Message decoded = null;
                                if (blob != null && blob.length > 0) {
                                    SerializedData data = null;
                                    try {
                                        data = new SerializedData(blob);
                                        int ctor = data.readInt32(false);
                                        decoded = TLRPC.Message.TLdeserialize(data, ctor, false);
                                    } catch (Throwable ignore) {
                                    } finally {
                                        if (data != null) {
                                            data.cleanup();
                                        }
                                    }
                                }

                                String rescued = decoded != null ? rescueMessageMediaFile(decoded, dialogId, msgId) : "";
                                if (!TextUtils.isEmpty(rescued) && decoded != null) {
                                    String rescuedThumb = rescueMessageThumbFile(decoded, dialogId, msgId);
                                    ensurePlayableMedia(
                                            currentAccount,
                                            decoded,
                                            rescued,
                                            rescuedThumb,
                                            mediaKind,
                                            mimeType,
                                            fileName,
                                            mw,
                                            mh,
                                            mdur,
                                            msize,
                                            true
                                    );
                                    if (TextUtils.isEmpty(rescuedThumb) && (MEDIA_VIDEO.equals(mediaKind) || MEDIA_ROUND.equals(mediaKind) || MEDIA_GIF.equals(mediaKind))) {
                                        rescuedThumb = ensureSavedVideoThumbFile(dialogId, msgId, rescued, rescuedThumb);
                                    }
                                    decoded.mirrlySavedAttachPath = rescued;
                                    decoded.attachPath = rescued;
                                    byte[] newBlob = serializeMessage(decoded);
                                    ContentValues cv = new ContentValues();
                                    cv.put("local_media_path", rescued);
                                    cv.put("local_thumb_path", rescuedThumb);
                                    if (newBlob != null) {
                                        cv.put("msg_tl_blob", newBlob);
                                    }
                                    healUids.add(uid);
                                    healRows.add(cv);
                                    continue;
                                }

                                String textToCheck = decoded != null && !TextUtils.isEmpty(decoded.message) ? decoded.message : msgText;
                                MirrlyDeletedPolicy.UndownloadedAction action = MirrlyDeletedPolicy.resolveUndownloadedAction(mediaKind, false, textToCheck);
                                if (action == MirrlyDeletedPolicy.UndownloadedAction.SKIP_MESSAGE) {
                                    purgeUids.add(uid);
                                } else {
                                    String missingKindStr = MirrlyDeletedPolicy.toMissingMediaKind(mediaKind);
                                    ContentValues cv = new ContentValues();
                                    cv.put("media_kind", missingKindStr);
                                    cv.put("file_name", "");
                                    cv.put("mime_type", "");
                                    cv.put("media_duration", 0);
                                    cv.put("media_size", 0L);
                                    cv.put("media_w", 0);
                                    cv.put("media_h", 0);
                                    cv.put("local_media_path", "");
                                    cv.put("local_thumb_path", "");
                                    if (decoded != null) {
                                        decoded.media = new TLRPC.TL_messageMediaEmpty();
                                        decoded.flags &= ~TLRPC.MESSAGE_FLAG_HAS_MEDIA;
                                        decoded.grouped_id = 0;
                                        decoded.flags &= ~131072;
                                        decoded.attachPath = "";
                                        decoded.mirrlySavedAttachPath = "";
                                        decoded.mirrlyMediaMissingKind = mediaKind;
                                        byte[] newBlob = serializeMessage(decoded);
                                        if (newBlob != null) {
                                            cv.put("msg_tl_blob", newBlob);
                                        }
                                    }
                                    updateMissingUids.add(uid);
                                    updateMissingRows.add(cv);
                                }
                            }
                        } catch (Throwable t) {
                            FileLog.e(t);
                            break;
                        }
                    }

                    if (scanned == 0) {
                        break;
                    }
                    if (!purgeUids.isEmpty()) {
                        deleteRecordsByUids(purgeUids, true);
                        changedAny = true;
                    }
                    if (!healRows.isEmpty() || !updateMissingRows.isEmpty()) {
                        synchronized (dbLock) {
                            SQLiteDatabase db = getDbLocked(true);
                            if (db != null) {
                                db.beginTransactionNonExclusive();
                                try {
                                    for (int i = 0; i < healRows.size(); i++) {
                                        String u = healUids.get(i);
                                        db.update(TABLE_DELETED, healRows.get(i), "uid = ?", new String[]{u});
                                        DeletedMeta meta = deletedIndex.get(u);
                                        if (meta != null) {
                                            deletedIndex.put(u, new DeletedMeta(meta.dialogId, meta.msgId, meta.deletedAt, meta.deletedByMe, healRows.get(i).getAsString("local_media_path")));
                                        }
                                        changedAny = true;
                                    }
                                    for (int i = 0; i < updateMissingRows.size(); i++) {
                                        String u = updateMissingUids.get(i);
                                        db.update(TABLE_DELETED, updateMissingRows.get(i), "uid = ?", new String[]{u});
                                        changedAny = true;
                                    }
                                    db.setTransactionSuccessful();
                                } catch (Throwable t) {
                                    FileLog.e(t);
                                } finally {
                                    db.endTransaction();
                                }
                            }
                        }
                    }
                    if (scanned < 200) {
                        break;
                    }
                }
                if (changedAny) {
                    notifyDeletedUpdated();
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }
}
