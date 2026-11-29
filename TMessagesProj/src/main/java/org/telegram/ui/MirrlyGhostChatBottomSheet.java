package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.mirrly.MirrlyGhostConfig;
import org.telegram.messenger.mirrly.MirrlyGhostController;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.RadioCell;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.messenger.utils.ViewOutlineProviderImpl;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * Native frosted BottomSheet for configuring per-chat Ghost Mode exceptions
 * (read receipts suppression override and typing activity status override).
 */
public final class MirrlyGhostChatBottomSheet {

    private MirrlyGhostChatBottomSheet() {
    }

    public static void show(
            @Nullable BaseFragment fragment,
            long dialogId,
            int account,
            @Nullable Runnable onUpdated
    ) {
        show(fragment, fragment != null ? fragment.getResourceProvider() : null, account, dialogId, onUpdated);
    }

    public static void show(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            long dialogId,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null || dialogId == 0) {
            return;
        }
        Context context = fragment.getParentActivity();
        MessagesController mc = MessagesController.getInstance(account);

        String title;
        String subtitle = "";
        TLRPC.User user = null;
        TLRPC.Chat chat = null;

        if (DialogObject.isUserDialog(dialogId)) {
            user = mc.getUser(dialogId);
            if (user != null) {
                title = UserObject.getUserName(user);
                if (!TextUtils.isEmpty(user.username)) {
                    subtitle = "@" + user.username;
                } else if (user.bot) {
                    subtitle = LocaleController.getString(R.string.Bot);
                } else {
                    subtitle = LocaleController.getString(R.string.MirrlyGhostChipMessages);
                }
            } else {
                title = "ID " + dialogId;
            }
        } else if (DialogObject.isChatDialog(dialogId)) {
            chat = mc.getChat(-dialogId);
            if (chat != null) {
                title = chat.title;
                if (!TextUtils.isEmpty(chat.username)) {
                    subtitle = "@" + chat.username;
                } else if (chat.megagroup) {
                    subtitle = LocaleController.getString("MegaGroup", R.string.AccDescrGroup);
                } else if (chat.broadcast) {
                    subtitle = LocaleController.getString("Channel", R.string.ProfileChannel);
                } else {
                    subtitle = LocaleController.getString("Group", R.string.AccDescrGroup);
                }
            } else {
                title = "ID " + dialogId;
            }
        } else if (DialogObject.isEncryptedDialog(dialogId)) {
            int encId = DialogObject.getEncryptedChatId(dialogId);
            TLRPC.EncryptedChat encChat = mc.getEncryptedChat(encId);
            if (encChat != null) {
                user = mc.getUser(encChat.user_id);
                title = user != null ? UserObject.getUserName(user) : ("ID " + encChat.user_id);
                subtitle = LocaleController.getString(R.string.SecretChat);
            } else {
                title = "ID " + dialogId;
                subtitle = LocaleController.getString(R.string.SecretChat);
            }
        } else {
            title = "ID " + dialogId;
        }

        MirrlyGhostConfig.DialogExclusion existing = MirrlyGhostConfig.getDialogExclusion(account, dialogId);
        final int[] selectedRead = new int[]{existing != null ? existing.readState : MirrlyGhostConfig.EXCLUSION_DEFAULT};
        final int[] selectedTyping = new int[]{existing != null ? existing.typingState : MirrlyGhostConfig.EXCLUSION_DEFAULT};

        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        int blueAccent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(18));
        scrollView.addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Header: Star particles and avatar
        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);
        StarParticlesView particles = MirrlyUiKit.createHeaderParticles(context, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 84, Gravity.CENTER));

        BackupImageView avatarView = new BackupImageView(context);
        avatarView.setRoundRadius(dp(30));
        AvatarDrawable avatarDrawable = new AvatarDrawable();
        if (user != null) {
            avatarDrawable.setInfo(account, user);
            avatarView.setForUserOrChat(user, avatarDrawable);
        } else if (chat != null) {
            avatarDrawable.setInfo(account, chat);
            avatarView.setForUserOrChat(chat, avatarDrawable);
        } else {
            avatarDrawable.setInfo(dialogId, title, null);
            avatarView.setImageDrawable(avatarDrawable);
        }
        ScaleStateListAnimator.apply(avatarView);
        avatarView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(avatarView);
            particles.flingParticles(105f);
            avatarView.animate().cancel();
            avatarView.setScaleX(0.88f);
            avatarView.setScaleY(0.88f);
            avatarView.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new OvershootInterpolator(2.2f)).start();
        });
        headerBox.addView(avatarView, LayoutHelper.createFrame(60, 60, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 84, 0, 0, 0, 4));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.formatString("MirrlyGhostChatSheetTitle", R.string.MirrlyGhostChatSheetTitle, title));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(textPrimary);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView subtitleView = new TextView(context);
            subtitleView.setText(subtitle);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            subtitleView.setGravity(Gravity.CENTER);
            subtitleView.setTextColor(textSecondary);
            root.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        }

        boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
        int surfaceFill = ColorUtils.setAlphaComponent(isDark ? Color.WHITE : Color.BLACK, isDark ? 0x16 : 0x0D);
        int surfaceRim = MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider);

        // Section 1: Read Receipts
        TextView readHeader = new TextView(context);
        readHeader.setText(LocaleController.getString(R.string.MirrlyGhostChatSectionRead));
        readHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        readHeader.setTypeface(AndroidUtilities.bold());
        readHeader.setTextColor(blueAccent);
        root.addView(readHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6));

        LinearLayout readCard = new LinearLayout(context);
        readCard.setOrientation(LinearLayout.VERTICAL);
        readCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, surfaceFill, surfaceRim, resourcesProvider, false));
        readCard.setOutlineProvider(ViewOutlineProviderImpl.boundsWithPaddingRoundRect(0, dp(14)));
        readCard.setClipToOutline(true);

        RadioCell readDefault = new RadioCell(context, true, 16, resourcesProvider);
        readDefault.setText(LocaleController.getString(R.string.MirrlyGhostExclusionDefault), selectedRead[0] == MirrlyGhostConfig.EXCLUSION_DEFAULT, true);
        readDefault.setBackground(Theme.getSelectorDrawable(false));

        RadioCell readAlways = new RadioCell(context, true, 16, resourcesProvider);
        readAlways.setText(LocaleController.getString(R.string.MirrlyGhostExclusionAlwaysRead), selectedRead[0] == MirrlyGhostConfig.EXCLUSION_ALWAYS, true);
        readAlways.setBackground(Theme.getSelectorDrawable(false));

        RadioCell readNever = new RadioCell(context, true, 16, resourcesProvider);
        readNever.setText(LocaleController.getString(R.string.MirrlyGhostExclusionNeverRead), selectedRead[0] == MirrlyGhostConfig.EXCLUSION_NEVER, false);
        readNever.setBackground(Theme.getSelectorDrawable(false));

        readDefault.setOnClickListener(v -> {
            selectedRead[0] = MirrlyGhostConfig.EXCLUSION_DEFAULT;
            readDefault.setChecked(true, true);
            readAlways.setChecked(false, true);
            readNever.setChecked(false, true);
            AndroidUtilities.vibrateCursor(v);
        });
        readAlways.setOnClickListener(v -> {
            selectedRead[0] = MirrlyGhostConfig.EXCLUSION_ALWAYS;
            readDefault.setChecked(false, true);
            readAlways.setChecked(true, true);
            readNever.setChecked(false, true);
            AndroidUtilities.vibrateCursor(v);
        });
        readNever.setOnClickListener(v -> {
            selectedRead[0] = MirrlyGhostConfig.EXCLUSION_NEVER;
            readDefault.setChecked(false, true);
            readAlways.setChecked(false, true);
            readNever.setChecked(true, true);
            AndroidUtilities.vibrateCursor(v);
        });

        readCard.addView(readDefault, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        readCard.addView(readAlways, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        readCard.addView(readNever, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(readCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        // Section 2: Typing Activity Status
        TextView typingHeader = new TextView(context);
        typingHeader.setText(LocaleController.getString(R.string.MirrlyGhostChatSectionTyping));
        typingHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        typingHeader.setTypeface(AndroidUtilities.bold());
        typingHeader.setTextColor(blueAccent);
        root.addView(typingHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 4, 0, 4, 6));

        LinearLayout typingCard = new LinearLayout(context);
        typingCard.setOrientation(LinearLayout.VERTICAL);
        typingCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, surfaceFill, surfaceRim, resourcesProvider, false));
        typingCard.setOutlineProvider(ViewOutlineProviderImpl.boundsWithPaddingRoundRect(0, dp(14)));
        typingCard.setClipToOutline(true);

        RadioCell typingDefault = new RadioCell(context, true, 16, resourcesProvider);
        typingDefault.setText(LocaleController.getString(R.string.MirrlyGhostExclusionDefault), selectedTyping[0] == MirrlyGhostConfig.EXCLUSION_DEFAULT, true);
        typingDefault.setBackground(Theme.getSelectorDrawable(false));

        RadioCell typingAlways = new RadioCell(context, true, 16, resourcesProvider);
        typingAlways.setText(LocaleController.getString(R.string.MirrlyGhostExclusionAlwaysTyping), selectedTyping[0] == MirrlyGhostConfig.EXCLUSION_ALWAYS, true);
        typingAlways.setBackground(Theme.getSelectorDrawable(false));

        RadioCell typingNever = new RadioCell(context, true, 16, resourcesProvider);
        typingNever.setText(LocaleController.getString(R.string.MirrlyGhostExclusionNeverTyping), selectedTyping[0] == MirrlyGhostConfig.EXCLUSION_NEVER, false);
        typingNever.setBackground(Theme.getSelectorDrawable(false));

        typingDefault.setOnClickListener(v -> {
            selectedTyping[0] = MirrlyGhostConfig.EXCLUSION_DEFAULT;
            typingDefault.setChecked(true, true);
            typingAlways.setChecked(false, true);
            typingNever.setChecked(false, true);
            AndroidUtilities.vibrateCursor(v);
        });
        typingAlways.setOnClickListener(v -> {
            selectedTyping[0] = MirrlyGhostConfig.EXCLUSION_ALWAYS;
            typingDefault.setChecked(false, true);
            typingAlways.setChecked(true, true);
            typingNever.setChecked(false, true);
            AndroidUtilities.vibrateCursor(v);
        });
        typingNever.setOnClickListener(v -> {
            selectedTyping[0] = MirrlyGhostConfig.EXCLUSION_NEVER;
            typingDefault.setChecked(false, true);
            typingAlways.setChecked(false, true);
            typingNever.setChecked(true, true);
            AndroidUtilities.vibrateCursor(v);
        });

        typingCard.addView(typingDefault, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        typingCard.addView(typingAlways, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        typingCard.addView(typingNever, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(typingCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 16));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        // Save Button
        ButtonWithCounterView saveBtn = new ButtonWithCounterView(context, resourcesProvider).setRound();
        saveBtn.setText(LocaleController.getString(R.string.Save), false);
        saveBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(saveBtn);
            MirrlyGhostConfig.setDialogExclusion(account, dialogId, selectedRead[0], selectedTyping[0]);
            if (sheetHolder[0] != null) {
                sheetHolder[0].dismiss();
            }
            BulletinFactory.of(fragment)
                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyGhostChatSheetSaved))
                    .show();
            if (onUpdated != null) {
                onUpdated.run();
            }
        });
        root.addView(saveBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, (existing != null && !existing.isDefault()) ? 8 : 0));

        // Reset Button (if customized)
        if (existing != null && !existing.isDefault()) {
            ButtonWithCounterView resetBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
            resetBtn.setText(LocaleController.getString(R.string.MirrlyGhostChatSheetReset), false);
            resetBtn.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(resetBtn);
                MirrlyGhostConfig.removeDialogExclusion(account, dialogId);
                if (sheetHolder[0] != null) {
                    sheetHolder[0].dismiss();
                }
                BulletinFactory.of(fragment)
                        .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyGhostChatSheetResetToast))
                        .show();
                if (onUpdated != null) {
                    onUpdated.run();
                }
            });
            root.addView(resetBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }
}
