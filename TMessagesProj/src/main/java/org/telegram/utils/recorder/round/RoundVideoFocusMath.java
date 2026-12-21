package org.telegram.utils.recorder.round;

import android.graphics.Rect;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.params.MeteringRectangle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Pure geometry and capability helpers for Camera2 continuous AF selection and
 * square-cropped round-video tap-to-focus coordinate mapping.
 */
final class RoundVideoFocusMath {

    static final float DEFAULT_AF_BOX_FRACTION = 0.15f;
    static final float DEFAULT_AE_BOX_FRACTION = 0.225f;

    private RoundVideoFocusMath() {
    }

    /**
     * Picks the best autofocus mode for continuous video recording:
     * {@code CONTINUOUS_VIDEO -> CONTINUOUS_PICTURE -> AUTO -> MACRO -> OFF}.
     * Returns {@code -1} when {@code availableAfModes} is empty or contains no known mode.
     */
    static int chooseContinuousAfMode(@Nullable int[] availableAfModes) {
        return chooseContinuousAfMode(availableAfModes, false);
    }

    /**
     * Picks the continuous AF mode while accounting for active macro mode. Dedicated and main
     * macro lenses still prefer {@code CONTINUOUS_VIDEO} when available so focus tracks smoothly
     * during handheld video capture instead of freezing on single-shot {@code CONTROL_AF_MODE_MACRO};
     * when {@code CONTINUOUS_VIDEO} is absent, {@code MACRO} takes priority before {@code AUTO}.
     */
    static int chooseContinuousAfMode(@Nullable int[] availableAfModes, boolean macroActive) {
        if (contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
            return CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO;
        }
        if (macroActive && contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_MACRO)) {
            return CameraMetadata.CONTROL_AF_MODE_MACRO;
        }
        if (contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)) {
            return CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
        }
        if (contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_AUTO)) {
            return CameraMetadata.CONTROL_AF_MODE_AUTO;
        }
        if (contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_MACRO)) {
            return CameraMetadata.CONTROL_AF_MODE_MACRO;
        }
        if (contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_OFF)) {
            return CameraMetadata.CONTROL_AF_MODE_OFF;
        }
        return -1;
    }

    /**
     * Picks the one-shot AF mode for tap-to-focus triggers: {@code AUTO} with {@code MACRO} fallback.
     */
    static int chooseTapAfMode(@Nullable int[] availableAfModes) {
        return chooseTapAfMode(availableAfModes, false);
    }

    /**
     * Picks the one-shot AF mode for tap-to-focus triggers, preferring {@code CONTROL_AF_MODE_MACRO}
     * when macro mode is active so close-range taps lock onto macro subjects accurately.
     */
    static int chooseTapAfMode(@Nullable int[] availableAfModes, boolean macroActive) {
        if (macroActive && contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_MACRO)) {
            return CameraMetadata.CONTROL_AF_MODE_MACRO;
        }
        if (contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_AUTO)) {
            return CameraMetadata.CONTROL_AF_MODE_AUTO;
        }
        if (contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_MACRO)) {
            return CameraMetadata.CONTROL_AF_MODE_MACRO;
        }
        return CameraMetadata.CONTROL_AF_MODE_AUTO;
    }

    /**
     * Returns whether manual tap-to-focus with AF regions and {@code CONTROL_AF_MODE_AUTO}
     * (or {@code CONTROL_AF_MODE_MACRO}) is supported by the active lens.
     * Fixed-focus lenses report {@code minFocusDistance == 0f}.
     */
    static boolean supportsTapToFocus(
            @Nullable int[] availableAfModes,
            int maxAfRegions,
            @Nullable Float minFocusDistance
    ) {
        if (maxAfRegions <= 0) {
            return false;
        }
        if (!contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_AUTO)
                && !contains(availableAfModes, CameraMetadata.CONTROL_AF_MODE_MACRO)) {
            return false;
        }
        return minFocusDistance == null || minFocusDistance > 0f;
    }

    /**
     * Maps normalized preview tap coordinates {@code (viewNx, viewNy)} inside the visible
     * circular square preview ({@code (0,0)} = top-left, {@code (1,1)} = bottom-right)
     * into raw {@code SENSOR_INFO_ACTIVE_ARRAY_SIZE} bounds {@code [left, top, right, bottom]}.
     *
     * <p>Matches {@link RoundVideoOverlayRenderer}'s square-crop quad rotation, GL digital zoom,
     * {@link android.graphics.SurfaceTexture} natural-orientation front mirroring,
     * {@code SENSOR_ORIENTATION} inverse rotation, stream-vs-sensor aspect center crop,
     * and Android R+ {@code CONTROL_ZOOM_RATIO} post-zoom vs legacy {@code SCALER_CROP_REGION}
     * active-array semantics.
     */
    @Nullable
    static int[] computeTapFocusRectBounds(
            float viewNx,
            float viewNy,
            int displayRotationDegrees,
            int sensorOrientationDegrees,
            boolean frontFacing,
            int streamWidth,
            int streamHeight,
            int sourceCropSize,
            int activeLeft,
            int activeTop,
            int activeRight,
            int activeBottom,
            float hardwareZoomRatio,
            boolean usesControlZoomRatio,
            float digitalZoomScale,
            float boxFraction
    ) {
        if (streamWidth <= 0 || streamHeight <= 0
                || activeRight <= activeLeft || activeBottom <= activeTop) {
            return null;
        }
        float nx = clamp(viewNx, 0f, 1f);
        float ny = clamp(viewNy, 0f, 1f);
        int dispRot = normalizeRightAngle(displayRotationDegrees);
        int sensorRot = normalizeRightAngle(sensorOrientationDegrees);
        float glZoom = Math.max(1f, digitalZoomScale);
        float hwZoom = usesControlZoomRatio
                ? clamp(hardwareZoomRatio, 0.25f, 20f)
                : Math.max(1f, hardwareZoomRatio);
        float fraction = clamp(boxFraction, 0.02f, 0.5f);

        // 1. Upright view normalized coords -> OpenGL preview quad NDC (-1..1, +Y up).
        float px = 2f * nx - 1f;
        float py = 1f - 2f * ny;

        // 2. Inverse display rotation from RoundVideoOverlayRenderer.fillCameraTextureBuffer().
        float uMirrored;
        float vMirrored;
        switch (dispRot) {
            case 90:
                uMirrored = py;
                vMirrored = -px;
                break;
            case 180:
                uMirrored = -px;
                vMirrored = -py;
                break;
            case 270:
                uMirrored = -py;
                vMirrored = px;
                break;
            default:
                uMirrored = px;
                vMirrored = py;
                break;
        }

        // 3. Square crop and GL digital zoom inside the natural-orientation stream coords.
        int cropSize = sourceCropSize > 0
                ? Math.min(sourceCropSize, Math.min(streamWidth, streamHeight))
                : Math.min(streamWidth, streamHeight);
        boolean naturalSwapsAxes = (sensorRot == 90 || sensorRot == 270);
        int dispNatWidth = naturalSwapsAxes ? streamHeight : streamWidth;
        int dispNatHeight = naturalSwapsAxes ? streamWidth : streamHeight;

        float nxMirrored = 0.5f + uMirrored * cropSize / (2f * dispNatWidth * glZoom);
        float nyMirrored = 0.5f - vMirrored * cropSize / (2f * dispNatHeight * glZoom);

        // 4. Undo SurfaceTexture front-camera horizontal mirror in natural upright orientation.
        float nxNatural = frontFacing ? (1f - nxMirrored) : nxMirrored;
        float nyNatural = nyMirrored;

        // 5. Undo SENSOR_ORIENTATION CW rotation to obtain raw stream buffer coords in [0, 1].
        float bx;
        float by;
        switch (sensorRot) {
            case 90:
                bx = nyNatural;
                by = 1f - nxNatural;
                break;
            case 180:
                bx = 1f - nxNatural;
                by = 1f - nyNatural;
                break;
            case 270:
                bx = 1f - nyNatural;
                by = nxNatural;
                break;
            default:
                bx = nxNatural;
                by = nyNatural;
                break;
        }
        bx = clamp(bx, 0f, 1f);
        by = clamp(by, 0f, 1f);

        // 6. Determine active-array FOV rect (post-zoom full array on Android 11+ CONTROL_ZOOM_RATIO;
        //    SCALER_CROP_REGION sub-rect when hardware zoom crops activeArray on legacy path).
        float activeWidth = activeRight - activeLeft;
        float activeHeight = activeBottom - activeTop;
        float baseLeft;
        float baseTop;
        float baseWidth;
        float baseHeight;
        if (usesControlZoomRatio || hwZoom <= 1.001f) {
            baseLeft = activeLeft;
            baseTop = activeTop;
            baseWidth = activeWidth;
            baseHeight = activeHeight;
        } else {
            baseWidth = Math.max(1f, activeWidth / hwZoom);
            baseHeight = Math.max(1f, activeHeight / hwZoom);
            baseLeft = activeLeft + (activeWidth - baseWidth) * 0.5f;
            baseTop = activeTop + (activeHeight - baseHeight) * 0.5f;
        }

        // 7. Camera2 center-crops baseRect to match stream aspect ratio.
        float visWidth;
        float visHeight;
        if ((double) streamWidth * baseHeight > (double) baseWidth * streamHeight) {
            visWidth = baseWidth;
            visHeight = baseWidth * streamHeight / (float) streamWidth;
        } else {
            visHeight = baseHeight;
            visWidth = baseHeight * streamWidth / (float) streamHeight;
        }
        float visLeft = baseLeft + (baseWidth - visWidth) * 0.5f;
        float visTop = baseTop + (baseHeight - visHeight) * 0.5f;

        float sensorX = visLeft + bx * visWidth;
        float sensorY = visTop + by * visHeight;

        int activeIntWidth = activeRight - activeLeft;
        int activeIntHeight = activeBottom - activeTop;
        int boxSide = Math.max(1, Math.round(Math.min(visWidth, visHeight) * fraction));
        int boxWidth = Math.min(boxSide, activeIntWidth);
        int boxHeight = Math.min(boxSide, activeIntHeight);

        int left = clampInt(Math.round(sensorX - boxWidth * 0.5f), activeLeft, activeRight - boxWidth);
        int top = clampInt(Math.round(sensorY - boxHeight * 0.5f), activeTop, activeBottom - boxHeight);
        int right = Math.min(activeRight, left + boxWidth);
        int bottom = Math.min(activeBottom, top + boxHeight);
        return new int[]{left, top, right, bottom};
    }

    @Nullable
    static MeteringRectangle createMeteringRectangle(
            float viewNx,
            float viewNy,
            int displayRotationDegrees,
            int sensorOrientationDegrees,
            boolean frontFacing,
            int streamWidth,
            int streamHeight,
            int sourceCropSize,
            @NonNull Rect activeArray,
            float hardwareZoomRatio,
            boolean usesControlZoomRatio,
            float digitalZoomScale,
            float boxFraction
    ) {
        int[] bounds = computeTapFocusRectBounds(
                viewNx,
                viewNy,
                displayRotationDegrees,
                sensorOrientationDegrees,
                frontFacing,
                streamWidth,
                streamHeight,
                sourceCropSize,
                activeArray.left,
                activeArray.top,
                activeArray.right,
                activeArray.bottom,
                hardwareZoomRatio,
                usesControlZoomRatio,
                digitalZoomScale,
                boxFraction
        );
        if (bounds == null) {
            return null;
        }
        int width = Math.max(1, bounds[2] - bounds[0]);
        int height = Math.max(1, bounds[3] - bounds[1]);
        return new MeteringRectangle(
                bounds[0],
                bounds[1],
                width,
                height,
                MeteringRectangle.METERING_WEIGHT_MAX
        );
    }

    static final float DEFAULT_UI_EV_LIMIT = 2.5f;

    static boolean isExposureCompensationSupported(int minIndex, int maxIndex, float stepEv) {
        return maxIndex > minIndex && stepEv > 0.001f && !Float.isNaN(stepEv) && !Float.isInfinite(stepEv);
    }

    /** Computes symmetric/clamped UI EV min and max from Camera2 AE compensation bounds. */
    @NonNull
    static float[] computeExposureEvBounds(int minIndex, int maxIndex, float stepEv) {
        if (!isExposureCompensationSupported(minIndex, maxIndex, stepEv)) {
            return new float[]{0f, 0f};
        }
        float minEv = Math.max(-DEFAULT_UI_EV_LIMIT, minIndex * stepEv);
        float maxEv = Math.min(DEFAULT_UI_EV_LIMIT, maxIndex * stepEv);
        return new float[]{minEv, maxEv};
    }

    /** Maps normalized UI exposure [-1f..+1f] onto a clamped Camera2 AE compensation index. */
    static int normalizedToCompensationIndex(
            float normalized,
            int minIndex,
            int maxIndex,
            float stepEv
    ) {
        if (!isExposureCompensationSupported(minIndex, maxIndex, stepEv)) {
            return 0;
        }
        float clampedNorm = clamp(normalized, -1f, 1f);
        if (Math.abs(clampedNorm) < 0.01f) {
            return clampInt(0, minIndex, maxIndex);
        }
        float[] bounds = computeExposureEvBounds(minIndex, maxIndex, stepEv);
        float targetEv = clampedNorm >= 0f ? clampedNorm * bounds[1] : -clampedNorm * bounds[0];
        // Round half-away-from-zero so symmetric negative/positive EV bounds map to identical stops.
        int roundedIndex = targetEv >= 0f
                ? Math.round(targetEv / stepEv)
                : -Math.round(-targetEv / stepEv);
        return clampInt(roundedIndex, minIndex, maxIndex);
    }

    /** Converts a Camera2 AE compensation index back into EV stops. */
    static float compensationIndexToEv(int index, float stepEv) {
        return index * stepEv;
    }

    static int normalizeRightAngle(int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        if (normalized >= 45 && normalized < 135) return 90;
        if (normalized >= 135 && normalized < 225) return 180;
        if (normalized >= 225 && normalized < 315) return 270;
        return 0;
    }

    private static boolean contains(@Nullable int[] values, int target) {
        if (values == null) {
            return false;
        }
        for (int value : values) {
            if (value == target) {
                return true;
            }
        }
        return false;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clampInt(int value, int min, int max) {
        if (max < min) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
