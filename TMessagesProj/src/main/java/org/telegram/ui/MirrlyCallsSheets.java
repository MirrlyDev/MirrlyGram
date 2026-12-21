package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RawRes;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.mirrly.MirrlyConfig;
import org.telegram.messenger.mirrly.masque.MasqueIdentityStore;
import org.telegram.messenger.mirrly.masque.MasqueNativeEngine;
import org.telegram.messenger.mirrly.masque.MasqueProxyController;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Premium.StarParticlesView;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.SeekBarView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.Locale;

/**
 * Native frosted bottom sheets for granular configuration of MirrlyGram Calls &amp; MASQUE:
 * curated quick presets, MASQUE MTU, endpoint SNI override, local SOCKS5/HTTP ports, idle grace timer,
 * custom Opus/WebRTC bitrates, Opus DRED packet-loss budget, handshake timeout boost, and live MASQUE diagnostics.
 */
public final class MirrlyCallsSheets {

    private static final int[] MTU_PRESETS = {1280, 1360, 1420, 1500, 4096};
    private static final int[] GRACE_PRESETS = {0, 15, 25, 60, 120, 180};
    private static final int[] AUDIO_KBPS_PRESETS = {16, 32, 48, 64, 96, 128, 160};
    private static final int[] VIDEO_KBPS_PRESETS = {400, 600, 1200, 1800, 2500, 4000};
    private static final int[] TIMEOUT_BOOST_PRESETS = {0, 5, 10, 15, 30};

    private MirrlyCallsSheets() {
    }

    // =========================================================================================
    // 1. Curated Connection Presets Picker
    // =========================================================================================

    public static void showPresetPickerSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        final int activePreset = MirrlyConfig.detectActiveCallPreset();

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_call,
                LocaleController.getString(R.string.MirrlyCallsActionPresets),
                LocaleController.getString(R.string.MirrlyCallsPresetHint));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        final int[] presetIds = {
                MirrlyConfig.CALL_PRESET_BALANCED,
                MirrlyConfig.CALL_PRESET_STRICT_DPI,
                MirrlyConfig.CALL_PRESET_MAX_QUALITY,
                MirrlyConfig.CALL_PRESET_ECO
        };
        final int[] titleRes = {
                R.string.MirrlyCallsPresetBalanced,
                R.string.MirrlyCallsPresetStrictDpi,
                R.string.MirrlyCallsPresetMaxQuality,
                R.string.MirrlyCallsPresetEco
        };
        final int[] subRes = {
                R.string.MirrlyCallsPresetBalancedSub,
                R.string.MirrlyCallsPresetStrictDpiSub,
                R.string.MirrlyCallsPresetMaxQualitySub,
                R.string.MirrlyCallsPresetEcoSub
        };

        for (int i = 0; i < presetIds.length; i++) {
            final int preset = presetIds[i];
            final String title = LocaleController.getString(titleRes[i]);
            final String sub = LocaleController.getString(subRes[i]);
            final boolean selected = activePreset == preset;

            LinearLayout card = createSurfaceCard(context, resourcesProvider);
            card.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, selected));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            ScaleStateListAnimator.apply(card, 0.015f, 1.2f);

            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView titleView = new TextView(context);
            titleView.setText(title);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setTextColor(Theme.getColor(selected ? Theme.key_windowBackgroundWhiteBlueText4 : Theme.key_dialogTextBlack, resourcesProvider));
            titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            TextView badgeView = new TextView(context);
            badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            badgeView.setTypeface(AndroidUtilities.bold());
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
            badgeView.setText(LocaleController.getString(R.string.MirrlyCallsTagOn));
            badgeView.setTextColor(accent);
            badgeView.setPadding(dp(8), dp(2), dp(8), dp(2));
            badgeView.setBackground(Theme.createRoundRectDrawable(dp(8), ColorUtils.setAlphaComponent(accent, 0x24)));
            badgeView.setVisibility(selected ? View.VISIBLE : View.GONE);

            if (LocaleController.isRTL) {
                headerRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
                headerRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
            } else {
                headerRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
                headerRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
            }

            TextView subView = new TextView(context);
            subView.setText(sub);
            subView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
            subView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
            subView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);

            card.addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));
            card.addView(subView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            card.setOnClickListener(v -> {
                AndroidUtilities.vibrateCursor(card);
                MirrlyConfig.applyCallPreset(preset);
                if (sheetHolder[0] != null) {
                    sheetHolder[0].dismiss();
                }
                if (onUpdated != null) {
                    onUpdated.run();
                }
                BulletinFactory.of(fragment)
                        .createSimpleBulletin(R.raw.info, LocaleController.formatString(R.string.MirrlyCallsPresetApplied, title))
                        .show();
            });
            box.root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));
        }

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 2. MASQUE Packet MTU Sheet (1280 .. 9000)
    // =========================================================================================

    public static void showMtuSliderSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        final int minVal = MirrlyConfig.MASQUE_MTU_MIN;
        final int maxVal = MirrlyConfig.MASQUE_MTU_MAX;
        final int[] currentMtu = new int[]{MirrlyConfig.getMasqueMtu()};

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_streaming,
                LocaleController.getString(R.string.MirrlyMasqueMtuSheetTitle), null);

        LinearLayout sliderCard = createSurfaceCard(context, resourcesProvider);
        sliderCard.setPadding(dp(16), dp(14), dp(16), dp(14));

        AnimatedTextView valueView = createSliderValueHeader(context, resourcesProvider);
        valueView.setText(LocaleController.formatString(R.string.MirrlyMasqueMtuFormat, currentMtu[0]), false);
        sliderCard.addView(valueView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 30, 0, 0, 0, 8));

        SeekBarView seekBar = new SeekBarView(context, true, resourcesProvider);
        seekBar.setReportChanges(true);
        MirrlyUiKit.attachDisallowInterceptTouch(seekBar);
        seekBar.setProgress((currentMtu[0] - minVal) / (float) (maxVal - minVal), false);
        sliderCard.addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 0, 0, 0, 4));

        addSliderRangeLabels(sliderCard, context, resourcesProvider,
                String.valueOf(minVal), String.valueOf(maxVal));
        box.root.addView(sliderCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout chipsRow = createScrollableChipsContainer(context, box.root);
        final TextView[] chipViews = new TextView[MTU_PRESETS.length];
        Runnable refreshChips = () -> refreshIntChips(chipsRow, chipViews, MTU_PRESETS, currentMtu[0], resourcesProvider);

        for (int i = 0; i < MTU_PRESETS.length; i++) {
            final int pVal = MTU_PRESETS[i];
            chipViews[i] = addPresetChip(chipsRow, context, String.valueOf(pVal), () -> {
                currentMtu[0] = pVal;
                valueView.setText(LocaleController.formatString(R.string.MirrlyMasqueMtuFormat, pVal), true);
                seekBar.setProgress((pVal - minVal) / (float) (maxVal - minVal), true);
                refreshChips.run();
            });
        }
        refreshChips.run();

        seekBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                int raw = minVal + Math.round(progress * (maxVal - minVal) / 10f) * 10;
                int val = Math.max(minVal, Math.min(maxVal, raw));
                if (val != currentMtu[0]) {
                    currentMtu[0] = val;
                    valueView.setText(LocaleController.formatString(R.string.MirrlyMasqueMtuFormat, val), true);
                    refreshChips.run();
                    if (val == minVal || val == maxVal) {
                        tapHaptic(seekBar);
                    }
                }
            }
        });

        TextView hintTv = createFooterHint(context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueMtuSheetHint));
        box.root.addView(hintTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 2, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView resetBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        resetBtn.setText(LocaleController.getString(R.string.MirrlyMasqueClearBtn) + " (1280)", false);
        resetBtn.setOnClickListener(v -> {
            MirrlyConfig.setMasqueMtu(MirrlyConfig.MASQUE_MTU_DEFAULT);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(resetBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 8));

        ButtonWithCounterView doneBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        doneBtn.setText(LocaleController.getString(R.string.OK), false);
        doneBtn.setOnClickListener(v -> {
            MirrlyConfig.setMasqueMtu(currentMtu[0]);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(doneBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 3. MASQUE Custom Endpoint SNI Override Sheet
    // =========================================================================================

    public static void showCustomSniSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, true);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_private,
                LocaleController.getString(R.string.MirrlyMasqueCustomSniSheetTitle), null);

        final EditTextBoldCursor edit = createSurfaceInput(
                context,
                resourcesProvider,
                LocaleController.getString(R.string.MirrlyMasqueCustomSniPlaceholder),
                MirrlyConfig.getMasqueCustomSni(),
                253,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        );
        box.root.addView(edit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        final TextView errorView = new TextView(context);
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        errorView.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourcesProvider));
        errorView.setText(LocaleController.getString(R.string.MirrlyMasqueCustomSniInvalid));
        errorView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        errorView.setVisibility(View.GONE);
        box.root.addView(errorView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 8));

        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                boolean valid = MirrlyConfig.isValidMasqueSniInput(s != null ? s.toString() : "");
                errorView.setVisibility(valid ? View.GONE : View.VISIBLE);
            }
        });

        TextView hintTv = createFooterHint(context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueCustomSniSheetHint));
        box.root.addView(hintTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView defaultBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        defaultBtn.setText(LocaleController.getString(R.string.MirrlyMasqueClearBtn), false);
        defaultBtn.setOnClickListener(v -> {
            AndroidUtilities.hideKeyboard(edit);
            MirrlyConfig.setMasqueCustomSni("");
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(defaultBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 8));

        ButtonWithCounterView saveBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        saveBtn.setText(LocaleController.getString(R.string.OK), false);
        saveBtn.setOnClickListener(v -> {
            String raw = edit.getText() != null ? edit.getText().toString() : "";
            if (!MirrlyConfig.isValidMasqueSniInput(raw)) {
                errorView.setVisibility(View.VISIBLE);
                AndroidUtilities.shakeViewSpring(edit, -4);
                return;
            }
            AndroidUtilities.hideKeyboard(edit);
            MirrlyConfig.setMasqueCustomSni(raw);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(saveBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        edit.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveBtn.performClick();
                return true;
            }
            return false;
        });

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setOnDismissListener(d -> AndroidUtilities.hideKeyboard(edit));
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 4. MASQUE Local Loopback Ports Sheet (SOCKS5 / HTTP)
    // =========================================================================================

    public static void showLocalPortsSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, true);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_passcode,
                LocaleController.getString(R.string.MirrlyMasquePortsSheetTitle), null);

        box.root.addView(createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasquePortsSocksLabel)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));
        final EditTextBoldCursor socksEdit = createSurfaceInput(
                context,
                resourcesProvider,
                "0",
                String.valueOf(MirrlyConfig.getMasqueSocksPort()),
                5,
                InputType.TYPE_CLASS_NUMBER
        );
        box.root.addView(socksEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        box.root.addView(createSectionLabel(context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasquePortsHttpLabel)),
                LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 6));
        final EditTextBoldCursor httpEdit = createSurfaceInput(
                context,
                resourcesProvider,
                "0",
                String.valueOf(MirrlyConfig.getMasqueHttpPort()),
                5,
                InputType.TYPE_CLASS_NUMBER
        );
        box.root.addView(httpEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 8));

        final TextView errorView = new TextView(context);
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        errorView.setTextColor(Theme.getColor(Theme.key_text_RedBold, resourcesProvider));
        errorView.setText(LocaleController.getString(R.string.MirrlyMasquePortsInvalid));
        errorView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        errorView.setVisibility(View.GONE);
        box.root.addView(errorView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 8));

        TextView hintTv = createFooterHint(context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasquePortsSheetHint));
        box.root.addView(hintTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 0, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView autoBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        autoBtn.setText(LocaleController.getString(R.string.MirrlyMasquePortsAuto) + " (0 / 0)", false);
        autoBtn.setOnClickListener(v -> {
            AndroidUtilities.hideKeyboard(socksEdit);
            MirrlyConfig.setMasqueLocalPorts(0, 0);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(autoBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 8));

        ButtonWithCounterView saveBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        saveBtn.setText(LocaleController.getString(R.string.OK), false);
        saveBtn.setOnClickListener(v -> {
            int socks = parsePortInput(socksEdit.getText());
            int http = parsePortInput(httpEdit.getText());
            if (!isValidPortInput(socks) || !isValidPortInput(http) || (socks > 0 && socks == http)) {
                errorView.setVisibility(View.VISIBLE);
                AndroidUtilities.shakeViewSpring(httpEdit, -4);
                return;
            }
            AndroidUtilities.hideKeyboard(httpEdit);
            MirrlyConfig.setMasqueLocalPorts(socks, http);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(saveBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, true, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        sheet.setOnDismissListener(d -> AndroidUtilities.hideKeyboard(socksEdit));
        fragment.showDialog(sheet);
    }

    private static int parsePortInput(@Nullable Editable editable) {
        if (editable == null) return 0;
        String s = editable.toString().trim();
        if (s.isEmpty()) return 0;
        try {
            return Integer.parseInt(s);
        } catch (Throwable ignore) {
            return -1;
        }
    }

    private static boolean isValidPortInput(int port) {
        return port == 0 || (port >= 1024 && port <= 65535);
    }

    // =========================================================================================
    // 5. Idle Shutdown Delay Sheet (0 .. 180s)
    // =========================================================================================

    public static void showIdleGraceSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        final int[] currentSec = new int[]{MirrlyConfig.getMasqueIdleGraceSeconds()};

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_schedule,
                LocaleController.getString(R.string.MirrlyMasqueIdleGraceRow), null);

        LinearLayout sliderCard = createSurfaceCard(context, resourcesProvider);
        sliderCard.setPadding(dp(16), dp(14), dp(16), dp(14));

        AnimatedTextView valueView = createSliderValueHeader(context, resourcesProvider);
        valueView.setText(formatGraceText(currentSec[0]), false);
        sliderCard.addView(valueView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 30, 0, 0, 0, 8));

        SeekBarView seekBar = new SeekBarView(context, true, resourcesProvider);
        seekBar.setReportChanges(true);
        MirrlyUiKit.attachDisallowInterceptTouch(seekBar);
        seekBar.setProgress(currentSec[0] / 180f, false);
        sliderCard.addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 0, 0, 0, 4));

        addSliderRangeLabels(sliderCard, context, resourcesProvider, "0 s", "180 s");
        box.root.addView(sliderCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout chipsRow = createScrollableChipsContainer(context, box.root);
        final TextView[] chipViews = new TextView[GRACE_PRESETS.length];
        Runnable refreshChips = () -> refreshIntChips(chipsRow, chipViews, GRACE_PRESETS, currentSec[0], resourcesProvider);

        for (int i = 0; i < GRACE_PRESETS.length; i++) {
            final int pVal = GRACE_PRESETS[i];
            chipViews[i] = addPresetChip(chipsRow, context, LocaleController.formatString(R.string.MirrlyMasqueIdleGraceFormat, pVal), () -> {
                currentSec[0] = pVal;
                valueView.setText(formatGraceText(pVal), true);
                seekBar.setProgress(pVal / 180f, true);
                refreshChips.run();
            });
        }
        refreshChips.run();

        seekBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                int val = Math.max(0, Math.min(180, Math.round(progress * 36f) * 5));
                if (val != currentSec[0]) {
                    currentSec[0] = val;
                    valueView.setText(formatGraceText(val), true);
                    refreshChips.run();
                    if (val == 0 || val == 180) {
                        tapHaptic(seekBar);
                    }
                }
            }
        });

        TextView hintTv = createFooterHint(context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueIdleGraceHint));
        box.root.addView(hintTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 2, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView doneBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        doneBtn.setText(LocaleController.getString(R.string.OK), false);
        doneBtn.setOnClickListener(v -> {
            MirrlyConfig.setMasqueIdleGraceSeconds(currentSec[0]);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(doneBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        fragment.showDialog(sheet);
    }

    private static String formatGraceText(int sec) {
        return sec <= 0
                ? LocaleController.getString(R.string.MirrlyMasqueIdleGraceImmediate)
                : LocaleController.formatString(R.string.MirrlyMasqueIdleGraceFormat, sec);
    }

    // =========================================================================================
    // 6. Custom Audio (8..160 kbps) / Video (300..5000 kbps) Bitrate Slider Sheet
    // =========================================================================================

    public static void showBitrateSliderSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            boolean isVideo,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        final int minVal = isVideo ? MirrlyConfig.CALL_VIDEO_CUSTOM_MIN_KBPS : MirrlyConfig.CALL_AUDIO_CUSTOM_MIN_KBPS;
        final int maxVal = isVideo ? MirrlyConfig.CALL_VIDEO_CUSTOM_MAX_KBPS : MirrlyConfig.CALL_AUDIO_CUSTOM_MAX_KBPS;
        final int step = isVideo ? 50 : 2;
        final int[] presets = isVideo ? VIDEO_KBPS_PRESETS : AUDIO_KBPS_PRESETS;

        final int initialCustom = isVideo ? MirrlyConfig.getCallVideoCustomKbps() : MirrlyConfig.getCallAudioCustomKbps();
        final int effectiveInitial = initialCustom > 0 ? initialCustom : (isVideo ? MirrlyConfig.getCallVideoBitrateKbps() : MirrlyConfig.getCallAudioBitrateKbps());
        final int[] currentKbps = new int[]{Math.max(minVal, Math.min(maxVal, effectiveInitial))};

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_streaming,
                LocaleController.getString(isVideo ? R.string.MirrlyCallsBitrateSheetTitleVideo : R.string.MirrlyCallsBitrateSheetTitleAudio), null);

        LinearLayout sliderCard = createSurfaceCard(context, resourcesProvider);
        sliderCard.setPadding(dp(16), dp(14), dp(16), dp(14));

        AnimatedTextView valueView = createSliderValueHeader(context, resourcesProvider);
        valueView.setText(currentKbps[0] + " kbps", false);
        sliderCard.addView(valueView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 30, 0, 0, 0, 8));

        SeekBarView seekBar = new SeekBarView(context, true, resourcesProvider);
        seekBar.setReportChanges(true);
        MirrlyUiKit.attachDisallowInterceptTouch(seekBar);
        seekBar.setProgress((currentKbps[0] - minVal) / (float) (maxVal - minVal), false);
        sliderCard.addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 0, 0, 0, 4));

        addSliderRangeLabels(sliderCard, context, resourcesProvider, minVal + " kbps", maxVal + " kbps");
        box.root.addView(sliderCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout chipsRow = createScrollableChipsContainer(context, box.root);
        final TextView[] chipViews = new TextView[presets.length];
        Runnable refreshChips = () -> refreshIntChips(chipsRow, chipViews, presets, currentKbps[0], resourcesProvider);

        for (int i = 0; i < presets.length; i++) {
            final int pVal = presets[i];
            chipViews[i] = addPresetChip(chipsRow, context, pVal + "k", () -> {
                currentKbps[0] = pVal;
                valueView.setText(pVal + " kbps", true);
                seekBar.setProgress((pVal - minVal) / (float) (maxVal - minVal), true);
                refreshChips.run();
            });
        }
        refreshChips.run();

        seekBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                int raw = minVal + Math.round(progress * (maxVal - minVal) / (float) step) * step;
                int val = Math.max(minVal, Math.min(maxVal, raw));
                if (val != currentKbps[0]) {
                    currentKbps[0] = val;
                    valueView.setText(val + " kbps", true);
                    refreshChips.run();
                    if (val == minVal || val == maxVal) {
                        tapHaptic(seekBar);
                    }
                }
            }
        });

        TextView hintTv = createFooterHint(context, resourcesProvider,
                LocaleController.getString(isVideo ? R.string.MirrlyCallsBitrateSheetHintVideo : R.string.MirrlyCallsBitrateSheetHintAudio));
        box.root.addView(hintTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 2, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView presetBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        presetBtn.setText(LocaleController.getString(R.string.MirrlyCallsPresetCapBtn), false);
        presetBtn.setOnClickListener(v -> {
            if (isVideo) {
                MirrlyConfig.setCallVideoCustomKbps(0);
            } else {
                MirrlyConfig.setCallAudioCustomKbps(0);
            }
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(presetBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 0, 0, 8));

        ButtonWithCounterView doneBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        doneBtn.setText(LocaleController.getString(R.string.OK), false);
        doneBtn.setOnClickListener(v -> {
            if (isVideo) {
                MirrlyConfig.setCallVideoCustomKbps(currentKbps[0]);
            } else {
                MirrlyConfig.setCallAudioCustomKbps(currentKbps[0]);
            }
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(doneBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        fragment.showDialog(sheet);
    }

    // =========================================================================================
    // 7. Handshake Timeout Boost Sheet (0 .. 30s)
    // =========================================================================================

    public static void showTimeoutBoostSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onUpdated
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        final int[] currentSec = new int[]{MirrlyConfig.getCallTimeoutBoostSec()};

        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_schedule,
                LocaleController.getString(R.string.MirrlyCallsTimeoutBoostSheetTitle), null);

        LinearLayout sliderCard = createSurfaceCard(context, resourcesProvider);
        sliderCard.setPadding(dp(16), dp(14), dp(16), dp(14));

        AnimatedTextView valueView = createSliderValueHeader(context, resourcesProvider);
        valueView.setText(formatTimeoutText(currentSec[0]), false);
        sliderCard.addView(valueView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 30, 0, 0, 0, 8));

        SeekBarView seekBar = new SeekBarView(context, true, resourcesProvider);
        seekBar.setReportChanges(true);
        MirrlyUiKit.attachDisallowInterceptTouch(seekBar);
        seekBar.setProgress(currentSec[0] / 30f, false);
        sliderCard.addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 0, 0, 0, 4));

        addSliderRangeLabels(sliderCard, context, resourcesProvider, "+0 s", "+30 s");
        box.root.addView(sliderCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        LinearLayout chipsRow = createScrollableChipsContainer(context, box.root);
        final TextView[] chipViews = new TextView[TIMEOUT_BOOST_PRESETS.length];
        Runnable refreshChips = () -> refreshIntChips(chipsRow, chipViews, TIMEOUT_BOOST_PRESETS, currentSec[0], resourcesProvider);

        for (int i = 0; i < TIMEOUT_BOOST_PRESETS.length; i++) {
            final int pVal = TIMEOUT_BOOST_PRESETS[i];
            chipViews[i] = addPresetChip(chipsRow, context, "+" + pVal + "s", () -> {
                currentSec[0] = pVal;
                valueView.setText(formatTimeoutText(pVal), true);
                seekBar.setProgress(pVal / 30f, true);
                refreshChips.run();
            });
        }
        refreshChips.run();

        seekBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                int val = Math.max(0, Math.min(30, Math.round(progress * 30f)));
                if (val != currentSec[0]) {
                    currentSec[0] = val;
                    valueView.setText(formatTimeoutText(val), true);
                    refreshChips.run();
                    if (val == 0 || val == 30) {
                        tapHaptic(seekBar);
                    }
                }
            }
        });

        TextView hintTv = createFooterHint(context, resourcesProvider, LocaleController.getString(R.string.MirrlyCallsTimeoutBoostSheetHint));
        box.root.addView(hintTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 2, 2, 2, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];
        ButtonWithCounterView doneBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        doneBtn.setText(LocaleController.getString(R.string.OK), false);
        doneBtn.setOnClickListener(v -> {
            MirrlyConfig.setCallTimeoutBoostSec(currentSec[0]);
            if (sheetHolder[0] != null) sheetHolder[0].dismiss();
            if (onUpdated != null) onUpdated.run();
        });
        box.root.addView(doneBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;
        fragment.showDialog(sheet);
    }

    private static String formatTimeoutText(int sec) {
        return sec <= 0
                ? LocaleController.getString(R.string.MirrlyCallsTimeoutBoostOff)
                : LocaleController.formatString(R.string.MirrlyCallsTimeoutBoostFormat, sec);
    }

    // =========================================================================================
    // 9. Live MASQUE Diagnostics & Redacted Report Sheet
    // =========================================================================================

    public static void showMasqueDiagnosticsSheet(
            @Nullable BaseFragment fragment,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable onAfterAction
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Activity activity = fragment.getParentActivity();
        final Context context = activity;
        SheetBox box = createFrostedSheetBox(context, resourcesProvider, false);
        addLottieHeader(box.root, context, resourcesProvider, R.raw.utyan_call,
                LocaleController.getString(R.string.MirrlyMasqueDiagSheetTitle),
                LocaleController.getString(R.string.MirrlyMasqueDiagSheetSubtitle));

        LinearLayout card = createSurfaceCard(context, resourcesProvider);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));

        AnimatedTextView stateVal = MirrlyUiKit.addDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowState));
        AnimatedTextView configVal = MirrlyUiKit.addDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowConfig));
        AnimatedTextView lifecycleVal = MirrlyUiKit.addDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowLifecycle));
        AnimatedTextView deviceVal = MirrlyUiKit.addDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowDevice));
        AnimatedTextView vipsVal = MirrlyUiKit.addDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowVips));
        AnimatedTextView portsVal = MirrlyUiKit.addDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowPorts));
        AnimatedTextView trafficVal = MirrlyUiKit.addDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowTraffic));
        AnimatedTextView errorVal = MirrlyUiKit.addDiagRow(card, context, resourcesProvider, LocaleController.getString(R.string.MirrlyMasqueDiagRowLastError));
        box.root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        final BottomSheet[] sheetHolder = new BottomSheet[1];

        final Runnable refreshAction = new Runnable() {
            @Override
            public void run() {
                if (sheetHolder[0] == null || !sheetHolder[0].isShowing()) {
                    return;
                }
                bindDiagRows(context, true, stateVal, configVal, lifecycleVal, deviceVal, vipsVal, portsVal, trafficVal, errorVal);
                AndroidUtilities.runOnUIThread(this, 850);
            }
        };

        ButtonWithCounterView reconnectBtn = MirrlyUiKit.createFlickerButton(context, resourcesProvider, false);
        reconnectBtn.setText(LocaleController.getString(R.string.MirrlyMasqueRefreshAction), false);
        reconnectBtn.setOnClickListener(v -> {
            MasqueProxyController.reconnectAsync(context, () -> {
                if (sheetHolder[0] != null && sheetHolder[0].isShowing()) {
                    bindDiagRows(context, true, stateVal, configVal, lifecycleVal, deviceVal, vipsVal, portsVal, trafficVal, errorVal);
                }
                if (onAfterAction != null) {
                    onAfterAction.run();
                }
            });
            if (sheetHolder[0] != null) {
                BulletinFactory.of(sheetHolder[0].getContainer(), resourcesProvider)
                        .createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.MirrlyMasqueReconnectedToast))
                        .show();
            }
            bindDiagRows(context, true, stateVal, configVal, lifecycleVal, deviceVal, vipsVal, portsVal, trafficVal, errorVal);
            if (onAfterAction != null) {
                onAfterAction.run();
            }
        });
        box.root.addView(reconnectBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 0, 8));

        ButtonWithCounterView copyBtn = new ButtonWithCounterView(context, resourcesProvider).setRound().setNeutral();
        copyBtn.setText(LocaleController.getString(R.string.MirrlyDiagCopyReport), false);
        copyBtn.setOnClickListener(v -> MirrlyUiKit.copyTextWithBulletin(
                fragment,
                MasqueProxyController.buildSafeDiagnosticsReport(context),
                LocaleController.getString(R.string.MirrlyMasqueDiagReportCopied),
                sheetHolder[0],
                resourcesProvider
        ));
        box.root.addView(copyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        BottomSheet sheet = MirrlyUiKit.createFrostedBottomSheet(context, false, resourcesProvider, box.scrollView);
        sheetHolder[0] = sheet;

        bindDiagRows(context, false, stateVal, configVal, lifecycleVal, deviceVal, vipsVal, portsVal, trafficVal, errorVal);
        sheet.setOnShowListener(d -> AndroidUtilities.runOnUIThread(refreshAction, 850));
        sheet.setOnDismissListener(d -> AndroidUtilities.cancelRunOnUIThread(refreshAction));
        fragment.showDialog(sheet);
    }

    private static void bindDiagRows(
            @NonNull Context context,
            boolean animated,
            AnimatedTextView stateVal,
            AnimatedTextView configVal,
            AnimatedTextView lifecycleVal,
            AnimatedTextView deviceVal,
            AnimatedTextView vipsVal,
            AnimatedTextView portsVal,
            AnimatedTextView trafficVal,
            AnimatedTextView errorVal
    ) {
        MasqueNativeEngine.EngineStatus st = MasqueNativeEngine.getStatus();
        MasqueIdentityStore.StoredIdentitySummary id = MasqueIdentityStore.loadSummary(context);

        String phase = TextUtils.isEmpty(st.phase) ? "stopped" : st.phase.toUpperCase(Locale.US);
        String transport = TextUtils.isEmpty(st.transport)
                ? MirrlyConfig.getMasqueTransportPolicy().toUpperCase(Locale.US)
                : st.transport.toUpperCase(Locale.US);
        stateVal.setText(phase + " • " + transport + " • " + (st.reconnectCount) + " rec", animated);

        String sni = MirrlyConfig.getMasqueCustomSni();
        String configStr = MirrlyConfig.getMasqueCongestionControl().toUpperCase(Locale.US)
                + " • " + (MirrlyConfig.isMasqueChromeFingerprint() ? "Chrome" : "Native")
                + " • MTU " + MirrlyConfig.getMasqueMtu()
                + (TextUtils.isEmpty(sni) ? "" : " • SNI");
        configVal.setText(configStr, animated);

        String lifeStr = (MirrlyConfig.isMasquePrewarmOnCall() ? "Trigger-Rec" : "On-call")
                + " • " + (MirrlyConfig.isMasqueAlwaysActive() ? "Always Active" : ("Idle " + MirrlyConfig.getMasqueIdleGraceSeconds() + "s"))
                + (MirrlyConfig.isMasqueAutoReconnectNetwork() ? " • Net-Auto" : "");
        lifecycleVal.setText(lifeStr, animated);

        deviceVal.setText(id != null ? id.getRedactedDeviceId() : LocaleController.getString(R.string.MirrlyMasqueDiagNotReady), animated);
        String vips = id != null
                ? ((TextUtils.isEmpty(id.ipv4) ? "-" : id.ipv4) + " / " + (TextUtils.isEmpty(id.ipv6) ? "-" : id.ipv6))
                : "-";
        vipsVal.setText(vips, animated);

        String ports = (st.socksPort > 0 && st.httpPort > 0)
                ? (":" + st.socksPort + " / :" + st.httpPort)
                : LocaleController.getString(R.string.MirrlyCallsTagOff);
        portsVal.setText(ports, animated);

        String traffic = "↑ " + AndroidUtilities.formatFileSize(Math.max(0L, st.txBytes))
                + " / ↓ " + AndroidUtilities.formatFileSize(Math.max(0L, st.rxBytes));
        trafficVal.setText(traffic, animated);

        String err = (!TextUtils.isEmpty(st.errorCode) || !TextUtils.isEmpty(st.errorMessage))
                ? (st.errorCode + " " + st.errorMessage).trim()
                : "none";
        errorVal.setText(err, animated);
    }

    // =========================================================================================
    // Shared Frosted Sheet Building Helpers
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
            boolean withKeyboardPadding
    ) {
        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(withKeyboardPadding ? 20 : 18));
        scrollView.addView(root, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        return new SheetBox(scrollView, root);
    }

    private static void addLottieHeader(
            @NonNull LinearLayout root,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @RawRes int rawRes,
            @NonNull CharSequence title,
            @Nullable CharSequence subtitle
    ) {
        FrameLayout headerBox = new FrameLayout(context);
        headerBox.setClipChildren(false);
        headerBox.setClipToPadding(false);

        final StarParticlesView particles = MirrlyUiKit.createHeaderParticles(context, resourcesProvider, false);
        headerBox.addView(particles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 86, Gravity.CENTER));

        RLottieImageView iconView = new RLottieImageView(context);
        iconView.setAutoRepeat(true);
        iconView.setAnimation(rawRes, 68, 68);
        iconView.playAnimation();
        ScaleStateListAnimator.apply(iconView);
        iconView.setOnClickListener(v -> {
            AndroidUtilities.vibrate(iconView);
            iconView.playAnimation();
            particles.flingParticles(105f);
            iconView.animate().cancel();
            iconView.setScaleX(0.88f);
            iconView.setScaleY(0.88f);
            iconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(400)
                    .setInterpolator(new OvershootInterpolator(2.2f))
                    .start();
        });
        headerBox.addView(iconView, LayoutHelper.createFrame(68, 68, Gravity.CENTER));
        root.addView(headerBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 86, 0, 0, 0, 2));

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, subtitle != null ? 4 : 12));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView subView = new TextView(context);
            subView.setText(subtitle);
            subView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            subView.setGravity(Gravity.CENTER);
            subView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
            root.addView(subView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        }
    }

    private static AnimatedTextView createSliderValueHeader(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        AnimatedTextView valueView = new AnimatedTextView(context, true, true, true);
        valueView.setAnimationProperties(0.35f, 0, 180, CubicBezierInterpolator.EASE_OUT_QUINT);
        valueView.setTextSize(dp(22));
        valueView.setTypeface(AndroidUtilities.bold());
        valueView.setGravity(Gravity.CENTER);
        valueView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider));
        return valueView;
    }

    private static void addSliderRangeLabels(
            @NonNull LinearLayout sliderCard,
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String minLabel,
            @NonNull String maxLabel
    ) {
        LinearLayout rangeRow = new LinearLayout(context);
        rangeRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView leftBound = new TextView(context);
        leftBound.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        leftBound.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        leftBound.setText(minLabel);

        TextView rightBound = new TextView(context);
        rightBound.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        rightBound.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        rightBound.setText(maxLabel);

        if (LocaleController.isRTL) {
            rangeRow.addView(rightBound, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            rangeRow.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
            rangeRow.addView(leftBound, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        } else {
            rangeRow.addView(leftBound, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            rangeRow.addView(new View(context), LayoutHelper.createLinear(0, 1, 1f));
            rangeRow.addView(rightBound, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        sliderCard.addView(rangeRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private static TextView createSectionLabel(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull CharSequence text
    ) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        tv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        return tv;
    }

    private static TextView createFooterHint(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull CharSequence text
    ) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        tv.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider));
        tv.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        return tv;
    }

    private static LinearLayout createSurfaceCard(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(14, resourcesProvider, false));
        return card;
    }

    private static EditTextBoldCursor createSurfaceInput(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull String hint,
            @Nullable String initialValue,
            int maxLength,
            int inputType
    ) {
        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);

        EditTextBoldCursor edit = new EditTextBoldCursor(context);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        edit.setTextColor(textPrimary);
        edit.setHintTextColor(textSecondary);
        edit.setHint(hint);
        edit.setCursorColor(accent);
        edit.setCursorSize(dp(18));
        edit.setCursorWidth(1.5f);
        edit.setSingleLine(true);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        edit.setInputType(inputType);
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        edit.setGravity(LocaleController.isRTL ? (Gravity.RIGHT | Gravity.CENTER_VERTICAL) : (Gravity.LEFT | Gravity.CENTER_VERTICAL));
        edit.setBackground(MirrlyUiKit.createTintedSurfaceDrawable(12, resourcesProvider, false));
        if (maxLength > 0) {
            edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        }
        if (!TextUtils.isEmpty(initialValue)) {
            edit.setText(initialValue);
            edit.setSelection(initialValue.length());
        }
        return edit;
    }

    private static LinearLayout createScrollableChipsContainer(
            @NonNull Context context,
            @NonNull LinearLayout root
    ) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        MirrlyUiKit.attachDisallowInterceptTouch(scroll);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(row, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        root.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));
        return row;
    }

    private static TextView addPresetChip(
            @NonNull LinearLayout row,
            @NonNull Context context,
            @NonNull String label,
            @NonNull Runnable onClick
    ) {
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        chip.setTypeface(AndroidUtilities.bold());
        chip.setPadding(dp(11), dp(6), dp(11), dp(6));
        ScaleStateListAnimator.apply(chip, 0.04f, 1.2f);
        chip.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(chip);
            onClick.run();
        });
        row.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 6, 0));
        return chip;
    }

    private static void refreshIntChips(
            @NonNull LinearLayout row,
            @NonNull TextView[] chipViews,
            @NonNull int[] values,
            int currentValue,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
        int muted = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        for (int i = 0; i < values.length; i++) {
            boolean selected = values[i] == currentValue;
            chipViews[i].setTextColor(selected ? accent : Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
            chipViews[i].setBackground(Theme.createRoundRectDrawable(
                    dp(10),
                    ColorUtils.setAlphaComponent(selected ? accent : muted, selected ? 0x26 : 0x18)
            ));
        }
        row.invalidate();
    }

    private static void tapHaptic(@NonNull View view) {
        try {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        } catch (Throwable ignore) {
        }
    }
}
