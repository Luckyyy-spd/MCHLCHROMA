package com.photobooth.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/** Simple vertical bar chart for daily print totals, with optional photo/receipt grouping. */
class AnalyticsBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class Bar(val label: String, val value: Int, val color: Int)
    data class GroupedBar(val label: String, val photo: Int, val receipt: Int)

    private val bars = mutableListOf<Bar>()
    private val groupedBars = mutableListOf<GroupedBar>()
    private var grouped = false

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#666666")
        textSize = 28f
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#333333")
        textSize = 22f
        textAlign = Paint.Align.CENTER
    }

    fun setData(items: List<Bar>) {
        grouped = false
        bars.clear()
        bars.addAll(items)
        groupedBars.clear()
        invalidate()
    }

    fun setGroupedData(items: List<GroupedBar>) {
        grouped = true
        groupedBars.clear()
        groupedBars.addAll(items)
        bars.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (grouped) drawGrouped(canvas) else drawSingle(canvas)
    }

    private fun drawSingle(canvas: Canvas) {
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

    private fun drawGrouped(canvas: Canvas) {
        if (groupedBars.isEmpty()) return
        val paddingH = 24f
        val paddingTop = 28f
        val paddingBottom = 56f
        val chartW = width - paddingH * 2
        val chartH = height - paddingTop - paddingBottom
        val maxVal = max(1, groupedBars.maxOf { max(it.photo, it.receipt) })
        val slotW = chartW / groupedBars.size
        val pairW = slotW * 0.7f
        val barW = pairW * 0.42f
        val gap = pairW * 0.08f
        val photoColor = Color.parseColor("#1565C0")
        val receiptColor = Color.parseColor("#2E7D32")

        groupedBars.forEachIndexed { i, bar ->
            val centerX = paddingH + slotW * i + slotW / 2f
            val pairLeft = centerX - pairW / 2f
            drawOne(canvas, pairLeft, barW, bar.photo, maxVal, chartH, paddingTop, photoColor)
            drawOne(canvas, pairLeft + barW + gap, barW, bar.receipt, maxVal, chartH, paddingTop, receiptColor)
            canvas.drawText(bar.label, centerX, height - 16f, labelPaint)
        }
    }

    private fun drawOne(
        canvas: Canvas,
        left: Float,
        barW: Float,
        value: Int,
        maxVal: Int,
        chartH: Float,
        paddingTop: Float,
        color: Int,
    ) {
        val barH = if (value == 0) 4f else (value.toFloat() / maxVal) * chartH
        val top = paddingTop + chartH - barH
        barPaint.color = color
        canvas.drawRoundRect(RectF(left, top, left + barW, paddingTop + chartH), 6f, 6f, barPaint)
        if (value > 0) {
            canvas.drawText(value.toString(), left + barW / 2f, top - 6f, valuePaint)
        }
    }
}
