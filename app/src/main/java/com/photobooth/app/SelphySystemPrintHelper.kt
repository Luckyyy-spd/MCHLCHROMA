package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintJob
import android.print.PrintJobInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import java.io.FileOutputStream

/**
 * SELPHY CP1500: Hagaki 100 × 148 mm, borderless.
 * Standard borderless overscan cannot be changed from the app, so the page is
 * drawn slightly small; after the printer zooms, the designed sides still print.
 */
object SelphySystemPrintHelper {

    /**
     * Counter-scale for Canon Standard borderless extension.
     * 92% left ~1 mm extra at the top and ~3 mm at the bottom on 148 mm Hagaki
     * (4 mm total ≈ 2.7%). 94% is ~6% low — enough for Standard overscan without
     * that leftover pad.
     */
    private const val STANDARD_BORDERLESS_SCALE = 0.94f

    private val pollHandler = Handler(Looper.getMainLooper())
    private var pollRunnable: Runnable? = null

    fun launch(
        activity: AppCompatActivity,
        bitmap: Bitmap,
        copies: Int,
        maxCopies: Int,
        jobName: String,
        documentName: String,
        onCompleted: () -> Unit,
        onFailed: () -> Unit,
    ) {
        stopWatching()
        val copiesToPrint = copies.coerceIn(1, maxCopies.coerceAtLeast(1))
        val printManager = activity.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val attrs = hagakiPrintAttributes(bitmap)

        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: android.os.CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?,
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(documentName)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO)
                    .setPageCount(copiesToPrint)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>,
                destination: ParcelFileDescriptor,
                cancellationSignal: android.os.CancellationSignal?,
                callback: WriteResultCallback,
            ) {
                var doc: PrintedPdfDocument? = null
                try {
                    doc = PrintedPdfDocument(activity, attrs)
                    for (pageRange in pages) {
                        for (pageIndex in pageRange.start..pageRange.end) {
                            if (cancellationSignal?.isCanceled == true) {
                                callback.onWriteCancelled()
                                return
                            }
                            val page = doc.startPage(pageIndex)
                            drawBorderlessNoZoom(page.canvas, bitmap)
                            doc.finishPage(page)
                        }
                    }
                    FileOutputStream(destination.fileDescriptor).use { out ->
                        doc.writeTo(out)
                    }
                    callback.onWriteFinished(pages)
                } catch (e: Exception) {
                    Log.e("SelphySystemPrintHelper", "Hagaki print write failed: ${e.message}", e)
                    callback.onWriteFailed(e.message ?: "print failed")
                } finally {
                    try {
                        doc?.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        val printManagerJob = printManager.print(jobName, adapter, attrs)
        watchPrintJob(activity, printManagerJob, onCompleted, onFailed)
    }

    private fun hagakiPrintAttributes(bitmap: Bitmap): PrintAttributes {
        val portrait = PrintAttributes.MediaSize.JPN_HAGAKI
        val mediaSize = if (bitmap.width > bitmap.height) portrait.asLandscape() else portrait
        return PrintAttributes.Builder()
            .setMediaSize(mediaSize)
            .setResolution(PrintAttributes.Resolution("300dpi", "300 dpi", 300, 300))
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
            .setDuplexMode(PrintAttributes.DUPLEX_MODE_NONE)
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()
    }

    fun stopWatching() {
        pollRunnable?.let { pollHandler.removeCallbacks(it) }
        pollRunnable = null
    }

    private fun watchPrintJob(
        activity: AppCompatActivity,
        printJob: PrintJob,
        onCompleted: () -> Unit,
        onFailed: () -> Unit,
    ) {
        stopWatching()
        val runnable = object : Runnable {
            override fun run() {
                if (activity.isFinishing || activity.isDestroyed) {
                    stopWatching()
                    return
                }
                when (printJob.info?.state) {
                    PrintJobInfo.STATE_COMPLETED -> {
                        stopWatching()
                        onCompleted()
                    }
                    PrintJobInfo.STATE_FAILED,
                    PrintJobInfo.STATE_CANCELED,
                    -> {
                        stopWatching()
                        onFailed()
                    }
                    else -> pollHandler.postDelayed(this, 320L)
                }
            }
        }
        pollRunnable = runnable
        pollHandler.post(runnable)
    }

    /**
     * Full layout, centered at [STANDARD_BORDERLESS_SCALE] so Standard overscan
     * does not clip photo sides. Outer pad uses the template background, not white.
     */
    private fun drawBorderlessNoZoom(canvas: Canvas, bitmap: Bitmap) {
        val fill = try {
            bitmap.getPixel(0, 0)
        } catch (_: Exception) {
            Color.BLACK
        }
        canvas.drawColor(fill)
        val cw = canvas.width.toFloat().coerceAtLeast(1f)
        val ch = canvas.height.toFloat().coerceAtLeast(1f)
        val dw = cw * STANDARD_BORDERLESS_SCALE
        val dh = ch * STANDARD_BORDERLESS_SCALE
        val left = (cw - dw) / 2f
        val top = (ch - dh) / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + dw, top + dh), paint)
    }
}
