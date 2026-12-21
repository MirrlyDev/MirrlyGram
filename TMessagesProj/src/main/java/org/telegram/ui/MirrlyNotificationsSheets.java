package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RawRes;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.NotificationsService;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.messenger.mirrly.MirrlyPowerPolicy;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry;
import org.telegram.messenger.mirrly.MirrlyPushKeepAliveController;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SeekBarView;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Native frosted bottom sheets for granular configuration of MirrlyGram background push delivery,
 * foreground banner disguise, split Wi-Fi / Mobile keep-alive sliders, WakeLock tuning, OEM battery,
 * deleted notification retention, shade action buttons, and Android channel inspection/repair.
 */
public final class MirrlyNotificationsSheets {

    private static final int[] WIFI_PRESETS = {5, 10, 20, 30, 45};
    private static final int[] MOBILE_PRESETS = {1, 2, 3, 5, 10, 15};
    private static final int[] WAKELOCK_OPTIONS = {0, 2500, 3500, 5000, 8000};
    private static final int[] MUTE_DURATION_OPTIONS = {15, 60, 480, 1440};

    private MirrlyNotificationsSheets() {
    }

    // =========================================================================================
    // 1. Foreground Banner Style, Disguise & Hiding Guide
    // =========================================================================================

    public static void showBannerAndServiceSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Activity activity = fragment.getParentActivity();
        final Context context = activity;

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, true);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_private,
                LocaleController.getString(R.string.MirrlyNotifBannerSheetTitle), null);

        TextView styleLabel = createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifBannerStyleTitle));
        box.root.addView(styleLabel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));

        final int[] selectedStyle = new int[]{MirrlyConfig.getPushBannerStyle()};

        LinearLayout customTitleContainer = new LinearLayout(context);
        customTitleContainer.setOrientation(LinearLayout.VERTICAL);
        EditTextBoldCursor customInput = createSurfaceInput(
                context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifBannerCustomHint),
                MirrlyConfig.getPushBannerCustomText(),
                64
        );
        TextView customLabel = createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifBannerCustomTitle));
        customTitleContainer.addView(customLabel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));
        customTitleContainer.addView(customInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 12));

        Runnable syncVisibility = () ->
                customTitleContainer.setVisibility(selectedStyle[0] == MirrlyConfig.PUSH_BANNER_STYLE_DISGUISED ? View.VISIBLE : View.GONE);

        SlideChooseView styleChooser = createSlideChooser(
                context, resourcesProvider,
                selectedStyle[0],
                new String[]{
                        LocaleController.getString(R.string.MirrlyNotifBannerStyleDefault),
                        LocaleController.getString(R.string.MirrlyNotifBannerStyleCompact),
                        LocaleController.getString(R.string.MirrlyNotifBannerStyleDisguised)
                },
                idx -> {
                    selectedStyle[0] = idx;
                    MirrlyConfig.setPushBannerStyle(idx);
                    syncVisibility.run();
                    if (onUpdated != null) onUpdated.run();
                }
        );
        box.root.addView(styleChooser, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));
        box.root.addView(customTitleContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        syncVisibility.run();

        customInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (selectedStyle[0] == MirrlyConfig.PUSH_BANNER_STYLE_DISGUISED) {
                    MirrlyConfig.setPushBannerCustomText(s != null ? s.toString() : "");
                }
            }
        });

        LinearLayout guideCard = createSurfaceCard(context, resourcesProvider);
        addGuideMethodRow(guideCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifGuideM1Title),
                LocaleController.getString(R.string.MirrlyNotifGuideM1Desc), null, true);
        addGuideMethodRow(guideCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifGuideM2Title),
                LocaleController.getString(R.string.MirrlyNotifGuideM2Desc),
                LocaleController.getString(R.string.MirrlyNotifGuideBestTag), true);
        addGuideMethodRow(guideCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifGuideM3Title),
                LocaleController.getString(R.string.MirrlyNotifGuideM3Desc), null, false);
        box.root.addView(guideCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        ButtonWithCounterView openChannelBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        openChannelBtn.setText(LocaleController.getString(R.string.MirrlyNotifGuideOpenChannelBtn), false);
        openChannelBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(openChannelBtn);
            if (MirrlyConfig.getPushServiceMode() != MirrlyConfig.PUSH_MODE_FOREGROUND) {
                MirrlyConfig.setPushServiceMode(MirrlyConfig.PUSH_MODE_FOREGROUND);
            }
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
            if (BulletinFactory.canShowBulletin(fragment)
                    && !MirrlyPushKeepAliveController.isServiceChannelHidden(activity)) {
                BulletinFactory.of(fragment).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(R.string.MirrlyNotifChannelToast)
                ).show();
            }
            MirrlyPushKeepAliveController.openServiceChannelSettings(activity);
        });
        box.root.addView(openChannelBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView closeBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        closeBtn.setText(LocaleController.getString(R.string.OK), false);
        closeBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
        });
        box.root.addView(closeBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> {
            AndroidUtilities.hideKeyboard(customInput);
            if (selectedStyle[0] == MirrlyConfig.PUSH_BANNER_STYLE_DISGUISED) {
                MirrlyConfig.setPushBannerCustomText(customInput.getText() != null ? customInput.getText().toString() : "");
            }
            if (onUpdated != null) onUpdated.run();
        });
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 2. Custom Interval Slider + Presets Sheet (Wi-Fi 1-60m / Mobile 1-30m)
    // =========================================================================================

    public static void showIntervalSliderSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            boolean isWifi,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        final int minVal = isWifi ? MirrlyConfig.PUSH_WIFI_MIN_INTERVAL : MirrlyConfig.PUSH_MOBILE_MIN_INTERVAL;
        final int maxVal = isWifi ? MirrlyConfig.PUSH_WIFI_MAX_INTERVAL : MirrlyConfig.PUSH_MOBILE_MAX_INTERVAL;
        final int[] presets = isWifi ? WIFI_PRESETS : MOBILE_PRESETS;
        final int[] currentMinutes = new int[]{
                isWifi ? MirrlyConfig.getPowerPushWifiIntervalMinutes() : MirrlyConfig.getPowerPushMobileIntervalMinutes()
        };

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_schedule,
                LocaleController.getString(isWifi ? R.string.MirrlyNotifIntervalSheetWifi : R.string.MirrlyNotifIntervalSheetMobile),
                null);

        LinearLayout sliderCard = createSurfaceCard(context, resourcesProvider);
        sliderCard.setPadding(dp(16), dp(14), dp(16), dp(14));

        AnimatedTextView valueView = new AnimatedTextView(context, true, true, true);
        valueView.setAnimationProperties(0.35f, 0, 180, CubicBezierInterpolator.EASE_OUT_QUINT);
        valueView.setTextSize(dp(22));
        valueView.setTypeface(AndroidUtilities.bold());
        valueView.setGravity(Gravity.CENTER);
        valueView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));
        valueView.setText(LocaleController.formatString(R.string.MirrlyNotifIntervalValueMin, currentMinutes[0]), false);
        sliderCard.addView(valueView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 30, 0, 0, 0, 8));

        SeekBarView seekBar = new SeekBarView(context, true, resourcesProvider);
        seekBar.setReportChanges(true);
        MirrlyUiKit.attachDisallowInterceptTouch(seekBar);
        seekBar.setProgress((currentMinutes[0] - minVal) / (float) (maxVal - minVal), false);
        sliderCard.addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 0, 0, 0, 4));

        LinearLayout rangeRow = new LinearLayout(context);
        rangeRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView leftBound = new TextView(context);
        leftBound.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        leftBound.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        leftBound.setText(LocaleController.formatString(R.string.MirrlyNotifIntervalValueMin, minVal));

        TextView rightBound = new TextView(context);
        rightBound.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        rightBound.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        rightBound.setText(LocaleController.formatString(R.string.MirrlyNotifIntervalValueMin, maxVal));

        if (LocaleController.isRTL) {
            rangeRow.addView(rightBound, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            rangeRow.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
            rangeRow.addView(leftBound, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        } else {
            rangeRow.addView(leftBound, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            rangeRow.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
            rangeRow.addView(rightBound, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        sliderCard.addView(rangeRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        box.root.addView(sliderCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        TextView presetsLabel = createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifIntervalPresetsLabel));
        box.root.addView(presetsLabel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));

        LinearLayout chipsRow = createScrollableChipsContainer(context, box.root);
        final TextView[] chipViews = new TextView[presets.length];

        Runnable refreshChipStyles = () -> {
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int muted = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
            for (int i = 0; i < presets.length; i++) {
                boolean selected = presets[i] == currentMinutes[0];
                chipViews[i].setTextColor(selected ? accent : Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
                chipViews[i].setBackground(Theme.createRoundRectDrawable(
                        dp(10),
                        ColorUtils.setAlphaComponent(selected ? accent : muted, selected ? 0x26 : 0x18)
                ));
            }
        };

        Runnable applyInterval = () -> {
            if (isWifi) {
                MirrlyConfig.setPowerPushWifiIntervalMinutes(currentMinutes[0]);
            } else {
                MirrlyConfig.setPowerPushMobileIntervalMinutes(currentMinutes[0]);
            }
            if (onUpdated != null) onUpdated.run();
        };

        for (int i = 0; i < presets.length; i++) {
            final int pVal = presets[i];
            TextView chip = addPresetChip(chipsRow, context, resourcesProvider,
                    LocaleController.formatString(R.string.MirrlyNotifIntervalValueMin, pVal), () -> {
                        currentMinutes[0] = pVal;
                        valueView.setText(LocaleController.formatString(R.string.MirrlyNotifIntervalValueMin, pVal), true);
                        seekBar.setProgress((pVal - minVal) / (float) (maxVal - minVal), true);
                        refreshChipStyles.run();
                        applyInterval.run();
                    });
            chipViews[i] = chip;
        }
        refreshChipStyles.run();

        seekBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                int val = minVal + Math.round(progress * (maxVal - minVal));
                if (val != currentMinutes[0]) {
                    currentMinutes[0] = val;
                    valueView.setText(LocaleController.formatString(R.string.MirrlyNotifIntervalValueMin, val), true);
                    refreshChipStyles.run();
                    if (val == minVal || val == maxVal) {
                        try {
                            seekBar.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        } catch (Throwable ignore) {
                        }
                    }
                }
                if (stop) {
                    applyInterval.run();
                }
            }

            @Override
            public void onSeekBarPressed(boolean pressed) {
            }
        });

        TextView hintTv = createFooterHint(context, resourcesProvider,
                LocaleController.getString(isWifi ? R.string.MirrlyNotifIntervalSliderHintWifi : R.string.MirrlyNotifIntervalSliderHintMobile));
        box.root.addView(hintTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 4, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView doneBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        doneBtn.setText(LocaleController.getString(R.string.OK), false);
        doneBtn.setOnClickListener(v -> {
            applyInterval.run();
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
        });
        box.root.addView(doneBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> {
            applyInterval.run();
            if (onUpdated != null) onUpdated.run();
        });
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 3. Network, WakeLock Timeout & Charging Policy Sheet
    // =========================================================================================

    public static void showNetworkAndWakeLockSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.boosts,
                LocaleController.getString(R.string.MirrlyNotifNetworkTuneTitle), null);

        TextView wlLabel = createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifWakeLockTitle));
        box.root.addView(wlLabel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));

        int curWl = MirrlyConfig.getPushWakeLockTimeoutMs();
        int wlIdx = 0;
        for (int i = 0; i < WAKELOCK_OPTIONS.length; i++) {
            if (WAKELOCK_OPTIONS[i] == curWl) {
                wlIdx = i;
                break;
            }
        }
        SlideChooseView wlChooser = createSlideChooser(
                context, resourcesProvider,
                wlIdx,
                new String[]{
                        LocaleController.getString(R.string.MirrlyNotifWakeLockAuto),
                        LocaleController.formatString(R.string.MirrlyNotifWakeLockSec, "2.5"),
                        LocaleController.formatString(R.string.MirrlyNotifWakeLockSec, "3.5"),
                        LocaleController.formatString(R.string.MirrlyNotifWakeLockSec, "5"),
                        LocaleController.formatString(R.string.MirrlyNotifWakeLockSec, "8")
                },
                idx -> {
                    MirrlyConfig.setPushWakeLockTimeoutMs(WAKELOCK_OPTIONS[idx]);
                    if (onUpdated != null) onUpdated.run();
                }
        );
        box.root.addView(wlChooser, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout togglesCard = createSurfaceCard(context, resourcesProvider);
        togglesCard.setPadding(dp(6), dp(4), dp(6), dp(4));

        SharedPreferences globalNotifs = MessagesController.getGlobalNotificationsSettings();
        final boolean[] pushConnState = new boolean[]{globalNotifs.getBoolean("pushConnection", true)};
        addSwitchRow(togglesCard, context, resourcesProvider,
                LocaleController.getString(R.string.NotificationsServiceConnection),
                pushConnState[0],
                checked -> {
                    pushConnState[0] = checked;
                    globalNotifs.edit().putBoolean("pushConnection", checked).apply();
                    for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                        if (UserConfig.getInstance(a).isClientActivated()) {
                            ConnectionsManager.getInstance(a).setPushConnectionEnabled(checked);
                        }
                    }
                    MirrlyConfig.notifyNotificationSettingsChanged();
                    if (onUpdated != null) onUpdated.run();
                }, true);

        addSwitchRow(togglesCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifChargeBoostToggle),
                MirrlyConfig.isPushChargeBoost(),
                checked -> {
                    MirrlyConfig.setPushChargeBoost(checked);
                    if (onUpdated != null) onUpdated.run();
                }, true);

        addSwitchRow(togglesCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifHandoverReconnectToggle),
                MirrlyConfig.isPushReconnectOnHandover(),
                checked -> {
                    MirrlyConfig.setPushReconnectOnHandover(checked);
                    if (onUpdated != null) onUpdated.run();
                }, true);

        addSwitchRow(togglesCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifRespectEcoToggle),
                MirrlyConfig.isPushRespectEcoInterval(),
                checked -> {
                    MirrlyConfig.setPushRespectEcoInterval(checked);
                    if (onUpdated != null) onUpdated.run();
                }, false);

        box.root.addView(togglesCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView closeBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        closeBtn.setText(LocaleController.getString(R.string.OK), false);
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
    // 4. Battery Optimization, POST_NOTIFICATIONS & OEM Autostart Sheet
    // =========================================================================================

    public static void showBatteryAndOemSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Activity activity = fragment.getParentActivity();
        Context context = activity;

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.boosts,
                LocaleController.getString(R.string.MirrlyNotifBatteryOemTitle), null);

        LinearLayout statusCard = createSurfaceCard(context, resourcesProvider);
        boolean notifAllowed = MirrlyPushKeepAliveController.areAppNotificationsAllowed(context);
        boolean unrestricted = MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(context);
        boolean fgsMode = MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_FOREGROUND;
        boolean channelHidden = MirrlyPushKeepAliveController.isServiceChannelHidden(context);

        addStatusKeyRow(statusCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifPermNotifRow),
                LocaleController.getString(notifAllowed ? R.string.MirrlyNotifPermAllowed : R.string.MirrlyNotifPermBlocked),
                notifAllowed ? Theme.key_color_green : Theme.key_color_red,
                true);
        addStatusKeyRow(statusCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPowerUnrestrictedShort),
                LocaleController.getString(unrestricted ? R.string.MirrlyPowerStateOn : R.string.MirrlyPowerStateOptimized),
                unrestricted ? Theme.key_color_green : Theme.key_color_orange,
                true);
        addStatusKeyRow(statusCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifBannerRow),
                LocaleController.getString(!fgsMode
                        ? R.string.MirrlyNotifBannerOff
                        : (channelHidden ? R.string.MirrlyNotifBannerHidden : R.string.MirrlyNotifBannerVisible)),
                Theme.key_windowBackgroundWhiteBlueText4,
                false);
        box.root.addView(statusCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        TextView oemTip = createFooterHint(context, resourcesProvider, MirrlyPushKeepAliveController.getOemVendorGuidance());
        box.root.addView(oemTip, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        ButtonWithCounterView batteryBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, !unrestricted);
        batteryBtn.setText(LocaleController.getString(R.string.MirrlyNotifOpenBatteryBtn), false);
        batteryBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(batteryBtn);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            MirrlyPushKeepAliveController.requestIgnoreBatteryOptimizations(activity);
        });
        box.root.addView(batteryBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView autostartBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        autostartBtn.setText(LocaleController.getString(R.string.MirrlyNotifOpenAutostartBtn), false);
        autostartBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(autostartBtn);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            MirrlyPushKeepAliveController.openOemAutostartOrBatterySettings(activity);
        });
        box.root.addView(autostartBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 8));

        ButtonWithCounterView permsBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        permsBtn.setText(LocaleController.getString(R.string.MirrlyNotifOpenAppPermsBtn), false);
        permsBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(permsBtn);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            MirrlyPushKeepAliveController.openAppNotificationSettings(activity);
        });
        box.root.addView(permsBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> {
            if (onUpdated != null) onUpdated.run();
        });
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 5. Keep Deleted in Shade Detailed Config Sheet
    // =========================================================================================

    public static void showKeepDeletedSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, true);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_private,
                LocaleController.getString(R.string.MirrlyNotifKeepDeletedSheetTitle), null);

        TextView scopeTitle = createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDeletedScopeTitle));
        box.root.addView(scopeTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));

        SlideChooseView scopeChooser = createSlideChooser(
                context, resourcesProvider,
                MirrlyConfig.getNotifKeepDeletedScope(),
                new String[]{
                        LocaleController.getString(R.string.MirrlyNotifDeletedScopeAll),
                        LocaleController.getString(R.string.MirrlyNotifDeletedScopeNoChannels),
                        LocaleController.getString(R.string.MirrlyNotifDeletedScopePrivate)
                },
                idx -> {
                    MirrlyConfig.setNotifKeepDeletedScope(idx);
                    if (onUpdated != null) onUpdated.run();
                }
        );
        box.root.addView(scopeChooser, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        TextView prefixModeTitle = createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDeletedPrefixModeTitle));
        box.root.addView(prefixModeTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));

        final int[] selectedPrefixMode = new int[]{MirrlyConfig.getNotifDeletedPrefixMode()};

        LinearLayout customPrefixBox = new LinearLayout(context);
        customPrefixBox.setOrientation(LinearLayout.VERTICAL);
        TextView customPrefixLabel = createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDeletedCustomPrefixTitle));
        EditTextBoldCursor prefixInput = createSurfaceInput(
                context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifDeletedCustomPrefixHint),
                MirrlyConfig.getNotifDeletedCustomPrefix(),
                24
        );
        customPrefixBox.addView(customPrefixLabel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));
        customPrefixBox.addView(prefixInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 10));

        Runnable syncPrefixInput = () ->
                customPrefixBox.setVisibility(selectedPrefixMode[0] == MirrlyConfig.NOTIF_DELETED_PREFIX_CUSTOM ? View.VISIBLE : View.GONE);

        SlideChooseView prefixChooser = createSlideChooser(
                context, resourcesProvider,
                selectedPrefixMode[0],
                new String[]{
                        LocaleController.getString(R.string.MirrlyNotifDeletedPrefixDefault),
                        LocaleController.getString(R.string.MirrlyNotifDeletedPrefixCompact),
                        LocaleController.getString(R.string.MirrlyNotifDeletedPrefixCustom)
                },
                idx -> {
                    selectedPrefixMode[0] = idx;
                    MirrlyConfig.setNotifDeletedPrefixMode(idx);
                    syncPrefixInput.run();
                    if (onUpdated != null) onUpdated.run();
                }
        );
        box.root.addView(prefixChooser, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));
        box.root.addView(customPrefixBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        syncPrefixInput.run();

        prefixInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (selectedPrefixMode[0] == MirrlyConfig.NOTIF_DELETED_PREFIX_CUSTOM) {
                    MirrlyConfig.setNotifDeletedCustomPrefix(s != null ? s.toString() : "");
                }
            }
        });

        LinearLayout flagsCard = createSurfaceCard(context, resourcesProvider);
        flagsCard.setPadding(dp(6), dp(4), dp(6), dp(4));
        addSwitchRow(flagsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifKeepDeleted),
                MirrlyConfig.isKeepDeletedInNotifications(),
                checked -> {
                    MirrlyConfig.setKeepDeletedInNotifications(checked);
                    if (onUpdated != null) onUpdated.run();
                }, true);
        addSwitchRow(flagsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifDeletedSilentToggle),
                MirrlyConfig.isNotifKeepDeletedSilentUpdate(),
                checked -> {
                    MirrlyConfig.setNotifKeepDeletedSilentUpdate(checked);
                    if (onUpdated != null) onUpdated.run();
                }, true);
        addSwitchRow(flagsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifDeletedBadgeToggle),
                MirrlyConfig.isNotifCountDeletedInBadge(),
                checked -> {
                    MirrlyConfig.setNotifCountDeletedInBadge(checked);
                    if (onUpdated != null) onUpdated.run();
                }, false);
        box.root.addView(flagsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        int savedDeletedCount = NotificationsController.getTotalMirrlyDeletedShadeCount();
        ButtonWithCounterView clearBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        clearBtn.setText(LocaleController.formatString(R.string.MirrlyNotifDeletedClearBtn, savedDeletedCount), false);
        clearBtn.setEnabled(savedDeletedCount > 0);
        clearBtn.setAlpha(savedDeletedCount > 0 ? 1f : 0.5f);
        clearBtn.setOnClickListener(v -> {
            if (NotificationsController.getTotalMirrlyDeletedShadeCount() <= 0) {
                return;
            }
            AndroidUtilities.vibrateCursor(clearBtn);
            NotificationsController.clearAllMirrlyDeletedShadeMessages();
            clearBtn.setText(LocaleController.formatString(R.string.MirrlyNotifDeletedClearBtn, 0), true);
            clearBtn.setEnabled(false);
            clearBtn.setAlpha(0.5f);
            if (sheetHolder[0] != null) {
                BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                        .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyNotifDeletedClearedToast))
                        .show();
            }
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(clearBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 8));

        ButtonWithCounterView okBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        okBtn.setText(LocaleController.getString(R.string.OK), false);
        okBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
        });
        box.root.addView(okBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> {
            AndroidUtilities.hideKeyboard(prefixInput);
            if (selectedPrefixMode[0] == MirrlyConfig.NOTIF_DELETED_PREFIX_CUSTOM) {
                MirrlyConfig.setNotifDeletedCustomPrefix(prefixInput.getText() != null ? prefixInput.getText().toString() : "");
            }
            if (onUpdated != null) onUpdated.run();
        });
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 6. Quick Actions (Mute Duration & Passcode Lockscreen Policy) Sheet
    // =========================================================================================

    public static void showQuickActionsConfigSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_schedule,
                LocaleController.getString(R.string.MirrlyNotifActionsConfigTitle), null);

        TextView muteTitle = createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifMuteDurationTitle));
        box.root.addView(muteTitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));

        int curMute = MirrlyConfig.getNotifActionMuteMinutes();
        int muteIdx = 1;
        for (int i = 0; i < MUTE_DURATION_OPTIONS.length; i++) {
            if (MUTE_DURATION_OPTIONS[i] == curMute) {
                muteIdx = i;
                break;
            }
        }
        SlideChooseView muteChooser = createSlideChooser(
                context, resourcesProvider,
                muteIdx,
                new String[]{
                        LocaleController.getString(R.string.MirrlyNotifMute15m),
                        LocaleController.getString(R.string.MirrlyNotifMute1h),
                        LocaleController.getString(R.string.MirrlyNotifMute8h),
                        LocaleController.getString(R.string.MirrlyNotifMute24h)
                },
                idx -> {
                    MirrlyConfig.setNotifActionMuteMinutes(MUTE_DURATION_OPTIONS[idx]);
                    if (onUpdated != null) onUpdated.run();
                }
        );
        box.root.addView(muteChooser, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout flagsCard = createSurfaceCard(context, resourcesProvider);
        flagsCard.setPadding(dp(6), dp(4), dp(6), dp(4));
        addSwitchRow(flagsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifActionReplyToggle),
                MirrlyConfig.isNotifActionReplyEnabled(),
                checked -> {
                    MirrlyConfig.setNotifActionReplyEnabled(checked);
                    if (onUpdated != null) onUpdated.run();
                }, true);
        addSwitchRow(flagsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifActionReadToggle),
                MirrlyConfig.isNotifActionMarkReadEnabled(),
                checked -> {
                    MirrlyConfig.setNotifActionMarkReadEnabled(checked);
                    if (onUpdated != null) onUpdated.run();
                }, true);
        addSwitchRow(flagsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifActionMute1hToggle),
                MirrlyConfig.isNotifActionMute1hEnabled(),
                checked -> {
                    MirrlyConfig.setNotifActionMute1hEnabled(checked);
                    if (onUpdated != null) onUpdated.run();
                }, true);
        addSwitchRow(flagsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifActionDismissToggle),
                MirrlyConfig.isNotifActionDismissEnabled(),
                checked -> {
                    MirrlyConfig.setNotifActionDismissEnabled(checked);
                    if (onUpdated != null) onUpdated.run();
                }, true);
        addSwitchRow(flagsCard, context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifLockscreenActionsToggle),
                MirrlyConfig.isNotifLockscreenSafeActions(),
                checked -> {
                    MirrlyConfig.setNotifLockscreenSafeActions(checked);
                    if (onUpdated != null) onUpdated.run();
                }, false);
        box.root.addView(flagsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        TextView hint = createFooterHint(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifActionsLimitHint));
        box.root.addView(hint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView okBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        okBtn.setText(LocaleController.getString(R.string.OK), false);
        okBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
        });
        box.root.addView(okBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 7. Android Channels Health Inspector & Smart/Full Repair Sheet
    // =========================================================================================

    public static void showChannelsInspectorSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int currentAccount,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Activity activity = fragment.getParentActivity();
        Context context = activity;

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_schedule,
                LocaleController.getString(R.string.MirrlyNotifChannelsSheetTitle), null);

        LinearLayout listCard = createSurfaceCard(context, resourcesProvider);
        box.root.addView(listCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        Runnable populateChannels = () -> {
            listCard.removeAllViews();
            boolean appAllowed = MirrlyPushKeepAliveController.areAppNotificationsAllowed(context);
            View permRow = addClickableStatusRow(
                    listCard, context, resourcesProvider,
                    LocaleController.getString(R.string.MirrlyNotifPermNotifRow),
                    LocaleController.getString(appAllowed ? R.string.MirrlyNotifPermAllowed : R.string.MirrlyNotifPermBlocked),
                    appAllowed ? Theme.key_color_green : Theme.key_color_red,
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            );
            permRow.setOnClickListener(v -> MirrlyPushKeepAliveController.openAppNotificationSettings(activity));

            List<MirrlyPushKeepAliveController.ChannelCategoryStatus> statuses =
                    MirrlyPushKeepAliveController.getChannelsHealthSnapshot(context, currentAccount);
            for (int i = 0; i < statuses.size(); i++) {
                final MirrlyPushKeepAliveController.ChannelCategoryStatus st = statuses.get(i);
                String valueStr;
                int colorKey;
                if (st.status == MirrlyPushKeepAliveController.CHANNEL_STATUS_BLOCKED) {
                    valueStr = st.category == MirrlyPushKeepAliveController.CAT_SERVICE
                            ? LocaleController.getString(R.string.MirrlyNotifBannerHidden)
                            : LocaleController.getString(R.string.MirrlyNotifChannelStateBlocked);
                    colorKey = st.category == MirrlyPushKeepAliveController.CAT_SERVICE
                            ? Theme.key_windowBackgroundWhiteBlueText4
                            : Theme.key_color_red;
                } else if (st.status == MirrlyPushKeepAliveController.CHANNEL_STATUS_LOW) {
                    valueStr = LocaleController.getString(R.string.MirrlyNotifChannelStateLow);
                    colorKey = Theme.key_color_orange;
                } else if (st.status == MirrlyPushKeepAliveController.CHANNEL_STATUS_MISSING) {
                    valueStr = LocaleController.getString(R.string.MirrlyNotifChannelStateMissing);
                    colorKey = Theme.key_dialogTextGray3;
                } else {
                    String prio = formatImportanceShort(st.importance);
                    valueStr = st.category == MirrlyPushKeepAliveController.CAT_SERVICE
                            ? LocaleController.getString(R.string.MirrlyNotifBannerVisible)
                            : LocaleController.formatString(R.string.MirrlyNotifChannelStateOk, prio);
                    colorKey = Theme.key_color_green;
                }
                View catRow = addClickableStatusRow(
                        listCard, context, resourcesProvider,
                        LocaleController.getString(st.titleRes),
                        valueStr,
                        colorKey,
                        i < statuses.size() - 1
                );
                catRow.setOnClickListener(v -> {
                    AndroidUtilities.vibrateCursor(catRow);
                    MirrlyPushKeepAliveController.openNotificationChannelSettings(activity, st.primaryChannelId);
                });
            }
        };
        populateChannels.run();

        TextView footerHint = createFooterHint(context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifRepairHint));
        box.root.addView(footerHint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 14));

        ButtonWithCounterView smartRepairBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        smartRepairBtn.setText(LocaleController.getString(R.string.MirrlyNotifRepairBrokenBtn), false);
        smartRepairBtn.setOnClickListener(v -> {
            if (smartRepairBtn.isLoading()) return;
            AndroidUtilities.vibrateCursor(smartRepairBtn);
            smartRepairBtn.setLoading(true);
            NotificationsController.getInstance(currentAccount).repairBrokenNotificationChannelsOnly(repaired -> {
                smartRepairBtn.setLoading(false);
                populateChannels.run();
                if (onUpdated != null) onUpdated.run();
                if (sheetHolder[0] != null && sheetHolder[0].isShowing()) {
                    String msg = repaired > 0
                            ? LocaleController.formatString(R.string.MirrlyNotifRepairBrokenDoneToast, repaired)
                            : LocaleController.getString(R.string.MirrlyNotifRepairBrokenNoneToast);
                    BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                            .createSimpleBulletin(repaired > 0 ? R.raw.done : R.raw.info, msg)
                            .show();
                }
            });
        });
        box.root.addView(smartRepairBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView fullResetBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        fullResetBtn.setText(LocaleController.getString(R.string.MirrlyNotifResetChannelsBtn), false);
        fullResetBtn.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourcesProvider));
        fullResetBtn.setOnClickListener(v -> MirrlyUiKit.confirmDangerAction(
                fragment,
                resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifResetChannelsConfirmTitle),
                LocaleController.getString(R.string.MirrlyNotifResetChannelsConfirmMsg),
                LocaleController.getString(R.string.MirrlyNotifResetChannelsBtn),
                () -> {
                    NotificationsController.getInstance(currentAccount).forceRepairAllNotificationChannels();
                    AndroidUtilities.runOnUIThread(() -> {
                        populateChannels.run();
                        if (onUpdated != null) onUpdated.run();
                        if (sheetHolder[0] != null && sheetHolder[0].isShowing()) {
                            BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyNotifRepairChannelsToast))
                                    .show();
                        }
                    }, 350);
                }
        ));
        box.root.addView(fullResetBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> {
            if (onUpdated != null) onUpdated.run();
        });
        fragment.showDialog(sheet);
    }

    private static String formatImportanceShort(int importance) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return "High";
        }
        if (importance >= NotificationManager.IMPORTANCE_HIGH) {
            return "High";
        }
        if (importance == NotificationManager.IMPORTANCE_DEFAULT) {
            return "Default";
        }
        if (importance == NotificationManager.IMPORTANCE_LOW) {
            return "Low";
        }
        if (importance == NotificationManager.IMPORTANCE_MIN) {
            return "Min";
        }
        return "Off";
    }

    // =========================================================================================
    // 8. Push & Delivery Diagnostics Sheet
    // =========================================================================================

    public static void showNotificationDiagnosticsSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.boosts,
                LocaleController.getString(R.string.MirrlyNotifDiagTitle), null);

        LinearLayout card = createSurfaceCard(context, resourcesProvider);
        final AnimatedTextView modeVal = addAnimatedDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowMode));
        final AnimatedTextView routeVal = addAnimatedDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowRoute));
        final AnimatedTextView batteryVal = addAnimatedDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowBattery));
        final AnimatedTextView bannerVal = addAnimatedDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowBanner));
        final AnimatedTextView fcmVal = addAnimatedDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowFcm));
        box.root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        TextView oemTipView = createFooterHint(context, resourcesProvider, MirrlyPushKeepAliveController.getOemVendorGuidance());
        box.root.addView(oemTipView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        final ButtonWithCounterView verifyBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        verifyBtn.setText(LocaleController.getString(R.string.MirrlyNotifDiagCheckBtn), false);
        verifyBtn.setOnClickListener(v -> {
            if (verifyBtn.isLoading()) {
                return;
            }
            AndroidUtilities.vibrateCursor(verifyBtn);
            verifyBtn.setLoading(true);
            MirrlyPushKeepAliveController.forceReconnectAndProbe(() -> {
                verifyBtn.setLoading(false);
                bindDiagValues(context, true, modeVal, routeVal, batteryVal, bannerVal, fcmVal);
                if (sheetHolder[0] != null && sheetHolder[0].isShowing()) {
                    BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                            .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyNotifDiagVerifiedToast))
                            .show();
                }
            });
        });
        box.root.addView(verifyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView copyBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        copyBtn.setText(LocaleController.getString(R.string.MirrlyDiagCopyReport), false);
        copyBtn.setOnClickListener(v -> MirrlyUiKit.copyTextWithBulletin(
                fragment,
                buildDiagnosticsClipboardReport(context),
                LocaleController.getString(R.string.MirrlyDiagReportCopied),
                sheetHolder[0],
                resourcesProvider
        ));
        box.root.addView(copyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        bindDiagValues(context, false, modeVal, routeVal, batteryVal, bannerVal, fcmVal);
        fragment.showDialog(sheet);
    }

    private static AnimatedTextView addAnimatedDiagRow(
            @NonNull LinearLayout card,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String label
    ) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView labelView = new TextView(context);
        labelView.setText(label);
        labelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        labelView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        labelView.setSingleLine(true);
        labelView.setEllipsize(TextUtils.TruncateAt.END);
        labelView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        AnimatedTextView valView = new AnimatedTextView(context, true, true, true);
        valView.setAnimationProperties(0.35f, 0, 240, CubicBezierInterpolator.EASE_OUT_QUINT);
        valView.setTextSize(dp(13.5f));
        valView.setTypeface(AndroidUtilities.bold());
        valView.setGravity(LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT);
        valView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));

        if (LocaleController.isRTL) {
            row.addView(valView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 20, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
            row.addView(labelView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
        } else {
            row.addView(labelView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
            row.addView(valView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 20, Gravity.CENTER_VERTICAL));
        }
        card.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return valView;
    }

    private static void bindDiagValues(
            @NonNull Context context,
            boolean animated,
            @NonNull AnimatedTextView modeVal,
            @NonNull AnimatedTextView routeVal,
            @NonNull AnimatedTextView batteryVal,
            @NonNull AnimatedTextView bannerVal,
            @NonNull AnimatedTextView fcmVal
    ) {
        SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
        boolean pushEnabled = prefs.getBoolean("pushService", true);
        boolean stealth = MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH;

        String modeText = !pushEnabled
                ? LocaleController.getString(R.string.MirrlyPowerStateOff)
                : LocaleController.getString(stealth ? R.string.MirrlyNotifModeStealth : R.string.MirrlyNotifModeForeground);
        modeVal.setText(modeText, animated);

        boolean onWifi = MirrlyPowerPolicy.isCurrentlyOnWifi();
        int effMin = MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes();
        String netTag = onWifi
                ? LocaleController.formatString(R.string.MirrlyNotifTagWifiMin, effMin)
                : LocaleController.formatString(R.string.MirrlyNotifTagMobileMin, effMin);
        String transport = MirrlyEngineController.isLocalProxyActive()
                ? (MirrlyEngineController.isMtprotoSelected() ? "MTProto • " : "SOCKS5 • ")
                : "";
        routeVal.setText(transport + netTag, animated);

        boolean unrestricted = MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(context);
        batteryVal.setText(LocaleController.getString(
                unrestricted ? R.string.MirrlyPowerStateOn : R.string.MirrlyPowerStateOptimized
        ), animated);

        String bannerText;
        if (!MirrlyPushKeepAliveController.areAppNotificationsAllowed(context)) {
            bannerText = LocaleController.getString(R.string.MirrlyNotifPermBlocked);
        } else if (!pushEnabled || stealth) {
            bannerText = LocaleController.getString(R.string.MirrlyNotifBannerOff);
        } else if (MirrlyPushKeepAliveController.isServiceChannelHidden(context)) {
            bannerText = LocaleController.getString(R.string.MirrlyNotifBannerHidden);
        } else {
            bannerText = LocaleController.getString(R.string.MirrlyNotifBannerVisible);
        }
        bannerVal.setText(bannerText, animated);

        fcmVal.setText(LocaleController.getString(
                MirrlyPushKeepAliveController.isFcmTokenRegistered()
                        ? R.string.MirrlyNotifDiagFcmActive
                        : R.string.MirrlyNotifDiagFcmDirect
        ), animated);
    }

    @NonNull
    public static String buildDiagnosticsClipboardReport(@NonNull Context context) {
        SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
        boolean pushSvc = prefs.getBoolean("pushService", true);
        boolean pushConn = prefs.getBoolean("pushConnection", true);
        boolean stealth = MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH;
        boolean unrestricted = MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(context);
        boolean channelHidden = MirrlyPushKeepAliveController.isServiceChannelHidden(context);
        boolean appNotifsOk = MirrlyPushKeepAliveController.areAppNotificationsAllowed(context);
        boolean fcmOk = MirrlyPushKeepAliveController.isFcmTokenRegistered();
        long lastTickMs = MirrlyPushKeepAliveController.getLastSuccessfulTickWallMs();
        String lastTickStr = lastTickMs > 0
                ? new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(lastTickMs))
                : "none";
        MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();

        StringBuilder sb = new StringBuilder(440);
        sb.append("MirrlyGram Notification Diagnostics ").append(MirrlyUiKit.formatClientVersion()).append('\n');
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("App Notifications: ").append(appNotifsOk)
                .append(" | Service: ").append(pushSvc)
                .append(" | Socket: ").append(pushConn)
                .append(" | Mode: ").append(stealth ? "stealth" : "foreground")
                .append(" | BannerStyle: ").append(MirrlyConfig.getPushBannerStyle()).append('\n');
        sb.append("Intervals: Wi-Fi=").append(MirrlyConfig.getPowerPushWifiIntervalMinutes()).append("m")
                .append(", Mobile=").append(MirrlyConfig.getPowerPushMobileIntervalMinutes()).append("m")
                .append(", Effective=").append(MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes()).append("m")
                .append(" (onWifi=").append(MirrlyPowerPolicy.isCurrentlyOnWifi())
                .append(", autoEco=").append(MirrlyPowerPolicy.isAutoEcoActive())
                .append(", chargeBoost=").append(MirrlyConfig.isPushChargeBoost())
                .append(", wakeLockMs=").append(MirrlyPowerPolicy.getEffectivePushWakeLockTimeoutMs()).append(")\n");
        sb.append("Battery unrestricted: ").append(unrestricted)
                .append(" | Battery: ").append(snap.batteryLevel).append("% (charging=").append(snap.isCharging).append(")\n");
        sb.append("Banner channel hidden: ").append(channelHidden)
                .append(" | FCM registered: ").append(fcmOk)
                .append(" | Last tick: ").append(lastTickStr).append('\n');
        sb.append("KeepDeleted: ").append(MirrlyConfig.isKeepDeletedInNotifications())
                .append(" (scope=").append(MirrlyConfig.getNotifKeepDeletedScope())
                .append(", badge=").append(MirrlyConfig.isNotifCountDeletedInBadge())
                .append(") | Actions: reply=").append(MirrlyConfig.isNotifActionReplyEnabled())
                .append(", read=").append(MirrlyConfig.isNotifActionMarkReadEnabled())
                .append(", muteMin=").append(MirrlyConfig.isNotifActionMute1hEnabled() ? MirrlyConfig.getNotifActionMuteMinutes() : 0)
                .append(", dismiss=").append(MirrlyConfig.isNotifActionDismissEnabled()).append('\n');
        sb.append("MirrlyEngine: loaded=").append(MirrlyEngineController.isLibraryLoaded())
                .append(", active=").append(MirrlyEngineController.isLocalProxyActive());
        return sb.toString();
    }

    // =========================================================================================
    // Shared Frosted Sheet Building Helpers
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
            @Nullable Theme.ResourcesProvider resourcesProvider,
            boolean withKeyboardPadding
    ) {
        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(withKeyboardPadding ? 20 : 18));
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
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 86, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(rawRes, 68, 68);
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
        headerBox.addView(iconView, LayoutHelper.createFrame(68, 68, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 86, 0, 0, 0, 2));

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

    private static EditTextBoldCursor createSurfaceInput(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String hint,
            @Nullable String initialValue,
            int maxLength
    ) {
        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);

        EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        edit.setTextColor(textPrimary);
        edit.setHintTextColor(textSecondary);
        edit.setHint(hint);
        edit.setCursorColor(accent);
        edit.setCursorSize(dp(18));
        edit.setCursorWidth(1.5f);
        edit.setSingleLine(true);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        edit.setGravity(LocaleController.isRTL ? (Gravity.RIGHT | Gravity.CENTER_VERTICAL) : (Gravity.LEFT | Gravity.CENTER_VERTICAL));
        edit.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, resourcesProvider, false));
        if (maxLength > 0) {
            edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        }
        if (!TextUtils.isEmpty(initialValue)) {
            edit.setText(initialValue);
            edit.setSelection(initialValue.length());
        }
        return edit;
    }

    private static SlideChooseView createSlideChooser(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int selectedIndex,
            @NonNull String[] labels,
            @NonNull org.telegram.messenger.Utilities.Callback<Integer> onSelected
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
            @NonNull org.telegram.messenger.Utilities.Callback<Boolean> onToggle,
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

    private static LinearLayout createScrollableChipsContainer(
            @NonNull Context context,
            @NonNull LinearLayout root
    ) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        MirrlyUiKit.attachDisallowInterceptTouch(scroll);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(row, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        root.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));
        return row;
    }

    private static TextView addPresetChip(
            @NonNull LinearLayout row,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String label,
            @NonNull Runnable onClick
    ) {
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        chip.setTypeface(AndroidUtilities.bold());
        chip.setPadding(dp(11), dp(6), dp(11), dp(6));
        ScaleStateListAnimator.apply(chip, 0.04f, 1.2f);
        chip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(chip);
            onClick.run();
        });
        row.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 6, 0));
        return chip;
    }

    private static void addGuideMethodRow(
            @NonNull LinearLayout card,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String title,
            @NonNull String desc,
            @Nullable String badge,
            boolean needDivider
    ) {
        LinearLayout block = new LinearLayout(context);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(0, dp(6), 0, dp(6));

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        if (!TextUtils.isEmpty(badge)) {
            TextView badgeView = new TextView(context);
            badgeView.setText(badge);
            badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            badgeView.setTypeface(AndroidUtilities.bold());
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            badgeView.setTextColor(accent);
            badgeView.setPadding(dp(8), dp(2), dp(8), dp(2));
            badgeView.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(accent, 0x24)));
            if (LocaleController.isRTL) {
                topRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
                topRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
            } else {
                topRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
                topRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
            }
        } else {
            topRow.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        TextView descView = new TextView(context);
        descView.setText(desc);
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
        descView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        descView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

        block.addView(topRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 3));
        block.addView(descView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        card.addView(block, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (needDivider) {
            View div = new View(context);
            div.setBackgroundColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            card.addView(div, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 0, 2, 0, 2));
        }
    }
}
