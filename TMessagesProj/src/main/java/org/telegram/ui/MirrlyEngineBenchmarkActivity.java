package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyEngineBenchmarkHelper;
import org.telegram.messenger.mirrly.MirrlyEngineBenchmarkHelper.AbRow;
import org.telegram.messenger.mirrly.MirrlyEngineBenchmarkHelper.AndroidPowerMetrics;
import org.telegram.messenger.mirrly.MirrlyEngineBenchmarkHelper.BenchmarkUiState;
import org.telegram.messenger.mirrly.MirrlyEngineBenchmarkHelper.LiveProbeRow;
import org.telegram.messenger.mirrly.MirrlyEngineBenchmarkHelper.ScenarioRow;
import org.telegram.messenger.mirrly.MirrlyEngineBenchmarkHelper.WeakSpotRow;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry.SystemPowerSnapshot;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Charts.BaseChartView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Objects;

/**
 * Interactive isolated mirrlyengine benchmark & energy profiler built strictly with
 * native Telegram components ({@link MirrlyBaseSettingsFragment}, {@link UniversalRecyclerView},
 * {@link StatisticActivity.BaseChartCell}, {@link MirrlyUiKit.ValueRowCell}, {@link BulletinFactory}).
 */
public class MirrlyEngineBenchmarkActivity extends MirrlyBaseSettingsFragment
        implements MirrlyEngineBenchmarkHelper.Listener, NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_MODE_SLIDE = 2;
    private static final int ID_LIVE_PROBE = 3;
    private static final int ID_RUN_ACTION = 4;
    private static final int ID_MODE_SHADOW = 5;

    private static final int ID_KPI_SCORE = 10;
    private static final int ID_KPI_THROUGHPUT = 11;
    private static final int ID_KPI_CHAT_RPS = 12;
    private static final int ID_KPI_LATENCY = 13;
    private static final int ID_KPI_CPU_COST = 14;
    private static final int ID_KPI_ENERGY = 15;
    private static final int ID_KPI_THERMAL = 16;
    private static final int ID_KPI_RECOVERY = 17;
    private static final int ID_KPI_OFFLINE_WU = 18;
    private static final int ID_KPI_STARVATION = 19;
    private static final int ID_KPI_RSS_ZOMBIES = 21;

    private static final int ID_CHART_TIMELINE = 20;

    private static final int ID_COPY_JSON = 30;
    private static final int ID_EXPORT_SHADOW = 31;

    private static final int ID_AB_BASE = 100;
    private static final int ID_SCENARIO_BASE = 200;
    private static final int ID_LIVE_PROBE_BASE = 300;
    private static final int ID_WEAK_SPOT_BASE = 400;

    private final MirrlyEngineBenchmarkHelper helper = MirrlyEngineBenchmarkHelper.getInstance();
    private BaseChartView.SharedUiComponents chartSharedUi;
    private int lastTerminalStateNotified = MirrlyEngineBenchmarkHelper.STATE_IDLE;

    @Override
    public boolean onFragmentCreate() {
        if (!super.onFragmentCreate()) {
            return false;
        }
        helper.addListener(this);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyPowerStatsUpdated);
        MirrlyPowerTelemetry.refreshLiveSensorsAsync(s -> {
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(false);
            }
        });
        return true;
    }

    @Override
    public void onFragmentDestroy() {
        helper.removeListener(this);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyPowerStatsUpdated);
        if (helper.isRunning()) {
            helper.cancel();
        }
        super.onFragmentDestroy();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.mirrlyPowerStatsUpdated) {
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(false);
            }
        }
    }

    @Override
    public void onBenchmarkStateUpdated(@NonNull BenchmarkUiState state) {
        if (getParentActivity() == null || isFinishing()) {
            return;
        }
        if (state.state != lastTerminalStateNotified) {
            lastTerminalStateNotified = state.state;
            if (state.state == MirrlyEngineBenchmarkHelper.STATE_COMPLETED) {
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.formatString("MirrlyBenchCompletedToast", R.string.MirrlyBenchCompletedToast, state.score)
                ).show();
            } else if (state.state == MirrlyEngineBenchmarkHelper.STATE_CANCELLED) {
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(R.string.MirrlyBenchCancelledToast)
                ).show();
            } else if (state.state == MirrlyEngineBenchmarkHelper.STATE_ERROR) {
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.formatString("MirrlyBenchFailedToast", R.string.MirrlyBenchFailedToast,
                                state.errorMessage != null ? state.errorMessage : "")
                ).show();
            }
        }
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(!state.isBusy());
        }
    }

    @Override
    protected boolean shouldForceActionBarTitle() {
        return false;
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyBenchTitle);
    }

    private CharSequence buildHeroSubtitle(@NonNull BenchmarkUiState state) {
        if (state.state == MirrlyEngineBenchmarkHelper.STATE_BASELINE) {
            return LocaleController.formatString(
                    "MirrlyBenchBaselinePhase",
                    R.string.MirrlyBenchBaselinePhase,
                    Math.max(1, state.baselineRemainingSecs)
            );
        } else if (state.state == MirrlyEngineBenchmarkHelper.STATE_RUNNING) {
            int pct = (int) Math.max(0L, Math.min(100L, Math.round(state.progressPercent)));
            return LocaleController.formatString(
                    "MirrlyBenchRunningStatus",
                    R.string.MirrlyBenchRunningStatus,
                    formatPhaseName(state.phase),
                    pct
            );
        } else if (state.state == MirrlyEngineBenchmarkHelper.STATE_COMPLETED) {
            return LocaleController.formatString(
                    "MirrlyBenchCompletedToast",
                    R.string.MirrlyBenchCompletedToast,
                    state.score
            );
        } else if (state.state == MirrlyEngineBenchmarkHelper.STATE_ERROR) {
            return LocaleController.formatString(
                    "MirrlyBenchFailedToast",
                    R.string.MirrlyBenchFailedToast,
                    state.errorMessage != null ? state.errorMessage : ""
            );
        }
        return LocaleController.getString(R.string.MirrlyBenchSubReady);
    }

    @NonNull
    private static String formatPhaseName(@Nullable String phase) {
        if (TextUtils.isEmpty(phase)) {
            return "Benchmark";
        }
        return phase.replace('_', ' ');
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        BenchmarkUiState state = helper.getState();
        SystemPowerSnapshot sysSnap = MirrlyPowerTelemetry.getLatestSystemSnapshot();
        boolean isChargingNow = state.androidPower != null
                ? state.androidPower.isCharging
                : (sysSnap != null && sysSnap.isCharging);

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_BRAND,
                        R.drawable.mirrly_settings_engine,
                        true,
                        LocaleController.getString(R.string.MirrlyBenchTitle),
                        new CharSequence[]{buildHeroSubtitle(state)},
                        null
                )
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyBenchModeHeader)));
        String[] modeChoices = new String[]{
                LocaleController.getString(R.string.MirrlyBenchModeShortQuick),
                LocaleController.getString(R.string.MirrlyBenchModeShortAb),
                LocaleController.getString(R.string.MirrlyBenchModeShortEnergy),
                LocaleController.getString(R.string.MirrlyBenchModeShortGauntlet),
                LocaleController.getString(R.string.MirrlyBenchModeShortOffline)
        };
        UItem slideItem = UItem.asSlideView(modeChoices, state.profile, idx -> {
            if (!helper.isRunning()) {
                helper.setSelectedProfile(idx);
            }
        });
        slideItem.id = ID_MODE_SLIDE;
        slideItem.enabled = !state.isBusy();
        items.add(slideItem);

        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_LIVE_PROBE,
                R.drawable.msg_language,
                LocaleController.getString(R.string.MirrlyBenchIncludeLiveToggle),
                state.includeLiveProbe
        ));

        String actionLabel;
        if (state.state == MirrlyEngineBenchmarkHelper.STATE_BASELINE) {
            actionLabel = LocaleController.getString(R.string.MirrlyBenchStopBtn)
                    + " (" + Math.max(1, state.baselineRemainingSecs) + "s)";
        } else if (state.state == MirrlyEngineBenchmarkHelper.STATE_RUNNING) {
            int pct = (int) Math.max(0L, Math.min(100L, Math.round(state.progressPercent)));
            actionLabel = LocaleController.getString(R.string.MirrlyBenchStopBtn) + " · " + pct + "%";
        } else {
            actionLabel = LocaleController.getString(R.string.MirrlyBenchStartBtn);
        }

        boolean isOfflineProfile = state.profile == MirrlyEngineBenchmarkHelper.PROFILE_OFFLINE_BATTERY;
        boolean osOfflineConfirmed = isOfflineProfile && MirrlyEngineBenchmarkHelper.isDevicePhysicallyOffline();
        String bannerText;
        boolean bannerWarningColor = isChargingNow;
        if (isOfflineProfile) {
            bannerText = LocaleController.getString(osOfflineConfirmed
                    ? R.string.MirrlyBenchOfflineVerified
                    : R.string.MirrlyBenchOfflineOnlineWarn);
            bannerWarningColor = !osOfflineConfirmed;
        } else {
            bannerText = LocaleController.getString(isChargingNow
                    ? R.string.MirrlyBenchChargingBanner
                    : R.string.MirrlyBenchBatteryBanner);
        }

        items.add(BenchActionCell.Factory.of(
                ID_RUN_ACTION,
                new BenchActionSpec(
                        bannerWarningColor,
                        state.isBusy(),
                        bannerText,
                        actionLabel,
                        () -> {
                            if (helper.isRunning()) {
                                helper.cancel();
                            } else {
                                lastTerminalStateNotified = MirrlyEngineBenchmarkHelper.STATE_IDLE;
                                helper.start();
                            }
                        }
                )
        ));

        int hintRes;
        switch (state.profile) {
            case MirrlyEngineBenchmarkHelper.PROFILE_QUICK:
                hintRes = R.string.MirrlyBenchHintQuick;
                break;
            case MirrlyEngineBenchmarkHelper.PROFILE_ENERGY:
                hintRes = R.string.MirrlyBenchHintEnergy;
                break;
            case MirrlyEngineBenchmarkHelper.PROFILE_GAUNTLET:
                hintRes = R.string.MirrlyBenchHintGauntlet;
                break;
            case MirrlyEngineBenchmarkHelper.PROFILE_OFFLINE_BATTERY:
                hintRes = R.string.MirrlyBenchHintOffline;
                break;
            case MirrlyEngineBenchmarkHelper.PROFILE_AB:
            default:
                hintRes = R.string.MirrlyBenchHintAb;
                break;
        }
        items.add(UItem.asShadow(ID_MODE_SHADOW, LocaleController.getString(hintRes)));

        boolean hasAnyMetrics = state.state == MirrlyEngineBenchmarkHelper.STATE_RUNNING
                || state.state == MirrlyEngineBenchmarkHelper.STATE_COMPLETED
                || state.score > 0
                || state.sustainedMbps > 0.0
                || state.chatRps > 0.0
                || state.offlineWakeupsPerSec > 0.0
                || !state.weakSpotRows.isEmpty()
                || !state.scenarioRows.isEmpty();

        if (hasAnyMetrics) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyBenchResultsHeader)));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_KPI_SCORE,
                    R.drawable.msg_stats,
                    LocaleController.getString(R.string.MirrlyBenchScoreLabel),
                    state.score > 0 ? String.valueOf(state.score) : "—"
            ).accent());

            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_KPI_THROUGHPUT,
                    R.drawable.msg_media,
                    LocaleController.getString(R.string.MirrlyBenchThroughputLabel),
                    state.sustainedMbps > 0.0
                            ? LocaleController.formatString("MirrlyBenchThroughputVal", R.string.MirrlyBenchThroughputVal, state.sustainedMbps)
                            : "—"
            ));

            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_KPI_CHAT_RPS,
                    R.drawable.msg_send,
                    LocaleController.getString(R.string.MirrlyBenchChatRpsLabel),
                    state.chatRps > 0.0
                            ? LocaleController.formatString("MirrlyBenchChatRpsVal", R.string.MirrlyBenchChatRpsVal, state.chatRps)
                            : "—"
            ));

            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_KPI_LATENCY,
                    R.drawable.msg_speed,
                    LocaleController.getString(R.string.MirrlyBenchLatencyLabel),
                    (state.p50Ms > 0.0 || state.p99Ms > 0.0)
                            ? LocaleController.formatString("MirrlyBenchLatencyVal", R.string.MirrlyBenchLatencyVal, state.p50Ms, state.p99Ms)
                            : "—"
            ));

            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_KPI_CPU_COST,
                    R.drawable.settings_power,
                    LocaleController.getString(R.string.MirrlyBenchCpuCostLabel),
                    state.cpuMsPerMb > 0.0
                            ? LocaleController.formatString("MirrlyBenchCpuCostVal", R.string.MirrlyBenchCpuCostVal, state.cpuMsPerMb)
                            : String.format(Locale.US, "%.1f%%", state.engineCpuPct)
            ));

            AndroidPowerMetrics pwr = state.androidPower;
            if (pwr != null) {
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_KPI_ENERGY,
                        R.drawable.settings_power,
                        LocaleController.getString(R.string.MirrlyBenchEnergyPer100MbLabel),
                        LocaleController.formatString("MirrlyBenchEnergyPer100MbVal", R.string.MirrlyBenchEnergyPer100MbVal, pwr.mahPer100Mb)
                ));

                long throttlePct = Math.round(state.throttlingRatio * 100.0);
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_KPI_THERMAL,
                        R.drawable.menu_lightbulb,
                        LocaleController.getString(R.string.MirrlyBenchThermalLabel),
                        LocaleController.formatString("MirrlyBenchThermalVal", R.string.MirrlyBenchThermalVal, pwr.tempEndC, throttlePct)
                ));
            }

            if (state.recoveryTtrMs > 0.0) {
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_KPI_RECOVERY,
                        R.drawable.msg_retry,
                        LocaleController.getString(R.string.MirrlyBenchRecoveryLabel),
                        LocaleController.formatString("MirrlyBenchRecoveryVal", R.string.MirrlyBenchRecoveryVal, state.recoveryTtrMs)
                ));
            }

            if (state.offlineWakeupsPerSec > 0.0) {
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_KPI_OFFLINE_WU,
                        R.drawable.settings_power,
                        LocaleController.getString(R.string.MirrlyBenchOfflineWakeupsLabel),
                        LocaleController.formatString("MirrlyBenchOfflineWakeupsVal", R.string.MirrlyBenchOfflineWakeupsVal, state.offlineWakeupsPerSec)
                ));
            }

            if (state.chatStarvationRatio > 1.01) {
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_KPI_STARVATION,
                        R.drawable.msg_speed,
                        LocaleController.getString(R.string.MirrlyBenchStarvationLabel),
                        LocaleController.formatString("MirrlyBenchStarvationVal", R.string.MirrlyBenchStarvationVal, state.chatStarvationRatio)
                ));
            }

            if (state.maxRssDeltaMb > 0.5 || state.zombieSocketsTotal > 0) {
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_KPI_RSS_ZOMBIES,
                        R.drawable.msg_stats,
                        LocaleController.getString(R.string.MirrlyBenchRssZombiesLabel),
                        LocaleController.formatString("MirrlyBenchRssZombiesVal", R.string.MirrlyBenchRssZombiesVal, state.maxRssDeltaMb, state.zombieSocketsTotal)
                ));
            }
        }

        if (!state.weakSpotRows.isEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyBenchWeakSpotsHeader)));
            for (int i = 0; i < state.weakSpotRows.size(); i++) {
                WeakSpotRow diag = state.weakSpotRows.get(i);
                boolean isFail = "fail".equalsIgnoreCase(diag.severity);
                boolean isWarn = "warn".equalsIgnoreCase(diag.severity);
                String valStr = LocaleController.getString(
                        isFail ? R.string.MirrlyBenchDiagFail
                                : (isWarn ? R.string.MirrlyBenchDiagWarn : R.string.MirrlyBenchDiagPass)
                );
                int iconRes = (isFail || isWarn) ? R.drawable.msg_info : R.drawable.outline_shield_check;
                UItem diagItem = MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_WEAK_SPOT_BASE + i,
                        iconRes,
                        diag.title,
                        valStr,
                        diag.detail
                );
                if (isFail) {
                    diagItem.red();
                } else if (isWarn) {
                    diagItem.accent();
                }
                items.add(diagItem);
            }
        }

        if (state.chartViewData != null && !state.chartViewData.isEmpty) {
            if (chartSharedUi == null) {
                chartSharedUi = new BaseChartView.SharedUiComponents(getResourceProvider());
            }
            items.add(BenchChartCell.Factory.of(
                    ID_CHART_TIMELINE,
                    new ChartSpec(state.chartViewData, chartSharedUi, state.chartGeneration)
            ));
        }

        if (!state.abRows.isEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyBenchAbHeader)));
            for (int i = 0; i < state.abRows.size(); i++) {
                AbRow ab = state.abRows.get(i);
                String badge = String.format(Locale.US, "%+.1f%% • %+.1f%%", ab.speedDeltaPct, ab.p99DeltaPct);
                items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_AB_BASE + i,
                        R.drawable.outline_shield_check,
                        ab.title,
                        badge,
                        ab.verdict
                ));
            }
        }

        if (!state.scenarioRows.isEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyBenchScenariosHeader)));
            for (int i = 0; i < state.scenarioRows.size(); i++) {
                ScenarioRow row = state.scenarioRows.get(i);
                String valStr;
                if (row.recoveryTtrMs > 0.0) {
                    valStr = String.format(Locale.US, "%.1f ms", row.recoveryTtrMs);
                } else if (row.throughputMbps > 0.1) {
                    valStr = LocaleController.formatString("MirrlyBenchThroughputVal", R.string.MirrlyBenchThroughputVal, row.throughputMbps);
                } else if (row.rps > 0.1) {
                    valStr = String.format(Locale.US, "%.1f rps", row.rps);
                } else {
                    valStr = String.format(Locale.US, "%.1f wu/s", row.wakeupRatePerSec);
                }
                String subStr = LocaleController.formatString(
                        "MirrlyBenchScenarioSub",
                        R.string.MirrlyBenchScenarioSub,
                        row.throughputMbps,
                        row.latencyP99Ms,
                        row.cpuMsPerMb
                );
                if (row.activeTasksLeaked > 0) {
                    subStr = subStr + " • leak=" + row.activeTasksLeaked;
                }
                UItem scItem = MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_SCENARIO_BASE + i,
                        0,
                        row.label,
                        valStr,
                        subStr
                );
                if (row.activeTasksLeaked > 0) {
                    scItem.red();
                }
                items.add(scItem);
            }
        }

        if (!state.liveProbeRows.isEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyBenchLiveProbeHeader)));
            for (int i = 0; i < state.liveProbeRows.size(); i++) {
                LiveProbeRow lp = state.liveProbeRows.get(i);
                String modeTag = lp.mode == 1 ? "Flowseal" : (lp.mode == 3 ? "Telegram DC2" : "Worker");
                String title = TextUtils.isEmpty(lp.domain) ? modeTag : (modeTag + " · " + lp.domain);
                String val = lp.alive
                        ? (lp.sampleCount > 1
                        ? String.format(Locale.US, "%d ms (%d–%d)", lp.rttMs, lp.minRttMs, lp.maxRttMs)
                        : String.format(Locale.US, "OK · %d ms", lp.rttMs))
                        : LocaleController.getString(R.string.MirrlyBenchLiveProbeFail);
                StringBuilder sub = new StringBuilder();
                if (!TextUtils.isEmpty(lp.colo)) {
                    sub.append("CDN ").append(lp.colo);
                }
                if (lp.sampleCount > 1) {
                    if (sub.length() > 0) sub.append(" • ");
                    sub.append("jit ").append(lp.jitterMs).append("ms (")
                            .append(lp.successCount).append("/").append(lp.sampleCount).append(")");
                }
                if (!TextUtils.isEmpty(lp.stage)) {
                    if (sub.length() > 0) sub.append(" • ");
                    sub.append(lp.stage);
                }
                if (!lp.alive && !TextUtils.isEmpty(lp.failure)) {
                    if (sub.length() > 0) sub.append(" • ");
                    sub.append(lp.failure);
                }
                UItem probeItem = MirrlyUiKit.ValueRowCell.Factory.of(
                        ID_LIVE_PROBE_BASE + i,
                        R.drawable.msg_language,
                        title,
                        val,
                        sub.length() > 0 ? sub.toString() : null
                );
                if (!lp.alive) {
                    probeItem.red();
                }
                items.add(probeItem);
            }
        }

        if (!TextUtils.isEmpty(state.enrichedReportJson)) {
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_COPY_JSON,
                    R.drawable.msg_copy,
                    LocaleController.getString(R.string.MirrlyBenchCopyJsonBtn),
                    null
            ).accent());
            items.add(UItem.asShadow(ID_EXPORT_SHADOW, LocaleController.getString(R.string.MirrlyBenchFootNote)));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_LIVE_PROBE:
                if (!helper.isRunning()) {
                    boolean next = !helper.isIncludeLiveProbe();
                    helper.setIncludeLiveProbe(next);
                    if (view instanceof MirrlyUiKit.IconSwitchCell) {
                        ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                    }
                    AndroidUtilities.vibrateCursor(view);
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                }
                break;

            case ID_COPY_JSON: {
                BenchmarkUiState state = helper.getState();
                if (!TextUtils.isEmpty(state.enrichedReportJson)) {
                    MirrlyUiKit.copyTextWithBulletin(
                            this,
                            state.enrichedReportJson,
                            LocaleController.getString(R.string.MirrlyBenchJsonCopied),
                            null,
                            getResourceProvider()
                    );
                }
                break;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Native Action Card Cell (Charging Status Banner + Flicker Action Button)
    // -------------------------------------------------------------------------

    static final class BenchActionSpec {
        final boolean isCharging;
        final boolean isBusy;
        final String bannerText;
        final String buttonText;
        final Runnable onClick;

        BenchActionSpec(
                boolean isCharging,
                boolean isBusy,
                String bannerText,
                String buttonText,
                Runnable onClick
        ) {
            this.isCharging = isCharging;
            this.isBusy = isBusy;
            this.bannerText = bannerText;
            this.buttonText = buttonText;
            this.onClick = onClick;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof BenchActionSpec)) return false;
            BenchActionSpec that = (BenchActionSpec) o;
            return isCharging == that.isCharging
                    && isBusy == that.isBusy
                    && TextUtils.equals(bannerText, that.bannerText)
                    && TextUtils.equals(buttonText, that.buttonText);
        }

        @Override
        public int hashCode() {
            return Objects.hash(isCharging, isBusy, bannerText, buttonText);
        }
    }

    static class BenchActionCell extends LinearLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final ImageView iconView;
        private final TextView bannerView;
        private final ButtonWithCounterView actionBtn;
        private boolean isCharging;
        private Runnable onActionClick;

        BenchActionCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setPadding(dp(16), dp(12), dp(16), dp(14));

            LinearLayout bannerRow = new LinearLayout(context);
            bannerRow.setOrientation(HORIZONTAL);
            bannerRow.setGravity(Gravity.CENTER_VERTICAL);

            iconView = new ImageView(context);
            iconView.setImageResource(R.drawable.settings_power);
            iconView.setScaleType(ImageView.ScaleType.CENTER);

            bannerView = new TextView(context);
            bannerView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            bannerView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            if (LocaleController.isRTL) {
                bannerRow.addView(bannerView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 10, 0));
                bannerRow.addView(iconView, LayoutHelper.createLinear(30, 30, Gravity.CENTER_VERTICAL));
            } else {
                bannerRow.addView(iconView, LayoutHelper.createLinear(30, 30, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));
                bannerRow.addView(bannerView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            }
            addView(bannerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

            actionBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
            actionBtn.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(v);
                if (onActionClick != null) {
                    onActionClick.run();
                }
            });
            addView(actionBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44));

            updateColors();
        }

        void bind(@NonNull BenchActionSpec spec) {
            this.isCharging = spec.isCharging;
            this.onActionClick = spec.onClick;
            bannerView.setText(spec.bannerText);
            actionBtn.setText(spec.buttonText, false);
            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        @Override
        public void updateColors() {
            int badgeColor = Theme.getColor(
                    isCharging ? Theme.key_statisticChartLine_orange : Theme.key_statisticChartLine_green,
                    resourcesProvider
            );
            iconView.setBackground(Theme.createRoundRectDrawable(dp(9), ColorUtils.setAlphaComponent(badgeColor, 0x22)));
            iconView.setColorFilter(new PorterDuffColorFilter(badgeColor, PorterDuff.Mode.SRC_IN));
            bannerView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        }

        public static class Factory extends UItem.UItemFactory<BenchActionCell> {
            static {
                setup(new Factory());
            }

            @Override
            public BenchActionCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new BenchActionCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (item.object instanceof BenchActionSpec) {
                    ((BenchActionCell) view).bind((BenchActionSpec) item.object);
                }
            }

            @Override
            public boolean isClickable() {
                return false;
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return equals(a, b) && Objects.equals(a.object, b.object);
            }

            public static UItem of(int id, BenchActionSpec spec) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = spec;
                return item;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Native Interactive Chart Cell (StatisticActivity.BaseChartCell)
    // -------------------------------------------------------------------------

    static final class ChartSpec {
        @Nullable final StatisticActivity.ChartViewData viewData;
        final BaseChartView.SharedUiComponents sharedUi;
        final int generation;

        ChartSpec(@Nullable StatisticActivity.ChartViewData viewData, BaseChartView.SharedUiComponents sharedUi, int generation) {
            this.viewData = viewData;
            this.sharedUi = sharedUi;
            this.generation = generation;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ChartSpec)) return false;
            ChartSpec that = (ChartSpec) o;
            return generation == that.generation && viewData == that.viewData;
        }

        @Override
        public int hashCode() {
            return Objects.hash(generation);
        }
    }

    static class BenchChartCell extends StatisticActivity.BaseChartCell {

        private int boundGeneration = -1;

        BenchChartCell(@NonNull Context context, BaseChartView.SharedUiComponents sharedUi, Theme.ResourcesProvider resourcesProvider) {
            super(context, 0, sharedUi, resourcesProvider);
            setPadding(0, dp(2), 0, dp(6));
        }

        void bind(@NonNull ChartSpec spec) {
            if (spec.viewData == null) {
                return;
            }
            if (boundGeneration == spec.generation && data == spec.viewData) {
                return;
            }
            boundGeneration = spec.generation;
            updateData(spec.viewData, false);
        }

        @Override
        public void onZoomed() {
        }

        @Override
        public void zoomCanceled() {
            if (chartView != null && chartView.legendSignatureView != null) {
                chartView.legendSignatureView.showProgress(false, true);
            }
        }

        @Override
        protected void loadData(StatisticActivity.ChartViewData viewData) {
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        @Override
        public boolean canScrollHorizontally(int direction) {
            return data != null && !data.isEmpty && data.chartData != null;
        }

        public static class Factory extends UItem.UItemFactory<BenchChartCell> {
            static {
                setup(new Factory());
            }

            @Override
            public BenchChartCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new BenchChartCell(context, new BaseChartView.SharedUiComponents(resourcesProvider), resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (item.object instanceof ChartSpec) {
                    ChartSpec spec = (ChartSpec) item.object;
                    BenchChartCell cell = (BenchChartCell) view;
                    if (spec.sharedUi != null) {
                        cell.chartView.sharedUiComponents = spec.sharedUi;
                        cell.zoomedChartView.sharedUiComponents = spec.sharedUi;
                    }
                    cell.bind(spec);
                }
            }

            @Override
            public boolean isClickable() {
                return false;
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return equals(a, b) && Objects.equals(a.object, b.object);
            }

            public static UItem of(int id, ChartSpec spec) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = spec;
                return item;
            }
        }
    }
}
