package com.photobooth.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Operator view of the cloud upload queue (the photos behind each guest QR code): what is waiting,
 * what is uploading right now (with progress), what failed and why — with retry / discard buttons.
 */
class UploadQueueActivity : AppCompatActivity() {

    private lateinit var summaryView: TextView
    private lateinit var netView: TextView
    private lateinit var list: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            reload()
            handler.postDelayed(this, 1500)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FAFAFA"))
        }

        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        bar.addView(Button(this).apply {
            text = getString(R.string.selphy_editor_back)
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.rounded_button_green)
            setOnClickListener { finish() }
        })
        bar.addView(TextView(this).apply {
            text = "Upload queue"
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(Button(this).apply {
            text = "Retry all"
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.rounded_button_green)
            setOnClickListener {
                runInBackground(this@UploadQueueActivity) { QrUploadQueue.retryAll(it) }
                Toast.makeText(this@UploadQueueActivity, "Retrying all uploads", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(bar)

        netView = TextView(this).apply {
            textSize = 14f
            setPadding(dp(24), dp(4), dp(24), 0)
        }
        summaryView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#666666"))
            setPadding(dp(24), dp(2), dp(24), dp(10))
        }
        root.addView(netView)
        root.addView(summaryView)

        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(28))
        }
        root.addView(
            ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun runInBackground(ctx: android.content.Context, work: (android.content.Context) -> Unit) {
        val app = ctx.applicationContext
        Thread({
            try {
                work(app)
            } catch (_: Exception) {
            }
        }, "upload-queue-action").apply {
            isDaemon = true
            start()
        }
    }

    private fun reload() {
        val app = applicationContext
        Thread({
            val items = try {
                QrUploadQueue.snapshot(app)
            } catch (_: Exception) {
                emptyList()
            }
            val online = QrUploadQueue.isOnline(app)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) render(items, online)
            }
        }, "upload-queue-load").apply {
            isDaemon = true
            start()
        }
    }

    private fun render(items: List<QrUploadQueue.SessionStatus>, online: Boolean) {
        netView.text = if (online) "Internet: connected" else "Internet: NOT connected - uploads will resume automatically"
        netView.setTextColor(Color.parseColor(if (online) "#2E7D32" else "#C62828"))
        val total = items.sumOf { it.sizeBytes }
        summaryView.text = if (items.isEmpty()) {
            "Nothing waiting. Every guest QR code is fully uploaded."
        } else {
            "${items.size} waiting - ${mb(total)} still on this device. Oldest uploads first, one at a time."
        }

        list.removeAllViews()
        items.forEach { list.addView(card(it, online)) }
    }

    private fun card(s: QrUploadQueue.SessionStatus, online: Boolean): View {
        val (statusText, color) = describe(s, online)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#E0E0E0"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }

        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "Session ...${s.id.takeLast(6)}"
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#111111"))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(this).apply {
            text = "${clock(s.createdMs)} (${ago(s.createdMs)})"
            textSize = 12f
            setTextColor(Color.parseColor("#777777"))
        })
        card.addView(head)

        card.addView(TextView(this).apply {
            text = statusText
            textSize = 14f
            setTextColor(color)
            setPadding(0, dp(6), 0, dp(2))
        })

        if (s.state == QrUploadQueue.STATE_UPLOADING) {
            card.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                if (s.bytesTotal > 0) {
                    isIndeterminate = false
                    max = 1000
                    progress = (s.bytesDone * 1000 / s.bytesTotal).toInt().coerceIn(0, 1000)
                } else {
                    isIndeterminate = true
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            })
        }

        card.addView(TextView(this).apply {
            text = "${mb(s.sizeBytes)} on device" + if (s.pageReady) " - guest page is live" else " - guest page not live yet"
            textSize = 12f
            setTextColor(Color.parseColor("#888888"))
        })

        val buttons = LinearLayout(this).apply {
            gravity = Gravity.END
            setPadding(0, dp(8), 0, 0)
        }
        buttons.addView(smallButton("Retry now", true) {
            runInBackground(this) { QrUploadQueue.retryNow(it, s.id) }
            Toast.makeText(this, "Retrying", Toast.LENGTH_SHORT).show()
        })
        buttons.addView(smallButton("Discard", false) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Discard this upload?")
                .setMessage("The guest's QR link will keep saying \"on the way\" and these photos will be deleted from this device.")
                .setPositiveButton("Discard") { _, _ ->
                    runInBackground(this) { QrUploadQueue.discard(it, s.id) }
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        card.addView(buttons)
        return card
    }

    private fun smallButton(label: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(if (primary) Color.WHITE else Color.parseColor("#C62828"))
        if (primary) setBackgroundResource(R.drawable.rounded_button_green)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(40),
        ).apply { marginStart = dp(8) }
    }

    private fun describe(s: QrUploadQueue.SessionStatus, online: Boolean): Pair<String, Int> {
        val green = Color.parseColor("#2E7D32")
        val amber = Color.parseColor("#E65100")
        val red = Color.parseColor("#C62828")
        val grey = Color.parseColor("#555555")
        return when (s.state) {
            QrUploadQueue.STATE_PREPARING -> "Preparing GIFs..." to grey
            QrUploadQueue.STATE_UPLOADING -> {
                val pct = if (s.bytesTotal > 0) {
                    " - ${(s.bytesDone * 100 / s.bytesTotal)}% (${mb(s.bytesDone)} of ${mb(s.bytesTotal)})"
                } else {
                    ""
                }
                (s.step.ifBlank { "Uploading" } + pct) to green
            }
            QrUploadQueue.STATE_RETRYING ->
                "Try ${s.attempts} of ${QrUploadQueue.MAX_ATTEMPTS} failed - retrying shortly\n${s.lastError}" to amber
            QrUploadQueue.STATE_STALLED ->
                "Stopped after ${QrUploadQueue.MAX_ATTEMPTS} tries - will retry when the connection returns\n${s.lastError}" to red
            else -> if (online) "Waiting in line" to grey else "Waiting for internet" to amber
        }
    }

    private fun mb(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / 1048576.0)

    private fun clock(ms: Long): String = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(ms))

    private fun ago(ms: Long): String {
        val mins = ((System.currentTimeMillis() - ms) / 60000).coerceAtLeast(0)
        return when {
            mins < 1 -> "just now"
            mins < 60 -> "$mins min ago"
            mins < 48 * 60 -> "${mins / 60} h ago"
            else -> "${mins / 1440} d ago"
        }
    }
}
