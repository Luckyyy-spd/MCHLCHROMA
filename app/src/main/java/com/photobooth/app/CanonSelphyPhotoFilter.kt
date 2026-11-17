package com.photobooth.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/**
 * Canon Selphy 4R photo filters — polaroid-photobooth set
 * (Analog, Noir, Cinema, Faded) plus Retro.
 */
enum class CanonSelphyPhotoFilter(val label: String) {
    NONE("Original"),
    VIVID("Analog"),
    SOFT("Noir"),
    SILVERTONE("Cinema"),
    COOL("Faded"),
    WARM("Retro"),
    ;

    fun apply(source: Bitmap, context: android.content.Context? = null): Bitmap {
        val lut = context?.let { SelphyFilterLutStore.load(it, this) }
        if (lut != null) return lut.applyTo(source)
        if (this == NONE) return source
        val matrix = colorMatrix() ?: return source
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    /** Fallback if a LUT file is missing — approximate the polaroid look. */
    private fun colorMatrix(): ColorMatrix? = when (this) {
        NONE -> null
        VIVID -> {
            // Analog: punchy film saturation
            val sat = ColorMatrix().apply { setSaturation(1.2f) }
            val contrast = ColorMatrix(
                floatArrayOf(
                    1.08f, 0f, 0f, 0f, -10f,
                    0f, 1.08f, 0f, 0f, -10f,
                    0f, 0f, 1.08f, 0f, -10f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            sat.postConcat(contrast)
            sat
        }
        SOFT -> {
            // Noir: contrasty B&W
            val gray = ColorMatrix().apply { setSaturation(0f) }
            val contrast = ColorMatrix(
                floatArrayOf(
                    1.2f, 0f, 0f, 0f, -20f,
                    0f, 1.2f, 0f, 0f, -20f,
                    0f, 0f, 1.2f, 0f, -20f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            gray.postConcat(contrast)
            gray
        }
        SILVERTONE -> {
            // Cinema: contrast + mild cool grade
            ColorMatrix(
                floatArrayOf(
                    1.15f, 0f, 0f, 0f, -12f,
                    0f, 1.1f, 0f, 0f, -10f,
                    0f, 0f, 1.2f, 0f, -8f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
        }
        COOL -> {
            // Faded: lifted blacks, muted color
            val sat = ColorMatrix().apply { setSaturation(0.75f) }
            val lift = ColorMatrix(
                floatArrayOf(
                    0.85f, 0f, 0f, 0f, 24f,
                    0f, 0.85f, 0f, 0f, 24f,
                    0f, 0f, 0.82f, 0f, 28f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            sat.postConcat(lift)
            sat
        }
        WARM -> {
            // Retro: warmer highlights, slightly lifted midtones
            ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, 8f,
                    0f, 1.04f, 0f, 0f, 4f,
                    0f, 0f, 0.92f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
        }
    }
}
