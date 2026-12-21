package org.telegram.ui;

import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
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
 * Dedicated Media Rescue settings sub-screen grouping anti-block recovery options
 * strictly by uplink target: Flowseal CDN + Cloudflare Worker, Flowseal CDN only,
 * and Cloudflare Worker only. All options default to off so unaffected users
 * retain standard routing.
 */
public class MirrlyMediaRescueActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;

    // 1. Flowseal CDN + Cloudflare Worker
    private static final int ID_TLS_SPLIT_ALL = 10;
    private static final int ID_HTTP_FALLBACK = 11;
    private static final int ID_SAFE_SOCKS5 = 12;

    // 2. Flowseal CDN only
    private static final int ID_CDN_STRIPE = 20;

    // 3. Cloudflare Worker only (DC2/DC4 media gateway)
    private static final int ID_GW_DEFAULT = 30;
    private static final int ID_GW_220 = 31;
    private static final int ID_GW_PASSTHROUGH = 32;

    // 4. Management
    private static final int ID_SOFT_RECONNECT = 40;
    private static final int ID_RESET_DEFAULTS = 41;

    private float shakeShiftDp = -4f;
    private boolean suppressSelfProxyUpdate = false;

    public static String getShortHubBadge() {
        int active = MirrlyConfig.getActiveMediaRescueCount();
        return active > 0 ? String.valueOf(active) : "";
    }

    @Override
    public boolean onFragmentCreate() {
        MirrlyEngineController.ensureStarted();
        MirrlyConfig.load();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxySettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        super.onFragmentDestroy();
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyMediaTitle);
    }

    private String formatActiveStatusLine() {
        int active = MirrlyConfig.getActiveMediaRescueCount();
        if (active <= 0) {
            return LocaleController.getString(R.string.MirrlyMediaHeroPillDefault);
        }
        return LocaleController.formatPluralString("MirrlyMediaActiveCount", active);
    }

    private CharSequence[] buildHeroSubtitles(MirrlyUiKit.EngineSnapshot snapshot) {
        return new CharSequence[]{
                formatActiveStatusLine(),
                snapshot.getHeroEngineLine()
        };
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();
        MirrlyUiKit.EngineSnapshot snapshot = MirrlyUiKit.EngineSnapshot.capture();

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_gallery,
                        false,
                        LocaleController.getString(R.string.MirrlyMediaTitle),
                        buildHeroSubtitles(snapshot),
                        formatActiveStatusLine()
                )
        ));

        // Section 1: Flowseal CDN + Cloudflare Worker
        boolean manualUnlocked = !MirrlyConfig.isAutoPilotActive();
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyMediaGroupBothHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_TLS_SPLIT_ALL,
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyMediaTlsSplitAll),
                MirrlyConfig.tlsSplitAllDomains
        ).setEnabled(manualUnlocked));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_HTTP_FALLBACK,
                R.drawable.menu_instant_view,
                LocaleController.getString(R.string.MirrlyMediaHttpFallback),
                MirrlyConfig.wsHttpFallback
        ).setEnabled(manualUnlocked));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_SAFE_SOCKS5,
                R.drawable.msg_download,
                LocaleController.getString(R.string.MirrlyMediaSafeSocks5),
                MirrlyConfig.socks5SafeMediaHandshake
        ).setEnabled(manualUnlocked));
        items.add(UItem.asShadow(manualUnlocked
                ? LocaleController.getString(R.string.MirrlyMediaGroupBothHint)
                : LocaleController.getString(R.string.MirrlyAutoPilotManualLockedHint)));

        // Section 2: Flowseal CDN only
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyMediaGroupCdnHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CDN_STRIPE,
                R.drawable.msg_language,
                LocaleController.getString(R.string.MirrlyMediaCdnStripe),
                MirrlyConfig.mediaCdnStripe
        ).setEnabled(manualUnlocked));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyMediaGroupCdnHint)));

        // Section 3: Cloudflare Worker only
        int gwMode = MirrlyConfig.normalizeMediaGatewayMode(MirrlyConfig.mediaGatewayMode);
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyMediaGroupWorkerHeader)));
        items.add(UItem.asRadio(
                ID_GW_DEFAULT,
                LocaleController.getString(R.string.MirrlyMediaGatewayDefault)
        ).setChecked(gwMode == MirrlyConfig.MEDIA_GATEWAY_DEFAULT).setEnabled(manualUnlocked));
        items.add(UItem.asRadio(
                ID_GW_220,
                LocaleController.getString(R.string.MirrlyMediaGateway220)
        ).setChecked(gwMode == MirrlyConfig.MEDIA_GATEWAY_FLOWSEAL_220).setEnabled(manualUnlocked));
        items.add(UItem.asRadio(
                ID_GW_PASSTHROUGH,
                LocaleController.getString(R.string.MirrlyMediaGatewayPassthrough)
        ).setChecked(gwMode == MirrlyConfig.MEDIA_GATEWAY_PASSTHROUGH).setEnabled(manualUnlocked));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyMediaGroupWorkerHint)));

        // Section 4: Management
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyMediaControlHeader)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_SOFT_RECONNECT,
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyNetworkReconnect),
                null
        ).accent());
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_RESET_DEFAULTS,
                R.drawable.msg_reset,
                LocaleController.getString(R.string.MirrlyMediaResetDefaults),
                null
        ).red());
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyMediaControlHint)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (MirrlyConfig.isAutoPilotActive() && (item.id == ID_TLS_SPLIT_ALL || item.id == ID_HTTP_FALLBACK
                || item.id == ID_SAFE_SOCKS5 || item.id == ID_CDN_STRIPE
                || item.id == ID_GW_DEFAULT || item.id == ID_GW_220 || item.id == ID_GW_PASSTHROUGH)) {
            BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.info,
                    LocaleController.getString(R.string.MirrlyAutoPilotManualLockedToast)
            ).show();
            return;
        }
        switch (item.id) {
            case ID_TLS_SPLIT_ALL: {
                boolean next = !MirrlyConfig.tlsSplitAllDomains;
                suppressSelfProxyUpdate = true;
                MirrlyConfig.setTlsSplitAllDomains(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                syncAfterToggle();
                break;
            }

            case ID_HTTP_FALLBACK: {
                boolean next = !MirrlyConfig.wsHttpFallback;
                suppressSelfProxyUpdate = true;
                MirrlyConfig.setWsHttpFallback(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                syncAfterToggle();
                break;
            }

            case ID_SAFE_SOCKS5: {
                boolean next = !MirrlyConfig.socks5SafeMediaHandshake;
                suppressSelfProxyUpdate = true;
                MirrlyConfig.setSocks5SafeMediaHandshake(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                syncAfterToggle();
                break;
            }

            case ID_CDN_STRIPE: {
                boolean next = !MirrlyConfig.mediaCdnStripe;
                suppressSelfProxyUpdate = true;
                MirrlyConfig.setMediaCdnStripe(next);
                if (view instanceof TextCell) {
                    ((TextCell) view).setChecked(next);
                }
                syncAfterToggle();
                break;
            }

            case ID_GW_DEFAULT:
                applyGatewayChoice(view, MirrlyConfig.MEDIA_GATEWAY_DEFAULT);
                break;

            case ID_GW_220:
                applyGatewayChoice(view, MirrlyConfig.MEDIA_GATEWAY_FLOWSEAL_220);
                break;

            case ID_GW_PASSTHROUGH:
                applyGatewayChoice(view, MirrlyConfig.MEDIA_GATEWAY_PASSTHROUGH);
                break;

            case ID_SOFT_RECONNECT: {
                if (view != null) {
                    AndroidUtilities.vibrateCursor(view);
                }
                MirrlyEngineController.softReconnect();
                refreshHeroSubtitles(buildHeroSubtitles(MirrlyUiKit.EngineSnapshot.capture()), true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.ic_save_to_gallery,
                        LocaleController.getString(R.string.MirrlyNetworkReconnectedToast)
                ).show();
                break;
            }

            case ID_RESET_DEFAULTS: {
                if (MirrlyConfig.isMediaRescueAtDefaults()) {
                    if (view != null) {
                        shakeShiftDp = -shakeShiftDp;
                        AndroidUtilities.shakeViewSpring(view, shakeShiftDp);
                    }
                    BotWebViewVibrationEffect.APP_ERROR.vibrate();
                    BulletinFactory.of(this).createSimpleBulletin(
                            R.raw.info,
                            LocaleController.getString(R.string.MirrlyMediaResetAlreadyToast)
                    ).show();
                    return;
                }
                if (view != null) {
                    AndroidUtilities.vibrateCursor(view);
                }
                suppressSelfProxyUpdate = true;
                MirrlyConfig.resetMediaRescueDefaults();
                refreshAll(true);
                BulletinFactory.of(this).createSimpleBulletin(
                        R.raw.done,
                        LocaleController.getString(R.string.MirrlyMediaResetDoneToast)
                ).show();
                break;
            }
        }
    }

    private void applyGatewayChoice(View view, int targetMode) {
        if (MirrlyConfig.normalizeMediaGatewayMode(MirrlyConfig.mediaGatewayMode) == targetMode) {
            return;
        }
        if (view != null) {
            AndroidUtilities.vibrateCursor(view);
        }
        suppressSelfProxyUpdate = true;
        MirrlyConfig.setMediaGatewayMode(targetMode);
        refreshAll(true);
    }

    private void syncAfterToggle() {
        refreshHeroSubtitles(buildHeroSubtitles(MirrlyUiKit.EngineSnapshot.capture()), true);
        if (listView != null && listView.adapter != null) {
            listView.adapter.updateWithoutNotify();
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
        if (id == NotificationCenter.proxySettingsChanged) {
            if (suppressSelfProxyUpdate) {
                suppressSelfProxyUpdate = false;
                return;
            }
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
