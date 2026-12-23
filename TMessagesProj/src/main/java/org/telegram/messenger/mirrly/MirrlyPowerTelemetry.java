package org.telegram.messenger.mirrly;

import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.TrafficStats;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.util.LongSparseArray;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Passive, zero-WakeLock real power analytics engine for MirrlyGram's own subsystems:
 * MirrlyEngine (Rust Tokio {@code mirrly-rt}), background push keep-alive ({@code NotificationsService}),
 * Glass/Liquid Glass rendering, local Vault/Deleted interceptors, Translator/STT workers,
 * and Mirrly Haptics/Chats/Interface features.
 * <p>
 * Combines real Android {@link BatteryManager}/{@link PowerManager} hardware counters,
 * per-thread Linux {@code /proc/self/task/&#42;/stat} CPU accounting, and zero-allocation
 * subsystem hooks calibrated against the device's physical coulomb counter ({@code CHARGE_COUNTER}).
 */
public final class MirrlyPowerTelemetry {

    public static final int MODULE_ENGINE = 0;
    public static final int MODULE_PUSH = 1;
    public static final int MODULE_GLASS = 2;
    public static final int MODULE_VAULT = 3;
    public static final int MODULE_TRANSLATOR = 4;
    public static final int MODULE_INTERFACE = 5;
    public static final int MODULE_COUNT = 6;

    public static final int PERIOD_SESSION = 0;
    public static final int PERIOD_24H = 1;
    public static final int PERIOD_7D = 2;

    public static final int VAULT_KIND_DELETED_MSG = 0;
    public static final int VAULT_KIND_DELETED_CHAT = 1;
    public static final int VAULT_KIND_EDIT_HISTORY = 2;
    public static final int VAULT_KIND_NOTE = 3;

    public static final int NET_NONE = 0;
    public static final int NET_WIFI = 1;
    public static final int NET_CELLULAR = 2;

    public static final int REC_PUSH_INTERVAL = 1;
    public static final int REC_LIQUID_EVERYWHERE = 2;
    public static final int REC_FLOWSEAL_PER_DC = 3;
    public static final int REC_DUAL_TRANSPORT = 4;
    public static final int REC_SYSTEM_UNRESTRICTED = 5;

    public static final int DRAIN_SRC_NONE = 0;
    public static final int DRAIN_SRC_COULOMB = 1;
    public static final int DRAIN_SRC_OS_LEVEL = 2;

    public static final int CAP_SRC_DEFAULT = 0;
    public static final int CAP_SRC_COULOMB_FIT = 1;
    public static final int CAP_SRC_OEM_PROFILE = 2;
    public static final int CAP_SRC_MANUAL = 3;

    private static final String DB_NAME = "mirrly_power_stats.db";
    private static final int DB_VERSION = 4;
    private static final String TABLE_HOURLY = "hourly_buckets";
    private static final String TABLE_SESSION = "session_buckets";

    private static final String PREF_CALIBRATED_CAP_MAH = "power_calibrated_cap_mah_v1";
    private static final double DEFAULT_CAPACITY_MAH = 4500.0;
    private static final long PASSIVE_SAMPLE_MIN_INTERVAL_MS = 25_000L;
    private static final long SESSION_BUCKET_MS = 60_000L; // 1-minute resolution for fast live charts
    private static final long SESSION_TARGET_WINDOW_MS = 15 * 60_000L;
    private static final long HOUR_MS = 3_600_000L;
    private static final long DAY_MS = 24 * HOUR_MS;
    private static final long RETENTION_MS = 7 * DAY_MS;

    private static volatile MirrlyHardwareProfiler.HardwareProfile hwProfile;

    private static final int[] MODULE_COLOR_KEYS = new int[]{
            Theme.key_statisticChartLine_blue,
            Theme.key_statisticChartLine_red,
            Theme.key_statisticChartLine_purple,
            Theme.key_statisticChartLine_green,
            Theme.key_statisticChartLine_cyan,
            Theme.key_statisticChartLine_golden
    };

    private static final String[] MODULE_COLOR_TOKENS = new String[]{
            "blue#32A7F5",
            "red#F34C44",
            "purple#9B6BF2",
            "green#4BD964",
            "cyan#32C0CE",
            "golden#F5C143"
    };

    private static final DispatchQueue POWER_QUEUE = new DispatchQueue("mirrlyPowerQueue");
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final Object DB_LOCK = new Object();

    // Zero-allocation live atomic accumulators incremented directly by Mirrly subsystems
    private static final AtomicLong ACC_PUSH_WAKEUPS_ON = new AtomicLong();
    private static final AtomicLong ACC_PUSH_WAKEUPS_OFF = new AtomicLong();
    private static final AtomicLong ACC_PUSH_WAKELOCK_MS_ON = new AtomicLong();
    private static final AtomicLong ACC_PUSH_WAKELOCK_MS_OFF = new AtomicLong();
    private static final AtomicLong ACC_PUSH_ACCOUNTS_LAST = new AtomicLong(1);

    private static final AtomicLong ACC_GLASS_REBUILDS = new AtomicLong();
    private static final AtomicLong ACC_GLASS_CAPTURES = new AtomicLong();
    private static final AtomicLong ACC_GLASS_WORK_NS = new AtomicLong();
    private static final AtomicLong ACC_GLASS_LIQUID_FRAMES = new AtomicLong();
    private static final AtomicLong ACC_GLASS_EVERYWHERE_FRAMES = new AtomicLong();
    private static final AtomicLong ACC_GLASS_VISIBLE_SUM = new AtomicLong();

    private static final AtomicLong ACC_VAULT_OPS = new AtomicLong();
    private static final AtomicLong ACC_VAULT_BYTES = new AtomicLong();
    private static final AtomicLong ACC_VAULT_WORK_NS = new AtomicLong();
    private static final AtomicLong ACC_VAULT_DEL_MSG_OPS = new AtomicLong();
    private static final AtomicLong ACC_VAULT_DEL_CHAT_OPS = new AtomicLong();
    private static final AtomicLong ACC_VAULT_EDIT_OPS = new AtomicLong();
    private static final AtomicLong ACC_VAULT_NOTE_OPS = new AtomicLong();

    private static final AtomicLong ACC_TRANSLATOR_OPS = new AtomicLong();
    private static final AtomicLong ACC_TRANSLATOR_BYTES = new AtomicLong();
    private static final AtomicLong ACC_STT_OPS = new AtomicLong();
    private static final AtomicLong ACC_STT_BYTES = new AtomicLong();

    private static final AtomicLong ACC_HAPTIC_PULSES = new AtomicLong();
    private static final AtomicLong ACC_HAPTIC_MS = new AtomicLong();
    private static final AtomicLong ACC_CHAT_SOUNDS = new AtomicLong();

    private static volatile boolean currentScreenOn = true;
    private static volatile boolean currentAppForeground = false;
    private static volatile long lastScreenToggleElapsedMs = 0L;
    private static volatile long accumulatedScreenOnMs = 0L;
    private static volatile long accumulatedScreenOffMs = 0L;

    private static volatile long sessionStartWallMs = System.currentTimeMillis();
    private static volatile long lastSampleElapsedMs = 0L;
    private static volatile long lastPassiveTriggerElapsedMs = 0L;
    private static volatile long lastPruneWallMs = 0L;

    // Previous engine & hardware baselines (accessed exclusively on POWER_QUEUE)
    private static long prevEngineBytesDown = -1L;
    private static long prevEngineBytesUp = -1L;
    private static long prevEngineTotalConn = -1L;
    private static long prevEngineBadAndWsErr = -1L;
    private static long prevEnginePoolMisses = -1L;
    private static long prevS5BytesDown = -1L;
    private static long prevS5BytesUp = -1L;
    private static long prevS5TotalConn = -1L;
    private static long prevS5Errors = -1L;
    private static long prevMtBytesDown = -1L;
    private static long prevMtBytesUp = -1L;
    private static long prevMtTotalConn = -1L;
    private static long prevMtErrors = -1L;
    @NonNull
    private static volatile EngineCounters latestEngineCounters = new EngineCounters();

    private static final NetDrainTracker NET_DRAIN_TRACKER = new NetDrainTracker();
    private static long prevChargeCounterUah = -1L;
    private static int prevDischargingLevel = -1;
    private static boolean prevCharging = false;

    static final class NetDrainTracker {
        private long lastCoulombUah = -1L;
        private long coulombReboundCreditUah = 0L;
        private int lastLevelPct = -1;
        private int levelReboundCreditPct = 0;

        void reset(long coulombUah, int levelPct, boolean isCharging) {
            lastCoulombUah = (!isCharging && coulombUah > 0L) ? coulombUah : -1L;
            coulombReboundCreditUah = 0L;
            lastLevelPct = (!isCharging && levelPct >= 0 && levelPct <= 100) ? levelPct : -1;
            levelReboundCreditPct = 0;
        }

        long observeCoulomb(long curUah, boolean isCharging, long dtMs) {
            if (isCharging || curUah <= 0L) {
                lastCoulombUah = -1L;
                coulombReboundCreditUah = 0L;
                return 0L;
            }
            if (lastCoulombUah <= 0L) {
                lastCoulombUah = curUah;
                coulombReboundCreditUah = 0L;
                return 0L;
            }
            long rawDelta = lastCoulombUah - curUah;
            lastCoulombUah = curUah;
            if (rawDelta < 0L) {
                coulombReboundCreditUah = Math.min(1_000_000L, coulombReboundCreditUah - rawDelta);
                return 0L;
            }
            if (rawDelta == 0L) {
                return 0L;
            }
            long maxPlausible = Math.min(2_500_000L, Math.max(450_000L, Math.max(0L, dtMs / 1000L) * 2_000L));
            if (rawDelta > maxPlausible) {
                return 0L;
            }
            long absorbed = Math.min(rawDelta, coulombReboundCreditUah);
            coulombReboundCreditUah -= absorbed;
            return rawDelta - absorbed;
        }

        long observeLevelDrop(int levelPct, boolean isCharging, double capacityMah) {
            if (isCharging || levelPct < 0 || levelPct > 100) {
                lastLevelPct = -1;
                levelReboundCreditPct = 0;
                return 0L;
            }
            if (lastLevelPct < 0) {
                lastLevelPct = levelPct;
                levelReboundCreditPct = 0;
                return 0L;
            }
            int rawDrop = lastLevelPct - levelPct;
            lastLevelPct = levelPct;
            if (rawDrop < 0) {
                levelReboundCreditPct = Math.min(25, levelReboundCreditPct - rawDrop);
                return 0L;
            }
            if (rawDrop == 0 || rawDrop > 25) {
                return 0L;
            }
            int absorbed = Math.min(rawDrop, levelReboundCreditPct);
            levelReboundCreditPct -= absorbed;
            int netDrop = rawDrop - absorbed;
            if (netDrop <= 0) {
                return 0L;
            }
            return Math.round((netDrop / 100.0) * Math.max(1500.0, capacityMah) * 1000.0);
        }
    }

    static final class EngineCostModel {
        static double computeTrafficUah(long bytes, long conns, long errAndMisses, int networkType) {
            double perMb;
            double perLocalConn;
            double perErr;
            if (networkType == NET_CELLULAR) {
                perMb = 2.8;
                perLocalConn = 0.12;
                perErr = 2.8;
            } else if (networkType == NET_WIFI) {
                perMb = 1.2;
                perLocalConn = 0.08;
                perErr = 1.2;
            } else {
                perMb = 0.5;
                perLocalConn = 0.05;
                perErr = 0.5;
            }
            long cappedErr = Math.max(0L, Math.min(15L, errAndMisses));
            long safeConns = Math.max(0L, conns);
            long safeBytes = Math.max(0L, bytes);
            return (safeBytes / (1024.0 * 1024.0)) * perMb
                    + safeConns * perLocalConn
                    + cappedErr * perErr;
        }
    }
    private static long prevElapsedCpuMs = -1L;
    private static long prevUidNetBytes = -1L;
    private static long sessionAppCpuMs = 0L;
    private static long sessionUidNetBytes = 0L;
    private static double calibratedCapacityMah = DEFAULT_CAPACITY_MAH;
    private static int detectedCapacitySource = CAP_SRC_DEFAULT;

    private static final LongSparseArray<Long> PREV_THREAD_TICKS = new LongSparseArray<>();
    private static long linuxClockTicksPerSec = 100L;
    private static final byte[] PROC_READ_BUF = new byte[512];

    private static volatile SystemPowerSnapshot latestSystemSnapshot = SystemPowerSnapshot.empty();
    private static volatile PowerReport cached24hBadgeReport;

    private static PowerDbHelper dbHelper;

    private MirrlyPowerTelemetry() {
    }

    // -------------------------------------------------------------------------
    // Public Lifecycle & Zero-Allocation Subsystem Instrumentation Hooks
    // -------------------------------------------------------------------------

    public static void init(@Nullable Context context) {
        if (context == null || !INITIALIZED.compareAndSet(false, true)) {
            return;
        }
        final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        sessionStartWallMs = System.currentTimeMillis();
        long nowEl = SystemClock.elapsedRealtime();
        lastScreenToggleElapsedMs = nowEl;
        lastSampleElapsedMs = nowEl;

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                long tps = Os.sysconf(OsConstants._SC_CLK_TCK);
                if (tps > 0 && tps <= 10_000) {
                    linuxClockTicksPerSec = tps;
                }
            }
        } catch (Throwable ignore) {
        }

        POWER_QUEUE.postRunnable(() -> {
            try {
                MirrlyConfig.load();
                MirrlyHardwareProfiler.HardwareProfile prof = ensureHardwareProfileLoadedLocked(appCtx);
                MirrlyPowerCalibrator.seedBaselineFromHardwareProfile(prof);
                SharedPreferences prefs = MirrlyConfig.getPowerPrefs();
                float savedCap = prefs.getFloat(PREF_CALIBRATED_CAP_MAH, 0f);
                if (prof.oemProfileLoaded && prof.oemBatteryCapacityMah >= 1500.0) {
                    calibratedCapacityMah = prof.oemBatteryCapacityMah;
                    detectedCapacitySource = CAP_SRC_OEM_PROFILE;
                } else if (savedCap >= 1500f && savedCap <= 12000f) {
                    calibratedCapacityMah = savedCap;
                    detectedCapacitySource = CAP_SRC_COULOMB_FIT;
                } else {
                    calibratedCapacityMah = DEFAULT_CAPACITY_MAH;
                    detectedCapacitySource = CAP_SRC_DEFAULT;
                }
                currentScreenOn = readInteractiveState(appCtx);
                seedBaselinesLocked(appCtx);
                sampleInternalLocked(appCtx, true);
                MirrlyPowerPolicy.evaluate(
                        latestSystemSnapshot.batteryLevel,
                        latestSystemSnapshot.isCharging,
                        latestSystemSnapshot.systemPowerSaveMode,
                        latestSystemSnapshot.thermalStatus
                );
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });

        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_BATTERY_CHANGED);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
            }
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (intent == null) {
                        return;
                    }
                    String action = intent.getAction();
                    if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                        handleBatteryBroadcast(appCtx, intent);
                    } else {
                        schedulePassiveSample(appCtx, true);
                        MirrlyEngineController.syncPowerState();
                    }
                }
            };
            Intent sticky;
            if (Build.VERSION.SDK_INT >= 33) {
                sticky = appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                sticky = appCtx.registerReceiver(receiver, filter);
            }
            if (sticky != null) {
                handleBatteryBroadcast(appCtx, sticky);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    public static void onScreenStateChanged(boolean screenOn) {
        long now = SystemClock.elapsedRealtime();
        long prev = lastScreenToggleElapsedMs;
        if (prev > 0 && now > prev) {
            long dt = Math.min(now - prev, 6 * HOUR_MS);
            if (currentScreenOn) {
                accumulatedScreenOnMs += dt;
            } else {
                accumulatedScreenOffMs += dt;
            }
        }
        currentScreenOn = screenOn;
        lastScreenToggleElapsedMs = now;
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null && INITIALIZED.get()) {
            schedulePassiveSample(ctx, false);
        }
    }

    public static void onAppForegroundChanged(boolean foreground) {
        currentAppForeground = foreground;
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null && INITIALIZED.get()) {
            schedulePassiveSample(ctx, false);
        }
    }

    public static void recordPushWakeup(boolean screenOn, int activeAccounts) {
        if (screenOn) {
            ACC_PUSH_WAKEUPS_ON.incrementAndGet();
        } else {
            ACC_PUSH_WAKEUPS_OFF.incrementAndGet();
        }
        if (activeAccounts > 0) {
            ACC_PUSH_ACCOUNTS_LAST.set(activeAccounts);
        }
    }

    public static void recordPushWakeLockMs(long durationMs, boolean screenOn) {
        if (durationMs <= 0) {
            return;
        }
        long clamped = Math.min(durationMs, 60_000L);
        if (screenOn) {
            ACC_PUSH_WAKELOCK_MS_ON.addAndGet(clamped);
        } else {
            ACC_PUSH_WAKELOCK_MS_OFF.addAndGet(clamped);
        }
    }

    public static void sampleFromServiceAsync() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null && INITIALIZED.get()) {
            schedulePassiveSample(ctx, false);
        }
    }

    public static void recordGlassRebuild(int visibleDrawables, long workNs, boolean liquidActive, boolean everywhereActive) {
        recordGlassRebuild(visibleDrawables, visibleDrawables > 0 ? 1 : 0, workNs, liquidActive, everywhereActive);
    }

    public static void recordGlassRebuild(int visibleDrawables, int actualCaptures, long workNs, boolean liquidActive, boolean everywhereActive) {
        if (visibleDrawables <= 0 && actualCaptures <= 0) {
            return;
        }
        if (visibleDrawables > 0) {
            ACC_GLASS_REBUILDS.incrementAndGet();
            ACC_GLASS_VISIBLE_SUM.addAndGet(Math.min(visibleDrawables, 32));
        }
        if (actualCaptures > 0) {
            ACC_GLASS_CAPTURES.addAndGet(Math.min(actualCaptures, 8));
        }
        if (workNs > 0) {
            ACC_GLASS_WORK_NS.addAndGet(Math.min(workNs, 200_000_000L));
        }
        if (liquidActive && actualCaptures > 0) {
            ACC_GLASS_LIQUID_FRAMES.incrementAndGet();
            if (everywhereActive) {
                ACC_GLASS_EVERYWHERE_FRAMES.incrementAndGet();
            }
        }
    }

    public static void recordVaultIo(int kind, long bytesWritten, long workNs) {
        ACC_VAULT_OPS.incrementAndGet();
        if (bytesWritten > 0) {
            ACC_VAULT_BYTES.addAndGet(bytesWritten);
        }
        if (workNs > 0) {
            ACC_VAULT_WORK_NS.addAndGet(Math.min(workNs, 5_000_000_000L));
        }
        switch (kind) {
            case VAULT_KIND_DELETED_MSG:
                ACC_VAULT_DEL_MSG_OPS.incrementAndGet();
                break;
            case VAULT_KIND_DELETED_CHAT:
                ACC_VAULT_DEL_CHAT_OPS.incrementAndGet();
                break;
            case VAULT_KIND_EDIT_HISTORY:
                ACC_VAULT_EDIT_OPS.incrementAndGet();
                break;
            case VAULT_KIND_NOTE:
                ACC_VAULT_NOTE_OPS.incrementAndGet();
                break;
        }
    }

    public static void recordTranslatorWork(long bytesTransferred, long durationMs) {
        ACC_TRANSLATOR_OPS.incrementAndGet();
        if (bytesTransferred > 0) {
            ACC_TRANSLATOR_BYTES.addAndGet(bytesTransferred);
        }
    }

    public static void recordSttWork(long audioBytes, long durationMs) {
        ACC_STT_OPS.incrementAndGet();
        if (audioBytes > 0) {
            ACC_STT_BYTES.addAndGet(audioBytes);
        }
    }

    public static void recordHapticPulse(long durationMs) {
        ACC_HAPTIC_PULSES.incrementAndGet();
        long ms = durationMs > 0 ? Math.min(durationMs, 2000L) : 18L;
        ACC_HAPTIC_MS.addAndGet(ms);
    }

    public static void recordChatSound() {
        ACC_CHAT_SOUNDS.incrementAndGet();
    }

    @NonNull
    public static SystemPowerSnapshot getLatestSystemSnapshot() {
        return latestSystemSnapshot;
    }

    /**
     * Compact right-side badge for MirrlyGramSettingsActivity hub row (<= 6 chars).
     */
    @NonNull
    public static String getHubShortBadge() {
        if (MirrlyPowerPolicy.isAutoEcoActive()) {
            return LocaleController.getString(R.string.MirrlyPowerHubBadgeEco);
        }
        PowerReport cached = cached24hBadgeReport;
        if (cached != null && cached.totalBatteryPercent >= 0.05) {
            return formatPercentCompact(cached.totalBatteryPercent);
        }
        SystemPowerSnapshot sys = latestSystemSnapshot;
        if (sys.batteryLevel >= 0) {
            return sys.batteryLevel + "%";
        }
        return "";
    }

    public static void onTelemetrySettingsChangedAsync() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return;
        }
        POWER_QUEUE.postRunnable(() -> {
            try {
                SystemPowerSnapshot snap = readSystemPowerSnapshot(ctx, null);
                latestSystemSnapshot = snap;
                cached24hBadgeReport = null;
                AndroidUtilities.runOnUIThread(() ->
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerStatsUpdated)
                );
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    public static double getAutoDetectedCapacityMah() {
        MirrlyHardwareProfiler.HardwareProfile prof = hwProfile;
        if (prof != null && prof.oemProfileLoaded && prof.oemBatteryCapacityMah >= 1500.0) {
            return prof.oemBatteryCapacityMah;
        }
        SystemPowerSnapshot snap = latestSystemSnapshot;
        if (snap.batteryInfo.estimatedFullMah >= 1500.0) {
            return snap.batteryInfo.estimatedFullMah;
        }
        return calibratedCapacityMah >= 1500.0 ? calibratedCapacityMah : DEFAULT_CAPACITY_MAH;
    }

    public static double getOemCpuActiveMa() {
        MirrlyHardwareProfiler.HardwareProfile prof = hwProfile;
        if (prof != null && prof.oemProfileLoaded && prof.cpuActiveNominalMa > 0.0) {
            return prof.cpuActiveNominalMa;
        }
        int perfClass = SharedConfig.getDevicePerformanceClass();
        return perfClass == SharedConfig.PERFORMANCE_CLASS_HIGH ? 185.0
                : (perfClass == SharedConfig.PERFORMANCE_CLASS_AVERAGE ? 155.0 : 125.0);
    }

    public static void sampleIfDueAsync() {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null && INITIALIZED.get()) {
            schedulePassiveSample(ctx, false);
        }
    }

    public static void resetLearnedCalibrationAsync(@Nullable Runnable onDone) {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return;
        }
        POWER_QUEUE.postRunnable(() -> {
            try {
                MirrlyPowerCalibrator.resetLearning();
                MirrlyBatteryProfiler.resetLearnedSoh();
                SystemPowerSnapshot snap = readSystemPowerSnapshot(ctx, null);
                latestSystemSnapshot = snap;
                cached24hBadgeReport = null;
                AndroidUtilities.runOnUIThread(() -> {
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerStatsUpdated);
                    if (onDone != null) {
                        onDone.run();
                    }
                });
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    public static void sampleNowAndBuildReportAsync(int period, @NonNull Utilities.Callback<PowerReport> callback) {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return;
        }
        if (!INITIALIZED.get()) {
            init(ctx);
        }
        POWER_QUEUE.postRunnable(() -> {
            try {
                sampleInternalLocked(ctx, true);
                PowerReport report = buildReportLocked(ctx, period);
                if (period == PERIOD_24H || cached24hBadgeReport == null) {
                    cached24hBadgeReport = period == PERIOD_24H ? report : buildReportLocked(ctx, PERIOD_24H);
                }
                AndroidUtilities.runOnUIThread(() -> callback.run(report));
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    public static void refreshLiveSensorsAsync(@NonNull Utilities.Callback<SystemPowerSnapshot> callback) {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return;
        }
        POWER_QUEUE.postRunnable(() -> {
            try {
                SystemPowerSnapshot snap = readSystemPowerSnapshot(ctx, null);
                latestSystemSnapshot = snap;
                AndroidUtilities.runOnUIThread(() -> callback.run(snap));
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    public static void resetAllStatsAsync(@Nullable Runnable onDone) {
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx == null) {
            return;
        }
        POWER_QUEUE.postRunnable(() -> {
            try {
                synchronized (DB_LOCK) {
                    SQLiteDatabase db = getDbLocked(ctx);
                    if (db != null) {
                        db.delete(TABLE_HOURLY, null, null);
                        db.delete(TABLE_SESSION, null, null);
                    }
                }
                drainAllAtomics();
                sessionStartWallMs = System.currentTimeMillis();
                long nowEl = SystemClock.elapsedRealtime();
                lastSampleElapsedMs = nowEl;
                lastScreenToggleElapsedMs = nowEl;
                accumulatedScreenOnMs = 0L;
                accumulatedScreenOffMs = 0L;
                sessionAppCpuMs = 0L;
                sessionUidNetBytes = 0L;
                cached24hBadgeReport = null;
                seedBaselinesLocked(ctx);
                AndroidUtilities.runOnUIThread(() -> {
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mirrlyPowerStatsUpdated);
                    if (onDone != null) {
                        onDone.run();
                    }
                });
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    // -------------------------------------------------------------------------
    // Passive Sampling & Hardware Calibration (POWER_QUEUE only)
    // -------------------------------------------------------------------------

    private static void handleBatteryBroadcast(@NonNull Context ctx, @NonNull Intent intent) {
        final Intent copy = new Intent(intent);
        long now = SystemClock.elapsedRealtime();
        long minInterval = MirrlyConfig.getPowerSampleMinIntervalMs();
        if (!currentScreenOn || org.telegram.messenger.ApplicationLoader.mainInterfacePaused) {
            minInterval = Math.max(minInterval, 60_000L);
        }
        boolean forceSample = (now - lastPassiveTriggerElapsedMs) >= minInterval;
        int level = copy.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = copy.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int pct = (level >= 0 && scale > 0) ? Math.max(0, Math.min(100, Math.round(level * 100f / scale))) : -1;
        int status = copy.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int plugged = copy.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        boolean charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;

        SystemPowerSnapshot prev = latestSystemSnapshot;
        boolean stateEdge = (pct >= 0 && pct != prev.batteryLevel) || charging != prev.isCharging;
        if (!forceSample && !stateEdge) {
            return;
        }
        lastPassiveTriggerElapsedMs = now;
        POWER_QUEUE.postRunnable(() -> {
            try {
                sampleInternalLocked(ctx, false, copy);
                MirrlyPowerPolicy.evaluate(
                        latestSystemSnapshot.batteryLevel,
                        latestSystemSnapshot.isCharging,
                        latestSystemSnapshot.systemPowerSaveMode,
                        latestSystemSnapshot.thermalStatus
                );
                MirrlyThermalQosMonitor.onSystemSnapshot(latestSystemSnapshot);
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private static void schedulePassiveSample(@NonNull Context ctx, boolean force) {
        long now = SystemClock.elapsedRealtime();
        long minInterval = MirrlyConfig.getPowerSampleMinIntervalMs();
        if (!currentScreenOn || org.telegram.messenger.ApplicationLoader.mainInterfacePaused) {
            minInterval = Math.max(minInterval, 60_000L);
        }
        if (!force && (now - lastPassiveTriggerElapsedMs) < minInterval) {
            return;
        }
        lastPassiveTriggerElapsedMs = now;
        POWER_QUEUE.postRunnable(() -> {
            try {
                sampleInternalLocked(ctx, force, null);
                MirrlyPowerPolicy.evaluate(
                        latestSystemSnapshot.batteryLevel,
                        latestSystemSnapshot.isCharging,
                        latestSystemSnapshot.systemPowerSaveMode,
                        latestSystemSnapshot.thermalStatus
                );
                MirrlyThermalQosMonitor.onSystemSnapshot(latestSystemSnapshot);
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private static long readOwnUidTotalBytes() {
        try {
            int uid = Process.myUid();
            long rx = TrafficStats.getUidRxBytes(uid);
            long tx = TrafficStats.getUidTxBytes(uid);
            long total = (rx >= 0L ? rx : 0L) + (tx >= 0L ? tx : 0L);
            return total > 0L ? total : -1L;
        } catch (Throwable ignore) {
            return -1L;
        }
    }

    private static void seedBaselinesLocked(@NonNull Context ctx) {
        EngineCounters ec = readEngineCounters();
        latestEngineCounters = ec;
        prevEngineBytesDown = ec.bytesDown;
        prevEngineBytesUp = ec.bytesUp;
        prevEngineTotalConn = ec.totalConn;
        prevEngineBadAndWsErr = ec.badConn + ec.wsErrors;
        prevEnginePoolMisses = ec.poolMisses;
        prevS5BytesDown = ec.socks5BytesDown;
        prevS5BytesUp = ec.socks5BytesUp;
        prevS5TotalConn = ec.socks5TotalConn;
        prevS5Errors = ec.socks5Errors + ec.socks5Cooldown429;
        prevMtBytesDown = ec.mtprotoBytesDown;
        prevMtBytesUp = ec.mtprotoBytesUp;
        prevMtTotalConn = ec.mtprotoTotalConn;
        prevMtErrors = ec.mtprotoErrors + ec.mtprotoCooldown429;

        PREV_THREAD_TICKS.clear();
        readThreadCpuDeltasLocked();
        prevElapsedCpuMs = Process.getElapsedCpuTime();
        prevUidNetBytes = readOwnUidTotalBytes();

        SystemPowerSnapshot sys = readSystemPowerSnapshot(ctx, null);
        latestSystemSnapshot = sys;
        prevChargeCounterUah = sys.chargeCounterUah;
        prevDischargingLevel = sys.isCharging ? -1 : sys.batteryLevel;
        prevCharging = sys.isCharging;
        NET_DRAIN_TRACKER.reset(sys.chargeCounterUah, sys.batteryLevel, sys.isCharging);
    }

    private static void sampleInternalLocked(@NonNull Context ctx, boolean force) {
        sampleInternalLocked(ctx, force, null);
    }

    private static void sampleInternalLocked(@NonNull Context ctx, boolean force, @Nullable Intent batteryIntent) {
        long nowEl = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        long dtMs = lastSampleElapsedMs > 0 ? Math.max(0L, nowEl - lastSampleElapsedMs) : 0L;
        if (!force && dtMs < 5_000L) {
            latestSystemSnapshot = readSystemPowerSnapshot(ctx, batteryIntent);
            return;
        }
        lastSampleElapsedMs = nowEl;

        // Flush screen ON/OFF elapsed split
        long screenDt = lastScreenToggleElapsedMs > 0 ? Math.max(0L, nowEl - lastScreenToggleElapsedMs) : 0L;
        if (screenDt > 0) {
            long clampedScreenDt = Math.min(screenDt, 6 * HOUR_MS);
            if (currentScreenOn) {
                accumulatedScreenOnMs += clampedScreenDt;
            } else {
                accumulatedScreenOffMs += clampedScreenDt;
            }
            lastScreenToggleElapsedMs = nowEl;
        }
        long dScreenOnMs = accumulatedScreenOnMs;
        long dScreenOffMs = accumulatedScreenOffMs;
        accumulatedScreenOnMs = 0L;
        accumulatedScreenOffMs = 0L;
        if (dScreenOnMs + dScreenOffMs == 0 && dtMs > 0) {
            long capped = Math.min(dtMs, 30 * 60_000L);
            if (currentScreenOn) {
                dScreenOnMs = capped;
            } else {
                dScreenOffMs = capped;
            }
        }
        long clampedTotalMs = Math.min(dScreenOnMs + dScreenOffMs, 4 * HOUR_MS);
        if (clampedTotalMs < dScreenOnMs + dScreenOffMs && (dScreenOnMs + dScreenOffMs) > 0) {
            double scale = (double) clampedTotalMs / (double) (dScreenOnMs + dScreenOffMs);
            dScreenOnMs = Math.round(dScreenOnMs * scale);
            dScreenOffMs = Math.max(0L, clampedTotalMs - dScreenOnMs);
        }

        // 1. Hardware snapshot & honest discharging ground-truth drain
        SystemPowerSnapshot sys = readSystemPowerSnapshot(ctx, batteryIntent);
        latestSystemSnapshot = sys;

        long observedDeviceDrainUah = 0L;
        long observedLevelDrainUah = 0L;
        long dDischargingMs = 0L;
        boolean excludeChargingSample = sys.isCharging && MirrlyConfig.isPowerExcludeChargingSamples();

        if (!sys.isCharging && !prevCharging) {
            dDischargingMs = clampedTotalMs;
            observedDeviceDrainUah = NET_DRAIN_TRACKER.observeCoulomb(sys.chargeCounterUah, false, clampedTotalMs);
            observedLevelDrainUah = NET_DRAIN_TRACKER.observeLevelDrop(sys.batteryLevel, false, sys.effectiveCapacityMah);
        } else {
            NET_DRAIN_TRACKER.reset(sys.chargeCounterUah, sys.batteryLevel, sys.isCharging);
        }
        prevChargeCounterUah = sys.chargeCounterUah;
        prevDischargingLevel = sys.isCharging ? -1 : sys.batteryLevel;
        prevCharging = sys.isCharging;

        // 2. Real Kernel Process CPU & UID Network accounting
        final boolean skipThreadScan = !currentScreenOn || org.telegram.messenger.ApplicationLoader.mainInterfacePaused;
        ThreadCpuDelta cpu = skipThreadScan ? new ThreadCpuDelta() : readThreadCpuDeltasLocked();
        long procCpuNow = Process.getElapsedCpuTime();
        long dProcCpuMs = (prevElapsedCpuMs >= 0L && procCpuNow >= prevElapsedCpuMs) ? (procCpuNow - prevElapsedCpuMs) : cpu.totalAppCpuMs;
        prevElapsedCpuMs = procCpuNow;
        long maxPlausibleCpuMs = Math.max(cpu.totalAppCpuMs, clampedTotalMs * 8L);
        long dAppCpuMs = Math.max(cpu.totalAppCpuMs, Math.min(dProcCpuMs, maxPlausibleCpuMs));
        sessionAppCpuMs += dAppCpuMs;

        long uidNow = readOwnUidTotalBytes();
        long dUidNetBytes = (prevUidNetBytes >= 0L && uidNow >= prevUidNetBytes) ? Math.min(2_000_000_000L, uidNow - prevUidNetBytes) : 0L;
        prevUidNetBytes = uidNow;
        sessionUidNetBytes += dUidNetBytes;

        int dHwCurrentMa = (!sys.isCharging && Math.abs(sys.currentNowMa) >= 5f) ? Math.round(Math.abs(sys.currentNowMa)) : 0;
        int dHwCurrentSamples = dHwCurrentMa > 0 ? 1 : 0;

        // 3. MirrlyEngine JSON deltas (overall + per-transport SOCKS5 / MTProto)
        EngineCounters ec = readEngineCounters();
        latestEngineCounters = ec;
        long dEngBytesDown = prevEngineBytesDown >= 0 && ec.bytesDown >= prevEngineBytesDown ? (ec.bytesDown - prevEngineBytesDown) : 0L;
        long dEngBytesUp = prevEngineBytesUp >= 0 && ec.bytesUp >= prevEngineBytesUp ? (ec.bytesUp - prevEngineBytesUp) : 0L;
        long dEngConn = prevEngineTotalConn >= 0 && ec.totalConn >= prevEngineTotalConn ? (ec.totalConn - prevEngineTotalConn) : 0L;
        long curErr = ec.badConn + ec.wsErrors;
        long dEngErr = prevEngineBadAndWsErr >= 0 && curErr >= prevEngineBadAndWsErr ? (curErr - prevEngineBadAndWsErr) : 0L;
        long dEngMiss = prevEnginePoolMisses >= 0 && ec.poolMisses >= prevEnginePoolMisses ? (ec.poolMisses - prevEnginePoolMisses) : 0L;

        long dS5Down = prevS5BytesDown >= 0 && ec.socks5BytesDown >= prevS5BytesDown ? (ec.socks5BytesDown - prevS5BytesDown) : 0L;
        long dS5Up = prevS5BytesUp >= 0 && ec.socks5BytesUp >= prevS5BytesUp ? (ec.socks5BytesUp - prevS5BytesUp) : 0L;
        long dS5Conn = prevS5TotalConn >= 0 && ec.socks5TotalConn >= prevS5TotalConn ? (ec.socks5TotalConn - prevS5TotalConn) : 0L;
        long curS5Err = ec.socks5Errors + ec.socks5Cooldown429;
        long dS5Err = prevS5Errors >= 0 && curS5Err >= prevS5Errors ? (curS5Err - prevS5Errors) : 0L;

        long dMtDown = prevMtBytesDown >= 0 && ec.mtprotoBytesDown >= prevMtBytesDown ? (ec.mtprotoBytesDown - prevMtBytesDown) : 0L;
        long dMtUp = prevMtBytesUp >= 0 && ec.mtprotoBytesUp >= prevMtBytesUp ? (ec.mtprotoBytesUp - prevMtBytesUp) : 0L;
        long dMtConn = prevMtTotalConn >= 0 && ec.mtprotoTotalConn >= prevMtTotalConn ? (ec.mtprotoTotalConn - prevMtTotalConn) : 0L;
        long curMtErr = ec.mtprotoErrors + ec.mtprotoCooldown429;
        long dMtErr = prevMtErrors >= 0 && curMtErr >= prevMtErrors ? (curMtErr - prevMtErrors) : 0L;

        prevEngineBytesDown = ec.bytesDown;
        prevEngineBytesUp = ec.bytesUp;
        prevEngineTotalConn = ec.totalConn;
        prevEngineBadAndWsErr = curErr;
        prevEnginePoolMisses = ec.poolMisses;
        prevS5BytesDown = ec.socks5BytesDown;
        prevS5BytesUp = ec.socks5BytesUp;
        prevS5TotalConn = ec.socks5TotalConn;
        prevS5Errors = curS5Err;
        prevMtBytesDown = ec.mtprotoBytesDown;
        prevMtBytesUp = ec.mtprotoBytesUp;
        prevMtTotalConn = ec.mtprotoTotalConn;
        prevMtErrors = curMtErr;

        long dS5Bytes = dS5Down + dS5Up;
        long dMtBytes = dMtDown + dMtUp;
        long dEngBytes = Math.max(dEngBytesDown + dEngBytesUp, dS5Bytes + dMtBytes);

        // 4. Drain instrumentation atomics
        long dPushWakeOn = ACC_PUSH_WAKEUPS_ON.getAndSet(0L);
        long dPushWakeOff = ACC_PUSH_WAKEUPS_OFF.getAndSet(0L);
        long dPushWlOn = ACC_PUSH_WAKELOCK_MS_ON.getAndSet(0L);
        long dPushWlOff = ACC_PUSH_WAKELOCK_MS_OFF.getAndSet(0L);
        long pushAccounts = Math.max(1L, ACC_PUSH_ACCOUNTS_LAST.get());

        long dGlassRebuilds = ACC_GLASS_REBUILDS.getAndSet(0L);
        long dGlassCaptures = ACC_GLASS_CAPTURES.getAndSet(0L);
        long dGlassWorkNs = ACC_GLASS_WORK_NS.getAndSet(0L);
        long dGlassLiquidFrames = ACC_GLASS_LIQUID_FRAMES.getAndSet(0L);
        long dGlassEverywhereFrames = ACC_GLASS_EVERYWHERE_FRAMES.getAndSet(0L);
        long dGlassVisibleSum = ACC_GLASS_VISIBLE_SUM.getAndSet(0L);

        long dVaultOps = ACC_VAULT_OPS.getAndSet(0L);
        long dVaultBytes = ACC_VAULT_BYTES.getAndSet(0L);
        long dVaultWorkNs = ACC_VAULT_WORK_NS.getAndSet(0L);
        ACC_VAULT_DEL_MSG_OPS.set(0L);
        ACC_VAULT_DEL_CHAT_OPS.set(0L);
        ACC_VAULT_EDIT_OPS.set(0L);
        ACC_VAULT_NOTE_OPS.set(0L);

        long dTrOps = ACC_TRANSLATOR_OPS.getAndSet(0L);
        long dTrBytes = ACC_TRANSLATOR_BYTES.getAndSet(0L);
        long dSttOps = ACC_STT_OPS.getAndSet(0L);
        long dSttBytes = ACC_STT_BYTES.getAndSet(0L);

        long dHapticPulses = ACC_HAPTIC_PULSES.getAndSet(0L);
        long dHapticMs = ACC_HAPTIC_MS.getAndSet(0L);
        long dChatSounds = ACC_CHAT_SOUNDS.getAndSet(0L);

        // 5. Hardware-aware Physics Model (CPU clusters/DVFS, Refresh Rate, Thermal Headroom)
        MirrlyHardwareProfiler.HardwareProfile prof = ensureHardwareProfileLoadedLocked(ctx);
        MirrlyHardwareProfiler.LiveHardwareState hwState = MirrlyHardwareProfiler.sampleLiveState(
                ctx, prof, sys.tempTenthsC, sys.thermalStatus
        );
        int perfClass = SharedConfig.getDevicePerformanceClass();
        double cpuCoreMa = prof.oemProfileLoaded ? prof.cpuActiveNominalMa
                : (perfClass == SharedConfig.PERFORMANCE_CLASS_HIGH ? 185.0
                : (perfClass == SharedConfig.PERFORMANCE_CLASS_AVERAGE ? 155.0 : 125.0));
        double cpuDynMa = cpuCoreMa * hwState.cpuFrequencyFactor * hwState.thermalLeakageFactor;
        double gpuDynMult = hwState.displayGpuMultiplier * hwState.thermalLeakageFactor;
        double wifiPerMbUah = 1.2;
        double cellPerMbUah = 2.8;
        double basePerMbUah = sys.networkType == NET_CELLULAR ? cellPerMbUah
                : (sys.networkType == NET_WIFI ? wifiPerMbUah : 0.5);
        double radioMul = sys.networkType == NET_CELLULAR ? 1.85
                : (sys.networkType == NET_WIFI ? 1.0 : 0.2);

        boolean processActuallyRan = dAppCpuMs > 0L
                || dEngBytes > 0L
                || dUidNetBytes > 0L
                || dPushWakeOff > 0L
                || dPushWakeOn > 0L
                || dPushWlOff > 0L
                || dPushWlOn > 0L
                || dGlassCaptures > 0L
                || dVaultOps > 0L
                || dTrOps > 0L
                || dSttOps > 0L
                || dHapticPulses > 0L;

        // --- MODULE 0: MirrlyEngine (incremental local proxy overhead; avoids double-counting Telegram radio & localhost sockets) ---
        double perMbUah = basePerMbUah;
        boolean s5Selected = MirrlyEngineController.isSocks5Selected();
        boolean mtSelected = MirrlyEngineController.isMtprotoSelected();
        boolean s5ListenerUp = ec.socks5Running || s5Selected;
        boolean mtListenerUp = ec.mtprotoRunning || mtSelected;

        // If native build lacked per-transport counters (legacy fallback), assign delta to active transport
        if (dEngBytes > 0 && dS5Bytes == 0 && dMtBytes == 0) {
            if (mtSelected) {
                dMtBytes = dEngBytes;
            } else {
                dS5Bytes = dEngBytes;
            }
        }
        if (dEngConn > 0 && dS5Conn == 0 && dMtConn == 0) {
            if (mtSelected) {
                dMtConn = dEngConn;
            } else {
                dS5Conn = dEngConn;
            }
        }

        double s5TrafficUah = EngineCostModel.computeTrafficUah(dS5Bytes, dS5Conn, dS5Err, sys.networkType);
        double mtTrafficUah = EngineCostModel.computeTrafficUah(dMtBytes, dMtConn, dMtErr + dEngMiss, sys.networkType);
        long unattributedErr = Math.max(0L, dEngErr - dS5Err - dMtErr);
        if (unattributedErr > 0) {
            double extraErrUah = EngineCostModel.computeTrafficUah(0L, 0L, unattributedErr, sys.networkType);
            if (mtSelected) {
                mtTrafficUah += extraErrUah;
            } else {
                s5TrafficUah += extraErrUah;
            }
        }

        double s5IdleUah = 0.0;
        double mtIdleUah = 0.0;
        if (clampedTotalMs > 0 && (s5ListenerUp || mtListenerUp) && (currentAppForeground || processActuallyRan)) {
            long eligibleOffMs = processActuallyRan ? Math.min(dScreenOffMs, Math.max(dPushWlOff, dAppCpuMs * 10L) + 10_000L) : 0L;
            long eligibleOnMs = currentAppForeground ? dScreenOnMs : (processActuallyRan ? Math.min(dScreenOnMs, 15_000L) : 0L);
            double effHours = (eligibleOnMs + eligibleOffMs * 0.35) / 3_600_000.0;
            double cellFactor = sys.networkType == NET_CELLULAR ? 1.25 : 1.0;
            double extraFeatureMa = (MirrlyConfig.flowsealPerDcEnabled ? 0.14 : 0.0)
                    + (MirrlyConfig.tlsEnabled ? 0.06 : 0.0);
            if (s5ListenerUp) {
                boolean s5ActiveNow = s5Selected || ec.socks5ActiveConn > 0 || dS5Bytes > 0 || dS5Conn > 0;
                double s5Ma = (s5ActiveNow ? (0.38 + extraFeatureMa) : 0.08) + ec.socks5WarmReady * 0.04;
                s5IdleUah = effHours * s5Ma * cellFactor * 1000.0;
            }
            if (mtListenerUp) {
                boolean mtActiveNow = mtSelected || ec.mtprotoActiveConn > 0 || dMtBytes > 0 || dMtConn > 0;
                double mtMa = (mtActiveNow ? (0.45 + extraFeatureMa) : 0.10) + ec.mtprotoWarmReady * 0.05;
                mtIdleUah = effHours * mtMa * cellFactor * 1000.0;
            }
        }

        double engineCpuUah = (cpu.engineCpuMs / 3600.0) * cpuDynMa;
        double s5Base = s5TrafficUah + s5IdleUah;
        double mtBase = mtTrafficUah + mtIdleUah;
        double baseSum = s5Base + mtBase;
        double s5Weight;
        if (baseSum > 0.0001) {
            s5Weight = s5Base / baseSum;
        } else if (mtSelected && !s5Selected) {
            s5Weight = s5ListenerUp ? 0.18 : 0.0;
        } else if (s5Selected && !mtSelected) {
            s5Weight = mtListenerUp ? 0.82 : 1.0;
        } else {
            s5Weight = 0.5;
        }

        // --- MODULE 1: Background Notifications Service (NotificationsService) ---
        double pushUah = 0.0;
        boolean pushServiceEnabled = true;
        boolean pushConnEnabled = true;
        try {
            SharedPreferences notifPrefs = MessagesController.getGlobalNotificationsSettings();
            pushServiceEnabled = notifPrefs.getBoolean("pushService", true);
            pushConnEnabled = notifPrefs.getBoolean("pushConnection", true);
        } catch (Throwable ignore) {
        }
        pushUah += (dPushWlOff / 3600.0) * Math.max(55.0, cpuDynMa * 0.45); // AP SoC awake rail during offscreen WakeLock
        pushUah += (dPushWlOn / 3600.0) * 10.0;
        pushUah += dPushWakeOff * 18.0 * radioMul * (1.0 + 0.18 * Math.max(0L, pushAccounts - 1L));
        pushUah += dPushWakeOn * 5.0 * radioMul;
        if ((pushServiceEnabled || pushConnEnabled) && clampedTotalMs > 0 && (processActuallyRan || currentAppForeground)) {
            boolean fgService = pushServiceEnabled && MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_FOREGROUND;
            double keepMa = fgService ? (pushConnEnabled ? 0.34 : 0.20) : (pushConnEnabled ? 0.16 : 0.0);
            int effMin = MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes();
            double freqFactor = effMin <= 3 ? 1.0 : (effMin <= 10 ? 0.62 : 0.42);
            double dozeFactor = sys.ignoringBatteryOptimizations ? 1.10 : 0.55;
            long offBudgetMs = fgService ? dScreenOffMs : Math.min(dScreenOffMs, Math.max(dPushWlOff, dAppCpuMs * 12L));
            pushUah += (offBudgetMs / 3_600_000.0) * keepMa * 1000.0 * freqFactor * dozeFactor * (sys.networkType == NET_CELLULAR ? 1.3 : 1.0);
            if (currentAppForeground && dScreenOnMs > 0) {
                pushUah += (dScreenOnMs / 3_600_000.0) * (keepMa * 0.20) * 1000.0;
            }
        }

        // --- MODULE 2: Glass & Liquid Glass ---
        double glassCpuUah = (dGlassWorkNs / 3_600_000_000.0) * cpuDynMa;
        double glassGpuUah = 0.0;
        final double gpuLoadFactor = org.telegram.utils.glass.GlassPowerController.getTelemetryGpuLoadFactor();
        if ((dGlassRebuilds > 0 || dGlassCaptures > 0) && MirrlyConfig.isGlassBlurEnabled()) {
            float blurScale = MirrlyConfig.getGlassBlurScale();
            float refractScale = MirrlyConfig.getGlassRefractScale();
            double avgVisible = dGlassRebuilds > 0
                    ? Math.max(1.0, Math.min(6.0, (double) dGlassVisibleSum / (double) dGlassRebuilds))
                    : 1.0;
            double perCaptureBlurUah = 0.045 * (0.70 + 0.30 * blurScale) * (0.75 + 0.20 * avgVisible) * gpuLoadFactor * gpuDynMult;
            long lightRebuilds = Math.max(0L, dGlassRebuilds - dGlassCaptures);
            glassGpuUah += dGlassCaptures * perCaptureBlurUah + lightRebuilds * (0.004 * gpuLoadFactor * gpuDynMult);
            if (dGlassLiquidFrames > 0) {
                glassGpuUah += dGlassLiquidFrames * (0.018 * (0.60 + 0.40 * refractScale) * gpuLoadFactor * gpuDynMult);
            }
            if (dGlassEverywhereFrames > 0) {
                glassGpuUah += dGlassEverywhereFrames * (0.008 * gpuLoadFactor * gpuDynMult);
            }
        }
        if (cpu.renderThreadCpuMs > 0 && dGlassCaptures > 0 && MirrlyConfig.isGlassBlurEnabled()) {
            double maxShare = MirrlyConfig.isGlassLiquidEnabled()
                    ? (MirrlyConfig.isLiquidGlassEverywhere() ? 0.04 : 0.025)
                    : 0.015;
            double activeSec = Math.max(1.0, (dScreenOnMs > 0 ? dScreenOnMs : clampedTotalMs) / 1000.0);
            double density = Math.min(1.0, dGlassCaptures / (activeSec * 24.0));
            double renderShare = maxShare * density * gpuLoadFactor;
            glassGpuUah += (cpu.renderThreadCpuMs * renderShare / 3600.0) * (cpuDynMa * 0.80) * gpuDynMult;
        }

        // --- MODULE 3: Vault & Deleted Interceptors ---
        double vaultCpuUah = (dVaultWorkNs / 3_600_000_000.0) * cpuDynMa;
        double vaultIoUah = dVaultOps * 1.8;
        if (dVaultBytes > 0) {
            vaultIoUah += (dVaultBytes / (1024.0 * 1024.0)) * 8.0;
        }
        boolean anyVaultActive = MirrlyConfig.isSaveDeletedMessages()
                || MirrlyConfig.isSaveDeletedChats()
                || MirrlyConfig.saveEditHistory;
        if (anyVaultActive && dScreenOnMs > 0 && currentAppForeground) {
            double hookMa = (MirrlyConfig.isSaveDeletedMessages() ? 0.04 : 0.0)
                    + (MirrlyConfig.isSaveDeletedChats() ? 0.03 : 0.0)
                    + (MirrlyConfig.saveEditHistory ? 0.02 : 0.0);
            vaultIoUah += (dScreenOnMs / 3_600_000.0) * hookMa * 1000.0;
        }

        // --- MODULE 4: Translator & STT ---
        double translatorCpuUah = ((cpu.translatorCpuMs + cpu.sttCpuMs) / 3600.0) * cpuDynMa;
        double translatorNetUah = dTrOps * 18.0 * radioMul + dSttOps * 110.0;
        if (dTrBytes + dSttBytes > 0) {
            translatorNetUah += ((dTrBytes + dSttBytes) / (1024.0 * 1024.0)) * perMbUah;
        }

        // --- MODULE 5: Haptics, In-Chat Audio & Interface Customizations ---
        double interfaceUah = (dHapticMs / 3600.0) * 150.0;
        interfaceUah += dChatSounds * 9.0;
        if (dScreenOnMs > 0 && currentAppForeground && MirrlyConfig.isShowOwnChatTagEnabled()) {
            interfaceUah += (dScreenOnMs / 3_600_000.0) * 0.05 * 1000.0;
        }

        // Do not fabricate synthetic savings from hardcoded constants.
        double savedUah = 0.0;

        // 5b. Decompose raw components & run online hardware auto-calibration on pure discharging windows
        double[] rawCompUah = new double[MirrlyPowerCalibrator.COMP_COUNT];
        rawCompUah[MirrlyPowerCalibrator.COMP_CPU] = engineCpuUah + glassCpuUah + vaultCpuUah + translatorCpuUah;
        rawCompUah[MirrlyPowerCalibrator.COMP_GPU_GLASS] = glassGpuUah;
        double totalNetTrafficUah = s5TrafficUah + mtTrafficUah + translatorNetUah;
        if (sys.networkType == NET_CELLULAR) {
            rawCompUah[MirrlyPowerCalibrator.COMP_NET_CELL] = totalNetTrafficUah;
        } else {
            rawCompUah[MirrlyPowerCalibrator.COMP_NET_WIFI] = totalNetTrafficUah;
        }
        rawCompUah[MirrlyPowerCalibrator.COMP_BG_PUSH] = pushUah + s5IdleUah + mtIdleUah + vaultIoUah + interfaceUah;

        if (!sys.isCharging && !prevCharging && !excludeChargingSample && clampedTotalMs >= 20_000L && observedDeviceDrainUah >= 500L) {
            MirrlyPowerCalibrator.observeDischargingWindow(
                    clampedTotalMs,
                    dScreenOnMs,
                    dScreenOffMs,
                    currentAppForeground,
                    observedDeviceDrainUah,
                    rawCompUah
            );
        }

        // Apply learned hardware weights in Auto-Calibrated mode
        boolean autoCalMode = MirrlyConfig.getPowerCalibrationMode() == MirrlyConfig.POWER_CALIBRATION_OEM_COULOMB;
        MirrlyPowerCalibrator.CalibrationSnapshot calSnap = autoCalMode ? MirrlyPowerCalibrator.getSnapshot() : null;
        double wCpu = calSnap != null ? calSnap.wCpu : 1.0;
        double wGpu = calSnap != null ? calSnap.wGpuGlass : 1.0;
        double wNet = calSnap != null
                ? (sys.networkType == NET_CELLULAR ? calSnap.wNetCell : calSnap.wNetWifi)
                : 1.0;
        double wBg = calSnap != null ? calSnap.wBgPush : 1.0;

        double socks5UahRaw = s5TrafficUah * wNet + s5IdleUah * wBg + engineCpuUah * s5Weight * wCpu;
        double mtprotoUahRaw = mtTrafficUah * wNet + mtIdleUah * wBg + engineCpuUah * (1.0 - s5Weight) * wCpu;
        double engineUah = socks5UahRaw + mtprotoUahRaw;
        double calPushUah = pushUah * wBg;
        double glassUah = glassCpuUah * wCpu + glassGpuUah * wGpu;
        double vaultUah = vaultCpuUah * wCpu + vaultIoUah * wBg;
        double translatorUah = translatorCpuUah * wCpu + translatorNetUah * wNet;
        double calInterfaceUah = interfaceUah * wBg;

        long[] modUahLong = new long[MODULE_COUNT];
        long socks5UahLong;
        long mtprotoUahLong;
        long savedUahLong;
        long savedOledUahLong = 0L;
        long screenOnUah = 0L;
        long screenOffUah = 0L;
        int mirrlyAvgMw = 0;

        // 6. Physical Calibration Ceiling Guard against real battery coulomb/level delta in discharging ticks
        double[] modUah = new double[]{engineUah, calPushUah, glassUah, vaultUah, translatorUah, calInterfaceUah};
        double rawSum = 0.0;
        for (double v : modUah) {
            rawSum += v;
        }
        long tickRealCeil = !excludeChargingSample
                ? (observedDeviceDrainUah >= 500L ? observedDeviceDrainUah : observedLevelDrainUah)
                : 0L;
        double clampFactor = 1.0;
        if (autoCalMode && tickRealCeil >= 1_000L && rawSum > tickRealCeil * 0.65) {
            clampFactor = (tickRealCeil * 0.65) / rawSum;
            for (int i = 0; i < MODULE_COUNT; i++) {
                modUah[i] *= clampFactor;
            }
        }

        for (int i = 0; i < MODULE_COUNT; i++) {
            modUahLong[i] = Math.max(0L, Math.round(modUah[i]));
        }
        socks5UahLong = Math.max(0L, Math.min(modUahLong[MODULE_ENGINE], Math.round(socks5UahRaw * clampFactor)));
        mtprotoUahLong = Math.max(0L, modUahLong[MODULE_ENGINE] - socks5UahLong);
        savedUahLong = Math.max(0L, Math.round(savedUah));

        long mirrlyTotalLong = 0L;
        for (long v : modUahLong) {
            mirrlyTotalLong += v;
        }
        if (clampedTotalMs > 0 && mirrlyTotalLong > 0) {
            long explicitOff = Math.min(modUahLong[MODULE_PUSH], Math.round(((dPushWlOff / 3600.0) * Math.max(55.0, cpuDynMa * 0.45) + dPushWakeOff * 18.0 * radioMul) * wBg));
            long remainder = Math.max(0L, mirrlyTotalLong - explicitOff);
            double onRatio = (double) dScreenOnMs / (double) clampedTotalMs;
            screenOnUah = Math.round(remainder * onRatio);
            screenOffUah = Math.max(0L, mirrlyTotalLong - screenOnUah);
        }
        if (clampedTotalMs >= 1_000L && mirrlyTotalLong > 0) {
            double hours = clampedTotalMs / 3_600_000.0;
            double avgMa = (mirrlyTotalLong / 1000.0) / hours;
            double volts = sys.getEffectiveEnergyVoltageMv() / 1000.0;
            mirrlyAvgMw = (int) Math.min(25_000L, Math.round(avgMa * volts));
        }

        // 7. Persist into Session bucket (1-min) and Hourly bucket (1-hour)
        long sessionBucketTs = (nowWall / SESSION_BUCKET_MS) * SESSION_BUCKET_MS;
        long hourBucketTs = (nowWall / HOUR_MS) * HOUR_MS;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowWall);
        int hourOfDay = cal.get(Calendar.HOUR_OF_DAY);

        upsertBucketLocked(
                ctx,
                TABLE_SESSION,
                sessionBucketTs,
                hourOfDay,
                sys,
                dScreenOnMs,
                dScreenOffMs,
                observedDeviceDrainUah,
                observedLevelDrainUah,
                dDischargingMs,
                dAppCpuMs,
                dUidNetBytes,
                dHwCurrentMa,
                dHwCurrentSamples,
                modUahLong,
                screenOnUah,
                screenOffUah,
                mirrlyAvgMw,
                savedUahLong,
                savedOledUahLong,
                dPushWakeOn + dPushWakeOff,
                dPushWlOn + dPushWlOff,
                dEngBytes,
                cpu.engineCpuMs,
                dEngErr + dEngMiss,
                socks5UahLong,
                mtprotoUahLong,
                dS5Bytes,
                dMtBytes,
                dS5Conn,
                dMtConn,
                dS5Err,
                dMtErr,
                dGlassRebuilds,
                dVaultOps,
                dVaultBytes,
                dTrOps,
                dSttOps,
                dHapticMs,
                dChatSounds
        );

        upsertBucketLocked(
                ctx,
                TABLE_HOURLY,
                hourBucketTs,
                hourOfDay,
                sys,
                dScreenOnMs,
                dScreenOffMs,
                observedDeviceDrainUah,
                observedLevelDrainUah,
                dDischargingMs,
                dAppCpuMs,
                dUidNetBytes,
                dHwCurrentMa,
                dHwCurrentSamples,
                modUahLong,
                screenOnUah,
                screenOffUah,
                mirrlyAvgMw,
                savedUahLong,
                savedOledUahLong,
                dPushWakeOn + dPushWakeOff,
                dPushWlOn + dPushWlOff,
                dEngBytes,
                cpu.engineCpuMs,
                dEngErr + dEngMiss,
                socks5UahLong,
                mtprotoUahLong,
                dS5Bytes,
                dMtBytes,
                dS5Conn,
                dMtConn,
                dS5Err,
                dMtErr,
                dGlassRebuilds,
                dVaultOps,
                dVaultBytes,
                dTrOps,
                dSttOps,
                dHapticMs,
                dChatSounds
        );

        if (nowWall - lastPruneWallMs > 30 * 60_000L) {
            lastPruneWallMs = nowWall;
            pruneOldBucketsLocked(ctx, nowWall);
        }
    }

    private static void drainAllAtomics() {
        ACC_PUSH_WAKEUPS_ON.set(0L);
        ACC_PUSH_WAKEUPS_OFF.set(0L);
        ACC_PUSH_WAKELOCK_MS_ON.set(0L);
        ACC_PUSH_WAKELOCK_MS_OFF.set(0L);
        ACC_GLASS_REBUILDS.set(0L);
        ACC_GLASS_CAPTURES.set(0L);
        ACC_GLASS_WORK_NS.set(0L);
        ACC_GLASS_LIQUID_FRAMES.set(0L);
        ACC_GLASS_EVERYWHERE_FRAMES.set(0L);
        ACC_GLASS_VISIBLE_SUM.set(0L);
        ACC_VAULT_OPS.set(0L);
        ACC_VAULT_BYTES.set(0L);
        ACC_VAULT_WORK_NS.set(0L);
        ACC_TRANSLATOR_OPS.set(0L);
        ACC_TRANSLATOR_BYTES.set(0L);
        ACC_STT_OPS.set(0L);
        ACC_STT_BYTES.set(0L);
        ACC_HAPTIC_PULSES.set(0L);
        ACC_HAPTIC_MS.set(0L);
        ACC_CHAT_SOUNDS.set(0L);
    }

    private static boolean readInteractiveState(@NonNull Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH ? pm.isInteractive() : pm.isScreenOn();
            }
        } catch (Throwable ignore) {
        }
        return ApplicationLoader.isScreenOn;
    }

    @NonNull
    private static MirrlyHardwareProfiler.HardwareProfile ensureHardwareProfileLoadedLocked(@NonNull Context ctx) {
        MirrlyHardwareProfiler.HardwareProfile p = hwProfile;
        if (p == null) {
            p = MirrlyHardwareProfiler.getOrLoadProfile(ctx);
            hwProfile = p;
        }
        return p;
    }

    private static int readAppStandbyBucketSafe(@NonNull Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return -1;
        }
        try {
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm != null) {
                return usm.getAppStandbyBucket();
            }
        } catch (Throwable ignore) {
        }
        return -1;
    }

    @NonNull
    private static SystemPowerSnapshot readSystemPowerSnapshot(@NonNull Context ctx, @Nullable Intent stickyOverride) {
        MirrlyHardwareProfiler.HardwareProfile prof = ensureHardwareProfileLoadedLocked(ctx);
        MirrlyPowerCalibrator.seedBaselineFromHardwareProfile(prof);
        Intent batteryIntent = stickyOverride;
        if (batteryIntent == null) {
            try {
                batteryIntent = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            } catch (Throwable ignore) {
            }
        }

        int level = -1;
        int voltageMv = 0;
        int tempTenthsC = 0;
        int status = BatteryManager.BATTERY_STATUS_UNKNOWN;
        int plugged = 0;
        int health = BatteryManager.BATTERY_HEALTH_UNKNOWN;

        if (batteryIntent != null) {
            int rawLevel = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (rawLevel >= 0 && scale > 0) {
                level = Math.max(0, Math.min(100, Math.round(rawLevel * 100f / scale)));
            }
            int rawVoltage = batteryIntent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
            if (rawVoltage > 100_000) {
                voltageMv = rawVoltage / 1000;
            } else if (rawVoltage > 0 && rawVoltage < 20) {
                voltageMv = rawVoltage * 1000;
            } else {
                voltageMv = Math.max(0, rawVoltage);
            }
            tempTenthsC = batteryIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            health = batteryIntent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN);
        }

        boolean isCharging = plugged != 0
                || status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;

        float currentNowMa = 0f;
        float currentAvgMa = 0f;
        long rawChargeCounterUah = -1L;
        long energyCounterNwh = -1L;

        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                if (level < 0) {
                    int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    if (cap >= 0 && cap <= 100) {
                        level = cap;
                    }
                }
                int rawNow = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                int rawAvg = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
                currentNowMa = normalizeCurrentMa(rawNow, isCharging);
                currentAvgMa = normalizeCurrentMa(rawAvg, isCharging);
                if (currentNowMa == 0f && currentAvgMa != 0f) {
                    currentNowMa = currentAvgMa;
                }
                long cc = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
                if (cc > 0 && cc != Long.MIN_VALUE && cc < 20_000_000L) {
                    rawChargeCounterUah = cc;
                }
                long ecProp = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER);
                if (ecProp > 0 && ecProp != Long.MIN_VALUE && ecProp < 200_000_000_000L) {
                    energyCounterNwh = ecProp;
                }
            }
        } catch (Throwable ignore) {
        }

        double designOrOemCap = prof.oemBatteryCapacityMah >= 1500.0 ? prof.oemBatteryCapacityMah : calibratedCapacityMah;
        MirrlyBatteryProfiler.BatteryHardwareInfo batInfo = MirrlyBatteryProfiler.inspect(
                batteryIntent,
                level,
                isCharging,
                voltageMv,
                currentNowMa,
                rawChargeCounterUah,
                energyCounterNwh,
                designOrOemCap
        );

        long chargeCounterUah = rawChargeCounterUah > 0 ? rawChargeCounterUah * batInfo.counterMultiplier : -1L;
        if (batInfo.estimatedFullMah >= 1500.0 && batInfo.estimatedFullMah <= 14_000.0 && !prof.oemProfileLoaded) {
            calibratedCapacityMah = batInfo.estimatedFullMah;
            detectedCapacitySource = CAP_SRC_COULOMB_FIT;
            try {
                MirrlyConfig.getPowerPrefs().edit()
                        .putFloat(PREF_CALIBRATED_CAP_MAH, (float) calibratedCapacityMah)
                        .apply();
            } catch (Throwable ignore) {
            }
        } else if (chargeCounterUah > 0 && !prof.oemProfileLoaded && level >= 20 && level <= 95) {
            double estMah = (chargeCounterUah / 1000.0) / (level / 100.0);
            if (estMah >= 1500.0 && estMah <= 14_000.0) {
                calibratedCapacityMah = calibratedCapacityMah * 0.85 + estMah * 0.15;
                detectedCapacitySource = CAP_SRC_COULOMB_FIT;
            }
        }

        int manualCap = MirrlyConfig.getPowerManualCapacityMah();
        double effectiveCapMah;
        int capSrc;
        if (manualCap >= 1500) {
            effectiveCapMah = manualCap;
            capSrc = CAP_SRC_MANUAL;
        } else if (prof.oemProfileLoaded && prof.oemBatteryCapacityMah >= 1500.0) {
            effectiveCapMah = prof.oemBatteryCapacityMah;
            capSrc = CAP_SRC_OEM_PROFILE;
        } else {
            effectiveCapMah = calibratedCapacityMah;
            capSrc = detectedCapacitySource;
        }

        int systemPowerMw = 0;
        if (currentNowMa != 0f) {
            float v = (batInfo.energyVoltageMv > 0 ? batInfo.energyVoltageMv : 3850) / 1000f;
            systemPowerMw = Math.round(Math.abs(currentNowMa) * v);
        }

        boolean powerSave = false;
        boolean ignoringOpt = false;
        boolean deviceIdle = false;
        boolean interactive = currentScreenOn;
        int thermalStatus = 0;
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    powerSave = pm.isPowerSaveMode();
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    ignoringOpt = pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
                    deviceIdle = pm.isDeviceIdleMode();
                }
                interactive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH ? pm.isInteractive() : pm.isScreenOn();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    thermalStatus = pm.getCurrentThermalStatus();
                }
            }
        } catch (Throwable ignore) {
        }

        MirrlyHardwareProfiler.LiveHardwareState hwState = MirrlyHardwareProfiler.sampleLiveState(ctx, prof, tempTenthsC, thermalStatus);
        MirrlyPowerCalibrator.CalibrationSnapshot calSnap = MirrlyPowerCalibrator.getSnapshot();

        int netType = readNetworkType(ctx);
        int standbyBucket = readAppStandbyBucketSafe(ctx);

        return new SystemPowerSnapshot(
                System.currentTimeMillis(),
                level,
                isCharging,
                plugged,
                status,
                health,
                voltageMv,
                tempTenthsC,
                currentNowMa,
                currentAvgMa,
                systemPowerMw,
                chargeCounterUah,
                energyCounterNwh,
                effectiveCapMah,
                prof.oemBatteryCapacityMah,
                capSrc,
                prof.oemProfileLoaded,
                standbyBucket,
                powerSave,
                ignoringOpt,
                deviceIdle,
                interactive,
                thermalStatus,
                netType,
                sessionAppCpuMs,
                sessionUidNetBytes,
                batInfo,
                prof,
                hwState,
                calSnap
        );
    }

    private static float normalizeCurrentMa(int rawValue, boolean isCharging) {
        if (rawValue == Integer.MIN_VALUE || rawValue == Integer.MAX_VALUE || rawValue == 0) {
            return 0f;
        }
        int abs = Math.abs(rawValue);
        float magMa = abs > 10_000 ? (abs / 1000f) : (float) abs;
        if (magMa > 15_000f) {
            return 0f;
        }
        return isCharging ? magMa : -magMa;
    }

    private static int readNetworkType(@NonNull Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return NET_NONE;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
                if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                        return NET_WIFI;
                    }
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        return NET_CELLULAR;
                    }
                }
            }
            NetworkInfo info = cm.getActiveNetworkInfo();
            if (info != null && info.isConnectedOrConnecting()) {
                if (info.getType() == ConnectivityManager.TYPE_WIFI || info.getType() == ConnectivityManager.TYPE_ETHERNET) {
                    return NET_WIFI;
                }
                if (info.getType() == ConnectivityManager.TYPE_MOBILE) {
                    return NET_CELLULAR;
                }
            }
        } catch (Throwable ignore) {
        }
        return NET_NONE;
    }

    // -------------------------------------------------------------------------
    // Real Linux /proc/self/task/*/stat Per-Thread CPU Reader
    // -------------------------------------------------------------------------

    private static final class ThreadCpuDelta {
        long engineCpuMs;
        long translatorCpuMs;
        long sttCpuMs;
        long renderThreadCpuMs;
        long totalAppCpuMs;
    }

    @NonNull
    private static ThreadCpuDelta readThreadCpuDeltasLocked() {
        ThreadCpuDelta delta = new ThreadCpuDelta();
        File taskDir = new File("/proc/self/task");
        File[] entries = taskDir.listFiles();
        if (entries == null || entries.length == 0) {
            return delta;
        }

        long tps = Math.max(1L, linuxClockTicksPerSec);
        LongSparseArray<Long> seen = new LongSparseArray<>(entries.length);

        for (File tidDir : entries) {
            long tid;
            try {
                tid = Long.parseLong(tidDir.getName());
            } catch (Throwable ignore) {
                continue;
            }
            File statFile = new File(tidDir, "stat");
            String line = readSmallProcFileLocked(statFile);
            if (line == null) {
                continue;
            }
            int lp = line.indexOf('(');
            int rp = line.lastIndexOf(')');
            if (lp < 0 || rp <= lp || rp + 2 >= line.length()) {
                continue;
            }
            String comm = line.substring(lp + 1, rp);
            long ticks = parseUtimeStimeTicks(line, rp + 2);
            if (ticks < 0) {
                continue;
            }

            seen.put(tid, ticks);
            Long prevTicks = PREV_THREAD_TICKS.get(tid);
            long dTicks = prevTicks != null && ticks >= prevTicks ? (ticks - prevTicks) : 0L;
            if (dTicks <= 0L) {
                continue;
            }
            long dMs = (dTicks * 1000L) / tps;
            delta.totalAppCpuMs += dMs;

            if (comm.startsWith("mirrly-rt")) {
                delta.engineCpuMs += dMs;
            } else if (comm.startsWith("MirrlyTranslat")) {
                delta.translatorCpuMs += dMs;
            } else if (comm.startsWith("MirrlyStt")) {
                delta.sttCpuMs += dMs;
            } else if ("RenderThread".equals(comm)) {
                delta.renderThreadCpuMs += dMs;
            }
        }

        PREV_THREAD_TICKS.clear();
        for (int i = 0; i < seen.size(); i++) {
            PREV_THREAD_TICKS.put(seen.keyAt(i), seen.valueAt(i));
        }
        return delta;
    }

    @Nullable
    private static String readSmallProcFileLocked(@NonNull File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            int n = fis.read(PROC_READ_BUF);
            if (n <= 0) {
                return null;
            }
            return new String(PROC_READ_BUF, 0, n);
        } catch (Throwable ignore) {
            return null;
        }
    }

    /**
     * Parses utime (index 11 after ") ") and stime (index 12 after ") ") without regex or String.split allocations.
     */
    private static long parseUtimeStimeTicks(@NonNull String line, int startIdx) {
        int len = line.length();
        int field = 0;
        int i = startIdx;
        long utime = -1L;
        long stime = -1L;
        while (i < len && field <= 12) {
            while (i < len && line.charAt(i) == ' ') {
                i++;
            }
            int tokenStart = i;
            while (i < len && line.charAt(i) != ' ' && line.charAt(i) != '\n') {
                i++;
            }
            if (field == 11) {
                utime = parsePositiveLong(line, tokenStart, i);
            } else if (field == 12) {
                stime = parsePositiveLong(line, tokenStart, i);
                break;
            }
            field++;
        }
        if (utime < 0 || stime < 0) {
            return -1L;
        }
        return utime + stime;
    }

    private static long parsePositiveLong(@NonNull String s, int start, int end) {
        if (start >= end) {
            return -1L;
        }
        long val = 0L;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return -1L;
            }
            val = val * 10L + (c - '0');
        }
        return val;
    }

    private static final class EngineCounters {
        long bytesDown;
        long bytesUp;
        long totalConn;
        long activeConn;
        long badConn;
        long wsErrors;
        long poolHits;
        long poolMisses;
        long uptimeSecs;
        boolean socks5Running;
        boolean mtprotoRunning;
        int socks5Port;
        int mtprotoPort;
        long socks5BytesDown;
        long socks5BytesUp;
        long socks5TotalConn;
        long socks5ActiveConn;
        long socks5Errors;
        long socks5FastpathHits;
        long socks5Cooldown429;
        int socks5WarmReady;
        int socks5WarmTarget;
        long mtprotoBytesDown;
        long mtprotoBytesUp;
        long mtprotoTotalConn;
        long mtprotoActiveConn;
        long mtprotoErrors;
        long mtprotoCooldown429;
        int mtprotoWarmReady;
        int mtprotoWarmTarget;
    }

    @NonNull
    private static EngineCounters readEngineCounters() {
        EngineCounters out = new EngineCounters();
        if (!MirrlyEngineController.isLibraryLoaded()) {
            return out;
        }
        try {
            String raw = MirrlyEngineController.getStatsJson();
            if (raw != null && raw.length() > 2) {
                JSONObject obj = new JSONObject(raw);
                out.bytesDown = Math.max(0L, obj.optLong("bytes_down", 0L));
                out.bytesUp = Math.max(0L, obj.optLong("bytes_up", 0L));
                out.totalConn = Math.max(0L, obj.optLong("connections_total", 0L));
                out.activeConn = Math.max(0L, obj.optLong("connections_active", 0L));
                out.badConn = Math.max(0L, obj.optLong("connections_bad", 0L));
                out.wsErrors = Math.max(0L, obj.optLong("ws_errors", 0L));
                out.poolHits = Math.max(0L, obj.optLong("pool_hits", 0L));
                out.poolMisses = Math.max(0L, obj.optLong("pool_misses", 0L));
                out.uptimeSecs = Math.max(0L, obj.optLong("uptime_secs", 0L));
                out.socks5Running = obj.optBoolean("socks5_running", false);
                out.mtprotoRunning = obj.optBoolean("mtproto_running", false);
                out.socks5Port = obj.optInt("socks5_port", MirrlyConfig.effectiveSocks5Port);
                out.mtprotoPort = obj.optInt("mtproto_port", MirrlyConfig.effectiveMtprotoPort);
                out.socks5BytesDown = Math.max(0L, obj.optLong("socks5_bytes_down", 0L));
                out.socks5BytesUp = Math.max(0L, obj.optLong("socks5_bytes_up", 0L));
                out.socks5TotalConn = Math.max(0L, obj.optLong("socks5_connections_total", 0L));
                out.socks5ActiveConn = Math.max(0L, obj.optLong("socks5_connections_active", 0L));
                out.socks5Errors = Math.max(0L, obj.optLong("socks5_errors", 0L));
                out.socks5FastpathHits = Math.max(0L, obj.optLong("socks5_fastpath_hits", 0L));
                out.socks5Cooldown429 = Math.max(0L, obj.optLong("socks5_429_hits", 0L));
                out.socks5WarmReady = Math.max(0, obj.optInt("socks5_warm_ready", 0));
                out.socks5WarmTarget = Math.max(0, obj.optInt("socks5_warm_target", 0));
                out.mtprotoBytesDown = Math.max(0L, obj.optLong("mtproto_bytes_down", 0L));
                out.mtprotoBytesUp = Math.max(0L, obj.optLong("mtproto_bytes_up", 0L));
                out.mtprotoTotalConn = Math.max(0L, obj.optLong("mtproto_connections_total", 0L));
                out.mtprotoActiveConn = Math.max(0L, obj.optLong("mtproto_connections_active", 0L));
                out.mtprotoErrors = Math.max(0L, obj.optLong("mtproto_errors", 0L));
                out.mtprotoCooldown429 = Math.max(0L, obj.optLong("mtproto_429_hits", 0L));
                out.mtprotoWarmReady = Math.max(0, obj.optInt("mtproto_warm_ready", 0));
                out.mtprotoWarmTarget = Math.max(0, obj.optInt("mtproto_warm_target", 0));
            }
        } catch (Throwable ignore) {
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // SQLite WAL Persistence (mirrly_power_stats.db)
    // -------------------------------------------------------------------------

    private static final class PowerDbHelper extends SQLiteOpenHelper {
        PowerDbHelper(Context context) {
            super(context, DB_NAME, null, DB_VERSION);
            setWriteAheadLoggingEnabled(true);
        }

        private static String createTableSql(String name) {
            return "CREATE TABLE IF NOT EXISTS " + name + " ("
                    + "bucket_ts INTEGER PRIMARY KEY,"
                    + "hour_of_day INTEGER NOT NULL DEFAULT 0,"
                    + "batt_level INTEGER NOT NULL DEFAULT -1,"
                    + "temp_tenths INTEGER NOT NULL DEFAULT 0,"
                    + "mirrly_mw_sum INTEGER NOT NULL DEFAULT 0,"
                    + "sample_count INTEGER NOT NULL DEFAULT 0,"
                    + "screen_on_ms INTEGER NOT NULL DEFAULT 0,"
                    + "screen_off_ms INTEGER NOT NULL DEFAULT 0,"
                    + "device_drain_uah INTEGER NOT NULL DEFAULT 0,"
                    + "m0_uah INTEGER NOT NULL DEFAULT 0,"
                    + "m1_uah INTEGER NOT NULL DEFAULT 0,"
                    + "m2_uah INTEGER NOT NULL DEFAULT 0,"
                    + "m3_uah INTEGER NOT NULL DEFAULT 0,"
                    + "m4_uah INTEGER NOT NULL DEFAULT 0,"
                    + "m5_uah INTEGER NOT NULL DEFAULT 0,"
                    + "screen_on_uah INTEGER NOT NULL DEFAULT 0,"
                    + "screen_off_uah INTEGER NOT NULL DEFAULT 0,"
                    + "saved_uah INTEGER NOT NULL DEFAULT 0,"
                    + "saved_oled_uah INTEGER NOT NULL DEFAULT 0,"
                    + "push_wakeups INTEGER NOT NULL DEFAULT 0,"
                    + "push_wakelock_ms INTEGER NOT NULL DEFAULT 0,"
                    + "engine_bytes INTEGER NOT NULL DEFAULT 0,"
                    + "engine_cpu_ms INTEGER NOT NULL DEFAULT 0,"
                    + "engine_reconn INTEGER NOT NULL DEFAULT 0,"
                    + "socks5_uah INTEGER NOT NULL DEFAULT 0,"
                    + "mtproto_uah INTEGER NOT NULL DEFAULT 0,"
                    + "socks5_bytes INTEGER NOT NULL DEFAULT 0,"
                    + "mtproto_bytes INTEGER NOT NULL DEFAULT 0,"
                    + "socks5_conns INTEGER NOT NULL DEFAULT 0,"
                    + "mtproto_conns INTEGER NOT NULL DEFAULT 0,"
                    + "socks5_errors INTEGER NOT NULL DEFAULT 0,"
                    + "mtproto_errors INTEGER NOT NULL DEFAULT 0,"
                    + "glass_rebuilds INTEGER NOT NULL DEFAULT 0,"
                    + "vault_ops INTEGER NOT NULL DEFAULT 0,"
                    + "vault_bytes INTEGER NOT NULL DEFAULT 0,"
                    + "tr_ops INTEGER NOT NULL DEFAULT 0,"
                    + "stt_ops INTEGER NOT NULL DEFAULT 0,"
                    + "haptic_ms INTEGER NOT NULL DEFAULT 0,"
                    + "sound_ops INTEGER NOT NULL DEFAULT 0,"
                    + "level_drain_uah INTEGER NOT NULL DEFAULT 0,"
                    + "discharging_ms INTEGER NOT NULL DEFAULT 0,"
                    + "process_cpu_ms INTEGER NOT NULL DEFAULT 0,"
                    + "uid_net_bytes INTEGER NOT NULL DEFAULT 0,"
                    + "hw_curr_ma_sum INTEGER NOT NULL DEFAULT 0,"
                    + "hw_curr_samples INTEGER NOT NULL DEFAULT 0"
                    + ")";
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL(createTableSql(TABLE_HOURLY));
            db.execSQL(createTableSql(TABLE_SESSION));
        }

        private static void addColumnSafe(SQLiteDatabase db, String table, String colDef) {
            try {
                db.execSQL("ALTER TABLE " + table + " ADD COLUMN " + colDef);
            } catch (Throwable ignore) {
            }
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            String[] tables = new String[]{TABLE_HOURLY, TABLE_SESSION};
            if (oldVersion < 2) {
                String[] newCols = new String[]{
                        "saved_oled_uah INTEGER NOT NULL DEFAULT 0",
                        "socks5_uah INTEGER NOT NULL DEFAULT 0",
                        "mtproto_uah INTEGER NOT NULL DEFAULT 0",
                        "socks5_bytes INTEGER NOT NULL DEFAULT 0",
                        "mtproto_bytes INTEGER NOT NULL DEFAULT 0",
                        "socks5_conns INTEGER NOT NULL DEFAULT 0",
                        "mtproto_conns INTEGER NOT NULL DEFAULT 0",
                        "socks5_errors INTEGER NOT NULL DEFAULT 0",
                        "mtproto_errors INTEGER NOT NULL DEFAULT 0"
                };
                for (String t : tables) {
                    for (String col : newCols) {
                        addColumnSafe(db, t, col);
                    }
                }
            }
            if (oldVersion < 3) {
                String[] v3Cols = new String[]{
                        "level_drain_uah INTEGER NOT NULL DEFAULT 0",
                        "discharging_ms INTEGER NOT NULL DEFAULT 0",
                        "process_cpu_ms INTEGER NOT NULL DEFAULT 0",
                        "uid_net_bytes INTEGER NOT NULL DEFAULT 0",
                        "hw_curr_ma_sum INTEGER NOT NULL DEFAULT 0",
                        "hw_curr_samples INTEGER NOT NULL DEFAULT 0"
                };
                for (String t : tables) {
                    for (String col : v3Cols) {
                        addColumnSafe(db, t, col);
                    }
                }
            }
            if (oldVersion < 4) {
                // Purge legacy inflated buckets recorded before net drain tracking and local-socket fix.
                for (String t : tables) {
                    try {
                        db.delete(t, null, null);
                    } catch (Throwable ignore) {
                    }
                }
            }
        }
    }

    @Nullable
    private static SQLiteDatabase getDbLocked(@NonNull Context ctx) {
        try {
            if (dbHelper == null) {
                dbHelper = new PowerDbHelper(ctx.getApplicationContext());
            }
            return dbHelper.getWritableDatabase();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static void upsertBucketLocked(
            @NonNull Context ctx,
            @NonNull String table,
            long bucketTs,
            int hourOfDay,
            @NonNull SystemPowerSnapshot sys,
            long screenOnMs,
            long screenOffMs,
            long deviceDrainUah,
            long levelDrainUah,
            long dischargingMs,
            long processCpuMs,
            long uidNetBytes,
            int hwCurrMa,
            int hwCurrSamples,
            @NonNull long[] modUah,
            long screenOnUah,
            long screenOffUah,
            int mirrlyAvgMw,
            long savedUah,
            long savedOledUah,
            long pushWakeups,
            long pushWakeLockMs,
            long engineBytes,
            long engineCpuMs,
            long engineReconn,
            long socks5Uah,
            long mtprotoUah,
            long socks5Bytes,
            long mtprotoBytes,
            long socks5Conns,
            long mtprotoConns,
            long socks5Errors,
            long mtprotoErrors,
            long glassRebuilds,
            long vaultOps,
            long vaultBytes,
            long trOps,
            long sttOps,
            long hapticMs,
            long soundOps
    ) {
        synchronized (DB_LOCK) {
            SQLiteDatabase db = getDbLocked(ctx);
            if (db == null) {
                return;
            }
            try {
                // Ensure row exists, then accumulate deltas atomically
                ContentValues init = new ContentValues();
                init.put("bucket_ts", bucketTs);
                init.put("hour_of_day", hourOfDay);
                init.put("batt_level", sys.batteryLevel);
                init.put("temp_tenths", sys.tempTenthsC);
                db.insertWithOnConflict(table, null, init, SQLiteDatabase.CONFLICT_IGNORE);

                String sql = "UPDATE " + table + " SET "
                        + "batt_level = CASE WHEN ? >= 0 THEN ? ELSE batt_level END,"
                        + "temp_tenths = CASE WHEN ? > 0 THEN ? ELSE temp_tenths END,"
                        + "mirrly_mw_sum = mirrly_mw_sum + ?,"
                        + "sample_count = sample_count + 1,"
                        + "screen_on_ms = screen_on_ms + ?,"
                        + "screen_off_ms = screen_off_ms + ?,"
                        + "device_drain_uah = device_drain_uah + ?,"
                        + "level_drain_uah = level_drain_uah + ?,"
                        + "discharging_ms = discharging_ms + ?,"
                        + "process_cpu_ms = process_cpu_ms + ?,"
                        + "uid_net_bytes = uid_net_bytes + ?,"
                        + "hw_curr_ma_sum = hw_curr_ma_sum + ?,"
                        + "hw_curr_samples = hw_curr_samples + ?,"
                        + "m0_uah = m0_uah + ?,"
                        + "m1_uah = m1_uah + ?,"
                        + "m2_uah = m2_uah + ?,"
                        + "m3_uah = m3_uah + ?,"
                        + "m4_uah = m4_uah + ?,"
                        + "m5_uah = m5_uah + ?,"
                        + "screen_on_uah = screen_on_uah + ?,"
                        + "screen_off_uah = screen_off_uah + ?,"
                        + "saved_uah = saved_uah + ?,"
                        + "saved_oled_uah = saved_oled_uah + ?,"
                        + "push_wakeups = push_wakeups + ?,"
                        + "push_wakelock_ms = push_wakelock_ms + ?,"
                        + "engine_bytes = engine_bytes + ?,"
                        + "engine_cpu_ms = engine_cpu_ms + ?,"
                        + "engine_reconn = engine_reconn + ?,"
                        + "socks5_uah = socks5_uah + ?,"
                        + "mtproto_uah = mtproto_uah + ?,"
                        + "socks5_bytes = socks5_bytes + ?,"
                        + "mtproto_bytes = mtproto_bytes + ?,"
                        + "socks5_conns = socks5_conns + ?,"
                        + "mtproto_conns = mtproto_conns + ?,"
                        + "socks5_errors = socks5_errors + ?,"
                        + "mtproto_errors = mtproto_errors + ?,"
                        + "glass_rebuilds = glass_rebuilds + ?,"
                        + "vault_ops = vault_ops + ?,"
                        + "vault_bytes = vault_bytes + ?,"
                        + "tr_ops = tr_ops + ?,"
                        + "stt_ops = stt_ops + ?,"
                        + "haptic_ms = haptic_ms + ?,"
                        + "sound_ops = sound_ops + ? "
                        + "WHERE bucket_ts = ?";
                db.execSQL(sql, new Object[]{
                        sys.batteryLevel, sys.batteryLevel,
                        sys.tempTenthsC, sys.tempTenthsC,
                        mirrlyAvgMw,
                        screenOnMs,
                        screenOffMs,
                        deviceDrainUah,
                        levelDrainUah,
                        dischargingMs,
                        processCpuMs,
                        uidNetBytes,
                        hwCurrMa,
                        hwCurrSamples,
                        modUah[0], modUah[1], modUah[2], modUah[3], modUah[4], modUah[5],
                        screenOnUah,
                        screenOffUah,
                        savedUah,
                        savedOledUah,
                        pushWakeups,
                        pushWakeLockMs,
                        engineBytes,
                        engineCpuMs,
                        engineReconn,
                        socks5Uah,
                        mtprotoUah,
                        socks5Bytes,
                        mtprotoBytes,
                        socks5Conns,
                        mtprotoConns,
                        socks5Errors,
                        mtprotoErrors,
                        glassRebuilds,
                        vaultOps,
                        vaultBytes,
                        trOps,
                        sttOps,
                        hapticMs,
                        soundOps,
                        bucketTs
                });
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
    }

    private static void pruneOldBucketsLocked(@NonNull Context ctx, long nowWall) {
        synchronized (DB_LOCK) {
            SQLiteDatabase db = getDbLocked(ctx);
            if (db == null) {
                return;
            }
            try {
                long retentionWindow = MirrlyConfig.getPowerRetentionDays() * DAY_MS;
                db.delete(TABLE_HOURLY, "bucket_ts < ?", new String[]{String.valueOf(nowWall - retentionWindow - DAY_MS)});
                db.delete(TABLE_SESSION, "bucket_ts < ?", new String[]{String.valueOf(nowWall - 6 * HOUR_MS)});
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Report & Native Telegram Chart Payload Builder
    // -------------------------------------------------------------------------

    private static final class BucketRow {
        long bucketTs;
        int hourOfDay;
        int battLevel;
        int avgMirrlyMw;
        long screenOnMs;
        long screenOffMs;
        long deviceDrainUah;
        long levelDrainUah;
        long dischargingMs;
        long processCpuMs;
        long uidNetBytes;
        long hwCurrMaSum;
        long hwCurrSamples;
        final long[] modUah = new long[MODULE_COUNT];
        long screenOnUah;
        long screenOffUah;
        long savedUah;
        long savedOledUah;
        long pushWakeups;
        long pushWakeLockMs;
        long engineBytes;
        long engineCpuMs;
        long engineReconn;
        long socks5Uah;
        long mtprotoUah;
        long socks5Bytes;
        long mtprotoBytes;
        long socks5Conns;
        long mtprotoConns;
        long socks5Errors;
        long mtprotoErrors;
        long glassRebuilds;
        long vaultOps;
        long vaultBytes;
        long trOps;
        long sttOps;
        long hapticMs;
        long soundOps;

        long totalMirrlyUah() {
            return modUah[0] + modUah[1] + modUah[2] + modUah[3] + modUah[4] + modUah[5];
        }
    }

    @NonNull
    private static List<BucketRow> queryBucketsLocked(@NonNull Context ctx, @NonNull String table, long fromTs, long toTs) {
        ArrayList<BucketRow> result = new ArrayList<>();
        synchronized (DB_LOCK) {
            SQLiteDatabase db = getDbLocked(ctx);
            if (db == null) {
                return result;
            }
            String sql = "SELECT bucket_ts,hour_of_day,batt_level,mirrly_mw_sum,sample_count,"
                    + "screen_on_ms,screen_off_ms,device_drain_uah,"
                    + "m0_uah,m1_uah,m2_uah,m3_uah,m4_uah,m5_uah,"
                    + "screen_on_uah,screen_off_uah,saved_uah,saved_oled_uah,"
                    + "push_wakeups,push_wakelock_ms,engine_bytes,engine_cpu_ms,engine_reconn,"
                    + "socks5_uah,mtproto_uah,socks5_bytes,mtproto_bytes,socks5_conns,mtproto_conns,socks5_errors,mtproto_errors,"
                    + "glass_rebuilds,vault_ops,vault_bytes,tr_ops,stt_ops,haptic_ms,sound_ops,"
                    + "level_drain_uah,discharging_ms,process_cpu_ms,uid_net_bytes,hw_curr_ma_sum,hw_curr_samples "
                    + "FROM " + table + " WHERE bucket_ts >= ? AND bucket_ts <= ? ORDER BY bucket_ts ASC";
            try (Cursor c = db.rawQuery(sql, new String[]{String.valueOf(fromTs), String.valueOf(toTs)})) {
                while (c.moveToNext()) {
                    BucketRow r = new BucketRow();
                    r.bucketTs = c.getLong(0);
                    r.hourOfDay = c.getInt(1);
                    r.battLevel = c.getInt(2);
                    long mwSum = c.getLong(3);
                    long sc = Math.max(1L, c.getLong(4));
                    r.avgMirrlyMw = (int) Math.round((double) mwSum / (double) sc);
                    r.screenOnMs = c.getLong(5);
                    r.screenOffMs = c.getLong(6);
                    r.deviceDrainUah = c.getLong(7);
                    for (int i = 0; i < MODULE_COUNT; i++) {
                        r.modUah[i] = c.getLong(8 + i);
                    }
                    r.screenOnUah = c.getLong(14);
                    r.screenOffUah = c.getLong(15);
                    r.savedUah = c.getLong(16);
                    r.savedOledUah = c.getLong(17);
                    r.pushWakeups = c.getLong(18);
                    r.pushWakeLockMs = c.getLong(19);
                    r.engineBytes = c.getLong(20);
                    r.engineCpuMs = c.getLong(21);
                    r.engineReconn = c.getLong(22);
                    r.socks5Uah = c.getLong(23);
                    r.mtprotoUah = c.getLong(24);
                    r.socks5Bytes = c.getLong(25);
                    r.mtprotoBytes = c.getLong(26);
                    r.socks5Conns = c.getLong(27);
                    r.mtprotoConns = c.getLong(28);
                    r.socks5Errors = c.getLong(29);
                    r.mtprotoErrors = c.getLong(30);
                    r.glassRebuilds = c.getLong(31);
                    r.vaultOps = c.getLong(32);
                    r.vaultBytes = c.getLong(33);
                    r.trOps = c.getLong(34);
                    r.sttOps = c.getLong(35);
                    r.hapticMs = c.getLong(36);
                    r.soundOps = c.getLong(37);
                    r.levelDrainUah = c.getLong(38);
                    r.dischargingMs = c.getLong(39);
                    r.processCpuMs = c.getLong(40);
                    r.uidNetBytes = c.getLong(41);
                    r.hwCurrMaSum = c.getLong(42);
                    r.hwCurrSamples = c.getLong(43);
                    result.add(r);
                }
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
        return result;
    }

    @NonNull
    private static PowerReport buildReportLocked(@NonNull Context ctx, int period) {
        long nowWall = System.currentTimeMillis();
        SystemPowerSnapshot sys = latestSystemSnapshot;
        double capUah = Math.max(1_500_000.0, sys.effectiveCapacityMah * 1000.0);

        long windowStart;
        long prevWindowStart;
        long prevWindowEnd;
        String table;
        long stepMs;

        if (period == PERIOD_SESSION) {
            windowStart = Math.max(sessionStartWallMs - SESSION_BUCKET_MS, nowWall - 6 * HOUR_MS);
            long span = Math.max(SESSION_BUCKET_MS * 2L, nowWall - windowStart);
            prevWindowStart = windowStart - span;
            prevWindowEnd = windowStart - 1L;
            table = TABLE_SESSION;
            stepMs = SESSION_BUCKET_MS;
        } else if (period == PERIOD_7D) {
            windowStart = nowWall - RETENTION_MS;
            prevWindowStart = windowStart - RETENTION_MS;
            prevWindowEnd = windowStart - 1L;
            table = TABLE_HOURLY;
            stepMs = DAY_MS;
        } else {
            period = PERIOD_24H;
            windowStart = nowWall - DAY_MS;
            prevWindowStart = windowStart - DAY_MS;
            prevWindowEnd = windowStart - 1L;
            table = TABLE_HOURLY;
            stepMs = HOUR_MS;
        }

        List<BucketRow> rows = queryBucketsLocked(ctx, table, windowStart, nowWall + stepMs);
        List<BucketRow> prevRows = queryBucketsLocked(ctx, table, prevWindowStart, prevWindowEnd);
        List<BucketRow> hourlyAll7d = period == PERIOD_7D
                ? rows
                : queryBucketsLocked(ctx, TABLE_HOURLY, nowWall - RETENTION_MS, nowWall + HOUR_MS);

        long[] modUah = new long[MODULE_COUNT];
        long totalUah = 0L;
        long totalSavedUah = 0L;
        long totalCoulombDrainUah = 0L;
        long totalLevelDrainUah = 0L;
        long totalDischargingMs = 0L;
        long totalAppCpuMs = 0L;
        long totalUidNetBytes = 0L;
        long hwCurrSum = 0L;
        long hwCurrSamples = 0L;
        long totalScreenOnMs = 0L;
        long totalScreenOffMs = 0L;
        long totalPushWakeups = 0L;
        long totalPushWlMs = 0L;
        long totalEngBytes = 0L;
        long totalEngCpuMs = 0L;
        long totalEngReconn = 0L;
        long totalS5Uah = 0L;
        long totalMtUah = 0L;
        long totalS5Bytes = 0L;
        long totalMtBytes = 0L;
        long totalS5Conns = 0L;
        long totalMtConns = 0L;
        long totalS5Errors = 0L;
        long totalMtErrors = 0L;
        long totalGlassRebuilds = 0L;
        long totalVaultOps = 0L;
        long totalVaultBytes = 0L;
        long totalTrOps = 0L;
        long totalSttOps = 0L;
        long totalHapticMs = 0L;
        long totalSoundOps = 0L;

        for (BucketRow r : rows) {
            for (int i = 0; i < MODULE_COUNT; i++) {
                modUah[i] += r.modUah[i];
                totalUah += r.modUah[i];
            }
            totalSavedUah += r.savedUah;
            totalCoulombDrainUah += r.deviceDrainUah;
            totalLevelDrainUah += r.levelDrainUah;
            totalDischargingMs += r.dischargingMs;
            totalAppCpuMs += r.processCpuMs;
            totalUidNetBytes += r.uidNetBytes;
            hwCurrSum += r.hwCurrMaSum;
            hwCurrSamples += r.hwCurrSamples;
            totalScreenOnMs += r.screenOnMs;
            totalScreenOffMs += r.screenOffMs;
            totalPushWakeups += r.pushWakeups;
            totalPushWlMs += r.pushWakeLockMs;
            totalEngBytes += r.engineBytes;
            totalEngCpuMs += r.engineCpuMs;
            totalEngReconn += r.engineReconn;
            totalS5Uah += r.socks5Uah;
            totalMtUah += r.mtprotoUah;
            totalS5Bytes += r.socks5Bytes;
            totalMtBytes += r.mtprotoBytes;
            totalS5Conns += r.socks5Conns;
            totalMtConns += r.mtprotoConns;
            totalS5Errors += r.socks5Errors;
            totalMtErrors += r.mtprotoErrors;
            totalGlassRebuilds += r.glassRebuilds;
            totalVaultOps += r.vaultOps;
            totalVaultBytes += r.vaultBytes;
            totalTrOps += r.trOps;
            totalSttOps += r.sttOps;
            totalHapticMs += r.hapticMs;
            totalSoundOps += r.soundOps;
        }

        // Ground-truth device battery drain resolution (Hardware Coulomb vs OS Level % drop)
        long totalDeviceDrainUah;
        int deviceDrainSource;
        if (totalCoulombDrainUah >= 1_000L) {
            totalDeviceDrainUah = totalCoulombDrainUah;
            deviceDrainSource = DRAIN_SRC_COULOMB;
        } else if (totalLevelDrainUah > 0L) {
            totalDeviceDrainUah = totalLevelDrainUah;
            deviceDrainSource = DRAIN_SRC_OS_LEVEL;
        } else {
            totalDeviceDrainUah = 0L;
            deviceDrainSource = DRAIN_SRC_NONE;
        }
        int avgHwCurrentMa = hwCurrSamples > 0L ? (int) Math.round((double) hwCurrSum / (double) hwCurrSamples) : 0;

        // Legacy v1 rows fallback: if engine had uAh before v2 per-transport columns existed
        EngineCounters liveEc = latestEngineCounters;
        boolean s5Primary = MirrlyEngineController.isSocks5Selected();
        boolean mtPrimary = MirrlyEngineController.isMtprotoSelected();
        if (modUah[MODULE_ENGINE] > 0 && totalS5Uah == 0L && totalMtUah == 0L) {
            if (mtPrimary && !s5Primary) {
                totalMtUah = modUah[MODULE_ENGINE];
                totalMtBytes = totalEngBytes;
            } else {
                totalS5Uah = modUah[MODULE_ENGINE];
                totalS5Bytes = totalEngBytes;
            }
        }

        // Honest window-level calibration against physical Coulomb / Level drain ceiling
        long observedMs = Math.max(0L, totalScreenOnMs + totalScreenOffMs);
        double anchorScale = 1.0;
        boolean autoCalMode = MirrlyConfig.getPowerCalibrationMode() == MirrlyConfig.POWER_CALIBRATION_OEM_COULOMB;
        if (autoCalMode && totalDeviceDrainUah >= 2_000L && totalUah > 0L) {
            int cpuCores = Math.max(1, sys.hardwareProfile.cpuCoreCount);
            double cpuDuty = observedMs > 0L
                    ? Math.min(1.0, (double) totalAppCpuMs / (double) Math.max(10_000L, observedMs * cpuCores))
                    : 0.0;
            double maxAppShareOfDevice = Math.min(0.65, 0.15 + 0.50 * Math.sqrt(cpuDuty));
            double ceilingUah = totalDeviceDrainUah * maxAppShareOfDevice;
            if (totalUah > ceilingUah) {
                anchorScale = ceilingUah / (double) totalUah;
            }
        }
        double manualScale = MirrlyConfig.getPowerCalibrationScale();
        double applyWindowScale = anchorScale * manualScale;
        if (Math.abs(applyWindowScale - 1.0) >= 0.005) {
            long newTotal = 0L;
            for (int i = 0; i < MODULE_COUNT; i++) {
                modUah[i] = Math.max(0L, Math.round(modUah[i] * applyWindowScale));
                newTotal += modUah[i];
            }
            totalUah = newTotal;
            totalS5Uah = Math.max(0L, Math.min(modUah[MODULE_ENGINE], Math.round(totalS5Uah * applyWindowScale)));
            totalMtUah = Math.max(0L, modUah[MODULE_ENGINE] - totalS5Uah);
        }
        double calibrationFactor = (autoCalMode ? sys.calSnapshot.compositeFactor : 1.0) * applyWindowScale;

        long engSplitSum = totalS5Uah + totalMtUah;
        double s5ShareOfEng = engSplitSum > 0 ? (totalS5Uah * 100.0 / (double) engSplitSum) : 0.0;
        double mtShareOfEng = engSplitSum > 0 ? (totalMtUah * 100.0 / (double) engSplitSum) : 0.0;
        EngineBreakdown engineBreakdown = new EngineBreakdown(
                liveEc.socks5Running || s5Primary,
                liveEc.socks5Port > 0 ? liveEc.socks5Port : MirrlyConfig.effectiveSocks5Port,
                s5Primary,
                liveEc.mtprotoRunning || mtPrimary,
                liveEc.mtprotoPort > 0 ? liveEc.mtprotoPort : MirrlyConfig.effectiveMtprotoPort,
                mtPrimary,
                totalS5Uah,
                (totalS5Uah / capUah) * 100.0,
                s5ShareOfEng,
                totalMtUah,
                (totalMtUah / capUah) * 100.0,
                mtShareOfEng,
                totalS5Bytes,
                totalS5Conns,
                liveEc.socks5ActiveConn,
                totalS5Errors,
                liveEc.socks5WarmReady,
                liveEc.socks5WarmTarget,
                totalMtBytes,
                totalMtConns,
                liveEc.mtprotoActiveConn,
                totalMtErrors,
                liveEc.mtprotoWarmReady,
                liveEc.mtprotoWarmTarget,
                totalEngCpuMs,
                liveEc.poolHits,
                liveEc.poolMisses
        );

        long prevTotalUah = 0L;
        for (BucketRow r : prevRows) {
            prevTotalUah += r.totalMirrlyUah();
        }
        prevTotalUah = Math.round(prevTotalUah * MirrlyConfig.getPowerCalibrationScale());

        long rateWindowMs = (MirrlyConfig.isPowerExcludeChargingSamples() && totalDischargingMs >= 60_000L)
                ? totalDischargingMs
                : observedMs;
        double rateHours = rateWindowMs / 3_600_000.0;
        double totalBatteryPct = (totalUah / capUah) * 100.0;
        double deviceBatteryPct = (totalDeviceDrainUah / capUah) * 100.0;
        double mirrlyShareOfDevicePct = totalDeviceDrainUah > 0L
                ? Math.min(100.0, (totalUah * 100.0) / (double) totalDeviceDrainUah)
                : 0.0;
        double prevBatteryPct = (prevTotalUah / capUah) * 100.0;
        boolean hasPrevComparison = !prevRows.isEmpty() && prevTotalUah > 0;
        double deltaBatteryPct = hasPrevComparison ? (totalBatteryPct - prevBatteryPct) : 0.0;
        double ratePctPerHour = rateHours >= (1.0 / 60.0) ? (totalBatteryPct / rateHours) : 0.0;
        double deviceRatePctPerHour = rateHours >= (1.0 / 60.0) ? (deviceBatteryPct / rateHours) : 0.0;
        double avgMirrlyMa = rateHours >= (1.0 / 60.0) ? ((totalUah / 1000.0) / rateHours) : 0.0;
        int avgMirrlyMw = (int) Math.round(avgMirrlyMa * (sys.getEffectiveEnergyVoltageMv() / 1000.0));
        double savedBatteryPct = (totalSavedUah / capUah) * 100.0;

        // Build per-module detailed reports
        ModuleReport[] modules = new ModuleReport[MODULE_COUNT];
        for (int i = 0; i < MODULE_COUNT; i++) {
            double mBattPct = (modUah[i] / capUah) * 100.0;
            double mSharePct = totalUah > 0 ? (modUah[i] * 100.0 / (double) totalUah) : 0.0;
            double mRatePctHr = rateHours >= (1.0 / 60.0) ? (mBattPct / rateHours) : 0.0;
            modules[i] = buildModuleReport(
                    i,
                    modUah[i],
                    mBattPct,
                    mSharePct,
                    mRatePctHr,
                    totalEngCpuMs,
                    totalEngBytes,
                    totalEngReconn,
                    engineBreakdown,
                    totalPushWakeups,
                    totalPushWlMs,
                    totalGlassRebuilds,
                    totalVaultOps,
                    totalVaultBytes,
                    totalTrOps,
                    totalSttOps,
                    totalHapticMs,
                    totalSoundOps,
                    totalSavedUah,
                    sys
            );
        }

        // Ranked order (highest consumption first)
        ModuleReport[] ranked = Arrays.copyOf(modules, MODULE_COUNT);
        Arrays.sort(ranked, (a, b) -> {
            int cmp = Long.compare(b.uah, a.uah);
            return cmp != 0 ? cmp : Integer.compare(a.moduleId, b.moduleId);
        });

        // Build native Telegram Chart JSONs (evenly spaced grid, with fine-bucket fallback while coarse buckets warm up)
        List<BucketRow> chartRows = rows;
        long chartStepMs = stepMs;
        int chartPeriod = period;
        boolean usingFineFallback = false;
        if (period == PERIOD_24H && rows.size() < 2) {
            List<BucketRow> fine = queryBucketsLocked(ctx, TABLE_SESSION, windowStart, nowWall + SESSION_BUCKET_MS);
            if (fine.size() >= 2) {
                chartRows = fine;
                chartStepMs = SESSION_BUCKET_MS;
                chartPeriod = PERIOD_SESSION;
                usingFineFallback = true;
            }
        } else if (period == PERIOD_7D) {
            long firstDay = !rows.isEmpty() ? alignToLocalDay(rows.get(0).bucketTs) : 0L;
            long lastDay = !rows.isEmpty() ? alignToLocalDay(rows.get(rows.size() - 1).bucketTs) : 0L;
            if (rows.size() < 2 || firstDay == lastDay) {
                if (hourlyAll7d.size() >= 2) {
                    chartRows = hourlyAll7d;
                    chartStepMs = HOUR_MS;
                    chartPeriod = PERIOD_24H;
                    usingFineFallback = true;
                } else {
                    List<BucketRow> fine = queryBucketsLocked(ctx, TABLE_SESSION, nowWall - DAY_MS, nowWall + SESSION_BUCKET_MS);
                    if (fine.size() >= 2) {
                        chartRows = fine;
                        chartStepMs = SESSION_BUCKET_MS;
                        chartPeriod = PERIOD_SESSION;
                        usingFineFallback = true;
                    }
                }
            }
        }

        GridSeries grid = buildGridSeries(chartPeriod, chartRows, nowWall, chartStepMs, applyWindowScale, mtPrimary && !s5Primary);
        JSONObject stackBarJson = buildModulesStackJson(grid);
        JSONObject engineTransportJson = null;
        JSONObject deviceComparisonJson = totalDeviceDrainUah > 0L ? buildDeviceComparisonLineJson(grid) : null;
        JSONObject clock24hJson = null;

        long targetWindowMs = period == PERIOD_SESSION ? SESSION_TARGET_WINDOW_MS
                : (period == PERIOD_7D ? RETENTION_MS : DAY_MS);
        long collectedMs;
        if (chartRows.size() >= 2) {
            long firstSpan = Math.max(0L, nowWall - chartRows.get(0).bucketTs);
            collectedMs = Math.max(observedMs, firstSpan);
        } else {
            long sessionSpan = sessionStartWallMs > 0L ? Math.max(0L, nowWall - sessionStartWallMs) : 0L;
            collectedMs = Math.max(observedMs, sessionSpan);
        }
        boolean chartsReady = chartRows.size() >= 2 && (stackBarJson != null || engineTransportJson != null || collectedMs >= SESSION_BUCKET_MS * 2L);
        long etaFirstChartsMs = 0L;
        int progressPercent;
        if (!chartsReady) {
            long nextBucketAt = ((nowWall / SESSION_BUCKET_MS) + 1L) * SESSION_BUCKET_MS;
            etaFirstChartsMs = Math.max(3_000L, nextBucketAt - nowWall);
            long elapsedForFirst = Math.max(0L, SESSION_BUCKET_MS - etaFirstChartsMs);
            progressPercent = (int) Math.max(5, Math.min(95, Math.round((elapsedForFirst * 100.0) / (double) SESSION_BUCKET_MS)));
        } else {
            progressPercent = (int) Math.max(1, Math.min(100, Math.round((collectedMs * 100.0) / (double) targetWindowMs)));
        }
        CollectionStatus collection = new CollectionStatus(
                chartsReady,
                progressPercent,
                Math.min(collectedMs, targetWindowMs),
                targetWindowMs,
                etaFirstChartsMs,
                Math.max(rows.size(), chartRows.size()),
                usingFineFallback,
                nowWall
        );

        // Smart actionable recommendations (only when real threshold crossed)
        List<EcoRecommendation> recs = buildRecommendations(modules, totalUah, totalPushWakeups, sys);

        long startWall = !rows.isEmpty() ? rows.get(0).bucketTs : windowStart;
        long endWall = !rows.isEmpty() ? rows.get(rows.size() - 1).bucketTs : nowWall;

        return new PowerReport(
                period,
                startWall,
                endWall,
                observedMs,
                totalDischargingMs,
                rows.size(),
                totalUah,
                prevTotalUah,
                totalSavedUah,
                totalDeviceDrainUah,
                deviceDrainSource,
                deviceBatteryPct,
                deviceRatePctPerHour,
                mirrlyShareOfDevicePct,
                avgHwCurrentMa,
                calibrationFactor,
                totalAppCpuMs,
                totalUidNetBytes,
                totalBatteryPct,
                deltaBatteryPct,
                hasPrevComparison,
                savedBatteryPct,
                ratePctPerHour,
                avgMirrlyMa,
                avgMirrlyMw,
                totalScreenOnMs,
                totalScreenOffMs,
                totalPushWakeups,
                totalPushWlMs,
                modules,
                ranked,
                engineBreakdown,
                sys,
                recs,
                stackBarJson,
                engineTransportJson,
                deviceComparisonJson,
                clock24hJson,
                grid.realPointCount,
                collection
        );
    }

    @NonNull
    private static ModuleReport buildModuleReport(
            int moduleId,
            long uah,
            double batteryPct,
            double sharePct,
            double ratePctHr,
            long engCpuMs,
            long engBytes,
            long engReconn,
            @NonNull EngineBreakdown eng,
            long pushWakeups,
            long pushWlMs,
            long glassRebuilds,
            long vaultOps,
            long vaultBytes,
            long trOps,
            long sttOps,
            long hapticMs,
            long soundOps,
            long totalSavedUah,
            @NonNull SystemPowerSnapshot sys
    ) {
        ArrayList<SettingItem> settings = new ArrayList<>();
        boolean active = false;
        String telemetryLine = "";

        switch (moduleId) {
            case MODULE_ENGINE: {
                active = eng.socks5Running || eng.mtprotoRunning || MirrlyEngineController.isLocalProxyActive();
                if (eng.socks5Running && eng.mtprotoRunning && eng.socks5Uah > 0 && eng.mtprotoUah > 0) {
                    telemetryLine = LocaleController.formatString(
                            R.string.MirrlyPowerModEngineDualTelemetry,
                            formatCpuDuration(engCpuMs),
                            Math.round(eng.socks5ShareOfEnginePct),
                            Math.round(eng.mtprotoShareOfEnginePct)
                    );
                } else {
                    telemetryLine = LocaleController.formatString(
                            R.string.MirrlyPowerModEngineTelemetry,
                            formatCpuDuration(engCpuMs),
                            AndroidUtilities.formatFileSize(engBytes),
                            engReconn
                    );
                }

                if (eng.socks5Running || eng.socks5Primary) {
                    settings.add(new SettingItem(
                            "SOCKS5",
                            AndroidUtilities.formatFileSize(eng.socks5Bytes) + " • " + formatMah(eng.socks5Uah),
                            eng.socks5Primary || eng.socks5Running,
                            false
                    ));
                }
                if (eng.mtprotoRunning || eng.mtprotoPrimary) {
                    settings.add(new SettingItem(
                            "MTProto",
                            AndroidUtilities.formatFileSize(eng.mtprotoBytes) + " • " + formatMah(eng.mtprotoUah),
                            eng.mtprotoPrimary || eng.mtprotoRunning,
                            false
                    ));
                }
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyNetworkTlsEnable),
                        MirrlyConfig.tlsEnabled ? "TLS" : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        MirrlyConfig.tlsEnabled,
                        false
                ));
                break;
            }
            case MODULE_PUSH: {
                SharedPreferences np = MessagesController.getGlobalNotificationsSettings();
                boolean pushSvc = np.getBoolean("pushService", true);
                boolean pushConn = np.getBoolean("pushConnection", true);
                boolean stealth = MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH;
                active = pushSvc || pushConn;
                int effMin = MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes();
                telemetryLine = LocaleController.formatString(
                        R.string.MirrlyPowerModPushTelemetry,
                        pushWakeups,
                        formatShortMs(pushWlMs),
                        effMin
                );
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyNotifDiagRowMode),
                        !pushSvc
                                ? LocaleController.getString(R.string.MirrlyPowerStateOff)
                                : LocaleController.getString(stealth ? R.string.MirrlyNotifModeStealth : R.string.MirrlyNotifModeForeground),
                        pushSvc,
                        stealth
                ));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyNotifWifiHeader),
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.getPowerPushWifiIntervalMinutes()),
                        pushSvc,
                        MirrlyConfig.getPowerPushWifiIntervalMinutes() >= MirrlyConfig.POWER_PUSH_WIFI_20_MIN
                ));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyNotifMobileHeader),
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.getPowerPushMobileIntervalMinutes()),
                        pushSvc,
                        MirrlyConfig.getPowerPushMobileIntervalMinutes() >= MirrlyConfig.POWER_PUSH_MOBILE_10_MIN
                ));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyPowerUnrestrictedShort),
                        sys.ignoringBatteryOptimizations
                                ? LocaleController.getString(R.string.MirrlyPowerStateOn)
                                : LocaleController.getString(R.string.MirrlyPowerStateOptimized),
                        sys.ignoringBatteryOptimizations,
                        false
                ));
                break;
            }
            case MODULE_GLASS: {
                boolean blurOn = MirrlyConfig.isGlassBlurEnabled();
                boolean liquidOn = MirrlyConfig.isGlassLiquidEnabled();
                boolean everywhereOn = liquidOn && MirrlyConfig.isLiquidGlassEverywhere();
                boolean dialogsHeader = MirrlyConfig.isDialogsGlassHeader();
                active = blurOn || liquidOn || dialogsHeader;
                telemetryLine = LocaleController.formatString(
                        R.string.MirrlyPowerModGlassTelemetry,
                        glassRebuilds,
                        Math.round(MirrlyConfig.getGlassBlurScale() * 100f)
                );
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyGlassBlurToggle),
                        blurOn ? (Math.round(MirrlyConfig.getGlassBlurScale() * 100f) + "%")
                                : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        blurOn,
                        false
                ));
                if (MirrlyConfig.isGlassLiquidSupported()) {
                    settings.add(new SettingItem(
                            LocaleController.getString(R.string.MirrlyGlassEverywhereToggle),
                            everywhereOn ? LocaleController.getString(R.string.MirrlyPowerStateOn)
                                    : (liquidOn ? LocaleController.getString(R.string.MirrlyPowerStatePartial)
                                    : LocaleController.getString(R.string.MirrlyPowerStateOff)),
                            everywhereOn || liquidOn,
                            false
                    ));
                }
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyGlassDialogsHeader),
                        dialogsHeader ? LocaleController.getString(R.string.MirrlyPowerStateOn)
                                : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        dialogsHeader,
                        false
                ));
                int glassQuality = org.telegram.utils.glass.GlassPowerController.getEffectiveQualityProfile();
                String qualityLabel = glassQuality == MirrlyConfig.GLASS_QUALITY_ECO
                        ? LocaleController.getString(R.string.MirrlyGlassQualityEco)
                        : (glassQuality == MirrlyConfig.GLASS_QUALITY_MAX
                        ? LocaleController.getString(R.string.MirrlyGlassQualityMax)
                        : LocaleController.getString(R.string.MirrlyGlassQualityBalanced));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyGlassQualityTitle),
                        qualityLabel,
                        blurOn,
                        glassQuality == MirrlyConfig.GLASS_QUALITY_ECO
                ));
                break;
            }
            case MODULE_VAULT: {
                boolean delMsg = MirrlyConfig.isSaveDeletedMessages();
                boolean delChat = MirrlyConfig.isSaveDeletedChats();
                boolean editHist = MirrlyConfig.saveEditHistory;
                active = delMsg || delChat || editHist;
                telemetryLine = LocaleController.formatString(
                        R.string.MirrlyPowerModVaultTelemetry,
                        vaultOps,
                        AndroidUtilities.formatFileSize(vaultBytes)
                );
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyVaultSaveDeleted),
                        delMsg ? LocaleController.getString(R.string.MirrlyPowerStateOn)
                                : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        delMsg,
                        false
                ));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyVaultSaveDeletedChats),
                        delChat ? LocaleController.getString(R.string.MirrlyPowerStateOn)
                                : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        delChat,
                        false
                ));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyVaultSaveHistory),
                        editHist ? LocaleController.getString(R.string.MirrlyPowerStateOn)
                                : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        editHist,
                        false
                ));
                break;
            }
            case MODULE_TRANSLATOR: {
                boolean msgBtn = MirrlyConfig.isMsgTranslateButtonEnabled();
                boolean sttOn = MirrlyConfig.isFreeSttEnabled();
                active = msgBtn || sttOn || trOps > 0 || sttOps > 0;
                telemetryLine = LocaleController.formatString(
                        R.string.MirrlyPowerModTranslatorTelemetry,
                        trOps,
                        sttOps
                );
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyTranslatorProviderRow),
                        MirrlyTranslatorEngine.getProviderShortName(MirrlyConfig.getTranslatorProvider()),
                        msgBtn || trOps > 0,
                        false
                ));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlySttEnableToggle),
                        sttOn ? MirrlySttEngine.getProviderShortName(MirrlyConfig.getFreeSttProvider())
                                : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        sttOn,
                        false
                ));
                break;
            }
            case MODULE_INTERFACE:
            default: {
                boolean vibOff = MirrlyConfig.isDisableAllVibrations();
                boolean soundsOn = MirrlyConfig.isInChatSendSoundEnabled() || MirrlyConfig.isInChatReceiveSoundEnabled();
                boolean hideStories = MirrlyInterfaceConfig.isHideTopStories();
                active = !vibOff || soundsOn || MirrlyConfig.isShowOwnChatTagEnabled();
                telemetryLine = LocaleController.formatString(
                        R.string.MirrlyPowerModInterfaceTelemetry,
                        formatShortMs(hapticMs),
                        soundOps
                );
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyVibrationDisableAll),
                        vibOff ? LocaleController.getString(R.string.MirrlyPowerSavingTag)
                                : LocaleController.getString(R.string.MirrlyPowerStateActive),
                        !vibOff,
                        vibOff
                ));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyChatsSoundsHeader),
                        soundsOn ? LocaleController.getString(R.string.MirrlyPowerStateOn)
                                : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        soundsOn,
                        false
                ));
                settings.add(new SettingItem(
                        LocaleController.getString(R.string.MirrlyInterfaceHideStories),
                        hideStories ? LocaleController.getString(R.string.MirrlyPowerSavingTag)
                                : LocaleController.getString(R.string.MirrlyPowerStateOff),
                        hideStories,
                        hideStories
                ));
                break;
            }
        }

        return new ModuleReport(
                moduleId,
                MODULE_COLOR_KEYS[moduleId],
                uah,
                batteryPct,
                sharePct,
                ratePctHr,
                active,
                telemetryLine,
                Collections.unmodifiableList(settings)
        );
    }

    // -------------------------------------------------------------------------
    // Evenly Spaced Grid & Native ChartData JSON Builders
    // -------------------------------------------------------------------------

    private static final class GridSeries {
        final long[] x;
        final long[][] modTenthsMah;     // [MODULE_COUNT][N] in 0.1 mAh units
        final long[] socks5TenthsMah;    // [N] in 0.1 mAh units
        final long[] mtprotoTenthsMah;   // [N] in 0.1 mAh units
        final long[] mirrlyTenthsMah;    // [N] total Mirrly in 0.1 mAh units
        final long[] deviceTenthsMah;    // [N] real OS device drain in 0.1 mAh units
        final int realPointCount;

        GridSeries(
                long[] x,
                long[][] modTenthsMah,
                long[] socks5TenthsMah,
                long[] mtprotoTenthsMah,
                long[] mirrlyTenthsMah,
                long[] deviceTenthsMah,
                int realPointCount
        ) {
            this.x = x;
            this.modTenthsMah = modTenthsMah;
            this.socks5TenthsMah = socks5TenthsMah;
            this.mtprotoTenthsMah = mtprotoTenthsMah;
            this.mirrlyTenthsMah = mirrlyTenthsMah;
            this.deviceTenthsMah = deviceTenthsMah;
            this.realPointCount = realPointCount;
        }
    }

    @NonNull
    private static GridSeries buildGridSeries(
            int period,
            @NonNull List<BucketRow> rows,
            long nowWall,
            long stepMs,
            double calibrationFactor,
            boolean legacyFallbackMtproto
    ) {
        if (rows.size() < 2) {
            return new GridSeries(new long[0], new long[MODULE_COUNT][0], new long[0], new long[0], new long[0], new long[0], rows.size());
        }

        long firstAligned;
        long lastAligned;
        if (period == PERIOD_7D) {
            firstAligned = alignToLocalDay(rows.get(0).bucketTs);
            lastAligned = alignToLocalDay(nowWall);
            if (lastAligned <= firstAligned) {
                firstAligned = lastAligned - DAY_MS;
            }
        } else {
            firstAligned = (rows.get(0).bucketTs / stepMs) * stepMs;
            lastAligned = (rows.get(rows.size() - 1).bucketTs / stepMs) * stepMs;
            if (lastAligned <= firstAligned) {
                lastAligned = firstAligned + stepMs;
            }
        }

        int slots = (int) ((lastAligned - firstAligned) / stepMs) + 1;
        if (period == PERIOD_7D) {
            slots = Math.max(7, Math.min(slots, 8));
        } else {
            slots = Math.max(2, Math.min(slots, 96));
        }
        firstAligned = lastAligned - (slots - 1L) * stepMs;

        long[] x = new long[slots];
        long[][] modUahSum = new long[MODULE_COUNT][slots];
        long[] s5UahSum = new long[slots];
        long[] mtUahSum = new long[slots];
        long[] devUahSum = new long[slots];

        for (int i = 0; i < slots; i++) {
            x[i] = firstAligned + i * stepMs;
        }

        for (BucketRow r : rows) {
            long ts = period == PERIOD_7D ? alignToLocalDay(r.bucketTs) : ((r.bucketTs / stepMs) * stepMs);
            int idx = (int) ((ts - firstAligned) / stepMs);
            if (idx < 0 || idx >= slots) {
                continue;
            }
            for (int m = 0; m < MODULE_COUNT; m++) {
                modUahSum[m][idx] += Math.round(r.modUah[m] * calibrationFactor);
            }
            long rowDev = r.deviceDrainUah >= 500L ? r.deviceDrainUah : r.levelDrainUah;
            devUahSum[idx] += rowDev;
            if (r.socks5Uah > 0 || r.mtprotoUah > 0) {
                s5UahSum[idx] += Math.round(r.socks5Uah * calibrationFactor);
                mtUahSum[idx] += Math.round(r.mtprotoUah * calibrationFactor);
            } else if (r.modUah[MODULE_ENGINE] > 0) {
                long calEng = Math.round(r.modUah[MODULE_ENGINE] * calibrationFactor);
                if (legacyFallbackMtproto) {
                    mtUahSum[idx] += calEng;
                } else {
                    s5UahSum[idx] += calEng;
                }
            }
        }

        long[][] modTenthsMah = new long[MODULE_COUNT][slots];
        long[] s5Tenths = new long[slots];
        long[] mtTenths = new long[slots];
        long[] mirrlyTenths = new long[slots];
        long[] devTenths = new long[slots];

        for (int i = 0; i < slots; i++) {
            long slotMirrlyUah = 0L;
            for (int m = 0; m < MODULE_COUNT; m++) {
                long uah = modUahSum[m][i];
                slotMirrlyUah += uah;
                modTenthsMah[m][i] = uah > 0 ? Math.max(1L, Math.round(uah / 100.0)) : 0L;
            }
            mirrlyTenths[i] = slotMirrlyUah > 0 ? Math.max(1L, Math.round(slotMirrlyUah / 100.0)) : 0L;
            devTenths[i] = devUahSum[i] > 0 ? Math.max(1L, Math.round(devUahSum[i] / 100.0)) : 0L;
            s5Tenths[i] = s5UahSum[i] > 0 ? Math.max(1L, Math.round(s5UahSum[i] / 100.0)) : 0L;
            mtTenths[i] = mtUahSum[i] > 0 ? Math.max(1L, Math.round(mtUahSum[i] / 100.0)) : 0L;
        }

        return new GridSeries(x, modTenthsMah, s5Tenths, mtTenths, mirrlyTenths, devTenths, rows.size());
    }

    private static long alignToLocalDay(long wallMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(wallMs);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    @Nullable
    private static JSONObject buildModulesStackJson(@NonNull GridSeries grid) {
        if (grid.x.length < 2) {
            return null;
        }
        try {
            boolean anyPositive = false;
            boolean[] include = new boolean[MODULE_COUNT];
            for (int m = 0; m < MODULE_COUNT; m++) {
                long sum = 0L;
                for (long v : grid.modTenthsMah[m]) {
                    sum += v;
                }
                if (sum > 0) {
                    include[m] = true;
                    anyPositive = true;
                }
            }
            if (!anyPositive) {
                return null;
            }

            JSONArray columns = new JSONArray();
            JSONArray xCol = new JSONArray();
            xCol.put("x");
            for (long t : grid.x) {
                xCol.put(t);
            }
            columns.put(xCol);

            JSONObject colors = new JSONObject();
            JSONObject names = new JSONObject();
            int yIdx = 0;
            for (int m = 0; m < MODULE_COUNT; m++) {
                if (!include[m]) {
                    continue;
                }
                String key = "y" + yIdx++;
                JSONArray yCol = new JSONArray();
                yCol.put(key);
                for (long v : grid.modTenthsMah[m]) {
                    yCol.put(v);
                }
                columns.put(yCol);
                colors.put(key, MODULE_COLOR_TOKENS[m]);
                names.put(key, getModuleShortTitle(m));
            }

            JSONObject root = new JSONObject();
            root.put("columns", columns);
            root.put("colors", colors);
            root.put("names", names);
            root.put("yTickFormatter", "ENERGY_MAH_TENTHS");
            root.put("yTooltipFormatter", "ENERGY_MAH_TENTHS");
            root.put("xTickFormatter", "");
            root.put("xTooltipFormatter", "");
            return root;
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    @Nullable
    private static JSONObject buildEngineTransportStackJson(@NonNull GridSeries grid) {
        if (grid.x.length < 2) {
            return null;
        }
        long s5Sum = 0L;
        long mtSum = 0L;
        for (long v : grid.socks5TenthsMah) {
            s5Sum += v;
        }
        for (long v : grid.mtprotoTenthsMah) {
            mtSum += v;
        }
        if (s5Sum <= 0L && mtSum <= 0L) {
            return null;
        }
        try {
            JSONArray columns = new JSONArray();
            JSONArray xCol = new JSONArray();
            xCol.put("x");
            for (long t : grid.x) {
                xCol.put(t);
            }
            columns.put(xCol);

            JSONArray s5Col = new JSONArray();
            s5Col.put("y0");
            for (long v : grid.socks5TenthsMah) {
                s5Col.put(v);
            }
            columns.put(s5Col);

            JSONArray mtCol = new JSONArray();
            mtCol.put("y1");
            for (long v : grid.mtprotoTenthsMah) {
                mtCol.put(v);
            }
            columns.put(mtCol);

            JSONObject colors = new JSONObject();
            colors.put("y0", "blue#32A7F5");
            colors.put("y1", "orange#F79E39");

            JSONObject names = new JSONObject();
            names.put("y0", "SOCKS5");
            names.put("y1", "MTProto");

            JSONObject root = new JSONObject();
            root.put("columns", columns);
            root.put("colors", colors);
            root.put("names", names);
            root.put("yTickFormatter", "ENERGY_MAH_TENTHS");
            root.put("yTooltipFormatter", "ENERGY_MAH_TENTHS");
            root.put("xTickFormatter", "");
            root.put("xTooltipFormatter", "");
            return root;
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    @Nullable
    private static JSONObject buildDeviceComparisonLineJson(@NonNull GridSeries grid) {
        if (grid.x.length < 2) {
            return null;
        }
        long devSum = 0L;
        long mirrlySum = 0L;
        for (long v : grid.deviceTenthsMah) {
            devSum += v;
        }
        for (long v : grid.mirrlyTenthsMah) {
            mirrlySum += v;
        }
        if (devSum <= 0L && mirrlySum <= 0L) {
            return null;
        }
        try {
            JSONArray columns = new JSONArray();
            JSONArray xCol = new JSONArray();
            xCol.put("x");
            for (long t : grid.x) {
                xCol.put(t);
            }
            columns.put(xCol);

            JSONArray devCol = new JSONArray();
            devCol.put("y0");
            for (long v : grid.deviceTenthsMah) {
                devCol.put(v);
            }
            columns.put(devCol);

            JSONArray mirrlyCol = new JSONArray();
            mirrlyCol.put("y1");
            for (long v : grid.mirrlyTenthsMah) {
                mirrlyCol.put(v);
            }
            columns.put(mirrlyCol);

            JSONObject colors = new JSONObject();
            colors.put("y0", "golden#F5C143");
            colors.put("y1", "blue#32A7F5");

            JSONObject names = new JSONObject();
            names.put("y0", LocaleController.getString(R.string.MirrlyPowerChartSeriesDeviceReal));
            names.put("y1", LocaleController.getString(R.string.MirrlyPowerChartSeriesMirrlyEst));

            JSONObject root = new JSONObject();
            root.put("columns", columns);
            root.put("colors", colors);
            root.put("names", names);
            root.put("yTickFormatter", "ENERGY_MAH_TENTHS");
            root.put("yTooltipFormatter", "ENERGY_MAH_TENTHS");
            root.put("xTickFormatter", "");
            root.put("xTooltipFormatter", "");
            return root;
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    @Nullable
    private static JSONObject build24HourClockJson(@NonNull List<BucketRow> hourlyRows) {
        if (hourlyRows.isEmpty()) {
            return null;
        }
        long[] onByHour = new long[24];
        long[] offByHour = new long[24];
        boolean anyPositive = false;
        for (BucketRow r : hourlyRows) {
            int h = Math.max(0, Math.min(23, r.hourOfDay));
            onByHour[h] += r.screenOnUah;
            offByHour[h] += r.screenOffUah;
            if (r.screenOnUah > 0 || r.screenOffUah > 0) {
                anyPositive = true;
            }
        }
        if (!anyPositive) {
            return null;
        }
        try {
            JSONArray columns = new JSONArray();
            JSONArray xCol = new JSONArray();
            xCol.put("x");
            JSONArray yOn = new JSONArray();
            yOn.put("y0");
            JSONArray yOff = new JSONArray();
            yOff.put("y1");
            for (int h = 0; h < 24; h++) {
                xCol.put(h);
                yOn.put(onByHour[h] > 0 ? Math.max(1L, Math.round(onByHour[h] / 100.0)) : 0L);
                yOff.put(offByHour[h] > 0 ? Math.max(1L, Math.round(offByHour[h] / 100.0)) : 0L);
            }
            columns.put(xCol);
            columns.put(yOn);
            columns.put(yOff);

            JSONObject colors = new JSONObject();
            colors.put("y0", "blue#32A7F5");
            colors.put("y1", "purple#9B6BF2");

            JSONObject names = new JSONObject();
            names.put("y0", LocaleController.getString(R.string.MirrlyPowerChartSeriesActive));
            names.put("y1", LocaleController.getString(R.string.MirrlyPowerChartSeriesBackground));

            JSONObject root = new JSONObject();
            root.put("columns", columns);
            root.put("colors", colors);
            root.put("names", names);
            root.put("yTickFormatter", "ENERGY_MAH_TENTHS");
            root.put("yTooltipFormatter", "ENERGY_MAH_TENTHS");
            root.put("xTickFormatter", "");
            root.put("xTooltipFormatter", "");
            return root;
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    @NonNull
    private static List<EcoRecommendation> buildRecommendations(
            @NonNull ModuleReport[] modules,
            long totalUah,
            long pushWakeups,
            @NonNull SystemPowerSnapshot sys
    ) {
        ArrayList<EcoRecommendation> list = new ArrayList<>();
        SharedPreferences notifPrefs = MessagesController.getGlobalNotificationsSettings();
        boolean pushSvc = notifPrefs.getBoolean("pushService", true);

        if (pushSvc
                && MirrlyConfig.getPowerPushMobileIntervalMinutes() <= MirrlyConfig.POWER_PUSH_MOBILE_3_MIN
                && !MirrlyPowerPolicy.isAutoEcoActive()
                && ((totalUah > 2_000L && modules[MODULE_PUSH].sharePercent >= 32.0) || pushWakeups >= 24)) {
            list.add(new EcoRecommendation(
                    REC_PUSH_INTERVAL,
                    LocaleController.getString(R.string.MirrlyPowerRecPushTitle),
                    LocaleController.formatString(R.string.MirrlyPowerRecPushDesc, pushWakeups),
                    LocaleController.getString(R.string.MirrlyPowerRecPushAction)
            ));
        }

        if (MirrlyConfig.isGlassLiquidSupported()
                && MirrlyConfig.isGlassLiquidEnabled()
                && MirrlyConfig.isLiquidGlassEverywhere()
                && (sys.thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
                || (sys.batteryLevel >= 0 && sys.batteryLevel <= 25 && !sys.isCharging)
                || (totalUah > 2_000L && modules[MODULE_GLASS].sharePercent >= 30.0))) {
            list.add(new EcoRecommendation(
                    REC_LIQUID_EVERYWHERE,
                    LocaleController.getString(R.string.MirrlyPowerRecGlassTitle),
                    LocaleController.getString(R.string.MirrlyPowerRecGlassDesc),
                    LocaleController.getString(R.string.MirrlyPowerRecDisableAction)
            ));
        }

        return list;
    }

    // -------------------------------------------------------------------------
    // Formatting Helpers
    // -------------------------------------------------------------------------

    @NonNull
    public static String getModuleTitle(int moduleId) {
        switch (moduleId) {
            case MODULE_ENGINE:
                return LocaleController.getString(R.string.MirrlyPowerModEngine);
            case MODULE_PUSH:
                return LocaleController.getString(R.string.MirrlyPowerModPush);
            case MODULE_GLASS:
                return LocaleController.getString(R.string.MirrlyPowerModGlass);
            case MODULE_VAULT:
                return LocaleController.getString(R.string.MirrlyPowerModVault);
            case MODULE_TRANSLATOR:
                return LocaleController.getString(R.string.MirrlyPowerModTranslator);
            case MODULE_INTERFACE:
            default:
                return LocaleController.getString(R.string.MirrlyPowerModInterface);
        }
    }

    @NonNull
    public static String getModuleShortTitle(int moduleId) {
        switch (moduleId) {
            case MODULE_ENGINE:
                return LocaleController.getString(R.string.MirrlyPowerModEngineShort);
            case MODULE_PUSH:
                return LocaleController.getString(R.string.MirrlyPowerModPushShort);
            case MODULE_GLASS:
                return LocaleController.getString(R.string.MirrlyPowerModGlassShort);
            case MODULE_VAULT:
                return LocaleController.getString(R.string.MirrlyPowerModVaultShort);
            case MODULE_TRANSLATOR:
                return LocaleController.getString(R.string.MirrlyPowerModTranslatorShort);
            case MODULE_INTERFACE:
            default:
                return LocaleController.getString(R.string.MirrlyPowerModInterfaceShort);
        }
    }

    @NonNull
    public static String formatPercentCompact(double pct) {
        if (pct <= 0.004) {
            return "0%";
        }
        if (pct < 0.1) {
            return "<0.1%";
        }
        if (pct < 10.0) {
            return String.format(Locale.US, "%.1f%%", pct);
        }
        return String.format(Locale.US, "%d%%", Math.round(pct));
    }

    @NonNull
    public static String formatMah(long uah) {
        double mah = uah / 1000.0;
        String unit = LocaleController.getString(R.string.MirrlyPowerUnitMah);
        if (mah < 0.1) {
            return "0 " + unit;
        }
        if (mah < 10.0) {
            return String.format(Locale.US, "%.1f %s", mah, unit);
        }
        return String.format(Locale.US, "%d %s", Math.round(mah), unit);
    }

    @NonNull
    public static String formatMwh(long uah, int voltageMv) {
        double volts = (voltageMv > 0 ? voltageMv : 3850) / 1000.0;
        double mwh = (uah / 1000.0) * volts;
        String unit = LocaleController.getString(R.string.MirrlyPowerUnitMwh);
        if (mwh < 0.5) {
            return "0 " + unit;
        }
        if (mwh < 10.0) {
            return String.format(Locale.US, "%.1f %s", mwh, unit);
        }
        return String.format(Locale.US, "%d %s", Math.round(mwh), unit);
    }

    @NonNull
    public static String formatEnergyByUnit(long uah, double batteryPct, int voltageMv, int unitMode) {
        if (unitMode == MirrlyConfig.POWER_UNIT_MAH) {
            return formatMah(uah);
        }
        if (unitMode == MirrlyConfig.POWER_UNIT_MWH) {
            return formatMwh(uah, voltageMv);
        }
        return formatPercentCompact(batteryPct);
    }

    @NonNull
    public static String formatCapacitySource(int capSource) {
        switch (capSource) {
            case CAP_SRC_MANUAL:
                return LocaleController.getString(R.string.MirrlyPowerCalibCapManual);
            case CAP_SRC_OEM_PROFILE:
                return LocaleController.getString(R.string.MirrlyPowerCalibCapOem);
            case CAP_SRC_COULOMB_FIT:
                return LocaleController.getString(R.string.MirrlyPowerCalibCapFit);
            case CAP_SRC_DEFAULT:
            default:
                return LocaleController.getString(R.string.MirrlyPowerCalibCapDefault);
        }
    }

    @NonNull
    public static String formatAppStandbyBucket(int bucket) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || bucket < 0) {
            return "—";
        }
        if (bucket <= UsageStatsManager.STANDBY_BUCKET_ACTIVE) {
            return "Active";
        }
        if (bucket <= UsageStatsManager.STANDBY_BUCKET_WORKING_SET) {
            return "Working Set";
        }
        if (bucket <= UsageStatsManager.STANDBY_BUCKET_FREQUENT) {
            return "Frequent";
        }
        if (bucket <= UsageStatsManager.STANDBY_BUCKET_RARE) {
            return "Rare";
        }
        return "Restricted";
    }

    @NonNull
    public static String formatCpuDuration(long cpuMs) {
        if (cpuMs < 1000L) {
            return cpuMs + " " + LocaleController.getString(R.string.MirrlyPowerUnitMs);
        }
        if (cpuMs < 60_000L) {
            return String.format(Locale.US, "%.1f %s", cpuMs / 1000.0, LocaleController.getString(R.string.MirrlyPowerUnitSec));
        }
        return LocaleController.formatShortDuration((int) Math.min(Integer.MAX_VALUE, cpuMs / 1000L));
    }

    @NonNull
    public static String formatShortMs(long ms) {
        if (ms <= 0L) {
            return "0 " + LocaleController.getString(R.string.MirrlyPowerUnitSec);
        }
        if (ms < 1000L) {
            return ms + " " + LocaleController.getString(R.string.MirrlyPowerUnitMs);
        }
        return LocaleController.formatShortDuration((int) Math.min(Integer.MAX_VALUE, Math.round(ms / 1000.0)));
    }

    @NonNull
    public static String formatDurationHuman(long ms) {
        if (ms <= 0L) {
            return "0 " + LocaleController.getString(R.string.MirrlyPowerUnitSec);
        }
        long totalSec = Math.max(1L, Math.round(ms / 1000.0));
        if (totalSec < 60L) {
            return totalSec + " " + LocaleController.getString(R.string.MirrlyPowerUnitSec);
        }
        long totalMin = totalSec / 60L;
        long remSec = totalSec % 60L;
        if (totalMin < 60L) {
            if (remSec > 0 && totalMin < 5L) {
                return LocaleController.formatString(R.string.MirrlyPowerDurMinSec, totalMin, remSec);
            }
            return LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, (int) totalMin);
        }
        long totalHr = totalMin / 60L;
        long remMin = totalMin % 60L;
        if (totalHr < 24L) {
            if (remMin > 0) {
                return LocaleController.formatString(R.string.MirrlyPowerDurHourMin, totalHr, remMin);
            }
            return LocaleController.formatString(R.string.MirrlyPowerDurHoursShort, totalHr);
        }
        long days = totalHr / 24L;
        long remHr = totalHr % 24L;
        if (remHr > 0) {
            return LocaleController.formatString(R.string.MirrlyPowerDurDayHour, days, remHr);
        }
        return LocaleController.formatString(R.string.MirrlyPowerDurDaysShort, days);
    }

    @NonNull
    public static String formatThermalLabel(int thermalStatus) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return LocaleController.getString(R.string.MirrlyPowerThermalNormal);
        }
        switch (thermalStatus) {
            case PowerManager.THERMAL_STATUS_LIGHT:
                return LocaleController.getString(R.string.MirrlyPowerThermalLight);
            case PowerManager.THERMAL_STATUS_MODERATE:
                return LocaleController.getString(R.string.MirrlyPowerThermalModerate);
            case PowerManager.THERMAL_STATUS_SEVERE:
            case PowerManager.THERMAL_STATUS_CRITICAL:
            case PowerManager.THERMAL_STATUS_EMERGENCY:
            case PowerManager.THERMAL_STATUS_SHUTDOWN:
                return LocaleController.getString(R.string.MirrlyPowerThermalHigh);
            case PowerManager.THERMAL_STATUS_NONE:
            default:
                return LocaleController.getString(R.string.MirrlyPowerThermalNormal);
        }
    }

    // -------------------------------------------------------------------------
    // Immutable Data Models
    // -------------------------------------------------------------------------

    public static final class SystemPowerSnapshot {
        public final long timestampMs;
        public final int batteryLevel;
        public final boolean isCharging;
        public final int pluggedType;
        public final int batteryStatus;
        public final int batteryHealth;
        public final int voltageMv;
        public final int tempTenthsC;
        public final float currentNowMa;
        public final float currentAvgMa;
        public final int systemPowerMw;
        public final long chargeCounterUah;
        public final long energyCounterNwh;
        public final double effectiveCapacityMah;
        public final double oemCapacityMah;
        public final int capacitySource;
        public final boolean powerProfileLoaded;
        public final int standbyBucket;
        public final boolean systemPowerSaveMode;
        public final boolean ignoringBatteryOptimizations;
        public final boolean deviceIdleMode;
        public final boolean screenOn;
        public final int thermalStatus;
        public final int networkType;
        public final long sessionAppCpuMs;
        public final long sessionUidNetBytes;
        @NonNull public final MirrlyBatteryProfiler.BatteryHardwareInfo batteryInfo;
        @NonNull public final MirrlyHardwareProfiler.HardwareProfile hardwareProfile;
        @NonNull public final MirrlyHardwareProfiler.LiveHardwareState liveHardware;
        @NonNull public final MirrlyPowerCalibrator.CalibrationSnapshot calSnapshot;

        SystemPowerSnapshot(
                long timestampMs,
                int batteryLevel,
                boolean isCharging,
                int pluggedType,
                int batteryStatus,
                int batteryHealth,
                int voltageMv,
                int tempTenthsC,
                float currentNowMa,
                float currentAvgMa,
                int systemPowerMw,
                long chargeCounterUah,
                long energyCounterNwh,
                double effectiveCapacityMah,
                double oemCapacityMah,
                int capacitySource,
                boolean powerProfileLoaded,
                int standbyBucket,
                boolean systemPowerSaveMode,
                boolean ignoringBatteryOptimizations,
                boolean deviceIdleMode,
                boolean screenOn,
                int thermalStatus,
                int networkType,
                long sessionAppCpuMs,
                long sessionUidNetBytes,
                @NonNull MirrlyBatteryProfiler.BatteryHardwareInfo batteryInfo,
                @NonNull MirrlyHardwareProfiler.HardwareProfile hardwareProfile,
                @NonNull MirrlyHardwareProfiler.LiveHardwareState liveHardware,
                @NonNull MirrlyPowerCalibrator.CalibrationSnapshot calSnapshot
        ) {
            this.timestampMs = timestampMs;
            this.batteryLevel = batteryLevel;
            this.isCharging = isCharging;
            this.pluggedType = pluggedType;
            this.batteryStatus = batteryStatus;
            this.batteryHealth = batteryHealth;
            this.voltageMv = voltageMv;
            this.tempTenthsC = tempTenthsC;
            this.currentNowMa = currentNowMa;
            this.currentAvgMa = currentAvgMa;
            this.systemPowerMw = systemPowerMw;
            this.chargeCounterUah = chargeCounterUah;
            this.energyCounterNwh = energyCounterNwh;
            this.effectiveCapacityMah = effectiveCapacityMah;
            this.oemCapacityMah = oemCapacityMah;
            this.capacitySource = capacitySource;
            this.powerProfileLoaded = powerProfileLoaded;
            this.standbyBucket = standbyBucket;
            this.systemPowerSaveMode = systemPowerSaveMode;
            this.ignoringBatteryOptimizations = ignoringBatteryOptimizations;
            this.deviceIdleMode = deviceIdleMode;
            this.screenOn = screenOn;
            this.thermalStatus = thermalStatus;
            this.networkType = networkType;
            this.sessionAppCpuMs = sessionAppCpuMs;
            this.sessionUidNetBytes = sessionUidNetBytes;
            this.batteryInfo = batteryInfo;
            this.hardwareProfile = hardwareProfile;
            this.liveHardware = liveHardware;
            this.calSnapshot = calSnapshot;
        }

        static SystemPowerSnapshot empty() {
            MirrlyBatteryProfiler.BatteryHardwareInfo emptyBat = new MirrlyBatteryProfiler.BatteryHardwareInfo(
                    "", 1, MirrlyBatteryProfiler.TOPOLOGY_UNKNOWN, 3850, 3850, 3850, 1,
                    -1, -1, 0, 0, 0f, 0.0, 0.0, 0f, 0
            );
            MirrlyHardwareProfiler.HardwareProfile emptyHw = new MirrlyHardwareProfiler.HardwareProfile(
                    false, 0.0, 165.0, 130.0, 255.0, 95.0, 4, 1, Collections.emptyList()
            );
            MirrlyHardwareProfiler.LiveHardwareState emptyLive = new MirrlyHardwareProfiler.LiveHardwareState(
                    1.0f, 60f, 1.0f, Float.NaN, 1.0f, 0L
            );
            return new SystemPowerSnapshot(
                    0L, -1, false, 0, BatteryManager.BATTERY_STATUS_UNKNOWN, BatteryManager.BATTERY_HEALTH_UNKNOWN,
                    0, 0, 0f, 0f, 0, -1L, -1L, DEFAULT_CAPACITY_MAH, 0.0, CAP_SRC_DEFAULT, false, -1,
                    false, false, false, true, 0, NET_NONE, 0L, 0L,
                    emptyBat, emptyHw, emptyLive, MirrlyPowerCalibrator.getSnapshot()
            );
        }

        public float getTempCelsius() {
            return tempTenthsC / 10f;
        }

        public int getEffectiveEnergyVoltageMv() {
            return batteryInfo.energyVoltageMv > 0 ? batteryInfo.energyVoltageMv : (voltageMv > 0 ? voltageMv : 3850);
        }
    }

    public static final class SettingItem {
        public final String title;
        public final String status;
        public final boolean active;
        public final boolean isSaving;

        public SettingItem(String title, String status, boolean active, boolean isSaving) {
            this.title = title;
            this.status = status;
            this.active = active;
            this.isSaving = isSaving;
        }
    }

    public static final class ModuleReport {
        public final int moduleId;
        public final int colorKey;
        public final long uah;
        public final double batteryPercent;
        public final double sharePercent;
        public final double ratePctPerHour;
        public final boolean active;
        public final String telemetryLine;
        public final List<SettingItem> settings;

        ModuleReport(
                int moduleId,
                int colorKey,
                long uah,
                double batteryPercent,
                double sharePercent,
                double ratePctPerHour,
                boolean active,
                String telemetryLine,
                List<SettingItem> settings
        ) {
            this.moduleId = moduleId;
            this.colorKey = colorKey;
            this.uah = uah;
            this.batteryPercent = batteryPercent;
            this.sharePercent = sharePercent;
            this.ratePctPerHour = ratePctPerHour;
            this.active = active;
            this.telemetryLine = telemetryLine;
            this.settings = settings;
        }
    }

    public static final class EcoRecommendation {
        public final int id;
        public final String title;
        public final String description;
        public final String actionLabel;

        EcoRecommendation(int id, String title, String description, String actionLabel) {
            this.id = id;
            this.title = title;
            this.description = description;
            this.actionLabel = actionLabel;
        }
    }

    public static final class CollectionStatus {
        public final boolean chartsReady;
        public final int progressPercent;
        public final long collectedMs;
        public final long targetWindowMs;
        public final long etaToFirstChartsMs;
        public final int sampleBucketsCount;
        public final boolean usingFineFallback;
        public final long computedAtWallMs;

        CollectionStatus(
                boolean chartsReady,
                int progressPercent,
                long collectedMs,
                long targetWindowMs,
                long etaToFirstChartsMs,
                int sampleBucketsCount,
                boolean usingFineFallback,
                long computedAtWallMs
        ) {
            this.chartsReady = chartsReady;
            this.progressPercent = progressPercent;
            this.collectedMs = collectedMs;
            this.targetWindowMs = targetWindowMs;
            this.etaToFirstChartsMs = etaToFirstChartsMs;
            this.sampleBucketsCount = sampleBucketsCount;
            this.usingFineFallback = usingFineFallback;
            this.computedAtWallMs = computedAtWallMs;
        }
    }

    public static final class EngineBreakdown {
        public final boolean socks5Running;
        public final int socks5Port;
        public final boolean socks5Primary;
        public final boolean mtprotoRunning;
        public final int mtprotoPort;
        public final boolean mtprotoPrimary;
        public final long socks5Uah;
        public final double socks5BatteryPct;
        public final double socks5ShareOfEnginePct;
        public final long mtprotoUah;
        public final double mtprotoBatteryPct;
        public final double mtprotoShareOfEnginePct;
        public final long socks5Bytes;
        public final long socks5Conns;
        public final long socks5ActiveConns;
        public final long socks5Errors;
        public final int socks5WarmReady;
        public final int socks5WarmTarget;
        public final long mtprotoBytes;
        public final long mtprotoConns;
        public final long mtprotoActiveConns;
        public final long mtprotoErrors;
        public final int mtprotoWarmReady;
        public final int mtprotoWarmTarget;
        public final long engineCpuMs;
        public final long poolHits;
        public final long poolMisses;

        EngineBreakdown(
                boolean socks5Running,
                int socks5Port,
                boolean socks5Primary,
                boolean mtprotoRunning,
                int mtprotoPort,
                boolean mtprotoPrimary,
                long socks5Uah,
                double socks5BatteryPct,
                double socks5ShareOfEnginePct,
                long mtprotoUah,
                double mtprotoBatteryPct,
                double mtprotoShareOfEnginePct,
                long socks5Bytes,
                long socks5Conns,
                long socks5ActiveConns,
                long socks5Errors,
                int socks5WarmReady,
                int socks5WarmTarget,
                long mtprotoBytes,
                long mtprotoConns,
                long mtprotoActiveConns,
                long mtprotoErrors,
                int mtprotoWarmReady,
                int mtprotoWarmTarget,
                long engineCpuMs,
                long poolHits,
                long poolMisses
        ) {
            this.socks5Running = socks5Running;
            this.socks5Port = socks5Port;
            this.socks5Primary = socks5Primary;
            this.mtprotoRunning = mtprotoRunning;
            this.mtprotoPort = mtprotoPort;
            this.mtprotoPrimary = mtprotoPrimary;
            this.socks5Uah = socks5Uah;
            this.socks5BatteryPct = socks5BatteryPct;
            this.socks5ShareOfEnginePct = socks5ShareOfEnginePct;
            this.mtprotoUah = mtprotoUah;
            this.mtprotoBatteryPct = mtprotoBatteryPct;
            this.mtprotoShareOfEnginePct = mtprotoShareOfEnginePct;
            this.socks5Bytes = socks5Bytes;
            this.socks5Conns = socks5Conns;
            this.socks5ActiveConns = socks5ActiveConns;
            this.socks5Errors = socks5Errors;
            this.socks5WarmReady = socks5WarmReady;
            this.socks5WarmTarget = socks5WarmTarget;
            this.mtprotoBytes = mtprotoBytes;
            this.mtprotoConns = mtprotoConns;
            this.mtprotoActiveConns = mtprotoActiveConns;
            this.mtprotoErrors = mtprotoErrors;
            this.mtprotoWarmReady = mtprotoWarmReady;
            this.mtprotoWarmTarget = mtprotoWarmTarget;
            this.engineCpuMs = engineCpuMs;
            this.poolHits = poolHits;
            this.poolMisses = poolMisses;
        }
    }

    public static final class PowerReport {
        public final int period;
        public final long startWallMs;
        public final long endWallMs;
        public final long observedDurationMs;
        public final long dischargingDurationMs;
        public final int bucketCount;
        public final long totalMirrlyUah;
        public final long prevMirrlyUah;
        public final long totalSavedUah;
        public final long totalDeviceDrainUah;
        public final int deviceDrainSource;
        public final double deviceBatteryPercent;
        public final double deviceDrainRatePctPerHour;
        public final double mirrlyShareOfDevicePct;
        public final int avgHardwareCurrentMa;
        public final double calibrationAppliedFactor;
        public final long totalAppCpuMs;
        public final long totalUidNetBytes;
        public final double totalBatteryPercent;
        public final double deltaBatteryPercent;
        public final boolean hasPrevComparison;
        public final double savedBatteryPercent;
        public final double drainRatePctPerHour;
        public final double avgMirrlyMa;
        public final int avgMirrlyMw;
        public final long screenOnMs;
        public final long screenOffMs;
        public final long pushWakeups;
        public final long pushWakeLockMs;
        public final ModuleReport[] modulesById;
        public final ModuleReport[] rankedModules;
        @NonNull public final EngineBreakdown engine;
        public final SystemPowerSnapshot system;
        public final List<EcoRecommendation> recommendations;
        @Nullable public final JSONObject stackBarChartJson;
        @Nullable public final JSONObject engineTransportChartJson;
        @Nullable public final JSONObject deviceComparisonChartJson;
        @Nullable public final JSONObject clock24hChartJson;
        public final int chartPointCount;
        @NonNull public final CollectionStatus collection;

        PowerReport(
                int period,
                long startWallMs,
                long endWallMs,
                long observedDurationMs,
                long dischargingDurationMs,
                int bucketCount,
                long totalMirrlyUah,
                long prevMirrlyUah,
                long totalSavedUah,
                long totalDeviceDrainUah,
                int deviceDrainSource,
                double deviceBatteryPercent,
                double deviceDrainRatePctPerHour,
                double mirrlyShareOfDevicePct,
                int avgHardwareCurrentMa,
                double calibrationAppliedFactor,
                long totalAppCpuMs,
                long totalUidNetBytes,
                double totalBatteryPercent,
                double deltaBatteryPercent,
                boolean hasPrevComparison,
                double savedBatteryPercent,
                double drainRatePctPerHour,
                double avgMirrlyMa,
                int avgMirrlyMw,
                long screenOnMs,
                long screenOffMs,
                long pushWakeups,
                long pushWakeLockMs,
                ModuleReport[] modulesById,
                ModuleReport[] rankedModules,
                @NonNull EngineBreakdown engine,
                SystemPowerSnapshot system,
                List<EcoRecommendation> recommendations,
                @Nullable JSONObject stackBarChartJson,
                @Nullable JSONObject engineTransportChartJson,
                @Nullable JSONObject deviceComparisonChartJson,
                @Nullable JSONObject clock24hChartJson,
                int chartPointCount,
                @NonNull CollectionStatus collection
        ) {
            this.period = period;
            this.startWallMs = startWallMs;
            this.endWallMs = endWallMs;
            this.observedDurationMs = observedDurationMs;
            this.dischargingDurationMs = dischargingDurationMs;
            this.bucketCount = bucketCount;
            this.totalMirrlyUah = totalMirrlyUah;
            this.prevMirrlyUah = prevMirrlyUah;
            this.totalSavedUah = totalSavedUah;
            this.totalDeviceDrainUah = totalDeviceDrainUah;
            this.deviceDrainSource = deviceDrainSource;
            this.deviceBatteryPercent = deviceBatteryPercent;
            this.deviceDrainRatePctPerHour = deviceDrainRatePctPerHour;
            this.mirrlyShareOfDevicePct = mirrlyShareOfDevicePct;
            this.avgHardwareCurrentMa = avgHardwareCurrentMa;
            this.calibrationAppliedFactor = calibrationAppliedFactor;
            this.totalAppCpuMs = totalAppCpuMs;
            this.totalUidNetBytes = totalUidNetBytes;
            this.totalBatteryPercent = totalBatteryPercent;
            this.deltaBatteryPercent = deltaBatteryPercent;
            this.hasPrevComparison = hasPrevComparison;
            this.savedBatteryPercent = savedBatteryPercent;
            this.drainRatePctPerHour = drainRatePctPerHour;
            this.avgMirrlyMa = avgMirrlyMa;
            this.avgMirrlyMw = avgMirrlyMw;
            this.screenOnMs = screenOnMs;
            this.screenOffMs = screenOffMs;
            this.pushWakeups = pushWakeups;
            this.pushWakeLockMs = pushWakeLockMs;
            this.modulesById = modulesById;
            this.rankedModules = rankedModules;
            this.engine = engine;
            this.system = system;
            this.recommendations = recommendations;
            this.stackBarChartJson = stackBarChartJson;
            this.engineTransportChartJson = engineTransportChartJson;
            this.deviceComparisonChartJson = deviceComparisonChartJson;
            this.clock24hChartJson = clock24hChartJson;
            this.chartPointCount = chartPointCount;
            this.collection = collection;
        }

        @NonNull
        public String buildClipboardReport() {
            StringBuilder sb = new StringBuilder();
            sb.append("MirrlyGram Power Analytics\n");
            sb.append("Period: ").append(period == PERIOD_SESSION ? "Session" : (period == PERIOD_7D ? "7d" : "24h"))
                    .append(" (discharging ").append(formatDurationHuman(dischargingDurationMs))
                    .append(", total ").append(formatDurationHuman(observedDurationMs)).append(")\n");
            sb.append("Device Real Drain (OS): ").append(formatPercentCompact(deviceBatteryPercent))
                    .append(" (").append(String.format(Locale.US, "%.1f mAh", totalDeviceDrainUah / 1000.0))
                    .append(", ").append(String.format(Locale.US, "%.2f%%/h", deviceDrainRatePctPerHour))
                    .append(", source=").append(deviceDrainSource == DRAIN_SRC_COULOMB ? "HW_COULOMB" : (deviceDrainSource == DRAIN_SRC_OS_LEVEL ? "OS_LEVEL" : "NONE"))
                    .append(")\n");
            sb.append("Mirrly Attribution: ").append(formatPercentCompact(totalBatteryPercent))
                    .append(" (").append(String.format(Locale.US, "%.1f mAh", totalMirrlyUah / 1000.0))
                    .append(", ").append(String.format(Locale.US, "%.2f%%/h", drainRatePctPerHour))
                    .append(", shareOfDevice=").append(String.format(Locale.US, "%.0f%%", mirrlyShareOfDevicePct))
                    .append(", cal=").append(String.format(Locale.US, "%.2fx", calibrationAppliedFactor)).append(")\n");
            sb.append("Kernel Process Accounting: AppCPU=").append(formatCpuDuration(totalAppCpuMs))
                    .append(", UID Traffic=").append(AndroidUtilities.formatFileSize(totalUidNetBytes)).append("\n");
            if (totalSavedUah > 0) {
                sb.append("Estimated Savings: ").append(String.format(Locale.US, "%.1f mAh", totalSavedUah / 1000.0)).append("\n");
            }
            sb.append("MirrlyEngine Transports:\n");
            sb.append("  - SOCKS5 (port ").append(engine.socks5Port).append(", ").append(engine.socks5Primary ? "primary" : (engine.socks5Running ? "standby" : "off")).append("): ")
                    .append(String.format(Locale.US, "%.1f mAh (%.0f%%), %s, conns=%d (active=%d), warm=%d/%d, err=%d\n",
                            engine.socks5Uah / 1000.0, engine.socks5ShareOfEnginePct, AndroidUtilities.formatFileSize(engine.socks5Bytes),
                            engine.socks5Conns, engine.socks5ActiveConns, engine.socks5WarmReady, engine.socks5WarmTarget, engine.socks5Errors));
            sb.append("  - MTProto (port ").append(engine.mtprotoPort).append(", ").append(engine.mtprotoPrimary ? "primary" : (engine.mtprotoRunning ? "standby" : "off")).append("): ")
                    .append(String.format(Locale.US, "%.1f mAh (%.0f%%), %s, conns=%d (active=%d), warm=%d/%d, err=%d\n",
                            engine.mtprotoUah / 1000.0, engine.mtprotoShareOfEnginePct, AndroidUtilities.formatFileSize(engine.mtprotoBytes),
                            engine.mtprotoConns, engine.mtprotoActiveConns, engine.mtprotoWarmReady, engine.mtprotoWarmTarget, engine.mtprotoErrors));
            sb.append("System Battery: ").append(system.batteryLevel).append("%")
                    .append(system.isCharging ? " (charging)" : " (discharging)")
                    .append(", tech=").append(system.batteryInfo.technology.isEmpty() ? "unknown" : system.batteryInfo.technology)
                    .append(", cells=").append(system.batteryInfo.cellCount).append("S")
                    .append(" (pack ").append(system.batteryInfo.packVoltageMv).append("mV / cell ").append(system.batteryInfo.cellVoltageMv).append("mV)")
                    .append(", now=").append(Math.round(system.currentNowMa)).append(" mA")
                    .append(", avgHw=").append(avgHardwareCurrentMa).append(" mA")
                    .append(", ").append(system.systemPowerMw).append(" mW")
                    .append(", ").append(String.format(Locale.US, "%.1f C", system.getTempCelsius()))
                    .append(", cap=").append(Math.round(system.effectiveCapacityMah)).append(" mAh (")
                    .append(formatCapacitySource(system.capacitySource)).append(")");
            if (system.batteryInfo.sohPercent > 0f) {
                sb.append(", SoH=").append(Math.round(system.batteryInfo.sohPercent)).append("% (")
                        .append(Math.round(system.batteryInfo.estimatedFullMah)).append(" mAh)");
            }
            if (system.batteryInfo.cycleCount >= 0) {
                sb.append(", cycles=").append(system.batteryInfo.cycleCount);
            }
            sb.append("\n");
            sb.append("Hardware & Auto-Calibration: clusters=").append(system.hardwareProfile.cpuClusterCount)
                    .append(" (").append(system.hardwareProfile.cpuCoreCount).append(" cores)")
                    .append(", avgFreq=").append(system.liveHardware.avgClusterFreqMhz).append(" MHz")
                    .append(", display=").append(Math.round(system.liveHardware.displayRefreshHz)).append(" Hz")
                    .append(", confidence=").append(system.calSnapshot.confidencePercent).append("% (n=").append(system.calSnapshot.samplesCount).append(")")
                    .append(", weights=[").append(system.calSnapshot.formatWeightsCompact()).append("]\n");
            sb.append("System Flags: powerSave=").append(system.systemPowerSaveMode)
                    .append(", doze=").append(system.deviceIdleMode)
                    .append(", standbyBucket=").append(formatAppStandbyBucket(system.standbyBucket))
                    .append(", unrestricted=").append(system.ignoringBatteryOptimizations)
                    .append(", thermal=").append(system.thermalStatus)
                    .append(", autoEco=").append(MirrlyPowerPolicy.isAutoEcoActive()).append("\n");
            sb.append("Push KeepAlive: ").append(MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes())
                    .append("m, wakeups=").append(pushWakeups)
                    .append(", wakeLockMs=").append(pushWakeLockMs).append("\n");
            sb.append("Modules:\n");
            for (ModuleReport m : rankedModules) {
                sb.append("  - ").append(getModuleTitle(m.moduleId)).append(": ")
                        .append(formatPercentCompact(m.batteryPercent))
                        .append(" (share ").append(formatPercentCompact(m.sharePercent))
                        .append(", ").append(String.format(Locale.US, "%.1f mAh", m.uah / 1000.0)).append(")\n");
            }
            return sb.toString();
        }
    }
}
