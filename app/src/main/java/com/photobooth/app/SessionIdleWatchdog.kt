package com.photobooth.app

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import java.lang.ref.WeakReference

/**
 * Returns a mid-session guest screen to the home attract loop after no taps.
 */
object SessionIdleWatchdog : Application.ActivityLifecycleCallbacks {
    private val handler = Handler(Looper.getMainLooper())
    private var current: WeakReference<Activity>? = null
    private var holdCount = 0
    private var lastPingElapsed = 0L

    private val fireIdle = Runnable { goHome() }

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(this)
    }

    fun ping() {
        lastPingElapsed = SystemClock.elapsedRealtime()
        schedule()
    }

    fun hold() {
        holdCount++
        handler.removeCallbacks(fireIdle)
    }

    fun release() {
        holdCount = (holdCount - 1).coerceAtLeast(0)
        schedule()
    }

    private fun schedule() {
        handler.removeCallbacks(fireIdle)
        val activity = current?.get() ?: return
        if (!isGuestSession(activity)) return
        if (holdCount > 0) return
        val seconds = OperatorSettings.getIdleTimeoutSeconds(activity)
        if (seconds <= 0) return
        val remaining = seconds * 1000L
        handler.postDelayed(fireIdle, remaining)
    }

    private fun goHome() {
        val activity = current?.get() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        if (!isGuestSession(activity)) return
        if (holdCount > 0) return
        // Never interrupt an active print / QR wait — multi-copy jobs exceed the idle timeout.
        if (activity is PhotoPreviewActivity && activity.isPrintFlowBlockingIdle()) return
        holdCount = 0
        handler.removeCallbacks(fireIdle)
        val intent = Intent(activity, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(HomeActivity.EXTRA_ATTRACT_RESET, true)
        }
        activity.startActivity(intent)
    }

    private fun isGuestSession(activity: Activity): Boolean = when (activity) {
        is HomeActivity,
        is SettingsActivity,
        is AnalyticsActivity,
        is VoucherActivity,
        is DefaultBackgroundEditorActivity,
        is LicenseValidationActivity,
        is SelphyTemplateEditorActivity,
        is SelphyFilterEditorActivity,
        is MainActivity -> false
        is PhotoModeSelectionActivity -> !activity.isAdminChooserSession()
        else -> true
    }

    private fun wrapWindow(activity: Activity) {
        val window = activity.window ?: return
        val existing = window.callback ?: return
        if (existing is IdleWindowCallback) return
        window.callback = IdleWindowCallback(existing)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityStarted(activity: Activity) = Unit

    override fun onActivityResumed(activity: Activity) {
        current = WeakReference(activity)
        wrapWindow(activity)
        ping()
    }

    override fun onActivityPaused(activity: Activity) {
        if (current?.get() === activity) {
            handler.removeCallbacks(fireIdle)
        }
    }

    override fun onActivityStopped(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) {
        if (current?.get() === activity) current = null
    }

    private class IdleWindowCallback(
        private val wrapped: Window.Callback,
    ) : Window.Callback by wrapped {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) ping()
            return wrapped.dispatchTouchEvent(event)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) ping()
            return wrapped.dispatchKeyEvent(event)
        }
    }
}
