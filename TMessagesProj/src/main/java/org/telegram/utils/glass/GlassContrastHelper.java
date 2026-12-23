package org.telegram.utils.glass;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.math.MathUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.mirrly.GlassContrastConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatActionCell;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.ChatBackgroundDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.utils.glass.source.GlassSource;
import org.telegram.utils.glass.source.GlassSourceBitmap;
import org.telegram.utils.glass.source.GlassSourceColor;
import org.telegram.utils.glass.source.GlassSourceWrapped;

import java.lang.ref.WeakReference;

/**
 * Zero-allocation zoned and per-column luminance estimator, WCAG 2.1 multi-layer contrast solver,
 * hysteresis controller, and horizontal adaptive gradient generator for Liquid Glass overlays.
 */
public final class GlassContrastHelper {

    public static final int ADAPTIVE_DARK_TEXT = 0xFF0E1218;
    public static final int ADAPTIVE_DARK_SUBTITLE = 0xDE0E1218;
    public static final int ADAPTIVE_DARK_HINT = 0xB00E1218;
    public static final int ADAPTIVE_LIGHT_TEXT = 0xFFFFFFFF;
    public static final int ADAPTIVE_LIGHT_SUBTITLE = 0xEBFFFFFF;
    public static final int ADAPTIVE_LIGHT_HINT = 0xC4FFFFFF;

    // Equal-contrast WCAG 2.1 crossover between #FFFFFF (L=1.0) and #0E1218 (L=0.0046) is L ≈ 0.179.
    private static final float WCAG_CROSSOVER = 0.179f;
    private static final float WCAG_HYST_LOW = 0.148f;
    private static final float WCAG_HYST_HIGH = 0.214f;

    private static final float[] SRGB_TO_LINEAR_LUT = new float[256];

    private static final int COLOR_FILTER_CACHE_CAP = 32;
    private static final int[] FILTER_CACHE_COLORS = new int[COLOR_FILTER_CACHE_CAP];
    private static final PorterDuffColorFilter[] FILTER_CACHE_OBJS = new PorterDuffColorFilter[COLOR_FILTER_CACHE_CAP];
    private static final long[] FILTER_CACHE_TICKS = new long[COLOR_FILTER_CACHE_CAP];
    private static long filterCacheTick;

    static {
        for (int i = 0; i < 256; i++) {
            final float c = i / 255f;
            SRGB_TO_LINEAR_LUT[i] = c <= 0.04045f
                    ? (c / 12.92f)
                    : (float) Math.pow((c + 0.055) / 1.055, 2.4);
        }
    }

    /**
     * Reusable container populated by {@link #computeHorizontalAdaptiveBand} with zero draw-loop allocations.
     */
    public static final class HorizontalAdaptiveBand {
        public static final int SAMPLE_COUNT = 5;
        public final float[] positions = new float[SAMPLE_COUNT];
        public final int[] colors = new int[SAMPLE_COUNT];
        public final float[] columnEffSrgb = new float[SAMPLE_COUNT];
        public boolean initialized;
        public boolean useGradient;
        public int solidColor;
        public float haloStrength;
        public float avgInvertFactor;
        public int gradientWidth;
        public float avgUnderLuma;
        public float avgWcagLuma;
        public float minWcagLuma;
        public float maxWcagLuma;
        public float minContrastRatio;

        public HorizontalAdaptiveBand() {
            for (int i = 0; i < SAMPLE_COUNT; i++) {
                positions[i] = i / (float) (SAMPLE_COUNT - 1);
            }
        }

        public void reset() {
            initialized = false;
            useGradient = false;
            solidColor = 0;
            haloStrength = 0f;
            avgInvertFactor = 0f;
            gradientWidth = 0;
            avgUnderLuma = 0f;
            avgWcagLuma = 0f;
            minWcagLuma = 0f;
            maxWcagLuma = 0f;
            minContrastRatio = 21f;
        }
    }

    @NonNull
    public static PorterDuffColorFilter getCachedSrcInFilter(int color) {
        synchronized (FILTER_CACHE_COLORS) {
            int emptyIdx = -1;
            int oldestIdx = 0;
            long oldestTick = Long.MAX_VALUE;
            for (int i = 0; i < COLOR_FILTER_CACHE_CAP; i++) {
                PorterDuffColorFilter obj = FILTER_CACHE_OBJS[i];
                if (obj != null && FILTER_CACHE_COLORS[i] == color) {
                    FILTER_CACHE_TICKS[i] = ++filterCacheTick;
                    return obj;
                }
                if (obj == null && emptyIdx < 0) {
                    emptyIdx = i;
                }
                if (FILTER_CACHE_TICKS[i] < oldestTick) {
                    oldestTick = FILTER_CACHE_TICKS[i];
                    oldestIdx = i;
                }
            }
            final int slot = emptyIdx >= 0 ? emptyIdx : oldestIdx;
            final PorterDuffColorFilter created = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
            FILTER_CACHE_COLORS[slot] = color;
            FILTER_CACHE_OBJS[slot] = created;
            FILTER_CACHE_TICKS[slot] = ++filterCacheTick;
            return created;
        }
    }

    public static boolean areGradientColorsClose(@Nullable int[] a, @Nullable int[] b) {
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            final int c1 = a[i];
            final int c2 = b[i];
            if (c1 == c2) {
                continue;
            }
            if (Math.abs((c1 >>> 24) - (c2 >>> 24)) >= 9
                    || Math.abs(((c1 >> 16) & 0xFF) - ((c2 >> 16) & 0xFF)) >= 9
                    || Math.abs(((c1 >> 8) & 0xFF) - ((c2 >> 8) & 0xFF)) >= 9
                    || Math.abs((c1 & 0xFF) - (c2 & 0xFF)) >= 9) {
                return false;
            }
        }
        return true;
    }

    public static int stepAdaptiveColor(int currentColor, int targetColor, long elapsedMs) {
        if (currentColor == 0 || currentColor == targetColor) {
            return targetColor;
        }
        final int smoothMs = GlassContrastConfig.getTransitionSmoothMs();
        if (smoothMs <= 8) {
            return targetColor;
        }
        final float dt = MathUtils.clamp(elapsedMs > 0L ? elapsedMs : 16L, 8f, 64f);
        final float alphaStep = MathUtils.clamp(dt / smoothMs * 1.85f, 0.08f, 1f);
        if (alphaStep >= 0.99f) {
            return targetColor;
        }
        final int blended = ColorUtils.blendARGB(currentColor, targetColor, alphaStep);
        if (Math.abs((blended >>> 24) - (targetColor >>> 24)) <= 3
                && Math.abs(((blended >> 16) & 0xFF) - ((targetColor >> 16) & 0xFF)) <= 3
                && Math.abs(((blended >> 8) & 0xFF) - ((targetColor >> 8) & 0xFF)) <= 3
                && Math.abs((blended & 0xFF) - (targetColor & 0xFF)) <= 3) {
            return targetColor;
        }
        return blended;
    }

    private GlassContrastHelper() {
    }

    public static float computeLuminance(int color) {
        return (0.2126f * Color.red(color) + 0.7152f * Color.green(color) + 0.0722f * Color.blue(color)) / 255f;
    }

    public static float computeRelativeLuminance(int color) {
        final float r = SRGB_TO_LINEAR_LUT[Color.red(color)];
        final float g = SRGB_TO_LINEAR_LUT[Color.green(color)];
        final float b = SRGB_TO_LINEAR_LUT[Color.blue(color)];
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    public static float srgbScalarToWcag(float srgb) {
        final float c = MathUtils.clamp(srgb, 0f, 1f);
        final float scaled = c * 255f;
        final int idx = (int) scaled;
        if (idx >= 255) {
            return SRGB_TO_LINEAR_LUT[255];
        }
        final float frac = scaled - idx;
        return SRGB_TO_LINEAR_LUT[idx] + (SRGB_TO_LINEAR_LUT[idx + 1] - SRGB_TO_LINEAR_LUT[idx]) * frac;
    }

    public static float computeContrastRatio(int fgColor, float bgWcagLuma) {
        final float bg = MathUtils.clamp(bgWcagLuma, 0f, 1f);
        final float fgAlpha = Color.alpha(fgColor) / 255f;
        float fgLuma = computeRelativeLuminance(fgColor);
        if (fgAlpha < 0.999f) {
            fgLuma = fgLuma * fgAlpha + bg * (1f - fgAlpha);
        }
        final float hi = Math.max(fgLuma, bg);
        final float lo = Math.min(fgLuma, bg);
        return (hi + 0.05f) / (lo + 0.05f);
    }

    public static boolean isDarkInkColor(int color) {
        return computeRelativeLuminance(color) < WCAG_CROSSOVER;
    }

    public static float computeColorContrastLuminance(int color, float backdropLuma) {
        final float alpha = Color.alpha(color) / 255f;
        final float fgLuma = computeLuminance(color);
        return fgLuma * alpha + MathUtils.clamp(backdropLuma, 0f, 1f) * (1f - alpha);
    }

    private static float getRelOffsetX(@Nullable View view, @Nullable View ancestor) {
        float x = 0f;
        View current = view;
        while (current != null && current != ancestor) {
            x += current.getX();
            final ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        if (current == ancestor) {
            return x;
        }
        return getWindowX(view) - getWindowX(ancestor);
    }

    private static float getRelOffsetY(@Nullable View view, @Nullable View ancestor) {
        float y = 0f;
        View current = view;
        while (current != null && current != ancestor) {
            y += current.getY();
            final ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        if (current == ancestor) {
            return y;
        }
        return getWindowY(view) - getWindowY(ancestor);
    }

    private static float getWindowX(@Nullable View view) {
        float x = 0f;
        View current = view;
        while (current != null) {
            x += current.getX();
            final ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return x;
    }

    private static float getWindowY(@Nullable View view) {
        float y = 0f;
        View current = view;
        while (current != null) {
            y += current.getY();
            final ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return y;
    }

    public static float estimateUnderlyingLuminance(
            @Nullable View glassView,
            @Nullable ViewGroup listViewOrContainer,
            float fallbackBgLuma
    ) {
        if (glassView == null) {
            return MathUtils.clamp(fallbackBgLuma, 0f, 1f);
        }
        return estimateUnderlyingLuminanceInBand(
                glassView,
                listViewOrContainer,
                0f,
                0f,
                glassView.getWidth(),
                glassView.getHeight(),
                fallbackBgLuma,
                null
        );
    }

    public static float estimateUnderlyingLuminanceInBand(
            @Nullable View glassView,
            @Nullable ViewGroup listViewOrContainer,
            float localLeft,
            float localTop,
            float localRight,
            float localBottom,
            float fallbackBgLuma,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        return estimateUnderlyingLuminanceInBand(
                glassView,
                listViewOrContainer,
                localLeft,
                localTop,
                localRight,
                localBottom,
                null,
                null,
                0,
                0,
                fallbackBgLuma,
                resourcesProvider
        );
    }

    public static float estimateUnderlyingLuminanceInBand(
            @Nullable View glassView,
            @Nullable ViewGroup listViewOrContainer,
            float localLeft,
            float localTop,
            float localRight,
            float localBottom,
            @Nullable GlassSource backdropSource,
            @Nullable Drawable backdropDrawable,
            int viewportW,
            int viewportH,
            float fallbackBgLuma,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        final float clampedFallback = MathUtils.clamp(fallbackBgLuma, 0f, 1f);
        if (glassView == null) {
            return clampedFallback;
        }
        if (localRight <= localLeft || localBottom <= localTop) {
            return clampedFallback;
        }

        final float offsetX = listViewOrContainer != null ? getRelOffsetX(glassView, listViewOrContainer) : getWindowX(glassView);
        final float offsetY = listViewOrContainer != null ? getRelOffsetY(glassView, listViewOrContainer) : getWindowY(glassView);
        final float zoneLeft = offsetX + localLeft;
        final float zoneTop = offsetY + localTop;
        final float zoneRight = offsetX + localRight;
        final float zoneBottom = offsetY + localBottom;

        float regionBackdrop = clampedFallback;
        if (backdropSource != null || backdropDrawable != null) {
            final int refW = viewportW > 0 ? viewportW : (listViewOrContainer != null && listViewOrContainer.getWidth() > 0 ? listViewOrContainer.getWidth() : 1080);
            final int refH = viewportH > 0 ? viewportH : (listViewOrContainer != null && listViewOrContainer.getHeight() > 0 ? listViewOrContainer.getHeight() : 1920);
            final float rx0 = MathUtils.clamp(zoneLeft / Math.max(1f, refW), 0f, 1f);
            final float ry0 = MathUtils.clamp(zoneTop / Math.max(1f, refH), 0f, 1f);
            final float rx1 = MathUtils.clamp(zoneRight / Math.max(1f, refW), 0f, 1f);
            final float ry1 = MathUtils.clamp(zoneBottom / Math.max(1f, refH), 0f, 1f);
            regionBackdrop = estimateBackdropLuminanceInRegion(backdropSource, backdropDrawable, rx0, ry0, rx1, ry1, clampedFallback);
        }

        if (listViewOrContainer == null || listViewOrContainer.getChildCount() == 0) {
            return regionBackdrop;
        }

        return estimateUnderlyingLuminanceInContainerRect(
                glassView,
                listViewOrContainer,
                zoneLeft,
                zoneTop,
                zoneRight,
                zoneBottom,
                regionBackdrop,
                resourcesProvider
        );
    }

    public static float estimateUnderlyingLuminanceInContainerRect(
            @Nullable View excludeView,
            @Nullable ViewGroup container,
            float zoneLeft,
            float zoneTop,
            float zoneRight,
            float zoneBottom,
            float fallbackBgLuma,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        final float clampedFallback = MathUtils.clamp(fallbackBgLuma, 0f, 1f);
        if (container == null || zoneRight <= zoneLeft || zoneBottom <= zoneTop || container.getChildCount() == 0) {
            return clampedFallback;
        }

        final float zoneArea = Math.max(1f, (zoneRight - zoneLeft) * (zoneBottom - zoneTop));
        final RecyclerListView parentList = container instanceof RecyclerListView ? (RecyclerListView) container : null;
        final boolean hasSectionDecoration = parentList != null && parentList.hasSections();
        final float effectiveBackdrop = hasSectionDecoration
                ? computeLuminance(parentList.getSectionsBackdropColor())
                : clampedFallback;

        float weightedLumaSum = 0f;
        float totalCoverage = 0f;

        final int childCount = container.getChildCount();
        for (int i = 0; i < childCount; i++) {
            final View child = container.getChildAt(i);
            if (child == null || child == excludeView || child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0.05f) {
                continue;
            }
            if (child.getWidth() <= 0 || child.getHeight() <= 0) {
                continue;
            }
            final float cLeft = child.getX();
            final float cTop = child.getY();
            final float cRight = cLeft + child.getWidth();
            final float cBottom = cTop + child.getHeight();

            final float overlapLeft = Math.max(zoneLeft, cLeft);
            final float overlapTop = Math.max(zoneTop, cTop);
            final float overlapRight = Math.min(zoneRight, cRight);
            final float overlapBottom = Math.min(zoneBottom, cBottom);
            if (overlapRight <= overlapLeft || overlapBottom <= overlapTop) {
                continue;
            }

            final float overlapArea = ((overlapRight - overlapLeft) * (overlapBottom - overlapTop)) * child.getAlpha();
            final float childWeight = MathUtils.clamp(overlapArea / zoneArea, 0f, 1f);
            if (childWeight <= 0.005f) {
                continue;
            }

            float sectionBase = effectiveBackdrop;
            if (hasSectionDecoration && parentList.isVisualSectionChild(child)) {
                final int secPad = parentList.getSectionHorizontalPadding();
                final float secLeft = secPad;
                final float secRight = Math.max(secLeft, parentList.getWidth() - secPad);
                final float secOverlapW = Math.max(0f, Math.min(overlapRight, secRight) - Math.max(overlapLeft, secLeft));
                final float ovW = Math.max(1f, overlapRight - overlapLeft);
                final float secCov = MathUtils.clamp(secOverlapW / ovW, 0f, 1f);
                final float cardLuma = computeColorContrastLuminance(parentList.getSectionSurfaceColor(), effectiveBackdrop);
                sectionBase = cardLuma * secCov + effectiveBackdrop * (1f - secCov);
            }

            final float childLuma = estimateChildLuminanceInLocalRect(
                    child,
                    overlapLeft - cLeft,
                    overlapTop - cTop,
                    overlapRight - cLeft,
                    overlapBottom - cTop,
                    sectionBase,
                    resourcesProvider,
                    0
            );
            weightedLumaSum += childLuma * childWeight;
            totalCoverage += childWeight;
        }

        if (totalCoverage <= 0.02f) {
            return effectiveBackdrop;
        }
        final float normCoverage = MathUtils.clamp(totalCoverage, 0f, 1f);
        final float measuredLuma = weightedLumaSum / totalCoverage;
        return MathUtils.clamp(measuredLuma * normCoverage + effectiveBackdrop * (1f - normCoverage), 0f, 1f);
    }

    private static float estimateChildLuminanceInLocalRect(
            View child,
            float localLeft,
            float localTop,
            float localRight,
            float localBottom,
            float fallbackBgLuma,
            @Nullable Theme.ResourcesProvider rp,
            int depth
    ) {
        if (child instanceof ChatMessageCell) {
            return estimateChatMessageCellLuminance(
                    (ChatMessageCell) child,
                    localLeft,
                    localTop,
                    localRight,
                    localBottom,
                    fallbackBgLuma,
                    rp
            );
        }

        if (child instanceof ChatActionCell) {
            final ChatActionCell actionCell = (ChatActionCell) child;
            final float bl = actionCell.getBoundsLeft();
            final float br = actionCell.getBoundsRight();
            final float bandW = Math.max(1f, localRight - localLeft);
            final float pillOverlapW = Math.max(0f, Math.min(localRight, br) - Math.max(localLeft, bl));
            final float cov = MathUtils.clamp(pillOverlapW / bandW, 0f, 1f);
            if (cov > 0.05f) {
                final int serviceBg = Theme.getColor(Theme.key_chat_serviceBackground, rp);
                final float pillLuma = computeColorContrastLuminance(serviceBg, fallbackBgLuma);
                return pillLuma * cov + fallbackBgLuma * (1f - cov);
            }
            return fallbackBgLuma;
        }

        float surfaceLuma = fallbackBgLuma;
        final Drawable bg = child.getBackground();
        if (bg != null) {
            final float bgLuma = extractDrawableLuminance(bg, localLeft, localTop, localRight, localBottom, child.getWidth(), child.getHeight(), fallbackBgLuma);
            if (bgLuma >= 0f) {
                surfaceLuma = bgLuma;
            }
        }

        if (child instanceof BackupImageView) {
            final ImageReceiver receiver = ((BackupImageView) child).getImageReceiver();
            if (receiver != null) {
                return sampleImageReceiverOrFallback(receiver, localLeft, localTop, localRight, localBottom, surfaceLuma);
            }
        } else if (child instanceof ImageView) {
            final Drawable d = ((ImageView) child).getDrawable();
            if (d instanceof BitmapDrawable) {
                final Bitmap bmp = ((BitmapDrawable) d).getBitmap();
                if (isSampleableBitmap(bmp)) {
                    final float rx0 = MathUtils.clamp(localLeft / Math.max(1f, child.getWidth()), 0f, 1f);
                    final float rx1 = MathUtils.clamp(localRight / Math.max(1f, child.getWidth()), 0f, 1f);
                    final float ry0 = MathUtils.clamp(localTop / Math.max(1f, child.getHeight()), 0f, 1f);
                    final float ry1 = MathUtils.clamp(localBottom / Math.max(1f, child.getHeight()), 0f, 1f);
                    return sampleBitmapRegionLuminance(bmp, rx0, ry0, rx1, ry1, surfaceLuma);
                }
            }
        }

        if (child instanceof ViewGroup && depth < 2) {
            final ViewGroup group = (ViewGroup) child;
            final float bandArea = Math.max(1f, (localRight - localLeft) * (localBottom - localTop));
            float subSum = 0f;
            float subWeight = 0f;
            for (int i = 0, n = group.getChildCount(); i < n; i++) {
                final View sub = group.getChildAt(i);
                if (sub == null || sub.getVisibility() != View.VISIBLE || sub.getAlpha() <= 0.05f || sub.getWidth() <= 0 || sub.getHeight() <= 0) {
                    continue;
                }
                final float sl = sub.getX();
                final float st = sub.getY();
                final float sr = sl + sub.getWidth();
                final float sb = st + sub.getHeight();
                final float ol = Math.max(localLeft, sl);
                final float ot = Math.max(localTop, st);
                final float or = Math.min(localRight, sr);
                final float ob = Math.min(localBottom, sb);
                if (or <= ol || ob <= ot) {
                    continue;
                }
                final float areaFrac = MathUtils.clamp(((or - ol) * (ob - ot)) / bandArea, 0f, 1f) * sub.getAlpha();
                if (areaFrac <= 0.05f) {
                    continue;
                }
                final Drawable subBg = sub.getBackground();
                if (sub instanceof BackupImageView || sub instanceof ImageView
                        || (subBg != null && extractDrawableLuminance(subBg, 0f, 0f, sub.getWidth(), sub.getHeight(), sub.getWidth(), sub.getHeight(), -1f) >= 0f)
                        || (depth == 0 && sub instanceof ViewGroup)) {
                    final float subLuma = estimateChildLuminanceInLocalRect(sub, ol - sl, ot - st, or - sl, ob - st, surfaceLuma, rp, depth + 1);
                    subSum += subLuma * areaFrac;
                    subWeight += areaFrac;
                }
            }
            if (subWeight > 0.05f) {
                final float cov = MathUtils.clamp(subWeight, 0f, 1f);
                return (subSum / subWeight) * cov + surfaceLuma * (1f - cov);
            }
        }

        return surfaceLuma;
    }

    private static float estimateChatMessageCellLuminance(
            ChatMessageCell cell,
            float localLeft,
            float localTop,
            float localRight,
            float localBottom,
            float fallbackBgLuma,
            @Nullable Theme.ResourcesProvider rp
    ) {
        final float zoneArea = Math.max(1f, (localRight - localLeft) * (localBottom - localTop));
        final MessageObject msg = cell.getMessageObject();
        final boolean isOut = msg != null && msg.isOutOwner();

        float surfaceBaseLuma = fallbackBgLuma;

        // 1. Incoming group avatar circle on the left side of the message
        final ImageReceiver avatar = cell.getAvatarImage();
        if (avatar != null && avatar.getVisible() && avatar.getImageWidth() > 0 && avatar.getImageHeight() > 0) {
            final float al = avatar.getImageX();
            final float at = avatar.getImageY();
            final float ar = avatar.getImageX2();
            final float ab = avatar.getImageY2();
            final float ol = Math.max(localLeft, al);
            final float ot = Math.max(localTop, at);
            final float or = Math.min(localRight, ar);
            final float ob = Math.min(localBottom, ab);
            if (or > ol && ob > ot) {
                final float avCov = MathUtils.clamp((((or - ol) * (ob - ot)) / zoneArea) * 0.8f, 0f, 1f);
                final Bitmap bmp = resolveReadableBitmap(avatar);
                if (bmp != null) {
                    final float rx0 = MathUtils.clamp((ol - al) / Math.max(1f, ar - al), 0f, 1f);
                    final float ry0 = MathUtils.clamp((ot - at) / Math.max(1f, ab - at), 0f, 1f);
                    final float rx1 = MathUtils.clamp((or - al) / Math.max(1f, ar - al), 0f, 1f);
                    final float ry1 = MathUtils.clamp((ob - at) / Math.max(1f, ab - at), 0f, 1f);
                    final float aLuma = sampleBitmapRegionLuminance(bmp, rx0, ry0, rx1, ry1, surfaceBaseLuma);
                    surfaceBaseLuma = aLuma * avCov + surfaceBaseLuma * (1f - avCov);
                }
            }
        }

        // 2. Message bubble layer
        if (cell.currentBackgroundDrawable != null && (msg == null || !msg.shouldDrawWithoutBackground())) {
            final int bLeft = cell.getBackgroundDrawableLeft();
            final int bTop = cell.getBackgroundDrawableTop();
            final int bRight = cell.getBackgroundDrawableRight();
            final int bBottom = cell.getBackgroundDrawableBottom();
            if (bRight > bLeft && bBottom > bTop) {
                final float ol = Math.max(localLeft, bLeft);
                final float ot = Math.max(localTop, bTop);
                final float or = Math.min(localRight, bRight);
                final float ob = Math.min(localBottom, bBottom);
                if (or > ol && ob > ot) {
                    final float bubbleCoverage = MathUtils.clamp(((or - ol) * (ob - ot)) / zoneArea, 0f, 1f);
                    final int primary = Theme.getColor(isOut ? Theme.key_chat_outBubble : Theme.key_chat_inBubble, rp);
                    float bubbleLuma = computeColorContrastLuminance(primary, fallbackBgLuma);
                    if (isOut) {
                        final int grad1 = Theme.getColor(Theme.key_chat_outBubbleGradient1, rp);
                        if (Color.alpha(grad1) > 12) {
                            final float g1Luma = computeColorContrastLuminance(grad1, fallbackBgLuma);
                            bubbleLuma = (bubbleLuma + g1Luma) * 0.5f;
                        }
                    }
                    surfaceBaseLuma = bubbleLuma * bubbleCoverage + surfaceBaseLuma * (1f - bubbleCoverage);
                }
            }
        }

        // 3. Primary photo / video / round video / sticker image receiver
        final ImageReceiver photo = cell.getPhotoImage();
        if (photo != null && (photo.getVisible() || (msg != null && msg.isRoundVideo()))) {
            final float imgLeft = photo.getImageX();
            final float imgTop = photo.getImageY();
            final float imgRight = photo.getImageX2();
            final float imgBottom = photo.getImageY2();
            if (imgRight > imgLeft && imgBottom > imgTop) {
                final float ol = Math.max(localLeft, imgLeft);
                final float ot = Math.max(localTop, imgTop);
                final float or = Math.min(localRight, imgRight);
                final float ob = Math.min(localBottom, imgBottom);
                if (or > ol && ob > ot) {
                    float imgCov = MathUtils.clamp(((or - ol) * (ob - ot)) / zoneArea, 0f, 1f);
                    if (msg != null && msg.isRoundVideo()) {
                        final float cx = (imgLeft + imgRight) * 0.5f;
                        final float cy = (imgTop + imgBottom) * 0.5f;
                        final float radius = Math.min(imgRight - imgLeft, imgBottom - imgTop) * 0.5f;
                        final float nearX = MathUtils.clamp(cx, ol, or);
                        final float nearY = MathUtils.clamp(cy, ot, ob);
                        final float dist2 = (nearX - cx) * (nearX - cx) + (nearY - cy) * (nearY - cy);
                        if (dist2 > radius * radius) {
                            imgCov = 0f;
                        } else {
                            final float midX = (ol + or) * 0.5f;
                            final float midY = (ot + ob) * 0.5f;
                            final float centerDist = (float) Math.hypot(midX - cx, midY - cy);
                            final float circleWeight = MathUtils.clamp(1.15f - centerDist / Math.max(1f, radius), 0.25f, 1f);
                            imgCov *= circleWeight;
                        }
                    }
                    if (imgCov > 0.01f) {
                        final float rx0 = MathUtils.clamp((ol - imgLeft) / Math.max(1f, imgRight - imgLeft), 0f, 1f);
                        final float ry0 = MathUtils.clamp((ot - imgTop) / Math.max(1f, imgBottom - imgTop), 0f, 1f);
                        final float rx1 = MathUtils.clamp((or - imgLeft) / Math.max(1f, imgRight - imgLeft), 0f, 1f);
                        final float ry1 = MathUtils.clamp((ob - imgTop) / Math.max(1f, imgBottom - imgTop), 0f, 1f);

                        final Bitmap bmp = resolveReadableBitmap(photo);
                        if (bmp != null) {
                            final float bmpLuma = sampleBitmapRegionLuminance(bmp, rx0, ry0, rx1, ry1, surfaceBaseLuma);
                            surfaceBaseLuma = bmpLuma * imgCov + surfaceBaseLuma * (1f - imgCov);
                        } else if (msg != null && (msg.isVideo() || msg.isRoundVideo())) {
                            final float darkMediaFloor = Math.min(surfaceBaseLuma, 0.20f);
                            surfaceBaseLuma = darkMediaFloor * imgCov + surfaceBaseLuma * (1f - imgCov);
                        }
                    }
                }
            }
        }

        // 4. Reply thumbnail preview
        final ImageReceiver replyImg = cell.replyImageReceiver;
        if (replyImg != null && replyImg.getVisible() && replyImg.hasImageSet() && replyImg.getImageWidth() > 0 && replyImg.getImageHeight() > 0) {
            final float rl = replyImg.getImageX();
            final float rt = replyImg.getImageY();
            final float rr = replyImg.getImageX2();
            final float rb = replyImg.getImageY2();
            final float ol = Math.max(localLeft, rl);
            final float ot = Math.max(localTop, rt);
            final float or = Math.min(localRight, rr);
            final float ob = Math.min(localBottom, rb);
            if (or > ol && ob > ot) {
                final float rCov = MathUtils.clamp(((or - ol) * (ob - ot)) / zoneArea, 0f, 1f);
                final Bitmap bmp = resolveReadableBitmap(replyImg);
                if (bmp != null) {
                    final float rx0 = MathUtils.clamp((ol - rl) / Math.max(1f, rr - rl), 0f, 1f);
                    final float ry0 = MathUtils.clamp((ot - rt) / Math.max(1f, rb - rt), 0f, 1f);
                    final float rx1 = MathUtils.clamp((or - rl) / Math.max(1f, rr - rl), 0f, 1f);
                    final float ry1 = MathUtils.clamp((ob - rt) / Math.max(1f, rb - rt), 0f, 1f);
                    final float rLuma = sampleBitmapRegionLuminance(bmp, rx0, ry0, rx1, ry1, surfaceBaseLuma);
                    surfaceBaseLuma = rLuma * rCov + surfaceBaseLuma * (1f - rCov);
                }
            }
        }

        return surfaceBaseLuma;
    }

    @Nullable
    private static Bitmap resolveReadableBitmap(@Nullable ImageReceiver receiver) {
        if (receiver == null) {
            return null;
        }
        final Bitmap bmp = receiver.getBitmap();
        if (isReadableBitmap(bmp)) {
            return bmp;
        }
        final Bitmap thumb = receiver.getThumbBitmap();
        if (isReadableBitmap(thumb)) {
            return thumb;
        }
        if (bmp != null && !bmp.isRecycled() && GlassContrastConfig.isHardwareBitmapSampling()) {
            return bmp;
        }
        if (thumb != null && !thumb.isRecycled() && GlassContrastConfig.isHardwareBitmapSampling()) {
            return thumb;
        }
        return null;
    }

    private static boolean isReadableBitmap(@Nullable Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) {
            return false;
        }
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || bmp.getConfig() != Bitmap.Config.HARDWARE;
    }

    private static boolean isSampleableBitmap(@Nullable Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bmp.getConfig() == Bitmap.Config.HARDWARE) {
            return GlassContrastConfig.isHardwareBitmapSampling();
        }
        return true;
    }

    private static float sampleImageReceiverOrFallback(
            ImageReceiver receiver,
            float localLeft,
            float localTop,
            float localRight,
            float localBottom,
            float fallback
    ) {
        final float imgLeft = receiver.getImageX();
        final float imgTop = receiver.getImageY();
        final float imgRight = receiver.getImageX2();
        final float imgBottom = receiver.getImageY2();
        if (imgRight <= imgLeft || imgBottom <= imgTop) {
            return fallback;
        }
        final float ol = Math.max(localLeft, imgLeft);
        final float ot = Math.max(localTop, imgTop);
        final float or = Math.min(localRight, imgRight);
        final float ob = Math.min(localBottom, imgBottom);
        if (or <= ol || ob <= ot) {
            return fallback;
        }
        final Bitmap bmp = resolveReadableBitmap(receiver);
        if (bmp == null) {
            return fallback;
        }
        final float zoneArea = Math.max(1f, (localRight - localLeft) * (localBottom - localTop));
        final float cov = MathUtils.clamp(((or - ol) * (ob - ot)) / zoneArea, 0f, 1f);
        final float rx0 = MathUtils.clamp((ol - imgLeft) / Math.max(1f, imgRight - imgLeft), 0f, 1f);
        final float ry0 = MathUtils.clamp((ot - imgTop) / Math.max(1f, imgBottom - imgTop), 0f, 1f);
        final float rx1 = MathUtils.clamp((or - imgLeft) / Math.max(1f, imgRight - imgLeft), 0f, 1f);
        final float ry1 = MathUtils.clamp((ob - imgTop) / Math.max(1f, imgBottom - imgTop), 0f, 1f);
        final float bmpLuma = sampleBitmapRegionLuminance(bmp, rx0, ry0, rx1, ry1, fallback);
        return bmpLuma * cov + fallback * (1f - cov);
    }

    private static float extractDrawableLuminance(
            Drawable bg,
            float localLeft,
            float localTop,
            float localRight,
            float localBottom,
            int viewW,
            int viewH,
            float backdropLuma
    ) {
        if (bg instanceof ChatBackgroundDrawable) {
            final Drawable inner = ((ChatBackgroundDrawable) bg).getDrawable(false);
            if (inner != null && inner != bg) {
                return extractDrawableLuminance(inner, localLeft, localTop, localRight, localBottom, viewW, viewH, backdropLuma);
            }
        }
        if (bg instanceof MotionBackgroundDrawable) {
            final MotionBackgroundDrawable motion = (MotionBackgroundDrawable) bg;
            if (motion.getIntensity() < 0) {
                return computeColorContrastLuminance(Color.BLACK, backdropLuma);
            }
            final Bitmap bmp = motion.getBitmap();
            if (isSampleableBitmap(bmp) && viewW > 0 && viewH > 0) {
                return sampleBitmapRegionLuminance(
                        bmp,
                        MathUtils.clamp(localLeft / viewW, 0f, 1f),
                        MathUtils.clamp(localTop / viewH, 0f, 1f),
                        MathUtils.clamp(localRight / viewW, 0f, 1f),
                        MathUtils.clamp(localBottom / viewH, 0f, 1f),
                        backdropLuma
                );
            }
        }
        if (bg instanceof ColorDrawable) {
            final int color = ((ColorDrawable) bg).getColor();
            if (Color.alpha(color) <= 4) {
                return -1f;
            }
            return computeColorContrastLuminance(color, backdropLuma);
        }
        if (bg instanceof BitmapDrawable) {
            final Bitmap bmp = ((BitmapDrawable) bg).getBitmap();
            if (isSampleableBitmap(bmp) && viewW > 0 && viewH > 0) {
                return sampleBitmapRegionLuminance(
                        bmp,
                        MathUtils.clamp(localLeft / viewW, 0f, 1f),
                        MathUtils.clamp(localTop / viewH, 0f, 1f),
                        MathUtils.clamp(localRight / viewW, 0f, 1f),
                        MathUtils.clamp(localBottom / viewH, 0f, 1f),
                        backdropLuma
                );
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && bg instanceof GradientDrawable) {
            final int[] colors = ((GradientDrawable) bg).getColors();
            if (colors != null && colors.length > 0) {
                float sum = 0f;
                int count = 0;
                for (int c : colors) {
                    if (Color.alpha(c) > 4) {
                        sum += computeColorContrastLuminance(c, backdropLuma);
                        count++;
                    }
                }
                if (count > 0) {
                    return sum / count;
                }
            }
        }
        return -1f;
    }

    private static final int BITMAP_GRID_DIM = 4;
    private static final int BITMAP_GRID_LEN = BITMAP_GRID_DIM * BITMAP_GRID_DIM;
    private static final int BITMAP_GRID_CACHE_CAP = 48;
    private static final long MAX_HW_COPY_PIXELS = 1920L * 1920L;
    private static long lastHwReadbackMs;

    private static final class CachedBitmapGrid {
        @NonNull WeakReference<Bitmap> bitmapRef = new WeakReference<>(null);
        int generationId;
        int width;
        int height;
        boolean failed;
        final int[] pixels = new int[BITMAP_GRID_LEN];
        long lastUsedTick;
    }

    private static final Object BITMAP_GRID_LOCK = new Object();
    private static final CachedBitmapGrid[] BITMAP_GRID_CACHE = new CachedBitmapGrid[BITMAP_GRID_CACHE_CAP];
    private static long bitmapGridTick;
    private static final ThreadLocal<int[]> BITMAP_GRID_SCRATCH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[BITMAP_GRID_LEN];
        }
    };

    private static boolean getOrSampleBitmapGrid(Bitmap bmp, int bw, int bh, int[] outPixels) {
        final boolean isHw = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bmp.getConfig() == Bitmap.Config.HARDWARE;
        if (bmp == null || bmp.isRecycled() || (isHw && !GlassContrastConfig.isHardwareBitmapSampling())) {
            return false;
        }
        final int genId = bmp.getGenerationId();
        synchronized (BITMAP_GRID_LOCK) {
            for (int i = 0; i < BITMAP_GRID_CACHE_CAP; i++) {
                final CachedBitmapGrid entry = BITMAP_GRID_CACHE[i];
                if (entry != null
                        && entry.bitmapRef.get() == bmp
                        && entry.generationId == genId
                        && entry.width == bw
                        && entry.height == bh) {
                    entry.lastUsedTick = ++bitmapGridTick;
                    if (entry.failed) {
                        return false;
                    }
                    System.arraycopy(entry.pixels, 0, outPixels, 0, BITMAP_GRID_LEN);
                    return true;
                }
            }
        }
        boolean sampledOk = false;
        Bitmap readableBmp = bmp;
        Bitmap hwCopy = null;
        try {
            if (isHw) {
                if ((long) bw * (long) bh > MAX_HW_COPY_PIXELS) {
                    return false;
                }
                final long nowMs = SystemClock.uptimeMillis();
                if (nowMs - lastHwReadbackMs < 14L) {
                    return false;
                }
                lastHwReadbackMs = nowMs;
                hwCopy = bmp.copy(Bitmap.Config.ARGB_8888, false);
                if (hwCopy == null || hwCopy.isRecycled()) {
                    return false;
                }
                readableBmp = hwCopy;
            }
            for (int gy = 0; gy < BITMAP_GRID_DIM; gy++) {
                final int py = MathUtils.clamp(Math.round(((gy + 0.5f) / BITMAP_GRID_DIM) * (bh - 1)), 0, bh - 1);
                final int rowOffset = gy * BITMAP_GRID_DIM;
                for (int gx = 0; gx < BITMAP_GRID_DIM; gx++) {
                    final int px = MathUtils.clamp(Math.round(((gx + 0.5f) / BITMAP_GRID_DIM) * (bw - 1)), 0, bw - 1);
                    outPixels[rowOffset + gx] = readableBmp.getPixel(px, py);
                }
            }
            sampledOk = true;
        } catch (Throwable ignore) {
            sampledOk = false;
        } finally {
            if (hwCopy != null && !hwCopy.isRecycled()) {
                hwCopy.recycle();
            }
        }
        synchronized (BITMAP_GRID_LOCK) {
            int targetIdx = -1;
            long oldestTick = Long.MAX_VALUE;
            for (int i = 0; i < BITMAP_GRID_CACHE_CAP; i++) {
                final CachedBitmapGrid entry = BITMAP_GRID_CACHE[i];
                if (entry == null) {
                    targetIdx = i;
                    break;
                }
                final Bitmap existing = entry.bitmapRef.get();
                if (existing == null || existing == bmp) {
                    targetIdx = i;
                    break;
                }
                if (entry.lastUsedTick < oldestTick) {
                    oldestTick = entry.lastUsedTick;
                    targetIdx = i;
                }
            }
            CachedBitmapGrid slot = BITMAP_GRID_CACHE[targetIdx];
            if (slot == null) {
                slot = new CachedBitmapGrid();
                BITMAP_GRID_CACHE[targetIdx] = slot;
            }
            slot.bitmapRef = new WeakReference<>(bmp);
            slot.generationId = genId;
            slot.width = bw;
            slot.height = bh;
            slot.failed = !sampledOk;
            slot.lastUsedTick = ++bitmapGridTick;
            if (sampledOk) {
                System.arraycopy(outPixels, 0, slot.pixels, 0, BITMAP_GRID_LEN);
            }
        }
        return sampledOk;
    }

    private static float sampleCachedGridRegion(
            int[] grid,
            float relX0,
            float relY0,
            float relX1,
            float relY1,
            float backdrop
    ) {
        final float xSpan = Math.max(0.02f, relX1 - relX0);
        final float ySpan = Math.max(0.02f, relY1 - relY0);
        final int gx0 = MathUtils.clamp((int) ((relX0 + xSpan * 0.20f) * BITMAP_GRID_DIM), 0, BITMAP_GRID_DIM - 1);
        final int gx1 = MathUtils.clamp((int) ((relX0 + xSpan * 0.50f) * BITMAP_GRID_DIM), 0, BITMAP_GRID_DIM - 1);
        final int gx2 = MathUtils.clamp((int) ((relX0 + xSpan * 0.80f) * BITMAP_GRID_DIM), 0, BITMAP_GRID_DIM - 1);
        final int row0 = MathUtils.clamp((int) ((relY0 + ySpan * 0.30f) * BITMAP_GRID_DIM), 0, BITMAP_GRID_DIM - 1) * BITMAP_GRID_DIM;
        final int row1 = MathUtils.clamp((int) ((relY0 + ySpan * 0.70f) * BITMAP_GRID_DIM), 0, BITMAP_GRID_DIM - 1) * BITMAP_GRID_DIM;

        float sum = 0f;
        sum += computeColorContrastLuminance(grid[row0 + gx0], backdrop);
        sum += computeColorContrastLuminance(grid[row0 + gx1], backdrop);
        sum += computeColorContrastLuminance(grid[row0 + gx2], backdrop);
        sum += computeColorContrastLuminance(grid[row1 + gx0], backdrop);
        sum += computeColorContrastLuminance(grid[row1 + gx1], backdrop);
        sum += computeColorContrastLuminance(grid[row1 + gx2], backdrop);
        return sum / 6f;
    }

    /**
     * Samples up to 6 points inside the intersected region from a cached 4x4 grid and composites transparent pixels over {@code backdrop}.
     */
    private static float sampleBitmapRegionLuminance(
            Bitmap bmp,
            float relX0,
            float relY0,
            float relX1,
            float relY1,
            float backdrop
    ) {
        try {
            final int bw = bmp.getWidth();
            final int bh = bmp.getHeight();
            if (bw <= 0 || bh <= 0) {
                return backdrop;
            }
            final int[] grid = BITMAP_GRID_SCRATCH.get();
            if (grid == null || !getOrSampleBitmapGrid(bmp, bw, bh, grid)) {
                return backdrop;
            }
            return sampleCachedGridRegion(grid, relX0, relY0, relX1, relY1, backdrop);
        } catch (Throwable ignore) {
            return backdrop;
        }
    }

    public static float estimateBackdropLuminanceInRegion(
            @Nullable GlassSource backdropSource,
            @Nullable Drawable wallpaperDrawable,
            float relX0,
            float relY0,
            float relX1,
            float relY1,
            float fallbackBgLuma
    ) {
        final float clampedFallback = MathUtils.clamp(fallbackBgLuma, 0f, 1f);
        GlassSource source = backdropSource;
        int depth = 0;
        while (source instanceof GlassSourceWrapped && depth < 4) {
            source = ((GlassSourceWrapped) source).getSource();
            depth++;
        }
        if (source instanceof GlassSourceColor) {
            final int color = ((GlassSourceColor) source).getColor();
            if (Color.alpha(color) > 8) {
                return computeColorContrastLuminance(color, clampedFallback);
            }
        } else if (source instanceof GlassSourceBitmap) {
            final Bitmap bmp = ((GlassSourceBitmap) source).getBitmap();
            if (isSampleableBitmap(bmp)) {
                return sampleBitmapRegionLuminance(bmp, relX0, relY0, relX1, relY1, clampedFallback);
            }
        }
        final Drawable wp = wallpaperDrawable != null ? wallpaperDrawable : Theme.getCachedWallpaperNonBlocking();
        if (wp != null) {
            final float wpLuma = extractDrawableLuminance(wp, relX0 * 100f, relY0 * 100f, relX1 * 100f, relY1 * 100f, 100, 100, clampedFallback);
            if (wpLuma >= 0f) {
                return wpLuma;
            }
        }
        return clampedFallback;
    }

    public static float resolveThemeBackdropLuminance(@Nullable Theme.ResourcesProvider rp, int fallbackBgColor) {
        final float fallbackLuma = computeLuminance(fallbackBgColor);
        final Drawable wp = Theme.getCachedWallpaperNonBlocking();
        if (wp != null) {
            final float extracted = extractDrawableLuminance(wp, 0f, 0f, 1f, 1f, 1, 1, fallbackLuma);
            if (extracted >= 0f) {
                return extracted;
            }
        }
        return fallbackLuma;
    }

    /**
     * Computes actual glass surface luminance matching the pure refractive composite in liquid_glass_shader.agsl.
     */
    public static float computeEffectiveGlassLuminance(int glassBgColor, float underlyingLuma, boolean liquidShaderActive) {
        final float bgLuma = MathUtils.clamp(underlyingLuma, 0f, 1f);
        final float fgA = MathUtils.clamp((Color.alpha(glassBgColor)) / 255f, 0f, 1f) * GlassContrastConfig.getAlphaInfluence();
        if (fgA <= 0.001f) {
            return bgLuma;
        }
        final float fgLuma = computeLuminance(glassBgColor);
        return MathUtils.clamp(fgLuma * fgA + bgLuma * (1f - fgA), 0f, 1f);
    }

    /**
     * Composites premultiplied shader foreground over an underlying luminance in sRGB channel space,
     * then converts the resulting surface RGB to WCAG 2.1 relative luminance.
     */
    public static float computeCompositeWcagLuminance(int glassBgColor, float underlyingSrgbLuma) {
        final float bg = MathUtils.clamp(underlyingSrgbLuma, 0f, 1f) * 255f;
        final float fgA = MathUtils.clamp(Color.alpha(glassBgColor) / 255f, 0f, 1f) * GlassContrastConfig.getAlphaInfluence();
        final float invA = 1f - fgA;
        final int outR = MathUtils.clamp(Math.round(Color.red(glassBgColor) * fgA + bg * invA), 0, 255);
        final int outG = MathUtils.clamp(Math.round(Color.green(glassBgColor) * fgA + bg * invA), 0, 255);
        final int outB = MathUtils.clamp(Math.round(Color.blue(glassBgColor) * fgA + bg * invA), 0, 255);
        return 0.2126f * SRGB_TO_LINEAR_LUT[outR]
                + 0.7152f * SRGB_TO_LINEAR_LUT[outG]
                + 0.0722f * SRGB_TO_LINEAR_LUT[outB];
    }

    public static float updateContrastInvertFactor(float currentFactor, float effectiveGlassLuma, boolean themeExpectsDarkText) {
        return updateContrastInvertFactor(currentFactor, effectiveGlassLuma, themeExpectsDarkText, 0.24f);
    }

    public static float updateContrastInvertFactor(float currentFactor, float effectiveGlassLuma, boolean themeExpectsDarkText, float dampingStep) {
        if (!GlassContrastConfig.isEnabled()) {
            return 0f;
        }
        final float wcagL = srgbScalarToWcag(effectiveGlassLuma);
        final float crossover = GlassContrastConfig.getEffectiveCrossoverWcag();
        final float hystHalf = GlassContrastConfig.getHysteresisHalfBand();
        final float hystLow = Math.max(0.01f, crossover - hystHalf);
        final float hystHigh = Math.min(0.95f, crossover + hystHalf);
        final float target;
        if (themeExpectsDarkText) {
            if (wcagL < hystLow) {
                target = 1f;
            } else if (wcagL > hystHigh) {
                target = 0f;
            } else {
                target = currentFactor >= 0.5f ? 1f : 0f;
            }
        } else {
            if (wcagL > hystHigh) {
                target = 1f;
            } else if (wcagL < hystLow) {
                target = 0f;
            } else {
                target = currentFactor >= 0.5f ? 1f : 0f;
            }
        }
        final int smoothMs = GlassContrastConfig.getTransitionSmoothMs();
        final float effectiveDamping;
        if (smoothMs <= 8) {
            effectiveDamping = 1f;
        } else {
            final float speedScale = 140f / smoothMs;
            effectiveDamping = MathUtils.clamp(dampingStep * speedScale, 0.06f, 1f);
        }
        float next = currentFactor + (target - currentFactor) * effectiveDamping;
        if (Math.abs(target - next) < 0.008f) {
            next = target;
        }
        return MathUtils.clamp(next, 0f, 1f);
    }

    /**
     * Computes an ink color that is guaranteed WCAG-legible over a glass surface with {@code effSrgbLuma},
     * never leaving dark-on-dark or white-on-white regardless of glass tint opacity or mixed layers.
     */
    public static int resolveAdaptiveColorForLuma(int baseColor, float effSrgbLuma, boolean isSubtitle, boolean isAccent) {
        return resolveAdaptiveColorFromWcag(baseColor, srgbScalarToWcag(effSrgbLuma), 0, isSubtitle, isAccent);
    }

    public static int resolveAdaptiveColorFromWcag(int baseColor, float effWcagLuma, boolean isSubtitle, boolean isAccent) {
        return resolveAdaptiveColorFromWcag(baseColor, effWcagLuma, 0, isSubtitle, isAccent);
    }

    public static int resolveAdaptiveColorFromWcag(int baseColor, float effWcagLuma, int prevResolvedColor, boolean isSubtitle, boolean isAccent) {
        if (!GlassContrastConfig.isEnabled()) {
            return baseColor;
        }
        final float bgL = MathUtils.clamp(effWcagLuma, 0f, 1f);
        final int alpha = Color.alpha(baseColor);
        if (alpha == 0) {
            return baseColor;
        }
        final float crossover = GlassContrastConfig.getEffectiveCrossoverWcag();
        final float hystHalf = GlassContrastConfig.getHysteresisHalfBand();
        final boolean needLightInk;
        if (prevResolvedColor != 0 && hystHalf > 0.002f && bgL >= (crossover - hystHalf) && bgL <= (crossover + hystHalf)) {
            needLightInk = computeRelativeLuminance(prevResolvedColor) >= crossover;
        } else {
            needLightInk = bgL < crossover;
        }

        final float currentRatio = computeContrastRatio(baseColor, bgL);
        final float targetMinRatio = GlassContrastConfig.getMinContrastRatio();
        final float minOkRatio = isAccent
                ? Math.max(2.9f, targetMinRatio - 0.7f)
                : (isSubtitle ? Math.max(3.2f, targetMinRatio - 0.3f) : targetMinRatio);
        final boolean baseIsDark = computeRelativeLuminance(baseColor) < crossover;

        if (currentRatio >= minOkRatio && (needLightInk != baseIsDark)) {
            return baseColor;
        }

        final int lightTarget = isSubtitle ? ADAPTIVE_LIGHT_SUBTITLE : ADAPTIVE_LIGHT_TEXT;
        final int darkTarget = isSubtitle ? ADAPTIVE_DARK_SUBTITLE : ADAPTIVE_DARK_TEXT;

        if (isAccent) {
            final float accentKeep = GlassContrastConfig.getAccentPreservation();
            final int chroma = Math.max(Math.abs(Color.red(baseColor) - Color.green(baseColor)),
                    Math.max(Math.abs(Color.green(baseColor) - Color.blue(baseColor)), Math.abs(Color.red(baseColor) - Color.blue(baseColor))));
            if (chroma > 28 && accentKeep > 0.05f) {
                final float baseBlend = needLightInk ? 0.62f : 0.58f;
                final float blend = MathUtils.clamp(baseBlend + (1f - accentKeep) * 0.32f, 0.35f, 0.96f);
                final int boosted = ColorUtils.blendARGB(baseColor, needLightInk ? Color.WHITE : 0xFF0A2444, blend);
                if (computeContrastRatio(boosted, bgL) >= minOkRatio) {
                    return boosted;
                }
                final int stronger = ColorUtils.blendARGB(baseColor, needLightInk ? Color.WHITE : 0xFF0A2444, 0.86f);
                if (computeContrastRatio(stronger, bgL) >= minOkRatio) {
                    return stronger;
                }
                return needLightInk ? Color.WHITE : 0xFF0A2444;
            }
        }

        final int idealInk = needLightInk ? lightTarget : darkTarget;
        if (currentRatio >= minOkRatio) {
            final float nudge = MathUtils.clamp(((minOkRatio + 1.2f) - currentRatio) / 3.0f, 0.15f, 0.65f);
            final int nudged = ColorUtils.blendARGB(baseColor, idealInk, nudge);
            if (computeContrastRatio(nudged, bgL) >= minOkRatio) {
                return nudged;
            }
        }
        return ColorUtils.setAlphaComponent(idealInk, Math.max(alpha, Color.alpha(idealInk)));
    }

    /**
     * Resolves an adaptive icon or button tint directly over its own bounding rectangle.
     */
    public static int estimateIconAdaptiveColor(
            @Nullable View iconView,
            @Nullable ViewGroup listViewOrContainer,
            int glassBgColor,
            int baseIconColor,
            @Nullable GlassSource backdropSource,
            @Nullable Drawable backdropDrawable,
            int viewportW,
            int viewportH,
            float fallbackBgLuma,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            boolean isAccent,
            boolean liquidShaderActive
    ) {
        if (!GlassContrastConfig.isEnabled() || iconView == null || iconView.getWidth() <= 0 || iconView.getHeight() <= 0) {
            return baseIconColor;
        }
        if (!GlassContrastConfig.isWorkWithoutBlur() && !GlassEngine.getCurrentGlassSettings().isBlurEnabled) {
            return baseIconColor;
        }
        final float under = estimateUnderlyingLuminanceInBand(
                iconView,
                listViewOrContainer,
                0f, 0f, iconView.getWidth(), iconView.getHeight(),
                backdropSource, backdropDrawable,
                viewportW, viewportH,
                fallbackBgLuma,
                resourcesProvider
        );
        final float wcag = computeCompositeWcagLuminance(glassBgColor, under);
        return resolveAdaptiveColorFromWcag(baseIconColor, wcag, 0, false, isAccent);
    }

    private static final int BAND_COLS = HorizontalAdaptiveBand.SAMPLE_COUNT;
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_0 = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_1 = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_2 = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_3 = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_4 = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_5 = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_SECTION = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_DEPTH1 = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_SUB_SUM = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };
    private static final ThreadLocal<float[]> COL_FLOAT_SCRATCH_SUB_COV = new ThreadLocal<float[]>() {
        @Override
        protected float[] initialValue() {
            return new float[BAND_COLS];
        }
    };

    private static void accumulateChildAcrossColumns(
            View child,
            float cLeft,
            float cTop,
            float[] colZLeft,
            float[] colZRight,
            float zoneTop,
            float zoneBottom,
            float[] colZoneArea,
            float[] colBase,
            float[] colOutSum,
            float[] colOutCov,
            @Nullable Theme.ResourcesProvider rp,
            int depth
    ) {
        final float cw = child.getWidth();
        final float ch = child.getHeight();
        final float cAlpha = child.getAlpha();
        final float olTop = Math.max(zoneTop, cTop);
        final float obBot = Math.min(zoneBottom, cTop + ch);
        if (obBot <= olTop) {
            return;
        }
        final float ovH = obBot - olTop;

        if (child instanceof ChatMessageCell) {
            final ChatMessageCell cell = (ChatMessageCell) child;
            final MessageObject msg = cell.getMessageObject();
            final boolean isOut = msg != null && msg.isOutOwner();

            final float[] tempSum = COL_FLOAT_SCRATCH_5.get();
            for (int i = 0; i < BAND_COLS; i++) {
                tempSum[i] = colBase[i];
            }

            // 1. Incoming avatar
            final ImageReceiver avatar = cell.getAvatarImage();
            if (avatar != null && avatar.getVisible() && avatar.getImageWidth() > 0 && avatar.getImageHeight() > 0) {
                final float al = cLeft + avatar.getImageX();
                final float at = cTop + avatar.getImageY();
                final float ar = cLeft + avatar.getImageX2();
                final float ab = cTop + avatar.getImageY2();
                if (ab > zoneTop && at < zoneBottom) {
                    final Bitmap bmp = resolveReadableBitmap(avatar);
                    final int[] grid = bmp != null ? BITMAP_GRID_SCRATCH.get() : null;
                    if (bmp != null && grid != null && getOrSampleBitmapGrid(bmp, bmp.getWidth(), bmp.getHeight(), grid)) {
                        for (int i = 0; i < BAND_COLS; i++) {
                            final float ol = Math.max(colZLeft[i], al);
                            final float or = Math.min(colZRight[i], ar);
                            final float ot = Math.max(zoneTop, at);
                            final float ob = Math.min(zoneBottom, ab);
                            if (or > ol && ob > ot) {
                                final float avCov = MathUtils.clamp((((or - ol) * (ob - ot)) / colZoneArea[i]) * 0.8f, 0f, 1f);
                                final float rx0 = MathUtils.clamp((ol - al) / Math.max(1f, ar - al), 0f, 1f);
                                final float ry0 = MathUtils.clamp((ot - at) / Math.max(1f, ab - at), 0f, 1f);
                                final float rx1 = MathUtils.clamp((or - al) / Math.max(1f, ar - al), 0f, 1f);
                                final float ry1 = MathUtils.clamp((ob - at) / Math.max(1f, ab - at), 0f, 1f);
                                final float aLuma = sampleCachedGridRegion(grid, rx0, ry0, rx1, ry1, tempSum[i]);
                                tempSum[i] = aLuma * avCov + tempSum[i] * (1f - avCov);
                            }
                        }
                    }
                }
            }

            // 2. Bubble layer (single Theme lookup)
            if (cell.currentBackgroundDrawable != null && (msg == null || !msg.shouldDrawWithoutBackground())) {
                final float bl = cLeft + cell.getBackgroundDrawableLeft();
                final float bt = cTop + cell.getBackgroundDrawableTop();
                final float br = cLeft + cell.getBackgroundDrawableRight();
                final float bb = cTop + cell.getBackgroundDrawableBottom();
                if (br > bl && bb > bt && bb > zoneTop && bt < zoneBottom) {
                    final int primary = Theme.getColor(isOut ? Theme.key_chat_outBubble : Theme.key_chat_inBubble, rp);
                    final int grad1 = isOut ? Theme.getColor(Theme.key_chat_outBubbleGradient1, rp) : 0;
                    final boolean hasGrad = isOut && Color.alpha(grad1) > 12;
                    final float ot = Math.max(zoneTop, bt);
                    final float ob = Math.min(zoneBottom, bb);
                    for (int i = 0; i < BAND_COLS; i++) {
                        final float ol = Math.max(colZLeft[i], bl);
                        final float or = Math.min(colZRight[i], br);
                        if (or > ol && ob > ot) {
                            final float cov = MathUtils.clamp(((or - ol) * (ob - ot)) / colZoneArea[i], 0f, 1f);
                            float bubbleLuma = computeColorContrastLuminance(primary, colBase[i]);
                            if (hasGrad) {
                                bubbleLuma = (bubbleLuma + computeColorContrastLuminance(grad1, colBase[i])) * 0.5f;
                            }
                            tempSum[i] = bubbleLuma * cov + tempSum[i] * (1f - cov);
                        }
                    }
                }
            }

            // 3. Primary photo/video
            final ImageReceiver photo = cell.getPhotoImage();
            if (photo != null && (photo.getVisible() || (msg != null && msg.isRoundVideo()))) {
                final float pl = cLeft + photo.getImageX();
                final float pt = cTop + photo.getImageY();
                final float pr = cLeft + photo.getImageX2();
                final float pb = cTop + photo.getImageY2();
                if (pr > pl && pb > pt && pb > zoneTop && pt < zoneBottom) {
                    final Bitmap bmp = resolveReadableBitmap(photo);
                    final int[] grid = bmp != null ? BITMAP_GRID_SCRATCH.get() : null;
                    final boolean hasBmp = bmp != null && grid != null && getOrSampleBitmapGrid(bmp, bmp.getWidth(), bmp.getHeight(), grid);
                    final boolean isRound = msg != null && msg.isRoundVideo();
                    final boolean isVideoFallback = !hasBmp && msg != null && (msg.isVideo() || isRound);
                    if (hasBmp || isVideoFallback) {
                        final float ot = Math.max(zoneTop, pt);
                        final float ob = Math.min(zoneBottom, pb);
                        for (int i = 0; i < BAND_COLS; i++) {
                            final float ol = Math.max(colZLeft[i], pl);
                            final float or = Math.min(colZRight[i], pr);
                            if (or > ol && ob > ot) {
                                float imgCov = MathUtils.clamp(((or - ol) * (ob - ot)) / colZoneArea[i], 0f, 1f);
                                if (isRound) {
                                    final float cx = (pl + pr) * 0.5f;
                                    final float cy = (pt + pb) * 0.5f;
                                    final float radius = Math.min(pr - pl, pb - pt) * 0.5f;
                                    final float nearX = MathUtils.clamp(cx, ol, or);
                                    final float nearY = MathUtils.clamp(cy, ot, ob);
                                    final float dist2 = (nearX - cx) * (nearX - cx) + (nearY - cy) * (nearY - cy);
                                    if (dist2 > radius * radius) {
                                        imgCov = 0f;
                                    } else {
                                        final float midX = (ol + or) * 0.5f;
                                        final float midY = (ot + ob) * 0.5f;
                                        final float centerDist = (float) Math.hypot(midX - cx, midY - cy);
                                        imgCov *= MathUtils.clamp(1.15f - centerDist / Math.max(1f, radius), 0.25f, 1f);
                                    }
                                }
                                if (imgCov > 0.01f) {
                                    if (hasBmp) {
                                        final float rx0 = MathUtils.clamp((ol - pl) / (pr - pl), 0f, 1f);
                                        final float ry0 = MathUtils.clamp((ot - pt) / (pb - pt), 0f, 1f);
                                        final float rx1 = MathUtils.clamp((or - pl) / (pr - pl), 0f, 1f);
                                        final float ry1 = MathUtils.clamp((ob - pt) / (pb - pt), 0f, 1f);
                                        final float bmpLuma = sampleCachedGridRegion(grid, rx0, ry0, rx1, ry1, tempSum[i]);
                                        tempSum[i] = bmpLuma * imgCov + tempSum[i] * (1f - imgCov);
                                    } else {
                                        final float darkFloor = Math.min(tempSum[i], 0.20f);
                                        tempSum[i] = darkFloor * imgCov + tempSum[i] * (1f - imgCov);
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Reply thumbnail
            final ImageReceiver replyImg = cell.replyImageReceiver;
            if (replyImg != null && replyImg.getVisible() && replyImg.hasImageSet() && replyImg.getImageWidth() > 0 && replyImg.getImageHeight() > 0) {
                final float rl = cLeft + replyImg.getImageX();
                final float rt = cTop + replyImg.getImageY();
                final float rr = cLeft + replyImg.getImageX2();
                final float rb = cTop + replyImg.getImageY2();
                if (rr > rl && rb > rt && rb > zoneTop && rt < zoneBottom) {
                    final Bitmap bmp = resolveReadableBitmap(replyImg);
                    final int[] grid = bmp != null ? BITMAP_GRID_SCRATCH.get() : null;
                    if (bmp != null && grid != null && getOrSampleBitmapGrid(bmp, bmp.getWidth(), bmp.getHeight(), grid)) {
                        final float ot = Math.max(zoneTop, rt);
                        final float ob = Math.min(zoneBottom, rb);
                        for (int i = 0; i < BAND_COLS; i++) {
                            final float ol = Math.max(colZLeft[i], rl);
                            final float or = Math.min(colZRight[i], rr);
                            if (or > ol && ob > ot) {
                                final float rCov = MathUtils.clamp(((or - ol) * (ob - ot)) / colZoneArea[i], 0f, 1f);
                                final float rx0 = MathUtils.clamp((ol - rl) / (rr - rl), 0f, 1f);
                                final float ry0 = MathUtils.clamp((ot - rt) / (rb - rt), 0f, 1f);
                                final float rx1 = MathUtils.clamp((or - rl) / (rr - rl), 0f, 1f);
                                final float ry1 = MathUtils.clamp((ob - rt) / (rb - rt), 0f, 1f);
                                final float rLuma = sampleCachedGridRegion(grid, rx0, ry0, rx1, ry1, tempSum[i]);
                                tempSum[i] = rLuma * rCov + tempSum[i] * (1f - rCov);
                            }
                        }
                    }
                }
            }

            for (int i = 0; i < BAND_COLS; i++) {
                final float ol = Math.max(colZLeft[i], cLeft);
                final float or = Math.min(colZRight[i], cLeft + cw);
                if (or > ol) {
                    final float cov = MathUtils.clamp(((or - ol) * ovH * cAlpha) / colZoneArea[i], 0f, 1f);
                    if (cov > 0.005f) {
                        colOutSum[i] += tempSum[i] * cov;
                        colOutCov[i] += cov;
                    }
                }
            }
            return;
        }

        if (child instanceof ChatActionCell) {
            final ChatActionCell actionCell = (ChatActionCell) child;
            final float pl = cLeft + actionCell.getBoundsLeft();
            final float pr = cLeft + actionCell.getBoundsRight();
            final int serviceBg = Theme.getColor(Theme.key_chat_serviceBackground, rp);
            for (int i = 0; i < BAND_COLS; i++) {
                final float ol = Math.max(colZLeft[i], cLeft);
                final float or = Math.min(colZRight[i], cLeft + cw);
                if (or <= ol) {
                    continue;
                }
                final float childCov = MathUtils.clamp(((or - ol) * ovH * cAlpha) / colZoneArea[i], 0f, 1f);
                if (childCov <= 0.005f) {
                    continue;
                }
                final float bandW = Math.max(1f, or - ol);
                final float pillOverlapW = Math.max(0f, Math.min(or, pr) - Math.max(ol, pl));
                final float pillCov = MathUtils.clamp(pillOverlapW / bandW, 0f, 1f);
                final float sampleLuma = pillCov > 0.05f
                        ? (computeColorContrastLuminance(serviceBg, colBase[i]) * pillCov + colBase[i] * (1f - pillCov))
                        : colBase[i];
                colOutSum[i] += sampleLuma * childCov;
                colOutCov[i] += childCov;
            }
            return;
        }

        // Standard background & direct images for Views / ViewGroups
        final Drawable bg = child.getBackground();
        final Bitmap imgBmp;
        if (child instanceof BackupImageView) {
            imgBmp = resolveReadableBitmap(((BackupImageView) child).getImageReceiver());
        } else if (child instanceof ImageView && ((ImageView) child).getDrawable() instanceof BitmapDrawable) {
            final Bitmap dBmp = ((BitmapDrawable) ((ImageView) child).getDrawable()).getBitmap();
            imgBmp = isSampleableBitmap(dBmp) ? dBmp : null;
        } else {
            imgBmp = null;
        }
        final int[] grid = imgBmp != null ? BITMAP_GRID_SCRATCH.get() : null;
        final boolean hasImg = imgBmp != null && grid != null && getOrSampleBitmapGrid(imgBmp, imgBmp.getWidth(), imgBmp.getHeight(), grid);

        float bgFlatLuma = -1f;
        boolean bgRegionVaries = false;
        if (bg instanceof ColorDrawable) {
            final int col = ((ColorDrawable) bg).getColor();
            if (Color.alpha(col) > 4) {
                bgFlatLuma = computeColorContrastLuminance(col, colBase[0]);
            }
        } else if (bg != null) {
            bgRegionVaries = true;
        }

        final float[] localSurface = depth == 0 ? COL_FLOAT_SCRATCH_5.get() : COL_FLOAT_SCRATCH_DEPTH1.get();
        for (int i = 0; i < BAND_COLS; i++) {
            final float ol = Math.max(colZLeft[i], cLeft);
            final float or = Math.min(colZRight[i], cLeft + cw);
            if (or <= ol) {
                localSurface[i] = colBase[i];
                continue;
            }
            float sLuma = colBase[i];
            if (bgFlatLuma >= 0f) {
                sLuma = bgFlatLuma;
            } else if (bgRegionVaries) {
                final float bgL = extractDrawableLuminance(bg, ol - cLeft, olTop - cTop, or - cLeft, obBot - cTop, (int) cw, (int) ch, colBase[i]);
                if (bgL >= 0f) {
                    sLuma = bgL;
                }
            }
            if (hasImg) {
                if (child instanceof BackupImageView) {
                    final ImageReceiver rec = ((BackupImageView) child).getImageReceiver();
                    final float il = cLeft + rec.getImageX();
                    final float it = cTop + rec.getImageY();
                    final float ir = cLeft + rec.getImageX2();
                    final float ib = cTop + rec.getImageY2();
                    final float iol = Math.max(ol, il);
                    final float ior = Math.min(or, ir);
                    final float iot = Math.max(olTop, it);
                    final float iob = Math.min(obBot, ib);
                    if (ior > iol && iob > iot && ir > il && ib > it) {
                        final float cov = MathUtils.clamp(((ior - iol) * (iob - iot)) / Math.max(1f, (or - ol) * ovH), 0f, 1f);
                        final float bmpL = sampleCachedGridRegion(
                                grid,
                                MathUtils.clamp((iol - il) / (ir - il), 0f, 1f),
                                MathUtils.clamp((iot - it) / (ib - it), 0f, 1f),
                                MathUtils.clamp((ior - il) / (ir - il), 0f, 1f),
                                MathUtils.clamp((iob - it) / (ib - it), 0f, 1f),
                                sLuma
                        );
                        sLuma = bmpL * cov + sLuma * (1f - cov);
                    }
                } else {
                    sLuma = sampleCachedGridRegion(
                            grid,
                            MathUtils.clamp((ol - cLeft) / Math.max(1f, cw), 0f, 1f),
                            MathUtils.clamp((olTop - cTop) / Math.max(1f, ch), 0f, 1f),
                            MathUtils.clamp((or - cLeft) / Math.max(1f, cw), 0f, 1f),
                            MathUtils.clamp((obBot - cTop) / Math.max(1f, ch), 0f, 1f),
                            sLuma
                    );
                }
            }
            localSurface[i] = sLuma;
        }

        if (child instanceof ViewGroup && depth == 0) {
            final ViewGroup group = (ViewGroup) child;
            final int subCount = group.getChildCount();
            final float[] subSum = COL_FLOAT_SCRATCH_SUB_SUM.get();
            final float[] subCov = COL_FLOAT_SCRATCH_SUB_COV.get();
            for (int i = 0; i < BAND_COLS; i++) {
                subSum[i] = 0f;
                subCov[i] = 0f;
            }
            for (int sIdx = 0; sIdx < subCount; sIdx++) {
                final View sub = group.getChildAt(sIdx);
                if (sub == null || sub.getVisibility() != View.VISIBLE || sub.getAlpha() <= 0.05f || sub.getWidth() <= 0 || sub.getHeight() <= 0) {
                    continue;
                }
                final float st = cTop + sub.getY();
                if (st >= zoneBottom || st + sub.getHeight() <= zoneTop) {
                    continue;
                }
                final Drawable subBg = sub.getBackground();
                if (sub instanceof BackupImageView || sub instanceof ImageView || subBg != null) {
                    accumulateChildAcrossColumns(
                            sub,
                            cLeft + sub.getX(),
                            st,
                            colZLeft,
                            colZRight,
                            zoneTop,
                            zoneBottom,
                            colZoneArea,
                            localSurface,
                            subSum,
                            subCov,
                            rp,
                            1
                    );
                }
            }
            for (int i = 0; i < BAND_COLS; i++) {
                if (subCov[i] > 0.02f) {
                    final float normSubCov = MathUtils.clamp(subCov[i], 0f, 1f);
                    final float subLuma = subSum[i] / subCov[i];
                    localSurface[i] = subLuma * normSubCov + localSurface[i] * (1f - normSubCov);
                }
            }
        }

        for (int i = 0; i < BAND_COLS; i++) {
            final float ol = Math.max(colZLeft[i], cLeft);
            final float or = Math.min(colZRight[i], cLeft + cw);
            if (or > ol) {
                final float cov = MathUtils.clamp(((or - ol) * ovH * cAlpha) / colZoneArea[i], 0f, 1f);
                if (cov > 0.005f) {
                    colOutSum[i] += localSurface[i] * cov;
                    colOutCov[i] += cov;
                }
            }
        }
    }

    /**
     * Evaluates N horizontal columns across a text element in a single traversal pass so letters crossing dark/light boundaries
     * dynamically receive per-column contrasting colors via a horizontal {@link android.graphics.LinearGradient}.
     * Performs zero draw-loop allocations.
     */
    public static void computeHorizontalAdaptiveBand(
            @Nullable View hostView,
            @Nullable ViewGroup listViewOrContainer,
            float localLeft,
            float localTop,
            float localRight,
            float localBottom,
            int glassBgColor,
            int baseColor,
            @Nullable GlassSource backdropSource,
            @Nullable Drawable backdropDrawable,
            int viewportW,
            int viewportH,
            float fallbackBgLuma,
            @Nullable Theme.ResourcesProvider rp,
            boolean isSubtitle,
            boolean isAccent,
            boolean liquidShaderActive,
            @NonNull HorizontalAdaptiveBand outBand
    ) {
        final float spanW = localRight - localLeft;
        final float spanH = localBottom - localTop;
        if (hostView == null || spanW <= 1f || spanH <= 1f) {
            outBand.useGradient = false;
            outBand.solidColor = baseColor;
            outBand.haloStrength = 0f;
            outBand.avgInvertFactor = 0f;
            outBand.gradientWidth = 0;
            outBand.avgUnderLuma = MathUtils.clamp(fallbackBgLuma, 0f, 1f);
            outBand.avgWcagLuma = computeCompositeWcagLuminance(glassBgColor, outBand.avgUnderLuma);
            outBand.minContrastRatio = computeContrastRatio(baseColor, outBand.avgWcagLuma);
            return;
        }

        final float clampedFallback = MathUtils.clamp(fallbackBgLuma, 0f, 1f);
        if (!GlassContrastConfig.isEnabled()
                || (!GlassContrastConfig.isWorkWithoutBlur() && !GlassEngine.getCurrentGlassSettings().isBlurEnabled)) {
            outBand.useGradient = false;
            outBand.solidColor = baseColor;
            outBand.haloStrength = 0f;
            outBand.avgInvertFactor = 0f;
            outBand.gradientWidth = 0;
            outBand.avgUnderLuma = clampedFallback;
            outBand.avgWcagLuma = computeCompositeWcagLuminance(glassBgColor, clampedFallback);
            outBand.minWcagLuma = outBand.avgWcagLuma;
            outBand.maxWcagLuma = outBand.avgWcagLuma;
            outBand.minContrastRatio = computeContrastRatio(baseColor, outBand.avgWcagLuma);
            for (int i = 0; i < BAND_COLS; i++) {
                outBand.colors[i] = baseColor;
                outBand.columnEffSrgb[i] = clampedFallback;
            }
            outBand.initialized = true;
            return;
        }

        final float offsetX = listViewOrContainer != null ? getRelOffsetX(hostView, listViewOrContainer) : getWindowX(hostView);
        final float offsetY = listViewOrContainer != null ? getRelOffsetY(hostView, listViewOrContainer) : getWindowY(hostView);
        final float zoneTop = offsetY + localTop;
        final float zoneBottom = offsetY + localBottom;
        final float bandZoneLeft = offsetX + localLeft;
        final float bandZoneRight = offsetX + localRight;
        final boolean hasBackdrop = backdropSource != null || backdropDrawable != null;
        final int refW = viewportW > 0 ? viewportW : (listViewOrContainer != null && listViewOrContainer.getWidth() > 0 ? listViewOrContainer.getWidth() : 1080);
        final int refH = viewportH > 0 ? viewportH : (listViewOrContainer != null && listViewOrContainer.getHeight() > 0 ? listViewOrContainer.getHeight() : 1920);
        final float ry0 = MathUtils.clamp(zoneTop / Math.max(1f, refH), 0f, 1f);
        final float ry1 = MathUtils.clamp(zoneBottom / Math.max(1f, refH), 0f, 1f);

        final RecyclerListView parentList = listViewOrContainer instanceof RecyclerListView ? (RecyclerListView) listViewOrContainer : null;
        final boolean hasSectionDecoration = parentList != null && parentList.hasSections();
        final float sectionBackdrop = hasSectionDecoration
                ? computeLuminance(parentList.getSectionsBackdropColor())
                : clampedFallback;

        final float[] colZLeft = COL_FLOAT_SCRATCH_0.get();
        final float[] colZRight = COL_FLOAT_SCRATCH_1.get();
        final float[] colZoneArea = COL_FLOAT_SCRATCH_2.get();
        final float[] colBase = COL_FLOAT_SCRATCH_3.get();
        final float[] colOutSum = COL_FLOAT_SCRATCH_4.get();

        final float colHalf = Math.max(AndroidUtilities.dpf2(6f), spanW / (BAND_COLS * 1.4f));
        for (int i = 0; i < BAND_COLS; i++) {
            final float frac = i / (float) (BAND_COLS - 1);
            final float cx = localLeft + spanW * frac;
            final float sLeft = Math.max(localLeft, cx - colHalf);
            final float sRight = Math.max(sLeft + 1f, Math.min(localRight, cx + colHalf));
            colZLeft[i] = offsetX + sLeft;
            colZRight[i] = offsetX + sRight;
            colZoneArea[i] = Math.max(1f, (colZRight[i] - colZLeft[i]) * (zoneBottom - zoneTop));
            colOutSum[i] = 0f;
            if (hasSectionDecoration) {
                colBase[i] = sectionBackdrop;
            } else if (hasBackdrop) {
                final float rx0 = MathUtils.clamp(colZLeft[i] / Math.max(1f, refW), 0f, 1f);
                final float rx1 = MathUtils.clamp(colZRight[i] / Math.max(1f, refW), 0f, 1f);
                colBase[i] = estimateBackdropLuminanceInRegion(backdropSource, backdropDrawable, rx0, ry0, rx1, ry1, clampedFallback);
            } else {
                colBase[i] = clampedFallback;
            }
        }

        // Track per-column coverage in columnEffSrgb temporarily (zero extra ThreadLocal array)
        final float[] colOutCov = outBand.columnEffSrgb;
        for (int i = 0; i < BAND_COLS; i++) {
            colOutCov[i] = 0f;
        }

        if (listViewOrContainer != null && listViewOrContainer.getChildCount() > 0) {
            final int childCount = listViewOrContainer.getChildCount();
            final int secPad = hasSectionDecoration ? parentList.getSectionHorizontalPadding() : 0;
            final float secLeft = secPad;
            final float secRight = hasSectionDecoration ? Math.max(secLeft, parentList.getWidth() - secPad) : 0f;
            final int secSurfColor = hasSectionDecoration ? parentList.getSectionSurfaceColor() : 0;
            final float[] sectionColBase = COL_FLOAT_SCRATCH_SECTION.get();

            for (int cIdx = 0; cIdx < childCount; cIdx++) {
                final View child = listViewOrContainer.getChildAt(cIdx);
                if (child == null || child == hostView || child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0.05f) {
                    continue;
                }
                final int cw = child.getWidth();
                final int ch = child.getHeight();
                if (cw <= 0 || ch <= 0) {
                    continue;
                }
                final float cTop = child.getY();
                if (cTop >= zoneBottom || cTop + ch <= zoneTop) {
                    continue;
                }
                final float cLeft = child.getX();
                if (cLeft >= bandZoneRight || cLeft + cw <= bandZoneLeft) {
                    continue;
                }

                // Adjust section surface base in dedicated scratch without mutating colBase
                final float[] childColBase;
                if (hasSectionDecoration && parentList.isVisualSectionChild(child)) {
                    final float cardLuma = computeColorContrastLuminance(secSurfColor, sectionBackdrop);
                    for (int i = 0; i < BAND_COLS; i++) {
                        final float ol = Math.max(colZLeft[i], cLeft);
                        final float or = Math.min(colZRight[i], cLeft + cw);
                        if (or > ol) {
                            final float secOvW = Math.max(0f, Math.min(or, secRight) - Math.max(ol, secLeft));
                            final float secCov = MathUtils.clamp(secOvW / Math.max(1f, or - ol), 0f, 1f);
                            sectionColBase[i] = cardLuma * secCov + sectionBackdrop * (1f - secCov);
                        } else {
                            sectionColBase[i] = sectionBackdrop;
                        }
                    }
                    childColBase = sectionColBase;
                } else {
                    childColBase = colBase;
                }

                accumulateChildAcrossColumns(
                        child, cLeft, cTop,
                        colZLeft, colZRight, zoneTop, zoneBottom, colZoneArea,
                        childColBase, colOutSum, colOutCov, rp, 0
                );
            }
        }

        final float[] rawUnder = COL_FLOAT_SCRATCH_0.get();
        final float[] rawWcag = COL_FLOAT_SCRATCH_1.get();
        float underSum = 0f;
        for (int i = 0; i < BAND_COLS; i++) {
            final float cov = colOutCov[i];
            final float baseBg = hasSectionDecoration ? sectionBackdrop : colBase[i];
            final float under;
            if (cov <= 0.02f) {
                under = baseBg;
            } else {
                final float normCov = MathUtils.clamp(cov, 0f, 1f);
                final float measured = colOutSum[i] / cov;
                under = MathUtils.clamp(measured * normCov + baseBg * (1f - normCov), 0f, 1f);
            }
            rawUnder[i] = under;
            underSum += under;
            outBand.columnEffSrgb[i] = computeEffectiveGlassLuminance(glassBgColor, under, liquidShaderActive);
            rawWcag[i] = computeCompositeWcagLuminance(glassBgColor, under);
        }

        // Optional horizontal softness smoothing between neighboring columns
        final float softness = GlassContrastConfig.getGradientSoftness();
        final float[] smoothedWcag = COL_FLOAT_SCRATCH_2.get();
        if (softness > 0.01f) {
            final float k = softness * 0.28f;
            for (int i = 0; i < BAND_COLS; i++) {
                final float prev = i > 0 ? rawWcag[i - 1] : rawWcag[i];
                final float next = i < BAND_COLS - 1 ? rawWcag[i + 1] : rawWcag[i];
                smoothedWcag[i] = rawWcag[i] * (1f - 2f * k) + (prev + next) * k;
            }
        } else {
            System.arraycopy(rawWcag, 0, smoothedWcag, 0, BAND_COLS);
        }

        final float crossover = GlassContrastConfig.getEffectiveCrossoverWcag();
        float minWcag = 1f;
        float maxWcag = 0f;
        float sumWcag = 0f;
        float minCr = 21f;
        int darkCount = 0;
        int lightCount = 0;

        for (int i = 0; i < BAND_COLS; i++) {
            final float wcag = smoothedWcag[i];
            sumWcag += wcag;
            if (wcag < minWcag) minWcag = wcag;
            if (wcag > maxWcag) maxWcag = wcag;

            final int prevCol = outBand.initialized ? outBand.colors[i] : 0;
            final int colColor = resolveAdaptiveColorFromWcag(baseColor, wcag, prevCol, isSubtitle, isAccent);
            outBand.colors[i] = colColor;
            final float colCr = computeContrastRatio(colColor, wcag);
            if (colCr < minCr) {
                minCr = colCr;
            }
            if (computeRelativeLuminance(colColor) < crossover) {
                darkCount++;
            } else {
                lightCount++;
            }
        }

        final float avgWcag = sumWcag / BAND_COLS;
        final int prevSolid = outBand.initialized ? outBand.solidColor : 0;
        final int uniformColor = resolveAdaptiveColorFromWcag(baseColor, avgWcag, prevSolid, isSubtitle, isAccent);
        final boolean baseIsDark = computeRelativeLuminance(baseColor) < crossover;
        final boolean avgIsDark = computeRelativeLuminance(uniformColor) < crossover;
        outBand.avgInvertFactor = (baseIsDark != avgIsDark) ? 1f : (uniformColor != baseColor ? 0.6f : 0f);

        final boolean mixedZones = GlassContrastConfig.isGradientEnabled()
                && darkCount > 0 && lightCount > 0
                && spanW >= AndroidUtilities.dp(GlassContrastConfig.getGradientMinSpanDp())
                && (maxWcag - minWcag) >= GlassContrastConfig.getGradientSensitivityDelta();

        outBand.useGradient = mixedZones;
        outBand.solidColor = uniformColor;
        outBand.gradientWidth = Math.max(1, Math.round(spanW));
        outBand.avgUnderLuma = underSum / BAND_COLS;
        outBand.avgWcagLuma = avgWcag;
        outBand.minWcagLuma = minWcag;
        outBand.maxWcagLuma = maxWcag;
        outBand.minContrastRatio = mixedZones ? minCr : computeContrastRatio(uniformColor, avgWcag);

        final int haloMode = GlassContrastConfig.getHaloMode();
        if (haloMode == GlassContrastConfig.HALO_MODE_OFF) {
            outBand.haloStrength = 0f;
        } else if (mixedZones && GlassContrastConfig.isSuppressMixedHalo()) {
            outBand.haloStrength = 0f;
        } else if (haloMode == GlassContrastConfig.HALO_MODE_ALWAYS) {
            outBand.haloStrength = 0.85f;
        } else if (haloMode == GlassContrastConfig.HALO_MODE_DARK_AND_MIXED) {
            outBand.haloStrength = (mixedZones || avgWcag < crossover + 0.08f) ? 0.72f : 0f;
        } else {
            outBand.haloStrength = mixedZones
                    ? 0.75f
                    : ((avgWcag > (crossover - 0.07f) && avgWcag < (crossover + 0.11f)) ? 0.65f : 0f);
        }
        outBand.initialized = true;
    }

    public static int computeContainerScrollSignature(@Nullable ViewGroup container) {
        int sig = GlassContrastConfig.getGenerationId() * 31 + GlassEngine.getGlassSettingsGenerationId();
        if (container == null) {
            return sig;
        }
        final int count = container.getChildCount();
        final int stepPx = Math.max(1, AndroidUtilities.dp(6));
        sig = sig * 31 + count * 31 + (container.getScrollY() / stepPx);
        if (count > 0) {
            final View first = container.getChildAt(0);
            if (first != null) {
                sig = sig * 31 + Math.round(first.getY() / stepPx);
                sig = sig * 31 + System.identityHashCode(first);
            }
            if (count > 1) {
                final View last = container.getChildAt(count - 1);
                if (last != null) {
                    sig = sig * 31 + Math.round(last.getY() / stepPx);
                    sig = sig * 31 + System.identityHashCode(last);
                }
            }
        }
        return sig;
    }

    private static float crispContrastCurve(float t) {
        final float clamped = MathUtils.clamp(t, 0f, 1f);
        // Compress mid-gray crossing so text switches cleanly without lingering at unreadable 50% gray.
        return clamped * clamped * (3f - 2f * clamped);
    }

    public static int blendAdaptiveTextColor(int baseTextColor, float invertFactor, boolean isSubtitle) {
        if (invertFactor <= 0.001f) {
            return baseTextColor;
        }
        final boolean baseIsDark = computeRelativeLuminance(baseTextColor) < GlassContrastConfig.getEffectiveCrossoverWcag();
        final int oppositeColor = baseIsDark
                ? (isSubtitle ? ADAPTIVE_LIGHT_SUBTITLE : ADAPTIVE_LIGHT_TEXT)
                : (isSubtitle ? ADAPTIVE_DARK_SUBTITLE : ADAPTIVE_DARK_TEXT);
        return ColorUtils.blendARGB(baseTextColor, oppositeColor, crispContrastCurve(invertFactor));
    }

    public static int blendAdaptiveHintColor(int baseHintColor, float invertFactor) {
        if (invertFactor <= 0.001f) {
            return baseHintColor;
        }
        final boolean baseIsDark = computeRelativeLuminance(baseHintColor) < GlassContrastConfig.getEffectiveCrossoverWcag();
        final int oppositeColor = baseIsDark ? ADAPTIVE_LIGHT_HINT : ADAPTIVE_DARK_HINT;
        return ColorUtils.blendARGB(baseHintColor, oppositeColor, crispContrastCurve(invertFactor));
    }

    public static int blendAdaptiveIconColor(int baseIconColor, float invertFactor) {
        if (invertFactor <= 0.001f) {
            return baseIconColor;
        }
        final boolean baseIsDark = computeRelativeLuminance(baseIconColor) < GlassContrastConfig.getEffectiveCrossoverWcag();
        final int oppositeColor = baseIsDark ? ADAPTIVE_LIGHT_TEXT : ADAPTIVE_DARK_TEXT;
        return ColorUtils.blendARGB(baseIconColor, oppositeColor, crispContrastCurve(invertFactor));
    }

    public static int blendAdaptiveAccentColor(int baseAccentColor, float invertFactor) {
        if (invertFactor <= 0.001f) {
            return baseAccentColor;
        }
        final boolean baseIsDark = computeRelativeLuminance(baseAccentColor) < GlassContrastConfig.getEffectiveCrossoverWcag();
        final float keep = GlassContrastConfig.getAccentPreservation();
        final int boostedTarget = baseIsDark
                ? ColorUtils.blendARGB(baseAccentColor, Color.WHITE, 0.65f + (1f - keep) * 0.25f)
                : ColorUtils.blendARGB(baseAccentColor, 0xFF0A2444, 0.60f + (1f - keep) * 0.25f);
        return ColorUtils.blendARGB(baseAccentColor, boostedTarget, MathUtils.clamp(invertFactor, 0f, 1f));
    }

    public static void applyOpticalTextHalo(@Nullable TextPaint paint, int textColor, boolean enabled) {
        applyOpticalTextHalo(paint, textColor, enabled ? 0.60f : 0f);
    }

    public static void applyOpticalTextHalo(@Nullable TextPaint paint, int textColor, float strength) {
        if (paint == null) {
            return;
        }
        if (GlassContrastConfig.getHaloMode() == GlassContrastConfig.HALO_MODE_OFF) {
            paint.clearShadowLayer();
            return;
        }
        final int alpha = Color.alpha(textColor);
        final float clamped = MathUtils.clamp(strength * GlassContrastConfig.getHaloStrength(), 0f, 1f);
        if (clamped < 0.05f || alpha == 0) {
            paint.clearShadowLayer();
            return;
        }
        final boolean isDarkText = computeRelativeLuminance(textColor) < GlassContrastConfig.getEffectiveCrossoverWcag();
        final int maxHaloAlpha = isDarkText ? 0x7A : 0x86;
        final int haloAlpha = Math.round(maxHaloAlpha * clamped * (alpha / 255f));
        final int haloColor = ColorUtils.setAlphaComponent(isDarkText ? Color.WHITE : Color.BLACK, haloAlpha);
        final float radiusDp = GlassContrastConfig.getHaloRadiusDp();
        final float radius = AndroidUtilities.dpf2(radiusDp * (0.65f + 0.55f * clamped));
        final float dy = AndroidUtilities.dpf2(0.25f + 0.30f * clamped);
        paint.setShadowLayer(radius, 0f, dy, haloColor);
    }
}
