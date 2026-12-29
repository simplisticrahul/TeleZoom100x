package com.telezoom.camera.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.view.PreviewView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.telezoom.camera.camera.CameraController
import com.telezoom.camera.camera.CinematicLook
import com.telezoom.camera.camera.MediaRepository
import com.telezoom.camera.camera.MotionStabilizer
import com.telezoom.camera.camera.PhotoQualityEnhancer
import com.telezoom.camera.camera.PhotoStyle
import com.telezoom.camera.camera.ZoomImageProcessor
import com.telezoom.camera.moon.LocationAndSkyProvider
import com.telezoom.camera.moon.LunarEphemeris
import com.telezoom.camera.moon.LunarSnapshot
import com.telezoom.camera.moon.LunarSurfaceRenderer
import com.telezoom.camera.moon.LunarTextureLoader
import com.telezoom.camera.moon.MoonDetection
import com.telezoom.camera.moon.MoonDetector
import com.telezoom.camera.moon.ObserverLocation
import com.telezoom.camera.zoom.HybridZoomEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val controller = CameraController(application)
    private val stabilizer = MotionStabilizer(application)
    private val locationAndSky = LocationAndSkyProvider(application)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val _latestThumbnail = MutableStateFlow<Bitmap?>(null)
    val latestThumbnail: StateFlow<Bitmap?> = _latestThumbnail.asStateFlow()

    private val _radarSnapshot = MutableStateFlow<Bitmap?>(null)
    val radarSnapshot: StateFlow<Bitmap?> = _radarSnapshot.asStateFlow()

    private val _lunarPreviewBitmap = MutableStateFlow<Bitmap?>(null)
    val lunarPreviewBitmap: StateFlow<Bitmap?> = _lunarPreviewBitmap.asStateFlow()

    private val _gyroOffset = MutableStateFlow(0f to 0f)
    val gyroOffset: StateFlow<Pair<Float, Float>> = _gyroOffset.asStateFlow()

    private var currentLocation: ObserverLocation = locationAndSky.fallbackLocation()
    private var preMoonExposureIndex: Int? = null
    private var lastRenderedPhaseKey: String? = null

    private var countdownJob: Job? = null
    private var toastJob: Job? = null
    private var focusClearJob: Job? = null
    private var ephemerisJob: Job? = null
    private var rackZoomJob: Job? = null
    private var isAnalyzingFrame = false
    private var isUpdatingRadar = false

    init {
        refreshLunarEphemeris()
    }

    fun onPermissionsUpdated(
        cameraGranted: Boolean,
        audioGranted: Boolean,
        locationGranted: Boolean
    ) {
        val locationJustGranted = locationGranted && !_uiState.value.hasLocationPermission
        _uiState.update {
            it.copy(
                hasCameraPermission = cameraGranted,
                hasAudioPermission = audioGranted,
                hasLocationPermission = locationGranted
            )
        }
        if (cameraGranted) refreshGallery()
        if (locationGranted) {
            locationAndSky.resolveBestLocation { loc ->
                currentLocation = loc
                refreshLunarEphemeris()
            }
            if (locationJustGranted) {
                showToast("Location enabled for Moon ephemeris")
            }
        } else {
            currentLocation = locationAndSky.fallbackLocation()
            refreshLunarEphemeris()
        }
    }

    fun startSensors() {
        stabilizer.start(
            onLevelChanged = { deg ->
                if (_uiState.value.showHorizonLevel) {
                    _uiState.update { it.copy(levelAngleDegrees = deg) }
                }
            },
            onJitterOffset = { ox, oy ->
                val state = _uiState.value
                if (state.zoomLockEnabled && state.zoomPlan.digitalMultiplier > 1.05f) {
                    _gyroOffset.value = ox to oy
                } else if (_gyroOffset.value.first != 0f || _gyroOffset.value.second != 0f) {
                    _gyroOffset.value = 0f to 0f
                }
            }
        )
        locationAndSky.startCompass { pointing ->
            val lunar = _uiState.value.lunarSnapshot
            val errDeg = lunar?.let {
                LunarEphemeris.angularSeparationDeg(
                    alt1Deg = pointing.altitudeDeg,
                    az1Deg = pointing.azimuthDeg,
                    alt2Deg = it.altitudeDeg,
                    az2Deg = it.azimuthDeg
                )
            }
            _uiState.update {
                it.copy(
                    cameraAzimuthDeg = pointing.azimuthDeg,
                    cameraAltitudeDeg = pointing.altitudeDeg,
                    moonAngleErrorDeg = errDeg
                )
            }
        }
        ephemerisJob?.cancel()
        ephemerisJob = viewModelScope.launch {
            while (true) {
                refreshLunarEphemeris()
                delay(30_000L)
            }
        }
    }

    fun stopSensors() {
        stabilizer.stop()
        locationAndSky.stopCompass()
        locationAndSky.stopLocationUpdates()
        ephemerisJob?.cancel()
        ephemerisJob = null
        _gyroOffset.value = 0f to 0f
    }

    private fun refreshLunarEphemeris() {
        val loc = currentLocation
        val snap = LunarEphemeris.compute(
            epochMillis = System.currentTimeMillis(),
            latitudeDeg = loc.latitudeDeg,
            longitudeDeg = loc.longitudeDeg,
            isLocationExact = loc.isExact
        )
        val errDeg = _uiState.value.cameraAltitudeDeg?.let { alt ->
            _uiState.value.cameraAzimuthDeg?.let { az ->
                LunarEphemeris.angularSeparationDeg(alt, az, snap.altitudeDeg, snap.azimuthDeg)
            }
        }
        _uiState.update { it.copy(lunarSnapshot = snap, moonAngleErrorDeg = errDeg) }

        val phaseKey = "${snap.phaseAngleDeg.roundToInt()}_${Math.toDegrees(snap.parallacticScreenAngleRad).roundToInt() / 4}"
        if (phaseKey != lastRenderedPhaseKey) {
            lastRenderedPhaseKey = phaseKey
            renderPreviewMoonDisc(snap)
        }
    }

    private fun renderPreviewMoonDisc(snapshot: LunarSnapshot) {
        viewModelScope.launch(Dispatchers.Default) {
            val size = 320
            val textures = LunarTextureLoader.getTextures(getApplication())
            val pixels = LunarSurfaceRenderer.renderLunarDisc(
                snapshot = snapshot,
                sizePx = size,
                includeEarthshine = true,
                textures = textures
            )
            val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
            _lunarPreviewBitmap.value = bmp
        }
    }

    fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        val state = _uiState.value
        if (!state.hasCameraPermission) return

        viewModelScope.launch {
            try {
                val info = controller.bindCamera(
                    lifecycleOwner = lifecycleOwner,
                    previewView = previewView,
                    lensFacing = state.lensFacing,
                    flashOption = state.flashOption,
                    includeVideoUseCase = true,
                    oisEnabled = state.oisEnabled,
                    eisEnabled = state.eisEnabled,
                    cinematicMode = state.captureMode == CaptureMode.CINEMATIC,
                    cinematic24Fps = state.cinematic24Fps
                )
                val presets = HybridZoomEngine.buildZoomPresets(info.minZoom)
                val currentZoom = state.zoomPlan.targetZoom.coerceIn(info.minZoom, HybridZoomEngine.MAX_TOTAL_ZOOM)
                val plan = HybridZoomEngine.computePlan(
                    targetZoom = currentZoom,
                    hwMinZoom = info.minZoom,
                    hwMaxZoom = info.maxZoom,
                    panX = state.zoomPlan.panX,
                    panY = state.zoomPlan.panY
                )
                controller.setHardwareZoomRatio(plan.hardwareZoomRatio)
                controller.setExposureIndex(state.exposureIndex.coerceIn(info.minExposureIndex, info.maxExposureIndex))

                _uiState.update {
                    it.copy(
                        isCameraReady = true,
                        hwMinZoom = info.minZoom,
                        hwMaxZoom = info.maxZoom,
                        hasFlashUnit = info.hasFlash,
                        supportsOis = info.supportsOis,
                        supportsEis = info.supportsEis,
                        supportsPreviewStabilization = info.supportsPreviewStabilization,
                        supports24Fps = info.supports24Fps,
                        supports4kVideo = info.supports4kVideo,
                        minExposureIndex = info.minExposureIndex,
                        maxExposureIndex = info.maxExposureIndex,
                        exposureIndex = it.exposureIndex.coerceIn(info.minExposureIndex, info.maxExposureIndex),
                        presets = presets,
                        zoomPlan = plan,
                        errorMessage = null
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isCameraReady = false,
                        errorMessage = e.localizedMessage ?: "Unable to initialize camera"
                    )
                }
            }
        }
    }

    /**
     * Continuously streams a lightweight live hardware-FOV thumbnail (~8–9 fps) into the
     * ZoomRadar mini-map whenever the radar is visible so it moves smoothly with the camera
     * even at 30×–100× digital magnification.
     */
    fun updateLiveRadarSnapshot(previewView: PreviewView) {
        val state = _uiState.value
        val radarVisible = state.isCameraReady &&
            state.showZoomRadar &&
            (state.zoomPlan.targetZoom >= 10f || state.zoomPlan.digitalMultiplier > 1.1f)
        if (!radarVisible || isUpdatingRadar) return

        val rawBmp = try {
            previewView.bitmap
        } catch (_: Exception) {
            null
        } ?: return

        isUpdatingRadar = true
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val maxSide = 216
                val scale = (maxSide.toFloat() / maxOf(rawBmp.width, rawBmp.height).coerceAtLeast(1))
                    .coerceAtMost(1f)
                val next = if (scale < 0.96f) {
                    Bitmap.createScaledBitmap(
                        rawBmp,
                        (rawBmp.width * scale).roundToInt().coerceAtLeast(1),
                        (rawBmp.height * scale).roundToInt().coerceAtLeast(1),
                        true
                    ).also { rawBmp.recycle() }
                } else {
                    rawBmp
                }
                // Let GC reclaim prior small bitmap safely after Compose finishes drawing it.
                _radarSnapshot.value = next
            } catch (_: Exception) {
                runCatching { rawBmp.recycle() }
            } finally {
                isUpdatingRadar = false
            }
        }
    }

    /**
     * Periodically inspects a downscaled viewfinder snapshot when zoomed >= 8x or Moon mode is active
     * to detect a bright lunar disc and automatically lower exposure so crater detail isn't blown out.
     */
    fun analyzeLiveFrame(previewView: PreviewView) {
        val state = _uiState.value
        val shouldScan = state.isCameraReady &&
            state.captureMode == CaptureMode.PHOTO &&
            !state.isCapturing &&
            !state.isRecording &&
            state.lensFacing == CameraSelector.LENS_FACING_BACK &&
            (state.moonModeEnabled || (state.autoMoonDetect && state.zoomPlan.targetZoom >= 8f))

        if (!shouldScan) {
            if (state.moonDetection.detected || state.moonAutoEvActive) {
                restoreAutoExposureIfNeeded()
                _uiState.update { it.copy(moonDetection = MoonDetection.NONE) }
            }
            return
        }

        if (isAnalyzingFrame) return
        val rawBmp = try {
            previewView.bitmap
        } catch (_: Exception) {
            null
        } ?: return

        isAnalyzingFrame = true
        val angleErr = state.moonAngleErrorDeg
        val aboveHorizon = state.lunarSnapshot?.isAboveHorizon
        val zoom = state.zoomPlan.targetZoom

        viewModelScope.launch(Dispatchers.Default) {
            try {
                val w = 96
                val h = ((rawBmp.height.toFloat() / rawBmp.width.coerceAtLeast(1)) * w)
                    .roundToInt().coerceIn(64, 160)
                val small = Bitmap.createScaledBitmap(rawBmp, w, h, true)
                rawBmp.recycle()
                val pixels = IntArray(w * h)
                small.getPixels(pixels, 0, w, 0, 0, w, h)
                small.recycle()

                val detection = MoonDetector.detect(
                    pixels = pixels,
                    width = w,
                    height = h,
                    ephemerisAngleErrorDeg = angleErr,
                    moonAboveHorizon = aboveHorizon,
                    totalZoom = zoom
                )

                withContext(Dispatchers.Main) {
                    handleMoonDetectionUpdate(detection)
                }
            } catch (_: Exception) {
                // Skip transient frame read errors.
            } finally {
                isAnalyzingFrame = false
            }
        }
    }

    private fun handleMoonDetectionUpdate(detection: MoonDetection) {
        val state = _uiState.value
        val wasDetected = state.moonDetection.detected
        _uiState.update { it.copy(moonDetection = detection) }

        if (detection.detected && !wasDetected) {
            val snap = state.lunarSnapshot
            val hint = if (snap != null) " • ${snap.phaseName} ${snap.illuminationPercent}%" else ""
            showToast("Moon detected$hint")
        }

        if (state.autoMoonEv && detection.detected && state.zoomPlan.targetZoom >= 10f) {
            if (detection.isOverexposed || preMoonExposureIndex == null) {
                if (preMoonExposureIndex == null) {
                    preMoonExposureIndex = state.exposureIndex
                }
                val lunarEv = (state.minExposureIndex * 0.7f).roundToInt().coerceAtMost(-1)
                    .coerceIn(state.minExposureIndex, state.maxExposureIndex)
                if (state.exposureIndex > lunarEv) {
                    controller.setExposureIndex(lunarEv)
                    _uiState.update { it.copy(exposureIndex = lunarEv, moonAutoEvActive = true) }
                }
            }
        } else if (!detection.detected && state.moonAutoEvActive) {
            restoreAutoExposureIfNeeded()
        }
    }

    private fun restoreAutoExposureIfNeeded() {
        val savedEv = preMoonExposureIndex ?: return
        preMoonExposureIndex = null
        val state = _uiState.value
        val clamped = savedEv.coerceIn(state.minExposureIndex, state.maxExposureIndex)
        controller.setExposureIndex(clamped)
        _uiState.update { it.copy(exposureIndex = clamped, moonAutoEvActive = false) }
    }

    fun toggleOis() {
        val next = !_uiState.value.oisEnabled
        _uiState.update { it.copy(oisEnabled = next) }
        controller.applyLiveStabilization(oisEnabled = next, eisEnabled = _uiState.value.eisEnabled)
        showToast(
            when {
                !_uiState.value.supportsOis -> "OIS not reported by this lens hardware"
                next -> "Hardware OIS ON"
                else -> "Hardware OIS OFF"
            }
        )
    }

    fun toggleEis() {
        val next = !_uiState.value.eisEnabled
        _uiState.update { it.copy(eisEnabled = next) }
        controller.applyLiveStabilization(oisEnabled = _uiState.value.oisEnabled, eisEnabled = next)
        showToast(
            when {
                !_uiState.value.supportsEis -> "EIS not reported by this lens hardware"
                next -> "Hardware EIS ON"
                else -> "Hardware EIS OFF"
            }
        )
    }

    fun cyclePhotoStyle() {
        val styles = PhotoStyle.entries
        val next = styles[(styles.indexOf(_uiState.value.photoStyle) + 1) % styles.size]
        setPhotoStyle(next)
    }

    fun setPhotoStyle(style: PhotoStyle) {
        _uiState.update { it.copy(photoStyle = style) }
        showToast("Photo Look: ${style.label}")
    }

    fun cycleCinematicLook() {
        val looks = CinematicLook.entries
        val next = looks[(looks.indexOf(_uiState.value.cinematicLook) + 1) % looks.size]
        _uiState.update { it.copy(cinematicLook = next) }
        showToast("Cine Look: ${next.label}")
    }

    fun toggleMoonMode(previewView: PreviewView? = null) {
        val next = !_uiState.value.moonModeEnabled
        _uiState.update { it.copy(moonModeEnabled = next) }
        if (next) {
            if (_uiState.value.zoomPlan.targetZoom < 25f) {
                setZoom(30f, previewView)
            }
            if (!_uiState.value.zoomLockEnabled) {
                _uiState.update { it.copy(zoomLockEnabled = true) }
            }
            val snap = _uiState.value.lunarSnapshot
            if (snap != null) {
                val compass = LunarEphemeris.compassLabel(snap.azimuthDeg)
                val msg = if (snap.isAboveHorizon) {
                    "Moon Mode • ${snap.phaseName} ${snap.illuminationPercent}% ($compass ${snap.altitudeDeg.roundToInt()}°)"
                } else {
                    "Moon Mode • Moon below horizon (${snap.phaseName})"
                }
                showToast(msg)
            } else {
                showToast("Moon Mode ON • Aim at Moon")
            }
        } else {
            restoreAutoExposureIfNeeded()
            _uiState.update { it.copy(moonDetection = MoonDetection.NONE) }
            showToast("Moon Mode OFF")
        }
    }

    fun toggleMoonDetailMode() {
        val next = if (_uiState.value.moonDetailMode == MoonDetailMode.ASTRO_FUSION) {
            MoonDetailMode.REAL_STACK
        } else {
            MoonDetailMode.ASTRO_FUSION
        }
        _uiState.update { it.copy(moonDetailMode = next) }
        showToast(
            if (next == MoonDetailMode.ASTRO_FUSION) {
                "Moon Astro Detail ON (GPS & time matched)"
            } else {
                "Moon Real Stack ON (pure sensor burst)"
            }
        )
    }

    fun setZoom(targetZoom: Float, previewView: PreviewView? = null) {
        val state = _uiState.value
        val plan = HybridZoomEngine.computePlan(
            targetZoom = targetZoom,
            hwMinZoom = state.hwMinZoom,
            hwMaxZoom = state.hwMaxZoom,
            panX = state.zoomPlan.panX,
            panY = state.zoomPlan.panY
        )
        controller.setHardwareZoomRatio(plan.hardwareZoomRatio)
        _uiState.update { it.copy(zoomPlan = plan) }
        if (targetZoom < 8f && state.moonAutoEvActive) {
            restoreAutoExposureIfNeeded()
        }
        if (previewView != null && (plan.targetZoom >= 10f || plan.digitalMultiplier > 1.1f)) {
            updateLiveRadarSnapshot(previewView)
        }
    }

    /**
     * Smooth cubic ease-in-out rack-zoom animation for cinematic video storytelling.
     */
    fun rackZoomTo(targetZoom: Float, durationMs: Long = 950L) {
        rackZoomJob?.cancel()
        val startZoom = _uiState.value.zoomPlan.targetZoom
        val clampedTarget = targetZoom.coerceIn(_uiState.value.hwMinZoom, HybridZoomEngine.MAX_TOTAL_ZOOM)
        val steps = 36
        val stepDelay = (durationMs / steps).coerceAtLeast(16L)
        rackZoomJob = viewModelScope.launch {
            for (i in 1..steps) {
                val t = PhotoQualityEnhancer.easeInOutCubic(i.toFloat() / steps)
                val z = startZoom + (clampedTarget - startZoom) * t
                setZoom(z)
                delay(stepDelay)
            }
        }
    }

    fun applyPinchZoom(gestureScale: Float, previewView: PreviewView? = null): Float? {
        rackZoomJob?.cancel()
        val state = _uiState.value
        val previous = state.zoomPlan.targetZoom
        val next = HybridZoomEngine.applyPinchScale(
            currentZoom = previous,
            gestureScale = gestureScale,
            minZoom = state.hwMinZoom,
            zoomLockEnabled = state.zoomLockEnabled
        )
        setZoom(next, previewView)
        return HybridZoomEngine.crossedDetent(previous, next, state.presets)
    }

    fun panDigitalCrop(dragDeltaX: Float, dragDeltaY: Float, viewWidth: Float, viewHeight: Float) {
        val state = _uiState.value
        val (nx, ny) = HybridZoomEngine.applyPanDelta(
            currentPanX = state.zoomPlan.panX,
            currentPanY = state.zoomPlan.panY,
            dragDeltaX = dragDeltaX,
            dragDeltaY = dragDeltaY,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            digitalMultiplier = state.zoomPlan.digitalMultiplier,
            zoomLockEnabled = state.zoomLockEnabled
        )
        val plan = HybridZoomEngine.computePlan(
            targetZoom = state.zoomPlan.targetZoom,
            hwMinZoom = state.hwMinZoom,
            hwMaxZoom = state.hwMaxZoom,
            panX = nx,
            panY = ny
        )
        _uiState.update { it.copy(zoomPlan = plan) }
    }

    fun setPanNormalized(panX: Float, panY: Float) {
        val state = _uiState.value
        val plan = HybridZoomEngine.computePlan(
            targetZoom = state.zoomPlan.targetZoom,
            hwMinZoom = state.hwMinZoom,
            hwMaxZoom = state.hwMaxZoom,
            panX = panX.coerceIn(-1f, 1f),
            panY = panY.coerceIn(-1f, 1f)
        )
        _uiState.update { it.copy(zoomPlan = plan) }
    }

    fun resetPan() {
        setPanNormalized(0f, 0f)
    }

    fun focusAt(viewX: Float, viewY: Float, previewX: Float, previewY: Float) {
        controller.focusAt(previewX, previewY)
        val id = System.nanoTime()
        _uiState.update { it.copy(focusIndicator = FocusIndicatorState(viewX, viewY, id)) }
        focusClearJob?.cancel()
        focusClearJob = viewModelScope.launch {
            delay(2200L)
            if (_uiState.value.focusIndicator?.id == id) {
                _uiState.update { it.copy(focusIndicator = null) }
            }
        }
    }

    fun setExposureIndex(index: Int) {
        preMoonExposureIndex = null
        val state = _uiState.value
        val clamped = index.coerceIn(state.minExposureIndex, state.maxExposureIndex)
        controller.setExposureIndex(clamped)
        _uiState.update { it.copy(exposureIndex = clamped, moonAutoEvActive = false) }
    }

    fun toggleZoomLock() {
        val next = !_uiState.value.zoomLockEnabled
        _uiState.update { it.copy(zoomLockEnabled = next) }
        if (!next) _gyroOffset.value = 0f to 0f
        showToast(if (next) "Zoom Lock ON • Damped framing" else "Zoom Lock OFF")
    }

    fun setCaptureMode(mode: CaptureMode, lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        if (_uiState.value.isRecording || _uiState.value.isCapturing) return
        val prev = _uiState.value.captureMode
        if (prev == mode) return
        _uiState.update { it.copy(captureMode = mode) }
        // Rebind when entering/leaving CINEMATIC so 4K / 24fps / stabilized VideoCapture configures properly.
        if (prev == CaptureMode.CINEMATIC || mode == CaptureMode.CINEMATIC) {
            bindCamera(lifecycleOwner, previewView)
            if (mode == CaptureMode.CINEMATIC) {
                val fpsLabel = if (_uiState.value.cinematic24Fps) "24fps" else "30fps"
                showToast("Cinematic Mode • $fpsLabel • Smooth Rack Zoom")
            }
        }
    }

    fun cycleFlash() {
        val options = FlashOption.entries
        val next = options[(options.indexOf(_uiState.value.flashOption) + 1) % options.size]
        controller.applyFlash(next)
        _uiState.update { it.copy(flashOption = next) }
        showToast("Flash: ${next.label}")
    }

    fun cycleGrid() {
        val options = GridOption.entries
        val next = options[(options.indexOf(_uiState.value.gridOption) + 1) % options.size]
        _uiState.update { it.copy(gridOption = next) }
    }

    fun cycleTimer() {
        val next = when (_uiState.value.timerSeconds) {
            0 -> 3
            3 -> 10
            else -> 0
        }
        _uiState.update { it.copy(timerSeconds = next) }
        showToast(if (next == 0) "Timer Off" else "Timer: ${next}s")
    }

    fun toggleEnhanceMode() {
        val next = if (_uiState.value.enhanceMode == EnhanceMode.SUPER_RES) {
            EnhanceMode.STANDARD
        } else {
            EnhanceMode.SUPER_RES
        }
        _uiState.update { it.copy(enhanceMode = next) }
        showToast(
            if (next == EnhanceMode.SUPER_RES) "3-Frame Super-Res ON (> hw max)"
            else "Standard HD Capture"
        )
    }

    fun flipLens(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        if (_uiState.value.isRecording || _uiState.value.isCapturing) return
        restoreAutoExposureIfNeeded()
        val nextLens = if (_uiState.value.lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        _radarSnapshot.value = null
        _uiState.update {
            it.copy(
                lensFacing = nextLens,
                exposureIndex = 0,
                moonModeEnabled = false,
                moonDetection = MoonDetection.NONE,
                zoomPlan = HybridZoomEngine.computePlan(1f, 1f, 1f)
            )
        }
        bindCamera(lifecycleOwner, previewView)
    }

    fun onShutterPressed() {
        val state = _uiState.value
        if (!state.isCameraReady) return
        if (state.captureMode == CaptureMode.VIDEO || state.captureMode == CaptureMode.CINEMATIC) {
            if (state.isRecording) {
                controller.stopVideoRecording()
            } else {
                startVideo(isCinematic = state.captureMode == CaptureMode.CINEMATIC)
            }
            return
        }

        if (state.isCapturing) return
        if (state.countdownRemaining > 0) {
            countdownJob?.cancel()
            _uiState.update { it.copy(countdownRemaining = 0) }
            return
        }

        if (state.timerSeconds > 0) {
            countdownJob = viewModelScope.launch {
                for (sec in state.timerSeconds downTo 1) {
                    _uiState.update { it.copy(countdownRemaining = sec) }
                    delay(1000L)
                }
                _uiState.update { it.copy(countdownRemaining = 0) }
                executePhotoCapture()
            }
        } else {
            executePhotoCapture()
        }
    }

    private fun startVideo(isCinematic: Boolean) {
        val audioEnabled = _uiState.value.hasAudioPermission
        val started = controller.startVideoRecording(
            enableAudio = audioEnabled,
            isCinematic = isCinematic,
            onDurationSec = { sec ->
                _uiState.update { it.copy(recordingDurationSec = sec) }
            },
            onFinalized = { result ->
                _uiState.update { it.copy(isRecording = false, recordingDurationSec = 0L) }
                result.onSuccess {
                    val label = if (isCinematic) "Cinematic video" else "Video"
                    showToast("$label saved to TeleZoom100x")
                    refreshGallery()
                }.onFailure { err ->
                    showToast("Video error: ${err.localizedMessage ?: "failed"}")
                }
            }
        )
        if (started) {
            _uiState.update { it.copy(isRecording = true, recordingDurationSec = 0L) }
        } else {
            showToast("Video capture unavailable on this lens")
        }
    }

    private fun executePhotoCapture() {
        val snapshot = _uiState.value
        val isMoonCapture = snapshot.lensFacing == CameraSelector.LENS_FACING_BACK &&
            (snapshot.moonModeEnabled || (snapshot.moonDetection.detected && snapshot.zoomPlan.targetZoom >= 10f))

        val useBurst = !isMoonCapture &&
            snapshot.enhanceMode == EnhanceMode.SUPER_RES &&
            snapshot.zoomPlan.digitalMultiplier > 1.15f &&
            snapshot.flashOption != FlashOption.ON

        val frameCount = when {
            isMoonCapture -> 5
            useBurst -> 3
            else -> 1
        }

        _uiState.update { it.copy(isCapturing = true, burstProgress = 0.06f) }

        viewModelScope.launch {
            try {
                // Visual shutter blink.
                _uiState.update { it.copy(captureFlashAlpha = 0.72f) }
                launch {
                    delay(85L)
                    _uiState.update { it.copy(captureFlashAlpha = 0f) }
                }

                val frames = mutableListOf<ByteArray>()
                for (i in 0 until frameCount) {
                    val bytes = controller.captureJpegBytes()
                    frames += bytes
                    _uiState.update { it.copy(burstProgress = (i + 1).toFloat() / (frameCount + 1)) }
                }

                val saved = withContext(Dispatchers.Default) {
                    if (isMoonCapture) {
                        val freshLunar = LunarEphemeris.compute(
                            epochMillis = System.currentTimeMillis(),
                            latitudeDeg = currentLocation.latitudeDeg,
                            longitudeDeg = currentLocation.longitudeDeg,
                            isLocationExact = currentLocation.isExact
                        )
                        ZoomImageProcessor.processAndSaveMoon(
                            context = getApplication(),
                            jpegFrames = frames,
                            cropRegion = snapshot.zoomPlan.cropInHardwareFrame,
                            targetZoom = snapshot.zoomPlan.targetZoom,
                            sharpenPreference = snapshot.sharpenStrength,
                            lunarSnapshot = freshLunar,
                            fallbackDetection = snapshot.moonDetection,
                            useAstroFusion = snapshot.moonDetailMode == MoonDetailMode.ASTRO_FUSION,
                            saveOriginalWide = snapshot.saveOriginalWide,
                            isFrontCamera = false
                        )
                    } else {
                        ZoomImageProcessor.processAndSave(
                            context = getApplication(),
                            jpegFrames = frames,
                            cropRegion = snapshot.zoomPlan.cropInHardwareFrame,
                            targetZoom = snapshot.zoomPlan.targetZoom,
                            digitalMultiplier = snapshot.zoomPlan.digitalMultiplier,
                            sharpenPreference = snapshot.sharpenStrength,
                            saveOriginalWide = snapshot.saveOriginalWide,
                            isFrontCamera = snapshot.lensFacing == CameraSelector.LENS_FACING_FRONT,
                            photoStyle = snapshot.photoStyle
                        )
                    }
                }

                val label = HybridZoomEngine.formatZoomLabel(snapshot.zoomPlan.targetZoom)
                val toast = when {
                    isMoonCapture && snapshot.moonDetailMode == MoonDetailMode.ASTRO_FUSION ->
                        "Saved $label Moon • 5-Frame Astro Detail"
                    isMoonCapture ->
                        "Saved $label Moon • 5-Frame Real Stack"
                    useBurst ->
                        "Saved $label • 3-Frame SR (${snapshot.photoStyle.badge})"
                    else ->
                        "Saved $label • ${snapshot.photoStyle.label}"
                }
                showToast(toast)
                refreshGallery(selectNewest = saved.uri.toString())
            } catch (e: Exception) {
                showToast("Capture failed: ${e.localizedMessage ?: "error"}")
            } finally {
                _uiState.update { it.copy(isCapturing = false, burstProgress = 0f) }
            }
        }
    }

    fun refreshGallery(selectNewest: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            val items = MediaRepository.loadRecentMedia(getApplication())
            val first = items.firstOrNull()
            val thumb = first?.let { MediaRepository.loadThumbnail(getApplication(), it, 200) }
            _latestThumbnail.value = thumb
            _uiState.update {
                it.copy(
                    recentMedia = items,
                    lastCapturedItem = first,
                    selectedGalleryIndex = if (selectNewest != null) 0 else it.selectedGalleryIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
                )
            }
        }
    }

    fun deleteGalleryItem(item: GalleryItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = MediaRepository.deleteMedia(getApplication(), item.uri)
            if (ok) {
                val items = MediaRepository.loadRecentMedia(getApplication())
                val thumb = items.firstOrNull()?.let { MediaRepository.loadThumbnail(getApplication(), it, 200) }
                _latestThumbnail.value = thumb
                _uiState.update {
                    it.copy(
                        recentMedia = items,
                        lastCapturedItem = items.firstOrNull(),
                        selectedGalleryIndex = it.selectedGalleryIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
                        showGalleryViewer = items.isNotEmpty() && it.showGalleryViewer
                    )
                }
                showToast("Deleted")
            }
        }
    }

    fun setSettingsSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showSettingsSheet = visible) }
    }

    fun setGalleryViewerVisible(visible: Boolean, initialIndex: Int = 0) {
        _uiState.update {
            it.copy(
                showGalleryViewer = visible,
                selectedGalleryIndex = initialIndex.coerceIn(0, (it.recentMedia.size - 1).coerceAtLeast(0))
            )
        }
    }

    fun setSelectedGalleryIndex(index: Int) {
        _uiState.update {
            it.copy(selectedGalleryIndex = index.coerceIn(0, (it.recentMedia.size - 1).coerceAtLeast(0)))
        }
    }

    fun updateSettings(
        showZoomRadar: Boolean? = null,
        showHorizonLevel: Boolean? = null,
        hapticsEnabled: Boolean? = null,
        saveOriginalWide: Boolean? = null,
        sharpenStrength: Float? = null,
        autoMoonDetect: Boolean? = null,
        autoMoonEv: Boolean? = null,
        moonDetailMode: MoonDetailMode? = null,
        cinematic24Fps: Boolean? = null,
        cinematicLetterbox: Boolean? = null
    ) {
        _uiState.update {
            it.copy(
                showZoomRadar = showZoomRadar ?: it.showZoomRadar,
                showHorizonLevel = showHorizonLevel ?: it.showHorizonLevel,
                hapticsEnabled = hapticsEnabled ?: it.hapticsEnabled,
                saveOriginalWide = saveOriginalWide ?: it.saveOriginalWide,
                sharpenStrength = sharpenStrength ?: it.sharpenStrength,
                autoMoonDetect = autoMoonDetect ?: it.autoMoonDetect,
                autoMoonEv = autoMoonEv ?: it.autoMoonEv,
                moonDetailMode = moonDetailMode ?: it.moonDetailMode,
                cinematic24Fps = cinematic24Fps ?: it.cinematic24Fps,
                cinematicLetterbox = cinematicLetterbox ?: it.cinematicLetterbox
            )
        }
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(statusToast = message) }
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            delay(2200L)
            _uiState.update { if (it.statusToast == message) it.copy(statusToast = null) else it }
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopSensors()
        controller.release()
    }
}
