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
 * (custom-duration mute and ghost local dismiss without marking as read).
 */
public class MirrlyNotificationActionReceiver extends BroadcastReceiver {

    public static final String ACTION_MUTE_1H = "org.telegram.messenger.mirrly.ACTION_NOTIF_MUTE_1H";
    public static final String ACTION_MUTE_CUSTOM = "org.telegram.messenger.mirrly.ACTION_NOTIF_MUTE_CUSTOM";
    public static final String ACTION_DISMISS_LOCAL = "org.telegram.messenger.mirrly.ACTION_NOTIF_DISMISS_LOCAL";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        boolean isMute = ACTION_MUTE_CUSTOM.equals(action) || ACTION_MUTE_1H.equals(action);
        boolean isDismissLocal = ACTION_DISMISS_LOCAL.equals(action);
        if (!isMute && !isDismissLocal) {
            return;
        }
        ApplicationLoader.postInitApplication();
        boolean locked = SharedConfig.isWaitingForPasscodeEnter || AndroidUtilities.needShowPasscode(false);
        if (locked && !MirrlyConfig.isNotifLockscreenSafeActions()) {
            return;
        }
        final int currentAccount = intent.getIntExtra("currentAccount", UserConfig.selectedAccount);
        final long dialogId = intent.getLongExtra("dialog_id", 0L);
        final long topicId = intent.getLongExtra("topic_id", 0L);
        final int muteMinutes = MirrlyConfig.normalizeNotifMuteMinutes(intent.getIntExtra("mute_minutes", MirrlyConfig.getNotifActionMuteMinutes()));
        if (dialogId == 0L || !UserConfig.isValidAccount(currentAccount)) {
            return;
        }

        if (isDismissLocal) {
            NotificationsController.getInstance(currentAccount).dismissLocalDialogNotificationOnly(dialogId);
            return;
        }

        AndroidUtilities.runOnUIThread(() -> {
            int untilTime = ConnectionsManager.getInstance(currentAccount).getCurrentTime() + muteMinutes * 60;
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
