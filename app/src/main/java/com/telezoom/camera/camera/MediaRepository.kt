package com.telezoom.camera.camera

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import com.telezoom.camera.ui.GalleryItem

/**
 * Loads recent photos/videos captured into the TeleZoom100x MediaStore albums
 * and decodes thumbnails safely for the camera dock and gallery viewer.
 */
object MediaRepository {

    fun loadRecentMedia(context: Context, limit: Int = 40): List<GalleryItem> {
        val items = mutableListOf<GalleryItem>()
        items += queryCollection(
            context = context,
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            isVideo = false,
            albumSubdir = "${Environment.DIRECTORY_PICTURES}/${ZoomImageProcessor.ALBUM_NAME}",
            limit = limit
        )
        items += queryCollection(
            context = context,
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            isVideo = true,
            albumSubdir = "${Environment.DIRECTORY_MOVIES}/${ZoomImageProcessor.ALBUM_NAME}",
            limit = limit
        )
        return items.sortedByDescending { it.dateAddedSec }.take(limit)
    }

    private fun queryCollection(
        context: Context,
        collection: Uri,
        isVideo: Boolean,
        albumSubdir: String,
        limit: Int
    ): List<GalleryItem> {
        val results = mutableListOf<GalleryItem>()
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.SIZE
        )
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        } else {
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        }
        val selectionArgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf("$albumSubdir%")
        } else {
            arrayOf("TZ_%")
        }
        val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

        try {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val wIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
                val hIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
                val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)

                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idIdx)
                    results += GalleryItem(
                        uri = ContentUris.withAppendedId(collection, id),
                        displayName = cursor.getString(nameIdx) ?: "capture",
                        isVideo = isVideo,
                        dateAddedSec = cursor.getLong(dateIdx),
                        width = cursor.getInt(wIdx),
                        height = cursor.getInt(hIdx),
                        sizeBytes = cursor.getLong(sizeIdx)
                    )
                }
            }
        } catch (_: Exception) {
            // Safely return empty if MediaStore isn't accessible yet.
        }
        return results
    }

    fun loadThumbnail(context: Context, item: GalleryItem, sizePx: Int = 256): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(item.uri, Size(sizePx, sizePx), null)
            } else if (item.isVideo) {
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(context, item.uri)
                    retriever.getFrameAtTime(0)
                }
            } else {
                loadImageForPreview(context, item.uri, maxDim = sizePx)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun loadImageForPreview(context: Context, uri: Uri, maxDim: Int = 1800): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDim * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun deleteMedia(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.delete(uri, null, null) > 0
        } catch (_: Exception) {
            false
        }
    }
}
