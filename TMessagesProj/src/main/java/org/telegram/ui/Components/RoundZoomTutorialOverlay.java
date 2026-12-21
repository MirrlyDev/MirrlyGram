package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Adaptive spotlight onboarding overlay shown above {@link RoundZoomBarView} on the first video
 * circle. Dynamically tailors its steps to the detected camera hardware:
 * - Always: zoom presets, hold-and-slide 10x flame slider, focus/EV/AE-AF lock, gestures & tools.
 * - Ultra-wide step: shown only when the active camera exposes {@code < 1x} ultra-wide.
 * - Macro step: shown only when rear macro is supported, tailored to dedicated lens vs AF fallback.
 */
public class RoundZoomTutorialOverlay extends FrameLayout {

    public interface Listener {
        void onDimProgressChanged(float dimProgress);
        void onTutorialShownSettled();
        void onTutorialDismissed(boolean neverShowAgain);
    }

    private static final int STEP_LENSES = 0;
    private static final int STEP_ULTRAWIDE = 1;
    private static final int STEP_MACRO = 2;
    private static final int STEP_SLIDER = 3;
    private static final int STEP_FOCUS = 4;
    private static final int STEP_TOOLS = 5;

    private final ArrayList<Integer> stepIds = new ArrayList<>(6);
    private boolean capHasUltraWide;
    private float capMinZoomRatio = 1f;
    private boolean capFrontCamera;
    private boolean capMacroSupported;
    private boolean capMacroDedicated;

    private final Theme.ResourcesProvider resourcesProvider;
    private final Listener listener;

    private final GlassCardFrame cardView;
    private final ImageView stepIconView;
    private final TextView titleView;
    private final AnimatedTextView stepCounterView;
    private final TextView bodyView;
    private final View visualStripView;
    private final StepDotsView dotsView;
    private final ButtonWithCounterView nextButton;
    private final ImageView closeButton;

    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix gradientMatrix = new Matrix();
    private final RectF anchorRect = new RectF();
    private final RectF visualRectTmp = new RectF();

    private final AnimatedFloat showAnim = new AnimatedFloat(this, 0, 290, CubicBezierInterpolator.EASE_OUT_QUINT);
    private final AnimatedFloat badgeClearanceAnim = new AnimatedFloat(this, 0, 210, CubicBezierInterpolator.EASE_OUT_QUINT);

    private BlurredBackgroundDrawable cardGlassDrawable;
    private RadialGradient scrimGradient;
    private float lastAnchorCx = -1f;
    private float lastAnchorCy = -1f;
    private float lastAnchorW = -1f;
    private int lastMeasuredW;
    private int lastMeasuredH;

    private boolean darkCard = true;
    private boolean showing;
    private boolean settledNotified;
    private int currentStep;
    private int previousStep;
    private int bottomPassThroughInsetPx;
    private RoundZoomBarView anchorZoomView;
    private float lastDispatchedDim = -1f;

    public RoundZoomTutorialOverlay(
            @NonNull Context context,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @NonNull Listener listener
    ) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        this.listener = listener;
        setWillNotDraw(false);
        setVisibility(GONE);
        setAlpha(0f);

        cardView = new GlassCardFrame(context);
        cardView.setClickable(true);
        cardView.setPadding(dp(16), dp(14), dp(16), dp(14));
        addView(cardView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        LinearLayout contentColumn = new LinearLayout(context);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        cardView.addView(contentColumn, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        boolean rtl = LocaleController.isRTL;

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        contentColumn.addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        stepIconView = new ImageView(context);
        stepIconView.setScaleType(ImageView.ScaleType.CENTER);
        stepIconView.setImageResource(R.drawable.msg_zoomout);

        titleView = new TextView(context);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);

        stepCounterView = new AnimatedTextView(context, false, true, true);
        stepCounterView.setTypeface(AndroidUtilities.bold());
        stepCounterView.setTextSize(dp(11.5f));
        stepCounterView.setGravity(Gravity.CENTER);
        stepCounterView.setPadding(dp(8), dp(3), dp(8), dp(3));

        if (rtl) {
            headerRow.addView(stepCounterView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 24, 0, 0, 8, 0));
            headerRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            headerRow.addView(stepIconView, LayoutHelper.createLinear(32, 32, 10, 0, 0, 0));
        } else {
            headerRow.addView(stepIconView, LayoutHelper.createLinear(32, 32, 0, 0, 10, 0));
            headerRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            headerRow.addView(stepCounterView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 24, 8, 0, 0, 0));
        }

        bodyView = new TextView(context);
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        bodyView.setLineSpacing(dp(2), 1f);
        bodyView.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        contentColumn.addView(bodyView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));

        visualStripView = new StepPreviewStripView(context);
        contentColumn.addView(visualStripView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 0, 10, 0, 2));

        LinearLayout footerRow = new LinearLayout(context);
        footerRow.setOrientation(LinearLayout.HORIZONTAL);
        footerRow.setGravity(Gravity.CENTER_VERTICAL);
        contentColumn.addView(footerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 10, 0, 0));

        closeButton = new ImageView(context);
        closeButton.setScaleType(ImageView.ScaleType.CENTER);
        closeButton.setImageResource(R.drawable.ic_ab_close);
        closeButton.setContentDescription(LocaleController.getString(R.string.MirrlyRoundZoomTutorialNever));
        ScaleStateListAnimator.apply(closeButton, 0.05f, 1.5f);
        closeButton.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            dismiss(true, true);
        });

        dotsView = new StepDotsView(context);

        nextButton = new ButtonWithCounterView(context, true, resourcesProvider).setRound();
        nextButton.setMinWidth(dp(96));
        ScaleStateListAnimator.apply(nextButton, 0.03f, 1.5f);
        nextButton.setOnClickListener(v -> {
            AndroidUtilities.vibrateCursor(v);
            if (currentStep < stepIds.size() - 1) {
                setStep(currentStep + 1, true);
            } else {
                dismiss(false, true);
            }
        });

        if (rtl) {
            footerRow.addView(nextButton, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36));
            footerRow.addView(dotsView, LayoutHelper.createLinear(0, 28, 1f));
            footerRow.addView(closeButton, LayoutHelper.createLinear(36, 36));
        } else {
            footerRow.addView(closeButton, LayoutHelper.createLinear(36, 36));
            footerRow.addView(dotsView, LayoutHelper.createLinear(0, 28, 1f));
            footerRow.addView(nextButton, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 36));
        }

        rebuildSteps();
        applyThemeColors();
        setStep(0, false);
    }

    public void configureCapabilities(
            boolean hasUltraWide,
            float minZoomRatio,
            boolean frontCamera,
            boolean macroSupported,
            boolean macroDedicated
    ) {
        boolean resolvedUw = hasUltraWide && minZoomRatio < 0.98f;
        boolean resolvedMacro = !frontCamera && macroSupported;
        boolean resolvedDedicated = resolvedMacro && macroDedicated;
        if (capHasUltraWide == resolvedUw
                && Math.abs(capMinZoomRatio - minZoomRatio) < 0.01f
                && capFrontCamera == frontCamera
                && capMacroSupported == resolvedMacro
                && capMacroDedicated == resolvedDedicated
                && !stepIds.isEmpty()) {
            return;
        }
        capHasUltraWide = resolvedUw;
        capMinZoomRatio = resolvedUw ? minZoomRatio : 1f;
        capFrontCamera = frontCamera;
        capMacroSupported = resolvedMacro;
        capMacroDedicated = resolvedDedicated;
        rebuildSteps();
        if (currentStep >= stepIds.size()) {
            currentStep = Math.max(0, stepIds.size() - 1);
        }
        if (showing) {
            setStep(currentStep, false);
            dotsView.snapToStep(currentStep);
        } else {
            setStep(0, false);
            dotsView.snapToStep(0);
        }
        visualStripView.invalidate();
    }

    private void rebuildSteps() {
        stepIds.clear();
        stepIds.add(STEP_LENSES);
        if (capHasUltraWide) {
            stepIds.add(STEP_ULTRAWIDE);
        }
        if (capMacroSupported) {
            stepIds.add(STEP_MACRO);
        }
        stepIds.add(STEP_SLIDER);
        stepIds.add(STEP_FOCUS);
        stepIds.add(STEP_TOOLS);
    }

    private int activeStepType() {
        if (stepIds.isEmpty()) return STEP_LENSES;
        int idx = Math.max(0, Math.min(stepIds.size() - 1, currentStep));
        return stepIds.get(idx);
    }

    private String formatWideRatio() {
        float rounded = Math.round(capMinZoomRatio * 10f) / 10f;
        return String.format(Locale.US, "%.1fx", rounded);
    }

    public void setBlurredBackground(
            @Nullable BlurredBackgroundDrawableViewFactory factory,
            @Nullable BlurredBackgroundColorProvider colorProvider
    ) {
        if (factory == null) {
            cardGlassDrawable = null;
            applyThemeColors();
            return;
        }
        BlurredBackgroundColorProvider cardColorProvider = colorProvider != null
                ? new FrostedTutorialColorProvider(colorProvider)
                : null;
        cardGlassDrawable = factory.create(cardView, cardColorProvider);
        cardGlassDrawable.setLiquidGlassEffectAllowed(true);
        cardGlassDrawable.setPadding(dp(7));
        cardGlassDrawable.setRadius(dp(20));
        cardView.setBackground(cardGlassDrawable);
        applyThemeColors();
    }

    public void setDarkTheme(boolean dark) {
        if (this.darkCard == dark) return;
        this.darkCard = dark;
        applyThemeColors();
    }

    public void setBottomPassThroughInset(int paddingBottomPx) {
        this.bottomPassThroughInsetPx = Math.max(0, paddingBottomPx);
    }

    public void setAnchorZoomView(@Nullable RoundZoomBarView zoomBarView) {
        this.anchorZoomView = zoomBarView;
        visualStripView.invalidate();
    }

    public boolean isShowing() {
        return showing;
    }

    public void show() {
        if (showing) return;
        showing = true;
        settledNotified = false;
        previousStep = 0;
        currentStep = 0;
        setStep(0, false);
        dotsView.snapToStep(0);
        setVisibility(VISIBLE);
        setAlpha(1f);
        showAnim.set(0f, true);
        showAnim.set(1f, false);
        cardView.triggerGlassSheen();
        requestLayout();
        invalidate();
    }

    public void dismiss(boolean neverShowAgain, boolean animated) {
        if (!showing && getVisibility() != VISIBLE) return;
        showing = false;
        if (animated) {
            showAnim.set(0f, false);
            invalidate();
        } else {
            showAnim.set(0f, true);
            dispatchDim(0f);
            setVisibility(GONE);
        }
        listener.onTutorialDismissed(neverShowAgain);
    }

    public void resetImmediate() {
        showing = false;
        settledNotified = false;
        showAnim.set(0f, true);
        dispatchDim(0f);
        setVisibility(GONE);
    }

    private void setStep(int step, boolean animated) {
        if (stepIds.isEmpty()) {
            rebuildSteps();
        }
        int stepCount = stepIds.size();
        previousStep = currentStep;
        currentStep = Math.max(0, Math.min(stepCount - 1, step));
        int direction = currentStep >= previousStep ? 1 : -1;
        if (LocaleController.isRTL) {
            direction = -direction;
        }

        int stepType = activeStepType();
        String titleText;
        String bodyText;
        int iconRes;
        if (stepType == STEP_LENSES) {
            titleText = LocaleController.getString(R.string.MirrlyRoundZoomTutorialStep1Title);
            bodyText = capHasUltraWide
                    ? LocaleController.formatString("MirrlyRoundZoomTutorialStep1BodyWithUw", R.string.MirrlyRoundZoomTutorialStep1BodyWithUw, formatWideRatio())
                    : LocaleController.getString(R.string.MirrlyRoundZoomTutorialStep1Body);
            iconRes = R.drawable.msg_zoomout;
        } else if (stepType == STEP_ULTRAWIDE) {
            String uwLabel = formatWideRatio();
            titleText = LocaleController.formatString("MirrlyRoundZoomTutorialUltraWideTitle", R.string.MirrlyRoundZoomTutorialUltraWideTitle, uwLabel);
            bodyText = LocaleController.formatString("MirrlyRoundZoomTutorialUltraWideBody", R.string.MirrlyRoundZoomTutorialUltraWideBody, uwLabel);
            iconRes = R.drawable.msg_zoomout;
        } else if (stepType == STEP_MACRO) {
            titleText = LocaleController.getString(R.string.MirrlyRoundZoomTutorialMacroTitle);
            bodyText = LocaleController.getString(capMacroDedicated
                    ? R.string.MirrlyRoundZoomTutorialMacroBodyDedicated
                    : R.string.MirrlyRoundZoomTutorialMacroBodyFallback);
            iconRes = R.drawable.mirrly_camera_macro;
        } else if (stepType == STEP_SLIDER) {
            titleText = LocaleController.getString(R.string.MirrlyRoundZoomTutorialStep2Title);
            bodyText = LocaleController.getString(R.string.MirrlyRoundZoomTutorialStep2Body);
            iconRes = R.drawable.msg_zoomin;
        } else if (stepType == STEP_FOCUS) {
            titleText = LocaleController.getString(R.string.MirrlyRoundZoomTutorialStep3Title);
            bodyText = LocaleController.getString(R.string.MirrlyRoundZoomTutorialStep3Body);
            iconRes = R.drawable.outline_header_lock_24;
        } else {
            titleText = LocaleController.getString(R.string.MirrlyRoundZoomTutorialStep4Title);
            bodyText = LocaleController.getString(R.string.MirrlyRoundZoomTutorialStep4Body);
            iconRes = R.drawable.msg_camera;
        }

        if (animated && SharedConfig.animationsEnabled()) {
            float slide = dp(14) * direction;
            titleView.animate().cancel();
            bodyView.animate().cancel();
            stepIconView.animate().cancel();

            titleView.setAlpha(0f);
            titleView.setTranslationX(slide);
            titleView.setText(titleText);
            titleView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(220L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();

            bodyView.setAlpha(0f);
            bodyView.setTranslationX(slide * 0.85f);
            bodyView.setText(bodyText);
            bodyView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(240L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();

            stepIconView.setScaleX(0.78f);
            stepIconView.setScaleY(0.78f);
            stepIconView.setImageResource(iconRes);
            stepIconView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(230L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();

            cardView.triggerGlassSheen();
        } else {
            titleView.setTranslationX(0f);
            bodyView.setTranslationX(0f);
            stepIconView.setScaleX(1f);
            stepIconView.setScaleY(1f);
            titleView.setText(titleText);
            bodyView.setText(bodyText);
            stepIconView.setImageResource(iconRes);
        }

        stepCounterView.setText(LocaleController.formatString(
                "MirrlyRoundZoomTutorialStepCounter",
                R.string.MirrlyRoundZoomTutorialStepCounter,
                currentStep + 1,
                stepCount
        ), animated);
        stepCounterView.requestLayout();

        nextButton.setText(LocaleController.getString(
                currentStep < stepCount - 1
                        ? R.string.MirrlyRoundZoomTutorialNext
                        : R.string.MirrlyRoundZoomTutorialDone
        ), animated);

        dotsView.setCurrentStep(currentStep, animated);
        visualStripView.invalidate();
        applyThemeColors();
    }

    private int getStepAccentColor() {
        int stepType = activeStepType();
        if (stepType == STEP_ULTRAWIDE) {
            return darkCard ? 0xFF4DD0E1 : 0xFF0097A7;
        }
        if (stepType == STEP_MACRO) {
            return darkCard ? 0xFF81C784 : 0xFF2E7D32;
        }
        if (stepType == STEP_SLIDER) {
            return 0xFFFF8F00;
        }
        if (stepType == STEP_FOCUS) {
            return 0xFFFFCA28;
        }
        if (stepType == STEP_LENSES && capHasUltraWide) {
            return darkCard ? 0xFF4DD0E1 : 0xFF0097A7;
        }
        return getAccentColor();
    }

    private void applyThemeColors() {
        int textColor = darkCard ? 0xFFFFFFFF : 0xFF1A1A1A;
        int subTextColor = darkCard ? 0xCCFFFFFF : 0xB81A1A1A;
        int accent = getStepAccentColor();

        titleView.setTextColor(textColor);
        bodyView.setTextColor(subTextColor);

        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setShape(GradientDrawable.OVAL);
        iconBg.setColor(ColorUtils.setAlphaComponent(accent, darkCard ? 52 : 34));
        iconBg.setStroke(dp(1), ColorUtils.setAlphaComponent(accent, darkCard ? 115 : 70));
        stepIconView.setBackground(iconBg);
        stepIconView.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));

        GradientDrawable counterBg = new GradientDrawable();
        counterBg.setShape(GradientDrawable.RECTANGLE);
        counterBg.setCornerRadius(dp(12));
        counterBg.setColor(darkCard ? 0x24FFFFFF : 0x14000000);
        stepCounterView.setBackground(counterBg);
        stepCounterView.setTextColor(darkCard ? 0xEBFFFFFF : 0xCC1A1A1A);

        closeButton.setColorFilter(new PorterDuffColorFilter(darkCard ? 0xD8FFFFFF : 0x991A1A1A, PorterDuff.Mode.SRC_IN));
        closeButton.setBackground(Theme.createCircleSelectorDrawable(
                darkCard ? 0x26FFFFFF : 0x14000000,
                0,
                0
        ));

        if (cardGlassDrawable == null) {
            GradientDrawable fallback = new GradientDrawable();
            fallback.setShape(GradientDrawable.RECTANGLE);
            fallback.setCornerRadius(dp(20));
            fallback.setColor(darkCard ? 0xD9161A22 : 0xEBFFFFFF);
            fallback.setStroke(dp(1), darkCard ? 0x32FFFFFF : 0x22000000);
            cardView.setBackground(fallback);
        } else {
            cardGlassDrawable.updateColors();
            cardView.invalidate();
        }
        dotsView.setAccentColor(accent);
    }

    private int getAccentColor() {
        if (resourcesProvider != null) {
            return resourcesProvider.getColor(Theme.key_featuredStickers_addButton);
        }
        return Theme.getColor(Theme.key_featuredStickers_addButton);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(w, h);
        int maxCardW = Math.min(Math.max(dp(220), w - dp(32)), dp(324));
        cardView.measure(
                MeasureSpec.makeMeasureSpec(maxCardW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST)
        );
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        syncCardPosition();
    }

    public void syncCardPosition() {
        int w = getMeasuredWidth();
        int cw = cardView.getMeasuredWidth();
        int ch = cardView.getMeasuredHeight();
        if (w <= 0 || cw <= 0 || ch <= 0) return;

        int cardLeft = (w - cw) / 2;
        float anchorTop = computeAnchorVisualRect().top;
        int targetBottom = Math.round(anchorTop - dp(12));
        int minTop = AndroidUtilities.statusBarHeight + dp(12);
        int cardTop = Math.max(minTop, targetBottom - ch);
        cardView.layout(cardLeft, cardTop, cardLeft + cw, cardTop + ch);
    }

    @NonNull
    private RectF computeAnchorVisualRect() {
        if (anchorZoomView != null && anchorZoomView.getVisibility() == VISIBLE) {
            anchorZoomView.getVisualPillRect(visualRectTmp);
            anchorRect.set(
                    anchorZoomView.getX() + visualRectTmp.left,
                    anchorZoomView.getY() + visualRectTmp.top,
                    anchorZoomView.getX() + visualRectTmp.right,
                    anchorZoomView.getY() + visualRectTmp.bottom
            );
        } else {
            float cx = getMeasuredWidth() * 0.5f;
            float cy = Math.max(dp(120), getMeasuredHeight() - bottomPassThroughInsetPx - dp(90));
            anchorRect.set(cx - dp(95), cy - dp(22), cx + dp(95), cy + dp(22));
        }
        return anchorRect;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!showing || getVisibility() != VISIBLE) {
            return false;
        }
        float x = event.getX();
        float y = event.getY();
        if (y >= getMeasuredHeight() - bottomPassThroughInsetPx) {
            return false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (x < cardView.getLeft() || x > cardView.getRight()
                    || y < cardView.getTop() || y > cardView.getBottom()) {
                dismiss(false, true);
                return true;
            }
        }
        return true;
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        float progress = showAnim.set(showing ? 1f : 0f);
        dispatchDim(progress);

        if (showing && !settledNotified && progress >= 0.92f) {
            settledNotified = true;
            listener.onTutorialShownSettled();
        }

        if (!showing && progress <= 0.005f) {
            setVisibility(GONE);
            return;
        }

        RectF spot = computeAnchorVisualRect();
        ensureSpotlightGradient(spot);

        if (scrimGradient != null) {
            scrimPaint.setShader(scrimGradient);
            scrimPaint.setAlpha(Math.round(255f * progress));
            canvas.drawRect(0, 0, getMeasuredWidth(), getMeasuredHeight(), scrimPaint);
        }

        float haloPad = dp(6);
        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(dpf2(1.5f));
        int haloColor = getStepAccentColor();
        haloPaint.setColor(ColorUtils.setAlphaComponent(haloColor, Math.round(115f * progress)));
        AndroidUtilities.rectTmp.set(spot.left - haloPad, spot.top - haloPad, spot.right + haloPad, spot.bottom + haloPad);
        float haloRadius = AndroidUtilities.rectTmp.height() * 0.5f;
        canvas.drawRoundRect(AndroidUtilities.rectTmp, haloRadius, haloRadius, haloPaint);

        float clearance = badgeClearanceAnim.set(anchorZoomView != null && anchorZoomView.isSliderExpanded() ? 1f : 0f);
        cardView.setAlpha(progress);
        float cardScale = 0.91f + 0.09f * progress;
        cardView.setScaleX(cardScale);
        cardView.setScaleY(cardScale);
        cardView.setTranslationY(dp(16) * (1f - progress) - dp(28) * clearance);

        super.dispatchDraw(canvas);
    }

    private void ensureSpotlightGradient(@NonNull RectF spot) {
        int w = getMeasuredWidth();
        int h = getMeasuredHeight();
        if (w <= 0 || h <= 0) return;

        float cx = spot.centerX();
        float cy = spot.centerY();
        float spotW = Math.max(dp(140), spot.width());
        if (scrimGradient != null
                && Math.abs(lastAnchorCx - cx) < 1f
                && Math.abs(lastAnchorCy - cy) < 1f
                && Math.abs(lastAnchorW - spotW) < 2f
                && lastMeasuredW == w
                && lastMeasuredH == h) {
            return;
        }

        lastAnchorCx = cx;
        lastAnchorCy = cy;
        lastAnchorW = spotW;
        lastMeasuredW = w;
        lastMeasuredH = h;

        float baseRadius = Math.max(dp(210), spotW * 0.88f);
        scrimGradient = new RadialGradient(
                0f, 0f,
                baseRadius,
                new int[]{0x00000000, 0x16000000, 0x62000000, 0x9C000000},
                new float[]{0f, 0.34f, 0.68f, 1f},
                Shader.TileMode.CLAMP
        );
        gradientMatrix.reset();
        gradientMatrix.postScale(1.22f, 0.92f);
        gradientMatrix.postTranslate(cx, cy - dp(42));
        scrimGradient.setLocalMatrix(gradientMatrix);
    }

    private void dispatchDim(float dim) {
        if (Math.abs(lastDispatchedDim - dim) > 0.004f) {
            lastDispatchedDim = dim;
            listener.onDimProgressChanged(dim);
        }
    }

    /** Glass color adapter preserving more translucent backdrop illumination for Liquid Glass refraction. */
    private final class FrostedTutorialColorProvider implements BlurredBackgroundColorProvider {
        private final BlurredBackgroundColorProvider base;

        FrostedTutorialColorProvider(@NonNull BlurredBackgroundColorProvider base) {
            this.base = base;
        }

        @Override
        public int getShadowColor() {
            return darkCard ? 0x36000000 : base.getShadowColor();
        }

        @Override
        public int getBackgroundColor() {
            int c = base.getBackgroundColor();
            int baseAlpha = Color.alpha(c);
            int targetAlpha = Math.max(88, Math.min(baseAlpha, darkCard ? 126 : 162));
            return ColorUtils.setAlphaComponent(c, targetAlpha);
        }

        @Override
        public int getStrokeColorTop() {
            return darkCard ? 0x52FFFFFF : 0xD8FFFFFF;
        }

        @Override
        public int getStrokeColorBottom() {
            return darkCard ? 0x1EFFFFFF : 0x48FFFFFF;
        }

        @Override
        public int getOutlineColor() {
            return base.getOutlineColor();
        }

        @Override
        public float getOutlineWidth() {
            return base.getOutlineWidth();
        }

        @Override
        public int getOutlineShadowColor() {
            return base.getOutlineShadowColor();
        }

        @Override
        public float getShadowRadiusOverride() {
            return base.getShadowRadiusOverride();
        }

        @Override
        public float getShadowDyOverride() {
            return base.getShadowDyOverride();
        }
    }

    /** FrameLayout rendering crisp Liquid Glass specular rim highlight and subtle sheen sweep. */
    private final class GlassCardFrame extends FrameLayout {
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path clipPath = new android.graphics.Path();
        private LinearGradient rimShader;
        private int lastRimW = -1;
        private int lastRimH = -1;
        private boolean lastRimDark;
        private float sheenProgress = 1f;
        private long sheenStartMs;

        GlassCardFrame(Context context) {
            super(context);
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(dpf2(1f));
        }

        void triggerGlassSheen() {
            if (!SharedConfig.animationsEnabled()) {
                sheenProgress = 1f;
                return;
            }
            sheenProgress = 0f;
            sheenStartMs = SystemClock.uptimeMillis();
            invalidate();
        }

        @Override
        protected void dispatchDraw(@NonNull Canvas canvas) {
            super.dispatchDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            int pad = cardGlassDrawable != null ? dp(7) : 0;
            AndroidUtilities.rectTmp.set(pad, pad, w - pad, h - pad);
            float radius = dp(20);

            if (rimShader == null || lastRimW != w || lastRimH != h || lastRimDark != darkCard) {
                lastRimW = w;
                lastRimH = h;
                lastRimDark = darkCard;
                rimShader = new LinearGradient(
                        AndroidUtilities.rectTmp.left, AndroidUtilities.rectTmp.top,
                        AndroidUtilities.rectTmp.right, AndroidUtilities.rectTmp.bottom,
                        new int[]{darkCard ? 0x5CFFFFFF : 0xE6FFFFFF, darkCard ? 0x16FFFFFF : 0x38FFFFFF, darkCard ? 0x2CFFFFFF : 0x70FFFFFF},
                        new float[]{0f, 0.52f, 1f},
                        Shader.TileMode.CLAMP
                );
                rimPaint.setShader(rimShader);
            }
            AndroidUtilities.rectTmp.inset(dpf2(0.5f), dpf2(0.5f));
            canvas.drawRoundRect(AndroidUtilities.rectTmp, radius - dpf2(0.5f), radius - dpf2(0.5f), rimPaint);

            if (sheenProgress < 1f && SharedConfig.animationsEnabled()) {
                long elapsed = SystemClock.uptimeMillis() - sheenStartMs;
                sheenProgress = Math.min(1f, elapsed / 520f);
                float eased = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(sheenProgress);
                float sweepX = AndroidUtilities.lerp(-w * 0.4f, w * 1.4f, eased);
                LinearGradient sweep = new LinearGradient(
                        sweepX - dp(48), AndroidUtilities.rectTmp.top,
                        sweepX + dp(48), AndroidUtilities.rectTmp.bottom,
                        new int[]{0x00FFFFFF, darkCard ? 0x22FFFFFF : 0x45FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP
                );
                sheenPaint.setShader(sweep);
                clipPath.rewind();
                clipPath.addRoundRect(AndroidUtilities.rectTmp, radius, radius, android.graphics.Path.Direction.CW);
                canvas.save();
                canvas.clipPath(clipPath);
                canvas.drawRect(AndroidUtilities.rectTmp, sheenPaint);
                canvas.restore();
                if (sheenProgress < 1f) {
                    postInvalidateOnAnimation();
                }
            }
        }
    }

    /** Interactive dot bar with smooth spring sliding indicator capsule across active steps. */
    private final class StepDotsView extends View {
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final AnimatedFloat posAnim = new AnimatedFloat(this, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
        private int targetStep;
        private int accentColor = 0xFF3390EC;

        StepDotsView(Context context) {
            super(context);
        }

        void setAccentColor(int color) {
            accentColor = color;
            invalidate();
        }

        void snapToStep(int step) {
            targetStep = step;
            posAnim.set(step, true);
            invalidate();
        }

        void setCurrentStep(int step, boolean animated) {
            targetStep = step;
            posAnim.set(step, !animated);
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                int count = Math.max(1, stepIds.size());
                int w = getMeasuredWidth();
                if (w > 0) {
                    float stepW = dp(14);
                    float totalW = (count - 1) * stepW + dp(16);
                    float startX = (w - totalW) * 0.5f;
                    int hit = Math.max(0, Math.min(count - 1, Math.round((event.getX() - startX - dp(8)) / stepW)));
                    if (LocaleController.isRTL) {
                        hit = count - 1 - hit;
                    }
                    if (hit != currentStep) {
                        AndroidUtilities.vibrateCursor(this);
                        setStep(hit, true);
                    }
                }
                return true;
            }
            return event.getActionMasked() == MotionEvent.ACTION_DOWN;
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getMeasuredWidth();
            int h = getMeasuredHeight();
            if (w <= 0 || h <= 0) return;

            int count = Math.max(1, stepIds.size());
            float animPos = posAnim.set(targetStep);
            float cy = h * 0.5f;
            float stepGap = count >= 6 ? dp(12) : dp(14);
            float inactiveR = dp(2.8f);
            float spanW = (count - 1) * stepGap;
            float startX = (w - spanW) * 0.5f;

            dotPaint.setColor(darkCard ? 0x45FFFFFF : 0x33000000);
            for (int i = 0; i < count; i++) {
                int visualIndex = LocaleController.isRTL ? (count - 1 - i) : i;
                float x = startX + visualIndex * stepGap;
                canvas.drawCircle(x, cy, inactiveR, dotPaint);
            }

            float visualPos = LocaleController.isRTL ? (count - 1 - animPos) : animPos;
            float pillCx = startX + visualPos * stepGap;
            float pillHalfW = dp(7.5f);
            float pillHalfH = dp(3.0f);
            AndroidUtilities.rectTmp.set(pillCx - pillHalfW, cy - pillHalfH, pillCx + pillHalfW, cy + pillHalfH);
            dotPaint.setColor(accentColor);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, pillHalfH, pillHalfH, dotPaint);
        }
    }

    /** 120 FPS interactive preview strip visualizing all active round-camera tutorial steps. */
    private final class StepPreviewStripView extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private LinearGradient flamePreviewGradient;
        private Drawable lockDrawable;
        private PorterDuffColorFilter lockColorFilter;
        private Drawable macroDrawable;
        private PorterDuffColorFilter macroColorFilter;
        private int lastMacroTint;
        private Drawable toolZoomDrawable;
        private Drawable toolCameraDrawable;
        private Drawable toolFlashDrawable;
        private PorterDuffColorFilter cachedToolFilter;
        private int lastToolTint;
        private int lastW = -1;

        StepPreviewStripView(Context context) {
            super(context);
            labelPaint.setTypeface(AndroidUtilities.bold());
            labelPaint.setTextSize(dp(11));
            labelPaint.setTextAlign(Paint.Align.CENTER);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            lockDrawable = ContextCompat.getDrawable(context, R.drawable.outline_header_lock_24);
            if (lockDrawable != null) {
                lockDrawable = lockDrawable.mutate();
            }
            macroDrawable = ContextCompat.getDrawable(context, R.drawable.mirrly_camera_macro);
            if (macroDrawable != null) {
                macroDrawable = macroDrawable.mutate();
            }
            toolZoomDrawable = ContextCompat.getDrawable(context, R.drawable.msg_zoomin);
            if (toolZoomDrawable != null) toolZoomDrawable = toolZoomDrawable.mutate();
            toolCameraDrawable = ContextCompat.getDrawable(context, R.drawable.msg_camera);
            if (toolCameraDrawable != null) toolCameraDrawable = toolCameraDrawable.mutate();
            toolFlashDrawable = ContextCompat.getDrawable(context, R.drawable.menu_camera_retake);
            if (toolFlashDrawable != null) toolFlashDrawable = toolFlashDrawable.mutate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getMeasuredWidth();
            int h = getMeasuredHeight();
            if (w <= 0 || h <= 0) return;

            long now = SystemClock.uptimeMillis();
            boolean animate = showing && SharedConfig.animationsEnabled() && isAttachedToWindow();

            int stepType = activeStepType();
            if (stepType == STEP_LENSES) {
                drawStepLensesPreview(canvas, w, h, now);
            } else if (stepType == STEP_ULTRAWIDE) {
                drawStepUltraWidePreview(canvas, w, h, now);
            } else if (stepType == STEP_MACRO) {
                drawStepMacroPreview(canvas, w, h, now);
            } else if (stepType == STEP_SLIDER) {
                drawStepFlameSliderPreview(canvas, w, h, now);
            } else if (stepType == STEP_FOCUS) {
                drawStepFocusLockPreview(canvas, w, h, now);
            } else {
                drawStepToolsPreview(canvas, w, h, now);
            }

            if (animate) {
                postInvalidateOnAnimation();
            }
        }

        private void drawStepLensesPreview(@NonNull Canvas canvas, int w, int h, long now) {
            boolean isFront = capFrontCamera;
            boolean hasWide = capHasUltraWide;
            boolean hasMacro = capMacroSupported;
            String firstLabel = hasWide ? formatWideRatio() : "1x";
            ArrayList<String> pills = new ArrayList<>(5);
            if (hasWide) pills.add(firstLabel);
            pills.add("1x");
            if (!isFront && !hasWide) pills.add("1.5x");
            pills.add("2x");
            pills.add("+");
            if (hasMacro) pills.add("M");

            int count = pills.size();
            float chipW = count >= 5 ? dp(36) : dp(42);
            float chipH = dp(28);
            float gap = dp(6);
            float totalW = count * chipW + (count - 1) * gap;
            float startX = (w - totalW) * 0.5f;
            float cy = h * 0.5f;

            float cycle = SharedConfig.animationsEnabled() ? ((now % (count * 760L)) / 760f) : 0f;
            int activeIdx = Math.min(count - 1, (int) cycle);
            float slidePos = SharedConfig.animationsEnabled()
                    ? (activeIdx + CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(cycle - activeIdx)) % count
                    : 0f;
            int idxFloor = (int) Math.floor(slidePos) % count;
            int idxNext = (idxFloor + 1) % count;
            float frac = slidePos - (float) Math.floor(slidePos);
            float selX = startX + (idxNext < idxFloor ? idxFloor : AndroidUtilities.lerp(idxFloor, idxNext, frac)) * (chipW + gap);

            AndroidUtilities.rectTmp.set(startX - dp(4), cy - dp(18), startX + totalW + dp(4), cy + dp(18));
            trackPaint.setColor(darkCard ? 0x1AFFFFFF : 0x10000000);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, dp(18), dp(18), trackPaint);

            String activePill = pills.get(idxFloor);
            boolean wideActive = hasWide && idxFloor == 0;
            boolean plusActive = "+".equals(activePill);
            boolean macroActive = "M".equals(activePill);
            int capsuleColor = wideActive
                    ? (darkCard ? 0x554DD0E1 : 0x3D0288D1)
                    : macroActive
                    ? (darkCard ? 0x5566BB6A : 0x362E7D32)
                    : (plusActive ? 0x60FF8F00 : (darkCard ? 0x38FFFFFF : 0x1F1A73E8));
            AndroidUtilities.rectTmp.set(selX, cy - chipH * 0.5f, selX + chipW, cy + chipH * 0.5f);
            fillPaint.setShader(null);
            fillPaint.setColor(capsuleColor);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, dp(14), dp(14), fillPaint);

            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float dy = -(fm.ascent + fm.descent) * 0.5f;
            for (int i = 0; i < count; i++) {
                float l = startX + i * (chipW + gap);
                float cx = l + chipW * 0.5f;
                boolean active = i == idxFloor;
                int ink = active
                        ? (darkCard ? 0xFFFFFFFF : 0xFF1A1A1A)
                        : (darkCard ? 0x99FFFFFF : 0x7A000000);
                String label = pills.get(i);
                if ("M".equals(label) && macroDrawable != null) {
                    int macroInk = active ? (darkCard ? 0xFFA5D6A7 : 0xFF1B5E20) : ink;
                    drawMacroDrawable(canvas, cx, cy, dp(16), macroInk);
                } else {
                    labelPaint.setColor(ink);
                    canvas.drawText(label, cx, cy + dy, labelPaint);
                }
            }
        }

        private void drawStepUltraWidePreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cy = h * 0.5f;
            float cx = w * 0.5f;
            float t = SharedConfig.animationsEnabled()
                    ? (0.5f - 0.5f * (float) Math.cos((now % 2400L) / 2400f * Math.PI * 2.0))
                    : 1f;
            int cyan = darkCard ? 0xFF4DD0E1 : 0xFF0097A7;

            // Inner 1x frame
            float innerW = dp(42);
            float innerH = dp(22);
            strokePaint.setStrokeWidth(dpf2(1.2f));
            strokePaint.setColor(darkCard ? 0x45FFFFFF : 0x33000000);
            AndroidUtilities.rectTmp.set(cx - innerW * 0.5f, cy - innerH * 0.5f, cx + innerW * 0.5f, cy + innerH * 0.5f);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, dp(5), dp(5), strokePaint);

            // Outer expanding ultra-wide FOV corners
            float outerW = AndroidUtilities.lerp(innerW + dp(6), dp(122), t);
            float outerH = AndroidUtilities.lerp(innerH + dp(4), dp(34), t);
            float l = cx - outerW * 0.5f;
            float r = cx + outerW * 0.5f;
            float top = cy - outerH * 0.5f;
            float bot = cy + outerH * 0.5f;
            float arm = dp(7);
            strokePaint.setStrokeWidth(dpf2(1.9f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(cyan, Math.round(145f + 110f * t)));
            canvas.drawLine(l, top + arm, l, top, strokePaint);
            canvas.drawLine(l, top, l + arm, top, strokePaint);
            canvas.drawLine(r - arm, top, r, top, strokePaint);
            canvas.drawLine(r, top, r, top + arm, strokePaint);
            canvas.drawLine(l, bot - arm, l, bot, strokePaint);
            canvas.drawLine(l, bot, l + arm, bot, strokePaint);
            canvas.drawLine(r - arm, bot, r, bot, strokePaint);
            canvas.drawLine(r, bot, r, bot - arm, strokePaint);

            // Center animated ratio badge
            Paint.FontMetrics fm = labelPaint.getFontMetrics();
            float dy = -(fm.ascent + fm.descent) * 0.5f;
            labelPaint.setColor(ColorUtils.blendARGB(darkCard ? 0xFFFFFFFF : 0xFF1A1A1A, cyan, t));
            canvas.drawText(t > 0.45f ? formatWideRatio() : "1.0x", cx, cy + dy, labelPaint);
        }

        private void drawStepMacroPreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cy = h * 0.5f;
            float cx = w * 0.5f;
            float phase = SharedConfig.animationsEnabled() ? ((now % 2200L) / 2200f) : 0.5f;
            float pulse = 0.5f - 0.5f * (float) Math.cos(phase * Math.PI * 2.0);
            int emerald = darkCard ? 0xFF81C784 : 0xFF2E7D32;

            // Expanding focus halo around the macro tulip
            float ringR = AndroidUtilities.lerp(dp(15), dp(20), pulse);
            trackPaint.setColor(ColorUtils.setAlphaComponent(emerald, Math.round(30f + 28f * (1f - pulse))));
            canvas.drawCircle(cx, cy, ringR, trackPaint);

            strokePaint.setStrokeWidth(dpf2(1.5f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(emerald, Math.round(145f + 95f * (1f - pulse))));
            canvas.drawCircle(cx, cy, dp(15.5f), strokePaint);

            // Crisp tulip macro icon inside circle
            drawMacroDrawable(canvas, cx, cy, dp(20), emerald);

            // Side focus bracket ticks showing close-range lock
            float bracketHalfW = dp(38) - dp(5) * pulse;
            float arm = dp(5);
            strokePaint.setStrokeWidth(dpf2(1.4f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(emerald, 170));
            canvas.drawLine(cx - bracketHalfW, cy - dp(8), cx - bracketHalfW, cy + dp(8), strokePaint);
            canvas.drawLine(cx - bracketHalfW, cy - dp(8), cx - bracketHalfW + arm, cy - dp(8), strokePaint);
            canvas.drawLine(cx - bracketHalfW, cy + dp(8), cx - bracketHalfW + arm, cy + dp(8), strokePaint);
            canvas.drawLine(cx + bracketHalfW, cy - dp(8), cx + bracketHalfW, cy + dp(8), strokePaint);
            canvas.drawLine(cx + bracketHalfW, cy - dp(8), cx + bracketHalfW - arm, cy - dp(8), strokePaint);
            canvas.drawLine(cx + bracketHalfW, cy + dp(8), cx + bracketHalfW - arm, cy + dp(8), strokePaint);

            if (capMacroDedicated) {
                Paint.FontMetrics fm = labelPaint.getFontMetrics();
                float dy = -(fm.ascent + fm.descent) * 0.5f;
                labelPaint.setColor(ColorUtils.setAlphaComponent(emerald, 225));
                canvas.drawText("~3 cm", cx + dp(68), cy + dy, labelPaint);
            }
        }

        private void drawMacroDrawable(@NonNull Canvas canvas, float cx, float cy, int sizePx, int tint) {
            if (macroDrawable == null) return;
            if (macroColorFilter == null || lastMacroTint != tint) {
                lastMacroTint = tint;
                macroColorFilter = new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN);
            }
            int half = sizePx / 2;
            macroDrawable.setColorFilter(macroColorFilter);
            macroDrawable.setBounds(Math.round(cx) - half, Math.round(cy) - half, Math.round(cx) + half, Math.round(cy) + half);
            macroDrawable.draw(canvas);
        }

        private void drawStepFlameSliderPreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cy = h * 0.54f;
            float trackLeft = dp(18);
            float trackRight = w - dp(18);
            float trackH = dp(7);
            AndroidUtilities.rectTmp.set(trackLeft, cy - trackH * 0.5f, trackRight, cy + trackH * 0.5f);
            trackPaint.setColor(darkCard ? 0x26FFFFFF : 0x16000000);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, trackH * 0.5f, trackH * 0.5f, trackPaint);

            float wave = SharedConfig.animationsEnabled()
                    ? 0.18f + 0.78f * (0.5f - 0.5f * (float) Math.cos((now % 2400L) / 2400f * Math.PI * 2f))
                    : 0.88f;
            float knobX = trackLeft + (trackRight - trackLeft) * wave;

            if (flamePreviewGradient == null || lastW != w) {
                lastW = w;
                flamePreviewGradient = new LinearGradient(
                        trackLeft, 0f, trackRight, 0f,
                        new int[]{0xFF4FC3F7, 0xFFFFB300, 0xFFFF6D00, 0xFFFF2D16},
                        new float[]{0f, 0.42f, 0.72f, 1f},
                        Shader.TileMode.CLAMP
                );
            }
            fillPaint.setShader(flamePreviewGradient);
            AndroidUtilities.rectTmp.set(trackLeft, cy - trackH * 0.5f, Math.max(trackLeft + trackH, knobX), cy + trackH * 0.5f);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, trackH * 0.5f, trackH * 0.5f, fillPaint);
            fillPaint.setShader(null);

            float glowAlpha = Math.max(0f, (wave - 0.45f) / 0.55f);
            knobPaint.setColor(ColorUtils.setAlphaComponent(0xFFFF6D00, Math.round(75f * glowAlpha)));
            canvas.drawCircle(knobX, cy, dp(12), knobPaint);
            knobPaint.setColor(wave > 0.5f ? 0xFFFFE57F : 0xFFFFFFFF);
            canvas.drawCircle(knobX, cy, dp(6.5f), knobPaint);

            String previewVal = String.format(Locale.US, "%.1fx", 1f + wave * (capFrontCamera ? 3f : 9f));
            labelPaint.setColor(ColorUtils.blendARGB(darkCard ? 0xFFFFFFFF : 0xFF1A1A1A, 0xFFFFCC80, glowAlpha));
            canvas.drawText(wave > 0.94f ? (capFrontCamera ? "4x" : "10x") : previewVal, knobX, cy - dp(12), labelPaint);
        }

        private void drawStepFocusLockPreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cy = h * 0.5f;
            float leftCx = w * 0.23f;
            float midCx = w * 0.46f;
            float rightCx = w * 0.77f;
            float phase = SharedConfig.animationsEnabled() ? ((now % 2600L) / 2600f) : 0.65f;

            // Left: tap focus reticle + mini sun EV slider
            float tapRingT = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(Math.min(1f, phase * 1.6f));
            strokePaint.setStrokeWidth(dpf2(1.5f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(darkCard ? 0xFFFFFFFF : 0xFF1A1A1A, Math.round(190f * (1f - 0.25f * tapRingT))));
            canvas.drawCircle(leftCx, cy, dp(14) - dp(3) * tapRingT, strokePaint);
            knobPaint.setColor(ColorUtils.setAlphaComponent(darkCard ? 0xFFFFFFFF : 0xFF1A1A1A, Math.round(115f * (1f - tapRingT * 0.35f))));
            canvas.drawCircle(leftCx, cy, dp(6.5f) * (1f - tapRingT * 0.35f), knobPaint);

            float sliderX = midCx;
            float halfTrack = dp(14);
            float sunWave = SharedConfig.animationsEnabled()
                    ? (float) Math.sin(phase * Math.PI * 2.0) * 0.85f
                    : 0.6f;
            float sunY = cy - sunWave * halfTrack;
            int sunColor = 0xFFFFCA28;
            strokePaint.setStrokeWidth(dpf2(1.6f));
            strokePaint.setColor(darkCard ? 0x45FFFFFF : 0x2E000000);
            canvas.drawLine(sliderX, cy - halfTrack, sliderX, cy + halfTrack, strokePaint);
            strokePaint.setColor(sunColor);
            canvas.drawLine(sliderX, cy, sliderX, sunY, strokePaint);
            knobPaint.setColor(sunColor);
            canvas.drawCircle(sliderX, sunY, dpf2(2.6f), knobPaint);
            strokePaint.setStrokeWidth(dpf2(1.1f));
            for (int r = 0; r < 8; r++) {
                double a = sunWave * 0.4 + r * (Math.PI / 4.0);
                float c = (float) Math.cos(a);
                float s = (float) Math.sin(a);
                canvas.drawLine(sliderX + c * dpf2(3.8f), sunY + s * dpf2(3.8f), sliderX + c * dpf2(5.5f), sunY + s * dpf2(5.5f), strokePaint);
            }

            // Center arrow dash
            strokePaint.setStrokeWidth(dpf2(1.4f));
            strokePaint.setColor(darkCard ? 0x60FFFFFF : 0x45000000);
            canvas.drawLine(w * 0.56f, cy, w * 0.64f, cy, strokePaint);

            // Right: hold -> AE/AF lock golden ring + lock badge
            float lockT = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(Math.max(0f, Math.min(1f, (phase - 0.2f) / 0.5f)));
            int lockColor = 0xFFFFCA28;
            trackPaint.setColor(ColorUtils.setAlphaComponent(lockColor, Math.round(48f * lockT)));
            canvas.drawCircle(rightCx, cy, dp(17), trackPaint);
            strokePaint.setStrokeWidth(dpf2(1.8f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(lockColor, Math.round(235f * Math.max(0.35f, lockT))));
            canvas.drawCircle(rightCx, cy, dp(14.5f), strokePaint);

            if (lockDrawable != null) {
                if (lockColorFilter == null) {
                    lockColorFilter = new PorterDuffColorFilter(lockColor, PorterDuff.Mode.SRC_IN);
                }
                int s = dp(13);
                lockDrawable.setColorFilter(lockColorFilter);
                lockDrawable.setAlpha(Math.round(255f * Math.max(0.45f, lockT)));
                lockDrawable.setBounds(Math.round(rightCx - s * 0.5f), Math.round(cy - s * 0.5f), Math.round(rightCx + s * 0.5f), Math.round(cy + s * 0.5f));
                lockDrawable.draw(canvas);
            }
        }

        private void drawStepToolsPreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cy = h * 0.5f;
            int count = 4;
            float pillSize = dp(32);
            float gap = dp(10);
            float totalW = count * pillSize + (count - 1) * gap;
            float startX = (w - totalW) * 0.5f;
            int activeIdx = SharedConfig.animationsEnabled() ? (int) ((now / 680L) % count) : 0;
            int accent = getAccentColor();

            for (int i = 0; i < count; i++) {
                float cx = startX + i * (pillSize + gap) + pillSize * 0.5f;
                boolean active = i == activeIdx;
                trackPaint.setColor(active
                        ? ColorUtils.setAlphaComponent(accent, darkCard ? 78 : 44)
                        : (darkCard ? 0x1AFFFFFF : 0x10000000));
                canvas.drawCircle(cx, cy, pillSize * 0.5f, trackPaint);

                int tint = active
                        ? (darkCard ? 0xFFFFFFFF : accent)
                        : (darkCard ? 0x99FFFFFF : 0x80000000);
                if (i == 0 && toolZoomDrawable != null) {
                    drawMiniDrawable(canvas, toolZoomDrawable, cx, cy, dp(18), tint);
                } else if (i == 1 && toolCameraDrawable != null) {
                    drawMiniDrawable(canvas, toolCameraDrawable, cx, cy, dp(18), tint);
                } else if (i == 2 && toolFlashDrawable != null) {
                    drawMiniDrawable(canvas, toolFlashDrawable, cx, cy, dp(18), tint);
                } else {
                    fillPaint.setShader(null);
                    fillPaint.setColor(tint);
                    float barW = dp(3);
                    float barH = dp(11);
                    AndroidUtilities.rectTmp.set(cx - dp(4), cy - barH * 0.5f, cx - dp(4) + barW, cy + barH * 0.5f);
                    canvas.drawRoundRect(AndroidUtilities.rectTmp, barW * 0.5f, barW * 0.5f, fillPaint);
                    AndroidUtilities.rectTmp.set(cx + dp(1), cy - barH * 0.5f, cx + dp(1) + barW, cy + barH * 0.5f);
                    canvas.drawRoundRect(AndroidUtilities.rectTmp, barW * 0.5f, barW * 0.5f, fillPaint);
                }
            }
        }

        private void drawMiniDrawable(
                @NonNull Canvas canvas,
                @NonNull Drawable d,
                float cx,
                float cy,
                int sizePx,
                int tintColor
        ) {
            if (cachedToolFilter == null || lastToolTint != tintColor) {
                lastToolTint = tintColor;
                cachedToolFilter = new PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN);
            }
            d.setColorFilter(cachedToolFilter);
            int half = sizePx / 2;
            d.setBounds(Math.round(cx - half), Math.round(cy - half), Math.round(cx + half), Math.round(cy + half));
            d.draw(canvas);
        }
    }
}
