package com.photobooth.app

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * Full-screen 4R printing page: metallic slot animation, progress bar + percentage,
 * and a "Print X of Y" counter when more than one copy was requested.
 */
class SelphyPrintingOverlay(
    private val activity: AppCompatActivity,
    photo: Bitmap?,
    private val prefs: SharedPreferences,
    private val totalCopies: Int = 1,
    private val onPickFromGallery: () -> Unit,
) : FrameLayout(activity) {

    companion object {
        const val PREF_BG = "printing_bg_path"
        const val REQUEST_PICK_BG = 1005
        private const val READY_HOLD_MS = 1600L
        private const val PRINTING_SOFT_CAP = 92
        private const val PROGRESS_TICK_MS = 120L
        /** Typical CP1500 postcard time for one sheet over Wi-Fi. */
        private const val ESTIMATED_MS_PER_COPY = 55_000L
    }

    private enum class State { PRINTING, PROBLEM, READY }

    private val handler = Handler(Looper.getMainLooper())
    private val bgImage = ImageView(activity)
    private val printer = SelphyPrinterView(activity, photo)
    private val progressFill: View
    private val percentText: TextView
    private val copiesText: TextView
    private var state = State.PRINTING
    private var readyRunnable: Runnable? = null
    private var progressRunnable: Runnable? = null
    private var progressStart = 0L
    private var displayedPercent = 0
    private var currentCopy = 1
    private val copiesTotal = totalCopies.coerceAtLeast(1)

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = activity.getString(R.string.selphy_printing_title)

        // Template is a full-screen 611×1024 artboard — stretch to the display so slit %s stay aligned.
        bgImage.scaleType = ImageView.ScaleType.FIT_XY
        addView(
            bgImage,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        loadBackground()

        // Full-screen photo exit, aligned to the slot already drawn in bg_printing.
        addView(
            printer,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        copiesText = TextView(activity).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#6B7280"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            letterSpacing = 0.02f
            visibility = if (copiesTotal > 1) View.VISIBLE else View.GONE
        }
        column.addView(
            copiesText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        updateCopiesLabel()

        val track = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f).toFloat()
                setColor(0xFFE5E7EB.toInt())
            }
        }
        progressFill = View(activity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f).toFloat()
                setColor(0xFF111111.toInt())
            }
        }
        track.addView(
            progressFill,
            FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        val barWidth = (screenW * 0.48f).toInt().coerceIn(dp(140f), dp(240f))
        column.addView(track, LinearLayout.LayoutParams(barWidth, dp(6f)).apply {
            topMargin = if (copiesTotal > 1) dp(10f) else dp(6f)
        })

        percentText = TextView(activity).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#111111"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            letterSpacing = 0.10f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        column.addView(
            percentText,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10f) }
        )

        // Sit lower so the larger emerging print has room above the progress UI.
        addView(
            column,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.TOP
            ).apply {
                topMargin = (screenH * 0.60f).toInt()
            }
        )

        val back = ImageButton(activity).apply {
            alpha = 0f
            setBackgroundColor(Color.TRANSPARENT)
            setImageResource(android.R.drawable.ic_menu_revert)
            contentDescription = "Back"
            setOnClickListener {
                Toast.makeText(activity, R.string.selphy_printing_back_blocked, Toast.LENGTH_SHORT).show()
            }
        }
        addView(back, FrameLayout.LayoutParams(dp(48f), dp(48f), Gravity.TOP or Gravity.START).apply {
            topMargin = dp(8f)
            leftMargin = dp(8f)
        })
        val menu = ImageButton(activity).apply {
            alpha = 0f
            setBackgroundColor(Color.TRANSPARENT)
            setImageResource(android.R.drawable.ic_menu_more)
            contentDescription = "Menu"
            setOnClickListener { showBackgroundMenu() }
        }
        addView(menu, FrameLayout.LayoutParams(dp(48f), dp(48f), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(8f)
            rightMargin = dp(8f)
        })

        startProgressClimb()
    }

    private fun updateCopiesLabel() {
        if (copiesTotal <= 1) {
            copiesText.visibility = View.GONE
            return
        }
        copiesText.visibility = View.VISIBLE
        copiesText.text = when (state) {
            State.READY -> activity.getString(
                R.string.selphy_printing_copies_done,
                copiesTotal,
                copiesTotal
            )
            else -> activity.getString(
                R.string.selphy_printing_copies_progress,
                currentCopy.coerceAtMost(copiesTotal),
                copiesTotal
            )
        }
    }

    private fun setPercent(pct: Int) {
        val clamped = pct.coerceIn(0, 100)
        displayedPercent = clamped
        val lp = progressFill.layoutParams as FrameLayout.LayoutParams
        val trackW = (progressFill.parent as? View)?.width ?: 0
        if (trackW > 0) {
            lp.width = (trackW * (clamped / 100f)).toInt()
            progressFill.layoutParams = lp
        } else {
            progressFill.post {
                val w = (progressFill.parent as? View)?.width ?: return@post
                val fillLp = progressFill.layoutParams as FrameLayout.LayoutParams
                fillLp.width = (w * (displayedPercent / 100f)).toInt()
                progressFill.layoutParams = fillLp
            }
        }
        percentText.text = if (clamped >= 100) {
            activity.getString(R.string.selphy_printing_percent_done)
        } else {
            activity.getString(R.string.selphy_printing_percent, clamped)
        }
    }

    /**
     * Called when the direct-print job starts (or finishes) a specific copy.
     * [copyIndex] is 1-based; use values past [copiesTotal] only after the last sheet is done.
     */
    fun setCopyProgress(copyIndex: Int) {
        if (state == State.READY) return
        currentCopy = copyIndex.coerceIn(1, copiesTotal)
        progressStart = SystemClock.uptimeMillis()
        updateCopiesLabel()
        val floor = (((currentCopy - 1).toFloat() / copiesTotal) * 100f).toInt()
        if (displayedPercent < floor) setPercent(floor)
    }

    private fun startProgressClimb() {
        stopProgressClimb()
        progressStart = SystemClock.uptimeMillis()
        currentCopy = 1
        updateCopiesLabel()
        setPercent(0)
        val tick = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow || state == State.READY) return
                if (state == State.PRINTING) {
                    val elapsed = (SystemClock.uptimeMillis() - progressStart).toFloat()
                    val perCopy = ESTIMATED_MS_PER_COPY.toFloat()
                    val local = (elapsed / perCopy).coerceIn(0f, 1f)
                    val eased = 1f - (1f - local) * (1f - local)
                    val floor = (currentCopy - 1).toFloat() / copiesTotal
                    val span = 1f / copiesTotal
                    val overall = ((floor + span * eased) * 100f).toInt()
                    val capped = overall.coerceAtMost(
                        ((floor + span) * PRINTING_SOFT_CAP).toInt().coerceAtMost(PRINTING_SOFT_CAP)
                    )
                    if (capped > displayedPercent) setPercent(capped)
                }
                progressRunnable = this
                handler.postDelayed(this, PROGRESS_TICK_MS)
            }
        }
        progressRunnable = tick
        handler.post(tick)
    }

    private fun stopProgressClimb() {
        progressRunnable?.let { handler.removeCallbacks(it) }
        progressRunnable = null
    }

    fun loadBackground() {
        val overridePath = prefs.getString(PREF_BG, null)
        val path = EditedDefaultBackgrounds.resolvePath(activity, overridePath, EditedDefaultBackgrounds.PRINTING)
        EditedDefaultBackgrounds.applyToImageView(bgImage, activity, path, R.drawable.bg_printing)
    }

    private fun showBackgroundMenu() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.selphy_printing_bg_dialog_title)
            .setItems(arrayOf("Default Image", "Choose from Gallery")) { _, which ->
                when (which) {
                    0 -> {
                        prefs.edit().remove(PREF_BG).apply()
                        loadBackground()
                        Toast.makeText(activity, R.string.selphy_printing_bg_default, Toast.LENGTH_SHORT).show()
                    }
                    1 -> onPickFromGallery()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun setQrStatus(@Suppress("UNUSED_PARAMETER") preparing: Boolean?) = Unit

    fun showProblem(@Suppress("UNUSED_PARAMETER") message: String) {
        if (state == State.READY) return
        state = State.PROBLEM
        printer.setProblem()
    }

    fun clearProblem() {
        if (state != State.PROBLEM) return
        state = State.PRINTING
        printer.resume()
    }

    fun showReady(onDone: () -> Unit) {
        if (state == State.READY) return
        state = State.READY
        stopProgressClimb()
        currentCopy = copiesTotal
        updateCopiesLabel()
        setPercent(100)
        printer.setReady()
        val r = Runnable { if (isAttachedToWindow) onDone() }
        readyRunnable = r
        handler.postDelayed(r, READY_HOLD_MS)
    }

    fun fadeIn() {
        alpha = 0f
        animate().alpha(1f).setDuration(300L).start()
    }

    fun dismiss(animated: Boolean) {
        stopProgressClimb()
        readyRunnable?.let { handler.removeCallbacks(it) }
        readyRunnable = null
        val remove = { (parent as? ViewGroup)?.removeView(this); Unit }
        if (animated && isAttachedToWindow) {
            animate().alpha(0f).setDuration(250L).withEndAction { remove() }.start()
        } else {
            animate().cancel()
            remove()
        }
    }

    override fun onDetachedFromWindow() {
        stopProgressClimb()
        readyRunnable?.let { handler.removeCallbacks(it) }
        readyRunnable = null
        super.onDetachedFromWindow()
    }
}
