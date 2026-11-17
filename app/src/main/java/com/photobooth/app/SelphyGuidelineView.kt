package com.photobooth.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Dashed vertical cut line shown in the template editor. */
class SelphyGuidelineView(context: Context) : View(context) {

    var lineColor: Int = SelphyCustomTemplateStore.DEFAULT_GUIDELINE_COLOR
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = lineColor
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val dashPx = (w.coerceAtLeast(h) / 12f).coerceIn(8f, 28f)
        paint.color = lineColor
        paint.strokeWidth = (w.coerceAtLeast(4f) / 3f).coerceIn(3f, 8f)
        paint.pathEffect = DashPathEffect(floatArrayOf(dashPx, dashPx * 0.65f), 0f)
        val cx = w / 2f
        val path = Path().apply {
            moveTo(cx, 0f)
            lineTo(cx, h)
        }
        canvas.drawPath(path, paint)
    }
}
