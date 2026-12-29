package com.telezoom.camera.moon

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * Thread-safe lazy loader for the bundled public-domain NASA/Goddard/SVS CGI Moon Kit
 * maps (`moon_lro_color.jpg` and `moon_lola_dem.jpg`, 1024x512).
 */
object LunarTextureLoader {

    @Volatile
    private var cached: LunarTextureSet? = null

    fun getTextures(context: Context): LunarTextureSet? {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            return loadInternal(context.applicationContext).also { cached = it }
        }
    }

    private fun loadInternal(context: Context): LunarTextureSet? {
        return try {
            val colorBmp = context.assets.open("moon_lro_color.jpg").use {
                BitmapFactory.decodeStream(it)
            } ?: return null
            val demBmpRaw = context.assets.open("moon_lola_dem.jpg").use {
                BitmapFactory.decodeStream(it)
            } ?: run {
                colorBmp.recycle()
                return null
            }

            val w = colorBmp.width
            val h = colorBmp.height
            val demBmp = if (demBmpRaw.width == w && demBmpRaw.height == h) {
                demBmpRaw
            } else {
                Bitmap.createScaledBitmap(demBmpRaw, w, h, true).also { demBmpRaw.recycle() }
            }

            val colorPixels = IntArray(w * h)
            colorBmp.getPixels(colorPixels, 0, w, 0, 0, w, h)
            colorBmp.recycle()

            val demPixels = IntArray(w * h)
            demBmp.getPixels(demPixels, 0, w, 0, 0, w, h)
            demBmp.recycle()

            val demLuma = FloatArray(w * h) { idx ->
                val p = demPixels[idx]
                ((p ushr 16) and 0xFF) / 255f
            }

            LunarTextureSet(
                colorPixels = colorPixels,
                demLuma = demLuma,
                width = w,
                height = h
            )
        } catch (_: Exception) {
            null
        }
    }
}
