package com.telezoom.camera.moon

import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.hypot

class MoonEnhancerAndRendererTest {

    @Test
    fun rendererProducesDarkNewMoonAndBrightFullMoon() {
        val fullSnap = LunarEphemeris.compute(
            Instant.parse("2024-01-25T17:54:00Z").toEpochMilli(),
            latitudeDeg = 28.61,
            longitudeDeg = 77.21
        )
        val newSnap = LunarEphemeris.compute(
            Instant.parse("2024-04-08T18:21:00Z").toEpochMilli(),
            latitudeDeg = 28.61,
            longitudeDeg = 77.21
        )

        val fullDisc = LunarSurfaceRenderer.renderLunarDisc(fullSnap, sizePx = 128, includeEarthshine = false)
        val newDisc = LunarSurfaceRenderer.renderLunarDisc(newSnap, sizePx = 128, includeEarthshine = false)

        val fullMean = meanOpaqueLuma(fullDisc)
        val newMean = meanOpaqueLuma(newDisc)

        assertTrue("Full moon should be bright ($fullMean)", fullMean > 80.0)
        assertTrue("New moon should be near black ($newMean)", newMean < 10.0)
        assertTrue(fullMean > newMean * 8.0)
    }

    @Test
    fun astroFusionPreservesDarkSpaceAroundDetectedOrb() {
        val w = 128
        val h = 128
        val raw = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val d = hypot((x - 64).toDouble(), (y - 64).toDouble())
            if (d <= 32.0) (0xFF shl 24) or (220 shl 16) or (220 shl 8) or 215
            else (0xFF shl 24) or (22 shl 16) or (22 shl 8) or 30
        }
        val det = MoonDetection(
            detected = true,
            confidence = 0.9f,
            centerX = 0.5f,
            centerY = 0.5f,
            radiusNorm = 32f / 128f,
            discMeanLuma = 218f,
            skyMeanLuma = 24f,
            isEphemerisAligned = true,
            isOverexposed = false
        )
        val realEnh = MoonEnhancer.enhanceRealMoonPixels(raw, w, h, det, sharpenStrength = 0.7f)
        val snap = LunarEphemeris.compute(
            Instant.parse("2024-01-25T17:54:00Z").toEpochMilli(),
            latitudeDeg = 28.61,
            longitudeDeg = 77.21
        )
        val disc = LunarSurfaceRenderer.renderLunarDisc(snap, sizePx = 128)
        val fused = MoonEnhancer.fuseWithAstroDetail(realEnh, w, h, det, disc, discSizePx = 128, blendWeight = 0.85f)

        // Corner sky pixel should remain deep obsidian black.
        val corner = fused[0]
        val cornerLuma = ((corner ushr 16) and 0xFF) + ((corner ushr 8) and 0xFF) + (corner and 0xFF)
        assertTrue("Expected crushed dark sky corner, got sum=$cornerLuma", cornerLuma < 20)

        // Center moon pixel should remain clearly illuminated.
        val center = fused[64 * w + 64]
        val centerLuma = ((center ushr 16) and 0xFF)
        assertTrue("Expected illuminated lunar center, got $centerLuma", centerLuma > 60)
    }

    private fun meanOpaqueLuma(pixels: IntArray): Double {
        var sum = 0.0
        var count = 0
        for (p in pixels) {
            val a = (p ushr 24) and 0xFF
            if (a > 200) {
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                sum += 0.299 * r + 0.587 * g + 0.114 * b
                count++
            }
        }
        return if (count > 0) sum / count else 0.0
    }
}
