package com.telezoom.camera.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.telezoom.camera.ui.FocusIndicatorState
import com.telezoom.camera.ui.GridOption
import com.telezoom.camera.ui.theme.OpticColors
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CompositionGridOverlay(
    gridOption: GridOption,
    modifier: Modifier = Modifier
) {
    if (gridOption == GridOption.OFF) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val lineColor = Color.White.copy(alpha = 0.24f)
        val stroke = 0.85.dp.toPx()

        when (gridOption) {
            GridOption.RULE_OF_THIRDS -> {
                for (i in 1..2) {
                    val x = size.width * i / 3f
                    val y = size.height * i / 3f
                    drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), stroke)
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), stroke)
                }
            }

            GridOption.GOLDEN -> {
                val phi = 0.382f
                val xs = listOf(size.width * phi, size.width * (1f - phi))
                val ys = listOf(size.height * phi, size.height * (1f - phi))
                xs.forEach { x -> drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), stroke) }
                ys.forEach { y -> drawLine(lineColor, Offset(0f, y), Offset(size.width, y), stroke) }
            }

            GridOption.CROSSHAIR -> {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val arm = 28.dp.toPx()
                val gap = 8.dp.toPx()
                val c = OpticColors.ExtremeAmber.copy(alpha = 0.65f)
                drawLine(c, Offset(cx - arm, cy), Offset(cx - gap, cy), 1.3.dp.toPx(), StrokeCap.Round)
                drawLine(c, Offset(cx + gap, cy), Offset(cx + arm, cy), 1.3.dp.toPx(), StrokeCap.Round)
                drawLine(c, Offset(cx, cy - arm), Offset(cx, cy - gap), 1.3.dp.toPx(), StrokeCap.Round)
                drawLine(c, Offset(cx, cy + gap), Offset(cx, cy + arm), 1.3.dp.toPx(), StrokeCap.Round)
                drawCircle(c, radius = 2.dp.toPx(), center = Offset(cx, cy))
            }

            GridOption.OFF -> Unit
        }
    }
}

@Composable
fun HorizonLevelOverlay(
    angleDegrees: Float,
    modifier: Modifier = Modifier
) {
    val isLevel = abs(angleDegrees) <= 1.6f
    val color = if (isLevel) OpticColors.OpticalEmerald else Color.White.copy(alpha = 0.58f)
    Canvas(modifier = modifier.size(width = 180.dp, height = 36.dp)) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        // Fixed reference side ticks.
        drawLine(color.copy(alpha = 0.45f), Offset(0f, cy), Offset(28.dp.toPx(), cy), 1.5.dp.toPx(), StrokeCap.Round)
        drawLine(color.copy(alpha = 0.45f), Offset(size.width - 28.dp.toPx(), cy), Offset(size.width, cy), 1.5.dp.toPx(), StrokeCap.Round)

        rotate(degrees = -angleDegrees.coerceIn(-35f, 35f), pivot = Offset(cx, cy)) {
            drawLine(
                color = color,
                start = Offset(cx - 46.dp.toPx(), cy),
                end = Offset(cx + 46.dp.toPx(), cy),
                strokeWidth = if (isLevel) 2.4.dp.toPx() else 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )
            if (isLevel) {
                drawCircle(color = color, radius = 2.5.dp.toPx(), center = Offset(cx, cy))
            }
        }
    }
}

@Composable
fun FocusReticleOverlay(
    indicator: FocusIndicatorState,
    exposureIndex: Int,
    minExposure: Int,
    maxExposure: Int,
    onExposureChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val ringSizePx = with(LocalDensity.current) { 74.dp.toPx() }
    val scale by animateFloatAsState(
        targetValue = 1f,
        animationSpec = tween(180),
        label = "focusScale"
    )
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.offset {
                IntOffset(
                    x = (indicator.x - ringSizePx * 0.5f).roundToInt(),
                    y = (indicator.y - ringSizePx * 0.5f).roundToInt()
                )
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size((74 * scale).dp)
                    .border(1.6.dp, OpticColors.ExtremeAmber, RoundedCornerShape(8.dp))
            )
            if (maxExposure > minExposure) {
                Row(
                    modifier = Modifier
                        .background(OpticColors.SurfaceGlass, RoundedCornerShape(12.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WbSunny,
                        contentDescription = null,
                        tint = OpticColors.ExtremeAmber,
                        modifier = Modifier.size(13.dp)
                    )
                    Slider(
                        value = exposureIndex.toFloat(),
                        onValueChange = { onExposureChange(it.roundToInt()) },
                        valueRange = minExposure.toFloat()..maxExposure.toFloat(),
                        modifier = Modifier.width(104.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = OpticColors.ExtremeAmber,
                            activeTrackColor = OpticColors.ExtremeAmber,
                            inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                        )
                    )
                    Text(
                        text = if (exposureIndex > 0) "+$exposureIndex" else "$exposureIndex",
                        color = OpticColors.TextPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
