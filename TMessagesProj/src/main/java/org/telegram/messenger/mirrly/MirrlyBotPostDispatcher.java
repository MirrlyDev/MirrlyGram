package org.telegram.messenger.mirrly;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SendMessageChatArguments;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotApiMemberInfo;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotApiUserInfo;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotChannelPostDraft;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.LinkedChannelRef;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore.StandaloneBotSummary;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Coordinates publishing and editing channel posts with inline URL buttons from
 * an authorized bot account — via native MTProto or Bot API HTTPS fallback for
 * private channels without a cached MTProto access_hash — plus cross-account
 * linked channel discovery.
 */
public final class MirrlyBotPostDispatcher {

    public static final String ERR_INVALID_DRAFT = "INVALID_DRAFT";
    public static final String ERR_BOT_NOT_ACTIVE = "BOT_SESSION_NOT_ACTIVE";
    public static final String ERR_STANDALONE_TOKEN_MISSING = "STANDALONE_BOT_TOKEN_MISSING";
    public static final String ERR_TOKEN_INVALID_FORMAT = "BOT_TOKEN_INVALID_FORMAT";
    public static final String ERR_PRIVATE_CHANNEL_NO_ACCESS = "CHANNEL_PRIVATE_NEEDS_INTRO_OR_TOKEN";
    public static final String ERR_BOT_API_TOO_LARGE = "BOT_API_FILE_TOO_LARGE";
    public static final String ERR_MEDIA_MISSING = "MEDIA_FILE_MISSING";
    public static final String ERR_SEND_TIMEOUT = "SEND_TIMEOUT";
    public static final String ERR_BOT_API_TIMEOUT = "BOT_API_TIMEOUT";

    private static final long DISPATCH_TIMEOUT_MS = 5L * 60L * 1000L;
    private static final long ADMIN_SYNC_CACHE_TTL_MS = 5L * 60L * 1000L;
    private static final long DNS_LOOKUP_TIMEOUT_MS = 3_500L;
    private static final long STICKY_ROUTE_TTL_MS = 90_000L;
    private static final long DIRECT_FAIL_COOLDOWN_MS = 45_000L;

    private static final int ROUTE_NONE = 0;
    private static final int ROUTE_WARM_MASQUE = 1;
    private static final int ROUTE_EXT_SOCKS = 2;
    private static final int ROUTE_DIRECT = 3;

    private static final ThreadPoolExecutor BOT_API_EXECUTOR = createBotApiExecutor();
    private static final ExecutorService DNS_EXECUTOR = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "MirrlyBotApiDns");
        t.setDaemon(true);
        return t;
    });
    private static final Dns BOT_API_DNS = hostname -> {
        Future<List<InetAddress>> future = DNS_EXECUTOR.submit(() -> Dns.SYSTEM.lookup(hostname));
        try {
            List<InetAddress> resolved = future.get(DNS_LOOKUP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            List<InetAddress> ordered = MirrlyBotPostModels.orderAddressesIpv4First(resolved);
            if (ordered.isEmpty()) {
                throw new UnknownHostException("Empty DNS result for " + hostname);
            }
            return ordered;
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            throw new UnknownHostException("DNS timeout for " + hostname);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new UnknownHostException("DNS interrupted for " + hostname);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof UnknownHostException) {
                throw (UnknownHostException) cause;
            }
            UnknownHostException err = new UnknownHostException("DNS lookup failed for " + hostname);
            err.initCause(cause);
            throw err;
        }
    };
    private static final OkHttpClient BASE_HTTP_CLIENT = new OkHttpClient.Builder()
            .dns(BOT_API_DNS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build();

    private static volatile int stickyRoute = ROUTE_NONE;
    private static volatile long stickyRouteAtMs;
    private static volatile long lastDirectFailAtMs;

    private static ThreadPoolExecutor createBotApiExecutor() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2,
                6,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "MirrlyBotApiHttp");
                    t.setDaemon(true);
                    return t;
                }
        );
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static final class PendingDispatch {
        final Utilities.Callback2<Integer, String> callback;
        final Runnable timeoutRunnable;

        PendingDispatch(Utilities.Callback2<Integer, String> callback, Runnable timeoutRunnable) {
            this.callback = callback;
            this.timeoutRunnable = timeoutRunnable;
        }
    }

    private static final class CachedChannelBots {
        final long fetchedAtMs;
        final ArrayList<Integer> botAccounts;

        CachedChannelBots(long fetchedAtMs, ArrayList<Integer> botAccounts) {
            this.fetchedAtMs = fetchedAtMs;
            this.botAccounts = botAccounts;
        }
    }

    private static final ConcurrentHashMap<String, PendingDispatch> PENDING_DISPATCHES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, CachedChannelBots> CHANNEL_ADMIN_BOT_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ArrayList<Utilities.Callback<ArrayList<Integer>>>> INFLIGHT_ADMIN_SYNC = new ConcurrentHashMap<>();

    private MirrlyBotPostDispatcher() {
    }

    public static void notifyDispatchResult(@Nullable String dispatchId, int messageId, @Nullable String errorText) {
        if (TextUtils.isEmpty(dispatchId)) {
            return;
        }
        PendingDispatch pending = PENDING_DISPATCHES.remove(dispatchId);
        if (pending == null) {
            return;
        }
        AndroidUtilities.cancelRunOnUIThread(pending.timeoutRunnable);
        if (pending.callback != null) {
            AndroidUtilities.runOnUIThread(() -> pending.callback.run(messageId, errorText));
        }
    }

    public static void clearCachesForAccount(int account) {
        for (String key : new ArrayList<>(CHANNEL_ADMIN_BOT_CACHE.keySet())) {
            if (key.startsWith(account + "_")) {
                CHANNEL_ADMIN_BOT_CACHE.remove(key);
            }
        }
    }

    public static void clearAllAdminCaches() {
        CHANNEL_ADMIN_BOT_CACHE.clear();
    }

    public static long extractPublishingAdminUserId(@Nullable TLRPC.ChannelParticipant cp) {
        if (!(cp instanceof TLRPC.TL_channelParticipantAdmin)) {
            return 0L;
        }
        TLRPC.TL_channelParticipantAdmin admin = (TLRPC.TL_channelParticipantAdmin) cp;
        if (admin.admin_rights == null || !admin.admin_rights.post_messages) {
            return 0L;
        }
        if (admin.peer != null && admin.peer.user_id != 0L) {
            return admin.peer.user_id;
        }
        return admin.user_id;
    }

    /**
     * Publishes a new post or edits an existing post authored by {@code draft.botAccountId}.
     * Callback receives {@code (messageId > 0, null)} on success or {@code (0, errorCode)} on failure.
     */
    public static void publishOrEditDraft(
            @NonNull BotChannelPostDraft draft,
            @Nullable Utilities.Callback2<Integer, String> callback
    ) {
        MirrlyBotPostModels.ValidationError validation = MirrlyBotPostModels.validateDraft(draft);
        if (validation != MirrlyBotPostModels.ValidationError.OK) {
            deliverResult(callback, 0, ERR_INVALID_DRAFT + ":" + validation.name());
            return;
        }
        if (draft.hasMedia()) {
            File mediaFile = new File(draft.mediaPath);
            if (!mediaFile.exists() || !mediaFile.isFile() || mediaFile.length() <= 0L) {
                deliverResult(callback, 0, ERR_MEDIA_MISSING);
                return;
            }
        }

        // Preferred anti-abuse path: dispatch purely over HTTPS Bot API with zero MTProto session usage.
        if (draft.isStandaloneBot()) {
            if (draft.standaloneBotId <= 0L) {
                deliverResult(callback, 0, ERR_STANDALONE_TOKEN_MISSING);
                return;
            }
            final BotChannelPostDraft safeDraft = draft.copy();
            if (safeDraft.hasMedia() && new File(safeDraft.mediaPath).length() > MirrlyBotPostModels.BOT_API_MAX_UPLOAD_BYTES) {
                deliverResult(callback, 0, ERR_BOT_API_TOO_LARGE);
                return;
            }
            BOT_API_EXECUTOR.execute(() -> {
                String token = MirrlyStandaloneBotStore.getInstance().getTokenForDispatch(safeDraft.standaloneBotId);
                if (TextUtils.isEmpty(token)) {
                    deliverResult(callback, 0, ERR_STANDALONE_TOKEN_MISSING);
                    return;
                }
                MirrlyBotPostStore store = MirrlyBotPostStore.getStandaloneInstance();
                if (safeDraft.editingMessageId > 0) {
                    editViaBotApiHttp(token, safeDraft, callback);
                } else {
                    sendViaBotApiHttp(store, safeDraft.standaloneBotId, token, safeDraft, callback);
                }
            });
            return;
        }

        final int botAccount = draft.botAccountId;
        if (!MirrlyBotSessionHelper.isBotSession(botAccount)) {
            deliverResult(callback, 0, ERR_BOT_NOT_ACTIVE);
            return;
        }

        final BotChannelPostDraft safeDraft = draft.copy();
        ensureChannelInBotSession(botAccount, safeDraft.channelId, safeDraft.channelUsername, (chat, resolveErr) -> {
            if (chat != null) {
                MirrlyBotPostStore.getInstance(botAccount).upsertLinkedChannel(
                        new LinkedChannelRef(
                                chat.id,
                                chat.title,
                                chat.username,
                                chat.access_hash,
                                System.currentTimeMillis(),
                                false
                        )
                );
                if (safeDraft.editingMessageId > 0) {
                    editViaMtproto(botAccount, safeDraft, callback);
                } else {
                    dispatchViaMtproto(botAccount, safeDraft, callback);
                }
                return;
            }

            // Fallback: private channel without cached MTProto access_hash -> use Bot API HTTP if encrypted token is saved.
            if (safeDraft.hasMedia() && new File(safeDraft.mediaPath).length() > MirrlyBotPostModels.BOT_API_MAX_UPLOAD_BYTES) {
                deliverResult(callback, 0, ERR_BOT_API_TOO_LARGE);
                return;
            }
            BOT_API_EXECUTOR.execute(() -> {
                String token = MirrlyBotPostStore.getInstance(botAccount).getBotToken();
                if (TextUtils.isEmpty(token)) {
                    deliverResult(callback, 0, !TextUtils.isEmpty(resolveErr) ? resolveErr : ERR_PRIVATE_CHANNEL_NO_ACCESS);
                    return;
                }
                MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(botAccount);
                if (safeDraft.editingMessageId > 0) {
                    editViaBotApiHttp(token, safeDraft, callback);
                } else {
                    sendViaBotApiHttp(store, 0L, token, safeDraft, callback);
                }
            });
        });
    }

    public static void verifyBotTokenViaBotApi(
            @NonNull String rawToken,
            long targetChannelId,
            @Nullable String targetChannelUsername,
            @NonNull Utilities.Callback3<StandaloneBotSummary, Boolean, String> callback
    ) {
        MirrlyBotSessionHelper.ParsedBotToken parsed = MirrlyBotSessionHelper.parseToken(rawToken);
        if (parsed == null) {
            AndroidUtilities.runOnUIThread(() -> callback.run(null, false, ERR_TOKEN_INVALID_FORMAT));
            return;
        }
        BOT_API_EXECUTOR.execute(() -> {
            String cleanToken = parsed.token;
            String redacted = MirrlyBotSessionHelper.redactToken(cleanToken);
            long tStart = System.currentTimeMillis();
            FileLog.d("MirrlyBotPostDispatcher verifyToken start bot=" + redacted);
            try {
                JsonObject emptyBody = new JsonObject();
                RequestBody body = RequestBody.create(
                        MirrlyBotPostModels.toJsonString(emptyBody),
                        MediaType.parse("application/json; charset=utf-8")
                );
                Request getMeReq = new Request.Builder()
                        .url("https://api.telegram.org/bot" + cleanToken + "/getMe")
                        .post(body)
                        .build();
                BotApiHttpResult getMeRes = executeBotApiCall(getMeReq, false);
                BotApiUserInfo userInfo = MirrlyBotPostModels.parseBotApiGetMeResponse(getMeRes.body);
                if (userInfo == null) {
                    JsonObject errObj = MirrlyBotPostModels.parseJsonObject(getMeRes.body);
                    String desc = errObj != null && errObj.has("description")
                            ? errObj.get("description").getAsString()
                            : ("HTTP_" + getMeRes.code);
                    final String safeDesc = MirrlyBotPostModels.redactBotTokensInText(desc, cleanToken);
                    FileLog.d("MirrlyBotPostDispatcher verifyToken rejected bot=" + redacted
                            + " desc=" + safeDesc + " ms=" + (System.currentTimeMillis() - tStart));
                    AndroidUtilities.runOnUIThread(() -> callback.run(null, false, safeDesc));
                    return;
                }

                boolean canPost = false;
                String memberWarn = null;
                long cid = Math.abs(targetChannelId);
                if (cid > 0L) {
                    try {
                        MemberCheckResult memberCheck = queryGetChatMember(cleanToken, userInfo.id, cid, targetChannelUsername);
                        canPost = memberCheck.canPost;
                        memberWarn = memberCheck.errorDesc;
                    } catch (Throwable memberErr) {
                        memberWarn = sanitizeBotApiError(memberErr, cleanToken);
                        FileLog.d("MirrlyBotPostDispatcher verifyToken getChatMember warn bot=" + redacted
                                + " err=" + memberWarn);
                    }
                }

                StandaloneBotSummary summary = MirrlyStandaloneBotStore.getInstance()
                        .upsertVerifiedBot(cleanToken, userInfo, cid, canPost);
                FileLog.d("MirrlyBotPostDispatcher verifyToken done bot=" + redacted
                        + " canPost=" + canPost + " ms=" + (System.currentTimeMillis() - tStart));
                final boolean finalCanPost = canPost;
                final String finalWarn = memberWarn;
                AndroidUtilities.runOnUIThread(() -> callback.run(summary, finalCanPost, finalWarn));
            } catch (Throwable t) {
                String safeErr = sanitizeBotApiError(t, cleanToken);
                FileLog.e("MirrlyBotPostDispatcher verifyToken error for " + redacted
                        + " ms=" + (System.currentTimeMillis() - tStart) + ": " + safeErr);
                AndroidUtilities.runOnUIThread(() -> callback.run(null, false, safeErr));
            }
        });
    }

    public static void checkBotChannelAdminViaBotApi(
            long botUserId,
            long targetChannelId,
            @Nullable String targetChannelUsername,
            @NonNull Utilities.Callback2<Boolean, String> callback
    ) {
        long cid = Math.abs(targetChannelId);
        if (botUserId <= 0L || cid <= 0L) {
            AndroidUtilities.runOnUIThread(() -> callback.run(false, ERR_INVALID_DRAFT));
            return;
        }
        BOT_API_EXECUTOR.execute(() -> {
            String token = MirrlyStandaloneBotStore.getInstance().getTokenForDispatch(botUserId);
            if (TextUtils.isEmpty(token)) {
                AndroidUtilities.runOnUIThread(() -> callback.run(false, ERR_STANDALONE_TOKEN_MISSING));
                return;
            }
            try {
                MemberCheckResult res = queryGetChatMember(token, botUserId, cid, targetChannelUsername);
                MirrlyStandaloneBotStore.getInstance().markChannelPermission(botUserId, cid, res.canPost);
                AndroidUtilities.runOnUIThread(() -> callback.run(res.canPost, res.errorDesc));
            } catch (Throwable t) {
                String safeErr = sanitizeBotApiError(t, token);
                AndroidUtilities.runOnUIThread(() -> callback.run(false, safeErr));
            }
        });
    }

    private static final class MemberCheckResult {
        final boolean canPost;
        @Nullable final String errorDesc;

        MemberCheckResult(boolean canPost, @Nullable String errorDesc) {
            this.canPost = canPost;
            this.errorDesc = errorDesc;
        }
    }

    @NonNull
    private static MemberCheckResult queryGetChatMember(
            @NonNull String token,
            long botUserId,
            long channelId,
            @Nullable String channelUsername
    ) throws Exception {
        MemberCheckResult primary = executeGetChatMemberCall(token, "-100" + Math.abs(channelId), botUserId);
        if (!primary.canPost && primary.errorDesc != null && primary.errorDesc.toLowerCase().contains("chat not found")
                && !TextUtils.isEmpty(channelUsername)) {
            String handle = channelUsername.startsWith("@") ? channelUsername : ("@" + channelUsername);
            return executeGetChatMemberCall(token, handle, botUserId);
        }
        return primary;
    }

    @NonNull
    private static MemberCheckResult executeGetChatMemberCall(
            @NonNull String token,
            @NonNull String chatId,
            long botUserId
    ) throws Exception {
        JsonObject reqJson = new JsonObject();
        reqJson.addProperty("chat_id", chatId);
        reqJson.addProperty("user_id", botUserId);
        RequestBody body = RequestBody.create(
                MirrlyBotPostModels.toJsonString(reqJson),
                MediaType.parse("application/json; charset=utf-8")
        );
        Request req = new Request.Builder()
                .url("https://api.telegram.org/bot" + token + "/getChatMember")
                .post(body)
                .build();
        BotApiHttpResult res = executeBotApiCall(req, false);
        BotApiMemberInfo info = MirrlyBotPostModels.parseBotApiGetChatMemberResponse(res.body);
        if (info != null) {
            return new MemberCheckResult(info.canPostMessages, info.canPostMessages ? null : "NOT_ADMIN_NO_POST_RIGHTS");
        }
        JsonObject errObj = MirrlyBotPostModels.parseJsonObject(res.body);
        String desc = errObj != null && errObj.has("description")
                ? errObj.get("description").getAsString()
                : ("HTTP_" + res.code);
        return new MemberCheckResult(false, MirrlyBotPostModels.redactBotTokensInText(desc, token));
    }

    private static void editViaMtproto(
            int botAccount,
            @NonNull BotChannelPostDraft draft,
            @Nullable Utilities.Callback2<Integer, String> callback
    ) {
        AndroidUtilities.runOnUIThread(() -> {
            ArrayList<TLRPC.MessageEntity> entities = MirrlyVaultStorage.decodeEntities(draft.entitiesBase64);
            TLRPC.TL_replyInlineMarkup markup = MirrlyBotPostModels.toReplyInlineMarkup(draft.rows);
            AccountInstance.getInstance(botAccount).getSendMessagesHelper().editBotMessageWithMarkup(
                    -draft.channelId,
                    draft.editingMessageId,
                    draft.text,
                    entities,
                    !draft.noWebpage,
                    markup,
                    error -> {
                        if (error == null) {
                            deliverResult(callback, draft.editingMessageId, null);
                        } else {
                            deliverResult(callback, 0, !TextUtils.isEmpty(error.text) ? error.text : "EDIT_FAILED");
                        }
                    }
            );
        });
    }

    private static void dispatchViaMtproto(
            int botAccount,
            @NonNull BotChannelPostDraft draft,
            @Nullable Utilities.Callback2<Integer, String> callback
    ) {
        final String dispatchId = UUID.randomUUID().toString();
        if (callback != null) {
            Runnable timeoutRunnable = () -> {
                PendingDispatch removed = PENDING_DISPATCHES.remove(dispatchId);
                if (removed != null && removed.callback != null) {
                    removed.callback.run(0, ERR_SEND_TIMEOUT);
                }
            };
            PENDING_DISPATCHES.put(dispatchId, new PendingDispatch(callback, timeoutRunnable));
            AndroidUtilities.runOnUIThread(timeoutRunnable, DISPATCH_TIMEOUT_MS);
        }

        AndroidUtilities.runOnUIThread(() -> {
            try {
                AccountInstance accountInstance = AccountInstance.getInstance(botAccount);
                ArrayList<TLRPC.MessageEntity> entities = MirrlyVaultStorage.decodeEntities(draft.entitiesBase64);
                TLRPC.TL_replyInlineMarkup markup = MirrlyBotPostModels.toReplyInlineMarkup(draft.rows);
                SendMessageChatArguments chatArgs = new SendMessageChatArguments.Builder()
                        .setReplyMarkup(markup)
                        .setNoForwards(draft.noForwards)
                        .setDispatchId(dispatchId)
                        .build();

                long dialogId = -draft.channelId;
                boolean notify = !draft.silent;

                if (!draft.hasMedia()) {
                    HashMap<String, String> params = new HashMap<>();
                    params.put("mirrly_dispatch_id", dispatchId);
                    SendMessagesHelper.SendMessageParams sendParams = SendMessagesHelper.SendMessageParams.of(
                            draft.text,
                            dialogId,
                            null,
                            null,
                            null,
                            !draft.noWebpage,
                            entities,
                            markup,
                            params,
                            notify,
                            0,
                            0,
                            null,
                            false
                    );
                    sendParams.noforwards = draft.noForwards;
                    sendParams.sendMessageChatArguments = chatArgs;
                    accountInstance.getSendMessagesHelper().sendMessage(sendParams);
                } else if (draft.mediaType == MirrlyBotPostModels.MEDIA_PHOTO) {
                    SendMessagesHelper.prepareSendingPhoto(
                            accountInstance,
                            draft.mediaPath,
                            null,
                            null,
                            dialogId,
                            null,
                            null,
                            null,
                            null,
                            entities,
                            null,
                            null,
                            0,
                            null,
                            null,
                            notify,
                            0,
                            0,
                            0,
                            false,
                            draft.text,
                            chatArgs,
                            0L,
                            0L,
                            0L,
                            null
                    );
                } else if (draft.mediaType == MirrlyBotPostModels.MEDIA_VIDEO) {
                    SendMessagesHelper.prepareSendingVideo(
                            accountInstance,
                            draft.mediaPath,
                            null,
                            null,
                            null,
                            dialogId,
                            null,
                            null,
                            null,
                            null,
                            entities,
                            0,
                            null,
                            notify,
                            0,
                            0,
                            false,
                            false,
                            draft.text,
                            chatArgs,
                            0L,
                            0L,
                            0L,
                            null,
                            false
                    );
                } else {
                    ArrayList<String> paths = new ArrayList<>(1);
                    paths.add(draft.mediaPath);
                    ArrayList<String> origPaths = new ArrayList<>(1);
                    origPaths.add(draft.mediaPath);
                    SendMessagesHelper.prepareSendingDocuments(
                            accountInstance,
                            paths,
                            origPaths,
                            null,
                            draft.text,
                            entities,
                            !TextUtils.isEmpty(draft.mediaMimeType) ? draft.mediaMimeType : null,
                            dialogId,
                            null,
                            null,
                            null,
                            null,
                            null,
                            notify,
                            0,
                            0,
                            null,
                            chatArgs,
                            0L,
                            false,
                            0L,
                            0L,
                            null
                    );
                }
            } catch (Throwable t) {
                FileLog.e(t);
                notifyDispatchResult(dispatchId, 0, "DISPATCH_EXCEPTION");
            }
        });
    }

    /**
     * Ensures {@code botAccount} has a usable non-min {@link TLRPC.Chat} in memory/SQLite
     * for {@code rawChannelId}, resolving public usernames across personal accounts when needed.
     */
    public static void ensureChannelInBotSession(
            int botAccount,
            long rawChannelId,
            @Nullable String hintUsername,
            @NonNull Utilities.Callback2<TLRPC.Chat, String> callback
    ) {
        long cid = Math.abs(rawChannelId);
        if (cid <= 0L || !MirrlyBotSessionHelper.isBotSession(botAccount)) {
            deliverChatResult(callback, null, ERR_BOT_NOT_ACTIVE);
            return;
        }
        MessagesController botMc = MessagesController.getInstance(botAccount);
        TLRPC.Chat cached = botMc.getChat(cid);
        if (cached != null && !cached.min && cached.access_hash != 0L) {
            deliverChatResult(callback, cached, null);
            return;
        }

        String resolvedUsername = findBestUsernameHint(botAccount, cid, hintUsername);
        if (!TextUtils.isEmpty(resolvedUsername)) {
            TLRPC.TL_contacts_resolveUsername req = new TLRPC.TL_contacts_resolveUsername();
            req.username = resolvedUsername.startsWith("@") ? resolvedUsername.substring(1) : resolvedUsername;
            ConnectionsManager.getInstance(botAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (error == null && response instanceof TLRPC.TL_contacts_resolvedPeer) {
                    TLRPC.TL_contacts_resolvedPeer res = (TLRPC.TL_contacts_resolvedPeer) response;
                    botMc.putUsers(res.users, false);
                    botMc.putChats(res.chats, false);
                    MessagesStorage.getInstance(botAccount).putUsersAndChats(res.users, res.chats, false, true);
                    TLRPC.Chat ch = botMc.getChat(cid);
                    if (ch != null && !ch.min) {
                        deliverChatResult(callback, ch, null);
                        return;
                    }
                }
                tryGetChannelZeroHash(botAccount, cid, callback);
            }), ConnectionsManager.RequestFlagFailOnServerErrors);
            return;
        }

        tryGetChannelZeroHash(botAccount, cid, callback);
    }

    private static void tryGetChannelZeroHash(
            int botAccount,
            long channelId,
            @NonNull Utilities.Callback2<TLRPC.Chat, String> callback
    ) {
        MessagesController botMc = MessagesController.getInstance(botAccount);
        MessagesStorage botMs = MessagesStorage.getInstance(botAccount);
        botMs.getStorageQueue().postRunnable(() -> {
            TLRPC.Chat dbChat = botMs.getChatSync(channelId);
            AndroidUtilities.runOnUIThread(() -> {
                if (dbChat != null && !dbChat.min && dbChat.access_hash != 0L) {
                    botMc.putChat(dbChat, true);
                    deliverChatResult(callback, dbChat, null);
                    return;
                }
                TLRPC.TL_channels_getChannels req = new TLRPC.TL_channels_getChannels();
                TLRPC.TL_inputChannel inputChannel = new TLRPC.TL_inputChannel();
                inputChannel.channel_id = channelId;
                inputChannel.access_hash = 0L;
                req.id.add(inputChannel);
                ConnectionsManager.getInstance(botAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                    if (error == null && response instanceof TLRPC.messages_Chats) {
                        TLRPC.messages_Chats res = (TLRPC.messages_Chats) response;
                        if (!res.chats.isEmpty()) {
                            TLRPC.Chat c = res.chats.get(0);
                            if (c != null && !c.min && c.access_hash != 0L) {
                                botMc.putChats(res.chats, false);
                                botMs.putUsersAndChats(null, res.chats, false, true);
                                deliverChatResult(callback, c, null);
                                return;
                            }
                        }
                    }
                    String err = error != null && !TextUtils.isEmpty(error.text) ? error.text : ERR_PRIVATE_CHANNEL_NO_ACCESS;
                    deliverChatResult(callback, null, err);
                }), ConnectionsManager.RequestFlagFailOnServerErrors);
            });
        });
    }

    @Nullable
    private static String findBestUsernameHint(int botAccount, long cid, @Nullable String hint) {
        if (!TextUtils.isEmpty(hint)) {
            return hint.trim();
        }
        LinkedChannelRef stored = MirrlyBotPostStore.getInstance(botAccount).getLinkedChannel(cid);
        if (stored != null && !TextUtils.isEmpty(stored.username)) {
            return stored.username;
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) {
                continue;
            }
            TLRPC.Chat c = MessagesController.getInstance(a).getChat(cid);
            if (c != null && !TextUtils.isEmpty(c.username)) {
                return c.username;
            }
        }
        return null;
    }

    /**
     * Discovers which logged-in MirrlyGram bots are admins with {@code post_messages} rights
     * in {@code channel} (when opened from a personal account) and records the link for both
     * personal composer entry and bot dialog shortcuts.
     */
    public static void syncLinkedBotsForPersonalChannel(
            int personalAccount,
            @Nullable TLRPC.Chat channel,
            @Nullable Utilities.Callback<ArrayList<Integer>> callback
    ) {
        syncLinkedBotsForPersonalChannel(personalAccount, channel, false, callback);
    }

    public static void syncLinkedBotsForPersonalChannel(
            int personalAccount,
            @Nullable TLRPC.Chat channel,
            boolean forceRefresh,
            @Nullable Utilities.Callback<ArrayList<Integer>> callback
    ) {
        if (channel == null || !ChatObject.isChannelAndNotMegaGroup(channel) || MirrlyBotSessionHelper.isBotSession(personalAccount)) {
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.run(new ArrayList<>()));
            }
            return;
        }
        ArrayList<Integer> botAccounts = MirrlyBotPostStore.getAuthorizedBotAccounts();
        if (botAccounts.isEmpty()) {
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.run(new ArrayList<>()));
            }
            return;
        }

        final String cacheKey = personalAccount + "_" + channel.id;
        CachedChannelBots cached = CHANNEL_ADMIN_BOT_CACHE.get(cacheKey);
        long now = System.currentTimeMillis();
        if (!forceRefresh && cached != null && !cached.botAccounts.isEmpty() && now - cached.fetchedAtMs <= ADMIN_SYNC_CACHE_TTL_MS) {
            ArrayList<Integer> valid = filterStillAuthorizedBots(cached.botAccounts);
            if (!valid.isEmpty()) {
                if (callback != null) {
                    AndroidUtilities.runOnUIThread(() -> callback.run(valid));
                }
                return;
            }
        }

        ArrayList<Utilities.Callback<ArrayList<Integer>>> waiters = new ArrayList<>();
        if (callback != null) {
            waiters.add(callback);
        }
        ArrayList<Utilities.Callback<ArrayList<Integer>>> existingWaiters = INFLIGHT_ADMIN_SYNC.putIfAbsent(cacheKey, waiters);
        if (existingWaiters != null) {
            if (callback != null) {
                synchronized (existingWaiters) {
                    existingWaiters.add(callback);
                }
            }
            return;
        }

        TLRPC.TL_channels_getParticipants req = new TLRPC.TL_channels_getParticipants();
        req.channel = MessagesController.getInputChannel(channel);
        req.filter = new TLRPC.TL_channelParticipantsAdmins();
        req.offset = 0;
        req.limit = 200;
        req.hash = 0;

        ConnectionsManager.getInstance(personalAccount).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            ArrayList<Utilities.Callback<ArrayList<Integer>>> pendingCallbacks = INFLIGHT_ADMIN_SYNC.remove(cacheKey);
            ArrayList<Integer> matched = new ArrayList<>();
            if (error == null && response instanceof TLRPC.TL_channels_channelParticipants) {
                TLRPC.TL_channels_channelParticipants res = (TLRPC.TL_channels_channelParticipants) response;
                if (res.participants != null) {
                    for (int i = 0; i < res.participants.size(); i++) {
                        long uid = extractPublishingAdminUserId(res.participants.get(i));
                        if (uid == 0L) {
                            continue;
                        }
                        for (int bIdx = 0; bIdx < botAccounts.size(); bIdx++) {
                            int botAcc = botAccounts.get(bIdx);
                            if (UserConfig.getInstance(botAcc).getClientUserId() == uid) {
                                matched.add(botAcc);
                                MirrlyBotPostStore.getInstance(botAcc).upsertLinkedChannel(
                                        new LinkedChannelRef(
                                                channel.id,
                                                channel.title,
                                                channel.username,
                                                0L,
                                                System.currentTimeMillis(),
                                                true
                                        )
                                );
                            }
                        }
                    }
                }
                if (matched.isEmpty()) {
                    CHANNEL_ADMIN_BOT_CACHE.remove(cacheKey);
                } else {
                    CHANNEL_ADMIN_BOT_CACHE.put(cacheKey, new CachedChannelBots(System.currentTimeMillis(), matched));
                }
            }
            if (pendingCallbacks != null) {
                ArrayList<Utilities.Callback<ArrayList<Integer>>> snapshot;
                synchronized (pendingCallbacks) {
                    snapshot = new ArrayList<>(pendingCallbacks);
                }
                for (int i = 0; i < snapshot.size(); i++) {
                    snapshot.get(i).run(new ArrayList<>(matched));
                }
            }
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    @NonNull
    public static ArrayList<Integer> getCachedLinkedBotsForChannel(int personalAccount, long rawChannelId) {
        long cid = Math.abs(rawChannelId);
        ArrayList<Integer> out = new ArrayList<>();
        CachedChannelBots cached = CHANNEL_ADMIN_BOT_CACHE.get(personalAccount + "_" + cid);
        if (cached != null) {
            out.addAll(filterStillAuthorizedBots(cached.botAccounts));
        }
        if (out.isEmpty()) {
            for (int botAcc : MirrlyBotPostStore.getAuthorizedBotAccounts()) {
                if (MirrlyBotPostStore.getInstance(botAcc).getLinkedChannel(cid) != null) {
                    out.add(botAcc);
                }
            }
        }
        return out;
    }

    /**
     * Populates linked channels discovered via personal accounts or previous openings into a bot session's
     * local dialog list so the bot account does not appear empty when opened.
     */
    public static void populateLinkedChannelsIntoBotDialogs(int botAccount) {
        if (!MirrlyBotSessionHelper.isBotSession(botAccount)) {
            return;
        }
        ArrayList<LinkedChannelRef> refs = MirrlyBotPostStore.getInstance(botAccount).getLinkedChannels();
        if (refs.isEmpty()) {
            return;
        }
        MessagesController botMc = MessagesController.getInstance(botAccount);
        boolean addedAny = false;
        for (int i = 0; i < refs.size(); i++) {
            LinkedChannelRef ref = refs.get(i);
            if (ref.channelId <= 0L) {
                continue;
            }
            long dialogId = -ref.channelId;
            TLRPC.Chat existingChat = botMc.getChat(ref.channelId);
            if (existingChat == null) {
                TLRPC.TL_channel stub = new TLRPC.TL_channel();
                stub.id = ref.channelId;
                stub.title = !TextUtils.isEmpty(ref.title) ? ref.title : ("Channel " + ref.channelId);
                stub.username = !TextUtils.isEmpty(ref.username) ? ref.username : null;
                if (!TextUtils.isEmpty(stub.username)) {
                    stub.flags |= 64;
                }
                stub.access_hash = ref.accessHash;
                stub.broadcast = true;
                stub.creator = false;
                stub.admin_rights = new TLRPC.TL_chatAdminRights();
                stub.admin_rights.post_messages = true;
                stub.admin_rights.edit_messages = true;
                stub.flags |= 16384;
                botMc.putChat(stub, true);
            }
            if (botMc.dialogs_dict.get(dialogId) == null) {
                TLRPC.TL_dialog dialog = new TLRPC.TL_dialog();
                dialog.id = dialogId;
                dialog.peer = new TLRPC.TL_peerChannel();
                dialog.peer.channel_id = ref.channelId;
                dialog.last_message_date = (int) (Math.max(1000L, ref.lastOpenedAtMs) / 1000L);
                botMc.dialogs_dict.put(dialogId, dialog);
                botMc.getAllDialogs().add(dialog);
                addedAny = true;
            }
        }
        if (addedAny) {
            botMc.sortDialogs(null);
            NotificationCenter.getInstance(botAccount).postNotificationName(NotificationCenter.dialogsNeedReload);
        }
    }

    private static ArrayList<Integer> filterStillAuthorizedBots(@NonNull List<Integer> raw) {
        ArrayList<Integer> out = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            int acc = raw.get(i);
            if (MirrlyBotSessionHelper.isBotSession(acc) && !out.contains(acc)) {
                out.add(acc);
            }
        }
        return out;
    }

    private static void sendViaBotApiHttp(
            @NonNull MirrlyBotPostStore store,
            long publisherBotId,
            @NonNull String token,
            @NonNull BotChannelPostDraft draft,
            @Nullable Utilities.Callback2<Integer, String> callback
    ) {
        try {
            String chatId = "-100" + draft.channelId;
            String replyMarkupJson = MirrlyBotPostModels.toBotApiReplyMarkupJson(draft.rows);
            String entitiesJson = toBotApiEntitiesJson(MirrlyVaultStorage.decodeEntities(draft.entitiesBase64));

            Request request;
            if (!draft.hasMedia()) {
                JsonObject bodyJson = new JsonObject();
                bodyJson.addProperty("chat_id", chatId);
                bodyJson.addProperty("text", draft.text);
                if (draft.silent) {
                    bodyJson.addProperty("disable_notification", true);
                }
                if (draft.noForwards) {
                    bodyJson.addProperty("protect_content", true);
                }
                if (draft.noWebpage) {
                    JsonObject linkPreview = new JsonObject();
                    linkPreview.addProperty("is_disabled", true);
                    bodyJson.add("link_preview_options", linkPreview);
                }
                if (entitiesJson != null) {
                    bodyJson.add("entities", com.google.gson.JsonParser.parseString(entitiesJson));
                }
                if (replyMarkupJson != null) {
                    bodyJson.add("reply_markup", com.google.gson.JsonParser.parseString(replyMarkupJson));
                }
                RequestBody body = RequestBody.create(
                        MirrlyBotPostModels.toJsonString(bodyJson),
                        MediaType.parse("application/json; charset=utf-8")
                );
                request = new Request.Builder()
                        .url("https://api.telegram.org/bot" + token + "/sendMessage")
                        .post(body)
                        .build();
            } else {
                File mediaFile = new File(draft.mediaPath);
                String method;
                String fieldName;
                switch (draft.mediaType) {
                    case MirrlyBotPostModels.MEDIA_PHOTO:
                        method = "sendPhoto";
                        fieldName = "photo";
                        break;
                    case MirrlyBotPostModels.MEDIA_VIDEO:
                        method = "sendVideo";
                        fieldName = "video";
                        break;
                    case MirrlyBotPostModels.MEDIA_GIF:
                        method = "sendAnimation";
                        fieldName = "animation";
                        break;
                    case MirrlyBotPostModels.MEDIA_AUDIO:
                        method = "sendAudio";
                        fieldName = "audio";
                        break;
                    default:
                        method = "sendDocument";
                        fieldName = "document";
                        break;
                }
                String mime = !TextUtils.isEmpty(draft.mediaMimeType) ? draft.mediaMimeType : "application/octet-stream";
                String fileName = !TextUtils.isEmpty(draft.mediaFileName) ? draft.mediaFileName : mediaFile.getName();
                MediaType parsedMime = MediaType.parse(mime);
                if (parsedMime == null) {
                    parsedMime = MediaType.parse("application/octet-stream");
                }
                MultipartBody.Builder mb = new MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("chat_id", chatId)
                        .addFormDataPart(fieldName, fileName, RequestBody.create(mediaFile, parsedMime));
                if (!TextUtils.isEmpty(draft.text)) {
                    mb.addFormDataPart("caption", draft.text);
                }
                if (entitiesJson != null) {
                    mb.addFormDataPart("caption_entities", entitiesJson);
                }
                if (draft.silent) {
                    mb.addFormDataPart("disable_notification", "true");
                }
                if (draft.noForwards) {
                    mb.addFormDataPart("protect_content", "true");
                }
                if (replyMarkupJson != null) {
                    mb.addFormDataPart("reply_markup", replyMarkupJson);
                }
                request = new Request.Builder()
                        .url("https://api.telegram.org/bot" + token + "/" + method)
                        .post(mb.build())
                        .build();
            }

            BotApiHttpResult res = executeBotApiCall(request, draft.hasMedia());
            JsonObject parsed = MirrlyBotPostModels.parseJsonObject(res.body);
            if (res.code >= 200 && res.code < 300 && parsed != null && parsed.has("ok") && parsed.get("ok").getAsBoolean()) {
                int msgId = 0;
                if (parsed.has("result") && parsed.get("result").isJsonObject()) {
                    JsonObject resObj = parsed.getAsJsonObject("result");
                    if (resObj.has("message_id")) {
                        msgId = resObj.get("message_id").getAsInt();
                    }
                }
                if (msgId > 0) {
                    store.recordPublishedMessage(draft.channelId, msgId, publisherBotId);
                }
                deliverResult(callback, Math.max(1, msgId), null);
            } else {
                String desc = parsed != null && parsed.has("description") ? parsed.get("description").getAsString() : ("HTTP_" + res.code);
                deliverResult(callback, 0, MirrlyBotPostModels.redactBotTokensInText(desc, token));
            }
        } catch (Throwable t) {
            String safeErr = sanitizeBotApiError(t, token);
            FileLog.e("MirrlyBotPostDispatcher BotAPI error for bot " + MirrlyBotSessionHelper.redactToken(token) + ": " + safeErr);
            deliverResult(callback, 0, safeErr);
        }
    }

    private static void editViaBotApiHttp(
            @NonNull String token,
            @NonNull BotChannelPostDraft draft,
            @Nullable Utilities.Callback2<Integer, String> callback
    ) {
        try {
            String chatId = "-100" + draft.channelId;
            String replyMarkupJson = MirrlyBotPostModels.toBotApiReplyMarkupJson(draft.rows);
            if (replyMarkupJson == null) {
                replyMarkupJson = "{\"inline_keyboard\":[]}";
            }
            String entitiesJson = toBotApiEntitiesJson(MirrlyVaultStorage.decodeEntities(draft.entitiesBase64));

            JsonObject bodyJson = new JsonObject();
            bodyJson.addProperty("chat_id", chatId);
            bodyJson.addProperty("message_id", draft.editingMessageId);
            bodyJson.add("reply_markup", com.google.gson.JsonParser.parseString(replyMarkupJson));

            final String method;
            if (draft.hasMedia()) {
                method = "editMessageCaption";
                bodyJson.addProperty("caption", draft.text);
                if (entitiesJson != null) {
                    bodyJson.add("caption_entities", com.google.gson.JsonParser.parseString(entitiesJson));
                }
            } else if (!TextUtils.isEmpty(draft.text)) {
                method = "editMessageText";
                bodyJson.addProperty("text", draft.text);
                if (draft.noWebpage) {
                    JsonObject linkPreview = new JsonObject();
                    linkPreview.addProperty("is_disabled", true);
                    bodyJson.add("link_preview_options", linkPreview);
                }
                if (entitiesJson != null) {
                    bodyJson.add("entities", com.google.gson.JsonParser.parseString(entitiesJson));
                }
            } else {
                method = "editMessageReplyMarkup";
            }

            RequestBody body = RequestBody.create(
                    MirrlyBotPostModels.toJsonString(bodyJson),
                    MediaType.parse("application/json; charset=utf-8")
            );
            Request request = new Request.Builder()
                    .url("https://api.telegram.org/bot" + token + "/" + method)
                    .post(body)
                    .build();

            BotApiHttpResult res = executeBotApiCall(request, false);
            JsonObject parsed = MirrlyBotPostModels.parseJsonObject(res.body);
            if (res.code >= 200 && res.code < 300 && parsed != null && parsed.has("ok") && parsed.get("ok").getAsBoolean()) {
                deliverResult(callback, draft.editingMessageId, null);
            } else {
                String desc = parsed != null && parsed.has("description") ? parsed.get("description").getAsString() : ("HTTP_" + res.code);
                deliverResult(callback, 0, MirrlyBotPostModels.redactBotTokensInText(desc, token));
            }
        } catch (Throwable t) {
            String safeErr = sanitizeBotApiError(t, token);
            FileLog.e("MirrlyBotPostDispatcher BotAPI edit error for bot " + MirrlyBotSessionHelper.redactToken(token) + ": " + safeErr);
            deliverResult(callback, 0, safeErr);
        }
    }

    @NonNull
    static String sanitizeBotApiError(@NonNull Throwable t, @Nullable String token) {
        if (isTimeoutThrowable(t)) {
            return ERR_BOT_API_TIMEOUT;
        }
        String msg = t.getMessage();
        if (TextUtils.isEmpty(msg) && t.getCause() != null) {
            msg = t.getCause().getMessage();
        }
        if (TextUtils.isEmpty(msg)) {
            return "BOT_API_NETWORK_ERROR";
        }
        return MirrlyBotPostModels.redactBotTokensInText(msg, token);
    }

    private static boolean isTimeoutThrowable(@Nullable Throwable t) {
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 6) {
            if (cur instanceof SocketTimeoutException || cur instanceof InterruptedIOException) {
                String m = cur.getMessage();
                if (cur instanceof SocketTimeoutException
                        || (m != null && m.toLowerCase().contains("timeout"))) {
                    return true;
                }
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String low = msg.toLowerCase();
                if (low.contains("dns timeout") || low.contains("timed out")) {
                    return true;
                }
            }
            cur = cur.getCause();
            depth++;
        }
        return false;
    }

    private static final class BotApiHttpResult {
        final int code;
        @NonNull final String body;

        BotApiHttpResult(int code, @NonNull String body) {
            this.code = code;
            this.body = body;
        }
    }

    /**
     * Executes an HTTPS Bot API call safely across network censorship and proxy topologies:
     * 1. Active warm MASQUE Cloudflare WARP proxy (if ready);
     * 2. External non-loopback SOCKS5 proxy configured in Telegram settings (skipping local
     *    MirrlyEngine MTProto-DC bridges on 127.0.0.1 that cannot proxy api.telegram.org);
     * 3. Direct HTTPS via OS network / active system VPN (Mirrly TG Proxy), unless direct
     *    recently failed inside cooldown;
     * 4. On-demand built-in MASQUE tunnel fallback if direct HTTPS is reset/blocked by DPI.
     */
    @NonNull
    private static BotApiHttpResult executeBotApiCall(@NonNull Request request, boolean isUpload) throws IOException {
        IOException lastError = null;
        String method = extractBotMethodName(request);
        long now = System.currentTimeMillis();
        boolean preferDirectFirst = stickyRoute == ROUTE_DIRECT && (now - stickyRouteAtMs) < STICKY_ROUTE_TTL_MS;

        Proxy warmMasqueProxy = resolveWarmMasqueProxy();
        if (warmMasqueProxy != null && !preferDirectFirst) {
            try {
                BotApiHttpResult res = executeRouteAttempt(
                        "warm_masque", method, warmMasqueProxy, isUpload, 5, 8, 10, request);
                markStickyRoute(ROUTE_WARM_MASQUE);
                return res;
            } catch (IOException e) {
                lastError = e;
            }
        }

        Proxy externalSocks = resolveExternalSocksProxy();
        if (externalSocks != null && !preferDirectFirst) {
            try {
                BotApiHttpResult res = executeRouteAttempt(
                        "ext_socks", method, externalSocks, isUpload, 5, 8, 10, request);
                markStickyRoute(ROUTE_EXT_SOCKS);
                return res;
            } catch (IOException e) {
                lastError = e;
            }
        }

        boolean skipRecentDeadDirect = !isUpload && (now - lastDirectFailAtMs) < DIRECT_FAIL_COOLDOWN_MS;
        if (!skipRecentDeadDirect || preferDirectFirst) {
            try {
                BotApiHttpResult res = executeRouteAttempt(
                        "direct", method, Proxy.NO_PROXY, isUpload, 4, 7, 8, request);
                markStickyRoute(ROUTE_DIRECT);
                lastDirectFailAtMs = 0L;
                return res;
            } catch (IOException e) {
                lastError = e;
                lastDirectFailAtMs = System.currentTimeMillis();
                if (stickyRoute == ROUTE_DIRECT) {
                    stickyRoute = ROUTE_NONE;
                }
            }
        }

        if (warmMasqueProxy != null && preferDirectFirst) {
            try {
                BotApiHttpResult res = executeRouteAttempt(
                        "warm_masque", method, warmMasqueProxy, isUpload, 5, 8, 10, request);
                markStickyRoute(ROUTE_WARM_MASQUE);
                return res;
            } catch (IOException e) {
                lastError = e;
            }
        }

        if (externalSocks != null && preferDirectFirst) {
            try {
                BotApiHttpResult res = executeRouteAttempt(
                        "ext_socks", method, externalSocks, isUpload, 5, 8, 10, request);
                markStickyRoute(ROUTE_EXT_SOCKS);
                return res;
            } catch (IOException e) {
                lastError = e;
            }
        }

        long tAcquire = System.currentTimeMillis();
        if (MasqueProxyController.acquireForBotApi(ApplicationLoader.applicationContext, 7_500L)) {
            FileLog.d("MirrlyBotPostDispatcher " + method + " masque acquire ok ms="
                    + (System.currentTimeMillis() - tAcquire));
            try {
                Proxy onDemandMasque = resolveWarmMasqueProxy();
                if (onDemandMasque != null) {
                    BotApiHttpResult res = executeRouteAttempt(
                            "ondemand_masque", method, onDemandMasque, isUpload, 6, 9, 11, request);
                    markStickyRoute(ROUTE_WARM_MASQUE);
                    return res;
                }
            } catch (IOException e) {
                lastError = e;
            } finally {
                MasqueProxyController.releaseForBotApi();
            }
        } else {
            FileLog.d("MirrlyBotPostDispatcher " + method + " masque acquire skipped/failed ms="
                    + (System.currentTimeMillis() - tAcquire));
        }

        throw lastError != null ? lastError : new IOException("BOT_API_UNREACHABLE");
    }

    private static void markStickyRoute(int route) {
        stickyRoute = route;
        stickyRouteAtMs = System.currentTimeMillis();
    }

    @NonNull
    private static BotApiHttpResult executeRouteAttempt(
            @NonNull String routeName,
            @NonNull String method,
            @NonNull Proxy proxy,
            boolean isUpload,
            int connectTimeoutSec,
            int readTimeoutSec,
            int callTimeoutSec,
            @NonNull Request request
    ) throws IOException {
        long t0 = System.currentTimeMillis();
        try {
            OkHttpClient client = buildHttpClient(proxy, isUpload, connectTimeoutSec, readTimeoutSec, callTimeoutSec);
            BotApiHttpResult res = executeSingleHttpRequest(client, request);
            FileLog.d("MirrlyBotPostDispatcher " + method + " route=" + routeName
                    + " http=" + res.code + " ms=" + (System.currentTimeMillis() - t0));
            return res;
        } catch (IOException e) {
            FileLog.d("MirrlyBotPostDispatcher " + method + " route=" + routeName
                    + " fail=" + e.getClass().getSimpleName() + ": "
                    + MirrlyBotPostModels.redactBotTokensInText(e.getMessage(), null)
                    + " ms=" + (System.currentTimeMillis() - t0));
            throw e;
        }
    }

    @NonNull
    private static String extractBotMethodName(@NonNull Request request) {
        try {
            List<String> segments = request.url().pathSegments();
            if (!segments.isEmpty()) {
                return segments.get(segments.size() - 1);
            }
        } catch (Throwable ignored) {
        }
        return "botApi";
    }

    @NonNull
    private static BotApiHttpResult executeSingleHttpRequest(@NonNull OkHttpClient client, @NonNull Request request) throws IOException {
        try (Response response = client.newCall(request).execute()) {
            ResponseBody rb = response.body();
            String rawBody = rb != null ? rb.string() : "";
            return new BotApiHttpResult(response.code(), rawBody);
        }
    }

    @Nullable
    private static Proxy resolveWarmMasqueProxy() {
        if (!MasqueProxyController.isRunning()) {
            return null;
        }
        MasqueNativeEngine.EngineStatus st = MasqueProxyController.getStatusSnapshot();
        if (!st.isReady()) {
            return null;
        }
        if (st.httpPort > 0) {
            return new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", st.httpPort));
        }
        if (st.socksPort > 0) {
            return new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", st.socksPort));
        }
        return null;
    }

    @Nullable
    private static Proxy resolveExternalSocksProxy() {
        if (!SharedConfig.isProxyEnabled() || SharedConfig.currentProxy == null) {
            return null;
        }
        org.telegram.utils.proxy.ProxySettings ps = SharedConfig.currentProxy.settings;
        if (ps.getType() == org.telegram.utils.proxy.ProxySettings.Type.SOCKS5
                && TextUtils.isEmpty(ps.getUser())
                && TextUtils.isEmpty(ps.getPassword())
                && !TextUtils.isEmpty(ps.getAddress())
                && !MirrlyBotPostModels.isLoopbackAddress(ps.getAddress())
                && ps.getPort() > 0) {
            return new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(ps.getAddress(), ps.getPort()));
        }
        return null;
    }

    @NonNull
    private static OkHttpClient buildHttpClient(
            @NonNull Proxy proxy,
            boolean isUpload,
            int connectTimeoutSec,
            int readTimeoutSec,
            int callTimeoutSec
    ) {
        return BASE_HTTP_CLIENT.newBuilder()
                .connectTimeout(isUpload ? Math.max(10, connectTimeoutSec) : connectTimeoutSec, TimeUnit.SECONDS)
                .writeTimeout(isUpload ? 60 : Math.max(7, readTimeoutSec), TimeUnit.SECONDS)
                .readTimeout(isUpload ? 30 : readTimeoutSec, TimeUnit.SECONDS)
                .callTimeout(isUpload ? 90 : callTimeoutSec, TimeUnit.SECONDS)
                .proxy(proxy)
                .build();
    }

    @Nullable
    private static String toBotApiEntitiesJson(@Nullable ArrayList<TLRPC.MessageEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return null;
        }
        JsonArray arr = new JsonArray();
        for (int i = 0; i < entities.size(); i++) {
            TLRPC.MessageEntity e = entities.get(i);
            if (e == null || e.length <= 0) {
                continue;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("offset", e.offset);
            obj.addProperty("length", e.length);
            if (e instanceof TLRPC.TL_messageEntityBold) {
                obj.addProperty("type", "bold");
            } else if (e instanceof TLRPC.TL_messageEntityItalic) {
                obj.addProperty("type", "italic");
            } else if (e instanceof TLRPC.TL_messageEntityUnderline) {
                obj.addProperty("type", "underline");
            } else if (e instanceof TLRPC.TL_messageEntityStrike) {
                obj.addProperty("type", "strikethrough");
            } else if (e instanceof TLRPC.TL_messageEntitySpoiler) {
                obj.addProperty("type", "spoiler");
            } else if (e instanceof TLRPC.TL_messageEntityCode) {
                obj.addProperty("type", "code");
            } else if (e instanceof TLRPC.TL_messageEntityPre) {
                obj.addProperty("type", "pre");
                if (!TextUtils.isEmpty(e.language)) {
                    obj.addProperty("language", e.language);
                }
            } else if (e instanceof TLRPC.TL_messageEntityBlockquote) {
                obj.addProperty("type", e.collapsed ? "expandable_blockquote" : "blockquote");
            } else if (e instanceof TLRPC.TL_messageEntityTextUrl) {
                obj.addProperty("type", "text_link");
                if (!TextUtils.isEmpty(e.url)) {
                    obj.addProperty("url", e.url);
                }
            } else if (e instanceof TLRPC.TL_messageEntityCustomEmoji) {
                obj.addProperty("type", "custom_emoji");
                obj.addProperty("custom_emoji_id", String.valueOf(((TLRPC.TL_messageEntityCustomEmoji) e).document_id));
            } else if (e instanceof TLRPC.TL_messageEntityFormattedDate) {
                TLRPC.TL_messageEntityFormattedDate fd = (TLRPC.TL_messageEntityFormattedDate) e;
                obj.addProperty("type", "date_time");
                obj.addProperty("unix_time", fd.date);
                StringBuilder fmt = new StringBuilder();
                if (fd.relative) {
                    fmt.append('r');
                } else {
                    if (fd.day_of_week) fmt.append('w');
                    if (fd.short_date) fmt.append('d');
                    if (fd.long_date) fmt.append('D');
                    if (fd.short_time) fmt.append('t');
                    if (fd.long_time) fmt.append('T');
                }
                if (fmt.length() > 0) {
                    obj.addProperty("date_time_format", fmt.toString());
                }
            } else {
                continue;
            }
            arr.add(obj);
        }
        return arr.size() > 0 ? arr.toString() : null;
    }

    private static void deliverResult(@Nullable Utilities.Callback2<Integer, String> callback, int msgId, @Nullable String err) {
        if (callback != null) {
            AndroidUtilities.runOnUIThread(() -> callback.run(msgId, err));
        }
    }

    private static void deliverChatResult(@NonNull Utilities.Callback2<TLRPC.Chat, String> callback, @Nullable TLRPC.Chat chat, @Nullable String err) {
        AndroidUtilities.runOnUIThread(() -> callback.run(chat, err));
    }
}
