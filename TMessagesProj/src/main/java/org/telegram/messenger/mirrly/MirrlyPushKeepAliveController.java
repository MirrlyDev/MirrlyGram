package org.telegram.messenger.mirrly;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationManagerCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.KeepAliveJob;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.NotificationsService;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Event-driven, battery-aware background push delivery coordinator for MirrlyGram.
 * <p>
 * Eliminates cold-start races against {@link MirrlyEngineController}, avoids redundant CPU
 * wakeups while the UI is visible, releases partial {@code WakeLock}s early (~650 ms) once
 * {@link ConnectionsManager} pushes sync, reacts to Wi-Fi/Cellular handovers via
 * {@link ConnectivityManager.NetworkCallback}, and supports both Foreground Service and
 * Stealth (zero-banner) operating modes across Android 8–16.
 */
public final class MirrlyPushKeepAliveController {

    public static final String SERVICE_CHANNEL_ID = "mirrly_push_service";
    public static final int FOREGROUND_NOTIFICATION_ID = 7781;
    public static final int KEEPALIVE_ALARM_REQUEST_CODE = 7782;
    public static final int FOREGROUND_CHANNEL_SETTINGS_REQUEST_CODE = 7783;
    public static final int FOREGROUND_LAUNCH_REQUEST_CODE = 7784;
    public static final String ACTION_KEEPALIVE_ALARM = "org.telegram.messenger.mirrly.ACTION_PUSH_KEEPALIVE";

    private static final long DRAIN_WINDOW_MS = 650L;
    private static final long MIN_TICK_COALESCE_MS = 2_500L;
    private static final long HANDOVER_DEBOUNCE_MS = 850L;

    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean LEGACY_SERVICE_ALARM_CLEARED = new AtomicBoolean(false);
    private static final AtomicInteger TICK_GENERATION = new AtomicInteger(0);

    private static final Object WAKELOCK_LOCK = new Object();
    private static volatile PowerManager.WakeLock sharedWakeLock;
    private static volatile long wakeLockAcquiredElapsedMs = 0L;
    private static volatile long wakeLockMaxMs = 0L;

    private static volatile long lastTickElapsedMs = 0L;
    private static volatile long lastSuccessfulTickWallMs = 0L;
    private static volatile long lastNetworkSignature = Long.MIN_VALUE;

    private static final Runnable handoverRunnable = () -> {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null && ApplicationLoader.mainInterfacePaused) {
            performKeepAliveTick(ctx, "network_handover", null);
        }
    };

    private MirrlyPushKeepAliveController() {
    }

    public static void init(@Nullable Context context) {
        if (context == null || !INITIALIZED.compareAndSet(false, true)) {
            return;
        }
        final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                        @Override
                        public void onAvailable(@NonNull Network network) {
                            handleNetworkChange(appCtx, network, null);
                        }

                        @Override
                        public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
                            handleNetworkChange(appCtx, network, caps);
                        }

                        @Override
                        public void onLost(@NonNull Network network) {
                            lastNetworkSignature = 0L;
                            MirrlyEngineController.notifyNetworkState();
                        }
                    });
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
    }

    private static void handleNetworkChange(@NonNull Context appCtx, @NonNull Network network, @Nullable NetworkCapabilities caps) {
        try {
            ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities effectiveCaps = caps != null ? caps : (cm != null ? cm.getNetworkCapabilities(network) : null);
            int transportMask = MirrlyNetworkCapabilityPolicy.evaluateTransportMask(Build.VERSION.SDK_INT, effectiveCaps);
            boolean hasInternet = (transportMask & MirrlyNetworkCapabilityPolicy.MASK_CONNECTED) != 0;

            long netHandle = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? network.getNetworkHandle() : network.hashCode();
            long sig = (netHandle << 4) | (transportMask & 0xFL);
            long prev = lastNetworkSignature;
            if (sig == prev) {
                return;
            }
            lastNetworkSignature = sig;
            MirrlyEngineController.notifyNetworkState();

            boolean pushEnabled = MessagesController.getGlobalNotificationsSettings().getBoolean("pushService", true);
            if (!pushEnabled) {
                return;
            }
            // Re-align alarm interval immediately when switching between Wi-Fi and Cellular
            scheduleKeepAliveAlarm(appCtx, true);
            NotificationsService.refreshForegroundNotification(appCtx);

            if (hasInternet && prev != Long.MIN_VALUE && ApplicationLoader.mainInterfacePaused && MirrlyConfig.isPushReconnectOnHandover()) {
                Utilities.globalQueue.cancelRunnable(handoverRunnable);
                Utilities.globalQueue.postRunnable(handoverRunnable, HANDOVER_DEBOUNCE_MS);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void onAppEnteredBackground(@Nullable Context context) {
        if (context == null) {
            return;
        }
        try {
            boolean pushEnabled = MessagesController.getGlobalNotificationsSettings().getBoolean("pushService", true);
            if (pushEnabled) {
                scheduleKeepAliveAlarm(context, true);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /**
     * Reconciles running service/alarm state with user preferences ({@code pushService} and
     * {@link MirrlyConfig#getPushServiceMode()}). Safe to call from any lifecycle context on Android 8–16.
     */
    public static void syncPushServiceState(@Nullable Context context) {
        if (context == null) {
            return;
        }
        final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        init(appCtx);

        SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
        boolean pushEnabled = prefs.getBoolean("pushService", true);
        Intent serviceIntent = new Intent(appCtx, NotificationsService.class);

        if (!pushEnabled) {
            scheduleKeepAliveAlarm(appCtx, false);
            try {
                appCtx.stopService(serviceIntent);
            } catch (Throwable ignore) {
            }
            return;
        }

        scheduleKeepAliveAlarm(appCtx, true);
        int mode = MirrlyConfig.getPushServiceMode();

        if (mode == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH) {
            // Stop foreground service so notification #7781 disappears immediately
            try {
                appCtx.stopService(serviceIntent);
            } catch (Throwable ignore) {
            }
            if (ApplicationLoader.mainInterfacePaused) {
                performKeepAliveTick(appCtx, "stealth_sync", null);
            }
            return;
        }

        // PUSH_MODE_FOREGROUND: start or refresh ForegroundService with Android 12+ fallback safety
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                serviceIntent.putExtra("mirrly_fgs", true);
                appCtx.startForegroundService(serviceIntent);
            } else {
                appCtx.startService(serviceIntent);
            }
        } catch (Throwable fgsError) {
            // Android 12–16 ForegroundServiceStartNotAllowedException when invoked from restricted background
            if (BuildVarsLogsEnabled()) {
                FileLog.d("MirrlyPush: foreground start deferred (" + fgsError.getClass().getSimpleName() + "), using job/tick fallback");
            }
            try {
                KeepAliveJob.startJob();
            } catch (Throwable ignore) {
            }
            performKeepAliveTick(appCtx, "fgs_fallback", null);
        }
    }

    public static void scheduleKeepAliveAlarm(@Nullable Context context, boolean enable) {
        if (context == null) {
            return;
        }
        final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        try {
            AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            // Clean up legacy PendingIntent.getService alarm once on upgrade
            if (LEGACY_SERVICE_ALARM_CLEARED.compareAndSet(false, true)) {
                try {
                    Intent legacyServiceIntent = new Intent(appCtx, NotificationsService.class);
                    legacyServiceIntent.setPackage(appCtx.getPackageName());
                    int legacyFlags = PendingIntent.FLAG_NO_CREATE | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
                    PendingIntent legacyPi = PendingIntent.getService(appCtx, KEEPALIVE_ALARM_REQUEST_CODE, legacyServiceIntent, legacyFlags);
                    if (legacyPi != null) {
                        am.cancel(legacyPi);
                        legacyPi.cancel();
                    }
                } catch (Throwable ignore) {
                }
            }

            Intent broadcastIntent = new Intent(appCtx, MirrlyPushReceiver.class);
            broadcastIntent.setAction(ACTION_KEEPALIVE_ALARM);
            broadcastIntent.setPackage(appCtx.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pendingIntent = PendingIntent.getBroadcast(appCtx, KEEPALIVE_ALARM_REQUEST_CODE, broadcastIntent, flags);
            if (!enable) {
                am.cancel(pendingIntent);
                return;
            }
            long intervalMs = MirrlyPowerPolicy.getEffectivePushKeepAliveIntervalMs();
            if (intervalMs < 60_000L) {
                intervalMs = 3 * 60_000L;
            }
            long triggerAt = SystemClock.elapsedRealtime() + intervalMs;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent);
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /**
     * Executes a single background push keep-alive tick, waiting for {@link MirrlyEngineController}
     * before waking {@link ConnectionsManager} push sockets, then releasing the {@code WakeLock} early.
     */
    public static void performKeepAliveTick(
            @Nullable Context context,
            @NonNull String reason,
            @Nullable BroadcastReceiver.PendingResult pendingResult
    ) {
        if (context == null) {
            finishPendingResultSafe(pendingResult);
            return;
        }
        final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        init(appCtx);

        SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
        if (!prefs.getBoolean("pushService", true)) {
            scheduleKeepAliveAlarm(appCtx, false);
            finishPendingResultSafe(pendingResult);
            return;
        }

        scheduleKeepAliveAlarm(appCtx, true);

        boolean isManualOrHandover = "manual_probe".equals(reason) || "network_handover".equals(reason);

        // Battery saver: avoid acquiring WakeLocks or booting/probing sockets while offline.
        if (!"manual_probe".equals(reason) && !MirrlyEngineController.isNetworkAvailableForProxy()) {
            MirrlyEngineController.notifyNetworkState();
            finishPendingResultSafe(pendingResult);
            return;
        }

        // Battery saver: zero background wakeups when the user already has MirrlyGram open on screen
        if (!isManualOrHandover && !ApplicationLoader.mainInterfacePaused) {
            finishPendingResultSafe(pendingResult);
            return;
        }

        long nowEl = SystemClock.elapsedRealtime();
        if (!isManualOrHandover && lastTickElapsedMs > 0L && (nowEl - lastTickElapsedMs) < MIN_TICK_COALESCE_MS) {
            finishPendingResultSafe(pendingResult);
            return;
        }
        lastTickElapsedMs = nowEl;

        final int ticket = TICK_GENERATION.incrementAndGet();
        final long maxWakeLockMs = MirrlyPowerPolicy.getEffectivePushWakeLockTimeoutMs();
        acquireWakeLock(appCtx, maxWakeLockMs);

        Runnable afterAppInit = () -> MirrlyEngineController.ensureStartedAndRun(() -> {
            try {
                MirrlyEngineController.notifyNetworkState();
                boolean pushConnPref = MessagesController.getGlobalNotificationsSettings().getBoolean("pushConnection", true);
                int activeAccounts = 0;
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    try {
                        if (UserConfig.getInstance(a).isClientActivated()) {
                            activeAccounts++;
                            ConnectionsManager cm = ConnectionsManager.getInstance(a);
                            if (pushConnPref || cm.isPushConnectionEnabled()) {
                                cm.setPushConnectionEnabled(true);
                                ConnectionsManager.onInternalPushReceived(a);
                                cm.resumeNetworkMaybe();
                                cm.checkConnection();
                            }
                        }
                    } catch (Throwable t) {
                        FileLog.e(t);
                    }
                }
                lastSuccessfulTickWallMs = System.currentTimeMillis();
                MirrlyPowerTelemetry.recordPushWakeup(ApplicationLoader.isScreenOn, Math.max(1, activeAccounts));
            } catch (Throwable t) {
                FileLog.e(t);
            } finally {
                Utilities.globalQueue.postRunnable(() -> {
                    releaseWakeLockIfCurrent(ticket);
                    MirrlyPowerTelemetry.sampleFromServiceAsync();
                    finishPendingResultSafe(pendingResult);
                }, DRAIN_WINDOW_MS);
            }
        });

        if (Looper.myLooper() == Looper.getMainLooper()) {
            ApplicationLoader.postInitApplication();
            afterAppInit.run();
        } else {
            AndroidUtilities.runOnUIThread(() -> {
                ApplicationLoader.postInitApplication();
                afterAppInit.run();
            });
        }
    }

    /**
     * Triggers an immediate live reconnect and push-socket verification from the Diagnostics sheet.
     */
    public static void forceReconnectAndProbe(@Nullable Runnable onCompleteUi) {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            if (onCompleteUi != null) {
                AndroidUtilities.runOnUIThread(onCompleteUi);
            }
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            MirrlyEngineController.ensureStartedAndRun(() -> {
                MirrlyEngineController.softReconnect();
                MirrlyEngineController.notifyNetworkState();
                performKeepAliveTick(ctx, "manual_probe", null);
                if (onCompleteUi != null) {
                    AndroidUtilities.runOnUIThread(onCompleteUi, 350);
                }
            });
        });
    }

    private static void acquireWakeLock(@NonNull Context appCtx, long timeoutMs) {
        synchronized (WAKELOCK_LOCK) {
            try {
                PowerManager.WakeLock wl = sharedWakeLock;
                if (wl == null) {
                    PowerManager pm = (PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
                    if (pm != null) {
                        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mirrlygram:push_keepalive");
                        wl.setReferenceCounted(false);
                        sharedWakeLock = wl;
                    }
                }
                if (wl != null) {
                    wakeLockAcquiredElapsedMs = SystemClock.elapsedRealtime();
                    wakeLockMaxMs = timeoutMs;
                    wl.acquire(timeoutMs);
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
    }

    private static void releaseWakeLockIfCurrent(int ticket) {
        if (ticket != TICK_GENERATION.get()) {
            return;
        }
        long heldMs = 0L;
        synchronized (WAKELOCK_LOCK) {
            try {
                PowerManager.WakeLock wl = sharedWakeLock;
                if (wl != null && wl.isHeld()) {
                    wl.release();
                }
                if (wakeLockAcquiredElapsedMs > 0L) {
                    long raw = SystemClock.elapsedRealtime() - wakeLockAcquiredElapsedMs;
                    heldMs = Math.max(40L, Math.min(wakeLockMaxMs > 0L ? wakeLockMaxMs : 5_000L, raw));
                    wakeLockAcquiredElapsedMs = 0L;
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        if (heldMs > 0L) {
            MirrlyPowerTelemetry.recordPushWakeLockMs(heldMs, ApplicationLoader.isScreenOn);
        }
    }

    private static void finishPendingResultSafe(@Nullable BroadcastReceiver.PendingResult pendingResult) {
        if (pendingResult == null) {
            return;
        }
        try {
            pendingResult.finish();
        } catch (Throwable ignore) {
        }
    }

    public static void ensureServiceNotificationChannel(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        try {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null && manager.getNotificationChannel(SERVICE_CHANNEL_ID) == null) {
                String title;
                try {
                    title = LocaleController.getString(R.string.MirrlyPushServiceChannel);
                } catch (Throwable ignore) {
                    title = null;
                }
                if (TextUtils.isEmpty(title)) {
                    title = "Background notifications";
                }
                NotificationChannel channel = new NotificationChannel(
                        SERVICE_CHANNEL_ID,
                        title,
                        NotificationManager.IMPORTANCE_MIN
                );
                channel.setShowBadge(false);
                channel.enableLights(false);
                channel.enableVibration(false);
                channel.setSound(null, null);
                manager.createNotificationChannel(channel);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static boolean isServiceChannelHidden(@Nullable Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return false;
        }
        try {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return false;
            }
            NotificationChannel channel = manager.getNotificationChannel(SERVICE_CHANNEL_ID);
            return channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE;
        } catch (Throwable ignore) {
            return false;
        }
    }

    public static boolean areAppNotificationsAllowed(@Nullable Context context) {
        if (context == null) {
            return true;
        }
        try {
            return NotificationManagerCompat.from(context).areNotificationsEnabled();
        } catch (Throwable ignore) {
            return true;
        }
    }

    public static void openAppNotificationSettings(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                fallback.putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
                activity.startActivity(fallback);
                return;
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        try {
            Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            details.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(details);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void openNotificationChannelSettings(@Nullable Activity activity, @Nullable String channelId) {
        if (activity == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !TextUtils.isEmpty(channelId)) {
            try {
                Intent intent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
                intent.putExtra(Settings.EXTRA_CHANNEL_ID, channelId);
                activity.startActivity(intent);
                return;
            } catch (Throwable ignore) {
            }
        }
        openAppNotificationSettings(activity);
    }

    @NonNull
    public static Intent buildServiceChannelSettingsIntent(@NonNull Context context) {
        ensureServiceNotificationChannel(context);
        String pkg = context.getPackageName();
        PackageManager pm = context.getPackageManager();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent chIntent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, SERVICE_CHANNEL_ID)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                if (pm == null || pm.resolveActivity(chIntent, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                    return chIntent;
                }
            } catch (Throwable ignore) {
                return chIntent;
            }
            Intent appNotifIntent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                if (pm.resolveActivity(appNotifIntent, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                    return appNotifIntent;
                }
            } catch (Throwable ignore) {
            }
        }
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:" + pkg))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    public static void openServiceChannelSettings(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }
        ensureServiceNotificationChannel(activity);
        openNotificationChannelSettings(activity, SERVICE_CHANNEL_ID);
    }

    public static boolean isIgnoringBatteryOptimizations(@Nullable Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || context == null) {
            return true;
        }
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Throwable ignore) {
            return true;
        }
    }

    public static void requestIgnoreBatteryOptimizations(@Nullable Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return;
        }
        if (!isIgnoringBatteryOptimizations(activity)) {
            try {
                Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                intent.setData(Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(intent);
                return;
            } catch (Throwable ignore) {
            }
        }
        try {
            activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /**
     * Launches vendor background / autostart settings when available, falling back to battery/app details.
     */
    public static void openOemAutostartOrBatterySettings(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }
        PackageManager pm = activity.getPackageManager();
        Intent[] oemIntents = new Intent[]{
                new Intent().setComponent(new ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                new Intent("miui.intent.action.APP_PERM_EDITOR")
                        .putExtra("extra_pkgname", activity.getPackageName()),
                new Intent().setComponent(new ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")),
                new Intent().setComponent(new ComponentName("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity")),
                new Intent().setComponent(new ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")),
                new Intent().setComponent(new ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity")),
                new Intent().setComponent(new ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")),
                new Intent().setComponent(new ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
                new Intent().setComponent(new ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
                new Intent().setComponent(new ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
                new Intent().setComponent(new ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"))
        };
        for (Intent candidate : oemIntents) {
            try {
                if (pm.resolveActivity(candidate, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                    activity.startActivity(candidate);
                    return;
                }
            } catch (Throwable ignore) {
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                return;
            } catch (Throwable ignore) {
            }
        }
        try {
            Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            details.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(details);
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static final int CAT_SERVICE = 0;
    public static final int CAT_PRIVATE = 1;
    public static final int CAT_GROUPS = 2;
    public static final int CAT_CHANNELS = 3;
    public static final int CAT_STORIES = 4;
    public static final int CAT_REACTIONS = 5;
    public static final int CAT_SILENT = 6;

    public static final int CHANNEL_STATUS_OK = 0;
    public static final int CHANNEL_STATUS_LOW = 1;
    public static final int CHANNEL_STATUS_BLOCKED = 2;
    public static final int CHANNEL_STATUS_MISSING = 3;

    public static final class ChannelCategoryStatus {
        public final int category;
        public final int titleRes;
        @Nullable
        public final String primaryChannelId;
        public final int status;
        public final int importance;
        public final boolean countsAsProblem;

        public ChannelCategoryStatus(
                int category,
                int titleRes,
                @Nullable String primaryChannelId,
                int status,
                int importance,
                boolean countsAsProblem
        ) {
            this.category = category;
            this.titleRes = titleRes;
            this.primaryChannelId = primaryChannelId;
            this.status = status;
            this.importance = importance;
            this.countsAsProblem = countsAsProblem;
        }
    }

    @NonNull
    public static List<ChannelCategoryStatus> getChannelsHealthSnapshot(@Nullable Context context, int account) {
        ArrayList<ChannelCategoryStatus> result = new ArrayList<>(7);
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return result;
        }
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return result;
        }
        ensureServiceNotificationChannel(context);

        List<NotificationChannel> allChannels;
        try {
            allChannels = nm.getNotificationChannels();
        } catch (Throwable t) {
            allChannels = null;
        }

        // 1. Background push service channel
        NotificationChannel svcCh = null;
        try {
            svcCh = nm.getNotificationChannel(SERVICE_CHANNEL_ID);
        } catch (Throwable ignore) {
        }
        if (svcCh == null) {
            result.add(new ChannelCategoryStatus(CAT_SERVICE, R.string.MirrlyNotifChannelCatService, SERVICE_CHANNEL_ID, CHANNEL_STATUS_MISSING, -1, false));
        } else {
            int imp = svcCh.getImportance();
            int st = imp == NotificationManager.IMPORTANCE_NONE ? CHANNEL_STATUS_BLOCKED : CHANNEL_STATUS_OK;
            result.add(new ChannelCategoryStatus(CAT_SERVICE, R.string.MirrlyNotifChannelCatService, SERVICE_CHANNEL_ID, st, imp, false));
        }

        // 2. Chat / message categories for active account
        result.add(inspectCategory(allChannels, CAT_PRIVATE, R.string.MirrlyNotifChannelCatPrivate, "private" + account, "_private_", account, true));
        result.add(inspectCategory(allChannels, CAT_GROUPS, R.string.MirrlyNotifChannelCatGroups, "groups" + account, "_groups_", account, true));
        result.add(inspectCategory(allChannels, CAT_CHANNELS, R.string.MirrlyNotifChannelCatChannels, "channels" + account, "_channels_", account, true));
        result.add(inspectCategory(allChannels, CAT_STORIES, R.string.MirrlyNotifChannelCatStories, "stories" + account, "_stories_", account, true));
        result.add(inspectCategory(allChannels, CAT_REACTIONS, R.string.MirrlyNotifChannelCatReactions, "reactions" + account, "_reactions_", account, false));

        // 3. Other / silent channel
        String otherId = NotificationsController.OTHER_NOTIFICATIONS_CHANNEL;
        if (TextUtils.isEmpty(otherId)) {
            otherId = MessagesController.getGlobalNotificationsSettings().getString("OtherKey", "Other3");
        }
        NotificationChannel otherCh = null;
        try {
            if (!TextUtils.isEmpty(otherId)) {
                otherCh = nm.getNotificationChannel(otherId);
            }
        } catch (Throwable ignore) {
        }
        if (otherCh == null) {
            result.add(new ChannelCategoryStatus(CAT_SILENT, R.string.MirrlyNotifChannelCatSilent, otherId, CHANNEL_STATUS_MISSING, -1, false));
        } else {
            int imp = otherCh.getImportance();
            boolean blocked = imp == NotificationManager.IMPORTANCE_NONE;
            result.add(new ChannelCategoryStatus(CAT_SILENT, R.string.MirrlyNotifChannelCatSilent, otherId, blocked ? CHANNEL_STATUS_BLOCKED : CHANNEL_STATUS_OK, imp, blocked));
        }
        return result;
    }

    @NonNull
    private static ChannelCategoryStatus inspectCategory(
            @Nullable List<NotificationChannel> allChannels,
            int category,
            int titleRes,
            @NonNull String groupId,
            @NonNull String fallbackMarker,
            int account,
            boolean checkHeadsUp
    ) {
        if (allChannels == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return new ChannelCategoryStatus(category, titleRes, null, CHANNEL_STATUS_MISSING, -1, false);
        }
        String blockedId = null;
        String lowId = null;
        int lowImp = Integer.MAX_VALUE;
        String healthyId = null;
        int maxHealthyImp = -1;

        for (int i = 0; i < allChannels.size(); i++) {
            NotificationChannel ch = allChannels.get(i);
            if (ch == null) {
                continue;
            }
            String chId = ch.getId();
            if (TextUtils.isEmpty(chId) || chId.contains("_ia_") || SERVICE_CHANNEL_ID.equals(chId)) {
                continue;
            }
            boolean match = groupId.equals(ch.getGroup())
                    || (chId.startsWith(account + "channel") && chId.contains(fallbackMarker));
            if (!match) {
                continue;
            }
            int imp = ch.getImportance();
            if (imp == NotificationManager.IMPORTANCE_NONE) {
                if (blockedId == null) {
                    blockedId = chId;
                }
            } else if (checkHeadsUp && imp <= NotificationManager.IMPORTANCE_LOW) {
                if (lowId == null || imp < lowImp) {
                    lowId = chId;
                    lowImp = imp;
                }
            } else if (imp > maxHealthyImp) {
                maxHealthyImp = imp;
                healthyId = chId;
            }
        }

        if (blockedId != null) {
            return new ChannelCategoryStatus(category, titleRes, blockedId, CHANNEL_STATUS_BLOCKED, NotificationManager.IMPORTANCE_NONE, true);
        }
        if (healthyId == null && lowId != null) {
            return new ChannelCategoryStatus(category, titleRes, lowId, CHANNEL_STATUS_LOW, lowImp, true);
        }
        if (healthyId != null) {
            return new ChannelCategoryStatus(category, titleRes, healthyId, CHANNEL_STATUS_OK, maxHealthyImp, false);
        }
        return new ChannelCategoryStatus(category, titleRes, null, CHANNEL_STATUS_MISSING, -1, false);
    }

    public static int countChannelHealthIssues(@Nullable Context context, int account) {
        int issues = !areAppNotificationsAllowed(context) ? 1 : 0;
        List<ChannelCategoryStatus> list = getChannelsHealthSnapshot(context, account);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).countsAsProblem) {
                issues++;
            }
        }
        return issues;
    }

    public static boolean isFcmTokenRegistered() {
        String token = SharedConfig.pushString;
        String status = SharedConfig.pushStringStatus;
        if (TextUtils.isEmpty(token)) {
            return false;
        }
        return status == null || (!status.contains("FAILED") && !status.contains("NO_GOOGLE"));
    }

    public static long getLastSuccessfulTickWallMs() {
        return lastSuccessfulTickWallMs;
    }

    @NonNull
    public static String getOemVendorGuidance() {
        String m = Build.MANUFACTURER != null ? Build.MANUFACTURER.toLowerCase(Locale.ROOT) : "";
        if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")) {
            return LocaleController.getString(R.string.MirrlyNotifOemXiaomi);
        }
        if (m.contains("samsung")) {
            return LocaleController.getString(R.string.MirrlyNotifOemSamsung);
        }
        if (m.contains("oppo") || m.contains("realme") || m.contains("oneplus")) {
            return LocaleController.getString(R.string.MirrlyNotifOemOppo);
        }
        if (m.contains("vivo") || m.contains("iqoo")) {
            return LocaleController.getString(R.string.MirrlyNotifOemVivo);
        }
        if (m.contains("huawei") || m.contains("honor")) {
            return LocaleController.getString(R.string.MirrlyNotifOemHuawei);
        }
        return LocaleController.getString(R.string.MirrlyNotifOemGeneric);
    }

    private static boolean BuildVarsLogsEnabled() {
        return org.telegram.messenger.BuildVars.LOGS_ENABLED;
    }
}
