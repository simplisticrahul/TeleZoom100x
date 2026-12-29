package com.telezoom.camera.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Range
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.telezoom.camera.ui.FlashOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CameraHardwareInfo(
    val minZoom: Float,
    val maxZoom: Float,
    val hasFlash: Boolean,
    val minExposureIndex: Int,
    val maxExposureIndex: Int,
    val supportsOis: Boolean,
    val supportsEis: Boolean,
    val supportsPreviewStabilization: Boolean,
    val supports24Fps: Boolean,
    val supports4kVideo: Boolean
)

/**
 * Encapsulates CameraX lifecycle binding, Camera2Interop hardware OIS/EIS stabilization,
 * high-quality ISP image tuning, cinematic 4K/24fps video recording, hardware zoom control,
 * tap-to-focus, flash/torch, exposure compensation, and JPEG burst capture.
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraController(private val context: Context) {

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var previewView: PreviewView? = null
    private var lastHardwareInfo: CameraHardwareInfo? = null

    private val captureExecutor = Executors.newSingleThreadExecutor()

    suspend fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        lensFacing: Int,
        flashOption: FlashOption,
        includeVideoUseCase: Boolean,
        oisEnabled: Boolean = true,
        eisEnabled: Boolean = true,
        cinematicMode: Boolean = false,
        cinematic24Fps: Boolean = true
    ): CameraHardwareInfo {
        this.previewView = previewView
        val provider = withContext(Dispatchers.Main) {
            obtainProvider()
        }
        cameraProvider = provider

        val selector = resolveSelector(provider, lensFacing)
        val rotation = previewView.display?.rotation ?: Surface.ROTATION_0

        // Inspect real lens capabilities before building stabilized use cases.
        val probedCaps = probeCapabilities(provider, selector)

        val photoResolution = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()

        val previewBuilder = Preview.Builder()
            .setTargetRotation(rotation)
        if (eisEnabled && probedCaps.supportsPreviewStab) {
            previewBuilder.setPreviewStabilizationEnabled(true)
        }
        applyIspQualityInterops(
            extender = Camera2Interop.Extender(previewBuilder),
            enableOis = oisEnabled && probedCaps.supportsOis,
            enableEis = eisEnabled && probedCaps.supportsEis,
            usePreviewStab = eisEnabled && probedCaps.supportsPreviewStab,
            targetFps = if (cinematicMode && cinematic24Fps) probedCaps.preferred24FpsRange else null
        )
        val previewUseCase = previewBuilder.build().also {
            it.surfaceProvider = previewView.surfaceProvider
        }

        val imageBuilder = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(photoResolution)
            .setTargetRotation(rotation)
            .setFlashMode(mapFlashMode(flashOption))
        applyPhotoIspInterops(
            extender = Camera2Interop.Extender(imageBuilder),
            enableOis = oisEnabled && probedCaps.supportsOis
        )
        val imageCaptureUseCase = imageBuilder.build()

        val videoUseCase = if (includeVideoUseCase) {
            val qualityList = if (cinematicMode) {
                listOf(Quality.UHD, Quality.FHD, Quality.HD, Quality.SD)
            } else {
                listOf(Quality.FHD, Quality.HD, Quality.SD)
            }
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.fromOrderedList(qualityList))
                .build()
            val vcBuilder = VideoCapture.Builder(recorder)
                .setTargetRotation(rotation)
            if (eisEnabled && probedCaps.supportsEis) {
                vcBuilder.setVideoStabilizationEnabled(true)
            }
            applyIspQualityInterops(
                extender = Camera2Interop.Extender(vcBuilder),
                enableOis = oisEnabled && probedCaps.supportsOis,
                enableEis = eisEnabled && probedCaps.supportsEis,
                usePreviewStab = false,
                targetFps = if (cinematicMode && cinematic24Fps) probedCaps.preferred24FpsRange else null
            )
            vcBuilder.build()
        } else {
            null
        }

        val boundCamera = withContext(Dispatchers.Main) {
            provider.unbindAll()
            if (videoUseCase != null) {
                try {
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        previewUseCase,
                        imageCaptureUseCase,
                        videoUseCase
                    )
                } catch (_: Exception) {
                    // Fallback without Preview/Video stabilization or 4K if device stream combo rejects it.
                    provider.unbindAll()
                    val safePreview = Preview.Builder()
                        .setTargetRotation(rotation)
                        .build()
                        .also { it.surfaceProvider = previewView.surfaceProvider }
                    val safeRecorder = Recorder.Builder()
                        .setQualitySelector(
                            QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD, Quality.SD))
                        )
                        .build()
                    val safeVideo = VideoCapture.withOutput(safeRecorder)
                    try {
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            selector,
                            safePreview,
                            imageCaptureUseCase,
                            safeVideo
                        )
                    } catch (_: Exception) {
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            selector,
                            safePreview,
                            imageCaptureUseCase
                        )
                    }
                }
            } else {
                provider.bindToLifecycle(
                    lifecycleOwner,
                    selector,
                    previewUseCase,
                    imageCaptureUseCase
                )
            }
        }

        preview = previewUseCase
        imageCapture = imageCaptureUseCase
        videoCapture = videoUseCase
        camera = boundCamera

        applyFlash(flashOption)
        applyLiveStabilization(
            oisEnabled = oisEnabled,
            eisEnabled = eisEnabled,
            cinematicFpsRange = if (cinematicMode && cinematic24Fps) probedCaps.preferred24FpsRange else null
        )

        val zoomState = boundCamera.cameraInfo.zoomState.value
        val evRange = boundCamera.cameraInfo.exposureState.exposureCompensationRange
        val supports4k = runCatching {
            Recorder.getVideoCapabilities(boundCamera.cameraInfo)
                .getSupportedQualities(androidx.camera.core.DynamicRange.SDR)
                .contains(Quality.UHD)
        }.getOrDefault(false)

        val info = CameraHardwareInfo(
            minZoom = (zoomState?.minZoomRatio ?: 1f).coerceAtLeast(0.5f),
            maxZoom = (zoomState?.maxZoomRatio ?: 1f).coerceAtLeast(1f),
            hasFlash = boundCamera.cameraInfo.hasFlashUnit(),
            minExposureIndex = evRange.lower,
            maxExposureIndex = evRange.upper,
            supportsOis = probedCaps.supportsOis,
            supportsEis = probedCaps.supportsEis,
            supportsPreviewStabilization = probedCaps.supportsPreviewStab,
            supports24Fps = probedCaps.preferred24FpsRange != null,
            supports4kVideo = supports4k
        )
        lastHardwareInfo = info
        return info
    }

    /**
     * Dynamically toggles hardware OIS & EIS modes on the active Camera2 repeating request
     * without interrupting the preview stream.
     */
    fun applyLiveStabilization(
        oisEnabled: Boolean,
        eisEnabled: Boolean,
        cinematicFpsRange: Range<Int>? = null
    ) {
        val cam = camera ?: return
        val caps = lastHardwareInfo
        val c2Info = runCatching { Camera2CameraInfo.from(cam.cameraInfo) }.getOrNull() ?: return
        val availOis = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        val availEis = c2Info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)

        val supportsOis = caps?.supportsOis
            ?: (availOis?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true)
        val supportsEis = caps?.supportsEis
            ?: (availEis?.any { it != CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF } == true)
        val supportsPreviewStab = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            availEis?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION) == true

        val optionsBuilder = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(
                CaptureRequest.NOISE_REDUCTION_MODE,
                CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
            )
            .setCaptureRequestOption(
                CaptureRequest.EDGE_MODE,
                CameraMetadata.EDGE_MODE_HIGH_QUALITY
            )
            .setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY
            )
            .setCaptureRequestOption(
                CaptureRequest.TONEMAP_MODE,
                CameraMetadata.TONEMAP_MODE_HIGH_QUALITY
            )

        if (supportsOis) {
            optionsBuilder.setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (oisEnabled) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
                else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF
            )
        }
        if (supportsEis) {
            val mode = when {
                !eisEnabled -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                supportsPreviewStab -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                else -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            }
            optionsBuilder.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, mode)
        }
        if (cinematicFpsRange != null) {
            optionsBuilder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, cinematicFpsRange)
        }

        runCatching {
            Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(optionsBuilder.build())
        }
    }

    private data class ProbedCaps(
        val supportsOis: Boolean,
        val supportsEis: Boolean,
        val supportsPreviewStab: Boolean,
        val preferred24FpsRange: Range<Int>?
    )

    private fun probeCapabilities(provider: ProcessCameraProvider, selector: CameraSelector): ProbedCaps {
        val camInfo = provider.availableCameraInfos.firstOrNull { selector.filter(listOf(it)).isNotEmpty() }
            ?: return ProbedCaps(false, false, false, null)
        val c2Info = runCatching { Camera2CameraInfo.from(camInfo) }.getOrNull()
            ?: return ProbedCaps(false, false, false, null)

        val oisModes = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        val eisModes = c2Info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
        val fpsRanges = c2Info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)

        val supportsOis = oisModes?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
        val supportsEis = eisModes?.any { it != CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF } == true
        val supportsPreviewStab = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            eisModes?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION) == true

        val fps24 = fpsRanges?.firstOrNull { it.lower == 24 && it.upper == 24 }
            ?: fpsRanges?.firstOrNull { it.lower <= 24 && it.upper == 30 }

        return ProbedCaps(
            supportsOis = supportsOis,
            supportsEis = supportsEis,
            supportsPreviewStab = supportsPreviewStab,
            preferred24FpsRange = fps24
        )
    }

    private fun <T> applyIspQualityInterops(
        extender: Camera2Interop.Extender<T>,
        enableOis: Boolean,
        enableEis: Boolean,
        usePreviewStab: Boolean,
        targetFps: Range<Int>?
    ) {
        if (enableOis) {
            extender.setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
            )
        }
        if (enableEis) {
            extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (usePreviewStab) CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            )
        }
        if (targetFps != null) {
            extender.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, targetFps)
        }
        extender.setCaptureRequestOption(
            CaptureRequest.NOISE_REDUCTION_MODE,
            CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        )
        extender.setCaptureRequestOption(
            CaptureRequest.EDGE_MODE,
            CameraMetadata.EDGE_MODE_HIGH_QUALITY
        )
        extender.setCaptureRequestOption(
            CaptureRequest.TONEMAP_MODE,
            CameraMetadata.TONEMAP_MODE_HIGH_QUALITY
        )
        extender.setCaptureRequestOption(
            CaptureRequest.COLOR_CORRECTION_MODE,
            CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY
        )
    }

    private fun applyPhotoIspInterops(
        extender: Camera2Interop.Extender<ImageCapture>,
        enableOis: Boolean
    ) {
        if (enableOis) {
            extender.setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
            )
        }
        extender.setCaptureRequestOption(
            CaptureRequest.NOISE_REDUCTION_MODE,
            CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        )
        extender.setCaptureRequestOption(
            CaptureRequest.EDGE_MODE,
            CameraMetadata.EDGE_MODE_HIGH_QUALITY
        )
        extender.setCaptureRequestOption(
            CaptureRequest.COLOR_CORRECTION_MODE,
            CameraMetadata.COLOR_CORRECTION_MODE_HIGH_QUALITY
        )
        extender.setCaptureRequestOption(
            CaptureRequest.TONEMAP_MODE,
            CameraMetadata.TONEMAP_MODE_HIGH_QUALITY
        )
        extender.setCaptureRequestOption(
            CaptureRequest.SHADING_MODE,
            CameraMetadata.SHADING_MODE_HIGH_QUALITY
        )
        extender.setCaptureRequestOption(
            CaptureRequest.HOT_PIXEL_MODE,
            CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY
        )
    }

    fun setHardwareZoomRatio(ratio: Float) {
        val cam = camera ?: return
        val zs = cam.cameraInfo.zoomState.value
        val minZ = zs?.minZoomRatio ?: 1f
        val maxZ = zs?.maxZoomRatio ?: 1f
        cam.cameraControl.setZoomRatio(ratio.coerceIn(minZ, maxZ))
    }

    fun setExposureIndex(index: Int) {
        val cam = camera ?: return
        val range = cam.cameraInfo.exposureState.exposureCompensationRange
        if (cam.cameraInfo.exposureState.isExposureCompensationSupported) {
            cam.cameraControl.setExposureCompensationIndex(index.coerceIn(range.lower, range.upper))
        }
    }

    fun applyFlash(option: FlashOption) {
        val cam = camera
        val cap = imageCapture
        if (cam?.cameraInfo?.hasFlashUnit() == true) {
            cam.cameraControl.enableTorch(option == FlashOption.TORCH)
        }
        cap?.flashMode = mapFlashMode(option)
    }

    fun focusAt(viewX: Float, viewY: Float) {
        val pv = previewView ?: return
        val cam = camera ?: return
        val factory = pv.meteringPointFactory
        val point = factory.createPoint(viewX, viewY)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    suspend fun captureJpegBytes(): ByteArray = suspendCancellableCoroutine { cont ->
        val cap = imageCapture
        if (cap == null) {
            cont.resumeWithException(IllegalStateException("Camera is not ready"))
            return@suspendCancellableCoroutine
        }
        cap.takePicture(
            captureExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        if (cont.isActive) cont.resume(bytes)
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(e)
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    if (cont.isActive) cont.resumeWithException(exception)
                }
            }
        )
    }

    @SuppressLint("MissingPermission")
    fun startVideoRecording(
        enableAudio: Boolean,
        isCinematic: Boolean,
        onDurationSec: (Long) -> Unit,
        onFinalized: (Result<String>) -> Unit
    ): Boolean {
        val vc = videoCapture ?: return false
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val prefix = if (isCinematic) "TZ_CINE" else "TZ_VID"
        val name = "${prefix}_$timestamp.mp4"

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/${ZoomImageProcessor.ALBUM_NAME}"
                )
            }
        }

        val outputOptions = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()

        var pending = vc.output.prepareRecording(context, outputOptions)
        if (enableAudio) {
            pending = pending.withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Status -> {
                    val sec = TimeUnit.NANOSECONDS.toSeconds(event.recordingStats.recordedDurationNanos)
                    onDurationSec(sec)
                }

                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    if (event.hasError()) {
                        onFinalized(
                            Result.failure(
                                event.cause ?: IllegalStateException("Video recording error ${event.error}")
                            )
                        )
                    } else {
                        onFinalized(Result.success(name))
                    }
                }
            }
        }
        return true
    }

    fun stopVideoRecording() {
        activeRecording?.stop()
    }

    fun release() {
        activeRecording?.stop()
        activeRecording = null
        cameraProvider?.unbindAll()
        camera = null
        captureExecutor.shutdown()
    }

    private fun mapFlashMode(option: FlashOption): Int = when (option) {
        FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashOption.ON -> ImageCapture.FLASH_MODE_ON
        FlashOption.OFF, FlashOption.TORCH -> ImageCapture.FLASH_MODE_OFF
    }

    private fun resolveSelector(provider: ProcessCameraProvider, preferredLens: Int): CameraSelector {
        val preferred = CameraSelector.Builder().requireLensFacing(preferredLens).build()
        return if (provider.hasCamera(preferred)) {
            preferred
        } else {
            val fallbackLens = if (preferredLens == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else {
                CameraSelector.LENS_FACING_BACK
            }
            val fallback = CameraSelector.Builder().requireLensFacing(fallbackLens).build()
            if (provider.hasCamera(fallback)) fallback else CameraSelector.DEFAULT_BACK_CAMERA
        }
    }

    private suspend fun obtainProvider(): ProcessCameraProvider =
        suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener(
                {
                    try {
                        cont.resume(future.get())
                    } catch (e: Exception) {
                        cont.resumeWithException(e)
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
        }
}
