package com.photobooth.app

import android.content.Context
import android.content.SharedPreferences

/**
 * Operator hub settings: exit PIN, kiosk lock, digital GIF.
 * Admin password lives in [VoucherManager] (default @Admin123).
 */
object OperatorSettings {
    const val DEFAULT_EXIT_PIN = "0000"

    private const val PREFS = "operator_settings"
    private const val KEY_EXIT_PIN = "exit_pin"
    private const val KEY_GIF_ENABLED = "digital_gif_enabled"
    private const val KEY_WEBSITE_TEMPLATE_GIF = "website_template_gif"
    private const val KEY_KIOSK_LOCK = "kiosk_lock_enabled"
    private const val KEY_TEST_MODE = "digital_test_mode"
    private const val KEY_IDLE_SECONDS = "idle_timeout_seconds"
    private const val KEY_TEMPLATE_PICKER = "template_picker_style"
    private const val KEY_FILTER_PICKER = "filter_picker_style"
    const val DEFAULT_IDLE_SECONDS = 90
    const val TEMPLATE_PICKER_GRID = "grid"
    const val TEMPLATE_PICKER_SCROLL = "scroll"
    const val FILTER_PICKER_GRID = "grid"
    const val FILTER_PICKER_SCROLL = "scroll"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getExitPin(context: Context): String =
        prefs(context).getString(KEY_EXIT_PIN, DEFAULT_EXIT_PIN)?.trim().orEmpty()
            .ifBlank { DEFAULT_EXIT_PIN }

    fun setExitPin(context: Context, pin: String) {
        val cleaned = pin.trim()
        prefs(context).edit().putString(KEY_EXIT_PIN, cleaned.ifBlank { DEFAULT_EXIT_PIN }).apply()
    }

    fun verifyExitPin(context: Context, input: String): Boolean =
        input.trim() == getExitPin(context)

    fun isGifEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GIF_ENABLED, true)

    fun setGifEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_GIF_ENABLED, enabled).apply()
    }

    fun isLoopEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WEBSITE_TEMPLATE_GIF, false)

    fun setLoopEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WEBSITE_TEMPLATE_GIF, enabled).apply()
    }

    fun isKioskLockEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_KIOSK_LOCK, true)

    fun setKioskLockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_KIOSK_LOCK, enabled).apply()
    }

    /**
     * Test mode (simulated 4R print, no printer). While this is false the Settings switch is hidden and any
     * previously saved "on" value is ignored. Set to false again for production builds.
     */
    const val TEST_MODE_AVAILABLE = true

    fun isTestMode(context: Context): Boolean =
        TEST_MODE_AVAILABLE && prefs(context).getBoolean(KEY_TEST_MODE, false)

    fun setTestMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_TEST_MODE, enabled).apply()
    }

    fun getIdleTimeoutSeconds(context: Context): Int =
        prefs(context).getInt(KEY_IDLE_SECONDS, DEFAULT_IDLE_SECONDS).coerceAtLeast(0)

    fun setIdleTimeoutSeconds(context: Context, seconds: Int) {
        prefs(context).edit().putInt(KEY_IDLE_SECONDS, seconds.coerceAtLeast(0)).apply()
    }

    fun getTemplatePickerStyle(context: Context): String {
        val raw = prefs(context).getString(KEY_TEMPLATE_PICKER, TEMPLATE_PICKER_SCROLL)
        return if (raw == TEMPLATE_PICKER_GRID) TEMPLATE_PICKER_GRID else TEMPLATE_PICKER_SCROLL
    }

    fun setTemplatePickerStyle(context: Context, style: String) {
        val value = if (style == TEMPLATE_PICKER_SCROLL) TEMPLATE_PICKER_SCROLL else TEMPLATE_PICKER_GRID
        prefs(context).edit().putString(KEY_TEMPLATE_PICKER, value).apply()
    }

    fun isTemplatePickerScrollable(context: Context): Boolean =
        getTemplatePickerStyle(context) == TEMPLATE_PICKER_SCROLL

    fun getFilterPickerStyle(context: Context): String {
        val raw = prefs(context).getString(KEY_FILTER_PICKER, FILTER_PICKER_SCROLL)
        return if (raw == FILTER_PICKER_GRID) FILTER_PICKER_GRID else FILTER_PICKER_SCROLL
    }

    fun setFilterPickerStyle(context: Context, style: String) {
        val value = if (style == FILTER_PICKER_SCROLL) FILTER_PICKER_SCROLL else FILTER_PICKER_GRID
        prefs(context).edit().putString(KEY_FILTER_PICKER, value).apply()
    }

    fun isFilterPickerScrollable(context: Context): Boolean =
        getFilterPickerStyle(context) == FILTER_PICKER_SCROLL
}
