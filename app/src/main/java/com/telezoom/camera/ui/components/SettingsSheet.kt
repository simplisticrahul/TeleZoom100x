package com.telezoom.camera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.telezoom.camera.camera.PhotoStyle
import com.telezoom.camera.moon.LunarEphemeris
import com.telezoom.camera.ui.CameraUiState
import com.telezoom.camera.ui.MoonDetailMode
import com.telezoom.camera.ui.theme.OpticColors
import com.telezoom.camera.zoom.HybridZoomEngine
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    state: CameraUiState,
    onDismiss: () -> Unit,
    onToggleOis: () -> Unit,
    onToggleEis: () -> Unit,
    onToggleCinematic24Fps: (Boolean) -> Unit,
    onToggleCinematicLetterbox: (Boolean) -> Unit,
    onSelectPhotoStyle: (PhotoStyle) -> Unit,
    onToggleRadar: (Boolean) -> Unit,
    onToggleLevel: (Boolean) -> Unit,
    onToggleHaptics: (Boolean) -> Unit,
    onToggleSaveWide: (Boolean) -> Unit,
    onSharpenChange: (Float) -> Unit,
    onToggleAutoMoonDetect: (Boolean) -> Unit,
    onToggleAutoMoonEv: (Boolean) -> Unit,
    onToggleMoonDetailMode: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = OpticColors.Surface,
        contentColor = OpticColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "TeleZoom Optics & Controls",
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = OpticColors.TextPrimary
            )

            // Hardware lens + stabilization telemetry card.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OpticColors.SurfaceElevated, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "HARDWARE OPTICS & STABILIZATION",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = OpticColors.ExtremeAmber
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TelemetryStat("Min FOV", HybridZoomEngine.formatZoomLabel(state.hwMinZoom))
                    TelemetryStat("HW Max", HybridZoomEngine.formatZoomLabel(state.hwMaxZoom))
                    TelemetryStat("OIS", if (state.supportsOis) (if (state.oisEnabled) "ON" else "OFF") else "N/A")
                    TelemetryStat("EIS", if (state.supportsEis) (if (state.eisEnabled) "ON" else "OFF") else "N/A")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TelemetryStat("Video Max", if (state.supports4kVideo) "4K UHD" else "1080p")
                    TelemetryStat("24fps Cine", if (state.supports24Fps) "Supported" else "30fps")
                    TelemetryStat("Photo Look", state.photoStyle.badge)
                }
                Spacer(Modifier.height(1.dp))
                Text(
                    text = "Hardware OIS & EIS are requested directly via Camera2Interop & CameraX 1.4 when reported by your phone's lens. Photographic Style applies shadow lift, highlight roll-off, chroma shadow denoise, and smart vibrance for balanced dynamic range.",
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = OpticColors.TextSecondary
                )
            }

            // Stabilization & Cinematic controls.
            SettingSwitchRow(
                title = "Optical Image Stabilization (OIS)",
                subtitle = if (state.supportsOis) "Physical lens stabilization via Camera2" else "Not reported by active lens",
                checked = state.oisEnabled && state.supportsOis,
                onCheckedChange = { onToggleOis() }
            )
            SettingSwitchRow(
                title = "Electronic Image Stabilization (EIS)",
                subtitle = if (state.supportsEis) "Video & preview electronic stabilization" else "Not reported by active lens",
                checked = state.eisEnabled && state.supportsEis,
                onCheckedChange = { onToggleEis() }
            )
            SettingSwitchRow(
                title = "Cinematic 24fps Cadence",
                subtitle = "Prefer 24fps film cadence (when lens supports) in Cinematic mode",
                checked = state.cinematic24Fps,
                onCheckedChange = onToggleCinematic24Fps
            )
            SettingSwitchRow(
                title = "2.39:1 Letterbox Framing Guides",
                subtitle = "Show widescreen cinema framing bars in Cinematic mode",
                checked = state.cinematicLetterbox,
                onCheckedChange = onToggleCinematicLetterbox
            )

            // Photo Style quick selector strip.
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Photo Tone Engine (${state.photoStyle.label})",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = OpticColors.TextPrimary
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PhotoStyle.entries.forEach { style ->
                        val active = style == state.photoStyle
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (active) OpticColors.ExtremeAmber else OpticColors.SurfaceElevated
                                )
                                .clickable {
                                    onSelectPhotoStyle(style)
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = style.badge,
                                color = if (active) Color(0xFF161105) else OpticColors.TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = OpticColors.Hairline)

            // Live location- and time-aware lunar ephemeris card.
            state.lunarSnapshot?.let { lunar ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OpticColors.SurfaceElevated, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (lunar.isLocationExact) "LUNAR EPHEMERIS (GPS + UTC)" else "LUNAR EPHEMERIS (TIMEZONE EST.)",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = OpticColors.HybridCyan
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TelemetryStat("Phase", "${lunar.illuminationPercent}%")
                        TelemetryStat("Altitude", String.format(Locale.US, "%.0f°", lunar.altitudeDeg))
                        TelemetryStat(
                            "Bearing",
                            "${LunarEphemeris.compassLabel(lunar.azimuthDeg)} ${lunar.azimuthDeg.roundToInt()}°"
                        )
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "%s • Distance %,.0f km • Size %.1f′ • %.2f°, %.2f°",
                            lunar.phaseName,
                            lunar.distanceKm,
                            lunar.angularDiameterArcmin,
                            lunar.latitudeDeg,
                            lunar.longitudeDeg
                        ),
                        fontSize = 11.5.sp,
                        color = OpticColors.TextSecondary
                    )
                    Text(
                        text = "REAL Stack enhances only your camera's 5-frame aligned burst pixels. ASTRO Detail uses auto-rotated frequency-separation detail transfer from public-domain NASA/Goddard SVS LRO/LOLA maps (ASU LROC), keeping your photo's real sky, halo, clouds, and color temperature. No NASA endorsement implied.",
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = OpticColors.TextSecondary
                    )
                }
            }

            SettingSwitchRow(
                title = "Auto Moon Detection",
                subtitle = "Detect bright lunar orb above 8× using sky contrast + compass",
                checked = state.autoMoonDetect,
                onCheckedChange = onToggleAutoMoonDetect
            )
            SettingSwitchRow(
                title = "Auto Moon Exposure (EV)",
                subtitle = "Lower exposure when locked onto the Moon to prevent white blowout",
                checked = state.autoMoonEv,
                onCheckedChange = onToggleAutoMoonEv
            )
            SettingSwitchRow(
                title = "Astro Detail Fusion",
                subtitle = "Use location- & time-matched lunar relief detail (${state.moonDetailMode.badge})",
                checked = state.moonDetailMode == MoonDetailMode.ASTRO_FUSION,
                onCheckedChange = { onToggleMoonDetailMode() }
            )

            HorizontalDivider(color = OpticColors.Hairline)

            SettingSwitchRow(
                title = "Live Zoom Radar Mini-Map",
                subtitle = "Stream live moving finder frame with drag-to-aim above 10×",
                checked = state.showZoomRadar,
                onCheckedChange = onToggleRadar
            )
            SettingSwitchRow(
                title = "Horizon Level Gauge",
                subtitle = "Show accelerometer tilt guide in the viewfinder",
                checked = state.showHorizonLevel,
                onCheckedChange = onToggleLevel
            )
            SettingSwitchRow(
                title = "Haptic Detents",
                subtitle = "Tactile ticks when crossing lens presets",
                checked = state.hapticsEnabled,
                onCheckedChange = onToggleHaptics
            )
            SettingSwitchRow(
                title = "Save Base Reference Photo",
                subtitle = "Also keep the uncropped hardware-zoom shot for digital captures",
                checked = state.saveOriginalWide,
                onCheckedChange = onToggleSaveWide
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Digital Sharpening Strength",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = OpticColors.TextPrimary
                        )
                        Text(
                            text = "Extra edge clarity applied above hardware max zoom",
                            fontSize = 12.sp,
                            color = OpticColors.TextSecondary
                        )
                    }
                    Text(
                        text = "${(state.sharpenStrength * 100).roundToInt()}%",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = OpticColors.ExtremeAmber
                    )
                }
                Slider(
                    value = state.sharpenStrength,
                    onValueChange = onSharpenChange,
                    valueRange = 0f..1.2f,
                    colors = SliderDefaults.colors(
                        thumbColor = OpticColors.ExtremeAmber,
                        activeTrackColor = OpticColors.ExtremeAmber,
                        inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                    )
                )
            }
        }
    }
}

@Composable
private fun TelemetryStat(label: String, value: String) {
    Column {
        Text(text = label, fontSize = 10.5.sp, color = OpticColors.TextSecondary)
        Text(
            text = value,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            color = OpticColors.TextPrimary
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = OpticColors.TextPrimary)
            Text(text = subtitle, fontSize = 12.sp, color = OpticColors.TextSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF161105),
                checkedTrackColor = OpticColors.ExtremeAmber,
                uncheckedThumbColor = OpticColors.TextSecondary,
                uncheckedTrackColor = OpticColors.SurfaceElevated
            )
        )
    }
}
