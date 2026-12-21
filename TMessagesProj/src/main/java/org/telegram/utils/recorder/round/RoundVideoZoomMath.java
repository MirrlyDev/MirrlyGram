package org.telegram.utils.recorder.round;

import android.graphics.Rect;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Pure math and decision helpers for Camera2/OpenGL zoom splitting,
 * even-aligned crop bounds, runtime HAL zoom verification, and ultrawide lens matching.
 */
final class RoundVideoZoomMath {

    static final float BACK_EXTENDED_MAX_ZOOM_RATIO = 10f;
    static final float FRONT_EXTENDED_MAX_ZOOM_RATIO = 4f;
    private static final float ULTRAWIDE_THRESHOLD = 0.98f;
    private static final float HARDWARE_VERIFY_HIGH_THRESHOLD = 1.12f;
    private static final float HARDWARE_VERIFY_LOW_THRESHOLD = 0.85f;
    private static final long MIN_ULTRAWIDE_CORRECTION_PIXELS = 4_000_000L;
    private static final float MAX_OPTICAL_BRIDGE_SCALE = 1.85f;
    private static final float SWITCH_SETTLE_OVERZOOM = 0.06f;

    static final class ZoomTargets {
        final float hardwareZoomRatio;
        final float digitalZoomRatio;

        ZoomTargets(float hardwareZoomRatio, float digitalZoomRatio) {
            this.hardwareZoomRatio = hardwareZoomRatio;
            this.digitalZoomRatio = digitalZoomRatio;
        }
    }

    static final class SwitchScalePair {
        final float oldScale;
        final float newScale;

        SwitchScalePair(float oldScale, float newScale) {
            this.oldScale = oldScale;
            this.newScale = newScale;
        }
    }

    private RoundVideoZoomMath() {
    }

    /**
     * Splits a UI {@code requestedZoomRatio} into the Camera2 hardware target and the OpenGL
     * digital zoom scale. Keeps logical &lt; 1x ultrawide available even when >= 1x hardware
     * zoom is bypassed (e.g. {@link RoundVideoSession.ZoomMode#GL_ONLY} or broken HAL).
     */
    @NonNull
    static ZoomTargets computeZoomTargets(
            float requestedZoomRatio,
            float activeLensNominalRatio,
            float logicalMinZoomRatio,
            float hardwareMaxZoomRatio,
            boolean allowHardwareZoom,
            boolean allowLogicalUltraWide
    ) {
        float safeHwMax = Math.max(1f, hardwareMaxZoomRatio);
        if (activeLensNominalRatio > 0.01f && activeLensNominalRatio < ULTRAWIDE_THRESHOLD) {
            float sensorTotal = Math.max(1f, requestedZoomRatio / activeLensNominalRatio);
            float hw = allowHardwareZoom ? clamp(sensorTotal, 1f, safeHwMax) : 1f;
            float digital = Math.max(1f, sensorTotal / hw);
            return new ZoomTargets(hw, digital);
        }
        if (requestedZoomRatio < ULTRAWIDE_THRESHOLD) {
            float hw = (allowLogicalUltraWide && logicalMinZoomRatio < ULTRAWIDE_THRESHOLD)
                    ? clamp(requestedZoomRatio, Math.max(0.35f, logicalMinZoomRatio), 1f)
                    : 1f;
            return new ZoomTargets(hw, 1f);
        }
        float hw = allowHardwareZoom ? clamp(requestedZoomRatio, 1f, safeHwMax) : 1f;
        float digital = Math.max(1f, requestedZoomRatio / hw);
        return new ZoomTargets(hw, digital);
    }

    /**
     * Computes an even-dimension, even-offset {@code SCALER_CROP_REGION} rect clamped within
     * {@code activeArray}, avoiding ISP alignment rejections on legacy Camera2 devices.
     */
    @Nullable
    static int[] computeEvenScalerCropBounds(
            int activeLeft,
            int activeTop,
            int activeRight,
            int activeBottom,
            float zoomRatio
    ) {
        int activeWidth = activeRight - activeLeft;
        int activeHeight = activeBottom - activeTop;
        if (activeWidth <= 0 || activeHeight <= 0) {
            return null;
        }
        float safeZoom = Math.max(1f, zoomRatio);
        int cropWidth = clampInt(Math.round(activeWidth / safeZoom), 1, activeWidth);
        int cropHeight = clampInt(Math.round(activeHeight / safeZoom), 1, activeHeight);
        if (cropWidth > 2 && (cropWidth & 1) != 0) {
            cropWidth--;
        }
        if (cropHeight > 2 && (cropHeight & 1) != 0) {
            cropHeight--;
        }
        int dx = (activeWidth - cropWidth) / 2;
        int dy = (activeHeight - cropHeight) / 2;
        if (activeWidth - cropWidth >= 2 && (dx & 1) != 0) {
            dx--;
        }
        if (activeHeight - cropHeight >= 2 && (dy & 1) != 0) {
            dy--;
        }
        int left = clampInt(activeLeft + dx, activeLeft, activeRight - cropWidth);
        int top = clampInt(activeTop + dy, activeTop, activeBottom - cropHeight);
        return new int[]{left, top, left + cropWidth, top + cropHeight};
    }

    /**
     * Verifies whether a {@link android.hardware.camera2.TotalCaptureResult} actually applied the
     * requested Camera2 hardware zoom. Returns {@code true} when verified or inside the neutral
     * deadband near 1x, and {@code false} when the HAL ignored the requested zoom.
     */
    static boolean isZoomCaptureResultMatching(
            float expectedHardwareZoom,
            boolean usesControlZoomRatio,
            @Nullable Float actualControlZoomRatio,
            @Nullable Rect actualCropRect,
            @Nullable Rect activeArrayRect
    ) {
        int[] actualCropBounds = actualCropRect == null ? null : new int[]{
                actualCropRect.left,
                actualCropRect.top,
                actualCropRect.right,
                actualCropRect.bottom
        };
        int[] activeBounds = activeArrayRect == null ? null : new int[]{
                activeArrayRect.left,
                activeArrayRect.top,
                activeArrayRect.right,
                activeArrayRect.bottom
        };
        return isZoomCaptureResultMatching(
                expectedHardwareZoom,
                usesControlZoomRatio,
                actualControlZoomRatio,
                actualCropBounds,
                activeBounds
        );
    }

    static boolean isZoomCaptureResultMatching(
            float expectedHardwareZoom,
            boolean usesControlZoomRatio,
            @Nullable Float actualControlZoomRatio,
            @Nullable int[] actualCropBounds,
            @Nullable int[] activeArrayBounds
    ) {
        if (expectedHardwareZoom >= HARDWARE_VERIFY_HIGH_THRESHOLD) {
            float minAccepted = Math.max(1.05f, 1f + (expectedHardwareZoom - 1f) * 0.25f);
            if (usesControlZoomRatio) {
                return actualControlZoomRatio != null && actualControlZoomRatio >= minAccepted;
            }
            if (actualCropBounds == null || activeArrayBounds == null) {
                return false;
            }
            int activeWidth = activeArrayBounds[2] - activeArrayBounds[0];
            int cropWidth = actualCropBounds[2] - actualCropBounds[0];
            if (activeWidth <= 0 || cropWidth <= 0) {
                return false;
            }
            float effectiveZoom = activeWidth / (float) cropWidth;
            return effectiveZoom >= minAccepted;
        }
        if (expectedHardwareZoom <= HARDWARE_VERIFY_LOW_THRESHOLD) {
            return usesControlZoomRatio
                    && actualControlZoomRatio != null
                    && actualControlZoomRatio < ULTRAWIDE_THRESHOLD;
        }
        return true;
    }

    /**
     * Extracts the primary 1x focal length from {@code LENS_INFO_AVAILABLE_FOCAL_LENGTHS}.
     * Logical multi-cameras may list focal lengths sorted ascending (putting ultrawide first),
     * so standard rear wide focal lengths in [3.0mm, 9.5mm] are preferred for back cameras.
     */
    static float pickPrimaryFocalLengthMm(@Nullable float[] availableFocals, boolean frontFacing) {
        if (availableFocals == null || availableFocals.length == 0) {
            return 0f;
        }
        if (availableFocals.length == 1) {
            return availableFocals[0] > 0f ? availableFocals[0] : 0f;
        }
        if (!frontFacing) {
            float bestStandard = 0f;
            float bestDiff = Float.MAX_VALUE;
            for (float f : availableFocals) {
                if (f >= 3.0f && f <= 9.5f) {
                    float diff = Math.abs(f - 5.0f);
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        bestStandard = f;
                    }
                }
            }
            if (bestStandard > 0f) {
                return bestStandard;
            }
        }
        for (float f : availableFocals) {
            if (f > 0f) {
                return f;
            }
        }
        return 0f;
    }

    static float getMaxZoomRatioForFacing(boolean frontFacing) {
        return frontFacing ? FRONT_EXTENDED_MAX_ZOOM_RATIO : BACK_EXTENDED_MAX_ZOOM_RATIO;
    }

    static float getNativeUiZoomCeiling(boolean frontFacing, float rawHardwareMaxZoom) {
        float upper = frontFacing ? 2f : 4f;
        return clamp(rawHardwareMaxZoom, 1f, upper);
    }

    /** Estimates the optical zoom ratio of a wide lens relative to the main 1x lens. */
    static float estimateOpticalWideRatio(
            float wideFocalMm,
            float wideSensorMajorMm,
            float mainFocalMm,
            float mainSensorMajorMm
    ) {
        return estimateOpticalWideRatio(wideFocalMm, wideSensorMajorMm, 0L, mainFocalMm, mainSensorMajorMm);
    }

    /**
     * Estimates the optical zoom ratio of a wide lens relative to the main 1x lens, guarding
     * against OEM HALs where a large binned main sensor reports an oversized physical sensor
     * dimension that would otherwise push a true ultra-wide lens (>= 4MP, short focal) out of range.
     */
    static float estimateOpticalWideRatio(
            float wideFocalMm,
            float wideSensorMajorMm,
            long wideActivePixels,
            float mainFocalMm,
            float mainSensorMajorMm
    ) {
        if (wideFocalMm <= 0f || mainFocalMm <= 0f) {
            return 1f;
        }
        float focalRatio = wideFocalMm / mainFocalMm;
        if (wideSensorMajorMm >= 1.5f && mainSensorMajorMm >= 1.5f) {
            float wideFovProxy = wideSensorMajorMm / wideFocalMm;
            float mainFovProxy = mainSensorMajorMm / mainFocalMm;
            if (wideFovProxy > 0f) {
                float fovRatio = mainFovProxy / wideFovProxy;
                boolean looksLikeFullWideSensor = (wideActivePixels == 0L || wideActivePixels >= MIN_ULTRAWIDE_CORRECTION_PIXELS);
                if (fovRatio > 0.85f && looksLikeFullWideSensor && wideFocalMm <= 2.95f && mainFocalMm >= 3.2f && focalRatio <= 0.68f) {
                    float cappedSensorRatio = Math.min(mainSensorMajorMm / wideSensorMajorMm, 2.0f);
                    return clamp(focalRatio * cappedSensorRatio, 0.45f, 0.82f);
                }
                return fovRatio;
            }
        }
        return focalRatio;
    }

    static boolean isValidUltraWideRatio(float opticalRatio) {
        return opticalRatio >= 0.32f && opticalRatio <= 0.88f;
    }

    /**
     * Returns whether an auxiliary rear lens looks like a dedicated fixed-focus 2MP/5MP macro
     * sensor masquerading inside the high end of the ultra-wide FOV range (e.g. 0.72x..0.88x).
     */
    static boolean isLikelyDedicatedFixedMacroOverUltraWide(
            float opticalRatio,
            float minFocusDistanceDiopters,
            long activePixelCount,
            boolean hasFlash,
            boolean hasMacroAfMode
    ) {
        if (hasMacroAfMode || minFocusDistanceDiopters >= 7.5f) {
            return false;
        }
        return opticalRatio >= 0.68f
                && minFocusDistanceDiopters <= 0.01f
                && !hasFlash
                && activePixelCount > 0L
                && activePixelCount <= 3_500_000L;
    }

    /**
     * Computes optical magnification ratio relative to the main 1x rear sensor (e.g. ~2.0x for
     * Xiaomi 11T Pro's 5MP telemacro {@code s5k5e9} vs {@code s5khm2}).
     */
    static float estimateOpticalMagnificationVsMain(
            float lensFocalMm,
            float lensSensorMajorMm,
            float mainFocalMm,
            float mainSensorMajorMm
    ) {
        if (lensFocalMm <= 0f || mainFocalMm <= 0f) {
            return 1f;
        }
        if (lensSensorMajorMm >= 1.5f && mainSensorMajorMm >= 1.5f) {
            float lensFovProxy = lensSensorMajorMm / lensFocalMm;
            float mainFovProxy = mainSensorMajorMm / mainFocalMm;
            if (lensFovProxy > 0f) {
                return clamp(mainFovProxy / lensFovProxy, 0.4f, 4.0f);
            }
        }
        return clamp(lensFocalMm / mainFocalMm, 0.4f, 4.0f);
    }

    /**
     * Identifies a dedicated rear macro or telemacro sensor (distinct from main and ultra-wide):
     * either close-focus AF optics (>= 14 diopters, i.e. <= ~7 cm, such as 33.33D telemacro),
     * low-MP macro module with AF macro mode and >= 10D focus distance, or a fixed-focus 2MP/3MP
     * flash-less macro sensor.
     */
    static boolean isLikelyDedicatedMacroSensor(
            float minFocusDistanceDiopters,
            long activePixelCount,
            boolean hasMacroAfMode,
            boolean hasFlash,
            float opticalRatioVsMain
    ) {
        if (minFocusDistanceDiopters >= 14.0f && (hasMacroAfMode || activePixelCount <= 16_000_000L)) {
            return true;
        }
        if (hasMacroAfMode
                && minFocusDistanceDiopters >= 10.0f
                && activePixelCount > 0L
                && activePixelCount <= 6_000_000L) {
            return true;
        }
        return !hasFlash
                && minFocusDistanceDiopters <= 0.01f
                && activePixelCount > 0L
                && activePixelCount <= 3_500_000L
                && opticalRatioVsMain >= 0.68f
                && opticalRatioVsMain <= 2.5f;
    }

    /**
     * Returns whether a main rear lens can act as a software macro fallback via close-focus AF.
     */
    static boolean supportsMainSensorMacroFallback(float minFocusDistanceDiopters, boolean hasMacroAfMode) {
        return hasMacroAfMode && minFocusDistanceDiopters >= 6.5f;
    }

    /**
     * Lower score wins when choosing between multiple rear macro candidates. Strongly favors
     * closer minimum focus distance (higher diopters), matching frame rate, and real AF macro.
     */
    static float scoreMacroCandidate(
            boolean sameFps,
            float minFocusDistanceDiopters,
            boolean hasMacroAfMode,
            boolean standaloneDevice
    ) {
        float score = 0f;
        if (!sameFps) score += 20f;
        if (!hasMacroAfMode) score += 10f;
        if (!standaloneDevice) score += 2f;
        score -= clamp(minFocusDistanceDiopters, 0f, 50f);
        return score;
    }

    static float snapUltraWideRatio(float rawRatio) {
        float clamped = clamp(rawRatio, 0.45f, 0.88f);
        if (clamped <= 0.56f) return 0.5f;
        if (clamped <= 0.68f) return 0.6f;
        if (clamped <= 0.76f) return 0.7f;
        return 0.8f;
    }

    /**
     * Resolves maximum hardware zoom across API 30+ {@code CONTROL_ZOOM_RATIO_RANGE} and
     * legacy {@code SCALER_AVAILABLE_MAX_DIGITAL_ZOOM}, falling back to legacy crop limits when
     * newer OEM HALs omit or stub the zoom range to 1.0.
     */
    static float resolveHardwareMaxZoom(
            boolean api30Plus,
            @Nullable Float controlZoomMax,
            @Nullable Float scalerMaxDigitalZoom,
            float facingMax
    ) {
        float maximum = 1f;
        if (api30Plus && controlZoomMax != null && controlZoomMax > 1.01f) {
            maximum = controlZoomMax;
        } else if (scalerMaxDigitalZoom != null && scalerMaxDigitalZoom > 1.01f) {
            maximum = scalerMaxDigitalZoom;
        }
        return clamp(maximum, 1f, Math.max(1f, facingMax));
    }

    /**
     * Advances digital GL zoom toward {@code targetZoom} using frame-time exponential damping,
     * keeping zoom glides continuous across variable camera/preview frame cadences.
     */
    static float stepSmoothedZoom(
            float currentZoom,
            float targetZoom,
            float dtSeconds,
            float tauSeconds
    ) {
        float safeTarget = clamp(targetZoom, 1f, BACK_EXTENDED_MAX_ZOOM_RATIO);
        float safeCurrent = clamp(currentZoom, 1f, BACK_EXTENDED_MAX_ZOOM_RATIO);
        if (Math.abs(safeTarget - safeCurrent) < 0.0004f || tauSeconds <= 0.001f) {
            return safeTarget;
        }
        float safeDt = clamp(dtSeconds, 0f, 0.05f);
        if (safeDt <= 0f) {
            return safeCurrent;
        }
        float alpha = (float) (1.0 - Math.exp(-safeDt / tauSeconds));
        float next = safeCurrent + (safeTarget - safeCurrent) * alpha;
        if (Math.abs(safeTarget - next) < 0.0004f) {
            return safeTarget;
        }
        return clamp(next, 1f, BACK_EXTENDED_MAX_ZOOM_RATIO);
    }

    /**
     * Computes >= 1.0f UV crop scales for the outgoing and incoming switch buffers so lens hops
     * (e.g. 0.6x &lt;-&gt; 1.0x) zoom continuously instead of cutting across mismatched FOVs.
     */
    @NonNull
    static SwitchScalePair computeOpticalSwitchScales(
            float fromFocalScale,
            float toFocalScale,
            float progress
    ) {
        float safeFrom = Math.max(0.35f, fromFocalScale);
        float safeTo = Math.max(0.35f, toFocalScale);
        float t = clamp(progress, 0f, 1f);
        float smooth = t * t * (3f - 2f * t);
        float inv = 1f - t;
        float easeOut = 1f - inv * inv * inv;
        float ratio = safeTo / safeFrom;
        if (ratio >= 1.08f) {
            float bridge = clamp(ratio, 1f, MAX_OPTICAL_BRIDGE_SCALE);
            return new SwitchScalePair(
                    1f + (bridge - 1f) * smooth,
                    1f + SWITCH_SETTLE_OVERZOOM * (1f - easeOut)
            );
        }
        if (ratio <= 1f / 1.08f) {
            float bridge = clamp(safeFrom / safeTo, 1f, MAX_OPTICAL_BRIDGE_SCALE);
            return new SwitchScalePair(
                    1f + SWITCH_SETTLE_OVERZOOM * 0.8f * smooth,
                    1f + (bridge - 1f) * (1f - easeOut)
            );
        }
        return new SwitchScalePair(
                1f + SWITCH_SETTLE_OVERZOOM * 0.8f * smooth,
                1f + SWITCH_SETTLE_OVERZOOM * 0.8f * (1f - easeOut)
        );
    }

    static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
