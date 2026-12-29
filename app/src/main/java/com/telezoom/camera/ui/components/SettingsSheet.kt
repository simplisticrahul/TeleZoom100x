package com.telezoom.camera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

            // Real device hardware telemetry card.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OpticColors.SurfaceElevated, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "ACTIVE LENS TELEMETRY",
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
                    TelemetryStat("Hardware Max", HybridZoomEngine.formatZoomLabel(state.hwMaxZoom))
                    TelemetryStat("Hybrid Ceiling", "100×")
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Up to ${HybridZoomEngine.formatZoomLabel(state.hwMaxZoom)} uses your phone's real optical & ISP zoom. Above ${HybridZoomEngine.formatZoomLabel(state.hwMaxZoom)} up to 100×, the app applies live GPU crop preview, gyro-assisted Zoom Lock, multi-step progressive upscaling, and optional multi-frame noise averaging.",
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    color = OpticColors.TextSecondary
                )
            }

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
                        text = "REAL Stack enhances only your camera's 5-frame aligned burst pixels. ASTRO Detail projects public-domain NASA/Goddard SVS LRO/LOLA lunar maps (ASU LROC) lit & tilted for your exact GPS location and UTC time onto the detected orb. No NASA endorsement implied.",
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = OpticColors.TextSecondary
                    )
                }
            }

            HorizontalDivider(color = OpticColors.Hairline)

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
                title = "Zoom Radar Mini-Map",
                subtitle = "Show floating finder frame with crop target above 10×",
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
                            text = "Edge-aware unsharp mask applied above hardware max",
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
        Text(text = label, fontSize = 11.sp, color = OpticColors.TextSecondary)
        Text(
            text = value,
            fontSize = 17.sp,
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
