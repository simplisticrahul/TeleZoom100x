package com.telezoom.camera.moon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class MoonDetectorTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    private fun syntheticMoonFrame(
        w: Int = 96,
        h: Int = 128,
        cx: Float = 50f,
        cy: Float = 60f,
        radius: Float = 14f,
        skyRgb: Int = 8,
        moonRgb: Int = 248
    ): IntArray {
        return IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val d = hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
            if (d <= radius) argb(moonRgb, moonRgb, moonRgb - 8) else argb(skyRgb, skyRgb, skyRgb + 6)
        }
    }

    @Test
    fun detectsBrightMoonOrbInDarkNightSky() {
        val frame = syntheticMoonFrame()
        val det = MoonDetector.detect(
            pixels = frame,
            width = 96,
            height = 128,
            ephemerisAngleErrorDeg = 6.0,
            moonAboveHorizon = true,
            totalZoom = 30f
        )
        assertTrue("Expected moon detected, got $det", det.detected)
        assertTrue(det.isEphemerisAligned)
        assertTrue(det.isOverexposed)
        assertEquals(50f / 96f, det.centerX, 0.03f)
        assertEquals(60f / 128f, det.centerY, 0.03f)
        assertTrue("Confidence should be high: ${det.confidence}", det.confidence > 0.78f)
    }

    @Test
    fun rejectsBrightDaylightWall() {
        val wall = IntArray(96 * 128) { argb(200, 200, 200) }
        val det = MoonDetector.detect(wall, 96, 128, totalZoom = 30f)
        assertFalse(det.detected)
    }

    @Test
    fun rejectsLongThinFluorescentTube() {
        val w = 96
        val h = 128
        val tube = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (y in 60..63 && x in 8..88) argb(250, 250, 250) else argb(6, 6, 8)
        }
        val det = MoonDetector.detect(tube, w, h, totalZoom = 20f)
        assertFalse("Thin tube must be rejected: $det", det.detected)
    }

    @Test
    fun suppressesFalsePositiveWhenMoonBelowHorizon() {
        val lamp = syntheticMoonFrame(radius = 8f, skyRgb = 48, moonRgb = 200)
        val det = MoonDetector.detect(
            pixels = lamp,
            width = 96,
            height = 128,
            ephemerisAngleErrorDeg = null,
            moonAboveHorizon = false,
            totalZoom = 20f
        )
        assertFalse("Expected below-horizon false positive suppressed: $det", det.detected)
    }

    @Test
    fun detectsShiftedCentroidsForBurstAlignment() {
        val f1 = syntheticMoonFrame(cx = 40f, cy = 50f, radius = 10f)
        val f2 = syntheticMoonFrame(cx = 46f, cy = 55f, radius = 10f)
        val f3 = syntheticMoonFrame(cx = 36f, cy = 46f, radius = 10f)

        val stacked = MoonEnhancer.alignAndStackMoonFrames(listOf(f1, f2, f3), 96, 128)
        val (sx, sy) = MoonEnhancer.findBrightCentroid(stacked, 96, 128)
        assertTrue("Expected aligned centroid near (40,50), got ($sx,$sy)", abs(sx - 40f) < 1.5f && abs(sy - 50f) < 1.5f)
    }
}
