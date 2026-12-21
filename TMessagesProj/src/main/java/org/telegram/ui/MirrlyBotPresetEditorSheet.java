package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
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
import org.telegram.messenger.mirrly.MirrlyBotPostModels;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotButtonRowSpec;
import org.telegram.messenger.mirrly.MirrlyBotPostModels.BotButtonSpec;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.OutlineTextContainerView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact FrostedBottomSheet builder for creating or editing customizable inline
 * button presets with dynamic {channel} link placeholders or arbitrary URLs.
 */
public final class MirrlyBotPresetEditorSheet {

    private MirrlyBotPresetEditorSheet() {
    }

    public static void show(
            @Nullable BaseFragment fragment,
            @Nullable String initialTitle,
            @Nullable List<BotButtonRowSpec> initialRows,
            @Nullable String channelUsername,
            boolean isBuiltinOverride,
            boolean isEdit,
            @NonNull Utilities.Callback2<String, ArrayList<BotButtonRowSpec>> onSave,
            @Nullable Runnable onDeleteOrReset
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Context context = fragment.getParentActivity();
        final Theme.ResourcesProvider rp = fragment.getResourceProvider();

        final ArrayList<BotButtonRowSpec> workingRows = new ArrayList<>();
        if (initialRows != null) {
            for (int r = 0; r < initialRows.size(); r++) {
                BotButtonRowSpec row = initialRows.get(r);
                if (row != null && !row.buttons.isEmpty()) {
                    workingRows.add(row.copy());
                }
            }
        }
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

        // Compact header + optional 2-tap delete/reset pill
        FrameLayout headerRow = new FrameLayout(context);
        headerRow.setPadding(dp(18), dp(8), dp(14), dp(4));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(
                isEdit ? R.string.MirrlyBotPostPresetEditTitle : R.string.MirrlyBotPostPresetNewTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        titleView.setGravity(Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT));
        headerRow.addView(titleView, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT)
        ));

        if (isEdit && onDeleteOrReset != null) {
            int dangerColor = Theme.getColor(Theme.key_text_RedRegular, rp);
            LinearLayout deletePill = new LinearLayout(context);
            deletePill.setOrientation(LinearLayout.HORIZONTAL);
            deletePill.setGravity(Gravity.CENTER_VERTICAL);
            deletePill.setPadding(dp(8), dp(5), dp(8), dp(5));
            deletePill.setBackground(Theme.createRoundRectDrawable(
                    dp(9), Theme.multAlpha(dangerColor, 0.12f)));
            ScaleStateListAnimator.apply(deletePill, 0.04f, 1.2f);

            ImageView actionIcon = new ImageView(context);
            actionIcon.setImageResource(isBuiltinOverride ? R.drawable.msg_reset : R.drawable.msg_delete);
            actionIcon.setColorFilter(new PorterDuffColorFilter(dangerColor, PorterDuff.Mode.SRC_IN));
            deletePill.addView(actionIcon, LayoutHelper.createLinear(16, 16));

            TextView confirmLabel = new TextView(context);
            confirmLabel.setText(LocaleController.getString(
                    isBuiltinOverride ? R.string.MirrlyBotPostPresetReset : R.string.MirrlyBotPostBtnDeleteArm));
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
                onDeleteOrReset.run();
            });

            headerRow.addView(deletePill, LayoutHelper.createFrame(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                    Gravity.CENTER_VERTICAL | (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT)
            ));
        }
        root.addView(headerRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Preset name input
        OutlineTextContainerView nameOutline = new OutlineTextContainerView(context, rp);
        nameOutline.setText(LocaleController.getString(R.string.MirrlyBotPostPresetNameHint));
        EditTextBoldCursor nameEdit = new EditTextBoldCursor(context);
        nameEdit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        nameEdit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        nameEdit.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, rp));
        nameEdit.setCursorSize(dp(19));
        nameEdit.setCursorWidth(1.5f);
        nameEdit.setBackground(null);
        nameEdit.setSingleLine(true);
        nameEdit.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        nameEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        nameEdit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        nameEdit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
        nameEdit.setPadding(dp(14), dp(11), dp(14), dp(11));
        if (!TextUtils.isEmpty(initialTitle)) {
            nameEdit.setText(initialTitle);
            nameEdit.setSelection(nameEdit.length());
        }
        nameEdit.setOnFocusChangeListener((v, hasFocus) -> nameOutline.animateSelection(hasFocus ? 1f : 0f));
        nameEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { nameOutline.animateError(0f); }
            @Override public void afterTextChanged(Editable s) {}
        });
        nameOutline.attachEditText(nameEdit);
        nameOutline.addView(nameEdit, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        root.addView(nameOutline, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 4, 16, 8));

        // Interactive button grid inside tinted stage
        LinearLayout buttonsStage = new LinearLayout(context);
        buttonsStage.setOrientation(LinearLayout.VERTICAL);
        buttonsStage.setPadding(dp(10), dp(10), dp(10), dp(6));
        buttonsStage.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, rp));

        LinearLayout rowsContainer = new LinearLayout(context);
        rowsContainer.setOrientation(LinearLayout.VERTICAL);
        buttonsStage.addView(rowsContainer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, rp);
        LinearLayout addRowBtn = new LinearLayout(context);
        addRowBtn.setOrientation(LinearLayout.HORIZONTAL);
        addRowBtn.setGravity(Gravity.CENTER_VERTICAL);
        addRowBtn.setPadding(dp(8), dp(8), dp(8), dp(6));
        addRowBtn.setBackground(Theme.createSelectorDrawable(
                Theme.getColor(Theme.key_dialogButtonSelector, rp), 2));
        ScaleStateListAnimator.apply(addRowBtn, 0.02f, 1.2f);

        ImageView addIcon = new ImageView(context);
        addIcon.setImageResource(R.drawable.msg_add);
        addIcon.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
        addRowBtn.addView(addIcon, LayoutHelper.createLinear(18, 18, 0, 0, 8, 0));

        TextView addRowLabel = new TextView(context);
        addRowLabel.setText(LocaleController.getString(R.string.MirrlyBotPostAddRow));
        addRowLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        addRowLabel.setTypeface(AndroidUtilities.bold());
        addRowLabel.setTextColor(accent);
        addRowBtn.addView(addRowLabel, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        buttonsStage.addView(addRowBtn, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(buttonsStage, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 2, 16, 10));

        final Runnable[] refreshGridRef = new Runnable[1];
        refreshGridRef[0] = () -> {
            rowsContainer.removeAllViews();
            for (int i = workingRows.size() - 1; i >= 0; i--) {
                if (workingRows.get(i).buttons.isEmpty()) {
                    workingRows.remove(i);
                }
            }
            int total = 0;
            for (int r = 0; r < workingRows.size(); r++) {
                total += workingRows.get(r).buttons.size();
            }

            for (int r = 0; r < workingRows.size(); r++) {
                final int rowIdx = r;
                BotButtonRowSpec rowSpec = workingRows.get(r);
                LinearLayout rowView = new LinearLayout(context);
                rowView.setOrientation(LinearLayout.HORIZONTAL);
                rowView.setGravity(Gravity.CENTER_VERTICAL);

                for (int c = 0; c < rowSpec.buttons.size(); c++) {
                    final int colIdx = c;
                    final BotButtonSpec spec = rowSpec.buttons.get(c);
                    TextView pill = new TextView(context);
                    pill.setText(spec.text);
                    pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
                    pill.setTypeface(AndroidUtilities.bold());
                    pill.setTextColor(MirrlyBotButtonEditorSheet.resolveButtonStyleTextColor(spec.style, rp));
                    pill.setGravity(Gravity.CENTER);
                    pill.setSingleLine(true);
                    pill.setEllipsize(TextUtils.TruncateAt.END);
                    pill.setPadding(dp(10), 0, dp(10), 0);

                    GradientDrawable pillBg = new GradientDrawable();
                    pillBg.setCornerRadius(dp(9));
                    pillBg.setColor(MirrlyBotButtonEditorSheet.resolveButtonStyleBgColor(spec.style, rp));
                    pillBg.setStroke(dp(0.5f), MirrlyUiKit.resolveSurfaceHairlineColor(rp));
                    pill.setBackground(pillBg);
                    ScaleStateListAnimator.apply(pill, 0.03f, 1.3f);

                    pill.setOnClickListener(v -> {
                        AndroidUtilities.vibrateCursor(v);
                        MirrlyBotButtonEditorSheet.show(
                                fragment,
                                spec,
                                colIdx,
                                rowSpec.buttons.size(),
                                channelUsername,
                                true,
                                updated -> {
                                    rowSpec.buttons.set(colIdx, updated);
                                    refreshGridRef[0].run();
                                },
                                delta -> {
                                    int newIdx = colIdx + delta;
                                    if (newIdx >= 0 && newIdx < rowSpec.buttons.size()) {
                                        BotButtonSpec moved = rowSpec.buttons.remove(colIdx);
                                        rowSpec.buttons.add(newIdx, moved);
                                        refreshGridRef[0].run();
                                    }
                                },
                                () -> {
                                    rowSpec.buttons.remove(colIdx);
                                    refreshGridRef[0].run();
                                }
                        );
                    });

                    boolean hasMore = c < rowSpec.buttons.size() - 1
                            || (rowSpec.buttons.size() < MirrlyBotPostModels.MAX_BUTTONS_PER_ROW
                            && total < MirrlyBotPostModels.MAX_TOTAL_BUTTONS);
                    rowView.addView(pill, LayoutHelper.createLinear(
                            0, 34, 1f, 0, 0, hasMore ? 6 : 0, 0));
                }

                if (rowSpec.buttons.size() < MirrlyBotPostModels.MAX_BUTTONS_PER_ROW
                        && total < MirrlyBotPostModels.MAX_TOTAL_BUTTONS) {
                    ImageView addInRow = new ImageView(context);
                    addInRow.setScaleType(ImageView.ScaleType.CENTER);
                    addInRow.setImageResource(R.drawable.msg_add);
                    addInRow.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
                    addInRow.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(9, rp, true));
                    ScaleStateListAnimator.apply(addInRow, 0.04f, 1.3f);
                    addInRow.setOnClickListener(v -> {
                        AndroidUtilities.vibrateCursor(v);
                        MirrlyBotButtonEditorSheet.show(
                                fragment,
                                null,
                                rowSpec.buttons.size(),
                                rowSpec.buttons.size(),
                                channelUsername,
                                true,
                                created -> {
                                    workingRows.get(rowIdx).buttons.add(created);
                                    refreshGridRef[0].run();
                                },
                                null,
                                null
                        );
                    });
                    rowView.addView(addInRow, LayoutHelper.createLinear(34, 34));
                }

                rowsContainer.addView(rowView, LayoutHelper.createLinear(
                        LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));
            }

            boolean canAdd = total < MirrlyBotPostModels.MAX_TOTAL_BUTTONS;
            addRowBtn.setEnabled(canAdd);
            addRowBtn.setAlpha(canAdd ? 1f : 0.45f);
        };
        refreshGridRef[0].run();

        addRowBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            MirrlyBotButtonEditorSheet.show(
                    fragment,
                    null,
                    0,
                    0,
                    channelUsername,
                    true,
                    created -> {
                        BotButtonRowSpec newRow = new BotButtonRowSpec();
                        newRow.buttons.add(created);
                        workingRows.add(newRow);
                        refreshGridRef[0].run();
                    },
                    null,
                    null
            );
        });

        ButtonWithCounterView saveBtn = MirrlyUiKit.createFlickerButton(context, rp, true);
        saveBtn.setText(LocaleController.getString(R.string.MirrlyBotPostSaveChanges), false);
        ScaleStateListAnimator.apply(saveBtn, 0.02f, 1.3f);
        saveBtn.setOnClickListener(v -> {
            String title = nameEdit.getText() != null ? nameEdit.getText().toString().trim() : "";
            if (title.isEmpty()) {
                nameOutline.animateError(1f);
                AndroidUtilities.shakeViewSpring(nameOutline, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotPostPresetNameEmpty))
                        .show();
                nameEdit.requestFocus();
                return;
            }
            if (workingRows.isEmpty()) {
                AndroidUtilities.shakeViewSpring(buttonsStage, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotPostPresetButtonsEmpty))
                        .show();
                return;
            }
            if (MirrlyBotPostModels.validatePresetRows(workingRows) != MirrlyBotPostModels.ValidationError.OK) {
                AndroidUtilities.shakeViewSpring(buttonsStage, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotPostErrBadButtonUrl))
                        .show();
                return;
            }
            BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
            sheet.dismiss();
            onSave.run(title, workingRows);
        });
        root.addView(saveBtn, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 44, 16, 2, 16, 4));

        sheet.setCustomView(scrollView);
        if (!isEdit) {
            sheet.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
                nameEdit.requestFocus();
                AndroidUtilities.showKeyboard(nameEdit);
            }, 80));
        }
        sheet.show();
    }
}
