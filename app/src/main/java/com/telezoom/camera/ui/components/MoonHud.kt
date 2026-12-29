package com.telezoom.camera.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.telezoom.camera.moon.LunarEphemeris
import com.telezoom.camera.moon.LunarSnapshot
import com.telezoom.camera.moon.MoonDetection
import com.telezoom.camera.ui.MoonDetailMode
import com.telezoom.camera.ui.theme.OpticColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Compact astronomical HUD pill shown when Moon Mode is active or the Moon is detected.
 * Displays real location/time phase icon, illumination %, Alt/Az sky pointer, EV status,
 * and a one-tap toggle between REAL STACK and ASTRO DETAIL modes.
 */
@Composable
fun MoonPointerPill(
    lunarSnapshot: LunarSnapshot?,
    moonPreviewBitmap: Bitmap?,
    detection: MoonDetection,
    cameraAzimuthDeg: Double?,
    cameraAltitudeDeg: Double?,
    angleErrorDeg: Double?,
    moonDetailMode: MoonDetailMode,
    autoEvActive: Boolean,
    onToggleDetailMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = when {
        detection.detected -> OpticColors.OpticalEmerald
        angleErrorDeg != null && angleErrorDeg <= 18.0 -> OpticColors.HybridCyan
        else -> OpticColors.ExtremeAmber
    }

    val guidance = when {
        detection.detected -> if (autoEvActive) "MOON LOCKED • EV AUTO" else "MOON LOCKED"
        lunarSnapshot == null -> "Computing lunar position…"
        !lunarSnapshot.isAboveHorizon -> "Below horizon (${lunarSnapshot.altitudeDeg.roundToInt()}°)"
        cameraAzimuthDeg != null && cameraAltitudeDeg != null -> {
            val dAz = LunarEphemeris.signedAzimuthDeltaDeg(cameraAzimuthDeg, lunarSnapshot.azimuthDeg)
            val dAlt = lunarSnapshot.altitudeDeg - cameraAltitudeDeg
            val lr = if (abs(dAz) < 6.0) "" else if (dAz > 0) "${abs(dAz).roundToInt()}° →" else "← ${abs(dAz).roundToInt()}°"
            val ud = if (abs(dAlt) < 6.0) "" else if (dAlt > 0) "${abs(dAlt).roundToInt()}° ↑" else "${abs(dAlt).roundToInt()}° ↓"
            if (lr.isEmpty() && ud.isEmpty()) "HOLD STEADY • AIM LOCKED"
            else listOf(lr, ud).filter { it.isNotEmpty() }.joinToString(" • ")
        }
        else -> {
            val dir = LunarEphemeris.compassLabel(lunarSnapshot.azimuthDeg)
            String.format(Locale.US, "%s %.0f° • Alt %.0f°", dir, lunarSnapshot.azimuthDeg, lunarSnapshot.altitudeDeg)
        }
    }

    Row(
        modifier = modifier
            .background(OpticColors.SurfaceGlass, RoundedCornerShape(22.dp))
            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Real-time phase thumbnail rendered from LunarSurfaceRenderer.
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color(0xFF0A0D12))
                .border(0.8.dp, accent.copy(alpha = 0.5f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (moonPreviewBitmap != null) {
                Image(
                    bitmap = moonPreviewBitmap.asImageBitmap(),
                    contentDescription = "Current moon phase",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = lunarSnapshot?.let { "${it.phaseName} • ${it.illuminationPercent}%" } ?: "Moon Mode",
                    color = OpticColors.TextPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                )
                if (lunarSnapshot?.isLocationExact == true) {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = "GPS locked",
                        tint = OpticColors.OpticalEmerald,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
            Text(
                text = guidance,
                color = accent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.3.sp,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
            )
        }

        // Transparent one-tap switch between REAL sensor stack and ASTRO detail fusion.
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (moonDetailMode == MoonDetailMode.ASTRO_FUSION) OpticColors.HybridCyan.copy(alpha = 0.2f)
                    else Color.White.copy(alpha = 0.09f)
                )
                .clickable(onClick = onToggleDetailMode)
                .padding(horizontal = 7.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (moonDetailMode == MoonDetailMode.ASTRO_FUSION) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = OpticColors.HybridCyan,
                    modifier = Modifier.size(11.dp)
                )
            }
            Text(
                text = moonDetailMode.badge,
                color = if (moonDetailMode == MoonDetailMode.ASTRO_FUSION) OpticColors.HybridCyan else OpticColors.TextPrimary,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp
            )
        }
    }
}

/**
 * Tracks the detected moon orb in live screen coordinates (applying the same digital zoom
 * scale & pan offset as the PreviewView). When ASTRO mode is active, blends a soft,
 * ephemeris-accurate lunar surface preview right inside the detected orb.
 */
@Composable
fun LiveMoonOverlay(
    detection: MoonDetection,
    moonPreviewBitmap: Bitmap?,
    showAstroPreview: Boolean,
    viewportSize: IntSize,
    digitalMultiplier: Float,
    translationX: Float,
    translationY: Float,
    modifier: Modifier = Modifier
) {
    if (!detection.detected || viewportSize.width <= 10 || viewportSize.height <= 10) return

    val w = viewportSize.width.toFloat()
    val h = viewportSize.height.toFloat()
    // Map normalized coords from unscaled PreviewView space into zoomed/panned screen space.
    val rawX = detection.centerX * w
    val rawY = detection.centerY * h
    val screenX = (rawX - w * 0.5f) * digitalMultiplier + w * 0.5f + translationX
    val screenY = (rawY - h * 0.5f) * digitalMultiplier + h * 0.5f + translationY
    val screenRadiusPx = (detection.radiusNorm * min(w, h) * digitalMultiplier)
        .coerceIn(24f, min(w, h) * 0.46f)

    // LunarSurfaceRenderer paints the disc at 0.47 of the bitmap side.
    val discBoxPx = (screenRadiusPx / 0.47f)
    val density = LocalDensity.current

    Box(modifier = modifier.fillMaxSize()) {
        if (showAstroPreview && moonPreviewBitmap != null) {
            val boxDp = with(density) { discBoxPx.toDp() }
            Image(
                bitmap = moonPreviewBitmap.asImageBitmap(),
                contentDescription = "Live ephemeris-matched lunar detail preview",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(boxDp)
                    .offset {
                        IntOffset(
                            x = (screenX - discBoxPx * 0.5f).roundToInt(),
                            y = (screenY - discBoxPx * 0.5f).roundToInt()
                        )
                    }
                    .alpha(0.72f)
            )
        }

        // Crisp optical lock brackets around the detected moon.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = screenRadiusPx * 1.18f
            val corner = (r * 0.34f).coerceIn(14.dp.toPx(), 42.dp.toPx())
            val color = if (showAstroPreview) OpticColors.HybridCyan else OpticColors.OpticalEmerald
            val stroke = 2.dp.toPx()

            val left = screenX - r
            val right = screenX + r
            val top = screenY - r
            val bottom = screenY + r

            // Top-left
            drawLine(color, Offset(left, top), Offset(left + corner, top), stroke, StrokeCap.Round)
            drawLine(color, Offset(left, top), Offset(left, top + corner), stroke, StrokeCap.Round)
            // Top-right
            drawLine(color, Offset(right, top), Offset(right - corner, top), stroke, StrokeCap.Round)
            drawLine(color, Offset(right, top), Offset(right, top + corner), stroke, StrokeCap.Round)
            // Bottom-left
            drawLine(color, Offset(left, bottom), Offset(left + corner, bottom), stroke, StrokeCap.Round)
            drawLine(color, Offset(left, bottom), Offset(left, bottom - corner), stroke, StrokeCap.Round)
            // Bottom-right
            drawLine(color, Offset(right, bottom), Offset(right - corner, bottom), stroke, StrokeCap.Round)
            drawLine(color, Offset(right, bottom), Offset(right, bottom - corner), stroke, StrokeCap.Round)
        }
    }
}
