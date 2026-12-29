package com.telezoom.camera.zoom

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure pixel-buffer image enhancement helpers for high-magnification digital crops.
 * Operates directly on packed ARGB_8888 `IntArray` buffers so every algorithm is unit-testable
 * on the JVM without Android graphics dependencies.
 */
object ImageEnhancer {

    /**
     * Computes a per-pixel mean across equally sized ARGB_8888 frames to attenuate
     * random sensor noise when shooting extreme 20x–100x telephoto bursts.
     */
    fun blendBurstFrames(frames: List<IntArray>, width: Int, height: Int): IntArray {
        require(frames.isNotEmpty()) { "At least one frame is required" }
        val pixelCount = width * height
        if (frames.size == 1) return frames.first().copyOf()

        val validFrames = frames.filter { it.size == pixelCount }
        require(validFrames.isNotEmpty()) { "Frames must match width * height ($pixelCount)" }

        val n = validFrames.size
        val out = IntArray(pixelCount)
        for (i in 0 until pixelCount) {
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (f in validFrames) {
                val p = f[i]
                sumR += (p ushr 16) and 0xFF
                sumG += (p ushr 8) and 0xFF
                sumB += p and 0xFF
            }
            val r = (sumR + n / 2) / n
            val g = (sumG + n / 2) / n
            val b = (sumB + n / 2) / n
            out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    /**
     * Applies a gentle edge-aware unsharp mask using a separable 3x3 box blur kernel.
     *
     * @param amount sharpening strength in [0f, 1.5f]. Values around 0.25–0.75 sharpen edges
     *   without introducing harsh ringing artifacts.
     * @param threshold minimum channel delta required before sharpening applies, suppressing
     *   amplification of flat-area sensor noise.
     */
    fun applyUnsharpMask(
        src: IntArray,
        width: Int,
        height: Int,
        amount: Float,
        threshold: Int = 6
    ): IntArray {
        val safeAmount = amount.coerceIn(0f, 1.5f)
        if (safeAmount <= 0.01f || width < 3 || height < 3 || src.size != width * height) {
            return src.copyOf()
        }

        val out = src.copyOf()
        val safeThreshold = threshold.coerceAtLeast(0)

        for (y in 1 until height - 1) {
            val row = y * width
            val rowUp = (y - 1) * width
            val rowDown = (y + 1) * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val c = src[idx]
                val cR = (c ushr 16) and 0xFF
                val cG = (c ushr 8) and 0xFF
                val cB = c and 0xFF

                // 3x3 neighborhood average (weighted center-cross for speed & crispness).
                val pU = src[rowUp + x]
                val pD = src[rowDown + x]
                val pL = src[idx - 1]
                val pR = src[idx + 1]
                val pUL = src[rowUp + x - 1]
                val pUR = src[rowUp + x + 1]
                val pDL = src[rowDown + x - 1]
                val pDR = src[rowDown + x + 1]

                val blurR = (
                    ((pU ushr 16) and 0xFF) * 2 +
                        ((pD ushr 16) and 0xFF) * 2 +
                        ((pL ushr 16) and 0xFF) * 2 +
                        ((pR ushr 16) and 0xFF) * 2 +
                        ((pUL ushr 16) and 0xFF) +
                        ((pUR ushr 16) and 0xFF) +
                        ((pDL ushr 16) and 0xFF) +
                        ((pDR ushr 16) and 0xFF) +
                        cR * 4
                    ) / 16
                val blurG = (
                    ((pU ushr 8) and 0xFF) * 2 +
                        ((pD ushr 8) and 0xFF) * 2 +
                        ((pL ushr 8) and 0xFF) * 2 +
                        ((pR ushr 8) and 0xFF) * 2 +
                        ((pUL ushr 8) and 0xFF) +
                        ((pUR ushr 8) and 0xFF) +
                        ((pDL ushr 8) and 0xFF) +
                        ((pDR ushr 8) and 0xFF) +
                        cG * 4
                    ) / 16
                val blurB = (
                    (pU and 0xFF) * 2 +
                        (pD and 0xFF) * 2 +
                        (pL and 0xFF) * 2 +
                        (pR and 0xFF) * 2 +
                        (pUL and 0xFF) +
                        (pUR and 0xFF) +
                        (pDL and 0xFF) +
                        (pDR and 0xFF) +
                        cB * 4
                    ) / 16

                val dR = cR - blurR
                val dG = cG - blurG
                val dB = cB - blurB

                val oR = if (abs(dR) >= safeThreshold) (cR + dR * safeAmount).roundToInt().coerceIn(0, 255) else cR
                val oG = if (abs(dG) >= safeThreshold) (cG + dG * safeAmount).roundToInt().coerceIn(0, 255) else cG
                val oB = if (abs(dB) >= safeThreshold) (cB + dB * safeAmount).roundToInt().coerceIn(0, 255) else cB

                out[idx] = (c and (0xFF shl 24)) or (oR shl 16) or (oG shl 8) or oB
            }
        }
        return out
    }

    /**
     * Suggests a sharpening amount scaled gently with the extra digital magnification multiplier.
     */
    fun recommendedSharpenAmount(digitalMultiplier: Float, userPreference: Float): Float {
        if (digitalMultiplier <= 1.05f || userPreference <= 0.01f) return 0f
        val scaleBoost = ((digitalMultiplier - 1f) / 10f).coerceIn(0f, 1f)
        return (userPreference * (0.35f + 0.65f * scaleBoost)).coerceIn(0f, 1.25f)
    }

    /**
     * Computes progressive upscale dimensions so crops never produce tiny blurry images
     * while staying within memory budgets.
     */
    fun computeOutputDimensions(
        cropWidth: Int,
        cropHeight: Int,
        minLongEdge: Int = 1440,
        maxLongEdge: Int = 2560
    ): Pair<Int, Int> {
        val w = cropWidth.coerceAtLeast(1)
        val h = cropHeight.coerceAtLeast(1)
        val longEdge = maxOf(w, h)
        val targetLong = longEdge.coerceIn(minLongEdge, maxLongEdge)
        val scale = targetLong.toFloat() / longEdge.toFloat()
        return (w * scale).roundToInt().coerceAtLeast(1) to (h * scale).roundToInt().coerceAtLeast(1)
    }
}
