/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;

import androidx.core.app.NotificationCompat;

import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.messenger.mirrly.MirrlyPowerPolicy;
import org.telegram.messenger.mirrly.MirrlyPushKeepAliveController;
import org.telegram.ui.LaunchActivity;

public class NotificationsService extends Service {

    private static volatile boolean runningInForeground = false;
    private static volatile boolean stoppingExplicitly = false;

    private final Handler stopHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingStopRunnable;
    private boolean instanceForeground = false;
    private boolean explicitStop = false;
    private int lastStartId = 0;

    public static boolean isRunningInForeground() {
        return runningInForeground;
    }

    public static boolean isStoppingExplicitly() {
        return stoppingExplicitly;
    }

    private static void loadMirrlyConfigSafe() {
        try {
            MirrlyConfig.load();
        } catch (Throwable ignore) {
        }
    }

    private void cancelPendingStop() {
        if (pendingStopRunnable != null) {
            stopHandler.removeCallbacks(pendingStopRunnable);
            pendingStopRunnable = null;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instanceForeground = false;
        explicitStop = false;
        stoppingExplicitly = false;
        loadMirrlyConfigSafe();
        SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
        boolean pushEnabled = preferences.getBoolean("pushService", true);
        if (pushEnabled && MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_FOREGROUND) {
            ensureForeground(true);
        }
        try {
            ApplicationLoader.postInitApplication();
        } catch (Throwable t) {
            FileLog.e(t);
        }
        try {
            MirrlyEngineController.ensureStarted();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        cancelPendingStop();
        lastStartId = startId;
        loadMirrlyConfigSafe();

        SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
        boolean pushEnabled = preferences.getBoolean("pushService", true);
        boolean stealthMode = MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH;
        boolean startedAsFgs = intent != null && intent.getBooleanExtra("mirrly_fgs", false);

        if (!pushEnabled || stealthMode) {
            explicitStop = true;
            stoppingExplicitly = true;
            MirrlyPushKeepAliveController.scheduleKeepAliveAlarm(this, pushEnabled);
            // Android 8–11 requires startForeground() after every startForegroundService(),
            // even when stopping immediately due to stealth/disabled mode or queued intents.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && (!instanceForeground || startedAsFgs)) {
                ensureForeground(true);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && instanceForeground) {
                final int stopTargetId = startId;
                pendingStopRunnable = () -> {
                    pendingStopRunnable = null;
                    if (lastStartId != stopTargetId) {
                        return;
                    }
                    stopForegroundSafe();
                    stopSelf(stopTargetId);
                };
                stopHandler.post(pendingStopRunnable);
            } else {
                stopForegroundSafe();
                stopSelf(startId);
            }
            return START_NOT_STICKY;
        }

        explicitStop = false;
        stoppingExplicitly = false;
        ensureForeground(!instanceForeground || startedAsFgs);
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
        cancelPendingStop();
        stopForegroundSafe();
        if (!explicitStop) {
            scheduleRestartIfEnabled();
        }
        super.onDestroy();
    }

    private void stopForegroundSafe() {
        instanceForeground = false;
        runningInForeground = false;
        stoppingExplicitly = false;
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
        if (explicitStop) {
            return;
        }
        try {
            loadMirrlyConfigSafe();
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

    private static String safeString(Context ctx, int resId, String fallback) {
        try {
            String value = LocaleController.getString(resId);
            if (!TextUtils.isEmpty(value)) {
                return value;
            }
        } catch (Throwable ignore) {
        }
        try {
            String value = ctx.getString(resId);
            if (!TextUtils.isEmpty(value)) {
                return value;
            }
        } catch (Throwable ignore) {
        }
        return fallback;
    }

    /**
     * Re-posts the active foreground notification when the user changes banner style or route intervals.
     */
    public static void refreshForegroundNotification(@androidx.annotation.Nullable Context context) {
        if (context == null || !runningInForeground || MirrlyConfig.getPushServiceMode() != MirrlyConfig.PUSH_MODE_FOREGROUND) {
            return;
        }
        try {
            Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            NotificationManager manager = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            MirrlyPushKeepAliveController.ensureServiceNotificationChannel(appCtx);
            manager.notify(MirrlyPushKeepAliveController.FOREGROUND_NOTIFICATION_ID, buildForegroundNotification(appCtx));
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private static Notification buildForegroundNotification(Context ctx) {
        Intent launchIntent = new Intent(ctx, LaunchActivity.class);
        launchIntent.setAction(Intent.ACTION_MAIN);
        launchIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        PendingIntent contentIntent = PendingIntent.getActivity(
                ctx,
                MirrlyPushKeepAliveController.FOREGROUND_LAUNCH_REQUEST_CODE,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        String title;
        String text;
        int style = MirrlyConfig.getPushBannerStyle();
        if (style == MirrlyConfig.PUSH_BANNER_STYLE_DISGUISED) {
            String custom = MirrlyConfig.getPushBannerCustomText();
            String defaultDisguise = safeString(ctx, R.string.MirrlyNotifBannerDisguiseDefault, "Background data sync");
            if (!TextUtils.isEmpty(custom)) {
                title = custom;
                text = defaultDisguise;
            } else {
                title = defaultDisguise;
                text = safeString(ctx, R.string.MirrlyNotifPermAllowed, "Allowed");
            }
        } else if (style == MirrlyConfig.PUSH_BANNER_STYLE_COMPACT) {
            boolean onWifi = MirrlyPowerPolicy.isCurrentlyOnWifi();
            int effMin = MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes();
            String net = onWifi ? "Wi-Fi" : "LTE";
            String base;
            try {
                base = LocaleController.formatString(R.string.MirrlyNotifBannerCompactText, net, effMin);
                if (TextUtils.isEmpty(base)) {
                    base = net + " • " + effMin + " min";
                }
            } catch (Throwable ignore) {
                base = net + " • " + effMin + " min";
            }
            if (MirrlyEngineController.isLocalProxyActive()) {
                base += MirrlyEngineController.isMtprotoSelected() ? " • MTProto" : " • SOCKS5";
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                title = base;
                text = safeString(ctx, R.string.MirrlyNotifBannerTapToHide, "Tap to hide this notification");
                Intent channelIntent = MirrlyPushKeepAliveController.buildServiceChannelSettingsIntent(ctx);
                contentIntent = PendingIntent.getActivity(
                        ctx,
                        MirrlyPushKeepAliveController.FOREGROUND_CHANNEL_SETTINGS_REQUEST_CODE,
                        channelIntent,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                );
            } else {
                title = safeString(ctx, R.string.AppName, "Mirrlygram");
                text = base;
            }
        } else {
            title = safeString(ctx, R.string.AppName, "Mirrlygram");
            text = safeString(ctx, R.string.MirrlyPushServiceStatus, "Background connection for notifications is active");
        }

        return new NotificationCompat.Builder(ctx, MirrlyPushKeepAliveController.SERVICE_CHANNEL_ID)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle(title)
                .setContentText(text)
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
    }

    private static Notification buildFallbackNotification(Context ctx) {
        return new NotificationCompat.Builder(ctx, MirrlyPushKeepAliveController.SERVICE_CHANNEL_ID)
                .setSmallIcon(R.drawable.notification)
                .setContentTitle("Mirrlygram")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build();
    }

    private void ensureForeground(boolean force) {
        if (instanceForeground && !force) {
            return;
        }
        try {
            MirrlyPushKeepAliveController.ensureServiceNotificationChannel(this);
        } catch (Throwable t) {
            FileLog.e(t);
        }
        Notification notification;
        try {
            notification = buildForegroundNotification(this);
        } catch (Throwable t) {
            FileLog.e(t);
            notification = buildFallbackNotification(this);
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                try {
                    startForeground(
                            MirrlyPushKeepAliveController.FOREGROUND_NOTIFICATION_ID,
                            notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
                    );
                } catch (Throwable typeError) {
                    FileLog.e(typeError);
                    startForeground(MirrlyPushKeepAliveController.FOREGROUND_NOTIFICATION_ID, notification);
                }
            } else {
                startForeground(MirrlyPushKeepAliveController.FOREGROUND_NOTIFICATION_ID, notification);
            }
            instanceForeground = true;
            runningInForeground = true;
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }
}
