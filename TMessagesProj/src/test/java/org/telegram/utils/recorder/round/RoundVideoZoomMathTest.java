package org.telegram.utils.recorder.round;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RoundVideoZoomMathTest {

    @Test
    public void computeZoomTargets_splitsHardwareAndDigitalWhenHwEnabled() {
        RoundVideoZoomMath.ZoomTargets withinHw = RoundVideoZoomMath.computeZoomTargets(
                2.5f, 1f, 0.5f, 4.0f, true, true
        );
        assertEquals(2.5f, withinHw.hardwareZoomRatio, 0.001f);
        assertEquals(1.0f, withinHw.digitalZoomRatio, 0.001f);

        RoundVideoZoomMath.ZoomTargets beyondHw = RoundVideoZoomMath.computeZoomTargets(
                8.0f, 1f, 0.5f, 4.0f, true, true
        );
        assertEquals(4.0f, beyondHw.hardwareZoomRatio, 0.001f);
        assertEquals(2.0f, beyondHw.digitalZoomRatio, 0.001f);
    }

    @Test
    public void computeZoomTargets_routesToGlWhenHwDisabledWhilePreservingLogicalUltraWide() {
        RoundVideoZoomMath.ZoomTargets digitalOnly = RoundVideoZoomMath.computeZoomTargets(
                3.0f, 1f, 0.5f, 6.0f, false, true
        );
        assertEquals(1.0f, digitalOnly.hardwareZoomRatio, 0.001f);
        assertEquals(3.0f, digitalOnly.digitalZoomRatio, 0.001f);

        RoundVideoZoomMath.ZoomTargets logicalUw = RoundVideoZoomMath.computeZoomTargets(
                0.5f, 1f, 0.5f, 6.0f, false, true
        );
        assertEquals(0.5f, logicalUw.hardwareZoomRatio, 0.001f);
        assertEquals(1.0f, logicalUw.digitalZoomRatio, 0.001f);

        RoundVideoZoomMath.ZoomTargets brokenLogicalUw = RoundVideoZoomMath.computeZoomTargets(
                0.5f, 1f, 0.5f, 6.0f, false, false
        );
        assertEquals(1.0f, brokenLogicalUw.hardwareZoomRatio, 0.001f);
        assertEquals(1.0f, brokenLogicalUw.digitalZoomRatio, 0.001f);
    }

    @Test
    public void computeZoomTargets_handlesDiscreteUltraWideLensScale() {
        RoundVideoZoomMath.ZoomTargets atNominal = RoundVideoZoomMath.computeZoomTargets(
                0.5f, 0.5f, 1f, 4.0f, true, false
        );
        assertEquals(1.0f, atNominal.hardwareZoomRatio, 0.001f);
        assertEquals(1.0f, atNominal.digitalZoomRatio, 0.001f);

        RoundVideoZoomMath.ZoomTargets intermediateHw = RoundVideoZoomMath.computeZoomTargets(
                0.8f, 0.5f, 1f, 4.0f, true, false
        );
        assertEquals(1.6f, intermediateHw.hardwareZoomRatio, 0.001f);
        assertEquals(1.0f, intermediateHw.digitalZoomRatio, 0.001f);

        RoundVideoZoomMath.ZoomTargets intermediateGl = RoundVideoZoomMath.computeZoomTargets(
                0.8f, 0.5f, 1f, 4.0f, false, false
        );
        assertEquals(1.0f, intermediateGl.hardwareZoomRatio, 0.001f);
        assertEquals(1.6f, intermediateGl.digitalZoomRatio, 0.001f);
    }

    @Test
    public void computeEvenScalerCropBounds_alignsDimensionsAndClampsBounds() {
        assertNull(RoundVideoZoomMath.computeEvenScalerCropBounds(0, 0, 0, 100, 2f));
        assertNull(RoundVideoZoomMath.computeEvenScalerCropBounds(10, 10, 5, 20, 2f));

        int[] crop = RoundVideoZoomMath.computeEvenScalerCropBounds(0, 0, 4032, 3024, 1.37f);
        assertNotNull(crop);
        int width = crop[2] - crop[0];
        int height = crop[3] - crop[1];
        assertEquals(0, width & 1);
        assertEquals(0, height & 1);
        assertTrue(crop[0] >= 0 && crop[1] >= 0 && crop[2] <= 4032 && crop[3] <= 3024);
        assertEquals(0, crop[0] & 1);
        assertEquals(0, crop[1] & 1);

        int[] minZoom = RoundVideoZoomMath.computeEvenScalerCropBounds(10, 20, 1010, 1020, 0.5f);
        assertNotNull(minZoom);
        assertEquals(10, minZoom[0]);
        assertEquals(20, minZoom[1]);
        assertEquals(1010, minZoom[2]);
        assertEquals(1020, minZoom[3]);
    }

    @Test
    public void isZoomCaptureResultMatching_verifiesAppliedAndDetectsIgnoredHalZoom() {
        assertTrue(RoundVideoZoomMath.isZoomCaptureResultMatching(
                1.1f, true, 1.0f, (int[]) null, (int[]) null
        ));

        assertTrue(RoundVideoZoomMath.isZoomCaptureResultMatching(
                2.0f, true, 1.98f, (int[]) null, (int[]) null
        ));
        assertFalse(RoundVideoZoomMath.isZoomCaptureResultMatching(
                2.0f, true, 1.0f, (int[]) null, (int[]) null
        ));
        assertFalse(RoundVideoZoomMath.isZoomCaptureResultMatching(
                2.0f, true, null, (int[]) null, (int[]) null
        ));

        int[] active = new int[]{0, 0, 4000, 3000};
        int[] crop2x = new int[]{1000, 750, 3000, 2250};
        assertTrue(RoundVideoZoomMath.isZoomCaptureResultMatching(
                2.0f, false, null, crop2x, active
        ));
        assertFalse(RoundVideoZoomMath.isZoomCaptureResultMatching(
                2.0f, false, null, active, active
        ));

        assertTrue(RoundVideoZoomMath.isZoomCaptureResultMatching(
                0.5f, true, 0.5f, (int[]) null, (int[]) null
        ));
        assertFalse(RoundVideoZoomMath.isZoomCaptureResultMatching(
                0.5f, true, 1.0f, (int[]) null, (int[]) null
        ));
        assertFalse(RoundVideoZoomMath.isZoomCaptureResultMatching(
                0.5f, false, 0.5f, active, active
        ));
    }

    @Test
    public void pickPrimaryFocalLengthMm_prefersRearStandardFocalInSortedArray() {
        assertEquals(0f, RoundVideoZoomMath.pickPrimaryFocalLengthMm(null, false), 0.001f);
        assertEquals(0f, RoundVideoZoomMath.pickPrimaryFocalLengthMm(new float[0], false), 0.001f);

        float[] multiCamAsc = new float[]{1.8f, 4.7f, 18.0f};
        assertEquals(4.7f, RoundVideoZoomMath.pickPrimaryFocalLengthMm(multiCamAsc, false), 0.001f);
        assertEquals(1.8f, RoundVideoZoomMath.pickPrimaryFocalLengthMm(multiCamAsc, true), 0.001f);
    }

    @Test
    public void ultrawideRatioHelpers_computeValidateAndSnapCorrectly() {
        assertEquals(0.5f, RoundVideoZoomMath.estimateOpticalWideRatio(2.4f, 4.8f, 4.8f, 4.8f), 0.001f);
        assertEquals(1.0f, RoundVideoZoomMath.estimateOpticalWideRatio(0f, 4.8f, 4.8f, 4.8f), 0.001f);

        // Smaller sensor ultrawide (4.5mm sensor, 1.9mm focal) vs larger main sensor (9.6mm sensor, 6.7mm focal)
        float ratio = RoundVideoZoomMath.estimateOpticalWideRatio(1.9f, 4.5f, 6.7f, 9.6f);
        assertTrue(ratio > 0.55f && ratio < 0.65f);

        assertTrue(RoundVideoZoomMath.isValidUltraWideRatio(0.5f));
        assertTrue(RoundVideoZoomMath.isValidUltraWideRatio(0.75f));
        assertTrue(RoundVideoZoomMath.isValidUltraWideRatio(0.85f));
        assertFalse(RoundVideoZoomMath.isValidUltraWideRatio(0.95f));
        assertFalse(RoundVideoZoomMath.isValidUltraWideRatio(0.25f));

        assertEquals(0.5f, RoundVideoZoomMath.snapUltraWideRatio(0.52f), 0.001f);
        assertEquals(0.5f, RoundVideoZoomMath.snapUltraWideRatio(0.20f), 0.001f);
        assertEquals(0.6f, RoundVideoZoomMath.snapUltraWideRatio(0.62f), 0.001f);
        assertEquals(0.7f, RoundVideoZoomMath.snapUltraWideRatio(0.72f), 0.001f);
        assertEquals(0.8f, RoundVideoZoomMath.snapUltraWideRatio(0.80f), 0.001f);
        assertEquals(0.8f, RoundVideoZoomMath.snapUltraWideRatio(0.85f), 0.001f);
    }

    @Test
    public void wideRatioRecoversLargeBinnedMainSensorWhileRejectingFixed2MpMacro() {
        // 8MP ultra-wide (1.7mm, 3.2mm sensor) paired with a large main sensor (6.9mm, 11.2mm):
        // naive FOV ratio would be ~0.98x, whereas guarded optical ratio lands cleanly at ~0.5x.
        float guardedUwRatio = RoundVideoZoomMath.estimateOpticalWideRatio(
                1.7f, 3.2f, 8_000_000L, 6.9f, 11.2f
        );
        assertTrue(RoundVideoZoomMath.isValidUltraWideRatio(guardedUwRatio));
        assertEquals(0.5f, RoundVideoZoomMath.snapUltraWideRatio(guardedUwRatio), 0.001f);

        // 2MP fixed-focus no-flash macro inside 0.72..0.88 must stay excluded from ultra-wide.
        assertTrue(RoundVideoZoomMath.isLikelyDedicatedFixedMacroOverUltraWide(
                0.76f, 0f, 1_920_000L, false, false
        ));
        assertTrue(RoundVideoZoomMath.isLikelyDedicatedFixedMacroOverUltraWide(
                0.85f, 0f, 1_920_000L, false, false
        ));
        assertFalse(RoundVideoZoomMath.isLikelyDedicatedFixedMacroOverUltraWide(
                0.85f, 0f, 8_000_000L, false, false
        ));
        assertFalse(RoundVideoZoomMath.isLikelyDedicatedFixedMacroOverUltraWide(
                0.55f, 0f, 8_000_000L, false, false
        ));
        // Small 2MP macro sensor must not be rescued into ultra-wide range when FOV proxy exceeds 1.0x.
        float unrescued2Mp = RoundVideoZoomMath.estimateOpticalWideRatio(
                1.77f, 1.96f, 1_920_000L, 4.7f, 6.4f
        );
        assertFalse(RoundVideoZoomMath.isValidUltraWideRatio(unrescued2Mp));
    }

    @Test
    public void facingZoomCeilings_capFrontSingleSensorAndPreserveRear10x() {
        assertEquals(4.0f, RoundVideoZoomMath.getMaxZoomRatioForFacing(true), 0.001f);
        assertEquals(10.0f, RoundVideoZoomMath.getMaxZoomRatioForFacing(false), 0.001f);

        assertEquals(2.0f, RoundVideoZoomMath.getNativeUiZoomCeiling(true, 4.0f), 0.001f);
        assertEquals(1.5f, RoundVideoZoomMath.getNativeUiZoomCeiling(true, 1.5f), 0.001f);
        assertEquals(4.0f, RoundVideoZoomMath.getNativeUiZoomCeiling(false, 4.0f), 0.001f);
        assertEquals(4.0f, RoundVideoZoomMath.getNativeUiZoomCeiling(false, 8.0f), 0.001f);
    }

    @Test
    public void isZoomCaptureResultMatching_verifiesModestHardwareZoomAbove112() {
        assertFalse(RoundVideoZoomMath.isZoomCaptureResultMatching(
                1.18f, true, 1.0f, (int[]) null, (int[]) null
        ));
        assertTrue(RoundVideoZoomMath.isZoomCaptureResultMatching(
                1.18f, true, 1.18f, (int[]) null, (int[]) null
        ));
    }

    @Test
    public void resolveHardwareMaxZoom_fallsBackToScalerWhenControlZoomStubbed() {
        assertEquals(6.0f, RoundVideoZoomMath.resolveHardwareMaxZoom(true, null, 6.0f, 10.0f), 0.001f);
        assertEquals(4.0f, RoundVideoZoomMath.resolveHardwareMaxZoom(true, 1.0f, 4.0f, 10.0f), 0.001f);
        assertEquals(4.0f, RoundVideoZoomMath.resolveHardwareMaxZoom(true, 8.0f, 4.0f, 4.0f), 0.001f);
        assertEquals(1.0f, RoundVideoZoomMath.resolveHardwareMaxZoom(true, null, null, 4.0f), 0.001f);
        assertEquals(5.0f, RoundVideoZoomMath.resolveHardwareMaxZoom(false, 8.0f, 5.0f, 10.0f), 0.001f);
    }

    @Test
    public void stepSmoothedZoom_convergesMonotonicallyWithinClampedBounds() {
        float current = 1.0f;
        float target = 3.0f;
        for (int i = 0; i < 6; i++) {
            float next = RoundVideoZoomMath.stepSmoothedZoom(current, target, 0.016f, 0.042f);
            assertTrue(next > current);
            assertTrue(next < target);
            current = next;
        }
        float jumpedAfterPause = RoundVideoZoomMath.stepSmoothedZoom(1.0f, 4.0f, 5.0f, 0.042f);
        assertTrue(jumpedAfterPause < 4.0f);
        assertEquals(target, RoundVideoZoomMath.stepSmoothedZoom(2.9997f, target, 0.016f, 0.042f), 0.0001f);
    }

    @Test
    public void computeOpticalSwitchScales_bridgesWideAndMainWithoutEdgeArtifacts() {
        RoundVideoZoomMath.SwitchScalePair toMainStart =
                RoundVideoZoomMath.computeOpticalSwitchScales(0.6f, 1.0f, 0f);
        RoundVideoZoomMath.SwitchScalePair toMainEnd =
                RoundVideoZoomMath.computeOpticalSwitchScales(0.6f, 1.0f, 1f);
        assertEquals(1.0f, toMainStart.oldScale, 0.001f);
        assertTrue(toMainStart.newScale >= 1.0f);
        assertTrue(toMainEnd.oldScale > 1.5f);
        assertEquals(1.0f, toMainEnd.newScale, 0.001f);

        RoundVideoZoomMath.SwitchScalePair toWideStart =
                RoundVideoZoomMath.computeOpticalSwitchScales(1.0f, 0.6f, 0f);
        RoundVideoZoomMath.SwitchScalePair toWideMid =
                RoundVideoZoomMath.computeOpticalSwitchScales(1.0f, 0.6f, 0.5f);
        RoundVideoZoomMath.SwitchScalePair toWideEnd =
                RoundVideoZoomMath.computeOpticalSwitchScales(1.0f, 0.6f, 1f);
        assertTrue(toWideStart.newScale > 1.5f && toWideStart.newScale <= 1.85f);
        assertTrue(toWideMid.newScale < toWideStart.newScale && toWideMid.newScale > toWideEnd.newScale);
        assertEquals(1.0f, toWideEnd.newScale, 0.001f);
        assertTrue(toWideEnd.oldScale >= 1.0f);

        RoundVideoZoomMath.SwitchScalePair flip =
                RoundVideoZoomMath.computeOpticalSwitchScales(1.0f, 1.0f, 0.5f);
        assertTrue(flip.oldScale >= 1.0f && flip.newScale >= 1.0f);
    }

    @Test
    public void xiaomi11TProSpecs_detectsUltraWide06xAndDedicatedTelemacro2x() {
        // Main s5khm2: 5.96mm, 8.40x6.30mm, minFocus=10.0D
        // Ultra-wide imx355: 1.66mm, 3.70x2.80mm, minFocus=0.0D, AF=[0]
        float uwRatio = RoundVideoZoomMath.estimateOpticalWideRatio(1.66f, 3.70f, 8_081_920L, 5.96f, 8.40f);
        assertTrue(RoundVideoZoomMath.isValidUltraWideRatio(uwRatio));
        assertEquals(0.6f, RoundVideoZoomMath.snapUltraWideRatio(uwRatio), 0.001f);
        assertFalse(RoundVideoZoomMath.isLikelyDedicatedMacroSensor(0f, 8_081_920L, false, true, 1f / uwRatio));

        // Telemacro s5k5e9: 4.10mm, 2.92x2.20mm, minFocus=33.33D (~3cm), AF=[0,1,2,3,4], 5MP
        float macroMag = RoundVideoZoomMath.estimateOpticalMagnificationVsMain(4.10f, 2.92f, 5.96f, 8.40f);
        float macroAsWideRatio = RoundVideoZoomMath.estimateOpticalWideRatio(4.10f, 2.92f, 5_038_848L, 5.96f, 8.40f);
        assertTrue(macroMag > 1.9f && macroMag < 2.1f);
        assertFalse(RoundVideoZoomMath.isValidUltraWideRatio(macroAsWideRatio));
        assertTrue(RoundVideoZoomMath.isLikelyDedicatedMacroSensor(33.33f, 5_038_848L, true, true, macroMag));

        // Dedicated telemacro (33.33D, standalone) beats main fallback and physical copy at same FPS.
        float standaloneMacroScore = RoundVideoZoomMath.scoreMacroCandidate(true, 33.33f, true, true);
        float physicalMacroScore = RoundVideoZoomMath.scoreMacroCandidate(true, 33.33f, true, false);
        assertTrue(standaloneMacroScore < physicalMacroScore);

        // Main sensor supports software macro fallback only with AF_MODE_MACRO and close focus.
        assertTrue(RoundVideoZoomMath.supportsMainSensorMacroFallback(10.0f, true));
        assertFalse(RoundVideoZoomMath.supportsMainSensorMacroFallback(10.0f, false));
        assertFalse(RoundVideoZoomMath.supportsMainSensorMacroFallback(0.0f, true));

        // Fixed-focus 2MP flash-less macro sensor is recognized cleanly.
        assertTrue(RoundVideoZoomMath.isLikelyDedicatedMacroSensor(0f, 1_920_000L, false, false, 0.8f));
    }
}
