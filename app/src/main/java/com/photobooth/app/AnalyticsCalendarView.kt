package com.photobooth.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Month calendar grid. Day cells are tinted by activity level; tap selects a date.
 */
class AnalyticsCalendarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onDateSelected: ((String) -> Unit)? = null

    private var year = Calendar.getInstance().get(Calendar.YEAR)
    private var month = Calendar.getInstance().get(Calendar.MONTH)
    private var activityByDate: Map<String, Int> = emptyMap()
    private var maxActivity = 1
    private var selectedDate: String? = null

    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#333333")
        textSize = 34f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val dowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#888888")
        textSize = 26f
        textAlign = Paint.Align.CENTER
    }
    private val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#333333")
        textSize = 28f
        textAlign = Paint.Align.CENTER
    }
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectedStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2E7D32")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val monthTitle = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
    private val dayOfWeek = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

    private var cellRects = mutableListOf<Pair<String, RectF>>()

    fun setMonth(y: Int, m: Int) {
        year = y
        month = m
        invalidate()
    }

    fun setActivityData(data: Map<String, Int>, max: Int) {
        activityByDate = data
        maxActivity = maxOf(1, max)
        invalidate()
    }

    fun setSelectedDate(date: String?) {
        selectedDate = date
        invalidate()
    }

    fun getYear(): Int = year
    fun getMonth(): Int = month

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        cellRects.clear()

        val cal = Calendar.getInstance()
        cal.set(year, month, 1)
        val title = monthTitle.format(cal.time)
        canvas.drawText(title, width / 2f, 44f, headerPaint)

        val gridTop = 72f
        val cellW = width / 7f
        val cellH = (height - gridTop - 8f) / 7f

        dayOfWeek.forEachIndexed { i, label ->
            canvas.drawText(label, cellW * i + cellW / 2f, gridTop + cellH * 0.55f, dowPaint)
        }

        val firstDow = cal.get(Calendar.DAY_OF_WEEK) - 1
        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)

        for (day in 1..daysInMonth) {
            val index = firstDow + day
            val row = index / 7
            val col = index % 7
            val left = col * cellW + 4f
            val top = gridTop + cellH * (row + 1) + 4f
            val right = left + cellW - 8f
            val bottom = top + cellH - 8f
            val rect = RectF(left, top, right, bottom)

            cal.set(year, month, day)
            val dateStr = sdf.format(cal.time)
            val activity = activityByDate[dateStr] ?: 0
            cellRects.add(dateStr to rect)

            val intensity = if (activity == 0) 0f else activity.toFloat() / maxActivity
            val bg = when {
                activity == 0 -> Color.parseColor("#F5F5F5")
                intensity < 0.34f -> Color.parseColor("#C8E6C9")
                intensity < 0.67f -> Color.parseColor("#81C784")
                else -> Color.parseColor("#43A047")
            }
            cellPaint.color = bg
            canvas.drawRoundRect(rect, 10f, 10f, cellPaint)

            if (dateStr == selectedDate) {
                canvas.drawRoundRect(rect, 10f, 10f, selectedStroke)
            }

            dayPaint.color = if (activity > 0) Color.WHITE else Color.parseColor("#555555")
            canvas.drawText(day.toString(), rect.centerX(), rect.centerY() + 10f, dayPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val x = event.x
            val y = event.y
            cellRects.firstOrNull { (_, rect) -> rect.contains(x, y) }?.let { (date, _) ->
                selectedDate = date
                onDateSelected?.invoke(date)
                invalidate()
                return true
            }
        }
        return true
    }
}
