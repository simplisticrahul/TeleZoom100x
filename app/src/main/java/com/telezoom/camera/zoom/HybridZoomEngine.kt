package com.telezoom.camera.zoom

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Classification of how the current target magnification is being achieved.
 */
enum class ZoomTier {
    /** Ultra-wide field of view below 1.0x. */
    ULTRA_WIDE,

    /** Handled entirely by the camera hardware / ISP zoom ratio. */
    HARDWARE,

    /** Moderate crop beyond hardware max zoom (up to 3x extra digital crop). */
    HYBRID,

    /** Extreme magnification up to 100x combining hardware max with digital crop & enhancement. */
    EXTREME_DIGITAL
}

/**
 * Normalized rectangle in [0f, 1f] coordinates describing the active sub-frame
 * inside the hardware camera image (after applying [ZoomPlan.hardwareZoomRatio]).
 */
data class CropRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

/**
 * Computed hardware + software magnification plan for a requested total zoom ratio.
 */
data class ZoomPlan(
    val targetZoom: Float,
    val hardwareZoomRatio: Float,
    val digitalMultiplier: Float,
    val panX: Float,
    val panY: Float,
    val tier: ZoomTier,
    val cropInHardwareFrame: CropRegion,
    val cropInBase1xFrame: CropRegion,
    val estimatedFocalLengthMm: Int
)

/**
 * Pure Kotlin engine that bridges real CameraX hardware zoom capabilities
 * (`[hwMinZoom, hwMaxZoom]`) seamlessly up to 100x total magnification.
 */
object HybridZoomEngine {
    const val MAX_TOTAL_ZOOM: Float = 100f
    const val BASE_FOCAL_LENGTH_MM: Float = 24f

    /**
     * Resolves a [targetZoom] and normalized pan offset into a [ZoomPlan].
     *
     * @param panX normalized horizontal offset in [-1f, 1f], where +1 pans toward the right edge.
     * @param panY normalized vertical offset in [-1f, 1f], where +1 pans toward the bottom edge.
     */
    fun computePlan(
        targetZoom: Float,
        hwMinZoom: Float,
        hwMaxZoom: Float,
        panX: Float = 0f,
        panY: Float = 0f,
        maxTotalZoom: Float = MAX_TOTAL_ZOOM
    ): ZoomPlan {
        val safeMin = hwMinZoom.coerceIn(0.2f, 1f)
        val safeMax = max(hwMaxZoom, safeMin).coerceAtLeast(1f)
        val safeCap = max(maxTotalZoom, safeMax)
        val clampedTarget = targetZoom.coerceIn(safeMin, safeCap)

        val hardwareRatio = clampedTarget.coerceIn(safeMin, safeMax)
        val digitalMultiplier = if (clampedTarget > safeMax) {
            (clampedTarget / safeMax).coerceAtLeast(1f)
        } else {
            1f
        }

        val (clampedPanX, clampedPanY) = if (digitalMultiplier <= 1.001f) {
            0f to 0f
        } else {
            panX.coerceIn(-1f, 1f) to panY.coerceIn(-1f, 1f)
        }

        val cropInHardware = computeCropRegion(digitalMultiplier, clampedPanX, clampedPanY)
        val totalFrom1x = max(clampedTarget, 1f)
        val cropIn1x = if (totalFrom1x <= 1.001f) {
            CropRegion(0f, 0f, 1f, 1f)
        } else {
            // Map pan inside the active digital margin relative to the 1x frame.
            val halfW = (0.5f / totalFrom1x).coerceIn(0.005f, 0.5f)
            val halfH = (0.5f / totalFrom1x).coerceIn(0.005f, 0.5f)
            val maxShiftX = (0.5f - (0.5f / safeMax)).coerceAtLeast(0f)
            val maxDigitalShiftInsideHw = ((0.5f / safeMax) - halfW).coerceAtLeast(0f)
            val centerOffset = if (maxShiftX >= 0f && digitalMultiplier > 1.001f) {
                clampedPanX * maxDigitalShiftInsideHw
            } else {
                0f
            }
            val centerOffsetY = if (digitalMultiplier > 1.001f) {
                clampedPanY * ((0.5f / safeMax) - halfH).coerceAtLeast(0f)
            } else {
                0f
            }
            val cx = (0.5f + centerOffset).coerceIn(halfW, 1f - halfW)
            val cy = (0.5f + centerOffsetY).coerceIn(halfH, 1f - halfH)
            CropRegion(
                left = cx - halfW,
                top = cy - halfH,
                right = cx + halfW,
                bottom = cy + halfH
            )
        }

        val tier = when {
            clampedTarget < 0.95f -> ZoomTier.ULTRA_WIDE
            digitalMultiplier <= 1.005f -> ZoomTier.HARDWARE
            digitalMultiplier <= 3.0f -> ZoomTier.HYBRID
            else -> ZoomTier.EXTREME_DIGITAL
        }

        return ZoomPlan(
            targetZoom = clampedTarget,
            hardwareZoomRatio = hardwareRatio,
            digitalMultiplier = digitalMultiplier,
            panX = clampedPanX,
            panY = clampedPanY,
            tier = tier,
            cropInHardwareFrame = cropInHardware,
            cropInBase1xFrame = cropIn1x,
            estimatedFocalLengthMm = (BASE_FOCAL_LENGTH_MM * clampedTarget).roundToInt()
        )
    }

    /**
     * Returns the normalized crop rectangle within the hardware-zoomed frame for [digitalMultiplier].
     */
    fun computeCropRegion(
        digitalMultiplier: Float,
        panX: Float,
        panY: Float
    ): CropRegion {
        val m = digitalMultiplier.coerceAtLeast(1f)
        if (m <= 1.001f) return CropRegion(0f, 0f, 1f, 1f)

        val size = (1f / m).coerceIn(0.005f, 1f)
        val maxOffset = (1f - size) * 0.5f
        val cx = (0.5f + panX.coerceIn(-1f, 1f) * maxOffset).coerceIn(size * 0.5f, 1f - size * 0.5f)
        val cy = (0.5f + panY.coerceIn(-1f, 1f) * maxOffset).coerceIn(size * 0.5f, 1f - size * 0.5f)

        return CropRegion(
            left = cx - size * 0.5f,
            top = cy - size * 0.5f,
            right = cx + size * 0.5f,
            bottom = cy + size * 0.5f
        )
    }

    /**
     * Converts a zoom ratio to a normalized [0f, 1f] position along a logarithmic curve
     * so small optical steps (1x -> 2x) and high telephoto steps (50x -> 100x) feel balanced.
     */
    fun zoomToSliderFraction(
        zoom: Float,
        minZoom: Float,
        maxZoom: Float = MAX_TOTAL_ZOOM
    ): Float {
        val safeMin = minZoom.coerceAtLeast(0.2f)
        val safeMax = max(maxZoom, safeMin + 0.01f)
        val clamped = zoom.coerceIn(safeMin, safeMax)
        return (ln(clamped / safeMin) / ln(safeMax / safeMin)).coerceIn(0f, 1f)
    }

    /**
     * Converts a normalized [0f, 1f] slider position back into a zoom ratio using
     * the inverse logarithmic curve.
     */
    fun sliderFractionToZoom(
        fraction: Float,
        minZoom: Float,
        maxZoom: Float = MAX_TOTAL_ZOOM
    ): Float {
        val safeMin = minZoom.coerceAtLeast(0.2f)
        val safeMax = max(maxZoom, safeMin + 0.01f)
        val f = fraction.coerceIn(0f, 1f)
        return (safeMin * (safeMax / safeMin).toDouble().pow(f.toDouble())).toFloat()
            .coerceIn(safeMin, safeMax)
    }

    /**
     * Applies a pinch gesture scale factor to [currentZoom]. When [zoomLockEnabled] is true
     * and magnification is above 20x, gesture sensitivity is damped to help stabilize framing.
     */
    fun applyPinchScale(
        currentZoom: Float,
        gestureScale: Float,
        minZoom: Float,
        maxZoom: Float = MAX_TOTAL_ZOOM,
        zoomLockEnabled: Boolean = false
    ): Float {
        val safeScale = gestureScale.coerceIn(0.5f, 2.0f)
        val dampedScale = if (zoomLockEnabled && currentZoom >= 20f) {
            1f + (safeScale - 1f) * 0.55f
        } else {
            safeScale
        }
        return (currentZoom * dampedScale).coerceIn(minZoom, maxZoom)
    }

    /**
     * Adjusts normalized pan coordinates from a viewfinder drag in pixels.
     */
    fun applyPanDelta(
        currentPanX: Float,
        currentPanY: Float,
        dragDeltaX: Float,
        dragDeltaY: Float,
        viewWidth: Float,
        viewHeight: Float,
        digitalMultiplier: Float,
        zoomLockEnabled: Boolean = false
    ): Pair<Float, Float> {
        if (digitalMultiplier <= 1.001f || viewWidth <= 1f || viewHeight <= 1f) {
            return 0f to 0f
        }
        val sensitivity = if (zoomLockEnabled) 0.55f else 1.0f
        val maxMarginPxX = viewWidth * (digitalMultiplier - 1f) * 0.5f
        val maxMarginPxY = viewHeight * (digitalMultiplier - 1f) * 0.5f
        if (maxMarginPxX <= 0.5f || maxMarginPxY <= 0.5f) return 0f to 0f

        // Dragging content right shifts the viewport center left (negative panX).
        val nextX = (currentPanX - (dragDeltaX * sensitivity) / maxMarginPxX).coerceIn(-1f, 1f)
        val nextY = (currentPanY - (dragDeltaY * sensitivity) / maxMarginPxY).coerceIn(-1f, 1f)
        return nextX to nextY
    }

    /**
     * Builds the dynamic quick-select zoom chip list based on the device's hardware range.
     */
    fun buildZoomPresets(
        hwMinZoom: Float,
        maxTotalZoom: Float = MAX_TOTAL_ZOOM
    ): List<Float> {
        val presets = mutableListOf<Float>()
        if (hwMinZoom <= 0.72f) {
            presets += ((hwMinZoom * 10f).roundToInt() / 10f).coerceAtLeast(0.5f)
        }
        val candidates = listOf(1f, 2f, 5f, 10f, 30f, 50f, 100f)
        for (value in candidates) {
            if (value <= maxTotalZoom + 0.01f) {
                val tooClose = presets.any { abs(it - value) < 0.25f }
                if (!tooClose) presets += value
            }
        }
        return presets
    }

    /**
     * Formats magnification cleanly (e.g., "0.6×", "1×", "12.4×", "100×").
     */
    fun formatZoomLabel(zoom: Float, compact: Boolean = false): String {
        val rounded = (zoom * 10f).roundToInt() / 10f
        val isWhole = abs(rounded - rounded.roundToInt()) < 0.05f
        val number = if (compact && (rounded >= 10f || isWhole)) {
            rounded.roundToInt().toString()
        } else if (isWhole && rounded >= 1f) {
            rounded.roundToInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", rounded)
        }
        return "${number}×"
    }

    /**
     * Computes horizontal camera preview translation in pixels so the preview visually tracks
     * [CropRegion] when digital magnification exceeds hardware zoom.
     */
    fun computePreviewTranslationPx(
        viewWidth: Float,
        viewHeight: Float,
        digitalMultiplier: Float,
        panX: Float,
        panY: Float
    ): Pair<Float, Float> {
        if (digitalMultiplier <= 1.001f) return 0f to 0f
        val maxShiftX = viewWidth * (digitalMultiplier - 1f) * 0.5f
        val maxShiftY = viewHeight * (digitalMultiplier - 1f) * 0.5f
        // Positive pan moves window right, so preview shifts left (-tx).
        return (-panX.coerceIn(-1f, 1f) * maxShiftX) to (-panY.coerceIn(-1f, 1f) * maxShiftY)
    }

    /**
     * Determines whether the current value crossed any preset detent for haptic ticks.
     */
    fun crossedDetent(previousZoom: Float, newZoom: Float, presets: List<Float>): Float? {
        val lo = min(previousZoom, newZoom)
        val hi = max(previousZoom, newZoom)
        return presets.firstOrNull { preset ->
            preset > lo && preset <= hi || preset >= lo && preset < hi
        }
    }
}
