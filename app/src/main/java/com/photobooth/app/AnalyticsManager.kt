package com.photobooth.app

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Tracks photobooth analytics: daily prints, layout breakdown, voucher prints/usage, sessions.
 * Photo print totals remain compatible with [PrintCounterManager] keys in printer_prefs.
 */
class AnalyticsManager(context: Context) {

    private val printPrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_PRINT, Context.MODE_PRIVATE)
    private val analyticsPrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_ANALYTICS, Context.MODE_PRIVATE)
    private val printCounter = PrintCounterManager(printPrefs)

    enum class PrintSource { SESSION, REPRINT }

    data class DaySummary(
        val date: String,
        val photoCopies: Int,
        val sessions: Int,
        val voucherPrinted: Int,
        val voucherUsed: Int,
        val voucherRevenueCents: Long,
        val totalActivity: Int
    ) {
        val totalPrints: Int get() = photoCopies + voucherPrinted
    }

    data class LayoutStat(val layoutId: String, val label: String, val count: Int)

    companion object {
        private const val PREFS_PRINT = "printer_prefs"
        private const val PREFS_ANALYTICS = "analytics_prefs"
        private const val HISTORY_KEY = "analytics_dates"
        private const val KEY_VOUCHER_PRICE_CENTS = "voucher_price_cents"

        val LAYOUT_IDS = listOf("single", "2x2", "trio", "4x2", "reprint")

        fun formatMoney(cents: Long): String =
            String.format(Locale.getDefault(), "%.2f", cents / 100.0)

        fun parsePriceInput(input: String): Double? {
            val trimmed = input.trim().replace(",", "")
            if (trimmed.isEmpty()) return 0.0
            val value = trimmed.toDoubleOrNull() ?: return null
            return if (value >= 0) value else null
        }

        fun layoutLabel(layoutId: String): String = when (layoutId) {
            "single" -> "Solo"
            "2x2" -> "Classic 4"
            "trio" -> "Trio"
            "4x2" -> "Twin Strip"
            "reprint" -> "Reprint"
            else -> layoutId
        }

        fun normalizeLayoutMode(raw: String?): String {
            val mode = raw?.trim().orEmpty().ifEmpty { "single" }
            return when (mode) {
                "duo" -> "trio"
                "classic4" -> "2x2"
                else -> mode
            }
        }
    }

    fun getCurrentDate(): String = printCounter.getCurrentDate()

    fun recordPhotoPrint(copies: Int, layoutMode: String, source: PrintSource = PrintSource.SESSION) {
        if (copies <= 0) return
        val date = getCurrentDate()
        printCounter.incrementPrintCounter(copies)
        trackDate(date)

        val layout = if (source == PrintSource.REPRINT) "reprint" else normalizeLayoutMode(layoutMode)
        incrementInt(analyticsPrefs, layoutKey(date, layout), copies)
        incrementInt(analyticsPrefs, sessionKey(date), 1)
    }

    fun recordVoucherPrinted(count: Int = 1) {
        if (count <= 0) return
        val date = getCurrentDate()
        trackDate(date)
        incrementInt(analyticsPrefs, voucherPrintedKey(date), count)
    }

    fun getVoucherPriceCents(): Long =
        analyticsPrefs.getLong(KEY_VOUCHER_PRICE_CENTS, 0L)

    fun getVoucherPrice(): Double = getVoucherPriceCents() / 100.0

    fun setVoucherPrice(amount: Double) {
        val cents = kotlin.math.round(amount * 100).toLong().coerceAtLeast(0)
        analyticsPrefs.edit().putLong(KEY_VOUCHER_PRICE_CENTS, cents).apply()
    }

    fun recordVoucherUsed(count: Int = 1) {
        if (count <= 0) return
        val date = getCurrentDate()
        trackDate(date)
        incrementInt(analyticsPrefs, voucherUsedKey(date), count)
        val revenueCents = getVoucherPriceCents() * count
        if (revenueCents > 0) {
            incrementLong(analyticsPrefs, voucherRevenueKey(date), revenueCents)
        }
    }

    fun getPhotoCopies(date: String): Int = printCounter.getPrintCounter(date)

    fun getSessions(date: String): Int = analyticsPrefs.getInt(sessionKey(date), 0)

    fun getVoucherPrinted(date: String): Int = analyticsPrefs.getInt(voucherPrintedKey(date), 0)

    fun getVoucherUsed(date: String): Int = analyticsPrefs.getInt(voucherUsedKey(date), 0)

    fun getVoucherRevenueCents(date: String): Long =
        analyticsPrefs.getLong(voucherRevenueKey(date), 0L)

    fun getDaySummary(date: String): DaySummary {
        val photo = getPhotoCopies(date)
        val voucherPrinted = getVoucherPrinted(date)
        val voucherUsed = getVoucherUsed(date)
        val sessions = getSessions(date)
        val revenueCents = getVoucherRevenueCents(date)
        return DaySummary(
            date = date,
            photoCopies = photo,
            sessions = sessions,
            voucherPrinted = voucherPrinted,
            voucherUsed = voucherUsed,
            voucherRevenueCents = revenueCents,
            totalActivity = photo + voucherPrinted + voucherUsed
        )
    }

    fun getLayoutBreakdown(date: String): List<LayoutStat> {
        return LAYOUT_IDS.map { id ->
            LayoutStat(id, layoutLabel(id), analyticsPrefs.getInt(layoutKey(date, id), 0))
        }.filter { it.count > 0 }
    }

    fun getAllTrackedDates(): List<String> {
        val history = analyticsPrefs.getString(HISTORY_KEY, "") ?: ""
        val fromHistory = if (history.isEmpty()) emptyList() else history.split(",")
        val fromPrint = printCounter.getAllPrintCounters().keys
        return (fromHistory + fromPrint).filter { it.isNotEmpty() }.distinct().sortedDescending()
    }

    fun getLastNDaysSummaries(days: Int): List<DaySummary> {
        val cal = Calendar.getInstance()
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return (0 until days).map { offset ->
            cal.time = Date()
            cal.add(Calendar.DAY_OF_YEAR, -((days - 1) - offset))
            getDaySummary(sdf.format(cal.time))
        }
    }

    fun getWeekPhotoCopies(): Int =
        getLastNDaysSummaries(7).sumOf { it.photoCopies }

    fun getWeekVoucherRevenueCents(): Long =
        getLastNDaysSummaries(7).sumOf { it.voucherRevenueCents }

    fun getMonthVoucherRevenueCents(): Long {
        val cal = Calendar.getInstance()
        val month = cal.get(Calendar.MONTH)
        val year = cal.get(Calendar.YEAR)
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return getAllTrackedDates().sumOf { dateStr ->
            try {
                val d = sdf.parse(dateStr) ?: return@sumOf 0L
                cal.time = d
                if (cal.get(Calendar.MONTH) == month && cal.get(Calendar.YEAR) == year) {
                    getVoucherRevenueCents(dateStr)
                } else 0L
            } catch (_: Exception) {
                0L
            }
        }
    }

    fun getMonthPhotoCopies(): Int {
        val cal = Calendar.getInstance()
        val month = cal.get(Calendar.MONTH)
        val year = cal.get(Calendar.YEAR)
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return getAllTrackedDates().sumOf { dateStr ->
            try {
                val d = sdf.parse(dateStr) ?: return@sumOf 0
                cal.time = d
                if (cal.get(Calendar.MONTH) == month && cal.get(Calendar.YEAR) == year) {
                    getPhotoCopies(dateStr)
                } else 0
            } catch (_: Exception) {
                0
            }
        }
    }

    /** Resets today's photo print copies only (not voucher tallies). */
    fun resetTodayPhotoCopies() {
        printCounter.resetCurrentCounter()
        val date = getCurrentDate()
        analyticsPrefs.edit().remove(sessionKey(date)).apply()
        LAYOUT_IDS.forEach { analyticsPrefs.edit().remove(layoutKey(date, it)).apply() }
    }

    fun getPreviousDayDate(): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return sdf.format(cal.time)
    }

    fun getPreviousDayPhotoCopies(): Int = getPhotoCopies(getPreviousDayDate())

    fun resetToday() {
        val date = getCurrentDate()
        printCounter.resetCurrentCounter()
        analyticsPrefs.edit()
            .remove(sessionKey(date))
            .remove(voucherPrintedKey(date))
            .remove(voucherUsedKey(date))
            .remove(voucherRevenueKey(date))
            .apply()
        LAYOUT_IDS.forEach { analyticsPrefs.edit().remove(layoutKey(date, it)).apply() }
    }

    fun maxActivityInMonth(year: Int, month: Int): Int {
        val cal = Calendar.getInstance()
        cal.set(year, month, 1)
        val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        var max = 0
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        for (day in 1..maxDay) {
            cal.set(year, month, day)
            val summary = getDaySummary(sdf.format(cal.time))
            max = maxOf(max, summary.totalActivity)
        }
        return max
    }

    private fun trackDate(date: String) {
        val history = analyticsPrefs.getString(HISTORY_KEY, "") ?: ""
        if (!history.contains(date)) {
            val updated = if (history.isEmpty()) date else "$history,$date"
            analyticsPrefs.edit().putString(HISTORY_KEY, updated).apply()
        }
    }

    private fun incrementInt(prefs: SharedPreferences, key: String, delta: Int) {
        prefs.edit().putInt(key, prefs.getInt(key, 0) + delta).apply()
    }

    private fun incrementLong(prefs: SharedPreferences, key: String, delta: Long) {
        prefs.edit().putLong(key, prefs.getLong(key, 0L) + delta).apply()
    }

    private fun layoutKey(date: String, layout: String) = "layout_${date}_$layout"
    private fun sessionKey(date: String) = "sessions_$date"
    private fun voucherPrintedKey(date: String) = "voucher_printed_$date"
    private fun voucherUsedKey(date: String) = "voucher_used_$date"
    private fun voucherRevenueKey(date: String) = "voucher_revenue_$date"
}
