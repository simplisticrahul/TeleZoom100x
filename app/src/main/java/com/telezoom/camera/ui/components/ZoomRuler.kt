package com.telezoom.camera.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.telezoom.camera.ui.theme.OpticColors
import com.telezoom.camera.zoom.HybridZoomEngine
import kotlin.math.abs

/**
 * Tactile horizontal logarithmic zoom ruler from [minZoom] up to 100x.
 * Color-codes optical hardware range (emerald), hybrid zone (cyan), and extreme digital (amber).
 */
@Composable
fun ZoomRuler(
    currentZoom: Float,
    minZoom: Float,
    hwMaxZoom: Float,
    onZoomChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val latestZoom by rememberUpdatedState(currentZoom)
    val latestMin by rememberUpdatedState(minZoom)
    val latestOnZoom by rememberUpdatedState(onZoomChange)

    val majorMarks = listOf(0.6f, 1f, 2f, 5f, 10f, 20f, 30f, 50f, 75f, 100f)
        .filter { it >= minZoom - 0.05f }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dragAmount ->
                    change.consume()
                    val currentFraction = HybridZoomEngine.zoomToSliderFraction(
                        zoom = latestZoom,
                        minZoom = latestMin
                    )
                    // Full width drag sweeps roughly 0.42 of the full log scale for fine control.
                    val deltaFraction = -dragAmount / (size.width * 0.95f)
                    val nextFraction = (currentFraction + deltaFraction).coerceIn(0f, 1f)
                    val nextZoom = HybridZoomEngine.sliderFractionToZoom(
                        fraction = nextFraction,
                        minZoom = latestMin
                    )
                    latestOnZoom(nextZoom)
                }
            }
    ) {
        val centerX = size.width * 0.5f
        val pixelsPerFullScale = size.width * 1.45f
        val currentFraction = HybridZoomEngine.zoomToSliderFraction(currentZoom, minZoom)

        // Subtle track baseline.
        drawLine(
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, Color.White.copy(alpha = 0.16f), Color.Transparent)
            ),
            start = Offset(0f, size.height - 6.dp.toPx()),
            end = Offset(size.width, size.height - 6.dp.toPx()),
            strokeWidth = 1.dp.toPx()
        )

        // Draw 72 evenly distributed logarithmic ticks.
        val tickCount = 72
        for (i in 0..tickCount) {
            val f = i.toFloat() / tickCount
            val x = centerX + (f - currentFraction) * pixelsPerFullScale
            if (x < -12f || x > size.width + 12f) continue

            val distFade = (1f - abs(x - centerX) / (size.width * 0.52f)).coerceIn(0.08f, 1f)
            val tickZoom = HybridZoomEngine.sliderFractionToZoom(f, minZoom)
            val tickColor = when {
                tickZoom <= hwMaxZoom + 0.05f -> OpticColors.OpticalEmerald
                tickZoom <= hwMaxZoom * 3f -> OpticColors.HybridCyan
                else -> OpticColors.ExtremeAmber
            }
            val isLong = i % 6 == 0
            val heightPx = if (isLong) 16.dp.toPx() else 9.dp.toPx()
            val topY = size.height - 8.dp.toPx() - heightPx
            drawLine(
                color = tickColor.copy(alpha = (if (isLong) 0.85f else 0.45f) * distFade),
                start = Offset(x, topY),
                end = Offset(x, size.height - 8.dp.toPx()),
                strokeWidth = (if (isLong) 1.7.dp else 1.dp).toPx(),
                cap = StrokeCap.Round
            )
        }

        // Draw major lens stop labels.
        for (mark in majorMarks) {
            val f = HybridZoomEngine.zoomToSliderFraction(mark, minZoom)
            val x = centerX + (f - currentFraction) * pixelsPerFullScale
            if (x < 16f || x > size.width - 16f) continue
            val distFade = (1f - abs(x - centerX) / (size.width * 0.52f)).coerceIn(0f, 1f)
            if (distFade < 0.15f) continue

            val label = HybridZoomEngine.formatZoomLabel(mark, compact = true)
            val isNear = abs(mark - currentZoom) / currentZoom < 0.09f
            val measured = textMeasurer.measure(
                text = label,
                style = TextStyle(
                    color = (if (isNear) OpticColors.ExtremeAmber else Color.White).copy(alpha = distFade),
                    fontSize = 10.sp,
                    fontWeight = if (isNear) FontWeight.Bold else FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                )
            )
            drawText(
                textLayoutResult = measured,
                topLeft = Offset(x - measured.size.width / 2f, 2.dp.toPx())
            )
        }

        // Center optical needle.
        val needleColor = when {
            currentZoom <= hwMaxZoom + 0.05f -> OpticColors.OpticalEmerald
            currentZoom <= hwMaxZoom * 3f -> OpticColors.HybridCyan
            else -> OpticColors.ExtremeAmber
        }
        drawLine(
            color = needleColor,
            start = Offset(centerX, 17.dp.toPx()),
            end = Offset(centerX, size.height - 4.dp.toPx()),
            strokeWidth = 2.6.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawCircle(
            color = needleColor,
            radius = 3.2.dp.toPx(),
            center = Offset(centerX, size.height - 4.dp.toPx())
        )
    }
}
