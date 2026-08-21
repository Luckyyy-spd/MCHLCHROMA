package com.photobooth.app

import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tracks daily print counts in SharedPreferences.
 *
 * Extracted from PhotoPreviewActivity to follow single-responsibility principle.
 */
class PrintCounterManager(private val prefs: SharedPreferences) {

    companion object {
        private const val HISTORY_KEY = "print_count_dates"
    }

    /** Returns today's date as yyyy-MM-dd. */
    fun getCurrentDate(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        return sdf.format(Date())
    }

    /** Increments today's print counter by [count]. */
    fun incrementPrintCounter(count: Int = 1) {
        val date = getCurrentDate()
        val key = "print_count_$date"
        val current = prefs.getInt(key, 0)
        prefs.edit().putInt(key, current + count).apply()

        // Store date in history list (comma-separated)
        val history = prefs.getString(HISTORY_KEY, "") ?: ""
        if (!history.contains(date)) {
            val updated = if (history.isEmpty()) date else "$history,$date"
            prefs.edit().putString(HISTORY_KEY, updated).apply()
        }
    }

    /** Returns the print count for a specific [date] (yyyy-MM-dd). */
    fun getPrintCounter(date: String): Int {
        return prefs.getInt("print_count_$date", 0)
    }

    /** Returns all dates and their print counts. */
    fun getAllPrintCounters(): Map<String, Int> {
        val history = prefs.getString(HISTORY_KEY, "") ?: ""
        val dates = if (history.isEmpty()) emptyList() else history.split(",")
        return dates.filter { it.isNotEmpty() }.associateWith { getPrintCounter(it) }
    }

    /** Resets today's print counter to 0. */
    fun resetCurrentCounter() {
        val date = getCurrentDate()
        prefs.edit().putInt("print_count_$date", 0).apply()
    }
}
