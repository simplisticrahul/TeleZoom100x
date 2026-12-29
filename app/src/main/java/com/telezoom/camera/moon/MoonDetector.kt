package com.telezoom.camera.moon

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Result of visual + ephemeris-assisted lunar disc detection on a frame.
 */
data class MoonDetection(
    val detected: Boolean,
    /** Overall confidence in [0f, 1f]. */
    val confidence: Float,
    /** Normalized horizontal center inside frame [0f, 1f]. */
    val centerX: Float,
    /** Normalized vertical center inside frame [0f, 1f]. */
    val centerY: Float,
    /** Normalized disc radius relative to min(width, height). */
    val radiusNorm: Float,
    /** Mean luminance of the bright candidate pixels [0f, 255f]. */
    val discMeanLuma: Float,
    /** Background sky luminance outside the candidate orb [0f, 255f]. */
    val skyMeanLuma: Float,
    /** True when camera pointing direction roughly matched the computed Moon Alt/Az. */
    val isEphemerisAligned: Boolean,
    /** True when moon highlights appear clipped (>= 242), signaling auto-EV should drop. */
    val isOverexposed: Boolean
) {
    companion object {
        val NONE = MoonDetection(
            detected = false,
            confidence = 0f,
            centerX = 0.5f,
            centerY = 0.5f,
            radiusNorm = 0.1f,
            discMeanLuma = 0f,
            skyMeanLuma = 0f,
            isEphemerisAligned = false,
            isOverexposed = false
        )
    }
}

/**
 * Fast pure-Kotlin visual lunar orb detector operating on packed ARGB_8888 buffers.
 * Combines bright-orb segmentation against dark night/twilight sky with aspect-ratio/compactness
 * scoring and optional astronomical Alt/Az alignment gating.
 */
object MoonDetector {

    /**
     * Analyzes [pixels] (`width x height`) to locate a moon-like bright disc in a dark sky.
     *
     * @param ephemerisAngleErrorDeg optional angular error between camera pointing direction
     *   and real computed Moon Alt/Az. Pass `null` when compass/location is unavailable.
     * @param moonAboveHorizon optional ephemeris flag; when explicitly `false`, raises the bar
     *   against indoor bulbs or ceiling lamps.
     * @param totalZoom current total camera zoom ratio (helps relax/tighten size expectations).
     */
    fun detect(
        pixels: IntArray,
        width: Int,
        height: Int,
        ephemerisAngleErrorDeg: Double? = null,
        moonAboveHorizon: Boolean? = null,
        totalZoom: Float = 10f
    ): MoonDetection {
        if (width < 16 || height < 16 || pixels.size != width * height) {
            return MoonDetection.NONE
        }

        val count = width * height
        val luma = FloatArray(count)
        var minL = 255f
        var maxL = 0f
        var sumL = 0.0

        for (i in 0 until count) {
            val p = pixels[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val y = 0.299f * r + 0.587f * g + 0.114f * b
            luma[i] = y
            if (y < minL) minL = y
            if (y > maxL) maxL = y
            sumL += y
        }

        val frameMean = (sumL / count).toFloat()
        // Reject daylight flat walls or dark black frames without contrast.
        if (maxL < 130f || frameMean > 145f || (maxL - frameMean) < 42f) {
            return MoonDetection.NONE
        }

        // Dynamic threshold isolates the bright lunar disc while tolerating twilight haze.
        val threshold = max(125f, min(225f, frameMean + (maxL - frameMean) * 0.56f))

        var brightCount = 0
        var sumX = 0.0
        var sumY = 0.0
        var sumBrightL = 0.0
        var clippedCount = 0
        var minX = width
        var maxX = 0
        var minY = height
        var maxY = 0

        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val v = luma[row + x]
                if (v >= threshold) {
                    brightCount++
                    sumX += x
                    sumY += y
                    sumBrightL += v
                    if (v >= 242f) clippedCount++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        val areaFraction = brightCount.toFloat() / count.toFloat()
        // Reject tiny pinpoint stars/LEDs or huge illuminated walls/screens.
        val minArea = if (totalZoom >= 20f) 0.004f else 0.0012f
        if (brightCount < 8 || areaFraction < minArea || areaFraction > 0.52f) {
            return MoonDetection.NONE
        }

        val cx = (sumX / brightCount).toFloat()
        val cy = (sumY / brightCount).toFloat()
        val boxW = (maxX - minX + 1).toFloat()
        val boxH = (maxY - minY + 1).toFloat()

        // Measure radial spread to estimate radius cleanly even for crescent/gibbous phases.
        var maxDist = 0f
        var sumDist = 0.0
        for (y in minY..maxY) {
            val row = y * width
            for (x in minX..maxX) {
                if (luma[row + x] >= threshold) {
                    val d = hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
                    if (d > maxDist) maxDist = d
                    sumDist += d
                }
            }
        }
        val boxRadius = max(boxW, boxH) * 0.5f
        val estRadius = max(boxRadius * 0.92f, maxDist * 0.95f)
            .coerceIn(3f, min(width, height) * 0.48f)

        // Compute background sky mean outside 1.35 * radius.
        val outerR = estRadius * 1.35f
        var skySum = 0.0
        var skyCount = 0
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (hypot((x - cx).toDouble(), (y - cy).toDouble()) >= outerR) {
                    skySum += luma[row + x]
                    skyCount++
                }
            }
        }
        val skyMean = if (skyCount > 0) (skySum / skyCount).toFloat() else frameMean
        val discMean = (sumBrightL / brightCount).toFloat()

        // Must stand out strongly against a dark night/twilight sky.
        val contrast = discMean - skyMean
        if (skyMean > 92f || contrast < 75f) {
            return MoonDetection.NONE
        }

        // Shape score: allows full circles (aspect ~1) and crescents/quarters (aspect down to ~0.35).
        val aspect = min(boxW, boxH) / max(boxW, boxH).coerceAtLeast(1f)
        val areaFill = brightCount.toFloat() / max(1f, boxW * boxH)
        // Reject ultra-thin streaks/wires/fluorescent tubes.
        if (aspect < 0.28f || areaFill < 0.22f) {
            return MoonDetection.NONE
        }

        val shapeScore = ((aspect - 0.25f) / 0.75f).coerceIn(0.25f, 1f) * 0.55f +
            ((areaFill - 0.2f) / 0.65f).coerceIn(0.25f, 1f) * 0.45f
        val contrastScore = (contrast / 170f).coerceIn(0f, 1f)
        val darkSkyScore = ((95f - skyMean) / 85f).coerceIn(0f, 1f)
        val zoomScore = if (totalZoom >= 8f) 1f else 0.72f

        var confidence = (
            contrastScore * 0.36f +
                darkSkyScore * 0.28f +
                shapeScore * 0.26f +
                zoomScore * 0.10f
            ).coerceIn(0f, 1f)

        val ephemerisAligned = ephemerisAngleErrorDeg != null && ephemerisAngleErrorDeg <= 22.0
        if (ephemerisAngleErrorDeg != null) {
            confidence = when {
                ephemerisAngleErrorDeg <= 14.0 -> (confidence + 0.18f).coerceAtMost(1f)
                ephemerisAngleErrorDeg <= 25.0 -> (confidence + 0.08f).coerceAtMost(1f)
                else -> (confidence * 0.62f).coerceAtLeast(0f)
            }
        } else if (moonAboveHorizon == false) {
            // Suppress likely indoor lamps when ephemeris confirms the Moon is below the horizon.
            confidence *= 0.5f
        }

        val detectThreshold = if (moonAboveHorizon == false) 0.78f else 0.55f
        val detected = confidence >= detectThreshold
        val overexposed = (clippedCount.toFloat() / brightCount.toFloat()) >= 0.30f

        val minDim = min(width, height).toFloat()
        return MoonDetection(
            detected = detected,
            confidence = confidence,
            centerX = (cx / width.toFloat()).coerceIn(0.05f, 0.95f),
            centerY = (cy / height.toFloat()).coerceIn(0.05f, 0.95f),
            radiusNorm = (estRadius / minDim).coerceIn(0.03f, 0.48f),
            discMeanLuma = discMean,
            skyMeanLuma = skyMean,
            isEphemerisAligned = ephemerisAligned,
            isOverexposed = overexposed
        )
    }

    /** Avoid unused warning while keeping helper available for circularity tuning. */
    @Suppress("unused")
    internal fun rms(a: Float, b: Float): Float = sqrt((a * a + b * b) * 0.5f)
}
