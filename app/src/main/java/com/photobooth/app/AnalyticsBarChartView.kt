package com.photobooth.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/** Simple vertical bar chart for daily print totals. */
class AnalyticsBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class Bar(val label: String, val value: Int, val color: Int)

    private val bars = mutableListOf<Bar>()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#666666")
        textSize = 28f
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#333333")
        textSize = 26f
        textAlign = Paint.Align.CENTER
    }

    fun setData(items: List<Bar>) {
        bars.clear()
        bars.addAll(items)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bars.isEmpty()) return

        val paddingH = 24f
        val paddingTop = 16f
        val paddingBottom = 56f
        val chartW = width - paddingH * 2
        val chartH = height - paddingTop - paddingBottom
        val maxVal = max(1, bars.maxOf { it.value })
        val slotW = chartW / bars.size
        val barW = slotW * 0.55f

        bars.forEachIndexed { i, bar ->
            val centerX = paddingH + slotW * i + slotW / 2f
            val barH = if (bar.value == 0) 4f else (bar.value.toFloat() / maxVal) * chartH
            val left = centerX - barW / 2f
            val top = paddingTop + chartH - barH
            val rect = RectF(left, top, left + barW, paddingTop + chartH)
            barPaint.color = bar.color
            canvas.drawRoundRect(rect, 8f, 8f, barPaint)

            if (bar.value > 0) {
                canvas.drawText(bar.value.toString(), centerX, top - 8f, valuePaint)
            }
            canvas.drawText(bar.label, centerX, height - 16f, labelPaint)
        }
    }
}
