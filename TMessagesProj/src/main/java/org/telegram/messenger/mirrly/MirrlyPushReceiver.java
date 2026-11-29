package org.telegram.messenger.mirrly;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsService;

/**
 * Non-exported broadcast receiver handling background push keep-alive alarms across
 * both Foreground Service mode and Stealth (no-banner) mode using {@link #goAsync()}.
 */
public class MirrlyPushReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!MirrlyPushKeepAliveController.ACTION_KEEPALIVE_ALARM.equals(action)) {
            return;
        }
        SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
        if (!prefs.getBoolean("pushService", true)) {
            MirrlyPushKeepAliveController.scheduleKeepAliveAlarm(context, false);
            return;
        }

        final PendingResult pendingResult = goAsync();
        if (MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_FOREGROUND
                && !NotificationsService.isRunningInForeground()) {
            MirrlyPushKeepAliveController.syncPushServiceState(context);
        }
        MirrlyPushKeepAliveController.performKeepAliveTick(context, "alarm", pendingResult);
    }
}
