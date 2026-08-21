package com.photobooth.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/** Canon Selphy 4R photo filters applied to booth source images before layout composition. */
enum class CanonSelphyPhotoFilter(val label: String) {
    NONE("Original"),
    MONO("B&W"),
    SEPIA("Sepia"),
    WARM("Warm"),
    COOL("Cool"),
    VIVID("Vivid"),
    SOFT("Soft"),
    SILVERTONE("Silvertone"),
    DRAMATIC("Dramatic"),
    ;

    fun apply(source: Bitmap): Bitmap {
        if (this == NONE) return source
        val matrix = colorMatrix() ?: return source
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    private fun colorMatrix(): ColorMatrix? = when (this) {
        NONE -> null
        MONO -> {
            // iPhone "Mono": neutral grayscale with a gentle contrast bump.
            val gray = ColorMatrix().apply { setSaturation(0f) }
            val contrast = ColorMatrix(
                floatArrayOf(
                    1.15f, 0f, 0f, 0f, -18f,
                    0f, 1.15f, 0f, 0f, -18f,
                    0f, 0f, 1.15f, 0f, -18f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            gray.postConcat(contrast)
            gray
        }
        SEPIA -> ColorMatrix(
            floatArrayOf(
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        WARM -> ColorMatrix(
            floatArrayOf(
                1.12f, 0f, 0f, 0f, 8f,
                0f, 1.04f, 0f, 0f, 4f,
                0f, 0f, 0.92f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        COOL -> ColorMatrix(
            floatArrayOf(
                0.92f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 4f,
                0f, 0f, 1.12f, 0f, 12f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        VIVID -> {
            // iPhone "Vivid": punchy saturation with a mild contrast lift.
            val sat = ColorMatrix().apply { setSaturation(1.3f) }
            val contrast = ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, -15f,
                    0f, 1.12f, 0f, 0f, -15f,
                    0f, 0f, 1.12f, 0f, -15f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            sat.postConcat(contrast)
            sat
        }
        SOFT -> {
            val sat = ColorMatrix().apply { setSaturation(0.85f) }
            val contrast = ColorMatrix(
                floatArrayOf(
                    0.88f, 0f, 0f, 0f, 18f,
                    0f, 0.88f, 0f, 0f, 18f,
                    0f, 0f, 0.88f, 0f, 18f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            sat.postConcat(contrast)
            sat
        }
        SILVERTONE -> {
            // iPhone "Silvertone": grayscale with lowered highlights, deepened
            // shadows / boosted contrast, and a slight warm sepia undertone.
            val gray = ColorMatrix().apply { setSaturation(0f) }
            val tone = ColorMatrix(
                floatArrayOf(
                    1.06f, 0f, 0f, 0f, -22f,
                    0f, 1.04f, 0f, 0f, -28f,
                    0f, 0f, 0.98f, 0f, -30f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            gray.postConcat(tone)
            gray
        }
        DRAMATIC -> ColorMatrix(
            floatArrayOf(
                1.35f, 0f, 0f, 0f, -28f,
                0f, 1.35f, 0f, 0f, -28f,
                0f, 0f, 1.35f, 0f, -28f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }
}
