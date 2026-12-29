package com.telezoom.camera.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Timer10
import androidx.compose.material.icons.rounded.Timer3
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.telezoom.camera.ui.components.CompositionGridOverlay
import com.telezoom.camera.ui.components.FocusReticleOverlay
import com.telezoom.camera.ui.components.GalleryViewer
import com.telezoom.camera.ui.components.HorizonLevelOverlay
import com.telezoom.camera.ui.components.LiveMoonOverlay
import com.telezoom.camera.ui.components.MoonPointerPill
import com.telezoom.camera.ui.components.SettingsSheet
import com.telezoom.camera.ui.components.ZoomRadar
import com.telezoom.camera.ui.components.ZoomRuler
import com.telezoom.camera.ui.theme.OpticColors
import com.telezoom.camera.zoom.HybridZoomEngine
import com.telezoom.camera.zoom.ZoomTier
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

@Composable
fun CameraScreen(viewModel: CameraViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val latestThumbnail by viewModel.latestThumbnail.collectAsStateWithLifecycle()
    val radarSnapshot by viewModel.radarSnapshot.collectAsStateWithLifecycle()
    val lunarPreviewBitmap by viewModel.lunarPreviewBitmap.collectAsStateWithLifecycle()
    val gyroOffset by viewModel.gyroOffset.collectAsStateWithLifecycle()

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    var viewportSize by remember { mutableStateOf(IntSize(1, 1)) }
    val latestState by rememberUpdatedState(state)
    val latestGyro by rememberUpdatedState(gyroOffset)

    val permissionsToRequest = remember {
        buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camOk = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val audOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val locOk = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            hasLocationPermission()
        viewModel.onPermissionsUpdated(camOk, audOk, locOk)
    }

    // Check current permissions on launch and request camera access right away.
    LaunchedEffect(Unit) {
        val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val audOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val locOk = hasLocationPermission()
        viewModel.onPermissionsUpdated(camOk, audOk, locOk)
        if (!camOk) {
            permissionLauncher.launch(permissionsToRequest)
        }
    }

    // Start/stop motion stabilizer & sky compass with lifecycle.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    val audOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    val locOk = hasLocationPermission()
                    viewModel.onPermissionsUpdated(camOk, audOk, locOk)
                    viewModel.startSensors()
                }
                Lifecycle.Event.ON_PAUSE -> viewModel.stopSensors()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopSensors()
        }
    }

    LaunchedEffect(state.hasCameraPermission) {
        if (state.hasCameraPermission) {
            viewModel.bindCamera(lifecycleOwner, previewView)
        }
    }

    // Lightweight periodic viewfinder frame scan for real-time Moon detection & auto-EV metering.
    LaunchedEffect(state.isCameraReady) {
        if (state.isCameraReady) {
            while (true) {
                viewModel.analyzeLiveFrame(previewView)
                delay(420L)
            }
        }
    }

    // Continuous live feed (~9 fps) for ZoomRadar mini-map so it moves smoothly with the camera even at 100x.
    LaunchedEffect(state.isCameraReady) {
        if (state.isCameraReady) {
            while (true) {
                viewModel.updateLiveRadarSnapshot(previewView)
                delay(110L)
            }
        }
    }

    if (!state.hasCameraPermission) {
        PermissionGateScreen(
            onGrantClick = { permissionLauncher.launch(permissionsToRequest) },
            onOpenSettings = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
                runCatching { context.startActivity(intent) }
            }
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(OpticColors.Void)
    ) {
        // Full-bleed live viewfinder with GPU hybrid zoom scaling + pan + tap-to-focus.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onSizeChanged { viewportSize = it }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (abs(zoom - 1f) > 0.004f) {
                            val crossed = viewModel.applyPinchZoom(zoom, previewView)
                            if (crossed != null && latestState.hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        if (latestState.zoomPlan.digitalMultiplier > 1.01f &&
                            (abs(pan.x) > 0.2f || abs(pan.y) > 0.2f)
                        ) {
                            viewModel.panDigitalCrop(
                                dragDeltaX = pan.x,
                                dragDeltaY = pan.y,
                                viewWidth = size.width.toFloat(),
                                viewHeight = size.height.toFloat()
                            )
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { offset ->
                            val plan = latestState.zoomPlan
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val (tx, ty) = HybridZoomEngine.computePreviewTranslationPx(
                                viewWidth = w,
                                viewHeight = h,
                                digitalMultiplier = plan.digitalMultiplier,
                                panX = (plan.panX + latestGyro.first).coerceIn(-1f, 1f),
                                panY = (plan.panY + latestGyro.second).coerceIn(-1f, 1f)
                            )
                            val scale = plan.digitalMultiplier
                            val previewX = ((offset.x - w * 0.5f - tx) / scale + w * 0.5f).coerceIn(0f, w)
                            val previewY = ((offset.y - h * 0.5f - ty) / scale + h * 0.5f).coerceIn(0f, h)
                            viewModel.focusAt(offset.x, offset.y, previewX, previewY)
                        },
                        onDoubleTap = {
                            val current = latestState.zoomPlan.targetZoom
                            val next = when {
                                current < 3f -> 10f
                                current < 25f -> 30f
                                else -> 1f
                            }
                            viewModel.setZoom(next, previewView)
                            if (latestState.hapticsEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }
                    )
                }
        ) {
            val plan = state.zoomPlan
            val effectivePanX = (plan.panX + gyroOffset.first).coerceIn(-1f, 1f)
            val effectivePanY = (plan.panY + gyroOffset.second).coerceIn(-1f, 1f)
            val (tx, ty) = HybridZoomEngine.computePreviewTranslationPx(
                viewWidth = viewportSize.width.toFloat(),
                viewHeight = viewportSize.height.toFloat(),
                digitalMultiplier = plan.digitalMultiplier,
                panX = effectivePanX,
                panY = effectivePanY
            )

            AndroidView(
                factory = { previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = plan.digitalMultiplier
                        scaleY = plan.digitalMultiplier
                        translationX = tx
                        translationY = ty
                    }
            )

            // Subtle top & bottom gradient scrims for crisp control readability.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(270.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                        )
                    )
            )

            CompositionGridOverlay(gridOption = state.gridOption)

            LiveMoonOverlay(
                detection = state.moonDetection,
                moonPreviewBitmap = lunarPreviewBitmap,
                showAstroPreview = state.moonDetailMode == MoonDetailMode.ASTRO_FUSION,
                viewportSize = viewportSize,
                digitalMultiplier = plan.digitalMultiplier,
                translationX = tx,
                translationY = ty
            )

            if (state.showHorizonLevel) {
                HorizonLevelOverlay(
                    angleDegrees = state.levelAngleDegrees,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            state.focusIndicator?.let { indicator ->
                FocusReticleOverlay(
                    indicator = indicator,
                    exposureIndex = state.exposureIndex,
                    minExposure = state.minExposureIndex,
                    maxExposure = state.maxExposureIndex,
                    onExposureChange = { viewModel.setExposureIndex(it) }
                )
            }

            // Cinematic 2.39:1 letterbox framing guides & subtle live film look tint.
            if (state.captureMode == CaptureMode.CINEMATIC) {
                val tintColor = when (state.cinematicLook) {
                    com.telezoom.camera.camera.CinematicLook.TEAL_ORANGE -> Color(0x18007B8A)
                    com.telezoom.camera.camera.CinematicLook.FILM -> Color(0x18D4A253)
                    com.telezoom.camera.camera.CinematicLook.NOIR -> Color(0x450B0D12)
                    com.telezoom.camera.camera.CinematicLook.NATURAL -> Color.Transparent
                }
                if (tintColor != Color.Transparent) {
                    Box(modifier = Modifier.fillMaxSize().background(tintColor))
                }
                if (state.cinematicLetterbox) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(106.dp)
                            .align(Alignment.TopCenter)
                            .background(Color.Black.copy(alpha = 0.88f))
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .align(Alignment.BottomCenter)
                            .background(Color.Black.copy(alpha = 0.88f))
                    )
                }
            }

            // Shutter blink feedback.
            if (state.captureFlashAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White.copy(alpha = state.captureFlashAlpha))
                )
            }

            // Countdown display.
            if (state.countdownRemaining > 0) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = state.countdownRemaining.toString(),
                        color = OpticColors.ExtremeAmber,
                        fontSize = 96.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Top instrument bar.
        TopInstrumentBar(
            state = state,
            onCycleFlash = { viewModel.cycleFlash() },
            onCycleGrid = { viewModel.cycleGrid() },
            onCycleTimer = { viewModel.cycleTimer() },
            onToggleEnhance = { viewModel.toggleEnhanceMode() },
            onToggleMoon = {
                if (!state.hasLocationPermission && !state.moonModeEnabled) {
                    permissionLauncher.launch(permissionsToRequest)
                }
                viewModel.toggleMoonMode(previewView)
            },
            onOpenSettings = { viewModel.setSettingsSheetVisible(true) },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        )

        val showMoonHud = state.moonModeEnabled || (state.moonDetection.detected && state.zoomPlan.targetZoom >= 10f)

        // Location & time-aware Moon finder / lock HUD pill.
        AnimatedVisibility(
            visible = showMoonHud && !state.isRecording,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp, start = 12.dp, end = 12.dp)
        ) {
            MoonPointerPill(
                lunarSnapshot = state.lunarSnapshot,
                moonPreviewBitmap = lunarPreviewBitmap,
                detection = state.moonDetection,
                cameraAzimuthDeg = state.cameraAzimuthDeg,
                cameraAltitudeDeg = state.cameraAltitudeDeg,
                angleErrorDeg = state.moonAngleErrorDeg,
                moonDetailMode = state.moonDetailMode,
                autoEvActive = state.moonAutoEvActive,
                onToggleDetailMode = { viewModel.toggleMoonDetailMode() }
            )
        }

        // Recording indicator pill when shooting video or cinematic.
        AnimatedVisibility(
            visible = state.isRecording,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 64.dp)
        ) {
            Row(
                modifier = Modifier
                    .background(OpticColors.RecordCrimson.copy(alpha = 0.88f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(Color.White, CircleShape)
                )
                val mm = state.recordingDurationSec / 60
                val ss = state.recordingDurationSec % 60
                val suffix = if (state.captureMode == CaptureMode.CINEMATIC) {
                    if (state.cinematic24Fps) " • 24FPS" else " • 30FPS"
                } else ""
                Text(
                    text = String.format(Locale.US, "%02d:%02d%s", mm, ss, suffix),
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Live-streaming floating Zoom Radar finder box above 10x or during digital crop.
        AnimatedVisibility(
            visible = state.showZoomRadar &&
                (state.zoomPlan.targetZoom >= 10f || state.zoomPlan.digitalMultiplier > 1.1f),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = if (showMoonHud && !state.isRecording) 122.dp else 68.dp, end = 12.dp)
        ) {
            ZoomRadar(
                snapshot = radarSnapshot,
                cropInHardwareFrame = state.zoomPlan.cropInHardwareFrame,
                digitalMultiplier = state.zoomPlan.digitalMultiplier,
                zoomLockEnabled = state.zoomLockEnabled,
                onToggleLock = {
                    viewModel.toggleZoomLock()
                    if (state.hapticsEnabled) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                },
                onDragPanTo = { nx, ny ->
                    viewModel.setPanNormalized(nx, ny)
                },
                onResetCenter = {
                    viewModel.resetPan()
                    if (state.zoomPlan.digitalMultiplier <= 1.05f) {
                        viewModel.setZoom(1f, previewView)
                    }
                }
            )
        }

        // Transient status toast.
        AnimatedVisibility(
            visible = state.statusToast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = when {
                    showMoonHud && !state.isRecording -> 122.dp
                    state.isRecording -> 104.dp
                    else -> 68.dp
                })
        ) {
            state.statusToast?.let { msg ->
                Text(
                    text = msg,
                    color = OpticColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .background(OpticColors.SurfaceGlass, RoundedCornerShape(18.dp))
                        .border(0.8.dp, OpticColors.Hairline, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // Error banner if camera binding fails on exotic device / emulator without camera.
        state.errorMessage?.let { err ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .background(OpticColors.SurfaceGlass, RoundedCornerShape(16.dp))
                    .border(1.dp, OpticColors.RecordCrimson.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                    .padding(18.dp)
            ) {
                Text(
                    text = "Camera unavailable: $err",
                    color = OpticColors.TextPrimary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Bottom precision zoom + capture console.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            // Compact live hardware OIS / EIS / Photographic Style / Cine Look bar.
            StabilizationAndLookRow(
                state = state,
                onToggleOis = { viewModel.toggleOis() },
                onToggleEis = { viewModel.toggleEis() },
                onCyclePhotoStyle = { viewModel.cyclePhotoStyle() },
                onCycleCineLook = { viewModel.cycleCinematicLook() }
            )

            ZoomTelemetryBadge(
                state = state,
                onToggleLock = { viewModel.toggleZoomLock() }
            )

            ZoomPresetStrip(
                presets = state.presets,
                currentZoom = state.zoomPlan.targetZoom,
                hwMaxZoom = state.hwMaxZoom,
                onPresetTap = { preset ->
                    if (state.captureMode == CaptureMode.CINEMATIC && state.isRecording) {
                        viewModel.rackZoomTo(preset)
                    } else if (state.captureMode == CaptureMode.CINEMATIC) {
                        viewModel.rackZoomTo(preset, durationMs = 700L)
                    } else {
                        viewModel.setZoom(preset, previewView)
                    }
                    if (state.hapticsEnabled) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            )

            ZoomRuler(
                currentZoom = state.zoomPlan.targetZoom,
                minZoom = state.hwMinZoom,
                hwMaxZoom = state.hwMaxZoom,
                onZoomChange = { next ->
                    val prev = state.zoomPlan.targetZoom
                    viewModel.setZoom(next, previewView)
                    if (state.hapticsEnabled && HybridZoomEngine.crossedDetent(prev, next, state.presets) != null) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                modifier = Modifier.padding(horizontal = 14.dp)
            )

            ModeSwitchRow(
                currentMode = state.captureMode,
                enabled = !state.isRecording && !state.isCapturing,
                onModeSelected = { viewModel.setCaptureMode(it, lifecycleOwner, previewView) }
            )

            CaptureDock(
                captureMode = state.captureMode,
                isCapturing = state.isCapturing,
                burstProgress = state.burstProgress,
                isRecording = state.isRecording,
                thumbnail = latestThumbnail,
                hasMedia = state.recentMedia.isNotEmpty(),
                onOpenGallery = {
                    if (state.recentMedia.isNotEmpty()) {
                        viewModel.setGalleryViewerVisible(true, 0)
                    }
                },
                onShutterClick = {
                    if (state.hapticsEnabled) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    viewModel.onShutterPressed()
                },
                onFlipLens = { viewModel.flipLens(lifecycleOwner, previewView) }
            )
        }

        if (state.showSettingsSheet) {
            SettingsSheet(
                state = state,
                onDismiss = { viewModel.setSettingsSheetVisible(false) },
                onToggleOis = { viewModel.toggleOis() },
                onToggleEis = { viewModel.toggleEis() },
                onToggleCinematic24Fps = {
                    viewModel.updateSettings(cinematic24Fps = it)
                    if (state.captureMode == CaptureMode.CINEMATIC) {
                        viewModel.bindCamera(lifecycleOwner, previewView)
                    }
                },
                onToggleCinematicLetterbox = { viewModel.updateSettings(cinematicLetterbox = it) },
                onSelectPhotoStyle = { viewModel.setPhotoStyle(it) },
                onToggleRadar = { viewModel.updateSettings(showZoomRadar = it) },
                onToggleLevel = { viewModel.updateSettings(showHorizonLevel = it) },
                onToggleHaptics = { viewModel.updateSettings(hapticsEnabled = it) },
                onToggleSaveWide = { viewModel.updateSettings(saveOriginalWide = it) },
                onSharpenChange = { viewModel.updateSettings(sharpenStrength = it) },
                onToggleAutoMoonDetect = { viewModel.updateSettings(autoMoonDetect = it) },
                onToggleAutoMoonEv = { viewModel.updateSettings(autoMoonEv = it) },
                onToggleMoonDetailMode = { viewModel.toggleMoonDetailMode() }
            )
        }

        if (state.showGalleryViewer) {
            GalleryViewer(
                items = state.recentMedia,
                selectedIndex = state.selectedGalleryIndex,
                onSelectIndex = { viewModel.setSelectedGalleryIndex(it) },
                onDelete = { viewModel.deleteGalleryItem(it) },
                onClose = { viewModel.setGalleryViewerVisible(false) }
            )
        }
    }
}

@Composable
private fun TopInstrumentBar(
    state: CameraUiState,
    onCycleFlash: () -> Unit,
    onCycleGrid: () -> Unit,
    onCycleTimer: () -> Unit,
    onToggleEnhance: () -> Unit,
    onToggleMoon: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(OpticColors.SurfaceGlass, RoundedCornerShape(26.dp))
            .border(0.8.dp, OpticColors.Hairline, RoundedCornerShape(26.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onCycleFlash) {
            val icon = when (state.flashOption) {
                FlashOption.OFF -> Icons.Rounded.FlashOff
                FlashOption.AUTO -> Icons.Rounded.FlashAuto
                FlashOption.ON -> Icons.Rounded.FlashOn
                FlashOption.TORCH -> Icons.Rounded.FlashlightOn
            }
            val tint = if (state.flashOption == FlashOption.OFF) Color.White else OpticColors.ExtremeAmber
            Icon(icon, contentDescription = "Flash mode", tint = tint, modifier = Modifier.size(20.dp))
        }

        IconButton(onClick = onCycleGrid) {
            val tint = if (state.gridOption == GridOption.OFF) Color.White.copy(alpha = 0.7f) else OpticColors.ExtremeAmber
            Icon(Icons.Rounded.GridOn, contentDescription = "Composition grid", tint = tint, modifier = Modifier.size(20.dp))
        }

        IconButton(onClick = onCycleTimer) {
            val icon = when (state.timerSeconds) {
                3 -> Icons.Rounded.Timer3
                10 -> Icons.Rounded.Timer10
                else -> Icons.Rounded.Timer
            }
            val tint = if (state.timerSeconds == 0) Color.White.copy(alpha = 0.7f) else OpticColors.ExtremeAmber
            Icon(icon, contentDescription = "Shutter timer", tint = tint, modifier = Modifier.size(20.dp))
        }

        // Moon Mode toggle pill (location & time-aware lunar zoom).
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(
                    when {
                        state.moonDetection.detected -> OpticColors.OpticalEmerald.copy(alpha = 0.22f)
                        state.moonModeEnabled -> OpticColors.ExtremeAmber.copy(alpha = 0.22f)
                        else -> Color.White.copy(alpha = 0.08f)
                    }
                )
                .clickable(onClick = onToggleMoon)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            val moonTint = when {
                state.moonDetection.detected -> OpticColors.OpticalEmerald
                state.moonModeEnabled -> OpticColors.ExtremeAmber
                else -> OpticColors.TextSecondary
            }
            Icon(
                imageVector = Icons.Rounded.DarkMode,
                contentDescription = "Moon Zoom mode",
                tint = moonTint,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = "MOON",
                color = moonTint,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (state.enhanceMode == EnhanceMode.SUPER_RES) OpticColors.HybridCyan.copy(alpha = 0.18f)
                    else Color.White.copy(alpha = 0.08f)
                )
                .clickable(onClick = onToggleEnhance)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = "Super-res enhancement",
                tint = if (state.enhanceMode == EnhanceMode.SUPER_RES) OpticColors.HybridCyan else OpticColors.TextSecondary,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = state.enhanceMode.badge,
                color = if (state.enhanceMode == EnhanceMode.SUPER_RES) OpticColors.HybridCyan else OpticColors.TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }

        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = Color.White, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ZoomTelemetryBadge(
    state: CameraUiState,
    onToggleLock: () -> Unit
) {
    val plan = state.zoomPlan
    val tierColor = when (plan.tier) {
        ZoomTier.ULTRA_WIDE, ZoomTier.HARDWARE -> OpticColors.OpticalEmerald
        ZoomTier.HYBRID -> OpticColors.HybridCyan
        ZoomTier.EXTREME_DIGITAL -> OpticColors.ExtremeAmber
    }
    val tierText = when (plan.tier) {
        ZoomTier.ULTRA_WIDE -> "ULTRA-WIDE"
        ZoomTier.HARDWARE -> "OPTICAL / ISP"
        ZoomTier.HYBRID -> "HYBRID"
        ZoomTier.EXTREME_DIGITAL -> "DIGITAL"
    }

    Row(
        modifier = Modifier
            .background(OpticColors.SurfaceGlass, RoundedCornerShape(20.dp))
            .border(1.dp, tierColor.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
            .clickable(enabled = plan.targetZoom >= 10f, onClick = onToggleLock)
            .padding(horizontal = 13.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = HybridZoomEngine.formatZoomLabel(plan.targetZoom),
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
        )
        Box(
            modifier = Modifier
                .background(tierColor.copy(alpha = 0.18f), RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = tierText,
                color = tierColor,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
        }
        Text(
            text = "${plan.estimatedFocalLengthMm}mm",
            color = OpticColors.TextSecondary,
            fontSize = 11.sp,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
        )
        if (state.zoomLockEnabled) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = "Zoom locked",
                tint = OpticColors.ExtremeAmber,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
private fun ZoomPresetStrip(
    presets: List<Float>,
    currentZoom: Float,
    hwMaxZoom: Float,
    onPresetTap: (Float) -> Unit
) {
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
            .background(OpticColors.SurfaceGlass, RoundedCornerShape(22.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        presets.forEach { preset ->
            val selected = abs(currentZoom - preset) / preset.coerceAtLeast(0.5f) < 0.09f
            val accent = when {
                preset <= hwMaxZoom + 0.05f -> OpticColors.OpticalEmerald
                preset <= hwMaxZoom * 3f -> OpticColors.HybridCyan
                else -> OpticColors.ExtremeAmber
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (selected) accent else Color.Transparent
                    )
                    .clickable { onPresetTap(preset) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = HybridZoomEngine.formatZoomLabel(preset, compact = true),
                    color = if (selected) Color(0xFF0A0D10) else OpticColors.TextPrimary.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                )
            }
        }
    }
}

@Composable
private fun StabilizationAndLookRow(
    state: CameraUiState,
    onToggleOis: () -> Unit,
    onToggleEis: () -> Unit,
    onCyclePhotoStyle: () -> Unit,
    onCycleCineLook: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val oisActive = state.oisEnabled && state.supportsOis
        MiniStatusChip(
            text = "OIS",
            active = oisActive,
            supported = state.supportsOis,
            activeColor = OpticColors.OpticalEmerald,
            onClick = onToggleOis
        )
        val eisActive = state.eisEnabled && state.supportsEis
        MiniStatusChip(
            text = "EIS",
            active = eisActive,
            supported = state.supportsEis,
            activeColor = OpticColors.OpticalEmerald,
            onClick = onToggleEis
        )
        when (state.captureMode) {
            CaptureMode.PHOTO -> {
                MiniStatusChip(
                    text = state.photoStyle.badge,
                    active = state.photoStyle != com.telezoom.camera.camera.PhotoStyle.OFF,
                    supported = true,
                    activeColor = OpticColors.ExtremeAmber,
                    onClick = onCyclePhotoStyle
                )
            }
            CaptureMode.CINEMATIC -> {
                MiniStatusChip(
                    text = state.cinematicLook.label.uppercase(),
                    active = true,
                    supported = true,
                    activeColor = OpticColors.HybridCyan,
                    onClick = onCycleCineLook
                )
                MiniStatusChip(
                    text = if (state.supports4kVideo) "4K" else "FHD",
                    active = true,
                    supported = true,
                    activeColor = OpticColors.ExtremeAmber,
                    onClick = {}
                )
            }
            CaptureMode.VIDEO -> {
                MiniStatusChip(
                    text = "HD",
                    active = true,
                    supported = true,
                    activeColor = OpticColors.TextPrimary,
                    onClick = {}
                )
            }
        }
    }
}

@Composable
private fun MiniStatusChip(
    text: String,
    active: Boolean,
    supported: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    val bg = if (active) activeColor.copy(alpha = 0.20f) else OpticColors.SurfaceGlass
    val fg = when {
        active -> activeColor
        !supported -> OpticColors.TextSecondary.copy(alpha = 0.45f)
        else -> OpticColors.TextSecondary
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(0.8.dp, if (active) activeColor.copy(alpha = 0.5f) else OpticColors.Hairline, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp
        )
    }
}

@Composable
private fun ModeSwitchRow(
    currentMode: CaptureMode,
    enabled: Boolean,
    onModeSelected: (CaptureMode) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CaptureMode.entries.forEach { mode ->
            val selected = mode == currentMode
            Text(
                text = mode.name,
                color = when {
                    selected && mode == CaptureMode.VIDEO -> OpticColors.RecordCrimson
                    selected && mode == CaptureMode.CINEMATIC -> OpticColors.HybridCyan
                    selected -> OpticColors.ExtremeAmber
                    else -> OpticColors.TextSecondary
                },
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                letterSpacing = 1.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = enabled) { onModeSelected(mode) }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun CaptureDock(
    captureMode: CaptureMode,
    isCapturing: Boolean,
    burstProgress: Float,
    isRecording: Boolean,
    thumbnail: Bitmap?,
    hasMedia: Boolean,
    onOpenGallery: () -> Unit,
    onShutterClick: () -> Unit,
    onFlipLens: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 30.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Gallery thumbnail pill.
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(OpticColors.SurfaceElevated)
                .border(1.5.dp, OpticColors.Hairline, CircleShape)
                .clickable(enabled = hasMedia, onClick = onOpenGallery),
            contentAlignment = Alignment.Center
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail.asImageBitmap(),
                    contentDescription = "Open gallery",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = "Gallery",
                    tint = OpticColors.TextSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // Tactile flagship shutter button with burst progress ring.
        val isVideoMode = captureMode == CaptureMode.VIDEO || captureMode == CaptureMode.CINEMATIC
        Box(
            modifier = Modifier
                .size(82.dp)
                .clickable(onClick = onShutterClick),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = if (captureMode == CaptureMode.CINEMATIC) OpticColors.ExtremeAmber else Color.White,
                    style = Stroke(width = 3.6.dp.toPx())
                )
                if (isCapturing && burstProgress > 0f) {
                    drawArc(
                        color = OpticColors.HybridCyan,
                        startAngle = -90f,
                        sweepAngle = 360f * burstProgress.coerceIn(0f, 1f),
                        useCenter = false,
                        style = Stroke(width = 4.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
            if (isRecording) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(OpticColors.RecordCrimson, RoundedCornerShape(7.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .background(
                            color = if (isVideoMode) OpticColors.RecordCrimson else Color.White,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isCapturing) {
                        CircularProgressIndicator(
                            color = Color(0xFF101318),
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }

        // Front / back camera switch.
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(OpticColors.SurfaceGlass)
                .border(1.dp, OpticColors.Hairline, CircleShape)
                .clickable(enabled = !isRecording && !isCapturing, onClick = onFlipLens),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Cameraswitch,
                contentDescription = "Switch camera",
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun PermissionGateScreen(
    onGrantClick: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OpticColors.Void)
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .background(OpticColors.SurfaceElevated, CircleShape)
                .border(1.5.dp, OpticColors.ExtremeAmber.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.CameraAlt,
                contentDescription = null,
                tint = OpticColors.ExtremeAmber,
                modifier = Modifier.size(40.dp)
            )
        }
        Spacer(Modifier.height(22.dp))
        Text(
            text = "TeleZoom 100x",
            color = OpticColors.TextPrimary,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Camera access is required to drive live optical & hybrid 100× magnification. Microphone access is optional for video sound.",
            color = OpticColors.TextSecondary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(26.dp))
        Button(
            onClick = onGrantClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = OpticColors.ExtremeAmber,
                contentColor = Color(0xFF161105)
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Allow Camera Access", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onOpenSettings,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Open App Settings", color = OpticColors.TextPrimary)
        }
    }
}
