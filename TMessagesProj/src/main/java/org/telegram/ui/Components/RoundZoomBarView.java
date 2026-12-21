package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Interactive zoom capsule for round video recording:
 * - Compact mode: discrete native Telegram zoom chips (up to native max) plus a '+' button.
 * - Hold-and-swipe mode: morphs into an animated 1x..10x slider whose gradient warms up
 *   into amber/crimson flame hues when crossing beyond Telegram's native zoom ceiling.
 * - Supports Liquid Glass refraction via {@link BlurredBackgroundDrawable}.
 */
public class RoundZoomBarView extends View {

    public static final float EXTENDED_MAX_RATIO = 10f;
    private static final long HOLD_EXPAND_DELAY_MS = 140L;
    private static final float[] GUIDE_RATIOS = {1f, 1.5f, 2f, 3f, 4f, 6f, 8f, 10f};

    public interface Delegate {
        void onZoomRatioSelected(float targetRatio, boolean animated);
        void onZoomInteractionChanged(boolean dragging);
        default void onMacroToggled(boolean enabled) {}
    }

    private static final class ChipItem {
        final float ratio;
        final boolean isPlus;
        final boolean isMacro;
        String label;
        float left;
        float right;
        float width;

        ChipItem(float ratio, boolean isPlus, boolean isMacro, String label) {
            this.ratio = ratio;
            this.isPlus = isPlus;
            this.isMacro = isMacro;
            this.label = label;
        }
    }

    private final ArrayList<ChipItem> chips = new ArrayList<>();
    private final Delegate delegate;
    private final int touchSlop;

    private final RectF pillRect = new RectF();
    private final RectF chipSelectRect = new RectF();
    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();
    private final RectF badgeRect = new RectF();
    private final Path pillClipPath = new Path();
    private final Matrix flameMatrix = new Matrix();

    private final Paint fallbackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fallbackStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chipHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chipWarmStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint flameRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glassRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint plusStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint chipTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint badgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private Drawable macroDrawable;
    private PorterDuffColorFilter macroColorFilter;
    private int lastMacroFilterColor;

    private final AnimatedFloat expandAnim = new AnimatedFloat(this, 0, 260, CubicBezierInterpolator.EASE_OUT_QUINT);
    private final AnimatedFloat activeChipCenterAnim = new AnimatedFloat(this, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
    private final AnimatedFloat activeChipWidthAnim = new AnimatedFloat(this, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
    private final AnimatedFloat pressScaleAnim = new AnimatedFloat(this, 0, 140, CubicBezierInterpolator.EASE_OUT_QUINT);

    private BlurredBackgroundDrawable pillGlassDrawable;
    private BlurredBackgroundDrawable badgeGlassDrawable;
    private float lastPillGlassRadius = -1f;
    private float lastBadgeGlassRadius = -1f;
    private LinearGradient trackGradient;
    private float lastGradientHeat = -1f;
    private float lastGradientWide = -1f;
    private float lastGradientWidth = -1f;
    private boolean lastGradientDark;
    private LinearGradient pillRimGradient;
    private float lastRimLeft = -1f;
    private float lastRimRight = -1f;
    private boolean lastRimDark;

    private boolean darkTheme = true;
    private boolean interactiveEnabled = true;
    private boolean frontCamera;
    private boolean macroSupported;
    private boolean macroActive;
    private float minRatio = 1f;
    private float nativeMaxRatio = 1f;
    private float maxRatio = EXTENDED_MAX_RATIO;
    private float currentRatio = 1f;
    private float compactWidth;

    private boolean sliderExpanded;
    private boolean touchDownOnPill;
    private boolean draggingSlider;
    private boolean holdingPending;
    private float downX;
    private float downY;
    private float dragStartTrackProgress;
    private int downChipIndex = -1;
    private int lastHapticBucket = -1;
    private boolean lastHapticAboveNative;
    private boolean lastHapticUltraWide;
    private long lastHapticTimeMs;
    private ValueAnimator zoomAnimator;

    private final Runnable holdExpandRunnable = () -> {
        if (!touchDownOnPill || !interactiveEnabled) {
            return;
        }
        holdingPending = false;
        enterSliderMode();
    };

    public RoundZoomBarView(Context context, @NonNull Delegate delegate) {
        super(context);
        this.delegate = delegate;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setWillNotDraw(false);
        setContentDescription(LocaleController.getString(R.string.MirrlyRoundZoomPlusDesc));

        fallbackStrokePaint.setStyle(Paint.Style.STROKE);
        fallbackStrokePaint.setStrokeWidth(dpf2(1f));

        chipWarmStrokePaint.setStyle(Paint.Style.STROKE);
        chipWarmStrokePaint.setStrokeWidth(dpf2(1f));

        flameRimPaint.setStyle(Paint.Style.STROKE);
        flameRimPaint.setStrokeWidth(dpf2(1.4f));

        glassRimPaint.setStyle(Paint.Style.STROKE);
        glassRimPaint.setStrokeWidth(dpf2(0.95f));

        plusStrokePaint.setStyle(Paint.Style.STROKE);
        plusStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        plusStrokePaint.setStrokeWidth(dpf2(1.8f));

        Drawable d = ContextCompat.getDrawable(context, R.drawable.mirrly_camera_macro);
        if (d != null) {
            macroDrawable = d.mutate();
        }

        chipTextPaint.setTypeface(AndroidUtilities.bold());
        chipTextPaint.setTextSize(dp(12));
        chipTextPaint.setTextAlign(Paint.Align.CENTER);

        badgeTextPaint.setTypeface(AndroidUtilities.bold());
        badgeTextPaint.setTextSize(dp(12.5f));
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);

        rebuildChips(1f, 1f);
    }

    public void setBlurredBackground(
            @Nullable BlurredBackgroundDrawableViewFactory factory,
            @Nullable BlurredBackgroundColorProvider colorProvider
    ) {
        if (factory == null) {
            pillGlassDrawable = null;
            badgeGlassDrawable = null;
            invalidate();
            return;
        }
        pillGlassDrawable = factory.create(this, colorProvider);
        pillGlassDrawable.setLiquidGlassEffectAllowed(true);
        pillGlassDrawable.setPadding(dp(6));
        pillGlassDrawable.setRadius(dp(22));
        pillGlassDrawable.setCallback(this);
        lastPillGlassRadius = dp(22);

        badgeGlassDrawable = factory.create(this, colorProvider);
        badgeGlassDrawable.setLiquidGlassEffectAllowed(true);
        badgeGlassDrawable.setPadding(dp(6));
        badgeGlassDrawable.setRadius(dp(13));
        badgeGlassDrawable.setCallback(this);
        lastBadgeGlassRadius = dp(13);
        invalidate();
    }

    public void setDarkTheme(boolean darkTheme) {
        if (this.darkTheme == darkTheme) return;
        this.darkTheme = darkTheme;
        lastGradientHeat = -1f;
        lastGradientWide = -1f;
        lastRimLeft = -1f;
        invalidate();
    }

    public void setInteractiveEnabled(boolean enabled) {
        if (this.interactiveEnabled == enabled) return;
        this.interactiveEnabled = enabled;
        if (!enabled) {
            cancelPendingTouch();
        }
        invalidate();
    }

    public void setCapabilities(float nativeMaxZoom) {
        setCapabilities(1f, nativeMaxZoom, EXTENDED_MAX_RATIO, false);
    }

    public void setCapabilities(float minZoom, float nativeMaxZoom) {
        setCapabilities(minZoom, nativeMaxZoom, EXTENDED_MAX_RATIO, false);
    }

    public void setCapabilities(
            float minZoom,
            float nativeMaxZoom,
            float maxZoom,
            boolean isFrontCamera
    ) {
        setCapabilities(minZoom, nativeMaxZoom, maxZoom, isFrontCamera, macroSupported);
    }

    public void setCapabilities(
            float minZoom,
            float nativeMaxZoom,
            float maxZoom,
            boolean isFrontCamera,
            boolean isMacroSupported
    ) {
        boolean resolvedMacro = !isFrontCamera && isMacroSupported;
        float clampedMax = Math.max(2f, Math.min(EXTENDED_MAX_RATIO, maxZoom));
        float clampedMin = isFrontCamera
                ? (minZoom <= 0.85f ? Math.max(0.4f, minZoom) : 1f)
                : Math.max(0.4f, Math.min(1f, minZoom));
        if (clampedMin > 0.98f) {
            clampedMin = 1f;
        }
        float clampedNative = isFrontCamera
                ? Math.max(1f, Math.min(2f, nativeMaxZoom))
                : Math.max(1f, Math.min(4f, nativeMaxZoom));
        if (Math.abs(clampedMin - minRatio) < 0.01f
                && Math.abs(clampedNative - nativeMaxRatio) < 0.01f
                && Math.abs(clampedMax - maxRatio) < 0.01f
                && this.frontCamera == isFrontCamera
                && this.macroSupported == resolvedMacro
                && !chips.isEmpty()) {
            return;
        }
        minRatio = clampedMin;
        nativeMaxRatio = clampedNative;
        maxRatio = clampedMax;
        frontCamera = isFrontCamera;
        macroSupported = resolvedMacro;
        if (!macroSupported) {
            macroActive = false;
        }
        float minAllowed = Math.min(1f, minRatio);
        if (currentRatio < minAllowed) {
            currentRatio = minAllowed;
        } else if (currentRatio > maxRatio) {
            currentRatio = maxRatio;
        }
        lastGradientHeat = -1f;
        rebuildChips(minRatio, nativeMaxRatio);
        invalidate();
    }

    public void setMacroActive(boolean active) {
        boolean resolved = macroSupported && active;
        if (this.macroActive == resolved) {
            return;
        }
        this.macroActive = resolved;
        invalidate();
    }

    public boolean isFrontCamera() {
        return frontCamera;
    }

    public float getMaximumZoomRatio() {
        return maxRatio;
    }

    public boolean hasUltraWide() {
        return minRatio < 0.98f;
    }

    public boolean hasMacroSupported() {
        return !frontCamera && macroSupported;
    }

    public boolean isMacroActive() {
        return macroActive;
    }

    public float getMinimumZoomRatio() {
        return minRatio;
    }

    public void setZoomRatio(float ratio, boolean animated) {
        float clamped = Math.max(Math.min(1f, minRatio), Math.min(maxRatio, ratio));
        if (animated) {
            animateToRatio(clamped);
            return;
        }
        if (zoomAnimator != null) {
            zoomAnimator.cancel();
            zoomAnimator = null;
        }
        applyZoomInternal(clamped, false);
    }

    public float getCurrentRatio() {
        return currentRatio;
    }

    public boolean isSliderExpanded() {
        return sliderExpanded || expandAnim.get() > 0.02f;
    }

    public float getVisualPillTopInView() {
        float expand = expandAnim.get();
        float h = AndroidUtilities.lerp(dp(44), dp(48), expand);
        return getMeasuredHeight() - dp(7) - h;
    }

    public void getVisualPillRect(@NonNull RectF outRect) {
        float expand = expandAnim.get();
        float width = AndroidUtilities.lerp(compactWidth, getExpandedWidth(), expand);
        float height = AndroidUtilities.lerp(dp(44), dp(48), expand);
        float cx = getMeasuredWidth() * 0.5f;
        float bottom = getMeasuredHeight() - dp(7);
        outRect.set(cx - width * 0.5f, bottom - height, cx + width * 0.5f, bottom);
    }

    public void collapseImmediate() {
        cancelPendingTouch();
        sliderExpanded = false;
        expandAnim.set(0f, true);
        pressScaleAnim.set(0f, true);
        invalidate();
    }

    @Override
    protected boolean verifyDrawable(@NonNull Drawable who) {
        return super.verifyDrawable(who) || who == pillGlassDrawable || who == badgeGlassDrawable;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(holdExpandRunnable);
        if (zoomAnimator != null) {
            zoomAnimator.cancel();
            zoomAnimator = null;
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int availableWidth = MeasureSpec.getSize(widthMeasureSpec);
        int width = Math.max(dp(180), Math.min(availableWidth, dp(312)));
        int height = dp(92);
        setMeasuredDimension(width, height);
    }

    private void rebuildChips(float minZoom, float nativeMax) {
        chips.clear();
        if (minZoom < 0.98f) {
            chips.add(new ChipItem(minZoom, false, false, formatUltraWideLabel(minZoom)));
        }
        chips.add(new ChipItem(1f, false, false, formatRatioLabel(1f)));
        if (frontCamera) {
            // Single front sensor: keep zoom presets compact (optional wide, 1x, 2x, + up to 4x).
            if (maxRatio >= 1.95f) {
                chips.add(new ChipItem(2f, false, false, formatRatioLabel(2f)));
            }
            chips.add(new ChipItem(maxRatio, true, false, "+"));
            updateChipGeometry();
            return;
        }
        if (nativeMax >= 1.45f) {
            float r = Math.min(1.5f, nativeMax);
            chips.add(new ChipItem(r, false, false, formatRatioLabel(r)));
        }
        if (nativeMax >= 1.95f) {
            float r = Math.min(2f, nativeMax);
            chips.add(new ChipItem(r, false, false, formatRatioLabel(r)));
        }
        if (nativeMax >= 2.95f) {
            float r = Math.min(3f, nativeMax);
            chips.add(new ChipItem(r, false, false, formatRatioLabel(r)));
        }
        if (nativeMax >= 3.85f) {
            float r = Math.min(4f, nativeMax);
            chips.add(new ChipItem(r, false, false, formatRatioLabel(r)));
        }
        boolean hasAboveOne = false;
        for (int i = 0; i < chips.size(); i++) {
            ChipItem c = chips.get(i);
            if (!c.isPlus && !c.isMacro && c.ratio >= 1.15f) {
                hasAboveOne = true;
                break;
            }
        }
        if (!hasAboveOne && nativeMax >= 1.2f) {
            float r = (float) (Math.floor(nativeMax * 10.0) / 10.0);
            chips.add(new ChipItem(r, false, false, formatRatioLabel(r)));
        }
        chips.add(new ChipItem(maxRatio, true, false, "+"));
        if (macroSupported) {
            chips.add(new ChipItem(1f, false, true, ""));
        }
        updateChipGeometry();
    }

    private void updateChipGeometry() {
        boolean extendedActive = isExtendedZoomActive();
        int count = chips.size();
        float standardW = count >= 8 ? dp(29) : (count >= 7 ? dp(30) : (count >= 6 ? dp(33) : dp(36)));
        float plusW = extendedActive ? dp(44) : dp(33);
        float macroW = dp(33);
        float innerPad = dp(5);
        float total = innerPad * 2f;
        for (int i = 0; i < count; i++) {
            ChipItem chip = chips.get(i);
            if (chip.isMacro) {
                chip.width = macroW;
            } else if (chip.isPlus) {
                chip.label = extendedActive ? formatExtendedLabel(currentRatio) : "+";
                chip.width = plusW;
            } else if (chip.ratio < 0.98f) {
                chip.width = Math.max(standardW, dp(34));
            } else {
                chip.width = standardW;
            }
            chip.left = total;
            chip.right = total + chip.width;
            total += chip.width;
        }
        compactWidth = total;
    }

    private float getExpandedWidth() {
        int measuredW = getMeasuredWidth();
        if (measuredW <= 0) {
            return dp(268);
        }
        return Math.max(compactWidth, Math.min(measuredW - dp(16), dp(272)));
    }

    private float getChipCeilingForPlus() {
        return frontCamera ? Math.max(nativeMaxRatio, 2f) : nativeMaxRatio;
    }

    private boolean isExtendedZoomActive() {
        return currentRatio > getChipCeilingForPlus() + 0.08f;
    }

    private int findSelectedChipIndex() {
        if (chips.isEmpty()) return -1;
        if (macroActive) {
            for (int i = 0; i < chips.size(); i++) {
                if (chips.get(i).isMacro) return i;
            }
        }
        if (isExtendedZoomActive()) {
            for (int i = chips.size() - 1; i >= 0; i--) {
                if (chips.get(i).isPlus) return i;
            }
        }
        int bestIdx = -1;
        float bestDiff = Float.MAX_VALUE;
        for (int i = 0; i < chips.size(); i++) {
            ChipItem chip = chips.get(i);
            if (chip.isPlus || chip.isMacro) continue;
            float diff = Math.abs(chip.ratio - currentRatio);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIdx = i;
            }
        }
        return bestIdx >= 0 && bestDiff <= 0.16f ? bestIdx : -1;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!interactiveEnabled || getAlpha() < 0.05f || getVisibility() != VISIBLE) {
            return false;
        }
        int action = event.getActionMasked();
        float x = event.getX();
        float y = event.getY();

        if (action == MotionEvent.ACTION_DOWN) {
            getVisualPillRect(pillRect);
            if (x < pillRect.left - dp(6) || x > pillRect.right + dp(6)
                    || y < pillRect.top - dp(10) || y > pillRect.bottom + dp(10)) {
                return false;
            }
            if (zoomAnimator != null) {
                zoomAnimator.cancel();
                zoomAnimator = null;
            }
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            touchDownOnPill = true;
            draggingSlider = false;
            holdingPending = true;
            downX = x;
            downY = y;
            downChipIndex = hitTestChip(x - pillRect.left);
            dragStartTrackProgress = ratioToTrackProgress(currentRatio);
            pressScaleAnim.set(1f, false);
            lastHapticBucket = computeRatioBucket(currentRatio);
            lastHapticAboveNative = currentRatio > nativeMaxRatio + 0.05f;
            lastHapticUltraWide = currentRatio < 0.98f;
            removeCallbacks(holdExpandRunnable);
            postDelayed(holdExpandRunnable, HOLD_EXPAND_DELAY_MS);
            return true;
        }

        if (!touchDownOnPill) {
            return false;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            float dx = x - downX;
            if (!draggingSlider && Math.abs(dx) > touchSlop * 0.7f) {
                removeCallbacks(holdExpandRunnable);
                holdingPending = false;
                enterSliderMode();
            }
            if (draggingSlider) {
                float dragSpan = Math.max(dp(150), getExpandedWidth() - dp(44));
                float deltaProgress = dx / dragSpan;
                float targetProgress = clamp01(dragStartTrackProgress + deltaProgress);
                float targetRatio = trackProgressToRatio(targetProgress);
                applyZoomInternal(targetRatio, true);
                triggerDragHaptics(targetRatio);
                invalidate();
            }
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            removeCallbacks(holdExpandRunnable);
            boolean wasDragging = draggingSlider;
            boolean wasPendingTap = holdingPending && action == MotionEvent.ACTION_UP;
            int chipIdx = downChipIndex;
            cancelPendingTouch();

            if (wasDragging) {
                sliderExpanded = false;
                expandAnim.set(0f, false);
                delegate.onZoomInteractionChanged(false);
            } else if (wasPendingTap && chipIdx >= 0 && chipIdx < chips.size()) {
                onChipTapped(chips.get(chipIdx));
            } else if (sliderExpanded) {
                sliderExpanded = false;
                expandAnim.set(0f, false);
                delegate.onZoomInteractionChanged(false);
            }
            invalidate();
            return true;
        }

        return true;
    }

    private void enterSliderMode() {
        if (draggingSlider) return;
        draggingSlider = true;
        sliderExpanded = true;
        dragStartTrackProgress = ratioToTrackProgress(currentRatio);
        expandAnim.set(1f, false);
        AndroidUtilities.vibrateCursor(this);
        delegate.onZoomInteractionChanged(true);
        invalidate();
    }

    private void cancelPendingTouch() {
        removeCallbacks(holdExpandRunnable);
        touchDownOnPill = false;
        holdingPending = false;
        draggingSlider = false;
        downChipIndex = -1;
        pressScaleAnim.set(0f, false);
    }

    private int hitTestChip(float localX) {
        if (chips.isEmpty()) return -1;
        for (int i = 0; i < chips.size(); i++) {
            ChipItem chip = chips.get(i);
            if (localX >= chip.left && localX <= chip.right) {
                return i;
            }
        }
        return localX < chips.get(0).left ? 0 : chips.size() - 1;
    }

    private void onChipTapped(@NonNull ChipItem chip) {
        if (chip.isMacro) {
            boolean nextMacro = !macroActive;
            macroActive = nextMacro;
            AndroidUtilities.vibrateCursor(this);
            delegate.onMacroToggled(nextMacro);
            invalidate();
            return;
        }
        if (macroActive) {
            macroActive = false;
            delegate.onMacroToggled(false);
        }
        float target;
        if (chip.isPlus) {
            if (frontCamera) {
                if (currentRatio < 1.85f) {
                    target = Math.min(2f, maxRatio);
                } else if (currentRatio < maxRatio - 0.35f) {
                    target = maxRatio;
                } else {
                    target = 1f;
                }
            } else {
                float firstExtended = nativeMaxRatio < 1.85f
                        ? 2f
                        : Math.min(maxRatio, Math.max(nativeMaxRatio + 2f, 6f));
                if (currentRatio < firstExtended - 0.35f) {
                    target = firstExtended;
                } else if (nativeMaxRatio < 1.85f && currentRatio < Math.min(5.65f, maxRatio - 0.35f)) {
                    target = Math.min(6f, maxRatio);
                } else if (currentRatio < maxRatio - 0.35f) {
                    target = maxRatio;
                } else {
                    target = nativeMaxRatio < 1.85f ? 1f : Math.max(1f, nativeMaxRatio);
                }
            }
        } else {
            target = chip.ratio;
        }
        AndroidUtilities.vibrateCursor(this);
        animateToRatio(target);
    }

    private void animateToRatio(float targetRatio) {
        float minAllowed = Math.min(1f, minRatio);
        float clamped = Math.max(minAllowed, Math.min(maxRatio, targetRatio));
        if (zoomAnimator != null) {
            zoomAnimator.cancel();
            zoomAnimator = null;
        }
        float start = currentRatio;
        if (Math.abs(clamped - start) < 0.005f) {
            applyZoomInternal(clamped, true);
            return;
        }
        zoomAnimator = ValueAnimator.ofFloat(start, clamped);
        zoomAnimator.setDuration(230L);
        zoomAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        zoomAnimator.addUpdateListener(animation -> {
            float value = (float) animation.getAnimatedValue();
            applyZoomInternal(value, true);
        });
        zoomAnimator.start();
    }

    private void applyZoomInternal(float ratio, boolean notifyDelegate) {
        float minAllowed = Math.min(1f, minRatio);
        float clamped = Math.max(minAllowed, Math.min(maxRatio, ratio));
        boolean wasExtended = isExtendedZoomActive();
        currentRatio = clamped;
        boolean nowExtended = isExtendedZoomActive();
        if (wasExtended != nowExtended || nowExtended) {
            updateChipGeometry();
        }
        if (notifyDelegate) {
            delegate.onZoomRatioSelected(clamped, false);
        }
        invalidate();
    }

    private void triggerDragHaptics(float ratio) {
        long now = SystemClock.uptimeMillis();
        if (now - lastHapticTimeMs < 35L) {
            return;
        }
        boolean aboveNative = ratio > nativeMaxRatio + 0.05f;
        boolean ultraWide = ratio < 0.98f;
        int bucket = computeRatioBucket(ratio, maxRatio);
        float minAllowed = Math.min(1f, minRatio);
        boolean atEdge = ratio <= minAllowed + 0.01f || ratio >= maxRatio - 0.02f;
        if ((minRatio < 0.98f && ultraWide != lastHapticUltraWide)
                || (nativeMaxRatio > 1.05f && aboveNative != lastHapticAboveNative)
                || bucket != lastHapticBucket
                || (atEdge && bucket != lastHapticBucket)) {
            lastHapticUltraWide = ultraWide;
            lastHapticAboveNative = aboveNative;
            lastHapticBucket = bucket;
            lastHapticTimeMs = now;
            AndroidUtilities.vibrateCursor(this);
        }
    }

    private static int computeRatioBucket(float ratio) {
        return computeRatioBucket(ratio, EXTENDED_MAX_RATIO);
    }

    private static int computeRatioBucket(float ratio, float ceiling) {
        if (ratio < 0.98f) return -Math.round(ratio * 10f);
        if (ratio < 1.03f) return 10;
        if (ratio > ceiling - 0.05f) return 100;
        return Math.round(ratio);
    }

    private float computeUltraWideProgress(float ratio) {
        if (minRatio >= 0.98f || ratio >= 0.99f) {
            return 0f;
        }
        float span = Math.max(0.05f, 1f - minRatio);
        return clamp01((1f - ratio) / span);
    }

    private float computeHeatProgress(float ratio) {
        float threshold = nativeMaxRatio <= 1.05f ? 1.05f : nativeMaxRatio;
        if (ratio <= threshold || maxRatio <= threshold + 0.05f) {
            return 0f;
        }
        return clamp01((ratio - threshold) / (maxRatio - threshold));
    }

    private float ratioToTrackProgress(float ratio) {
        float minAllowed = Math.max(0.35f, Math.min(1f, minRatio));
        float clamped = Math.max(minAllowed, Math.min(maxRatio, ratio));
        double denom = Math.log10(maxRatio / minAllowed);
        if (denom <= 0.0) return 0f;
        return clamp01((float) (Math.log10(clamped / minAllowed) / denom));
    }

    private float trackProgressToRatio(float progress) {
        float minAllowed = Math.max(0.35f, Math.min(1f, minRatio));
        float clamped = clamp01(progress);
        return (float) (minAllowed * Math.pow(maxRatio / minAllowed, clamped));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        float expand = expandAnim.set(sliderExpanded ? 1f : 0f);
        float press = pressScaleAnim.set(touchDownOnPill ? 1f : 0f);
        float scale = 1f - 0.025f * press * (1f - expand);
        float wide = computeUltraWideProgress(currentRatio);
        float heat = computeHeatProgress(currentRatio);

        updateChipGeometry();

        float pillW = AndroidUtilities.lerp(compactWidth, getExpandedWidth(), expand);
        float pillH = AndroidUtilities.lerp(dp(44), dp(48), expand);
        float cx = getMeasuredWidth() * 0.5f;
        float bottom = getMeasuredHeight() - dp(7);
        pillRect.set(cx - pillW * 0.5f, bottom - pillH, cx + pillW * 0.5f, bottom);
        float radius = pillH * 0.5f;

        canvas.save();
        canvas.scale(scale, scale, pillRect.centerX(), pillRect.centerY());

        drawCapsuleBackground(canvas, pillGlassDrawable, pillRect, radius, true);

        if (heat > 0.01f) {
            drawFlameRim(canvas, pillRect, radius, heat, expand);
        }

        pillClipPath.rewind();
        pillClipPath.addRoundRect(pillRect, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(pillClipPath);

        float chipsAlpha = clamp01(1f - expand * 2.2f);
        if (chipsAlpha > 0.01f) {
            drawCompactChips(canvas, chipsAlpha, wide, heat);
        }

        float sliderAlpha = clamp01((expand - 0.12f) / 0.88f);
        if (sliderAlpha > 0.01f) {
            drawExpandedSlider(canvas, sliderAlpha, wide, heat);
        }

        canvas.restore();
        canvas.restore();

        if (expand > 0.02f) {
            drawFloatingBadge(canvas, expand, wide, heat);
        }

        if ((heat > 0.01f || wide > 0.01f) && expand > 0.01f && SharedConfig.animationsEnabled() && isAttachedToWindow()) {
            postInvalidateOnAnimation();
        }
    }

    private void drawCapsuleBackground(
            @NonNull Canvas canvas,
            @Nullable BlurredBackgroundDrawable glass,
            @NonNull RectF rect,
            float radius,
            boolean withSpecularRim
    ) {
        if (glass != null) {
            int pad = dp(6);
            int l = Math.round(rect.left - pad);
            int t = Math.round(rect.top - pad);
            int r = Math.round(rect.right + pad);
            int b = Math.round(rect.bottom + pad);
            boolean isPill = glass == pillGlassDrawable;
            float prevRadius = isPill ? lastPillGlassRadius : lastBadgeGlassRadius;
            if (Math.abs(prevRadius - radius) > 0.25f) {
                glass.setRadius(radius);
                if (isPill) lastPillGlassRadius = radius;
                else lastBadgeGlassRadius = radius;
            }
            android.graphics.Rect cur = glass.getBounds();
            if (cur.left != l || cur.top != t || cur.right != r || cur.bottom != b) {
                glass.setBounds(l, t, r, b);
            }
            glass.draw(canvas);
        } else {
            fallbackBgPaint.setColor(darkTheme ? 0x8F101318 : 0xD9FFFFFF);
            fallbackStrokePaint.setColor(darkTheme ? 0x2EFFFFFF : 0x1F000000);
            canvas.drawRoundRect(rect, radius, radius, fallbackBgPaint);
            canvas.drawRoundRect(rect, radius, radius, fallbackStrokePaint);
        }
        if (withSpecularRim) {
            ensureRimGradient(rect);
            AndroidUtilities.rectTmp.set(rect);
            AndroidUtilities.rectTmp.inset(dpf2(0.55f), dpf2(0.55f));
            float rInset = Math.max(0f, radius - dpf2(0.55f));
            glassRimPaint.setShader(pillRimGradient);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, rInset, rInset, glassRimPaint);
        }
    }

    private void ensureRimGradient(@NonNull RectF rect) {
        if (pillRimGradient != null
                && Math.abs(lastRimLeft - rect.left) < 1f
                && Math.abs(lastRimRight - rect.right) < 1f
                && lastRimDark == darkTheme) {
            return;
        }
        lastRimLeft = rect.left;
        lastRimRight = rect.right;
        lastRimDark = darkTheme;
        int topC = darkTheme ? 0x54FFFFFF : 0xCCFFFFFF;
        int midC = darkTheme ? 0x18FFFFFF : 0x44FFFFFF;
        int botC = darkTheme ? 0x26FFFFFF : 0x66FFFFFF;
        pillRimGradient = new LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                new int[]{topC, midC, botC},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        );
    }

    private void drawFlameRim(
            @NonNull Canvas canvas,
            @NonNull RectF rect,
            float radius,
            float heat,
            float expand
    ) {
        int rimColor = ColorUtils.blendARGB(0xFFFFB300, 0xFFFF3D00, heat);
        float intensity = 0.45f + 0.55f * expand;
        flameRimPaint.setColor(ColorUtils.setAlphaComponent(rimColor, Math.round(165f * heat * intensity)));
        AndroidUtilities.rectTmp.set(rect);
        AndroidUtilities.rectTmp.inset(dpf2(0.7f), dpf2(0.7f));
        canvas.drawRoundRect(AndroidUtilities.rectTmp, Math.max(0f, radius - dpf2(0.7f)), Math.max(0f, radius - dpf2(0.7f)), flameRimPaint);
    }

    private void drawCompactChips(@NonNull Canvas canvas, float alpha, float wide, float heat) {
        int selectedIdx = findSelectedChipIndex();
        if (selectedIdx >= 0 && selectedIdx < chips.size()) {
            ChipItem sel = chips.get(selectedIdx);
            float targetCx = pillRect.left + (sel.left + sel.right) * 0.5f;
            float targetW = sel.width - dp(4);
            float cx = activeChipCenterAnim.set(targetCx);
            float w = activeChipWidthAnim.set(targetW);
            float h = dp(34);
            chipSelectRect.set(cx - w * 0.5f, pillRect.centerY() - h * 0.5f, cx + w * 0.5f, pillRect.centerY() + h * 0.5f);

            int baseSelectedBg = darkTheme ? 0x38FFFFFF : 0x1C000000;
            int warmBg = ColorUtils.blendARGB(0x55FF9800, 0x70FF3D00, heat);
            int wideBg = darkTheme ? 0x454DD0E1 : 0x300288D1;
            int fillBg;
            if (sel.isMacro && macroActive) {
                int macroBg = darkTheme ? 0x4566BB6A : 0x2E2E7D32;
                fillBg = ColorUtils.blendARGB(baseSelectedBg, macroBg, 0.85f);
            } else if (sel.isPlus && heat > 0.01f) {
                fillBg = ColorUtils.blendARGB(baseSelectedBg, warmBg, Math.min(1f, 0.45f + heat * 0.55f));
            } else if (!sel.isPlus && sel.ratio < 0.98f && wide > 0.01f) {
                fillBg = ColorUtils.blendARGB(baseSelectedBg, wideBg, Math.min(1f, 0.55f + wide * 0.45f));
            } else {
                fillBg = baseSelectedBg;
            }
            chipHighlightPaint.setColor(ColorUtils.setAlphaComponent(fillBg, Math.round(Color.alpha(fillBg) * alpha)));
            canvas.drawRoundRect(chipSelectRect, dp(17), dp(17), chipHighlightPaint);

            if (sel.isMacro && macroActive) {
                int strokeColor = darkTheme ? 0xFF81C784 : 0xFF2E7D32;
                chipWarmStrokePaint.setColor(ColorUtils.setAlphaComponent(strokeColor, Math.round(165f * alpha)));
                canvas.drawRoundRect(chipSelectRect, dp(17), dp(17), chipWarmStrokePaint);
            } else if (sel.isPlus && heat > 0.01f) {
                int strokeColor = ColorUtils.blendARGB(0xFFFFB300, 0xFFFF5722, heat);
                chipWarmStrokePaint.setColor(ColorUtils.setAlphaComponent(strokeColor, Math.round(180f * alpha)));
                canvas.drawRoundRect(chipSelectRect, dp(17), dp(17), chipWarmStrokePaint);
            } else if (!sel.isPlus && sel.ratio < 0.98f && wide > 0.01f) {
                int strokeColor = darkTheme ? 0xFF80DEEA : 0xFF0288D1;
                chipWarmStrokePaint.setColor(ColorUtils.setAlphaComponent(strokeColor, Math.round(155f * alpha)));
                canvas.drawRoundRect(chipSelectRect, dp(17), dp(17), chipWarmStrokePaint);
            }
        }

        int activeTextColor = darkTheme ? 0xFFFFFFFF : 0xFF1A1A1A;
        int inactiveTextColor = darkTheme ? 0xB8FFFFFF : 0x8F000000;
        Paint.FontMetrics fm = chipTextPaint.getFontMetrics();
        float textCenterOffset = -(fm.ascent + fm.descent) * 0.5f;

        for (int i = 0; i < chips.size(); i++) {
            ChipItem chip = chips.get(i);
            float chipCx = pillRect.left + (chip.left + chip.right) * 0.5f;
            float chipCy = pillRect.centerY();
            boolean isSelected = i == selectedIdx;
            int textColor = isSelected ? activeTextColor : inactiveTextColor;
            if (chip.isPlus && isSelected && heat > 0.01f && darkTheme) {
                textColor = ColorUtils.blendARGB(0xFFFFFFFF, 0xFFFFE0B2, heat);
            } else if (chip.isPlus && isSelected && heat > 0.01f) {
                textColor = ColorUtils.blendARGB(0xFF1A1A1A, 0xFFB71C1C, heat);
            } else if (!chip.isPlus && chip.ratio < 0.98f && isSelected && wide > 0.01f) {
                textColor = darkTheme
                        ? ColorUtils.blendARGB(0xFFFFFFFF, 0xFFB2EBF2, wide * 0.7f)
                        : ColorUtils.blendARGB(0xFF1A1A1A, 0xFF01579B, wide * 0.7f);
            }
            int finalColor = ColorUtils.setAlphaComponent(textColor, Math.round(Color.alpha(textColor) * alpha));

            if (chip.isMacro) {
                int macroColor = isSelected && macroActive
                        ? (darkTheme ? 0xFFA5D6A7 : 0xFF1B5E20)
                        : textColor;
                int finalMacroColor = ColorUtils.setAlphaComponent(macroColor, Math.round(Color.alpha(macroColor) * alpha));
                drawMacroPetalIcon(canvas, chipCx, chipCy, finalMacroColor);
            } else if (chip.isPlus && !isExtendedZoomActive()) {
                plusStrokePaint.setColor(finalColor);
                float arm = dp(4.5f);
                canvas.drawLine(chipCx - arm, chipCy, chipCx + arm, chipCy, plusStrokePaint);
                canvas.drawLine(chipCx, chipCy - arm, chipCx, chipCy + arm, plusStrokePaint);
            } else {
                chipTextPaint.setColor(finalColor);
                canvas.drawText(chip.label, chipCx, chipCy + textCenterOffset, chipTextPaint);
            }
        }
    }

    private void drawMacroPetalIcon(@NonNull Canvas canvas, float cx, float cy, int color) {
        if (macroDrawable == null) {
            return;
        }
        if (macroColorFilter == null || lastMacroFilterColor != color) {
            lastMacroFilterColor = color;
            macroColorFilter = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
        int half = Math.round(dp(18) * 0.5f);
        macroDrawable.setColorFilter(macroColorFilter);
        macroDrawable.setBounds(Math.round(cx) - half, Math.round(cy) - half, Math.round(cx) + half, Math.round(cy) + half);
        macroDrawable.draw(canvas);
    }

    private void drawExpandedSlider(@NonNull Canvas canvas, float alpha, float wide, float heat) {
        float trackLeft = pillRect.left + dp(18);
        float trackRight = pillRect.right - dp(18);
        float trackWidth = Math.max(dp(40), trackRight - trackLeft);
        float trackY = pillRect.centerY();
        float trackH = dp(6);

        trackRect.set(trackLeft, trackY - trackH * 0.5f, trackRight, trackY + trackH * 0.5f);
        trackBgPaint.setColor(ColorUtils.setAlphaComponent(darkTheme ? 0x2EFFFFFF : 0x1F000000, Math.round((darkTheme ? 46 : 31) * alpha)));
        canvas.drawRoundRect(trackRect, trackH * 0.5f, trackH * 0.5f, trackBgPaint);

        float t = ratioToTrackProgress(currentRatio);
        float knobX = trackLeft + trackWidth * t;

        ensureTrackGradient(trackLeft, trackRight, wide, heat);
        if ((heat > 0.01f || wide > 0.01f) && SharedConfig.animationsEnabled()) {
            float phase = (SystemClock.uptimeMillis() % 1800L) / 1800f;
            flameMatrix.setTranslate(phase * trackWidth * 0.5f, 0f);
            trackGradient.setLocalMatrix(flameMatrix);
        } else {
            flameMatrix.reset();
            trackGradient.setLocalMatrix(flameMatrix);
        }

        fillRect.set(trackLeft, trackRect.top, Math.max(trackLeft + trackH, knobX), trackRect.bottom);
        trackFillPaint.setShader(trackGradient);
        trackFillPaint.setAlpha(Math.round(255f * alpha));
        canvas.drawRoundRect(fillRect, trackH * 0.5f, trackH * 0.5f, trackFillPaint);

        if (minRatio < 0.98f) {
            tickPaint.setColor(ColorUtils.setAlphaComponent(darkTheme ? 0xFF4DD0E1 : 0xFF0288D1, Math.round(205f * alpha)));
            canvas.drawCircle(trackLeft, trackY, dpf2(1.8f), tickPaint);
        }

        // Guide ticks & native Telegram ceiling indicator
        for (float guide : GUIDE_RATIOS) {
            if (guide > maxRatio) continue;
            float gx = trackLeft + trackWidth * ratioToTrackProgress(guide);
            boolean isNativeEdge = nativeMaxRatio > 1.05f && Math.abs(guide - nativeMaxRatio) < 0.15f;
            if (isNativeEdge) {
                tickPaint.setColor(ColorUtils.setAlphaComponent(0xFFFFB300, Math.round(215f * alpha)));
                canvas.drawRoundRect(gx - dp(1), trackY - dp(6), gx + dp(1), trackY + dp(6), dp(1), dp(1), tickPaint);
            } else {
                tickPaint.setColor(ColorUtils.setAlphaComponent(darkTheme ? 0x70FFFFFF : 0x45000000, Math.round((darkTheme ? 112 : 69) * alpha)));
                canvas.drawCircle(gx, trackY, dpf2(1.4f), tickPaint);
            }
        }
        if (nativeMaxRatio > 1.05f && nativeMaxRatio < maxRatio - 0.1f && Math.abs(nativeMaxRatio - Math.round(nativeMaxRatio)) >= 0.15f) {
            float nx = trackLeft + trackWidth * ratioToTrackProgress(nativeMaxRatio);
            tickPaint.setColor(ColorUtils.setAlphaComponent(0xFFFFB300, Math.round(215f * alpha)));
            canvas.drawRoundRect(nx - dp(1), trackY - dp(6), nx + dp(1), trackY + dp(6), dp(1), dp(1), tickPaint);
        }

        // Knob & luminous halo
        float haloRadius = dp(11 + 4 * heat + 2 * wide);
        int haloColor;
        if (heat > 0.01f) {
            haloColor = ColorUtils.blendARGB(0x45FFB300, 0x65FF3D00, heat);
        } else if (wide > 0.01f) {
            haloColor = darkTheme ? 0x484DD0E1 : 0x300288D1;
        } else {
            haloColor = darkTheme ? 0x26FFFFFF : 0x1F1A73E8;
        }
        knobShadowPaint.setColor(ColorUtils.setAlphaComponent(haloColor, Math.round(Color.alpha(haloColor) * alpha)));
        canvas.drawCircle(knobX, trackY, haloRadius, knobShadowPaint);

        int knobColor;
        if (heat > 0.01f) {
            knobColor = ColorUtils.blendARGB(0xFFFFFFFF, 0xFFFFE57F, heat * 0.45f);
        } else if (wide > 0.01f) {
            knobColor = ColorUtils.blendARGB(darkTheme ? 0xFFFFFFFF : 0xFF1A73E8, 0xFF80DEEA, wide * 0.65f);
        } else {
            knobColor = darkTheme ? 0xFFFFFFFF : 0xFF1A73E8;
        }
        knobPaint.setColor(ColorUtils.setAlphaComponent(knobColor, Math.round(255f * alpha)));
        canvas.drawCircle(knobX, trackY, dp(7.5f), knobPaint);
    }

    private void drawFloatingBadge(@NonNull Canvas canvas, float expand, float wide, float heat) {
        float trackLeft = pillRect.left + dp(18);
        float trackRight = pillRect.right - dp(18);
        float knobX = trackLeft + Math.max(dp(40), trackRight - trackLeft) * ratioToTrackProgress(currentRatio);

        float badgeW = dp(52);
        float badgeH = dp(26);
        float cx = Math.max(badgeW * 0.5f + dp(6), Math.min(getMeasuredWidth() - badgeW * 0.5f - dp(6), knobX));
        float bottom = pillRect.top - dp(8);
        badgeRect.set(cx - badgeW * 0.5f, bottom - badgeH, cx + badgeW * 0.5f, bottom);

        int prevAlpha = Math.round(255f * expand);
        if (badgeGlassDrawable != null) {
            badgeGlassDrawable.setAlpha(prevAlpha);
        }
        drawCapsuleBackground(canvas, badgeGlassDrawable, badgeRect, badgeH * 0.5f, false);
        if (badgeGlassDrawable != null) {
            badgeGlassDrawable.setAlpha(255);
        }

        if (heat > 0.01f) {
            int flameFill = ColorUtils.blendARGB(0x42FF9800, 0x66FF3D00, heat);
            chipHighlightPaint.setColor(ColorUtils.setAlphaComponent(flameFill, Math.round(Color.alpha(flameFill) * expand)));
            canvas.drawRoundRect(badgeRect, badgeH * 0.5f, badgeH * 0.5f, chipHighlightPaint);

            int rimColor = ColorUtils.blendARGB(0xFFFFB300, 0xFFFF3D00, heat);
            chipWarmStrokePaint.setColor(ColorUtils.setAlphaComponent(rimColor, Math.round(200f * heat * expand)));
            canvas.drawRoundRect(badgeRect, badgeH * 0.5f, badgeH * 0.5f, chipWarmStrokePaint);
        } else if (wide > 0.01f) {
            int wideFill = darkTheme ? 0x3D4DD0E1 : 0x260288D1;
            chipHighlightPaint.setColor(ColorUtils.setAlphaComponent(wideFill, Math.round(Color.alpha(wideFill) * expand)));
            canvas.drawRoundRect(badgeRect, badgeH * 0.5f, badgeH * 0.5f, chipHighlightPaint);

            int wideRim = darkTheme ? 0xFF80DEEA : 0xFF0288D1;
            chipWarmStrokePaint.setColor(ColorUtils.setAlphaComponent(wideRim, Math.round(170f * wide * expand)));
            canvas.drawRoundRect(badgeRect, badgeH * 0.5f, badgeH * 0.5f, chipWarmStrokePaint);
        }

        String label = formatExtendedLabel(currentRatio);
        int textColor;
        if (heat > 0.01f) {
            textColor = darkTheme ? ColorUtils.blendARGB(0xFFFFFFFF, 0xFFFFE0B2, heat) : ColorUtils.blendARGB(0xFF1A1A1A, 0xFFB71C1C, heat);
        } else if (wide > 0.01f) {
            textColor = darkTheme ? ColorUtils.blendARGB(0xFFFFFFFF, 0xFFB2EBF2, wide * 0.7f) : ColorUtils.blendARGB(0xFF1A1A1A, 0xFF01579B, wide * 0.7f);
        } else {
            textColor = darkTheme ? 0xFFFFFFFF : 0xFF1A1A1A;
        }
        badgeTextPaint.setColor(ColorUtils.setAlphaComponent(textColor, prevAlpha));
        Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
        float textY = badgeRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(label, badgeRect.centerX(), textY, badgeTextPaint);
    }

    private void ensureTrackGradient(float left, float right, float wide, float heat) {
        float width = Math.max(1f, right - left);
        if (trackGradient != null
                && Math.abs(lastGradientHeat - heat) < 0.02f
                && Math.abs(lastGradientWide - wide) < 0.02f
                && Math.abs(lastGradientWidth - width) < 2f
                && lastGradientDark == darkTheme) {
            return;
        }
        lastGradientHeat = heat;
        lastGradientWide = wide;
        lastGradientWidth = width;
        lastGradientDark = darkTheme;

        int coolA = darkTheme ? 0xFF5FB4FF : 0xFF42A5F5;
        int coolB = darkTheme ? 0xFFEAF6FF : 0xFF1A73E8;
        int wideA = darkTheme ? 0xFF26C6DA : 0xFF0097A7;
        int wideB = darkTheme ? 0xFFB2EBF2 : 0xFF4DD0E1;
        int base0 = wide > 0.01f ? ColorUtils.blendARGB(coolA, wideA, wide) : coolA;
        int base1 = wide > 0.01f ? ColorUtils.blendARGB(coolB, wideB, wide) : coolB;

        int c0 = ColorUtils.blendARGB(base0, 0xFFFFB300, heat);
        int c1 = ColorUtils.blendARGB(base1, 0xFFFF6D00, heat);
        int c2 = ColorUtils.blendARGB(base1, 0xFFFF2D16, heat);
        int c3 = ColorUtils.blendARGB(base0, 0xFFFF9E2C, heat);

        trackGradient = new LinearGradient(
                left, 0f,
                left + width * 1.5f, 0f,
                new int[]{c0, c1, c2, c3},
                new float[]{0f, 0.42f, 0.78f, 1f},
                Shader.TileMode.MIRROR
        );
    }

    private static String formatUltraWideLabel(float ratio) {
        float rounded = Math.round(ratio * 10f) / 10f;
        return String.format(Locale.US, "%.1fx", rounded);
    }

    private static String formatRatioLabel(float ratio) {
        if (ratio < 0.98f) {
            return formatUltraWideLabel(ratio);
        }
        if (Math.abs(ratio - Math.round(ratio)) < 0.05f) {
            return Math.round(ratio) + "x";
        }
        return String.format(Locale.US, "%.1fx", ratio);
    }

    private static String formatExtendedLabel(float ratio) {
        if (ratio < 0.98f) {
            return formatUltraWideLabel(ratio);
        }
        if (ratio >= 9.95f) {
            return "10x";
        }
        if (Math.abs(ratio - Math.round(ratio)) < 0.04f) {
            return Math.round(ratio) + "x";
        }
        return String.format(Locale.US, "%.1fx", ratio);
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
