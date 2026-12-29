package com.telezoom.camera.camera

import com.telezoom.camera.zoom.ImageEnhancer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Photographic tone & color style presets inspired by modern computational mobile cameras.
 */
enum class PhotoStyle(val label: String, val badge: String) {
    OFF("Standard ISP", "ISP"),
    NATURAL("Natural Pro", "PRO"),
    RICH("Rich Contrast", "RICH"),
    WARM("Golden Warm", "WARM"),
    COOL("Crisp Cool", "COOL")
}

/**
 * Live cinematic color looks for video preview.
 */
enum class CinematicLook(val label: String) {
    NATURAL("Natural"),
    TEAL_ORANGE("Cine Teal"),
    FILM("Warm Film"),
    NOIR("Noir")
}

/**
 * Pure-Kotlin computational photo finishing pipeline designed for clean, natural,
 * high-dynamic-range output ("iPhone-style" balanced tone without harsh oversharpening):
 * 1. Chroma-only 3x3 shadow noise reduction (keeps luminance detail razor sharp).
 * 2. Adaptive shadow lift + smooth highlight roll-off (recovers dynamic range).
 * 3. Skin-safe vibrance boost favoring desaturated colors.
 * 4. Gentle halo-free edge-aware clarity micro-sharpening.
 * 5. Photographic Style color/contrast finish.
 */
object PhotoQualityEnhancer {

    fun enhancePhotoPixels(
        src: IntArray,
        width: Int,
        height: Int,
        style: PhotoStyle = PhotoStyle.NATURAL
    ): IntArray {
        if (style == PhotoStyle.OFF || width < 4 || height < 4 || src.size != width * height) {
            return src.copyOf()
        }

        val count = width * height
        // Compute quick global luminance stats to adapt shadow/highlight lift gently.
        val step = max(1, count / 16_384)
        var lumSum = 0.0
        var samples = 0
        var i = 0
        while (i < count) {
            val p = src[i]
            lumSum += 0.299 * ((p ushr 16) and 0xFF) + 0.587 * ((p ushr 8) and 0xFF) + 0.114 * (p and 0xFF)
            samples++
            i += step
        }
        val avgLuma = (lumSum / samples.coerceAtLeast(1)).toFloat() / 255f
        // Slightly stronger shadow recovery on dim/high-contrast scenes.
        val shadowLift = ((0.50f - avgLuma) * 0.22f + 0.08f).coerceIn(0.04f, 0.19f)
        val highlightCompress = when (style) {
            PhotoStyle.RICH -> 0.14f
            PhotoStyle.NATURAL, PhotoStyle.WARM, PhotoStyle.COOL -> 0.18f
            PhotoStyle.OFF -> 0f
        }
        val contrastSlope = when (style) {
            PhotoStyle.RICH -> 1.14f
            PhotoStyle.NATURAL -> 1.07f
            PhotoStyle.WARM -> 1.06f
            PhotoStyle.COOL -> 1.08f
            PhotoStyle.OFF -> 1.0f
        }
        val vibrance = when (style) {
            PhotoStyle.RICH -> 0.20f
            PhotoStyle.NATURAL -> 0.14f
            PhotoStyle.WARM -> 0.16f
            PhotoStyle.COOL -> 0.12f
            PhotoStyle.OFF -> 0f
        }
        val (rGain, gGain, bGain) = when (style) {
            PhotoStyle.WARM -> Triple(1.045f, 1.012f, 0.945f)
            PhotoStyle.COOL -> Triple(0.965f, 0.998f, 1.045f)
            PhotoStyle.RICH -> Triple(1.012f, 1.002f, 0.990f)
            else -> Triple(1.01f, 1.00f, 0.995f)
        }

        // Precompute 256-entry filmic tone LUT (fast + smooth S-curve with real shadow lift & highlight roll-off).
        val lut = FloatArray(256) { v ->
            val x = v / 255f
            // Toe-preserving lift opens dark shadows visibly (e.g., 32 -> ~46) while keeping pure 0 anchored at 0.
            val lifted = (x + shadowLift * kotlin.math.sqrt(x.toDouble()).toFloat() * (1f - x) * (1f - x) * 1.15f)
                .coerceIn(0f, 1f)
            // Gentle highlight roll-off so bright sky/clouds stay textured instead of clipped white.
            val rolled = if (lifted > 0.72f) {
                val t = (lifted - 0.72f) / 0.28f
                0.72f + 0.28f * (1f - (1f - t).toDouble().pow(1.0 + highlightCompress * 3.0).toFloat())
            } else {
                lifted
            }
            // Subtle filmic S-contrast around mid-gray.
            val centered = (rolled - 0.5f) * contrastSlope + 0.5f
            centered.coerceIn(0f, 1f)
        }

        // Pass 1: Chroma-only 3x3 smoothing reduces color noise in shadows while preserving crisp detail.
        val yArr = FloatArray(count)
        val cbArr = FloatArray(count)
        val crArr = FloatArray(count)
        for (idx in 0 until count) {
            val p = src[idx]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            yArr[idx] = 0.299f * r + 0.587f * g + 0.114f * b
            cbArr[idx] = -0.168736f * r - 0.331264f * g + 0.5f * b
            crArr[idx] = 0.5f * r - 0.418688f * g - 0.081312f * b
        }

        val toned = IntArray(count)
        for (y in 0 until height) {
            val row = y * width
            val isBorderY = y == 0 || y == height - 1
            for (x in 0 until width) {
                val idx = row + x
                val luma = yArr[idx]
                var cb = cbArr[idx]
                var cr = crArr[idx]

                // Apply chroma-only denoise primarily in shadows/mid-tones.
                if (!isBorderY && x > 0 && x < width - 1 && luma < 145f) {
                    val cSumCb = cb * 2f + cbArr[idx - 1] + cbArr[idx + 1] + cbArr[idx - width] + cbArr[idx + width]
                    val cSumCr = cr * 2f + crArr[idx - 1] + crArr[idx + 1] + crArr[idx - width] + crArr[idx + width]
                    val blend = ((145f - luma) / 145f).coerceIn(0f, 0.72f)
                    cb = cb * (1f - blend) + (cSumCb / 6f) * blend
                    cr = cr * (1f - blend) + (cSumCr / 6f) * blend
                }

                // Reconstruct RGB, apply tone LUT proportionally to preserve hue.
                val rawR = (luma + 1.402f * cr).coerceIn(0f, 255f)
                val rawG = (luma - 0.344136f * cb - 0.714136f * cr).coerceIn(0f, 255f)
                val rawB = (luma + 1.772f * cb).coerceIn(0f, 255f)

                val lIdx = luma.roundToInt().coerceIn(0, 255)
                val targetLuma = lut[lIdx] * 255f
                val ratio = if (luma > 3f) (targetLuma / luma).coerceIn(0.4f, 2.2f) else 1f

                var oR = rawR * ratio * rGain
                var oG = rawG * ratio * gGain
                var oB = rawB * ratio * bGain

                // Skin-safe smart vibrance (boosts muted colors more than already-vivid ones).
                val mx = max(oR, max(oG, oB))
                val mn = min(oR, min(oG, oB))
                val sat = if (mx > 1f) (mx - mn) / mx else 0f
                val vibGain = 1f + vibrance * (1f - sat) * (1f - abs(sat - 0.3f).coerceAtMost(0.3f))
                val mid = (oR + oG + oB) / 3f
                oR = mid + (oR - mid) * vibGain
                oG = mid + (oG - mid) * vibGain
                oB = mid + (oB - mid) * vibGain

                toned[idx] = (0xFF shl 24) or
                    (oR.roundToInt().coerceIn(0, 255) shl 16) or
                    (oG.roundToInt().coerceIn(0, 255) shl 8) or
                    oB.roundToInt().coerceIn(0, 255)
            }
        }

        // Pass 2: Gentle halo-free edge-aware clarity sharpening.
        val sharpAmt = when (style) {
            PhotoStyle.RICH -> 0.32f
            PhotoStyle.NATURAL, PhotoStyle.WARM, PhotoStyle.COOL -> 0.24f
            PhotoStyle.OFF -> 0f
        }
        return ImageEnhancer.applyUnsharpMask(toned, width, height, amount = sharpAmt, threshold = 5)
    }

    /**
     * Smooth cubic ease-in-out curve for cinematic video rack-zoom transitions.
     */
    fun easeInOutCubic(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) {
            4f * x * x * x
        } else {
            val f = -2f * x + 2f
            1f - (f * f * f) / 2f
        }
    }
}
