package com.photobooth.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** Violet alignment guides drawn above the editor canvas without intercepting touches. */
class SelphyEditorGuideOverlayView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9B59FF.toInt()
        strokeWidth = 2f * resources.displayMetrics.density
        style = Paint.Style.STROKE
    }

    private var horizontalLines: List<Int> = emptyList()
    private var verticalLines: List<Int> = emptyList()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setGuides(horizontalYs: List<Int>, verticalXs: List<Int>) {
        horizontalLines = horizontalYs
        verticalLines = verticalXs
        visibility = if (horizontalLines.isEmpty() && verticalLines.isEmpty()) GONE else VISIBLE
        invalidate()
    }

    fun clearGuides() {
        setGuides(emptyList(), emptyList())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (y in horizontalLines) {
            canvas.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), paint)
        }
        for (x in verticalLines) {
            canvas.drawLine(x.toFloat(), 0f, x.toFloat(), height.toFloat(), paint)
        }
    }
}
