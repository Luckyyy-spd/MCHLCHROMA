package com.photobooth.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pinch-zoom / pan image that always **covers** the view (crop window).
 * [croppedBitmap] returns the visible rectangle in source pixels.
 */
class CoverCropImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    data class Transform(
        val zoom: Float,
        val panX: Float,
        val panY: Float,
        val viewW: Int,
        val viewH: Int,
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val drawMatrix = Matrix()
    private var bitmap: Bitmap? = null
    private var minScale = 1f
    private var scale = 1f
    private var transX = 0f
    private var transY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var isPanning = false
    private var didMove = false
    private var didPinch = false
    private var pending: Transform? = null
    private var fitted = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    var gesturesEnabled: Boolean = true
    var drawMirrored: Boolean = false
    var onTransformChanged: (() -> Unit)? = null
    var onTap: (() -> Unit)? = null
    /** When set, layout/size changes copy this view instead of fitting independently. */
    var syncMaster: CoverCropImageView? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val old = scale
                if (old <= 0f) return false
                scale = (scale * detector.scaleFactor).coerceIn(minScale, minScale * MAX_ZOOM)
                val factor = scale / old
                transX = detector.focusX - (detector.focusX - transX) * factor
                transY = detector.focusY - (detector.focusY - transY) * factor
                clamp()
                invalidate()
                onTransformChanged?.invoke()
                return true
            }
        },
    )

    fun setImageBitmap(bmp: Bitmap?, transform: Transform? = null) {
        bitmap = bmp
        pending = transform?.takeIf { it.viewW > 0 && it.viewH > 0 }
        fitted = false
        if (width > 0 && height > 0) applyPendingOrCover()
        invalidate()
    }

    /** Show the same source pixels [other] currently has in view. */
    fun syncVisibleFrom(other: CoverCropImageView) {
        val src = other.bitmap ?: return
        bitmap = src
        pending = null
        if (width <= 0 || height <= 0 || other.width <= 0 || other.height <= 0) {
            fitted = false
            invalidate()
            return
        }
        applySrcRect(other.visibleSrcRect())
        invalidate()
    }

    fun resetToCover() {
        pending = null
        applyCover()
        invalidate()
    }

    fun currentTransform(): Transform {
        val extraX = (bitmap?.width ?: 0) * scale - width
        val extraY = (bitmap?.height ?: 0) * scale - height
        val panX = if (extraX > 1f) (-transX / extraX).coerceIn(0f, 1f) else 0.5f
        val panY = if (extraY > 1f) (-transY / extraY).coerceIn(0f, 1f) else DEFAULT_PAN_Y
        val zoom = if (minScale > 0f) (scale / minScale).coerceAtLeast(1f) else 1f
        return Transform(zoom, panX, panY, width, height)
    }

    fun croppedBitmap(): Bitmap? = bitmap?.let { cropFromTransform(it, currentTransform()) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val master = syncMaster
        if (master != null && master !== this && master.width > 0 && master.height > 0 && master.bitmap != null) {
            syncVisibleFrom(master)
            return
        }
        if (pending != null) {
            applyPendingOrCover()
        } else if (bitmap != null && !fitted) {
            applyCover()
        } else {
            recomputeMinScale()
            if (scale < minScale) scale = minScale
            clamp()
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val src = bitmap ?: return
        drawMatrix.reset()
        drawMatrix.setScale(scale, scale)
        drawMatrix.postTranslate(transX, transY)
        val save = canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        if (drawMirrored) {
            canvas.scale(-1f, 1f, width / 2f, 0f)
        }
        canvas.drawBitmap(src, drawMatrix, paint)
        canvas.restoreToCount(save)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null) return false
        if (gesturesEnabled) {
            parent?.requestDisallowInterceptTouchEvent(true)
            scaleDetector.onTouchEvent(event)
            if (scaleDetector.isInProgress) didPinch = true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                didMove = false
                didPinch = false
                isPanning = false
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> didPinch = true
            MotionEvent.ACTION_MOVE -> {
                val dist = hypot(event.x - downX, event.y - downY)
                if (dist > touchSlop) didMove = true
                if (gesturesEnabled && didMove && !didPinch && !scaleDetector.isInProgress && event.pointerCount == 1) {
                    isPanning = true
                    transX += event.x - lastX
                    transY += event.y - lastY
                    lastX = event.x
                    lastY = event.y
                    clamp()
                    invalidate()
                    onTransformChanged?.invoke()
                }
            }
            MotionEvent.ACTION_UP -> {
                val tap = !didMove && !didPinch
                isPanning = false
                if (tap) {
                    performClick()
                    onTap?.invoke()
                }
            }
            MotionEvent.ACTION_CANCEL -> isPanning = false
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun applyPendingOrCover() {
        val saved = pending
        pending = null
        if (saved != null) applyTransform(saved) else applyCover()
    }

    private fun applyCover() {
        recomputeMinScale()
        scale = minScale
        val extraX = (bitmap?.width ?: 0) * scale - width
        val extraY = (bitmap?.height ?: 0) * scale - height
        transX = if (extraX > 0f) -extraX * 0.5f else (width - (bitmap?.width ?: 0) * scale) / 2f
        transY = if (extraY > 0f) -extraY * DEFAULT_PAN_Y else (height - (bitmap?.height ?: 0) * scale) / 2f
        clamp()
        fitted = true
        onTransformChanged?.invoke()
    }

    private fun applyTransform(t: Transform) {
        recomputeMinScale()
        scale = minScale * t.zoom.coerceAtLeast(1f)
        val extraX = (bitmap?.width ?: 0) * scale - width
        val extraY = (bitmap?.height ?: 0) * scale - height
        transX = if (extraX > 0f) -extraX * t.panX.coerceIn(0f, 1f)
        else (width - (bitmap?.width ?: 0) * scale) / 2f
        transY = if (extraY > 0f) -extraY * t.panY.coerceIn(0f, 1f)
        else (height - (bitmap?.height ?: 0) * scale) / 2f
        clamp()
        fitted = true
        onTransformChanged?.invoke()
    }

    private fun visibleSrcRect(): android.graphics.RectF {
        val s = scale.coerceAtLeast(0.0001f)
        return android.graphics.RectF(
            (0f - transX) / s,
            (0f - transY) / s,
            (width - transX) / s,
            (height - transY) / s,
        )
    }

    private fun applySrcRect(srcRect: android.graphics.RectF) {
        val rw = srcRect.width()
        val rh = srcRect.height()
        if (rw <= 0.001f || rh <= 0.001f) {
            applyCover()
            return
        }
        scale = max(width / rw, height / rh)
        transX = -srcRect.left * scale + (width - rw * scale) / 2f
        transY = -srcRect.top * scale + (height - rh * scale) / 2f
        clamp()
        fitted = true
    }

    private fun recomputeMinScale() {
        val src = bitmap
        if (src == null || width <= 0 || height <= 0) {
            minScale = 1f
            return
        }
        minScale = max(width.toFloat() / src.width, height.toFloat() / src.height)
    }

    private fun clamp() {
        val src = bitmap ?: return
        val sw = src.width * scale
        val sh = src.height * scale
        val vw = width.toFloat()
        val vh = height.toFloat()
        transX = if (sw <= vw) (vw - sw) / 2f else transX.coerceIn(vw - sw, 0f)
        transY = if (sh <= vh) (vh - sh) / 2f else transY.coerceIn(vh - sh, 0f)
    }

    companion object {
        private const val MAX_ZOOM = 4f
        /** Matches [BitmapUtils.cropCenterToAspect] downward bias. */
        private const val DEFAULT_PAN_Y = 0.6f

        fun cropFromTransform(src: Bitmap, transform: Transform?): Bitmap {
            val viewW = (transform?.viewW ?: 0).coerceAtLeast(1)
            val viewH = (transform?.viewH ?: 0).coerceAtLeast(1)
            if (src.width <= 0 || src.height <= 0) return src
            val minScale = max(viewW.toFloat() / src.width, viewH.toFloat() / src.height)
            val scale = minScale * (transform?.zoom ?: 1f).coerceAtLeast(1f)
            if (scale <= 0f) return src
            val extraX = src.width * scale - viewW
            val extraY = src.height * scale - viewH
            val panX = transform?.panX ?: 0.5f
            val panY = transform?.panY ?: DEFAULT_PAN_Y
            val transX = if (extraX > 0f) -extraX * panX.coerceIn(0f, 1f)
            else (viewW - src.width * scale) / 2f
            val transY = if (extraY > 0f) -extraY * panY.coerceIn(0f, 1f)
            else (viewH - src.height * scale) / 2f
            val left = (0f - transX) / scale
            val top = (0f - transY) / scale
            val right = (viewW - transX) / scale
            val bottom = (viewH - transY) / scale
            val x = left.roundToInt().coerceIn(0, src.width - 1)
            val y = top.roundToInt().coerceIn(0, src.height - 1)
            val w = (right - left).roundToInt().coerceAtLeast(1).coerceAtMost(src.width - x)
            val h = (bottom - top).roundToInt().coerceAtLeast(1).coerceAtMost(src.height - y)
            return Bitmap.createBitmap(src, x, y, w, h)
        }
    }
}
