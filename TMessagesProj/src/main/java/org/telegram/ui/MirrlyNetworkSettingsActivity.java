package org.telegram.ui;

import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyEngineController;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;

/**
 * Network engine sub-screen featuring segmented transport selector,
 * icon-aligned TLS controls, per-DC Edge isolation, and clean navigation
 * to Calls Without VPN & Datacenter Status without duplicating controls
 * or exposing relay infrastructure.
 */
public class MirrlyNetworkSettingsActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_SEGMENT_TRANSPORT = 2;
    private static final int ID_DUAL_TRANSPORT = 25;
    private static final int ID_DUAL_TRANSPORT_SHADOW = 26;
    private static final int ID_TLS_ENABLED = 3;
    private static final int ID_TLS_SPLIT = 4;
    private static final int ID_TLS_SHADOW = 5;
    private static final int ID_SOFT_RECONNECT = 7;
    private static final int ID_OPEN_PROXY_LIST = 8;
    private static final int ID_OPEN_DATACENTER_STATUS = 9;
    private static final int ID_FLOWSEAL_PER_DC = 10;
    private static final int ID_FLOWSEAL_PER_DC_SHADOW = 11;
    private static final int ID_OPEN_MEDIA_RESCUE = 12;
    private static final int ID_OPEN_CALLS_SETTINGS = 21;
    private static final int ID_MINI_APPS_ENABLED = 24;
    private static final int ID_VOIP_SHADOW = 23;

    private boolean pollingStats = false;

    private final Runnable statsTicker = new Runnable() {
        @Override
        public void run() {
            if (!pollingStats) {
                return;
            }
            MirrlyUiKit.EngineSnapshot s = MirrlyUiKit.EngineSnapshot.capture();
            refreshHeroSubtitles(buildHeroSubtitles(s), true);
            org.telegram.messenger.AndroidUtilities.runOnUIThread(this, 1000);
        }
    };

    @Override
    public boolean onFragmentCreate() {
        MirrlyEngineController.ensureStarted();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        pollingStats = false;
        org.telegram.messenger.AndroidUtilities.cancelRunOnUIThread(statsTicker);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        pollingStats = true;
        org.telegram.messenger.AndroidUtilities.cancelRunOnUIThread(statsTicker);
        org.telegram.messenger.AndroidUtilities.runOnUIThread(statsTicker, 250);
    }

    @Override
    public void onPause() {
        super.onPause();
        pollingStats = false;
        org.telegram.messenger.AndroidUtilities.cancelRunOnUIThread(statsTicker);
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlySettingsNetworkTitle);
    }

    private CharSequence[] buildHeroSubtitles(MirrlyUiKit.EngineSnapshot snapshot) {
        String endpointOrStatus = snapshot.isLocalOnline()
                ? snapshot.getEndpointString() + " • " + LocaleController.formatShortDuration((int) Math.min(Integer.MAX_VALUE, snapshot.uptimeSecs))
                : snapshot.getEndpointString();
        return new CharSequence[]{
                endpointOrStatus,
                snapshot.getHeroEngineLine()
        };
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyUiKit.EngineSnapshot snapshot = MirrlyUiKit.EngineSnapshot.capture();

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_private,
                        false,
                        LocaleController.getString(R.string.MirrlySettingsNetworkTitle),
                        buildHeroSubtitles(snapshot),
                        snapshot.getHeroEngineLine()
                )
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNetworkModeHeader)));
        int selectedMode = MirrlyEngineController.isMtprotoPreferredOrSelected() ? 1 : 0;
        items.add(MirrlyUiKit.SegmentedCardCell.Factory.of(
                ID_SEGMENT_TRANSPORT,
                new MirrlyUiKit.SegmentedSpec(
                        R.drawable.mirrly_seg_socks5,
                        LocaleController.getString(R.string.MirrlyNetworkModeSocks5),
                        R.drawable.mirrly_seg_mtproto,
                        LocaleController.getString(R.string.MirrlyNetworkModeMtproto),
                        selectedMode,
                        this::handleTransportSelected
                )
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_DUAL_TRANSPORT,
                R.drawable.settings_power,
                LocaleController.getString(R.string.MirrlyNetworkDualTransportEnable),
                MirrlyConfig.dualTransportEnabled
        ));
        items.add(UItem.asShadow(
                ID_DUAL_TRANSPORT_SHADOW,
                LocaleController.getString(MirrlyConfig.dualTransportEnabled
                        ? R.string.MirrlyNetworkModeDualOnHint
                        : R.string.MirrlyNetworkModeDualOffHint)
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNetworkTlsHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TLS_ENABLED,
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyNetworkTlsEnable),
                MirrlyConfig.tlsEnabled
        ));
        if (MirrlyConfig.tlsEnabled) {
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_TLS_SPLIT,
                    R.drawable.msg_instant,
                    LocaleController.getString(R.string.MirrlyNetworkTlsSplit),
                    MirrlyConfig.tlsClientHelloSplit
            ));
        }
        items.add(UItem.asShadow(
                ID_TLS_SHADOW,
                LocaleController.getString(MirrlyConfig.tlsEnabled ? R.string.MirrlyNetworkTlsHintOn : R.string.MirrlyNetworkTlsHintOff)
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNetworkFlowsealPerDcHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_FLOWSEAL_PER_DC,
                R.drawable.msg_language,
                LocaleController.getString(R.string.MirrlyNetworkFlowsealPerDcEnable),
                MirrlyConfig.flowsealPerDcEnabled
        ));
        items.add(UItem.asShadow(
                ID_FLOWSEAL_PER_DC_SHADOW,
                LocaleController.getString(MirrlyConfig.flowsealPerDcEnabled
                        ? R.string.MirrlyNetworkFlowsealPerDcHintOn
                        : R.string.MirrlyNetworkFlowsealPerDcHintOff)
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNetworkVoipHeader)));
        items.add(UItem.asButton(
                ID_OPEN_CALLS_SETTINGS,
                R.drawable.msg_calls,
                LocaleController.getString(R.string.MirrlyCallsTitle),
                MirrlyCallsSettingsActivity.formatCompactMasqueSummary()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_MINI_APPS_ENABLED,
                R.drawable.msg_bots,
                LocaleController.getString(R.string.MirrlyCallsMiniAppsToggle),
                MirrlyConfig.isMiniAppsProxyEnabled()
        ));
        boolean anyBypass = MirrlyConfig.isVoipProxyEnabled() || MirrlyConfig.isMiniAppsProxyEnabled();
        items.add(UItem.asShadow(
                ID_VOIP_SHADOW,
                LocaleController.getString(anyBypass ? R.string.MirrlyMasqueRoutingHintOn : R.string.MirrlyCallsRoutingHintOff)
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyNetworkControlHeader)));
        items.add(UItem.asButton(
                ID_SOFT_RECONNECT,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyNetworkReconnect)
        ).accent());
        items.add(UItem.asButton(
                ID_OPEN_PROXY_LIST,
                R.drawable.msg_settings,
                LocaleController.getString(R.string.MirrlyNetworkProxyList)
        ));
        items.add(UItem.asButton(
                ID_OPEN_MEDIA_RESCUE,
                R.drawable.msg_media,
                LocaleController.getString(R.string.MirrlyMediaTitle),
                MirrlyMediaRescueActivity.getShortHubBadge()
        ));
        items.add(UItem.asButton(
                ID_OPEN_DATACENTER_STATUS,
                R.drawable.msg_stats,
                LocaleController.getString(R.string.MirrlyDatacenterStatusTitle)
        ));
    }

    private void handleTransportSelected(int index) {
        boolean useMtproto = index == 1;
        MirrlyEngineController.switchActiveTransport(useMtproto);
        refreshAll(true);
        BulletinFactory.of(this).createSimpleBulletin(
                R.raw.info,
                LocaleController.getString(useMtproto ? R.string.MirrlyNetworkMtprotoActivated : R.string.MirrlyNetworkSocks5Activated)
        ).show();
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_DUAL_TRANSPORT: {
                if (MirrlyConfig.dualTransportEnabled) {
                    MirrlyConfig.setDualTransportEnabled(false);
                    if (view instanceof TextCell) {
                        ((TextCell) view).setChecked(false);
                    }
                    refreshAll(true);
                    BulletinFactory.of(this).createSimpleBulletin(
                            R.raw.info,
                            LocaleController.getString(R.string.MirrlyNetworkDualOffToast)
                    ).show();
                } else {
                    MirrlyUiKit.confirmDangerAction(
                            this,
                            getResourceProvider(),
                            LocaleController.getString(R.string.MirrlyNetworkDualConfirmTitle),
                            LocaleController.getString(R.string.MirrlyNetworkDualConfirmMessage),
                            LocaleController.getString(R.string.MirrlyNetworkDualConfirmAction),
                            () -> {
                                MirrlyConfig.setDualTransportEnabled(true);
                                if (view instanceof TextCell) {
                                    ((TextCell) view).setChecked(true);
                                }
                                AndroidUtilities.vibrateCursor(view);
                                refreshAll(true);
                                BulletinFactory.of(this).createSimpleBulletin(
                                        R.raw.info,
                                        LocaleController.getString(R.string.MirrlyNetworkDualOnToast)
                                ).show();
                            }
                    );
                }
                break;
            }

            case ID_TLS_ENABLED: {
                boolean nextTls = !MirrlyConfig.tlsEnabled;
                MirrlyConfig.setTlsEnabled(nextTls);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(nextTls);
                }
                refreshAll(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(nextTls ? R.string.MirrlyNetworkTlsOnToast : R.string.MirrlyNetworkTlsOffToast)
                ).show();
                break;
            }

            case ID_TLS_SPLIT: {
                boolean nextSplit = !MirrlyConfig.tlsClientHelloSplit;
                MirrlyConfig.setTlsClientHelloSplit(nextSplit);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(nextSplit);
                }
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_FLOWSEAL_PER_DC: {
                boolean nextPerDc = !MirrlyConfig.flowsealPerDcEnabled;
                MirrlyConfig.setFlowsealPerDcEnabled(nextPerDc);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(nextPerDc);
                }
                refreshAll(true);
                refreshHeroSubtitles(buildHeroSubtitles(MirrlyUiKit.EngineSnapshot.capture()), true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(nextPerDc
                                ? R.string.MirrlyNetworkFlowsealPerDcOnToast
                                : R.string.MirrlyNetworkFlowsealPerDcOffToast)
                ).show();
                break;
            }

            case ID_OPEN_CALLS_SETTINGS: {
                presentFragment(new MirrlyCallsSettingsActivity());
                break;
            }

            case ID_MINI_APPS_ENABLED: {
                boolean nextMini = !MirrlyConfig.isMiniAppsProxyEnabled();
                MirrlyConfig.setMiniAppsProxyEnabled(nextMini);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(nextMini);
                }
                refreshAll(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.info,
                        LocaleController.getString(nextMini
                                ? R.string.MirrlyNetworkMiniAppsOnToast
                                : R.string.MirrlyNetworkMiniAppsOffToast)
                ).show();
                break;
            }

            case ID_SOFT_RECONNECT: {
                MirrlyEngineController.softReconnect();
                refreshHeroSubtitles(buildHeroSubtitles(MirrlyUiKit.EngineSnapshot.capture()), true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.ic_save_to_gallery,
                        LocaleController.getString(R.string.MirrlyNetworkReconnectedToast)
                ).show();
                break;
            }

            case ID_OPEN_PROXY_LIST:
                presentFragment(new ProxyListActivity());
                break;

            case ID_OPEN_MEDIA_RESCUE:
                presentFragment(new MirrlyMediaRescueActivity());
                break;

            case ID_OPEN_DATACENTER_STATUS:
                presentFragment(new MirrlyDatacenterActivity());
                break;
        }
    }

    private void refreshAll(boolean animated) {
        refreshHeroSubtitles(buildHeroSubtitles(MirrlyUiKit.EngineSnapshot.capture()), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.proxySettingsChanged || id == NotificationCenter.mirrlyCallSettingsChanged) {
            refreshAll(true);
        } else if (id == NotificationCenter.didSetNewTheme && listView != null && listView.adapter != null) {
            refreshHeroSubtitles(buildHeroSubtitles(MirrlyUiKit.EngineSnapshot.capture()), false);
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
}
