package com.telezoom.camera.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.telezoom.camera.moon.LunarSnapshot
import com.telezoom.camera.moon.LunarSurfaceRenderer
import com.telezoom.camera.moon.LunarTextureLoader
import com.telezoom.camera.moon.MoonDetection
import com.telezoom.camera.moon.MoonDetector
import com.telezoom.camera.moon.MoonEnhancer
import com.telezoom.camera.zoom.CropRegion
import com.telezoom.camera.zoom.HybridZoomEngine
import com.telezoom.camera.zoom.ImageEnhancer
import java.io.ByteArrayInputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes JPEG sensor captures with EXIF orientation applied, performs high-quality
 * digital cropping + progressive stepwise upscaling + optional burst averaging & sharpening
 * for zoom ratios above hardware max (up to 100x), and persists cleanly to MediaStore.
 */
object ZoomImageProcessor {

    const val ALBUM_NAME = "TeleZoom100x"

    data class ProcessedPhotoResult(
        val uri: Uri,
        val displayName: String,
        val width: Int,
        val height: Int,
        val sizeBytes: Long
    )

    fun processAndSave(
        context: Context,
        jpegFrames: List<ByteArray>,
        cropRegion: CropRegion,
        targetZoom: Float,
        digitalMultiplier: Float,
        sharpenPreference: Float,
        saveOriginalWide: Boolean,
        isFrontCamera: Boolean = false,
        photoStyle: PhotoStyle = PhotoStyle.NATURAL
    ): ProcessedPhotoResult {
        require(jpegFrames.isNotEmpty()) { "No JPEG frames captured" }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val zoomTag = HybridZoomEngine.formatZoomLabel(targetZoom, compact = true)
            .replace("×", "x")
            .replace(".", "_")

        // Optionally preserve the uncropped hardware-zoom frame alongside extreme digital shots.
        if (saveOriginalWide && digitalMultiplier > 1.05f) {
            saveRawJpeg(
                context = context,
                jpegBytes = jpegFrames.first(),
                displayName = "TZ_${timestamp}_BASE.jpg",
                description = "TeleZoom base reference frame"
            )
        }

        // Fast path: raw untouched JPEG only when PhotoStyle is OFF and single optical shot.
        if (digitalMultiplier <= 1.005f && jpegFrames.size == 1 && photoStyle == PhotoStyle.OFF) {
            val bytes = jpegFrames.first()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val name = "TZ_${timestamp}_${zoomTag}.jpg"
            val uri = saveRawJpeg(
                context = context,
                jpegBytes = bytes,
                displayName = name,
                description = "TeleZoom ${HybridZoomEngine.formatZoomLabel(targetZoom)}"
            )
            return ProcessedPhotoResult(
                uri = uri,
                displayName = name,
                width = bounds.outWidth.coerceAtLeast(0),
                height = bounds.outHeight.coerceAtLeast(0),
                sizeBytes = bytes.size.toLong()
            )
        }

        // Decode, orient, and crop each frame down to the active region before enhancement.
        val croppedBitmaps = mutableListOf<Bitmap>()
        try {
            var targetCropW = 0
            var targetCropH = 0

            for (bytes in jpegFrames) {
                val oriented = decodeOrientedBitmap(bytes, mirrorHorizontal = isFrontCamera) ?: continue
                val cropped = cropNormalized(oriented, cropRegion)
                if (cropped !== oriented) oriented.recycle()

                if (targetCropW == 0) {
                    targetCropW = cropped.width
                    targetCropH = cropped.height
                    croppedBitmaps += cropped
                } else {
                    val aligned = if (cropped.width == targetCropW && cropped.height == targetCropH) {
                        cropped
                    } else {
                        val resized = Bitmap.createScaledBitmap(cropped, targetCropW, targetCropH, true)
                        cropped.recycle()
                        resized
                    }
                    croppedBitmaps += aligned
                }
            }

            if (croppedBitmaps.isEmpty()) {
                throw IOException("Failed to decode captured JPEG data")
            }

            val baseBitmap = if (croppedBitmaps.size > 1) {
                blendBitmaps(croppedBitmaps)
            } else {
                croppedBitmaps.first()
            }

            // Preserve high resolution for optical shots while keeping digital/burst crops OOM-safe.
            val maxEdge = if (digitalMultiplier <= 1.05f) 3200 else 2560
            val (outW, outH) = ImageEnhancer.computeOutputDimensions(
                cropWidth = baseBitmap.width,
                cropHeight = baseBitmap.height,
                minLongEdge = 1440,
                maxLongEdge = maxEdge
            )
            val upscaled = stepwiseScale(baseBitmap, outW, outH)
            if (upscaled !== baseBitmap && !croppedBitmaps.contains(baseBitmap)) {
                baseBitmap.recycle()
            }

            // Extra unsharp mask only for digitally zoomed crops (above hardware max).
            val sharpenAmount = ImageEnhancer.recommendedSharpenAmount(
                digitalMultiplier = digitalMultiplier,
                userPreference = sharpenPreference
            )
            val sharpened = if (sharpenAmount > 0.02f) {
                val s = sharpenBitmap(upscaled, sharpenAmount)
                if (upscaled !== baseBitmap) upscaled.recycle()
                s
            } else {
                upscaled
            }

            // Apply natural computational finishing (shadow lift, highlight roll-off, chroma denoise, vibrance).
            val finalBitmap = if (photoStyle != PhotoStyle.OFF) {
                val w = sharpened.width
                val h = sharpened.height
                val px = IntArray(w * h)
                sharpened.getPixels(px, 0, w, 0, 0, w, h)
                val finished = PhotoQualityEnhancer.enhancePhotoPixels(px, w, h, photoStyle)
                val outBmp = Bitmap.createBitmap(finished, w, h, Bitmap.Config.ARGB_8888)
                if (!croppedBitmaps.contains(sharpened)) sharpened.recycle()
                outBmp
            } else {
                sharpened
            }

            val name = "TZ_${timestamp}_${zoomTag}.jpg"
            val result = try {
                saveBitmapJpeg(
                    context = context,
                    bitmap = finalBitmap,
                    displayName = name,
                    quality = 96,
                    description = "TeleZoom ${HybridZoomEngine.formatZoomLabel(targetZoom)} • ${photoStyle.label}"
                )
            } finally {
                if (!croppedBitmaps.contains(finalBitmap)) {
                    finalBitmap.recycle()
                }
            }
            return result
        } finally {
            for (bmp in croppedBitmaps) {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    /**
     * Specialized lunar capture pipeline:
     * aligns up to 5 burst frames by lunar centroid, crushes sky haze, boosts mid-tone
     * crater clarity strictly inside the disc, and (when [useAstroFusion] is enabled)
     * fuses location- and time-accurate selenographic lunar relief onto the detected orb.
     */
    fun processAndSaveMoon(
        context: Context,
        jpegFrames: List<ByteArray>,
        cropRegion: CropRegion,
        targetZoom: Float,
        sharpenPreference: Float,
        lunarSnapshot: LunarSnapshot?,
        fallbackDetection: MoonDetection,
        useAstroFusion: Boolean,
        saveOriginalWide: Boolean,
        isFrontCamera: Boolean = false
    ): ProcessedPhotoResult {
        require(jpegFrames.isNotEmpty()) { "No JPEG frames captured" }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val zoomTag = HybridZoomEngine.formatZoomLabel(targetZoom, compact = true)
            .replace("×", "x")
            .replace(".", "_")

        if (saveOriginalWide) {
            saveRawJpeg(
                context = context,
                jpegBytes = jpegFrames.first(),
                displayName = "TZ_MOON_${timestamp}_BASE.jpg",
                description = "TeleZoom moon uncropped reference frame"
            )
        }

        val croppedBitmaps = mutableListOf<Bitmap>()
        try {
            var baseW = 0
            var baseH = 0
            for (bytes in jpegFrames) {
                val oriented = decodeOrientedBitmap(bytes, mirrorHorizontal = isFrontCamera) ?: continue
                val cropped = cropNormalized(oriented, cropRegion)
                if (cropped !== oriented) oriented.recycle()

                if (baseW == 0) {
                    val (capW, capH) = ImageEnhancer.computeOutputDimensions(
                        cropWidth = cropped.width,
                        cropHeight = cropped.height,
                        minLongEdge = 1024,
                        maxLongEdge = 1440
                    )
                    val scaled = stepwiseScale(cropped, capW, capH)
                    if (scaled !== cropped) cropped.recycle()
                    baseW = scaled.width
                    baseH = scaled.height
                    croppedBitmaps += scaled
                } else {
                    val aligned = if (cropped.width == baseW && cropped.height == baseH) {
                        cropped
                    } else {
                        val resized = Bitmap.createScaledBitmap(cropped, baseW, baseH, true)
                        cropped.recycle()
                        resized
                    }
                    croppedBitmaps += aligned
                }
            }

            if (croppedBitmaps.isEmpty()) {
                throw IOException("Failed to decode captured moon frames")
            }

            val count = baseW * baseH
            val frameArrays = croppedBitmaps.map { bmp ->
                IntArray(count).also { bmp.getPixels(it, 0, baseW, 0, 0, baseW, baseH) }
            }

            val stacked = MoonEnhancer.alignAndStackMoonFrames(frameArrays, baseW, baseH)

            // Refine detection on the stacked image so enhancement locks tightly onto the real moon orb.
            val refined = MoonDetector.detect(
                pixels = stacked,
                width = baseW,
                height = baseH,
                ephemerisAngleErrorDeg = if (fallbackDetection.isEphemerisAligned) 5.0 else null,
                moonAboveHorizon = lunarSnapshot?.isAboveHorizon,
                totalZoom = targetZoom
            )
            val activeDetection = if (refined.detected || refined.confidence >= 0.38f) {
                refined
            } else {
                fallbackDetection
            }

            val realEnhanced = MoonEnhancer.enhanceRealMoonPixels(
                src = stacked,
                width = baseW,
                height = baseH,
                detection = activeDetection,
                sharpenStrength = (sharpenPreference * 1.2f).coerceIn(0.35f, 1.25f)
            )

            val shouldFuse = useAstroFusion && lunarSnapshot != null && (activeDetection.detected || fallbackDetection.detected)
            val finalPixels = if (shouldFuse) {
                val discSize = (min(baseW, baseH) * activeDetection.radiusNorm / 0.47f)
                    .roundToInt()
                    .coerceIn(224, 960)
                val textures = LunarTextureLoader.getTextures(context)
                val astroDisc = LunarSurfaceRenderer.renderLunarDisc(
                    snapshot = lunarSnapshot!!,
                    sizePx = discSize,
                    includeEarthshine = true,
                    textures = textures
                )
                MoonEnhancer.fuseWithAstroDetail(
                    realEnhanced = realEnhanced,
                    width = baseW,
                    height = baseH,
                    detection = activeDetection,
                    lunarDisc = astroDisc,
                    discSizePx = discSize,
                    blendWeight = 0.86f
                )
            } else {
                realEnhanced
            }

            val modeTag = if (shouldFuse) "ASTRO" else "REAL"
            val name = "TZ_MOON_${timestamp}_${zoomTag}_$modeTag.jpg"
            val desc = buildString {
                append("TeleZoom ${HybridZoomEngine.formatZoomLabel(targetZoom)} Moon • $modeTag")
                if (lunarSnapshot != null) {
                    append(" • ${lunarSnapshot.phaseName} ${lunarSnapshot.illuminationPercent}%")
                    append(String.format(Locale.US, " • Alt %.0f° Az %.0f°", lunarSnapshot.altitudeDeg, lunarSnapshot.azimuthDeg))
                    append(String.format(Locale.US, " • %.2f, %.2f", lunarSnapshot.latitudeDeg, lunarSnapshot.longitudeDeg))
                }
            }

            val outBitmap = Bitmap.createBitmap(finalPixels, baseW, baseH, Bitmap.Config.ARGB_8888)
            return try {
                saveBitmapJpeg(
                    context = context,
                    bitmap = outBitmap,
                    displayName = name,
                    quality = 95,
                    description = desc
                )
            } finally {
                outBitmap.recycle()
            }
        } finally {
            for (bmp in croppedBitmaps) {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun decodeOrientedBitmap(bytes: ByteArray, mirrorHorizontal: Boolean): Bitmap? {
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
        }
        if (mirrorHorizontal) {
            matrix.postScale(-1f, 1f)
        }
        if (matrix.isIdentity) return decoded

        val transformed = Bitmap.createBitmap(
            decoded,
            0,
            0,
            decoded.width,
            decoded.height,
            matrix,
            true
        )
        if (transformed !== decoded) decoded.recycle()
        return transformed
    }

    private fun cropNormalized(src: Bitmap, region: CropRegion): Bitmap {
        val left = (region.left * src.width).roundToInt().coerceIn(0, max(0, src.width - 16))
        val top = (region.top * src.height).roundToInt().coerceIn(0, max(0, src.height - 16))
        val width = (region.width * src.width).roundToInt().coerceIn(16, src.width - left)
        val height = (region.height * src.height).roundToInt().coerceIn(16, src.height - top)
        if (left == 0 && top == 0 && width == src.width && height == src.height) {
            return src
        }
        return Bitmap.createBitmap(src, left, top, width, height)
    }

    /**
     * Progressively scales a bitmap in <= 2x steps per pass to reduce single-pass bilinear aliasing.
     */
    private fun stepwiseScale(src: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
        if (src.width == targetWidth && src.height == targetHeight) return src
        var current = src
        var w = src.width
        var h = src.height

        while (w < targetWidth || h < targetHeight) {
            val nextW = min(targetWidth, ceil(w * 2.0).toInt())
            val nextH = min(targetHeight, ceil(h * 2.0).toInt())
            val stepped = Bitmap.createScaledBitmap(current, nextW, nextH, true)
            if (current !== src) current.recycle()
            current = stepped
            w = nextW
            h = nextH
        }
        if (w > targetWidth || h > targetHeight) {
            val finalScaled = Bitmap.createScaledBitmap(current, targetWidth, targetHeight, true)
            if (current !== src) current.recycle()
            current = finalScaled
        }
        return current
    }

    private fun blendBitmaps(bitmaps: List<Bitmap>): Bitmap {
        val w = bitmaps.first().width
        val h = bitmaps.first().height
        val count = w * h
        // Guard very large pixel counts just in case hardware crop is huge.
        if (count > 8_000_000) return bitmaps.first()
        val arrays = bitmaps.map { bmp ->
            IntArray(count).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        }
        val blended = ImageEnhancer.blendBurstFrames(arrays, w, h)
        return Bitmap.createBitmap(blended, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun sharpenBitmap(src: Bitmap, amount: Float): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val sharpened = ImageEnhancer.applyUnsharpMask(pixels, w, h, amount, threshold = 6)
        return Bitmap.createBitmap(sharpened, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun createImageValues(displayName: String, description: String): ContentValues {
        return ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.DESCRIPTION, description)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/$ALBUM_NAME"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
    }

    private fun saveRawJpeg(
        context: Context,
        jpegBytes: ByteArray,
        displayName: String,
        description: String
    ): Uri {
        val resolver = context.contentResolver
        val values = createImageValues(displayName, description)
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create MediaStore entry")

        try {
            resolver.openOutputStream(uri)?.use { stream ->
                stream.write(jpegBytes)
            } ?: throw IOException("Could not open MediaStore output stream")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun saveBitmapJpeg(
        context: Context,
        bitmap: Bitmap,
        displayName: String,
        quality: Int,
        description: String
    ): ProcessedPhotoResult {
        val resolver = context.contentResolver
        val values = createImageValues(displayName, description)
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create MediaStore entry")

        try {
            var written = 0L
            resolver.openOutputStream(uri)?.use { stream ->
                val counting = CountingOutputStream(stream)
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, counting)) {
                    throw IOException("JPEG compression failed")
                }
                written = counting.bytesWritten
            } ?: throw IOException("Could not open MediaStore output stream")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            return ProcessedPhotoResult(
                uri = uri,
                displayName = displayName,
                width = bitmap.width,
                height = bitmap.height,
                sizeBytes = written
            )
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private class CountingOutputStream(private val delegate: java.io.OutputStream) :
        java.io.OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }
}
