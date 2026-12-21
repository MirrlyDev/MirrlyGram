package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyPowerPolicy;
import org.telegram.messenger.mirrly.MirrlyPushKeepAliveController;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

import java.util.ArrayList;
import java.util.Objects;

/**
 * MirrlyGram Notifications & Background Delivery settings screen.
 * Provides granular control over foreground/stealth push service modes, service banner styling,
 * continuous keep-alive intervals (Wi-Fi 1-60m, Mobile 1-30m), WakeLock & handover policy,
 * deleted shade message retention, customizable notification actions, and Android channel inspector.
 */
public class MirrlyNotificationsSettingsActivity extends MirrlyBaseSettingsFragment
        implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_SHADE_PREVIEW = 2;

    private static final int ID_MODE_SEGMENT = 10;
    private static final int ID_PUSH_SERVICE_ENABLED = 11;
    private static final int ID_PUSH_CONN_ENABLED = 12;
    private static final int ID_BANNER_CHANNEL = 13;
    private static final int ID_OPEN_DIAGNOSTICS = 14;

    private static final int ID_WIFI_INTERVAL_ROW = 20;
    private static final int ID_MOBILE_INTERVAL_ROW = 21;
    private static final int ID_NETWORK_TUNE_ROW = 22;
    private static final int ID_BATTERY_OEM_ROW = 23;

    private static final int ID_KEEP_DELETED = 30;
    private static final int ID_KEEP_DELETED_CONFIG = 31;
    private static final int ID_OPEN_VAULT_LINK = 32;

    private static final int ID_ACTION_REPLY = 40;
    private static final int ID_ACTION_READ = 41;
    private static final int ID_ACTION_MUTE = 42;
    private static final int ID_ACTION_DISMISS = 43;
    private static final int ID_ACTIONS_CONFIG = 44;

    private static final int ID_CHANNELS_INSPECTOR = 50;

    private boolean previewSimulateDeleted = true;

    @Override
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        MirrlyPushKeepAliveController.init(ApplicationLoader.applicationContext);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyNotificationSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyPowerPolicyChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.notificationsSettingsUpdated);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyNotificationSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyPowerPolicyChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.notificationsSettingsUpdated);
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

        Context ctx = ApplicationLoader.applicationContext;
        int issues = MirrlyPushKeepAliveController.countChannelHealthIssues(ctx, currentAccount);
        String healthTag = issues > 0
                ? LocaleController.formatString(R.string.MirrlyNotifChannelsIssuesCount, issues)
                : LocaleController.getString(R.string.MirrlyNotifChannelsHealthy);

        return new CharSequence[]{
                LocaleController.formatString(R.string.MirrlyNotifHeroPillFormat, modeLabel, routeTag),
                healthTag
        };
    }

    private String getBannerStatusLabel(Context ctx, boolean pushEnabled, boolean isStealth) {
        if (!MirrlyPushKeepAliveController.areAppNotificationsAllowed(ctx)) {
            return LocaleController.getString(R.string.MirrlyNotifBannerStatusSystemOff);
        }
        if (!pushEnabled || isStealth) {
            return LocaleController.getString(R.string.MirrlyNotifBannerOff);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && MirrlyPushKeepAliveController.isServiceChannelHidden(ctx)) {
            return LocaleController.getString(R.string.MirrlyNotifBannerHidden);
        }
        return LocaleController.getString(R.string.MirrlyNotifBannerVisible);
    }

    private String getBannerStyleLabel() {
        switch (MirrlyConfig.getPushBannerStyle()) {
            case MirrlyConfig.PUSH_BANNER_STYLE_COMPACT:
                return LocaleController.getString(R.string.MirrlyNotifBannerStyleCompact);
            case MirrlyConfig.PUSH_BANNER_STYLE_DISGUISED: {
                String custom = MirrlyConfig.getPushBannerCustomText();
                return !TextUtils.isEmpty(custom) ? custom : LocaleController.getString(R.string.MirrlyNotifBannerStyleDisguised);
            }
            case MirrlyConfig.PUSH_BANNER_STYLE_DEFAULT:
            default:
                return LocaleController.getString(R.string.MirrlyNotifBannerStyleDefault);
        }
    }

    private String getWakeLockValueLabel() {
        int ms = MirrlyConfig.getPushWakeLockTimeoutMs();
        if (ms == 2500) {
            return LocaleController.formatString(R.string.MirrlyNotifWakeLockSec, "2.5");
        }
        if (ms == 3500) {
            return LocaleController.formatString(R.string.MirrlyNotifWakeLockSec, "3.5");
        }
        if (ms == 5000) {
            return LocaleController.formatString(R.string.MirrlyNotifWakeLockSec, "5");
        }
        if (ms == 8000) {
            return LocaleController.formatString(R.string.MirrlyNotifWakeLockSec, "8");
        }
        return LocaleController.getString(R.string.MirrlyNotifWakeLockAuto);
    }

    @Nullable
    private String buildNetworkTuneSubtext() {
        ArrayList<String> flags = new ArrayList<>();
        if (MirrlyConfig.isPushChargeBoost()) {
            flags.add(LocaleController.getString(R.string.MirrlyNotifChargeBoostToggle));
        }
        if (MirrlyConfig.isPushReconnectOnHandover()) {
            flags.add(LocaleController.getString(R.string.MirrlyNotifHandoverReconnectToggle));
        }
        if (MirrlyConfig.isPushRespectEcoInterval()) {
            flags.add(LocaleController.getString(R.string.MirrlyNotifRespectEcoToggle));
        }
        return flags.isEmpty() ? null : TextUtils.join(" • ", flags);
    }

    private String getDeletedScopeLabel() {
        switch (MirrlyConfig.getNotifKeepDeletedScope()) {
            case MirrlyConfig.NOTIF_DELETED_SCOPE_NO_CHANNELS:
                return LocaleController.getString(R.string.MirrlyNotifDeletedScopeNoChannels);
            case MirrlyConfig.NOTIF_DELETED_SCOPE_PRIVATE:
                return LocaleController.getString(R.string.MirrlyNotifDeletedScopePrivate);
            case MirrlyConfig.NOTIF_DELETED_SCOPE_ALL:
            default:
                return LocaleController.getString(R.string.MirrlyNotifDeletedScopeAll);
        }
    }

    private String getMuteShortLabel(int minutes) {
        switch (MirrlyConfig.normalizeNotifMuteMinutes(minutes)) {
            case 15:
                return LocaleController.getString(R.string.MirrlyNotifMute15m);
            case 480:
                return LocaleController.getString(R.string.MirrlyNotifMute8h);
            case 1440:
                return LocaleController.getString(R.string.MirrlyNotifMute24h);
            case 60:
            default:
                return LocaleController.getString(R.string.MirrlyNotifMute1h);
        }
    }

    private PreviewSpec buildPreviewSpec(Context ctx, boolean pushEnabled, boolean isStealth) {
        boolean reply = MirrlyConfig.isNotifActionReplyEnabled();
        boolean read = MirrlyConfig.isNotifActionMarkReadEnabled();
        boolean mute = MirrlyConfig.isNotifActionMute1hEnabled();
        boolean dismiss = MirrlyConfig.isNotifActionDismissEnabled();
        int muteMins = MirrlyConfig.getNotifActionMuteMinutes();
        boolean keepDel = MirrlyConfig.isKeepDeletedInNotifications();
        String prefix = NotificationsController.resolveMirrlyDeletedPrefix();
        String bannerLabel = getBannerStatusLabel(ctx, pushEnabled, isStealth);
        if (pushEnabled && !isStealth && !MirrlyPushKeepAliveController.isServiceChannelHidden(ctx)) {
            bannerLabel = bannerLabel + " (" + getBannerStyleLabel() + ")";
        }
        return new PreviewSpec(
                bannerLabel,
                keepDel && previewSimulateDeleted,
                keepDel,
                prefix,
                reply,
                read,
                mute,
                dismiss,
                NotificationsController.getMirrlyMuteActionLabel(muteMins)
        );
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();
        Context ctx = ApplicationLoader.applicationContext;
        SharedPreferences notifPrefs = MessagesController.getGlobalNotificationsSettings();
        boolean pushEnabled = notifPrefs.getBoolean("pushService", true);
        boolean pushConnEnabled = notifPrefs.getBoolean("pushConnection", true);
        int mode = MirrlyConfig.getPushServiceMode();
        boolean isStealth = mode == MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH;

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_schedule,
                        false,
                        getScreenTitle(),
                        buildHeroSubtitles(),
                        LocaleController.getString(R.string.MirrlyNotifHeroEasterEgg)
                )
        ));

        // 0. Live Notification Shade Preview (isolated into its own card so scrolling never shrinks next section)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifPreviewHeader)));
        items.add(NotificationShadePreviewCell.Factory.of(
                ID_SHADE_PREVIEW,
                buildPreviewSpec(ctx, pushEnabled, isStealth),
                this
        ));
        items.add(UItem.asShadow(null));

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
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_PUSH_CONN_ENABLED,
                R.drawable.msg_speed,
                LocaleController.getString(R.string.NotificationsServiceConnection),
                pushConnEnabled
        ));
        if (pushEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            String bannerSub = !isStealth
                    ? (LocaleController.getString(R.string.MirrlyNotifBannerStyleTitle) + ": " + getBannerStyleLabel())
                    : null;
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_BANNER_CHANNEL,
                    R.drawable.msg_mute,
                    LocaleController.getString(R.string.MirrlyNotifBannerRow),
                    getBannerStatusLabel(ctx, true, isStealth),
                    bannerSub
            ));
        }
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_OPEN_DIAGNOSTICS,
                R.drawable.msg_stats,
                LocaleController.getString(R.string.MirrlyNotifDiagnosticsBtn),
                null
        ).accent());
        items.add(UItem.asShadow(LocaleController.getString(
                isStealth ? R.string.MirrlyNotifModeHintStealth : R.string.MirrlyNotifModeHintForeground
        )));

        // 2. Keep-Alive Intervals, WakeLock & Battery
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifIntervalsHeader)));
        int wifiMin = MirrlyConfig.getPowerPushWifiIntervalMinutes();
        int mobMin = MirrlyConfig.getPowerPushMobileIntervalMinutes();

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_WIFI_INTERVAL_ROW,
                R.drawable.msg_speed,
                LocaleController.getString(R.string.MirrlyNotifWifiRow),
                LocaleController.formatString(R.string.MirrlyNotifIntervalValueMin, wifiMin)
        ));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_MOBILE_INTERVAL_ROW,
                R.drawable.msg_speed,
                LocaleController.getString(R.string.MirrlyNotifMobileRow),
                LocaleController.formatString(R.string.MirrlyNotifIntervalValueMin, mobMin)
        ));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_NETWORK_TUNE_ROW,
                R.drawable.msg_settings,
                LocaleController.getString(R.string.MirrlyNotifNetworkTuneRow),
                getWakeLockValueLabel(),
                buildNetworkTuneSubtext()
        ));

        boolean unrestricted = MirrlyPushKeepAliveController.isIgnoringBatteryOptimizations(ctx);
        boolean notifAllowed = MirrlyPushKeepAliveController.areAppNotificationsAllowed(ctx);
        UItem battRow = MirrlyUiKit.ValueRowCell.Factory.of(
                ID_BATTERY_OEM_ROW,
                R.drawable.settings_power,
                LocaleController.getString(R.string.MirrlyNotifBatteryOemRow),
                !notifAllowed
                        ? LocaleController.getString(R.string.MirrlyNotifPermBlocked)
                        : LocaleController.getString(unrestricted ? R.string.MirrlyPowerStateOn : R.string.MirrlyPowerStateOptimized),
                LocaleController.getString(R.string.MirrlyNotifPermNotifRow) + ": "
                        + LocaleController.getString(notifAllowed ? R.string.MirrlyNotifPermAllowed : R.string.MirrlyNotifPermBlocked)
        );
        if (!notifAllowed) {
            battRow.red();
        }
        items.add(battRow);

        boolean onWifi = MirrlyPowerPolicy.isCurrentlyOnWifi();
        items.add(UItem.asShadow(LocaleController.getString(
                onWifi ? R.string.MirrlyNotifWifiHint : R.string.MirrlyNotifMobileHint
        )));

        // 3. Shade Deleted Retention
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifShadeHeader)));
        boolean keepDeleted = MirrlyConfig.isKeepDeletedInNotifications();
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_KEEP_DELETED,
                R.drawable.msg_delete,
                LocaleController.getString(R.string.MirrlyNotifKeepDeleted),
                keepDeleted
        ));
        int savedDelCount = NotificationsController.getTotalMirrlyDeletedShadeCount();
        String delSub = NotificationsController.resolveMirrlyDeletedPrefix()
                + (savedDelCount > 0 ? (" • " + savedDelCount) : "");
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_KEEP_DELETED_CONFIG,
                R.drawable.msg_settings,
                LocaleController.getString(R.string.MirrlyNotifKeepDeletedConfigRow),
                getDeletedScopeLabel(),
                delSub
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_OPEN_VAULT_LINK,
                R.drawable.mirrly_settings_vault,
                LocaleController.getString(R.string.MirrlyNotifOpenVaultLink),
                null
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyNotifShadeHint)));

        // 4. Quick Action Buttons
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifActionsHeader)));
        boolean actReply = MirrlyConfig.isNotifActionReplyEnabled();
        boolean actRead = MirrlyConfig.isNotifActionMarkReadEnabled();
        boolean actMute = MirrlyConfig.isNotifActionMute1hEnabled();
        boolean actDismiss = MirrlyConfig.isNotifActionDismissEnabled();
        int activeButtons = (actReply ? 1 : 0) + (actRead ? 1 : 0) + (actMute ? 1 : 0) + (actDismiss ? 1 : 0);

        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ACTION_REPLY,
                R.drawable.menu_reply,
                LocaleController.getString(R.string.MirrlyNotifActionReplyToggle),
                actReply
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ACTION_READ,
                R.drawable.msg_markread,
                LocaleController.getString(R.string.MirrlyNotifActionReadToggle),
                actRead
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ACTION_MUTE,
                R.drawable.msg_mute_1h,
                NotificationsController.getMirrlyMuteActionLabel(MirrlyConfig.getNotifActionMuteMinutes()),
                actMute
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ACTION_DISMISS,
                R.drawable.msg_clear,
                LocaleController.getString(R.string.MirrlyNotifActionDismissToggle),
                actDismiss
        ));

        ArrayList<String> actSub = new ArrayList<>();
        if (activeButtons > 3) {
            actSub.add(LocaleController.formatString(R.string.MirrlyNotifActionsCountWarn, activeButtons));
        }
        if (MirrlyConfig.isNotifLockscreenSafeActions()) {
            actSub.add(LocaleController.getString(R.string.MirrlyNotifLockscreenActionsToggle));
        }
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_ACTIONS_CONFIG,
                R.drawable.msg_settings,
                LocaleController.getString(R.string.MirrlyNotifActionsConfigRow),
                getMuteShortLabel(MirrlyConfig.getNotifActionMuteMinutes()),
                actSub.isEmpty() ? null : TextUtils.join(" • ", actSub)
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyNotifActionsLimitHint)));

        // 5. Android Notification Channels Inspector & Repair
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNotifRepairHeader)));
        int issuesCount = MirrlyPushKeepAliveController.countChannelHealthIssues(ctx, currentAccount);
        UItem inspectorItem = MirrlyUiKit.ValueRowCell.Factory.of(
                ID_CHANNELS_INSPECTOR,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyNotifChannelsInspectorRow),
                issuesCount > 0
                        ? LocaleController.formatString(R.string.MirrlyNotifChannelsIssuesCount, issuesCount)
                        : LocaleController.getString(R.string.MirrlyNotifChannelsHealthy),
                LocaleController.getString(R.string.MirrlyNotifRepairChannelsSub)
        );
        if (issuesCount > 0) {
            inspectorItem.red();
        } else {
            inspectorItem.accent();
        }
        items.add(inspectorItem);
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyNotifRepairHint)));
    }

    private void handleModeSelected(int index) {
        int nextMode = index == 1 ? MirrlyConfig.PUSH_MODE_BACKGROUND_STEALTH : MirrlyConfig.PUSH_MODE_FOREGROUND;
        MirrlyConfig.setPushServiceMode(nextMode);
        refreshAll(true);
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
                MirrlyConfig.notifyNotificationSettingsChanged();
                toggleSwitchInPlace(view, next);
                refreshAll(true);
                break;
            }
            case ID_PUSH_CONN_ENABLED: {
                SharedPreferences prefs = MessagesController.getGlobalNotificationsSettings();
                boolean next = !prefs.getBoolean("pushConnection", true);
                prefs.edit().putBoolean("pushConnection", next).apply();
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    if (UserConfig.getInstance(a).isClientActivated()) {
                        ConnectionsManager.getInstance(a).setPushConnectionEnabled(next);
                    }
                }
                MirrlyConfig.notifyNotificationSettingsChanged();
                toggleSwitchInPlace(view, next);
                break;
            }
            case ID_BANNER_CHANNEL:
                MirrlyNotificationsSheets.showBannerAndServiceSheet(this, getResourceProvider(), () -> refreshAll(true));
                break;

            case ID_OPEN_DIAGNOSTICS:
                MirrlyNotificationsSheets.showNotificationDiagnosticsSheet(this, getResourceProvider());
                break;

            case ID_WIFI_INTERVAL_ROW:
                MirrlyNotificationsSheets.showIntervalSliderSheet(this, getResourceProvider(), true, () -> refreshAll(true));
                break;

            case ID_MOBILE_INTERVAL_ROW:
                MirrlyNotificationsSheets.showIntervalSliderSheet(this, getResourceProvider(), false, () -> refreshAll(true));
                break;

            case ID_NETWORK_TUNE_ROW:
                MirrlyNotificationsSheets.showNetworkAndWakeLockSheet(this, getResourceProvider(), () -> refreshAll(true));
                break;

            case ID_BATTERY_OEM_ROW:
                MirrlyNotificationsSheets.showBatteryAndOemSheet(this, getResourceProvider(), () -> refreshAll(true));
                break;

            case ID_KEEP_DELETED: {
                boolean next = !MirrlyConfig.isKeepDeletedInNotifications();
                MirrlyConfig.setKeepDeletedInNotifications(next);
                toggleSwitchInPlace(view, next);
                refreshAll(true);
                break;
            }
            case ID_KEEP_DELETED_CONFIG:
                MirrlyNotificationsSheets.showKeepDeletedSheet(this, getResourceProvider(), () -> refreshAll(true));
                break;

            case ID_OPEN_VAULT_LINK:
                presentFragment(new MirrlyVaultSettingsActivity());
                break;

            case ID_ACTION_REPLY: {
                boolean next = !MirrlyConfig.isNotifActionReplyEnabled();
                MirrlyConfig.setNotifActionReplyEnabled(next);
                toggleSwitchInPlace(view, next);
                refreshAll(true);
                break;
            }
            case ID_ACTION_READ: {
                boolean next = !MirrlyConfig.isNotifActionMarkReadEnabled();
                MirrlyConfig.setNotifActionMarkReadEnabled(next);
                toggleSwitchInPlace(view, next);
                refreshAll(true);
                break;
            }
            case ID_ACTION_MUTE: {
                boolean next = !MirrlyConfig.isNotifActionMute1hEnabled();
                MirrlyConfig.setNotifActionMute1hEnabled(next);
                toggleSwitchInPlace(view, next);
                refreshAll(true);
                break;
            }
            case ID_ACTION_DISMISS: {
                boolean next = !MirrlyConfig.isNotifActionDismissEnabled();
                MirrlyConfig.setNotifActionDismissEnabled(next);
                toggleSwitchInPlace(view, next);
                refreshAll(true);
                break;
            }
            case ID_ACTIONS_CONFIG:
                MirrlyNotificationsSheets.showQuickActionsConfigSheet(this, getResourceProvider(), () -> refreshAll(true));
                break;

            case ID_CHANNELS_INSPECTOR:
                MirrlyNotificationsSheets.showChannelsInspectorSheet(this, getResourceProvider(), currentAccount, () -> refreshAll(true));
                break;
        }
    }

    private void toggleSwitchInPlace(View view, boolean checked) {
        if (view instanceof MirrlyUiKit.IconSwitchCell) {
            ((MirrlyUiKit.IconSwitchCell) view).setChecked(checked);
        }
    }

    private void refreshAll(boolean animated) {
        refreshHeroSubtitles(buildHeroSubtitles(), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    private void togglePreviewDeletedSimulation() {
        previewSimulateDeleted = !previewSimulateDeleted;
        refreshAll(true);
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshAll(true);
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
                || id == NotificationCenter.proxySettingsChanged
                || id == NotificationCenter.notificationsSettingsUpdated) {
            refreshAll(true);
        }
    }

    public static void showNotificationDiagnosticsSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        MirrlyNotificationsSheets.showNotificationDiagnosticsSheet(fragment, resourcesProvider);
    }

    // =========================================================================================
    // Interactive Shade Preview Cell
    // =========================================================================================

    private static final class PreviewSpec {
        final String bannerStatus;
        final boolean showDeletedPrefix;
        final boolean keepDeletedEnabled;
        final String deletedPrefix;
        final boolean reply;
        final boolean read;
        final boolean mute;
        final boolean dismiss;
        final String muteLabel;

        PreviewSpec(
                String bannerStatus,
                boolean showDeletedPrefix,
                boolean keepDeletedEnabled,
                String deletedPrefix,
                boolean reply,
                boolean read,
                boolean mute,
                boolean dismiss,
                String muteLabel
        ) {
            this.bannerStatus = bannerStatus;
            this.showDeletedPrefix = showDeletedPrefix;
            this.keepDeletedEnabled = keepDeletedEnabled;
            this.deletedPrefix = deletedPrefix;
            this.reply = reply;
            this.read = read;
            this.mute = mute;
            this.dismiss = dismiss;
            this.muteLabel = muteLabel;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PreviewSpec)) return false;
            PreviewSpec that = (PreviewSpec) o;
            return showDeletedPrefix == that.showDeletedPrefix
                    && keepDeletedEnabled == that.keepDeletedEnabled
                    && reply == that.reply
                    && read == that.read
                    && mute == that.mute
                    && dismiss == that.dismiss
                    && Objects.equals(bannerStatus, that.bannerStatus)
                    && Objects.equals(deletedPrefix, that.deletedPrefix)
                    && Objects.equals(muteLabel, that.muteLabel);
        }

        @Override
        public int hashCode() {
            return Objects.hash(bannerStatus, showDeletedPrefix, keepDeletedEnabled, deletedPrefix, reply, read, mute, dismiss, muteLabel);
        }
    }

    public static class NotificationShadePreviewCell extends LinearLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final MirrlyNotificationsSettingsActivity host;

        private final LinearLayout bannerBar;
        private final TextView bannerTextView;
        private final LinearLayout msgBox;
        private final FrameLayout avatarCircle;
        private final ImageView avatarIcon;
        private final TextView senderView;
        private final TextView deletedBadgeView;
        private final TextView bodyView;
        private final LinearLayout actionsRow;

        @Nullable
        private PreviewSpec boundSpec;

        public NotificationShadePreviewCell(
                Context context,
                @Nullable MirrlyNotificationsSettingsActivity host,
                Theme.ResourcesProvider resourcesProvider
        ) {
            super(context);
            this.host = host;
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setPadding(dp(14), dp(10), dp(14), dp(14));

            bannerBar = new LinearLayout(context);
            bannerBar.setOrientation(HORIZONTAL);
            bannerBar.setGravity(Gravity.CENTER_VERTICAL);
            bannerBar.setPadding(dp(12), dp(7), dp(12), dp(7));
            ScaleStateListAnimator.apply(bannerBar, 0.02f, 1.2f);
            bannerBar.setOnClickListener(v -> {
                if (host != null) {
                    MirrlyNotificationsSheets.showBannerAndServiceSheet(host, resourcesProvider, () -> host.refreshAll(true));
                }
            });

            bannerTextView = new TextView(context);
            bannerTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            bannerTextView.setTypeface(AndroidUtilities.bold());
            bannerTextView.setSingleLine(true);
            bannerTextView.setEllipsize(TextUtils.TruncateAt.END);
            bannerTextView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            bannerBar.addView(bannerTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            addView(bannerBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

            msgBox = new LinearLayout(context);
            msgBox.setOrientation(VERTICAL);
            msgBox.setPadding(dp(12), dp(11), dp(12), dp(10));

            LinearLayout msgTop = new LinearLayout(context);
            msgTop.setOrientation(HORIZONTAL);
            msgTop.setGravity(Gravity.CENTER_VERTICAL);

            avatarCircle = new FrameLayout(context);
            avatarIcon = new ImageView(context);
            avatarIcon.setImageResource(R.drawable.msg_notifications);
            avatarIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            avatarCircle.addView(avatarIcon, LayoutHelper.createFrame(20, 20, Gravity.CENTER));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(VERTICAL);

            LinearLayout titleLine = new LinearLayout(context);
            titleLine.setOrientation(HORIZONTAL);
            titleLine.setGravity(Gravity.CENTER_VERTICAL);

            senderView = new TextView(context);
            senderView.setText(LocaleController.getString(R.string.MirrlyNotifPreviewSender));
            senderView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            senderView.setTypeface(AndroidUtilities.bold());
            senderView.setSingleLine(true);
            senderView.setEllipsize(TextUtils.TruncateAt.END);
            senderView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            deletedBadgeView = new TextView(context);
            deletedBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            deletedBadgeView.setTypeface(AndroidUtilities.bold());
            deletedBadgeView.setPadding(dp(7), dp(2), dp(7), dp(2));
            deletedBadgeView.setSingleLine(true);
            ScaleStateListAnimator.apply(deletedBadgeView, 0.05f, 1.2f);
            deletedBadgeView.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if (host != null) {
                    host.togglePreviewDeletedSimulation();
                }
            });

            if (LocaleController.isRTL) {
                titleLine.addView(deletedBadgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
                titleLine.addView(senderView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            } else {
                titleLine.addView(senderView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));
                titleLine.addView(deletedBadgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            }

            bodyView = new TextView(context);
            bodyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            bodyView.setMaxLines(2);
            bodyView.setEllipsize(TextUtils.TruncateAt.END);
            bodyView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            textCol.addView(titleLine, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));
            textCol.addView(bodyView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            if (LocaleController.isRTL) {
                msgTop.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                msgTop.addView(avatarCircle, LayoutHelper.createLinear(38, 38, 12, 0, 0, 0));
            } else {
                msgTop.addView(avatarCircle, LayoutHelper.createLinear(38, 38, 0, 0, 12, 0));
                msgTop.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            }
            msgBox.addView(msgTop, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            actionsRow = new LinearLayout(context);
            actionsRow.setOrientation(HORIZONTAL);
            actionsRow.setGravity(Gravity.CENTER_VERTICAL);
            actionsRow.setPadding(0, dp(10), 0, 0);
            msgBox.addView(actionsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            addView(msgBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        public void bind(@NonNull PreviewSpec spec) {
            boundSpec = spec;
            bannerTextView.setText(LocaleController.formatString(R.string.MirrlyNotifPreviewBannerNote, spec.bannerStatus));

            if (spec.keepDeletedEnabled) {
                deletedBadgeView.setVisibility(VISIBLE);
                deletedBadgeView.setText(spec.deletedPrefix);
                deletedBadgeView.setAlpha(spec.showDeletedPrefix ? 1f : 0.45f);
            } else {
                deletedBadgeView.setVisibility(GONE);
            }

            String sample = LocaleController.getString(R.string.MirrlyNotifPreviewSampleText);
            bodyView.setText(spec.showDeletedPrefix ? (spec.deletedPrefix + " " + sample) : sample);

            actionsRow.removeAllViews();
            ArrayList<String> labels = new ArrayList<>(4);
            if (spec.reply) labels.add(LocaleController.getString(R.string.Reply));
            if (spec.read) labels.add(LocaleController.getString(R.string.MarkAsRead));
            if (spec.mute) labels.add(spec.muteLabel);
            if (spec.dismiss) labels.add(LocaleController.getString(R.string.MirrlyNotifActionDismiss));

            if (labels.isEmpty()) {
                actionsRow.setVisibility(GONE);
            } else {
                actionsRow.setVisibility(VISIBLE);
                int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
                int overflowColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
                int visibleCount = Math.min(3, labels.size());
                boolean hasOverflow = labels.size() > 3;
                for (int i = 0; i < visibleCount; i++) {
                    TextView btn = new TextView(getContext());
                    btn.setText(labels.get(i));
                    btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
                    btn.setTypeface(AndroidUtilities.bold());
                    btn.setSingleLine(true);
                    btn.setEllipsize(TextUtils.TruncateAt.END);
                    btn.setGravity(Gravity.CENTER);
                    btn.setTextColor(accent);
                    btn.setPadding(dp(6), dp(5), dp(6), dp(5));
                    btn.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(accent, 0x1A)));
                    boolean hasNext = (i < visibleCount - 1) || hasOverflow;
                    actionsRow.addView(btn, LayoutHelper.createLinear(
                            0, LayoutHelper.WRAP_CONTENT, 1f,
                            Gravity.CENTER_VERTICAL,
                            LocaleController.isRTL && hasNext ? 6 : 0, 0,
                            !LocaleController.isRTL && hasNext ? 6 : 0, 0
                    ));
                }
                if (hasOverflow) {
                    TextView morePill = new TextView(getContext());
                    morePill.setText("+" + (labels.size() - 3));
                    morePill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
                    morePill.setTypeface(AndroidUtilities.bold());
                    morePill.setSingleLine(true);
                    morePill.setGravity(Gravity.CENTER);
                    morePill.setTextColor(overflowColor);
                    morePill.setAlpha(0.7f);
                    morePill.setPadding(dp(7), dp(5), dp(7), dp(5));
                    morePill.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(overflowColor, 0x1A)));
                    actionsRow.addView(morePill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
                }
            }
            updateColors();
        }

        @Override
        public void updateColors() {
            int textPrimary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int textSecondary = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int warnColor = Theme.getColor(Theme.key_color_orange, resourcesProvider);

            int fill = ColorUtils.setAlphaComponent(textPrimary, 0x0A);
            int rim = MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider);
            bannerBar.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(10, fill, rim, resourcesProvider, true));
            msgBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, fill, rim, resourcesProvider, false));

            bannerTextView.setTextColor(accent);
            avatarCircle.setBackground(Theme.createCircleDrawable(dp(38), ColorUtils.setAlphaComponent(accent, 0x26)));
            avatarIcon.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
            senderView.setTextColor(textPrimary);
            bodyView.setTextColor(textSecondary);

            deletedBadgeView.setTextColor(warnColor);
            deletedBadgeView.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(warnColor, 0x22)));

            if (boundSpec != null) {
                int childCount = actionsRow.getChildCount();
                for (int i = 0; i < childCount; i++) {
                    View v = actionsRow.getChildAt(i);
                    if (v instanceof TextView) {
                        boolean clipped = i >= 3;
                        int c = clipped ? textSecondary : accent;
                        ((TextView) v).setTextColor(c);
                        v.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(c, 0x1A)));
                    }
                }
            }
        }

        public static class Factory extends UItem.UItemFactory<NotificationShadePreviewCell> {
            static {
                setup(new Factory());
            }

            @Override
            public NotificationShadePreviewCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                MirrlyNotificationsSettingsActivity host = listView instanceof MirrlyUiKit.HeroCardView.HostProvider
                        && ((MirrlyUiKit.HeroCardView.HostProvider) listView).getMirrlyHeroHost() instanceof MirrlyNotificationsSettingsActivity
                        ? (MirrlyNotificationsSettingsActivity) ((MirrlyUiKit.HeroCardView.HostProvider) listView).getMirrlyHeroHost()
                        : null;
                return new NotificationShadePreviewCell(context, host, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (view instanceof NotificationShadePreviewCell && item.object instanceof PreviewSpec) {
                    ((NotificationShadePreviewCell) view).bind((PreviewSpec) item.object);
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
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType && Objects.equals(a.object, b.object);
            }

            public static UItem of(int id, PreviewSpec spec, MirrlyNotificationsSettingsActivity host) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = spec;
                item.object2 = host;
                return item;
            }
        }
    }
}
