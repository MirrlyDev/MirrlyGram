package org.telegram.messenger.mirrly;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.PowerManager;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotChannelPostDraft;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.ScheduledBotPost;
import org.telegram.messenger.mirrly.MirrlyBotPostScheduleMath.Decision;
import org.telegram.messenger.mirrly.MirrlyBotPostScheduleMath.ScheduleEvaluation;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Local bot post scheduling engine using AlarmManager + JobScheduler +
 * connection state observers. Telegram blocks server scheduling for bots
 * (SCHEDULE_BOT_NOT_ALLOWED), so posts and copied media are stored in
 * AES-256-GCM per-account storage and executed cleanly in background.
 */
public final class MirrlyBotPostScheduler {

    public static final String ACTION_ALARM_WAKEUP = "org.telegram.messenger.mirrly.BOT_SCHEDULE_WAKEUP";
    public static final String ACTION_PUBLISH_NOW = "org.telegram.messenger.mirrly.BOT_SCHEDULE_PUBLISH_NOW";
    public static final String ACTION_OPEN_SCHEDULE_QUEUE = "org.telegram.messenger.mirrly.OPEN_BOT_SCHEDULE_QUEUE";

    public static final String EXTRA_POST_ID = "post_id";
    public static final String EXTRA_BOT_ACCOUNT = "bot_account";
    public static final String EXTRA_CHANNEL_ID = "channel_id";

    private static final int ALARM_REQUEST_CODE = 89100;
    private static final int JOB_ID_NETWORK_WATCH = 89101;
    private static final int NOTIF_BASE_MISSED = 89200;
    private static final int NOTIF_BASE_PUBLISHED = 89500;
    private static final String NOTIFICATION_TAG_PREFIX = "mirrly_bot_sched_";
    private static final String FALLBACK_CHANNEL_ID = "mirrly_bot_schedule_fallback";

    private static final long RETRY_BASE_MS = 20_000L;
    private static final long SAFETY_OFFLINE_TICK_MS = 5L * 60L * 1000L;

    private static final DispatchQueue QUEUE = new DispatchQueue("mirrlyBotPostScheduler");
    private static final Set<String> IN_FLIGHT_IDS = Collections.synchronizedSet(new HashSet<>());
    private static volatile boolean observersRegistered = false;
    private static volatile boolean orphanRecoveryDone = false;

    private static final NotificationCenter.NotificationCenterDelegate CONNECTION_OBSERVER = (id, account, args) -> {
        if (id == NotificationCenter.didUpdateConnectionState) {
            int state = ConnectionsManager.getInstance(account).getConnectionState();
            if (state == ConnectionsManager.ConnectionStateConnected) {
                QUEUE.postRunnable(() -> {
                    if (hasAnyWaitingOrDuePosts()) {
                        processDuePostsInternal("connection_restored", null);
                    }
                });
            }
        }
    };

    private MirrlyBotPostScheduler() {
    }

    public static void initAndRecover(@Nullable Context context) {
        final Context appCtx = resolveContext(context);
        if (appCtx == null) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (!observersRegistered) {
                observersRegistered = true;
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    NotificationCenter.getInstance(a).addObserver(CONNECTION_OBSERVER, NotificationCenter.didUpdateConnectionState);
                }
            }
        });
        QUEUE.postRunnable(() -> {
            if (!orphanRecoveryDone) {
                orphanRecoveryDone = true;
                resetOrphanedSendingPosts();
            }
            processDuePostsInternal("init_recover", null);
        });
    }

    public static void onDeviceBoot(@Nullable Context context) {
        final Context appCtx = resolveContext(context);
        if (appCtx == null) {
            return;
        }
        QUEUE.postRunnable(() -> {
            resetOrphanedSendingPosts();
            processDuePostsInternal("boot_completed", null);
        });
    }

    public static void rescheduleAlarmsAsync() {
        QUEUE.postRunnable(() -> processDuePostsInternal("reschedule_alarms", null));
    }

    @Nullable
    public static ScheduledBotPost schedulePost(
            @Nullable Context context,
            @NonNull BotChannelPostDraft sourceDraft,
            long targetEpochMillis,
            @Nullable String replacingPostId
    ) {
        Context appCtx = resolveContext(context);
        if (MirrlyBotPostModels.validateDraft(sourceDraft) != MirrlyBotPostModels.ValidationError.OK) {
            return null;
        }
        BotChannelPostDraft draftCopy = sourceDraft.copy();
        if (draftCopy.standaloneBotId > 0L) {
            draftCopy.botAccountId = MirrlyBotPostModels.BOT_ACCOUNT_STANDALONE;
        }
        MirrlyBotPostStore store = MirrlyBotPostStore.getForDraft(draftCopy);
        if (draftCopy.hasMedia()) {
            String copiedPath = store.copyMediaToPrivateStore(appCtx, draftCopy.mediaPath);
            if (TextUtils.isEmpty(copiedPath)) {
                return null;
            }
            draftCopy.mediaPath = copiedPath;
        }

        long normalized = MirrlyBotPostScheduleMath.normalizeToMinuteBoundary(targetEpochMillis);
        ScheduledBotPost post = new ScheduledBotPost();
        post.id = !TextUtils.isEmpty(replacingPostId) ? replacingPostId : UUID.randomUUID().toString();
        post.draft = draftCopy;
        post.scheduledAtMillis = normalized;
        post.originalTargetMillis = normalized;
        post.prettySlot = MirrlyBotPostScheduleMath.isPrettyTimeSlot(normalized, TimeZone.getDefault());
        post.state = MirrlyBotPostModels.STATE_PENDING;
        post.lastError = "";
        post.retryAttempt = 0;

        cancelNotificationForPost(appCtx, post.id);
        store.upsertScheduledPost(post);
        rescheduleAlarmsAsync();
        return post;
    }

    public static boolean reschedulePost(
            @Nullable Context context,
            int botAccountId,
            @NonNull String postId,
            long newTargetEpochMillis
    ) {
        MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(botAccountId);
        ScheduledBotPost post = store.getScheduledPost(postId);
        if (post == null) {
            return false;
        }
        long normalized = MirrlyBotPostScheduleMath.normalizeToMinuteBoundary(newTargetEpochMillis);
        post.scheduledAtMillis = normalized;
        post.originalTargetMillis = normalized;
        post.prettySlot = MirrlyBotPostScheduleMath.isPrettyTimeSlot(normalized, TimeZone.getDefault());
        post.state = MirrlyBotPostModels.STATE_PENDING;
        post.lastError = "";
        post.retryAttempt = 0;

        cancelNotificationForPost(resolveContext(context), post.id);
        store.upsertScheduledPost(post);
        rescheduleAlarmsAsync();
        return true;
    }

    public static void deleteScheduledPost(@Nullable Context context, int botAccountId, @NonNull String postId) {
        IN_FLIGHT_IDS.remove(postId);
        cancelNotificationForPost(resolveContext(context), postId);
        MirrlyBotPostStore.getInstance(botAccountId).removeScheduledPost(postId);
        rescheduleAlarmsAsync();
    }

    public static void cancelAccountJobs(int botAccountId) {
        Context ctx = resolveContext(null);
        MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(botAccountId);
        ArrayList<ScheduledBotPost> posts = store.getScheduledPosts();
        for (int i = 0; i < posts.size(); i++) {
            ScheduledBotPost post = posts.get(i);
            IN_FLIGHT_IDS.remove(post.id);
            cancelNotificationForPost(ctx, post.id);
        }
    }

    public static void publishScheduledPostNow(
            @Nullable Context context,
            int botAccountId,
            @NonNull String postId,
            @Nullable Utilities.Callback2<Integer, String> callback
    ) {
        Context appCtx = resolveContext(context);
        QUEUE.postRunnable(() -> {
            MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(botAccountId);
            ScheduledBotPost post = store.getScheduledPost(postId);
            if (post == null) {
                deliverCallback(callback, 0, "POST_NOT_FOUND");
                return;
            }
            if (!IN_FLIGHT_IDS.add(post.id)) {
                deliverCallback(callback, 0, "ALREADY_SENDING");
                return;
            }
            cancelNotificationForPost(appCtx, post.id);
            post.state = MirrlyBotPostModels.STATE_SENDING;
            post.lastError = "";
            store.upsertScheduledPost(post);

            final PowerManager.WakeLock wl = acquireShortWakeLock(appCtx);
            MirrlyBotPostDispatcher.publishOrEditDraft(post.draft, (msgId, err) -> {
                QUEUE.postRunnable(() -> {
                    IN_FLIGHT_IDS.remove(post.id);
                    try {
                        if (msgId > 0) {
                            store.removeScheduledPost(post.id);
                            processDuePostsInternal("manual_publish_done", null);
                            deliverCallback(callback, msgId, null);
                        } else {
                            ScheduledBotPost latest = store.getScheduledPost(post.id);
                            if (latest != null) {
                                latest.state = MirrlyBotPostModels.STATE_FAILED;
                                latest.lastError = err != null ? err : "SEND_FAILED";
                                store.upsertScheduledPost(latest);
                            }
                            processDuePostsInternal("manual_publish_fail", null);
                            deliverCallback(callback, 0, err);
                        }
                    } finally {
                        releaseWakeLockQuietly(wl);
                    }
                });
            });
        });
    }

    public static void processDuePosts(@Nullable Context context, @NonNull String reason, @Nullable Runnable onComplete) {
        resolveContext(context);
        QUEUE.postRunnable(() -> processDuePostsInternal(reason, onComplete));
    }

    private static void resetOrphanedSendingPosts() {
        ArrayList<ScheduledBotPost> all = MirrlyBotPostStore.getAllScheduledPostsAcrossAccounts();
        for (int i = 0; i < all.size(); i++) {
            ScheduledBotPost post = all.get(i);
            if (post.state == MirrlyBotPostModels.STATE_SENDING && !IN_FLIGHT_IDS.contains(post.id)) {
                post.state = MirrlyBotPostModels.STATE_PENDING;
                MirrlyBotPostStore.getInstance(post.draft.botAccountId).upsertScheduledPost(post);
            }
        }
    }

    private static boolean hasAnyWaitingOrDuePosts() {
        long now = System.currentTimeMillis();
        ArrayList<ScheduledBotPost> all = MirrlyBotPostStore.getAllScheduledPostsAcrossAccounts();
        for (int i = 0; i < all.size(); i++) {
            ScheduledBotPost post = all.get(i);
            if (post.state == MirrlyBotPostModels.STATE_WAITING_NETWORK) {
                return true;
            }
            if (post.state == MirrlyBotPostModels.STATE_PENDING && post.scheduledAtMillis <= now) {
                return true;
            }
        }
        return false;
    }

    private static void processDuePostsInternal(@NonNull String reason, @Nullable Runnable onComplete) {
        Context ctx = resolveContext(null);
        ArrayList<ScheduledBotPost> all = MirrlyBotPostStore.getAllScheduledPostsAcrossAccounts();
        if (all.isEmpty()) {
            armAlarmAndJob(ctx, Long.MAX_VALUE, false);
            notifyComplete(onComplete);
            return;
        }

        long now = System.currentTimeMillis();
        boolean hasNetwork = isDeviceOnline(ctx);
        TimeZone tz = TimeZone.getDefault();

        long earliestFutureAlarm = Long.MAX_VALUE;
        boolean needsNetworkJob = false;
        final AtomicInteger pendingDispatches = new AtomicInteger(0);
        final AtomicBoolean callbackFired = new AtomicBoolean(false);

        final Runnable maybeFinish = () -> {
            if (pendingDispatches.get() <= 0 && callbackFired.compareAndSet(false, true)) {
                notifyComplete(onComplete);
            }
        };

        for (int i = 0; i < all.size(); i++) {
            ScheduledBotPost post = all.get(i);
            if (IN_FLIGHT_IDS.contains(post.id)) {
                continue;
            }
            if (post.state == MirrlyBotPostModels.STATE_MISSED_OVERDUE
                    || post.state == MirrlyBotPostModels.STATE_FAILED
                    || post.state == MirrlyBotPostModels.STATE_SENDING) {
                continue;
            }

            MirrlyBotPostStore store = MirrlyBotPostStore.getInstance(post.draft.botAccountId);
            ScheduleEvaluation eval = MirrlyBotPostScheduleMath.evaluate(post, now, hasNetwork, tz);

            if (eval.decision == Decision.WAIT_UNTIL) {
                if (post.state != MirrlyBotPostModels.STATE_PENDING) {
                    post.state = MirrlyBotPostModels.STATE_PENDING;
                    store.upsertScheduledPost(post);
                }
                earliestFutureAlarm = Math.min(earliestFutureAlarm, eval.targetMillis);
            } else if (eval.decision == Decision.RESCHEDULE_PRETTY) {
                post.scheduledAtMillis = eval.targetMillis;
                post.state = MirrlyBotPostModels.STATE_PENDING;
                store.upsertScheduledPost(post);
                earliestFutureAlarm = Math.min(earliestFutureAlarm, eval.targetMillis);
                if (!hasNetwork) {
                    needsNetworkJob = true;
                }
            } else if (eval.decision == Decision.WAIT_FOR_NETWORK) {
                needsNetworkJob = true;
                if (post.state != MirrlyBotPostModels.STATE_WAITING_NETWORK) {
                    post.state = MirrlyBotPostModels.STATE_WAITING_NETWORK;
                    store.upsertScheduledPost(post);
                }
                long baseOrig = post.originalTargetMillis > 0L ? post.originalTargetMillis : post.scheduledAtMillis;
                long overdueDeadline = baseOrig + MirrlyBotPostScheduleMath.OVERDUE_WINDOW_MS + 5_000L;
                long nextTick = Math.min(overdueDeadline, now + SAFETY_OFFLINE_TICK_MS);
                if (post.prettySlot) {
                    long nextSlot = MirrlyBotPostScheduleMath.nextPrettySlotAfter(now, tz);
                    nextTick = Math.min(nextTick, nextSlot);
                }
                earliestFutureAlarm = Math.min(earliestFutureAlarm, Math.max(now + 15_000L, nextTick));
            } else if (eval.decision == Decision.MARK_MISSED_OVERDUE) {
                post.state = MirrlyBotPostModels.STATE_MISSED_OVERDUE;
                store.upsertScheduledPost(post);
                postMissedNotification(ctx, post);
            } else if (eval.decision == Decision.SEND_NOW) {
                if (!IN_FLIGHT_IDS.add(post.id)) {
                    continue;
                }
                pendingDispatches.incrementAndGet();
                post.state = MirrlyBotPostModels.STATE_SENDING;
                post.lastError = "";
                store.upsertScheduledPost(post);

                final ScheduledBotPost sendingPost = post.copy();
                final PowerManager.WakeLock wl = acquireShortWakeLock(ctx);
                MirrlyBotPostDispatcher.publishOrEditDraft(sendingPost.draft, (msgId, err) -> {
                    QUEUE.postRunnable(() -> {
                        IN_FLIGHT_IDS.remove(sendingPost.id);
                        try {
                            handleBackgroundDispatchResult(ctx, store, sendingPost, msgId, err);
                        } finally {
                            releaseWakeLockQuietly(wl);
                            if (pendingDispatches.decrementAndGet() <= 0) {
                                processDuePostsInternal("dispatch_settled", null);
                                maybeFinish.run();
                            }
                        }
                    });
                });
            }
        }

        armAlarmAndJob(ctx, earliestFutureAlarm, needsNetworkJob);
        if (pendingDispatches.get() == 0) {
            maybeFinish.run();
        } else if (onComplete != null) {
            // Hard cap safety so JobService/BroadcastReceiver doesn't hang forever if a socket stalls.
            AndroidUtilities.runOnUIThread(maybeFinish, 35_000L);
        }
    }

    private static void handleBackgroundDispatchResult(
            @Nullable Context ctx,
            @NonNull MirrlyBotPostStore store,
            @NonNull ScheduledBotPost post,
            int msgId,
            @Nullable String err
    ) {
        if (msgId > 0) {
            store.removeScheduledPost(post.id);
            cancelNotificationForPost(ctx, post.id);
            if (ApplicationLoader.mainInterfacePaused) {
                postPublishedNotification(ctx, post);
            }
            return;
        }

        ScheduledBotPost current = store.getScheduledPost(post.id);
        if (current == null) {
            return;
        }
        String safeErr = !TextUtils.isEmpty(err) ? err : "SEND_FAILED";
        current.lastError = safeErr;
        current.retryAttempt++;

        if (isPermanentFailureError(safeErr) || current.retryAttempt > 3) {
            current.state = MirrlyBotPostModels.STATE_FAILED;
            store.upsertScheduledPost(current);
            postMissedNotification(ctx, current);
            return;
        }

        long now = System.currentTimeMillis();
        long baseOrig = current.originalTargetMillis > 0L ? current.originalTargetMillis : current.scheduledAtMillis;
        long overdue = now - baseOrig;
        if (overdue > MirrlyBotPostScheduleMath.OVERDUE_WINDOW_MS) {
            current.state = MirrlyBotPostModels.STATE_MISSED_OVERDUE;
            store.upsertScheduledPost(current);
            postMissedNotification(ctx, current);
            return;
        }

        if (current.prettySlot) {
            long nextSlot = MirrlyBotPostScheduleMath.nextPrettySlotAfter(now, TimeZone.getDefault());
            if (nextSlot - baseOrig <= MirrlyBotPostScheduleMath.OVERDUE_WINDOW_MS) {
                current.scheduledAtMillis = nextSlot;
                current.state = MirrlyBotPostModels.STATE_PENDING;
                store.upsertScheduledPost(current);
            } else {
                current.state = MirrlyBotPostModels.STATE_MISSED_OVERDUE;
                store.upsertScheduledPost(current);
                postMissedNotification(ctx, current);
            }
        } else {
            long backoff = RETRY_BASE_MS << Math.min(3, Math.max(0, current.retryAttempt - 1));
            current.scheduledAtMillis = now + backoff;
            current.state = isDeviceOnline(ctx) ? MirrlyBotPostModels.STATE_PENDING : MirrlyBotPostModels.STATE_WAITING_NETWORK;
            store.upsertScheduledPost(current);
        }
    }

    private static boolean isPermanentFailureError(@NonNull String err) {
        String upper = err.toUpperCase(Locale.ROOT);
        return upper.contains("CHAT_WRITE_FORBIDDEN")
                || upper.contains("CHAT_ADMIN_REQUIRED")
                || upper.contains("CHANNEL_PRIVATE")
                || upper.contains("CHANNEL_INVALID")
                || upper.contains("MESSAGE_TOO_LONG")
                || upper.contains("BUTTON_URL_INVALID")
                || upper.contains("REPLY_MARKUP_INVALID")
                || upper.contains("BOT_SESSION_NOT_ACTIVE")
                || upper.contains("STANDALONE_BOT_TOKEN_MISSING")
                || upper.contains("BOT_API_FILE_TOO_LARGE")
                || upper.contains("NOT ENOUGH RIGHTS")
                || upper.contains("CHAT NOT FOUND")
                || upper.contains("HAVE NO RIGHTS TO SEND")
                || upper.contains("MEDIA_FILE_MISSING")
                || upper.contains("INVALID_DRAFT")
                || upper.contains("UNAUTHORIZED")
                || upper.contains("FORBIDDEN");
    }

    private static void armAlarmAndJob(@Nullable Context ctx, long nextAlarmMillis, boolean needsNetworkJob) {
        if (ctx == null) {
            return;
        }
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                Intent alarmIntent = new Intent(ctx, MirrlyBotScheduleReceiver.class);
                alarmIntent.setAction(ACTION_ALARM_WAKEUP);
                int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
                PendingIntent pi = PendingIntent.getBroadcast(ctx, ALARM_REQUEST_CODE, alarmIntent, piFlags);
                if (nextAlarmMillis != Long.MAX_VALUE && nextAlarmMillis > 0L) {
                    long triggerAt = Math.max(System.currentTimeMillis() + 1_000L, nextAlarmMillis);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        if (am.canScheduleExactAlarms()) {
                            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                        } else {
                            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                        }
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                    } else {
                        am.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi);
                    }
                } else {
                    am.cancel(pi);
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
                if (js != null) {
                    if (needsNetworkJob) {
                        JobInfo.Builder jb = new JobInfo.Builder(
                                JOB_ID_NETWORK_WATCH,
                                new ComponentName(ctx, MirrlyBotScheduleJobService.class)
                        )
                                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                                .setPersisted(true);
                        js.schedule(jb.build());
                    } else {
                        js.cancel(JOB_ID_NETWORK_WATCH);
                    }
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static void postMissedNotification(@Nullable Context ctx, @NonNull ScheduledBotPost post) {
        if (!canPostNotifications(ctx)) {
            return;
        }
        String channelIdStr = ensureNotificationChannel(ctx);
        if (channelIdStr == null) {
            return;
        }
        try {
            String channelLabel = !TextUtils.isEmpty(post.draft.channelTitle)
                    ? post.draft.channelTitle
                    : ("ID " + post.draft.channelId);
            String title = LocaleController.formatString(R.string.MirrlyBotPostNotifMissedTitle, channelLabel);
            String body = LocaleController.getString(R.string.MirrlyBotPostNotifMissedBody);

            Intent openIntent = new Intent(ctx, LaunchActivity.class);
            openIntent.setAction(ACTION_OPEN_SCHEDULE_QUEUE);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            openIntent.putExtra(EXTRA_BOT_ACCOUNT, post.draft.botAccountId);
            openIntent.putExtra(EXTRA_CHANNEL_ID, post.draft.channelId);
            openIntent.putExtra(EXTRA_POST_ID, post.id);
            PendingIntent contentPi = PendingIntent.getActivity(
                    ctx,
                    notifIdFor(NOTIF_BASE_MISSED, post.id),
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            Intent publishNowIntent = new Intent(ctx, MirrlyBotScheduleReceiver.class);
            publishNowIntent.setAction(ACTION_PUBLISH_NOW);
            publishNowIntent.putExtra(EXTRA_BOT_ACCOUNT, post.draft.botAccountId);
            publishNowIntent.putExtra(EXTRA_CHANNEL_ID, post.draft.channelId);
            publishNowIntent.putExtra(EXTRA_POST_ID, post.id);
            PendingIntent publishNowPi = PendingIntent.getBroadcast(
                    ctx,
                    notifIdFor(NOTIF_BASE_PUBLISHED, post.id),
                    publishNowIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, channelIdStr)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setContentIntent(contentPi)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .addAction(0, LocaleController.getString(R.string.MirrlyBotPostQueuePublishNow), publishNowPi);

            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIFICATION_TAG_PREFIX + post.id, NOTIF_BASE_MISSED, builder.build());
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static void postPublishedNotification(@Nullable Context ctx, @NonNull ScheduledBotPost post) {
        if (!canPostNotifications(ctx)) {
            return;
        }
        String channelIdStr = ensureNotificationChannel(ctx);
        if (channelIdStr == null) {
            return;
        }
        try {
            String channelLabel = !TextUtils.isEmpty(post.draft.channelTitle)
                    ? post.draft.channelTitle
                    : ("ID " + post.draft.channelId);
            String title = LocaleController.formatString(R.string.MirrlyBotPostNotifPublishedTitle, channelLabel);
            String body = LocaleController.getString(R.string.MirrlyBotPostNotifPublishedBody);

            Intent openIntent = new Intent(ctx, LaunchActivity.class);
            openIntent.setAction(ACTION_OPEN_SCHEDULE_QUEUE);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            openIntent.putExtra(EXTRA_BOT_ACCOUNT, post.draft.botAccountId);
            openIntent.putExtra(EXTRA_CHANNEL_ID, post.draft.channelId);
            PendingIntent contentPi = PendingIntent.getActivity(
                    ctx,
                    notifIdFor(NOTIF_BASE_PUBLISHED, post.id),
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, channelIdStr)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setContentIntent(contentPi)
                    .setAutoCancel(true)
                    .setSilent(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT);

            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIFICATION_TAG_PREFIX + post.id, NOTIF_BASE_PUBLISHED, builder.build());
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void cancelNotificationForPost(@Nullable Context ctx, @Nullable String postId) {
        if (ctx == null || TextUtils.isEmpty(postId)) {
            return;
        }
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIFICATION_TAG_PREFIX + postId, NOTIF_BASE_MISSED);
                nm.cancel(NOTIFICATION_TAG_PREFIX + postId, NOTIF_BASE_PUBLISHED);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static int notifIdFor(int base, @NonNull String postId) {
        return base + (postId.hashCode() & 0x0FFF);
    }

    private static boolean canPostNotifications(@Nullable Context ctx) {
        if (ctx == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    @Nullable
    private static String ensureNotificationChannel(@NonNull Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return "default";
        }
        try {
            NotificationsController.checkOtherNotificationsChannel();
            if (!TextUtils.isEmpty(NotificationsController.OTHER_NOTIFICATIONS_CHANNEL)) {
                return NotificationsController.OTHER_NOTIFICATIONS_CHANNEL;
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                if (nm.getNotificationChannel(FALLBACK_CHANNEL_ID) == null) {
                    NotificationChannel ch = new NotificationChannel(
                            FALLBACK_CHANNEL_ID,
                            LocaleController.getString(R.string.MirrlyBotPostSchedSheetTitle),
                            NotificationManager.IMPORTANCE_HIGH
                    );
                    nm.createNotificationChannel(ch);
                }
                return FALLBACK_CHANNEL_ID;
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return null;
    }

    private static boolean isDeviceOnline(@Nullable Context ctx) {
        try {
            if (ApplicationLoader.isNetworkOnline()) {
                return true;
            }
        } catch (Throwable ignore) {
        }
        if (ctx == null) {
            return false;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
                return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    @Nullable
    private static Context resolveContext(@Nullable Context context) {
        if (context != null) {
            return context.getApplicationContext();
        }
        return ApplicationLoader.applicationContext;
    }

    @Nullable
    private static PowerManager.WakeLock acquireShortWakeLock(@Nullable Context ctx) {
        if (ctx == null) {
            return null;
        }
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mirrly:botPostDispatch");
                wl.setReferenceCounted(false);
                wl.acquire(45_000L);
                return wl;
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static void releaseWakeLockQuietly(@Nullable PowerManager.WakeLock wl) {
        if (wl == null) {
            return;
        }
        try {
            if (wl.isHeld()) {
                wl.release();
            }
        } catch (Throwable ignore) {
        }
    }

    private static void deliverCallback(@Nullable Utilities.Callback2<Integer, String> cb, int msgId, @Nullable String err) {
        if (cb != null) {
            AndroidUtilities.runOnUIThread(() -> cb.run(msgId, err));
        }
    }

    private static void notifyComplete(@Nullable Runnable onComplete) {
        if (onComplete != null) {
            AndroidUtilities.runOnUIThread(onComplete);
        }
    }
}
