package com.telezoom.camera.moon

import com.telezoom.camera.zoom.ImageEnhancer
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-Kotlin image enhancement pipeline specifically engineered for lunar photography:
 * 1. Centroid-aligned multi-frame burst stacking (cancels handheld shake at 30x–100x).
 * 2. Sky black-level suppression (removes noisy purple/grey sky haze without clipping the limb).
 * 3. Highlight roll-off & lunar-masked dual-radius clarity/sharpening.
 * 4. Optional clearly-labeled Astro Detail fusion matching exact location/time ephemeris.
 */
object MoonEnhancer {

    /**
     * Aligns each frame by its bright lunar centroid to frame 0 and stacks them via mean averaging.
     */
    fun alignAndStackMoonFrames(
        frames: List<IntArray>,
        width: Int,
        height: Int
    ): IntArray {
        require(frames.isNotEmpty()) { "At least one frame required" }
        if (frames.size == 1) return frames.first().copyOf()
        val pixelCount = width * height
        val valid = frames.filter { it.size == pixelCount }
        if (valid.size <= 1) return valid.firstOrNull()?.copyOf() ?: frames.first().copyOf()

        val ref = findBrightCentroid(valid.first(), width, height)
        val aligned = mutableListOf(valid.first())

        for (i in 1 until valid.size) {
            val f = valid[i]
            val c = findBrightCentroid(f, width, height)
            val dx = (ref.first - c.first).roundToInt().coerceIn(-width / 4, width / 4)
            val dy = (ref.second - c.second).roundToInt().coerceIn(-height / 4, height / 4)
            aligned += if (dx == 0 && dy == 0) f else shiftFrame(f, width, height, dx, dy)
        }

        return ImageEnhancer.blendBurstFrames(aligned, width, height)
    }

    /**
     * Pure real-pixel enhancement: suppresses night-sky haze, recovers mid-tone lunar
     * contrast, and applies masked unsharp clarity strictly inside the bright orb.
     */
    fun enhanceRealMoonPixels(
        src: IntArray,
        width: Int,
        height: Int,
        detection: MoonDetection,
        sharpenStrength: Float = 0.85f
    ): IntArray {
        if (src.size != width * height || width < 8 || height < 8) return src.copyOf()

        val skyFloor = (detection.skyMeanLuma * 1.15f + 12f).coerceIn(14f, 68f)
        val discMax = 255f
        val cxPx = detection.centerX * width
        val cyPx = detection.centerY * height
        val radiusPx = detection.radiusNorm * min(width, height).toFloat()

        // Pass 1: Sky haze black-level crush + gentle highlight roll-off S-curve on lunar body.
        val balanced = IntArray(src.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val p = src[row + x]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                val luma = 0.299f * r + 0.587f * g + 0.114f * b

                val dist = hypot((x - cxPx).toDouble(), (y - cyPx).toDouble()).toFloat()
                // Smooth circular region mask so far sky noise drops cleanly to obsidian space.
                val insideOrb = (1f - smoothstep(radiusPx * 0.92f, radiusPx * 1.28f, dist))

                val stretched = if (luma <= skyFloor) {
                    0f
                } else {
                    val norm = ((luma - skyFloor) / (discMax - skyFloor)).coerceIn(0f, 1f)
                    // Mid-tone lunar contrast curve (keeps crater shadows legible without blowing whites).
                    val curved = if (detection.isOverexposed) {
                        norm.toDouble().pow(1.28).toFloat() * 0.92f
                    } else {
                        (norm * 0.88f + smoothstep(0.05f, 0.95f, norm) * 0.12f)
                    }
                    curved
                }

                // Outside orb, attenuate residual haze aggressively while preserving bright stars.
                val gainFactor = if (luma > skyFloor) {
                    val base = (stretched * 255f) / luma.coerceAtLeast(1f)
                    base * (0.28f + 0.72f * insideOrb)
                } else {
                    0.06f * insideOrb
                }

                val oR = (r * gainFactor).roundToInt().coerceIn(0, 255)
                val oG = (g * gainFactor).roundToInt().coerceIn(0, 255)
                val oB = (b * gainFactor).roundToInt().coerceIn(0, 255)
                balanced[row + x] = (0xFF shl 24) or (oR shl 16) or (oG shl 8) or oB
            }
        }

        // Pass 2: Edge-aware unsharp sharpening applied only inside the lunar disc.
        val sharpAmount = sharpenStrength.coerceIn(0f, 1.3f)
        if (sharpAmount <= 0.02f) return balanced

        val sharpened = ImageEnhancer.applyUnsharpMask(balanced, width, height, sharpAmount, threshold = 4)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val dist = hypot((x - cxPx).toDouble(), (y - cyPx).toDouble()).toFloat()
                if (dist > radiusPx * 1.15f) {
                    sharpened[row + x] = balanced[row + x]
                }
            }
        }
        return sharpened
    }

    /**
     * Clearly-labeled **Astro Detail Fusion** mode:
     * Anchors the mathematically rendered, GPS- and UTC-accurate selenographic lunar disc
     * directly over the detected real moon centroid & radius, matching the camera's overall
     * luminance and preserving real surrounding sky/halo/clouds.
     *
     * @param blendWeight how strongly the ephemeris-accurate relief reinforces detail [0.4f..0.92f].
     */
    fun fuseWithAstroDetail(
        realEnhanced: IntArray,
        width: Int,
        height: Int,
        detection: MoonDetection,
        lunarDisc: IntArray,
        discSizePx: Int,
        blendWeight: Float = 0.80f
    ): IntArray {
        if (realEnhanced.size != width * height || lunarDisc.size != discSizePx * discSizePx) {
            return realEnhanced.copyOf()
        }

        val out = realEnhanced.copyOf()
        val cxPx = detection.centerX * width
        val cyPx = detection.centerY * height
        // LunarSurfaceRenderer renders radius at 0.47 * discSizePx.
        val targetRadiusPx = (detection.radiusNorm * min(width, height)).coerceAtLeast(8f)
        val targetHalfSize = targetRadiusPx / 0.47f
        val left = cxPx - targetHalfSize
        val top = cyPx - targetHalfSize
        val scaleToDisc = discSizePx.toFloat() / (targetHalfSize * 2f)

        val x0 = max(0, left.toInt())
        val x1 = min(width - 1, (left + targetHalfSize * 2f).roundToInt())
        val y0 = max(0, top.toInt())
        val y1 = min(height - 1, (top + targetHalfSize * 2f).roundToInt())

        // Scale astro exposure slightly to harmonize with real capture luminance.
        val lumaAnchor = (detection.discMeanLuma / 210f).coerceIn(0.68f, 1.04f)
        val safeWeight = blendWeight.coerceIn(0.3f, 0.94f)

        for (y in y0..y1) {
            val dy = (y - top) * scaleToDisc
            val sy = dy.toInt().coerceIn(0, discSizePx - 1)
            val rowOut = y * width
            val rowDisc = sy * discSizePx
            for (x in x0..x1) {
                val dx = (x - left) * scaleToDisc
                val sx = dx.toInt().coerceIn(0, discSizePx - 1)
                val astro = lunarDisc[rowDisc + sx]
                val aA = ((astro ushr 24) and 0xFF) / 255f
                if (aA <= 0.01f) continue

                val real = out[rowOut + x]
                val rR = (real ushr 16) and 0xFF
                val rG = (real ushr 8) and 0xFF
                val rB = real and 0xFF

                val tR = (((astro ushr 16) and 0xFF) * lumaAnchor).coerceIn(0f, 255f)
                val tG = (((astro ushr 8) and 0xFF) * lumaAnchor).coerceIn(0f, 255f)
                val tB = ((astro and 0xFF) * lumaAnchor).coerceIn(0f, 255f)

                val w = (aA * safeWeight).coerceIn(0f, 1f)
                val oR = (rR * (1f - w) + tR * w).roundToInt().coerceIn(0, 255)
                val oG = (rG * (1f - w) + tG * w).roundToInt().coerceIn(0, 255)
                val oB = (rB * (1f - w) + tB * w).roundToInt().coerceIn(0, 255)

                out[rowOut + x] = (0xFF shl 24) or (oR shl 16) or (oG shl 8) or oB
            }
        }
        return out
    }

    internal fun findBrightCentroid(pixels: IntArray, width: Int, height: Int): Pair<Float, Float> {
        var maxL = 0f
        for (p in pixels) {
            val l = 0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)
            if (l > maxL) maxL = l
        }
        val thresh = (maxL * 0.72f).coerceAtLeast(80f)
        var sumW = 0.0
        var sumX = 0.0
        var sumY = 0.0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val p = pixels[row + x]
                val l = 0.299f * ((p ushr 16) and 0xFF) + 0.587f * ((p ushr 8) and 0xFF) + 0.114f * (p and 0xFF)
                if (l >= thresh) {
                    val weight = (l - thresh + 1f).toDouble()
                    sumW += weight
                    sumX += x * weight
                    sumY += y * weight
                }
            }
        }
        return if (sumW > 0.0) {
            (sumX / sumW).toFloat() to (sumY / sumW).toFloat()
        } else {
            (width * 0.5f) to (height * 0.5f)
        }
    }

    private fun shiftFrame(src: IntArray, width: Int, height: Int, dx: Int, dy: Int): IntArray {
        val out = IntArray(src.size) { 0xFF000000.toInt() }
        for (y in 0 until height) {
            val sy = y - dy
            if (sy !in 0 until height) continue
            val rowOut = y * width
            val rowSrc = sy * width
            for (x in 0 until width) {
                val sx = x - dx
                if (sx in 0 until width) {
                    out[rowOut + x] = src[rowSrc + sx]
                }
            }
        }
        return out
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
