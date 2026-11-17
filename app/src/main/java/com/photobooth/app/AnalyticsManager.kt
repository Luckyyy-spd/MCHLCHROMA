package com.photobooth.app

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Tracks photobooth analytics: daily photo vs receipt prints, layout breakdown, sessions.
 * Legacy mixed print counts are migrated onto receipt so history is not lost.
 */
class AnalyticsManager(context: Context) {

    private val printPrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_PRINT, Context.MODE_PRIVATE)
    private val analyticsPrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_ANALYTICS, Context.MODE_PRIVATE)
    private val printCounter = PrintCounterManager(printPrefs)

    enum class PrintSource { SESSION, REPRINT }

    enum class PrintKind { PHOTO, RECEIPT, COMBINED }

    data class DaySummary(
        val date: String,
        val photoCopies: Int,
        val receiptCopies: Int,
        val photoSessions: Int,
        val receiptSessions: Int,
    ) {
        val combinedCopies: Int get() = photoCopies + receiptCopies
        val combinedSessions: Int get() = photoSessions + receiptSessions
        val totalActivity: Int get() = combinedCopies

        fun copies(kind: PrintKind): Int = when (kind) {
            PrintKind.PHOTO -> photoCopies
            PrintKind.RECEIPT -> receiptCopies
            PrintKind.COMBINED -> combinedCopies
        }

        fun sessions(kind: PrintKind): Int = when (kind) {
            PrintKind.PHOTO -> photoSessions
            PrintKind.RECEIPT -> receiptSessions
            PrintKind.COMBINED -> combinedSessions
        }
    }

    data class LayoutStat(val layoutId: String, val label: String, val count: Int)

    init {
        migrateLegacySplitIfNeeded()
    }

    companion object {
        private const val PREFS_PRINT = "printer_prefs"
        private const val PREFS_ANALYTICS = "analytics_prefs"
        private const val HISTORY_KEY = "analytics_dates"
        private const val MIGRATED_SPLIT = "migrated_split_prints"

        val LAYOUT_IDS = listOf("single", "2x2", "trio", "4x2", "reprint")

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

    fun recordPrint(
        copies: Int,
        layoutMode: String,
        photoMode: Boolean,
        source: PrintSource = PrintSource.SESSION,
    ) {
        if (copies <= 0) return
        val date = getCurrentDate()
        val kind = if (photoMode) PrintKind.PHOTO else PrintKind.RECEIPT
        incrementInt(printPrefs, copiesKey(date, kind), copies)
        trackDate(date)

        val layout = if (source == PrintSource.REPRINT) "reprint" else normalizeLayoutMode(layoutMode)
        incrementInt(analyticsPrefs, layoutKey(date, layout, kind), copies)
        incrementInt(analyticsPrefs, sessionKey(date, kind), 1)
    }

    /** @deprecated Use [recordPrint]. Kept for older call sites. */
    fun recordPhotoPrint(copies: Int, layoutMode: String, source: PrintSource = PrintSource.SESSION) {
        recordPrint(copies, layoutMode, photoMode = false, source)
    }

    fun recordVoucherPrinted(count: Int = 1) {
        if (count <= 0) return
        trackDate(getCurrentDate())
        incrementInt(analyticsPrefs, voucherPrintedKey(getCurrentDate()), count)
    }

    fun recordVoucherUsed(count: Int = 1) {
        if (count <= 0) return
        trackDate(getCurrentDate())
        incrementInt(analyticsPrefs, voucherUsedKey(getCurrentDate()), count)
    }

    fun recordQrPaid(cents: Int) {
        val date = getCurrentDate()
        trackDate(date)
        incrementInt(analyticsPrefs, qrPaidKey(date), 1)
        if (cents > 0) {
            incrementLong(analyticsPrefs, qrRevenueKey(date), cents.toLong())
        }
    }

    fun getCopies(date: String, kind: PrintKind): Int = when (kind) {
        PrintKind.PHOTO -> printPrefs.getInt(copiesKey(date, PrintKind.PHOTO), 0)
        PrintKind.RECEIPT -> printPrefs.getInt(copiesKey(date, PrintKind.RECEIPT), 0)
        PrintKind.COMBINED ->
            printPrefs.getInt(copiesKey(date, PrintKind.PHOTO), 0) +
                printPrefs.getInt(copiesKey(date, PrintKind.RECEIPT), 0)
    }

    fun getPhotoCopies(date: String): Int = getCopies(date, PrintKind.PHOTO)

    fun getReceiptCopies(date: String): Int = getCopies(date, PrintKind.RECEIPT)

    fun getSessions(date: String, kind: PrintKind = PrintKind.COMBINED): Int = when (kind) {
        PrintKind.PHOTO -> analyticsPrefs.getInt(sessionKey(date, PrintKind.PHOTO), 0)
        PrintKind.RECEIPT -> analyticsPrefs.getInt(sessionKey(date, PrintKind.RECEIPT), 0)
        PrintKind.COMBINED ->
            analyticsPrefs.getInt(sessionKey(date, PrintKind.PHOTO), 0) +
                analyticsPrefs.getInt(sessionKey(date, PrintKind.RECEIPT), 0)
    }

    fun getDaySummary(date: String): DaySummary = DaySummary(
        date = date,
        photoCopies = getCopies(date, PrintKind.PHOTO),
        receiptCopies = getCopies(date, PrintKind.RECEIPT),
        photoSessions = getSessions(date, PrintKind.PHOTO),
        receiptSessions = getSessions(date, PrintKind.RECEIPT),
    )

    fun getLayoutBreakdown(date: String, kind: PrintKind): List<LayoutStat> {
        return LAYOUT_IDS.map { id ->
            val count = when (kind) {
                PrintKind.PHOTO -> analyticsPrefs.getInt(layoutKey(date, id, PrintKind.PHOTO), 0)
                PrintKind.RECEIPT -> analyticsPrefs.getInt(layoutKey(date, id, PrintKind.RECEIPT), 0)
                PrintKind.COMBINED ->
                    analyticsPrefs.getInt(layoutKey(date, id, PrintKind.PHOTO), 0) +
                        analyticsPrefs.getInt(layoutKey(date, id, PrintKind.RECEIPT), 0)
            }
            LayoutStat(id, layoutLabel(id), count)
        }.filter { it.count > 0 }
    }

    fun getLayoutBreakdown(date: String): List<LayoutStat> =
        getLayoutBreakdown(date, PrintKind.COMBINED)

    fun getAllTrackedDates(): List<String> {
        val history = analyticsPrefs.getString(HISTORY_KEY, "") ?: ""
        val fromHistory = if (history.isEmpty()) emptyList() else history.split(",")
        val fromPrint = printCounter.getAllPrintCounters().keys
        val fromSplit = printPrefs.all.keys.mapNotNull { key ->
            when {
                key.startsWith("print_count_photo_") -> key.removePrefix("print_count_photo_")
                key.startsWith("print_count_receipt_") -> key.removePrefix("print_count_receipt_")
                else -> null
            }
        }
        return (fromHistory + fromPrint + fromSplit).filter { it.isNotEmpty() }.distinct().sortedDescending()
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

    fun getWeekCopies(kind: PrintKind): Int =
        getLastNDaysSummaries(7).sumOf { it.copies(kind) }

    fun getWeekPhotoCopies(): Int = getWeekCopies(PrintKind.PHOTO)

    fun getMonthCopies(kind: PrintKind): Int {
        val cal = Calendar.getInstance()
        val month = cal.get(Calendar.MONTH)
        val year = cal.get(Calendar.YEAR)
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return getAllTrackedDates().sumOf { dateStr ->
            try {
                val d = sdf.parse(dateStr) ?: return@sumOf 0
                cal.time = d
                if (cal.get(Calendar.MONTH) == month && cal.get(Calendar.YEAR) == year) {
                    getCopies(dateStr, kind)
                } else 0
            } catch (_: Exception) {
                0
            }
        }
    }

    fun getMonthPhotoCopies(): Int = getMonthCopies(PrintKind.PHOTO)

    fun resetTodayCopies(kind: PrintKind) {
        val date = getCurrentDate()
        val editor = printPrefs.edit()
        val analyticsEditor = analyticsPrefs.edit()
        when (kind) {
            PrintKind.PHOTO -> {
                editor.putInt(copiesKey(date, PrintKind.PHOTO), 0)
                analyticsEditor.remove(sessionKey(date, PrintKind.PHOTO))
                LAYOUT_IDS.forEach { analyticsEditor.remove(layoutKey(date, it, PrintKind.PHOTO)) }
            }
            PrintKind.RECEIPT -> {
                editor.putInt(copiesKey(date, PrintKind.RECEIPT), 0)
                analyticsEditor.remove(sessionKey(date, PrintKind.RECEIPT))
                LAYOUT_IDS.forEach { analyticsEditor.remove(layoutKey(date, it, PrintKind.RECEIPT)) }
            }
            PrintKind.COMBINED -> {
                editor.putInt(copiesKey(date, PrintKind.PHOTO), 0)
                editor.putInt(copiesKey(date, PrintKind.RECEIPT), 0)
                analyticsEditor.remove(sessionKey(date, PrintKind.PHOTO))
                    .remove(sessionKey(date, PrintKind.RECEIPT))
                LAYOUT_IDS.forEach { id ->
                    analyticsEditor.remove(layoutKey(date, id, PrintKind.PHOTO))
                    analyticsEditor.remove(layoutKey(date, id, PrintKind.RECEIPT))
                }
                printCounter.resetCurrentCounter()
            }
        }
        editor.apply()
        analyticsEditor.apply()
    }

    fun resetTodayPhotoCopies() = resetTodayCopies(PrintKind.PHOTO)

    fun getPreviousDayDate(): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return sdf.format(cal.time)
    }

    fun getPreviousDayCopies(kind: PrintKind): Int = getCopies(getPreviousDayDate(), kind)

    fun getPreviousDayPhotoCopies(): Int = getPreviousDayCopies(PrintKind.PHOTO)

    fun resetToday() = resetTodayCopies(PrintKind.COMBINED)

    fun maxActivityInMonth(year: Int, month: Int, kind: PrintKind = PrintKind.COMBINED): Int {
        val cal = Calendar.getInstance()
        cal.set(year, month, 1)
        val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        var max = 0
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        for (day in 1..maxDay) {
            cal.set(year, month, day)
            max = maxOf(max, getDaySummary(sdf.format(cal.time)).copies(kind))
        }
        return max
    }

    private fun migrateLegacySplitIfNeeded() {
        if (analyticsPrefs.getBoolean(MIGRATED_SPLIT, false)) return
        val editor = printPrefs.edit()
        val analyticsEditor = analyticsPrefs.edit()
        printCounter.getAllPrintCounters().forEach { (date, count) ->
            if (count > 0) {
                editor.putInt(copiesKey(date, PrintKind.RECEIPT), count)
            }
        }
        getAllTrackedDates().forEach { date ->
            val legacySessions = analyticsPrefs.getInt("sessions_$date", 0)
            if (legacySessions > 0) {
                analyticsEditor.putInt(sessionKey(date, PrintKind.RECEIPT), legacySessions)
            }
            LAYOUT_IDS.forEach { id ->
                val legacyLayout = analyticsPrefs.getInt("layout_${date}_$id", 0)
                if (legacyLayout > 0) {
                    analyticsEditor.putInt(layoutKey(date, id, PrintKind.RECEIPT), legacyLayout)
                }
            }
        }
        editor.apply()
        analyticsEditor.putBoolean(MIGRATED_SPLIT, true).apply()
    }

    private fun trackDate(date: String) {
        val history = analyticsPrefs.getString(HISTORY_KEY, "") ?: ""
        if (!history.contains(date)) {
            val updated = if (history.isEmpty()) date else "$history,$date"
            analyticsPrefs.edit().putString(HISTORY_KEY, updated).apply()
        }
        val printHistory = printPrefs.getString("print_count_dates", "") ?: ""
        if (!printHistory.contains(date)) {
            val updated = if (printHistory.isEmpty()) date else "$printHistory,$date"
            printPrefs.edit().putString("print_count_dates", updated).apply()
        }
    }

    private fun incrementInt(prefs: SharedPreferences, key: String, delta: Int) {
        prefs.edit().putInt(key, prefs.getInt(key, 0) + delta).apply()
    }

    private fun incrementLong(prefs: SharedPreferences, key: String, delta: Long) {
        prefs.edit().putLong(key, prefs.getLong(key, 0L) + delta).apply()
    }

    private fun copiesKey(date: String, kind: PrintKind) =
        "print_count_${kind.name.lowercase()}_$date"

    private fun layoutKey(date: String, layout: String, kind: PrintKind) =
        "layout_${kind.name.lowercase()}_${date}_$layout"

    private fun sessionKey(date: String, kind: PrintKind) =
        "sessions_${kind.name.lowercase()}_$date"

    private fun voucherPrintedKey(date: String) = "voucher_printed_$date"
    private fun voucherUsedKey(date: String) = "voucher_used_$date"
    private fun qrPaidKey(date: String) = "qr_paid_$date"
    private fun qrRevenueKey(date: String) = "qr_revenue_$date"
}
