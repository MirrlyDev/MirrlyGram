package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.voip.MirrlyCallNodesController;
import org.telegram.messenger.mirrly.voip.VoipProxyController;
import org.telegram.messenger.mirrly.voip.VoipSubscriptionManager;
import org.telegram.messenger.mirrly.voip.VoipVlessServer;
import org.telegram.messenger.voip.Instance;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Components.voip.VoIPHelper;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * Dedicated MirrlyGram Calls Without VPN & Call Quality screen.
 * Conceals relay infrastructure behind deterministic Edge cluster names,
 * provides Datacenter-style live latency checks, and controls native tgcalls
 * Opus/WebRTC bitrates, DSP filters, and call safety options.
 */
public class MirrlyCallsSettingsActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int MENU_REFRESH = 1;

    private static final int ID_HERO = 1;

    private static final int ID_CALLS_ENABLE = 10;
    private static final int ID_AUTO_FAILOVER = 11;
    private static final int ID_MINI_APPS_ENABLE = 12;
    private static final int ID_NODE_FILTER = 13;
    private static final int ID_ROUTING_SHADOW = 14;

    private static final int ID_NODE_AUTO = 20;
    private static final int ID_NODES_EMPTY = 22;
    private static final int ID_AUDIO_QUALITY_SLIDER = 30;
    private static final int ID_VIDEO_QUALITY_SLIDER = 31;
    private static final int ID_DATA_SAVING = 32;

    private static final int ID_DSP_NS = 40;
    private static final int ID_DSP_AEC = 41;
    private static final int ID_DSP_AGC = 42;
    private static final int ID_DSP_SYS_AUDIO = 43;
    private static final int ID_FORCE_TCP = 44;

    private static final int ID_CONFIRM_OUTGOING = 50;
    private static final int ID_GROUP_START_MUTED = 51;

    private static final int ID_NODE_BASE = 1000;

    public static String getShortHubBadge() {
        MirrlyConfig.load();
        if (!MirrlyConfig.isVoipProxyEnabled()) {
            return "";
        }
        VoipVlessServer running = VoipProxyController.getActiveRunningServer();
        VoipVlessServer active = running != null ? running : VoipSubscriptionManager.getActiveServer();
        if (active != null && active.pingMs > 0) {
            return LocaleController.formatString(R.string.MirrlyNetworkVoipPingFormat, (int) Math.min(9999, active.pingMs));
        }
        return LocaleController.getString(R.string.MirrlyCallsTagOn);
    }

    public static String formatCompactClusterSummary() {
        MirrlyConfig.load();
        if (!MirrlyConfig.isVoipProxyEnabled()) {
            return LocaleController.getString(R.string.MirrlyCallsTagOff);
        }
        VoipVlessServer running = VoipProxyController.getActiveRunningServer();
        VoipVlessServer active = running != null ? running : VoipSubscriptionManager.getActiveServer();
        if (active == null) {
            return LocaleController.getString(R.string.MirrlyCallsTagOn);
        }
        return active.getDisplayName();
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyCallsTitle);
    }

    @Override
    protected void setupMenu(SimpleActionBarMenu menu) {
        menu.addItem(MENU_REFRESH, R.drawable.msg_retry, getResourceProvider())
                .setContentDescription(LocaleController.getString(R.string.MirrlyCallsRefreshAction));
    }

    @Override
    protected void onMenuItemClick(int id) {
        if (id == MENU_REFRESH) {
            if (simpleActionBar != null) {
                AndroidUtilities.vibrateCursor(simpleActionBar);
            }
            MirrlyCallNodesController.checkAll(true);
            syncVisibleNodeCells(true);
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyCallsRefreshingToast))
                    .show();
        }
    }

    @Override
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyVoipNodesCheckDone);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        MirrlyCallNodesController.checkAll(false);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyVoipNodesCheckDone);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    private CharSequence[] buildHeroSubtitles() {
        String primaryLine;
        if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
            primaryLine = LocaleController.getString(R.string.MirrlyCallsHeroSubInactive);
        } else {
            VoipVlessServer running = VoipProxyController.getActiveRunningServer();
            VoipVlessServer active = running != null ? running : VoipSubscriptionManager.getActiveServer();
            if (active == null) {
                primaryLine = LocaleController.getString(R.string.MirrlyCallsHeroSubConnecting);
            } else if (active.pingMs > 0) {
                String ping = LocaleController.formatString(R.string.MirrlyNetworkVoipPingFormat, (int) Math.min(9999, active.pingMs));
                primaryLine = active.getDisplayName() + " • " + ping;
            } else {
                primaryLine = active.getDisplayName();
            }
        }
        String secondaryLine = LocaleController.formatString(
                R.string.MirrlyCallsHeroEngineFormat,
                MirrlyConfig.getCallAudioBitrateKbps()
        );
        return new CharSequence[]{primaryLine, secondaryLine};
    }

    private String formatDataSavingValue() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        int mode = preferences.getInt("VoipDataSaving", VoIPHelper.getDataSavingDefault());
        switch (mode) {
            case Instance.DATA_SAVING_ROAMING:
                return LocaleController.getString(R.string.UseLessDataOnRoaming);
            case Instance.DATA_SAVING_MOBILE:
                return LocaleController.getString(R.string.UseLessDataOnMobile);
            case Instance.DATA_SAVING_ALWAYS:
                return LocaleController.getString(R.string.UseLessDataAlways);
            case Instance.DATA_SAVING_NEVER:
            default:
                return LocaleController.getString(R.string.UseLessDataNever);
        }
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();
        CharSequence[] heroSubs = buildHeroSubtitles();

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_call,
                        false,
                        LocaleController.getString(R.string.MirrlyCallsTitle),
                        heroSubs,
                        heroSubs[1].toString()
                )
        ));

        // 1. Bypass & Routing
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsRoutingHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CALLS_ENABLE,
                R.drawable.msg_calls,
                LocaleController.getString(R.string.MirrlyCallsEnableToggle),
                MirrlyConfig.isVoipProxyEnabled()
        ));
        if (MirrlyConfig.isVoipProxyEnabled()) {
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_AUTO_FAILOVER,
                    R.drawable.outline_shield_check,
                    LocaleController.getString(R.string.MirrlyCallsAutoFailoverToggle),
                    MirrlyConfig.isVoipAutoFailoverEnabled()
            ));
        }
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_MINI_APPS_ENABLE,
                R.drawable.msg_bots,
                LocaleController.getString(R.string.MirrlyCallsMiniAppsToggle),
                MirrlyConfig.isMiniAppsProxyEnabled()
        ));
        items.add(UItem.asButton(
                ID_NODE_FILTER,
                R.drawable.msg_language,
                LocaleController.getString(R.string.MirrlyCallsNodeFilterRow),
                formatNodeFilterValue()
        ));
        boolean anyBypass = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
        items.add(UItem.asShadow(
                ID_ROUTING_SHADOW,
                LocaleController.getString(anyBypass ? R.string.MirrlyCallsRoutingHintOn : R.string.MirrlyCallsRoutingHintOff)
        ));

        // 2. Edge Relay Clusters (Datacenter-style curated fast shortlist, max 5)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsNodesHeader)));
        List<VoipVlessServer> curated = VoipSubscriptionManager.getCuratedServers();
        String selectedId = VoipSubscriptionManager.getSelectedServerId();
        VoipVlessServer running = VoipProxyController.getActiveRunningServer();
        VoipVlessServer effectiveActive = running != null ? running : VoipSubscriptionManager.getActiveServer();
        String activeId = effectiveActive != null ? effectiveActive.id : "";

        items.add(CallRelayNodeCell.Factory.of(
                ID_NODE_AUTO,
                NodeRowSnapshot.forAuto(TextUtils.isEmpty(selectedId), effectiveActive, anyBypass)
        ));

        if (curated.isEmpty()) {
            items.add(UItem.asButton(
                    ID_NODES_EMPTY,
                    R.drawable.msg_language,
                    LocaleController.getString(anyBypass ? R.string.MirrlyCallsHeroSubConnecting : R.string.MirrlyCallsNodesEmpty)
            ));
        } else {
            for (int i = 0; i < curated.size(); i++) {
                VoipVlessServer s = curated.get(i);
                items.add(CallRelayNodeCell.Factory.of(
                        ID_NODE_BASE + stableAdapterSlot(s.id, i),
                        NodeRowSnapshot.forServer(s, selectedId, activeId, anyBypass)
                ));
            }
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCallsNodesHint)));

        // 3. Voice Bitrate (Opus)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsAudioQualityHeader)));
        items.add(AudioQualitySlideCell.Factory.of(ID_AUDIO_QUALITY_SLIDER, this));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCallsAudioQualityHint)));

        // 4. Video & Screen Bitrate + Data Saving
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsVideoQualityHeader)));
        items.add(VideoQualitySlideCell.Factory.of(ID_VIDEO_QUALITY_SLIDER, this));
        items.add(UItem.asButton(
                ID_DATA_SAVING,
                R.drawable.settings_data,
                LocaleController.getString(R.string.MirrlyCallsDataSavingRow),
                formatDataSavingValue()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCallsVideoQualityHint)));

        // 5. Microphone & Transport
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsDspHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_DSP_NS,
                R.drawable.outline_profile_unmute_24,
                LocaleController.getString(R.string.MirrlyCallsNsToggle),
                MirrlyConfig.isCallNoiseSuppressionEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_DSP_AEC,
                R.drawable.settings_sounds,
                LocaleController.getString(R.string.MirrlyCallsAecToggle),
                MirrlyConfig.isCallEchoCancellationEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_DSP_AGC,
                R.drawable.msg_stats,
                LocaleController.getString(R.string.MirrlyCallsAgcToggle),
                MirrlyConfig.isCallAutoGainControlEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_DSP_SYS_AUDIO,
                R.drawable.msg_settings,
                LocaleController.getString(R.string.MirrlyCallsDisableSysAudioToggle),
                SharedConfig.disableVoiceAudioEffects
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_FORCE_TCP,
                R.drawable.msg_instant,
                LocaleController.getString(R.string.MirrlyCallsForceTcpToggle),
                MirrlyConfig.isCallForceTcpEnabled()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCallsDspHint)));

        // 6. Call Behavior
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsBehaviorHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CONFIRM_OUTGOING,
                R.drawable.outline_profile_call_24,
                LocaleController.getString(R.string.MirrlyCallsConfirmOutgoingToggle),
                MirrlyConfig.isCallConfirmOutgoingEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_GROUP_START_MUTED,
                R.drawable.outline_profile_mute_24,
                LocaleController.getString(R.string.MirrlyCallsGroupStartMutedToggle),
                MirrlyConfig.isCallGroupStartMutedEnabled()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCallsBehaviorHint)));
    }

    private static int stableAdapterSlot(String serverId, int fallbackIndex) {
        if (TextUtils.isEmpty(serverId)) {
            return fallbackIndex;
        }
        return (serverId.hashCode() & 0x3fffffff);
    }

    void onAudioQualitySelected(int index) {
        MirrlyConfig.setCallAudioQuality(index);
        refreshHeroSubtitles(buildHeroSubtitles(), true);
        if (listView != null && listView.adapter != null) {
            listView.adapter.updateWithoutNotify();
        }
    }

    void onVideoQualitySelected(int index) {
        MirrlyConfig.setCallVideoQuality(index);
        if (listView != null && listView.adapter != null) {
            listView.adapter.updateWithoutNotify();
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_NODE_AUTO) {
            if (view != null) {
                AndroidUtilities.vibrateCursor(view);
            }
            if (TextUtils.isEmpty(VoipSubscriptionManager.getSelectedServerId())) {
                MirrlyCallNodesController.checkAll(true);
                syncVisibleNodeCells(true);
            } else {
                VoipSubscriptionManager.setSelectedServerId("");
                VoipProxyController.reloadActiveServerAsync(getParentActivity());
                refreshListAndHero(true);
                BulletinFactory.of(this)
                        .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyCallsAutoSelectedToast))
                        .show();
            }
            return;
        }
        if (item.id >= ID_NODE_BASE && item.object instanceof NodeRowSnapshot) {
            NodeRowSnapshot snap = (NodeRowSnapshot) item.object;
            if (TextUtils.isEmpty(snap.serverId)) {
                return;
            }
            if (view != null) {
                AndroidUtilities.vibrateCursor(view);
            }
            String currentSelected = VoipSubscriptionManager.getSelectedServerId();
            if (snap.serverId.equals(currentSelected) || (TextUtils.isEmpty(currentSelected) && snap.isActive)) {
                MirrlyCallNodesController.checkNode(snap.serverId, true);
                syncVisibleNodeCells(true);
            } else {
                VoipSubscriptionManager.setSelectedServerId(snap.serverId);
                if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
                    MirrlyConfig.setVoipProxyEnabled(true);
                } else {
                    VoipProxyController.reloadActiveServerAsync(getParentActivity());
                }
                refreshListAndHero(true);
                BulletinFactory.of(this)
                        .createSimpleBulletin(
                                R.raw.info,
                                LocaleController.formatString(R.string.MirrlyCallsNodeSelectedToast, snap.title)
                        )
                        .show();
            }
            return;
        }

        switch (item.id) {
            case ID_CALLS_ENABLE: {
                boolean next = !MirrlyConfig.isVoipProxyEnabled();
                MirrlyConfig.setVoipProxyEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (next) {
                    MirrlyCallNodesController.checkAll(false);
                }
                refreshListAndHero(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(next ? R.string.MirrlyNetworkVoipOnToast : R.string.MirrlyNetworkVoipOffToast)
                ).show();
                break;
            }

            case ID_AUTO_FAILOVER: {
                boolean next = !MirrlyConfig.isVoipAutoFailoverEnabled();
                MirrlyConfig.setVoipAutoFailoverEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_MINI_APPS_ENABLE: {
                boolean next = !MirrlyConfig.isMiniAppsProxyEnabled();
                MirrlyConfig.setMiniAppsProxyEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (next) {
                    MirrlyCallNodesController.checkAll(false);
                }
                refreshListAndHero(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(next ? R.string.MirrlyNetworkMiniAppsOnToast : R.string.MirrlyNetworkMiniAppsOffToast)
                ).show();
                break;
            }

            case ID_NODE_FILTER: {
                if (view != null) {
                    AndroidUtilities.vibrateCursor(view);
                }
                showNodeFilterDialog();
                break;
            }

            case ID_NODES_EMPTY: {
                if (view != null) {
                    AndroidUtilities.vibrateCursor(view);
                }
                VoipProxyController.prewarmAsync(getParentActivity());
                BulletinFactory.of(this)
                        .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyCallsRefreshingToast))
                        .show();
                break;
            }

            case ID_DATA_SAVING: {
                showDataSavingDialog();
                break;
            }

            case ID_DSP_NS: {
                boolean next = !MirrlyConfig.isCallNoiseSuppressionEnabled();
                MirrlyConfig.setCallNoiseSuppressionEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_DSP_AEC: {
                boolean next = !MirrlyConfig.isCallEchoCancellationEnabled();
                MirrlyConfig.setCallEchoCancellationEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_DSP_AGC: {
                boolean next = !MirrlyConfig.isCallAutoGainControlEnabled();
                MirrlyConfig.setCallAutoGainControlEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_DSP_SYS_AUDIO: {
                SharedConfig.toggleDisableVoiceAudioEffects();
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(SharedConfig.disableVoiceAudioEffects);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_FORCE_TCP: {
                boolean next = !MirrlyConfig.isCallForceTcpEnabled();
                MirrlyConfig.setCallForceTcpEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_CONFIRM_OUTGOING: {
                boolean next = !MirrlyConfig.isCallConfirmOutgoingEnabled();
                MirrlyConfig.setCallConfirmOutgoingEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_GROUP_START_MUTED: {
                boolean next = !MirrlyConfig.isCallGroupStartMutedEnabled();
                MirrlyConfig.setCallGroupStartMutedEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item == null || view == null) {
            return false;
        }
        if (item.id >= ID_NODE_BASE && item.object instanceof NodeRowSnapshot) {
            NodeRowSnapshot snap = (NodeRowSnapshot) item.object;
            if (TextUtils.isEmpty(snap.serverId)) {
                return false;
            }
            ItemOptions options = ItemOptions.makeOptions(this, view);
            if (listView != null) {
                options.setScrimViewBackground(listView.getClipBackground(view));
            }
            options.add(R.drawable.msg_calls, LocaleController.getString(R.string.MirrlyCallsMenuSelectNode), () -> {
                VoipSubscriptionManager.setSelectedServerId(snap.serverId);
                if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
                    MirrlyConfig.setVoipProxyEnabled(true);
                } else {
                    VoipProxyController.reloadActiveServerAsync(getParentActivity());
                }
                refreshListAndHero(true);
                BulletinFactory.of(this)
                        .createSimpleBulletin(
                                R.raw.info,
                                LocaleController.formatString(R.string.MirrlyCallsNodeSelectedToast, snap.title)
                        )
                        .show();
            });
            options.add(R.drawable.msg_retry, LocaleController.getString(R.string.MirrlyCallsMenuCheckPing), () -> {
                MirrlyCallNodesController.checkNode(snap.serverId, true);
                syncVisibleNodeCells(true);
            });
            if (!TextUtils.isEmpty(VoipSubscriptionManager.getSelectedServerId())) {
                options.add(R.drawable.outline_shield_check, LocaleController.getString(R.string.MirrlyCallsMenuResetAuto), () -> {
                    VoipSubscriptionManager.setSelectedServerId("");
                    VoipProxyController.reloadActiveServerAsync(getParentActivity());
                    refreshListAndHero(true);
                    BulletinFactory.of(this)
                            .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyCallsAutoSelectedToast))
                            .show();
                });
            }
            options.show();
            return true;
        }
        return false;
    }

    private String formatNodeFilterValue() {
        int mode = MirrlyConfig.getVoipNodeFilterMode();
        switch (mode) {
            case MirrlyConfig.NODE_FILTER_WHITE_LISTS:
                return LocaleController.getString(R.string.MirrlyCallsNodeFilterWhiteLists);
            case MirrlyConfig.NODE_FILTER_RU_ONLY:
                return LocaleController.getString(R.string.MirrlyCallsNodeFilterRuOnly);
            case MirrlyConfig.NODE_FILTER_FOREIGN_ONLY:
                return LocaleController.getString(R.string.MirrlyCallsNodeFilterForeignOnly);
            case MirrlyConfig.NODE_FILTER_ALL:
            default:
                return LocaleController.getString(R.string.MirrlyCallsNodeFilterAll);
        }
    }

    private void showNodeFilterDialog() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        int selected = MirrlyConfig.getVoipNodeFilterMode();
        Dialog dlg = AlertsCreator.createSingleChoiceDialog(
                activity,
                new String[]{
                        LocaleController.getString(R.string.MirrlyCallsNodeFilterAll),
                        LocaleController.getString(R.string.MirrlyCallsNodeFilterWhiteLists),
                        LocaleController.getString(R.string.MirrlyCallsNodeFilterRuOnly),
                        LocaleController.getString(R.string.MirrlyCallsNodeFilterForeignOnly)
                },
                LocaleController.getString(R.string.MirrlyCallsNodeFilterDialogTitle),
                selected,
                (dialog, which) -> {
                    int newMode;
                    switch (which) {
                        case 1:
                            newMode = MirrlyConfig.NODE_FILTER_WHITE_LISTS;
                            break;
                        case 2:
                            newMode = MirrlyConfig.NODE_FILTER_RU_ONLY;
                            break;
                        case 3:
                            newMode = MirrlyConfig.NODE_FILTER_FOREIGN_ONLY;
                            break;
                        case 0:
                        default:
                            newMode = MirrlyConfig.NODE_FILTER_ALL;
                            break;
                    }
                    if (newMode != MirrlyConfig.getVoipNodeFilterMode()) {
                        MirrlyConfig.setVoipNodeFilterMode(newMode);
                        refreshListAndHero(true);
                        BulletinFactory.of(this).createSimpleBulletin(
                                R.raw.info,
                                LocaleController.formatString(R.string.MirrlyCallsNodeFilterToast, formatNodeFilterValue())
                        ).show();
                    }
                }
        );
        setVisibleDialog(dlg);
        dlg.show();
    }

    private void showDataSavingDialog() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        final SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        int selected = 0;
        switch (preferences.getInt("VoipDataSaving", VoIPHelper.getDataSavingDefault())) {
            case Instance.DATA_SAVING_ROAMING:
                selected = 1;
                break;
            case Instance.DATA_SAVING_MOBILE:
                selected = 2;
                break;
            case Instance.DATA_SAVING_ALWAYS:
                selected = 3;
                break;
            case Instance.DATA_SAVING_NEVER:
            default:
                selected = 0;
                break;
        }
        Dialog dlg = AlertsCreator.createSingleChoiceDialog(
                activity,
                new String[]{
                        LocaleController.getString(R.string.UseLessDataNever),
                        LocaleController.getString(R.string.UseLessDataOnRoaming),
                        LocaleController.getString(R.string.UseLessDataOnMobile),
                        LocaleController.getString(R.string.UseLessDataAlways)
                },
                LocaleController.getString(R.string.VoipUseLessData),
                selected,
                (dialog, which) -> {
                    int val;
                    switch (which) {
                        case 1:
                            val = Instance.DATA_SAVING_ROAMING;
                            break;
                        case 2:
                            val = Instance.DATA_SAVING_MOBILE;
                            break;
                        case 3:
                            val = Instance.DATA_SAVING_ALWAYS;
                            break;
                        case 0:
                        default:
                            val = Instance.DATA_SAVING_NEVER;
                            break;
                    }
                    preferences.edit().putInt("VoipDataSaving", val).apply();
                    refreshListAndHero(true);
                }
        );
        showDialog(dlg);
    }

    private void refreshListAndHero(boolean animated) {
        refreshHeroSubtitles(buildHeroSubtitles(), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    private void syncVisibleNodeCells(boolean animated) {
        refreshHeroSubtitles(buildHeroSubtitles(), animated);
        if (listView == null) {
            return;
        }
        String selectedId = VoipSubscriptionManager.getSelectedServerId();
        VoipVlessServer running = VoipProxyController.getActiveRunningServer();
        VoipVlessServer effectiveActive = running != null ? running : VoipSubscriptionManager.getActiveServer();
        String activeId = effectiveActive != null ? effectiveActive.id : "";
        boolean anyBypass = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();

        for (int i = 0, count = listView.getChildCount(); i < count; i++) {
            View child = listView.getChildAt(i);
            if (child instanceof CallRelayNodeCell) {
                CallRelayNodeCell cell = (CallRelayNodeCell) child;
                if (cell.isAutoRow) {
                    cell.bindSnapshot(NodeRowSnapshot.forAuto(TextUtils.isEmpty(selectedId), effectiveActive, anyBypass), animated);
                } else if (!TextUtils.isEmpty(cell.boundServerId)) {
                    VoipVlessServer server = VoipSubscriptionManager.getServerById(cell.boundServerId);
                    if (server != null) {
                        cell.bindSnapshot(NodeRowSnapshot.forServer(server, selectedId, activeId, anyBypass), animated);
                    }
                }
            }
        }
        if (listView.adapter != null) {
            listView.adapter.updateWithoutNotify();
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.mirrlyVoipNodesCheckDone) {
            boolean poolChanged = args != null && args.length > 0 && "".equals(args[0]);
            if (poolChanged) {
                refreshListAndHero(true);
            } else {
                syncVisibleNodeCells(true);
            }
        } else if (id == NotificationCenter.proxySettingsChanged || id == NotificationCenter.mirrlyCallSettingsChanged) {
            syncVisibleNodeCells(true);
        } else if (id == NotificationCenter.didSetNewTheme && listView != null && listView.adapter != null) {
            refreshHeroSubtitles(buildHeroSubtitles(), false);
            listView.adapter.updateWithoutNotify();
            for (int i = 0; i < listView.getChildCount(); i++) {
                View child = listView.getChildAt(i);
                if (child instanceof Theme.Colorable) {
                    ((Theme.Colorable) child).updateColors();
                }
            }
            listView.invalidate();
        }
    }

    /**
     * Immutable row model for CallRelayNodeCell (Auto row & per-cluster rows).
     */
    private static final class NodeRowSnapshot {
        final boolean isAuto;
        final String serverId;
        final String title;
        final boolean checking;
        final long pingMs;
        final boolean isActive;
        final boolean isPinned;
        final String activeClusterName;

        private NodeRowSnapshot(
                boolean isAuto,
                String serverId,
                String title,
                boolean checking,
                long pingMs,
                boolean isActive,
                boolean isPinned,
                String activeClusterName
        ) {
            this.isAuto = isAuto;
            this.serverId = serverId != null ? serverId : "";
            this.title = title != null ? title : "";
            this.checking = checking;
            this.pingMs = pingMs;
            this.isActive = isActive;
            this.isPinned = isPinned;
            this.activeClusterName = activeClusterName != null ? activeClusterName : "";
        }

        static NodeRowSnapshot forAuto(boolean autoSelected, @Nullable VoipVlessServer activeServer, boolean anyBypass) {
            String activeName = activeServer != null ? activeServer.getDisplayName() : "";
            return new NodeRowSnapshot(
                    true,
                    "",
                    LocaleController.getString(R.string.MirrlyCallsAutoClusterTitle),
                    false,
                    activeServer != null ? activeServer.pingMs : -1,
                    autoSelected && anyBypass,
                    autoSelected && !anyBypass,
                    activeName
            );
        }

        static NodeRowSnapshot forServer(VoipVlessServer s, String selectedId, String activeId, boolean anyBypass) {
            boolean pinned = !TextUtils.isEmpty(selectedId) && selectedId.equals(s.id);
            boolean active = anyBypass && !TextUtils.isEmpty(activeId) && activeId.equals(s.id);
            return new NodeRowSnapshot(
                    false,
                    s.id,
                    s.getDisplayName(),
                    s.checking,
                    s.pingMs,
                    active,
                    pinned,
                    ""
            );
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof NodeRowSnapshot)) return false;
            NodeRowSnapshot that = (NodeRowSnapshot) o;
            return isAuto == that.isAuto
                    && checking == that.checking
                    && pingMs == that.pingMs
                    && isActive == that.isActive
                    && isPinned == that.isPinned
                    && Objects.equals(serverId, that.serverId)
                    && Objects.equals(title, that.title)
                    && Objects.equals(activeClusterName, that.activeClusterName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(isAuto, serverId, title, checking, pingMs, isActive, isPinned, activeClusterName);
        }
    }

    /**
     * Datacenter-style Edge cluster row with AnimatedTextView latency odometer,
     * active/pinned pill badge, RTL layout mirroring, and reactive theming.
     */
    public static class CallRelayNodeCell extends FrameLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final LinearLayout titleRow;
        private final TextView titleView;
        private final TextView badgeView;
        private final GradientDrawable badgeBg;
        private final AnimatedTextView statusView;

        boolean isAutoRow = false;
        String boundServerId = "";
        private int currentStatusColorKey = Theme.key_windowBackgroundWhiteGrayText2;
        private int currentBadgeColorKey = Theme.key_windowBackgroundWhiteBlueText4;
        private boolean needDivider;

        public CallRelayNodeCell(Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            ScaleStateListAnimator.apply(this, 0.015f, 1.2f);

            LinearLayout contentColumn = new LinearLayout(context);
            contentColumn.setOrientation(LinearLayout.VERTICAL);
            contentColumn.setGravity(Gravity.CENTER_VERTICAL);
            addView(contentColumn, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT,
                    LayoutHelper.MATCH_PARENT,
                    Gravity.FILL,
                    20, 0, 20, 0
            ));

            titleRow = new LinearLayout(context);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            contentColumn.addView(titleRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 3));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            titleView.setLines(1);
            titleView.setMaxLines(1);
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);

            badgeView = new TextView(context);
            badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            badgeView.setTypeface(AndroidUtilities.bold());
            badgeView.setSingleLine(true);
            badgeView.setPadding(dp(7), dp(2), dp(7), dp(2));
            badgeBg = new GradientDrawable();
            badgeBg.setCornerRadius(dp(6));
            badgeView.setBackground(badgeBg);
            badgeView.setVisibility(View.GONE);

            if (LocaleController.isRTL) {
                titleRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
                titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
            } else {
                titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
                titleRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
            }

            statusView = new AnimatedTextView(context, false, true, false);
            statusView.setAnimationProperties(0.35f, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
            statusView.setTextSize(dp(13.5f));
            statusView.setEllipsizeByGradient(true);
            statusView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            contentColumn.addView(statusView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 20));

            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(dp(64) + (needDivider ? 1 : 0), MeasureSpec.EXACTLY)
            );
        }

        void bind(NodeRowSnapshot snapshot, boolean divider, boolean animated) {
            needDivider = divider;
            setWillNotDraw(!needDivider);
            boolean sameRow = (isAutoRow == snapshot.isAuto) && Objects.equals(boundServerId, snapshot.serverId);
            isAutoRow = snapshot.isAuto;
            boundServerId = snapshot.serverId;
            titleView.setText(snapshot.title);
            bindSnapshot(snapshot, animated && sameRow);
        }

        void bindSnapshot(NodeRowSnapshot snapshot, boolean animated) {
            if (snapshot.isActive) {
                badgeView.setText(LocaleController.getString(R.string.MirrlyCallsBadgeActive));
                currentBadgeColorKey = Theme.key_windowBackgroundWhiteGreenText;
                badgeView.setVisibility(View.VISIBLE);
            } else if (snapshot.isPinned) {
                badgeView.setText(LocaleController.getString(
                        snapshot.isAuto ? R.string.MirrlyCallsTagAuto : R.string.MirrlyCallsBadgePinned
                ));
                currentBadgeColorKey = Theme.key_windowBackgroundWhiteBlueText4;
                badgeView.setVisibility(View.VISIBLE);
            } else {
                badgeView.setVisibility(View.GONE);
            }

            CharSequence statusText;
            int colorKey;
            if (snapshot.isAuto) {
                if (!TextUtils.isEmpty(snapshot.activeClusterName)) {
                    String label = snapshot.pingMs > 0
                            ? snapshot.activeClusterName + " (" + LocaleController.formatString(R.string.MirrlyNetworkVoipPingFormat, (int) Math.min(9999, snapshot.pingMs)) + ")"
                            : snapshot.activeClusterName;
                    statusText = LocaleController.formatString(R.string.MirrlyCallsAutoClusterSubActive, label);
                    colorKey = snapshot.isActive ? Theme.key_windowBackgroundWhiteBlueText4 : Theme.key_windowBackgroundWhiteGrayText2;
                } else {
                    statusText = LocaleController.getString(R.string.MirrlyCallsAutoClusterSubIdle);
                    colorKey = Theme.key_windowBackgroundWhiteGrayText2;
                }
            } else if (snapshot.checking) {
                statusText = LocaleController.getString(R.string.MirrlyCallsNodeChecking);
                colorKey = Theme.key_windowBackgroundWhiteGrayText2;
            } else if (snapshot.pingMs > 0) {
                if (snapshot.pingMs >= MirrlyCallNodesController.HIGH_LATENCY_THRESHOLD_MS) {
                    statusText = LocaleController.formatString(R.string.MirrlyCallsNodeHighPing, (int) snapshot.pingMs);
                    colorKey = Theme.key_text_RedRegular;
                } else {
                    statusText = LocaleController.formatString(R.string.MirrlyCallsNodeAvailablePing, (int) snapshot.pingMs);
                    colorKey = Theme.key_windowBackgroundWhiteGreenText;
                }
            } else if (snapshot.pingMs == -2) {
                statusText = LocaleController.getString(R.string.MirrlyCallsNodeUnavailable);
                colorKey = Theme.key_text_RedRegular;
            } else {
                statusText = LocaleController.getString(R.string.MirrlyCallsNodeUntested);
                colorKey = Theme.key_windowBackgroundWhiteGrayText2;
            }

            currentStatusColorKey = colorKey;
            statusView.setText(statusText, animated);
            statusView.setTextColor(Theme.getColor(colorKey, resourcesProvider), animated);
            applyBadgeColors();
        }

        private void applyBadgeColors() {
            if (badgeView == null || badgeBg == null) {
                return;
            }
            int accent = Theme.getColor(currentBadgeColorKey, resourcesProvider);
            badgeView.setTextColor(accent);
            badgeBg.setColor(ColorUtils.setAlphaComponent(accent, 28));
        }

        @Override
        public void updateColors() {
            if (titleView == null || statusView == null) {
                return;
            }
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            statusView.setTextColor(Theme.getColor(currentStatusColorKey, resourcesProvider));
            applyBadgeColors();
        }

        @Override
        public void addColorKeys(HashSet<Integer> colors) {
            colors.add(Theme.key_windowBackgroundWhiteBlackText);
            colors.add(Theme.key_windowBackgroundWhiteBlueText4);
            colors.add(Theme.key_windowBackgroundWhiteGrayText2);
            colors.add(Theme.key_windowBackgroundWhiteGreenText);
            colors.add(Theme.key_text_RedRegular);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            if (needDivider) {
                Paint dividerPaint = resourcesProvider != null ? resourcesProvider.getPaint(Theme.key_paint_divider) : null;
                if (dividerPaint == null) {
                    dividerPaint = Theme.dividerPaint;
                }
                if (dividerPaint != null) {
                    float startX = LocaleController.isRTL ? 0 : dp(20);
                    float endX = getMeasuredWidth() - (LocaleController.isRTL ? dp(20) : 0);
                    canvas.drawLine(startX, getMeasuredHeight() - 1, endX, getMeasuredHeight() - 1, dividerPaint);
                }
            }
        }

        public static class Factory extends UItem.UItemFactory<CallRelayNodeCell> {
            static {
                setup(new Factory());
            }

            @Override
            public CallRelayNodeCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new CallRelayNodeCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (!(view instanceof CallRelayNodeCell) || !(item.object instanceof NodeRowSnapshot)) {
                    return;
                }
                ((CallRelayNodeCell) view).bind((NodeRowSnapshot) item.object, divider, view.isAttachedToWindow());
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return equals(a, b) && Objects.equals(a.object, b.object);
            }

            public static UItem of(int id, NodeRowSnapshot snapshot) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = snapshot;
                return item;
            }
        }
    }

    /**
     * 4-step Opus voice bitrate SlideChooseView wrapped in UItemFactory.
     */
    public static class AudioQualitySlideCell extends FrameLayout implements Theme.Colorable {

        private final SlideChooseView slideView;
        private WeakReference<MirrlyCallsSettingsActivity> hostRef;

        public AudioQualitySlideCell(@NonNull Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            slideView = new SlideChooseView(context, resourcesProvider);
            slideView.setCallback(index -> {
                MirrlyCallsSettingsActivity host = hostRef != null ? hostRef.get() : null;
                if (host != null) {
                    host.onAudioQualitySelected(index);
                }
            });
            addView(slideView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            syncFromConfig();
        }

        public void setHost(MirrlyCallsSettingsActivity host) {
            this.hostRef = new WeakReference<>(host);
        }

        public void syncFromConfig() {
            String[] labels = new String[]{
                    LocaleController.getString(R.string.MirrlyCallsAudioQ0),
                    LocaleController.getString(R.string.MirrlyCallsAudioQ1),
                    LocaleController.getString(R.string.MirrlyCallsAudioQ2),
                    LocaleController.getString(R.string.MirrlyCallsAudioQ3)
            };
            slideView.setOptions(MirrlyConfig.getCallAudioQuality(), labels);
        }

        @Override
        public void updateColors() {
            if (slideView != null) {
                slideView.invalidate();
            }
        }

        public static class Factory extends UItem.UItemFactory<AudioQualitySlideCell> {
            static {
                setup(new Factory());
            }

            @Override
            public AudioQualitySlideCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new AudioQualitySlideCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                AudioQualitySlideCell cell = (AudioQualitySlideCell) view;
                if (item.object instanceof WeakReference) {
                    Object ref = ((WeakReference<?>) item.object).get();
                    if (ref instanceof MirrlyCallsSettingsActivity) {
                        cell.setHost((MirrlyCallsSettingsActivity) ref);
                    }
                }
                cell.syncFromConfig();
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return equals(a, b);
            }

            public static UItem of(int id, MirrlyCallsSettingsActivity host) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = new WeakReference<>(host);
                return item;
            }
        }
    }

    /**
     * 3-step WebRTC video & screen bitrate SlideChooseView wrapped in UItemFactory.
     */
    public static class VideoQualitySlideCell extends FrameLayout implements Theme.Colorable {

        private final SlideChooseView slideView;
        private WeakReference<MirrlyCallsSettingsActivity> hostRef;

        public VideoQualitySlideCell(@NonNull Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            slideView = new SlideChooseView(context, resourcesProvider);
            slideView.setCallback(index -> {
                MirrlyCallsSettingsActivity host = hostRef != null ? hostRef.get() : null;
                if (host != null) {
                    host.onVideoQualitySelected(index);
                }
            });
            addView(slideView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            syncFromConfig();
        }

        public void setHost(MirrlyCallsSettingsActivity host) {
            this.hostRef = new WeakReference<>(host);
        }

        public void syncFromConfig() {
            String[] labels = new String[]{
                    LocaleController.getString(R.string.MirrlyCallsVideoQ0),
                    LocaleController.getString(R.string.MirrlyCallsVideoQ1),
                    LocaleController.getString(R.string.MirrlyCallsVideoQ2)
            };
            slideView.setOptions(MirrlyConfig.getCallVideoQuality(), labels);
        }

        @Override
        public void updateColors() {
            if (slideView != null) {
                slideView.invalidate();
            }
        }

        public static class Factory extends UItem.UItemFactory<VideoQualitySlideCell> {
            static {
                setup(new Factory());
            }

            @Override
            public VideoQualitySlideCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new VideoQualitySlideCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                VideoQualitySlideCell cell = (VideoQualitySlideCell) view;
                if (item.object instanceof WeakReference) {
                    Object ref = ((WeakReference<?>) item.object).get();
                    if (ref instanceof MirrlyCallsSettingsActivity) {
                        cell.setHost((MirrlyCallsSettingsActivity) ref);
                    }
                }
                cell.syncFromConfig();
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return equals(a, b);
            }

            public static UItem of(int id, MirrlyCallsSettingsActivity host) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = new WeakReference<>(host);
                return item;
            }
        }
    }
}
