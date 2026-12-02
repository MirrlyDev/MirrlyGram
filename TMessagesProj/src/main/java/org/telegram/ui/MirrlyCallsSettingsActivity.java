package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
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
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.masque.MasqueIdentityStore;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;
import org.telegram.messenger.voip.Instance;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Components.voip.VoIPHelper;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Locale;

/**
 * MirrlyGram Calls, Group Video Chats & Mini Apps MASQUE bypass settings
 * paired with native WebRTC audio/video quality, microphone DSP, and dialing behavior controls.
 */
public class MirrlyCallsSettingsActivity extends MirrlyBaseSettingsFragment
        implements NotificationCenter.NotificationCenterDelegate {

    private static final int MENU_REFRESH = 1;

    private static final int ID_HERO = 1;

    private static final int ID_CALLS_ENABLE = 10;
    private static final int ID_MINI_APPS_ENABLE = 11;
    private static final int ID_KEEP_WARM = 12;

    private static final int ID_TRANSPORT = 20;
    private static final int ID_FINGERPRINT = 21;
    private static final int ID_CONGESTION = 22;
    private static final int ID_IP_POLICY = 23;

    private static final int ID_STATUS_DIAG = 25;
    private static final int ID_REREGISTER = 26;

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

    public static String getShortHubBadge() {
        MirrlyConfig.load();
        if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
            return LocaleController.getString(R.string.MirrlyCallsTagOff);
        }
        if (MasqueProxyController.isRegistering()) {
            return "MASQUE " + MasqueProxyController.getRegistrationPercent() + "%";
        }
        return LocaleController.getString(R.string.MirrlyMasqueTagActive);
    }

    public static String formatCompactMasqueSummary() {
        MirrlyConfig.load();
        if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
            return LocaleController.getString(R.string.MirrlyCallsTagOff);
        }
        MasqueNativeEngine.EngineStatus st = MasqueProxyController.getStatusSnapshot();
        if (st.isReady()) {
            return "MASQUE " + formatShortTransport(st.transport) + " • :" + st.socksPort;
        }
        if (MasqueProxyController.isRegistering()) {
            return LocaleController.formatString(R.string.MirrlyMasqueHeroRegistering, MasqueProxyController.getRegistrationPercent());
        }
        if (MasqueIdentityStore.hasIdentity(ApplicationLoader.applicationContext)) {
            return "MASQUE • " + formatTransportValue(MirrlyConfig.getMasqueTransportPolicy());
        }
        return LocaleController.getString(R.string.MirrlyMasqueDiagNotReady);
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyCallsTitle);
    }

    @Override
    protected void setupMenu(SimpleActionBarMenu menu) {
        menu.addItem(MENU_REFRESH, R.drawable.msg_retry, getResourceProvider())
                .setContentDescription(LocaleController.getString(R.string.MirrlyMasqueRefreshAction));
    }

    @Override
    protected void onMenuItemClick(int id) {
        if (id == MENU_REFRESH) {
            if (simpleActionBar != null) {
                AndroidUtilities.vibrateCursor(simpleActionBar);
            }
            if (!MasqueIdentityStore.hasIdentity(getParentActivity())) {
                MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                return;
            }
            MasqueProxyController.reconnectAsync(getParentActivity(), () -> refreshListAndHero(true));
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyMasqueReconnectedToast))
                    .show();
        }
    }

    @Override
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        MasqueProxyController.warmupIdentityAsync(ApplicationLoader.applicationContext);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        super.onFragmentDestroy();
    }

    private CharSequence[] buildHeroSubtitles() {
        boolean anyBypass = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
        MasqueNativeEngine.EngineStatus st = MasqueProxyController.getStatusSnapshot();
        boolean hasId = MasqueIdentityStore.hasIdentity(getParentActivity());

        String primaryLine;
        if (!anyBypass) {
            primaryLine = LocaleController.getString(R.string.MirrlyCallsHeroSubInactive);
        } else if (MasqueProxyController.isRegistering()) {
            primaryLine = LocaleController.formatString(R.string.MirrlyMasqueHeroRegistering, MasqueProxyController.getRegistrationPercent());
        } else if (!hasId) {
            primaryLine = LocaleController.getString(R.string.MirrlyMasqueHeroUnregistered);
        } else if (st.isReady()) {
            primaryLine = LocaleController.formatString(
                    R.string.MirrlyMasqueHeroActiveFormat,
                    formatShortTransport(st.transport),
                    st.socksPort
            );
        } else {
            primaryLine = LocaleController.getString(R.string.MirrlyMasqueHeroStandby);
        }

        String engineLine = LocaleController.formatString(
                R.string.MirrlyMasqueHeroEngineFormat,
                MirrlyConfig.getCallAudioBitrateKbps()
        );
        return new CharSequence[]{primaryLine, engineLine};
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();
        boolean anyBypass = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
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
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyMasqueRoutingHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CALLS_ENABLE,
                R.drawable.msg_calls,
                LocaleController.getString(R.string.MirrlyCallsEnableToggle),
                MirrlyConfig.isVoipProxyEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_MINI_APPS_ENABLE,
                R.drawable.msg_bots,
                LocaleController.getString(R.string.MirrlyCallsMiniAppsToggle),
                MirrlyConfig.isMiniAppsProxyEnabled()
        ));
        if (anyBypass) {
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_KEEP_WARM,
                    R.drawable.msg_instant,
                    LocaleController.getString(R.string.MirrlyMasqueKeepWarmToggle),
                    MirrlyConfig.isMasqueKeepWarm()
            ));
        }
        items.add(UItem.asShadow(
                LocaleController.getString(anyBypass ? R.string.MirrlyMasqueRoutingHintOn : R.string.MirrlyCallsRoutingHintOff)
        ));

        // 2. MASQUE Engine Parameters
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyMasqueParamsHeader)));
        items.add(UItem.asButton(
                ID_TRANSPORT,
                R.drawable.msg_speed,
                LocaleController.getString(R.string.MirrlyMasqueTransportRow),
                formatTransportValue(MirrlyConfig.getMasqueTransportPolicy())
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_FINGERPRINT,
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyMasqueFingerprintToggle),
                MirrlyConfig.isMasqueChromeFingerprint()
        ));
        items.add(UItem.asButton(
                ID_CONGESTION,
                R.drawable.msg_stats,
                LocaleController.getString(R.string.MirrlyMasqueCcRow),
                formatCongestionValue(MirrlyConfig.getMasqueCongestionControl())
        ));
        items.add(UItem.asButton(
                ID_IP_POLICY,
                R.drawable.msg_language,
                LocaleController.getString(R.string.MirrlyMasqueIpPolicyRow),
                formatIpPolicyValue(MirrlyConfig.getMasqueIpPolicy())
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyMasqueParamsHint)));

        // 3. MASQUE Profile & Diagnostics
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyMasqueProfileHeader)));
        items.add(UItem.asButton(
                ID_STATUS_DIAG,
                R.drawable.msg_stats,
                LocaleController.getString(R.string.MirrlyMasqueDiagRow),
                formatStatusValue()
        ));
        boolean hasIdentity = MasqueIdentityStore.hasIdentity(getParentActivity());
        MasqueIdentityStore.StoredIdentitySummary idSummary = hasIdentity
                ? MasqueIdentityStore.loadSummaryNonBlocking(getParentActivity())
                : null;
        items.add(UItem.asButton(
                ID_REREGISTER,
                R.drawable.msg_retry,
                LocaleController.getString(hasIdentity ? R.string.MirrlyMasqueReregisterRow : R.string.MirrlyMasqueSetupActionRow),
                idSummary != null ? idSummary.getRedactedDeviceId() : LocaleController.getString(R.string.MirrlyMasqueDiagNotReady)
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyMasqueProfileHint)));

        // 4. Voice Bitrate (Opus)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsAudioQualityHeader)));
        items.add(AudioQualitySlideCell.Factory.of(ID_AUDIO_QUALITY_SLIDER, this));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCallsAudioQualityHint)));

        // 5. Video Bitrate & Data Saving
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCallsVideoQualityHeader)));
        items.add(VideoQualitySlideCell.Factory.of(ID_VIDEO_QUALITY_SLIDER, this));
        items.add(UItem.asButton(
                ID_DATA_SAVING,
                R.drawable.settings_data,
                LocaleController.getString(R.string.MirrlyCallsDataSavingRow),
                formatDataSavingValue()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyCallsVideoQualityHint)));

        // 6. Microphone & Transport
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

        // 7. Call Behavior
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

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_HERO: {
                if (!MasqueIdentityStore.hasIdentity(getParentActivity())) {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                } else {
                    showMasqueDiagnosticsSheet();
                }
                break;
            }

            case ID_CALLS_ENABLE: {
                boolean next = !MirrlyConfig.isVoipProxyEnabled();
                MirrlyConfig.setVoipProxyEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                refreshListAndHero(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(next ? R.string.MirrlyNetworkVoipOnToast : R.string.MirrlyNetworkVoipOffToast)
                ).show();
                if (next && !MasqueIdentityStore.hasIdentity(getParentActivity())) {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                }
                break;
            }

            case ID_MINI_APPS_ENABLE: {
                boolean next = !MirrlyConfig.isMiniAppsProxyEnabled();
                MirrlyConfig.setMiniAppsProxyEnabled(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                refreshListAndHero(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(next ? R.string.MirrlyNetworkMiniAppsOnToast : R.string.MirrlyNetworkMiniAppsOffToast)
                ).show();
                if (next && !MasqueIdentityStore.hasIdentity(getParentActivity())) {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                }
                break;
            }

            case ID_KEEP_WARM: {
                boolean next = !MirrlyConfig.isMasqueKeepWarm();
                MirrlyConfig.setMasqueKeepWarm(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                refreshListAndHero(true);
                break;
            }

            case ID_TRANSPORT: {
                showTransportMenu(view);
                break;
            }

            case ID_FINGERPRINT: {
                boolean next = !MirrlyConfig.isMasqueChromeFingerprint();
                MirrlyConfig.setMasqueChromeFingerprint(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_CONGESTION: {
                showCongestionMenu(view);
                break;
            }

            case ID_IP_POLICY: {
                showIpPolicyMenu(view);
                break;
            }

            case ID_STATUS_DIAG: {
                showMasqueDiagnosticsSheet();
                break;
            }

            case ID_REREGISTER: {
                if (MasqueIdentityStore.hasIdentity(getParentActivity())) {
                    MirrlyUiKit.confirmDangerAction(
                            this,
                            getResourceProvider(),
                            LocaleController.getString(R.string.MirrlyMasqueReregisterConfirmTitle),
                            LocaleController.getString(R.string.MirrlyMasqueReregisterConfirmMsg),
                            LocaleController.getString(R.string.MirrlyMasqueReregisterConfirmBtn),
                            () -> MirrlyMasqueSetupSheet.show(getParentActivity(), this, true)
                    );
                } else {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                }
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

    private void showTransportMenu(@Nullable View anchor) {
        if (anchor == null) {
            return;
        }
        String current = MirrlyConfig.getMasqueTransportPolicy();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchor));
        }
        options.addChecked(MirrlyConfig.MASQUE_TRANSPORT_AUTO.equals(current), LocaleController.getString(R.string.MirrlyMasqueTransportAuto), () -> {
            MirrlyConfig.setMasqueTransportPolicy(MirrlyConfig.MASQUE_TRANSPORT_AUTO);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_TRANSPORT_HTTP3.equals(current), LocaleController.getString(R.string.MirrlyMasqueTransportH3), () -> {
            MirrlyConfig.setMasqueTransportPolicy(MirrlyConfig.MASQUE_TRANSPORT_HTTP3);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_TRANSPORT_HTTP2.equals(current), LocaleController.getString(R.string.MirrlyMasqueTransportH2), () -> {
            MirrlyConfig.setMasqueTransportPolicy(MirrlyConfig.MASQUE_TRANSPORT_HTTP2);
            refreshListAndHero(true);
        });
        options.setBlur(true);
        options.show();
    }

    private void showCongestionMenu(@Nullable View anchor) {
        if (anchor == null) {
            return;
        }
        String current = MirrlyConfig.getMasqueCongestionControl();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchor));
        }
        options.addChecked(MirrlyConfig.MASQUE_CC_BBR3.equals(current), LocaleController.getString(R.string.MirrlyMasqueCcBbr3), () -> {
            MirrlyConfig.setMasqueCongestionControl(MirrlyConfig.MASQUE_CC_BBR3);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_CC_BBR.equals(current), LocaleController.getString(R.string.MirrlyMasqueCcBbr), () -> {
            MirrlyConfig.setMasqueCongestionControl(MirrlyConfig.MASQUE_CC_BBR);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_CC_CUBIC.equals(current), LocaleController.getString(R.string.MirrlyMasqueCcCubic), () -> {
            MirrlyConfig.setMasqueCongestionControl(MirrlyConfig.MASQUE_CC_CUBIC);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_CC_RENO.equals(current), LocaleController.getString(R.string.MirrlyMasqueCcReno), () -> {
            MirrlyConfig.setMasqueCongestionControl(MirrlyConfig.MASQUE_CC_RENO);
            refreshListAndHero(true);
        });
        options.setBlur(true);
        options.show();
    }

    private void showIpPolicyMenu(@Nullable View anchor) {
        if (anchor == null) {
            return;
        }
        String current = MirrlyConfig.getMasqueIpPolicy();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchor));
        }
        options.addChecked(MirrlyConfig.MASQUE_IP_AUTO.equals(current), LocaleController.getString(R.string.MirrlyMasqueIpAuto), () -> {
            MirrlyConfig.setMasqueIpPolicy(MirrlyConfig.MASQUE_IP_AUTO);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_IP_PREFER_IPV4.equals(current), LocaleController.getString(R.string.MirrlyMasqueIpPreferV4), () -> {
            MirrlyConfig.setMasqueIpPolicy(MirrlyConfig.MASQUE_IP_PREFER_IPV4);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_IP_PREFER_IPV6.equals(current), LocaleController.getString(R.string.MirrlyMasqueIpPreferV6), () -> {
            MirrlyConfig.setMasqueIpPolicy(MirrlyConfig.MASQUE_IP_PREFER_IPV6);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_IP_IPV4_ONLY.equals(current), LocaleController.getString(R.string.MirrlyMasqueIpV4Only), () -> {
            MirrlyConfig.setMasqueIpPolicy(MirrlyConfig.MASQUE_IP_IPV4_ONLY);
            refreshListAndHero(true);
        });
        options.addChecked(MirrlyConfig.MASQUE_IP_IPV6_ONLY.equals(current), LocaleController.getString(R.string.MirrlyMasqueIpV6Only), () -> {
            MirrlyConfig.setMasqueIpPolicy(MirrlyConfig.MASQUE_IP_IPV6_ONLY);
            refreshListAndHero(true);
        });
        options.setBlur(true);
        options.show();
    }

    private void showMasqueDiagnosticsSheet() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        final Theme.ResourcesProvider resourcesProvider = getResourceProvider();

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));

        FrameLayout headerBox = new FrameLayout(activity);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(activity, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 96, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(activity);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(R.raw.boosts, 72, 72);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(iconView);
            iconView.playAnimation();
            particles.flingParticles(110f);
            iconView.animate().cancel();
            iconView.setScaleX(0.88f);
            iconView.setScaleY(0.88f);
            iconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(380)
                    .setInterpolator(new OvershootInterpolator(2.1f))
                    .start();
        });
        headerBox.addView(iconView, LayoutHelper.createFrame(72, 72, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 96, 0, 0, 0, 2));

        TextView titleView = new TextView(activity);
        titleView.setText(LocaleController.getString(R.string.MirrlyMasqueDiagSheetTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        LinearLayout metricsCard = new LinearLayout(activity);
        metricsCard.setOrientation(LinearLayout.VERTICAL);
        metricsCard.setPadding(dp(16), dp(10), dp(16), dp(10));
        metricsCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider));

        AnimatedTextView stateVal = MirrlyUiKit.addDiagRow(metricsCard, activity, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowState));
        AnimatedTextView deviceVal = MirrlyUiKit.addDiagRow(metricsCard, activity, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowDevice));
        AnimatedTextView vipsVal = MirrlyUiKit.addDiagRow(metricsCard, activity, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowVips));
        AnimatedTextView portsVal = MirrlyUiKit.addDiagRow(metricsCard, activity, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowPorts));
        AnimatedTextView trafficVal = MirrlyUiKit.addDiagRow(metricsCard, activity, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowTraffic));
        root.addView(metricsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 16));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        final Runnable bindDiag = () -> {
            MasqueNativeEngine.EngineStatus st = MasqueProxyController.getStatusSnapshot();
            MasqueIdentityStore.StoredIdentitySummary id = MasqueIdentityStore.loadSummary(activity);

            String stateStr = st.phase.toUpperCase(Locale.ROOT);
            if (!TextUtils.isEmpty(st.transport)) {
                stateStr += " • " + formatShortTransport(st.transport);
            }
            if (!TextUtils.isEmpty(st.endpointFamily)) {
                stateStr += " (" + st.endpointFamily + ")";
            }
            stateVal.setText(stateStr, true);
            deviceVal.setText(id != null ? id.getRedactedDeviceId() : LocaleController.getString(R.string.MirrlyMasqueDiagNotReady), true);
            vipsVal.setText(id != null && !TextUtils.isEmpty(id.ipv4) ? id.ipv4 : "—", true);
            String portsStr = (st.socksPort > 0 ? ":" + st.socksPort : "—") + " / " + (st.httpPort > 0 ? ":" + st.httpPort : "—");
            portsVal.setText(portsStr, true);
            trafficVal.setText(AndroidUtilities.formatFileSize(st.txBytes) + " / " + AndroidUtilities.formatFileSize(st.rxBytes), true);
        };

        final Runnable tickAction = new Runnable() {
            @Override
            public void run() {
                if (sheetHolder[0] == null || !sheetHolder[0].isShowing()) {
                    return;
                }
                bindDiag.run();
                AndroidUtilities.runOnUIThread(this, 750);
            }
        };

        ButtonWithCounterView reconnectBtn = MirrlyUiKit.createFlickerButton(activity, resourcesProvider, true);
        reconnectBtn.setText(LocaleController.getString(R.string.MirrlyMasqueRefreshAction), false);
        reconnectBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(reconnectBtn);
            particles.flingParticles(125f);
            if (!MasqueIdentityStore.hasIdentity(activity)) {
                if (sheetHolder[0] != null) {
                    sheetHolder[0].dismiss();
                }
                MirrlyMasqueSetupSheet.show(activity, this, false);
                return;
            }
            MasqueProxyController.reconnectAsync(activity, bindDiag);
            BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyMasqueReconnectedToast))
                    .show();
        });
        root.addView(reconnectBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView copyBtn = new ButtonWithCounterView(activity, resourcesProvider).setRound().setNeutral();
        copyBtn.setText(LocaleController.getString(R.string.MirrlyDiagCopyReport), false);
        copyBtn.setOnClickListener(v -> MirrlyUiKit.copyTextWithBulletin(
                this,
                MasqueProxyController.buildSafeDiagnosticsReport(activity),
                LocaleController.getString(R.string.MirrlyMasqueDiagReportCopied),
                sheetHolder[0],
                resourcesProvider
        ));
        root.addView(copyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 0));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(activity, false, resourcesProvider, root);
        sheetHolder[0] = sheet;

        bindDiag.run();
        sheet.setOnShowListener(d -> AndroidUtilities.runOnUIThread(tickAction, 750));
        sheet.setOnDismissListener(d -> AndroidUtilities.cancelRunOnUIThread(tickAction));
        showDialog(sheet);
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

    private String formatStatusValue() {
        MasqueNativeEngine.EngineStatus st = MasqueProxyController.getStatusSnapshot();
        if (st.isReady()) {
            return LocaleController.formatString(R.string.MirrlyMasqueDiagReady, st.socksPort);
        }
        if (MasqueIdentityStore.hasIdentity(getParentActivity())) {
            return LocaleController.getString(R.string.MirrlyMasqueDiagRegistered);
        }
        return LocaleController.getString(R.string.MirrlyMasqueDiagNotReady);
    }

    private static String formatShortTransport(@Nullable String transport) {
        if ("http2".equals(transport) || MirrlyConfig.MASQUE_TRANSPORT_HTTP2.equals(transport)) {
            return "HTTP/2";
        }
        if ("http3".equals(transport) || MirrlyConfig.MASQUE_TRANSPORT_HTTP3.equals(transport)) {
            return "HTTP/3";
        }
        return "Auto";
    }

    private static String formatTransportValue(String policy) {
        if (MirrlyConfig.MASQUE_TRANSPORT_HTTP3.equals(policy)) {
            return LocaleController.getString(R.string.MirrlyMasqueTransportH3);
        }
        if (MirrlyConfig.MASQUE_TRANSPORT_HTTP2.equals(policy)) {
            return LocaleController.getString(R.string.MirrlyMasqueTransportH2);
        }
        return LocaleController.getString(R.string.MirrlyMasqueTransportAuto);
    }

    private static String formatCongestionValue(String cc) {
        if (MirrlyConfig.MASQUE_CC_BBR.equals(cc)) {
            return LocaleController.getString(R.string.MirrlyMasqueCcBbr);
        }
        if (MirrlyConfig.MASQUE_CC_CUBIC.equals(cc)) {
            return LocaleController.getString(R.string.MirrlyMasqueCcCubic);
        }
        if (MirrlyConfig.MASQUE_CC_RENO.equals(cc)) {
            return LocaleController.getString(R.string.MirrlyMasqueCcReno);
        }
        return LocaleController.getString(R.string.MirrlyMasqueCcBbr3);
    }

    private static String formatIpPolicyValue(String ipPolicy) {
        if (MirrlyConfig.MASQUE_IP_PREFER_IPV4.equals(ipPolicy)) {
            return LocaleController.getString(R.string.MirrlyMasqueIpPreferV4);
        }
        if (MirrlyConfig.MASQUE_IP_PREFER_IPV6.equals(ipPolicy)) {
            return LocaleController.getString(R.string.MirrlyMasqueIpPreferV6);
        }
        if (MirrlyConfig.MASQUE_IP_IPV4_ONLY.equals(ipPolicy)) {
            return LocaleController.getString(R.string.MirrlyMasqueIpV4Only);
        }
        if (MirrlyConfig.MASQUE_IP_IPV6_ONLY.equals(ipPolicy)) {
            return LocaleController.getString(R.string.MirrlyMasqueIpV6Only);
        }
        return LocaleController.getString(R.string.MirrlyMasqueIpAuto);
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

    private void onAudioQualitySelected(int index) {
        MirrlyConfig.setCallAudioQuality(index);
        refreshHeroSubtitles(buildHeroSubtitles(), true);
    }

    private void onVideoQualitySelected(int index) {
        MirrlyConfig.setCallVideoQuality(index);
    }

    private void refreshListAndHero(boolean animated) {
        refreshHeroSubtitles(buildHeroSubtitles(), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.mirrlyMasqueStateChanged
                || id == NotificationCenter.proxySettingsChanged
                || id == NotificationCenter.mirrlyCallSettingsChanged) {
            refreshListAndHero(true);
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
            MirrlyUiKit.attachDisallowInterceptTouch(slideView);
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
            MirrlyUiKit.attachDisallowInterceptTouch(slideView);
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
