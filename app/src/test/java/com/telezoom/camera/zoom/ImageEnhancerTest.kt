package com.telezoom.camera.zoom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ImageEnhancerTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    @Test
    fun blendBurstFramesAveragesRandomNoise() {
        val f1 = IntArray(4) { argb(100, 120, 140) }
        val f2 = IntArray(4) { argb(110, 130, 150) }
        val f3 = IntArray(4) { argb(90, 110, 130) }
        val out = ImageEnhancer.blendBurstFrames(listOf(f1, f2, f3), 2, 2)
        for (px in out) {
            assertEquals(100, (px ushr 16) and 0xFF)
            assertEquals(120, (px ushr 8) and 0xFF)
            assertEquals(140, px and 0xFF)
        }
    }

    @Test
    fun unsharpMaskIncreasesContrastOnEdgeAndIgnoresFlatAreas() {
        // 5x5 image with a bright vertical edge down the middle.
        val w = 5
        val h = 5
        val src = IntArray(w * h) { idx ->
            val x = idx % w
            val v = if (x >= 2) 180 else 60
            argb(v, v, v)
        }
        val sharpened = ImageEnhancer.applyUnsharpMask(src, w, h, amount = 0.8f, threshold = 6)

        // Bright side adjacent to edge (x=2, y=2) should become brighter than 180.
        val brightEdge = sharpened[2 * w + 2] and 0xFF
        // Dark side adjacent to edge (x=1, y=2) should become darker than 60.
        val darkEdge = sharpened[2 * w + 1] and 0xFF
        assertTrue("Expected bright edge > 180, got $brightEdge", brightEdge > 180)
        assertTrue("Expected dark edge < 60, got $darkEdge", darkEdge < 60)

        // Interior flat pixel (x=4 is border; check uniform image separately).
        val flat = IntArray(w * h) { argb(120, 120, 120) }
        val flatOut = ImageEnhancer.applyUnsharpMask(flat, w, h, amount = 1.0f, threshold = 6)
        assertTrue(flatOut.all { abs((it and 0xFF) - 120) == 0 })
    }

    @Test
    fun outputDimensionsUpscaleSmallCropsPreservingAspectRatio() {
        val (outW, outH) = ImageEnhancer.computeOutputDimensions(
            cropWidth = 300,
            cropHeight = 400,
            minLongEdge = 1440,
            maxLongEdge = 2560
        )
        assertEquals(1440, outH)
        assertEquals(1080, outW)
    }

    @Test
    fun recommendedSharpenAmountIsZeroInsideHardwareZoom() {
        assertEquals(0f, ImageEnhancer.recommendedSharpenAmount(1.0f, 0.8f), 0.001f)
        assertTrue(ImageEnhancer.recommendedSharpenAmount(10f, 0.8f) > 0.5f)
    }
}
