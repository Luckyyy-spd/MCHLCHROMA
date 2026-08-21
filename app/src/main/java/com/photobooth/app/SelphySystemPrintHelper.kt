package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.print.pdf.PrintedPdfDocument
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintJob
import android.print.PrintJobInfo
import android.print.PrintManager
import android.print.PageRange
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import java.io.FileOutputStream

/** Android system print sheet for Canon Selphy 4×6″ (4R) jobs. */
object SelphySystemPrintHelper {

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
        // Match page orientation to the composed 4R bitmap so Android print does not letterbox.
        val mediaSize = if (bitmap.width > bitmap.height) {
            PrintAttributes.MediaSize("4x6_landscape", "4×6 landscape", 6000, 4000)
        } else {
            PrintAttributes.MediaSize.NA_INDEX_4X6
        }
        val attrs = PrintAttributes.Builder()
            .setMediaSize(mediaSize)
            .setResolution(PrintAttributes.Resolution("300dpi", "300 dpi", 300, 300))
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
            .setDuplexMode(PrintAttributes.DUPLEX_MODE_NONE)
            .build()

        var layoutAttributes = attrs
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: android.os.CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?,
            ) {
                layoutAttributes = newAttributes
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(documentName)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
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
                    doc = PrintedPdfDocument(activity, layoutAttributes)
                    for (pageRange in pages) {
                        for (pageIndex in pageRange.start..pageRange.end) {
                            if (cancellationSignal?.isCanceled == true) {
                                callback.onWriteCancelled()
                                return
                            }
                            val page = doc.startPage(pageIndex)
                            drawBitmapEdgeToEdge(page.canvas, bitmap)
                            doc.finishPage(page)
                        }
                    }
                    FileOutputStream(destination.fileDescriptor).use { out ->
                        doc.writeTo(out)
                    }
                    callback.onWriteFinished(pages)
                } catch (e: Exception) {
                    Log.e("SelphySystemPrintHelper", "4R print write failed: ${e.message}", e)
                    callback.onWriteFailed(e.message ?: "print failed")
                } finally {
                    try {
                        doc?.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        val printJob = printManager.print(jobName, adapter, attrs)
        watchPrintJob(activity, printJob, onCompleted, onFailed)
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

    /** Draw the composed 4R bitmap edge-to-edge on the print page (no fit-center letterboxing). */
    private fun drawBitmapEdgeToEdge(canvas: Canvas, bitmap: Bitmap) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, null, Rect(0, 0, canvas.width, canvas.height), paint)
    }
}
