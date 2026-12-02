package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.messenger.mirrly.MirrlyPowerPolicy;
import org.telegram.messenger.mirrly.MirrlyPowerTelemetry;
import org.telegram.messenger.mirrly.MirrlyPushKeepAliveController;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * MirrlyGram Notifications & Background Delivery settings screen.
 * Manages Foreground Service vs Stealth (no-banner) push mode, 1-tap system service channel
 * hiding, split Wi-Fi (20 min default) and Mobile (3 min default) wakeup intervals,
 * deleted-message retention in Android shade, and customizable notification action buttons.
 */
public class MirrlyNotificationsSettingsActivity extends MirrlyBaseSettingsFragment
        implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;

    private static final int ID_MODE_SEGMENT = 10;
    private static final int ID_PUSH_SERVICE_ENABLED = 11;
    private static final int ID_BANNER_CHANNEL = 12;
    private static final int ID_BATTERY_UNRESTRICTED = 13;
    private static final int ID_OPEN_DIAGNOSTICS = 14;

    private static final int ID_WIFI_SEGMENT = 20;
    private static final int ID_MOBILE_SEGMENT = 21;

    private static final int ID_KEEP_DELETED = 30;
    private static final int ID_QUIET_SCREEN_ON = 31;

    private static final int ID_ACTION_REPLY = 40;
    private static final int ID_ACTION_READ = 41;
    private static final int ID_ACTION_MUTE_1H = 42;

    private static final int ID_REPAIR_CHANNELS = 50;

    @Override
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        MirrlyPushKeepAliveController.init(ApplicationLoader.applicationContext);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyNotificationSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyPowerPolicyChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyNotificationSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyPowerPolicyChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlySettingsNotificationsTitle);
    }

    public static String getShortHubBadge() {
        SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
        if (!prefs.getBoolean("pushService", true)) {
            return LocaleController.getString(R.string.MirrlyPowerStateOff);
        }
        int effMin = MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes();
        return LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, effMin);
    }

    private CharSequence[] buildHeroSubtitles() {
        SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
        boolean pushOn = prefs.getBoolean("pushService", true);
        String modeLabel;
        if (!pushOn) {
            modeLabel = LocaleController.getString(R.string.MirrlyPowerStateOff);
        } else if (MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH) {
            modeLabel = LocaleController.getString(R.string.MirrlyNotifModeStealth);
        } else {
            modeLabel = LocaleController.getString(R.string.MirrlyNotifModeForeground);
        }

        boolean onWifi = MirrlyPowerPolicy.isCurrentlyOnWifi();
        int effMin = MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes();
        String routeTag = onWifi
                ? LocaleController.formatString(R.string.MirrlyNotifTagWifiMin, effMin)
                : LocaleController.formatString(R.string.MirrlyNotifTagMobileMin, effMin);
        return new CharSequence[]{
                LocaleController.formatString(R.string.MirrlyNotifHeroPillFormat, modeLabel, routeTag)
        };
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();
        Context ctx = ApplicationLoader.applicationContext;
        SharedPreferences notifPrefs = MessagesController.getGlobalNotificationsSettings();
        boolean pushEnabled = notifPrefs.getBoolean("pushService", true);
        int mode = MirrlyConfig.getPushServiceMode();
        boolean isStealth = mode == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH;

        CharSequence[] heroSubs = buildHeroSubtitles();
        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_schedule,
                        false,
                        getScreenTitle(),
                        heroSubs,
                        heroSubs[0]
                )
        ));

        // 1. Background Delivery Mode & Banner Control
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifModeHeader)));
        items.add(MirrlyUiKit.SegmentedCardCell.Factory.of(
                ID_MODE_SEGMENT,
                new MirrlyUiKit.SegmentedSpec(
                        R.drawable.msg_notifications,
                        LocaleController.getString(R.string.MirrlyNotifModeForeground),
                        R.drawable.outline_shield_check,
                        LocaleController.getString(R.string.MirrlyNotifModeStealth),
                        isStealth ? 1 : 0,
                        this::handleModeSelected
                )
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_PUSH_SERVICE_ENABLED,
                R.drawable.msg_notifications,
                LocaleController.getString(R.string.NotificationsService),
                pushEnabled
        ));
        if (pushEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            int bannerValRes;
            if (isStealth) {
                bannerValRes = R.string.MirrlyNotifBannerOff;
            } else {
                bannerValRes = MirrlyPushKeepAliveController.isServiceChannelHidden(ctx)
                        ? R.string.MirrlyNotifBannerHidden
                        : R.string.MirrlyNotifBannerVisible;
            }
            items.add(UItem.asButton(
                    ID_BANNER_CHANNEL,
                    R.drawable.msg_mute,
                    LocaleController.getString(R.string.MirrlyNotifBannerRow),
                    LocaleController.getString(bannerValRes)
            ));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            boolean unrestricted = MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(ctx);
            items.add(UItem.asButton(
                    ID_BATTERY_UNRESTRICTED,
                    R.drawable.settings_power,
                    LocaleController.getString(R.string.MirrlyPowerUnrestrictedShort),
                    LocaleController.getString(unrestricted ? R.string.MirrlyPowerStateOn : R.string.MirrlyPowerStateOptimized)
            ));
        }
        UItem diagItem = UItem.asButton(
                ID_OPEN_DIAGNOSTICS,
                R.drawable.msg_stats,
                LocaleController.getString(R.string.MirrlyNotifDiagnosticsBtn)
        );
        diagItem.accent();
        items.add(diagItem);
        items.add(UItem.asShadow(LocaleController.getString(
                isStealth ? R.string.MirrlyNotifModeHintStealth : R.string.MirrlyNotifModeHintForeground
        )));

        // 2. Wi-Fi Interval (5 / 10 / 20 min, default 20 min)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifWifiHeader)));
        int wifiMin = MirrlyConfig.getPowerPushWifiIntervalMinutes();
        int wifiIdx = wifiMin >= MirrlyConfig.POWER_PUSH_WIFI_20_MIN ? 2
                : (wifiMin >= MirrlyConfig.POWER_PUSH_WIFI_10_MIN ? 1 : 0);
        items.add(MirrlyPowerActivity.ThreeSegmentCardCell.Factory.of(
                ID_WIFI_SEGMENT,
                new MirrlyPowerActivity.ThreeSegmentSpec(
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.POWER_PUSH_WIFI_5_MIN),
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.POWER_PUSH_WIFI_10_MIN),
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.POWER_PUSH_WIFI_20_MIN),
                        wifiIdx,
                        idx -> {
                            int target = idx == 2 ? MirrlyConfig.POWER_PUSH_WIFI_20_MIN
                                    : (idx == 1 ? MirrlyConfig.POWER_PUSH_WIFI_10_MIN : MirrlyConfig.POWER_PUSH_WIFI_5_MIN);
                            MirrlyConfig.setPowerPushWifiIntervalMinutes(target);
                        }
                )
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyNotifWifiHint)));

        // 3. Mobile Data Interval (2 / 3 / 10 min, default 3 min)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifMobileHeader)));
        int mobMin = MirrlyConfig.getPowerPushMobileIntervalMinutes();
        int mobIdx = mobMin >= MirrlyConfig.POWER_PUSH_MOBILE_10_MIN ? 2
                : (mobMin >= MirrlyConfig.POWER_PUSH_MOBILE_3_MIN ? 1 : 0);
        items.add(MirrlyPowerActivity.ThreeSegmentCardCell.Factory.of(
                ID_MOBILE_SEGMENT,
                new MirrlyPowerActivity.ThreeSegmentSpec(
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.POWER_PUSH_MOBILE_2_MIN),
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.POWER_PUSH_MOBILE_3_MIN),
                        LocaleController.formatString(R.string.MirrlyPowerIntervalMinutesShort, MirrlyConfig.POWER_PUSH_MOBILE_10_MIN),
                        mobIdx,
                        idx -> {
                            int target = idx == 2 ? MirrlyConfig.POWER_PUSH_MOBILE_10_MIN
                                    : (idx == 1 ? MirrlyConfig.POWER_PUSH_MOBILE_3_MIN : MirrlyConfig.POWER_PUSH_MOBILE_2_MIN);
                            MirrlyConfig.setPowerPushMobileIntervalMinutes(target);
                        }
                )
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyNotifMobileHint)));

        // 4. Shade Enhancements
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifShadeHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_KEEP_DELETED,
                R.drawable.msg_delete,
                LocaleController.getString(R.string.MirrlyNotifKeepDeleted),
                MirrlyConfig.isKeepDeletedInNotifications()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_QUIET_SCREEN_ON,
                R.drawable.msg_mute,
                LocaleController.getString(R.string.MirrlyNotifQuietScreenOn),
                MirrlyConfig.isQuietNotificationsWhenScreenOn()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyNotifShadeHint)));

        // 5. Notification Action Buttons
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifActionsHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ACTION_REPLY,
                R.drawable.menu_reply,
                LocaleController.getString(R.string.MirrlyNotifActionReplyToggle),
                MirrlyConfig.isNotifActionReplyEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ACTION_READ,
                R.drawable.msg_markread,
                LocaleController.getString(R.string.MirrlyNotifActionReadToggle),
                MirrlyConfig.isNotifActionMarkReadEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ACTION_MUTE_1H,
                R.drawable.msg_mute_1h,
                LocaleController.getString(R.string.MirrlyNotifActionMute1hToggle),
                MirrlyConfig.isNotifActionMute1hEnabled()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyNotifActionsHint)));

        // 6. Repair / Reset Channels
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifRepairHeader)));
        UItem repairItem = UItem.asButton(
                ID_REPAIR_CHANNELS,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyNotifRepairChannels),
                LocaleController.getString(R.string.MirrlyNotifRepairChannelsSub)
        );
        repairItem.accent();
        items.add(repairItem);
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyNotifRepairHint)));
    }

    private void handleModeSelected(int index) {
        int nextMode = index == 1 ? MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH : MirrlyConfig.PUSH_MODE_FOREGROUND;
        MirrlyConfig.setPushServiceMode(nextMode);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
        if (nextMode == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH
                && !MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(ApplicationLoader.applicationContext)
                && BulletinFactory.canShowBulletin(this)) {
            BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.info,
                    LocaleController.getString(R.string.MirrlyNotifStealthBatteryToast),
                    LocaleController.getString(R.string.MirrlyPowerRecEnableAction),
                    () -> MirrlyPushKeepAliveController.requestIgnoreBatteryOptimizations(getParentActivity())
            ).show();
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_PUSH_SERVICE_ENABLED: {
                SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
                boolean next = !prefs.getBoolean("pushService", true);
                prefs.edit().putBoolean("pushService", next).apply();
                ApplicationLoader.startPushService();
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
                break;
            }
            case ID_BANNER_CHANNEL:
                showHideBannerGuideSheet(this, getResourceProvider(), () -> {
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                });
                break;
            case ID_BATTERY_UNRESTRICTED:
                MirrlyPushKeepAliveController.requestIgnoreBatteryOptimizations(getParentActivity());
                break;

            case ID_OPEN_DIAGNOSTICS:
                showNotificationDiagnosticsSheet(this, getResourceProvider());
                break;

            case ID_KEEP_DELETED: {
                boolean next = !MirrlyConfig.isKeepDeletedInNotifications();
                MirrlyConfig.setKeepDeletedInNotifications(next);
                toggleSwitchInPlace(view, next);
                break;
            }
            case ID_QUIET_SCREEN_ON: {
                boolean next = !MirrlyConfig.isQuietNotificationsWhenScreenOn();
                MirrlyConfig.setQuietNotificationsWhenScreenOn(next);
                toggleSwitchInPlace(view, next);
                break;
            }
            case ID_ACTION_REPLY: {
                boolean next = !MirrlyConfig.isNotifActionReplyEnabled();
                MirrlyConfig.setNotifActionReplyEnabled(next);
                toggleSwitchInPlace(view, next);
                break;
            }
            case ID_ACTION_READ: {
                boolean next = !MirrlyConfig.isNotifActionMarkReadEnabled();
                MirrlyConfig.setNotifActionMarkReadEnabled(next);
                toggleSwitchInPlace(view, next);
                break;
            }
            case ID_ACTION_MUTE_1H: {
                boolean next = !MirrlyConfig.isNotifActionMute1hEnabled();
                MirrlyConfig.setNotifActionMute1hEnabled(next);
                toggleSwitchInPlace(view, next);
                break;
            }
            case ID_REPAIR_CHANNELS: {
                NotificationsController.getInstance(currentAccount).forceRepairAllNotificationChannels();
                if (BulletinFactory.canShowBulletin(this)) {
                    BulletinFactory.of(this).createSimpleBulletin(
                            R.raw.done,
                            LocaleController.getString(R.string.MirrlyNotifRepairChannelsToast)
                    ).show();
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
                break;
            }
        }
    }

    private void toggleSwitchInPlace(View view, boolean checked) {
        if (view instanceof MirrlyUiKit.IconSwitchCell) {
            ((MirrlyUiKit.IconSwitchCell) view).setChecked(checked);
        }
        if (listView != null && listView.adapter != null) {
            listView.adapter.updateWithoutNotify();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshHeroSubtitles(buildHeroSubtitles(), false);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didSetNewTheme) {
            if (listView != null) {
                for (int i = 0; i < listView.getChildCount(); i++) {
                    View c = listView.getChildAt(i);
                    if (c instanceof Theme.Colorable) {
                        ((Theme.Colorable) c).updateColors();
                    }
                    c.invalidate();
                }
            }
            return;
        }
        if (id == NotificationCenter.mirrlyNotificationSettingsChanged
                || id == NotificationCenter.mirrlyPowerPolicyChanged
                || id == NotificationCenter.proxySettingsChanged) {
            refreshHeroSubtitles(buildHeroSubtitles(), true);
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
        }
    }

    // =========================================================================
    // Native Frosted Diagnostics BottomSheet (5 key rows + OEM tip + 2 buttons)
    // =========================================================================

    public static void showNotificationDiagnosticsSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Context context = fragment.getParentActivity();

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));

        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(context, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 94, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(R.raw.boosts, 72, 72);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            particles.flingParticles(110f);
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
        headerBox.addView(iconView, LayoutHelper.createFrame(72, 72, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 94, 0, 0, 0, 2));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(R.string.MirrlyNotifDiagTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(10), dp(16), dp(10));
        card.setBackground(Theme.createRoundRectDrawable(dp(14), Theme.getColor(Theme.key_dialogBackgroundGray, resourcesProvider)));

        final AnimatedTextView modeVal = createDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowMode));
        final AnimatedTextView routeVal = createDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowRoute));
        final AnimatedTextView batteryVal = createDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowBattery));
        final AnimatedTextView bannerVal = createDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowBanner));
        final AnimatedTextView fcmVal = createDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyNotifDiagRowFcm));

        root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        TextView oemTipView = new TextView(context);
        oemTipView.setText(MirrlyPushKeepAliveController.getOemVendorGuidance());
        oemTipView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        oemTipView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        oemTipView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        root.addView(oemTipView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        final ButtonWithCounterView verifyBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        verifyBtn.setText(LocaleController.getString(R.string.MirrlyNotifDiagCheckBtn), false);
        verifyBtn.setOnClickListener(v -> {
            if (verifyBtn.isLoading()) {
                return;
            }
            AndroidUtilities.vibrateCursor(verifyBtn);
            particles.flingParticles(125f);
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
        root.addView(verifyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView copyBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        copyBtn.setText(LocaleController.getString(R.string.MirrlyDiagCopyReport), false);
        copyBtn.setOnClickListener(v -> MirrlyUiKit.copyTextWithBulletin(
                fragment,
                buildDiagnosticsClipboardReport(context),
                LocaleController.getString(R.string.MirrlyDiagReportCopied),
                sheetHolder[0],
                resourcesProvider
        ));
        root.addView(copyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, root);
        sheetHolder[0] = sheet;

        bindDiagValues(context, false, modeVal, routeVal, batteryVal, bannerVal, fcmVal);
        fragment.showDialog(sheet);
    }

    private static AnimatedTextView createDiagRow(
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
        if (!pushEnabled || stealth) {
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
    private static String buildDiagnosticsClipboardReport(@NonNull Context context) {
        SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
        boolean pushSvc = prefs.getBoolean("pushService", true);
        boolean pushConn = prefs.getBoolean("pushConnection", true);
        boolean stealth = MirrlyConfig.getPushServiceMode() == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH;
        boolean unrestricted = MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(context);
        boolean channelHidden = MirrlyPushKeepAliveController.isServiceChannelHidden(context);
        boolean fcmOk = MirrlyPushKeepAliveController.isFcmTokenRegistered();
        long lastTickMs = MirrlyPushKeepAliveController.getLastSuccessfulTickWallMs();
        String lastTickStr = lastTickMs > 0
                ? new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(lastTickMs))
                : "none";
        MirrlyPowerTelemetry.SystemPowerSnapshot snap = MirrlyPowerTelemetry.getLatestSystemSnapshot();

        StringBuilder sb = new StringBuilder(384);
        sb.append("MirrlyGram Notification Diagnostics ").append(MirrlyUiKit.formatClientVersion()).append('\n');
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Service enabled: ").append(pushSvc)
                .append(" | Push socket: ").append(pushConn)
                .append(" | Mode: ").append(stealth ? "stealth_no_fgs" : "foreground_service").append('\n');
        sb.append("Intervals: Wi-Fi=").append(MirrlyConfig.getPowerPushWifiIntervalMinutes()).append("m")
                .append(", Mobile=").append(MirrlyConfig.getPowerPushMobileIntervalMinutes()).append("m")
                .append(", Effective=").append(MirrlyPowerPolicy.getEffectivePushKeepAliveMinutes()).append("m")
                .append(" (onWifi=").append(MirrlyPowerPolicy.isCurrentlyOnWifi())
                .append(", autoEco=").append(MirrlyPowerPolicy.isAutoEcoActive()).append(")\n");
        sb.append("Battery unrestricted: ").append(unrestricted)
                .append(" | Battery: ").append(snap.batteryLevel).append("% (charging=").append(snap.isCharging).append(")\n");
        sb.append("Banner channel hidden: ").append(channelHidden)
                .append(" | FCM registered: ").append(fcmOk)
                .append(" | Last tick: ").append(lastTickStr).append('\n');
        sb.append("MirrlyEngine: loaded=").append(MirrlyEngineController.isLibraryLoaded())
                .append(", active=").append(MirrlyEngineController.isLocalProxyActive());
        return sb.toString();
    }

    // =========================================================================
    // Native Frosted Guide BottomSheet: 3 Ways to Hide Banner & Their Pitfalls
    // =========================================================================

    public static void showHideBannerGuideSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onModeUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Activity activity = fragment.getParentActivity();

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));

        FrameLayout headerBox = new FrameLayout(activity);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(activity, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 90, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(activity);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(R.raw.utyan_private, 70, 70);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            particles.flingParticles(110f);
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
        headerBox.addView(iconView, LayoutHelper.createFrame(70, 70, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 90, 0, 0, 0, 2));

        TextView titleView = new TextView(activity);
        titleView.setText(LocaleController.getString(R.string.MirrlyNotifGuideTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.setBackground(Theme.createRoundRectDrawable(dp(14), Theme.getColor(Theme.key_dialogBackgroundGray, resourcesProvider)));

        addGuideMethodRow(
                card,
                activity,
                resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifGuideM1Title),
                LocaleController.getString(R.string.MirrlyNotifGuideM1Desc),
                null,
                true
        );
        addGuideMethodRow(
                card,
                activity,
                resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifGuideM2Title),
                LocaleController.getString(R.string.MirrlyNotifGuideM2Desc),
                LocaleController.getString(R.string.MirrlyNotifGuideBestTag),
                true
        );
        addGuideMethodRow(
                card,
                activity,
                resourcesProvider,
                LocaleController.getString(R.string.MirrlyNotifGuideM3Title),
                LocaleController.getString(R.string.MirrlyNotifGuideM3Desc),
                null,
                false
        );

        root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        ButtonWithCounterView openChannelBtn = MirrlyUiKit.createFlickerButton(activity, resourcesProvider, true);
        openChannelBtn.setText(LocaleController.getString(R.string.MirrlyNotifGuideOpenChannelBtn), false);
        openChannelBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(openChannelBtn);
            if (MirrlyConfig.getPushServiceMode() != MirrlyConfig.PUSH_MODE_FOREGROUND) {
                MirrlyConfig.setPushServiceMode(MirrlyConfig.PUSH_MODE_FOREGROUND);
                if (onModeUpdated != null) {
                    onModeUpdated.run();
                }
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
        root.addView(openChannelBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView closeBtn = new ButtonWithCounterView(activity, resourcesProvider).setRound().setNeutral();
        closeBtn.setText(LocaleController.getString(R.string.OK), false);
        closeBtn.setOnClickListener(v -> {
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
        });
        root.addView(closeBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(activity, false, resourcesProvider, root);
        sheetHolder[0] = sheet;
        fragment.showDialog(sheet);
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
            badgeView.setBackground(Theme.createRoundRectDrawable(dp(8), androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 0x24)));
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
