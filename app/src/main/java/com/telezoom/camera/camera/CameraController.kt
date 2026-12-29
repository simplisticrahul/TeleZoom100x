package com.telezoom.camera.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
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
    val maxExposureIndex: Int
)

/**
 * Encapsulates CameraX lifecycle binding, hardware zoom control, tap-to-focus,
 * flash/torch, exposure compensation, JPEG burst capture, and VideoCapture recording.
 */
class CameraController(private val context: Context) {

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var previewView: PreviewView? = null

    private val captureExecutor = Executors.newSingleThreadExecutor()

    suspend fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        lensFacing: Int,
        flashOption: FlashOption,
        includeVideoUseCase: Boolean
    ): CameraHardwareInfo {
        this.previewView = previewView
        val provider = withContext(Dispatchers.Main) {
            obtainProvider()
        }
        cameraProvider = provider

        val selector = resolveSelector(provider, lensFacing)
        val rotation = previewView.display?.rotation ?: Surface.ROTATION_0

        val photoResolution = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()

        val previewUseCase = Preview.Builder()
            .setTargetRotation(rotation)
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }

        val imageCaptureUseCase = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(photoResolution)
            .setTargetRotation(rotation)
            .setFlashMode(mapFlashMode(flashOption))
            .build()

        val videoUseCase = if (includeVideoUseCase) {
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.fromOrderedList(
                        listOf(Quality.FHD, Quality.HD, Quality.SD)
                    )
                )
                .build()
            VideoCapture.withOutput(recorder)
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
                    // Some legacy devices cannot bind Preview + ImageCapture + VideoCapture together.
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        previewUseCase,
                        imageCaptureUseCase
                    )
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

        val zoomState = boundCamera.cameraInfo.zoomState.value
        val evRange = boundCamera.cameraInfo.exposureState.exposureCompensationRange
        return CameraHardwareInfo(
            minZoom = (zoomState?.minZoomRatio ?: 1f).coerceAtLeast(0.5f),
            maxZoom = (zoomState?.maxZoomRatio ?: 1f).coerceAtLeast(1f),
            hasFlash = boundCamera.cameraInfo.hasFlashUnit(),
            minExposureIndex = evRange.lower,
            maxExposureIndex = evRange.upper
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
        onDurationSec: (Long) -> Unit,
        onFinalized: (Result<String>) -> Unit
    ): Boolean {
        val vc = videoCapture ?: return false
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "TZ_VID_$timestamp.mp4"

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
