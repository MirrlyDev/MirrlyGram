package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.PhoneFormat.PhoneFormat;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.mirrly.MirrlyInterfaceConfig;
import org.telegram.messenger.mirrly.MirrlyPhonePrivacyManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.MirrlyPhoneEyeDrawable;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.Components.spoilers.SpoilersTextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Local phone privacy, masking, spoofing, auto-rehide, protection scope and per-user rules screen.
 */
public class MirrlyProfileSettingsActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int PREVIEW_SELF = 0;
    private static final int PREVIEW_CONTACT = 1;
    private static final int PREVIEW_STRANGER = 2;

    private static final int ID_HERO = 1;
    private static final int ID_PREVIEW = 2;
    private static final int ID_DISPLAY_MODE = 3;
    private static final int ID_SPOOF_OWN = 4;
    private static final int ID_AUTO_REHIDE = 5;
    private static final int ID_SCOPE = 6;
    private static final int ID_PEERS_DEFAULT = 7;
    private static final int ID_PEER_ADD = 8;
    private static final int ID_PEER_SEARCH = 9;
    private static final int ID_PEER_EMPTY = 10;
    private static final int ID_PEER_RESET_ALL = 11;
    private static final int ID_SHOW_REG_DATE = 12;
    private static final int ID_SHOW_PROFILE_ID = 13;
    private static final int ID_PEER_RULE_BASE = 1000;

    private int previewScenario = PREVIEW_SELF;
    private boolean previewTempRevealed = false;
    private String peerSearchQuery = "";
    private boolean countdownTickPosted = false;

    private final Runnable countdownTickRunnable = new Runnable() {
        @Override
        public void run() {
            countdownTickPosted = false;
            int remaining = MirrlyPhonePrivacyManager.getTempRevealRemainingSec(currentAccount);
            if (remaining <= 0) {
                if (previewTempRevealed) {
                    previewTempRevealed = false;
                    refreshList(true);
                    refreshHero();
                } else {
                    updateVisiblePreviewTimerOnly();
                }
                return;
            }
            updateVisiblePreviewTimerOnly();
            scheduleCountdownTickIfNeeded();
        }
    };

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyProfileTitle);
    }

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.mirrlyPhonePrivacyChanged);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.updateInterfaces);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyInterfaceSettingsChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        cancelCountdownTick();
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.mirrlyPhonePrivacyChanged);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.updateInterfaces);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyInterfaceSettingsChanged);
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (previewTempRevealed && !MirrlyPhonePrivacyManager.isTempRevealEffective(currentAccount, previewTempRevealed)) {
            previewTempRevealed = false;
        }
        refreshList(true);
        refreshHero();
        scheduleCountdownTickIfNeeded();
    }

    @Override
    public void onPause() {
        cancelCountdownTick();
        if (previewTempRevealed && MirrlyPhonePrivacyManager.isAutoRehideOnLeave(currentAccount)) {
            previewTempRevealed = false;
            MirrlyPhonePrivacyManager.revokeTempReveal(currentAccount);
        }
        super.onPause();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.mirrlyInterfaceSettingsChanged) {
            refreshList(true);
            return;
        }
        if (account != currentAccount) {
            return;
        }
        if (id == NotificationCenter.mirrlyPhonePrivacyChanged) {
            int reason = args != null && args.length > 0 && args[0] instanceof Integer
                    ? (Integer) args[0]
                    : MirrlyPhonePrivacyManager.REASON_SETTINGS_CHANGED;
            if (reason == MirrlyPhonePrivacyManager.REASON_TEMP_REVEAL_STARTED) {
                scheduleCountdownTickIfNeeded();
                updateVisiblePreviewTimerOnly();
                return;
            }
            if (reason == MirrlyPhonePrivacyManager.REASON_TEMP_REVEAL_EXPIRED) {
                previewTempRevealed = false;
                cancelCountdownTick();
            }
            refreshList(true);
            refreshHero();
        } else if (id == NotificationCenter.updateInterfaces) {
            refreshList(true);
            refreshHero();
        }
    }

    private void cancelCountdownTick() {
        if (countdownTickPosted) {
            AndroidUtilities.cancelRunOnUIThread(countdownTickRunnable);
            countdownTickPosted = false;
        }
    }

    private void scheduleCountdownTickIfNeeded() {
        int remaining = MirrlyPhonePrivacyManager.getTempRevealRemainingSec(currentAccount);
        if (remaining <= 0) {
            cancelCountdownTick();
            return;
        }
        if (!countdownTickPosted) {
            countdownTickPosted = true;
            AndroidUtilities.runOnUIThread(countdownTickRunnable, 500);
        }
    }

    private void updateVisiblePreviewTimerOnly() {
        if (listView == null) {
            return;
        }
        for (int i = 0, count = listView.getChildCount(); i < count; i++) {
            View child = listView.getChildAt(i);
            if (child instanceof PhonePrivacyPreviewCell) {
                ((PhonePrivacyPreviewCell) child).refreshCountdownPill();
            }
        }
    }

    private void refreshList(boolean animated) {
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    private void refreshHero() {
        refreshHeroSubtitles(buildHeroSubtitles(), true);
    }

    private CharSequence[] buildHeroSubtitles() {
        TLRPC.User selfUser = getUserConfig().getCurrentUser();
        String name = MirrlyPhonePrivacyManager.resolveUserDisplayName(selfUser, getUserConfig().getClientUserId());
        int rulesCount = MirrlyPhonePrivacyManager.getPeerRules(currentAccount).size();
        return new CharSequence[]{
                LocaleController.formatString(R.string.MirrlyProfileHeroPillLocal, name),
                getOwnModeLabel(currentAccount),
                LocaleController.formatPluralString("MirrlyPhonePeerRulesCount", rulesCount)
        };
    }

    private String getOwnModeLabel(int account) {
        switch (MirrlyPhonePrivacyManager.getOwnMode(account)) {
            case MirrlyPhonePrivacyManager.OWN_MODE_HIDE:
                return LocaleController.getString(R.string.MirrlyPhoneModeText);
            case MirrlyPhonePrivacyManager.OWN_MODE_SPOILER:
                return LocaleController.getString(R.string.MirrlyPhoneModeSpoiler);
            case MirrlyPhonePrivacyManager.OWN_MODE_PARTIAL_MASK:
                return LocaleController.getString(R.string.MirrlyPhoneModePartialMask);
            case MirrlyPhonePrivacyManager.OWN_MODE_SPOOF:
                return LocaleController.getString(R.string.MirrlyPhoneModeSpoof);
            case MirrlyPhonePrivacyManager.OWN_MODE_DEFAULT:
            default:
                return LocaleController.getString(R.string.MirrlyPhoneModeVisible);
        }
    }

    private String buildDisplayModeSubtext() {
        int mode = MirrlyPhonePrivacyManager.getOwnMode(currentAccount);
        TLRPC.User selfUser = getUserConfig().getCurrentUser();
        String realRaw = selfUser != null && !TextUtils.isEmpty(selfUser.phone) ? selfUser.phone : "79991234567";
        switch (mode) {
            case MirrlyPhonePrivacyManager.OWN_MODE_HIDE:
                return MirrlyPhonePrivacyManager.resolveOwnHiddenPlaceholder(currentAccount);
            case MirrlyPhonePrivacyManager.OWN_MODE_SPOILER:
                return LocaleController.getString(R.string.MirrlyPhonePreviewBadgeSpoiler);
            case MirrlyPhonePrivacyManager.OWN_MODE_PARTIAL_MASK:
                return MirrlyPhonePrivacyManager.formatPartialMaskedPhone(realRaw, currentAccount);
            case MirrlyPhonePrivacyManager.OWN_MODE_SPOOF: {
                String spoof = MirrlyPhonePrivacyManager.formatDisplayPhone(
                        MirrlyPhonePrivacyManager.getOwnSpoofPhone(currentAccount),
                        MirrlyPhonePrivacyManager.isOwnSpoofAutoFormat(currentAccount)
                );
                int maskStyle = MirrlyPhonePrivacyManager.getOwnSpoofMaskStyle(currentAccount);
                if (maskStyle == MirrlyPhonePrivacyManager.MASK_STYLE_PARTIAL) {
                    return MirrlyPhonePrivacyManager.formatPartialMaskedPhone(spoof, currentAccount);
                }
                if (maskStyle == MirrlyPhonePrivacyManager.MASK_STYLE_SPOILER) {
                    return spoof + " • " + LocaleController.getString(R.string.MirrlyPhoneSpoofMaskSpoiler);
                }
                return spoof;
            }
            case MirrlyPhonePrivacyManager.OWN_MODE_DEFAULT:
            default:
                return LocaleController.getString(R.string.MirrlyPhoneShowDesc);
        }
    }

    private String buildSpoofValue() {
        if (MirrlyPhonePrivacyManager.getOwnMode(currentAccount) != MirrlyPhonePrivacyManager.OWN_MODE_SPOOF) {
            return LocaleController.getString(R.string.MirrlyPhoneSpoofOff);
        }
        String raw = MirrlyPhonePrivacyManager.getOwnSpoofPhone(currentAccount);
        String formatted = MirrlyPhonePrivacyManager.formatDisplayPhone(
                raw,
                MirrlyPhonePrivacyManager.isOwnSpoofAutoFormat(currentAccount)
        );
        if (MirrlyPhonePrivacyManager.getOwnSpoofMaskStyle(currentAccount) == MirrlyPhonePrivacyManager.MASK_STYLE_PARTIAL) {
            return MirrlyPhonePrivacyManager.formatPartialMaskedPhone(formatted, currentAccount);
        }
        return formatted;
    }

    @Nullable
    private String buildSpoofSubtext() {
        if (MirrlyPhonePrivacyManager.getOwnMode(currentAccount) != MirrlyPhonePrivacyManager.OWN_MODE_SPOOF) {
            return null;
        }
        ArrayList<String> flags = new ArrayList<>();
        int mask = MirrlyPhonePrivacyManager.getOwnSpoofMaskStyle(currentAccount);
        if (mask == MirrlyPhonePrivacyManager.MASK_STYLE_SPOILER) {
            flags.add(LocaleController.getString(R.string.MirrlyPhoneSpoofMaskSpoiler));
        } else if (mask == MirrlyPhonePrivacyManager.MASK_STYLE_PARTIAL) {
            flags.add(LocaleController.getString(R.string.MirrlyPhoneSpoofMaskPartial));
        }
        if (MirrlyPhonePrivacyManager.isOwnSpoofFragmentBadge(currentAccount)) {
            flags.add("+888");
        }
        if (MirrlyPhonePrivacyManager.isOwnSpoofAllowEye(currentAccount) && MirrlyPhonePrivacyManager.isAllowEyeReveal(currentAccount)) {
            flags.add(LocaleController.getString(R.string.MirrlyPhoneAllowEyeToggle));
        }
        return flags.isEmpty() ? null : TextUtils.join(" • ", flags);
    }

    private String getTimerLabel(int sec) {
        switch (sec) {
            case 5:
                return LocaleController.getString(R.string.MirrlyPhoneRehide5s);
            case 15:
                return LocaleController.getString(R.string.MirrlyPhoneRehide15s);
            case 30:
                return LocaleController.getString(R.string.MirrlyPhoneRehide30s);
            case 60:
                return LocaleController.getString(R.string.MirrlyPhoneRehide60s);
            default:
                return LocaleController.getString(R.string.MirrlyPhoneRehideOff);
        }
    }

    @Nullable
    private String buildAutoRehideSubtext() {
        ArrayList<String> parts = new ArrayList<>();
        if (MirrlyPhonePrivacyManager.isAutoRehideOnLeave(currentAccount)) {
            parts.add(LocaleController.getString(R.string.MirrlyPhoneAutoRehide));
        }
        if (MirrlyPhonePrivacyManager.isAutoRehideOnBackground(currentAccount)) {
            parts.add(LocaleController.getString(R.string.MirrlyPhoneRehideOnBackground));
        }
        if (MirrlyPhonePrivacyManager.isBlockRealPhoneCopy(currentAccount)) {
            parts.add(LocaleController.getString(R.string.MirrlyPhoneBlockCopyToggle));
        }
        if (!MirrlyPhonePrivacyManager.isAllowEyeReveal(currentAccount)) {
            parts.add(LocaleController.getString(R.string.MirrlyPhoneEyeDisabledHint));
        }
        return parts.isEmpty() ? null : TextUtils.join(" • ", parts);
    }

    private String buildScopeValue() {
        int mask = MirrlyPhonePrivacyManager.getOwnScopeMask(currentAccount);
        int enabled = 0;
        if ((mask & MirrlyPhonePrivacyManager.SCOPE_SETTINGS_HEADER) != 0) enabled++;
        if ((mask & MirrlyPhonePrivacyManager.SCOPE_PROFILE) != 0) enabled++;
        if ((mask & MirrlyPhonePrivacyManager.SCOPE_CHECK_BANNER) != 0) enabled++;
        if ((mask & MirrlyPhonePrivacyManager.SCOPE_FALLBACK_AND_CARDS) != 0) enabled++;
        return enabled == 4
                ? LocaleController.getString(R.string.MirrlyPhoneScopePresetAll)
                : (enabled + "/4");
    }

    @Nullable
    private String buildScopeSubtext() {
        ArrayList<String> names = new ArrayList<>();
        if (MirrlyPhonePrivacyManager.isScopeEnabled(currentAccount, MirrlyPhonePrivacyManager.SCOPE_SETTINGS_HEADER)) {
            names.add(LocaleController.getString(R.string.MirrlyPhoneScopeSettings));
        }
        if (MirrlyPhonePrivacyManager.isScopeEnabled(currentAccount, MirrlyPhonePrivacyManager.SCOPE_PROFILE)) {
            names.add(LocaleController.getString(R.string.MirrlyPhoneScopeProfile));
        }
        if (MirrlyPhonePrivacyManager.isScopeEnabled(currentAccount, MirrlyPhonePrivacyManager.SCOPE_CHECK_BANNER)) {
            names.add(LocaleController.getString(R.string.MirrlyPhoneScopeBanner));
        }
        if (MirrlyPhonePrivacyManager.isScopeEnabled(currentAccount, MirrlyPhonePrivacyManager.SCOPE_FALLBACK_AND_CARDS)) {
            names.add(LocaleController.getString(R.string.MirrlyPhoneScopeFallback));
        }
        return names.isEmpty() ? null : TextUtils.join(" • ", names);
    }

    private String getPolicyLabel(int policy) {
        switch (policy) {
            case MirrlyPhonePrivacyManager.PEER_POLICY_SPOILER:
                return LocaleController.getString(R.string.MirrlyPhonePolicySpoiler);
            case MirrlyPhonePrivacyManager.PEER_POLICY_PARTIAL_MASK:
                return LocaleController.getString(R.string.MirrlyPhonePolicyMask);
            case MirrlyPhonePrivacyManager.PEER_POLICY_HIDE_LABEL:
                return LocaleController.getString(R.string.MirrlyPhonePolicyHide);
            case MirrlyPhonePrivacyManager.PEER_POLICY_KEEP:
            default:
                return LocaleController.getString(R.string.MirrlyPhonePolicyKeep);
        }
    }

    private String buildPeersDefaultSubtext() {
        String strangers = getPolicyLabel(MirrlyPhonePrivacyManager.getNonContactDefaultPolicy(currentAccount));
        String contacts = getPolicyLabel(MirrlyPhonePrivacyManager.getContactDefaultPolicy(currentAccount));
        return LocaleController.getString(R.string.MirrlyPhoneDefaultNonContacts) + ": " + strangers
                + " • "
                + LocaleController.getString(R.string.MirrlyPhoneDefaultContacts) + ": " + contacts;
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_change_number,
                        true,
                        LocaleController.getString(R.string.MirrlyProfileTitle),
                        buildHeroSubtitles(),
                        LocaleController.getString(R.string.MirrlyProfileHeroEasterEgg)
                )
        ));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyPhonePreviewHeader)));
        items.add(PhonePrivacyPreviewCell.Factory.of(
                ID_PREVIEW,
                buildPreviewPayload()
        ));
        items.add(UItem.asShadow(null));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyPhoneOwnHeader)));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_DISPLAY_MODE,
                R.drawable.msg_view_file,
                LocaleController.getString(R.string.MirrlyPhoneDisplayModeRow),
                getOwnModeLabel(currentAccount),
                buildDisplayModeSubtext()
        ));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_SPOOF_OWN,
                R.drawable.msg_edit,
                LocaleController.getString(R.string.MirrlyPhoneSpoofOwn),
                buildSpoofValue(),
                buildSpoofSubtext()
        ));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_AUTO_REHIDE,
                R.drawable.msg_autodelete,
                LocaleController.getString(R.string.MirrlyPhoneAutoRehideRow),
                getTimerLabel(MirrlyPhonePrivacyManager.getAutoRehideTimeoutSec(currentAccount)),
                buildAutoRehideSubtext()
        ));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_SCOPE,
                R.drawable.outline_shield_check,
                LocaleController.getString(R.string.MirrlyPhoneScopeRow),
                buildScopeValue(),
                buildScopeSubtext()
        ));

        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyPhoneOwnHint)));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyProfileDetailsHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_SHOW_REG_DATE,
                R.drawable.msg_calendar2,
                LocaleController.getString(R.string.MirrlyInterfaceShowRegDate),
                MirrlyInterfaceConfig.isShowRegistrationDate()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_SHOW_PROFILE_ID,
                R.drawable.msg_info,
                LocaleController.getString(R.string.MirrlyInterfaceShowProfileId),
                MirrlyInterfaceConfig.isShowProfileId()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyInterfaceShowRegDateDesc)));

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyPhonePeersHeader)));

        int nonContactPolicy = MirrlyPhonePrivacyManager.getNonContactDefaultPolicy(currentAccount);
        int contactPolicy = MirrlyPhonePrivacyManager.getContactDefaultPolicy(currentAccount);
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_PEERS_DEFAULT,
                R.drawable.msg_contacts,
                LocaleController.getString(R.string.MirrlyPhonePeersDefaultRow),
                (nonContactPolicy == MirrlyPhonePrivacyManager.PEER_POLICY_KEEP && contactPolicy == MirrlyPhonePrivacyManager.PEER_POLICY_KEEP)
                        ? LocaleController.getString(R.string.MirrlyPhonePolicyKeep)
                        : getPolicyLabel(nonContactPolicy),
                buildPeersDefaultSubtext()
        ));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_PEER_ADD,
                R.drawable.msg_addcontact,
                LocaleController.getString(R.string.MirrlyPhonePeersAdd),
                null
        ).accent());

        List<MirrlyPhonePrivacyManager.PeerRule> rules = MirrlyPhonePrivacyManager.getPeerRules(currentAccount);
        if (rules.size() >= 4) {
            items.add(PeerSearchCell.Factory.of(ID_PEER_SEARCH, this));
        } else if (!TextUtils.isEmpty(peerSearchQuery)) {
            peerSearchQuery = "";
        }

        if (rules.isEmpty()) {
            UItem emptyItem = MirrlyUiKit.ValueRowCell.Factory.of(ID_PEER_EMPTY, R.drawable.msg_secret, LocaleController.getString(R.string.MirrlyPhonePeersEmpty), null);
            emptyItem.enabled = false;
            items.add(emptyItem);
        } else {
            String query = peerSearchQuery != null ? peerSearchQuery.trim().toLowerCase(Locale.ROOT) : "";
            String maskSig = MirrlyPhonePrivacyManager.isPartialMaskShowCountry(currentAccount)
                    + ":" + MirrlyPhonePrivacyManager.getPartialMaskTailDigits(currentAccount)
                    + ":" + MirrlyPhonePrivacyManager.getPartialMaskCharIndex(currentAccount);
            int added = 0;
            for (int i = 0; i < rules.size(); i++) {
                MirrlyPhonePrivacyManager.PeerRule rule = rules.get(i);
                TLRPC.User user = getMessagesController().getUser(rule.userId);
                String name = user != null
                        ? MirrlyPhonePrivacyManager.resolveUserDisplayName(user, rule.userId)
                        : (!TextUtils.isEmpty(rule.cachedName) ? rule.cachedName : ("ID " + rule.userId));
                if (!TextUtils.isEmpty(query)) {
                    boolean matches = name.toLowerCase(Locale.ROOT).contains(query)
                            || String.valueOf(rule.userId).contains(query)
                            || (!TextUtils.isEmpty(rule.customPhone) && rule.customPhone.toLowerCase(Locale.ROOT).contains(query));
                    if (!matches) {
                        continue;
                    }
                }
                int stableId = ID_PEER_RULE_BASE + i;
                items.add(PeerRuleCell.Factory.of(stableId, rule, user, maskSig));
                added++;
            }
            if (added == 0 && !TextUtils.isEmpty(query)) {
                UItem emptyItem = MirrlyUiKit.ValueRowCell.Factory.of(ID_PEER_EMPTY, R.drawable.msg_search, LocaleController.getString(R.string.MirrlyPhonePeersEmpty), null);
                emptyItem.enabled = false;
                items.add(emptyItem);
            }
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_PEER_RESET_ALL,
                    R.drawable.msg_delete,
                    LocaleController.getString(R.string.MirrlyPhonePeersResetAll),
                    null
            ).red());
        }

        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyPhonePeersHint)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_SHOW_REG_DATE) {
            boolean next = !MirrlyInterfaceConfig.isShowRegistrationDate();
            MirrlyInterfaceConfig.setShowRegistrationDate(next);
            if (view instanceof MirrlyUiKit.IconSwitchCell) ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
            refreshList(true);
            return;
        }
        if (item.id == ID_SHOW_PROFILE_ID) {
            boolean next = !MirrlyInterfaceConfig.isShowProfileId();
            MirrlyInterfaceConfig.setShowProfileId(next);
            if (view instanceof MirrlyUiKit.IconSwitchCell) ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
            refreshList(true);
            return;
        }
        if (item.id == ID_DISPLAY_MODE) {
            MirrlyPhonePrivacySheets.showOwnDisplaySheet(this, getResourceProvider(), currentAccount, this::onPrivacyStateUpdated);
        } else if (item.id == ID_SPOOF_OWN) {
            MirrlyPhonePrivacySheets.showOwnSpoofSheet(this, getResourceProvider(), currentAccount, this::onPrivacyStateUpdated);
        } else if (item.id == ID_AUTO_REHIDE) {
            MirrlyPhonePrivacySheets.showAutoRehideSheet(this, getResourceProvider(), currentAccount, this::onPrivacyStateUpdated);
        } else if (item.id == ID_SCOPE) {
            MirrlyPhonePrivacySheets.showScopeSheet(this, getResourceProvider(), currentAccount, this::onPrivacyStateUpdated);
        } else if (item.id == ID_PEERS_DEFAULT) {
            MirrlyPhonePrivacySheets.showPeersDefaultSheet(this, getResourceProvider(), currentAccount, this::onPrivacyStateUpdated);
        } else if (item.id == ID_PEER_ADD) {
            openContactPickerForRule();
        } else if (item.id == ID_PEER_RESET_ALL) {
            int count = MirrlyPhonePrivacyManager.getPeerRules(currentAccount).size();
            if (count == 0) {
                return;
            }
            MirrlyUiKit.confirmDangerAction(
                    this,
                    getResourceProvider(),
                    LocaleController.getString(R.string.MirrlyPhonePeersResetConfirmTitle),
                    LocaleController.formatString(R.string.MirrlyPhonePeersResetConfirmText, count),
                    LocaleController.getString(R.string.MirrlyPhonePeersResetAll),
                    () -> {
                        MirrlyPhonePrivacyManager.clearAllPeerRules(currentAccount);
                        peerSearchQuery = "";
                        onPrivacyStateUpdated();
                        BulletinFactory.of(this).createSimpleBulletin(
                                R.raw.ic_delete,
                                LocaleController.getString(R.string.MirrlyPhonePeersResetDone)
                        ).show();
                    }
            );
        } else if (item.object instanceof MirrlyPhonePrivacyManager.PeerRule) {
            MirrlyPhonePrivacyManager.PeerRule rule = (MirrlyPhonePrivacyManager.PeerRule) item.object;
            TLRPC.User user = getMessagesController().getUser(rule.userId);
            MirrlyPhonePrivacySheets.showPeerRuleSheet(
                    this,
                    getResourceProvider(),
                    currentAccount,
                    user,
                    rule.userId,
                    rule.cachedName,
                    this::onPrivacyStateUpdated
            );
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item == null || view == null || !(item.object instanceof MirrlyPhonePrivacyManager.PeerRule)) {
            return false;
        }
        MirrlyPhonePrivacyManager.PeerRule rule = (MirrlyPhonePrivacyManager.PeerRule) item.object;
        TLRPC.User user = getMessagesController().getUser(rule.userId);
        ItemOptions options = ItemOptions.makeOptions(this, view);
        options.add(R.drawable.msg_edit, LocaleController.getString(R.string.MirrlyPhonePeerEditAction), () ->
                MirrlyPhonePrivacySheets.showPeerRuleSheet(
                        this,
                        getResourceProvider(),
                        currentAccount,
                        user,
                        rule.userId,
                        rule.cachedName,
                        this::onPrivacyStateUpdated
                ));
        if (rule.mode == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF
                && !rule.alsoSpoiler
                && !TextUtils.isEmpty(rule.customPhone)) {
            String copyVal = MirrlyPhonePrivacyManager.formatDisplayPhone(rule.customPhone, rule.autoFormat);
            options.add(R.drawable.msg_copy, LocaleController.getString(R.string.MirrlyPhonePeerCopyAction), () ->
                    MirrlyUiKit.copyTextWithBulletin(
                            this,
                            copyVal,
                            LocaleController.getString(R.string.PhoneCopied),
                            null,
                            getResourceProvider()
                    ));
        }
        options.add(R.drawable.msg_delete, LocaleController.getString(R.string.MirrlyPhonePeerDeleteAction), true, () -> {
            MirrlyPhonePrivacyManager.removePeerRule(currentAccount, rule.userId);
            onPrivacyStateUpdated();
            BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.ic_delete,
                    LocaleController.getString(R.string.MirrlyPhonePeerRemovedToast)
            ).show();
        });
        options.show();
        return true;
    }

    private void onPrivacyStateUpdated() {
        previewTempRevealed = MirrlyPhonePrivacyManager.isTempRevealEffective(currentAccount, previewTempRevealed);
        refreshList(true);
        refreshHero();
        scheduleCountdownTickIfNeeded();
    }

    private void openContactPickerForRule() {
        Bundle args = new Bundle();
        args.putBoolean("onlyUsers", true);
        args.putBoolean("allowUsernameSearch", true);
        args.putBoolean("allowSelf", false);
        args.putBoolean("allowBots", false);
        args.putBoolean("destroyAfterSelect", true);
        args.putBoolean("returnAsResult", true);
        ContactsActivity contactsActivity = new ContactsActivity(args);
        contactsActivity.setDelegate((user, param, activity) -> {
            if (user == null || user.self) {
                return;
            }
            MirrlyPhonePrivacySheets.showPeerRuleSheet(
                    this,
                    getResourceProvider(),
                    currentAccount,
                    user,
                    user.id,
                    null,
                    this::onPrivacyStateUpdated
            );
        });
        presentFragment(contactsActivity);
    }

    private void onPreviewScenarioSelected(int scenario) {
        if (previewScenario == scenario) {
            return;
        }
        previewScenario = scenario;
        refreshList(true);
    }

    private void togglePreviewReveal() {
        PreviewPayload payload = buildPreviewPayload();
        MirrlyPhonePrivacyManager.ResolvedPhone active = payload.profileResolved;
        if (!active.canEyeToggle) {
            BulletinFactory.of(this).createErrorBulletin(
                    LocaleController.getString(R.string.MirrlyPhoneEyeDisabledHint)
            ).show();
            return;
        }
        boolean nextRevealed = !MirrlyPhonePrivacyManager.isTempRevealEffective(currentAccount, previewTempRevealed);
        previewTempRevealed = nextRevealed;
        if (nextRevealed) {
            MirrlyPhonePrivacyManager.grantTempReveal(currentAccount);
        } else {
            MirrlyPhonePrivacyManager.revokeTempReveal(currentAccount);
        }
        scheduleCountdownTickIfNeeded();
        refreshList(true);
    }

    private PreviewPayload buildPreviewPayload() {
        boolean effectiveRevealed = MirrlyPhonePrivacyManager.isTempRevealEffective(currentAccount, previewTempRevealed);
        int remainingSec = MirrlyPhonePrivacyManager.getTempRevealRemainingSec(currentAccount);
        boolean isDark = getResourceProvider() != null ? getResourceProvider().isDark() : Theme.isCurrentThemeDark();
        if (previewScenario == PREVIEW_SELF) {
            TLRPC.User selfUser = getUserConfig().getCurrentUser();
            String headerName = MirrlyPhonePrivacyManager.resolveUserDisplayName(selfUser, getUserConfig().getClientUserId());
            MirrlyPhonePrivacyManager.ResolvedPhone settingsResolved = MirrlyPhonePrivacyManager.resolveSelfPhone(
                    currentAccount, selfUser, effectiveRevealed, MirrlyPhonePrivacyManager.SCOPE_SETTINGS_HEADER
            );
            MirrlyPhonePrivacyManager.ResolvedPhone profileResolved = MirrlyPhonePrivacyManager.resolveSelfPhone(
                    currentAccount, selfUser, effectiveRevealed, MirrlyPhonePrivacyManager.SCOPE_PROFILE
            );
            MirrlyPhonePrivacyManager.ResolvedPhone unrevealedProfile = MirrlyPhonePrivacyManager.resolveSelfPhone(
                    currentAccount, selfUser, false, MirrlyPhonePrivacyManager.SCOPE_PROFILE
            );
            String sig = buildPreviewSignature(PREVIEW_SELF, effectiveRevealed, isDark, settingsResolved, profileResolved);
            return new PreviewPayload(
                    PREVIEW_SELF,
                    headerName,
                    LocaleController.getString(R.string.MirrlyPhonePreviewSettingsLabel),
                    LocaleController.getString(R.string.MirrlyPhonePreviewProfileLabel),
                    settingsResolved,
                    profileResolved,
                    unrevealedProfile,
                    effectiveRevealed,
                    remainingSec,
                    sig
            );
        }

        if (previewScenario == PREVIEW_CONTACT) {
            TLRPC.User sampleContact = findSampleContactWithPhone();
            if (sampleContact != null) {
                String contactName = MirrlyPhonePrivacyManager.resolveUserDisplayName(sampleContact, sampleContact.id);
                MirrlyPhonePrivacyManager.ResolvedPhone cardsResolved = MirrlyPhonePrivacyManager.resolveUserPhone(
                        currentAccount, sampleContact, null, effectiveRevealed, MirrlyPhonePrivacyManager.SCOPE_FALLBACK_AND_CARDS
                );
                MirrlyPhonePrivacyManager.ResolvedPhone profileResolved = MirrlyPhonePrivacyManager.resolveUserPhone(
                        currentAccount, sampleContact, null, effectiveRevealed, MirrlyPhonePrivacyManager.SCOPE_PROFILE
                );
                MirrlyPhonePrivacyManager.ResolvedPhone unrevealedProfile = MirrlyPhonePrivacyManager.resolveUserPhone(
                        currentAccount, sampleContact, null, false, MirrlyPhonePrivacyManager.SCOPE_PROFILE
                );
                String sig = buildPreviewSignature(PREVIEW_CONTACT, effectiveRevealed, isDark, cardsResolved, profileResolved);
                return new PreviewPayload(
                        PREVIEW_CONTACT,
                        contactName,
                        LocaleController.getString(R.string.MirrlyPhoneScopeFallback),
                        LocaleController.getString(R.string.MirrlyPhonePreviewProfileLabel),
                        cardsResolved,
                        profileResolved,
                        unrevealedProfile,
                        effectiveRevealed,
                        remainingSec,
                        sig
                );
            }
            int contactPolicy = MirrlyPhonePrivacyManager.getContactDefaultPolicy(currentAccount);
            MirrlyPhonePrivacyManager.ResolvedPhone cardSynthetic = MirrlyPhonePrivacyManager.resolveSamplePolicyPhone(currentAccount, "79991234567", contactPolicy, effectiveRevealed);
            MirrlyPhonePrivacyManager.ResolvedPhone profileSynthetic = MirrlyPhonePrivacyManager.resolveSamplePolicyPhone(currentAccount, "79991234567", contactPolicy, effectiveRevealed);
            MirrlyPhonePrivacyManager.ResolvedPhone unrevealedSynthetic = MirrlyPhonePrivacyManager.resolveSamplePolicyPhone(currentAccount, "79991234567", contactPolicy, false);
            String sig = buildPreviewSignature(PREVIEW_CONTACT, effectiveRevealed, isDark, cardSynthetic, profileSynthetic);
            return new PreviewPayload(
                    PREVIEW_CONTACT,
                    LocaleController.getString(R.string.MirrlyPhonePreviewContact),
                    LocaleController.getString(R.string.MirrlyPhoneScopeFallback),
                    LocaleController.getString(R.string.MirrlyPhonePreviewProfileLabel),
                    cardSynthetic,
                    profileSynthetic,
                    unrevealedSynthetic,
                    effectiveRevealed,
                    remainingSec,
                    sig
            );
        }

        TLRPC.TL_user syntheticStranger = new TLRPC.TL_user();
        syntheticStranger.id = -900001L;
        syntheticStranger.first_name = LocaleController.getString(R.string.MirrlyPhonePreviewStranger);
        syntheticStranger.phone = "79990004242";
        MirrlyPhonePrivacyManager.ResolvedPhone cardsResolved = MirrlyPhonePrivacyManager.resolveUserPhone(
                currentAccount, syntheticStranger, null, effectiveRevealed, MirrlyPhonePrivacyManager.SCOPE_FALLBACK_AND_CARDS
        );
        MirrlyPhonePrivacyManager.ResolvedPhone profileResolved = MirrlyPhonePrivacyManager.resolveUserPhone(
                currentAccount, syntheticStranger, null, effectiveRevealed, MirrlyPhonePrivacyManager.SCOPE_PROFILE
        );
        MirrlyPhonePrivacyManager.ResolvedPhone unrevealedProfile = MirrlyPhonePrivacyManager.resolveUserPhone(
                currentAccount, syntheticStranger, null, false, MirrlyPhonePrivacyManager.SCOPE_PROFILE
        );
        String sig = buildPreviewSignature(PREVIEW_STRANGER, effectiveRevealed, isDark, cardsResolved, profileResolved);
        return new PreviewPayload(
                PREVIEW_STRANGER,
                syntheticStranger.first_name,
                LocaleController.getString(R.string.MirrlyPhoneScopeFallback),
                LocaleController.getString(R.string.MirrlyPhonePreviewProfileLabel),
                cardsResolved,
                profileResolved,
                unrevealedProfile,
                effectiveRevealed,
                remainingSec,
                sig
        );
    }

    @Nullable
    private TLRPC.User findSampleContactWithPhone() {
        ArrayList<TLRPC.TL_contact> contacts = ContactsController.getInstance(currentAccount).contacts;
        if (contacts == null) {
            return null;
        }
        for (int i = 0; i < contacts.size(); i++) {
            TLRPC.TL_contact contact = contacts.get(i);
            if (contact == null) {
                continue;
            }
            TLRPC.User u = getMessagesController().getUser(contact.user_id);
            if (u != null && !u.self && !u.bot && !u.support && !TextUtils.isEmpty(u.phone)) {
                return u;
            }
        }
        return null;
    }

    /**
     * Builds a deterministic signature for DiffUtil so preview card avoids unnecessary rebinds.
     */
    private String buildPreviewSignature(
            int scenario,
            boolean effectiveRevealed,
            boolean isDark,
            MirrlyPhonePrivacyManager.ResolvedPhone settingsResolved,
            MirrlyPhonePrivacyManager.ResolvedPhone profileResolved
    ) {
        return scenario + "|" + effectiveRevealed + "|" + isDark
                + "|" + settingsResolved.plainDisplayText
                + "|" + profileResolved.plainDisplayText
                + "|" + profileResolved.spoilered + "|" + profileResolved.masked + "|" + profileResolved.spoofed + "|" + profileResolved.hiddenLabel
                + "|" + profileResolved.isFragmentNumber + "|" + profileResolved.canEyeToggle + "|" + profileResolved.copyBlockedByPolicy
                + "|" + MirrlyPhonePrivacyManager.getOwnScopeMask(currentAccount)
                + "|" + MirrlyPhonePrivacyManager.getAutoRehideTimeoutSec(currentAccount)
                + "|" + MirrlyPhonePrivacyManager.getPartialMaskCharIndex(currentAccount)
                + "|" + MirrlyPhonePrivacyManager.getPartialMaskTailDigits(currentAccount)
                + "|" + MirrlyPhonePrivacyManager.isPartialMaskShowCountry(currentAccount);
    }

    private static final class PreviewPayload {
        final int scenario;
        final String topPrimaryText;
        final String topCaptionText;
        final String bottomCaptionText;
        final MirrlyPhonePrivacyManager.ResolvedPhone topResolved;
        final MirrlyPhonePrivacyManager.ResolvedPhone profileResolved;
        final MirrlyPhonePrivacyManager.ResolvedPhone unrevealedProfileResolved;
        final boolean effectiveRevealed;
        final int remainingSec;
        final String signature;

        PreviewPayload(
                int scenario,
                String topPrimaryText,
                String topCaptionText,
                String bottomCaptionText,
                MirrlyPhonePrivacyManager.ResolvedPhone topResolved,
                MirrlyPhonePrivacyManager.ResolvedPhone profileResolved,
                MirrlyPhonePrivacyManager.ResolvedPhone unrevealedProfileResolved,
                boolean effectiveRevealed,
                int remainingSec,
                String signature
        ) {
            this.scenario = scenario;
            this.topPrimaryText = topPrimaryText;
            this.topCaptionText = topCaptionText;
            this.bottomCaptionText = bottomCaptionText;
            this.topResolved = topResolved;
            this.profileResolved = profileResolved;
            this.unrevealedProfileResolved = unrevealedProfileResolved;
            this.effectiveRevealed = effectiveRevealed;
            this.remainingSec = remainingSec;
            this.signature = signature;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PreviewPayload)) return false;
            return Objects.equals(signature, ((PreviewPayload) o).signature);
        }

        @Override
        public int hashCode() {
            return Objects.hash(signature);
        }
    }

    // =========================================================================================
    // Interactive Live Preview Cell
    // =========================================================================================

    public static class PhonePrivacyPreviewCell extends LinearLayout implements Theme.Colorable {

        private final MirrlyProfileSettingsActivity host;
        private final Theme.ResourcesProvider resourcesProvider;

        private final TextView chipSelf;
        private final TextView chipContact;
        private final TextView chipStranger;
        private final TextView timerPillView;
        private final TextView fragmentBadgeView;
        private final TextView statusBadgeView;

        private final LinearLayout topBox;
        private final TextView topLabelView;
        private final TextView topTitleView;
        private final TextView topPhoneView;

        private final LinearLayout profileBox;
        private final SpoilersTextView profilePhoneView;
        private final TextView profileCaptionView;
        private final FrameLayout eyeBtn;
        private final MirrlyPhoneEyeDrawable eyeDrawable;

        @Nullable
        private PreviewPayload boundPayload;

        public PhonePrivacyPreviewCell(Context context, MirrlyProfileSettingsActivity host, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.host = host;
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setPadding(dp(14), dp(12), dp(14), dp(14));

            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout chipsGroup = new LinearLayout(context);
            chipsGroup.setOrientation(HORIZONTAL);
            chipsGroup.setGravity(Gravity.CENTER_VERTICAL);

            chipSelf = createScenarioChip(context, R.string.MirrlyPhonePreviewSelf, PREVIEW_SELF);
            chipContact = createScenarioChip(context, R.string.MirrlyPhonePreviewContact, PREVIEW_CONTACT);
            chipStranger = createScenarioChip(context, R.string.MirrlyPhonePreviewStranger, PREVIEW_STRANGER);

            chipsGroup.addView(chipSelf, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 28, 0, 0, 4, 0));
            chipsGroup.addView(chipContact, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 28, 0, 0, 4, 0));
            chipsGroup.addView(chipStranger, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 28));

            LinearLayout badgesGroup = new LinearLayout(context);
            badgesGroup.setOrientation(HORIZONTAL);
            badgesGroup.setGravity(Gravity.CENTER_VERTICAL);

            timerPillView = createCompactBadge(context);
            timerPillView.setVisibility(GONE);
            fragmentBadgeView = createCompactBadge(context);
            fragmentBadgeView.setText("+888");
            fragmentBadgeView.setVisibility(GONE);
            statusBadgeView = createCompactBadge(context);
            statusBadgeView.setMaxWidth(dp(112));

            badgesGroup.addView(timerPillView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 5, 0));
            badgesGroup.addView(fragmentBadgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 5, 0));
            badgesGroup.addView(statusBadgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

            if (LocaleController.isRTL) {
                headerRow.addView(badgesGroup, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
                headerRow.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
                headerRow.addView(chipsGroup, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            } else {
                headerRow.addView(chipsGroup, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
                headerRow.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
                headerRow.addView(badgesGroup, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            }
            addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

            // Top sub-card (Settings header or Chat/Card preview)
            topBox = new LinearLayout(context);
            topBox.setOrientation(VERTICAL);
            topBox.setPadding(dp(12), dp(9), dp(12), dp(9));

            topLabelView = new TextView(context);
            topLabelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            topLabelView.setTypeface(AndroidUtilities.bold());
            topLabelView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            topTitleView = new TextView(context);
            topTitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            topTitleView.setTypeface(AndroidUtilities.bold());
            topTitleView.setSingleLine(true);
            topTitleView.setEllipsize(TextUtils.TruncateAt.END);
            topTitleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            topPhoneView = new TextView(context);
            topPhoneView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            topPhoneView.setSingleLine(true);
            topPhoneView.setEllipsize(TextUtils.TruncateAt.END);
            topPhoneView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            topBox.addView(topLabelView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 3));
            topBox.addView(topTitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 1));
            topBox.addView(topPhoneView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            addView(topBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

            // Bottom sub-card (Profile row with animated SpoilersTextView + Eye peek button)
            profileBox = new LinearLayout(context);
            profileBox.setOrientation(HORIZONTAL);
            profileBox.setGravity(Gravity.CENTER_VERTICAL);
            profileBox.setPadding(dp(12), dp(10), dp(10), dp(10));
            ScaleStateListAnimator.apply(profileBox, 0.015f, 1.2f);

            LinearLayout profileTextCol = new LinearLayout(context);
            profileTextCol.setOrientation(VERTICAL);

            profilePhoneView = new SpoilersTextView(context, false, resourcesProvider);
            profilePhoneView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            profilePhoneView.setSingleLine(true);
            profilePhoneView.setEllipsize(TextUtils.TruncateAt.END);
            profilePhoneView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            profileCaptionView = new TextView(context);
            profileCaptionView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            profileCaptionView.setSingleLine(true);
            profileCaptionView.setEllipsize(TextUtils.TruncateAt.END);
            profileCaptionView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            profileTextCol.addView(profilePhoneView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));
            profileTextCol.addView(profileCaptionView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            eyeBtn = new FrameLayout(context);
            eyeDrawable = new MirrlyPhoneEyeDrawable(20);
            ImageView eyeIcon = new ImageView(context);
            eyeIcon.setScaleType(ImageView.ScaleType.CENTER);
            eyeIcon.setImageDrawable(eyeDrawable);
            eyeBtn.addView(eyeIcon, LayoutHelper.createFrame(24, 24, Gravity.CENTER));
            ScaleStateListAnimator.apply(eyeBtn, 0.05f, 1.2f);
            eyeBtn.setOnClickListener(v -> onEyePressed());

            if (LocaleController.isRTL) {
                profileBox.addView(eyeBtn, LayoutHelper.createLinear(36, 36, 0, 0, 8, 0));
                profileBox.addView(profileTextCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            } else {
                profileBox.addView(profileTextCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                profileBox.addView(eyeBtn, LayoutHelper.createLinear(36, 36, 8, 0, 0, 0));
            }

            profileBox.setOnClickListener(v -> onProfileBoxPressed());
            addView(profileBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            MirrlyUiKit.attachDisallowInterceptTouch(chipSelf);
            MirrlyUiKit.attachDisallowInterceptTouch(chipContact);
            MirrlyUiKit.attachDisallowInterceptTouch(chipStranger);
            MirrlyUiKit.attachDisallowInterceptTouch(eyeBtn);

            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        private TextView createScenarioChip(Context context, int textRes, int scenario) {
            TextView tv = new TextView(context);
            tv.setText(LocaleController.getString(textRes));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            tv.setTypeface(AndroidUtilities.bold());
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(dp(9), dp(4), dp(9), dp(4));
            ScaleStateListAnimator.apply(tv, 0.04f, 1.2f);
            tv.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                host.onPreviewScenarioSelected(scenario);
            });
            return tv;
        }

        private TextView createCompactBadge(Context context) {
            TextView tv = new TextView(context);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            tv.setTypeface(AndroidUtilities.bold());
            tv.setPadding(dp(8), dp(3), dp(8), dp(3));
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            return tv;
        }

        private void onEyePressed() {
            if (boundPayload == null) {
                return;
            }
            if (!boundPayload.profileResolved.canEyeToggle) {
                AndroidUtilities.shakeView(eyeBtn);
                eyeBtn.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                BulletinFactory.of(host).createErrorBulletin(
                        LocaleController.getString(R.string.MirrlyPhoneEyeDisabledHint)
                ).show();
                return;
            }
            eyeBtn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            host.togglePreviewReveal();
        }

        private void onProfileBoxPressed() {
            if (boundPayload == null) {
                return;
            }
            MirrlyPhonePrivacyManager.ResolvedPhone active = boundPayload.profileResolved;
            if (active.copyBlockedByPolicy) {
                AndroidUtilities.shakeView(profileBox);
                profileBox.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                BulletinFactory.of(host).createErrorBulletin(
                        LocaleController.getString(R.string.MirrlyPhoneCopyBlockedToast)
                ).show();
                return;
            }
            if (active.canCopy && !TextUtils.isEmpty(active.copyValue)) {
                MirrlyUiKit.copyTextWithBulletin(
                        host,
                        active.copyValue,
                        LocaleController.getString(R.string.PhoneCopied),
                        null,
                        resourcesProvider
                );
                return;
            }
            if (active.canEyeToggle) {
                profileBox.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                host.togglePreviewReveal();
            } else {
                AndroidUtilities.shakeView(profileBox);
                BulletinFactory.of(host).createErrorBulletin(
                        LocaleController.getString(R.string.MirrlyPhoneEyeDisabledHint)
                ).show();
            }
        }

        public void bind(@NonNull PreviewPayload payload, boolean animated) {
            boolean scenarioChanged = boundPayload == null || boundPayload.scenario != payload.scenario;
            boolean revealChanged = boundPayload != null && boundPayload.effectiveRevealed != payload.effectiveRevealed;
            boundPayload = payload;

            styleChip(chipSelf, payload.scenario == PREVIEW_SELF);
            styleChip(chipContact, payload.scenario == PREVIEW_CONTACT);
            styleChip(chipStranger, payload.scenario == PREVIEW_STRANGER);

            topLabelView.setText(payload.topCaptionText);
            topTitleView.setText(payload.topPrimaryText);
            topPhoneView.setText(payload.topResolved.plainDisplayText);

            MirrlyPhonePrivacyManager.ResolvedPhone pr = payload.profileResolved;
            MirrlyPhonePrivacyManager.ResolvedPhone unrev = payload.unrevealedProfileResolved;

            boolean sameTextSpoilerAnimation = unrev.spoilered && !unrev.spoofed && !pr.spoofed;
            if (sameTextSpoilerAnimation) {
                if (!TextUtils.equals(profilePhoneView.getText(), unrev.displayText)) {
                    profilePhoneView.setText(unrev.displayText);
                }
                if (payload.effectiveRevealed && !profilePhoneView.isSpoilersRevealed() && !profilePhoneView.isSpoilerAnimating()) {
                    if (animated && !scenarioChanged) {
                        profilePhoneView.revealAt(profilePhoneView.getWidth() * 0.5f, profilePhoneView.getHeight() * 0.5f);
                    } else {
                        profilePhoneView.setSpoilersRevealedImmediate(true);
                    }
                } else if (!payload.effectiveRevealed && (profilePhoneView.isSpoilersRevealed() || profilePhoneView.isSpoilerAnimating())) {
                    if (animated && !scenarioChanged) {
                        profilePhoneView.hideWithRipple(profilePhoneView.getWidth() * 0.5f, profilePhoneView.getHeight() * 0.5f);
                    } else {
                        profilePhoneView.setSpoilersRevealedImmediate(false);
                    }
                }
            } else {
                profilePhoneView.setSpoilersRevealedImmediate(false);
                profilePhoneView.setText(pr.displayText);
            }

            if (pr.copyBlockedByPolicy && pr.canEyeToggle) {
                profileCaptionView.setText(payload.effectiveRevealed
                        ? LocaleController.getString(R.string.MirrlyPhoneCopyBlockedToast)
                        : payload.bottomCaptionText + " • " + LocaleController.getString(R.string.MirrlyPhoneShowDesc));
            } else if (pr.canCopy) {
                profileCaptionView.setText(payload.bottomCaptionText + " • " + LocaleController.getString(R.string.MirrlyPhoneTapToCopyHint));
            } else if (pr.canEyeToggle) {
                profileCaptionView.setText(payload.bottomCaptionText + " • " + LocaleController.getString(R.string.MirrlyPhoneShowDesc));
            } else {
                profileCaptionView.setText(payload.bottomCaptionText);
            }

            boolean isProtected = pr.spoilered || pr.masked || pr.spoofed || pr.hiddenLabel || pr.isCustomRule;
            if (pr.canEyeToggle) {
                eyeBtn.setVisibility(VISIBLE);
                eyeBtn.setAlpha(1f);
                eyeDrawable.setSlashed(payload.effectiveRevealed, animated && revealChanged);
                eyeBtn.setContentDescription(LocaleController.getString(
                        payload.effectiveRevealed ? R.string.MirrlyPhoneHideDesc : R.string.MirrlyPhoneShowDesc
                ));
            } else if (isProtected && payload.scenario == PREVIEW_SELF) {
                eyeBtn.setVisibility(VISIBLE);
                eyeBtn.setAlpha(0.4f);
                eyeDrawable.setSlashed(false, false);
                eyeBtn.setContentDescription(LocaleController.getString(R.string.MirrlyPhoneEyeDisabledHint));
            } else {
                eyeBtn.setVisibility(GONE);
            }

            fragmentBadgeView.setVisibility(pr.isFragmentNumber ? VISIBLE : GONE);
            updateStatusBadge(pr);
            refreshCountdownPill();
            updateColors();
        }

        public void refreshCountdownPill() {
            int remaining = MirrlyPhonePrivacyManager.getTempRevealRemainingSec(host.currentAccount);
            if (remaining > 0) {
                timerPillView.setVisibility(VISIBLE);
                timerPillView.setText(LocaleController.formatString(R.string.MirrlyPhonePreviewTimerPill, remaining));
            } else {
                timerPillView.setVisibility(GONE);
            }
        }

        private void updateStatusBadge(@NonNull MirrlyPhonePrivacyManager.ResolvedPhone pr) {
            int accentColor;
            int badgeRes;
            if (pr.spoofed && pr.spoilered) {
                badgeRes = R.string.MirrlyPhonePeerBadgeSpoofSpoiler;
                accentColor = Theme.getColor(Theme.key_color_orange, resourcesProvider);
            } else if (pr.spoofed) {
                badgeRes = R.string.MirrlyPhonePreviewBadgeSpoofed;
                accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            } else if (pr.spoilered) {
                badgeRes = R.string.MirrlyPhonePreviewBadgeSpoiler;
                accentColor = Theme.getColor(Theme.key_color_purple, resourcesProvider);
            } else if (pr.masked) {
                badgeRes = R.string.MirrlyPhonePreviewBadgeMasked;
                accentColor = Theme.getColor(Theme.key_color_orange, resourcesProvider);
            } else if (pr.hiddenLabel) {
                badgeRes = R.string.MirrlyPhonePreviewBadgeHidden;
                accentColor = Theme.getColor(Theme.key_color_red, resourcesProvider);
            } else {
                badgeRes = R.string.MirrlyPhonePreviewBadgeVisible;
                accentColor = Theme.getColor(Theme.key_color_green, resourcesProvider);
            }
            statusBadgeView.setText(LocaleController.getString(badgeRes));
            statusBadgeView.setTextColor(accentColor);
            statusBadgeView.setBackground(Theme.createRoundRectDrawable(
                    dp(8),
                    ColorUtils.setAlphaComponent(accentColor, 0x24)
            ));
        }

        private void styleChip(TextView chip, boolean selected) {
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int subColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
            if (selected) {
                chip.setTextColor(accent);
                chip.setBackground(Theme.createRoundRectDrawable(dp(10), ColorUtils.setAlphaComponent(accent, 0x26)));
            } else {
                chip.setTextColor(subColor);
                chip.setBackground(Theme.createRoundRectDrawable(dp(10), ColorUtils.setAlphaComponent(subColor, 0x16)));
            }
        }

        @Override
        public void updateColors() {
            int textPrimary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int textSecondary = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);

            int subFill = ColorUtils.setAlphaComponent(textPrimary, 0x0B);
            int subRim = MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider);
            topBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, subFill, subRim, resourcesProvider, false));
            profileBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, subFill, subRim, resourcesProvider, true));

            topLabelView.setTextColor(accent);
            topTitleView.setTextColor(textPrimary);
            topPhoneView.setTextColor(textSecondary);

            profilePhoneView.setTextColor(textPrimary);
            profileCaptionView.setTextColor(textSecondary);
            eyeDrawable.setColor(accent);

            int timerColor = Theme.getColor(Theme.key_color_orange, resourcesProvider);
            timerPillView.setTextColor(timerColor);
            timerPillView.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(timerColor, 0x24)));

            fragmentBadgeView.setTextColor(accent);
            fragmentBadgeView.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(accent, 0x22)));

            if (boundPayload != null) {
                styleChip(chipSelf, boundPayload.scenario == PREVIEW_SELF);
                styleChip(chipContact, boundPayload.scenario == PREVIEW_CONTACT);
                styleChip(chipStranger, boundPayload.scenario == PREVIEW_STRANGER);
                updateStatusBadge(boundPayload.profileResolved);
            }
        }

        public static class Factory extends UItem.UItemFactory<PhonePrivacyPreviewCell> {
            static {
                setup(new Factory());
            }

            @Override
            public PhonePrivacyPreviewCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                MirrlyProfileSettingsActivity host = listView instanceof MirrlyUiKit.HeroCardView.HostProvider
                        && ((MirrlyUiKit.HeroCardView.HostProvider) listView).getMirrlyHeroHost() instanceof MirrlyProfileSettingsActivity
                        ? (MirrlyProfileSettingsActivity) ((MirrlyUiKit.HeroCardView.HostProvider) listView).getMirrlyHeroHost()
                        : null;
                return new PhonePrivacyPreviewCell(context, host, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (view instanceof PhonePrivacyPreviewCell && item.object instanceof PreviewPayload) {
                    ((PhonePrivacyPreviewCell) view).bind((PreviewPayload) item.object, true);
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

            public static UItem of(int id, PreviewPayload payload) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = payload;
                return item;
            }
        }
    }

    // =========================================================================================
    // Persistent Search Input Cell for Peer Rules (keeps focus & text during DiffUtil updates)
    // =========================================================================================

    public static class PeerSearchCell extends FrameLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final LinearLayout container;
        private final ImageView iconView;
        private final EditTextBoldCursor editText;
        private final ImageView clearView;
        private boolean suppressWatcher = false;

        public PeerSearchCell(Context context, @Nullable MirrlyProfileSettingsActivity host, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setPadding(dp(14), dp(8), dp(14), dp(8));

            container = new LinearLayout(context);
            container.setOrientation(LinearLayout.HORIZONTAL);
            container.setGravity(Gravity.CENTER_VERTICAL);
            container.setPadding(dp(12), dp(4), dp(8), dp(4));

            iconView = new ImageView(context);
            iconView.setImageResource(R.drawable.msg_search);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);

            editText = new EditTextBoldCursor(context);
            editText.setBackground(null);
            editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            editText.setHint(LocaleController.getString(R.string.MirrlyPhonePeerSearchHint));
            editText.setSingleLine(true);
            editText.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            editText.setCursorSize(dp(18));
            editText.setCursorWidth(1.5f);
            editText.setGravity(LocaleController.isRTL ? (Gravity.RIGHT | Gravity.CENTER_VERTICAL) : (Gravity.LEFT | Gravity.CENTER_VERTICAL));
            editText.setPadding(dp(4), dp(6), dp(4), dp(6));

            clearView = new ImageView(context);
            clearView.setImageResource(R.drawable.msg_close);
            clearView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            clearView.setVisibility(GONE);
            clearView.setOnClickListener(v -> editText.setText(""));

            editText.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    String q = s != null ? s.toString() : "";
                    clearView.setVisibility(TextUtils.isEmpty(q) ? GONE : VISIBLE);
                    if (suppressWatcher || host == null) {
                        return;
                    }
                    if (!TextUtils.equals(host.peerSearchQuery, q)) {
                        host.peerSearchQuery = q;
                        host.refreshList(true);
                    }
                }
            });

            if (LocaleController.isRTL) {
                container.addView(clearView, LayoutHelper.createLinear(28, 28, 0, 0, 6, 0));
                container.addView(editText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                container.addView(iconView, LayoutHelper.createLinear(20, 20, 8, 0, 0, 0));
            } else {
                container.addView(iconView, LayoutHelper.createLinear(20, 20, 0, 0, 8, 0));
                container.addView(editText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                container.addView(clearView, LayoutHelper.createLinear(28, 28, 6, 0, 0, 0));
            }

            addView(container, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        public void syncQueryIfNeeded(String expectedQuery) {
            if (!TextUtils.equals(editText.getText(), expectedQuery)) {
                suppressWatcher = true;
                editText.setText(expectedQuery != null ? expectedQuery : "");
                if (!TextUtils.isEmpty(expectedQuery)) {
                    editText.setSelection(expectedQuery.length());
                }
                suppressWatcher = false;
            }
        }

        @Override
        public void updateColors() {
            int textPrimary = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int textSecondary = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int fill = ColorUtils.setAlphaComponent(textPrimary, 0x0A);
            int rim = MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider);
            container.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, fill, rim, resourcesProvider, false));
            iconView.setColorFilter(new PorterDuffColorFilter(textSecondary, PorterDuff.Mode.SRC_IN));
            clearView.setColorFilter(new PorterDuffColorFilter(textSecondary, PorterDuff.Mode.SRC_IN));
            editText.setTextColor(textPrimary);
            editText.setHintTextColor(textSecondary);
            editText.setCursorColor(accent);
        }

        public static class Factory extends UItem.UItemFactory<PeerSearchCell> {
            static {
                setup(new Factory());
            }

            @Override
            public PeerSearchCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                MirrlyProfileSettingsActivity host = listView instanceof MirrlyUiKit.HeroCardView.HostProvider
                        && ((MirrlyUiKit.HeroCardView.HostProvider) listView).getMirrlyHeroHost() instanceof MirrlyProfileSettingsActivity
                        ? (MirrlyProfileSettingsActivity) ((MirrlyUiKit.HeroCardView.HostProvider) listView).getMirrlyHeroHost()
                        : null;
                return new PeerSearchCell(context, host, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (view instanceof PeerSearchCell && item.object instanceof MirrlyProfileSettingsActivity) {
                    ((PeerSearchCell) view).syncQueryIfNeeded(((MirrlyProfileSettingsActivity) item.object).peerSearchQuery);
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
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            public static UItem of(int id, MirrlyProfileSettingsActivity host) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = host;
                return item;
            }
        }
    }

    // =========================================================================================
    // Per-User Rule Cell (Supports SpoilersTextView, Avatar, Badges & Long-Press Menu)
    // =========================================================================================

    public static class PeerRuleCell extends LinearLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final BackupImageView avatarView;
        private final AvatarDrawable avatarDrawable = new AvatarDrawable();
        private final TextView titleView;
        private final SpoilersTextView subtitleView;
        private final TextView badgeView;
        private int lastMode = MirrlyPhonePrivacyManager.PEER_MODE_DEFAULT;
        private boolean lastAlsoSpoiler = false;
        private boolean divider = false;

        public PeerRuleCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(16), dp(9), dp(16), dp(9));
            setWillNotDraw(false);

            avatarView = new BackupImageView(context);
            avatarView.setRoundRadius(dp(20));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(VERTICAL);

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            subtitleView = new SpoilersTextView(context, false, resourcesProvider);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            subtitleView.setSingleLine(true);
            subtitleView.setEllipsize(TextUtils.TruncateAt.END);
            subtitleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            textCol.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));
            textCol.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            badgeView = new TextView(context);
            badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            badgeView.setTypeface(AndroidUtilities.bold());
            badgeView.setPadding(dp(8), dp(3), dp(8), dp(3));
            badgeView.setSingleLine(true);

            if (LocaleController.isRTL) {
                addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 10, 0));
                addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                addView(avatarView, LayoutHelper.createLinear(40, 40, 12, 0, 0, 0));
            } else {
                addView(avatarView, LayoutHelper.createLinear(40, 40, 0, 0, 12, 0));
                addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 10, 0, 0, 0));
            }
            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        public void bind(int account, @NonNull MirrlyPhonePrivacyManager.PeerRule rule, @Nullable TLRPC.User user, boolean divider) {
            this.divider = divider;
            this.lastMode = rule.mode;
            this.lastAlsoSpoiler = rule.alsoSpoiler;

            String name = user != null
                    ? MirrlyPhonePrivacyManager.resolveUserDisplayName(user, rule.userId)
                    : (!TextUtils.isEmpty(rule.cachedName) ? rule.cachedName : ("ID " + rule.userId));
            titleView.setText(name);

            if (user != null) {
                avatarDrawable.setInfo(account, user);
                avatarView.setForUserOrChat(user, avatarDrawable);
            } else {
                avatarDrawable.setInfo(rule.userId, name, null);
                avatarView.setImageDrawable(avatarDrawable);
            }

            subtitleView.setSpoilersRevealedImmediate(false);
            if (rule.mode == MirrlyPhonePrivacyManager.PEER_MODE_FORCE_SHOW) {
                if (user != null && !TextUtils.isEmpty(user.phone)) {
                    subtitleView.setText(PhoneFormat.getInstance().format("+" + user.phone));
                } else {
                    subtitleView.setText(LocaleController.getString(R.string.MirrlyPhonePeerModeForceShow));
                }
                badgeView.setText(LocaleController.getString(R.string.MirrlyPhonePeerBadgeShow));
            } else if (rule.mode == MirrlyPhonePrivacyManager.PEER_MODE_PARTIAL_MASK) {
                if (user != null && !TextUtils.isEmpty(user.phone)) {
                    subtitleView.setText(MirrlyPhonePrivacyManager.formatPartialMaskedPhone(user.phone, account));
                } else {
                    subtitleView.setText(LocaleController.getString(R.string.MirrlyPhonePeerModePartialMask));
                }
                badgeView.setText(LocaleController.getString(R.string.MirrlyPhonePeerBadgeMask));
            } else if (rule.mode == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF) {
                String spoofed = MirrlyPhonePrivacyManager.formatDisplayPhone(rule.customPhone, rule.autoFormat);
                subtitleView.setText(rule.alsoSpoiler ? MirrlyPhonePrivacyManager.applySpoilerSpan(spoofed) : spoofed);
                badgeView.setText(LocaleController.getString(
                        rule.alsoSpoiler ? R.string.MirrlyPhonePeerBadgeSpoofSpoiler : R.string.MirrlyPhonePreviewBadgeSpoofed
                ));
            } else {
                if (user != null && !TextUtils.isEmpty(user.phone)) {
                    String realFormatted = PhoneFormat.getInstance().format("+" + user.phone);
                    subtitleView.setText(MirrlyPhonePrivacyManager.applySpoilerSpan(realFormatted));
                } else {
                    subtitleView.setText(LocaleController.getString(R.string.MirrlyPhonePeerModeSpoiler));
                }
                badgeView.setText(LocaleController.getString(R.string.MirrlyPhonePeerBadgeSpoiler));
            }
            updateColors();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (divider) {
                float startX = LocaleController.isRTL ? 0 : dp(68);
                float endX = LocaleController.isRTL ? (getWidth() - dp(68)) : getWidth();
                canvas.drawLine(startX, getHeight() - 1, endX, getHeight() - 1, Theme.dividerPaint);
            }
        }

        @Override
        public void updateColors() {
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));

            int badgeColor;
            if (lastMode == MirrlyPhonePrivacyManager.PEER_MODE_FORCE_SHOW) {
                badgeColor = Theme.getColor(Theme.key_color_green, resourcesProvider);
            } else if (lastMode == MirrlyPhonePrivacyManager.PEER_MODE_PARTIAL_MASK) {
                badgeColor = Theme.getColor(Theme.key_color_orange, resourcesProvider);
            } else if (lastMode == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF && lastAlsoSpoiler) {
                badgeColor = Theme.getColor(Theme.key_color_orange, resourcesProvider);
            } else if (lastMode == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF) {
                badgeColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            } else {
                badgeColor = Theme.getColor(Theme.key_color_purple, resourcesProvider);
            }
            badgeView.setTextColor(badgeColor);
            badgeView.setBackground(Theme.createRoundRectDrawable(
                    dp(8),
                    ColorUtils.setAlphaComponent(badgeColor, 0x22)
            ));
        }

        public static class Factory extends UItem.UItemFactory<PeerRuleCell> {
            static {
                setup(new Factory());
            }

            @Override
            public PeerRuleCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new PeerRuleCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (view instanceof PeerRuleCell && item.object instanceof MirrlyPhonePrivacyManager.PeerRule) {
                    MirrlyPhonePrivacyManager.PeerRule rule = (MirrlyPhonePrivacyManager.PeerRule) item.object;
                    int account = adapter != null ? adapter.currentAccount : org.telegram.messenger.UserConfig.selectedAccount;
                    TLRPC.User user = org.telegram.messenger.MessagesController.getInstance(account).getUser(rule.userId);
                    ((PeerRuleCell) view).bind(account, rule, user, divider);
                }
            }

            @Override
            public boolean isClickable() {
                return true;
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.viewType == b.viewType && a.longValue == b.longValue;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null
                        && a.viewType == b.viewType
                        && a.longValue == b.longValue
                        && Objects.equals(a.object2, b.object2);
            }

            public static UItem of(
                    int id,
                    @NonNull MirrlyPhonePrivacyManager.PeerRule rule,
                    @Nullable TLRPC.User user,
                    @NonNull String maskSig
            ) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.longValue = rule.userId;
                item.object = rule;
                String userSig = user != null ? (user.first_name + "|" + user.last_name + "|" + user.phone) : "";
                item.object2 = rule.mode + "|" + rule.customPhone + "|" + rule.alsoSpoiler + "|" + rule.autoFormat
                        + "|" + rule.cachedName + "|" + userSig + "|" + maskSig;
                return item;
            }
        }
    }
}
