package com.telezoom.camera.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.telezoom.camera.ui.theme.OpticColors
import com.telezoom.camera.zoom.CropRegion

/**
 * Live-updating Picture-in-Picture Zoom Radar finder map that tracks camera movement
 * in real time (~8 fps live hardware reference stream), renders the exact active crop
 * target box, supports direct drag-to-aim inside the mini-map, and toggles Zoom Lock.
 */
@Composable
fun ZoomRadar(
    snapshot: Bitmap?,
    cropInHardwareFrame: CropRegion,
    digitalMultiplier: Float,
    zoomLockEnabled: Boolean,
    onToggleLock: () -> Unit,
    onDragPanTo: (normalizedX: Float, normalizedY: Float) -> Unit,
    onResetCenter: () -> Unit,
    modifier: Modifier = Modifier
) {
    val latestMultiplier by rememberUpdatedState(digitalMultiplier)
    val latestOnDragPan by rememberUpdatedState(onDragPanTo)

    Column(
        modifier = modifier
            .width(114.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(OpticColors.SurfaceGlass)
            .border(
                width = 1.dp,
                color = if (zoomLockEnabled) OpticColors.ExtremeAmber else OpticColors.Hairline,
                shape = RoundedCornerShape(14.dp)
            )
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 104.dp, height = 132.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color(0xFF0E1218))
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        if (latestMultiplier > 1.02f) {
                            change.consume()
                            val nx = ((change.position.x / size.width.coerceAtLeast(1)) * 2f - 1f)
                                .coerceIn(-1f, 1f)
                            val ny = ((change.position.y / size.height.coerceAtLeast(1)) * 2f - 1f)
                                .coerceIn(-1f, 1f)
                            latestOnDragPan(nx, ny)
                        }
                    }
                }
                .clickable(onClick = onResetCenter)
        ) {
            if (snapshot != null && !snapshot.isRecycled) {
                Image(
                    bitmap = snapshot.asImageBitmap(),
                    contentDescription = "Live zoom finder reference",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bx = cropInHardwareFrame.left * size.width
                val by = cropInHardwareFrame.top * size.height
                val bw = (cropInHardwareFrame.width * size.width).coerceAtLeast(12f)
                val bh = (cropInHardwareFrame.height * size.height).coerceAtLeast(12f)

                drawRect(color = Color.Black.copy(alpha = 0.25f))

                // Subtle crosshair lines tracking the active crop center.
                val cx = bx + bw * 0.5f
                val cy = by + bh * 0.5f
                drawLine(
                    color = Color.White.copy(alpha = 0.30f),
                    start = Offset(cx, 0f),
                    end = Offset(cx, size.height),
                    strokeWidth = 0.8.dp.toPx()
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.30f),
                    start = Offset(0f, cy),
                    end = Offset(size.width, cy),
                    strokeWidth = 0.8.dp.toPx()
                )

                val boxColor = if (zoomLockEnabled) OpticColors.ExtremeAmber else OpticColors.HybridCyan
                drawRect(
                    color = boxColor.copy(alpha = 0.14f),
                    topLeft = Offset(bx, by),
                    size = Size(bw, bh)
                )
                drawRect(
                    color = boxColor,
                    topLeft = Offset(bx, by),
                    size = Size(bw, bh),
                    style = Stroke(width = 2.dp.toPx())
                )
                drawCircle(
                    color = boxColor,
                    radius = 2.2.dp.toPx(),
                    center = Offset(cx, cy)
                )
            }

            // LIVE indicator pill inside top-left of mini-map.
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .background(OpticColors.OpticalEmerald, CircleShape)
                )
                Text(
                    text = "LIVE",
                    color = Color.White,
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.4.sp
                )
            }

            // Tap-to-recenter hint icon.
            Icon(
                imageVector = Icons.Rounded.MyLocation,
                contentDescription = "Recenter crop",
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(13.dp)
            )
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (zoomLockEnabled) OpticColors.ExtremeAmber.copy(alpha = 0.22f)
                    else Color.White.copy(alpha = 0.08f)
                )
                .clickable(onClick = onToggleLock)
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .align(Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (zoomLockEnabled) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                contentDescription = null,
                tint = if (zoomLockEnabled) OpticColors.ExtremeAmber else OpticColors.TextSecondary,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = if (zoomLockEnabled) "LOCKED" else "LOCK",
                color = if (zoomLockEnabled) OpticColors.ExtremeAmber else OpticColors.TextPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
        }
    }
}
