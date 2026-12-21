package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBotPostModels;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotButtonSpec;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.OutlineTextContainerView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.voip.CellFlickerDrawable;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * Compact, native Telegram FrostedBottomSheet for creating or editing an inline
 * URL button with live interactive Telegram button preview, URL quick-fill chips,
 * Layer 235 color styles, row reordering controls, and 2-tap inline deletion.
 */
public final class MirrlyBotButtonEditorSheet {

    private MirrlyBotButtonEditorSheet() {
    }

    public static int resolveButtonStyleBgColor(int style, @Nullable Theme.ResourcesProvider rp) {
        switch (MirrlyBotPostModels.clampStyle(style)) {
            case MirrlyBotPostModels.STYLE_PRIMARY:
                return Theme.getColor(Theme.key_botKeyboard_button_primary, rp);
            case MirrlyBotPostModels.STYLE_SUCCESS:
                return Theme.getColor(Theme.key_botKeyboard_button_success, rp);
            case MirrlyBotPostModels.STYLE_DANGER:
                return Theme.getColor(Theme.key_botKeyboard_button_danger, rp);
            case MirrlyBotPostModels.STYLE_DEFAULT:
            default:
                int base = Theme.getColor(Theme.key_dialogBackgroundGray, rp);
                int text = Theme.getColor(Theme.key_dialogTextBlack, rp);
                boolean dark = AndroidUtilities.computePerceivedBrightness(
                        Theme.getColor(Theme.key_dialogBackground, rp)) < 0.5f;
                return ColorUtils.blendARGB(base, dark ? Color.WHITE : text, dark ? 0.14f : 0.08f);
        }
    }

    public static int resolveButtonStyleTextColor(int style, @Nullable Theme.ResourcesProvider rp) {
        int clamped = MirrlyBotPostModels.clampStyle(style);
        if (clamped == MirrlyBotPostModels.STYLE_DEFAULT) {
            return Theme.getColor(Theme.key_dialogTextBlack, rp);
        }
        int bg = resolveButtonStyleBgColor(clamped, rp);
        return ColorUtils.calculateLuminance(bg) > 0.55 ? Color.BLACK : Color.WHITE;
    }

    public static void show(
            @Nullable BaseFragment fragment,
            @Nullable BotButtonSpec existing,
            int indexInRow,
            int rowSize,
            @NonNull Utilities.Callback<BotButtonSpec> onSave,
            @Nullable Utilities.Callback<Integer> onMoveDelta,
            @Nullable Runnable onDelete
    ) {
        show(fragment, existing, indexInRow, rowSize, null, onSave, onMoveDelta, onDelete);
    }

    public static void show(
            @Nullable BaseFragment fragment,
            @Nullable BotButtonSpec existing,
            int indexInRow,
            int rowSize,
            @Nullable String channelUsername,
            @NonNull Utilities.Callback<BotButtonSpec> onSave,
            @Nullable Utilities.Callback<Integer> onMoveDelta,
            @Nullable Runnable onDelete
    ) {
        show(fragment, existing, indexInRow, rowSize, channelUsername, false, onSave, onMoveDelta, onDelete);
    }

    public static void show(
            @Nullable BaseFragment fragment,
            @Nullable BotButtonSpec existing,
            int indexInRow,
            int rowSize,
            @Nullable String channelUsername,
            boolean allowChannelPlaceholder,
            @NonNull Utilities.Callback<BotButtonSpec> onSave,
            @Nullable Utilities.Callback<Integer> onMoveDelta,
            @Nullable Runnable onDelete
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Context context = fragment.getParentActivity();
        final Theme.ResourcesProvider rp = fragment.getResourceProvider();
        final boolean isEdit = existing != null;

        final int[] selectedStyle = new int[]{
                existing != null ? MirrlyBotPostModels.clampStyle(existing.style) : MirrlyBotPostModels.STYLE_DEFAULT
        };
        final boolean[] deleteArmed = new boolean[]{false};

        final MirrlyUiKit.FrostedBottomSheet sheet = new MirrlyUiKit.FrostedBottomSheet(context, true, rp);
        sheet.setApplyBottomPadding(false);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(4), 0, dp(12));
        scrollView.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        ));

        // Compact header bar with optional reorder/delete actions
        FrameLayout headerRow = new FrameLayout(context);
        headerRow.setPadding(dp(18), dp(8), dp(14), dp(4));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(
                isEdit ? R.string.MirrlyBotPostBtnEditTitle : R.string.MirrlyBotPostBtnNewTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        titleView.setGravity(Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));
        headerRow.addView(titleView, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT)
        ));

        if (isEdit) {
            LinearLayout actionsRow = new LinearLayout(context);
            actionsRow.setOrientation(LinearLayout.HORIZONTAL);
            actionsRow.setGravity(Gravity.CENTER_VERTICAL);
            int iconColor = Theme.getColor(Theme.key_dialogTextGray2, rp);

            if (onMoveDelta != null && rowSize > 1) {
                if (indexInRow > 0) {
                    ImageView leftBtn = createActionIcon(context, R.drawable.attach_arrow_left, iconColor, rp);
                    ScaleStateListAnimator.apply(leftBtn, 0.04f, 1.2f);
                    leftBtn.setOnClickListener(v -> {
                        AndroidUtilities.vibrateCursor(v);
                        sheet.dismiss();
                        onMoveDelta.run(-1);
                    });
                    actionsRow.addView(leftBtn, LayoutHelper.createLinear(32, 32, 0, 0, 2, 0));
                }
                if (indexInRow < rowSize - 1) {
                    ImageView rightBtn = createActionIcon(context, R.drawable.attach_arrow_right, iconColor, rp);
                    ScaleStateListAnimator.apply(rightBtn, 0.04f, 1.2f);
                    rightBtn.setOnClickListener(v -> {
                        AndroidUtilities.vibrateCursor(v);
                        sheet.dismiss();
                        onMoveDelta.run(1);
                    });
                    actionsRow.addView(rightBtn, LayoutHelper.createLinear(32, 32, 0, 0, 4, 0));
                }
            }

            if (onDelete != null) {
                int dangerColor = Theme.getColor(Theme.key_text_RedRegular, rp);
                LinearLayout deletePill = new LinearLayout(context);
                deletePill.setOrientation(LinearLayout.HORIZONTAL);
                deletePill.setGravity(Gravity.CENTER_VERTICAL);
                deletePill.setPadding(dp(8), dp(5), dp(8), dp(5));
                deletePill.setBackground(Theme.createRoundRectDrawable(
                        dp(9), Theme.multAlpha(dangerColor, 0.12f)));
                ScaleStateListAnimator.apply(deletePill, 0.04f, 1.2f);

                ImageView trashIcon = new ImageView(context);
                trashIcon.setImageResource(R.drawable.msg_delete);
                trashIcon.setColorFilter(new PorterDuffColorFilter(dangerColor, PorterDuff.Mode.SRC_IN));
                deletePill.addView(trashIcon, LayoutHelper.createLinear(16, 16));

                TextView confirmLabel = new TextView(context);
                confirmLabel.setText(LocaleController.getString(R.string.MirrlyBotPostBtnDeleteArm));
                confirmLabel.setTextColor(dangerColor);
                confirmLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
                confirmLabel.setTypeface(AndroidUtilities.bold());
                confirmLabel.setVisibility(View.GONE);
                confirmLabel.setPadding(dp(4), 0, dp(1), 0);
                deletePill.addView(confirmLabel, LayoutHelper.createLinear(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

                deletePill.setOnClickListener(v -> {
                    if (!deleteArmed[0]) {
                        deleteArmed[0] = true;
                        AndroidUtilities.vibrateCursor(v);
                        confirmLabel.setVisibility(View.VISIBLE);
                        confirmLabel.setAlpha(0f);
                        confirmLabel.setScaleX(0.85f);
                        confirmLabel.animate()
                                .alpha(1f)
                                .scaleX(1f)
                                .setDuration(200)
                                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                                .start();
                        deletePill.setBackground(Theme.createRoundRectDrawable(
                                dp(9), Theme.multAlpha(dangerColor, 0.22f)));
                        return;
                    }
                    BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
                    sheet.dismiss();
                    onDelete.run();
                });
                actionsRow.addView(deletePill, LayoutHelper.createLinear(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 4, 0, 0, 0));
            }

            headerRow.addView(actionsRow, LayoutHelper.createFrame(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                    Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT)
            ));
        }
        root.addView(headerRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Live Telegram inline button preview stage
        FrameLayout previewStage = new FrameLayout(context);
        previewStage.setPadding(dp(12), dp(10), dp(12), dp(10));
        previewStage.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, rp));

        TextView previewTag = new TextView(context);
        previewTag.setText(LocaleController.getString(R.string.MirrlyBotPostBtnPreviewTag));
        previewTag.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f);
        previewTag.setTypeface(AndroidUtilities.bold());
        previewTag.setTextColor(Theme.getColor(Theme.key_dialogTextGray2, rp));
        previewStage.addView(previewTag, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                Gravity.TOP | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT)));

        final CellFlickerDrawable previewFlicker = new CellFlickerDrawable(34, 76, 150);
        previewFlicker.drawFrame = false;
        previewFlicker.repeatProgress = 2.8f;
        previewFlicker.animationSpeedScale = 0.85f;

        final Path previewClipPath = new Path();
        LinearLayout previewBtn = new LinearLayout(context) {
            @Override
            protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                super.onSizeChanged(w, h, oldw, oldh);
                previewFlicker.setParentWidth(w);
                previewClipPath.rewind();
                AndroidUtilities.rectTmp.set(0, 0, w, h);
                previewClipPath.addRoundRect(AndroidUtilities.rectTmp, dp(9), dp(9), Path.Direction.CW);
            }

            @Override
            protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                if (selectedStyle[0] != MirrlyBotPostModels.STYLE_DEFAULT
                        && SharedConfig.animationsEnabled()
                        && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
                    canvas.save();
                    canvas.clipPath(previewClipPath);
                    AndroidUtilities.rectTmp.set(0, 0, getWidth(), getHeight());
                    previewFlicker.draw(canvas, AndroidUtilities.rectTmp, dp(9), this);
                    canvas.restore();
                }
            }
        };
        previewBtn.setOrientation(LinearLayout.HORIZONTAL);
        previewBtn.setGravity(Gravity.CENTER);
        previewBtn.setMinimumWidth(dp(170));
        previewBtn.setPadding(dp(16), dp(8), dp(14), dp(8));
        ScaleStateListAnimator.apply(previewBtn, 0.03f, 1.3f);

        TextView previewLabel = new TextView(context);
        previewLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        previewLabel.setTypeface(AndroidUtilities.bold());
        previewLabel.setSingleLine(true);
        previewLabel.setEllipsize(TextUtils.TruncateAt.END);
        previewBtn.addView(previewLabel, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 5, 0));

        ImageView previewLinkArrow = new ImageView(context);
        previewLinkArrow.setImageResource(R.drawable.mini_inline_arrow_16);
        previewBtn.addView(previewLinkArrow, LayoutHelper.createLinear(14, 14));

        previewBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            if (SharedConfig.animationsEnabled()) {
                v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(90)
                        .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(200)
                                .setInterpolator(new OvershootInterpolator(2.0f))
                                .start())
                        .start();
            }
        });

        previewStage.addView(previewBtn, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, 38, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM,
                0, 14, 0, 0));
        root.addView(previewStage, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 4, 16, 6));

        // Button text input
        OutlineTextContainerView labelOutline = new OutlineTextContainerView(context, rp);
        labelOutline.setText(LocaleController.getString(R.string.MirrlyBotPostBtnLabelHint));
        EditTextBoldCursor labelEdit = createStyledField(context, rp, false);
        labelEdit.setFilters(new InputFilter[]{
                new InputFilter.LengthFilter(MirrlyBotPostModels.MAX_BUTTON_TEXT_LENGTH)
        });
        labelEdit.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        if (existing != null) {
            labelEdit.setText(existing.text);
            labelEdit.setSelection(labelEdit.length());
        }
        labelEdit.setOnFocusChangeListener((v, hasFocus) -> labelOutline.animateSelection(hasFocus ? 1f : 0f));
        labelEdit.addTextChangedListener(clearErrorWatcher(labelOutline));
        labelOutline.attachEditText(labelEdit);
        labelOutline.addView(labelEdit, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        root.addView(labelOutline, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 6, 16, 2));

        // Button URL input
        OutlineTextContainerView urlOutline = new OutlineTextContainerView(context, rp);
        urlOutline.setText(LocaleController.getString(R.string.MirrlyBotPostBtnUrlHint));
        EditTextBoldCursor urlEdit = createStyledField(context, rp, true);
        urlEdit.setFilters(new InputFilter[]{
                new InputFilter.LengthFilter(MirrlyBotPostModels.MAX_URL_LENGTH)
        });
        urlEdit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        if (existing != null) {
            urlEdit.setText(existing.url);
        }
        urlEdit.setOnFocusChangeListener((v, hasFocus) -> urlOutline.animateSelection(hasFocus ? 1f : 0f));
        urlEdit.addTextChangedListener(clearErrorWatcher(urlOutline));
        urlOutline.attachEditText(urlEdit);
        urlOutline.addView(urlEdit, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        root.addView(urlOutline, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 8, 16, 4));

        // Compact URL quick chips (Paste, Channel link, t.me/, https://)
        HorizontalScrollView urlChipsScroll = new HorizontalScrollView(context);
        urlChipsScroll.setHorizontalScrollBarEnabled(false);
        urlChipsScroll.setClipToPadding(false);
        urlChipsScroll.setPadding(dp(16), dp(2), dp(16), dp(4));
        MirrlyUiKit.attachDisallowInterceptTouch(urlChipsScroll);

        LinearLayout urlChipsRow = new LinearLayout(context);
        urlChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        urlChipsRow.setGravity(Gravity.CENTER_VERTICAL);
        urlChipsScroll.addView(urlChipsRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT
        ));

        addUrlChip(context, urlChipsRow, LocaleController.getString(R.string.MirrlyBotPostPasteUrl), rp, () -> {
            try {
                ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(context);
                    if (clip != null && !clip.toString().trim().isEmpty()) {
                        String clipped = clip.toString().trim();
                        urlEdit.setText(clipped);
                        urlEdit.setSelection(urlEdit.length());
                        urlOutline.animateError(0f);
                        return;
                    }
                }
            } catch (Throwable ignored) {
            }
            BulletinFactory.of(sheet.getContainer(), rp)
                    .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyBotClipboardEmpty))
                    .show();
        });

        if (allowChannelPlaceholder) {
            addUrlChip(context, urlChipsRow, LocaleController.getString(R.string.MirrlyBotPostPresetChannelToken), rp, () -> {
                String tokenUrl = "https://t.me/" + MirrlyBotPostModels.CHANNEL_PLACEHOLDER;
                urlEdit.setText(tokenUrl);
                urlEdit.setSelection(urlEdit.length());
                urlOutline.animateError(0f);
            });
        }
        if (!TextUtils.isEmpty(channelUsername)) {
            final String chUrl = MirrlyBotPostModels.resolveChannelPresetUrl(channelUsername);
            addUrlChip(context, urlChipsRow, LocaleController.getString(R.string.MirrlyBotPostPresetChannelLink), rp, () -> {
                urlEdit.setText(chUrl);
                urlEdit.setSelection(urlEdit.length());
                urlOutline.animateError(0f);
            });
        }
        addUrlChip(context, urlChipsRow, "t.me/", rp, () -> applyUrlPrefix(urlEdit, urlOutline, "https://t.me/"));
        addUrlChip(context, urlChipsRow, "https://", rp, () -> applyUrlPrefix(urlEdit, urlOutline, "https://"));
        root.addView(urlChipsScroll, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Color style chips (Layer 235 KeyboardButtonStyle)
        HorizontalScrollView chipsScroll = new HorizontalScrollView(context);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.setClipToPadding(false);
        chipsScroll.setPadding(dp(16), dp(6), dp(16), dp(6));
        MirrlyUiKit.attachDisallowInterceptTouch(chipsScroll);

        LinearLayout chipsRow = new LinearLayout(context);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);
        chipsScroll.addView(chipsRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT
        ));

        final int[] styles = {
                MirrlyBotPostModels.STYLE_DEFAULT,
                MirrlyBotPostModels.STYLE_PRIMARY,
                MirrlyBotPostModels.STYLE_SUCCESS,
                MirrlyBotPostModels.STYLE_DANGER
        };
        final int[] labels = {
                R.string.MirrlyBotPostBtnColorDefault,
                R.string.MirrlyBotPostBtnColorBlue,
                R.string.MirrlyBotPostBtnColorGreen,
                R.string.MirrlyBotPostBtnColorRed
        };
        final TextView[] chipViews = new TextView[styles.length];

        final Utilities.Callback<Boolean> refreshPreview = animatePulse -> {
            String raw = labelEdit.getText() != null ? labelEdit.getText().toString().trim() : "";
            boolean empty = raw.isEmpty();
            previewLabel.setText(empty
                    ? LocaleController.getString(R.string.MirrlyBotPostBtnPreviewPlaceholder)
                    : raw);
            previewLabel.setAlpha(empty ? 0.58f : 1f);

            int fill = resolveButtonStyleBgColor(selectedStyle[0], rp);
            int txt = resolveButtonStyleTextColor(selectedStyle[0], rp);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(9));
            bg.setColor(fill);
            if (selectedStyle[0] == MirrlyBotPostModels.STYLE_DEFAULT) {
                bg.setStroke(dp(0.66f), MirrlyUiKit.resolveSurfaceHairlineColor(rp));
            }
            previewBtn.setBackground(bg);
            previewLabel.setTextColor(txt);
            previewLinkArrow.setColorFilter(new PorterDuffColorFilter(txt, PorterDuff.Mode.SRC_IN));
            previewBtn.invalidate();

            if (animatePulse && SharedConfig.animationsEnabled()) {
                previewBtn.setScaleX(0.95f);
                previewBtn.setScaleY(0.95f);
                previewBtn.animate().scaleX(1f).scaleY(1f)
                        .setDuration(190)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .start();
            }
        };

        final Runnable refreshChips = () -> {
            int ringColor = Theme.getColor(Theme.key_featuredStickers_addButton, rp);
            for (int i = 0; i < styles.length; i++) {
                int st = styles[i];
                boolean selected = selectedStyle[0] == st;
                int fill = resolveButtonStyleBgColor(st, rp);
                int txt = resolveButtonStyleTextColor(st, rp);

                GradientDrawable bg = new GradientDrawable();
                bg.setColor(fill);
                bg.setCornerRadius(dp(9));
                if (selected) {
                    int strokeCol = st == MirrlyBotPostModels.STYLE_DEFAULT ? ringColor : txt;
                    bg.setStroke(dp(1.8f), ColorUtils.setAlphaComponent(strokeCol, 0xCC));
                } else {
                    bg.setStroke(dp(0.5f), MirrlyUiKit.resolveSurfaceHairlineColor(rp));
                }
                chipViews[i].setBackground(bg);
                chipViews[i].setTextColor(txt);
                chipViews[i].setAlpha(selected ? 1f : 0.72f);
            }
            refreshPreview.run(false);
        };

        labelEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                refreshPreview.run(false);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        for (int i = 0; i < styles.length; i++) {
            final int st = styles[i];
            TextView chip = new TextView(context);
            chip.setText(LocaleController.getString(labels[i]));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            chip.setTypeface(AndroidUtilities.bold());
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), 0, dp(12), 0);
            ScaleStateListAnimator.apply(chip, 0.03f, 1.2f);
            chip.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(v);
                selectedStyle[0] = st;
                refreshChips.run();
                refreshPreview.run(true);
            });
            chipViews[i] = chip;
            chipsRow.addView(chip, LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, 30,
                    0, 0, i < styles.length - 1 ? 8 : 0, 0
            ));
        }
        refreshChips.run();
        root.addView(chipsScroll, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Primary save CTA (compact 44dp shimmer pill)
        ButtonWithCounterView saveBtn = MirrlyUiKit.createFlickerButton(context, rp, true);
        saveBtn.setText(LocaleController.getString(R.string.MirrlyBotPostBtnSave), false);
        ScaleStateListAnimator.apply(saveBtn, 0.02f, 1.3f);

        final Runnable attemptSave = () -> {
            String rawLabel = labelEdit.getText() != null ? labelEdit.getText().toString().trim() : "";
            if (rawLabel.isEmpty()) {
                labelOutline.animateError(1f);
                AndroidUtilities.shakeViewSpring(labelOutline, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotPostErrEmptyButtonText))
                        .show();
                labelEdit.requestFocus();
                return;
            }
            String rawUrl = urlEdit.getText() != null ? urlEdit.getText().toString() : "";
            String normalizedUrl = allowChannelPlaceholder
                    ? MirrlyBotPostModels.normalizeAndValidatePresetUrl(rawUrl)
                    : MirrlyBotPostModels.normalizeAndValidateUrl(rawUrl);
            if (normalizedUrl == null) {
                urlOutline.animateError(1f);
                AndroidUtilities.shakeViewSpring(urlOutline, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotPostErrBadButtonUrl))
                        .show();
                urlEdit.requestFocus();
                return;
            }
            BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
            sheet.dismiss();
            onSave.run(new BotButtonSpec(rawLabel, normalizedUrl, selectedStyle[0]));
        };

        saveBtn.setOnClickListener(v -> attemptSave.run());
        urlEdit.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptSave.run();
                return true;
            }
            return false;
        });

        root.addView(saveBtn, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 44, 16, 10, 16, 4));

        sheet.setCustomView(scrollView);
        sheet.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            labelEdit.requestFocus();
            AndroidUtilities.showKeyboard(labelEdit);
        }, 80));
        sheet.show();
    }

    private static void applyUrlPrefix(
            @NonNull EditTextBoldCursor urlEdit,
            @NonNull OutlineTextContainerView urlOutline,
            @NonNull String prefix
    ) {
        String current = urlEdit.getText() != null ? urlEdit.getText().toString().trim() : "";
        if (current.isEmpty() || "https://".equals(current) || "https://t.me/".equals(current)) {
            urlEdit.setText(prefix);
        } else if (!current.startsWith("http://") && !current.startsWith("https://") && !current.startsWith("tg://")) {
            String stripped = current.startsWith("@") ? current.substring(1) : current;
            urlEdit.setText(prefix + stripped);
        } else if ("https://t.me/".equals(prefix) && current.startsWith("https://") && !current.startsWith("https://t.me/")) {
            urlEdit.setText(prefix + current.substring("https://".length()));
        }
        urlEdit.setSelection(urlEdit.length());
        urlOutline.animateError(0f);
    }

    private static void addUrlChip(
            @NonNull Context context,
            @NonNull LinearLayout row,
            @NonNull String label,
            @Nullable Theme.ResourcesProvider rp,
            @NonNull Runnable onClick
    ) {
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        chip.setTypeface(AndroidUtilities.bold());
        chip.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(11), 0, dp(11), 0);
        chip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(9, rp, true));
        ScaleStateListAnimator.apply(chip, 0.03f, 1.2f);
        chip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            onClick.run();
        });
        row.addView(chip, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, 28, 0, 0, 7, 0));
    }

    private static ImageView createActionIcon(
            @NonNull Context context,
            int resId,
            int tint,
            @Nullable Theme.ResourcesProvider rp
    ) {
        ImageView iv = new ImageView(context);
        iv.setScaleType(ImageView.ScaleType.CENTER);
        iv.setImageResource(resId);
        iv.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
        iv.setBackground(Theme.createSelectorDrawable(
                Theme.getColor(Theme.key_dialogButtonSelector, rp), 1));
        return iv;
    }

    private static EditTextBoldCursor createStyledField(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider rp,
            boolean isUrl
    ) {
        EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        edit.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, rp));
        edit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, rp));
        edit.setCursorSize(dp(19));
        edit.setCursorWidth(1.5f);
        edit.setBackground(null);
        edit.setSingleLine(true);
        edit.setMaxLines(1);
        edit.setGravity((isUrl ? Gravity.LEFT : (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT)) | Gravity.CENTER_VERTICAL);
        edit.setInputType(isUrl
                ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
                : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));
        edit.setPadding(dp(14), dp(11), dp(14), dp(11));
        return edit;
    }

    private static TextWatcher clearErrorWatcher(@NonNull OutlineTextContainerView outline) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                outline.animateError(0f);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        };
    }
}
