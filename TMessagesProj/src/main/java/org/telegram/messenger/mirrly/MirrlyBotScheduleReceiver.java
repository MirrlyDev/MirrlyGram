package org.telegram.messenger.mirrly;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SharedConfig;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Non-exported broadcast receiver handling local AlarmManager wakeups and the
 * "Publish now" notification action for scheduled bot channel posts.
 */
public class MirrlyBotScheduleReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        final String action = intent.getAction();
        if (!MirrlyBotPostScheduler.ACTION_ALARM_WAKEUP.equals(action)
                && !MirrlyBotPostScheduler.ACTION_PUBLISH_NOW.equals(action)) {
            return;
        }

        final PendingResult pendingResult = goAsync();
        final AtomicBoolean finished = new AtomicBoolean(false);
        final Runnable finishSafely = () -> {
            if (finished.compareAndSet(false, true)) {
                try {
                    pendingResult.finish();
                } catch (Throwable ignore) {
                }
            }
        };

        // Never exceed BroadcastReceiver timeout budget (~10s on modern Android).
        AndroidUtilities.runOnUIThread(finishSafely, 8_000L);

        try {
            ApplicationLoader.postInitApplication();
            SharedConfig.loadConfig();
        } catch (Throwable t) {
            FileLog.e(t);
        }

        if (MirrlyBotPostScheduler.ACTION_ALARM_WAKEUP.equals(action)) {
            MirrlyBotPostScheduler.initAndRecover(context);
            MirrlyBotPostScheduler.processDuePosts(context, "alarm_wakeup", finishSafely);
            return;
        }

        // Security gate: do not dispatch from notification action if passcode lock is active.
        if (SharedConfig.isWaitingForPasscodeEnter || AndroidUtilities.needShowPasscode(false)) {
            finishSafely.run();
            return;
        }

        int botAccount = intent.getIntExtra(MirrlyBotPostScheduler.EXTRA_BOT_ACCOUNT, -1);
        String postId = intent.getStringExtra(MirrlyBotPostScheduler.EXTRA_POST_ID);
        if (botAccount < 0 || TextUtils.isEmpty(postId)) {
            finishSafely.run();
            return;
        }
        MirrlyBotPostScheduler.publishScheduledPostNow(context, botAccount, postId, (msgId, err) -> finishSafely.run());
    }
}
