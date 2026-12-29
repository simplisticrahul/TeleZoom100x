package com.telezoom.camera.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.view.PreviewView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.telezoom.camera.camera.CameraController
import com.telezoom.camera.camera.MediaRepository
import com.telezoom.camera.camera.MotionStabilizer
import com.telezoom.camera.camera.ZoomImageProcessor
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

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val controller = CameraController(application)
    private val stabilizer = MotionStabilizer(application)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val _latestThumbnail = MutableStateFlow<Bitmap?>(null)
    val latestThumbnail: StateFlow<Bitmap?> = _latestThumbnail.asStateFlow()

    private val _radarSnapshot = MutableStateFlow<Bitmap?>(null)
    val radarSnapshot: StateFlow<Bitmap?> = _radarSnapshot.asStateFlow()

    private val _gyroOffset = MutableStateFlow(0f to 0f)
    val gyroOffset: StateFlow<Pair<Float, Float>> = _gyroOffset.asStateFlow()

    private var countdownJob: Job? = null
    private var toastJob: Job? = null
    private var focusClearJob: Job? = null
    private var lastRadarCaptureMs = 0L

    fun onPermissionsUpdated(cameraGranted: Boolean, audioGranted: Boolean) {
        _uiState.update {
            it.copy(
                hasCameraPermission = cameraGranted,
                hasAudioPermission = audioGranted
            )
        }
        if (cameraGranted) refreshGallery()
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
    }

    fun stopSensors() {
        stabilizer.stop()
        _gyroOffset.value = 0f to 0f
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
                    includeVideoUseCase = true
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

    fun setZoom(targetZoom: Float, previewView: PreviewView? = null) {
        val state = _uiState.value
        if (previewView != null && state.zoomPlan.digitalMultiplier <= 1.05f && targetZoom > state.hwMaxZoom) {
            captureRadarSnapshot(previewView, force = true)
        }
        val plan = HybridZoomEngine.computePlan(
            targetZoom = targetZoom,
            hwMinZoom = state.hwMinZoom,
            hwMaxZoom = state.hwMaxZoom,
            panX = state.zoomPlan.panX,
            panY = state.zoomPlan.panY
        )
        controller.setHardwareZoomRatio(plan.hardwareZoomRatio)
        _uiState.update { it.copy(zoomPlan = plan) }
        if (previewView != null && plan.digitalMultiplier <= 1.05f && plan.targetZoom >= 10f) {
            captureRadarSnapshot(previewView, force = false)
        }
    }

    fun applyPinchZoom(gestureScale: Float, previewView: PreviewView? = null): Float? {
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

    fun resetPan() {
        val state = _uiState.value
        val plan = HybridZoomEngine.computePlan(
            targetZoom = state.zoomPlan.targetZoom,
            hwMinZoom = state.hwMinZoom,
            hwMaxZoom = state.hwMaxZoom,
            panX = 0f,
            panY = 0f
        )
        _uiState.update { it.copy(zoomPlan = plan) }
    }

    fun captureRadarSnapshot(previewView: PreviewView, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRadarCaptureMs < 700L) return
        lastRadarCaptureMs = now
        val bmp = try {
            previewView.bitmap
        } catch (_: Exception) {
            null
        } ?: return
        val maxSide = 260
        val scale = (maxSide.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1)).coerceAtMost(1f)
        val small = if (scale < 0.95f) {
            Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true
            ).also { bmp.recycle() }
        } else {
            bmp
        }
        _radarSnapshot.value = small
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
        val state = _uiState.value
        val clamped = index.coerceIn(state.minExposureIndex, state.maxExposureIndex)
        controller.setExposureIndex(clamped)
        _uiState.update { it.copy(exposureIndex = clamped) }
    }

    fun toggleZoomLock() {
        val next = !_uiState.value.zoomLockEnabled
        _uiState.update { it.copy(zoomLockEnabled = next) }
        if (!next) _gyroOffset.value = 0f to 0f
        showToast(if (next) "Zoom Lock ON • Damped framing" else "Zoom Lock OFF")
    }

    fun setCaptureMode(mode: CaptureMode) {
        if (_uiState.value.isRecording || _uiState.value.isCapturing) return
        _uiState.update { it.copy(captureMode = mode) }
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
                zoomPlan = HybridZoomEngine.computePlan(1f, 1f, 1f)
            )
        }
        bindCamera(lifecycleOwner, previewView)
    }

    fun onShutterPressed() {
        val state = _uiState.value
        if (!state.isCameraReady) return
        if (state.captureMode == CaptureMode.VIDEO) {
            if (state.isRecording) {
                controller.stopVideoRecording()
            } else {
                startVideo()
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

    private fun startVideo() {
        val audioEnabled = _uiState.value.hasAudioPermission
        val started = controller.startVideoRecording(
            enableAudio = audioEnabled,
            onDurationSec = { sec ->
                _uiState.update { it.copy(recordingDurationSec = sec) }
            },
            onFinalized = { result ->
                _uiState.update { it.copy(isRecording = false, recordingDurationSec = 0L) }
                result.onSuccess {
                    showToast("Video saved to TeleZoom100x")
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
        val useBurst = snapshot.enhanceMode == EnhanceMode.SUPER_RES &&
            snapshot.zoomPlan.digitalMultiplier > 1.15f &&
            snapshot.flashOption != FlashOption.ON
        val frameCount = if (useBurst) 3 else 1

        _uiState.update { it.copy(isCapturing = true, burstProgress = 0.08f) }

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
                    ZoomImageProcessor.processAndSave(
                        context = getApplication(),
                        jpegFrames = frames,
                        cropRegion = snapshot.zoomPlan.cropInHardwareFrame,
                        targetZoom = snapshot.zoomPlan.targetZoom,
                        digitalMultiplier = snapshot.zoomPlan.digitalMultiplier,
                        sharpenPreference = snapshot.sharpenStrength,
                        saveOriginalWide = snapshot.saveOriginalWide,
                        isFrontCamera = snapshot.lensFacing == CameraSelector.LENS_FACING_FRONT
                    )
                }

                val label = HybridZoomEngine.formatZoomLabel(snapshot.zoomPlan.targetZoom)
                val suffix = if (useBurst) " • 3-Frame SR" else ""
                showToast("Saved $label photo$suffix")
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
        sharpenStrength: Float? = null
    ) {
        _uiState.update {
            it.copy(
                showZoomRadar = showZoomRadar ?: it.showZoomRadar,
                showHorizonLevel = showHorizonLevel ?: it.showHorizonLevel,
                hapticsEnabled = hapticsEnabled ?: it.hapticsEnabled,
                saveOriginalWide = saveOriginalWide ?: it.saveOriginalWide,
                sharpenStrength = sharpenStrength ?: it.sharpenStrength
            )
        }
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(statusToast = message) }
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            delay(2000L)
            _uiState.update { if (it.statusToast == message) it.copy(statusToast = null) else it }
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopSensors()
        controller.release()
    }
}
