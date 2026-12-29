package com.telezoom.camera.zoom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HybridZoomEngineTest {

    @Test
    fun hardwareZoomRangeHasNoDigitalCrop() {
        val plan = HybridZoomEngine.computePlan(
            targetZoom = 4.5f,
            hwMinZoom = 0.6f,
            hwMaxZoom = 10f,
            panX = 0.8f,
            panY = -0.6f
        )
        assertEquals(4.5f, plan.hardwareZoomRatio, 0.001f)
        assertEquals(1.0f, plan.digitalMultiplier, 0.001f)
        assertEquals(ZoomTier.HARDWARE, plan.tier)
        assertEquals(0f, plan.panX, 0.001f)
        assertEquals(0f, plan.panY, 0.001f)
        assertEquals(0f, plan.cropInHardwareFrame.left, 0.001f)
        assertEquals(1f, plan.cropInHardwareFrame.right, 0.001f)
    }

    @Test
    fun zoomTo100xSplitsHardwareAndDigitalMultiplier() {
        val plan = HybridZoomEngine.computePlan(
            targetZoom = 100f,
            hwMinZoom = 0.6f,
            hwMaxZoom = 8f,
            panX = 0f,
            panY = 0f
        )
        assertEquals(8f, plan.hardwareZoomRatio, 0.001f)
        assertEquals(12.5f, plan.digitalMultiplier, 0.001f)
        assertEquals(ZoomTier.EXTREME_DIGITAL, plan.tier)
        assertEquals(0.08f, plan.cropInHardwareFrame.width, 0.001f)
        assertEquals(0.5f, plan.cropInHardwareFrame.centerX, 0.001f)
        assertEquals(2400, plan.estimatedFocalLengthMm)
    }

    @Test
    fun hybridTierClassifiedBetweenHwMaxAnd3xDigital() {
        val plan = HybridZoomEngine.computePlan(
            targetZoom = 20f,
            hwMinZoom = 1f,
            hwMaxZoom = 10f
        )
        assertEquals(2f, plan.digitalMultiplier, 0.001f)
        assertEquals(ZoomTier.HYBRID, plan.tier)
    }

    @Test
    fun ultraWideTierBelow1x() {
        val plan = HybridZoomEngine.computePlan(
            targetZoom = 0.6f,
            hwMinZoom = 0.6f,
            hwMaxZoom = 5f
        )
        assertEquals(ZoomTier.ULTRA_WIDE, plan.tier)
        assertEquals(0.6f, plan.hardwareZoomRatio, 0.001f)
    }

    @Test
    fun cropRegionAlwaysStaysInsideUnitSquareWhenPannedToExtremes() {
        for (panX in listOf(-3f, -1f, -0.5f, 0f, 0.5f, 1f, 3f)) {
            for (panY in listOf(-3f, -1f, 0f, 1f, 3f)) {
                val crop = HybridZoomEngine.computeCropRegion(
                    digitalMultiplier = 10f,
                    panX = panX,
                    panY = panY
                )
                assertTrue("left >= 0: ${crop.left}", crop.left >= -0.0001f)
                assertTrue("top >= 0: ${crop.top}", crop.top >= -0.0001f)
                assertTrue("right <= 1: ${crop.right}", crop.right <= 1.0001f)
                assertTrue("bottom <= 1: ${crop.bottom}", crop.bottom <= 1.0001f)
                assertEquals(0.1f, crop.width, 0.001f)
                assertEquals(0.1f, crop.height, 0.001f)
            }
        }
    }

    @Test
    fun logarithmicSliderRoundTripsAccurately() {
        val stops = listOf(0.6f, 1f, 2f, 5f, 10f, 25f, 50f, 75f, 100f)
        for (stop in stops) {
            val f = HybridZoomEngine.zoomToSliderFraction(stop, minZoom = 0.6f, maxZoom = 100f)
            val roundTrip = HybridZoomEngine.sliderFractionToZoom(f, minZoom = 0.6f, maxZoom = 100f)
            assertTrue("Expected $stop, got $roundTrip", abs(roundTrip - stop) < 0.05f)
        }
    }

    @Test
    fun zoomLockDampsPinchGestureAbove20x() {
        val normal = HybridZoomEngine.applyPinchScale(
            currentZoom = 40f,
            gestureScale = 1.5f,
            minZoom = 1f,
            zoomLockEnabled = false
        )
        val damped = HybridZoomEngine.applyPinchScale(
            currentZoom = 40f,
            gestureScale = 1.5f,
            minZoom = 1f,
            zoomLockEnabled = true
        )
        assertEquals(60f, normal, 0.01f)
        assertTrue("Expected damped zoom < normal zoom ($damped < $normal)", damped < normal)
        assertTrue("Expected damped zoom > 40f", damped > 40f)
    }

    @Test
    fun dynamicPresetsIncludeUltraWideOnlyWhenSupported() {
        val withUltra = HybridZoomEngine.buildZoomPresets(hwMinZoom = 0.6f)
        assertEquals(0.6f, withUltra.first(), 0.01f)
        assertTrue(withUltra.contains(100f))

        val withoutUltra = HybridZoomEngine.buildZoomPresets(hwMinZoom = 1.0f)
        assertFalse(withoutUltra.any { it < 1f })
        assertEquals(1f, withoutUltra.first(), 0.01f)
        assertEquals(100f, withoutUltra.last(), 0.01f)
    }

    @Test
    fun crossedDetentDetectsPresetCrossing() {
        val presets = listOf(1f, 2f, 5f, 10f, 30f, 50f, 100f)
        assertEquals(10f, HybridZoomEngine.crossedDetent(9.2f, 10.4f, presets))
        assertEquals(30f, HybridZoomEngine.crossedDetent(31.0f, 29.5f, presets))
        assertNull(HybridZoomEngine.crossedDetent(12.0f, 14.0f, presets))
        assertNotNull(HybridZoomEngine.crossedDetent(99.0f, 100f, presets))
    }

    @Test
    fun previewTranslationMatchesOppositeDirectionOfPan() {
        val (tx, ty) = HybridZoomEngine.computePreviewTranslationPx(
            viewWidth = 1000f,
            viewHeight = 2000f,
            digitalMultiplier = 3f,
            panX = 1f,
            panY = -1f
        )
        // maxShiftX = 1000 * (3 - 1) * 0.5 = 1000; panX=+1 shifts image left (-1000)
        assertEquals(-1000f, tx, 0.1f)
        assertEquals(2000f, ty, 0.1f)
    }

    @Test
    fun formatZoomLabelFormatsCleanly() {
        assertEquals("0.6×", HybridZoomEngine.formatZoomLabel(0.6f))
        assertEquals("1×", HybridZoomEngine.formatZoomLabel(1.0f))
        assertEquals("12.4×", HybridZoomEngine.formatZoomLabel(12.4f))
        assertEquals("12×", HybridZoomEngine.formatZoomLabel(12.4f, compact = true))
        assertEquals("100×", HybridZoomEngine.formatZoomLabel(100f))
    }
}
