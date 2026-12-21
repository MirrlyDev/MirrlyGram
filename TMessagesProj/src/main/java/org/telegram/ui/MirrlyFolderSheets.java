package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.mirrly.MirrlyFoldersConfig;
import org.telegram.messenger.mirrly.MirrlyPinnedDialogsController;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CheckBox2;
import org.telegram.ui.Components.CombinedDrawable;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.FolderDrawable;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.LimitReachedBottomSheet;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;
import java.util.List;

/**
 * Native frosted bottom sheets for quick adding a chat/channel to folders
 * and choosing a custom vector icon or emoji for any folder tab.
 */
public final class MirrlyFolderSheets {

    private static final String[] QUICK_EMOJIS = {
            "\uD83D\uDCAC", // 💬
            "\uD83D\uDCBC", // 💼
            "\uD83D\uDCE2", // 📢
            "\uD83D\uDD25", // 🔥
            "\uD83C\uDFAE", // 🎮
            "\uD83C\uDFB5", // 🎵
            "\uD83D\uDCB0", // 💰
            "\uD83D\uDCDA", // 📚
            "\u2708\uFE0F", // ✈️
            "\u2B50",       // ⭐
            "\uD83C\uDFE0", // 🏠
            "\uD83D\uDCBB"  // 💻
    };

    private MirrlyFolderSheets() {
    }

    public static void showQuickAddToFolderSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            long dialogId,
            @Nullable TLRPC.Chat currentChat,
            @Nullable TLRPC.User currentUser
    ) {
        if (fragment == null || fragment.getParentActivity() == null || dialogId == 0) {
            return;
        }
        Context context = fragment.getParentActivity();
        MessagesController mc = MessagesController.getInstance(account);
        if (currentChat != null) {
            mc.putChat(currentChat, true);
        }
        if (currentUser != null) {
            mc.putUser(currentUser, true);
        }

        long resolvedDid = dialogId;
        if (DialogObject.isEncryptedDialog(dialogId)) {
            TLRPC.EncryptedChat encChat = mc.getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
            if (encChat == null) {
                return;
            }
            resolvedDid = encChat.user_id;
        }
        final long effectiveDid = resolvedDid;

        ArrayList<MessagesController.DialogFilter> allFilters = mc.getDialogFilters();
        ArrayList<MessagesController.DialogFilter> customFilters = new ArrayList<>();
        if (allFilters != null) {
            for (int i = 0; i < allFilters.size(); i++) {
                MessagesController.DialogFilter f = allFilters.get(i);
                if (f != null && !f.isDefault()) {
                    customFilters.add(f);
                }
            }
        }

        String chatTitle = DialogObject.getName(account, dialogId);
        if (TextUtils.isEmpty(chatTitle)) {
            chatTitle = "ID " + dialogId;
        }

        ScrollView scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(14), dp(18), dp(18));
        scrollView.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        TextView titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setText(chatTitle);
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));

        TextView subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        subtitleView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        subtitleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        subtitleView.setText(LocaleController.getString(R.string.MirrlyFoldersQuickAddSubtitle));
        root.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        if (currentChat != null && ChatObject.isNotInChat(currentChat)) {
            TextView notJoinedView = new TextView(context);
            notJoinedView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            notJoinedView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
            notJoinedView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            notJoinedView.setPadding(dp(12), dp(9), dp(12), dp(9));
            notJoinedView.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, resourcesProvider));
            notJoinedView.setText(LocaleController.getString(R.string.MirrlyFoldersNotJoinedHint));
            root.addView(notJoinedView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));
        }

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        LinearLayout listCard = new LinearLayout(context);
        listCard.setOrientation(LinearLayout.VERTICAL);
        listCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider));

        AccountInstance accountInstance = AccountInstance.getInstance(account);
        int textColor = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int iconColor = Theme.getColor(Theme.key_dialogIcon, resourcesProvider);
        int accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
        int dividerColor = ColorUtils.setAlphaComponent(textColor, 0x16);

        if (customFilters.isEmpty()) {
            TextView emptyView = new TextView(context);
            emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            emptyView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
            emptyView.setGravity(Gravity.CENTER);
            emptyView.setPadding(dp(16), dp(18), dp(16), dp(14));
            emptyView.setText(LocaleController.getString(R.string.MirrlyFoldersNoFoldersYet));
            listCard.addView(emptyView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        } else {
            for (int i = 0; i < customFilters.size(); i++) {
                final MessagesController.DialogFilter filter = customFilters.get(i);
                final boolean[] checkedState = new boolean[]{
                        (filter.includesDialog(accountInstance, effectiveDid) || filter.alwaysShow.contains(effectiveDid))
                                && !filter.neverShow.contains(effectiveDid)
                };

                FrameLayout row = new FrameLayout(context);
                row.setBackground(Theme.getSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), false));
                row.setMinimumHeight(dp(50));

                View iconView = createFolderBadgeView(context, account, filter, iconColor, textColor, resourcesProvider);
                row.addView(iconView, LayoutHelper.createFrame(
                        28, 28,
                        (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                        LocaleController.isRTL ? 0 : 14, 0, LocaleController.isRTL ? 14 : 0, 0
                ));

                TextView nameView = new TextView(context);
                nameView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
                nameView.setTextColor(textColor);
                nameView.setSingleLine(true);
                nameView.setEllipsize(TextUtils.TruncateAt.END);
                nameView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
                CharSequence folderTitle = filter.name != null ? filter.name : "";
                folderTitle = Emoji.replaceEmoji(folderTitle, nameView.getPaint().getFontMetricsInt(), false);
                folderTitle = MessageObject.replaceAnimatedEmoji(folderTitle, filter.entities, nameView.getPaint().getFontMetricsInt());
                nameView.setText(folderTitle);
                row.addView(nameView, LayoutHelper.createFrame(
                        LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                        (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                        LocaleController.isRTL ? 52 : 54, 0, LocaleController.isRTL ? 54 : 52, 0
                ));

                CheckBox2 checkBox = new CheckBox2(context, 21, resourcesProvider);
                checkBox.setDrawUnchecked(true);
                checkBox.setDrawBackgroundAsArc(10);
                checkBox.setColor(Theme.key_checkbox, Theme.key_checkboxCheck, Theme.key_checkboxCheck);
                checkBox.setChecked(checkedState[0], false);
                row.addView(checkBox, LayoutHelper.createFrame(
                        21, 21,
                        (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL,
                        LocaleController.isRTL ? 16 : 0, 0, LocaleController.isRTL ? 0 : 16, 0
                ));

                row.setOnClickListener(v -> {
                    boolean adding = !checkedState[0];
                    if (adding) {
                        int defLimit = mc.config.dialogFiltersChatsLimitDefault.get();
                        int premLimit = mc.config.dialogFiltersChatsLimitPremium.get();
                        boolean isPremium = UserConfig.getInstance(account).isPremium();
                        int nextSize = filter.alwaysShow.size() + 1;
                        if ((nextSize > defLimit && !isPremium) || nextSize > premLimit) {
                            AndroidUtilities.shakeViewSpring(row);
                            BotWebViewVibrationEffect.APP_ERROR.vibrate();
                            fragment.showDialog(new LimitReachedBottomSheet(
                                    fragment, context, LimitReachedBottomSheet.TYPE_CHATS_IN_FOLDER, account, resourcesProvider
                            ));
                            return;
                        }
                        filter.neverShow.remove(effectiveDid);
                        if (!filter.alwaysShow.contains(effectiveDid)) {
                            filter.alwaysShow.add(effectiveDid);
                        }
                    } else {
                        filter.alwaysShow.remove(effectiveDid);
                        filter.pinnedDialogs.delete(effectiveDid);
                        MirrlyPinnedDialogsController.setLocalFilterPin(account, filter.id, effectiveDid, false);
                        if (!filter.isChatlist() && !filter.neverShow.contains(effectiveDid)) {
                            filter.neverShow.add(effectiveDid);
                        }
                    }

                    checkedState[0] = adding;
                    checkBox.setChecked(adding, true);
                    AndroidUtilities.vibrateCursor(row);

                    FilterCreateActivity.saveFilterToServer(
                            filter,
                            filter.flags,
                            filter.name,
                            filter.entities,
                            filter.title_noanimate,
                            filter.color,
                            filter.alwaysShow,
                            filter.neverShow,
                            filter.pinnedDialogs,
                            false,
                            false,
                            true,
                            true,
                            false,
                            fragment,
                            null
                    );

                    if (sheetHolder[0] != null) {
                        String msg = LocaleController.formatString(
                                adding ? R.string.MirrlyFoldersAddedToast : R.string.MirrlyFoldersRemovedToast,
                                filter.name != null ? filter.name : ""
                        );
                        BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                                .createSimpleBulletin(R.raw.done, msg)
                                .show();
                    }
                });

                listCard.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));

                View divider = new View(context);
                divider.setBackgroundColor(dividerColor);
                listCard.addView(divider, LayoutHelper.createLinear(
                        LayoutHelper.MATCH_PARENT, 1,
                        LocaleController.isRTL ? 0 : 54, 0, LocaleController.isRTL ? 54 : 0, 0
                ));
            }
        }

        // Create New Folder row
        int maxCount = UserConfig.getInstance(account).isPremium()
                ? mc.config.dialogFiltersLimitPremium.get()
                : mc.config.dialogFiltersLimitDefault.get();
        FrameLayout createRow = new FrameLayout(context);
        createRow.setBackground(Theme.getSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourcesProvider), false));
        createRow.setMinimumHeight(dp(50));

        ImageView addIcon = new ImageView(context);
        addIcon.setScaleType(ImageView.ScaleType.CENTER);
        Drawable d1 = ContextCompat.getDrawable(context, R.drawable.poll_add_circle);
        Drawable d2 = ContextCompat.getDrawable(context, R.drawable.poll_add_plus);
        if (d1 != null && d2 != null) {
            d1 = d1.mutate();
            d2 = d2.mutate();
            d1.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_switchTrackChecked, resourcesProvider), PorterDuff.Mode.MULTIPLY));
            d2.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_checkboxCheck, resourcesProvider), PorterDuff.Mode.MULTIPLY));
            addIcon.setImageDrawable(new CombinedDrawable(d1, d2));
        } else {
            addIcon.setImageResource(R.drawable.msg_addfolder);
            addIcon.setColorFilter(new PorterDuffColorFilter(accentColor, PorterDuff.Mode.SRC_IN));
        }
        createRow.addView(addIcon, LayoutHelper.createFrame(
                28, 28,
                (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                LocaleController.isRTL ? 0 : 14, 0, LocaleController.isRTL ? 14 : 0, 0
        ));

        TextView createLabel = new TextView(context);
        createLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        createLabel.setTypeface(AndroidUtilities.bold());
        createLabel.setTextColor(accentColor);
        createLabel.setSingleLine(true);
        createLabel.setEllipsize(TextUtils.TruncateAt.END);
        createLabel.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        createLabel.setText(LocaleController.getString(R.string.CreateNewFilter));
        createRow.addView(createLabel, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL,
                LocaleController.isRTL ? 16 : 54, 0, LocaleController.isRTL ? 54 : 16, 0
        ));

        createRow.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(createRow);
            if (customFilters.size() >= maxCount) {
                if (sheetHolder[0] != null) {
                    sheetHolder[0].dismiss();
                }
                fragment.showDialog(new LimitReachedBottomSheet(
                        fragment, context, LimitReachedBottomSheet.TYPE_FOLDERS, account, resourcesProvider
                ));
                return;
            }
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
            ArrayList<Long> initialChats = new ArrayList<>(1);
            initialChats.add(effectiveDid);
            fragment.presentFragment(new FilterCreateActivity(null, initialChats));
        });
        listCard.addView(createRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));

        root.addView(listCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        ButtonWithCounterView doneBtn = new ButtonWithCounterView(context, resourcesProvider).setRound();
        doneBtn.setText(LocaleController.getString(R.string.Done), false);
        doneBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(doneBtn);
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
        });
        root.addView(doneBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    public static void showIconPickerSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            int filterId,
            @Nullable String folderName,
            @Nullable MessagesController.DialogFilter filter,
            @Nullable Runnable onChanged
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        MirrlyFoldersConfig.IconChoice currentChoice = MirrlyFoldersConfig.getFolderIcon(account, filterId);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(14), dp(18), dp(18));
        scrollView.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        int textColor = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int subColor = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        int accentColor = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        int iconDefaultColor = Theme.getColor(Theme.key_dialogIcon, resourcesProvider);

        TextView titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(textColor);
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setText(!TextUtils.isEmpty(folderName) ? folderName : LocaleController.getString(R.string.MirrlyHubFoldersTitle));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 2));

        TextView subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        subtitleView.setTextColor(subColor);
        subtitleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        subtitleView.setText(LocaleController.getString(R.string.MirrlyFoldersIconPickerSubtitle));
        root.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        // Emoji section
        TextView emojiHeader = new TextView(context);
        emojiHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        emojiHeader.setTypeface(AndroidUtilities.bold());
        emojiHeader.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        emojiHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        emojiHeader.setText(LocaleController.getString(R.string.MirrlyFoldersEmojiSection));
        root.addView(emojiHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        LinearLayout emojiCard = new LinearLayout(context);
        emojiCard.setOrientation(LinearLayout.VERTICAL);
        emojiCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        emojiCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider));

        LinearLayout emojiInputRow = new LinearLayout(context);
        emojiInputRow.setOrientation(LinearLayout.HORIZONTAL);
        emojiInputRow.setGravity(Gravity.CENTER_VERTICAL);

        EditTextBoldCursor emojiInput = new EditTextBoldCursor(context);
        emojiInput.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        emojiInput.setTextColor(textColor);
        emojiInput.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourcesProvider));
        emojiInput.setHint(LocaleController.getString(R.string.MirrlyFoldersEmojiHint));
        emojiInput.setBackground(null);
        emojiInput.setSingleLine(true);
        emojiInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        emojiInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(12)});
        emojiInput.setCursorColor(accentColor);
        emojiInput.setCursorSize(dp(20));
        emojiInput.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        if (currentChoice.isEmoji()) {
            emojiInput.setText(currentChoice.emoji);
            emojiInput.setSelection(currentChoice.emoji.length());
        }

        TextView applyEmojiBtn = new TextView(context);
        applyEmojiBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        applyEmojiBtn.setTypeface(AndroidUtilities.bold());
        applyEmojiBtn.setTextColor(Color.WHITE);
        applyEmojiBtn.setGravity(Gravity.CENTER);
        applyEmojiBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        applyEmojiBtn.setText(LocaleController.getString(R.string.MirrlyFoldersEmojiApply));
        GradientDrawable applyBg = new GradientDrawable();
        applyBg.setCornerRadius(dp(10));
        applyBg.setColor(accentColor);
        applyEmojiBtn.setBackground(applyBg);
        ScaleStateListAnimator.apply(applyEmojiBtn, 0.04f, 1.0f);

        Runnable applyCustomEmoji = () -> {
            String raw = emojiInput.getText() != null ? emojiInput.getText().toString().trim() : "";
            String parsed = extractFirstEmoji(raw);
            if (TextUtils.isEmpty(parsed)) {
                AndroidUtilities.shakeViewSpring(emojiInput);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                if (sheetHolder[0] != null) {
                    BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                            .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyFoldersEmojiInvalid))
                            .show();
                }
                return;
            }
            AndroidUtilities.hideKeyboard(emojiInput);
            AndroidUtilities.vibrateCursor(applyEmojiBtn);
            MirrlyFoldersConfig.setFolderEmoji(account, filterId, parsed);
            if (onChanged != null) {
                onChanged.run();
            }
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyFoldersIconApplied)).show();
        };

        applyEmojiBtn.setOnClickListener(v -> applyCustomEmoji.run());
        emojiInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyCustomEmoji.run();
                return true;
            }
            return false;
        });

        if (LocaleController.isRTL) {
            emojiInputRow.addView(applyEmojiBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));
            emojiInputRow.addView(emojiInput, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        } else {
            emojiInputRow.addView(emojiInput, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));
            emojiInputRow.addView(applyEmojiBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        emojiCard.addView(emojiInputRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        HorizontalScrollView emojiScroll = new HorizontalScrollView(context);
        emojiScroll.setHorizontalScrollBarEnabled(false);
        MirrlyUiKit.attachDisallowInterceptTouch(emojiScroll);

        LinearLayout emojiStrip = new LinearLayout(context);
        emojiStrip.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < QUICK_EMOJIS.length; i++) {
            final String em = QUICK_EMOJIS[i];
            boolean selectedEmoji = currentChoice.isEmoji() && em.equals(currentChoice.emoji);
            TextView chip = new TextView(context);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
            chip.setGravity(Gravity.CENTER);
            chip.setText(Emoji.replaceEmoji(em, chip.getPaint().getFontMetricsInt(), false));
            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setCornerRadius(dp(10));
            chipBg.setColor(selectedEmoji
                    ? ColorUtils.setAlphaComponent(accentColor, 0x2E)
                    : ColorUtils.setAlphaComponent(textColor, 0x0D));
            if (selectedEmoji) {
                chipBg.setStroke(dp(1.2f), accentColor);
            }
            chip.setBackground(chipBg);
            ScaleStateListAnimator.apply(chip, 0.08f, 1.2f);
            chip.setOnClickListener(v -> {
                AndroidUtilities.hideKeyboard(emojiInput);
                AndroidUtilities.vibrateCursor(chip);
                MirrlyFoldersConfig.setFolderEmoji(account, filterId, em);
                if (onChanged != null) {
                    onChanged.run();
                }
                if (sheetHolder[0] != null) {
                    sheetHolder[0].dismiss();
                }
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyFoldersIconApplied)).show();
            });
            emojiStrip.addView(chip, LayoutHelper.createLinear(40, 38, 0, 0, i == QUICK_EMOJIS.length - 1 ? 0 : 6, 0));
        }
        emojiScroll.addView(emojiStrip, LayoutHelper.createScroll(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT));
        emojiCard.addView(emojiScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(emojiCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        // 20 Built-in vector icons grid (4 rows x 5 cols)
        TextView vectorHeader = new TextView(context);
        vectorHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        vectorHeader.setTypeface(AndroidUtilities.bold());
        vectorHeader.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        vectorHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        vectorHeader.setText(LocaleController.getString(R.string.MirrlyFoldersVectorSection));
        root.addView(vectorHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

        LinearLayout gridCard = new LinearLayout(context);
        gridCard.setOrientation(LinearLayout.VERTICAL);
        gridCard.setPadding(dp(10), dp(10), dp(10), dp(10));
        gridCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider));

        List<MirrlyFoldersConfig.FolderIconPreset> presets = MirrlyFoldersConfig.ICON_PRESETS;
        int cols = 5;
        int rows = (presets.size() + cols - 1) / cols;
        for (int r = 0; r < rows; r++) {
            LinearLayout rowLayout = new LinearLayout(context);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                int idx = r * cols + c;
                if (idx >= presets.size()) {
                    rowLayout.addView(new View(context), LayoutHelper.createLinear(0, 48, 1f));
                    continue;
                }
                final MirrlyFoldersConfig.FolderIconPreset preset = presets.get(idx);
                boolean selected = currentChoice.isVector() && preset.key.equals(currentChoice.key);

                FrameLayout tile = new FrameLayout(context);
                tile.setContentDescription(LocaleController.getString(preset.labelRes));
                GradientDrawable tileBg = new GradientDrawable();
                tileBg.setCornerRadius(dp(12));
                tileBg.setColor(selected
                        ? ColorUtils.setAlphaComponent(accentColor, 0x2B)
                        : ColorUtils.setAlphaComponent(textColor, 0x0A));
                if (selected) {
                    tileBg.setStroke(dp(1.4f), accentColor);
                }
                tile.setBackground(tileBg);
                ScaleStateListAnimator.apply(tile, 0.08f, 1.2f);

                ImageView iv = new ImageView(context);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageResource(preset.drawableRes);
                iv.setColorFilter(new PorterDuffColorFilter(selected ? accentColor : iconDefaultColor, PorterDuff.Mode.SRC_IN));
                tile.addView(iv, LayoutHelper.createFrame(24, 24, Gravity.CENTER));

                tile.setOnClickListener(v -> {
                    AndroidUtilities.hideKeyboard(emojiInput);
                    AndroidUtilities.vibrateCursor(tile);
                    MirrlyFoldersConfig.setFolderVectorIcon(account, filterId, preset.key);
                    if (onChanged != null) {
                        onChanged.run();
                    }
                    if (sheetHolder[0] != null) {
                        sheetHolder[0].dismiss();
                    }
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyFoldersIconApplied)).show();
                });

                int rightMargin = c == cols - 1 ? 0 : 6;
                rowLayout.addView(tile, LayoutHelper.createLinear(0, 48, 1f, 0, 0, rightMargin, 0));
            }
            gridCard.addView(rowLayout, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, r == rows - 1 ? 0 : 6));
        }
        root.addView(gridCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        if (!currentChoice.isNone()) {
            ButtonWithCounterView resetBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
            resetBtn.setText(LocaleController.getString(R.string.MirrlyFoldersResetIcon), false);
            resetBtn.setOnClickListener(v -> {
                AndroidUtilities.hideKeyboard(emojiInput);
                AndroidUtilities.vibrateCursor(resetBtn);
                MirrlyFoldersConfig.clearFolderIcon(account, filterId);
                if (onChanged != null) {
                    onChanged.run();
                }
                if (sheetHolder[0] != null) {
                    sheetHolder[0].dismiss();
                }
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyFoldersIconResetToast)).show();
            });
            root.addView(resetBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));
        }

        ButtonWithCounterView doneBtn = new ButtonWithCounterView(context, resourcesProvider).setRound();
        doneBtn.setText(LocaleController.getString(R.string.Done), false);
        doneBtn.setOnClickListener(v -> {
            AndroidUtilities.hideKeyboard(emojiInput);
            AndroidUtilities.vibrateCursor(doneBtn);
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
        });
        root.addView(doneBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    @NonNull
    public static View createFolderBadgeView(
            @NonNull Context context,
            int account,
            @Nullable MessagesController.DialogFilter filter,
            int iconColor,
            int textColor,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        int filterId = filter != null ? filter.id : MirrlyFoldersConfig.DEFAULT_FILTER_ID;
        MirrlyFoldersConfig.IconChoice choice = MirrlyFoldersConfig.getFolderIcon(account, filterId);
        if (choice.isEmoji()) {
            TextView tv = new TextView(context);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
            tv.setGravity(Gravity.CENTER);
            tv.setTextColor(textColor);
            tv.setText(Emoji.replaceEmoji(choice.emoji, tv.getPaint().getFontMetricsInt(), false));
            return tv;
        }
        ImageView iv = new ImageView(context);
        iv.setScaleType(ImageView.ScaleType.CENTER);
        if (choice.isVector()) {
            iv.setImageResource(choice.drawableRes);
            iv.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
            return iv;
        }
        if (filter == null) {
            iv.setImageResource(R.drawable.mirrly_folder_all);
            iv.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
            return iv;
        }
        int flagIcon = resolveNativeFlagIcon(filter);
        Drawable folderDrawable = new FolderDrawable(context, flagIcon, filter.color);
        folderDrawable.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.MULTIPLY));
        iv.setImageDrawable(folderDrawable);
        return iv;
    }

    private static int resolveNativeFlagIcon(@NonNull MessagesController.DialogFilter filter) {
        if ((filter.flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == (MessagesController.DIALOG_FILTER_FLAG_CONTACTS | MessagesController.DIALOG_FILTER_FLAG_NON_CONTACTS)) {
            return R.drawable.msg_openprofile;
        } else if ((filter.flags & MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_READ) != 0 && (filter.flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) {
            return R.drawable.msg_markunread;
        } else if ((filter.flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == MessagesController.DIALOG_FILTER_FLAG_CHANNELS) {
            return R.drawable.msg_channel;
        } else if ((filter.flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == MessagesController.DIALOG_FILTER_FLAG_GROUPS) {
            return R.drawable.msg_groups;
        } else if ((filter.flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == MessagesController.DIALOG_FILTER_FLAG_CONTACTS) {
            return R.drawable.msg_contacts;
        } else if ((filter.flags & MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS) == MessagesController.DIALOG_FILTER_FLAG_BOTS) {
            return R.drawable.msg_bots;
        }
        return R.drawable.msg_folders;
    }

    @Nullable
    private static String extractFirstEmoji(@Nullable String raw) {
        if (TextUtils.isEmpty(raw)) {
            return null;
        }
        ArrayList<Emoji.EmojiSpanRange> ranges = Emoji.parseEmojis(raw);
        if (ranges != null && !ranges.isEmpty()) {
            Emoji.EmojiSpanRange first = ranges.get(0);
            if (first != null && first.start >= 0 && first.end > first.start && first.end <= raw.length()) {
                return raw.substring(first.start, first.end);
            }
        }
        int cp = raw.codePointAt(0);
        if (Character.isLetterOrDigit(cp) && cp < 0x2000) {
            return null;
        }
        if (cp <= 0x2000) {
            return null;
        }
        int count = Character.charCount(cp);
        return raw.substring(0, count);
    }
}
