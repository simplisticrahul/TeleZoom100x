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
    fun frequencySeparationPreservesDarkSkyAndGoldenTintAndClouds() {
        val w = 160
        val h = 160
        val raw = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val d = hypot((x - 80).toDouble(), (y - 80).toDouble())
            when {
                // Dark cloud streak crossing straight across the middle of the Moon.
                d <= 40.0 && y in 76..84 -> (0xFF shl 24) or (18 shl 16) or (20 shl 8) or 26
                // Warm golden-tinted Moon disc.
                d <= 40.0 -> (0xFF shl 24) or (240 shl 16) or (212 shl 8) or 165
                // Deep twilight blue-black sky.
                else -> (0xFF shl 24) or (10 shl 16) or (14 shl 8) or 26
            }
        }
        val det = MoonDetection(
            detected = true,
            confidence = 0.92f,
            centerX = 0.5f,
            centerY = 0.5f,
            radiusNorm = 40f / 160f,
            discMeanLuma = 215f,
            skyMeanLuma = 15f,
            isEphemerisAligned = true,
            isOverexposed = true
        )
        val realEnh = MoonEnhancer.enhanceRealMoonPixels(raw, w, h, det, sharpenStrength = 0.6f)
        val snap = LunarEphemeris.compute(
            Instant.parse("2024-01-25T17:54:00Z").toEpochMilli(),
            latitudeDeg = 28.61,
            longitudeDeg = 77.21
        )
        val disc = LunarSurfaceRenderer.renderLunarDisc(snap, sizePx = 160, includeEarthshine = false)
        val enhanced = MoonEnhancer.fuseWithAstroDetail(realEnh, w, h, det, disc, discSizePx = 160, blendWeight = 0.78f)

        // 1) Twilight sky corner stays dark (no bright artifact or halo stamp).
        val corner = enhanced[0]
        val cornerSum = ((corner ushr 16) and 0xFF) + ((corner ushr 8) and 0xFF) + (corner and 0xFF)
        assertTrue("Expected dark twilight sky corner, got sum=$cornerSum", cornerSum < 55)

        // 2) Dark cloud band across center remains dark (NOT erased by a sticker!).
        val cloudPx = enhanced[80 * w + 80]
        val cloudR = (cloudPx ushr 16) and 0xFF
        assertTrue("Expected dark cloud preserved (< 60), got $cloudR", cloudR < 60)

        // 3) Sunlit lunar interior keeps warm golden tint (R > B).
        val moonPx = enhanced[58 * w + 80]
        val mR = (moonPx ushr 16) and 0xFF
        val mB = moonPx and 0xFF
        assertTrue("Expected sunlit golden tint preserved (R=$mR > B=$mB)", mR > mB + 15)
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
