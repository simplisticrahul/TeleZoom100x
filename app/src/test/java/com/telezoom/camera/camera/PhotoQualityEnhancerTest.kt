package com.telezoom.camera.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoQualityEnhancerTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    @Test
    fun naturalStyleLiftsDimShadowsWithoutClippingHighlights() {
        val w = 8
        val h = 8
        val src = IntArray(w * h) { idx ->
            when {
                idx < 32 -> argb(32, 32, 32)   // deep shadow region
                idx < 56 -> argb(128, 128, 128) // midtone
                else -> argb(250, 250, 250)     // near-white highlight
            }
        }
        val out = PhotoQualityEnhancer.enhancePhotoPixels(src, w, h, PhotoStyle.NATURAL)
        val shadowOut = out[10] and 0xFF
        val highlightOut = out[60] and 0xFF

        assertTrue("Expected shadow lifted above 32, got $shadowOut", shadowOut > 32)
        assertTrue("Expected highlight safely <= 255, got $highlightOut", highlightOut <= 255)
    }

    @Test
    fun offStyleReturnsUnmodifiedCopy() {
        val src = IntArray(16) { argb(40, 80, 120) }
        val out = PhotoQualityEnhancer.enhancePhotoPixels(src, 4, 4, PhotoStyle.OFF)
        for (i in src.indices) {
            assertEquals(src[i], out[i])
        }
    }

    @Test
    fun warmStyleShiftsRedAboveBlueComparedToCoolStyle() {
        val src = IntArray(64) { argb(130, 130, 130) }
        val warm = PhotoQualityEnhancer.enhancePhotoPixels(src, 8, 8, PhotoStyle.WARM)
        val cool = PhotoQualityEnhancer.enhancePhotoPixels(src, 8, 8, PhotoStyle.COOL)

        val warmDiff = ((warm[20] ushr 16) and 0xFF) - (warm[20] and 0xFF)
        val coolDiff = ((cool[20] ushr 16) and 0xFF) - (cool[20] and 0xFF)
        assertTrue("Warm ($warmDiff) should favor red over Cool ($coolDiff)", warmDiff > coolDiff)
    }

    @Test
    fun easeInOutCubicMatchesEndpointsAndMidpoint() {
        assertEquals(0f, PhotoQualityEnhancer.easeInOutCubic(0f), 0.001f)
        assertEquals(0.5f, PhotoQualityEnhancer.easeInOutCubic(0.5f), 0.001f)
        assertEquals(1f, PhotoQualityEnhancer.easeInOutCubic(1f), 0.001f)
        assertTrue(PhotoQualityEnhancer.easeInOutCubic(0.25f) < 0.25f)
        assertTrue(PhotoQualityEnhancer.easeInOutCubic(0.75f) > 0.75f)
    }
}
