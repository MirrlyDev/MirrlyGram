package org.telegram.messenger.mirrly;

/**
 * Pure math and attribute guards for round video messages (video notes) and the video-to-round
 * composer. Free of Android runtime dependencies so all invariants are unit-testable in plain JUnit.
 */
public final class MirrlyRoundVideoMath {

    public static final long MIN_SEGMENT_MS = 1_000L;
    public static final long MAX_SEGMENT_MS = 59_950L;
    public static final double SERVER_MAX_DURATION_SEC = 60.0;
    public static final int DEFAULT_OUTPUT_SIZE = 480;
    public static final int COMPACT_OUTPUT_SIZE = 360;
    public static final int MAX_SERVER_DIMENSION = 640;
    public static final int MIN_ZOOM = 1;
    public static final float MAX_ZOOM = 3.0f;

    private MirrlyRoundVideoMath() {
    }

    public static final class Segment {
        public final long startMs;
        public final long endMs;

        public Segment(long startMs, long endMs) {
            this.startMs = startMs;
            this.endMs = endMs;
        }

        public long durationMs() {
            return Math.max(0L, endMs - startMs);
        }
    }

    public static final class NormalizedAttrs {
        public final int width;
        public final int height;
        public final double durationSec;

        public NormalizedAttrs(int width, int height, double durationSec) {
            this.width = width;
            this.height = height;
            this.durationSec = durationSec;
        }
    }

    public static final class SquareCropParams {
        public final float cropPx;
        public final float cropPy;
        public final float cropPw;
        public final float cropPh;
        public final float cropScale;
        public final int transformWidth;
        public final int transformHeight;
        public final int transformRotation;

        public SquareCropParams(
                float cropPx,
                float cropPy,
                float cropPw,
                float cropPh,
                float cropScale,
                int transformWidth,
                int transformHeight,
                int transformRotation
        ) {
            this.cropPx = cropPx;
            this.cropPy = cropPy;
            this.cropPw = cropPw;
            this.cropPh = cropPh;
            this.cropScale = cropScale;
            this.transformWidth = transformWidth;
            this.transformHeight = transformHeight;
            this.transformRotation = transformRotation;
        }
    }

    public static int normalizeOutputSize(int requested) {
        int clamped = Math.max(16, Math.min(MAX_SERVER_DIMENSION, requested));
        if (clamped == COMPACT_OUTPUT_SIZE || clamped == DEFAULT_OUTPUT_SIZE || clamped == MAX_SERVER_DIMENSION) {
            return clamped;
        }
        return Math.max(16, Math.min(MAX_SERVER_DIMENSION, Math.round(clamped / 8.0f) * 8));
    }

    public static NormalizedAttrs normalizeRoundVideoAttributes(
            int rawWidth,
            int rawHeight,
            double rawDurationSec,
            int fallbackSize,
            long fallbackDurationMs
    ) {
        int size = rawWidth > 0 && rawWidth == rawHeight
                ? rawWidth
                : (rawWidth > 0 && rawHeight > 0 ? Math.min(rawWidth, rawHeight) : fallbackSize);
        if (size <= 0) {
            size = DEFAULT_OUTPUT_SIZE;
        }
        size = Math.min(MAX_SERVER_DIMENSION, size);
        // Ensure even square dimensions accepted by MTProto servers and decoders.
        if (size > 2 && (size & 1) != 0) {
            size -= 1;
        }

        double duration = rawDurationSec;
        if (Double.isNaN(duration) || Double.isInfinite(duration) || duration <= 0.0) {
            duration = fallbackDurationMs > 0 ? fallbackDurationMs / 1000.0 : 0.0;
        }
        if (duration > SERVER_MAX_DURATION_SEC) {
            duration = SERVER_MAX_DURATION_SEC;
        }
        return new NormalizedAttrs(size, size, duration);
    }

    public static long clampRoundDurationMs(long durationMs) {
        if (durationMs <= 0L) {
            return 0L;
        }
        return Math.min(MAX_SEGMENT_MS, durationMs);
    }

    public static Segment clampSegment(long startMs, long endMs, long totalDurationMs) {
        if (totalDurationMs <= 0L) {
            return new Segment(0L, 0L);
        }
        long maxWindow = Math.min(totalDurationMs, MAX_SEGMENT_MS);
        long minWindow = Math.min(totalDurationMs, MIN_SEGMENT_MS);

        long s = clampLong(startMs, 0L, Math.max(0L, totalDurationMs - minWindow));
        long e = clampLong(endMs, s + minWindow, totalDurationMs);
        if (e - s > maxWindow) {
            e = s + maxWindow;
        }
        if (e > totalDurationMs) {
            e = totalDurationMs;
            s = Math.max(0L, e - maxWindow);
        }
        return new Segment(s, e);
    }

    public static Segment shiftWindow(long startMs, long windowMs, long deltaMs, long totalDurationMs) {
        if (totalDurationMs <= 0L) {
            return new Segment(0L, 0L);
        }
        long maxWindow = Math.min(totalDurationMs, MAX_SEGMENT_MS);
        long minWindow = Math.min(totalDurationMs, MIN_SEGMENT_MS);
        long effectiveWindow = clampLong(windowMs, minWindow, maxWindow);
        long maxStart = Math.max(0L, totalDurationMs - effectiveWindow);
        long newStart = clampLong(startMs + deltaMs, 0L, maxStart);
        return new Segment(newStart, newStart + effectiveWindow);
    }

    /**
     * Computes center-relative square crop parameters matching {@code TextureRenderer}'s non-matrix
     * vertex transform: {@code x2 = (x1 + cropPx * w) * cropScale}, mapped by {@code transformedWidth = w * cropPw}.
     *
     * <p>{@code panXNorm} / {@code panYNorm} are in [-1, 1] relative to the maximum slack allowed
     * along each upright axis at the given {@code zoom} ({@code 0, 0} centers the circle).</p>
     */
    public static SquareCropParams computeSquareCropParams(
            int rawWidth,
            int rawHeight,
            int rotationValue,
            float panXNorm,
            float panYNorm,
            float zoom,
            int outputSize
    ) {
        int out = normalizeOutputSize(outputSize);
        int dispW = rawWidth;
        int dispH = rawHeight;
        int normRot = ((rotationValue % 360) + 360) % 360;
        if (normRot == 90 || normRot == 270) {
            dispW = rawHeight;
            dispH = rawWidth;
        }
        if (dispW <= 0 || dispH <= 0) {
            return new SquareCropParams(0f, 0f, 1f, 1f, 1f, out, out, 0);
        }

        float clampedZoom = Math.max(1.0f, Math.min(MAX_ZOOM, Float.isNaN(zoom) ? 1.0f : zoom));
        float minSide = Math.min(dispW, dispH);
        // Normalized crop box covering the largest upright square inside the source frame.
        float cropPw = minSide / dispW;
        float cropPh = minSide / dispH;

        // Visible fraction of the source along each upright axis after zooming.
        float visibleFracX = cropPw / clampedZoom;
        float visibleFracY = cropPh / clampedZoom;
        float maxOffsetX = Math.max(0f, (1.0f - visibleFracX) * 0.5f);
        float maxOffsetY = Math.max(0f, (1.0f - visibleFracY) * 0.5f);

        float px = clampFloat(panXNorm, -1f, 1f) * maxOffsetX;
        float py = clampFloat(panYNorm, -1f, 1f) * maxOffsetY;

        return new SquareCropParams(px, py, cropPw, cropPh, clampedZoom, out, out, normRot);
    }

    public static float maxPanFraction(int dispW, int dispH, float zoom, boolean horizontal) {
        if (dispW <= 0 || dispH <= 0) {
            return 0f;
        }
        float clampedZoom = Math.max(1.0f, Math.min(MAX_ZOOM, zoom));
        float minSide = Math.min(dispW, dispH);
        float baseFrac = horizontal ? (minSide / dispW) : (minSide / dispH);
        return Math.max(0f, (1.0f - baseFrac / clampedZoom) * 0.5f);
    }

    public static String formatTimeTenths(long ms) {
        long clamped = Math.max(0L, ms);
        long totalTenths = clamped / 100L;
        long tenths = totalTenths % 10L;
        long totalSec = totalTenths / 10L;
        long sec = totalSec % 60L;
        long min = totalSec / 60L;
        if (min > 0) {
            return min + ":" + (sec < 10 ? "0" : "") + sec + "." + tenths;
        }
        return "0:" + (sec < 10 ? "0" : "") + sec + "." + tenths;
    }

    public static String formatClock(long ms) {
        long clamped = Math.max(0L, ms);
        long totalSec = (clamped + 500L) / 1000L;
        long sec = totalSec % 60L;
        long min = totalSec / 60L;
        return min + ":" + (sec < 10 ? "0" : "") + sec;
    }

    private static long clampLong(long value, long min, long max) {
        if (max < min) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static float clampFloat(float value, float min, float max) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return 0f;
        }
        return Math.max(min, Math.min(max, value));
    }
}
