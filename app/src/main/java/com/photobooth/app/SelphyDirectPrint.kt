package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * 4R photo printing straight to a SELPHY CP1500 over Wi-Fi ([SelphyCpnpClient]),
 * replacing the Android print dialog when enabled in Settings.
 */
object SelphyDirectPrint {
    private const val TAG = "SelphyDirectPrint"
    private const val KEY_ENABLED = "pref_selphy_direct_enabled"
    private const val KEY_HOST = "pref_selphy_direct_host"
    private const val KEY_OPTIMIZE = "pref_selphy_direct_optimize"

    /** CP1500 postcard raster, including the bleed the printer trims off. */
    const val POSTCARD_WIDTH = 1248
    const val POSTCARD_HEIGHT = 1872

    /** Finished 100 × 148 mm sheet inside the postcard raster. */
    private val POSTCARD_SHEET = Rect(32, 60, 32 + 1184, 60 + 1752)

    private const val PROBLEM_WAIT_MS = 10 * 60_000L
    private const val BUSY_APPEAR_MS = 8_000L
    private const val NO_REPLY_LIMIT_MS = 30_000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PrintOperatorDialogs.PREFS, Context.MODE_PRIVATE)

    fun host(context: Context): String = prefs(context).getString(KEY_HOST, "")?.trim().orEmpty()

    fun isSwitchedOn(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun isEnabled(context: Context): Boolean = isSwitchedOn(context) && host(context).isNotEmpty()

    fun isOptimizeEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_OPTIMIZE, false)

    fun save(context: Context, enabled: Boolean, host: String, optimize: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_HOST, host.trim())
            .putBoolean(KEY_OPTIMIZE, optimize)
            .apply()
    }

    /**
     * Prints [copies] postcards one sheet at a time. Each sheet is waited out before the next
     * job is opened — queuing the next copy while the SELPHY is still busy drops later copies.
     * [onCopyProgress] reports the 1-based copy about to start. [onProblem] reports printer
     * problems (no paper, jam) once a photo is already queued; [onFailed] means nothing more will print.
     */
    fun launch(
        activity: AppCompatActivity,
        bitmap: Bitmap,
        copies: Int,
        onCompleted: () -> Unit,
        onProblem: (String) -> Unit,
        onFailed: (String) -> Unit,
        onProblemCleared: () -> Unit = {},
        onCopyProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
    ): Job {
        val host = host(activity)
        val optimize = isOptimizeEnabled(activity)
        val total = copies.coerceAtLeast(1)
        return activity.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val checkCancelled = { ensureActive() }
                    val jpeg = preparePostcardJpeg(bitmap)
                    val reportProblem: (String) -> Unit = { message -> activity.runOnUiThread { onProblem(message) } }
                    val reportCleared: () -> Unit = { activity.runOnUiThread { onProblemCleared() } }
                    val reportCopy: (Int) -> Unit = { current ->
                        activity.runOnUiThread { onCopyProgress(current, total) }
                    }
                    runJob(
                        SelphyCpnpClient(host),
                        jpeg,
                        total,
                        optimize,
                        checkCancelled,
                        reportProblem,
                        reportCleared,
                        reportCopy,
                    )
                }
                onCompleted()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Direct SELPHY print failed: ${e.message}", e)
                onFailed(e.message ?: "Could not print to the SELPHY.")
            }
        }
    }

    private fun runJob(
        client: SelphyCpnpClient,
        jpeg: ByteArray,
        copies: Int,
        optimize: Boolean,
        checkCancelled: () -> Unit,
        onProblem: (String) -> Unit,
        onProblemCleared: () -> Unit,
        onCopy: (Int) -> Unit,
    ) {
        val first = client.status()
        first.problemMessage()?.let { throw SelphyCpnpException(it, first.errorCode) }
        if (!first.jpegSupported) throw SelphyCpnpException("This SELPHY does not accept JPEG photos over Wi-Fi.")
        for (copy in 1..copies) {
            onCopy(copy)
            // Before the first copy nothing is queued yet, so a problem fails the print instead of waiting.
            waitUntilIdle(client, checkCancelled, if (copy == 1) null else onProblem, onProblemCleared)
            client.printPostcard(jpeg, POSTCARD_WIDTH, POSTCARD_HEIGHT, optimize, checkCancelled)
            // Finish this sheet before opening the next job — SELPHY only holds one CPNP job.
            waitForSheet(client, checkCancelled, onProblem, onProblemCleared)
        }
    }

    private fun waitUntilIdle(
        client: SelphyCpnpClient,
        checkCancelled: () -> Unit,
        onProblem: ((String) -> Unit)?,
        onProblemCleared: () -> Unit = {},
    ) {
        val deadline = System.currentTimeMillis() + PROBLEM_WAIT_MS
        var lastReply = System.currentTimeMillis()
        var lastProblem: String? = null
        while (true) {
            checkCancelled()
            val st = try {
                client.status().also { lastReply = System.currentTimeMillis() }
            } catch (e: SelphyCpnpException) {
                if (System.currentTimeMillis() - lastReply > NO_REPLY_LIMIT_MS) throw e
                null
            }
            if (st != null) {
                val problem = st.problemMessage()
                if (problem == null && lastProblem != null) onProblemCleared()
                when {
                    problem != null && onProblem == null -> throw SelphyCpnpException(problem, st.errorCode)
                    problem != null -> if (problem != lastProblem) onProblem?.invoke(problem)
                    st.isIdle -> return
                }
                lastProblem = problem
            }
            if (System.currentTimeMillis() > deadline) {
                throw SelphyCpnpException(lastProblem ?: "The SELPHY did not finish printing in time.")
            }
            Thread.sleep(1000)
        }
    }

    /** The queued sheet prints after the session closes: wait for busy, then idle again. */
    private fun waitForSheet(
        client: SelphyCpnpClient,
        checkCancelled: () -> Unit,
        onProblem: (String) -> Unit,
        onProblemCleared: () -> Unit,
    ) {
        val busyDeadline = System.currentTimeMillis() + BUSY_APPEAR_MS
        while (System.currentTimeMillis() < busyDeadline) {
            checkCancelled()
            val st = try {
                client.status()
            } catch (_: SelphyCpnpException) {
                null
            }
            if (st != null && (!st.isIdle || st.problemMessage() != null)) break
            Thread.sleep(500)
        }
        waitUntilIdle(client, checkCancelled, onProblem, onProblemCleared)
    }

    /** Fits the composed 4R page onto the CP1500 postcard sheet as a baseline JPEG. */
    fun preparePostcardJpeg(source: Bitmap, quality: Int = 95): ByteArray {
        val portrait = if (source.width > source.height) {
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, Matrix().apply { postRotate(90f) }, true)
        } else {
            source
        }
        val out = Bitmap.createBitmap(POSTCARD_WIDTH, POSTCARD_HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(out)
            canvas.drawColor(
                try {
                    portrait.getPixel(0, 0)
                } catch (_: Exception) {
                    Color.WHITE
                }
            )
            val sheet = RectF(POSTCARD_SHEET)
            val scale = maxOf(sheet.width() / portrait.width, sheet.height() / portrait.height)
            val w = portrait.width * scale
            val h = portrait.height * scale
            val left = sheet.centerX() - w / 2f
            val top = sheet.centerY() - h / 2f
            canvas.drawBitmap(
                portrait,
                null,
                RectF(left, top, left + w, top + h),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            )
            return ByteArrayOutputStream().use { stream ->
                out.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                stream.toByteArray()
            }
        } finally {
            out.recycle()
            if (portrait !== source) portrait.recycle()
        }
    }
}
