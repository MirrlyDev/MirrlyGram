package org.telegram.messenger.mirrly;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.SystemClock;
import android.os.Vibrator;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.Charts.data.ChartData;
import org.telegram.ui.StatisticActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates isolated native mirrlyengine benchmark runs alongside Android hardware
 * power/thermal telemetry (BatteryManager, PowerManager, OEM PowerProfile baseline)
 * and prepares JSON/ChartData snapshots for {@code MirrlyEngineBenchmarkActivity}.
 */
public final class MirrlyEngineBenchmarkHelper {

    public static final int PROFILE_QUICK = 0;
    public static final int PROFILE_AB = 1;
    public static final int PROFILE_ENERGY = 2;
    public static final int PROFILE_GAUNTLET = 3;
    public static final int PROFILE_OFFLINE_BATTERY = 4;

    public static final int STATE_IDLE = 0;
    public static final int STATE_BASELINE = 1;
    public static final int STATE_RUNNING = 2;
    public static final int STATE_COMPLETED = 3;
    public static final int STATE_CANCELLED = 4;
    public static final int STATE_ERROR = 5;

    private static final long BASELINE_DURATION_MS = 5000L;
    private static final long BASELINE_OFFLINE_DURATION_MS = 10000L;
    private static final long POLL_INTERVAL_MS = 500L;
    private static final long LIVE_CHART_REFRESH_INTERVAL_MS = 1000L;

    public interface Listener {
        void onBenchmarkStateUpdated(@NonNull BenchmarkUiState state);
    }

    public static final class AbRow {
        public final String title;
        public final String baselineId;
        public final String variantId;
        public final double speedDeltaPct;
        public final double p99DeltaPct;
        public final double cpuPerMbDeltaPct;
        public final String verdict;

        AbRow(
                String title,
                String baselineId,
                String variantId,
                double speedDeltaPct,
                double p99DeltaPct,
                double cpuPerMbDeltaPct,
                String verdict
        ) {
            this.title = title;
            this.baselineId = baselineId;
            this.variantId = variantId;
            this.speedDeltaPct = speedDeltaPct;
            this.p99DeltaPct = p99DeltaPct;
            this.cpuPerMbDeltaPct = cpuPerMbDeltaPct;
            this.verdict = verdict;
        }
    }

    public static final class ScenarioRow {
        public final String id;
        public final String label;
        public final String transport;
        public final String uplink;
        public final double throughputMbps;
        public final double rps;
        public final double latencyP50Ms;
        public final double latencyP99Ms;
        public final double cpuMsPerMb;
        public final double recoveryTtrMs;
        public final long errors;
        public final double rssDeltaMb;
        public final long activeTasksLeaked;
        public final double wakeupRatePerSec;

        ScenarioRow(
                String id,
                String label,
                String transport,
                String uplink,
                double throughputMbps,
                double rps,
                double latencyP50Ms,
                double latencyP99Ms,
                double cpuMsPerMb,
                double recoveryTtrMs,
                long errors,
                double rssDeltaMb,
                long activeTasksLeaked,
                double wakeupRatePerSec
        ) {
            this.id = id;
            this.label = label;
            this.transport = transport;
            this.uplink = uplink;
            this.throughputMbps = throughputMbps;
            this.rps = rps;
            this.latencyP50Ms = latencyP50Ms;
            this.latencyP99Ms = latencyP99Ms;
            this.cpuMsPerMb = cpuMsPerMb;
            this.recoveryTtrMs = recoveryTtrMs;
            this.errors = errors;
            this.rssDeltaMb = rssDeltaMb;
            this.activeTasksLeaked = activeTasksLeaked;
            this.wakeupRatePerSec = wakeupRatePerSec;
        }
    }

    public static final class LiveProbeRow {
        public final int mode;
        public final String domain;
        public final boolean alive;
        public final long rttMs;
        public final String colo;
        public final String stage;
        public final String failure;
        public final int sampleCount;
        public final int successCount;
        public final long minRttMs;
        public final long maxRttMs;
        public final long jitterMs;

        LiveProbeRow(
                int mode,
                String domain,
                boolean alive,
                long rttMs,
                String colo,
                String stage,
                String failure,
                int sampleCount,
                int successCount,
                long minRttMs,
                long maxRttMs,
                long jitterMs
        ) {
            this.mode = mode;
            this.domain = domain;
            this.alive = alive;
            this.rttMs = rttMs;
            this.colo = colo;
            this.stage = stage;
            this.failure = failure;
            this.sampleCount = sampleCount;
            this.successCount = successCount;
            this.minRttMs = minRttMs;
            this.maxRttMs = maxRttMs;
            this.jitterMs = jitterMs;
        }
    }

    public static final class WeakSpotRow {
        public final String id;
        public final String severity;
        public final String title;
        public final String detail;
        public final double metricValue;
        public final double threshold;

        WeakSpotRow(
                String id,
                String severity,
                String title,
                String detail,
                double metricValue,
                double threshold
        ) {
            this.id = id;
            this.severity = severity;
            this.title = title;
            this.detail = detail;
            this.metricValue = metricValue;
            this.threshold = threshold;
        }
    }

    public static final class AndroidPowerMetrics {
        public final boolean isCharging;
        public final double baselineMa;
        public final double avgMa;
        public final double deltaMah;
        public final double mahPer100Mb;
        public final double mwhPer100Mb;
        public final double tempStartC;
        public final double tempEndC;
        public final int thermalStatusStart;
        public final int thermalStatusEnd;
        public final String drainSource;

        AndroidPowerMetrics(
                boolean isCharging,
                double baselineMa,
                double avgMa,
                double deltaMah,
                double mahPer100Mb,
                double mwhPer100Mb,
                double tempStartC,
                double tempEndC,
                int thermalStatusStart,
                int thermalStatusEnd,
                String drainSource
        ) {
            this.isCharging = isCharging;
            this.baselineMa = baselineMa;
            this.avgMa = avgMa;
            this.deltaMah = deltaMah;
            this.mahPer100Mb = mahPer100Mb;
            this.mwhPer100Mb = mwhPer100Mb;
            this.tempStartC = tempStartC;
            this.tempEndC = tempEndC;
            this.thermalStatusStart = thermalStatusStart;
            this.thermalStatusEnd = thermalStatusEnd;
            this.drainSource = drainSource;
        }
    }

    public static final class ChartSample {
        public final long timestampMs;
        public final long throughputMbpsRounded;
        public final long cpuPctRounded;

        ChartSample(long timestampMs, double mbps, double cpuPct) {
            this.timestampMs = timestampMs;
            this.throughputMbpsRounded = Math.max(0L, Math.round(mbps));
            this.cpuPctRounded = Math.max(0L, Math.round(cpuPct));
        }
    }

    public static final class BenchmarkUiState {
        public final int state;
        public final int profile;
        public final boolean includeLiveProbe;
        public final String phase;
        public final double progressPercent;
        public final int baselineRemainingSecs;
        public final long elapsedMs;
        public final int score;
        public final double sustainedMbps;
        public final double chatRps;
        public final double p50Ms;
        public final double p99Ms;
        public final double cpuMsPerMb;
        public final double engineCpuPct;
        public final double recoveryTtrMs;
        public final double throttlingRatio;
        public final long totalErrors;
        public final double offlineWakeupsPerSec;
        public final double chatStarvationRatio;
        public final double maxRssDeltaMb;
        public final long zombieSocketsTotal;
        public final boolean hardwareOfflineVerified;
        @Nullable public final String errorMessage;
        @Nullable public final AndroidPowerMetrics androidPower;
        @NonNull public final List<AbRow> abRows;
        @NonNull public final List<ScenarioRow> scenarioRows;
        @NonNull public final List<LiveProbeRow> liveProbeRows;
        @NonNull public final List<WeakSpotRow> weakSpotRows;
        @Nullable public final StatisticActivity.ChartViewData chartViewData;
        public final int chartGeneration;
        @Nullable public final String enrichedReportJson;

        BenchmarkUiState(
                int state,
                int profile,
                boolean includeLiveProbe,
                String phase,
                double progressPercent,
                int baselineRemainingSecs,
                long elapsedMs,
                int score,
                double sustainedMbps,
                double chatRps,
                double p50Ms,
                double p99Ms,
                double cpuMsPerMb,
                double engineCpuPct,
                double recoveryTtrMs,
                double throttlingRatio,
                long totalErrors,
                @Nullable String errorMessage,
                @Nullable AndroidPowerMetrics androidPower,
                @NonNull List<AbRow> abRows,
                @NonNull List<ScenarioRow> scenarioRows,
                @Nullable StatisticActivity.ChartViewData chartViewData,
                int chartGeneration,
                @Nullable String enrichedReportJson
        ) {
            this(
                    state, profile, includeLiveProbe, phase, progressPercent, baselineRemainingSecs,
                    elapsedMs, score, sustainedMbps, chatRps, p50Ms, p99Ms, cpuMsPerMb, engineCpuPct,
                    recoveryTtrMs, throttlingRatio, totalErrors, 0.0, 1.0, 0.0, 0L, false,
                    errorMessage, androidPower, abRows, scenarioRows, Collections.emptyList(),
                    Collections.emptyList(), chartViewData, chartGeneration, enrichedReportJson
            );
        }

        BenchmarkUiState(
                int state,
                int profile,
                boolean includeLiveProbe,
                String phase,
                double progressPercent,
                int baselineRemainingSecs,
                long elapsedMs,
                int score,
                double sustainedMbps,
                double chatRps,
                double p50Ms,
                double p99Ms,
                double cpuMsPerMb,
                double engineCpuPct,
                double recoveryTtrMs,
                double throttlingRatio,
                long totalErrors,
                double offlineWakeupsPerSec,
                double chatStarvationRatio,
                double maxRssDeltaMb,
                long zombieSocketsTotal,
                boolean hardwareOfflineVerified,
                @Nullable String errorMessage,
                @Nullable AndroidPowerMetrics androidPower,
                @NonNull List<AbRow> abRows,
                @NonNull List<ScenarioRow> scenarioRows,
                @NonNull List<LiveProbeRow> liveProbeRows,
                @NonNull List<WeakSpotRow> weakSpotRows,
                @Nullable StatisticActivity.ChartViewData chartViewData,
                int chartGeneration,
                @Nullable String enrichedReportJson
        ) {
            this.state = state;
            this.profile = profile;
            this.includeLiveProbe = includeLiveProbe;
            this.phase = phase;
            this.progressPercent = progressPercent;
            this.baselineRemainingSecs = baselineRemainingSecs;
            this.elapsedMs = elapsedMs;
            this.score = score;
            this.sustainedMbps = sustainedMbps;
            this.chatRps = chatRps;
            this.p50Ms = p50Ms;
            this.p99Ms = p99Ms;
            this.cpuMsPerMb = cpuMsPerMb;
            this.engineCpuPct = engineCpuPct;
            this.recoveryTtrMs = recoveryTtrMs;
            this.throttlingRatio = throttlingRatio;
            this.totalErrors = totalErrors;
            this.offlineWakeupsPerSec = offlineWakeupsPerSec;
            this.chatStarvationRatio = chatStarvationRatio;
            this.maxRssDeltaMb = maxRssDeltaMb;
            this.zombieSocketsTotal = zombieSocketsTotal;
            this.hardwareOfflineVerified = hardwareOfflineVerified;
            this.errorMessage = errorMessage;
            this.androidPower = androidPower;
            this.abRows = abRows;
            this.scenarioRows = scenarioRows;
            this.liveProbeRows = liveProbeRows;
            this.weakSpotRows = weakSpotRows;
            this.chartViewData = chartViewData;
            this.chartGeneration = chartGeneration;
            this.enrichedReportJson = enrichedReportJson;
        }

        public boolean isBusy() {
            return state == STATE_BASELINE || state == STATE_RUNNING;
        }
    }

    private static volatile MirrlyEngineBenchmarkHelper instance;

    public static MirrlyEngineBenchmarkHelper getInstance() {
        MirrlyEngineBenchmarkHelper local = instance;
        if (local == null) {
            synchronized (MirrlyEngineBenchmarkHelper.class) {
                local = instance;
                if (local == null) {
                    local = new MirrlyEngineBenchmarkHelper();
                    instance = local;
                }
            }
        }
        return local;
    }

    private final DispatchQueue benchQueue = new DispatchQueue("mirrlyEngineBenchPoller");
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean runActive = new AtomicBoolean(false);
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    private volatile int selectedProfile = PROFILE_AB;
    private volatile boolean includeLiveProbe = false;
    private volatile int chartGeneration = 0;
    private volatile BenchmarkUiState currentState;

    private MirrlyEngineBenchmarkHelper() {
        currentState = createIdleState();
    }

    private BenchmarkUiState createIdleState() {
        return new BenchmarkUiState(
                STATE_IDLE,
                selectedProfile,
                includeLiveProbe,
                "idle",
                0.0,
                0,
                0L,
                0,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                0L,
                null,
                null,
                Collections.emptyList(),
                Collections.emptyList(),
                null,
                chartGeneration,
                null
        );
    }

    @NonNull
    public BenchmarkUiState getState() {
        return currentState;
    }

    public int getSelectedProfile() {
        return selectedProfile;
    }

    public void setSelectedProfile(int profile) {
        if (profile < PROFILE_QUICK || profile > PROFILE_OFFLINE_BATTERY) {
            profile = PROFILE_AB;
        }
        selectedProfile = profile;
        BenchmarkUiState cur = currentState;
        if (!cur.isBusy()) {
            publishState(new BenchmarkUiState(
                    cur.state,
                    selectedProfile,
                    includeLiveProbe,
                    cur.phase,
                    cur.progressPercent,
                    cur.baselineRemainingSecs,
                    cur.elapsedMs,
                    cur.score,
                    cur.sustainedMbps,
                    cur.chatRps,
                    cur.p50Ms,
                    cur.p99Ms,
                    cur.cpuMsPerMb,
                    cur.engineCpuPct,
                    cur.recoveryTtrMs,
                    cur.throttlingRatio,
                    cur.totalErrors,
                    cur.offlineWakeupsPerSec,
                    cur.chatStarvationRatio,
                    cur.maxRssDeltaMb,
                    cur.zombieSocketsTotal,
                    cur.hardwareOfflineVerified,
                    cur.errorMessage,
                    cur.androidPower,
                    cur.abRows,
                    cur.scenarioRows,
                    cur.liveProbeRows,
                    cur.weakSpotRows,
                    cur.chartViewData,
                    cur.chartGeneration,
                    cur.enrichedReportJson
            ));
        }
    }

    public boolean isIncludeLiveProbe() {
        return includeLiveProbe;
    }

    public void setIncludeLiveProbe(boolean include) {
        includeLiveProbe = include;
        BenchmarkUiState cur = currentState;
        if (!cur.isBusy()) {
            publishState(new BenchmarkUiState(
                    cur.state,
                    selectedProfile,
                    includeLiveProbe,
                    cur.phase,
                    cur.progressPercent,
                    cur.baselineRemainingSecs,
                    cur.elapsedMs,
                    cur.score,
                    cur.sustainedMbps,
                    cur.chatRps,
                    cur.p50Ms,
                    cur.p99Ms,
                    cur.cpuMsPerMb,
                    cur.engineCpuPct,
                    cur.recoveryTtrMs,
                    cur.throttlingRatio,
                    cur.totalErrors,
                    cur.offlineWakeupsPerSec,
                    cur.chatStarvationRatio,
                    cur.maxRssDeltaMb,
                    cur.zombieSocketsTotal,
                    cur.hardwareOfflineVerified,
                    cur.errorMessage,
                    cur.androidPower,
                    cur.abRows,
                    cur.scenarioRows,
                    cur.liveProbeRows,
                    cur.weakSpotRows,
                    cur.chartViewData,
                    cur.chartGeneration,
                    cur.enrichedReportJson
            ));
        }
    }

    public static boolean isDevicePhysicallyOffline() {
        try {
            Context ctx = ApplicationLoader.applicationContext;
            if (ctx == null) {
                return false;
            }
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                if (active != null) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                    if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        return false;
                    }
                }
                Network[] all = cm.getAllNetworks();
                if (all != null) {
                    for (Network n : all) {
                        if (n == null) continue;
                        NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                        if (caps != null
                                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                                && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                                || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                            return false;
                        }
                    }
                }
                return true;
            } else {
                NetworkInfo info = cm.getActiveNetworkInfo();
                return info == null || !info.isConnected();
            }
        } catch (Throwable t) {
            FileLog.e(t);
            return false;
        }
    }

    public void addListener(@NonNull Listener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(@NonNull Listener listener) {
        listeners.remove(listener);
    }

    public boolean isRunning() {
        return runActive.get();
    }

    public void start() {
        if (!runActive.compareAndSet(false, true)) {
            return;
        }
        cancelRequested.set(false);
        final int runProfile = selectedProfile;
        final boolean runLiveProbe = includeLiveProbe;

        benchQueue.postRunnable(() -> executeBenchmarkRun(runProfile, runLiveProbe));
    }

    public void cancel() {
        cancelRequested.set(true);
        MirrlyEngineController.stopBenchmark();
        MirrlyPowerPolicy.setBenchmarkThermalHold(false);
    }

    private void executeBenchmarkRun(int profile, boolean withLiveProbe) {
        MirrlyPowerTelemetry.SystemPowerSnapshot baselineSnap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
        MirrlyPowerTelemetry.SystemPowerSnapshot lastSnap = baselineSnap;
        boolean thermalHoldAcquired = false;

        try {
            // 1. Hardware quiet baseline (10s for offline battery mode, 5s otherwise)
            final long baselineTargetMs = (profile == PROFILE_OFFLINE_BATTERY)
                    ? BASELINE_OFFLINE_DURATION_MS
                    : BASELINE_DURATION_MS;
            double baseCurrentSumMa = 0.0;
            int baseCurrentSamples = 0;
            long baselineStartEl = SystemClock.elapsedRealtime();

            while (!cancelRequested.get()) {
                long elapsed = SystemClock.elapsedRealtime() - baselineStartEl;
                int remainSecs = (int) Math.ceil(Math.max(0L, baselineTargetMs - elapsed) / 1000.0);

                MirrlyPowerTelemetry.refreshLiveSensorsAsync(s -> {});
                MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
                if (snap != null) {
                    baselineSnap = snap;
                    lastSnap = snap;
                    if (!snap.isCharging && snap.currentNowMa != 0f) {
                        baseCurrentSumMa += Math.abs(snap.currentNowMa);
                        baseCurrentSamples++;
                    }
                }

                publishState(new BenchmarkUiState(
                        STATE_BASELINE,
                        profile,
                        withLiveProbe,
                        "baseline",
                        0.0,
                        Math.max(1, remainSecs),
                        0L,
                        0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0L,
                        null,
                        null,
                        Collections.emptyList(),
                        Collections.emptyList(),
                        null,
                        chartGeneration,
                        null
                ));

                if (elapsed >= baselineTargetMs) {
                    break;
                }
                sleepQuietly(800L);
            }

            if (cancelRequested.get()) {
                publishTerminalCancelled(profile, withLiveProbe);
                return;
            }

            double baselineMa = baseCurrentSamples > 0
                    ? (baseCurrentSumMa / baseCurrentSamples)
                    : (baselineSnap != null && !baselineSnap.isCharging ? Math.abs(baselineSnap.currentNowMa) : 0.0);
            final long startChargeUah = baselineSnap != null ? baselineSnap.chargeCounterUah : -1L;
            final int startTempTenths = baselineSnap != null ? baselineSnap.tempTenthsC : 0;
            final int startThermalStatus = baselineSnap != null ? baselineSnap.thermalStatus : 0;
            final int startVoltageMv = baselineSnap != null && baselineSnap.voltageMv > 0 ? baselineSnap.voltageMv : 3850;
            final boolean wasChargingInitially = baselineSnap != null && baselineSnap.isCharging;

            // 2. Engage thermal hold so Auto-Eco doesn't alter engine behavior mid-measurement
            MirrlyPowerPolicy.setBenchmarkThermalHold(true);
            thermalHoldAcquired = true;

            String modeStr;
            switch (profile) {
                case PROFILE_QUICK:
                    modeStr = "quick";
                    break;
                case PROFILE_ENERGY:
                    modeStr = "energy_soak";
                    break;
                case PROFILE_GAUNTLET:
                    modeStr = "gauntlet";
                    break;
                case PROFILE_OFFLINE_BATTERY:
                    modeStr = "offline_battery";
                    break;
                case PROFILE_AB:
                default:
                    modeStr = "ab_compare";
                    break;
            }

            boolean offlineConfirmed = isDevicePhysicallyOffline();
            JSONObject cfgJson = new JSONObject();
            cfgJson.put("mode", modeStr);
            if (profile == PROFILE_OFFLINE_BATTERY) {
                cfgJson.put("duration_secs", 90);
            }
            cfgJson.put("include_micro", true);
            cfgJson.put("include_live_probe", withLiveProbe);
            cfgJson.put("device_offline_confirmed", offlineConfirmed);
            if (withLiveProbe && !offlineConfirmed) {
                MirrlyConfig.load();
                String domain = MirrlyConfig.cfProxyEnabled
                        ? MirrlyConfig.sanitizeWorkerDomain(MirrlyConfig.workerDomain)
                        : "";
                if (!TextUtils.isEmpty(domain)) {
                    cfgJson.put("live_probe_domain", domain.trim());
                }
            }
            String deviceLabel = (Build.MANUFACTURER + " " + Build.MODEL).trim();
            if (!TextUtils.isEmpty(deviceLabel)) {
                cfgJson.put("device_label", deviceLabel);
            }

            int startRc = MirrlyEngineController.startBenchmark(cfgJson.toString());
            if (startRc < 0) {
                publishTerminalError(profile, withLiveProbe, "failed to start native benchmark (" + startRc + ")");
                return;
            }

            // 3. Poll native benchmark status & hardware sensors concurrently
            final List<ChartSample> liveSamples = new ArrayList<>();
            long wallBaseMs = System.currentTimeMillis();
            long lastChartRebuildMs = 0L;
            StatisticActivity.ChartViewData liveChartViewData = null;

            double runCurrentSumMa = 0.0;
            int runCurrentSamples = 0;
            boolean sawCharging = wasChargingInitially;
            int endVoltageMv = startVoltageMv;
            int endTempTenths = startTempTenths;
            int endThermalStatus = startThermalStatus;
            long endChargeUah = startChargeUah;

            while (true) {
                if (cancelRequested.get()) {
                    MirrlyEngineController.stopBenchmark();
                    publishTerminalCancelled(profile, withLiveProbe);
                    return;
                }

                MirrlyPowerTelemetry.refreshLiveSensorsAsync(s -> {});
                MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
                if (snap != null) {
                    lastSnap = snap;
                    if (snap.isCharging) {
                        sawCharging = true;
                    } else if (snap.currentNowMa != 0f) {
                        runCurrentSumMa += Math.abs(snap.currentNowMa);
                        runCurrentSamples++;
                    }
                    if (snap.voltageMv > 0) {
                        endVoltageMv = snap.voltageMv;
                    }
                    if (snap.tempTenthsC > 0) {
                        endTempTenths = snap.tempTenthsC;
                    }
                    endThermalStatus = Math.max(endThermalStatus, snap.thermalStatus);
                    if (snap.chargeCounterUah > 0) {
                        endChargeUah = snap.chargeCounterUah;
                    }
                }

                String statusRaw = MirrlyEngineController.getBenchmarkStatusJson();
                JSONObject statusObj = new JSONObject(statusRaw);
                String stateStr = statusObj.optString("state", "error");
                String phase = statusObj.optString("phase", "running");
                double progressPct = statusObj.optDouble("progress_percent", 0.0);
                long elapsedMs = statusObj.optLong("elapsed_ms", 0L);
                double liveMbps = statusObj.optDouble("live_throughput_mbps", 0.0);
                double liveRps = statusObj.optDouble("live_rps", 0.0);
                double liveP50 = statusObj.optDouble("live_p50_ms", 0.0);
                double liveP99 = statusObj.optDouble("live_p99_ms", 0.0);
                double liveCpuPct = statusObj.optDouble("live_engine_cpu_pct", 0.0);

                if ("completed".equals(stateStr)) {
                    JSONObject reportObj = statusObj.optJSONObject("report");
                    if (reportObj == null) {
                        publishTerminalError(profile, withLiveProbe, "empty benchmark report");
                        return;
                    }
                    handleCompletedReport(
                            profile,
                            withLiveProbe,
                            reportObj,
                            sawCharging,
                            baselineMa,
                            runCurrentSamples > 0 ? (runCurrentSumMa / runCurrentSamples) : baselineMa,
                            startChargeUah,
                            endChargeUah,
                            endVoltageMv,
                            startTempTenths / 10.0,
                            endTempTenths / 10.0,
                            startThermalStatus,
                            endThermalStatus
                    );
                    return;
                } else if ("cancelled".equals(stateStr)) {
                    publishTerminalCancelled(profile, withLiveProbe);
                    return;
                } else if ("error".equals(stateStr)) {
                    String err = statusObj.optString("error", "native benchmark error");
                    publishTerminalError(profile, withLiveProbe, err);
                    return;
                }

                long sampleX = wallBaseMs + Math.max(1000L, liveSamples.size() * 1000L);
                liveSamples.add(new ChartSample(sampleX, liveMbps, liveCpuPct));
                long nowEl = SystemClock.elapsedRealtime();
                if (liveSamples.size() >= 2 && (nowEl - lastChartRebuildMs >= LIVE_CHART_REFRESH_INTERVAL_MS)) {
                    lastChartRebuildMs = nowEl;
                    chartGeneration++;
                    liveChartViewData = buildChartViewDataFromSamples(liveSamples);
                }

                publishState(new BenchmarkUiState(
                        STATE_RUNNING,
                        profile,
                        withLiveProbe,
                        phase,
                        progressPct,
                        0,
                        elapsedMs,
                        0,
                        liveMbps,
                        liveRps,
                        liveP50,
                        liveP99,
                        0.0,
                        liveCpuPct,
                        0.0,
                        0.0,
                        0L,
                        null,
                        null,
                        Collections.emptyList(),
                        Collections.emptyList(),
                        liveChartViewData,
                        chartGeneration,
                        null
                ));

                sleepQuietly(POLL_INTERVAL_MS);
            }
        } catch (Throwable t) {
            FileLog.e(t);
            publishTerminalError(profile, withLiveProbe, t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
        } finally {
            if (thermalHoldAcquired) {
                MirrlyPowerPolicy.setBenchmarkThermalHold(false);
            }
            runActive.set(false);
        }
    }

    private void handleCompletedReport(
            int profile,
            boolean withLiveProbe,
            @NonNull JSONObject reportObj,
            boolean isCharging,
            double baselineMa,
            double avgMa,
            long startChargeUah,
            long endChargeUah,
            int voltageMv,
            double tempStartC,
            double tempEndC,
            int thermalStart,
            int thermalEnd
    ) {
        JSONObject summaryObj = reportObj.optJSONObject("summary");
        int score = summaryObj != null ? summaryObj.optInt("score", 0) : 0;
        double sustainedMbps = summaryObj != null ? summaryObj.optDouble("sustained_mbps", 0.0) : 0.0;
        double chatRps = summaryObj != null ? summaryObj.optDouble("chat_rps", 0.0) : 0.0;
        double p50Ms = summaryObj != null ? summaryObj.optDouble("p50_ms", 0.0) : 0.0;
        double p99Ms = summaryObj != null ? summaryObj.optDouble("p99_ms", 0.0) : 0.0;
        double cpuMsPerMb = summaryObj != null ? summaryObj.optDouble("cpu_ms_per_mb", 0.0) : 0.0;
        double avgEngineCpuPct = summaryObj != null ? summaryObj.optDouble("avg_engine_cpu_pct", 0.0) : 0.0;
        double recoveryTtrMs = summaryObj != null ? summaryObj.optDouble("recovery_ttr_ms", 0.0) : 0.0;
        double throttlingRatio = summaryObj != null ? summaryObj.optDouble("throttling_ratio", 0.0) : 0.0;
        long totalErrors = summaryObj != null ? summaryObj.optLong("total_errors", 0L) : 0L;
        double offlineWakeupsPerSec = summaryObj != null ? summaryObj.optDouble("offline_wakeups_per_sec", 0.0) : 0.0;
        double chatStarvationRatio = summaryObj != null ? summaryObj.optDouble("chat_starvation_ratio", 1.0) : 1.0;
        double maxRssDeltaMb = summaryObj != null ? summaryObj.optDouble("max_rss_delta_mb", 0.0) : 0.0;
        long zombieSocketsTotal = summaryObj != null ? summaryObj.optLong("zombie_sockets_total", 0L) : 0L;
        boolean hardwareOfflineVerified = reportObj.optBoolean("hardware_offline_verified", false);

        long totalDurationMs = Math.max(1L, reportObj.optLong("total_duration_ms", 1L));
        long startedAtMs = reportObj.optLong("started_at_unix_ms", System.currentTimeMillis());

        List<ScenarioRow> scenarioRows = new ArrayList<>();
        List<ChartSample> reportChartSamples = new ArrayList<>();
        long runningBytes = 0L;
        double runningEngineCpuMs = 0.0;
        long cumOffsetMs = 0L;

        JSONArray scenariosArr = reportObj.optJSONArray("scenarios");
        if (scenariosArr != null) {
            for (int i = 0; i < scenariosArr.length(); i++) {
                JSONObject sc = scenariosArr.optJSONObject(i);
                if (sc == null) {
                    continue;
                }
                long tx = sc.optLong("bytes_tx", 0L);
                long rx = sc.optLong("bytes_rx", 0L);
                runningBytes += Math.max(0L, tx + rx);
                runningEngineCpuMs += Math.max(0.0, sc.optDouble("engine_cpu_ms", 0.0));

                double ttr = sc.isNull("recovery_ttr_ms") ? 0.0 : sc.optDouble("recovery_ttr_ms", 0.0);
                scenarioRows.add(new ScenarioRow(
                        sc.optString("id", ""),
                        sc.optString("label", ""),
                        sc.optString("transport", ""),
                        sc.optString("uplink", ""),
                        sc.optDouble("throughput_mbps", 0.0),
                        sc.optDouble("rps", 0.0),
                        sc.optDouble("latency_p50_ms", 0.0),
                        sc.optDouble("latency_p99_ms", 0.0),
                        sc.optDouble("cpu_ms_per_mb", 0.0),
                        ttr,
                        sc.optLong("errors", 0L),
                        sc.optDouble("rss_delta_mb", 0.0),
                        sc.optLong("active_tasks_leaked", 0L),
                        sc.optDouble("wakeup_rate_per_sec", 0.0)
                ));

                JSONArray ts = sc.optJSONArray("timeseries");
                if (ts != null) {
                    for (int j = 0; j < ts.length(); j++) {
                        JSONObject pt = ts.optJSONObject(j);
                        if (pt == null) {
                            continue;
                        }
                        long ptX = startedAtMs + cumOffsetMs + Math.max(0L, pt.optLong("t_ms", 0L));
                        reportChartSamples.add(new ChartSample(
                                ptX,
                                pt.optDouble("mbps", 0.0),
                                pt.optDouble("cpu_pct", 0.0)
                        ));
                    }
                }
                cumOffsetMs += Math.max(200L, sc.optLong("duration_ms", 200L));
            }
        }

        List<LiveProbeRow> liveProbeRows = new ArrayList<>();
        JSONArray liveArr = reportObj.optJSONArray("live_probes");
        if (liveArr != null) {
            for (int i = 0; i < liveArr.length(); i++) {
                JSONObject lp = liveArr.optJSONObject(i);
                if (lp == null) {
                    continue;
                }
                boolean alive = lp.optBoolean("alive", false);
                long rtt = lp.optLong("rtt_ms", 0L);
                liveProbeRows.add(new LiveProbeRow(
                        lp.optInt("mode", 0),
                        lp.optString("domain", ""),
                        alive,
                        rtt,
                        lp.optString("colo", ""),
                        lp.optString("stage", ""),
                        lp.optString("failure", ""),
                        lp.optInt("sample_count", 1),
                        lp.optInt("success_count", alive ? 1 : 0),
                        lp.optLong("min_rtt_ms", rtt),
                        lp.optLong("max_rtt_ms", rtt),
                        lp.optLong("jitter_ms", 0L)
                ));
            }
        }

        List<WeakSpotRow> weakSpotRows = new ArrayList<>();
        JSONArray diagArr = reportObj.optJSONArray("diagnostics");
        if (diagArr != null) {
            for (int i = 0; i < diagArr.length(); i++) {
                JSONObject d = diagArr.optJSONObject(i);
                if (d == null) {
                    continue;
                }
                weakSpotRows.add(new WeakSpotRow(
                        d.optString("id", ""),
                        d.optString("severity", "pass"),
                        d.optString("title", ""),
                        d.optString("detail", ""),
                        d.optDouble("metric_value", 0.0),
                        d.optDouble("threshold", 0.0)
                ));
            }
        }

        List<AbRow> abRows = new ArrayList<>();
        JSONArray abArr = reportObj.optJSONArray("ab_comparisons");
        if (abArr != null) {
            for (int i = 0; i < abArr.length(); i++) {
                JSONObject ab = abArr.optJSONObject(i);
                if (ab == null) {
                    continue;
                }
                abRows.add(new AbRow(
                        ab.optString("title", ""),
                        ab.optString("baseline_id", ""),
                        ab.optString("variant_id", ""),
                        ab.optDouble("speed_delta_pct", 0.0),
                        ab.optDouble("p99_delta_pct", 0.0),
                        ab.optDouble("cpu_per_mb_delta_pct", 0.0),
                        ab.optString("verdict", "")
                ));
            }
        }

        // Compute honest CPU-model & hardware drain metrics
        double oemCpuMa = MirrlyPowerTelemetry.getOemCpuActiveMa();
        double cpuModelMah = (runningEngineCpuMs / 3_600_000.0) * oemCpuMa;
        double deltaMah;
        String drainSource;
        if (!isCharging && startChargeUah > 0 && endChargeUah > 0 && startChargeUah > endChargeUah) {
            deltaMah = (startChargeUah - endChargeUah) / 1000.0;
            drainSource = "coulomb";
        } else if (!isCharging && avgMa > baselineMa && baselineMa > 0.0) {
            deltaMah = (avgMa - baselineMa) * (totalDurationMs / 3_600_000.0);
            drainSource = "current_delta";
        } else {
            deltaMah = cpuModelMah;
            drainSource = isCharging ? "cpu_model_charging" : "cpu_model";
        }

        double effectiveMah = (!isCharging && "coulomb".equals(drainSource) && deltaMah > 0.05)
                ? deltaMah
                : Math.max(cpuModelMah, (!isCharging && avgMa > baselineMa) ? ((avgMa - baselineMa) * (totalDurationMs / 3_600_000.0)) : cpuModelMah);
        double totalMb = runningBytes / (1024.0 * 1024.0);
        double mahPer100Mb = totalMb > 0.1 ? (effectiveMah * 100.0 / totalMb) : 0.0;
        double voltageV = (voltageMv > 0 ? voltageMv : 3850) / 1000.0;
        double mwhPer100Mb = mahPer100Mb * voltageV;

        AndroidPowerMetrics powerMetrics = new AndroidPowerMetrics(
                isCharging,
                baselineMa,
                avgMa,
                deltaMah,
                mahPer100Mb,
                mwhPer100Mb,
                tempStartC,
                tempEndC,
                thermalStart,
                thermalEnd,
                drainSource
        );

        String enrichedJson = reportObj.toString();
        try {
            JSONObject pwrJson = new JSONObject();
            pwrJson.put("is_charging", isCharging);
            pwrJson.put("baseline_ma", round2(baselineMa));
            pwrJson.put("avg_ma", round2(avgMa));
            pwrJson.put("delta_mah", round3(deltaMah));
            pwrJson.put("mah_per_100mb", round3(mahPer100Mb));
            pwrJson.put("mwh_per_100mb", round2(mwhPer100Mb));
            pwrJson.put("temp_start_c", round1(tempStartC));
            pwrJson.put("temp_end_c", round1(tempEndC));
            pwrJson.put("thermal_status_start", thermalStart);
            pwrJson.put("thermal_status_end", thermalEnd);
            pwrJson.put("drain_source", drainSource);
            reportObj.put("android_power", pwrJson);
            enrichedJson = reportObj.toString(2);
        } catch (Throwable t) {
            FileLog.e(t);
        }

        chartGeneration++;
        StatisticActivity.ChartViewData chartViewData = buildChartViewDataFromSamples(reportChartSamples);

        publishState(new BenchmarkUiState(
                STATE_COMPLETED,
                profile,
                withLiveProbe,
                "completed",
                100.0,
                0,
                totalDurationMs,
                score,
                sustainedMbps,
                chatRps,
                p50Ms,
                p99Ms,
                cpuMsPerMb,
                avgEngineCpuPct,
                recoveryTtrMs,
                throttlingRatio,
                totalErrors,
                offlineWakeupsPerSec,
                chatStarvationRatio,
                maxRssDeltaMb,
                zombieSocketsTotal,
                hardwareOfflineVerified,
                null,
                powerMetrics,
                Collections.unmodifiableList(abRows),
                Collections.unmodifiableList(scenarioRows),
                Collections.unmodifiableList(liveProbeRows),
                Collections.unmodifiableList(weakSpotRows),
                chartViewData,
                chartGeneration,
                enrichedJson
        ));

        if (profile == PROFILE_GAUNTLET || profile == PROFILE_OFFLINE_BATTERY) {
            try {
                Context ctx = ApplicationLoader.applicationContext;
                if (ctx != null) {
                    Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                    MirrlyHaptics.vibrate(v, 45L);
                }
            } catch (Throwable ignore) {
            }
        }
    }

    @Nullable
    private static StatisticActivity.ChartViewData buildChartViewDataFromSamples(@NonNull List<ChartSample> samples) {
        if (samples.size() < 2) {
            return null;
        }
        try {
            JSONArray xCol = new JSONArray();
            xCol.put("x");
            JSONArray mbpsCol = new JSONArray();
            mbpsCol.put("y0");
            JSONArray cpuCol = new JSONArray();
            cpuCol.put("y1");

            long prevX = Long.MIN_VALUE;
            for (ChartSample s : samples) {
                long x = s.timestampMs;
                if (x <= prevX) {
                    x = prevX + 10L;
                }
                prevX = x;
                xCol.put(x);
                mbpsCol.put(s.throughputMbpsRounded);
                cpuCol.put(s.cpuPctRounded);
            }

            JSONArray columns = new JSONArray();
            columns.put(xCol);
            columns.put(mbpsCol);
            columns.put(cpuCol);

            JSONObject colors = new JSONObject();
            colors.put("y0", "blue#32A7F5");
            colors.put("y1", "orange#F79E39");

            JSONObject names = new JSONObject();
            names.put("y0", LocaleController.getString(R.string.MirrlyBenchChartThroughputSeries));
            names.put("y1", LocaleController.getString(R.string.MirrlyBenchChartCpuSeries));

            JSONObject root = new JSONObject();
            root.put("columns", columns);
            root.put("colors", colors);
            root.put("names", names);
            root.put("yTickFormatter", "");
            root.put("yTooltipFormatter", "");
            root.put("xTickFormatter", "");
            root.put("xTooltipFormatter", "");

            ChartData cd = new ChartData(root);
            if (cd.x == null || cd.x.length < 2 || cd.lines == null || cd.lines.isEmpty()) {
                return null;
            }
            StatisticActivity.ChartViewData vd = new StatisticActivity.ChartViewData(
                    LocaleController.getString(R.string.MirrlyBenchChartTitle),
                    0
            );
            vd.showAll = true;
            vd.useHourFormat = true;
            vd.chartData = cd;
            vd.isEmpty = false;
            return vd;
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private void publishTerminalCancelled(int profile, boolean withLiveProbe) {
        BenchmarkUiState prev = currentState;
        publishState(new BenchmarkUiState(
                STATE_CANCELLED,
                profile,
                withLiveProbe,
                "cancelled",
                0.0,
                0,
                0L,
                prev.score,
                prev.sustainedMbps,
                prev.chatRps,
                prev.p50Ms,
                prev.p99Ms,
                prev.cpuMsPerMb,
                prev.engineCpuPct,
                prev.recoveryTtrMs,
                prev.throttlingRatio,
                prev.totalErrors,
                prev.offlineWakeupsPerSec,
                prev.chatStarvationRatio,
                prev.maxRssDeltaMb,
                prev.zombieSocketsTotal,
                prev.hardwareOfflineVerified,
                null,
                prev.androidPower,
                prev.abRows,
                prev.scenarioRows,
                prev.liveProbeRows,
                prev.weakSpotRows,
                prev.chartViewData,
                prev.chartGeneration,
                prev.enrichedReportJson
        ));
    }

    private void publishTerminalError(int profile, boolean withLiveProbe, @NonNull String error) {
        BenchmarkUiState prev = currentState;
        publishState(new BenchmarkUiState(
                STATE_ERROR,
                profile,
                withLiveProbe,
                "error",
                0.0,
                0,
                0L,
                prev.score,
                prev.sustainedMbps,
                prev.chatRps,
                prev.p50Ms,
                prev.p99Ms,
                prev.cpuMsPerMb,
                prev.engineCpuPct,
                prev.recoveryTtrMs,
                prev.throttlingRatio,
                prev.totalErrors,
                prev.offlineWakeupsPerSec,
                prev.chatStarvationRatio,
                prev.maxRssDeltaMb,
                prev.zombieSocketsTotal,
                prev.hardwareOfflineVerified,
                error,
                prev.androidPower,
                prev.abRows,
                prev.scenarioRows,
                prev.liveProbeRows,
                prev.weakSpotRows,
                prev.chartViewData,
                prev.chartGeneration,
                prev.enrichedReportJson
        ));
    }

    private void publishState(@NonNull BenchmarkUiState state) {
        currentState = state;
        AndroidUtilities.runOnUIThread(() -> {
            for (Listener l : listeners) {
                try {
                    l.onBenchmarkStateUpdated(state);
                } catch (Throwable t) {
                    FileLog.e(t);
                }
            }
        });
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignore) {
            Thread.currentThread().interrupt();
        }
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
