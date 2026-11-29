/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.text.TextUtils;

import androidx.core.app.NotificationCompat;

import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.messenger.mirrly.MirrlyPushKeepAliveController;
import org.telegram.ui.LaunchActivity;

public class NotificationsService extends Service {

    private static volatile boolean runningInForeground = false;

    public static boolean isRunningInForeground() {
        return runningInForeground;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
        boolean pushEnabled = preferences.getBoolean("pushService", true);
        if (pushEnabled && MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_FOREGROUND) {
            ensureForegroundOnce();
        }
        ApplicationLoader.postInitApplication();
        MirrlyEngineController.ensureStarted();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
        boolean pushEnabled = preferences.getBoolean("pushService", true);
        boolean stealthMode = MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH;

        if (!pushEnabled || stealthMode) {
            if (!pushEnabled) {
                MirrlyPushKeepAliveController.scheduleKeepAliveAlarm(this, false);
            } else {
                MirrlyPushKeepAliveController.scheduleKeepAliveAlarm(this, true);
            }
            stopForegroundSafe();
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureForegroundOnce();
        MirrlyPushKeepAliveController.performKeepAliveTick(this, "service", null);
        return START_STICKY;
    }

    public static void scheduleKeepAliveAlarm(Context context, boolean enable) {
        MirrlyPushKeepAliveController.scheduleKeepAliveAlarm(context, enable);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        scheduleRestartIfEnabled();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        stopForegroundSafe();
        scheduleRestartIfEnabled();
    }

    private void stopForegroundSafe() {
        runningInForeground = false;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignore) {
        }
    }

    private void scheduleRestartIfEnabled() {
        try {
            SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
            if (preferences.getBoolean("pushService", true)) {
                MirrlyPushKeepAliveController.scheduleKeepAliveAlarm(this, true);
                if (MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_FOREGROUND) {
                    Intent intent = new Intent("org.telegram.start");
                    intent.setPackage(getPackageName());
                    sendBroadcast(intent);
                }
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private String safeString(int resId, String fallback) {
        try {
            String value = LocaleController.getString(resId);
            if (!TextUtils.isEmpty(value)) {
                return value;
            }
        } catch (Throwable ignore) {
        }
        try {
            String value = getString(resId);
            if (!TextUtils.isEmpty(value)) {
                return value;
            }
        } catch (Throwable ignore) {
        }
        return fallback;
    }

    private void ensureForegroundOnce() {
        if (runningInForeground) {
            return;
        }
        try {
            MirrlyPushKeepAliveController.ensureServiceNotificationChannel(this);

            Intent launchIntent = new Intent(this, LaunchActivity.class);
            launchIntent.setAction(Intent.ACTION_MAIN);
            launchIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            PendingIntent contentIntent = PendingIntent.getActivity(
                    this,
                    0,
                    launchIntent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
            );

            Notification notification = new NotificationCompat.Builder(this, MirrlyPushKeepAliveController.SERVICE_CHANNEL_ID)
                    .setSmallIcon(R.drawable.notification)
                    .setContentTitle(safeString(R.string.AppName, "Mirrlygram"))
                    .setContentText(safeString(R.string.MirrlyPushServiceStatus, "Background connection for notifications is active"))
                    .setContentIntent(contentIntent)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setSilent(true)
                    .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                    .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                    .setPriority(NotificationCompat.PRIORITY_MIN)
                    .setCategory(NotificationCompat.CATEGORY_SERVICE)
                    .build();

            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(MirrlyPushKeepAliveController.FOREGROUND_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
            } else {
                startForeground(MirrlyPushKeepAliveController.FOREGROUND_NOTIFICATION_ID, notification);
            }
            runningInForeground = true;
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }
}
