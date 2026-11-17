package com.photobooth.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Shared bitmap utility functions used across multiple Activities.
 * 
 * Eliminates code duplication — previously these were copy-pasted into
 * PhotoPreviewActivity, PhotoBoothActivity, and PhotoModeSelectionActivity.
 */
object BitmapUtils {

    /**
     * Converts mm to pixels at the given DPI.
     */
    fun mmToPx(mm: Float, dpi: Int): Int = ((mm * dpi) / 25.4f).roundToInt()

    /**
     * Center-crops a bitmap to the given aspect ratio (width / height).
     * Uses a slight downward bias (0.6) when cropping height to include more
     * of the lower area — useful for portrait photos.
     */
    fun cropCenterToAspect(src: Bitmap, targetAspect: Float): Bitmap {
        val srcW = src.width
        val srcH = src.height
        val srcAspect = srcW.toFloat() / srcH.toFloat()
        return if (srcAspect > targetAspect) {
            // Too wide → crop width
            val newW = (srcH * targetAspect).toInt()
            val x = (srcW - newW) / 2
            Bitmap.createBitmap(src, x.coerceAtLeast(0), 0, newW.coerceAtMost(srcW), srcH)
        } else if (srcAspect < targetAspect) {
            // Too tall → crop height (with downward bias)
            val newH = (srcW / targetAspect).toInt()
            val y = ((srcH - newH) * 0.6f).toInt()
            Bitmap.createBitmap(src, 0, y.coerceAtLeast(0), srcW, newH.coerceAtMost(srcH))
        } else src
    }

    /**
     * Uniformly scales [src] so it **fully covers** [targetW]×[targetH], then center-crops to that size.
     * Avoids axis-independent stretching from [Bitmap.createScaledBitmap] when aspect ratios differ slightly
     * (e.g. integer rounding after [cropCenterToAspect]).
     */
    fun scaleCenterCropToSize(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        if (targetW <= 0 || targetH <= 0) return src
        if (src.width == targetW && src.height == targetH) return src
        val scale = kotlin.math.max(
            targetW.toFloat() / src.width,
            targetH.toFloat() / src.height
        )
        val newW = kotlin.math.max(targetW, (src.width * scale).roundToInt())
        val newH = kotlin.math.max(targetH, (src.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(src, newW, newH, true)
        val x = (newW - targetW) / 2
        val y = (newH - targetH) / 2
        val out = Bitmap.createBitmap(
            scaled,
            x.coerceAtLeast(0),
            y.coerceAtLeast(0),
            targetW,
            targetH
        )
        if (scaled !== src) scaled.recycle()
        return out
    }

    /**
     * Decodes a bitmap from file, applying EXIF orientation corrections.
     * Optionally mirrors horizontally (for selfie correction).
     */
    fun decodeSampleSize(srcW: Int, srcH: Int, maxSide: Int): Int {
        if (maxSide <= 0 || srcW <= 0 || srcH <= 0) return 1
        var sample = 1
        val longest = maxOf(srcW, srcH)
        while (longest / (sample * 2) >= maxSide) {
            sample *= 2
        }
        return sample
    }

    fun decodeBitmapWithExifOrientation(
        path: String,
        mirrorHorizontally: Boolean = true,
        globalMirror: Boolean = false,
        maxSide: Int = 0,
    ): Bitmap? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = decodeSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
            }
            val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
            val exif = ExifInterface(path)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_NORMAL -> {}
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                    matrix.setRotate(180f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            }
            if (mirrorHorizontally || globalMirror) {
                matrix.postScale(-1f, 1f, bmp.width / 2f, bmp.height / 2f)
            }
            return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        } catch (_: Exception) {
            return BitmapFactory.decodeFile(path)
        }
    }

    /**
     * Converts a bitmap to grayscale (black & white) by removing colour saturation.
     */
    fun convertToBlackAndWhite(bitmap: Bitmap): Bitmap {
        val bwBitmap = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bwBitmap)
        val colorMatrix = ColorMatrix().apply { setSaturation(0f) }
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(colorMatrix) }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        return bwBitmap
    }

    /**
     * Fast binary black/white conversion with gamma-like exposure adjustment.
     * Each pixel becomes either pure black or pure white.
     */
    fun toFastBlackWhite(source: Bitmap, exposure: Float = 1.0f): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            var gray = (0.299f * r + 0.587f * g + 0.114f * b)
            val norm = (gray / 255f).coerceIn(0f, 1f)
            gray = (norm.toDouble().pow(exposure.toDouble()) * 255.0).toFloat()
            pixels[i] = if (gray > 128) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }

        val result = source.copy(Bitmap.Config.ARGB_8888, true)
        result.setPixels(pixels, 0, width, 0, 0, width, height)
        return result
    }

    /**
     * Applies a brightness offset (0–60%) to a bitmap via a colour matrix translation.
     */
    fun applyBrightnessOffset(src: Bitmap, percent: Int): Bitmap {
        if (percent == 0) return src
        val translate = (percent.coerceIn(0, 60) / 100f) * 255f
        val cm = ColorMatrix(
            floatArrayOf(
                1f, 0f, 0f, 0f, translate,
                0f, 1f, 0f, 0f, translate,
                0f, 0f, 1f, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) }
        c.drawBitmap(src, 0f, 0f, p)
        return out
    }

    /**
     * Estimates an appropriate gamma value based on the average luminance of the image.
     * Used for auto-exposure before thermal printing.
     */
    fun estimateGammaForAutoExposure(src: Bitmap): Float {
        var sum = 0f
        var count = 0
        val stepX = (src.width / 80).coerceAtLeast(1)
        val stepY = (src.height / 80).coerceAtLeast(1)
        val pixels = IntArray(src.width * src.height)
        src.getPixels(pixels, 0, src.width, 0, 0, src.width, src.height)
        var y = 0
        while (y < src.height) {
            var x = 0
            while (x < src.width) {
                val p = pixels[y * src.width + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                sum += 0.299f * r + 0.587f * g + 0.114f * b
                count++
                x += stepX
            }
            y += stepY
        }
        val avg = if (count > 0) sum / count else 128f
        return when {
            avg < 115f -> 0.88f
            avg < 130f -> 0.94f
            avg > 160f -> 1.12f
            avg > 140f -> 1.05f
            else -> 1.0f
        }
    }

    /**
     * Rotates a camera buffer so it matches a portrait kiosk still (EXIF-upright).
     * Recycles [src] when a new bitmap is created.
     */
    fun orientCameraFrame(src: Bitmap, rotationDegrees: Int, frontCamera: Boolean): Bitmap {
        if (src.width <= src.height) return src
        val normalized = ((rotationDegrees % 360) + 360) % 360
        val degrees = if (normalized == 90 || normalized == 270) {
            normalized
        } else if (frontCamera) {
            270
        } else {
            90
        }
        val matrix = Matrix()
        matrix.postRotate(degrees.toFloat())
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (out !== src && !src.isRecycled) src.recycle()
        return out
    }

    fun ensurePortrait(src: Bitmap): Bitmap {
        if (src.width <= src.height) return src
        return orientCameraFrame(src, 0, frontCamera = false)
    }
}
