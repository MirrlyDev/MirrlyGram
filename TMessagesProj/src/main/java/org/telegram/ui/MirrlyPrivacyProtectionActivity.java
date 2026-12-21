package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.exteragram.messenger.adblock.backend.AdBlockManager;
import com.exteragram.messenger.adblock.backend.SubscriptionsManager;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyBlockedUsersController;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.MirrlyGhostConfig;
import org.telegram.messenger.mirrly.MirrlyHaptics;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.List;

/**
 * Dedicated Privacy &amp; Protection settings: EXIF media scrubber, forward/screenshot bypass,
 * blocked user hiding, and sponsored/browser AdBlock.
 */
public class MirrlyPrivacyProtectionActivity extends MirrlyBaseSettingsFragment
        implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_CLEAN_MEDIA_FINGERPRINTS = 10;
    private static final int ID_CLEAN_CONFIGURE = 11;
    private static final int ID_BYPASS_NOFORWARDS = 20;
    private static final int ID_DISABLE_SCREENSHOTS = 21;
    private static final int ID_HIDE_BLOCKED_USERS = 30;
    private static final int ID_HIDE_BLOCKED_DIALOGS = 31;
    private static final int ID_BLOCKED_CONFIGURE = 32;
    private static final int ID_OPEN_BLOCKED_LIST = 33;
    private static final int ID_HIDE_SPONSORED_MESSAGES = 40;
    private static final int ID_ADBLOCK = 41;
    private static final int ID_ADS_CONFIGURE = 42;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyGhostModeChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyBlockedUsersUpdated);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyChatsSettingsChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyGhostModeChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyBlockedUsersUpdated);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyChatsSettingsChanged);
        super.onFragmentDestroy();
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyPrivacyTitle);
    }

    @NonNull
    private CharSequence[] buildHeroSubtitles() {
        int cleanRules = MirrlyConfig.isCleanMediaFingerprintsEnabled() ? countEnabledCleanRules() : 0;
        int filterCount = countActiveAdFilters();
        return new CharSequence[]{
                LocaleController.formatString(R.string.MirrlyPrivacyHeroSubFormat, cleanRules, filterCount),
                formatAdsSubtext()
        };
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyConfig.load();
        MirrlyGhostConfig.load();
        MirrlyGhostConfig.GhostProfile ghostProfile = MirrlyGhostConfig.getProfile(currentAccount);

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_passcode,
                        false,
                        LocaleController.getString(R.string.MirrlyPrivacyTitle),
                        buildHeroSubtitles(),
                        countEnabledCleanRules() + "/6 EXIF"
                )
        ));

        // 1. Media Metadata Sanitizer (EXIF / GPS)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyCleanSheetTitle)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CLEAN_MEDIA_FINGERPRINTS,
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyCleanMediaFingerprints),
                MirrlyConfig.isCleanMediaFingerprintsEnabled()
        ));
        if (MirrlyConfig.isCleanMediaFingerprintsEnabled()) {
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_CLEAN_CONFIGURE,
                    R.drawable.msg_filter,
                    LocaleController.getString(R.string.MirrlyCleanConfigureRow),
                    countEnabledCleanRules() + "/6",
                    formatCleanSubtext()
            ));
        }
        items.add(UItem.asShadow(null));

        // 2. Content & Screen Protection
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyPrivacyContentSection)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_BYPASS_NOFORWARDS,
                R.drawable.msg_forward,
                LocaleController.getString(R.string.MirrlyGhostBypassNoForwards),
                ghostProfile.bypassNoForwards
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_DISABLE_SCREENSHOTS,
                R.drawable.msg_secret,
                LocaleController.getString(R.string.MirrlyGhostDisableScreenshots),
                ghostProfile.disableScreenshotProtection
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyPrivacyContentHint)));

        // 3. Blocked Users Filtering
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyChatsBlockedHeader)));
        boolean hideBlocked = MirrlyConfig.isHideBlockedUsers();
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_HIDE_BLOCKED_USERS,
                R.drawable.msg_block,
                LocaleController.getString(R.string.MirrlyChatsHideBlockedUsers),
                hideBlocked
        ));
        if (hideBlocked) {
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_HIDE_BLOCKED_DIALOGS,
                    R.drawable.msg_contacts,
                    LocaleController.getString(R.string.MirrlyChatsHideBlockedDialogs),
                    MirrlyConfig.isHideBlockedDialogs()
            ));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_BLOCKED_CONFIGURE,
                    R.drawable.msg_forward,
                    LocaleController.getString(R.string.MirrlyBlockedConfigureRow),
                    formatBlockedModeLabel(),
                    formatBlockedSubtext()
            ));
            int blockedCount = MirrlyBlockedUsersController.getInstance(currentAccount).getBlockedCount();
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_OPEN_BLOCKED_LIST,
                    R.drawable.msg_permissions,
                    LocaleController.getString(R.string.MirrlyChatsBlockedListButton),
                    blockedCount > 0 ? String.valueOf(blockedCount) : null
            ));
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyChatsBlockedHint)));

        // 4. Ads & Browser AdBlock
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyAdsHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_HIDE_SPONSORED_MESSAGES,
                R.drawable.msg_channel,
                LocaleController.getString(R.string.MirrlyHideSponsoredMessages),
                MirrlyConfig.isHideSponsoredMessagesEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_ADBLOCK,
                R.drawable.msg_policy,
                LocaleController.getString(R.string.MirrlyAdBlock),
                MirrlyConfig.isAdBlockEnabled()
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_ADS_CONFIGURE,
                R.drawable.msg_filter,
                LocaleController.getString(R.string.MirrlyAdsAreasRow),
                formatAdsSummaryValue(),
                formatAdsSubtext()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyAdBlockInfo)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_CLEAN_MEDIA_FINGERPRINTS: {
                boolean next = !MirrlyConfig.isCleanMediaFingerprintsEnabled();
                MirrlyConfig.setCleanMediaFingerprintsEnabled(next);
                if (view instanceof TextCell) ((TextCell) view).setChecked(next);
                refreshList(true);
                break;
            }
            case ID_CLEAN_CONFIGURE:
                showCleanMediaSheet();
                break;
            case ID_BYPASS_NOFORWARDS: {
                MirrlyGhostConfig.GhostProfile profile = MirrlyGhostConfig.getProfile(currentAccount);
                boolean next = !profile.bypassNoForwards;
                if (view != null) {
                    AndroidUtilities.vibrateCursor(view);
                }
                MirrlyGhostConfig.setBypassNoForwards(currentAccount, next);
                refreshList(true);
                break;
            }
            case ID_DISABLE_SCREENSHOTS: {
                MirrlyGhostConfig.GhostProfile profile = MirrlyGhostConfig.getProfile(currentAccount);
                boolean next = !profile.disableScreenshotProtection;
                if (view != null) {
                    AndroidUtilities.vibrateCursor(view);
                }
                MirrlyGhostConfig.setDisableScreenshotProtection(currentAccount, next);
                refreshList(true);
                break;
            }
            case ID_HIDE_BLOCKED_USERS: {
                boolean next = !MirrlyConfig.isHideBlockedUsers();
                MirrlyConfig.setHideBlockedUsers(next);
                if (view instanceof TextCell) ((TextCell) view).setChecked(next);
                refreshList(true);
                break;
            }
            case ID_HIDE_BLOCKED_DIALOGS: {
                boolean next = !MirrlyConfig.isHideBlockedDialogs();
                MirrlyConfig.setHideBlockedDialogs(next);
                if (view instanceof TextCell) ((TextCell) view).setChecked(next);
                refreshList(true);
                break;
            }
            case ID_BLOCKED_CONFIGURE:
                showBlockedUsersSheet();
                break;
            case ID_OPEN_BLOCKED_LIST:
                presentFragment(new PrivacyUsersActivity().loadBlocked());
                break;
            case ID_HIDE_SPONSORED_MESSAGES: {
                boolean next = !MirrlyConfig.isHideSponsoredMessagesEnabled();
                MirrlyConfig.setHideSponsoredMessagesEnabled(next);
                if (view instanceof TextCell) ((TextCell) view).setChecked(next);
                refreshList(true);
                break;
            }
            case ID_ADBLOCK: {
                boolean next = !MirrlyConfig.isAdBlockEnabled();
                MirrlyConfig.setAdBlockEnabled(next);
                if (view instanceof TextCell) ((TextCell) view).setChecked(next);
                AdBlockManager.setEnabled(next, () -> AndroidUtilities.runOnUIThread(() -> refreshList(true)));
                refreshList(true);
                break;
            }
            case ID_ADS_CONFIGURE:
                showAdsAndAdBlockSheet();
                break;
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (listView == null || listView.adapter == null) {
            return;
        }
        if (id == NotificationCenter.didSetNewTheme) {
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
        if (id == NotificationCenter.mirrlyGhostModeChanged
                || id == NotificationCenter.mirrlyBlockedUsersUpdated
                || id == NotificationCenter.mirrlyChatsSettingsChanged) {
            refreshList(true);
        }
    }

    private void refreshList(boolean animated) {
        refreshHeroSubtitles(buildHeroSubtitles(), animated);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    private int countEnabledCleanRules() {
        int count = 0;
        int[] flags = {
                MirrlyConfig.CLEAN_META_GPS,
                MirrlyConfig.CLEAN_META_DEVICE,
                MirrlyConfig.CLEAN_META_TIMESTAMPS,
                MirrlyConfig.CLEAN_META_XMP_THUMB,
                MirrlyConfig.CLEAN_META_VIDEO,
                MirrlyConfig.CLEAN_META_FILENAME
        };
        for (int flag : flags) {
            if (MirrlyConfig.isCleanMediaFlagChecked(flag)) {
                count++;
            }
        }
        return count;
    }

    private String formatCleanSubtext() {
        return LocaleController.formatPluralString("MirrlyCleanCountLabel", MirrlyConfig.getCleanMediaSessionCount());
    }

    private int countActiveAdFilters() {
        int areas = 0;
        if (MirrlyConfig.isHideSponsoredMessagesEnabled()) areas++;
        if (MirrlyConfig.isHideVideoAdsEnabled()) areas++;
        if (MirrlyConfig.isHideSearchSponsoredEnabled()) areas++;
        if (MirrlyConfig.isAdBlockEnabled()) areas++;
        return areas;
    }

    private String formatAdsSummaryValue() {
        return countActiveAdFilters() + "/4";
    }

    private String formatAdsSubtext() {
        if (!MirrlyConfig.isAdBlockEnabled()) {
            return LocaleController.getString(R.string.MirrlyAdBlockStatusOff);
        }
        if (!AdBlockManager.isAvailable()) {
            return LocaleController.getString(R.string.MirrlyAdBlockStatusUnavailable);
        }
        if (AdBlockManager.isLoading()) {
            return LocaleController.getString(R.string.MirrlyAdBlockStatusLoading);
        }
        int rules = SubscriptionsManager.getInstance().getTotalRulesCount();
        if (rules > 0) {
            return LocaleController.formatPluralString("MirrlyAdBlockRulesSummary", rules);
        }
        return LocaleController.getString(R.string.MirrlyAdBlockStatusIdle);
    }

    private String formatBlockedModeLabel() {
        int mode = MirrlyConfig.getHideBlockedRepliesMode();
        if (mode == MirrlyConfig.BLOCKED_REPLIES_SHOW) {
            return LocaleController.getString(R.string.MirrlyBlockedRepliesShow);
        }
        if (mode == MirrlyConfig.BLOCKED_REPLIES_HIDE_WHOLE) {
            return LocaleController.getString(R.string.MirrlyBlockedRepliesHide);
        }
        return LocaleController.getString(R.string.MirrlyBlockedRepliesMask);
    }

    private String formatBlockedSubtext() {
        ArrayList<String> active = new ArrayList<>(4);
        if (MirrlyConfig.isHideBlockedDialogs()) active.add(LocaleController.getString(R.string.FilterChats));
        if (MirrlyConfig.isHideBlockedInSearch()) active.add(LocaleController.getString(R.string.Search));
        if (MirrlyConfig.isHideBlockedTyping()) active.add(LocaleController.getString(R.string.MirrlyBlockedTyping));
        return active.isEmpty() ? formatBlockedModeLabel() : TextUtils.join(" · ", active);
    }

    private void showCleanMediaSheet() {
        Context context = getParentActivity();
        if (context == null) return;

        MirrlyUiKit.SheetScaffold scaffold = MirrlyUiKit.createSheetScaffold(
                context,
                getResourceProvider(),
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyCleanSheetTitle),
                countEnabledCleanRules() + "/6 · " + formatCleanSubtext(),
                false
        );

        final int[] flags = {
                MirrlyConfig.CLEAN_META_GPS,
                MirrlyConfig.CLEAN_META_DEVICE,
                MirrlyConfig.CLEAN_META_TIMESTAMPS,
                MirrlyConfig.CLEAN_META_XMP_THUMB,
                MirrlyConfig.CLEAN_META_VIDEO,
                MirrlyConfig.CLEAN_META_FILENAME
        };
        final int[] icons = {
                R.drawable.msg_location,
                R.drawable.msg_info,
                R.drawable.msg_recent,
                R.drawable.msg_photo_settings,
                R.drawable.msg_videocall,
                R.drawable.msg_edit
        };
        final int[] titles = {
                R.string.MirrlyCleanRuleGps,
                R.string.MirrlyCleanRuleDevice,
                R.string.MirrlyCleanRuleTime,
                R.string.MirrlyCleanRuleXmpThumb,
                R.string.MirrlyCleanRuleVideo,
                R.string.MirrlyCleanRuleFilename
        };
        final MirrlyUiKit.IconSwitchCell[] cells = new MirrlyUiKit.IconSwitchCell[flags.length];

        Runnable syncUi = () -> {
            for (int i = 0; i < flags.length; i++) {
                cells[i].setChecked(MirrlyConfig.isCleanMediaFlagChecked(flags[i]));
            }
            scaffold.subtitleView.setText(countEnabledCleanRules() + "/6 · " + formatCleanSubtext(), true);
        };

        LinearLayout presetsRow = MirrlyUiKit.createChipsRow(context);
        MirrlyUiKit.addPresetChip(presetsRow, getResourceProvider(), LocaleController.getString(R.string.MirrlyCleanPresetMax), () -> {
            MirrlyConfig.setCleanMediaMask(MirrlyConfig.CLEAN_META_ALL);
            syncUi.run();
        });
        MirrlyUiKit.addPresetChip(presetsRow, getResourceProvider(), LocaleController.getString(R.string.MirrlyCleanPresetPrivacy), () -> {
            MirrlyConfig.setCleanMediaMask(
                    MirrlyConfig.CLEAN_META_GPS
                            | MirrlyConfig.CLEAN_META_DEVICE
                            | MirrlyConfig.CLEAN_META_TIMESTAMPS
                            | MirrlyConfig.CLEAN_META_XMP_THUMB
                            | MirrlyConfig.CLEAN_META_VIDEO
            );
            syncUi.run();
        });
        MirrlyUiKit.addPresetChip(presetsRow, getResourceProvider(), LocaleController.getString(R.string.MirrlyCleanPresetGps), () -> {
            MirrlyConfig.setCleanMediaMask(MirrlyConfig.CLEAN_META_GPS);
            syncUi.run();
        });
        scaffold.body.addView(presetsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 8));

        for (int i = 0; i < flags.length; i++) {
            final int flag = flags[i];
            cells[i] = MirrlyUiKit.addSheetSwitchRow(
                    scaffold.body,
                    getResourceProvider(),
                    icons[i],
                    LocaleController.getString(titles[i]),
                    MirrlyConfig.isCleanMediaFlagChecked(flag),
                    true,
                    enabled -> {
                        MirrlyConfig.setCleanMediaRuleEnabled(flag, enabled);
                        scaffold.subtitleView.setText(countEnabledCleanRules() + "/6 · " + formatCleanSubtext(), true);
                    }
            );
        }

        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                getResourceProvider(),
                R.drawable.msg_retry,
                LocaleController.getString(R.string.MirrlyCleanBypassCache),
                MirrlyConfig.isCleanMediaBypassSentCache(),
                false,
                MirrlyConfig::setCleanMediaBypassSentCache
        );

        scaffold.sheet.show();
    }

    private void showBlockedUsersSheet() {
        Context context = getParentActivity();
        if (context == null) return;

        MirrlyUiKit.SheetScaffold scaffold = MirrlyUiKit.createSheetScaffold(
                context,
                getResourceProvider(),
                R.drawable.msg_block,
                LocaleController.getString(R.string.MirrlyBlockedSheetTitle),
                formatBlockedModeLabel(),
                false
        );

        MirrlyUiKit.addSheetSectionLabel(scaffold.body, getResourceProvider(), LocaleController.getString(R.string.MirrlyBlockedRepliesTitle));
        final TextView maskHint = new TextView(context);
        maskHint.setText(LocaleController.getString(R.string.MirrlyBlockedMaskHint));
        maskHint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        maskHint.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
        maskHint.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        maskHint.setPadding(dp(18), dp(2), dp(18), dp(6));
        maskHint.setVisibility(MirrlyConfig.getHideBlockedRepliesMode() == MirrlyConfig.BLOCKED_REPLIES_MASK ? View.VISIBLE : View.GONE);

        MirrlyUiKit.addSheetSlideChooser(
                scaffold.body,
                getResourceProvider(),
                MirrlyConfig.getHideBlockedRepliesMode(),
                new String[]{
                        LocaleController.getString(R.string.MirrlyBlockedRepliesShow),
                        LocaleController.getString(R.string.MirrlyBlockedRepliesMask),
                        LocaleController.getString(R.string.MirrlyBlockedRepliesHide)
                },
                idx -> {
                    MirrlyConfig.setHideBlockedRepliesMode(idx);
                    maskHint.setVisibility(idx == MirrlyConfig.BLOCKED_REPLIES_MASK ? View.VISIBLE : View.GONE);
                    scaffold.subtitleView.setText(formatBlockedModeLabel(), true);
                }
        );
        scaffold.body.addView(maskHint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                getResourceProvider(),
                R.drawable.msg_search,
                LocaleController.getString(R.string.MirrlyBlockedInSearch),
                MirrlyConfig.isHideBlockedInSearch(),
                true,
                MirrlyConfig::setHideBlockedInSearch
        );
        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                getResourceProvider(),
                R.drawable.msg_edit,
                LocaleController.getString(R.string.MirrlyBlockedTyping),
                MirrlyConfig.isHideBlockedTyping(),
                true,
                MirrlyConfig::setHideBlockedTyping
        );
        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                getResourceProvider(),
                R.drawable.msg_info,
                LocaleController.getString(R.string.MirrlyBlockedService),
                MirrlyConfig.isHideBlockedServiceActions(),
                false,
                MirrlyConfig::setHideBlockedServiceActions
        );

        MirrlyUiKit.addSheetButton(scaffold.body, getResourceProvider(), LocaleController.getString(R.string.MirrlyBlockedSyncNow), true, false, () ->
                MirrlyBlockedUsersController.getInstance(currentAccount).syncFullBlockedList(true, () -> {
                    int count = MirrlyBlockedUsersController.getInstance(currentAccount).getBlockedCount();
                    refreshList(true);
                    BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                            .createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.MirrlyBlockedSyncDone, count))
                            .show();
                }));

        scaffold.sheet.show();
    }

    private void showAdsAndAdBlockSheet() {
        Context context = getParentActivity();
        if (context == null) return;

        MirrlyUiKit.SheetScaffold scaffold = MirrlyUiKit.createSheetScaffold(
                context,
                getResourceProvider(),
                R.drawable.msg_policy,
                LocaleController.getString(R.string.MirrlyAdsSheetTitle),
                formatAdsSubtext(),
                true
        );

        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                getResourceProvider(),
                R.drawable.msg_channel,
                LocaleController.getString(R.string.MirrlyHideSponsoredMessages),
                MirrlyConfig.isHideSponsoredMessagesEnabled(),
                true,
                MirrlyConfig::setHideSponsoredMessagesEnabled
        );
        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                getResourceProvider(),
                R.drawable.msg_videocall,
                LocaleController.getString(R.string.MirrlyHideVideoAds),
                MirrlyConfig.isHideVideoAdsEnabled(),
                true,
                MirrlyConfig::setHideVideoAdsEnabled
        );
        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                getResourceProvider(),
                R.drawable.msg_search,
                LocaleController.getString(R.string.MirrlyHideSearchAds),
                MirrlyConfig.isHideSearchSponsoredEnabled(),
                true,
                MirrlyConfig::setHideSearchSponsoredEnabled
        );

        final TextView statusSummary = new TextView(context);
        final LinearLayout subsContainer = new LinearLayout(context);
        subsContainer.setOrientation(LinearLayout.VERTICAL);

        final Runnable updateEngineUi = () -> {
            String statusText;
            if (!MirrlyConfig.isAdBlockEnabled()) {
                statusText = LocaleController.getString(R.string.MirrlyAdBlockStatusOff);
            } else if (!AdBlockManager.isAvailable()) {
                statusText = LocaleController.getString(R.string.MirrlyAdBlockStatusUnavailable);
            } else if (AdBlockManager.isLoading()) {
                statusText = LocaleController.getString(R.string.MirrlyAdBlockStatusLoading);
            } else {
                List<SubscriptionsManager.FilterMetadata> subs = SubscriptionsManager.getInstance().getSubscriptions();
                int totalRules = SubscriptionsManager.getInstance().getTotalRulesCount();
                if (AdBlockManager.isActive()) {
                    statusText = LocaleController.formatString(R.string.MirrlyAdBlockStatusActive, subs.size())
                            + (totalRules > 0 ? " · " + LocaleController.formatPluralString("MirrlyAdBlockRulesSummary", totalRules) : "");
                } else {
                    statusText = LocaleController.getString(R.string.MirrlyAdBlockStatusIdle)
                            + (totalRules > 0 ? " · " + LocaleController.formatPluralString("MirrlyAdBlockRulesSummary", totalRules) : "");
                }
            }
            statusSummary.setText(statusText);
            scaffold.subtitleView.setText(formatAdsSubtext(), true);

            subsContainer.removeAllViews();
            List<SubscriptionsManager.FilterMetadata> subs = SubscriptionsManager.getInstance().getSubscriptions();
            for (SubscriptionsManager.FilterMetadata sub : subs) {
                TextView line = new TextView(context);
                line.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
                line.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
                line.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
                line.setText(sub.title + " · " + LocaleController.formatPluralString("MirrlyAdBlockRulesSummary", sub.rulesCount));
                subsContainer.addView(line, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 2));
            }
        };

        MirrlyUiKit.addSheetSwitchRow(
                scaffold.body,
                getResourceProvider(),
                R.drawable.msg_policy,
                LocaleController.getString(R.string.MirrlyAdBlock),
                MirrlyConfig.isAdBlockEnabled(),
                false,
                enabled -> {
                    MirrlyConfig.setAdBlockEnabled(enabled);
                    AdBlockManager.setEnabled(enabled, () -> AndroidUtilities.runOnUIThread(updateEngineUi));
                    updateEngineUi.run();
                }
        );

        MirrlyUiKit.addSheetSectionLabel(scaffold.body, getResourceProvider(), LocaleController.getString(R.string.MirrlyAdBlockStatusHeader));
        statusSummary.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
        statusSummary.setTypeface(AndroidUtilities.bold());
        statusSummary.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
        statusSummary.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        statusSummary.setPadding(dp(18), dp(4), dp(18), dp(2));
        scaffold.body.addView(statusSummary, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        subsContainer.setPadding(dp(18), dp(2), dp(18), dp(6));
        scaffold.body.addView(subsContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        updateEngineUi.run();

        MirrlyUiKit.addSheetButton(scaffold.body, getResourceProvider(), LocaleController.getString(R.string.MirrlyAdBlockRefreshBtn), true, false, () -> {
            if (!AdBlockManager.isAvailable()) {
                BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyAdBlockStatusUnavailable))
                        .show();
                return;
            }
            BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyAdBlockRefreshingToast))
                    .show();
            AdBlockManager.forceRefreshFilters(() -> AndroidUtilities.runOnUIThread(() -> {
                updateEngineUi.run();
                refreshList(true);
                BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                        .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyAdBlockRefreshedToast))
                        .show();
            }));
        });

        MirrlyUiKit.addSheetSectionLabel(scaffold.body, getResourceProvider(), LocaleController.getString(R.string.MirrlyAdBlockWhitelistHeader));
        final LinearLayout whitelistRows = new LinearLayout(context);
        whitelistRows.setOrientation(LinearLayout.VERTICAL);

        final Runnable[] renderWhitelist = new Runnable[1];
        renderWhitelist[0] = () -> {
            whitelistRows.removeAllViews();
            ArrayList<String> list = MirrlyConfig.getAdBlockWhitelist();
            if (list.isEmpty()) {
                TextView empty = new TextView(context);
                empty.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
                empty.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, getResourceProvider()));
                empty.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
                empty.setPadding(dp(18), dp(6), dp(18), dp(6));
                empty.setText(LocaleController.getString(R.string.MirrlyAdBlockWhitelistEmpty));
                whitelistRows.addView(empty, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                return;
            }
            for (final String domain : list) {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(18), dp(6), dp(10), dp(6));

                TextView label = new TextView(context);
                label.setText(domain);
                label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
                label.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
                label.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

                ImageView delBtn = new ImageView(context);
                delBtn.setScaleType(ImageView.ScaleType.CENTER);
                delBtn.setImageResource(R.drawable.msg_delete);
                delBtn.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_text_RedRegular, getResourceProvider()), PorterDuff.Mode.SRC_IN));
                delBtn.setOnClickListener(v -> {
                    MirrlyConfig.removeAdBlockWhitelistDomain(domain);
                    renderWhitelist[0].run();
                    BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                            .createSimpleBulletin(R.raw.ic_delete, LocaleController.formatString(R.string.MirrlyAdBlockDomainRemoved, domain))
                            .show();
                });

                if (LocaleController.isRTL) {
                    row.addView(delBtn, LayoutHelper.createLinear(36, 36));
                    row.addView(label, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                } else {
                    row.addView(label, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                    row.addView(delBtn, LayoutHelper.createLinear(36, 36));
                }
                whitelistRows.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            }
        };
        renderWhitelist[0].run();
        scaffold.body.addView(whitelistRows, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout inputRow = new LinearLayout(context);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(dp(16), dp(8), dp(16), dp(8));

        FrameLayout inputBox = new FrameLayout(context);
        inputBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, getResourceProvider(), false));
        inputBox.setPadding(dp(12), dp(8), dp(12), dp(8));

        EditTextBoldCursor domainEdit = MirrlyUiKit.createSheetInput(
                context,
                getResourceProvider(),
                LocaleController.getString(R.string.MirrlyAdBlockDomainHint),
                null,
                64,
                true
        );
        inputBox.addView(domainEdit, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));

        ImageView addDomainBtn = new ImageView(context);
        addDomainBtn.setScaleType(ImageView.ScaleType.CENTER);
        addDomainBtn.setImageResource(R.drawable.msg_add);
        addDomainBtn.setBackground(Theme.createCircleDrawable(dp(38), Theme.getColor(Theme.key_featuredStickers_addButton, getResourceProvider())));
        addDomainBtn.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_featuredStickers_buttonText, getResourceProvider()), PorterDuff.Mode.SRC_IN));
        ScaleStateListAnimator.apply(addDomainBtn, 0.05f, 1.3f);

        Runnable doAddDomain = () -> {
            String raw = domainEdit.getText() != null ? domainEdit.getText().toString() : "";
            String host = MirrlyConfig.sanitizeWhitelistHost(raw);
            if (TextUtils.isEmpty(host) || !MirrlyConfig.addAdBlockWhitelistDomain(host)) {
                AndroidUtilities.shakeViewSpring(inputBox, -6);
                MirrlyHaptics.performKeyboardTap(inputBox);
                BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyAdBlockDomainInvalid))
                        .show();
                return;
            }
            domainEdit.setText("");
            AndroidUtilities.hideKeyboard(domainEdit);
            renderWhitelist[0].run();
            BulletinFactory.of(scaffold.sheet.getContainer(), getResourceProvider())
                    .createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.MirrlyAdBlockDomainAdded, host))
                    .show();
        };
        addDomainBtn.setOnClickListener(v -> doAddDomain.run());
        domainEdit.setOnEditorActionListener((tv, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                doAddDomain.run();
                return true;
            }
            return false;
        });

        if (LocaleController.isRTL) {
            inputRow.addView(addDomainBtn, LayoutHelper.createLinear(38, 38, 0, 0, 8, 0));
            inputRow.addView(inputBox, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            inputRow.addView(inputBox, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));
            inputRow.addView(addDomainBtn, LayoutHelper.createLinear(38, 38));
        }
        scaffold.body.addView(inputRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        scaffold.sheet.setOnDismissListener(d -> AndroidUtilities.hideKeyboard(domainEdit));

        scaffold.sheet.show();
    }
}
