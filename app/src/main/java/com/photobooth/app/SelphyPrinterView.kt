package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View

/**
 * Photo-exit animation aligned to [R.drawable.bg_printing].
 * The background already draws the metallic slot; this view only slides the square
 * print out of that slit (coords are fractions of the 611×1024 template).
 */
class SelphyPrinterView(context: Context, photo: Bitmap?) : View(context) {

    private companion object {
        /** Design space of bg_printing.png */
        const val DESIGN_W = 611f
        const val DESIGN_H = 1024f

        /** Measured black slit in the template. */
        const val EXIT_Y_N = 290f / DESIGN_H
        const val SLIT_L_N = 161f / DESIGN_W
        const val SLIT_R_N = 455f / DESIGN_W

        /** Square print size — a bit under the slit width so it reads larger on screen. */
        const val PHOTO_N = 240f / DESIGN_W

        const val EXT_IN_N = 42f / DESIGN_H
        const val EXT_OUT_N = 226f / DESIGN_H
        const val EXT_PROBLEM_N = 126f / DESIGN_H
        const val EXT_READY_N = 258f / DESIGN_H

        const val LOOP_MS = 5600L
    }

    private enum class Mode { LOOP, PROBLEM, READY }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()

    private var extN = EXT_IN_N
    private var mode = Mode.LOOP
    private var moving = false
    private var moveFrom = 0f
    private var moveTo = 0f
    private var moveStart = 0L
    private var moveDur = 1L
    private var looping = false
    private var loopStart = 0L
    private var attached = false

    private val lipBmp: Bitmap? = try {
        BitmapFactory.decodeResource(context.resources, R.drawable.bg_printing)
    } catch (_: Throwable) {
        null
    }

    private val thumb: Bitmap? = photo?.let {
        try {
            val upright = if (it.width > it.height) {
                Bitmap.createBitmap(it, 0, 0, it.width, it.height, Matrix().apply { postRotate(90f) }, true)
            } else {
                it
            }
            val side = minOf(upright.width, upright.height)
            val x = (upright.width - side) / 2
            val y = (upright.height - side) / 2
            val square = Bitmap.createBitmap(upright, x, y, side, side)
            val target = minOf(560, side)
            val scaled = if (side == target) square else Bitmap.createScaledBitmap(square, target, target, true)
            if (square !== scaled && square !== upright) square.recycle()
            if (upright !== it && upright !== scaled) upright.recycle()
            scaled
        } catch (_: Throwable) {
            null
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY
        ) {
            setMeasuredDimension(w, h)
        } else {
            setMeasuredDimension(w, (w * DESIGN_H / DESIGN_W).toInt())
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        applyMode()
    }

    override fun onDetachedFromWindow() {
        attached = false
        moving = false
        looping = false
        super.onDetachedFromWindow()
    }

    fun setProblem() { mode = Mode.PROBLEM; applyMode() }
    fun resume() { mode = Mode.LOOP; applyMode() }
    fun setReady() { mode = Mode.READY; applyMode() }

    private fun applyMode() {
        if (!attached) return
        looping = false
        when (mode) {
            Mode.LOOP -> beginMove(EXT_IN_N, 450L)
            Mode.PROBLEM -> beginMove(EXT_PROBLEM_N, 600L)
            Mode.READY -> beginMove(EXT_READY_N, 1000L)
        }
        invalidate()
    }

    private fun beginMove(target: Float, durationMs: Long) {
        moveFrom = extN
        moveTo = target
        moveStart = SystemClock.uptimeMillis()
        moveDur = durationMs.coerceAtLeast(1L)
        moving = true
    }

    private fun step(now: Long): Boolean {
        if (moving) {
            val t = (now - moveStart).toFloat() / moveDur
            if (t >= 1f) {
                extN = moveTo
                moving = false
                if (mode == Mode.LOOP) {
                    looping = true
                    loopStart = now
                }
            } else {
                extN = moveFrom + (moveTo - moveFrom) * smooth(t)
            }
        } else if (looping) {
            val p = ((now - loopStart) % LOOP_MS).toFloat() / LOOP_MS
            val t = when {
                p < 0.30f -> smooth(p / 0.30f)
                p < 0.52f -> 1f
                p < 0.82f -> 1f - smooth((p - 0.52f) / 0.30f)
                else -> 0f
            }
            extN = EXT_IN_N + (EXT_OUT_N - EXT_IN_N) * t
        }
        return moving || looping
    }

    private fun smooth(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val running = step(SystemClock.uptimeMillis())

        val exitY = height * EXIT_Y_N
        val slitL = width * SLIT_L_N
        val slitR = width * SLIT_R_N
        val photo = width * PHOTO_N
        val photoX = (width - photo) / 2f
        val ext = height * extN

        canvas.save()
        canvas.clipRect(slitL, exitY, slitR, height.toFloat())
        canvas.translate(photoX, exitY + ext - photo)
        drawPhoto(canvas, photo)
        canvas.restore()

        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, exitY, 0f, exitY + height * 0.016f,
            0x66000000, 0x00000000, Shader.TileMode.CLAMP
        )
        rect.set(photoX, exitY, photoX + photo, exitY + height * 0.016f)
        canvas.drawRect(rect, paint)
        paint.shader = null

        // Re-draw the template above the slit so the print is tucked into the hole.
        val lip = lipBmp
        if (lip != null) {
            canvas.save()
            canvas.clipRect(0f, 0f, width.toFloat(), exitY)
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(lip, null, rect, bitmapPaint)
            canvas.restore()
        }

        if (running) postInvalidateOnAnimation()
    }

    private fun drawPhoto(canvas: Canvas, photo: Float) {
        paint.style = Paint.Style.FILL
        paint.color = 0x22000000
        rect.set(4f, 4f, photo + 4f, photo + 6f)
        canvas.drawRect(rect, paint)

        paint.color = 0xFFFFFFFF.toInt()
        rect.set(0f, 0f, photo, photo)
        canvas.drawRect(rect, paint)

        val bmp = thumb
        if (bmp != null) {
            rect.set(0f, 0f, photo, photo)
            canvas.drawBitmap(bmp, null, rect, bitmapPaint)
        } else {
            paint.color = 0xFFE5E7EB.toInt()
            canvas.drawRect(rect, paint)
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = 0xFFD4D4D4.toInt()
        rect.set(0.5f, 0.5f, photo - 0.5f, photo - 0.5f)
        canvas.drawRect(rect, paint)
    }
}
