package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBotPostDispatcher;
import org.telegram.messenger.mirrly.MirrlyBotSessionHelper;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore;
import org.telegram.messenger.mirrly.MirrlyStandaloneBotStore.StandaloneBotSummary;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.OutlineTextContainerView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;

/**
 * In-editor FrostedBottomSheet for connecting, verifying, selecting, and removing
 * standalone HTTPS Bot API tokens without signing into a Telegram client account.
 */
public final class MirrlyBotTokenSettingsSheet {

    private MirrlyBotTokenSettingsSheet() {
    }

    public static void show(
            @Nullable BaseFragment fragment,
            long channelId,
            @Nullable String channelTitle,
            @Nullable String channelUsername,
            long selectedBotId,
            @NonNull Utilities.Callback<Long> onSelectedBotChanged
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Context context = fragment.getParentActivity();
        final Theme.ResourcesProvider rp = fragment.getResourceProvider();
        final long[] currentSelected = new long[]{selectedBotId};
        final boolean[] isVerifying = new boolean[]{false};

        final MirrlyUiKit.FrostedBottomSheet sheet = new MirrlyUiKit.FrostedBottomSheet(context, true, rp);
        sheet.setApplyBottomPadding(false);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, dp(8), 0, dp(14));

        int titleColor = Theme.getColor(Theme.key_dialogTextBlack, rp);
        int subtitleColor = Theme.getColor(Theme.key_dialogTextGray2, rp);
        int headerColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, rp);
        int accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, rp);

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(R.string.MirrlyBotTokenSettingsTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(titleColor);
        titleView.setPadding(dp(18), dp(6), dp(18), dp(2));
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(titleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView subtitleView = new TextView(context);
        subtitleView.setText(LocaleController.getString(R.string.MirrlyBotTokenSettingsSubtitle));
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
        subtitleView.setTextColor(subtitleColor);
        subtitleView.setLineSpacing(dp(2), 1f);
        subtitleView.setPadding(dp(18), dp(2), dp(18), dp(10));
        subtitleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(subtitleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView connectedHeader = new TextView(context);
        connectedHeader.setText(LocaleController.getString(R.string.MirrlyBotTokenConnectedHeader));
        connectedHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        connectedHeader.setTypeface(AndroidUtilities.bold());
        connectedHeader.setTextColor(headerColor);
        connectedHeader.setPadding(dp(18), dp(2), dp(18), dp(6));
        connectedHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(connectedHeader, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout botsListContainer = new LinearLayout(context);
        botsListContainer.setOrientation(LinearLayout.VERTICAL);
        botsListContainer.setPadding(dp(16), 0, dp(16), dp(6));
        container.addView(botsListContainer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        View divider = new View(context);
        divider.setBackgroundColor(Theme.getColor(Theme.key_divider, rp));
        container.addView(divider, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 1, 16, 4, 16, 8));

        TextView addHeader = new TextView(context);
        addHeader.setText(LocaleController.getString(R.string.MirrlyBotTokenAddSection));
        addHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        addHeader.setTypeface(AndroidUtilities.bold());
        addHeader.setTextColor(headerColor);
        addHeader.setPadding(dp(18), dp(2), dp(18), dp(4));
        addHeader.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        container.addView(addHeader, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        OutlineTextContainerView tokenOutline = new OutlineTextContainerView(context, rp);
        tokenOutline.setText(LocaleController.getString(R.string.MirrlyBotTokenFieldLabel));
        EditTextBoldCursor tokenField = new EditTextBoldCursor(context);
        tokenField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        tokenField.setTextColor(titleColor);
        tokenField.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, rp));
        tokenField.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, rp));
        tokenField.setCursorSize(dp(19));
        tokenField.setCursorWidth(1.5f);
        tokenField.setBackground(null);
        tokenField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        tokenField.setTypeface(Typeface.MONOSPACE);
        tokenField.setMinLines(1);
        tokenField.setMaxLines(3);
        tokenField.setHorizontallyScrolling(false);
        tokenField.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        tokenField.setTextDirection(View.TEXT_DIRECTION_LTR);
        tokenField.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        tokenField.setHint(LocaleController.getString(R.string.MirrlyBotTokenHint));
        tokenField.setPadding(dp(14), dp(11), dp(14), dp(11));
        tokenField.setOnFocusChangeListener((v, hasFocus) -> tokenOutline.animateSelection(hasFocus ? 1f : 0f));
        tokenField.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                tokenOutline.animateError(0f);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        tokenOutline.attachEditText(tokenField);
        tokenOutline.addView(tokenField, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        container.addView(tokenOutline, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 4, 16, 4));

        LinearLayout pasteRow = new LinearLayout(context);
        pasteRow.setOrientation(LinearLayout.HORIZONTAL);
        pasteRow.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        pasteRow.setPadding(dp(16), 0, dp(16), dp(8));

        TextView pasteChip = new TextView(context);
        pasteChip.setText(LocaleController.getString(R.string.MirrlyBotTokenPaste));
        pasteChip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        pasteChip.setTypeface(AndroidUtilities.bold());
        pasteChip.setTextColor(accentColor);
        pasteChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        pasteChip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(8, rp, true));
        ScaleStateListAnimator.apply(pasteChip, 0.03f, 1.25f);
        pasteChip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            CharSequence clip = null;
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                clip = cm.getPrimaryClip().getItemAt(0).coerceToText(context);
            }
            String trimmed = clip != null ? clip.toString().trim() : "";
            if (trimmed.isEmpty()) {
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotClipboardEmpty))
                        .show();
                return;
            }
            tokenField.setText(trimmed);
            tokenField.setSelection(trimmed.length());
            tokenOutline.animateError(0f);
        });
        pasteRow.addView(pasteChip, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        container.addView(pasteRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final ButtonWithCounterView verifyBtn = MirrlyUiKit.createFlickerButton(context, rp, true);
        verifyBtn.setText(LocaleController.getString(R.string.MirrlyBotTokenVerifyAdd), false);
        ScaleStateListAnimator.apply(verifyBtn, 0.02f, 1.3f);
        container.addView(verifyBtn, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 44, 16, 2, 16, 2));

        final Runnable[] rebuildListRef = new Runnable[1];
        rebuildListRef[0] = () -> {
            botsListContainer.removeAllViews();
            ArrayList<StandaloneBotSummary> bots = MirrlyStandaloneBotStore.getInstance().getBotSummaries();
            if (bots.isEmpty()) {
                TextView emptyTv = new TextView(context);
                emptyTv.setText(LocaleController.getString(R.string.MirrlyBotTokenNoBotsYet));
                emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
                emptyTv.setTextColor(subtitleColor);
                emptyTv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
                emptyTv.setPadding(dp(2), dp(4), dp(2), dp(6));
                botsListContainer.addView(emptyTv, LayoutHelper.createLinear(
                        LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                return;
            }

            if (currentSelected[0] <= 0L) {
                currentSelected[0] = MirrlyStandaloneBotStore.getInstance().getSelectedBotIdForChannel(channelId);
                onSelectedBotChanged.run(currentSelected[0]);
            }

            for (int i = 0; i < bots.size(); i++) {
                final StandaloneBotSummary bot = bots.get(i);
                final boolean selected = bot.botUserId == currentSelected[0];

                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(9), dp(8), dp(9));
                row.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(11, rp, true));
                ScaleStateListAnimator.apply(row, 0.02f, 1.15f);

                FrameLayout badge = new FrameLayout(context);
                badge.setBackground(Theme.createCircleDrawable(dp(30),
                        selected ? accentColor : Theme.multAlpha(subtitleColor, 0.22f)));
                ImageView badgeIcon = new ImageView(context);
                badgeIcon.setImageResource(selected ? R.drawable.msg_select : R.drawable.msg_folders_bots);
                badgeIcon.setColorFilter(new PorterDuffColorFilter(
                        selected ? Color.WHITE : titleColor, PorterDuff.Mode.SRC_IN));
                badge.addView(badgeIcon, LayoutHelper.createFrame(16, 16, Gravity.CENTER));

                LinearLayout textCol = new LinearLayout(context);
                textCol.setOrientation(LinearLayout.VERTICAL);

                TextView nameTv = new TextView(context);
                String nameText = !TextUtils.isEmpty(bot.firstName)
                        ? (bot.displayHandle() + " · " + bot.firstName)
                        : bot.displayHandle();
                nameTv.setText(nameText);
                nameTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f);
                nameTv.setTypeface(AndroidUtilities.bold());
                nameTv.setTextColor(titleColor);
                nameTv.setSingleLine(true);
                nameTv.setEllipsize(TextUtils.TruncateAt.END);
                nameTv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

                TextView statusTv = new TextView(context);
                boolean adminOk = channelId > 0L && bot.isVerifiedForChannel(channelId);
                statusTv.setText(LocaleController.getString(
                        adminOk ? R.string.MirrlyBotTokenStatusVerified : R.string.MirrlyBotTokenStatusDirect));
                statusTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
                statusTv.setTextColor(adminOk
                        ? Theme.getColor(Theme.key_windowBackgroundWhiteGreenText, rp)
                        : subtitleColor);
                statusTv.setSingleLine(true);
                statusTv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

                textCol.addView(nameTv, LayoutHelper.createLinear(
                        LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                textCol.addView(statusTv, LayoutHelper.createLinear(
                        LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 1, 0, 0));

                ImageView moreBtn = new ImageView(context);
                moreBtn.setImageResource(R.drawable.ic_ab_other);
                moreBtn.setScaleType(ImageView.ScaleType.CENTER);
                moreBtn.setColorFilter(new PorterDuffColorFilter(subtitleColor, PorterDuff.Mode.SRC_IN));
                moreBtn.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, rp), 1));
                ScaleStateListAnimator.apply(moreBtn, 0.04f, 1.25f);

                View.OnClickListener showBotOptions = v -> {
                    AndroidUtilities.vibrateCursor(v);
                    ItemOptions opts = ItemOptions.makeOptions(sheet.getContainer(), rp, moreBtn);
                    opts.setBlur(true);
                    opts.add(R.drawable.msg_select, LocaleController.getString(R.string.MirrlyBotTokenUseForChannel), () -> {
                        MirrlyStandaloneBotStore.getInstance().setSelectedBotForChannel(channelId, bot.botUserId);
                        currentSelected[0] = bot.botUserId;
                        onSelectedBotChanged.run(bot.botUserId);
                        rebuildListRef[0].run();
                        sheet.dismiss();
                    });
                    if (channelId > 0L) {
                        opts.add(R.drawable.msg_info, LocaleController.getString(R.string.MirrlyBotTokenCheckRights), () -> {
                            MirrlyBotPostDispatcher.checkBotChannelAdminViaBotApi(
                                    bot.botUserId,
                                    channelId,
                                    channelUsername,
                                    (canPost, errText) -> {
                                        if (!sheet.isShowing()) {
                                            return;
                                        }
                                        rebuildListRef[0].run();
                                        if (canPost) {
                                            BotWebViewVibrationEffect.NOTIFICATION_SUCCESS.vibrate();
                                            BulletinFactory.of(sheet.getContainer(), rp)
                                                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyBotTokenAdminOk))
                                                    .show();
                                        } else {
                                            BotWebViewVibrationEffect.APP_ERROR.vibrate();
                                            BulletinFactory.of(sheet.getContainer(), rp)
                                                    .createSimpleBulletin(R.raw.info, LocaleController.formatString(
                                                            R.string.MirrlyBotTokenNotAdminWarn, bot.displayHandle()))
                                                    .show();
                                        }
                                    }
                            );
                        });
                    }
                    opts.add(R.drawable.msg_delete, LocaleController.getString(R.string.MirrlyBotTokenRemove), true, () -> {
                        MirrlyStandaloneBotStore.getInstance().removeBot(bot.botUserId);
                        if (currentSelected[0] == bot.botUserId) {
                            currentSelected[0] = MirrlyStandaloneBotStore.getInstance().getSelectedBotIdForChannel(channelId);
                            onSelectedBotChanged.run(currentSelected[0]);
                        }
                        rebuildListRef[0].run();
                        BulletinFactory.of(sheet.getContainer(), rp)
                                .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotTokenRemoved))
                                .show();
                    });
                    opts.show();
                };
                moreBtn.setOnClickListener(showBotOptions);

                row.setOnClickListener(v -> {
                    AndroidUtilities.vibrateCursor(v);
                    MirrlyStandaloneBotStore.getInstance().setSelectedBotForChannel(channelId, bot.botUserId);
                    currentSelected[0] = bot.botUserId;
                    onSelectedBotChanged.run(bot.botUserId);
                    rebuildListRef[0].run();
                });
                row.setOnLongClickListener(v -> {
                    BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
                    showBotOptions.onClick(moreBtn);
                    return true;
                });

                if (LocaleController.isRTL) {
                    row.addView(moreBtn, LayoutHelper.createLinear(32, 32, 0, 0, 4, 0));
                    row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 10, 0));
                    row.addView(badge, LayoutHelper.createLinear(30, 30));
                } else {
                    row.addView(badge, LayoutHelper.createLinear(30, 30, 0, 0, 10, 0));
                    row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
                    row.addView(moreBtn, LayoutHelper.createLinear(32, 32, 4, 0, 0, 0));
                }

                botsListContainer.addView(row, LayoutHelper.createLinear(
                        LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));
            }
        };

        final int[] activeAttemptGen = new int[]{0};
        final Runnable[] activeWatchdog = new Runnable[1];

        final Runnable cancelWatchdog = () -> {
            if (activeWatchdog[0] != null) {
                AndroidUtilities.cancelRunOnUIThread(activeWatchdog[0]);
                activeWatchdog[0] = null;
            }
        };

        final Runnable submitToken = () -> {
            if (isVerifying[0]) {
                return;
            }
            String raw = tokenField.getText() != null ? tokenField.getText().toString().trim() : "";
            MirrlyBotSessionHelper.ParsedBotToken parsed = MirrlyBotSessionHelper.parseToken(raw);
            if (parsed == null) {
                tokenOutline.animateError(1f);
                AndroidUtilities.shakeViewSpring(tokenOutline, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotTokenInvalidFormat))
                        .show();
                return;
            }

            cancelWatchdog.run();
            final int myGen = ++activeAttemptGen[0];
            isVerifying[0] = true;
            verifyBtn.setLoading(true);
            verifyBtn.setEnabled(false);

            activeWatchdog[0] = () -> {
                if (activeAttemptGen[0] != myGen || !isVerifying[0] || !sheet.isShowing()) {
                    return;
                }
                activeAttemptGen[0]++;
                isVerifying[0] = false;
                verifyBtn.setLoading(false);
                verifyBtn.setEnabled(true);
                tokenOutline.animateError(1f);
                AndroidUtilities.shakeViewSpring(tokenOutline, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotTokenVerifyTimeout))
                        .show();
            };
            AndroidUtilities.runOnUIThread(activeWatchdog[0], 38_000L);

            MirrlyBotPostDispatcher.verifyBotTokenViaBotApi(
                    parsed.token,
                    channelId,
                    channelUsername,
                    (summary, canPost, warnOrErr) -> {
                        if (activeAttemptGen[0] != myGen || !sheet.isShowing()) {
                            return;
                        }
                        cancelWatchdog.run();
                        isVerifying[0] = false;
                        verifyBtn.setLoading(false);
                        verifyBtn.setEnabled(true);

                        if (summary == null) {
                            tokenOutline.animateError(1f);
                            AndroidUtilities.shakeViewSpring(tokenOutline, 4f);
                            BotWebViewVibrationEffect.APP_ERROR.vibrate();
                            String errText;
                            if (MirrlyBotPostDispatcher.ERR_BOT_API_TIMEOUT.equals(warnOrErr)
                                    || (warnOrErr != null && warnOrErr.toLowerCase().contains("timeout"))) {
                                errText = LocaleController.getString(R.string.MirrlyBotTokenVerifyTimeout);
                            } else if (!TextUtils.isEmpty(warnOrErr)
                                    && warnOrErr.toLowerCase().contains("unauthorized")) {
                                errText = LocaleController.getString(R.string.MirrlyBotTokenRejected);
                            } else {
                                errText = !TextUtils.isEmpty(warnOrErr) ? warnOrErr : LocaleController.getString(R.string.MirrlyBotTokenRejected);
                            }
                            BulletinFactory.of(sheet.getContainer(), rp)
                                    .createSimpleBulletin(R.raw.error, errText)
                                    .show();
                            return;
                        }

                        tokenField.setText("");
                        AndroidUtilities.hideKeyboard(tokenField);
                        currentSelected[0] = summary.botUserId;
                        onSelectedBotChanged.run(summary.botUserId);
                        rebuildListRef[0].run();

                        if (channelId <= 0L || canPost) {
                            BotWebViewVibrationEffect.NOTIFICATION_SUCCESS.vibrate();
                            BulletinFactory.of(sheet.getContainer(), rp)
                                    .createSimpleBulletin(R.raw.done, LocaleController.formatString(
                                            R.string.MirrlyBotTokenSaved, summary.displayHandle()))
                                    .show();
                        } else {
                            BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
                            BulletinFactory.of(sheet.getContainer(), rp)
                                    .createSimpleBulletin(R.raw.info, LocaleController.formatString(
                                            R.string.MirrlyBotTokenNotAdminWarn, summary.displayHandle()))
                                    .show();
                        }
                    }
            );
        };

        verifyBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            submitToken.run();
        });
        tokenField.setOnEditorActionListener((tv, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitToken.run();
                return true;
            }
            return false;
        });

        sheet.setOnDismissListener(d -> {
            cancelWatchdog.run();
            activeAttemptGen[0]++;
            isVerifying[0] = false;
            tokenField.setText("");
            AndroidUtilities.hideKeyboard(tokenField);
        });

        rebuildListRef[0].run();
        scrollView.addView(container);
        sheet.setCustomView(scrollView);
        sheet.show();
    }
}
