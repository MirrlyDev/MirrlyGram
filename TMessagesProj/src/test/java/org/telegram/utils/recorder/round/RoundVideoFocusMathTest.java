package org.telegram.utils.recorder.round;

import android.hardware.camera2.CameraMetadata;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RoundVideoFocusMathTest {

    @Test
    public void chooseContinuousAfModePrioritizesVideoThenPictureThenAutoThenOff() {
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                RoundVideoFocusMath.chooseContinuousAfMode(new int[]{
                        CameraMetadata.CONTROL_AF_MODE_OFF,
                        CameraMetadata.CONTROL_AF_MODE_AUTO,
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                })
        );
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                RoundVideoFocusMath.chooseContinuousAfMode(new int[]{
                        CameraMetadata.CONTROL_AF_MODE_OFF,
                        CameraMetadata.CONTROL_AF_MODE_AUTO,
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                })
        );
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_AUTO,
                RoundVideoFocusMath.chooseContinuousAfMode(new int[]{
                        CameraMetadata.CONTROL_AF_MODE_OFF,
                        CameraMetadata.CONTROL_AF_MODE_AUTO
                })
        );
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_OFF,
                RoundVideoFocusMath.chooseContinuousAfMode(new int[]{
                        CameraMetadata.CONTROL_AF_MODE_OFF
                })
        );
        assertEquals(-1, RoundVideoFocusMath.chooseContinuousAfMode(new int[0]));
        assertEquals(-1, RoundVideoFocusMath.chooseContinuousAfMode(null));
    }

    @Test
    public void macroModePrefersContinuousVideoForStreamAndMacroForTapFocus() {
        int[] fullModes = new int[]{
                CameraMetadata.CONTROL_AF_MODE_OFF,
                CameraMetadata.CONTROL_AF_MODE_AUTO,
                CameraMetadata.CONTROL_AF_MODE_MACRO,
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        };
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                RoundVideoFocusMath.chooseContinuousAfMode(fullModes, true)
        );
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_MACRO,
                RoundVideoFocusMath.chooseTapAfMode(fullModes, true)
        );
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_AUTO,
                RoundVideoFocusMath.chooseTapAfMode(fullModes, false)
        );
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_MACRO,
                RoundVideoFocusMath.chooseContinuousAfMode(new int[]{
                        CameraMetadata.CONTROL_AF_MODE_OFF,
                        CameraMetadata.CONTROL_AF_MODE_AUTO,
                        CameraMetadata.CONTROL_AF_MODE_MACRO,
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                }, true)
        );
    }

    @Test
    public void supportsTapToFocusChecksAutoModeRegionsAndMinimumFocusDistance() {
        int[] modesWithAuto = new int[]{
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                CameraMetadata.CONTROL_AF_MODE_AUTO
        };
        assertTrue(RoundVideoFocusMath.supportsTapToFocus(modesWithAuto, 1, 10.0f));
        assertTrue(RoundVideoFocusMath.supportsTapToFocus(modesWithAuto, 2, null));
        assertFalse(RoundVideoFocusMath.supportsTapToFocus(modesWithAuto, 0, 10.0f));
        assertFalse(RoundVideoFocusMath.supportsTapToFocus(modesWithAuto, 1, 0.0f));
        assertFalse(RoundVideoFocusMath.supportsTapToFocus(
                new int[]{CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO},
                1,
                10.0f
        ));
        assertFalse(RoundVideoFocusMath.supportsTapToFocus(null, 1, 10.0f));
    }

    @Test
    public void centerTapMapsToSensorCenterAcrossAllOrientationsAndFacings() {
        int[] rotations = new int[]{0, 90, 180, 270};
        boolean[] facings = new boolean[]{false, true};
        for (int dispRot : rotations) {
            for (int sensorRot : rotations) {
                for (boolean front : facings) {
                    int[] bounds = RoundVideoFocusMath.computeTapFocusRectBounds(
                            0.5f,
                            0.5f,
                            dispRot,
                            sensorRot,
                            front,
                            1920,
                            1080,
                            960,
                            0,
                            0,
                            4000,
                            3000,
                            1.0f,
                            false,
                            1.0f,
                            RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
                    );
                    assertNotNull(bounds);
                    int centerX = (bounds[0] + bounds[2]) / 2;
                    int centerY = (bounds[1] + bounds[3]) / 2;
                    assertTrue(Math.abs(centerX - 2000) <= 2);
                    assertTrue(Math.abs(centerY - 1500) <= 2);
                }
            }
        }
    }

    @Test
    public void backCameraTapMapsDirectionsAcrossPortraitAndLandscapeDisplayRotations() {
        int[] topPortrait = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.5f,
                0.15f,
                0,
                90,
                false,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                1.0f,
                true,
                1.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        assertNotNull(topPortrait);
        int topPortraitCx = (topPortrait[0] + topPortrait[2]) / 2;
        int topPortraitCy = (topPortrait[1] + topPortrait[3]) / 2;
        assertTrue(topPortraitCx < 1500);
        assertTrue(Math.abs(topPortraitCy - 1500) <= 2);

        int[] rightPortrait = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.85f,
                0.5f,
                0,
                90,
                false,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                1.0f,
                true,
                1.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        assertNotNull(rightPortrait);
        int rightPortraitCx = (rightPortrait[0] + rightPortrait[2]) / 2;
        int rightPortraitCy = (rightPortrait[1] + rightPortrait[3]) / 2;
        assertTrue(Math.abs(rightPortraitCx - 2000) <= 2);
        assertTrue(rightPortraitCy < 1000);

        int[] topLandscape90 = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.5f,
                0.15f,
                90,
                90,
                false,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                1.0f,
                true,
                1.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        assertNotNull(topLandscape90);
        int topLandscapeCx = (topLandscape90[0] + topLandscape90[2]) / 2;
        int topLandscapeCy = (topLandscape90[1] + topLandscape90[3]) / 2;
        assertTrue(Math.abs(topLandscapeCx - 2000) <= 2);
        assertTrue(topLandscapeCy < 1000);
    }

    @Test
    public void frontCameraMirrorsHorizontallyInNaturalOrientationBeforeSensorRotation() {
        int[] leftTap = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.15f,
                0.5f,
                0,
                270,
                true,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                1.0f,
                true,
                1.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        int[] rightTap = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.85f,
                0.5f,
                0,
                270,
                true,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                1.0f,
                true,
                1.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        assertNotNull(leftTap);
        assertNotNull(rightTap);
        int leftCx = (leftTap[0] + leftTap[2]) / 2;
        int leftCy = (leftTap[1] + leftTap[3]) / 2;
        int rightCx = (rightTap[0] + rightTap[2]) / 2;
        int rightCy = (rightTap[1] + rightTap[3]) / 2;

        assertTrue(Math.abs(leftCx - 2000) <= 2);
        assertTrue(Math.abs(rightCx - 2000) <= 2);
        assertTrue(leftCy > 2000);
        assertTrue(rightCy < 1000);
        assertTrue(Math.abs((leftCy - 1500) + (rightCy - 1500)) <= 2);
    }

    @Test
    public void controlZoomRatioVsLegacyScalerCropAndDigitalZoomScaleRegionCorrectly() {
        int[] base = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.75f,
                0.5f,
                0,
                90,
                false,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                1.0f,
                true,
                1.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        int[] androidRZoom2x = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.75f,
                0.5f,
                0,
                90,
                false,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                2.0f,
                true,
                1.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        int[] legacyCropZoom2x = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.75f,
                0.5f,
                0,
                90,
                false,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                2.0f,
                false,
                1.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        int[] digitalGlZoom2x = RoundVideoFocusMath.computeTapFocusRectBounds(
                0.75f,
                0.5f,
                0,
                90,
                false,
                1440,
                1080,
                960,
                0,
                0,
                4000,
                3000,
                2.0f,
                true,
                2.0f,
                RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
        );
        assertNotNull(base);
        assertNotNull(androidRZoom2x);
        assertNotNull(legacyCropZoom2x);
        assertNotNull(digitalGlZoom2x);

        int baseOffsetY = (base[1] + base[3]) / 2 - 1500;
        int androidROffsetY = (androidRZoom2x[1] + androidRZoom2x[3]) / 2 - 1500;
        int legacyOffsetY = (legacyCropZoom2x[1] + legacyCropZoom2x[3]) / 2 - 1500;
        int digitalOffsetY = (digitalGlZoom2x[1] + digitalGlZoom2x[3]) / 2 - 1500;

        assertEquals(baseOffsetY, androidROffsetY);
        assertTrue(Math.abs(legacyOffsetY * 2 - baseOffsetY) <= 4);
        assertTrue(Math.abs(digitalOffsetY * 2 - baseOffsetY) <= 4);
    }

    @Test
    public void edgeTapsClampStrictlyInsideNonZeroOriginActiveArray() {
        float[][] corners = new float[][]{
                {0f, 0f}, {1f, 0f}, {0f, 1f}, {1f, 1f}, {-0.5f, 1.5f}
        };
        for (float[] point : corners) {
            int[] bounds = RoundVideoFocusMath.computeTapFocusRectBounds(
                    point[0],
                    point[1],
                    0,
                    90,
                    false,
                    1920,
                    1080,
                    1080,
                    16,
                    24,
                    4016,
                    3024,
                    1.0f,
                    false,
                    1.0f,
                    RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION
            );
            assertNotNull(bounds);
            assertTrue(bounds[0] >= 16);
            assertTrue(bounds[1] >= 24);
            assertTrue(bounds[2] <= 4016);
            assertTrue(bounds[3] <= 3024);
            assertTrue(bounds[2] > bounds[0]);
            assertTrue(bounds[3] > bounds[1]);
        }
        assertNull(RoundVideoFocusMath.computeTapFocusRectBounds(
                0.5f, 0.5f, 0, 90, false, 0, 1080, 960, 0, 0, 4000, 3000,
                1f, true, 1f, RoundVideoFocusMath.DEFAULT_AF_BOX_FRACTION));
    }

    @Test
    public void afSelectionAndTapSupportHandleMacroFallbackCleanly() {
        int[] macroOnlyAf = new int[]{
                CameraMetadata.CONTROL_AF_MODE_OFF,
                CameraMetadata.CONTROL_AF_MODE_MACRO
        };
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_MACRO,
                RoundVideoFocusMath.chooseContinuousAfMode(macroOnlyAf)
        );
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_AUTO,
                RoundVideoFocusMath.chooseTapAfMode(
                        new int[]{CameraMetadata.CONTROL_AF_MODE_AUTO, CameraMetadata.CONTROL_AF_MODE_MACRO}
                )
        );
        assertEquals(
                CameraMetadata.CONTROL_AF_MODE_MACRO,
                RoundVideoFocusMath.chooseTapAfMode(macroOnlyAf)
        );
        assertTrue(RoundVideoFocusMath.supportsTapToFocus(macroOnlyAf, 1, 14.0f));
    }

    @Test
    public void exposureCompensationMathMapsClampsAndConvertsEvStops() {
        assertFalse(RoundVideoFocusMath.isExposureCompensationSupported(0, 0, 0.333f));
        assertFalse(RoundVideoFocusMath.isExposureCompensationSupported(-12, 12, 0f));
        assertTrue(RoundVideoFocusMath.isExposureCompensationSupported(-12, 12, 1f / 3f));

        // [-12..+12] at 1/3 EV -> +-4.0 EV hardware clamped to +-2.5 EV UI comfort range
        float[] bounds = RoundVideoFocusMath.computeExposureEvBounds(-12, 12, 1f / 3f);
        assertEquals(-2.5f, bounds[0], 0.001f);
        assertEquals(2.5f, bounds[1], 0.001f);

        assertEquals(0, RoundVideoFocusMath.normalizedToCompensationIndex(0f, -12, 12, 1f / 3f));
        assertEquals(8, RoundVideoFocusMath.normalizedToCompensationIndex(1f, -12, 12, 1f / 3f));
        assertEquals(-8, RoundVideoFocusMath.normalizedToCompensationIndex(-1f, -12, 12, 1f / 3f));
        assertEquals(2.0f, RoundVideoFocusMath.compensationIndexToEv(6, 1f / 3f), 0.001f);
    }
}
