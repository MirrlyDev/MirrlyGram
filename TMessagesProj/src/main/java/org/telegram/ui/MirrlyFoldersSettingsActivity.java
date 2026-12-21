package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyFoldersConfig;
import org.telegram.messenger.mirrly.MirrlyInterfaceConfig;
import org.telegram.messenger.mirrly.MirrlyPinnedDialogsController;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedFloat;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.voip.CellFlickerDrawable;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * MirrlyGram Folders settings screen: quick chat-menu shortcut, live tab bar preview,
 * text / icon+text / icon-only tab style selector, counter display mode, and per-folder icon/emoji picker.
 */
public class MirrlyFoldersSettingsActivity extends MirrlyBaseSettingsFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_CHAT_MENU_ADD = 10;
    private static final int ID_OPEN_TG_FOLDERS = 11;

    private static final int ID_PREVIEW_TABS = 20;
    private static final int ID_TAB_STYLE_SEGMENT = 21;
    private static final int ID_AUTO_ICON = 22;
    private static final int ID_HIDE_ALL_CHATS = 23;
    private static final int ID_COUNTER_MODE = 24;

    private static final int ID_UNLIMITED_PINNED_CHATS = 25;
    private static final int ID_HIDE_ARCHIVE_FROM_CHATS = 26;

    private static final int ID_RESET_ALL_ICONS = 30;
    private static final int ID_FOLDER_BASE = 1000;

    private boolean hasResumed = false;

    @Override
    public boolean onFragmentCreate() {
        MirrlyFoldersConfig.load();
        MirrlyInterfaceConfig.load();
        MirrlyPinnedDialogsController.isUnlimitedPinnedEnabled();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyFoldersSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyInterfaceSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.mirrlyChatsSettingsChanged);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.dialogFiltersUpdated);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyFoldersSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyInterfaceSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.mirrlyChatsSettingsChanged);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.dialogFiltersUpdated);
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!hasResumed) {
            hasResumed = true;
            return;
        }
        refreshList(true);
    }

    @Override
    protected CharSequence getScreenTitle() {
        return LocaleController.getString(R.string.MirrlyHubFoldersTitle);
    }

    private void refreshList(boolean animated) {
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(animated);
        }
    }

    private CharSequence[] buildHeroSubtitles() {
        int totalFolders = 0;
        ArrayList<MessagesController.DialogFilter> filters = getMessagesController().getDialogFilters();
        if (filters != null) {
            for (int i = 0; i < filters.size(); i++) {
                if (!filters.get(i).isDefault()) {
                    totalFolders++;
                }
            }
        }
        int customIcons = MirrlyFoldersConfig.getCustomIconCount(currentAccount);
        if (customIcons > 0) {
            return new CharSequence[]{
                    LocaleController.formatPluralString("MirrlyFoldersCustomCount", customIcons)
            };
        }
        if (totalFolders > 0) {
            return new CharSequence[]{
                    LocaleController.formatPluralString("MirrlyFoldersCount", totalFolders)
            };
        }
        return new CharSequence[]{
                LocaleController.getString(R.string.MirrlyFoldersHeroPill)
        };
    }

    private String formatCounterModeBadge() {
        switch (MirrlyFoldersConfig.getCounterMode()) {
            case MirrlyFoldersConfig.COUNTER_UNMUTED:
                return LocaleController.getString(R.string.MirrlyFoldersCounterUnmutedShort);
            case MirrlyFoldersConfig.COUNTER_HIDE:
                return LocaleController.getString(R.string.MirrlyFoldersCounterHideShort);
            case MirrlyFoldersConfig.COUNTER_ALL:
            default:
                return LocaleController.getString(R.string.MirrlyFoldersCounterAllShort);
        }
    }

    private String formatFolderStatusTag(int filterId, boolean isDefault) {
        MirrlyFoldersConfig.IconChoice choice = MirrlyFoldersConfig.getFolderIcon(currentAccount, filterId);
        if (choice.isVector()) {
            return LocaleController.getString(R.string.MirrlyFoldersStatusVector);
        }
        if (choice.isEmoji()) {
            return LocaleController.getString(R.string.MirrlyFoldersStatusEmoji);
        }
        if (MirrlyFoldersConfig.getTabStyle() != MirrlyFoldersConfig.TAB_STYLE_TEXT
                && MirrlyFoldersConfig.isAutoIconFallbackEnabled()) {
            return LocaleController.getString(R.string.MirrlyFoldersStatusAuto);
        }
        return isDefault
                ? LocaleController.getString(R.string.MirrlyFoldersStatusDefault)
                : LocaleController.getString(R.string.MirrlyFoldersStatusText);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        MirrlyFoldersConfig.load();

        items.add(MirrlyUiKit.HeroCardView.Factory.of(
                ID_HERO,
                new MirrlyUiKit.HeroSpec(
                        MirrlyUiKit.HeroSpec.MODE_LOTTIE,
                        R.raw.utyan_gigagroup,
                        false,
                        LocaleController.getString(R.string.MirrlyHubFoldersTitle),
                        buildHeroSubtitles(),
                        LocaleController.getString(R.string.MirrlyFoldersHeroEasterEgg)
                )
        ));

        // 1. Quick Actions
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyFoldersHeaderQuick)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_CHAT_MENU_ADD,
                R.drawable.msg_addfolder,
                LocaleController.getString(R.string.MirrlyFoldersChatMenuToggle),
                MirrlyFoldersConfig.isChatMenuAddToFolderEnabled()
        ));
        items.add(UItem.asButton(
                ID_OPEN_TG_FOLDERS,
                R.drawable.msg_folders,
                LocaleController.getString(R.string.MirrlyFoldersManageTg)
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyFoldersQuickInfo)));

        // 2. Tab Bar Appearance
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyFoldersHeaderTabs)));
        items.add(FolderTabsPreviewCell.Factory.of(
                ID_PREVIEW_TABS,
                buildPreviewSpec()
        ));
        items.add(TabStyleSegmentCell.Factory.of(
                ID_TAB_STYLE_SEGMENT,
                MirrlyFoldersConfig.getTabStyle(),
                index -> {
                    MirrlyFoldersConfig.setTabStyle(index);
                    refreshList(true);
                }
        ));
        if (MirrlyFoldersConfig.getTabStyle() != MirrlyFoldersConfig.TAB_STYLE_TEXT) {
            items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                    ID_AUTO_ICON,
                    R.drawable.msg_palette,
                    LocaleController.getString(R.string.MirrlyFoldersAutoIconToggle),
                    MirrlyFoldersConfig.isAutoIconFallbackEnabled()
            ));
        }
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_HIDE_ALL_CHATS,
                R.drawable.msg_archive_hide,
                LocaleController.getString(R.string.MirrlyFoldersHideAllChatsToggle),
                MirrlyFoldersConfig.isHideAllChats()
        ));
        items.add(MirrlyUiKit.ValueRowCell.Factory.of(
                ID_COUNTER_MODE,
                R.drawable.msg_markunread,
                LocaleController.getString(R.string.MirrlyFoldersCounterModeTitle),
                formatCounterModeBadge()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyFoldersTabsInfo)));

        // 2.5. Chat List Behavior (moved from Chats & Home Interface)
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyFoldersChatListHeader)));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_UNLIMITED_PINNED_CHATS,
                R.drawable.msg_pin,
                LocaleController.getString(R.string.MirrlyChatsUnlimitedPins),
                MirrlyPinnedDialogsController.isUnlimitedPinnedEnabled()
        ));
        items.add(MirrlyUiKit.IconSwitchCell.Factory.of(
                ID_HIDE_ARCHIVE_FROM_CHATS,
                R.drawable.msg_archive_hide,
                LocaleController.getString(R.string.MirrlyInterfaceHideArchive),
                MirrlyInterfaceConfig.isHideArchiveFromChats()
        ));
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyFoldersChatListHint)));

        // 3. Per-folder Icons
        items.add(UItem.asHeader(LocaleController.getString(R.string.MirrlyFoldersHeaderIcons)));
        items.add(FolderIconRowCell.Factory.of(
                ID_FOLDER_BASE,
                new FolderRowSpec(
                        MirrlyFoldersConfig.DEFAULT_FILTER_ID,
                        true,
                        LocaleController.getString(R.string.FilterAllChats),
                        buildIconSpecKey(MirrlyFoldersConfig.DEFAULT_FILTER_ID),
                        formatFolderStatusTag(MirrlyFoldersConfig.DEFAULT_FILTER_ID, true),
                        null
                )
        ));

        ArrayList<MessagesController.DialogFilter> filters = getMessagesController().getDialogFilters();
        if (filters != null) {
            for (int i = 0; i < filters.size(); i++) {
                MessagesController.DialogFilter filter = filters.get(i);
                if (filter == null || filter.isDefault()) {
                    continue;
                }
                int rowId = ID_FOLDER_BASE + 1 + i;
                items.add(FolderIconRowCell.Factory.of(
                        rowId,
                        new FolderRowSpec(
                                filter.id,
                                false,
                                filter.name != null ? filter.name : "",
                                buildIconSpecKey(filter.id),
                                formatFolderStatusTag(filter.id, false),
                                filter
                        )
                ));
            }
        }

        if (MirrlyFoldersConfig.getCustomIconCount(currentAccount) > 0) {
            items.add(UItem.asButton(
                    ID_RESET_ALL_ICONS,
                    R.drawable.msg_delete,
                    LocaleController.getString(R.string.MirrlyFoldersResetAllIcons)
            ).red());
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.MirrlyFoldersIconsInfo)));
    }

    private String buildIconSpecKey(int filterId) {
        MirrlyFoldersConfig.IconChoice c = MirrlyFoldersConfig.getFolderIcon(currentAccount, filterId);
        return c.type + ":" + c.key + ":" + c.emoji + ":"
                + MirrlyFoldersConfig.getTabStyle() + ":"
                + MirrlyFoldersConfig.isAutoIconFallbackEnabled();
    }

    private PreviewSpec buildPreviewSpec() {
        ArrayList<PreviewTabItem> tabs = new ArrayList<>();
        ArrayList<MessagesController.DialogFilter> filters = getMessagesController().getDialogFilters();
        boolean hasCustom = false;
        if (filters != null) {
            for (int i = 0; i < filters.size(); i++) {
                if (filters.get(i) != null && !filters.get(i).isDefault()) {
                    hasCustom = true;
                    break;
                }
            }
        }

        boolean hideAllChats = MirrlyFoldersConfig.isHideAllChats() && hasCustom;
        int counterMode = MirrlyFoldersConfig.getCounterMode();

        if (!hideAllChats) {
            MirrlyFoldersConfig.TabPresentation pres = MirrlyFoldersConfig.resolveTabPresentation(
                    currentAccount, null, true, LocaleController.getString(R.string.FilterAllChats), null
            );
            int cnt = counterMode == MirrlyFoldersConfig.COUNTER_HIDE ? 0 : (counterMode == MirrlyFoldersConfig.COUNTER_UNMUTED ? 2 : 5);
            tabs.add(new PreviewTabItem(MirrlyFoldersConfig.DEFAULT_FILTER_ID, pres.title, pres.vectorIconResId, pres.hideTitle, cnt));
        }

        if (hasCustom && filters != null) {
            for (int i = 0; i < filters.size(); i++) {
                MessagesController.DialogFilter f = filters.get(i);
                if (f == null || f.isDefault()) {
                    continue;
                }
                MirrlyFoldersConfig.TabPresentation pres = MirrlyFoldersConfig.resolveTabPresentation(
                        currentAccount, f, false, f.name, f.entities
                );
                int cnt = 0;
                if (counterMode == MirrlyFoldersConfig.COUNTER_ALL) {
                    cnt = f.unreadCount;
                } else if (counterMode == MirrlyFoldersConfig.COUNTER_UNMUTED && f.unreadCount > 0) {
                    cnt = Math.max(1, f.unreadCount / 2);
                }
                tabs.add(new PreviewTabItem(f.id, pres.title, pres.vectorIconResId, pres.hideTitle, cnt));
            }
        } else {
            // Demo preview tabs when user has not created custom Telegram folders yet
            String[] demoTitles = {
                    LocaleController.getString(R.string.MirrlyFoldersIconChannels),
                    LocaleController.getString(R.string.MirrlyFoldersIconGroups),
                    LocaleController.getString(R.string.MirrlyFoldersIconWork)
            };
            int[] demoFlags = {
                    MessagesController.DIALOG_FILTER_FLAG_CHANNELS,
                    MessagesController.DIALOG_FILTER_FLAG_GROUPS,
                    0
            };
            int[] demoCounts = {3, 1, 0};
            for (int i = 0; i < demoTitles.length; i++) {
                MessagesController.DialogFilter fake = new MessagesController.DialogFilter();
                fake.id = -(i + 10);
                fake.name = demoTitles[i];
                fake.flags = demoFlags[i];
                MirrlyFoldersConfig.TabPresentation pres = MirrlyFoldersConfig.resolveTabPresentation(
                        currentAccount, fake, false, fake.name, null
                );
                int cnt = counterMode == MirrlyFoldersConfig.COUNTER_HIDE ? 0 : (counterMode == MirrlyFoldersConfig.COUNTER_UNMUTED && demoCounts[i] > 0 ? 1 : demoCounts[i]);
                tabs.add(new PreviewTabItem(fake.id, pres.title, pres.vectorIconResId, pres.hideTitle, cnt));
            }
        }

        return new PreviewSpec(
                tabs,
                MirrlyFoldersConfig.getTabStyle(),
                MirrlyFoldersConfig.isAutoIconFallbackEnabled(),
                MirrlyFoldersConfig.isHideAllChats(),
                MirrlyFoldersConfig.getCounterMode()
        );
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_CHAT_MENU_ADD: {
                boolean next = !MirrlyFoldersConfig.isChatMenuAddToFolderEnabled();
                MirrlyFoldersConfig.setChatMenuAddToFolderEnabled(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                item.checked = next;
                if (listView != null && listView.adapter != null) {
                    listView.adapter.updateWithoutNotify();
                }
                break;
            }

            case ID_OPEN_TG_FOLDERS:
                presentFragment(new FiltersSetupActivity());
                break;

            case ID_AUTO_ICON: {
                boolean next = !MirrlyFoldersConfig.isAutoIconFallbackEnabled();
                MirrlyFoldersConfig.setAutoIconFallbackEnabled(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                refreshList(true);
                break;
            }

            case ID_HIDE_ALL_CHATS: {
                boolean next = !MirrlyFoldersConfig.isHideAllChats();
                MirrlyFoldersConfig.setHideAllChats(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                refreshList(true);
                break;
            }

            case ID_COUNTER_MODE:
                showCounterModeOptions(view);
                break;

            case ID_UNLIMITED_PINNED_CHATS: {
                boolean next = !MirrlyPinnedDialogsController.isUnlimitedPinnedEnabled();
                MirrlyPinnedDialogsController.setUnlimitedPinnedEnabled(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                if (!next) {
                    int clearedCurrent = 0;
                    for (int a = 0; a < org.telegram.messenger.UserConfig.MAX_ACCOUNT_COUNT; a++) {
                        if (org.telegram.messenger.UserConfig.getInstance(a).isClientActivated()) {
                            int countCleared = MessagesController.getInstance(a).clearLocalOverflowPinnedDialogs();
                            if (a == currentAccount) {
                                clearedCurrent = countCleared;
                            }
                        }
                    }
                    if (clearedCurrent > 0) {
                        BulletinFactory.of(this)
                                .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyChatsUnlimitedPinsCleared))
                                .show();
                    }
                }
                refreshList(true);
                break;
            }

            case ID_HIDE_ARCHIVE_FROM_CHATS: {
                boolean next = !MirrlyInterfaceConfig.isHideArchiveFromChats();
                MirrlyInterfaceConfig.setHideArchiveFromChats(next);
                if (view instanceof MirrlyUiKit.IconSwitchCell) {
                    ((MirrlyUiKit.IconSwitchCell) view).setChecked(next);
                }
                refreshList(true);
                break;
            }

            case ID_RESET_ALL_ICONS:
                MirrlyUiKit.confirmDangerAction(
                        this,
                        getResourceProvider(),
                        LocaleController.getString(R.string.MirrlyFoldersResetAllConfirmTitle),
                        LocaleController.getString(R.string.MirrlyFoldersResetAllConfirmText),
                        LocaleController.getString(R.string.Reset),
                        () -> {
                            MirrlyFoldersConfig.clearAllFolderIcons(currentAccount);
                            BulletinFactory.of(this)
                                    .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyFoldersResetAllDone))
                                    .show();
                            refreshList(true);
                        }
                );
                break;

            default:
                if (item.id >= ID_FOLDER_BASE && item.object instanceof FolderRowSpec) {
                    FolderRowSpec spec = (FolderRowSpec) item.object;
                    MirrlyFolderSheets.showIconPickerSheet(
                            this,
                            getResourceProvider(),
                            currentAccount,
                            spec.filterId,
                            spec.title,
                            spec.filter,
                            () -> refreshList(true)
                    );
                }
                break;
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item == null || view == null || !(item.object instanceof FolderRowSpec)) {
            return false;
        }
        FolderRowSpec spec = (FolderRowSpec) item.object;
        ItemOptions options = ItemOptions.makeOptions(this, view);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(view));
        }
        options.add(
                R.drawable.msg_palette,
                LocaleController.getString(R.string.MirrlyFoldersChangeIcon),
                () -> MirrlyFolderSheets.showIconPickerSheet(
                        this,
                        getResourceProvider(),
                        currentAccount,
                        spec.filterId,
                        spec.title,
                        spec.filter,
                        () -> refreshList(true)
                )
        );
        if (!spec.isDefault && spec.filter != null) {
            options.add(
                    R.drawable.msg_edit,
                    LocaleController.getString(R.string.FilterEdit),
                    () -> presentFragment(new FilterCreateActivity(spec.filter))
            );
        }
        if (!MirrlyFoldersConfig.getFolderIcon(currentAccount, spec.filterId).isNone()) {
            options.add(
                    R.drawable.msg_delete,
                    LocaleController.getString(R.string.MirrlyFoldersResetIcon),
                    true,
                    () -> {
                        MirrlyFoldersConfig.clearFolderIcon(currentAccount, spec.filterId);
                        BulletinFactory.of(this)
                                .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyFoldersIconResetToast))
                                .show();
                        refreshList(true);
                    }
            );
        }
        options.show();
        return true;
    }

    private void showCounterModeOptions(@Nullable View anchor) {
        if (anchor == null) {
            return;
        }
        int current = MirrlyFoldersConfig.getCounterMode();
        ItemOptions options = ItemOptions.makeOptions(this, anchor);
        if (listView != null) {
            options.setScrimViewBackground(listView.getClipBackground(anchor));
        }
        options.addChecked(
                current == MirrlyFoldersConfig.COUNTER_ALL,
                LocaleController.getString(R.string.MirrlyFoldersCounterAll),
                () -> {
                    MirrlyFoldersConfig.setCounterMode(MirrlyFoldersConfig.COUNTER_ALL);
                    refreshList(true);
                }
        );
        options.addChecked(
                current == MirrlyFoldersConfig.COUNTER_UNMUTED,
                LocaleController.getString(R.string.MirrlyFoldersCounterUnmuted),
                () -> {
                    MirrlyFoldersConfig.setCounterMode(MirrlyFoldersConfig.COUNTER_UNMUTED);
                    refreshList(true);
                }
        );
        options.addChecked(
                current == MirrlyFoldersConfig.COUNTER_HIDE,
                LocaleController.getString(R.string.MirrlyFoldersCounterHide),
                () -> {
                    MirrlyFoldersConfig.setCounterMode(MirrlyFoldersConfig.COUNTER_HIDE);
                    refreshList(true);
                }
        );
        options.show();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didSetNewTheme) {
            if (listView != null) {
                for (int i = 0; i < listView.getChildCount(); i++) {
                    View child = listView.getChildAt(i);
                    if (child instanceof Theme.Colorable) {
                        ((Theme.Colorable) child).updateColors();
                    }
                    child.invalidate();
                }
            }
            return;
        }
        if (id == NotificationCenter.mirrlyFoldersSettingsChanged
                || id == NotificationCenter.mirrlyInterfaceSettingsChanged
                || id == NotificationCenter.mirrlyChatsSettingsChanged
                || id == NotificationCenter.dialogFiltersUpdated) {
            refreshList(true);
        }
    }

    // -------------------------------------------------------------------------
    // Live Tab Bar Preview Cell
    // -------------------------------------------------------------------------

    private static final class PreviewTabItem {
        final int id;
        final String title;
        final int vectorIconRes;
        final boolean hideTitle;
        final int counter;

        PreviewTabItem(int id, String title, int vectorIconRes, boolean hideTitle, int counter) {
            this.id = id;
            this.title = title != null ? title : "";
            this.vectorIconRes = vectorIconRes;
            this.hideTitle = hideTitle;
            this.counter = counter;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PreviewTabItem)) return false;
            PreviewTabItem that = (PreviewTabItem) o;
            return id == that.id
                    && vectorIconRes == that.vectorIconRes
                    && hideTitle == that.hideTitle
                    && counter == that.counter
                    && TextUtils.equals(title, that.title);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, title, vectorIconRes, hideTitle, counter);
        }
    }

    private static final class PreviewSpec {
        final List<PreviewTabItem> tabs;
        final int tabStyle;
        final boolean autoIcon;
        final boolean hideAllChats;
        final int counterMode;

        PreviewSpec(List<PreviewTabItem> tabs, int tabStyle, boolean autoIcon, boolean hideAllChats, int counterMode) {
            this.tabs = tabs;
            this.tabStyle = tabStyle;
            this.autoIcon = autoIcon;
            this.hideAllChats = hideAllChats;
            this.counterMode = counterMode;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PreviewSpec)) return false;
            PreviewSpec that = (PreviewSpec) o;
            return tabStyle == that.tabStyle
                    && autoIcon == that.autoIcon
                    && hideAllChats == that.hideAllChats
                    && counterMode == that.counterMode
                    && Objects.equals(tabs, that.tabs);
        }

        @Override
        public int hashCode() {
            return Objects.hash(tabs, tabStyle, autoIcon, hideAllChats, counterMode);
        }
    }

    public static class FolderTabsPreviewCell extends FrameLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final HorizontalScrollView scrollView;
        private final LinearLayout strip;
        private final Paint pillBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pillRect = new RectF();
        private final RectF indicatorRect = new RectF();
        private final AnimatedFloat indicatorX = new AnimatedFloat(this, 0, 260, CubicBezierInterpolator.EASE_OUT_QUINT);
        private final AnimatedFloat indicatorW = new AnimatedFloat(this, 0, 260, CubicBezierInterpolator.EASE_OUT_QUINT);

        private PreviewSpec currentSpec;
        private int selectedPos = 0;

        public FolderTabsPreviewCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            setWillNotDraw(false);
            setPadding(dp(14), dp(12), dp(14), dp(8));

            pillBorderPaint.setStyle(Paint.Style.STROKE);
            pillBorderPaint.setStrokeWidth(dp(1));

            scrollView = new HorizontalScrollView(context);
            scrollView.setHorizontalScrollBarEnabled(false);
            scrollView.setOverScrollMode(OVER_SCROLL_NEVER);
            MirrlyUiKit.attachDisallowInterceptTouch(scrollView);

            strip = new LinearLayout(context) {
                @Override
                protected void dispatchDraw(Canvas canvas) {
                    if (selectedPos >= 0 && selectedPos < getChildCount()) {
                        View sel = getChildAt(selectedPos);
                        if (sel != null && sel.getWidth() > 0) {
                            float targetX = sel.getLeft();
                            float targetW = sel.getWidth();
                            float cx = indicatorX.set(targetX);
                            float cw = indicatorW.set(targetW);
                            indicatorRect.set(cx, dp(3), cx + cw, getHeight() - dp(3));
                            float r = indicatorRect.height() / 2f;
                            canvas.drawRoundRect(indicatorRect, r, r, indicatorPaint);
                        }
                    }
                    super.dispatchDraw(canvas);
                }
            };
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setGravity(Gravity.CENTER_VERTICAL);
            strip.setPadding(dp(4), dp(3), dp(4), dp(3));
            scrollView.addView(strip, LayoutHelper.createScroll(LayoutHelper.WRAP_CONTENT, 40, Gravity.LEFT));

            addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 40));
            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int l = getPaddingLeft();
            int t = getPaddingTop();
            int r = getWidth() - getPaddingRight();
            int b = getHeight() - getPaddingBottom();
            if (r <= l || b <= t) {
                return;
            }
            pillRect.set(l, t, r, b);
            float radius = pillRect.height() / 2f;
            canvas.drawRoundRect(pillRect, radius, radius, pillBgPaint);
            canvas.drawRoundRect(pillRect, radius, radius, pillBorderPaint);
        }

        public void bind(@NonNull PreviewSpec spec) {
            if (spec.equals(currentSpec)) {
                return;
            }
            currentSpec = spec;
            if (selectedPos >= spec.tabs.size()) {
                selectedPos = 0;
            }
            rebuildTabs();
        }

        private void rebuildTabs() {
            strip.removeAllViews();
            if (currentSpec == null) {
                return;
            }
            Context context = getContext();
            int activeColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int inactiveColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider);

            for (int i = 0; i < currentSpec.tabs.size(); i++) {
                final int pos = i;
                PreviewTabItem tab = currentSpec.tabs.get(i);
                boolean active = pos == selectedPos;
                int tint = active ? activeColor : inactiveColor;

                LinearLayout itemView = new LinearLayout(context);
                itemView.setOrientation(LinearLayout.HORIZONTAL);
                itemView.setGravity(Gravity.CENTER);
                itemView.setPadding(dp(12), dp(4), dp(12), dp(4));
                ScaleStateListAnimator.apply(itemView, 0.04f, 1.0f);
                MirrlyUiKit.attachDisallowInterceptTouch(itemView);

                if (tab.vectorIconRes != 0) {
                    ImageView iv = new ImageView(context);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setImageResource(tab.vectorIconRes);
                    iv.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
                    int sz = tab.hideTitle ? 19 : 16;
                    int rightGap = tab.hideTitle && tab.counter <= 0 ? 0 : 5;
                    itemView.addView(iv, LayoutHelper.createLinear(sz, sz, Gravity.CENTER_VERTICAL, 0, 0, rightGap, 0));
                }

                if (!tab.hideTitle && !TextUtils.isEmpty(tab.title)) {
                    TextView tv = new TextView(context);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
                    tv.setTypeface(AndroidUtilities.bold());
                    tv.setSingleLine(true);
                    tv.setTextColor(tint);
                    tv.setText(Emoji.replaceEmoji(tab.title, tv.getPaint().getFontMetricsInt(), false));
                    itemView.addView(tv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
                }

                if (tab.counter > 0) {
                    TextView badge = new TextView(context);
                    badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
                    badge.setTypeface(AndroidUtilities.bold());
                    badge.setGravity(Gravity.CENTER);
                    badge.setPadding(dp(5), 0, dp(5), 0);
                    badge.setTextColor(Color.WHITE);
                    badge.setText(String.valueOf(tab.counter));
                    GradientDrawable bg = new GradientDrawable();
                    bg.setCornerRadius(dp(9));
                    bg.setColor(active ? activeColor : ColorUtils.setAlphaComponent(inactiveColor, 0xCC));
                    badge.setBackground(bg);
                    itemView.addView(badge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 17, Gravity.CENTER_VERTICAL, 5, 0, 0, 0));
                }

                itemView.setOnClickListener(v -> {
                    if (selectedPos == pos) {
                        return;
                    }
                    selectedPos = pos;
                    AndroidUtilities.vibrateCursor(itemView);
                    rebuildTabs();
                    strip.invalidate();
                });

                strip.addView(itemView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34, Gravity.CENTER_VERTICAL));
            }
            strip.post(() -> {
                if (selectedPos >= 0 && selectedPos < strip.getChildCount()) {
                    View sel = strip.getChildAt(selectedPos);
                    if (sel != null) {
                        indicatorX.set(sel.getLeft(), true);
                        indicatorW.set(sel.getWidth(), true);
                    }
                }
                strip.invalidate();
            });
        }

        @Override
        public void updateColors() {
            if (pillBgPaint == null || pillBorderPaint == null || indicatorPaint == null) {
                return;
            }
            int bg = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
            int text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
            pillBgPaint.setColor(ColorUtils.blendARGB(bg, text, isDark ? 0.08f : 0.045f));
            pillBorderPaint.setColor(ColorUtils.setAlphaComponent(text, isDark ? 0x1A : 0x12));
            indicatorPaint.setColor(ColorUtils.setAlphaComponent(accent, isDark ? 0x32 : 0x1E));
            rebuildTabs();
            invalidate();
        }

        @Override
        public void addColorKeys(HashSet<Integer> keys) {
            keys.add(Theme.key_windowBackgroundWhite);
            keys.add(Theme.key_windowBackgroundWhiteBlackText);
            keys.add(Theme.key_windowBackgroundWhiteBlueText4);
            keys.add(Theme.key_windowBackgroundWhiteGrayText2);
        }

        public static class Factory extends UItem.UItemFactory<FolderTabsPreviewCell> {
            static {
                setup(new Factory());
            }

            @Override
            public FolderTabsPreviewCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new FolderTabsPreviewCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (item.object instanceof PreviewSpec) {
                    ((FolderTabsPreviewCell) view).bind((PreviewSpec) item.object);
                }
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType && Objects.equals(a.object, b.object);
            }

            public static UItem of(int id, @NonNull PreviewSpec spec) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = spec;
                return item;
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3-Way Animated Tab Style Selector
    // -------------------------------------------------------------------------

    public static class TabStyleSegmentCell extends FrameLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final RectF thumbRect = new RectF();
        private final Path clipThumb = new Path();
        private final CellFlickerDrawable thumbFlicker;
        private final AnimatedFloat thumbIndexAnim = new AnimatedFloat(this, 0, 280, CubicBezierInterpolator.EASE_OUT_QUINT);

        private final TextView[] labels = new TextView[3];
        private int selectedIndex = 0;
        @Nullable
        private Utilities.Callback<Integer> onSelected;

        public TabStyleSegmentCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            setWillNotDraw(false);
            setPadding(dp(14), dp(6), dp(14), dp(10));

            trackBorderPaint.setStyle(Paint.Style.STROKE);
            trackBorderPaint.setStrokeWidth(dp(1));
            thumbBorderPaint.setStyle(Paint.Style.STROKE);
            thumbBorderPaint.setStrokeWidth(dp(1));

            thumbFlicker = new CellFlickerDrawable(30, 74, 160);
            thumbFlicker.drawFrame = false;
            thumbFlicker.repeatProgress = 4.5f;
            thumbFlicker.animationSpeedScale = 0.75f;

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(dp(3), dp(3), dp(3), dp(3));

            int[] titleRes = {
                    R.string.MirrlyFoldersStyleText,
                    R.string.MirrlyFoldersStyleIconText,
                    R.string.MirrlyFoldersStyleIconOnly
            };
            for (int i = 0; i < 3; i++) {
                final int idx = i;
                FrameLayout btn = new FrameLayout(context);
                ScaleStateListAnimator.apply(btn, 0.03f, 1.0f);
                MirrlyUiKit.attachDisallowInterceptTouch(btn);

                TextView tv = new TextView(context);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
                tv.setTypeface(AndroidUtilities.bold());
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setGravity(Gravity.CENTER);
                tv.setText(LocaleController.getString(titleRes[i]));
                labels[i] = tv;
                btn.addView(tv, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 3, 0, 3, 0));

                btn.setOnClickListener(v -> {
                    if (selectedIndex == idx) {
                        return;
                    }
                    selectedIndex = idx;
                    thumbIndexAnim.set(selectedIndex, true);
                    AndroidUtilities.vibrateCursor(btn);
                    updateLabelColors();
                    invalidate();
                    if (onSelected != null) {
                        onSelected.run(idx);
                    }
                });
                row.addView(btn, LayoutHelper.createLinear(0, 38, 1f));
            }
            addView(row, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 44));
            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int parentWidth = MeasureSpec.getSize(widthMeasureSpec);
            int innerWidth = Math.max(0, parentWidth - getPaddingLeft() - getPaddingRight() - dp(6));
            float segInnerWidth = Math.max(0f, (innerWidth / 3f) - dp(8));
            if (segInnerWidth > 0f) {
                float chosenSp = 12f;
                for (float sp : new float[]{12f, 11f, 10f, 9f}) {
                    chosenSp = sp;
                    boolean fitsAll = true;
                    for (TextView tv : labels) {
                        if (tv == null || tv.getText() == null) {
                            continue;
                        }
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp);
                        if (tv.getPaint().measureText(tv.getText().toString()) > segInnerWidth) {
                            fitsAll = false;
                            break;
                        }
                    }
                    if (fitsAll) {
                        break;
                    }
                }
                for (TextView tv : labels) {
                    if (tv != null) {
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, chosenSp);
                    }
                }
            }
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(parentWidth, MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        public void bind(int style, @Nullable Utilities.Callback<Integer> callback) {
            this.onSelected = callback;
            int clamped = Math.max(0, Math.min(2, style));
            if (selectedIndex != clamped) {
                selectedIndex = clamped;
                thumbIndexAnim.set(selectedIndex, true);
                updateLabelColors();
                invalidate();
            }
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            int l = getPaddingLeft();
            int t = getPaddingTop();
            int r = getWidth() - getPaddingRight();
            int b = getHeight() - getPaddingBottom();
            if (r > l && b > t) {
                trackRect.set(l, t, r, b);
                float trackRadius = dp(13);
                canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackPaint);
                canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackBorderPaint);

                float innerL = l + dp(3);
                float innerT = t + dp(3);
                float innerR = r - dp(3);
                float innerB = b - dp(3);
                float segW = (innerR - innerL) / 3f;
                float visualIdx = LocaleController.isRTL ? (2f - thumbIndexAnim.get()) : thumbIndexAnim.get();
                float thumbL = innerL + segW * visualIdx;
                thumbRect.set(thumbL, innerT, thumbL + segW, innerB);
                float thumbRadius = dp(10.5f);
                canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, thumbPaint);

                if (SharedConfig.animationsEnabled() && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
                    clipThumb.rewind();
                    clipThumb.addRoundRect(thumbRect, thumbRadius, thumbRadius, Path.Direction.CW);
                    canvas.save();
                    canvas.clipPath(clipThumb);
                    thumbFlicker.setParentWidth(Math.max(1, (int) thumbRect.width()));
                    thumbFlicker.draw(canvas, thumbRect, thumbRadius, this);
                    canvas.restore();
                }

                canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, thumbBorderPaint);
            }
            super.dispatchDraw(canvas);
        }

        private void updateLabelColors() {
            int activeColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int inactiveColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider);
            for (int i = 0; i < labels.length; i++) {
                if (labels[i] != null) {
                    labels[i].setTextColor(i == selectedIndex ? activeColor : inactiveColor);
                }
            }
        }

        @Override
        public void updateColors() {
            if (trackPaint == null || thumbPaint == null) {
                return;
            }
            int bg = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
            int text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
            trackPaint.setColor(ColorUtils.blendARGB(bg, text, isDark ? 0.09f : 0.045f));
            trackBorderPaint.setColor(ColorUtils.setAlphaComponent(text, isDark ? 0x1A : 0x12));
            thumbPaint.setColor(ColorUtils.blendARGB(bg, accent, isDark ? 0.24f : 0.12f));
            thumbBorderPaint.setColor(ColorUtils.setAlphaComponent(accent, isDark ? 0x55 : 0x35));
            thumbFlicker.setColors(ColorUtils.setAlphaComponent(accent, isDark ? 0x38 : 0x22));
            updateLabelColors();
            invalidate();
        }

        @Override
        public void addColorKeys(HashSet<Integer> keys) {
            keys.add(Theme.key_windowBackgroundWhite);
            keys.add(Theme.key_windowBackgroundWhiteBlackText);
            keys.add(Theme.key_windowBackgroundWhiteBlueText4);
            keys.add(Theme.key_windowBackgroundWhiteGrayText2);
        }

        public static class Factory extends UItem.UItemFactory<TabStyleSegmentCell> {
            static {
                setup(new Factory());
            }

            @Override
            public TabStyleSegmentCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new TabStyleSegmentCell(context, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                @SuppressWarnings("unchecked")
                Utilities.Callback<Integer> cb = item.object instanceof Utilities.Callback ? (Utilities.Callback<Integer>) item.object : null;
                ((TabStyleSegmentCell) view).bind(item.intValue, cb);
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType && a.intValue == b.intValue;
            }

            public static UItem of(int id, int selectedStyle, @NonNull Utilities.Callback<Integer> onSelected) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.intValue = selectedStyle;
                item.object = onSelected;
                return item;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Per-Folder Icon Row Cell
    // -------------------------------------------------------------------------

    private static final class FolderRowSpec {
        final int filterId;
        final boolean isDefault;
        final String title;
        final String iconSpecKey;
        final String statusTag;
        @Nullable
        final MessagesController.DialogFilter filter;

        FolderRowSpec(
                int filterId,
                boolean isDefault,
                String title,
                String iconSpecKey,
                String statusTag,
                @Nullable MessagesController.DialogFilter filter
        ) {
            this.filterId = filterId;
            this.isDefault = isDefault;
            this.title = title != null ? title : "";
            this.iconSpecKey = iconSpecKey != null ? iconSpecKey : "";
            this.statusTag = statusTag != null ? statusTag : "";
            this.filter = filter;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof FolderRowSpec)) return false;
            FolderRowSpec that = (FolderRowSpec) o;
            return filterId == that.filterId
                    && isDefault == that.isDefault
                    && TextUtils.equals(title, that.title)
                    && TextUtils.equals(iconSpecKey, that.iconSpecKey)
                    && TextUtils.equals(statusTag, that.statusTag);
        }

        @Override
        public int hashCode() {
            return Objects.hash(filterId, isDefault, title, iconSpecKey, statusTag);
        }
    }

    public static class FolderIconRowCell extends FrameLayout implements Theme.Colorable {

        private final Theme.ResourcesProvider resourcesProvider;
        private final int currentAccount;
        private final FrameLayout badgeContainer;
        private final TextView titleView;
        private final AnimatedTextView statusView;
        private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private FolderRowSpec currentSpec;
        private boolean needDivider;

        public FolderIconRowCell(Context context, int currentAccount, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.currentAccount = currentAccount;
            this.resourcesProvider = resourcesProvider;
            setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            setWillNotDraw(false);
            setMinimumHeight(dp(50));

            badgeContainer = new FrameLayout(context);
            addView(badgeContainer, LayoutHelper.createFrame(
                    34, 34,
                    (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                    LocaleController.isRTL ? 0 : 16, 0, LocaleController.isRTL ? 16 : 0, 0
            ));

            statusView = new AnimatedTextView(context, false, true, true);
            statusView.setTextSize(dp(13));
            statusView.setGravity(LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT);
            addView(statusView, LayoutHelper.createFrame(
                    LayoutHelper.WRAP_CONTENT, 24,
                    (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL,
                    LocaleController.isRTL ? 18 : 0, 0, LocaleController.isRTL ? 0 : 18, 0
            ));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            titleView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
            addView(titleView, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                    (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                    LocaleController.isRTL ? 92 : 64, 0, LocaleController.isRTL ? 64 : 92, 0
            ));

            updateColors();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    heightMeasureSpec
            );
        }

        public void bind(@NonNull FolderRowSpec spec, boolean divider) {
            currentSpec = spec;
            needDivider = divider;

            CharSequence title = spec.title;
            title = Emoji.replaceEmoji(title, titleView.getPaint().getFontMetricsInt(), false);
            if (spec.filter != null) {
                title = MessageObject.replaceAnimatedEmoji(title, spec.filter.entities, titleView.getPaint().getFontMetricsInt());
            }
            titleView.setText(title);
            statusView.setText(spec.statusTag, isAttachedToWindow());

            refreshBadge();
            invalidate();
        }

        private void refreshBadge() {
            if (currentSpec == null) {
                return;
            }
            badgeContainer.removeAllViews();
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            int normalIcon = Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon, resourcesProvider);
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);

            MirrlyFoldersConfig.IconChoice choice = MirrlyFoldersConfig.getFolderIcon(currentAccount, currentSpec.filterId);
            boolean custom = !choice.isNone();

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(10));
            bg.setColor(ColorUtils.setAlphaComponent(custom ? accent : textColor, custom ? 0x22 : 0x0C));
            badgeContainer.setBackground(bg);

            if (choice.isEmoji()) {
                TextView em = new TextView(getContext());
                em.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
                em.setGravity(Gravity.CENTER);
                em.setText(Emoji.replaceEmoji(choice.emoji, em.getPaint().getFontMetricsInt(), false));
                badgeContainer.addView(em, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER));
            } else if (choice.isVector()) {
                ImageView iv = new ImageView(getContext());
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageResource(choice.drawableRes);
                iv.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
                badgeContainer.addView(iv, LayoutHelper.createFrame(21, 21, Gravity.CENTER));
            } else if (MirrlyFoldersConfig.getTabStyle() != MirrlyFoldersConfig.TAB_STYLE_TEXT
                    && MirrlyFoldersConfig.isAutoIconFallbackEnabled()) {
                ImageView iv = new ImageView(getContext());
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageResource(MirrlyFoldersConfig.resolveAutoIconRes(currentSpec.filter, currentSpec.isDefault));
                iv.setColorFilter(new PorterDuffColorFilter(normalIcon, PorterDuff.Mode.SRC_IN));
                badgeContainer.addView(iv, LayoutHelper.createFrame(21, 21, Gravity.CENTER));
            } else {
                View inner = MirrlyFolderSheets.createFolderBadgeView(
                        getContext(), currentAccount, currentSpec.filter, normalIcon, textColor, resourcesProvider
                );
                badgeContainer.addView(inner, LayoutHelper.createFrame(22, 22, Gravity.CENTER));
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                int start = LocaleController.isRTL ? 0 : dp(64);
                int end = LocaleController.isRTL ? getWidth() - dp(64) : getWidth();
                canvas.drawLine(start, getHeight() - 1, end, getHeight() - 1, dividerPaint);
            }
        }

        @Override
        public void updateColors() {
            if (titleView == null || statusView == null || dividerPaint == null) {
                return;
            }
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            statusView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));
            dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            refreshBadge();
            invalidate();
        }

        @Override
        public void addColorKeys(HashSet<Integer> keys) {
            keys.add(Theme.key_windowBackgroundWhiteBlackText);
            keys.add(Theme.key_windowBackgroundWhiteBlueText4);
            keys.add(Theme.key_windowBackgroundWhiteGrayIcon);
            keys.add(Theme.key_divider);
        }

        public static class Factory extends UItem.UItemFactory<FolderIconRowCell> {
            static {
                setup(new Factory());
            }

            @Override
            public FolderIconRowCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                return new FolderIconRowCell(context, currentAccount, resourcesProvider);
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (item.object instanceof FolderRowSpec) {
                    ((FolderIconRowCell) view).bind((FolderRowSpec) item.object, divider);
                }
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a != null && b != null && a.id == b.id && a.viewType == b.viewType && Objects.equals(a.object, b.object);
            }

            public static UItem of(int id, @NonNull FolderRowSpec spec) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = spec;
                return item;
            }
        }
    }
}
