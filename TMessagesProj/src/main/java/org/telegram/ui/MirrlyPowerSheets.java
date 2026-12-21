package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RawRes;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBatteryProfiler;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyInterfaceConfig;
import org.telegram.messenger.mirrly.MirrlyPowerCalibrator;
import org.telegram.messenger.mirrly.MirrlyPowerPolicy;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry.ModuleReport;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry.PowerReport;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry.SystemPowerSnapshot;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Cells.RadioCell;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SeekBarView;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;
import org.telegram.utils.glass.GlassPowerController;

import java.util.Locale;

/**
 * Native frosted configuration sheets for MirrlyGram Power Saving:
 * hardware telemetry calibration, OEM capacity override, thermal Auto-Eco triggers,
 * Glass quality presets, power profiles, and per-module interactive controls.
 */
public final class MirrlyPowerSheets {

    private MirrlyPowerSheets() {
    }

    // =========================================================================================
    // 1. Telemetry & Hardware Calibration Sheet
    // =========================================================================================

    public static void showTelemetryCalibrationSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable SystemPowerSnapshot snap,
            @Nullable PowerReport report,
            @Nullable Runnable onChanged
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SystemPowerSnapshot liveSnap = snap != null ? snap : MirrlyPowerTelemetry.getLatestSystemSnapshot();

        SheetBox box = createFrostedSheetBox(context, resourcesProvider);
        addLottieHeader(
                box.root,
                context,
                resourcesProvider,
                R.raw.boosts,
                LocaleController.getString(R.string.MirrlyPowerCalibrationSheetTitle),
                null
        );

        // Unit selector (% / mAh / mWh)
        box.root.addView(
                createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerKpiImpact)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6)
        );
        SlideChooseView unitChooser = createSlideChooser(
                context,
                resourcesProvider,
                MirrlyConfig.getPowerDisplayUnit(),
                new String[]{
                        LocaleController.getString(R.string.MirrlyPowerUnitPercent),
                        LocaleController.getString(R.string.MirrlyPowerUnitMah),
                        LocaleController.getString(R.string.MirrlyPowerUnitMwh)
                },
                idx -> {
                    MirrlyConfig.setPowerDisplayUnit(idx);
                    if (onChanged != null) onChanged.run();
                }
        );
        box.root.addView(unitChooser, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Calibration Mode (OEM PowerProfile + Coulomb vs Raw)
        box.root.addView(
                createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerCalibModeTitle)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6)
        );
        LinearLayout modeCard = createSurfaceCard(context, resourcesProvider);
        modeCard.setPadding(dp(4), dp(2), dp(4), dp(2));
        final RadioCell[] modeRadios = new RadioCell[2];
        String[] modeLabels = new String[]{
                LocaleController.getString(R.string.MirrlyPowerCalibModeOemCoulomb),
                LocaleController.getString(R.string.MirrlyPowerCalibModeRaw)
        };
        int curCalMode = MirrlyConfig.getPowerCalibrationMode();
        for (int i = 0; i < 2; i++) {
            final int targetMode = i;
            RadioCell rc = new RadioCell(context, resourcesProvider);
            rc.setText(modeLabels[i], curCalMode == i, i == 0);
            rc.setOnClickListener(v -> {
                for (int j = 0; j < 2; j++) {
                    modeRadios[j].setChecked(j == targetMode, true);
                }
                MirrlyConfig.setPowerCalibrationMode(targetMode);
                if (onChanged != null) onChanged.run();
            });
            modeRadios[i] = rc;
            modeCard.addView(rc, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }
        box.root.addView(modeCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Calibration Scale Multiplier (0.50x .. 1.50x)
        LinearLayout scaleCard = createSurfaceCard(context, resourcesProvider);
        scaleCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        final float[] currentScale = new float[]{MirrlyConfig.getPowerCalibrationScale()};

        LinearLayout scaleHeader = new LinearLayout(context);
        scaleHeader.setOrientation(LinearLayout.HORIZONTAL);
        scaleHeader.setGravity(Gravity.CENTER_VERTICAL);

        AnimatedTextView scaleTitle = new AnimatedTextView(context, true, true, false);
        scaleTitle.setTextSize(dp(15));
        scaleTitle.setTypeface(AndroidUtilities.bold());
        scaleTitle.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        scaleTitle.setText(LocaleController.formatString(
                R.string.MirrlyPowerCalibScaleTitle,
                String.format(Locale.US, "%.2fx", currentScale[0])
        ), false);

        TextView resetScaleChip = createCompactPillButton(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerCalibResetScale));
        if (LocaleController.isRTL) {
            scaleHeader.addView(resetScaleChip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
            scaleHeader.addView(scaleTitle, LayoutHelper.createLinear(0, 22, 1f));
        } else {
            scaleHeader.addView(scaleTitle, LayoutHelper.createLinear(0, 22, 1f, 0, 0, 8, 0));
            scaleHeader.addView(resetScaleChip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        scaleCard.addView(scaleHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        SeekBarView scaleBar = new SeekBarView(context, true, resourcesProvider);
        scaleBar.setReportChanges(true);
        MirrlyUiKit.attachDisallowInterceptTouch(scaleBar);
        scaleBar.setProgress((currentScale[0] - 0.50f) / 1.00f, false);
        scaleBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                float val = Math.round((0.50f + progress * 1.00f) * 20f) / 20f;
                val = Utilities.clamp(val, 1.50f, 0.50f);
                if (Math.abs(val - currentScale[0]) >= 0.005f) {
                    currentScale[0] = val;
                    scaleTitle.setText(LocaleController.formatString(
                            R.string.MirrlyPowerCalibScaleTitle,
                            String.format(Locale.US, "%.2fx", val)
                    ), true);
                    AndroidUtilities.vibrateCursor(scaleBar);
                }
                if (stop) {
                    MirrlyConfig.setPowerCalibrationScale(currentScale[0]);
                    if (onChanged != null) onChanged.run();
                }
            }

            @Override
            public void onSeekBarPressed(boolean pressed) {
            }
        });
        resetScaleChip.setOnClickListener(v -> {
            currentScale[0] = 1.00f;
            scaleBar.setProgress(0.50f, true);
            scaleTitle.setText(LocaleController.formatString(R.string.MirrlyPowerCalibScaleTitle, "1.00x"), true);
            MirrlyConfig.setPowerCalibrationScale(1.00f);
            if (onChanged != null) onChanged.run();
        });
        scaleCard.addView(scaleBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38));
        scaleCard.addView(
                createFooterHint(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerCalibScaleHint)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 0)
        );
        box.root.addView(scaleCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Battery Capacity Override vs OEM Auto
        LinearLayout capCard = createSurfaceCard(context, resourcesProvider);
        capCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        final int autoCapMah = (int) Math.max(1500L, Math.round(MirrlyPowerTelemetry.getAutoDetectedCapacityMah()));
        final int[] curManualCap = new int[]{MirrlyConfig.getPowerManualCapacityMah()};
        final int initialDisplayCap = curManualCap[0] > 0 ? curManualCap[0] : (int) Math.round(liveSnap.effectiveCapacityMah);

        AnimatedTextView capTitle = new AnimatedTextView(context, true, true, false);
        capTitle.setTextSize(dp(15));
        capTitle.setTypeface(AndroidUtilities.bold());
        capTitle.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        capTitle.setText(LocaleController.formatString(
                R.string.MirrlyPowerCalibCapacityTitle,
                initialDisplayCap,
                MirrlyPowerTelemetry.formatCapacitySource(curManualCap[0] > 0 ? MirrlyPowerTelemetry.CAP_SRC_MANUAL : liveSnap.capacitySource)
        ), false);
        capCard.addView(capTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 24, 0, 0, 0, 4));

        SeekBarView capBar = new SeekBarView(context, true, resourcesProvider);
        capBar.setReportChanges(true);
        MirrlyUiKit.attachDisallowInterceptTouch(capBar);
        capBar.setProgress(Utilities.clamp((initialDisplayCap - 2000f) / 8000f, 1f, 0f), false);
        capBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                int stepCap = 2000 + Math.round((progress * 8000f) / 50f) * 50;
                stepCap = Math.max(2000, Math.min(10000, stepCap));
                if (stepCap != curManualCap[0]) {
                    curManualCap[0] = stepCap;
                    capTitle.setText(LocaleController.formatString(
                            R.string.MirrlyPowerCalibCapacityTitle,
                            stepCap,
                            LocaleController.getString(R.string.MirrlyPowerCalibCapManual)
                    ), true);
                    AndroidUtilities.vibrateCursor(capBar);
                }
                if (stop) {
                    MirrlyConfig.setPowerManualCapacityMah(curManualCap[0]);
                    if (onChanged != null) onChanged.run();
                }
            }

            @Override
            public void onSeekBarPressed(boolean pressed) {
            }
        });
        capCard.addView(capBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 0, 0, 0, 6));

        TextView autoCapBtn = createCompactPillButton(
                context,
                resourcesProvider,
                LocaleController.formatString(R.string.MirrlyPowerCalibCapacityAutoBtn, autoCapMah)
        );
        autoCapBtn.setOnClickListener(v -> {
            curManualCap[0] = 0;
            capBar.setProgress(Utilities.clamp((autoCapMah - 2000f) / 8000f, 1f, 0f), true);
            MirrlyConfig.setPowerManualCapacityMah(0);
            capTitle.setText(LocaleController.formatString(
                    R.string.MirrlyPowerCalibCapacityTitle,
                    autoCapMah,
                    LocaleController.getString(liveSnap.powerProfileLoaded ? R.string.MirrlyPowerCalibCapOem : R.string.MirrlyPowerCalibCapFit)
            ), true);
            if (onChanged != null) onChanged.run();
        });
        capCard.addView(autoCapBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));
        box.root.addView(capCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Behavior toggles & sampling rate / history depth
        LinearLayout optsCard = createSurfaceCard(context, resourcesProvider);
        optsCard.setPadding(dp(4), dp(2), dp(4), dp(2));
        addSwitchRow(
                optsCard,
                context,
                resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerCalibExcludeCharge),
                MirrlyConfig.isPowerExcludeChargingSamples(),
                checked -> {
                    MirrlyConfig.setPowerExcludeChargingSamples(checked);
                    if (onChanged != null) onChanged.run();
                },
                false
        );
        box.root.addView(optsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        box.root.addView(
                createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerCalibSampleRateTitle)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6)
        );
        box.root.addView(createSlideChooser(
                context,
                resourcesProvider,
                MirrlyConfig.getPowerSampleRateMode(),
                new String[]{
                        LocaleController.getString(R.string.MirrlyPowerCalibRateLow),
                        LocaleController.getString(R.string.MirrlyPowerCalibRateBalanced),
                        LocaleController.getString(R.string.MirrlyPowerCalibRateDetailed)
                },
                idx -> {
                    MirrlyConfig.setPowerSampleRateMode(idx);
                    if (onChanged != null) onChanged.run();
                }
        ), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        box.root.addView(
                createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerCalibRetentionTitle)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6)
        );
        box.root.addView(createSlideChooser(
                context,
                resourcesProvider,
                MirrlyConfig.getPowerRetentionDays() == MirrlyConfig.POWER_RETENTION_24H ? 0 : 1,
                new String[]{
                        LocaleController.getString(R.string.MirrlyPowerCalibRetention24h),
                        LocaleController.getString(R.string.MirrlyPowerCalibRetention7d)
                },
                idx -> {
                    MirrlyConfig.setPowerRetentionDays(idx == 0 ? MirrlyConfig.POWER_RETENTION_24H : MirrlyConfig.POWER_RETENTION_7D);
                    if (onChanged != null) onChanged.run();
                }
        ), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Auto-Calibration & Battery Passport Card
        box.root.addView(
                createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerCalibAutoHeader)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6)
        );
        LinearLayout autoCard = createSurfaceCard(context, resourcesProvider);
        MirrlyBatteryProfiler.BatteryHardwareInfo bat = liveSnap.batteryInfo;
        MirrlyPowerCalibrator.CalibrationSnapshot cal = liveSnap.calSnapshot;

        String batTech = TextUtils.isEmpty(bat.technology) ? "—" : bat.technology;
        String batCells = bat.cellCount == 2
                ? LocaleController.formatString(R.string.MirrlyPowerCellTopology2S, String.format(Locale.US, "%.2f", bat.cellVoltageMv / 1000.0))
                : LocaleController.getString(R.string.MirrlyPowerCellTopology1S);
        addStatusKeyRow(
                autoCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerSysBatteryType),
                batTech + " • " + batCells,
                Theme.key_windowBackgroundWhiteBlueText4,
                true
        );

        String sohVal = bat.sohPercent > 0f
                ? (Math.round(bat.sohPercent) + "% (" + Math.round(bat.estimatedFullMah) + " " + LocaleController.getString(R.string.MirrlyPowerUnitMah) + ")")
                : LocaleController.getString(R.string.MirrlyPowerSohEstimating);
        if (bat.cycleCount >= 0) {
            sohVal += " • " + LocaleController.formatString(R.string.MirrlyPowerCyclesShort, bat.cycleCount);
        }
        addStatusKeyRow(
                autoCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerSysBatteryHealth),
                sohVal,
                bat.sohPercent >= 85f ? Theme.key_statisticChartLine_green : (bat.sohPercent > 0f ? Theme.key_statisticChartLine_orange : Theme.key_dialogTextGray3),
                bat.maxChargingWatts > 0f || true
        );

        if (bat.maxChargingWatts > 0f) {
            addStatusKeyRow(
                    autoCard, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyPowerCalibMaxChargeRow),
                    String.format(Locale.US, "%d W (%.1f V • %.1f A)", Math.round(bat.maxChargingWatts), bat.maxChargingVoltageMv / 1000f, bat.maxChargingCurrentMa / 1000f),
                    Theme.key_dialogTextBlack,
                    true
            );
        }

        String calSummaryVal = cal.confidencePercent > 0
                ? LocaleController.formatString(R.string.MirrlyPowerCalibAutoConfidenceVal, cal.confidencePercent, cal.samplesCount)
                : LocaleController.getString(R.string.MirrlyPowerAutoCalLearningShort);
        addStatusKeyRow(
                autoCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerCalibAutoStatusRow),
                calSummaryVal,
                cal.confidencePercent >= 60 ? Theme.key_statisticChartLine_green : Theme.key_windowBackgroundWhiteBlueText4,
                false
        );

        TextView weightsTv = createFooterHint(
                context,
                resourcesProvider,
                LocaleController.formatString(R.string.MirrlyPowerCalibAutoWeightsLine, cal.formatWeightsCompact())
        );
        autoCard.addView(weightsTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 8));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        TextView resetLearnedBtn = createCompactPillButton(
                context,
                resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerCalibResetLearned)
        );
        resetLearnedBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            MirrlyPowerTelemetry.resetLearnedCalibrationAsync(() -> {
                weightsTv.setText(LocaleController.formatString(
                        R.string.MirrlyPowerCalibAutoWeightsLine,
                        MirrlyPowerCalibrator.getSnapshot().formatWeightsCompact()
                ));
                if (sheetHolder[0] != null) {
                    BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                            .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyPowerCalibResetLearnedToast))
                            .show();
                }
                if (onChanged != null) onChanged.run();
            });
        });
        autoCard.addView(resetLearnedBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT, 0, 0, 0, 4));
        box.root.addView(autoCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Hardware Sensors Integrity Diagnostics
        box.root.addView(
                createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerCalibSensorsHeader)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6)
        );
        LinearLayout sensorsCard = createSurfaceCard(context, resourcesProvider);
        addStatusKeyRow(
                sensorsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerCalibSensorCoulombRow),
                liveSnap.chargeCounterUah > 0
                        ? Math.round(liveSnap.chargeCounterUah / 1000.0) + " " + LocaleController.getString(R.string.MirrlyPowerUnitMah)
                        : LocaleController.getString(R.string.MirrlyPowerSensorUnsupported),
                liveSnap.chargeCounterUah > 0 ? Theme.key_statisticChartLine_green : Theme.key_dialogTextGray3,
                true
        );
        addStatusKeyRow(
                sensorsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerCalibSensorEnergyRow),
                liveSnap.energyCounterNwh > 0
                        ? Math.round(liveSnap.energyCounterNwh / 1_000_000.0) + " " + LocaleController.getString(R.string.MirrlyPowerUnitMwh)
                        : LocaleController.getString(R.string.MirrlyPowerSensorUnsupported),
                liveSnap.energyCounterNwh > 0 ? Theme.key_statisticChartLine_green : Theme.key_dialogTextGray3,
                true
        );
        addStatusKeyRow(
                sensorsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerCalibSensorOemRow),
                liveSnap.powerProfileLoaded
                        ? (liveSnap.oemCapacityMah > 0 ? Math.round(liveSnap.oemCapacityMah) + " " + LocaleController.getString(R.string.MirrlyPowerUnitMah) : LocaleController.getString(R.string.MirrlyPowerSensorSupported))
                        : LocaleController.getString(R.string.MirrlyPowerSensorUnsupported),
                liveSnap.powerProfileLoaded ? Theme.key_statisticChartLine_green : Theme.key_dialogTextGray3,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        );
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            addStatusKeyRow(
                    sensorsCard, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyPowerCalibSensorStandbyRow),
                    MirrlyPowerTelemetry.formatAppStandbyBucket(liveSnap.standbyBucket),
                    Theme.key_windowBackgroundWhiteBlueText4,
                    false
            );
        }
        box.root.addView(sensorsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        ButtonWithCounterView closeBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        closeBtn.setText(LocaleController.getString(R.string.Done), false);
        closeBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
        });
        box.root.addView(closeBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 2. Power Profile Preset Selector Sheet
    // =========================================================================================

    public static void showPowerProfileSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onApplied
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider);
        addLottieHeader(
                box.root, context, resourcesProvider,
                R.raw.utyan_schedule,
                LocaleController.getString(R.string.MirrlyPowerProfileHeader),
                null
        );

        LinearLayout card = createSurfaceCard(context, resourcesProvider);
        card.setPadding(dp(4), dp(2), dp(4), dp(2));
        final BottomSheet[] sheetHolder = new BottomSheet[1];
        int current = MirrlyConfig.getPowerProfile();
        String[] labels = new String[]{
                LocaleController.getString(R.string.MirrlyPowerProfileBalanced),
                LocaleController.getString(R.string.MirrlyPowerProfileMaxBattery),
                LocaleController.getString(R.string.MirrlyPowerProfilePerformance)
        };
        for (int i = 0; i < 3; i++) {
            final int profileId = i;
            RadioCell cell = new RadioCell(context, resourcesProvider);
            cell.setText(labels[i], current == i, i < 2);
            cell.setOnClickListener(v -> {
                MirrlyConfig.applyPowerProfilePreset(profileId);
                if (onApplied != null) onApplied.run();
                if (sheetHolder[0] != null) sheetHolder[0].dismiss();
                BulletinFactory.of(fragment).createSimpleBulletin(
                        R.raw.done,
                        LocaleController.formatString(R.string.MirrlyPowerProfileAppliedToast, labels[profileId])
                ).show();
            });
            card.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }
        box.root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        ButtonWithCounterView closeBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        closeBtn.setText(LocaleController.getString(R.string.Close), false);
        closeBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
        });
        box.root.addView(closeBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 3. Thermal Auto-Eco Trigger Selector Sheet
    // =========================================================================================

    public static void showThermalTriggerSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onChanged
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider);
        addLottieHeader(
                box.root, context, resourcesProvider,
                R.raw.info,
                LocaleController.getString(R.string.MirrlyPowerEcoThermalSheetTitle),
                null
        );

        LinearLayout card = createSurfaceCard(context, resourcesProvider);
        card.setPadding(dp(4), dp(2), dp(4), dp(2));
        final BottomSheet[] sheetHolder = new BottomSheet[1];
        int current = MirrlyConfig.getPowerEcoThermalLevel();
        String[] labels = new String[]{
                LocaleController.getString(R.string.MirrlyPowerEcoThermalOff),
                LocaleController.getString(R.string.MirrlyPowerEcoThermalLight),
                LocaleController.getString(R.string.MirrlyPowerEcoThermalModerate),
                LocaleController.getString(R.string.MirrlyPowerEcoThermalSevere)
        };
        for (int i = 0; i < labels.length; i++) {
            final int level = i;
            RadioCell cell = new RadioCell(context, resourcesProvider);
            cell.setText(labels[i], current == level, i < labels.length - 1);
            cell.setOnClickListener(v -> {
                MirrlyConfig.setPowerEcoThermalLevel(level);
                if (onChanged != null) onChanged.run();
                if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            });
            card.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }
        box.root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 4. Glass Quality Selector Sheet
    // =========================================================================================

    public static void showGlassQualitySheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onChanged
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider);
        addLottieHeader(
                box.root, context, resourcesProvider,
                R.raw.boosts,
                LocaleController.getString(R.string.MirrlyGlassQualityTitle),
                null
        );

        LinearLayout card = createSurfaceCard(context, resourcesProvider);
        card.setPadding(dp(4), dp(2), dp(4), dp(2));
        final BottomSheet[] sheetHolder = new BottomSheet[1];
        int current = MirrlyConfig.getGlassQualityProfile();
        String[] labels = new String[]{
                LocaleController.getString(R.string.MirrlyGlassQualityEco),
                LocaleController.getString(R.string.MirrlyGlassQualityBalanced),
                LocaleController.getString(R.string.MirrlyGlassQualityMax)
        };
        for (int i = 0; i < 3; i++) {
            final int quality = i;
            RadioCell cell = new RadioCell(context, resourcesProvider);
            cell.setText(labels[i], current == quality, i < 2);
            cell.setOnClickListener(v -> {
                MirrlyConfig.setGlassQualityProfile(quality);
                MirrlyConfig.setPowerProfileCustomIfNeeded();
                if (onChanged != null) onChanged.run();
                if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            });
            card.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }
        box.root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 5. Per-Module Interactive Policy & Tuning Sheet
    // =========================================================================================

    public static void showModuleTuneSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull ModuleReport mod,
            @Nullable PowerReport report,
            @Nullable Runnable onChanged
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider);

        // Header with module badge
        LinearLayout headerCard = createSurfaceCard(context, resourcesProvider);
        headerCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout titleRow = new LinearLayout(context);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(context);
        int modColor = Theme.getColor(mod.colorKey, resourcesProvider);
        icon.setBackground(Theme.createRoundRectDrawable(dp(10), modColor));
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setImageResource(MirrlyPowerActivity.getModuleIconRes(mod.moduleId));
        icon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));

        LinearLayout titleCol = new LinearLayout(context);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv = new TextView(context);
        titleTv.setText(MirrlyPowerTelemetry.getModuleTitle(mod.moduleId));
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        titleTv.setTypeface(AndroidUtilities.bold());
        titleTv.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        titleTv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        int voltageMv = report != null && report.system != null ? report.system.getEffectiveEnergyVoltageMv() : 3850;
        String unitText = MirrlyPowerTelemetry.formatPercentCompact(mod.batteryPercent)
                + " • " + MirrlyPowerTelemetry.formatMah(mod.uah)
                + " • " + MirrlyPowerTelemetry.formatMwh(mod.uah, voltageMv);
        TextView subTv = new TextView(context);
        subTv.setText(LocaleController.formatString(
                R.string.MirrlyPowerModTuneSheetSub,
                unitText,
                MirrlyPowerTelemetry.formatPercentCompact(mod.sharePercent)
        ));
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        subTv.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        subTv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        titleCol.addView(titleTv);
        titleCol.addView(subTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        if (LocaleController.isRTL) {
            titleRow.addView(titleCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));
            titleRow.addView(icon, LayoutHelper.createLinear(38, 38, Gravity.CENTER_VERTICAL));
        } else {
            titleRow.addView(icon, LayoutHelper.createLinear(38, 38, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));
            titleRow.addView(titleCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
        }
        headerCard.addView(titleRow);
        if (!TextUtils.isEmpty(mod.telemetryLine)) {
            TextView telTv = createFooterHint(context, resourcesProvider, mod.telemetryLine);
            headerCard.addView(telTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));
        }
        box.root.addView(headerCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Live interactive controls tailored for this module
        LinearLayout switchesCard = createSurfaceCard(context, resourcesProvider);
        switchesCard.setPadding(dp(4), dp(2), dp(4), dp(2));
        final BottomSheet[] sheetHolder = new BottomSheet[1];

        switch (mod.moduleId) {
            case MirrlyPowerTelemetry.MODULE_PUSH: {
                SharedPreferences np = MessagesController.getGlobalNotificationsSettings();
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.NotificationsService),
                        np.getBoolean("pushService", true),
                        checked -> {
                            np.edit().putBoolean("pushService", checked).apply();
                            org.telegram.messenger.ApplicationLoader.startPushService();
                            MirrlyConfig.notifyNotificationSettingsChanged();
                            if (onChanged != null) onChanged.run();
                        }, true);
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.NotificationsServiceConnection),
                        np.getBoolean("pushConnection", true),
                        checked -> {
                            np.edit().putBoolean("pushConnection", checked).apply();
                            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                                if (UserConfig.getInstance(a).isClientActivated()) {
                                    ConnectionsManager.getInstance(a).setPushConnectionEnabled(checked);
                                }
                            }
                            MirrlyConfig.notifyNotificationSettingsChanged();
                            if (onChanged != null) onChanged.run();
                        }, true);
                View wifiRow = addClickableStatusRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyNotifWifiHeader),
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.getPowerPushWifiIntervalMinutes()),
                        Theme.key_windowBackgroundWhiteBlueText4, true);
                wifiRow.setOnClickListener(v -> MirrlyNotificationsSheets.showIntervalSliderSheet(fragment, resourcesProvider, true, () -> {
                    if (onChanged != null) onChanged.run();
                }));
                View mobileRow = addClickableStatusRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyNotifMobileHeader),
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.getPowerPushMobileIntervalMinutes()),
                        Theme.key_windowBackgroundWhiteBlueText4, false);
                mobileRow.setOnClickListener(v -> MirrlyNotificationsSheets.showIntervalSliderSheet(fragment, resourcesProvider, false, () -> {
                    if (onChanged != null) onChanged.run();
                }));
                break;
            }
            case MirrlyPowerTelemetry.MODULE_GLASS: {
                int effQ = GlassPowerController.getEffectiveQualityProfile();
                String qLabel = effQ == MirrlyConfig.GLASS_QUALITY_ECO
                        ? LocaleController.getString(R.string.MirrlyGlassQualityEco)
                        : (effQ == MirrlyConfig.GLASS_QUALITY_MAX
                        ? LocaleController.getString(R.string.MirrlyGlassQualityMax)
                        : LocaleController.getString(R.string.MirrlyGlassQualityBalanced));
                View qRow = addClickableStatusRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyPowerDirectGlassQuality),
                        qLabel, Theme.key_windowBackgroundWhiteBlueText4, true);
                qRow.setOnClickListener(v -> showGlassQualitySheet(fragment, resourcesProvider, onChanged));
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyPowerDirectGlassEverywhere),
                        MirrlyConfig.isLiquidGlassEverywhere(),
                        checked -> {
                            MirrlyConfig.setLiquidGlassEverywhere(checked);
                            MirrlyConfig.setPowerProfileCustomIfNeeded();
                            if (onChanged != null) onChanged.run();
                        }, true);
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyPowerDirectGlassBlur),
                        MirrlyConfig.isGlassBlurEnabled(),
                        checked -> {
                            MirrlyConfig.setGlassBlurEnabled(checked);
                            if (!checked && MirrlyConfig.isGlassLiquidEnabled()) {
                                MirrlyConfig.setGlassLiquidEnabled(false);
                            }
                            MirrlyConfig.setPowerProfileCustomIfNeeded();
                            if (onChanged != null) onChanged.run();
                        }, true);
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyGlassDialogsHeader),
                        MirrlyConfig.isDialogsGlassHeader(),
                        checked -> {
                            MirrlyConfig.setDialogsGlassHeader(checked);
                            if (onChanged != null) onChanged.run();
                        }, false);
                break;
            }
            case MirrlyPowerTelemetry.MODULE_VAULT: {
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyVaultSaveDeleted),
                        MirrlyConfig.isSaveDeletedMessages(),
                        checked -> {
                            MirrlyConfig.setSaveDeletedMessages(checked);
                            if (onChanged != null) onChanged.run();
                        }, true);
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyVaultSaveDeletedChats),
                        MirrlyConfig.isSaveDeletedChats(),
                        checked -> {
                            MirrlyConfig.setSaveDeletedChats(checked);
                            if (onChanged != null) onChanged.run();
                        }, true);
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyVaultSaveHistory),
                        MirrlyConfig.saveEditHistory,
                        checked -> {
                            MirrlyConfig.setSaveEditHistory(checked);
                            if (onChanged != null) onChanged.run();
                        }, false);
                break;
            }
            case MirrlyPowerTelemetry.MODULE_TRANSLATOR: {
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyTranslatorMsgButtonToggle),
                        MirrlyConfig.isMsgTranslateButtonEnabled(),
                        checked -> {
                            MirrlyConfig.setMsgTranslateButtonEnabled(checked);
                            if (onChanged != null) onChanged.run();
                        }, true);
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlySttEnableToggle),
                        MirrlyConfig.isFreeSttEnabled(),
                        checked -> {
                            MirrlyConfig.setFreeSttEnabled(checked);
                            if (onChanged != null) onChanged.run();
                        }, false);
                break;
            }
            case MirrlyPowerTelemetry.MODULE_INTERFACE:
            default: {
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyVibrationDisableAll),
                        MirrlyConfig.isDisableAllVibrations(),
                        checked -> {
                            MirrlyConfig.setDisableAllVibrations(checked);
                            if (onChanged != null) onChanged.run();
                        }, true);
                addSwitchRow(switchesCard, context, resourcesProvider,
                        LocaleController.getString(R.string.MirrlyPowerDirectHideStories),
                        MirrlyInterfaceConfig.isHideTopStories(),
                        checked -> {
                            MirrlyInterfaceConfig.setHideTopStories(checked);
                            if (onChanged != null) onChanged.run();
                        }, false);
                break;
            }
        }
        box.root.addView(switchesCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Auto-Eco policies mapped directly to this module
        LinearLayout ecoCard = buildModuleAutoEcoCard(context, resourcesProvider, mod.moduleId, onChanged);
        if (ecoCard != null) {
            box.root.addView(
                    createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPowerAutoEcoActionsHeader)),
                    LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6)
            );
            box.root.addView(ecoCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));
        }

        ButtonWithCounterView openBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        openBtn.setText(LocaleController.getString(R.string.MirrlyPowerOpenModuleSettings), false);
        openBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            openModuleSettingsScreen(fragment, mod.moduleId);
        });
        box.root.addView(openBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    @Nullable
    private static LinearLayout buildModuleAutoEcoCard(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int moduleId,
            @Nullable Runnable onChanged
    ) {
        LinearLayout card = createSurfaceCard(context, resourcesProvider);
        card.setPadding(dp(4), dp(2), dp(4), dp(2));
        boolean hasAny = false;
        if (moduleId == MirrlyPowerTelemetry.MODULE_GLASS) {
            hasAny = true;
            addEcoFlagSwitch(card, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyPowerEcoRuleGlassQuality),
                    MirrlyConfig.POWER_ECO_FLAG_GLASS_QUALITY, true, onChanged);
            addEcoFlagSwitch(card, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyPowerEcoRuleLiquid),
                    MirrlyConfig.POWER_ECO_FLAG_LIQUID_EVERYWHERE, true, onChanged);
            addEcoFlagSwitch(card, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyPowerEcoRuleBlur),
                    MirrlyConfig.POWER_ECO_FLAG_GLASS_BLUR, false, onChanged);
        } else if (moduleId == MirrlyPowerTelemetry.MODULE_INTERFACE) {
            hasAny = true;
            addEcoFlagSwitch(card, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyPowerEcoRuleVibration),
                    MirrlyConfig.POWER_ECO_FLAG_VIBRATIONS, true, onChanged);
            addEcoFlagSwitch(card, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyPowerEcoRuleLiteMode),
                    MirrlyConfig.POWER_ECO_FLAG_LITEMODE, false, onChanged);
        } else if (moduleId == MirrlyPowerTelemetry.MODULE_PUSH) {
            hasAny = true;
            addEcoFlagSwitch(card, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyPowerEcoRulePush),
                    MirrlyConfig.POWER_ECO_FLAG_PUSH_INTERVAL, false, onChanged);
        }
        return hasAny ? card : null;
    }

    private static void addEcoFlagSwitch(
            @NonNull LinearLayout parent,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String title,
            int flag,
            boolean divider,
            @Nullable Runnable onChanged
    ) {
        addSwitchRow(parent, context, resourcesProvider, title, MirrlyConfig.isPowerEcoFlagEnabled(flag), checked -> {
            MirrlyConfig.setPowerEcoFlag(flag, checked);
            if (onChanged != null) onChanged.run();
        }, divider);
    }

    private static void openModuleSettingsScreen(@NonNull BaseFragment fragment, int moduleId) {
        switch (moduleId) {
            case MirrlyPowerTelemetry.MODULE_ENGINE:
                fragment.presentFragment(new MirrlyNetworkSettingsActivity());
                break;
            case MirrlyPowerTelemetry.MODULE_PUSH:
                fragment.presentFragment(new MirrlyNotificationsSettingsActivity());
                break;
            case MirrlyPowerTelemetry.MODULE_GLASS:
                fragment.presentFragment(new MirrlyCustomizationActivity());
                break;
            case MirrlyPowerTelemetry.MODULE_VAULT:
                fragment.presentFragment(new MirrlyVaultSettingsActivity());
                break;
            case MirrlyPowerTelemetry.MODULE_TRANSLATOR:
                fragment.presentFragment(new MirrlyTranslatorSettingsActivity());
                break;
            case MirrlyPowerTelemetry.MODULE_INTERFACE:
            default:
                fragment.presentFragment(new MirrlyInterfaceSettingsActivity());
                break;
        }
    }

    // =========================================================================================
    // Shared Frosted Layout Helpers
    // =========================================================================================

    private static final class SheetBox {
        final ScrollView scrollView;
        final LinearLayout root;

        SheetBox(ScrollView scrollView, LinearLayout root) {
            this.scrollView = scrollView;
            this.root = root;
        }
    }

    private static SheetBox createFrostedSheetBox(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(18));
        scrollView.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        return new SheetBox(scrollView, root);
    }

    private static void addLottieHeader(
            @NonNull LinearLayout root,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @RawRes int rawRes,
            @NonNull CharSequence title,
            @Nullable CharSequence subtitle
    ) {
        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(context, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 84, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(rawRes, 66, 66);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            particles.flingParticles(105f);
            iconView.animate().cancel();
            iconView.setScaleX(0.88f);
            iconView.setScaleY(0.88f);
            iconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(400)
                    .setInterpolator(new OvershootInterpolator(2.2f))
                    .start();
        });
        headerBox.addView(iconView, LayoutHelper.createFrame(66, 66, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 84, 0, 0, 0, 2));

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, subtitle != null ? 4 : 12));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView subView = new TextView(context);
            subView.setText(subtitle);
            subView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            subView.setGravity(Gravity.CENTER);
            subView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
            root.addView(subView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        }
    }

    private static TextView createSectionLabel(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull CharSequence text
    ) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        tv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        return tv;
    }

    private static TextView createFooterHint(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull CharSequence text
    ) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tv.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        tv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        return tv;
    }

    private static LinearLayout createSurfaceCard(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));
        return card;
    }

    private static TextView createCompactPillButton(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String label
    ) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        tv.setTypeface(AndroidUtilities.bold());
        int blue = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
        tv.setTextColor(blue);
        tv.setPadding(dp(10), dp(5), dp(10), dp(5));
        tv.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(blue, 0x1E)));
        ScaleStateListAnimator.apply(tv, 0.04f, 1.15f);
        return tv;
    }

    private static SlideChooseView createSlideChooser(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int selectedIndex,
            @NonNull String[] labels,
            @NonNull Utilities.Callback<Integer> onSelected
    ) {
        SlideChooseView chooser = new SlideChooseView(context, resourcesProvider);
        chooser.setOptions(Math.max(0, Math.min(labels.length - 1, selectedIndex)), labels);
        chooser.setCallback(index -> onSelected.run(index));
        MirrlyUiKit.attachDisallowInterceptTouch(chooser);
        return chooser;
    }

    private static void addSwitchRow(
            @NonNull LinearLayout parent,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String title,
            boolean initialChecked,
            @NonNull Utilities.Callback<Boolean> onToggle,
            boolean divider
    ) {
        CheckBoxCell cell = new CheckBoxCell(context, 4, 21, resourcesProvider);
        cell.setText(title, "", initialChecked, divider);
        cell.setOnClickListener(v -> {
            boolean next = !cell.isChecked();
            cell.setChecked(next, true);
            onToggle.run(next);
        });
        parent.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46));
    }

    private static void addStatusKeyRow(
            @NonNull LinearLayout card,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String label,
            @NonNull String value,
            int valueColorKey,
            boolean divider
    ) {
        View row = createStatusRowView(context, resourcesProvider, label, value, valueColorKey, divider);
        card.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static View addClickableStatusRow(
            @NonNull LinearLayout card,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String label,
            @NonNull String value,
            int valueColorKey,
            boolean divider
    ) {
        View row = createStatusRowView(context, resourcesProvider, label, value, valueColorKey, divider);
        row.setBackground(Theme.getSelectorDrawable(false));
        ScaleStateListAnimator.apply(row, 0.01f, 1.2f);
        card.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return row;
    }

    private static View createStatusRowView(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String label,
            @NonNull String value,
            int valueColorKey,
            boolean divider
    ) {
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(9), dp(2), dp(9));

        TextView k = new TextView(context);
        k.setText(label);
        k.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
        k.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        k.setSingleLine(true);
        k.setEllipsize(TextUtils.TruncateAt.END);
        k.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        TextView v = new TextView(context);
        v.setText(value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        v.setTypeface(AndroidUtilities.bold());
        int valColor = Theme.getColor(valueColorKey, resourcesProvider);
        v.setTextColor(valColor);
        v.setPadding(dp(8), dp(3), dp(8), dp(3));
        v.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(valColor, 0x20)));
        v.setSingleLine(true);

        if (LocaleController.isRTL) {
            row.addView(v, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
            row.addView(k, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            row.addView(k, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));
            row.addView(v, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        container.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (divider) {
            View div = new View(context);
            div.setBackgroundColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            container.addView(div, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1));
        }
        return container;
    }
}
