package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Color;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyPhonePrivacyManager;
import org.telegram.messenger.utils.ViewOutlineProviderImpl;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Cells.RadioCell;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Components.spoilers.SpoilersTextView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/**
 * Native frosted bottom sheets for configuring own-number masking/spoofing,
 * auto-rehide rules, protection scope, default policies, and per-user overrides.
 */
public final class MirrlyPhonePrivacySheets {

    private static final int[] REHIDE_TIMEOUT_SECONDS = {0, 5, 15, 30, 60};
    private static final int[] MASK_TAIL_VALUES = {0, 2, 4};

    private MirrlyPhonePrivacySheets() {
    }

    // =========================================================================================
    // 1. Own Display Style Sheet (Visible / Text / Spoiler / Partial Mask / Spoof)
    // =========================================================================================

    public static void showOwnDisplaySheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        TLRPC.User selfUser = UserConfig.getInstance(account).getCurrentUser();
        String realRaw = selfUser != null && !TextUtils.isEmpty(selfUser.phone) ? selfUser.phone : "";

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, true);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_private,
                LocaleController.getString(R.string.MirrlyPhoneDisplaySheetTitle), null);

        SpoilersTextView previewView = createSpoilerPreviewBox(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhonePreviewProfileLabel));
        box.root.addView(previewView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        final int[] selectedMode = new int[]{MirrlyPhonePrivacyManager.getOwnMode(account)};

        LinearLayout textLabelContainer = new LinearLayout(context);
        textLabelContainer.setOrientation(LinearLayout.VERTICAL);

        EditTextBoldCursor customLabelInput = createSurfaceInput(
                context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPhoneCustomTextHint),
                MirrlyPhonePrivacyManager.getOwnCustomPlaceholder(account),
                28
        );
        FrameLayout customLabelBox = (FrameLayout) customLabelInput.getParent();
        addSectionLabel(textLabelContainer, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneCustomTextTitle));
        textLabelContainer.addView(customLabelBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, 8));

        LinearLayout textPresets = new LinearLayout(context);
        textPresets.setOrientation(LinearLayout.HORIZONTAL);
        addPresetChip(textPresets, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneHiddenLabel), () -> customLabelInput.setText(""));
        addPresetChip(textPresets, context, resourcesProvider, "Private", () -> {
            customLabelInput.setText("Private");
            customLabelInput.setSelection(7);
        });
        textLabelContainer.addView(textPresets, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        LinearLayout maskOptionsContainer = new LinearLayout(context);
        maskOptionsContainer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout spoofJumpContainer = new LinearLayout(context);
        spoofJumpContainer.setOrientation(LinearLayout.VERTICAL);

        Runnable syncPreview = () -> {
            int m = selectedMode[0];
            String formattedReal = !TextUtils.isEmpty(realRaw)
                    ? MirrlyPhonePrivacyManager.formatDisplayPhone(realRaw, true)
                    : LocaleController.getString(R.string.NumberUnknown);
            if (m == MirrlyPhonePrivacyManager.OWN_MODE_HIDE) {
                String custom = customLabelInput.getText() != null ? customLabelInput.getText().toString().trim() : "";
                String lbl = TextUtils.isEmpty(custom) ? LocaleController.getString(R.string.MirrlyPhoneHiddenLabel) : custom;
                previewView.setText(lbl);
                previewView.setSpoilersRevealedImmediate(true);
            } else if (m == MirrlyPhonePrivacyManager.OWN_MODE_SPOILER) {
                previewView.setText(MirrlyPhonePrivacyManager.applySpoilerSpan(formattedReal));
                previewView.setSpoilersRevealedImmediate(false);
            } else if (m == MirrlyPhonePrivacyManager.OWN_MODE_PARTIAL_MASK) {
                previewView.setText(MirrlyPhonePrivacyManager.formatPartialMaskedPhone(realRaw, account));
                previewView.setSpoilersRevealedImmediate(true);
            } else if (m == MirrlyPhonePrivacyManager.OWN_MODE_SPOOF) {
                String spoof = MirrlyPhonePrivacyManager.getOwnSpoofPhone(account);
                if (TextUtils.isEmpty(spoof)) {
                    previewView.setText(LocaleController.getString(R.string.MirrlyPhoneSpoofOff));
                    previewView.setSpoilersRevealedImmediate(true);
                } else {
                    String f = MirrlyPhonePrivacyManager.formatDisplayPhone(spoof, MirrlyPhonePrivacyManager.isOwnSpoofAutoFormat(account));
                    int ms = MirrlyPhonePrivacyManager.getOwnSpoofMaskStyle(account);
                    if (ms == MirrlyPhonePrivacyManager.MASK_STYLE_SPOILER) {
                        previewView.setText(MirrlyPhonePrivacyManager.applySpoilerSpan(f));
                        previewView.setSpoilersRevealedImmediate(false);
                    } else if (ms == MirrlyPhonePrivacyManager.MASK_STYLE_PARTIAL) {
                        previewView.setText(MirrlyPhonePrivacyManager.formatPartialMaskedPhone(f, account));
                        previewView.setSpoilersRevealedImmediate(true);
                    } else {
                        previewView.setText(f);
                        previewView.setSpoilersRevealedImmediate(true);
                    }
                }
            } else {
                previewView.setText(formattedReal);
                previewView.setSpoilersRevealedImmediate(true);
            }
            textLabelContainer.setVisibility(m == MirrlyPhonePrivacyManager.OWN_MODE_HIDE ? View.VISIBLE : View.GONE);
            maskOptionsContainer.setVisibility(m == MirrlyPhonePrivacyManager.OWN_MODE_PARTIAL_MASK ? View.VISIBLE : View.GONE);
            spoofJumpContainer.setVisibility(m == MirrlyPhonePrivacyManager.OWN_MODE_SPOOF ? View.VISIBLE : View.GONE);
            if (m != MirrlyPhonePrivacyManager.OWN_MODE_HIDE) {
                AndroidUtilities.hideKeyboard(customLabelInput);
            }
        };

        addSectionLabel(box.root, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneDisplayModeRow));
        int initIdx = ownModeToSegmentIndex(selectedMode[0]);
        addSlideChooser(
                box.root, resourcesProvider, initIdx,
                new String[]{
                        LocaleController.getString(R.string.MirrlyPhoneModeVisible),
                        LocaleController.getString(R.string.MirrlyPhoneModeText),
                        LocaleController.getString(R.string.MirrlyPhoneModeSpoiler),
                        LocaleController.getString(R.string.MirrlyPhoneModePartialMask),
                        LocaleController.getString(R.string.MirrlyPhoneModeSpoof)
                },
                idx -> {
                    selectedMode[0] = segmentIndexToOwnMode(idx);
                    if (selectedMode[0] != MirrlyPhonePrivacyManager.OWN_MODE_SPOOF) {
                        MirrlyPhonePrivacyManager.setOwnMode(account, selectedMode[0]);
                    } else if (!TextUtils.isEmpty(MirrlyPhonePrivacyManager.getOwnSpoofPhone(account))) {
                        MirrlyPhonePrivacyManager.setOwnMode(account, MirrlyPhonePrivacyManager.OWN_MODE_SPOOF);
                    }
                    syncPreview.run();
                }
        );

        customLabelInput.addTextChangedListener(new SimpleAfterTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                MirrlyPhonePrivacyManager.setOwnCustomPlaceholder(account, s != null ? s.toString() : "");
                syncPreview.run();
            }
        });
        box.root.addView(textLabelContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        buildPartialMaskControls(maskOptionsContainer, context, resourcesProvider, account, () -> {
            syncPreview.run();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(maskOptionsContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView editSpoofBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        editSpoofBtn.setText(LocaleController.getString(R.string.MirrlyPhoneConfigureSpoofBtn), false);
        editSpoofBtn.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            showOwnSpoofSheet(fragment, resourcesProvider, account, onUpdated);
        });
        spoofJumpContainer.addView(editSpoofBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 8, 0, 4));
        box.root.addView(spoofJumpContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        syncPreview.run();

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> {
            AndroidUtilities.hideKeyboard(customLabelInput);
            if (onUpdated != null) onUpdated.run();
        });
        fragment.showDialog(sheet);
    }

    private static int ownModeToSegmentIndex(int ownMode) {
        switch (ownMode) {
            case MirrlyPhonePrivacyManager.OWN_MODE_HIDE: return 1;
            case MirrlyPhonePrivacyManager.OWN_MODE_SPOILER: return 2;
            case MirrlyPhonePrivacyManager.OWN_MODE_PARTIAL_MASK: return 3;
            case MirrlyPhonePrivacyManager.OWN_MODE_SPOOF: return 4;
            default: return 0;
        }
    }

    private static int segmentIndexToOwnMode(int idx) {
        switch (idx) {
            case 1: return MirrlyPhonePrivacyManager.OWN_MODE_HIDE;
            case 2: return MirrlyPhonePrivacyManager.OWN_MODE_SPOILER;
            case 3: return MirrlyPhonePrivacyManager.OWN_MODE_PARTIAL_MASK;
            case 4: return MirrlyPhonePrivacyManager.OWN_MODE_SPOOF;
            default: return MirrlyPhonePrivacyManager.OWN_MODE_DEFAULT;
        }
    }

    // =========================================================================================
    // 2. Own Number Spoof Editor Sheet
    // =========================================================================================

    public static void showOwnSpoofSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        TLRPC.User selfUser = UserConfig.getInstance(account).getCurrentUser();
        String initialSpoof = MirrlyPhonePrivacyManager.getOwnSpoofPhone(account);

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, true);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_private,
                LocaleController.getString(R.string.MirrlyPhoneSpoofSheetTitle),
                LocaleController.getString(R.string.MirrlyPhoneSpoofSheetSub));

        SpoilersTextView livePreview = createSpoilerPreviewBox(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhonePreviewProfileLabel));
        box.root.addView(livePreview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        EditTextBoldCursor editText = createSurfaceInput(
                context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPhoneSpoofInputHint),
                initialSpoof,
                32
        );
        FrameLayout inputBox = (FrameLayout) editText.getParent();
        box.root.addView(inputBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        final boolean[] autoFormatRef = new boolean[]{MirrlyPhonePrivacyManager.isOwnSpoofAutoFormat(account)};
        final int[] maskStyleRef = new int[]{MirrlyPhonePrivacyManager.getOwnSpoofMaskStyle(account)};
        final boolean[] fragBadgeRef = new boolean[]{MirrlyPhonePrivacyManager.isOwnSpoofFragmentBadge(account)};
        final boolean[] allowEyeRef = new boolean[]{MirrlyPhonePrivacyManager.isOwnSpoofAllowEye(account)};

        Runnable syncPreview = () -> {
            String raw = editText.getText() != null ? editText.getText().toString().trim() : "";
            if (TextUtils.isEmpty(raw)) {
                String fallback = selfUser != null && !TextUtils.isEmpty(selfUser.phone)
                        ? MirrlyPhonePrivacyManager.formatDisplayPhone(selfUser.phone, true)
                        : LocaleController.getString(R.string.MirrlyPhoneSpoofOff);
                livePreview.setText(fallback);
                livePreview.setSpoilersRevealedImmediate(true);
                return;
            }
            String formatted = MirrlyPhonePrivacyManager.formatDisplayPhone(raw, autoFormatRef[0]);
            if (maskStyleRef[0] == MirrlyPhonePrivacyManager.MASK_STYLE_SPOILER) {
                livePreview.setText(MirrlyPhonePrivacyManager.applySpoilerSpan(formatted));
                livePreview.setSpoilersRevealedImmediate(false);
            } else if (maskStyleRef[0] == MirrlyPhonePrivacyManager.MASK_STYLE_PARTIAL) {
                livePreview.setText(MirrlyPhonePrivacyManager.formatPartialMaskedPhone(formatted, account));
                livePreview.setSpoilersRevealedImmediate(true);
            } else {
                livePreview.setText(formatted);
                livePreview.setSpoilersRevealedImmediate(true);
            }
        };
        syncPreview.run();

        editText.addTextChangedListener(new SimpleAfterTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                syncPreview.run();
            }
        });

        LinearLayout presetsStrip = createScrollableChipsContainer(box.root, context);
        addPresetChip(presetsStrip, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetCollectible), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_COLLECTIBLE_888, selfUser)));
        addPresetChip(presetsStrip, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetMasked), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_MASKED_TAIL, selfUser)));
        addPresetChip(presetsStrip, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetRu), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_RANDOM_RU, selfUser)));
        addPresetChip(presetsStrip, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetRandom), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_RANDOM, selfUser)));
        addPresetChip(presetsStrip, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetUk), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_RANDOM_UK, selfUser)));
        addPresetChip(presetsStrip, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetText), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_HIDDEN_TEXT, selfUser)));

        addSwitchRow(box.root, resourcesProvider, R.drawable.msg_edit,
                LocaleController.getString(R.string.MirrlyPhoneSpoofAutoFormat), autoFormatRef[0], true,
                checked -> {
                    autoFormatRef[0] = checked;
                    syncPreview.run();
                });
        addSwitchRow(box.root, resourcesProvider, R.drawable.msg_secret,
                LocaleController.getString(R.string.MirrlyPhoneSpoofFragmentBadge), fragBadgeRef[0], true,
                checked -> fragBadgeRef[0] = checked);
        addSwitchRow(box.root, resourcesProvider, R.drawable.msg_spoiler_off,
                LocaleController.getString(R.string.MirrlyPhoneSpoofAllowEye), allowEyeRef[0], false,
                checked -> allowEyeRef[0] = checked);

        addSectionLabel(box.root, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofMaskStyleTitle));
        addSlideChooser(
                box.root, resourcesProvider, maskStyleRef[0],
                new String[]{
                        LocaleController.getString(R.string.MirrlyPhoneSpoofMaskNone),
                        LocaleController.getString(R.string.MirrlyPhoneSpoofMaskSpoiler),
                        LocaleController.getString(R.string.MirrlyPhoneSpoofMaskPartial)
                },
                idx -> {
                    maskStyleRef[0] = idx;
                    syncPreview.run();
                }
        );

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView saveBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        saveBtn.setText(LocaleController.getString(R.string.MirrlyPhoneSpoofSave), false);
        saveBtn.setOnClickListener(v -> {
            String val = editText.getText() != null ? editText.getText().toString().trim() : "";
            AndroidUtilities.vibrateCursor(saveBtn);
            AndroidUtilities.hideKeyboard(editText);
            if (TextUtils.isEmpty(val)) {
                MirrlyPhonePrivacyManager.clearOwnRule(account);
                if (sheetHolder[0] != null) sheetHolder[0].dismiss();
                BulletinFactory.of(fragment)
                        .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyPhoneSpoofResetToast))
                        .show();
                if (onUpdated != null) onUpdated.run();
                return;
            }
            MirrlyPhonePrivacyManager.setOwnSpoofAutoFormat(account, autoFormatRef[0]);
            MirrlyPhonePrivacyManager.setOwnSpoofMaskStyle(account, maskStyleRef[0]);
            MirrlyPhonePrivacyManager.setOwnSpoofFragmentBadge(account, fragBadgeRef[0]);
            MirrlyPhonePrivacyManager.setOwnSpoofAllowEye(account, allowEyeRef[0]);
            MirrlyPhonePrivacyManager.setOwnSpoof(account, val);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            BulletinFactory.of(fragment)
                    .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.MirrlyPhoneSpoofSavedToast))
                    .show();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(saveBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 12, 0, MirrlyPhonePrivacyManager.isOwnSpoofed(account) ? 8 : 0));

        if (MirrlyPhonePrivacyManager.isOwnSpoofed(account)) {
            ButtonWithCounterView resetBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
            resetBtn.setText(LocaleController.getString(R.string.MirrlyPhoneSpoofReset), false);
            resetBtn.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(resetBtn);
                AndroidUtilities.hideKeyboard(editText);
                MirrlyPhonePrivacyManager.clearOwnRule(account);
                if (sheetHolder[0] != null) sheetHolder[0].dismiss();
                BulletinFactory.of(fragment)
                        .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyPhoneSpoofResetToast))
                        .show();
                if (onUpdated != null) onUpdated.run();
            });
            box.root.addView(resetBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> AndroidUtilities.hideKeyboard(editText));
        fragment.showDialog(sheet);
        editText.postDelayed(() -> {
            if (sheetHolder[0] != null && sheetHolder[0].isShowing() && editText.isAttachedToWindow()) {
                editText.requestFocus();
                AndroidUtilities.showKeyboard(editText);
            }
        }, 120);
    }

    // =========================================================================================
    // 3. Auto-Rehide & Security Access Sheet
    // =========================================================================================

    public static void showAutoRehideSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_private,
                LocaleController.getString(R.string.MirrlyPhoneAutoRehideSheetTitle), null);

        addSwitchRow(box.root, resourcesProvider, R.drawable.msg_autodelete,
                LocaleController.getString(R.string.MirrlyPhoneAutoRehide),
                MirrlyPhonePrivacyManager.isAutoRehideOnLeave(account), true,
                enabled -> {
                    MirrlyPhonePrivacyManager.setAutoRehideOnLeave(account, enabled);
                    if (onUpdated != null) onUpdated.run();
                });

        addSwitchRow(box.root, resourcesProvider, R.drawable.msg_secret,
                LocaleController.getString(R.string.MirrlyPhoneRehideOnBackground),
                MirrlyPhonePrivacyManager.isAutoRehideOnBackground(account), true,
                enabled -> {
                    MirrlyPhonePrivacyManager.setAutoRehideOnBackground(account, enabled);
                    if (onUpdated != null) onUpdated.run();
                });

        addSwitchRow(box.root, resourcesProvider, R.drawable.msg_spoiler_off,
                LocaleController.getString(R.string.MirrlyPhoneAllowEyeToggle),
                MirrlyPhonePrivacyManager.isAllowEyeReveal(account), true,
                enabled -> {
                    MirrlyPhonePrivacyManager.setAllowEyeReveal(account, enabled);
                    if (onUpdated != null) onUpdated.run();
                });

        addSwitchRow(box.root, resourcesProvider, R.drawable.msg_copy,
                LocaleController.getString(R.string.MirrlyPhoneBlockCopyToggle),
                MirrlyPhonePrivacyManager.isBlockRealPhoneCopy(account), false,
                enabled -> {
                    MirrlyPhonePrivacyManager.setBlockRealPhoneCopy(account, enabled);
                    if (onUpdated != null) onUpdated.run();
                });

        addSectionLabel(box.root, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneRehideTimerTitle));
        int currentSec = MirrlyPhonePrivacyManager.getAutoRehideTimeoutSec(account);
        int timerIdx = 0;
        for (int i = 0; i < REHIDE_TIMEOUT_SECONDS.length; i++) {
            if (REHIDE_TIMEOUT_SECONDS[i] == currentSec) {
                timerIdx = i;
                break;
            }
        }
        addSlideChooser(
                box.root, resourcesProvider, timerIdx,
                new String[]{
                        LocaleController.getString(R.string.MirrlyPhoneRehideOff),
                        LocaleController.getString(R.string.MirrlyPhoneRehide5s),
                        LocaleController.getString(R.string.MirrlyPhoneRehide15s),
                        LocaleController.getString(R.string.MirrlyPhoneRehide30s),
                        LocaleController.getString(R.string.MirrlyPhoneRehide60s)
                },
                idx -> {
                    MirrlyPhonePrivacyManager.setAutoRehideTimeoutSec(account, REHIDE_TIMEOUT_SECONDS[idx]);
                    if (onUpdated != null) onUpdated.run();
                }
        );

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 4. Protection Scope Matrix Sheet
    // =========================================================================================

    public static void showScopeSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_private,
                LocaleController.getString(R.string.MirrlyPhoneScopeSheetTitle), null);

        final int[] flags = {
                MirrlyPhonePrivacyManager.SCOPE_SETTINGS_HEADER,
                MirrlyPhonePrivacyManager.SCOPE_PROFILE,
                MirrlyPhonePrivacyManager.SCOPE_CHECK_BANNER,
                MirrlyPhonePrivacyManager.SCOPE_FALLBACK_AND_CARDS
        };
        final int[] icons = {
                R.drawable.msg_settings,
                R.drawable.msg_contacts,
                R.drawable.outline_shield_check,
                R.drawable.msg_view_file
        };
        final int[] titles = {
                R.string.MirrlyPhoneScopeSettings,
                R.string.MirrlyPhoneScopeProfile,
                R.string.MirrlyPhoneScopeBanner,
                R.string.MirrlyPhoneScopeFallback
        };
        final MirrlyUiKit.IconSwitchCell[] cells = new MirrlyUiKit.IconSwitchCell[flags.length];

        Runnable syncCells = () -> {
            for (int i = 0; i < flags.length; i++) {
                if (cells[i] != null) {
                    cells[i].setChecked(MirrlyPhonePrivacyManager.isScopeEnabled(account, flags[i]));
                }
            }
            if (onUpdated != null) onUpdated.run();
        };

        LinearLayout chipsRow = createScrollableChipsContainer(box.root, context);
        addPresetChip(chipsRow, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneScopePresetAll), () -> {
            MirrlyPhonePrivacyManager.setOwnScopeMask(account, MirrlyPhonePrivacyManager.SCOPE_ALL);
            syncCells.run();
        });
        addPresetChip(chipsRow, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneScopePresetPublic), () -> {
            MirrlyPhonePrivacyManager.setOwnScopeMask(account, MirrlyPhonePrivacyManager.SCOPE_PUBLIC_UI);
            syncCells.run();
        });
        addPresetChip(chipsRow, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneScopePresetHeader), () -> {
            MirrlyPhonePrivacyManager.setOwnScopeMask(account, MirrlyPhonePrivacyManager.SCOPE_SETTINGS_HEADER);
            syncCells.run();
        });

        for (int i = 0; i < flags.length; i++) {
            final int flag = flags[i];
            cells[i] = addSwitchRow(box.root, resourcesProvider, icons[i],
                    LocaleController.getString(titles[i]),
                    MirrlyPhonePrivacyManager.isScopeEnabled(account, flag),
                    i < flags.length - 1,
                    enabled -> {
                        MirrlyPhonePrivacyManager.setScopeEnabled(account, flag, enabled);
                        if (onUpdated != null) onUpdated.run();
                    });
        }

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 5. Default Policy for Other Users (Non-contacts / Contacts + Mask format)
    // =========================================================================================

    public static void showPeersDefaultSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_private,
                LocaleController.getString(R.string.MirrlyPhonePeersDefaultTitle),
                LocaleController.getString(R.string.MirrlyPhonePeersHint));

        String[] policyLabels = new String[]{
                LocaleController.getString(R.string.MirrlyPhonePolicyKeep),
                LocaleController.getString(R.string.MirrlyPhonePolicySpoiler),
                LocaleController.getString(R.string.MirrlyPhonePolicyMask),
                LocaleController.getString(R.string.MirrlyPhonePolicyHide)
        };

        addSectionLabel(box.root, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneDefaultNonContacts));
        addSlideChooser(box.root, resourcesProvider, MirrlyPhonePrivacyManager.getNonContactDefaultPolicy(account), policyLabels, idx -> {
            MirrlyPhonePrivacyManager.setNonContactDefaultPolicy(account, idx);
            if (onUpdated != null) onUpdated.run();
        });

        addSectionLabel(box.root, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneDefaultContacts));
        addSlideChooser(box.root, resourcesProvider, MirrlyPhonePrivacyManager.getContactDefaultPolicy(account), policyLabels, idx -> {
            MirrlyPhonePrivacyManager.setContactDefaultPolicy(account, idx);
            if (onUpdated != null) onUpdated.run();
        });

        buildPartialMaskControls(box.root, context, resourcesProvider, account, onUpdated);

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheet.setApplyBottomPadding(false);
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 6. Per-User Rule Sheet (Default / Force Show / Spoiler / Partial Mask / Spoof)
    // =========================================================================================

    public static void showPeerRuleSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            @Nullable TLRPC.User user,
            long fallbackUserId,
            @Nullable String fallbackName,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        long userId = user != null ? user.id : fallbackUserId;
        if (userId == 0) {
            return;
        }
        Context context = fragment.getParentActivity();
        MirrlyPhonePrivacyManager.PeerRule existing = MirrlyPhonePrivacyManager.getPeerRule(account, userId);
        String displayName = user != null
                ? MirrlyPhonePrivacyManager.resolveUserDisplayName(user, userId)
                : (!TextUtils.isEmpty(fallbackName) ? fallbackName : ("ID " + userId));
        String serverRaw = user != null && !TextUtils.isEmpty(user.phone) ? user.phone : "";
        boolean hasServerPhone = !TextUtils.isEmpty(serverRaw);

        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
        int surfaceFill = ColorUtils.setAlphaComponent(isDark ? Color.WHITE : Color.BLACK, isDark ? 0x16 : 0x0D);
        int surfaceRim = MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider);

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, true);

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
        } else {
            avatarDrawable.setInfo(userId, displayName, null);
            avatarView.setImageDrawable(avatarDrawable);
        }
        ScaleStateListAnimator.apply(avatarView);
        avatarView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(avatarView);
            particles.flingParticles(105f);
        });
        headerBox.addView(avatarView, LayoutHelper.createFrame(60, 60, Gravity.CENTER));
        box.root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 84, 0, 0, 0, 4));

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.formatString(R.string.MirrlyPhonePeerSheetTitle, displayName));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(textPrimary);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        box.root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        SpoilersTextView peerPreview = createSpoilerPreviewBox(context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhonePeerPreviewLabel));
        box.root.addView(peerPreview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        final int[] selectedMode = new int[]{
                existing != null ? existing.mode : (hasServerPhone ? MirrlyPhonePrivacyManager.PEER_MODE_SPOILER : MirrlyPhonePrivacyManager.PEER_MODE_SPOOF)
        };

        LinearLayout radioCard = new LinearLayout(context);
        radioCard.setOrientation(LinearLayout.VERTICAL);
        radioCard.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, surfaceFill, surfaceRim, resourcesProvider, false));
        radioCard.setOutlineProvider(ViewOutlineProviderImpl.boundsWithPaddingRoundRect(0, dp(14)));
        radioCard.setClipToOutline(true);

        RadioCell defaultCell = addPeerRadioOption(radioCard, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhonePeerModeDefault), selectedMode[0] == MirrlyPhonePrivacyManager.PEER_MODE_DEFAULT, true);
        RadioCell forceShowCell = addPeerRadioOption(radioCard, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhonePeerModeForceShow), selectedMode[0] == MirrlyPhonePrivacyManager.PEER_MODE_FORCE_SHOW, true);
        RadioCell spoilerCell = addPeerRadioOption(radioCard, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhonePeerModeSpoiler), selectedMode[0] == MirrlyPhonePrivacyManager.PEER_MODE_SPOILER, true);
        RadioCell maskCell = addPeerRadioOption(radioCard, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhonePeerModePartialMask), selectedMode[0] == MirrlyPhonePrivacyManager.PEER_MODE_PARTIAL_MASK, true);
        RadioCell spoofCell = addPeerRadioOption(radioCard, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhonePeerModeSpoof), selectedMode[0] == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF, false);
        box.root.addView(radioCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout spoofContainer = new LinearLayout(context);
        spoofContainer.setOrientation(LinearLayout.VERTICAL);

        EditTextBoldCursor editText = createSurfaceInput(
                context, resourcesProvider,
                LocaleController.getString(R.string.MirrlyPhoneSpoofInputHint),
                existing != null ? existing.customPhone : "",
                32
        );
        FrameLayout inputBox = (FrameLayout) editText.getParent();
        spoofContainer.addView(inputBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        LinearLayout peerPresets = createScrollableChipsContainer(spoofContainer, context);
        addPresetChip(peerPresets, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetCollectible), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_COLLECTIBLE_888, null)));
        addPresetChip(peerPresets, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetRu), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_RANDOM_RU, null)));
        addPresetChip(peerPresets, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetRandom), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_RANDOM, null)));
        addPresetChip(peerPresets, context, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneSpoofPresetText), () -> setInputText(editText, MirrlyPhonePrivacyManager.generatePreset(MirrlyPhonePrivacyManager.PRESET_HIDDEN_TEXT, null)));

        CheckBoxCell autoFormatCheck = new CheckBoxCell(context, CheckBoxCell.TYPE_CHECK_BOX_DEFAULT, 14, resourcesProvider);
        autoFormatCheck.setText(
                LocaleController.getString(R.string.MirrlyPhoneSpoofAutoFormat),
                "",
                existing == null || existing.autoFormat,
                true
        );
        autoFormatCheck.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, surfaceFill, surfaceRim, resourcesProvider, true));
        spoofContainer.addView(autoFormatCheck, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        CheckBoxCell alsoSpoilerCheck = new CheckBoxCell(context, CheckBoxCell.TYPE_CHECK_BOX_DEFAULT, 14, resourcesProvider);
        alsoSpoilerCheck.setText(
                LocaleController.getString(R.string.MirrlyPhonePeerSpoofAlsoSpoiler),
                "",
                existing != null && existing.mode == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF && existing.alsoSpoiler,
                false
        );
        alsoSpoilerCheck.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, surfaceFill, surfaceRim, resourcesProvider, true));
        alsoSpoilerCheck.setOutlineProvider(ViewOutlineProviderImpl.boundsWithPaddingRoundRect(0, dp(12)));
        alsoSpoilerCheck.setClipToOutline(true);
        spoofContainer.addView(alsoSpoilerCheck, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 12));

        box.root.addView(spoofContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        Runnable syncUi = () -> {
            int m = selectedMode[0];
            defaultCell.setChecked(m == MirrlyPhonePrivacyManager.PEER_MODE_DEFAULT, true);
            forceShowCell.setChecked(m == MirrlyPhonePrivacyManager.PEER_MODE_FORCE_SHOW, true);
            spoilerCell.setChecked(m == MirrlyPhonePrivacyManager.PEER_MODE_SPOILER, true);
            maskCell.setChecked(m == MirrlyPhonePrivacyManager.PEER_MODE_PARTIAL_MASK, true);
            spoofCell.setChecked(m == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF, true);
            boolean showSpoof = m == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF;
            spoofContainer.setVisibility(showSpoof ? View.VISIBLE : View.GONE);
            if (!showSpoof) {
                AndroidUtilities.hideKeyboard(editText);
            }
            if (m == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF) {
                String val = editText.getText() != null ? editText.getText().toString().trim() : "";
                String previewVal = TextUtils.isEmpty(val)
                        ? LocaleController.getString(R.string.MirrlyPhoneSpoofOff)
                        : MirrlyPhonePrivacyManager.formatDisplayPhone(val, autoFormatCheck.isChecked());
                boolean useSp = !TextUtils.isEmpty(val) && alsoSpoilerCheck.isChecked();
                peerPreview.setText(useSp ? MirrlyPhonePrivacyManager.applySpoilerSpan(previewVal) : previewVal);
                peerPreview.setSpoilersRevealedImmediate(!useSp);
            } else if (m == MirrlyPhonePrivacyManager.PEER_MODE_PARTIAL_MASK && hasServerPhone) {
                peerPreview.setText(MirrlyPhonePrivacyManager.formatPartialMaskedPhone(serverRaw, account));
                peerPreview.setSpoilersRevealedImmediate(true);
            } else if (m == MirrlyPhonePrivacyManager.PEER_MODE_SPOILER && hasServerPhone) {
                String formatted = MirrlyPhonePrivacyManager.formatDisplayPhone(serverRaw, true);
                peerPreview.setText(MirrlyPhonePrivacyManager.applySpoilerSpan(formatted));
                peerPreview.setSpoilersRevealedImmediate(false);
            } else if (m == MirrlyPhonePrivacyManager.PEER_MODE_FORCE_SHOW) {
                peerPreview.setText(hasServerPhone
                        ? MirrlyPhonePrivacyManager.formatDisplayPhone(serverRaw, true)
                        : LocaleController.getString(R.string.PhoneHidden));
                peerPreview.setSpoilersRevealedImmediate(true);
            } else {
                MirrlyPhonePrivacyManager.ResolvedPhone baseDefault = hasServerPhone
                        ? MirrlyPhonePrivacyManager.resolveUserPhone(account, user, null, false, MirrlyPhonePrivacyManager.SCOPE_PROFILE)
                        : null;
                if (baseDefault != null && (baseDefault.spoilered || baseDefault.masked || baseDefault.hiddenLabel)) {
                    peerPreview.setText(baseDefault.displayText);
                    peerPreview.setSpoilersRevealedImmediate(!baseDefault.spoilered);
                } else {
                    peerPreview.setText(hasServerPhone
                            ? MirrlyPhonePrivacyManager.formatDisplayPhone(serverRaw, true)
                            : LocaleController.getString(R.string.PhoneHidden));
                    peerPreview.setSpoilersRevealedImmediate(true);
                }
            }
        };
        syncUi.run();

        autoFormatCheck.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(autoFormatCheck);
            autoFormatCheck.setChecked(!autoFormatCheck.isChecked(), true);
            syncUi.run();
        });
        alsoSpoilerCheck.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(alsoSpoilerCheck);
            alsoSpoilerCheck.setChecked(!alsoSpoilerCheck.isChecked(), true);
            syncUi.run();
        });
        editText.addTextChangedListener(new SimpleAfterTextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                syncUi.run();
            }
        });

        defaultCell.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            selectedMode[0] = MirrlyPhonePrivacyManager.PEER_MODE_DEFAULT;
            syncUi.run();
        });
        forceShowCell.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            selectedMode[0] = MirrlyPhonePrivacyManager.PEER_MODE_FORCE_SHOW;
            syncUi.run();
        });
        View.OnClickListener serverPhoneRequiredClick = v -> {
            if (!hasServerPhone) {
                AndroidUtilities.shakeViewSpring(v, 5f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                if (sheetHolder[0] != null) {
                    BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                            .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyPhonePeerMissingError))
                            .show();
                }
                return;
            }
            AndroidUtilities.vibrateCursor(v);
            selectedMode[0] = (v == maskCell)
                    ? MirrlyPhonePrivacyManager.PEER_MODE_PARTIAL_MASK
                    : MirrlyPhonePrivacyManager.PEER_MODE_SPOILER;
            syncUi.run();
        };
        spoilerCell.setOnClickListener(serverPhoneRequiredClick);
        maskCell.setOnClickListener(serverPhoneRequiredClick);
        spoofCell.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            selectedMode[0] = MirrlyPhonePrivacyManager.PEER_MODE_SPOOF;
            syncUi.run();
            editText.postDelayed(() -> {
                if (sheetHolder[0] != null && sheetHolder[0].isShowing() && editText.isAttachedToWindow()) {
                    editText.requestFocus();
                    AndroidUtilities.showKeyboard(editText);
                }
            }, 80);
        });

        ButtonWithCounterView saveBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, true);
        saveBtn.setText(LocaleController.getString(R.string.Save), false);
        saveBtn.setOnClickListener(v -> {
            int mode = selectedMode[0];
            String customPhone = editText.getText() != null ? editText.getText().toString().trim() : "";
            if (mode == MirrlyPhonePrivacyManager.PEER_MODE_SPOOF && TextUtils.isEmpty(customPhone)) {
                mode = MirrlyPhonePrivacyManager.PEER_MODE_DEFAULT;
            }
            AndroidUtilities.vibrateCursor(saveBtn);
            AndroidUtilities.hideKeyboard(editText);
            if (mode == MirrlyPhonePrivacyManager.PEER_MODE_DEFAULT) {
                MirrlyPhonePrivacyManager.removePeerRule(account, userId);
            } else {
                MirrlyPhonePrivacyManager.setPeerRule(
                        account,
                        userId,
                        mode,
                        customPhone,
                        alsoSpoilerCheck.isChecked(),
                        autoFormatCheck.isChecked(),
                        displayName
                );
            }
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            BulletinFactory.of(fragment)
                    .createSimpleBulletin(
                            mode == MirrlyPhonePrivacyManager.PEER_MODE_DEFAULT ? R.raw.ic_delete : R.raw.done,
                            LocaleController.getString(mode == MirrlyPhonePrivacyManager.PEER_MODE_DEFAULT
                                    ? R.string.MirrlyPhonePeerRemovedToast
                                    : R.string.MirrlyPhonePeerSavedToast)
                    )
                    .show();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(saveBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, existing != null ? 8 : 0));

        if (existing != null) {
            ButtonWithCounterView removeBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
            removeBtn.setText(LocaleController.getString(R.string.MirrlyPhonePeerModeDefault), false);
            removeBtn.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(removeBtn);
                AndroidUtilities.hideKeyboard(editText);
                MirrlyPhonePrivacyManager.removePeerRule(account, userId);
                if (sheetHolder[0] != null) sheetHolder[0].dismiss();
                BulletinFactory.of(fragment)
                        .createSimpleBulletin(R.raw.ic_delete, LocaleController.getString(R.string.MirrlyPhonePeerRemovedToast))
                        .show();
                if (onUpdated != null) onUpdated.run();
            });
            box.root.addView(removeBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        }

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setApplyBottomPadding(false);
        sheet.setOnDismissListener(d -> AndroidUtilities.hideKeyboard(editText));
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // Shared UI Helpers
    // =========================================================================================

    private static final class SheetBox {
        final ScrollView scrollView;
        final LinearLayout root;

        SheetBox(ScrollView scrollView, LinearLayout root) {
            this.scrollView = scrollView;
            this.root = root;
        }
    }

    private static SheetBox createFrostedSheetBox(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            boolean withInputPadding
    ) {
        ScrollView scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(14), dp(18), withInputPadding ? dp(18) : dp(16));
        scrollView.addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return new SheetBox(scrollView, root);
    }

    private static void addLottieHeader(
            @NonNull LinearLayout root,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int rawResId,
            @NonNull String title,
            @Nullable String subtitle
    ) {
        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);
        StarParticlesView particles = MirrlyUiKit.createHeaderParticles(context, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 86, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(rawResId, 68, 68);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            particles.flingParticles(110f);
            iconView.animate().cancel();
            iconView.setScaleX(0.88f);
            iconView.setScaleY(0.88f);
            iconView.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new OvershootInterpolator(2.2f)).start();
        });
        headerBox.addView(iconView, LayoutHelper.createFrame(68, 68, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 86, 0, 0, 0, 2));

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19.5f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, TextUtils.isEmpty(subtitle) ? 10 : 5));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView subView = new TextView(context);
            subView.setText(subtitle);
            subView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            subView.setGravity(Gravity.CENTER);
            subView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
            root.addView(subView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        }
    }

    private static SpoilersTextView createSpoilerPreviewBox(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String contentDesc
    ) {
        int blueAccent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
        SpoilersTextView tv = new SpoilersTextView(context, resourcesProvider);
        tv.allowClickSpoilers = false;
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setTextColor(blueAccent);
        tv.setContentDescription(contentDesc);
        tv.setPadding(dp(14), dp(10), dp(14), dp(10));
        tv.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(
                12,
                ColorUtils.setAlphaComponent(blueAccent, 0x16),
                ColorUtils.setAlphaComponent(blueAccent, 0x2E),
                resourcesProvider,
                false
        ));
        return tv;
    }

    private static EditTextBoldCursor createSurfaceInput(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable String hint,
            @Nullable String initialValue,
            int maxLen
    ) {
        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        int blueAccent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
        boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
        int surfaceFill = ColorUtils.setAlphaComponent(isDark ? Color.WHITE : Color.BLACK, isDark ? 0x16 : 0x0D);
        int surfaceRim = MirrlyUiKit.resolveSurfaceHairlineColor(resourcesProvider);

        FrameLayout inputBox = new FrameLayout(context);
        inputBox.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, surfaceFill, surfaceRim, resourcesProvider, false));

        EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setTextColor(textPrimary);
        editText.setHintTextColor(ColorUtils.blendARGB(textSecondary, textPrimary, 0.25f));
        editText.setCursorColor(blueAccent);
        editText.setCursorSize(dp(20));
        editText.setCursorWidth(1.5f);
        editText.setBackground(null);
        editText.setSingleLine(true);
        editText.setMaxLines(1);
        editText.setImeOptions(EditorInfo.IME_ACTION_DONE);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        if (maxLen > 0) {
            editText.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLen)});
        }
        if (!TextUtils.isEmpty(hint)) {
            editText.setHint(hint);
        }
        editText.setPadding(dp(14), dp(12), dp(14), dp(12));
        if (!TextUtils.isEmpty(initialValue)) {
            editText.setText(initialValue);
            editText.setSelection(initialValue.length());
        }
        inputBox.addView(editText, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return editText;
    }

    private static void setInputText(@NonNull EditTextBoldCursor editText, @NonNull String value) {
        editText.setText(value);
        editText.setSelection(value.length());
    }

    private static void addSectionLabel(
            @NonNull LinearLayout container,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String title
    ) {
        TextView label = new TextView(container.getContext());
        label.setText(title);
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        label.setTypeface(AndroidUtilities.bold());
        label.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        label.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        label.setPadding(dp(4), dp(10), dp(4), dp(4));
        container.addView(label, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static MirrlyUiKit.IconSwitchCell addSwitchRow(
            @NonNull LinearLayout container,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @DrawableRes int iconResId,
            @NonNull String title,
            boolean initialChecked,
            boolean divider,
            @NonNull Utilities.Callback<Boolean> onToggle
    ) {
        MirrlyUiKit.IconSwitchCell cell = new MirrlyUiKit.IconSwitchCell(container.getContext(), resourcesProvider);
        cell.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_dialogTextBlack);
        cell.setTextAndCheckAndIcon(title, initialChecked, iconResId, divider);
        cell.setOnClickListener(v -> {
            boolean next = !cell.isChecked();
            cell.setChecked(next);
            onToggle.run(next);
        });
        container.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return cell;
    }

    private static SlideChooseView addSlideChooser(
            @NonNull LinearLayout container,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int selectedIdx,
            @NonNull String[] options,
            @NonNull Utilities.Callback<Integer> onSelected
    ) {
        SlideChooseView view = new SlideChooseView(container.getContext(), resourcesProvider);
        MirrlyUiKit.attachDisallowInterceptTouch(view);
        view.setOptions(selectedIdx, options);
        view.setCallback(onSelected::run);
        container.addView(view, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));
        return view;
    }

    private static void buildPartialMaskControls(
            @NonNull LinearLayout container,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            int account,
            @Nullable Runnable onChanged
    ) {
        addSectionLabel(container, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneMaskOptionsHeader));
        addSwitchRow(container, resourcesProvider, R.drawable.msg_permissions,
                LocaleController.getString(R.string.MirrlyPhoneMaskShowCountry),
                MirrlyPhonePrivacyManager.isPartialMaskShowCountry(account), false,
                enabled -> {
                    MirrlyPhonePrivacyManager.setPartialMaskShowCountry(account, enabled);
                    if (onChanged != null) onChanged.run();
                });

        addSectionLabel(container, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneMaskTailTitle));
        int curTail = MirrlyPhonePrivacyManager.getPartialMaskTailDigits(account);
        int tailIdx = curTail == 4 ? 2 : (curTail == 2 ? 1 : 0);
        addSlideChooser(container, resourcesProvider, tailIdx, new String[]{"0", "2", "4"}, idx -> {
            MirrlyPhonePrivacyManager.setPartialMaskTailDigits(account, MASK_TAIL_VALUES[idx]);
            if (onChanged != null) onChanged.run();
        });

        addSectionLabel(container, resourcesProvider, LocaleController.getString(R.string.MirrlyPhoneMaskCharTitle));
        addSlideChooser(container, resourcesProvider, MirrlyPhonePrivacyManager.getPartialMaskCharIndex(account),
                new String[]{"\u2022\u2022\u2022", "***", "XXX"},
                idx -> {
                    MirrlyPhonePrivacyManager.setPartialMaskCharIndex(account, idx);
                    if (onChanged != null) onChanged.run();
                });
    }

    private static RadioCell addPeerRadioOption(
            @NonNull LinearLayout radioCard,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String title,
            boolean checked,
            boolean divider
    ) {
        RadioCell cell = new RadioCell(context, true, 16, resourcesProvider);
        cell.setText(title, checked, divider);
        cell.setBackground(Theme.getSelectorDrawable(false));
        radioCard.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return cell;
    }

    private static LinearLayout createScrollableChipsContainer(@NonNull LinearLayout parent, @NonNull Context context) {
        HorizontalScrollView hsv = new HorizontalScrollView(context);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        MirrlyUiKit.attachDisallowInterceptTouch(hsv);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        hsv.addView(row, new HorizontalScrollView.LayoutParams(HorizontalScrollView.LayoutParams.WRAP_CONTENT, HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        parent.addView(hsv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));
        return row;
    }

    private static void addPresetChip(
            @NonNull LinearLayout parent,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String label,
            @NonNull Runnable onClick
    ) {
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        chip.setTypeface(AndroidUtilities.bold());
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setTextColor(accent);
        chip.setPadding(dp(11), dp(7), dp(11), dp(7));
        chip.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(
                10,
                ColorUtils.setAlphaComponent(accent, 0x16),
                ColorUtils.setAlphaComponent(accent, 0x32),
                resourcesProvider,
                true
        ));
        ScaleStateListAnimator.apply(chip, 0.03f, 1.4f);
        chip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(chip);
            onClick.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT);
        if (parent.getChildCount() > 0) {
            if (LocaleController.isRTL) {
                lp.rightMargin = dp(6);
            } else {
                lp.leftMargin = dp(6);
            }
        }
        parent.addView(chip, lp);
    }

    private abstract static class SimpleAfterTextWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }
    }
}
