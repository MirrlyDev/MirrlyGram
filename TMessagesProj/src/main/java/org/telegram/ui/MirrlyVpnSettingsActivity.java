package org.telegram.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.masque.MasqueIdentityStore;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;
import org.telegram.messenger.mirrly.voip.MiniAppsProxyController;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;

/**
 * Built-in MASQUE VPN settings screen for calls and Mini Apps, decoupled from VoIP voice quality.
 */
public class MirrlyVpnSettingsActivity extends MirrlyBaseSettingsFragment
        implements NotificationCenter.NotificationCenterDelegate {

    private static final int MENU_MORE = 1;

    private static final int ID_HERO = 1;
    private static final int ID_MINIAPPS_TOGGLE = 11;
    private static final int ID_MASQUE_ALWAYS_ACTIVE = 12;
    private static final int ID_MASQUE_AUTO_RECONNECT_NET = 17;
    private static final int ID_MASQUE_TRANSPORT = 13;
    private static final int ID_MASQUE_RECONNECT = 14;
    private static final int ID_ROUTING_SHADOW = 15;
    private static final int ID_MASQUE_ADVANCED_TOGGLE = 16;

    private static final int ID_MASQUE_PREWARM_TOGGLE = 20;
    private static final int ID_MASQUE_IDLE_GRACE = 21;
    private static final int ID_MASQUE_FINGERPRINT = 22;
    private static final int ID_MASQUE_CC = 23;
    private static final int ID_MASQUE_IP_POLICY = 24;
    private static final int ID_MASQUE_MTU = 25;
    private static final int ID_MASQUE_SNI = 26;
    private static final int ID_MASQUE_PORTS = 27;
    private static final int ID_MASQUE_DIAG = 28;
    private static final int ID_MASQUE_REREGISTER = 29;
    private static final int ID_PARAMS_SHADOW = 30;
    private static final int ID_OPEN_CALLS_VOICE = 31;
    private static final int ID_CALLS_LINK_SHADOW = 32;

    private ActionBarMenuItem moreMenuItem;
    private boolean advancedExpanded = false;
    private boolean livePollingActive = false;
    private String lastLiveSignature = "";

    private final Runnable livePollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!livePollingActive || finishing) {
                return;
            }
            String sig = buildLiveTelemetrySignature();
            if (!sig.equals(lastLiveSignature)) {
                lastLiveSignature = sig;
                refreshList(true);
            }
            AndroidUtilities.runOnUIThread(this, 1000);
        }
    };

    @NonNull
    public static String getShortHubBadge() {
        MirrlyConfig.load();
        if (MirrlyConfig.isMasqueBypassedBySystemVpn()) {
            return LocaleController.getString(R.string.MirrlyCallsTagVpn);
        }
        if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
            return LocaleController.getString(R.string.MirrlyCallsTagOff);
        }
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        if (st.isReady()) {
            String transport = formatTransportShort(st.transport);
            return LocaleController.formatString(R.string.MirrlyCallsHubActiveBadge, transport, ":" + st.socksPort);
        }
        if (MasqueProxyController.isRegistering()) {
            return MasqueProxyController.getRegistrationPercent() + "%";
        }
        String transport = formatTransportShort(MirrlyConfig.getMasqueTransportPolicy());
        return LocaleController.formatString(R.string.MirrlyCallsHubActiveBadge, transport, "MASQUE");
    }

    @NonNull
    public static String formatCompactMasqueSummary() {
        MirrlyConfig.load();
        if (MirrlyConfig.isMasqueBypassedBySystemVpn()) {
            return LocaleController.getString(R.string.MirrlyCallsBypassedByVpnSub);
        }
        boolean calls = MirrlyConfig.isVoipProxyEnabled();
        boolean miniApps = MirrlyConfig.isMiniAppsProxyEnabled();
        if (!calls && !miniApps) {
            return LocaleController.getString(R.string.MirrlyCallsTagOff);
        }
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        if (st.isReady()) {
            String transport = formatTransportShort(st.transport);
            return LocaleController.formatString(R.string.MirrlyMasqueHeroActiveFormat, transport, st.socksPort);
        }
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null && !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
            return LocaleController.getString(R.string.MirrlyMasqueDiagNotReady);
        }
        return formatTransportShort(MirrlyConfig.getMasqueTransportPolicy())
                + " • " + (MirrlyConfig.isMasqueChromeFingerprint() ? "Chrome" : "Native")
                + " • " + formatCongestionShort(MirrlyConfig.getMasqueCongestionControl());
    }

    @NonNull
    public static String formatNetworkRowStatusBadge() {
        MirrlyConfig.load();
        if (MirrlyConfig.isMasqueBypassedBySystemVpn()) {
            return LocaleController.getString(R.string.MirrlyCallsTagVpn);
        }
        boolean calls = MirrlyConfig.isVoipProxyEnabled();
        boolean miniApps = MirrlyConfig.isMiniAppsProxyEnabled();
        if (!calls && !miniApps) {
            return LocaleController.getString(R.string.MirrlyCallsTagOff);
        }
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        if (st.isReady()) {
            return LocaleController.getString(R.string.MirrlyPowerStateActive);
        }
        Context ctx = ApplicationLoader.applicationContext;
        if (ctx != null && !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
            return LocaleController.getString(R.string.MirrlyMasqueDiagNotReady);
        }
        return LocaleController.getString(R.string.MirrlyMasqueDiagRegistered);
    }

    @Nullable
    public static String formatNetworkRowSubtext() {
        MirrlyConfig.load();
        if (MirrlyConfig.isMasqueBypassedBySystemVpn()) {
            return LocaleController.getString(R.string.MirrlyCallsBypassedByVpnSub);
        }
        if (!MirrlyConfig.isVoipProxyEnabled() && !MirrlyConfig.isMiniAppsProxyEnabled()) {
            return null;
        }
        return formatCompactMasqueSummary();
    }

    @Override
    public boolean onFragmentCreate() {
        MirrlyConfig.load();
        MasqueProxyController.warmupIdentityAsync(ApplicationLoader.applicationContext);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        livePollingActive = false;
        AndroidUtilities.cancelRunOnUIThread(livePollRunnable);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyMasqueStateChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyCallSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        livePollingActive = true;
        lastLiveSignature = buildLiveTelemetrySignature();
        AndroidUtilities.cancelRunOnUIThread(livePollRunnable);
        AndroidUtilities.runOnUIThread(livePollRunnable, 900);
        refreshList(false);
    }

    @Override
    public void onPause() {
        super.onPause();
        livePollingActive = false;
        AndroidUtilities.cancelRunOnUIThread(livePollRunnable);
    }

    @Override
    protected void setupMenu(SimpleActionBarMenu menu) {
        moreMenuItem = menu.addItem(MENU_MORE, R.drawable.ic_ab_other, getResourceProvider());
    }

    @Override
    protected void onMenuItemClick(int id) {
        if (id == MENU_MORE) {
            showOverflowMenu();
        }
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyVpnTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        Context ctx = getParentActivity() != null ? getParentActivity() : ApplicationLoader.applicationContext;
        boolean vpnBypass = MirrlyConfig.isMasqueBypassedBySystemVpn();
        boolean miniAppsEnabled = MirrlyConfig.isMiniAppsProxyEnabled();
        boolean hasId = ctx != null && MasqueIdentityStore.hasIdentityNonBlocking(ctx);
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();

        CharSequence[] subtitles = buildHeroSubtitles(vpnBypass, hasId, st);
        String heroPill = vpnBypass
                ? LocaleController.getString(R.string.MirrlyCallsTagVpn)
                : ("MASQUE · " + getTransportShortBadge(MirrlyConfig.getMasqueTransportPolicy()));
        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_streaming,
                        false,
                        LocaleController.getString(R.string.MirrlyVpnTitle),
                        subtitles,
                        heroPill
                )
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyMasqueRoutingHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_MINIAPPS_TOGGLE,
                R.drawable.msg_bots,
                LocaleController.getString(R.string.MirrlyCallsMiniAppsToggle),
                miniAppsEnabled
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_MASQUE_ALWAYS_ACTIVE,
                R.drawable.msg_speed,
                LocaleController.getString(R.string.MirrlyMasqueAlwaysActiveToggle),
                MirrlyConfig.isMasqueAlwaysActive()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_MASQUE_AUTO_RECONNECT_NET,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyMasqueAutoReconnectNetToggle),
                MirrlyConfig.isMasqueAutoReconnectNetwork()
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_MASQUE_TRANSPORT,
                R.drawable.mirrly_settings_engine,
                LocaleController.getString(R.string.MirrlyMasqueTransportRow),
                getTransportShortBadge(MirrlyConfig.getMasqueTransportPolicy())
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_MASQUE_RECONNECT,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyMasqueRefreshAction),
                null
        ).accent());
        items.add(UItem.asShadow(
                ID_ROUTING_SHADOW,
                LocaleController.getString(vpnBypass ? R.string.MirrlyCallsRoutingHintVpn : R.string.MirrlyMasqueRoutingHintOn)
        ));

        String diagValue;
        String diagSub = null;
        if (st.isReady()) {
            diagValue = LocaleController.getString(R.string.MirrlyPowerStateActive);
            diagSub = LocaleController.formatString(R.string.MirrlyMasqueHeroActiveFormat, formatTransportShort(st.transport), st.socksPort);
        } else if (hasId) {
            diagValue = LocaleController.getString(R.string.MirrlyMasqueDiagRegistered);
        } else {
            diagValue = LocaleController.getString(R.string.MirrlyMasqueDiagNotReady);
        }
        String collapsedBadge = formatAdvancedBadge(st, hasId);
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_MASQUE_ADVANCED_TOGGLE,
                R.drawable.msg_settings,
                LocaleController.getString(R.string.MirrlyMasqueAdvancedRow),
                collapsedBadge
        ));
        if (advancedExpanded) {
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_MASQUE_PREWARM_TOGGLE,
                    R.drawable.msg_speed_fast,
                    LocaleController.getString(R.string.MirrlyMasquePrewarmToggle),
                    MirrlyConfig.isMasquePrewarmOnCall()
            ));
            int grace = MirrlyConfig.getMasqueIdleGraceSeconds();
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_MASQUE_IDLE_GRACE,
                    LocaleController.getString(R.string.MirrlyMasqueIdleGraceRow),
                    grace <= 0
                            ? LocaleController.getString(R.string.MirrlyMasqueIdleGraceImmediate)
                            : LocaleController.formatString(R.string.MirrlyMasqueIdleGraceFormat, grace)
            ));
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_MASQUE_FINGERPRINT,
                    LocaleController.getString(R.string.MirrlyMasqueFingerprintToggle),
                    MirrlyConfig.isMasqueChromeFingerprint()
            ));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_MASQUE_CC,
                    LocaleController.getString(R.string.MirrlyMasqueCcRow),
                    getCongestionLabel(MirrlyConfig.getMasqueCongestionControl())
            ));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_MASQUE_IP_POLICY,
                    LocaleController.getString(R.string.MirrlyMasqueIpPolicyRow),
                    getIpPolicyLabel(MirrlyConfig.getMasqueIpPolicy())
            ));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_MASQUE_MTU,
                    LocaleController.getString(R.string.MirrlyMasqueMtuRow),
                    LocaleController.formatString(R.string.MirrlyMasqueMtuFormat, MirrlyConfig.getMasqueMtu())
            ));
            String customSni = MirrlyConfig.getMasqueCustomSni();
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_MASQUE_SNI,
                    LocaleController.getString(R.string.MirrlyMasqueCustomSniRow),
                    TextUtils.isEmpty(customSni)
                            ? LocaleController.getString(R.string.MirrlyMasqueCustomSniDefault)
                            : customSni
            ));
            int sPort = MirrlyConfig.getMasqueSocksPort();
            int hPort = MirrlyConfig.getMasqueHttpPort();
            String portsLabel;
            if (sPort <= 0 && hPort <= 0) {
                if (st.isReady() && st.socksPort > 0) {
                    String activeHttp = st.httpPort > 0 ? String.valueOf(st.httpPort) : "auto";
                    portsLabel = LocaleController.getString(R.string.MirrlyMasquePortsAuto)
                            + " (" + LocaleController.formatString(
                            R.string.MirrlyMasquePortsFormat,
                            String.valueOf(st.socksPort),
                            activeHttp
                    ) + ")";
                } else {
                    portsLabel = LocaleController.getString(R.string.MirrlyMasquePortsAuto);
                }
            } else {
                String sText = sPort > 0
                        ? String.valueOf(sPort)
                        : (st.isReady() && st.socksPort > 0 ? String.valueOf(st.socksPort) : "auto");
                String hText = hPort > 0
                        ? String.valueOf(hPort)
                        : (st.isReady() && st.httpPort > 0 ? String.valueOf(st.httpPort) : "auto");
                portsLabel = LocaleController.formatString(R.string.MirrlyMasquePortsFormat, sText, hText);
            }
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_MASQUE_PORTS,
                    LocaleController.getString(R.string.MirrlyMasquePortsRow),
                    portsLabel
            ));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_MASQUE_DIAG,
                    R.drawable.msg_info,
                    LocaleController.getString(R.string.MirrlyMasqueDiagRow),
                    diagValue,
                    diagSub
            ));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_MASQUE_REREGISTER,
                    LocaleController.getString(hasId ? R.string.MirrlyMasqueReregisterRow : R.string.MirrlyMasqueSetupActionRow),
                    null
            ));
        }
        items.add(UItem.asShadow(ID_PARAMS_SHADOW, LocaleController.getString(R.string.MirrlyMasqueParamsHint)));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_OPEN_CALLS_VOICE,
                R.drawable.settings_calls,
                LocaleController.getString(R.string.MirrlyVpnOpenCallsLink),
                "Opus " + MirrlyConfig.getCallAudioBitrateKbps() + "k",
                LocaleController.getString(R.string.MirrlyVpnOpenCallsLinkSub)
        ).accent());
        items.add(UItem.asShadow(ID_CALLS_LINK_SHADOW, null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        Context ctx = getParentActivity() != null ? getParentActivity() : ApplicationLoader.applicationContext;
        switch (item.id) {
            case ID_HERO:
                if (ctx != null && !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                } else {
                    MirrlyCallsSheets.showMasqueDiagnosticsSheet(this, getResourceProvider(), () -> refreshList(true));
                }
                break;

            case ID_MINIAPPS_TOGGLE: {
                boolean next = !MirrlyConfig.isMiniAppsProxyEnabled();
                MirrlyConfig.setMiniAppsProxyEnabled(next);
                if (next && ctx != null && !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                }
                refreshList(true);
                break;
            }

            case ID_MASQUE_ALWAYS_ACTIVE: {
                boolean next = !MirrlyConfig.isMasqueAlwaysActive();
                MirrlyConfig.setMasqueAlwaysActive(next);
                if (next && ctx != null && !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                }
                refreshList(true);
                break;
            }

            case ID_MASQUE_AUTO_RECONNECT_NET:
                MirrlyConfig.setMasqueAutoReconnectNetwork(!MirrlyConfig.isMasqueAutoReconnectNetwork());
                refreshList(true);
                break;

            case ID_MASQUE_TRANSPORT:
                showTransportMenu(view);
                break;

            case ID_MASQUE_RECONNECT:
                triggerMasqueReconnect();
                break;

            case ID_MASQUE_ADVANCED_TOGGLE:
                advancedExpanded = !advancedExpanded;
                refreshList(true);
                break;

            case ID_MASQUE_PREWARM_TOGGLE:
                MirrlyConfig.setMasquePrewarmOnCall(!MirrlyConfig.isMasquePrewarmOnCall());
                refreshList(true);
                break;

            case ID_MASQUE_IDLE_GRACE:
                MirrlyCallsSheets.showIdleGraceSheet(this, getResourceProvider(), () -> refreshList(true));
                break;

            case ID_MASQUE_FINGERPRINT:
                MirrlyConfig.setMasqueChromeFingerprint(!MirrlyConfig.isMasqueChromeFingerprint());
                refreshList(true);
                break;

            case ID_MASQUE_CC:
                showCongestionMenu(view);
                break;

            case ID_MASQUE_IP_POLICY:
                showIpPolicyMenu(view);
                break;

            case ID_MASQUE_MTU:
                MirrlyCallsSheets.showMtuSliderSheet(this, getResourceProvider(), () -> refreshList(true));
                break;

            case ID_MASQUE_SNI:
                MirrlyCallsSheets.showCustomSniSheet(this, getResourceProvider(), () -> refreshList(true));
                break;

            case ID_MASQUE_PORTS:
                MirrlyCallsSheets.showLocalPortsSheet(this, getResourceProvider(), () -> refreshList(true));
                break;

            case ID_MASQUE_DIAG:
                if (ctx != null && !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                } else {
                    MirrlyCallsSheets.showMasqueDiagnosticsSheet(this, getResourceProvider(), () -> refreshList(true));
                }
                break;

            case ID_MASQUE_REREGISTER:
                if (ctx != null && !MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
                    MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
                } else {
                    MirrlyUiKit.confirmDangerAction(
                            this,
                            getResourceProvider(),
                            LocaleController.getString(R.string.MirrlyMasqueReregisterConfirmTitle),
                            LocaleController.getString(R.string.MirrlyMasqueReregisterConfirmMsg),
                            LocaleController.getString(R.string.MirrlyMasqueReregisterConfirmBtn),
                            () -> MirrlyMasqueSetupSheet.show(getParentActivity(), this, true)
                    );
                }
                break;

            case ID_OPEN_CALLS_VOICE:
                presentFragment(new MirrlyCallsSettingsActivity());
                break;
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item != null && item.id == ID_HERO) {
            showOverflowMenu();
            return true;
        }
        return false;
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didSetNewTheme && listView != null && listView.adapter != null) {
            listView.adapter.updateWithoutNotify();
            for (int i = 0; i < listView.getChildCount(); i++) {
                View child = listView.getChildAt(i);
                if (child instanceof Theme.Colorable) {
                    ((Theme.Colorable) child).updateColors();
                }
            }
            listView.invalidate();
            return;
        }
        if (id == NotificationCenter.mirrlyMasqueStateChanged
                || id == NotificationCenter.mirrlyCallSettingsChanged
                || id == NotificationCenter.proxySettingsChanged) {
            lastLiveSignature = buildLiveTelemetrySignature();
            refreshList(true);
        }
    }

    private void refreshList(boolean animated) {
        Context ctx = getParentActivity() != null ? getParentActivity() : ApplicationLoader.applicationContext;
        boolean vpnBypass = MirrlyConfig.isMasqueBypassedBySystemVpn();
        boolean hasId = ctx != null && MasqueIdentityStore.hasIdentityNonBlocking(ctx);
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        refreshHeroSubtitles(buildHeroSubtitles(vpnBypass, hasId, st), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    @NonNull
    private String buildLiveTelemetrySignature() {
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        return st.phase + "|" + st.transport + "|" + st.socksPort + "|" + st.httpPort
                + "|" + (MasqueProxyController.isRegistering() ? MasqueProxyController.getRegistrationPercent() : -1)
                + "|" + MiniAppsProxyController.isMiniAppsProxyActive()
                + "|" + MirrlyConfig.isMasqueBypassedBySystemVpn()
                + "|" + MirrlyConfig.isMasqueAlwaysActive()
                + "|" + MirrlyConfig.isMasqueAutoReconnectNetwork()
                + "|" + MirrlyConfig.isMasquePrewarmOnCall();
    }

    private void showOverflowMenu() {
        View anchor = moreMenuItem != null ? moreMenuItem : simpleActionBar;
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        options.add(R.drawable.msg_retry, LocaleController.getString(R.string.MirrlyMasqueRefreshAction), this::triggerMasqueReconnect);
        options.add(R.drawable.msg_info, LocaleController.getString(R.string.MirrlyMasqueDiagRow), () ->
                MirrlyCallsSheets.showMasqueDiagnosticsSheet(this, getResourceProvider(), () -> refreshList(true)));
        options.add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyDiagCopyReport), () -> {
            Context ctx = getParentActivity() != null ? getParentActivity() : ApplicationLoader.applicationContext;
            MirrlyUiKit.copyTextWithBulletin(
                    this,
                    MasqueProxyController.buildSafeDiagnosticsReport(ctx),
                    LocaleController.getString(R.string.MirrlyMasqueDiagReportCopied),
                    null,
                    getResourceProvider()
            );
        });
        options.setBlur(true);
        options.show();
    }

    private void triggerMasqueReconnect() {
        Context ctx = getParentActivity() != null ? getParentActivity() : ApplicationLoader.applicationContext;
        if (!MasqueIdentityStore.hasIdentityNonBlocking(ctx)) {
            MirrlyMasqueSetupSheet.show(getParentActivity(), this, false);
            return;
        }
        MasqueProxyController.reconnectAsync(ctx, () -> refreshList(true));
        BulletinFactory.of(this)
                .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyMasqueReconnectedToast))
                .show();
    }

    private void showTransportMenu(@Nullable View anchor) {
        if (anchor == null) return;
        String current = MirrlyConfig.getMasqueTransportPolicy();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        final String[] values = {
                MirrlyConfig.MASQUE_TRANSPORT_AUTO,
                MirrlyConfig.MASQUE_TRANSPORT_WIREGUARD,
                MirrlyConfig.MASQUE_TRANSPORT_HTTP3,
                MirrlyConfig.MASQUE_TRANSPORT_HTTP2
        };
        for (String val : values) {
            options.addChecked(val.equals(current), getTransportLabel(val), () -> {
                MirrlyConfig.setMasqueTransportPolicy(val);
                refreshList(true);
            });
        }
        options.show();
    }

    private void showCongestionMenu(@Nullable View anchor) {
        if (anchor == null) return;
        String current = MirrlyConfig.getMasqueCongestionControl();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        final String[] values = {
                MirrlyConfig.MASQUE_CC_CUBIC,
                MirrlyConfig.MASQUE_CC_BBR3,
                MirrlyConfig.MASQUE_CC_BBR,
                MirrlyConfig.MASQUE_CC_RENO
        };
        for (String val : values) {
            options.addChecked(val.equals(current), getCongestionLabel(val), () -> {
                MirrlyConfig.setMasqueCongestionControl(val);
                refreshList(true);
            });
        }
        options.show();
    }

    private void showIpPolicyMenu(@Nullable View anchor) {
        if (anchor == null) return;
        String current = MirrlyConfig.getMasqueIpPolicy();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        final String[] values = {
                MirrlyConfig.MASQUE_IP_AUTO,
                MirrlyConfig.MASQUE_IP_PREFER_IPV4,
                MirrlyConfig.MASQUE_IP_PREFER_IPV6,
                MirrlyConfig.MASQUE_IP_IPV4_ONLY,
                MirrlyConfig.MASQUE_IP_IPV6_ONLY
        };
        for (String val : values) {
            options.addChecked(val.equals(current), getIpPolicyLabel(val), () -> {
                MirrlyConfig.setMasqueIpPolicy(val);
                refreshList(true);
            });
        }
        options.show();
    }

    @NonNull
    private CharSequence[] buildHeroSubtitles(
            boolean vpnBypass,
            boolean hasId,
            @NonNull MasqueNativeEngine.EngineStatus st
    ) {
        if (vpnBypass) {
            return new CharSequence[]{
                    LocaleController.getString(R.string.MirrlyCallsBypassedByVpnSub),
                    LocaleController.getString(R.string.MirrlyCallsHeroSubVpn)
            };
        }
        String cc = formatCongestionShort(MirrlyConfig.getMasqueCongestionControl());
        if (st.isReady()) {
            String transport = formatTransportShort(st.transport);
            return new CharSequence[]{
                    LocaleController.formatString(R.string.MirrlyMasqueHeroActiveFormat, transport, st.socksPort),
                    "MASQUE · " + cc + " · MTU " + MirrlyConfig.getMasqueMtu()
            };
        }
        if (MasqueProxyController.isRegistering()) {
            return new CharSequence[]{
                    LocaleController.formatString(R.string.MirrlyMasqueHeroRegistering, MasqueProxyController.getRegistrationPercent()),
                    "MASQUE · " + formatTransportShort(MirrlyConfig.getMasqueTransportPolicy())
            };
        }
        if (!hasId) {
            return new CharSequence[]{
                    LocaleController.getString(R.string.MirrlyMasqueHeroUnregistered),
                    LocaleController.getString(R.string.MirrlyVpnHeroSubOff)
            };
        }
        String transport = formatTransportShort(MirrlyConfig.getMasqueTransportPolicy());
        return new CharSequence[]{
                LocaleController.formatString(R.string.MirrlyVpnHeroSubReadyFormat, transport, cc),
                "MASQUE · MTU " + MirrlyConfig.getMasqueMtu()
        };
    }

    @NonNull
    private static String formatAdvancedBadge(@NonNull MasqueNativeEngine.EngineStatus st, boolean hasId) {
        if (st.isReady() && st.socksPort > 0) {
            return formatTransportShort(st.transport) + " · :" + st.socksPort;
        }
        if (hasId) {
            return getTransportShortBadge(MirrlyConfig.getMasqueTransportPolicy()) + " · " + MirrlyConfig.getMasqueMtu();
        }
        return LocaleController.getString(R.string.MirrlyMasqueDiagNotReady);
    }

    @NonNull
    private static String getTransportLabel(String value) {
        if (MirrlyConfig.MASQUE_TRANSPORT_WIREGUARD.equals(value)) {
            return "WireGuard WARP";
        }
        if (MirrlyConfig.MASQUE_TRANSPORT_HTTP3.equals(value)) {
            return LocaleController.getString(R.string.MirrlyMasqueTransportH3);
        }
        if (MirrlyConfig.MASQUE_TRANSPORT_HTTP2.equals(value)) {
            return LocaleController.getString(R.string.MirrlyMasqueTransportH2);
        }
        return LocaleController.getString(R.string.MirrlyMasqueTransportAuto);
    }

    @NonNull
    private static String getTransportShortBadge(String value) {
        if (MirrlyConfig.MASQUE_TRANSPORT_WIREGUARD.equals(value)) {
            return "WireGuard";
        }
        if (MirrlyConfig.MASQUE_TRANSPORT_HTTP3.equals(value)) {
            return "HTTP/3";
        }
        if (MirrlyConfig.MASQUE_TRANSPORT_HTTP2.equals(value)) {
            return "HTTP/2";
        }
        return LocaleController.getString(R.string.MirrlyMasquePortsAuto);
    }

    @NonNull
    private static String formatTransportShort(@Nullable String value) {
        if (MirrlyConfig.MASQUE_TRANSPORT_WIREGUARD.equalsIgnoreCase(value) || "wg".equalsIgnoreCase(value)) {
            return "WG";
        }
        if (MirrlyConfig.MASQUE_TRANSPORT_HTTP3.equalsIgnoreCase(value) || "h3".equalsIgnoreCase(value)) {
            return "H3";
        }
        if (MirrlyConfig.MASQUE_TRANSPORT_HTTP2.equalsIgnoreCase(value) || "h2".equalsIgnoreCase(value)) {
            return "H2";
        }
        return "WG/H3";
    }

    @NonNull
    private static String getCongestionLabel(String cc) {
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

    @NonNull
    private static String formatCongestionShort(String cc) {
        if (MirrlyConfig.MASQUE_CC_BBR.equals(cc)) return "BBR";
        if (MirrlyConfig.MASQUE_CC_CUBIC.equals(cc)) return "CUBIC";
        if (MirrlyConfig.MASQUE_CC_RENO.equals(cc)) return "Reno";
        return "BBRv3";
    }

    @NonNull
    private static String getIpPolicyLabel(String policy) {
        if (MirrlyConfig.MASQUE_IP_PREFER_IPV4.equals(policy)) {
            return LocaleController.getString(R.string.MirrlyMasqueIpPreferV4);
        }
        if (MirrlyConfig.MASQUE_IP_PREFER_IPV6.equals(policy)) {
            return LocaleController.getString(R.string.MirrlyMasqueIpPreferV6);
        }
        if (MirrlyConfig.MASQUE_IP_IPV4_ONLY.equals(policy)) {
            return LocaleController.getString(R.string.MirrlyMasqueIpV4Only);
        }
        if (MirrlyConfig.MASQUE_IP_IPV6_ONLY.equals(policy)) {
            return LocaleController.getString(R.string.MirrlyMasqueIpV6Only);
        }
        return LocaleController.getString(R.string.MirrlyMasqueIpAuto);
    }
}
