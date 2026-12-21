package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.mirrly.MirrlyBotPostScheduleMath;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedFloat;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NumberPicker;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.voip.CellFlickerDrawable;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Compact, native Telegram FrostedBottomSheet for local bot post scheduling with
 * RLottie header, AnimatedTextView summary, sliding segmented toggle, and 3-row wheels.
 */
public final class MirrlyBotSchedulePickerSheet {

    private static final int WHEEL_ITEM_COUNT = 3;
    private static final int WHEEL_ITEM_HEIGHT_DP = 44;

    private MirrlyBotSchedulePickerSheet() {
    }

    public static void show(
            @Nullable BaseFragment fragment,
            long initialTargetMillis,
            @NonNull Utilities.Callback<Long> onConfirmMillis
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Context context = fragment.getParentActivity();
        final Theme.ResourcesProvider rp = fragment.getResourceProvider();

        final MirrlyUiKit.FrostedBottomSheet sheet = new MirrlyUiKit.FrostedBottomSheet(context, false, rp);
        sheet.setApplyBottomPadding(false);

        long now = System.currentTimeMillis();
        final long defaultTarget = initialTargetMillis > now + 60_000L
                ? initialTargetMillis
                : MirrlyBotPostScheduleMath.nextPrettySlotAfter(now + 10L * 60L * 1000L, TimeZone.getDefault());

        final int[] activeTab = new int[]{0}; // 0 = At time, 1 = In delay
        final int[] delayMinutesTotal = new int[]{60};

        ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(6), 0, dp(12));
        scrollView.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        ));

        // Compact header with interactive RLottie + animated summary + pretty slot badge
        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(16), dp(4), dp(16), dp(6));

        RLottieImageView lottieIcon = new RLottieImageView(context);
        lottieIcon.setAnimation(R.raw.utyan_schedule, 38, 38);
        lottieIcon.setAutoRepeat(false);
        ScaleStateListAnimator.apply(lottieIcon, 0.04f, 1.3f);
        lottieIcon.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            lottieIcon.playAnimation();
            if (SharedConfig.animationsEnabled()) {
                v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(90)
                        .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(240)
                                .setInterpolator(new OvershootInterpolator(2.2f))
                                .start())
                        .start();
            }
        });
        if (SharedConfig.animationsEnabled()) {
            lottieIcon.playAnimation();
        }
        headerRow.addView(lottieIcon, LayoutHelper.createLinear(38, 38, 0, 0, 10, 0));

        LinearLayout titleCol = new LinearLayout(context);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleView = new TextView(context);
        titleView.setText(LocaleController.getString(R.string.MirrlyBotPostSchedSheetTitle));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16.5f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        titleView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        titleCol.addView(titleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        AnimatedTextView summaryText = new AnimatedTextView(context, true, true, false);
        summaryText.setTextSize(dp(12.5f));
        summaryText.setTypeface(AndroidUtilities.bold());
        summaryText.setTextColor(Theme.getColor(Theme.key_featuredStickers_addButton, rp));
        summaryText.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        summaryText.setAnimationProperties(0.32f, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
        titleCol.addView(summaryText, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 19, 0, 1, 0, 0));

        headerRow.addView(titleCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        TextView prettyTag = new TextView(context);
        prettyTag.setText(LocaleController.getString(R.string.MirrlyBotPostSchedPrettyTag));
        prettyTag.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        prettyTag.setTypeface(AndroidUtilities.bold());
        int successColor = Theme.getColor(Theme.key_botKeyboard_button_success, rp);
        prettyTag.setTextColor(successColor);
        prettyTag.setPadding(dp(8), dp(3), dp(8), dp(3));
        prettyTag.setBackground(Theme.createRoundRectDrawable(
                dp(8), Theme.multAlpha(successColor, 0.14f)));
        headerRow.addView(prettyTag, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 8, 0, 0, 0));
        root.addView(headerRow, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Sliding 2-segment toggle with AnimatedFloat indicator & CellFlickerDrawable glint
        final int activeBg = Theme.getColor(Theme.key_featuredStickers_addButton, rp);
        final int activeFg = Theme.getColor(Theme.key_featuredStickers_buttonText, rp);
        final int inactiveFg = Theme.getColor(Theme.key_dialogTextGray2, rp);

        final CellFlickerDrawable tabFlicker = new CellFlickerDrawable(30, 70, 140);
        tabFlicker.drawFrame = false;
        tabFlicker.repeatProgress = 4.2f;
        tabFlicker.animationSpeedScale = 0.8f;

        final FrameLayout tabBar = new FrameLayout(context) {
            final AnimatedFloat slideAnim = new AnimatedFloat(
                    this, 0, 240, CubicBezierInterpolator.EASE_OUT_QUINT);
            final android.graphics.Paint pillPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            final Path pillClipPath = new Path();

            @Override
            protected void dispatchDraw(Canvas canvas) {
                int w = getWidth();
                int h = getHeight();
                if (w > 0 && h > 0) {
                    int pad = dp(3);
                    float targetSlot = LocaleController.isRTL ? (1f - activeTab[0]) : activeTab[0];
                    float pos = slideAnim.set(targetSlot);
                    float pillW = (w - pad * 2f) * 0.5f;
                    float left = pad + pos * pillW;
                    float top = pad;
                    float right = left + pillW;
                    float bottom = h - pad;
                    float r = dp(9);

                    pillPaint.setColor(activeBg);
                    AndroidUtilities.rectTmp.set(left, top, right, bottom);
                    canvas.drawRoundRect(AndroidUtilities.rectTmp, r, r, pillPaint);

                    if (SharedConfig.animationsEnabled() && LiteMode.isEnabled(LiteMode.FLAG_PARTICLES)) {
                        tabFlicker.setParentWidth((int) Math.max(1f, pillW));
                        pillClipPath.rewind();
                        pillClipPath.addRoundRect(AndroidUtilities.rectTmp, r, r, Path.Direction.CW);
                        canvas.save();
                        canvas.clipPath(pillClipPath);
                        tabFlicker.draw(canvas, AndroidUtilities.rectTmp, r, this);
                        canvas.restore();
                    }
                }
                super.dispatchDraw(canvas);
            }
        };
        tabBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabBar.setBackground(Theme.createRoundRectDrawable(
                dp(11), MirrlyUiKit.resolveTranslucentSurfaceColor(rp)));

        LinearLayout tabLabelsRow = new LinearLayout(context);
        tabLabelsRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView tabAtTime = createTabButton(context, LocaleController.getString(R.string.MirrlyBotPostSchedTabAtTime));
        TextView tabInDelay = createTabButton(context, LocaleController.getString(R.string.MirrlyBotPostSchedTabInDelay));
        tabLabelsRow.addView(tabAtTime, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
        tabLabelsRow.addView(tabInDelay, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f));
        tabBar.addView(tabLabelsRow, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        root.addView(tabBar, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 34, 16, 4, 16, 6));

        // Shared FrameLayout holder so tab crossfade never jumps layout height
        FrameLayout modesHolder = new FrameLayout(context);

        // Mode 0: Exact time
        LinearLayout exactContainer = new LinearLayout(context);
        exactContainer.setOrientation(LinearLayout.VERTICAL);

        HorizontalScrollView exactChipsScroll = new HorizontalScrollView(context);
        exactChipsScroll.setHorizontalScrollBarEnabled(false);
        exactChipsScroll.setClipToPadding(false);
        exactChipsScroll.setPadding(dp(16), dp(2), dp(16), dp(4));
        MirrlyUiKit.attachDisallowInterceptTouch(exactChipsScroll);

        LinearLayout exactChipsRow = new LinearLayout(context);
        exactChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        exactChipsScroll.addView(exactChipsRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT
        ));
        exactContainer.addView(exactChipsScroll, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        int wheelTextColor = Theme.getColor(Theme.key_dialogTextBlack, rp);
        int wheelTotalHeightDp = WHEEL_ITEM_HEIGHT_DP * WHEEL_ITEM_COUNT;

        LinearLayout exactWheels = new LinearLayout(context);
        exactWheels.setOrientation(LinearLayout.HORIZONTAL);
        exactWheels.setWeightSum(1.0f);
        MirrlyUiKit.attachDisallowInterceptTouch(exactWheels);

        final NumberPicker dayPicker = new NumberPicker(context, rp);
        dayPicker.setTextColor(wheelTextColor);
        dayPicker.setTextOffset(dp(10));
        dayPicker.setItemCount(WHEEL_ITEM_COUNT);
        dayPicker.setMinValue(0);
        dayPicker.setMaxValue(365);
        dayPicker.setWrapSelectorWheel(false);
        dayPicker.setFormatter(value -> {
            if (value == 0) {
                return LocaleController.getString(R.string.MessageScheduleToday);
            }
            Calendar c = Calendar.getInstance();
            int nowYear = c.get(Calendar.YEAR);
            c.add(Calendar.DAY_OF_YEAR, value);
            long date = c.getTimeInMillis();
            if (c.get(Calendar.YEAR) == nowYear) {
                return LocaleController.getInstance().getFormatterWeek().format(date)
                        + ", " + LocaleController.getInstance().getFormatterScheduleDay().format(date);
            }
            return LocaleController.getInstance().getFormatterScheduleYear().format(date);
        });

        final NumberPicker hourPicker = new NumberPicker(context, rp) {
            @Override
            protected CharSequence getContentDescription(int value) {
                return LocaleController.formatPluralString("Hours", value);
            }
        };
        hourPicker.setWrapSelectorWheel(true);
        hourPicker.setAllItemsCount(24);
        hourPicker.setMinValue(0);
        hourPicker.setMaxValue(23);
        hourPicker.setItemCount(WHEEL_ITEM_COUNT);
        hourPicker.setTextColor(wheelTextColor);
        hourPicker.setTextOffset(-dp(8));
        hourPicker.setFormatter(value -> String.format(Locale.US, "%02d", value));

        final NumberPicker minutePicker = new NumberPicker(context, rp) {
            @Override
            protected CharSequence getContentDescription(int value) {
                return LocaleController.formatPluralString("Minutes", value);
            }
        };
        minutePicker.setWrapSelectorWheel(true);
        minutePicker.setAllItemsCount(60);
        minutePicker.setMinValue(0);
        minutePicker.setMaxValue(59);
        minutePicker.setItemCount(WHEEL_ITEM_COUNT);
        minutePicker.setTextColor(wheelTextColor);
        minutePicker.setTextOffset(-dp(22));
        minutePicker.setFormatter(value -> String.format(Locale.US, "%02d", value));

        exactWheels.addView(dayPicker, LayoutHelper.createLinear(0, wheelTotalHeightDp, 0.5f));
        exactWheels.addView(hourPicker, LayoutHelper.createLinear(0, wheelTotalHeightDp, 0.25f));
        exactWheels.addView(minutePicker, LayoutHelper.createLinear(0, wheelTotalHeightDp, 0.25f));
        exactContainer.addView(exactWheels, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 8, 2, 8, 2));
        modesHolder.addView(exactContainer, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Mode 1: Relative delay
        LinearLayout delayContainer = new LinearLayout(context);
        delayContainer.setOrientation(LinearLayout.VERTICAL);
        delayContainer.setVisibility(View.GONE);

        HorizontalScrollView delayChipsScroll = new HorizontalScrollView(context);
        delayChipsScroll.setHorizontalScrollBarEnabled(false);
        delayChipsScroll.setClipToPadding(false);
        delayChipsScroll.setPadding(dp(16), dp(2), dp(16), dp(4));
        MirrlyUiKit.attachDisallowInterceptTouch(delayChipsScroll);

        LinearLayout delayChipsRow = new LinearLayout(context);
        delayChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        delayChipsScroll.addView(delayChipsRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT
        ));
        delayContainer.addView(delayChipsScroll, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout delayWheels = new LinearLayout(context);
        delayWheels.setOrientation(LinearLayout.HORIZONTAL);
        delayWheels.setWeightSum(1.0f);
        MirrlyUiKit.attachDisallowInterceptTouch(delayWheels);

        final NumberPicker delayHourPicker = new NumberPicker(context, rp);
        delayHourPicker.setMinValue(0);
        delayHourPicker.setMaxValue(168);
        delayHourPicker.setWrapSelectorWheel(false);
        delayHourPicker.setItemCount(WHEEL_ITEM_COUNT);
        delayHourPicker.setTextColor(wheelTextColor);
        delayHourPicker.setFormatter(value -> "+" + LocaleController.formatPluralString("Hours", value));

        final NumberPicker delayMinPicker = new NumberPicker(context, rp);
        delayMinPicker.setMinValue(0);
        delayMinPicker.setMaxValue(11);
        delayMinPicker.setWrapSelectorWheel(true);
        delayMinPicker.setItemCount(WHEEL_ITEM_COUNT);
        delayMinPicker.setTextColor(wheelTextColor);
        delayMinPicker.setFormatter(value -> "+" + LocaleController.formatPluralString("Minutes", value * 5));

        delayWheels.addView(delayHourPicker, LayoutHelper.createLinear(0, wheelTotalHeightDp, 0.5f));
        delayWheels.addView(delayMinPicker, LayoutHelper.createLinear(0, wheelTotalHeightDp, 0.5f));
        delayContainer.addView(delayWheels, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 2, 16, 2));
        modesHolder.addView(delayContainer, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(modesHolder, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Compact local note
        TextView localNote = new TextView(context);
        localNote.setText(LocaleController.getString(R.string.MirrlyBotPostSchedLocalNote));
        localNote.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        localNote.setTextColor(Theme.getColor(Theme.key_dialogTextGray2, rp));
        localNote.setPadding(dp(18), dp(2), dp(18), dp(8));
        localNote.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        root.addView(localNote, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        ButtonWithCounterView confirmBtn = MirrlyUiKit.createFlickerButton(context, rp, true);
        confirmBtn.setText(LocaleController.getString(R.string.MirrlyBotPostSchedConfirm), false);
        ScaleStateListAnimator.apply(confirmBtn, 0.02f, 1.3f);
        root.addView(confirmBtn, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 44, 16, 2, 16, 2));

        final Utilities.CallbackReturn<Void, Long> computeSelectedMillis = v -> {
            if (activeTab[0] == 0) {
                Calendar cal = Calendar.getInstance();
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                cal.add(Calendar.DAY_OF_YEAR, dayPicker.getValue());
                cal.set(Calendar.HOUR_OF_DAY, hourPicker.getValue());
                cal.set(Calendar.MINUTE, minutePicker.getValue());
                return cal.getTimeInMillis();
            } else {
                long deltaMs = delayMinutesTotal[0] * 60_000L;
                return MirrlyBotPostScheduleMath.normalizeToMinuteBoundary(System.currentTimeMillis() + deltaMs);
            }
        };

        final boolean[] firstSummarySet = new boolean[]{true};
        final Runnable updateSummary = () -> {
            long target = computeSelectedMillis.run(null);
            String datePart = LocaleController.formatDateForBan(target / 1000L);
            String timePart = LocaleController.getInstance().getFormatterDay().format(target);
            String formatted = LocaleController.formatString(
                    R.string.MirrlyBotPostSchedSummary, timePart + ", " + datePart);
            boolean animateText = !firstSummarySet[0] && SharedConfig.animationsEnabled();
            firstSummarySet[0] = false;
            summaryText.setText(formatted, animateText);

            boolean isPretty = MirrlyBotPostScheduleMath.isPrettyTimeSlot(target, TimeZone.getDefault());
            if (isPretty && prettyTag.getVisibility() != View.VISIBLE) {
                prettyTag.setVisibility(View.VISIBLE);
                if (SharedConfig.animationsEnabled()) {
                    prettyTag.setAlpha(0f);
                    prettyTag.setScaleX(0.85f);
                    prettyTag.setScaleY(0.85f);
                    prettyTag.animate().alpha(1f).scaleX(1f).scaleY(1f)
                            .setDuration(200)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .start();
                }
            } else if (!isPretty && prettyTag.getVisibility() == View.VISIBLE) {
                prettyTag.setVisibility(View.GONE);
            }
        };

        final Runnable setWheelsFromEpoch = () -> {
            Calendar startOfToday = Calendar.getInstance();
            startOfToday.set(Calendar.HOUR_OF_DAY, 0);
            startOfToday.set(Calendar.MINUTE, 0);
            startOfToday.set(Calendar.SECOND, 0);
            startOfToday.set(Calendar.MILLISECOND, 0);
            Calendar targetCal = Calendar.getInstance();
            targetCal.setTimeInMillis(defaultTarget);
            int days = (int) Math.max(0L, (targetCal.getTimeInMillis() - startOfToday.getTimeInMillis()) / (24L * 3600L * 1000L));
            dayPicker.setValue(Math.min(365, days));
            hourPicker.setValue(targetCal.get(Calendar.HOUR_OF_DAY));
            minutePicker.setValue(targetCal.get(Calendar.MINUTE));
        };
        setWheelsFromEpoch.run();

        NumberPicker.OnValueChangeListener exactChange = (p, o, n) -> {
            AndroidUtilities.vibrateCursor(p);
            updateSummary.run();
        };
        dayPicker.setOnValueChangedListener(exactChange);
        hourPicker.setOnValueChangedListener(exactChange);
        minutePicker.setOnValueChangedListener(exactChange);

        delayHourPicker.setValue(1);
        delayMinPicker.setValue(0);
        NumberPicker.OnValueChangeListener delayChange = (p, o, n) -> {
            AndroidUtilities.vibrateCursor(p);
            delayMinutesTotal[0] = Math.max(5, delayHourPicker.getValue() * 60 + delayMinPicker.getValue() * 5);
            updateSummary.run();
        };
        delayHourPicker.setOnValueChangedListener(delayChange);
        delayMinPicker.setOnValueChangedListener(delayChange);

        final Utilities.Callback<Long> applyExactTarget = epoch -> {
            Calendar startToday = Calendar.getInstance();
            startToday.set(Calendar.HOUR_OF_DAY, 0);
            startToday.set(Calendar.MINUTE, 0);
            startToday.set(Calendar.SECOND, 0);
            startToday.set(Calendar.MILLISECOND, 0);
            Calendar t = Calendar.getInstance();
            t.setTimeInMillis(epoch);
            int days = (int) Math.max(0L, (t.getTimeInMillis() - startToday.getTimeInMillis()) / (24L * 3600L * 1000L));
            dayPicker.setValue(Math.min(365, days));
            hourPicker.setValue(t.get(Calendar.HOUR_OF_DAY));
            minutePicker.setValue(t.get(Calendar.MINUTE));
            updateSummary.run();
        };

        long nextHalf = MirrlyBotPostScheduleMath.nextPrettySlotAfter(System.currentTimeMillis() + 60_000L, TimeZone.getDefault());
        long nextHourSlot;
        {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(System.currentTimeMillis());
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            c.set(Calendar.MINUTE, 0);
            c.add(Calendar.HOUR_OF_DAY, 1);
            nextHourSlot = c.getTimeInMillis();
        }
        addPresetChip(context, exactChipsRow, LocaleController.getInstance().getFormatterDay().format(nextHalf), rp, () -> applyExactTarget.run(nextHalf));
        if (nextHourSlot != nextHalf) {
            addPresetChip(context, exactChipsRow, LocaleController.getInstance().getFormatterDay().format(nextHourSlot), rp, () -> applyExactTarget.run(nextHourSlot));
        }
        int[] presetHours = {12, 18, 21};
        for (int h : presetHours) {
            Calendar c = Calendar.getInstance();
            c.set(Calendar.HOUR_OF_DAY, h);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            if (c.getTimeInMillis() <= System.currentTimeMillis() + 60_000L) {
                c.add(Calendar.DAY_OF_YEAR, 1);
            }
            long slot = c.getTimeInMillis();
            addPresetChip(context, exactChipsRow, String.format(Locale.US, "%02d:00", h), rp, () -> applyExactTarget.run(slot));
        }

        int[] presetDelaysMin = {15, 30, 60, 180, 360, 1440};
        for (int mins : presetDelaysMin) {
            String chipLabel = mins < 60
                    ? "+" + LocaleController.formatPluralString("Minutes", mins)
                    : "+" + LocaleController.formatPluralString("Hours", mins / 60);
            addPresetChip(context, delayChipsRow, chipLabel, rp, () -> {
                delayMinutesTotal[0] = mins;
                delayHourPicker.setValue(mins / 60);
                delayMinPicker.setValue((mins % 60) / 5);
                updateSummary.run();
            });
        }

        final Utilities.Callback<Boolean> updateTabsUi = animate -> {
            boolean exact = activeTab[0] == 0;
            tabAtTime.setTextColor(exact ? activeFg : inactiveFg);
            tabInDelay.setTextColor(!exact ? activeFg : inactiveFg);
            tabBar.invalidate();

            View showView = exact ? exactContainer : delayContainer;
            View hideView = exact ? delayContainer : exactContainer;
            showView.animate().cancel();
            hideView.animate().cancel();

            if (!animate || !SharedConfig.animationsEnabled()) {
                hideView.setVisibility(View.GONE);
                hideView.setAlpha(1f);
                hideView.setTranslationX(0f);
                showView.setVisibility(View.VISIBLE);
                showView.setAlpha(1f);
                showView.setTranslationX(0f);
            } else {
                float dir = exact ? -dp(10) : dp(10);
                if (LocaleController.isRTL) {
                    dir = -dir;
                }
                showView.setVisibility(View.VISIBLE);
                showView.setAlpha(0f);
                showView.setTranslationX(dir);
                showView.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(220)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .setListener(null)
                        .start();

                if (hideView.getVisibility() == View.VISIBLE) {
                    hideView.animate()
                            .alpha(0f)
                            .translationX(-dir * 0.6f)
                            .setDuration(180)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .setListener(new AnimatorListenerAdapter() {
                                @Override
                                public void onAnimationEnd(Animator animation) {
                                    if ((exact && activeTab[0] == 0) || (!exact && activeTab[0] == 1)) {
                                        hideView.setVisibility(View.GONE);
                                        hideView.setAlpha(1f);
                                        hideView.setTranslationX(0f);
                                    }
                                }
                            })
                            .start();
                }
            }
            updateSummary.run();
        };

        tabAtTime.setOnClickListener(v -> {
            if (activeTab[0] != 0) {
                AndroidUtilities.vibrateCursor(v);
                activeTab[0] = 0;
                updateTabsUi.run(true);
            }
        });
        tabInDelay.setOnClickListener(v -> {
            if (activeTab[0] != 1) {
                AndroidUtilities.vibrateCursor(v);
                activeTab[0] = 1;
                updateTabsUi.run(true);
            }
        });
        updateTabsUi.run(false);

        confirmBtn.setOnClickListener(v -> {
            long selected = computeSelectedMillis.run(null);
            if (selected <= System.currentTimeMillis() + 30_000L) {
                AndroidUtilities.shakeViewSpring(confirmBtn, 4f);
                BotWebViewVibrationEffect.APP_ERROR.vibrate();
                BulletinFactory.of(sheet.getContainer(), rp)
                        .createSimpleBulletin(R.raw.error, LocaleController.getString(R.string.MirrlyBotPostSchedPastError))
                        .show();
                return;
            }
            BotWebViewVibrationEffect.SELECTION_CHANGE.vibrate();
            sheet.dismiss();
            onConfirmMillis.run(selected);
        });

        sheet.setCustomView(scrollView);
        sheet.show();
    }

    private static TextView createTabButton(@NonNull Context context, @NonNull String label) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        return tv;
    }

    private static void addPresetChip(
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
                LayoutHelper.WRAP_CONTENT, 30, 0, 0, 7, 0));
    }
}
