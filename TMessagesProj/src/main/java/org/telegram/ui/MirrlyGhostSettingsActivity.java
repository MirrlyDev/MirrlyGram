package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.mirrly.MirrlyGhostConfig;
import org.telegram.messenger.mirrly.MirrlyGhostController;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.Switch;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * Dedicated MirrlyGram Ghost Mode settings screen.
 * Provides a live stealth status dashboard, master Ghost Mode switch,
 * global vs per-account profile switching, five lockable stealth parameters
 * (long-press to lock from master toggle), and reset controls.
 */
public class MirrlyGhostSettingsActivity extends MirrlyBaseSettingsFragment
        implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_MASTER_CARD = 2;
    private static final int ID_SCOPE_PICKER = 10;
    private static final int ID_OPT_BASE = 20;
    private static final int ID_CORE_FOOTER = 30;
    private static final int ID_RESET = 40;

    private static final int ID_SENDING_HEADER = 50;
    private static final int ID_READ_ON_SEND = 51;
    private static final int ID_READ_ON_REACTION = 52;
    private static final int ID_READ_ON_POLL = 53;
    private static final int ID_READ_ON_INTERACT_SHADOW = 54;
    private static final int ID_SILENT_SEND_MODE = 55;
    private static final int ID_AUTO_SCHEDULE = 56;
    private static final int ID_AUTO_SCHEDULE_SHADOW = 57;
    private static final int ID_EXTRA_HEADER = 80;
    private static final int ID_KEEP_LOCAL_UNREAD = 81;
    private static final int ID_DONT_SEND_UPLOAD = 82;
    private static final int ID_DONT_SAVE_DRAFTS = 83;
    private static final int ID_EXTRA_SHADOW = 84;

    private static final int ID_OPEN_CONTENT_PRIVACY = 90;
    private static final int ID_PROTECTION_SHADOW = 93;

    private static final int ID_STORIES_HEADER = 60;
    private static final int ID_STORY_WARNING = 61;
    private static final int ID_STORY_WARNING_SHADOW = 62;

    private static final int ID_EXCLUSIONS_HEADER = 70;
    private static final int ID_EXCLUSIONS_ADD = 71;
    private static final int ID_EXCLUSIONS_RESET_ALL = 72;
    private static final int ID_EXCLUSIONS_HINT = 73;
    private static final int ID_EXCLUSION_ITEM_BASE = 2000;

    private static final int[] CORE_OPTION_IDS = new int[]{
            MirrlyGhostConfig.OPTION_DONT_READ_MESSAGES,
            MirrlyGhostConfig.OPTION_DONT_READ_STORIES,
            MirrlyGhostConfig.OPTION_DONT_SEND_ONLINE,
            MirrlyGhostConfig.OPTION_DONT_SEND_TYPING,
            MirrlyGhostConfig.OPTION_SEND_OFFLINE_AFTER_ONLINE
    };

    private static final int[] CORE_OPTION_ICONS = new int[]{
            R.drawable.msg_markread,
            R.drawable.msg_stories_views,
            R.drawable.msg_online,
            R.drawable.msg_edit,
            R.drawable.msg_autodelete
    };

    private static final int[] CORE_OPTION_TITLES = new int[]{
            R.string.MirrlyGhostOptDontReadMessages,
            R.string.MirrlyGhostOptDontReadStories,
            R.string.MirrlyGhostOptDontSendOnline,
            R.string.MirrlyGhostOptDontSendTyping,
            R.string.MirrlyGhostOptAutoOffline
    };

    private static final int[] CORE_CHIP_LABELS = new int[]{
            R.string.MirrlyGhostChipMessages,
            R.string.MirrlyGhostChipStories,
            R.string.MirrlyGhostChipOnline,
            R.string.MirrlyGhostChipTyping,
            R.string.MirrlyGhostChipOffline
    };

    private String editingScopeKey;
    private int editingAccountIndex;
    private boolean selfUpdating = false;
    private int shakeShiftDp = 6;

    @Override
    public boolean onFragmentCreate() {
        MirrlyGhostConfig.load();
        MirrlyGhostConfig.normalizeSingleAccountProfileIfNeeded(currentAccount);
        syncEditingScopeFromConfig();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyGhostModeChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.updateInterfaces);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyGhostModeChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.updateInterfaces);
        super.onFragmentDestroy();
    }

    private void syncEditingScopeFromConfig() {
        if (MirrlyGhostConfig.isUseGlobalProfile() || MirrlyGhostController.getActiveAccountCount() <= 1) {
            editingScopeKey = MirrlyGhostConfig.getGlobalScopeKey();
            editingAccountIndex = -1;
        } else {
            if (!UserConfig.isValidAccount(editingAccountIndex)
                    || !UserConfig.getInstance(editingAccountIndex).isClientActivated()) {
                editingAccountIndex = currentAccount;
            }
            editingScopeKey = MirrlyGhostConfig.buildAccountScopeKey(editingAccountIndex);
        }
    }

    @NonNull
    private String getEditingScopeKey() {
        if (TextUtils.isEmpty(editingScopeKey)) {
            syncEditingScopeFromConfig();
        }
        return editingScopeKey;
    }

    @NonNull
    private String getEditingScopeLabel() {
        if (editingAccountIndex < 0 || MirrlyGhostConfig.isUseGlobalProfile()) {
            return LocaleController.getString(R.string.MirrlyGhostScopeGlobal);
        }
        return MirrlyGhostController.resolveAccountDisplayName(editingAccountIndex);
    }

    private int getNotifyAccountIndex() {
        return editingAccountIndex >= 0 ? editingAccountIndex : currentAccount;
    }

    @NonNull
    private MirrlyGhostConfig.GhostProfile getEditingProfile() {
        return MirrlyGhostConfig.getProfileByScopeKey(getEditingScopeKey());
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlySettingsGhostTitle);
    }

    private CharSequence[] buildHeroSubtitles() {
        MirrlyGhostConfig.GhostProfile profile = getEditingProfile();
        String scopeLabel = getEditingScopeLabel();
        CharSequence pill;
        if (profile.isMasterGhostActive()) {
            pill = LocaleController.formatString(R.string.MirrlyGhostHeroPillActive, scopeLabel);
        } else if (profile.getActiveCoreCount() > 0) {
            pill = LocaleController.formatString(R.string.MirrlyGhostHeroPillPartial, scopeLabel, profile.getActiveCoreCount());
        } else {
            pill = LocaleController.formatString(R.string.MirrlyGhostHeroPillOff, scopeLabel);
        }
        return new CharSequence[]{pill};
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyGhostConfig.load();
        MirrlyGhostConfig.GhostProfile profile = getEditingProfile();

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_private,
                        false,
                        LocaleController.getString(R.string.MirrlySettingsGhostTitle),
                        buildHeroSubtitles(),
                        LocaleController.getString(R.string.MirrlySettingsGhostTitle)
                )
        ));

        items.add(GhostMasterCardCell.Factory.of(
                ID_MASTER_CARD,
                new MasterCardSpec(getEditingScopeKey(), profile, this)
        ));
        items.add(UItem.asShadow(null));

        List<Integer> activeAccounts = MirrlyGhostController.getActiveAccounts();
        if (activeAccounts.size() > 1) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyGhostScopeHeader)));
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_SCOPE_PICKER,
                    R.drawable.msg_groups,
                    LocaleController.getString(R.string.MirrlyGhostScopeRow),
                    null,
                    getEditingScopeLabel()
            ));
            items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyGhostScopeHint)));
        }

        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyGhostCoreHeader)));
        for (int i = 0; i < CORE_OPTION_IDS.length; i++) {
            int option = CORE_OPTION_IDS[i];
            items.add(GhostOptionCell.Factory.of(
                    ID_OPT_BASE + option,
                    new OptionSpec(
                            option,
                            CORE_OPTION_ICONS[i],
                            LocaleController.getString(CORE_OPTION_TITLES[i]),
                            profile.isOptionEnabled(option),
                            profile.isOptionLocked(option),
                            this
                    )
            ));
        }
        items.add(UItem.asShadow(ID_CORE_FOOTER, buildCoreFooterText(profile)));

        // Extended Stealth Behavior (AyuGram parity)
        items.add(UItem.asHeader(ID_EXTRA_HEADER, LocaleController.getString(R.string.MirrlyGhostSectionExtra)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_KEEP_LOCAL_UNREAD, LocaleController.getString(R.string.MirrlyGhostKeepLocalUnread), profile.keepLocalUnread));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_DONT_SEND_UPLOAD, LocaleController.getString(R.string.MirrlyGhostDontSendUpload), profile.dontSendUpload));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_DONT_SAVE_DRAFTS, LocaleController.getString(R.string.MirrlyGhostDontSaveDrafts), profile.dontSaveDrafts));
        items.add(UItem.asShadow(ID_EXTRA_SHADOW, LocaleController.getString(R.string.MirrlyGhostExtraHint)));

        // Content & Screen Protection lives in Content Privacy
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_OPEN_CONTENT_PRIVACY,
                R.drawable.msg_secret,
                LocaleController.getString(R.string.MirrlyGhostPrivacyLinkTitle),
                LocaleController.getString(R.string.MirrlyGhostPrivacyLinkValue)
        ));
        items.add(UItem.asShadow(ID_PROTECTION_SHADOW, LocaleController.getString(R.string.MirrlyGhostPrivacyLinkHint)));

        // Module 5: Sending Behavior
        items.add(UItem.asHeader(ID_SENDING_HEADER, LocaleController.getString(R.string.MirrlyGhostSectionSending)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_READ_ON_SEND, LocaleController.getString(R.string.MirrlyGhostReadOnSend), profile.readOnSend));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_READ_ON_REACTION, LocaleController.getString(R.string.MirrlyGhostReadOnReaction), profile.readOnReaction));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_READ_ON_POLL, LocaleController.getString(R.string.MirrlyGhostReadOnPoll), profile.readOnPoll));
        items.add(UItem.asShadow(ID_READ_ON_INTERACT_SHADOW, LocaleController.getString(R.string.MirrlyGhostReadOnInteractHint)));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_SILENT_SEND_MODE,
                R.drawable.msg_silent,
                LocaleController.getString(R.string.MirrlyGhostSilentSend),
                getSilentSendModeLabel(profile.silentSendMode)
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_AUTO_SCHEDULE, LocaleController.getString(R.string.MirrlyGhostAutoSchedule), profile.scheduleMessages));
        items.add(UItem.asShadow(ID_AUTO_SCHEDULE_SHADOW, LocaleController.getString(R.string.MirrlyGhostAutoScheduleHint)));

        // Module 6: Stories Section
        items.add(UItem.asHeader(ID_STORIES_HEADER, LocaleController.getString(R.string.MirrlyGhostSectionStories)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(ID_STORY_WARNING, LocaleController.getString(R.string.MirrlyGhostStoryWarning), profile.storyOpenWarning));
        items.add(UItem.asShadow(ID_STORY_WARNING_SHADOW, LocaleController.getString(R.string.MirrlyGhostStoryWarningHint)));

        // Module 7: Per-Chat Exceptions Section
        items.add(UItem.asHeader(ID_EXCLUSIONS_HEADER, LocaleController.getString(R.string.MirrlyGhostSectionExclusions)));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(ID_EXCLUSIONS_ADD, R.drawable.msg_addcontact, LocaleController.getString(R.string.MirrlyGhostAddExclusion), null).accent());

        List<MirrlyGhostConfig.DialogExclusion> exclusions = MirrlyGhostConfig.getDialogExclusionsList(getNotifyAccountIndex());
        for (int i = 0; i < exclusions.size(); i++) {
            MirrlyGhostConfig.DialogExclusion ex = exclusions.get(i);
            String name = resolveDialogTitle(ex.dialogId);
            String badge = buildExclusionBadge(ex);
            UItem it = MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_EXCLUSION_ITEM_BASE + i,
                    R.drawable.mirrly_settings_ghost,
                    name,
                    badge
            );
            it.object = ex;
            items.add(it);
        }

        if (!exclusions.isEmpty()) {
            items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                    ID_EXCLUSIONS_RESET_ALL,
                    R.drawable.msg_delete,
                    LocaleController.getString(R.string.MirrlyGhostResetAllExclusions),
                    null
            ).red());
        }
        items.add(UItem.asShadow(ID_EXCLUSIONS_HINT, LocaleController.getString(R.string.MirrlyGhostExclusionsHint)));

        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_RESET,
                R.drawable.msg_reset,
                LocaleController.getString(R.string.MirrlyGhostResetRow),
                null
        ).red());
    }

    @NonNull
    private CharSequence buildCoreFooterText(@NonNull MirrlyGhostConfig.GhostProfile profile) {
        String base = LocaleController.getString(R.string.MirrlyGhostCoreHint);
        if (!profile.sendOfflineAfterOnline) {
            return base;
        }
        return base + "\n" + LocaleController.getString(R.string.MirrlyGhostAutoOfflineMultiClientNote);
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_MASTER_CARD) {
            handleMasterToggle(view);
            return;
        }
        if (item.id == ID_SCOPE_PICKER) {
            showScopePickerMenu(view);
            return;
        }
        if (item.id >= ID_OPT_BASE && item.id < ID_OPT_BASE + MirrlyGhostConfig.CORE_OPTIONS_COUNT) {
            int option = item.id - ID_OPT_BASE;
            handleOptionToggle(option, view);
            return;
        }
        if (item.id == ID_READ_ON_SEND) {
            handleReadOnSendToggle(view);
            return;
        }
        if (item.id == ID_READ_ON_REACTION) {
            handleReadOnReactionToggle(view);
            return;
        }
        if (item.id == ID_READ_ON_POLL) {
            handleReadOnPollToggle(view);
            return;
        }
        if (item.id == ID_SILENT_SEND_MODE) {
            showSilentSendPickerMenu(view);
            return;
        }
        if (item.id == ID_AUTO_SCHEDULE) {
            handleAutoScheduleToggle(view);
            return;
        }
        if (item.id == ID_KEEP_LOCAL_UNREAD) {
            handleKeepLocalUnreadToggle(view);
            return;
        }
        if (item.id == ID_DONT_SEND_UPLOAD) {
            handleDontSendUploadToggle(view);
            return;
        }
        if (item.id == ID_DONT_SAVE_DRAFTS) {
            handleDontSaveDraftsToggle(view);
            return;
        }
        if (item.id == ID_OPEN_CONTENT_PRIVACY) {
            presentFragment(new MirrlyPrivacyProtectionActivity());
            return;
        }
        if (item.id == ID_STORY_WARNING) {
            handleStoryWarningToggle(view);
            return;
        }
        if (item.id == ID_EXCLUSIONS_ADD) {
            handleAddExclusionClick();
            return;
        }
        if (item.id == ID_EXCLUSIONS_RESET_ALL) {
            handleResetAllExclusionsClick(view);
            return;
        }
        if (item.id >= ID_EXCLUSION_ITEM_BASE && item.object instanceof MirrlyGhostConfig.DialogExclusion) {
            MirrlyGhostConfig.DialogExclusion ex = (MirrlyGhostConfig.DialogExclusion) item.object;
            MirrlyGhostChatBottomSheet.show(this, ex.dialogId, getNotifyAccountIndex(), () -> {
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
            });
            return;
        }
        if (item.id == ID_RESET) {
            handleResetClick(view);
        }
    }

    @NonNull
    private String getSilentSendModeLabel(int mode) {
        switch (mode) {
            case MirrlyGhostConfig.SILENT_SEND_ALWAYS:
                return LocaleController.getString(R.string.MirrlyGhostSilentSendAlways);
            case MirrlyGhostConfig.SILENT_SEND_IN_GHOST:
                return LocaleController.getString(R.string.MirrlyGhostSilentSendInGhost);
            case MirrlyGhostConfig.SILENT_SEND_NEVER:
            default:
                return LocaleController.getString(R.string.MirrlyGhostSilentSendNever);
        }
    }

    private void handleReadOnSendToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.readOnSend;
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyGhostConfig.setReadOnSendForScope(getEditingScopeKey(), getNotifyAccountIndex(), next);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void handleReadOnReactionToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.readOnReaction;
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyGhostConfig.setReadOnReactionForScope(getEditingScopeKey(), getNotifyAccountIndex(), next);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void handleReadOnPollToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.readOnPoll;
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyGhostConfig.setReadOnPollForScope(getEditingScopeKey(), getNotifyAccountIndex(), next);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void handleAutoScheduleToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.scheduleMessages;
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyGhostConfig.setScheduleMessagesForScope(getEditingScopeKey(), getNotifyAccountIndex(), next);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void handleKeepLocalUnreadToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.keepLocalUnread;
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyGhostConfig.setKeepLocalUnreadForScope(getEditingScopeKey(), getNotifyAccountIndex(), next);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void handleDontSendUploadToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.dontSendUpload;
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyGhostConfig.setDontSendUploadForScope(getEditingScopeKey(), getNotifyAccountIndex(), next);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void handleDontSaveDraftsToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.dontSaveDrafts;
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyGhostConfig.setDontSaveDraftsForScope(getEditingScopeKey(), getNotifyAccountIndex(), next);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void handleStoryWarningToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.storyOpenWarning;
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyGhostConfig.setStoryOpenWarningForScope(getEditingScopeKey(), getNotifyAccountIndex(), next);
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    private void handleAddExclusionClick() {
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putBoolean("checkCanWrite", false);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_DEFAULT);
        DialogsActivity dialogsActivity = new DialogsActivity(args);
        dialogsActivity.setDelegate((fragment, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            if (dids != null && !dids.isEmpty()) {
                long did = dids.get(0).dialogId;
                fragment.finishFragment();
                AndroidUtilities.runOnUIThread(() -> {
                    MirrlyGhostChatBottomSheet.show(MirrlyGhostSettingsActivity.this, did, getNotifyAccountIndex(), () -> {
                        if (listView != null && listView.adapter != null) {
                            listView.adapter.update(true);
                        }
                    });
                }, 150);
            }
            return true;
        });
        presentFragment(dialogsActivity);
    }

    private void handleResetAllExclusionsClick(@Nullable View anchorView) {
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        MirrlyUiKit.confirmDangerAction(
                this,
                getResourceProvider(),
                LocaleController.getString(R.string.MirrlyGhostResetAllExclusions),
                LocaleController.getString(R.string.MirrlyGhostResetAllExclusionsConfirm),
                LocaleController.getString(R.string.Reset),
                () -> {
                    MirrlyGhostConfig.clearAllDialogExclusions(getNotifyAccountIndex());
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                    BulletinFactory.of(MirrlyGhostSettingsActivity.this).createSimpleBulletin(
                            R.raw.ic_delete,
                            LocaleController.getString(R.string.MirrlyGhostExclusionsResetDone)
                    ).show();
                }
        );
    }

    private String resolveDialogTitle(long dialogId) {
        int account = getNotifyAccountIndex();
        MessagesController mc = MessagesController.getInstance(account);
        if (dialogId > 0) {
            org.telegram.tgnet.TLRPC.User user = mc.getUser(dialogId);
            if (user != null) {
                return UserObject.getUserName(user);
            }
        } else {
            org.telegram.tgnet.TLRPC.Chat chat = mc.getChat(-dialogId);
            if (chat != null && !TextUtils.isEmpty(chat.title)) {
                return chat.title;
            }
        }
        return "ID: " + dialogId;
    }

    @NonNull
    private String buildExclusionBadge(@NonNull MirrlyGhostConfig.DialogExclusion ex) {
        StringBuilder sb = new StringBuilder();
        if (ex.readState == MirrlyGhostConfig.EXCLUSION_ALWAYS) {
            sb.append(LocaleController.getString(R.string.MirrlyGhostBadgeAlwaysRead));
        } else if (ex.readState == MirrlyGhostConfig.EXCLUSION_NEVER) {
            sb.append(LocaleController.getString(R.string.MirrlyGhostBadgeNeverRead));
        }

        if (ex.typingState != MirrlyGhostConfig.EXCLUSION_DEFAULT) {
            if (sb.length() > 0) {
                sb.append(" • ");
            }
            if (ex.typingState == MirrlyGhostConfig.EXCLUSION_ALWAYS) {
                sb.append(LocaleController.getString(R.string.MirrlyGhostBadgeAlwaysTyping));
            } else if (ex.typingState == MirrlyGhostConfig.EXCLUSION_NEVER) {
                sb.append(LocaleController.getString(R.string.MirrlyGhostBadgeNeverTyping));
            }
        }

        if (sb.length() == 0) {
            return LocaleController.getString(R.string.MirrlyGhostExclusionDefault);
        }
        return sb.toString();
    }

    private void showSilentSendPickerMenu(@Nullable View anchorView) {
        if (anchorView == null || getParentActivity() == null) {
            return;
        }
        ItemOptions options = ItemOptions.makeOptions(this, anchorView);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchorView));
        }
        options.add(
                LocaleController.getString(R.string.MirrlyGhostSilentSendNever),
                () -> {
                    MirrlyGhostConfig.setSilentSendModeForScope(getEditingScopeKey(), getNotifyAccountIndex(), MirrlyGhostConfig.SILENT_SEND_NEVER);
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                }
        );
        options.add(
                LocaleController.getString(R.string.MirrlyGhostSilentSendInGhost),
                () -> {
                    MirrlyGhostConfig.setSilentSendModeForScope(getEditingScopeKey(), getNotifyAccountIndex(), MirrlyGhostConfig.SILENT_SEND_IN_GHOST);
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                }
        );
        options.add(
                LocaleController.getString(R.string.MirrlyGhostSilentSendAlways),
                () -> {
                    MirrlyGhostConfig.setSilentSendModeForScope(getEditingScopeKey(), getNotifyAccountIndex(), MirrlyGhostConfig.SILENT_SEND_ALWAYS);
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                }
        );
        options.show();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return false;
        }
        if (item.id >= ID_OPT_BASE && item.id < ID_OPT_BASE + MirrlyGhostConfig.CORE_OPTIONS_COUNT) {
            int option = item.id - ID_OPT_BASE;
            handleOptionLockToggle(option, view);
            return true;
        }
        return false;
    }

    private void handleMasterToggle(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean target = !current.isMasterGhostActive();
        selfUpdating = true;
        int result;
        try {
            result = MirrlyGhostController.setMasterGhostForScope(getEditingScopeKey(), getNotifyAccountIndex(), target);
        } finally {
            selfUpdating = false;
        }

        if (result == MirrlyGhostController.TOGGLE_RESULT_ALL_LOCKED) {
            if (anchorView != null) {
                AndroidUtilities.shakeViewSpring(anchorView, shakeShiftDp = -shakeShiftDp);
            }
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyGhostToastAllLocked))
                    .show();
            return;
        }

        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        syncVisibleViewsInPlace(true);
        BulletinFactory.of(this)
                .createSimpleBulletin(
                        result == MirrlyGhostController.TOGGLE_RESULT_ENABLED ? R.raw.done : R.raw.info,
                        LocaleController.getString(result == MirrlyGhostController.TOGGLE_RESULT_ENABLED
                                ? R.string.MirrlyGhostToastEnabled
                                : R.string.MirrlyGhostToastDisabled)
                )
                .show();
    }

    private void handleOptionToggle(int option, @Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean next = !current.isOptionEnabled(option);
        if (anchorView != null) {
            AndroidUtilities.vibrateCursor(anchorView);
        }
        selfUpdating = true;
        try {
            MirrlyGhostController.setOptionForScope(getEditingScopeKey(), getNotifyAccountIndex(), option, next);
        } finally {
            selfUpdating = false;
        }
        syncVisibleViewsInPlace(true);
    }

    private void handleOptionLockToggle(int option, @Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile current = getEditingProfile();
        boolean nextLocked = !current.isOptionLocked(option);
        if (anchorView != null) {
            AndroidUtilities.vibrate(anchorView);
        }
        selfUpdating = true;
        try {
            MirrlyGhostConfig.setOptionLockedForScope(getEditingScopeKey(), getNotifyAccountIndex(), option, nextLocked);
        } finally {
            selfUpdating = false;
        }
        syncVisibleViewsInPlace(true);

        String optionTitle = option >= 0 && option < CORE_OPTION_TITLES.length
                ? LocaleController.getString(CORE_OPTION_TITLES[option])
                : "";
        BulletinFactory.of(this)
                .createSimpleBulletin(
                        R.raw.info,
                        LocaleController.formatString(
                                nextLocked ? R.string.MirrlyGhostToastLocked : R.string.MirrlyGhostToastUnlocked,
                                optionTitle
                        )
                )
                .show();
    }

    private void handleResetClick(@Nullable View anchorView) {
        MirrlyGhostConfig.GhostProfile profile = getEditingProfile();
        if (profile.isDefault()) {
            if (anchorView != null) {
                AndroidUtilities.shakeViewSpring(anchorView, shakeShiftDp = -shakeShiftDp);
            }
            BotWebViewVibrationEffect.APP_ERROR.vibrate();
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyGhostResetAlreadyDefault))
                    .show();
            return;
        }

        MirrlyUiKit.confirmDangerAction(
                this,
                getResourceProvider(),
                LocaleController.getString(R.string.MirrlyGhostResetConfirmTitle),
                LocaleController.formatString(R.string.MirrlyGhostResetConfirmText, getEditingScopeLabel()),
                LocaleController.getString(R.string.MirrlyGhostResetConfirmBtn),
                () -> {
                    selfUpdating = true;
                    try {
                        MirrlyGhostController.resetScopeToDefaults(getEditingScopeKey(), getNotifyAccountIndex());
                    } finally {
                        selfUpdating = false;
                    }
                    syncVisibleViewsInPlace(true);
                    BulletinFactory.of(this)
                            .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyGhostResetDone))
                            .show();
                }
        );
    }

    private void showScopePickerMenu(@Nullable View anchorView) {
        if (anchorView == null) {
            return;
        }
        List<Integer> accounts = MirrlyGhostController.getActiveAccounts();
        if (accounts.size() <= 1) {
            return;
        }
        ItemOptions options = ItemOptions.makeOptions(this, anchorView);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchorView));
        }
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchorView));
        }

        final boolean currentlyGlobal = MirrlyGhostConfig.isUseGlobalProfile();
        options.addChecked(
                currentlyGlobal,
                LocaleController.getString(R.string.MirrlyGhostScopeGlobal),
                () -> selectScopeProfile(true, -1)
        );
        options.addGap();
        for (int accountIdx : accounts) {
            boolean selected = !currentlyGlobal && editingAccountIndex == accountIdx;
            String name = MirrlyGhostController.resolveAccountDisplayName(accountIdx);
            options.addChecked(
                    selected,
                    name,
                    () -> selectScopeProfile(false, accountIdx)
            );
        }
        options.show();
    }

    private void selectScopeProfile(boolean global, int accountIndex) {
        boolean wasGlobal = MirrlyGhostConfig.isUseGlobalProfile();
        if (global && wasGlobal) {
            return;
        }
        if (!global && !wasGlobal && editingAccountIndex == accountIndex) {
            return;
        }

        selfUpdating = true;
        try {
            if (global) {
                int refAccount = editingAccountIndex >= 0 ? editingAccountIndex : currentAccount;
                MirrlyGhostConfig.setUseGlobalProfile(true, refAccount);
                editingAccountIndex = -1;
                editingScopeKey = MirrlyGhostConfig.getGlobalScopeKey();
            } else {
                MirrlyGhostConfig.setUseGlobalProfile(false, currentAccount);
                editingAccountIndex = accountIndex;
                editingScopeKey = MirrlyGhostConfig.buildAccountScopeKey(accountIndex);
            }
            MirrlyGhostController.onScopeModeChanged(currentAccount);
        } finally {
            selfUpdating = false;
        }

        if (listView != null) {
            AndroidUtilities.vibrateCursor(listView);
        }
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
        syncVisibleViewsInPlace(true);

        if (global) {
            BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyGhostScopeSwitchedGlobal))
                    .show();
        } else {
            BulletinFactory.of(this)
                    .createSimpleBulletin(
                            R.raw.info,
                            LocaleController.formatString(
                                    R.string.MirrlyGhostScopeSwitchedAccount,
                                    MirrlyGhostController.resolveAccountDisplayName(accountIndex)
                            )
                    )
                    .show();
        }
    }

    private void syncVisibleViewsInPlace(boolean animated) {
        MirrlyGhostConfig.GhostProfile profile = getEditingProfile();
        refreshHeroSubtitles(buildHeroSubtitles(), animated);
        if (listView == null) {
            return;
        }
        if (listView.adapter != null) {
            listView.adapter.updateWithoutNotify();
        }
        String scopeKey = getEditingScopeKey();
        CharSequence coreFooter = buildCoreFooterText(profile);
        for (int i = 0, count = listView.getChildCount(); i < count; i++) {
            View child = listView.getChildAt(i);
            if (child instanceof GhostMasterCardCell) {
                ((GhostMasterCardCell) child).bind(new MasterCardSpec(scopeKey, profile, this), animated);
            } else if (child instanceof GhostOptionCell) {
                GhostOptionCell optCell = (GhostOptionCell) child;
                int opt = optCell.getBoundOption();
                if (opt >= 0 && opt < CORE_OPTION_IDS.length) {
                    optCell.updateState(profile.isOptionEnabled(opt), profile.isOptionLocked(opt), animated);
                }
            } else if (child instanceof MirrlyUiKit.IconSwitchCell && listView.adapter != null) {
                int pos = listView.getChildAdapterPosition(child);
                UItem item = listView.adapter.getItem(pos);
                if (item != null) {
                    MirrlyUiKit.IconSwitchCell cell = (MirrlyUiKit.IconSwitchCell) child;
                    if (item.id == ID_KEEP_LOCAL_UNREAD) {
                        cell.setChecked(profile.keepLocalUnread);
                    } else if (item.id == ID_DONT_SEND_UPLOAD) {
                        cell.setChecked(profile.dontSendUpload);
                    } else if (item.id == ID_DONT_SAVE_DRAFTS) {
                        cell.setChecked(profile.dontSaveDrafts);
                    } else if (item.id == ID_READ_ON_SEND) {
                        cell.setChecked(profile.readOnSend);
                    } else if (item.id == ID_READ_ON_REACTION) {
                        cell.setChecked(profile.readOnReaction);
                    } else if (item.id == ID_READ_ON_POLL) {
                        cell.setChecked(profile.readOnPoll);
                    } else if (item.id == ID_AUTO_SCHEDULE) {
                        cell.setChecked(profile.scheduleMessages);
                    } else if (item.id == ID_STORY_WARNING) {
                        cell.setChecked(profile.storyOpenWarning);
                    }
                }
            } else if (child instanceof org.telegram.ui.Cells.TextInfoPrivacyCell && listView.adapter != null) {
                int pos = listView.getChildAdapterPosition(child);
                UItem item = listView.adapter.getItem(pos);
                if (item != null && item.id == ID_CORE_FOOTER) {
                    ((org.telegram.ui.Cells.TextInfoPrivacyCell) child).setText(coreFooter);
                }
            }
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.mirrlyGhostModeChanged) {
            if (!selfUpdating) {
                syncEditingScopeFromConfig();
                syncVisibleViewsInPlace(true);
            }
        } else if (id == NotificationCenter.didSetNewTheme) {
            if (listView != null && listView.adapter != null) {
                listView.adapter.updateWithoutNotify();
                for (int i = 0; i < listView.getChildCount(); i++) {
                    View child = listView.getChildAt(i);
                    if (child instanceof Theme.Colorable) {
                        ((Theme.Colorable) child).updateColors();
                    }
                }
                listView.invalidate();
            }
        } else if (id == NotificationCenter.updateInterfaces && account == currentAccount) {
            int mask = args.length > 0 && args[0] instanceof Integer ? (Integer) args[0] : 0;
            if ((mask & MessagesController.UPDATE_MASK_NAME) != 0) {
                refreshHeroSubtitles(buildHeroSubtitles(), true);
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
            }
        }
    }

    // =========================================================================
    // Immutable DiffUtil Payloads
    // =========================================================================

    private static final class MasterCardSpec {
        final String scopeKey;
        final MirrlyGhostConfig.GhostProfile profile;
        final WeakReference<MirrlyGhostSettingsActivity> hostRef;

        MasterCardSpec(String scopeKey, MirrlyGhostConfig.GhostProfile profile, MirrlyGhostSettingsActivity host) {
            this.scopeKey = scopeKey;
            this.profile = profile;
            this.hostRef = new WeakReference<>(host);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MasterCardSpec)) return false;
            MasterCardSpec that = (MasterCardSpec) o;
            return Objects.equals(scopeKey, that.scopeKey) && Objects.equals(profile, that.profile);
        }

        @Override
        public int hashCode() {
            return Objects.hash(scopeKey, profile);
        }
    }

    private static final class OptionSpec {
        final int option;
        @DrawableRes final int iconRes;
        final CharSequence title;
        final boolean checked;
        final boolean locked;
        final WeakReference<MirrlyGhostSettingsActivity> hostRef;

        OptionSpec(
                int option,
                @DrawableRes int iconRes,
                CharSequence title,
                boolean checked,
                boolean locked,
                MirrlyGhostSettingsActivity host
        ) {
            this.option = option;
            this.iconRes = iconRes;
            this.title = title;
            this.checked = checked;
            this.locked = locked;
            this.hostRef = new WeakReference<>(host);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof OptionSpec)) return false;
            OptionSpec that = (OptionSpec) o;
            return option == that.option
                    && iconRes == that.iconRes
                    && checked == that.checked
                    && locked == that.locked
                    && TextUtils.equals(title, that.title);
        }

        @Override
        public int hashCode() {
            return Objects.hash(option, iconRes, title, checked, locked);
        }
    }

    // =========================================================================
    // Master Ghost Mode Dashboard Card (Live Status + 5 Interactive Pills)
    // =========================================================================

    public static class GhostMasterCardCell extends LinearLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final FrameLayout iconBadge;
        private final ImageView ghostIcon;
        private final TextView titleView;
        private final AnimatedTextView subtitleView;
        private final Switch masterSwitch;
        private final PillChipView[] chips = new PillChipView[MirrlyGhostConfig.CORE_OPTIONS_COUNT];

        private MasterCardSpec boundSpec;

        public GhostMasterCardCell(@NonNull Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setPadding(dp(16), dp(14), dp(16), dp(14));
            ScaleStateListAnimator.apply(this, 0.015f, 1.0f);

            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);

            iconBadge = new FrameLayout(context);
            ghostIcon = new ImageView(context);
            ghostIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            ghostIcon.setImageResource(R.drawable.mirrly_settings_ghost);
            iconBadge.addView(ghostIcon, LayoutHelper.createFrame(22, 22, Gravity.CENTER));

            LinearLayout titleCol = new LinearLayout(context);
            titleCol.setOrientation(VERTICAL);

            titleView = new TextView(context);
            titleView.setText(LocaleController.getString(R.string.MirrlyGhostMasterTitle));
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            titleCol.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            subtitleView = new AnimatedTextView(context, true, true, true);
            subtitleView.setAnimationProperties(0.35f, 0, 240, CubicBezierInterpolator.EASE_OUT_QUINT);
            subtitleView.setTextSize(dp(13));
            subtitleView.setEllipsizeByGradient(true);
            subtitleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            titleCol.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 20, 0, 1, 0, 0));

            masterSwitch = new Switch(context, resourcesProvider);
            masterSwitch.setDuplicateParentStateEnabled(false);
            masterSwitch.setFocusable(false);
            masterSwitch.setFocusableInTouchMode(false);
            masterSwitch.setClickable(false);

            if (LocaleController.isRTL) {
                headerRow.addView(masterSwitch, LayoutHelper.createLinear(37, 20, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));
                headerRow.addView(titleCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));
                headerRow.addView(iconBadge, LayoutHelper.createLinear(40, 40, Gravity.CENTER_VERTICAL));
            } else {
                headerRow.addView(iconBadge, LayoutHelper.createLinear(40, 40, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));
                headerRow.addView(titleCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));
                headerRow.addView(masterSwitch, LayoutHelper.createLinear(37, 20, Gravity.CENTER_VERTICAL));
            }
            addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

            // 2-row balanced status pills (2 wider labels on row 1, 3 compact labels on row 2)
            // so labels never clip in EN/RU/FA even on 320-360dp screens when locked.
            LinearLayout row1 = new LinearLayout(context);
            row1.setOrientation(HORIZONTAL);
            row1.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout row2 = new LinearLayout(context);
            row2.setOrientation(HORIZONTAL);
            row2.setGravity(Gravity.CENTER_VERTICAL);

            for (int i = 0; i < CORE_OPTION_IDS.length; i++) {
                final int option = CORE_OPTION_IDS[i];
                PillChipView chip = new PillChipView(
                        context,
                        resourcesProvider,
                        CORE_OPTION_ICONS[i],
                        LocaleController.getString(CORE_CHIP_LABELS[i])
                );
                MirrlyUiKit.attachDisallowInterceptTouch(chip);
                chip.setOnClickListener(v -> {
                    MirrlyGhostSettingsActivity host = boundSpec != null ? boundSpec.hostRef.get() : null;
                    if (host != null) {
                        host.handleOptionToggle(option, v);
                    }
                });
                chip.setOnLongClickListener(v -> {
                    MirrlyGhostSettingsActivity host = boundSpec != null ? boundSpec.hostRef.get() : null;
                    if (host != null) {
                        host.handleOptionLockToggle(option, v);
                        return true;
                    }
                    return false;
                });
                chips[i] = chip;

                boolean inFirstRow = i < 2;
                int indexInRow = inFirstRow ? i : (i - 2);
                int rowSize = inFirstRow ? 2 : 3;
                int startMargin = indexInRow == 0 ? 0 : 3;
                int endMargin = indexInRow == rowSize - 1 ? 0 : 3;
                int leftMargin = LocaleController.isRTL ? endMargin : startMargin;
                int rightMargin = LocaleController.isRTL ? startMargin : endMargin;
                LinearLayout.LayoutParams lp = LayoutHelper.createLinear(0, 34, 1f, Gravity.CENTER_VERTICAL, leftMargin, 0, rightMargin, 0);
                if (inFirstRow) {
                    row1.addView(chip, lp);
                } else {
                    row2.addView(chip, lp);
                }
            }

            addView(row1, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));
            addView(row2, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        public void bind(@NonNull MasterCardSpec spec, boolean animated) {
            this.boundSpec = spec;
            MirrlyGhostConfig.GhostProfile profile = spec.profile;
            boolean masterActive = profile.isMasterGhostActive();
            int activeCount = profile.getActiveCoreCount();

            masterSwitch.setChecked(masterActive, animated);

            String sub;
            if (masterActive) {
                sub = LocaleController.getString(R.string.MirrlyGhostMasterSubOn);
            } else if (activeCount > 0) {
                sub = LocaleController.formatString(R.string.MirrlyGhostMasterSubPartial, activeCount);
            } else {
                sub = LocaleController.getString(R.string.MirrlyGhostMasterSubOff);
            }
            if (!TextUtils.equals(subtitleView.getText(), sub)) {
                subtitleView.setText(sub, animated);
            }

            for (int i = 0; i < CORE_OPTION_IDS.length; i++) {
                int opt = CORE_OPTION_IDS[i];
                chips[i].setState(profile.isOptionEnabled(opt), profile.isOptionLocked(opt), animated);
            }
            updateColors();
        }

        @Override
        public void updateColors() {
            if (titleView == null || subtitleView == null || iconBadge == null || masterSwitch == null) {
                return;
            }
            int black = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int gray = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();

            MirrlyGhostConfig.GhostProfile profile = boundSpec != null ? boundSpec.profile : MirrlyGhostConfig.GhostProfile.DEFAULT;
            boolean active = profile.isMasterGhostActive();
            boolean partial = profile.isPartiallyActive();

            titleView.setTextColor(black);
            subtitleView.setTextColor(active ? accent : gray);

            int badgeFill;
            int badgeBorder;
            int iconTint;
            if (active) {
                badgeFill = ColorUtils.setAlphaComponent(accent, isDark ? 0x36 : 0x22);
                badgeBorder = ColorUtils.setAlphaComponent(accent, isDark ? 0x64 : 0x44);
                iconTint = accent;
            } else if (partial) {
                badgeFill = ColorUtils.setAlphaComponent(accent, isDark ? 0x20 : 0x14);
                badgeBorder = ColorUtils.setAlphaComponent(accent, isDark ? 0x3C : 0x26);
                iconTint = accent;
            } else {
                badgeFill = ColorUtils.setAlphaComponent(black, isDark ? 0x16 : 0x0B);
                badgeBorder = MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider);
                iconTint = Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon, resourcesProvider);
            }
            iconBadge.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, badgeFill, badgeBorder, resourcesProvider, false));
            ghostIcon.setColorFilter(new PorterDuffColorFilter(iconTint, PorterDuff.Mode.SRC_IN));

            masterSwitch.setColors(
                    Theme.key_switchTrack,
                    Theme.key_switchTrackChecked,
                    Theme.key_windowBackgroundWhite,
                    Theme.key_windowBackgroundWhite
            );

            for (PillChipView chip : chips) {
                if (chip != null) {
                    chip.updateColors();
                }
            }
        }

        @Override
        public void addColorKeys(HashSet<Integer> colors) {
            colors.add(Theme.key_windowBackgroundWhiteBlackText);
            colors.add(Theme.key_windowBackgroundWhiteGrayText);
            colors.add(Theme.key_windowBackgroundWhiteBlueText4);
            colors.add(Theme.key_windowBackgroundWhiteGrayIcon);
            colors.add(Theme.key_switchTrack);
            colors.add(Theme.key_switchTrackChecked);
        }

        private static final class PillChipView extends LinearLayout implements Theme.Colorable {
            private final Theme.ResourcesProvider resourcesProvider;
            private final ImageView iconView;
            private final TextView labelView;
            private final ImageView lockView;
            private boolean active;
            private boolean locked;

            PillChipView(
                    @NonNull Context context,
                    @Nullable Theme.ResourcesProvider resourcesProvider,
                    @DrawableRes int iconRes,
                    @NonNull String label
            ) {
                super(context);
                this.resourcesProvider = resourcesProvider;
                setOrientation(HORIZONTAL);
                setGravity(Gravity.CENTER);
                setPadding(dp(6), 0, dp(6), 0);
                ScaleStateListAnimator.apply(this, 0.04f, 1.3f);

                iconView = new ImageView(context);
                iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                iconView.setImageResource(iconRes);

                labelView = new TextView(context);
                labelView.setText(label);
                labelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
                labelView.setTypeface(AndroidUtilities.bold());
                labelView.setSingleLine(true);
                labelView.setEllipsize(TextUtils.TruncateAt.END);

                lockView = new ImageView(context);
                lockView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                lockView.setImageResource(R.drawable.msg_mini_lock2);
                lockView.setVisibility(GONE);

                if (LocaleController.isRTL) {
                    addView(lockView, LayoutHelper.createLinear(10, 10, Gravity.CENTER_VERTICAL, 0, 0, 3, 0));
                    addView(labelView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
                    addView(iconView, LayoutHelper.createLinear(14, 14, Gravity.CENTER_VERTICAL, 4, 0, 0, 0));
                } else {
                    addView(iconView, LayoutHelper.createLinear(14, 14, Gravity.CENTER_VERTICAL, 0, 0, 4, 0));
                    addView(labelView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
                    addView(lockView, LayoutHelper.createLinear(10, 10, Gravity.CENTER_VERTICAL, 3, 0, 0, 0));
                }

                updateColors();
            }

            @Override
            protected void onDetachedFromWindow() {
                super.onDetachedFromWindow();
                lockView.animate().cancel();
            }

            void setState(boolean active, boolean locked, boolean animated) {
                boolean changed = this.active != active || this.locked != locked;
                this.active = active;
                this.locked = locked;
                lockView.setVisibility(locked ? VISIBLE : GONE);
                if (changed && animated && SharedConfig.animationsEnabled() && locked) {
                    lockView.setScaleX(0.5f);
                    lockView.setScaleY(0.5f);
                    lockView.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(240)
                            .setInterpolator(new OvershootInterpolator(2.0f))
                            .start();
                }
                updateColors();
            }

            @Override
            public void updateColors() {
                if (iconView == null || labelView == null || lockView == null) {
                    return;
                }
                int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
                int black = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
                int gray = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
                boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();

                int fill;
                int border;
                int fg;
                if (active) {
                    fill = ColorUtils.setAlphaComponent(accent, isDark ? 0x30 : 0x1D);
                    border = ColorUtils.setAlphaComponent(accent, isDark ? 0x5A : 0x3C);
                    fg = accent;
                } else {
                    fill = ColorUtils.setAlphaComponent(black, isDark ? 0x11 : 0x08);
                    border = MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider);
                    fg = gray;
                }
                setBackground(MirrlyUiKit.createTintedSurfaceDrawable(11, fill, border, resourcesProvider, true));
                labelView.setTextColor(fg);
                iconView.setColorFilter(new PorterDuffColorFilter(fg, PorterDuff.Mode.SRC_IN));
                lockView.setColorFilter(new PorterDuffColorFilter(active ? accent : gray, PorterDuff.Mode.SRC_IN));
            }
        }

        public static final class Factory extends UItem.UItemFactory<GhostMasterCardCell> {
            static {
                setup(new Factory());
            }

            public static UItem of(int id, MasterCardSpec spec) {
                UItem item = UItem.ofFactory(Factory.class).setId(id);
                item.object = spec;
                return item;
            }

            @Override
            public GhostMasterCardCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new GhostMasterCardCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (view instanceof GhostMasterCardCell && item.object instanceof MasterCardSpec) {
                    GhostMasterCardCell cell = (GhostMasterCardCell) view;
                    MasterCardSpec spec = (MasterCardSpec) item.object;
                    boolean animated = cell.boundSpec != null && Objects.equals(cell.boundSpec.scopeKey, spec.scopeKey);
                    cell.bind(spec, animated);
                }
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null
                        && a.id == b.id
                        && a.viewType == b.viewType
                        && Objects.equals(a.object, b.object);
            }
        }
    }

    // =========================================================================
    // Lockable Stealth Option Row (Icon + Adaptive Title + Lock Pin + Switch)
    // =========================================================================

    public static class GhostOptionCell extends FrameLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final ImageView iconView;
        private final SimpleTextView titleView;
        private final ImageView lockBadgeView;
        private final Switch checkBox;
        private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private int boundOption = -1;
        private boolean checked;
        private boolean locked;
        private boolean needDivider;
        private WeakReference<MirrlyGhostSettingsActivity> hostRef;

        public GhostOptionCell(@NonNull Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setWillNotDraw(false);

            iconView = new ImageView(context);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            addView(iconView, LayoutHelper.createFrame(
                    24, 24,
                    Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT),
                    LocaleController.isRTL ? 0 : 20, 0,
                    LocaleController.isRTL ? 20 : 0, 0
            ));

            titleView = new SimpleTextView(context);
            titleView.setTextSize(16);
            titleView.setEllipsizeByGradient(true);
            titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            addView(titleView, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, 22,
                    Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT),
                    LocaleController.isRTL ? 96 : 68, 0,
                    LocaleController.isRTL ? 68 : 96, 0
            ));

            lockBadgeView = new ImageView(context);
            lockBadgeView.setScaleType(ImageView.ScaleType.CENTER);
            lockBadgeView.setImageResource(R.drawable.msg_mini_lock2);
            lockBadgeView.setContentDescription(LocaleController.getString(R.string.MirrlyGhostLockDesc));
            lockBadgeView.setVisibility(GONE);
            ScaleStateListAnimator.apply(lockBadgeView, 0.1f, 1.5f);
            MirrlyUiKit.attachDisallowInterceptTouch(lockBadgeView);
            lockBadgeView.setOnClickListener(v -> {
                MirrlyGhostSettingsActivity host = hostRef != null ? hostRef.get() : null;
                if (host != null && boundOption >= 0) {
                    host.handleOptionLockToggle(boundOption, GhostOptionCell.this);
                }
            });
            addView(lockBadgeView, LayoutHelper.createFrame(
                    28, 28,
                    Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT),
                    LocaleController.isRTL ? 64 : 0, 0,
                    LocaleController.isRTL ? 0 : 64, 0
            ));

            checkBox = new Switch(context, resourcesProvider);
            checkBox.setDuplicateParentStateEnabled(false);
            checkBox.setFocusable(false);
            checkBox.setFocusableInTouchMode(false);
            checkBox.setClickable(false);
            addView(checkBox, LayoutHelper.createFrame(
                    37, 20,
                    Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT),
                    LocaleController.isRTL ? 20 : 0, 0,
                    LocaleController.isRTL ? 0 : 20, 0
            ));

            updateColors();
        }

        public int getBoundOption() {
            return boundOption;
        }

        public void bind(@NonNull OptionSpec spec, boolean divider) {
            boolean sameOption = boundOption == spec.option;
            this.boundOption = spec.option;
            this.hostRef = spec.hostRef;
            this.needDivider = divider;

            iconView.setImageResource(spec.iconRes);
            titleView.setTextSize(16);
            if (!TextUtils.equals(titleView.getText(), spec.title)) {
                titleView.setText(spec.title);
            }
            updateState(spec.checked, spec.locked, sameOption);
            invalidate();
        }

        public void updateState(boolean checked, boolean locked, boolean animated) {
            boolean lockChanged = this.locked != locked;
            this.checked = checked;
            this.locked = locked;
            checkBox.setChecked(checked, animated);

            if (locked) {
                lockBadgeView.setVisibility(VISIBLE);
                if (lockChanged && animated && SharedConfig.animationsEnabled()) {
                    lockBadgeView.animate().cancel();
                    lockBadgeView.setScaleX(0.4f);
                    lockBadgeView.setScaleY(0.4f);
                    lockBadgeView.setAlpha(0f);
                    lockBadgeView.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration(260)
                            .setInterpolator(new OvershootInterpolator(2.2f))
                            .start();
                } else {
                    lockBadgeView.setScaleX(1f);
                    lockBadgeView.setScaleY(1f);
                    lockBadgeView.setAlpha(1f);
                }
            } else {
                lockBadgeView.animate().cancel();
                lockBadgeView.setVisibility(GONE);
            }
            updateTitleEndMargin();
            updateColors();
        }

        private void updateTitleEndMargin() {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) titleView.getLayoutParams();
            if (lp == null) {
                return;
            }
            int endDp = locked ? 96 : 68;
            int targetLeft = LocaleController.isRTL ? dp(endDp) : dp(68);
            int targetRight = LocaleController.isRTL ? dp(68) : dp(endDp);
            if (lp.leftMargin != targetLeft || lp.rightMargin != targetRight) {
                lp.leftMargin = targetLeft;
                lp.rightMargin = targetRight;
                titleView.setLayoutParams(lp);
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            lockBadgeView.animate().cancel();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            titleView.setTextSize(16);
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(dp(50) + (needDivider ? 1 : 0), MeasureSpec.EXACTLY)
            );
            int endReserve = dp(locked ? 96 : 68);
            int maxTextWidth = Math.max(0, width - dp(68) - endReserve);
            if (titleView.getTextWidth() > maxTextWidth && titleView.getTextPaint().getTextSize() > dp(14)) {
                titleView.setTextSize(14);
                titleView.measure(
                        MeasureSpec.makeMeasureSpec(maxTextWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(dp(22), MeasureSpec.EXACTLY)
                );
            }
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                float left = LocaleController.isRTL ? 0 : dp(68);
                float right = LocaleController.isRTL ? getWidth() - dp(68) : getWidth();
                canvas.drawLine(left, getMeasuredHeight() - 1, right, getMeasuredHeight() - 1, dividerPaint);
            }
        }

        @Override
        public void updateColors() {
            if (iconView == null || titleView == null || lockBadgeView == null || checkBox == null) {
                return;
            }
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int grayIcon = Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon, resourcesProvider);
            int black = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();

            iconView.setColorFilter(new PorterDuffColorFilter(checked ? accent : grayIcon, PorterDuff.Mode.SRC_IN));
            titleView.setTextColor(black);

            lockBadgeView.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
            lockBadgeView.setBackground(Theme.createSimpleSelectorCircleDrawable(
                    dp(28),
                    ColorUtils.setAlphaComponent(accent, isDark ? 0x26 : 0x18),
                    ColorUtils.setAlphaComponent(accent, isDark ? 0x44 : 0x2E)
            ));

            checkBox.setColors(
                    Theme.key_switchTrack,
                    Theme.key_switchTrackChecked,
                    Theme.key_windowBackgroundWhite,
                    Theme.key_windowBackgroundWhite
            );
            dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            invalidate();
        }

        @Override
        public void addColorKeys(HashSet<Integer> colors) {
            colors.add(Theme.key_windowBackgroundWhiteBlackText);
            colors.add(Theme.key_windowBackgroundWhiteGrayIcon);
            colors.add(Theme.key_windowBackgroundWhiteBlueText4);
            colors.add(Theme.key_switchTrack);
            colors.add(Theme.key_switchTrackChecked);
            colors.add(Theme.key_divider);
        }

        public static final class Factory extends UItem.UItemFactory<GhostOptionCell> {
            static {
                setup(new Factory());
            }

            public static UItem of(int id, OptionSpec spec) {
                UItem item = UItem.ofFactory(Factory.class).setId(id);
                item.object = spec;
                return item;
            }

            @Override
            public GhostOptionCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new GhostOptionCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (view instanceof GhostOptionCell && item.object instanceof OptionSpec) {
                    ((GhostOptionCell) view).bind((OptionSpec) item.object, divider);
                }
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null
                        && a.id == b.id
                        && a.viewType == b.viewType
                        && Objects.equals(a.object, b.object);
            }
        }
    }
}
