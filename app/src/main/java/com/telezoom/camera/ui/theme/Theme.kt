package com.telezoom.camera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object OpticColors {
    val Void = Color(0xFF07080A)
    val Surface = Color(0xFF111419)
    val SurfaceGlass = Color(0xCC12161D)
    val SurfaceElevated = Color(0xFF1C212A)
    val Hairline = Color(0x2EFFFFFF)
    val TextPrimary = Color(0xFFF5F7FA)
    val TextSecondary = Color(0xFF9EA7B5)
    val OpticalEmerald = Color(0xFF38E09B)
    val HybridCyan = Color(0xFF5CC8FF)
    val ExtremeAmber = Color(0xFFF5B731)
    val RecordCrimson = Color(0xFFFF4D4F)
}

private val DarkScheme = darkColorScheme(
    primary = OpticColors.ExtremeAmber,
    onPrimary = Color(0xFF161105),
    secondary = OpticColors.HybridCyan,
    onSecondary = Color(0xFF04141D),
    background = OpticColors.Void,
    onBackground = OpticColors.TextPrimary,
    surface = OpticColors.Surface,
    onSurface = OpticColors.TextPrimary,
    surfaceVariant = OpticColors.SurfaceElevated,
    onSurfaceVariant = OpticColors.TextSecondary,
    error = OpticColors.RecordCrimson
)

private val OpticTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        letterSpacing = 0.1.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        letterSpacing = 0.6.sp
    )
)

@Composable
fun TeleZoomTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = OpticTypography,
        content = content
    )
}
