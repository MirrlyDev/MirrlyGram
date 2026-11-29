package org.telegram.messenger.mirrly;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

/**
 * Non-exported broadcast receiver for MirrlyGram custom notification shade actions
 * (such as one-tap 1-hour mute per dialog/topic).
 */
public class MirrlyNotificationActionReceiver extends BroadcastReceiver {

    public static final String ACTION_MUTE_1H = "org.telegram.messenger.mirrly.ACTION_NOTIF_MUTE_1H";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!ACTION_MUTE_1H.equals(intent.getAction())) {
            return;
        }
        ApplicationLoader.postInitApplication();
        if (SharedConfig.isWaitingForPasscodeEnter || AndroidUtilities.needShowPasscode(false)) {
            return;
        }
        final int currentAccount = intent.getIntExtra("currentAccount", UserConfig.selectedAccount);
        final long dialogId = intent.getLongExtra("dialog_id", 0L);
        final long topicId = intent.getLongExtra("topic_id", 0L);
        if (dialogId == 0L || !UserConfig.isValidAccount(currentAccount)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            int untilTime = ConnectionsManager.getInstance(currentAccount).getCurrentTime() + 60 * 60;
            String key = NotificationsController.getSharedPrefKey(dialogId, topicId);
            SharedPreferences preferences = MessagesController.getNotificationsSettings(currentAccount);
            preferences.edit()
                    .putInt("notify2_" + key, 3)
                    .putInt("notifyuntil_" + key, untilTime)
                    .apply();

            long flags = ((long) untilTime << 32) | 1L;
            MessagesStorage.getInstance(currentAccount).setDialogFlags(dialogId, flags);

            TLRPC.Dialog dialog = MessagesController.getInstance(currentAccount).dialogs_dict.get(dialogId);
            if (dialog != null) {
                if (dialog.notify_settings == null) {
                    dialog.notify_settings = new TLRPC.TL_peerNotifySettings();
                }
                dialog.notify_settings.mute_until = untilTime;
            }

            NotificationsController nc = NotificationsController.getInstance(currentAccount);
            nc.removeNotificationsForDialog(dialogId);
            nc.updateServerNotificationsSettings(dialogId, topicId);
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.notificationsSettingsUpdated);
        });
    }
}
