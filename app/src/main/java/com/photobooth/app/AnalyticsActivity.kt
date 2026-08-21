package com.photobooth.app

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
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
    private lateinit var todayVouchersUsedText: TextView
    private lateinit var totalVouchersText: TextView
    private lateinit var monthPrintsText: TextView
    private lateinit var sessionsTodayText: TextView
    private lateinit var voucherPriceInput: EditText
    private lateinit var currentVoucherPriceText: TextView
    private lateinit var todayRevenueText: TextView
    private lateinit var weekRevenueText: TextView
    private lateinit var monthRevenueText: TextView

    private lateinit var calendarView: AnalyticsCalendarView
    private lateinit var barChartView: AnalyticsBarChartView
    private lateinit var selectedDateTitle: TextView
    private lateinit var selectedDateDetails: TextView
    private lateinit var layoutBreakdownContainer: LinearLayout
    private lateinit var voucherStatsText: TextView
    private lateinit var monthLabel: TextView

    private var selectedDate: String = ""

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
        todayVouchersUsedText = findViewById(R.id.todayVouchersUsedText)
        totalVouchersText = findViewById(R.id.totalVouchersText)
        monthPrintsText = findViewById(R.id.monthPrintsText)
        sessionsTodayText = findViewById(R.id.sessionsTodayText)
        voucherPriceInput = findViewById(R.id.voucherPriceInput)
        currentVoucherPriceText = findViewById(R.id.currentVoucherPriceText)
        todayRevenueText = findViewById(R.id.todayRevenueText)
        weekRevenueText = findViewById(R.id.weekRevenueText)
        monthRevenueText = findViewById(R.id.monthRevenueText)

        calendarView = findViewById(R.id.analyticsCalendar)
        barChartView = findViewById(R.id.analyticsBarChart)
        selectedDateTitle = findViewById(R.id.selectedDateTitle)
        selectedDateDetails = findViewById(R.id.selectedDateDetails)
        layoutBreakdownContainer = findViewById(R.id.layoutBreakdownContainer)
        voucherStatsText = findViewById(R.id.voucherStatsText)
        monthLabel = findViewById(R.id.monthLabel)

        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }
    }

    private fun setupListeners() {
        findViewById<Button>(R.id.prevMonthButton).setOnClickListener {
            shiftMonth(-1)
        }
        findViewById<Button>(R.id.nextMonthButton).setOnClickListener {
            shiftMonth(1)
        }
        findViewById<Button>(R.id.resetTodayButton).setOnClickListener {
            confirmResetToday()
        }
        findViewById<Button>(R.id.saveVoucherPriceButton).setOnClickListener {
            saveVoucherPrice()
        }

        calendarView.onDateSelected = { date ->
            selectedDate = date
            updateSelectedDatePanel()
        }
    }

    private fun shiftMonth(delta: Int) {
        val cal = Calendar.getInstance()
        cal.set(calendarView.getYear(), calendarView.getMonth(), 1)
        cal.add(Calendar.MONTH, delta)
        calendarView.setMonth(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH))
        updateCalendar()
    }

    private fun refreshAll() {
        updateVoucherPriceUi()
        updateSummaryCards()
        updateRevenueCards()
        updateBarChart()
        updateCalendar()
        updateSelectedDatePanel()
        updateVoucherOverview()
    }

    private fun updateVoucherPriceUi() {
        voucherPriceInput.setText(AnalyticsManager.formatMoney(analytics.getVoucherPriceCents()))
        currentVoucherPriceText.text = "Current price: ${AnalyticsManager.formatMoney(analytics.getVoucherPriceCents())}"
    }

    private fun saveVoucherPrice() {
        val parsed = AnalyticsManager.parsePriceInput(voucherPriceInput.text?.toString().orEmpty())
        if (parsed == null) {
            Toast.makeText(this, "Enter a valid price (e.g. 0.00)", Toast.LENGTH_SHORT).show()
            return
        }
        analytics.setVoucherPrice(parsed)
        updateVoucherPriceUi()
        Toast.makeText(this, "Voucher price saved: ${AnalyticsManager.formatMoney(analytics.getVoucherPriceCents())}", Toast.LENGTH_SHORT).show()
    }

    private fun updateRevenueCards() {
        val today = analytics.getDaySummary(analytics.getCurrentDate())
        todayRevenueText.text = AnalyticsManager.formatMoney(today.voucherRevenueCents)
        weekRevenueText.text = AnalyticsManager.formatMoney(analytics.getWeekVoucherRevenueCents())
        monthRevenueText.text = AnalyticsManager.formatMoney(analytics.getMonthVoucherRevenueCents())
    }

    private fun updateSummaryCards() {
        val today = analytics.getDaySummary(analytics.getCurrentDate())
        val statusCounts = VoucherManager.countByStatus(this)
        val totalVouchers = VoucherManager.listAll(this).size

        todayPrintsText.text = today.photoCopies.toString()
        weekPrintsText.text = analytics.getWeekPhotoCopies().toString()
        monthPrintsText.text = analytics.getMonthPhotoCopies().toString()
        todayVouchersUsedText.text = today.voucherUsed.toString()
        sessionsTodayText.text = today.sessions.toString()
        totalVouchersText.text = buildString {
            append(totalVouchers)
            append(" (")
            append(statusCounts[VoucherManager.Status.USED] ?: 0)
            append(" used)")
        }
    }

    private fun updateBarChart() {
        val summaries = analytics.getLastNDaysSummaries(7)
        val colors = listOf(
            Color.parseColor("#43A047"),
            Color.parseColor("#66BB6A"),
            Color.parseColor("#81C784"),
            Color.parseColor("#A5D6A7"),
            Color.parseColor("#43A047"),
            Color.parseColor("#66BB6A"),
            Color.parseColor("#2E7D32")
        )
        val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
        val parseFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

        val bars = summaries.mapIndexed { i, summary ->
            val label = try {
                dayFmt.format(parseFmt.parse(summary.date)!!)
            } catch (_: Exception) {
                summary.date.takeLast(5)
            }
            AnalyticsBarChartView.Bar(label, summary.photoCopies, colors[i % colors.size])
        }
        barChartView.setData(bars)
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
            activityMap[dateStr] = analytics.getDaySummary(dateStr).totalActivity
        }

        val max = analytics.maxActivityInMonth(year, month)
        calendarView.setActivityData(activityMap, max)
        calendarView.setSelectedDate(selectedDate)
        monthLabel.text = monthFmt.format(cal.time)
    }

    private fun updateSelectedDatePanel() {
        val summary = analytics.getDaySummary(selectedDate)
        val displayFmt = SimpleDateFormat("EEEE, MMM d, yyyy", Locale.getDefault())
        val parseFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val title = try {
            displayFmt.format(parseFmt.parse(selectedDate)!!)
        } catch (_: Exception) {
            selectedDate
        }

        selectedDateTitle.text = title
        selectedDateDetails.text = buildString {
            append("Photo copies: ${summary.photoCopies}\n")
            append("Print sessions: ${summary.sessions}\n")
            append("Vouchers printed: ${summary.voucherPrinted}\n")
            append("Vouchers used: ${summary.voucherUsed}\n")
            append("Voucher revenue: ${AnalyticsManager.formatMoney(summary.voucherRevenueCents)}\n")
            append("Total activity: ${summary.totalActivity}")
        }

        layoutBreakdownContainer.removeAllViews()
        val layouts = analytics.getLayoutBreakdown(selectedDate)
        if (layouts.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No layout prints recorded for this day."
                setTextColor(Color.parseColor("#888888"))
                textSize = 14f
            }
            layoutBreakdownContainer.addView(empty)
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
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val name = TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(Color.parseColor("#333333"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val countText = TextView(this).apply {
            text = count.toString()
            textSize = 15f
            setTextColor(Color.parseColor("#2E7D32"))
            gravity = Gravity.END
        }
        header.addView(name)
        header.addView(countText)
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
            setBackgroundColor(Color.parseColor("#43A047"))
            val ratio = if (max == 0) 0f else count.toFloat() / max
            layoutParams = LinearLayout.LayoutParams(0, (8 * resources.displayMetrics.density).toInt()).apply {
                topMargin = (-8 * resources.displayMetrics.density).toInt()
                width = 0
            }
        }
        row.addView(barFill)
        row.post {
            val w = (barTrack.width * (if (max == 0) 0f else count.toFloat() / max)).toInt()
            barFill.layoutParams = (barFill.layoutParams as LinearLayout.LayoutParams).apply {
                width = w
            }
        }
        return row
    }

    private fun updateVoucherOverview() {
        val all = VoucherManager.listAll(this)
        val unused = all.count { it.status == VoucherManager.Status.UNUSED }
        val used = all.count { it.status == VoucherManager.Status.USED }
        val voided = all.count { it.status == VoucherManager.Status.VOID }
        val printed = VoucherManager.countPrinted(this)
        val paymentOn = VoucherManager.isPaymentEnabled(this)

        voucherStatsText.text = buildString {
            append("Total generated: ${all.size}\n")
            append("Unused: $unused  ·  Used: $used  ·  Void: $voided\n")
            append("Marked printed: $printed\n")
            append("Voucher payment: ${if (paymentOn) "ON" else "OFF"}\n")
            append("Price per voucher: ${AnalyticsManager.formatMoney(analytics.getVoucherPriceCents())}")
        }
    }

    private fun confirmResetToday() {
        AlertDialog.Builder(this)
            .setTitle("Reset today?")
            .setMessage("This resets today's photo print count, sessions, voucher tallies, and today's revenue. Voucher records are kept.")
            .setPositiveButton("Reset") { _, _ ->
                analytics.resetToday()
                Toast.makeText(this, "Today's analytics reset", Toast.LENGTH_SHORT).show()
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
