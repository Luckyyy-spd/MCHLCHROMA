package com.photobooth.app

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class AnalyticsActivity : AppCompatActivity() {

    private lateinit var analytics: AnalyticsManager
    private lateinit var todayPrintsText: TextView
    private lateinit var weekPrintsText: TextView
    private lateinit var monthPrintsText: TextView
    private lateinit var sessionsTodayText: TextView
    private lateinit var calendarView: AnalyticsCalendarView
    private lateinit var barChartView: AnalyticsBarChartView
    private lateinit var selectedDateTitle: TextView
    private lateinit var selectedDateDetails: TextView
    private lateinit var layoutBreakdownContainer: LinearLayout
    private lateinit var monthLabel: TextView
    private lateinit var chartTitle: TextView
    private lateinit var chartLegend: TextView
    private lateinit var tabPhoto: Button
    private lateinit var tabReceipt: Button
    private lateinit var tabCombined: Button

    private var selectedDate: String = ""
    private var kind: AnalyticsManager.PrintKind = AnalyticsManager.PrintKind.COMBINED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_analytics)

        analytics = AnalyticsManager(this)
        selectedDate = analytics.getCurrentDate()

        bindViews()
        setupListeners()
        refreshAll()
    }

    private fun bindViews() {
        todayPrintsText = findViewById(R.id.todayPrintsText)
        weekPrintsText = findViewById(R.id.weekPrintsText)
        monthPrintsText = findViewById(R.id.monthPrintsText)
        sessionsTodayText = findViewById(R.id.sessionsTodayText)
        calendarView = findViewById(R.id.analyticsCalendar)
        barChartView = findViewById(R.id.analyticsBarChart)
        selectedDateTitle = findViewById(R.id.selectedDateTitle)
        selectedDateDetails = findViewById(R.id.selectedDateDetails)
        layoutBreakdownContainer = findViewById(R.id.layoutBreakdownContainer)
        monthLabel = findViewById(R.id.monthLabel)
        chartTitle = findViewById(R.id.chartTitle)
        chartLegend = findViewById(R.id.chartLegend)
        tabPhoto = findViewById(R.id.tabPhoto)
        tabReceipt = findViewById(R.id.tabReceipt)
        tabCombined = findViewById(R.id.tabCombined)
        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }
    }

    private fun setupListeners() {
        tabPhoto.setOnClickListener { selectKind(AnalyticsManager.PrintKind.PHOTO) }
        tabReceipt.setOnClickListener { selectKind(AnalyticsManager.PrintKind.RECEIPT) }
        tabCombined.setOnClickListener { selectKind(AnalyticsManager.PrintKind.COMBINED) }
        findViewById<Button>(R.id.prevMonthButton).setOnClickListener { shiftMonth(-1) }
        findViewById<Button>(R.id.nextMonthButton).setOnClickListener { shiftMonth(1) }
        findViewById<Button>(R.id.resetTodayButton).setOnClickListener { confirmResetToday() }
        calendarView.onDateSelected = { date ->
            selectedDate = date
            updateSelectedDatePanel()
        }
    }

    private fun selectKind(next: AnalyticsManager.PrintKind) {
        kind = next
        refreshAll()
    }

    private fun shiftMonth(delta: Int) {
        val cal = Calendar.getInstance()
        cal.set(calendarView.getYear(), calendarView.getMonth(), 1)
        cal.add(Calendar.MONTH, delta)
        calendarView.setMonth(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH))
        updateCalendar()
    }

    private fun refreshAll() {
        updateTabs()
        updateSummaryCards()
        updateBarChart()
        updateCalendar()
        updateSelectedDatePanel()
    }

    private fun updateTabs() {
        styleTab(tabPhoto, kind == AnalyticsManager.PrintKind.PHOTO)
        styleTab(tabReceipt, kind == AnalyticsManager.PrintKind.RECEIPT)
        styleTab(tabCombined, kind == AnalyticsManager.PrintKind.COMBINED)
        chartTitle.text = when (kind) {
            AnalyticsManager.PrintKind.PHOTO -> "Photo prints — last 7 days"
            AnalyticsManager.PrintKind.RECEIPT -> "Receipt prints — last 7 days"
            AnalyticsManager.PrintKind.COMBINED -> "Photo vs receipt — last 7 days"
        }
        chartLegend.visibility =
            if (kind == AnalyticsManager.PrintKind.COMBINED) View.VISIBLE else View.GONE
    }

    private fun styleTab(button: Button, selected: Boolean) {
        button.setBackgroundResource(
            if (selected) R.drawable.rounded_button_green else R.drawable.rounded_button_outline_green
        )
        button.setTextColor(if (selected) Color.WHITE else Color.BLACK)
    }

    private fun updateSummaryCards() {
        val today = analytics.getDaySummary(analytics.getCurrentDate())
        todayPrintsText.text = today.copies(kind).toString()
        weekPrintsText.text = analytics.getWeekCopies(kind).toString()
        monthPrintsText.text = analytics.getMonthCopies(kind).toString()
        sessionsTodayText.text = today.sessions(kind).toString()
    }

    private fun updateBarChart() {
        val summaries = analytics.getLastNDaysSummaries(7)
        val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
        val parseFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        fun label(date: String): String = try {
            dayFmt.format(parseFmt.parse(date)!!)
        } catch (_: Exception) {
            date.takeLast(5)
        }
        if (kind == AnalyticsManager.PrintKind.COMBINED) {
            barChartView.setGroupedData(
                summaries.map { AnalyticsBarChartView.GroupedBar(label(it.date), it.photoCopies, it.receiptCopies) }
            )
            return
        }
        val color = if (kind == AnalyticsManager.PrintKind.PHOTO) {
            Color.parseColor("#1565C0")
        } else {
            Color.parseColor("#2E7D32")
        }
        barChartView.setData(
            summaries.map { AnalyticsBarChartView.Bar(label(it.date), it.copies(kind), color) }
        )
    }

    private fun updateCalendar() {
        val year = calendarView.getYear()
        val month = calendarView.getMonth()
        val cal = Calendar.getInstance()
        cal.set(year, month, 1)
        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val monthFmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        val activityMap = mutableMapOf<String, Int>()
        for (day in 1..daysInMonth) {
            cal.set(year, month, day)
            val dateStr = sdf.format(cal.time)
            activityMap[dateStr] = analytics.getDaySummary(dateStr).copies(kind)
        }
        calendarView.setActivityData(activityMap, analytics.maxActivityInMonth(year, month, kind))
        calendarView.setSelectedDate(selectedDate)
        monthLabel.text = monthFmt.format(cal.time)
    }

    private fun updateSelectedDatePanel() {
        val summary = analytics.getDaySummary(selectedDate)
        val displayFmt = SimpleDateFormat("EEEE, MMM d, yyyy", Locale.getDefault())
        val parseFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        selectedDateTitle.text = try {
            displayFmt.format(parseFmt.parse(selectedDate)!!)
        } catch (_: Exception) {
            selectedDate
        }
        selectedDateDetails.text = when (kind) {
            AnalyticsManager.PrintKind.PHOTO ->
                "Photo prints: ${summary.photoCopies}\nPhoto sessions: ${summary.photoSessions}"
            AnalyticsManager.PrintKind.RECEIPT ->
                "Receipt prints: ${summary.receiptCopies}\nReceipt sessions: ${summary.receiptSessions}"
            AnalyticsManager.PrintKind.COMBINED ->
                "Photo prints: ${summary.photoCopies}\nReceipt prints: ${summary.receiptCopies}\n" +
                    "Total prints: ${summary.combinedCopies}\n" +
                    "Photo sessions: ${summary.photoSessions}\nReceipt sessions: ${summary.receiptSessions}"
        }

        layoutBreakdownContainer.removeAllViews()
        val layouts = analytics.getLayoutBreakdown(selectedDate, kind)
        if (layouts.isEmpty()) {
            layoutBreakdownContainer.addView(TextView(this).apply {
                text = "No layout prints recorded for this day."
                setTextColor(Color.parseColor("#888888"))
                textSize = 14f
            })
        } else {
            val maxLayout = layouts.maxOf { it.count }
            layouts.forEach { stat ->
                layoutBreakdownContainer.addView(createLayoutRow(stat.label, stat.count, maxLayout))
            }
        }
    }

    private fun createLayoutRow(label: String, count: Int, max: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 16)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(Color.parseColor("#333333"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = count.toString()
            textSize = 15f
            setTextColor(Color.parseColor("#2E7D32"))
            gravity = Gravity.END
        })
        row.addView(header)
        val barTrack = View(this).apply {
            setBackgroundColor(Color.parseColor("#E0E0E0"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (8 * resources.displayMetrics.density).toInt()
            ).apply { topMargin = (6 * resources.displayMetrics.density).toInt() }
        }
        row.addView(barTrack)
        val barFill = View(this).apply {
            setBackgroundColor(
                if (kind == AnalyticsManager.PrintKind.PHOTO) Color.parseColor("#1565C0")
                else Color.parseColor("#43A047")
            )
            layoutParams = LinearLayout.LayoutParams(0, (8 * resources.displayMetrics.density).toInt()).apply {
                topMargin = (-8 * resources.displayMetrics.density).toInt()
                width = 0
            }
        }
        row.addView(barFill)
        row.post {
            val w = (barTrack.width * (if (max == 0) 0f else count.toFloat() / max)).toInt()
            barFill.layoutParams = (barFill.layoutParams as LinearLayout.LayoutParams).apply { width = w }
        }
        return row
    }

    private fun confirmResetToday() {
        val label = when (kind) {
            AnalyticsManager.PrintKind.PHOTO -> "today's photo prints"
            AnalyticsManager.PrintKind.RECEIPT -> "today's receipt prints"
            AnalyticsManager.PrintKind.COMBINED -> "today's photo and receipt prints"
        }
        AlertDialog.Builder(this)
            .setTitle("Reset today?")
            .setMessage("This clears $label and sessions for this tab.")
            .setPositiveButton("Reset") { _, _ ->
                analytics.resetTodayCopies(kind)
                Toast.makeText(this, "Today's prints reset", Toast.LENGTH_SHORT).show()
                refreshAll()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }
}
