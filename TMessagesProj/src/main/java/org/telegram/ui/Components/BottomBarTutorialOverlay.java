package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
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
import org.telegram.utils.glass.GlassEngine;

import java.util.HashSet;

/**
 * Spotlight onboarding overlay for the Bottom Bar tab in MirrlyInterfaceSettingsActivity.
 * Features 4 interactive animated steps (compact circle collapse, alignment & hiding,
 * 4-slot quick action replacement, and fallback/long-press shortcuts) inside a Liquid Glass card.
 */
public class BottomBarTutorialOverlay extends FrameLayout implements Theme.Colorable {

    public interface Listener {
        void onTutorialShownSettled();
        void onTutorialDismissed(boolean neverShowAgain);
        boolean resolveAnchorRect(@NonNull RectF outRect);
    }

    private static final int STEP_COUNT = 4;

    private final Theme.ResourcesProvider resourcesProvider;
    private final Listener listener;

    private final GlassCardFrame cardView;
    private final ImageView stepIconView;
    private final TextView titleView;
    private final AnimatedTextView stepCounterView;
    private final TextView bodyView;
    private final StepPreviewStripView visualStripView;
    private final StepDotsView dotsView;
    private final ButtonWithCounterView nextButton;
    private final ImageView closeButton;

    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix gradientMatrix = new Matrix();
    private final RectF anchorRect = new RectF();
    private final RectF spotlightRect = new RectF();

    private final AnimatedFloat showAnim = new AnimatedFloat(this, 0, 290, CubicBezierInterpolator.EASE_OUT_QUINT);

    private BlurredBackgroundDrawable cardGlassDrawable;
    private RadialGradient scrimGradient;
    private float lastAnchorCx = -1f;
    private float lastAnchorCy = -1f;
    private float lastAnchorW = -1f;
    private float lastLayoutSpotTop = -1f;
    private float lastLayoutSpotBottom = -1f;
    private int lastMeasuredW;
    private int lastMeasuredH;

    private boolean isDarkTheme;
    private boolean showing;
    private boolean settledNotified;
    private int currentStep;
    private int previousStep;
    private int insetTopPx;
    private int insetBottomPx;
    private int headerBottomPx;

    public BottomBarTutorialOverlay(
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
        stepIconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        stepIconView.setPadding(dp(6), dp(6), dp(6), dp(6));
        stepIconView.setImageResource(R.drawable.mirrly_tab_bottom_bar);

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
        closeButton.setContentDescription(LocaleController.getString(R.string.MirrlyBottomBarTutorialNever));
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
            if (currentStep < STEP_COUNT - 1) {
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

        updateColors();
        setStep(0, false);
    }

    public void setBlurredBackground(
            @Nullable BlurredBackgroundDrawableViewFactory factory,
            @Nullable BlurredBackgroundColorProvider colorProvider
    ) {
        if (factory == null) {
            cardGlassDrawable = null;
            updateColors();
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
        updateColors();
    }

    public void setInsets(int insetTop, int insetBottom, int headerBottom) {
        if (this.insetTopPx == insetTop && this.insetBottomPx == insetBottom && this.headerBottomPx == headerBottom) {
            return;
        }
        this.insetTopPx = insetTop;
        this.insetBottomPx = insetBottom;
        this.headerBottomPx = headerBottom;
        if (showing) {
            syncCardPosition();
            invalidate();
        }
    }

    public boolean isShowing() {
        return showing;
    }

    public boolean isAnimating() {
        return showAnim.isInProgress() || cardView.isSheenActive();
    }

    public void show() {
        if (showing) {
            return;
        }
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
        if (!showing && getVisibility() != VISIBLE) {
            return;
        }
        showing = false;
        if (animated && SharedConfig.animationsEnabled()) {
            showAnim.set(0f, false);
            invalidate();
        } else {
            showAnim.set(0f, true);
            setVisibility(GONE);
        }
        listener.onTutorialDismissed(neverShowAgain);
    }

    public void resetImmediate() {
        showing = false;
        settledNotified = false;
        showAnim.set(0f, true);
        setVisibility(GONE);
    }

    private void setStep(int step, boolean animated) {
        previousStep = currentStep;
        currentStep = Math.max(0, Math.min(STEP_COUNT - 1, step));
        int direction = currentStep >= previousStep ? 1 : -1;
        if (LocaleController.isRTL) {
            direction = -direction;
        }

        int titleRes;
        int bodyRes;
        int iconRes;
        if (currentStep == 0) {
            titleRes = R.string.MirrlyBottomBarTutorialStep1Title;
            bodyRes = R.string.MirrlyBottomBarTutorialStep1Body;
            iconRes = R.drawable.mirrly_tab_bottom_bar;
        } else if (currentStep == 1) {
            titleRes = R.string.MirrlyBottomBarTutorialStep2Title;
            bodyRes = R.string.MirrlyBottomBarTutorialStep2Body;
            iconRes = R.drawable.iv_align_horiz_middle;
        } else if (currentStep == 2) {
            titleRes = R.string.MirrlyBottomBarTutorialStep3Title;
            bodyRes = R.string.MirrlyBottomBarTutorialStep3Body;
            iconRes = R.drawable.msg_customize;
        } else {
            titleRes = R.string.MirrlyBottomBarTutorialStep4Title;
            bodyRes = R.string.MirrlyBottomBarTutorialStep4Body;
            iconRes = R.drawable.ic_ab_other;
        }

        if (animated && SharedConfig.animationsEnabled()) {
            float slide = dp(14) * direction;
            titleView.animate().cancel();
            bodyView.animate().cancel();
            stepIconView.animate().cancel();

            titleView.setAlpha(0f);
            titleView.setTranslationX(slide);
            titleView.setText(LocaleController.getString(titleRes));
            titleView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(220L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();

            bodyView.setAlpha(0f);
            bodyView.setTranslationX(slide * 0.85f);
            bodyView.setText(LocaleController.getString(bodyRes));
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
            titleView.setAlpha(1f);
            bodyView.setAlpha(1f);
            titleView.setTranslationX(0f);
            bodyView.setTranslationX(0f);
            stepIconView.setScaleX(1f);
            stepIconView.setScaleY(1f);
            titleView.setText(LocaleController.getString(titleRes));
            bodyView.setText(LocaleController.getString(bodyRes));
            stepIconView.setImageResource(iconRes);
        }

        stepCounterView.setText(LocaleController.formatString(
                "MirrlyBottomBarTutorialStepCounter",
                R.string.MirrlyBottomBarTutorialStepCounter,
                currentStep + 1,
                STEP_COUNT
        ), animated);
        stepCounterView.requestLayout();

        nextButton.setText(LocaleController.getString(
                currentStep < STEP_COUNT - 1
                        ? R.string.MirrlyBottomBarTutorialNext
                        : R.string.MirrlyBottomBarTutorialDone
        ), animated);

        dotsView.setCurrentStep(currentStep, animated);
        visualStripView.invalidate();
        applyStepColors();
    }

    private int getStepAccentColor() {
        int baseAccent = getAccentColor();
        if (currentStep == 2) {
            return isDarkTheme ? 0xFFBA8CFF : 0xFF7B4DFF;
        }
        if (currentStep == 3) {
            return isDarkTheme ? 0xFF4CD4A9 : 0xFF149E75;
        }
        return baseAccent;
    }

    private int getAccentColor() {
        return Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
    }

    @Override
    public void updateColors() {
        int surface = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
        isDarkTheme = resourcesProvider != null
                ? resourcesProvider.isDark()
                : AndroidUtilities.computePerceivedBrightness(surface) < 0.5f;
        applyStepColors();
        if (nextButton != null) {
            nextButton.updateColors();
        }
        if (cardGlassDrawable != null) {
            cardGlassDrawable.updateColors();
        }
        cardView.invalidate();
        visualStripView.clearIconCache();
        visualStripView.invalidate();
        invalidate();
    }

    @Override
    public void addColorKeys(HashSet<Integer> colors) {
        colors.add(Theme.key_windowBackgroundWhite);
        colors.add(Theme.key_windowBackgroundWhiteBlackText);
        colors.add(Theme.key_windowBackgroundWhiteGrayText);
        colors.add(Theme.key_windowBackgroundWhiteBlueText4);
        colors.add(Theme.key_featuredStickers_addButton);
        colors.add(Theme.key_dialogBackground);
    }

    private void applyStepColors() {
        int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        int mutedColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
        int bodyColor = ColorUtils.blendARGB(mutedColor, textColor, isDarkTheme ? 0.65f : 0.58f);
        int accent = getStepAccentColor();

        titleView.setTextColor(textColor);
        bodyView.setTextColor(bodyColor);

        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setShape(GradientDrawable.OVAL);
        iconBg.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 54 : 30));
        iconBg.setStroke(dp(1), ColorUtils.setAlphaComponent(accent, isDarkTheme ? 120 : 68));
        stepIconView.setBackground(iconBg);
        stepIconView.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));

        GradientDrawable counterBg = new GradientDrawable();
        counterBg.setShape(GradientDrawable.RECTANGLE);
        counterBg.setCornerRadius(dp(12));
        counterBg.setColor(ColorUtils.setAlphaComponent(textColor, isDarkTheme ? 34 : 18));
        stepCounterView.setBackground(counterBg);
        stepCounterView.setTextColor(ColorUtils.setAlphaComponent(textColor, isDarkTheme ? 235 : 210));

        closeButton.setColorFilter(new PorterDuffColorFilter(ColorUtils.setAlphaComponent(textColor, isDarkTheme ? 205 : 150), PorterDuff.Mode.SRC_IN));
        closeButton.setBackground(Theme.createCircleSelectorDrawable(
                ColorUtils.setAlphaComponent(textColor, isDarkTheme ? 34 : 18),
                0,
                0
        ));

        if (cardGlassDrawable == null) {
            int dialogBg = Theme.getColor(Theme.key_dialogBackground, resourcesProvider);
            GradientDrawable fallback = new GradientDrawable();
            fallback.setShape(GradientDrawable.RECTANGLE);
            fallback.setCornerRadius(dp(20));
            fallback.setColor(ColorUtils.setAlphaComponent(dialogBg, isDarkTheme ? 238 : 246));
            fallback.setStroke(dp(1), ColorUtils.setAlphaComponent(isDarkTheme ? Color.WHITE : Color.BLACK, isDarkTheme ? 44 : 26));
            cardView.setBackground(fallback);
        } else {
            cardGlassDrawable.updateColors();
            cardView.invalidate();
        }
        dotsView.setAccentColor(accent, textColor);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(w, h);
        int maxCardW = Math.min(Math.max(dp(240), w - dp(32)), dp(336));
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
        int h = getMeasuredHeight();
        int cw = cardView.getMeasuredWidth();
        int ch = cardView.getMeasuredHeight();
        if (w <= 0 || h <= 0 || cw <= 0 || ch <= 0) {
            return;
        }

        RectF spot = computeAnchorVisualRect();
        lastLayoutSpotTop = spot.top;
        lastLayoutSpotBottom = spot.bottom;
        int cardLeft = (w - cw) / 2;
        int minTop = Math.max(insetTopPx + dp(12), headerBottomPx + dp(8));
        int maxBottom = Math.max(minTop + ch, h - insetBottomPx - dp(12));

        int belowTop = Math.round(spot.bottom + dp(12));
        int aboveTop = Math.round(spot.top - dp(12) - ch);

        int cardTop;
        if (belowTop + ch <= maxBottom) {
            cardTop = belowTop;
        } else if (aboveTop >= minTop) {
            cardTop = aboveTop;
        } else {
            int spaceBelow = maxBottom - belowTop;
            int spaceAbove = Math.round(spot.top - dp(12)) - minTop;
            if (spaceBelow >= spaceAbove) {
                cardTop = Math.max(minTop, maxBottom - ch);
            } else {
                cardTop = minTop;
            }
        }
        cardView.layout(cardLeft, cardTop, cardLeft + cw, cardTop + ch);
    }

    @NonNull
    private RectF computeAnchorVisualRect() {
        if (listener.resolveAnchorRect(anchorRect) && !anchorRect.isEmpty()) {
            return anchorRect;
        }
        int w = getMeasuredWidth();
        float top = Math.max(insetTopPx + dp(88), headerBottomPx + dp(36));
        anchorRect.set(dp(24), top, Math.max(dp(120), w - dp(24)), top + dp(146));
        return anchorRect;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!showing || getVisibility() != VISIBLE) {
            return false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float x = event.getX();
            float y = event.getY();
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

        if (showing && !settledNotified && progress >= 0.92f) {
            settledNotified = true;
            listener.onTutorialShownSettled();
        }

        if (!showing && progress <= 0.005f) {
            setVisibility(GONE);
            return;
        }

        RectF spot = computeAnchorVisualRect();
        if (Math.abs(spot.top - lastLayoutSpotTop) > 1f || Math.abs(spot.bottom - lastLayoutSpotBottom) > 1f) {
            syncCardPosition();
        }
        ensureSpotlightGradient(spot);

        if (scrimGradient != null) {
            scrimPaint.setShader(scrimGradient);
            scrimPaint.setAlpha(Math.round(255f * progress));
            canvas.drawRect(0, 0, getMeasuredWidth(), getMeasuredHeight(), scrimPaint);
        }

        float haloPad = dp(4);
        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(dpf2(1.5f));
        haloPaint.setColor(ColorUtils.setAlphaComponent(getStepAccentColor(), Math.round(135f * progress)));
        spotlightRect.set(spot.left - haloPad, spot.top - haloPad, spot.right + haloPad, spot.bottom + haloPad);
        float haloRadius = dp(16) + haloPad;
        canvas.drawRoundRect(spotlightRect, haloRadius, haloRadius, haloPaint);

        cardView.setAlpha(progress);
        float cardScale = 0.92f + 0.08f * progress;
        cardView.setScaleX(cardScale);
        cardView.setScaleY(cardScale);
        cardView.setTranslationY(dp(14) * (1f - progress));

        super.dispatchDraw(canvas);
    }

    private void ensureSpotlightGradient(@NonNull RectF spot) {
        int w = getMeasuredWidth();
        int h = getMeasuredHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float cx = spot.centerX();
        float cy = spot.centerY();
        float spotW = Math.max(dp(180), spot.width());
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

        float baseRadius = Math.max(dp(230), spotW * 0.85f);
        scrimGradient = new RadialGradient(
                0f, 0f,
                baseRadius,
                new int[]{0x00000000, 0x1A000000, 0x66000000, 0xA8000000},
                new float[]{0f, 0.36f, 0.70f, 1f},
                Shader.TileMode.CLAMP
        );
        gradientMatrix.reset();
        gradientMatrix.postScale(1.18f, 0.82f);
        gradientMatrix.postTranslate(cx, cy);
        scrimGradient.setLocalMatrix(gradientMatrix);
    }

    /** Glass color adapter keeping frosted translucency with strong text contrast in light & dark themes. */
    private final class FrostedTutorialColorProvider implements BlurredBackgroundColorProvider {
        private final BlurredBackgroundColorProvider base;

        FrostedTutorialColorProvider(@NonNull BlurredBackgroundColorProvider base) {
            this.base = base;
        }

        @Override
        public int getShadowColor() {
            return isDarkTheme ? 0x42000000 : base.getShadowColor();
        }

        @Override
        public int getBackgroundColor() {
            boolean blurEnabled = GlassEngine.getCurrentGlassSettings().isBlurEnabled;
            int baseColor = base.getBackgroundColor();
            if (!blurEnabled) {
                int dialogBg = Theme.getColor(Theme.key_dialogBackground, resourcesProvider);
                return ColorUtils.setAlphaComponent(dialogBg, isDarkTheme ? 240 : 246);
            }
            int alpha = Color.alpha(baseColor);
            int targetAlpha = isDarkTheme
                    ? Math.max(152, Math.min(alpha, 192))
                    : Math.max(188, Math.min(alpha, 218));
            return ColorUtils.setAlphaComponent(baseColor, targetAlpha);
        }

        @Override
        public int getStrokeColorTop() {
            return isDarkTheme ? 0x48FFFFFF : 0xDEFFFFFF;
        }

        @Override
        public int getStrokeColorBottom() {
            return isDarkTheme ? 0x1AFFFFFF : 0x4CFFFFFF;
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

    /** FrameLayout rendering crisp Liquid Glass specular rim highlight and zero-allocation sheen sweep. */
    private final class GlassCardFrame extends FrameLayout {
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final Matrix sheenMatrix = new Matrix();
        private LinearGradient rimShader;
        private LinearGradient sheenShader;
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

        boolean isSheenActive() {
            return sheenProgress < 1f && SharedConfig.animationsEnabled();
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
            if (w <= 0 || h <= 0) {
                return;
            }

            int pad = cardGlassDrawable != null ? dp(7) : 0;
            AndroidUtilities.rectTmp.set(pad, pad, w - pad, h - pad);
            float radius = dp(20);

            if (rimShader == null || lastRimW != w || lastRimH != h || lastRimDark != isDarkTheme) {
                lastRimW = w;
                lastRimH = h;
                lastRimDark = isDarkTheme;
                rimShader = new LinearGradient(
                        AndroidUtilities.rectTmp.left, AndroidUtilities.rectTmp.top,
                        AndroidUtilities.rectTmp.right, AndroidUtilities.rectTmp.bottom,
                        new int[]{
                                isDarkTheme ? 0x56FFFFFF : 0xEBFFFFFF,
                                isDarkTheme ? 0x16FFFFFF : 0x38FFFFFF,
                                isDarkTheme ? 0x2AFFFFFF : 0x70FFFFFF
                        },
                        new float[]{0f, 0.52f, 1f},
                        Shader.TileMode.CLAMP
                );
                rimPaint.setShader(rimShader);
                sheenShader = new LinearGradient(
                        -dp(48), AndroidUtilities.rectTmp.top,
                        dp(48), AndroidUtilities.rectTmp.bottom,
                        new int[]{0x00FFFFFF, isDarkTheme ? 0x22FFFFFF : 0x45FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP
                );
                sheenPaint.setShader(sheenShader);
            }
            AndroidUtilities.rectTmp.inset(dpf2(0.5f), dpf2(0.5f));
            canvas.drawRoundRect(AndroidUtilities.rectTmp, radius - dpf2(0.5f), radius - dpf2(0.5f), rimPaint);

            if (sheenProgress < 1f && SharedConfig.animationsEnabled() && sheenShader != null) {
                long elapsed = SystemClock.uptimeMillis() - sheenStartMs;
                sheenProgress = Math.min(1f, elapsed / 520f);
                float eased = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(sheenProgress);
                float sweepX = AndroidUtilities.lerp(-w * 0.4f, w * 1.4f, eased);
                sheenMatrix.setTranslate(sweepX, 0f);
                sheenShader.setLocalMatrix(sheenMatrix);
                clipPath.rewind();
                clipPath.addRoundRect(AndroidUtilities.rectTmp, radius, radius, Path.Direction.CW);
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

    /** Interactive dot bar with smooth spring sliding indicator capsule across the 4 steps. */
    private final class StepDotsView extends View {
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final AnimatedFloat posAnim = new AnimatedFloat(this, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
        private int targetStep;
        private int accentColor = 0xFF3390EC;
        private int inactiveDotColor = 0x33000000;

        StepDotsView(Context context) {
            super(context);
        }

        void setAccentColor(int accent, int textColor) {
            accentColor = accent;
            inactiveDotColor = ColorUtils.setAlphaComponent(textColor, isDarkTheme ? 72 : 52);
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
                int w = getMeasuredWidth();
                if (w > 0) {
                    float stepW = dp(16);
                    float totalW = (STEP_COUNT - 1) * stepW + dp(16);
                    float startX = (w - totalW) * 0.5f;
                    int hit = Math.max(0, Math.min(STEP_COUNT - 1, Math.round((event.getX() - startX - dp(8)) / stepW)));
                    if (LocaleController.isRTL) {
                        hit = STEP_COUNT - 1 - hit;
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
            if (w <= 0 || h <= 0) {
                return;
            }

            float animPos = posAnim.set(targetStep);
            float cy = h * 0.5f;
            float stepGap = dp(14);
            float inactiveR = dp(3);
            float spanW = (STEP_COUNT - 1) * stepGap;
            float startX = (w - spanW) * 0.5f;

            dotPaint.setColor(inactiveDotColor);
            for (int i = 0; i < STEP_COUNT; i++) {
                int visualIndex = LocaleController.isRTL ? (STEP_COUNT - 1 - i) : i;
                float x = startX + visualIndex * stepGap;
                canvas.drawCircle(x, cy, inactiveR, dotPaint);
            }

            float visualPos = LocaleController.isRTL ? (STEP_COUNT - 1 - animPos) : animPos;
            float pillCx = startX + visualPos * stepGap;
            float pillHalfW = dp(8);
            float pillHalfH = dp(3.2f);
            AndroidUtilities.rectTmp.set(pillCx - pillHalfW, cy - pillHalfH, pillCx + pillHalfW, cy + pillHalfH);
            dotPaint.setColor(accentColor);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, pillHalfH, pillHalfH, dotPaint);
        }
    }

    /** 120 FPS zero-allocation interactive preview strip visualizing all 4 bottom-bar features. */
    private final class StepPreviewStripView extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint activeSlotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pillTmp = new RectF();
        private final RectF slotTmp = new RectF();

        private Drawable chatsDrawable;
        private Drawable contactsDrawable;
        private Drawable settingsDrawable;
        private Drawable profileDrawable;
        private Drawable notesDrawable;
        private Drawable interfaceDrawable;

        StepPreviewStripView(Context context) {
            super(context);
            labelPaint.setTypeface(AndroidUtilities.bold());
            labelPaint.setTextSize(dp(9.5f));
            labelPaint.setTextAlign(Paint.Align.CENTER);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            ensureDrawables();
        }

        private void ensureDrawables() {
            Context ctx = getContext();
            if (chatsDrawable == null) chatsDrawable = mutateDrawable(ctx, R.drawable.mirrly_settings_chats);
            if (contactsDrawable == null) contactsDrawable = mutateDrawable(ctx, R.drawable.msg_contacts);
            if (settingsDrawable == null) settingsDrawable = mutateDrawable(ctx, R.drawable.msg_settings);
            if (profileDrawable == null) profileDrawable = mutateDrawable(ctx, R.drawable.msg_openprofile);
            if (notesDrawable == null) notesDrawable = mutateDrawable(ctx, R.drawable.outline_profile_edit_24);
            if (interfaceDrawable == null) interfaceDrawable = mutateDrawable(ctx, R.drawable.mirrly_settings_interface);
        }

        @Nullable
        private static Drawable mutateDrawable(Context ctx, int resId) {
            Drawable raw = ContextCompat.getDrawable(ctx, resId);
            return raw != null ? raw.mutate() : null;
        }

        void clearIconCache() {
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getMeasuredWidth();
            int h = getMeasuredHeight();
            if (w <= 0 || h <= 0) {
                return;
            }

            long now = SystemClock.uptimeMillis();
            boolean animate = showing
                    && SharedConfig.animationsEnabled()
                    && isAttachedToWindow()
                    && getWindowVisibility() == VISIBLE;

            if (currentStep == 0) {
                drawStepCircleCollapsePreview(canvas, w, h, now);
            } else if (currentStep == 1) {
                drawStepAlignmentPreview(canvas, w, h, now);
            } else if (currentStep == 2) {
                drawStepSlotsAndActionsPreview(canvas, w, h, now);
            } else {
                drawStepFallbacksAndHoldPreview(canvas, w, h, now);
            }

            if (animate) {
                postInvalidateOnAnimation();
            }
        }

        private void drawStepCircleCollapsePreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cycle = SharedConfig.animationsEnabled() ? ((now % 3400L) / 3400f) : 0.3f;
            // Hold expanded -> collapse -> hold circle -> tap pulse -> expand
            float collapseT;
            float tapRingT = 0f;
            if (cycle < 0.28f) {
                collapseT = 0f;
            } else if (cycle < 0.46f) {
                collapseT = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation((cycle - 0.28f) / 0.18f);
            } else if (cycle < 0.74f) {
                collapseT = 1f;
                if (cycle > 0.64f) {
                    tapRingT = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation((cycle - 0.64f) / 0.10f);
                }
            } else if (cycle < 0.92f) {
                collapseT = 1f - CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation((cycle - 0.74f) / 0.18f);
            } else {
                collapseT = 0f;
            }

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float pillH = dp(34);
            float pillW = AndroidUtilities.lerp(dp(124), pillH, collapseT);
            int accent = getStepAccentColor();
            int fg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);

            if (tapRingT > 0.01f && tapRingT < 0.99f) {
                strokePaint.setStrokeWidth(dpf2(1.4f));
                strokePaint.setColor(ColorUtils.setAlphaComponent(accent, Math.round(180f * (1f - tapRingT))));
                canvas.drawCircle(cx, cy, pillH * 0.5f + dp(9) * tapRingT, strokePaint);
            }

            pillTmp.set(cx - pillW * 0.5f, cy - pillH * 0.5f, cx + pillW * 0.5f, cy + pillH * 0.5f);
            trackPaint.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 38 : 24));
            canvas.drawRoundRect(pillTmp, pillH * 0.5f, pillH * 0.5f, trackPaint);
            strokePaint.setStrokeWidth(dpf2(1f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 105 : 75));
            canvas.drawRoundRect(pillTmp, pillH * 0.5f, pillH * 0.5f, strokePaint);

            float expandedAlpha = Math.max(0f, 1f - collapseT * 2f);
            float collapsedAlpha = Math.max(0f, (collapseT - 0.5f) * 2f);

            if (expandedAlpha > 0.02f) {
                float leftCx = pillTmp.left + dp(32);
                float rightCx = pillTmp.right - dp(32);
                slotTmp.set(leftCx - dp(24), cy - dp(12), leftCx + dp(24), cy + dp(12));
                activeSlotPaint.setColor(ColorUtils.setAlphaComponent(accent, Math.round((isDarkTheme ? 68 : 40) * expandedAlpha)));
                canvas.drawRoundRect(slotTmp, dp(12), dp(12), activeSlotPaint);

                drawMiniDrawable(canvas, chatsDrawable, leftCx, cy, dp(17), accent, expandedAlpha);
                drawMiniDrawable(canvas, settingsDrawable, rightCx, cy, dp(17), ColorUtils.setAlphaComponent(fg, 190), expandedAlpha);
            }

            if (collapsedAlpha > 0.02f) {
                drawMiniDrawable(canvas, chatsDrawable, cx, cy, dp(17), accent, collapsedAlpha);
                float bx = cx + dp(9.5f);
                float by = cy - dp(8.5f);
                badgePaint.setColor(ColorUtils.setAlphaComponent(accent, Math.round(255f * collapsedAlpha)));
                canvas.drawCircle(bx, by, dp(6.2f), badgePaint);
                labelPaint.setColor(ColorUtils.setAlphaComponent(Color.WHITE, Math.round(255f * collapsedAlpha)));
                canvas.drawText("3", bx, by + dp(3.1f), labelPaint);
            }
        }

        private void drawStepAlignmentPreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cy = h * 0.5f;
            float trackLeft = dp(16);
            float trackRight = w - dp(16);
            float trackH = dp(34);
            int accent = getStepAccentColor();
            int fg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);

            pillTmp.set(trackLeft, cy - trackH * 0.5f, trackRight, cy + trackH * 0.5f);
            trackPaint.setColor(ColorUtils.setAlphaComponent(fg, isDarkTheme ? 22 : 12));
            canvas.drawRoundRect(pillTmp, trackH * 0.5f, trackH * 0.5f, trackPaint);

            float pillW = Math.min(dp(84), (trackRight - trackLeft) * 0.36f);
            float pillH = dp(26);
            float minLeft = trackLeft + dp(4);
            float midLeft = (trackLeft + trackRight - pillW) * 0.5f;
            float maxLeft = trackRight - dp(4) - pillW;

            float cycle = SharedConfig.animationsEnabled() ? ((now % 3600L) / 3600f) : 0.5f;
            float posFraction;
            if (cycle < 0.22f) {
                posFraction = 0f;
            } else if (cycle < 0.38f) {
                posFraction = 0.5f * CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation((cycle - 0.22f) / 0.16f);
            } else if (cycle < 0.58f) {
                posFraction = 0.5f;
            } else if (cycle < 0.74f) {
                posFraction = 0.5f + 0.5f * CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation((cycle - 0.58f) / 0.16f);
            } else if (cycle < 0.88f) {
                posFraction = 1f;
            } else {
                posFraction = 1f - CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation((cycle - 0.88f) / 0.12f);
            }

            // Alignment position markers along the track
            fillPaint.setColor(ColorUtils.setAlphaComponent(fg, isDarkTheme ? 48 : 34));
            canvas.drawCircle(minLeft + pillW * 0.5f, cy, dp(2.4f), fillPaint);
            canvas.drawCircle(midLeft + pillW * 0.5f, cy, dp(2.4f), fillPaint);
            canvas.drawCircle(maxLeft + pillW * 0.5f, cy, dp(2.4f), fillPaint);

            float pillLeft = AndroidUtilities.lerp(minLeft, maxLeft, posFraction);
            slotTmp.set(pillLeft, cy - pillH * 0.5f, pillLeft + pillW, cy + pillH * 0.5f);
            fillPaint.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 56 : 36));
            canvas.drawRoundRect(slotTmp, pillH * 0.5f, pillH * 0.5f, fillPaint);
            strokePaint.setStrokeWidth(dpf2(1f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 120 : 85));
            canvas.drawRoundRect(slotTmp, pillH * 0.5f, pillH * 0.5f, strokePaint);

            drawMiniDrawable(canvas, chatsDrawable, slotTmp.left + pillW * 0.33f, cy, dp(15), accent, 1f);
            drawMiniDrawable(canvas, settingsDrawable, slotTmp.left + pillW * 0.67f, cy, dp(15), accent, 1f);
        }

        private void drawStepSlotsAndActionsPreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cy = h * 0.5f;
            float pillW = Math.min(dp(236), w - dp(24));
            float pillH = dp(34);
            float left = (w - pillW) * 0.5f;
            int accent = getStepAccentColor();
            int fg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);

            pillTmp.set(left, cy - pillH * 0.5f, left + pillW, cy + pillH * 0.5f);
            trackPaint.setColor(ColorUtils.setAlphaComponent(fg, isDarkTheme ? 24 : 14));
            canvas.drawRoundRect(pillTmp, pillH * 0.5f, pillH * 0.5f, trackPaint);

            // Cycle slot 2 across: 0=Default Settings, 1=Hidden (dimmed dashed), 2=Custom Notes Quick Action
            int phase = SharedConfig.animationsEnabled() ? (int) ((now / 1100L) % 3) : 2;
            float slotW = (pillW - dp(8)) / 4f;
            boolean rtl = LocaleController.isRTL;

            for (int i = 0; i < 4; i++) {
                int visualIdx = rtl ? (3 - i) : i;
                float sLeft = left + dp(4) + visualIdx * slotW;
                float sCx = sLeft + slotW * 0.5f;

                if (i == 0) {
                    slotTmp.set(sLeft + dp(2), cy - dp(13), sLeft + slotW - dp(2), cy + dp(13));
                    activeSlotPaint.setColor(ColorUtils.setAlphaComponent(getAccentColor(), isDarkTheme ? 54 : 30));
                    canvas.drawRoundRect(slotTmp, dp(13), dp(13), activeSlotPaint);
                    drawMiniDrawable(canvas, chatsDrawable, sCx, cy, dp(16), getAccentColor(), 1f);
                } else if (i == 1) {
                    drawMiniDrawable(canvas, contactsDrawable, sCx, cy, dp(16), ColorUtils.setAlphaComponent(fg, 180), 1f);
                } else if (i == 2) {
                    slotTmp.set(sLeft + dp(2), cy - dp(13), sLeft + slotW - dp(2), cy + dp(13));
                    if (phase == 0) {
                        strokePaint.setStrokeWidth(dpf2(1f));
                        strokePaint.setColor(ColorUtils.setAlphaComponent(fg, isDarkTheme ? 70 : 48));
                        canvas.drawRoundRect(slotTmp, dp(13), dp(13), strokePaint);
                        drawMiniDrawable(canvas, settingsDrawable, sCx, cy, dp(16), fg, 1f);
                    } else if (phase == 1) {
                        strokePaint.setStrokeWidth(dpf2(1f));
                        strokePaint.setColor(ColorUtils.setAlphaComponent(fg, isDarkTheme ? 52 : 34));
                        canvas.drawRoundRect(slotTmp, dp(13), dp(13), strokePaint);
                        drawMiniDrawable(canvas, settingsDrawable, sCx, cy, dp(16), fg, 0.25f);
                    } else {
                        activeSlotPaint.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 72 : 42));
                        canvas.drawRoundRect(slotTmp, dp(13), dp(13), activeSlotPaint);
                        strokePaint.setStrokeWidth(dpf2(1f));
                        strokePaint.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 160 : 120));
                        canvas.drawRoundRect(slotTmp, dp(13), dp(13), strokePaint);
                        drawMiniDrawable(canvas, notesDrawable, sCx, cy, dp(16), accent, 1f);
                    }
                } else {
                    drawMiniDrawable(canvas, profileDrawable, sCx, cy, dp(16), ColorUtils.setAlphaComponent(fg, 180), 1f);
                }
            }
        }

        private void drawStepFallbacksAndHoldPreview(@NonNull Canvas canvas, int w, int h, long now) {
            float cy = h * 0.5f;
            float leftCx = w * 0.28f;
            float rightCx = w * 0.72f;
            int accent = getStepAccentColor();
            int fg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            float phase = SharedConfig.animationsEnabled() ? ((now % 2600L) / 2600f) : 0.6f;

            // Left: top-right fallback chips (⋮ + Settings + Profile)
            float chipW = dp(64);
            float chipH = dp(26);
            pillTmp.set(leftCx - chipW * 0.5f, cy - chipH * 0.5f, leftCx + chipW * 0.5f, cy + chipH * 0.5f);
            trackPaint.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 44 : 26));
            canvas.drawRoundRect(pillTmp, chipH * 0.5f, chipH * 0.5f, trackPaint);

            // Three vertical dots (⋮) + fallback icons
            fillPaint.setColor(accent);
            float dotX = leftCx - dp(18);
            for (int d = -1; d <= 1; d++) {
                canvas.drawCircle(dotX, cy + d * dp(4.2f), dp(1.5f), fillPaint);
            }
            drawMiniDrawable(canvas, settingsDrawable, leftCx + dp(1), cy, dp(14), accent, 1f);
            drawMiniDrawable(canvas, profileDrawable, leftCx + dp(18), cy, dp(14), accent, 1f);

            // Center separator line
            strokePaint.setStrokeWidth(dpf2(1.4f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(fg, isDarkTheme ? 70 : 44));
            canvas.drawLine(w * 0.45f, cy, w * 0.55f, cy, strokePaint);

            // Right: long-press ripple on custom button -> quick interface editor
            float holdT = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(Math.min(1f, phase * 1.35f));
            strokePaint.setStrokeWidth(dpf2(1.5f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(accent, Math.round(170f * (1f - holdT * 0.7f))));
            canvas.drawCircle(rightCx, cy, dp(12) + dp(8) * holdT, strokePaint);

            trackPaint.setColor(ColorUtils.setAlphaComponent(accent, isDarkTheme ? 56 : 32));
            canvas.drawCircle(rightCx, cy, dp(14), trackPaint);
            drawMiniDrawable(canvas, interfaceDrawable, rightCx, cy, dp(16), accent, 1f);
        }

        private void drawMiniDrawable(
                @NonNull Canvas canvas,
                @Nullable Drawable d,
                float cx,
                float cy,
                int sizePx,
                int tintColor,
                float alpha
        ) {
            if (d == null || alpha <= 0.01f) {
                return;
            }
            d.setColorFilter(new PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN));
            d.setAlpha(Math.round(255f * alpha));
            int half = sizePx / 2;
            d.setBounds(Math.round(cx - half), Math.round(cy - half), Math.round(cx + half), Math.round(cy + half));
            d.draw(canvas);
        }
    }
}
