package org.telegram.messenger.mirrly;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MirrlyRoundVideoMathTest {

    @Test
    public void clampSegment_respectsMaxAndMinBounds() {
        MirrlyRoundVideoMath.Segment longSeg = MirrlyRoundVideoMath.clampSegment(0L, 120_000L, 120_000L);
        assertEquals(0L, longSeg.startMs);
        assertEquals(MirrlyRoundVideoMath.MAX_SEGMENT_MS, longSeg.endMs);

        MirrlyRoundVideoMath.Segment shortSeg = MirrlyRoundVideoMath.clampSegment(10_000L, 10_200L, 30_000L);
        assertEquals(MirrlyRoundVideoMath.MIN_SEGMENT_MS, shortSeg.durationMs());

        MirrlyRoundVideoMath.Segment tinyTotal = MirrlyRoundVideoMath.clampSegment(0L, 500L, 500L);
        assertEquals(0L, tinyTotal.startMs);
        assertEquals(500L, tinyTotal.endMs);
    }

    @Test
    public void shiftWindow_preservesLengthAndClampsToVideoBounds() {
        MirrlyRoundVideoMath.Segment shifted = MirrlyRoundVideoMath.shiftWindow(10_000L, 20_000L, 15_000L, 60_000L);
        assertEquals(25_000L, shifted.startMs);
        assertEquals(45_000L, shifted.endMs);

        MirrlyRoundVideoMath.Segment clampedRight = MirrlyRoundVideoMath.shiftWindow(30_000L, 20_000L, 50_000L, 60_000L);
        assertEquals(40_000L, clampedRight.startMs);
        assertEquals(60_000L, clampedRight.endMs);

        MirrlyRoundVideoMath.Segment clampedLeft = MirrlyRoundVideoMath.shiftWindow(5_000L, 20_000L, -10_000L, 60_000L);
        assertEquals(0L, clampedLeft.startMs);
        assertEquals(20_000L, clampedLeft.endMs);
    }

    @Test
    public void normalizeRoundVideoAttributes_enforcesEvenSquareAndServerCap() {
        MirrlyRoundVideoMath.NormalizedAttrs rect = MirrlyRoundVideoMath.normalizeRoundVideoAttributes(1920, 1080, 75.5, 480, 50_000L);
        assertEquals(640, rect.width);
        assertEquals(640, rect.height);
        assertEquals(60.0, rect.durationSec, 0.0001);

        MirrlyRoundVideoMath.NormalizedAttrs zeroFallback = MirrlyRoundVideoMath.normalizeRoundVideoAttributes(0, 0, Double.NaN, 361, 12_500L);
        assertEquals(360, zeroFallback.width);
        assertEquals(360, zeroFallback.height);
        assertEquals(12.5, zeroFallback.durationSec, 0.0001);

        MirrlyRoundVideoMath.NormalizedAttrs oddSquare = MirrlyRoundVideoMath.normalizeRoundVideoAttributes(479, 479, 10.0, 480, 10_000L);
        assertEquals(478, oddSquare.width);
        assertEquals(478, oddSquare.height);
    }

    @Test
    public void computeSquareCropParams_handlesAspectAndRotation() {
        MirrlyRoundVideoMath.SquareCropParams landscape = MirrlyRoundVideoMath.computeSquareCropParams(1920, 1080, 0, 1.0f, 1.0f, 1.0f, 480);
        assertEquals(480, landscape.transformWidth);
        assertEquals(480, landscape.transformHeight);
        assertEquals(0, landscape.transformRotation);
        assertEquals(1080f / 1920f, landscape.cropPw, 0.0001f);
        assertEquals(1.0f, landscape.cropPh, 0.0001f);
        assertTrue(landscape.cropPx > 0.2f);
        assertEquals(0f, landscape.cropPy, 0.0001f);

        MirrlyRoundVideoMath.SquareCropParams rotated = MirrlyRoundVideoMath.computeSquareCropParams(1920, 1080, 90, 0.0f, -1.0f, 1.0f, 360);
        assertEquals(360, rotated.transformWidth);
        assertEquals(360, rotated.transformHeight);
        assertEquals(90, rotated.transformRotation);
        assertEquals(1.0f, rotated.cropPw, 0.0001f);
        assertEquals(1080f / 1920f, rotated.cropPh, 0.0001f);
        assertEquals(0f, rotated.cropPx, 0.0001f);
        assertTrue(rotated.cropPy < -0.2f);

        MirrlyRoundVideoMath.SquareCropParams zoomed = MirrlyRoundVideoMath.computeSquareCropParams(1080, 1080, 180, 1.0f, 0.0f, 2.0f, 480);
        assertEquals(2.0f, zoomed.cropScale, 0.0001f);
        assertEquals(180, zoomed.transformRotation);
        assertEquals(0.25f, zoomed.cropPx, 0.0001f);
    }

    @Test
    public void formatters_formatExpectedStrings() {
        assertEquals("0:05.3", MirrlyRoundVideoMath.formatTimeTenths(5_340L));
        assertEquals("1:02.0", MirrlyRoundVideoMath.formatTimeTenths(62_000L));
        assertEquals("0:59", MirrlyRoundVideoMath.formatClock(59_400L));
        assertEquals("1:00", MirrlyRoundVideoMath.formatClock(59_600L));
    }
}
