package com.telezoom.camera.ui

import android.net.Uri
import androidx.camera.core.CameraSelector
import com.telezoom.camera.camera.CinematicLook
import com.telezoom.camera.camera.PhotoStyle
import com.telezoom.camera.zoom.HybridZoomEngine
import com.telezoom.camera.zoom.ZoomPlan

enum class CaptureMode { PHOTO, VIDEO, CINEMATIC }

enum class FlashOption(val label: String) {
    OFF("Off"),
    AUTO("Auto"),
    ON("On"),
    TORCH("Torch")
}

enum class GridOption(val label: String) {
    OFF("Off"),
    RULE_OF_THIRDS("3×3"),
    CROSSHAIR("Crosshair"),
    GOLDEN("Golden")
}

enum class EnhanceMode(val label: String, val badge: String) {
    STANDARD("Standard HD", "HD"),
    SUPER_RES("3-Frame SR", "SR")
}

enum class MoonDetailMode(val label: String, val badge: String) {
    REAL_STACK("Real Stack", "REAL"),
    ASTRO_FUSION("Astro Detail", "ASTRO")
}

data class GalleryItem(
    val uri: Uri,
    val displayName: String,
    val isVideo: Boolean,
    val dateAddedSec: Long,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0L
)

data class FocusIndicatorState(
    val x: Float,
    val y: Float,
    val id: Long
)

data class CameraUiState(
    val hasCameraPermission: Boolean = false,
    val hasAudioPermission: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val isCameraReady: Boolean = false,
    val lensFacing: Int = CameraSelector.LENS_FACING_BACK,
    val captureMode: CaptureMode = CaptureMode.PHOTO,
    val hwMinZoom: Float = 1f,
    val hwMaxZoom: Float = 8f,
    val zoomPlan: ZoomPlan = HybridZoomEngine.computePlan(
        targetZoom = 1f,
        hwMinZoom = 1f,
        hwMaxZoom = 8f
    ),
    val presets: List<Float> = HybridZoomEngine.buildZoomPresets(1f),
    val zoomLockEnabled: Boolean = false,
    val supportsOis: Boolean = false,
    val oisEnabled: Boolean = true,
    val supportsEis: Boolean = false,
    val eisEnabled: Boolean = true,
    val supportsPreviewStabilization: Boolean = false,
    val supports24Fps: Boolean = false,
    val supports4kVideo: Boolean = false,
    val cinematic24Fps: Boolean = true,
    val cinematicLetterbox: Boolean = true,
    val cinematicLook: CinematicLook = CinematicLook.TEAL_ORANGE,
    val photoStyle: PhotoStyle = PhotoStyle.NATURAL,
    val showZoomRadar: Boolean = true,
    val showHorizonLevel: Boolean = true,
    val levelAngleDegrees: Float = 0f,
    val flashOption: FlashOption = FlashOption.OFF,
    val hasFlashUnit: Boolean = false,
    val gridOption: GridOption = GridOption.RULE_OF_THIRDS,
    val timerSeconds: Int = 0,
    val countdownRemaining: Int = 0,
    val enhanceMode: EnhanceMode = EnhanceMode.SUPER_RES,
    val sharpenStrength: Float = 0.65f,
    val saveOriginalWide: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val exposureIndex: Int = 0,
    val minExposureIndex: Int = -4,
    val maxExposureIndex: Int = 4,
    val moonModeEnabled: Boolean = false,
    val autoMoonDetect: Boolean = true,
    val autoMoonEv: Boolean = true,
    val moonDetailMode: MoonDetailMode = MoonDetailMode.ASTRO_FUSION,
    val lunarSnapshot: com.telezoom.camera.moon.LunarSnapshot? = null,
    val cameraAzimuthDeg: Double? = null,
    val cameraAltitudeDeg: Double? = null,
    val moonAngleErrorDeg: Double? = null,
    val moonDetection: com.telezoom.camera.moon.MoonDetection = com.telezoom.camera.moon.MoonDetection.NONE,
    val moonAutoEvActive: Boolean = false,
    val isCapturing: Boolean = false,
    val burstProgress: Float = 0f,
    val captureFlashAlpha: Float = 0f,
    val isRecording: Boolean = false,
    val recordingDurationSec: Long = 0L,
    val focusIndicator: FocusIndicatorState? = null,
    val lastCapturedItem: GalleryItem? = null,
    val recentMedia: List<GalleryItem> = emptyList(),
    val showSettingsSheet: Boolean = false,
    val showGalleryViewer: Boolean = false,
    val selectedGalleryIndex: Int = 0,
    val statusToast: String? = null,
    val errorMessage: String? = null
)
