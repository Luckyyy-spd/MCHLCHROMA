package com.photobooth.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Switch
import android.view.View.MeasureSpec
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import kotlin.math.roundToInt
import kotlin.math.min
import kotlin.math.max
import android.util.Log
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.app.ActivityCompat
import android.provider.Settings
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import android.content.SharedPreferences
import kotlin.math.pow
import android.widget.Toast
import android.os.Handler
import android.os.Looper
import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import android.util.TypedValue
import android.provider.MediaStore
import android.content.ContentValues
import android.os.Environment
import android.media.MediaScannerConnection
import android.app.Activity
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class PhotoPreviewActivity : AppCompatActivity() {
    private var finalCompositedBitmap: Bitmap? = null
    private var printCroppedBitmap: Bitmap? = null
    private var gallerySavedBitmap: Bitmap? = null // The bitmap saved to gallery
    private var hasSavedToGallery: Boolean = false // Flag to ensure gallery save happens only once
    private var printDateText: String = ""
    private lateinit var printButtonRef: Button
    private var mirrorImage: Boolean = false  // Default to unmirrored
    private var footerLeftTextPrint: String = "The Receipt Photobooth"
    private var footerFontSize: Float = 0.035f  // Relative to frame height
    private var footerFontFamily: String = "default"  // default, sans, serif, mono
    private var footerTextColor: String = "#000000"
    private var uiBottomLeftTextView: TextView? = null // removed from layout
    private var uiBottomRightTextView: TextView? = null // removed from layout
    private var copiesCount: Int = 1
    private var copiesEnabled: Boolean = true
    private var maxCopies: Int = 10
    private var showDateInFooter: Boolean = true
    private var footerAlign: String = "left" // left, center, right
    /** Cached booth photos for Selphy re-compose. */
    private var canonSelphyPhotoSources: List<Bitmap?>? = null
    /** Unfiltered fallback crop for Selphy filter re-apply. */
    private var selphyUnfilteredCrop: Bitmap? = null
    private var activeSelphyFilterId: String = CanonSelphyPhotoFilter.NONE.name
    private val PREF_HEADER_IMAGE_PATH = "pref_header_image_path"
    private val PREF_HEADER_WIDTH_MM = "pref_header_width_mm"
    private val PREF_HEADER_HEIGHT_MM = "pref_header_height_mm"
    private val REQUEST_PICK_HEADER_IMAGE = 2002
    private val PREF_FOOTER_TYPE = "pref_footer_type" // "text" or "image"
    private val PREF_FOOTER_IMAGE_PATH = "pref_footer_image_path"
    private val PREF_FOOTER_WIDTH_MM = "pref_footer_width_mm"
    private val PREF_FOOTER_HEIGHT_MM = "pref_footer_height_mm"
    private val REQUEST_PICK_FOOTER_IMAGE = 2003
    private val REQUEST_PICK_REPRINT_IMAGE = 2004
    private var footerType: String = "text" // "text" or "image"
    private var footerWidthMm: Float = 8.2f
    private var footerHeightMm: Float = 8.2f
    private var qrCodeBelowFooter: Boolean = false // Enable/disable QR code below footer
    private val PREF_PRINT_TRANSPORT = "pref_print_transport" // "bluetooth" or "usb"
    private val PREF_USB_DEVICE = "pref_usb_device" // saved usb device key
    private val PREF_FOOTER_TEXT_ENABLED = "pref_footer_text_enabled"
    private val PREF_QR_CODE_ENABLED = "pref_qr_code_enabled" // Enable/disable QR code generation
    private val PREF_QR_CODE_BELOW_FOOTER = "pref_qr_code_below_footer" // Enable/disable QR code below footer
    private val PREF_PREVIEW_BG = "preview_bg_path" // Background for preview screen
    private val PREF_FRAME_TEMPLATE_PATH = "pref_frame_template_path" // Frame template overlay image path (legacy, kept for migration)
    private val PREF_FRAME_TEMPLATES = "pref_frame_templates" // JSON array of frame templates
    private val PREF_FRAME_TEMPLATE_SELECTED_ID = "pref_frame_template_selected_id" // Selected template ID
    private val PREF_FRAME_TEMPLATE_ENABLED = "pref_frame_template_enabled" // Enable/disable frame template
    private val REQUEST_PICK_FRAME_TEMPLATE = 2005
    private val REQUEST_PICK_FOOTER_FONT = 2006

    // Data class for frame templates
    data class FrameTemplate(val id: String, val name: String, val path: String)

    // Background management
    private lateinit var rootLayout: androidx.constraintlayout.widget.ConstraintLayout
    private lateinit var bgPrefs: SharedPreferences

    // Storage helpers: ImageKit first -> ImgBB fallback -> Firebase fallback
    private val imageKitStorageHelper = ImageKitStorageHelper()
    private val imgbbStorageHelper = ImgBBStorageHelper()
    private val FIREBASE_FALLBACK_ENABLED = true  // Set true to retry with Firebase when ImgBB fails
    private val firebaseStorageHelper = FirebaseStorageHelper()
    private val imageUploadManager by lazy { ImageUploadManager(imageKitStorageHelper, imgbbStorageHelper, firebaseStorageHelper, FIREBASE_FALLBACK_ENABLED) }
    private lateinit var analyticsManager: AnalyticsManager
    private var qrCodeBitmap: Bitmap? = null // Single QR code for HTML page
    private var downloadUrl: String? = null // HTML page URL
    private var isUploading = false
    private var useImgBB = true // ImgBB is used for image uploads when API key is set (faster than Firebase)
    /** Settings → Test mode. Skips the real printer; PRINT runs a simulated 4R job. */
    private val testMode: Boolean get() = OperatorSettings.isTestMode(this)
    private val testPrintHandler = Handler(Looper.getMainLooper())

    /**
     * When true: the Canon Selphy 4R print is simulated (no printer needed) but the printing page,
     * QR upload and thank-you flow all run for real. Receipt / thermal print is never simulated.
     */
    private fun useTestUploadInsteadOfThermalPrint(): Boolean = testMode && isCanonSelphyPhotoMode()

    private fun printActionButtonLabel(): String =
        if (useTestUploadInsteadOfThermalPrint()) "TEST PRINT" else "PRINT"

    /**
     * Pretends to print [selphyPendingPrintCopies] sheets (~8 s each) so multi-copy UI can be
     * checked without a printer. Fakes an out-of-paper blip on the first sheet only.
     */
    private fun simulateSelphyPrintForTest(onDone: () -> Unit) {
        testPrintHandler.removeCallbacksAndMessages(null)
        val overlay = { printingProgressOverlay as? SelphyPrintingOverlay }
        val total = selphyPendingPrintCopies.coerceAtLeast(1)
        val perCopyMs = 8_000L
        val msg = "The SELPHY is out of paper. Load postcard paper."
        repeat(total) { index ->
            val copy = index + 1
            val startAt = index * perCopyMs
            testPrintHandler.postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                overlay()?.setCopyProgress(copy)
            }, startAt)
            if (copy == 1) {
                testPrintHandler.postDelayed({
                    if (isFinishing || isDestroyed) return@postDelayed
                    overlay()?.showProblem(msg)
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }, startAt + 2_500L)
                testPrintHandler.postDelayed({ overlay()?.clearProblem() }, startAt + 4_500L)
            }
        }
        testPrintHandler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            onDone()
        }, total * perCopyMs)
    }
    private var pendingQRDialog: Boolean = false // Flag to show QR dialog when upload completes
    private var pendingQRDialogReturnHome: Boolean = false // Whether to return home after QR dialog
    private var shouldAutoShowQRAfterUpload: Boolean = false // Auto-show QR after upload completes (set after print)
    private var shouldReturnHomeAfterQR: Boolean = false // Whether to return home after showing QR
    private var uploadingDialog: AlertDialog? = null // Reference to the uploading dialog
    private var uploadProgressText: TextView? = null // Animated dots text view
    private var uploadingDialogTitleText: TextView? = null // Dialog title (updates for Selphy parallel print)
    private var dotsAnimationHandler: Handler? = null // Handler for dots animation
    private var dotsAnimationRunnable: Runnable? = null // Runnable for dots animation
    private var previewLoadingDialog: AlertDialog? = null // Reference to preview loading dialog
    private var previewLoadingText: TextView? = null // Animated dots text view for preview loading
    private var previewLoadingHandler: Handler? = null // Handler for preview loading animation
    private var previewLoadingRunnable: Runnable? = null // Runnable for preview loading animation
    /** Copies requested from preview − / + before the last Selphy system print job. */
    private var selphyPendingPrintCopies: Int = 1
    /** Full-screen status blocker while a print job runs; no dim scrim. */
    private var printingProgressOverlay: FrameLayout? = null
    /**
     * Selphy UX: start QR upload in parallel with the system print job. While printing, keep an
     * invisible blocker over the preview (no "PRINTING..." label), then show QR when ready.
     */
    private var selphyQrUploadParallelWaitingForPrint: Boolean = false
    /**
     * Blocks [SessionIdleWatchdog] for the whole print → QR stretch. Multi-copy Selphy jobs can
     * take several minutes with no taps; without this the idle timer dumps guests to home and
     * cancels the print + QR.
     */
    private var printIdleHeld = false

    private fun holdPrintIdle() {
        if (printIdleHeld) return
        printIdleHeld = true
        SessionIdleWatchdog.hold()
    }

    private fun releasePrintIdle() {
        if (!printIdleHeld) return
        printIdleHeld = false
        SessionIdleWatchdog.release()
    }

    /** Used by [SessionIdleWatchdog] so the attract timer cannot dump a mid-print session. */
    fun isPrintFlowBlockingIdle(): Boolean =
        printIdleHeld || printingProgressOverlay != null || selphyQrUploadParallelWaitingForPrint
    private var footerEditorDialog: androidx.appcompat.app.AlertDialog? = null // Reference to footer editor dialog
    private var footerEditorRefresh: (() -> Unit)? = null // Refresh function for footer editor dialog
    private var footerEditorFontInput: android.widget.AutoCompleteTextView? = null // Font input for updating after upload
    private var headerEditorDialog: androidx.appcompat.app.AlertDialog? = null // Reference to header editor dialog
    private var headerEditorRefresh: (() -> Unit)? = null // Refresh function for header editor dialog


    private fun isCanonSelphyPhotoMode(): Boolean {
        if (intent.getIntExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, 0) > 0) return true
        return PhotoModeSelectionActivity.isCanonSelphyPrintMode(getSharedPreferences("BackgroundPrefs", MODE_PRIVATE))
    }

    private fun previewDefaultBackgroundRes(): Int =
        if (isCanonSelphyPhotoMode()) R.drawable.bg_preview_photo else R.drawable.bg_preview_receipt

    /**
     * Canon Selphy booth sends [PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID]; align stored print mode
     * so preview composition and print path use 4R (not thermal receipt) even if prefs were still "receipt".
     */
    private fun ensureCanonSelphyPrintPrefForPhotoSession() {
        if (canonSelphyTemplateId() <= 0) return
        val cur = PhotoModeSelectionActivity.readPrintOutputMode(bgPrefs)
        if (cur != PhotoModeSelectionActivity.PRINT_OUTPUT_CANON_SELPHY) {
            bgPrefs.edit()
                .putString(PhotoModeSelectionActivity.KEY_PRINT_OUTPUT_MODE, PhotoModeSelectionActivity.PRINT_OUTPUT_CANON_SELPHY)
                .apply()
        }
    }

    /**
     * Selphy 4R: keep printed "QR below footer" off so the postcard stays clean — guests still use
     * [PREF_QR_CODE_ENABLED] for the hosted scan QR flow after printing when internet is available.
     */
    private fun disableQrCodeForCanonSelphySessionIfNeeded() {
        if (!isCanonSelphyPhotoMode()) return
        getPrefs().edit().putBoolean(PREF_QR_CODE_BELOW_FOOTER, false).apply()
        qrCodeBelowFooter = false
    }

    /**
     * Canon Selphy CP1500 (and similar 4×6" models): full-color page via Android print UI.
     * Starts QR upload in parallel with the system print job when enabled.
     */
    private fun launchSystemPrintForSelphy4R(bitmap: Bitmap, copies: Int = 1) {
        dismissPrintingProgressOverlay()
        val copiesToPrint = copies.coerceIn(1, maxCopies.coerceAtLeast(1))
        selphyPendingPrintCopies = copiesToPrint
        val jobName = getString(R.string.selphy_print_job_name, getString(R.string.app_name))
        val documentName = getString(R.string.selphy_print_document_name)

        // Idle timeout must not fire while sheets are still printing (esp. 3–4 copies).
        holdPrintIdle()

        // Seamless hand-off: the printing page fades in over the preview and stays until the job ends.
        showPrintingProgressOverlay(bitmap, copiesToPrint)

        val qrEnabled = try {
            getPrefs().getBoolean(PREF_QR_CODE_ENABLED, true)
        } catch (_: Exception) {
            true
        }
        if (isCanonSelphyPhotoMode() && qrEnabled && !qrCodeBelowFooter && !isUploading) {
            selphyQrUploadParallelWaitingForPrint = true
            pendingQRDialog = false
            pendingQRDialogReturnHome = false
            shouldAutoShowQRAfterUpload = false

            // The printing page shows a small "Preparing your QR code" pill instead of a dialog.
            (printingProgressOverlay as? SelphyPrintingOverlay)?.setQrStatus(true)
            try {
                uploadImageForQR(bitmap)
            } catch (e: Exception) {
                Log.e("PhotoPreviewActivity", "Error starting QR upload in parallel: ${e.message}", e)
                (printingProgressOverlay as? SelphyPrintingOverlay)?.setQrStatus(null)
                selphyQrUploadParallelWaitingForPrint = false
                try {
                    uploadingDialog?.dismiss()
                } catch (_: Exception) {
                }
                uploadingDialog = null
                uploadProgressText = null
                uploadingDialogTitleText = null
            }
        }

        val onPrintCompleted: () -> Unit = {
            // Keep idle held through ready → QR; only re-enable the PRINT button.
            if (this::printButtonRef.isInitialized) {
                printButtonRef.isEnabled = true
                printButtonRef.text = printActionButtonLabel()
            }
            recordPhotoPrint(selphyPendingPrintCopies)
            val overlay = printingProgressOverlay as? SelphyPrintingOverlay
            if (overlay != null) {
                // Show "Your photo is ready" briefly, then continue to the QR dialog / thank-you screen.
                overlay.showReady { afterPrintHandleQrFlow(notifyBluetoothPrintOk = false) }
            } else {
                afterPrintHandleQrFlow(notifyBluetoothPrintOk = false)
            }
        }
        val onPrintFailed: (String, Int) -> Unit = { message, toastLength ->
            dismissPrintingProgressOverlay(animated = true)
            selphyQrUploadParallelWaitingForPrint = false
            pendingQRDialog = false
            shouldAutoShowQRAfterUpload = false
            try {
                uploadingDialog?.dismiss()
            } catch (_: Exception) {
            }
            uploadingDialog = null
            uploadProgressText = null
            uploadingDialogTitleText = null
            restorePrintButtonAfterPrinting()
            releasePrintIdle()
            Toast.makeText(this@PhotoPreviewActivity, message, toastLength).show()
        }

        if (useTestUploadInsteadOfThermalPrint()) {
            simulateSelphyPrintForTest(onPrintCompleted)
            return
        }

        // Guest 4R prints always go over Wi-Fi CPNP when an IP is set — never open Android's print UI.
        if (SelphyDirectPrint.host(this).isNotEmpty()) {
            SelphyDirectPrint.launch(
                activity = this,
                bitmap = bitmap,
                copies = copiesToPrint,
                onCompleted = onPrintCompleted,
                onProblem = { message ->
                    (printingProgressOverlay as? SelphyPrintingOverlay)?.showProblem(message)
                    Toast.makeText(this@PhotoPreviewActivity, message, Toast.LENGTH_LONG).show()
                },
                onFailed = { message -> onPrintFailed(message, Toast.LENGTH_LONG) },
                onProblemCleared = {
                    (printingProgressOverlay as? SelphyPrintingOverlay)?.clearProblem()
                },
                onCopyProgress = { current, _ ->
                    (printingProgressOverlay as? SelphyPrintingOverlay)?.setCopyProgress(current)
                },
            )
            return
        }

        dismissPrintingProgressOverlay(animated = true)
        restorePrintButtonAfterPrinting()
        releasePrintIdle()
        Toast.makeText(
            this,
            R.string.selphy_direct_need_ip_for_print,
            Toast.LENGTH_LONG
        ).show()
    }

    /** Shows the animated 4R printing page (editable background) over the preview. */
    private fun showPrintingProgressOverlay(photo: Bitmap?, copies: Int = 1) {
        if (printingProgressOverlay != null) return
        if (isFinishing || isDestroyed) return
        val content = findViewById<ViewGroup>(android.R.id.content) ?: return
        val overlay = SelphyPrintingOverlay(
            activity = this,
            photo = photo,
            prefs = bgPrefs,
            totalCopies = copies.coerceAtLeast(1),
            onPickFromGallery = {
                startActivityForResult(
                    Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                    SelphyPrintingOverlay.REQUEST_PICK_BG
                )
            },
        )
        content.addView(
            overlay,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        overlay.fadeIn()
        printingProgressOverlay = overlay
    }

    private fun dismissPrintingProgressOverlay(animated: Boolean = false) {
        val o = printingProgressOverlay ?: return
        printingProgressOverlay = null
        try {
            if (o is SelphyPrintingOverlay) {
                o.dismiss(animated)
            } else {
                findViewById<ViewGroup>(android.R.id.content)?.removeView(o)
            }
        } catch (_: Exception) { }
    }

    private fun restorePrintButtonAfterPrinting() {
        if (this::printButtonRef.isInitialized) {
            printButtonRef.isEnabled = true
            printButtonRef.text = printActionButtonLabel()
        }
    }

    private fun canonSelphyTemplateId(): Int =
        intent.getIntExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, 0)

    /**
     * The filter screen sends a catalog filter id: an enum name for the built-in filters, or a UUID
     * for filters the operator added or duplicated. It must stay a string — mapping it to the enum
     * made every custom filter fall back to "Original".
     */
    private fun parseInitialSelphyFilterId(): String {
        val raw = intent.getStringExtra("selphy_photo_filter")
        return if (raw.isNullOrBlank()) CanonSelphyPhotoFilter.NONE.name else raw
    }

    /** Syncs [activeSelphyFilterId] from the filter-screen intent extra (source of truth). */
    private fun syncSelphyPhotoFilterFromIntent(): String {
        val id = parseInitialSelphyFilterId()
        activeSelphyFilterId = id
        return id
    }

    private fun cameFromSelphyTemplateScreen(): Boolean =
        intent.getBooleanExtra(SelphyTemplatePreviewActivity.EXTRA_FROM_SELPHY_TEMPLATE, false)

    private fun cameFromSelphyFilterScreen(): Boolean =
        intent.getBooleanExtra(SelphyFilterPreviewActivity.EXTRA_FROM_SELPHY_FILTER, false)

    /**
     * Same call the filter screen uses, so the preview/print match the tile the guest picked:
     * the filter's .cube LUT when it has one, otherwise the built-in color matrix.
     */
    private fun applySelphyPhotoFilter(bitmap: Bitmap): Bitmap =
        SelphyFilterLutStore.applyToBitmap(this, activeSelphyFilterId, bitmap)

    private fun decodeSelphyPhotoSource(path: String): Bitmap? {
        val decoded = BitmapUtils.decodeBitmapWithExifOrientation(
            path,
            mirrorHorizontally = false,
            globalMirror = false,
        ) ?: return null
        return applySelphyPhotoFilter(decoded)
    }

    private fun invalidateCanonSelphyPhotoSourcesCache() {
        canonSelphyPhotoSources = null
    }

    /**
     * Rebuilds Selphy sources + postcard with the chosen filter so upload/print match the filter screen.
     * Returns the filtered composite, or null if composition is unavailable.
     */
    private fun prepareSelphyFilteredUploadBitmap(fallback: Bitmap? = null): Bitmap? {
        if (!isCanonSelphyPhotoMode()) return fallback
        syncSelphyPhotoFilterFromIntent()
        invalidateCanonSelphyPhotoSourcesCache()
        selphyUnfilteredCrop?.let { unfiltered ->
            printCroppedBitmap = applySelphyPhotoFilter(unfiltered)
        }
        try {
            composeFinalFrameAfterEdit()
        } catch (e: Exception) {
            Log.e("PhotoPreviewActivity", "Selphy filtered recompose failed: ${e.message}", e)
        }
        return finalCompositedBitmap ?: gallerySavedBitmap ?: fallback
    }

    private fun wireSelphyFilterButtons() {
        // V2P photo-preview layout has no in-preview filter row (filters come from SelphyFilterPreviewActivity).
        if (!useCanonSelphyReferenceComposition()) return
        syncSelphyPhotoFilterFromIntent()
    }

    /** Selphy reference composition for built-in A–L (1–12) and customized layouts (101+). */
    private fun useCanonSelphyReferenceComposition(): Boolean =
        CanonSelphyLayoutRegistry.isSelphyLayoutId(canonSelphyTemplateId())

    private fun composeCanonSelphyReferenceBitmap(croppedBitmap: Bitmap, portraitDualStripPreview: Boolean = false): Bitmap {
        val id = canonSelphyTemplateId()
        val sources = ensureCanonSelphyPhotoSources()
        // Context overload supplies custom-layout photoNormRects for ids 101+.
        return CanonSelphyTemplateCompositor.compose(
            this,
            id,
            203,
            sources,
            croppedBitmap,
            ::cropCenterToAspect,
            portraitDualStripPreview = portraitDualStripPreview && id in 1..4,
            mirrorPhotosHorizontally = mirrorImage,
            pageBackgroundColor = SelphyCustomTemplateStore.activeDesignBackgroundColor(this, id),
            beforeDrawPhotos = { c, pw, ph ->
                SelphyCustomTemplateStore.drawOverlayLayers(
                    this, c, id, pw, ph,
                    behindPhotosOnly = true,
                    includePrintOnly = true,
                )
            },
            afterDrawPhotos = { c, pw, ph ->
                SelphyCustomTemplateStore.drawOverlayLayers(
                    this, c, id, pw, ph,
                    behindPhotosOnly = false,
                    includePrintOnly = true,
                )
            }
        )
    }

    private fun ensureCanonSelphyPhotoSources(): List<Bitmap?> {
        canonSelphyPhotoSources?.let { return it }
        val id = canonSelphyTemplateId()
        val paths = intent.getStringArrayListExtra("photoPaths")
        val need = CanonSelphyLayoutRegistry.photoCount(this, id).coerceAtLeast(1)
        val loaded = mutableListOf<Bitmap?>()
        for (i in 0 until need) {
            val p = paths?.getOrNull(i)
            loaded.add(
                if (p != null) decodeSelphyPhotoSource(p) else null
            )
        }
        canonSelphyPhotoSources = loaded
        return loaded
    }

    /** Same as [composeCanonSelphyReferenceBitmap] — overlays are drawn in the compositor. */
    private fun composeCanonSelphyReferenceBitmapWithOverlay(croppedBitmap: Bitmap, portraitDualStripPreview: Boolean = false): Bitmap =
        composeCanonSelphyReferenceBitmap(croppedBitmap, portraitDualStripPreview)

    /** Portrait preview: ScrollView width so 2×6 strip / 4×6 / 6×4 bitmaps read at the correct orientation. */
    private fun applyPreviewScrollViewLayoutForSelphyOrDefault(normalizedLayoutMode: String) {
        val sv = findViewById<android.widget.ScrollView>(R.id.previewScrollView) ?: return
        val lp = sv.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return
        lp.width = 0
        val id = canonSelphyTemplateId()
        lp.matchConstraintPercentWidth = when {
            CanonSelphyLayoutRegistry.isCustomLayoutId(id) -> 0.72f
            id == 11 || id == 8 -> 0.72f
            id in 1..4 -> 0.72f
            id in 5..12 -> 0.94f
            normalizedLayoutMode == "single" || normalizedLayoutMode == "2x2" -> 0.6f
            else -> 0.5f
        }
        sv.layoutParams = lp
        sv.isFillViewport = !CanonSelphyLayoutRegistry.portraitPhonePreview(id)
    }

    private fun borderAndSetCapturedImageView(composed: Bitmap) {
        // Screen-only paper edge (same as template/filter chooser). Not baked into the print bitmap.
        val strokePx = 4f
        val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(bordered)
        val inset = strokePx / 2f
        val p = android.graphics.Paint().apply {
            color = android.graphics.Color.BLACK
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = strokePx
            isAntiAlias = true
        }
        c.drawRect(inset, inset, bordered.width - inset, bordered.height - inset, p)
        findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
    }

    /** Canon Selphy 4R page: 4" × 6" at [dpi] (portrait). */
    private fun canonSelphy4RWidthPx(dpi: Int): Int = (4f * dpi).roundToInt()
    private fun canonSelphy4RHeightPx(dpi: Int): Int = (6f * dpi).roundToInt()

    private fun previewFrameWidthPx(layoutMode: String, targetDpi: Int): Int {
        if (isCanonSelphyPhotoMode()) return canonSelphy4RWidthPx(targetDpi)
        return when (layoutMode) {
            "trio" -> mmToPxLocal(86f, targetDpi)
            "2x2", "4x2" -> 576
            else -> 576 + mmToPxLocal(11f, targetDpi)
        }
    }

    /** Receipt content band height; in Selphy mode capped to fit within a 4R (6") page. */
    private fun previewContentHeightPx(layoutMode: String, targetDpi: Int): Int {
        val receipt = if (layoutMode == "4x2" || layoutMode == "trio") mmToPxLocal(170f, targetDpi) else mmToPxLocal(110f, targetDpi)
        if (!isCanonSelphyPhotoMode()) return receipt
        val maxBand = canonSelphy4RHeightPx(targetDpi) - mmToPxLocal(42f, targetDpi)
        return kotlin.math.min(receipt, kotlin.math.max(maxBand, mmToPxLocal(72f, targetDpi)))
    }

    private fun capSelphyFrameHeight(h: Int, targetDpi: Int): Int =
        if (!isCanonSelphyPhotoMode()) h else kotlin.math.min(h, canonSelphy4RHeightPx(targetDpi))


    private fun createPreviewCompositionWithCustomHeader(customWidth: Float, customHeight: Float): Bitmap? {
        var croppedBitmap = printCroppedBitmap ?: return null
        if (useCanonSelphyReferenceComposition()) {
            return composeCanonSelphyReferenceBitmapWithOverlay(croppedBitmap, portraitDualStripPreview = true)
        }
        if (mirrorImage) {
            try {
                val m = Matrix().apply { preScale(-1f, 1f) }
                croppedBitmap = Bitmap.createBitmap(croppedBitmap, 0, 0, croppedBitmap.width, croppedBitmap.height, m, true)
            } catch (_: Exception) { }
        }
        var layoutMode = intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
        if (layoutMode == "duo") layoutMode = "trio"
        if (layoutMode == "classic4") layoutMode = "2x2" // Classic 4 is the same as 2x2
        val targetDpi = 203
        // Add 11mm total width (+5mm left + 6mm right) for preview borders
        val frameWidth = 576 + mmToPxLocal(11f, targetDpi)
        val contentHeightPx = if (layoutMode == "4x2" || layoutMode == "trio") mmToPxLocal(170f, targetDpi) else mmToPxLocal(110f, targetDpi)
        // No tail for any layout (space after QR is handled in qrCodeSpacePx)
        val tailPx = 0

        // For trio layout, we need to calculate image width first to match header/footer
        // Estimate logo height for initial calculation (will recalculate after logo is drawn)
        val logo = getHeaderBitmap()
        val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
        val estimatedLogoWidth = mmToPxLocal(80f, targetDpi) // Estimate with 80mm for initial calculation
        val estimatedLogoHeight = (estimatedLogoWidth / logoAspectRatio).toInt()

        // Calculate trio image width first (if trio layout) to match header/footer width
        val trioImageWidth = if (layoutMode == "trio") {
            val gutter = mmToPxLocal(2f, targetDpi)
            val marginBottomPx = (20f * resources.displayMetrics.density).toInt()
            val textTop = contentHeightPx - (marginBottomPx + mmToPxLocal(5f, targetDpi)) + mmToPxLocal(5f, targetDpi)
            val availableHeight = textTop - estimatedLogoHeight - (contentHeightPx * 0.01).toInt()
            val maxW = (frameWidth * 0.98f).toInt()
            val maxTotalH = availableHeight
            val aspect = 5f / 4f
            val hByW = (maxW / aspect).toInt()
            val hByH = (maxTotalH - gutter * 2) / 3
            val cellHeight = kotlin.math.max(1, kotlin.math.min(hByW, hByH))
            kotlin.math.max(1, (cellHeight * aspect).toInt())
        } else {
            null
        }

        // Calculate footer height if footer type is image
        val footerHeightPx = if (footerType == "image") {
            val footerBitmap = getFooterBitmap()
            if (footerBitmap != null) {
                val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                // Use trio image width for trio, photo width for solo, 80mm for others
                val footerWidthPx = if (layoutMode == "trio" && trioImageWidth != null) {
                    trioImageWidth.toFloat() // Match image width for trio
                } else if (layoutMode == "single") {
                    val photoAspectW = 8f
                    val photoAspectH = 11f
                    val maxPhotoWidth = (frameWidth - mmToPxLocal(11f, targetDpi)) * 1.0f
                    val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                    val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                    kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight).toFloat()
                } else {
                    mmToPxLocal(80f, targetDpi).toFloat() // Always 80mm width for other layouts to maintain aspect ratio
                }
                (footerWidthPx / footerAspectRatio).toInt() // Calculate height from aspect ratio
            } else {
                0
            }
        } else {
            0 // Text footer doesn't add extra height
        }
        val footerGapPx = if (footerType == "image") mmToPxLocal(1f, targetDpi) else 0 // 1mm gap for image footer

        // Add 10mm total height (+5mm top + 5mm bottom) for preview borders
        // Include footer area height (gap + footer height)
        val footerAreaHeight = footerGapPx + footerHeightPx
        // If QR code below footer is enabled for trio/4x2, add space for QR code (25mm) + gap (5mm) + 20mm after QR
        // When QR code is disabled, add 20mm space after footer for all layouts
        val qrCodeEnabled = try {
            getPrefs().getBoolean(PREF_QR_CODE_ENABLED, true)
        } catch (e: Exception) {
            true // Default to enabled
        }
        val qrCodeSpacePx = if (qrCodeBelowFooter && (layoutMode == "trio" || layoutMode == "4x2")) {
            val qrHeight = mmToPxLocal(25f, targetDpi) // QR code height
            val qrGap = mmToPxLocal(5f, targetDpi) // Gap between footer and QR
            val qrSpaceAfter = mmToPxLocal(20f, targetDpi) // 20mm space after QR code
            qrHeight + qrGap + qrSpaceAfter // Total: 50mm for QR code + gap + space after
        } else if (!qrCodeEnabled) {
            // QR code disabled: add 20mm space after footer for all layouts
            mmToPxLocal(20f, targetDpi)
        } else {
            0
        }
        val frameHeight = contentHeightPx + footerAreaHeight + tailPx + qrCodeSpacePx + mmToPxLocal(10f, targetDpi)
        var canvasBmp = Bitmap.createBitmap(frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
        var canvas = Canvas(canvasBmp)
        canvas.drawColor(android.graphics.Color.WHITE)

        // Draw logo on top for preview (no top margin) - now include header for all layouts
        val logoBottom: Int
        val availableHeight: Int
        var logoLeft = 0
        var logoTop = 0
        var logoWidth = 0
        var logoHeight = 0

        // Calculate logo dimensions for all layouts including trio and 4x2
        if (layoutMode == "trio") {
            logoWidth = if (trioImageWidth != null) {
                trioImageWidth // Match image width for trio
            } else {
                mmToPxLocal(80f, targetDpi) // Default 80mm width for trio
            }
            logoLeft = (frameWidth - logoWidth) / 2 // Center header horizontally
        } else if (layoutMode == "4x2") {
            // For 4x2: 5mm padding each side, logo matches grid width
            val gutter = mmToPxLocal(2f, targetDpi)
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val availableW = frameWidth - leftPad - rightPad
            val cellWidth = (availableW - gutter) / 2
            logoWidth = (cellWidth * 2 + gutter).toInt() // Match total grid width
            logoLeft = leftPad + (availableW - logoWidth) / 2 // Center within padding
        } else if (layoutMode == "single") {
            // Solo: calculate photo left position and match header to it
            val photoAspectW = 8f
            val photoAspectH = 11f
            val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
            val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
            val photoLeft = (frameWidth - photoWidth) / 2
            // Match header width to photo width and align left
            logoWidth = photoWidth
            logoLeft = photoLeft
        } else if (layoutMode == "2x2") {
            // 2x2: 5mm padding each side, 8:11 taller grid
            val gutter = (frameWidth * 0.01).toInt()
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val availableW = frameWidth - leftPad - rightPad
            val fixedRefH = mmToPxLocal(110f, targetDpi)
            val availableH = fixedRefH - (gutter * 2)
            val cellWidthFromW = (availableW - gutter) / 2
            val cellHeightFromH = (availableH - gutter) / 2
            val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
            val gridWidth = cellWidth * 2 + gutter
            val gridLeft = leftPad + (availableW - gridWidth) / 2
            logoWidth = gridWidth
            logoLeft = gridLeft
        } else {
            logoWidth = mmToPxLocal(80f, targetDpi) // Default 80mm width
            logoLeft = (frameWidth - logoWidth) / 2 // Center without side margins
        }

        // Draw header for all layouts
        logoHeight = (logoWidth / logoAspectRatio).toInt() // Calculate height from aspect ratio to prevent stretching
        logoTop = mmToPxLocal(5f, targetDpi) // Start after top border (5mm)
        val logoRect = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoWidth, logoTop + logoHeight)
        canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, logoRect, null)
        val marginBottomPx = (20f * resources.displayMetrics.density).toInt()
        logoBottom = logoTop + logoHeight
        val textTop = contentHeightPx - (marginBottomPx + mmToPxLocal(5f, targetDpi)) + mmToPxLocal(5f, targetDpi) // Account for top margin
        availableHeight = textTop - logoBottom - (contentHeightPx * 0.01).toInt()

        // For solo layout, use fixed photo size regardless of header height
        if (layoutMode == "single") {
            val photoAspectW = 8f
            val photoAspectH = 11f
            // Use fixed maximum photo width (don't depend on availableHeight which changes with header)
            val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
            // Use a fixed reference height (110mm content height) to calculate photo size, not availableHeight
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
            val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
            val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
            val imageBottom = logoBottom + photoHeight // No gap below logo for print/preview
            // 4.5mm gap between main image and footer text for solo shot on print
            val soloFooterGap = if (footerType == "text") mmToPxLocal(4.5f, targetDpi) else 0
            val footerBottom = imageBottom + soloFooterGap + mmToPxLocal(10f, targetDpi)
            val newFrameHeight = footerBottom + mmToPxLocal(2f, targetDpi) // Minimal bottom margin

            // Recreate canvas with new height
            canvasBmp = Bitmap.createBitmap(frameWidth, newFrameHeight, Bitmap.Config.ARGB_8888)
            canvas = Canvas(canvasBmp)
            canvas.drawColor(android.graphics.Color.WHITE)

            // Redraw logo with correct positioning
            val newLogoRect = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoWidth, logoTop + logoHeight)
            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, newLogoRect, null)
        }

        // Draw images and footer (same logic as createPreviewComposition but with custom header size)
        when (layoutMode) {
            "single" -> {
                val photoAspectW = 8f
                val photoAspectH = 11f
                // Use fixed photo size (don't depend on availableHeight which changes with header)
                val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
                // Use a fixed reference height (110mm content height) to calculate photo size
                val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
                val photoLeft = (frameWidth - photoWidth) / 2
                val photoTop = logoBottom // No gap below logo for print/preview
                val photoRect = android.graphics.Rect(photoLeft, photoTop, photoLeft + photoWidth, photoTop + photoHeight)
                val scaledBitmap = android.graphics.Bitmap.createScaledBitmap(croppedBitmap, photoWidth, photoHeight, true)
                val bitmapWithTemplate = applyTemplateIfEnabled(scaledBitmap)
                canvas.drawBitmap(bitmapWithTemplate, null, photoRect, null)
                // Recycle scaled bitmap if template was applied (to free memory)
                if (bitmapWithTemplate != scaledBitmap) {
                    scaledBitmap.recycle()
                }
            }
            "2x2" -> {
                // Use same calculation as solo layout - fixed photo size based on 110mm reference
                val photoAspectW = 8f
                val photoAspectH = 11f
                // 5mm padding each side
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableW = frameWidth - leftPad - rightPad
                // Use fixed maximum photo width (same as solo)
                val maxPhotoWidth = availableW * 1.0f
                // Use a fixed reference height (110mm content height) to calculate photo size (same as solo)
                val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                val soloPhotoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                val soloPhotoHeight = (soloPhotoWidth * (photoAspectH / photoAspectW)).toInt()

                // For 2x2 grid, each cell is half the solo photo size (with gutter between)
                // Reduce cell height to account for footer margin; Classic 4 uses 4.5mm gap (+0.5mm)
                val gutter = mmToPxLocal(2f, targetDpi)
                val footerGap = if (footerType == "text") mmToPxLocal(4.5f, targetDpi) else 0
                val footerHeight = if (footerType == "image") footerHeightPx else 0
                val totalFooterSpace = footerGap + footerHeight
                // Reduce solo photo height to leave space for footer, but ensure minimum size
                // Don't reduce more than 40% to keep images visible
                val maxReduction = (soloPhotoHeight * 0.4f).toInt() // Max 40% reduction
                val requestedReduction = totalFooterSpace + mmToPxLocal(2f, targetDpi) // Extra 2mm margin
                val actualReduction = kotlin.math.min(requestedReduction, maxReduction)
                val adjustedSoloPhotoHeight = kotlin.math.max((soloPhotoHeight * 0.6f).toInt(), soloPhotoHeight - actualReduction)
                val cellWidth = (soloPhotoWidth - gutter) / 2
                val cellHeight = kotlin.math.max(1, (adjustedSoloPhotoHeight - gutter) / 2)

                // Center the grid within 5mm left/right padding
                val gridLeft = leftPad + (availableW - soloPhotoWidth) / 2
                // Add gap between header and images to prevent overlap
                val headerImageGap = 0  // No space between header and images for classic 4
                val startY = logoBottom + headerImageGap // Start after header

                val positions = arrayOf(
                    android.graphics.Rect(gridLeft, startY, gridLeft + cellWidth, startY + cellHeight),
                    android.graphics.Rect(gridLeft + cellWidth + gutter, startY, gridLeft + cellWidth * 2 + gutter, startY + cellHeight),
                    android.graphics.Rect(gridLeft, startY + cellHeight + gutter, gridLeft + cellWidth, startY + cellHeight * 2 + gutter),
                    android.graphics.Rect(gridLeft + cellWidth + gutter, startY + cellHeight + gutter, gridLeft + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
                )
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (i in 0 until 4) {
                        val photoPath = photoPaths[i]
                        val photoBitmap = decodeBitmapWithExifOrientation(photoPath, mirrorHorizontally = false)
                        if (photoBitmap != null) {
                            val cropped = cropCenterToAspect(photoBitmap, 8f/11f)
                            val adjustedRect = applyQuadrantOffset(layoutMode, i, positions[i])
                            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true), null, adjustedRect, null)
                        }
                    }
                }
            }
            "trio" -> {
                // Three images stacked vertically with proper 5:4 aspect ratio
                // Maximize space utilization with even margins
                val evenMargin = mmToPxLocal(0.5f, targetDpi) // Even margin on all sides
                val gutter = mmToPxLocal(1f, targetDpi) // Reduced gutter for more space
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                val aspect = 5f / 4f
                // Calculate available space with even margins
                val availableW = frameWidth - (evenMargin * 2) // Even side margins
                val availableH = availableHeight - (evenMargin * 2) // Even top and bottom margins
                // Calculate height from width constraint
                val hByW = (availableW / aspect).toInt() // Height per cell if we use full available width
                // Calculate height from available height constraint
                val hByH = (availableH - gutter * 2) / 3 // Height per cell from available height
                // Determine cell dimensions - use whichever constraint allows larger images
                val cellHeight: Int
                val cellWidth: Int
                if (hByW * 3 + gutter * 2 <= availableH) {
                    // Width constraint allows larger images - use full available width
                    cellWidth = availableW
                    cellHeight = hByW
                } else {
                    // Height is limiting - calculate width from height constraint
                    cellHeight = kotlin.math.max(1, hByH)
                    cellWidth = kotlin.math.max(1, (cellHeight * aspect).toInt())
                }
                // Center images with even margins, starting after header with gap
                val left = evenMargin + (availableW - cellWidth) / 2
                val headerImageGap = mmToPxLocal(5f, targetDpi) // Gap between header and images
                val startY = logoBottom + headerImageGap + evenMargin // Start after header with gap
                val r1 = android.graphics.Rect(left, startY, left + cellWidth, startY + cellHeight)
                val r2 = android.graphics.Rect(left, startY + cellHeight + gutter, left + cellWidth, startY + cellHeight * 2 + gutter)
                val r3 = android.graphics.Rect(left, startY + cellHeight * 2 + gutter * 2, left + cellWidth, startY + cellHeight * 3 + gutter * 2)
                if (photoPaths != null && photoPaths.size >= 3) {
                    val b1 = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: croppedBitmap
                    val b2 = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: croppedBitmap
                    val b3 = decodeBitmapWithExifOrientation(photoPaths[2], mirrorHorizontally = false) ?: croppedBitmap
                    val c1 = cropCenterToAspect(b1, 5f/4f)
                    val c2 = cropCenterToAspect(b2, 5f/4f)
                    val c3 = cropCenterToAspect(b3, 5f/4f)
                    val scaled1 = Bitmap.createScaledBitmap(c1, cellWidth, cellHeight, true)
                    val scaled2 = Bitmap.createScaledBitmap(c2, cellWidth, cellHeight, true)
                    val scaled3 = Bitmap.createScaledBitmap(c3, cellWidth, cellHeight, true)
                    val template1 = applyTemplateIfEnabled(scaled1)
                    val template2 = applyTemplateIfEnabled(scaled2)
                    val template3 = applyTemplateIfEnabled(scaled3)
                    canvas.drawBitmap(template1, null, r1, null)
                    canvas.drawBitmap(template2, null, r2, null)
                    canvas.drawBitmap(template3, null, r3, null)
                    // Recycle if template was applied
                    if (template1 != scaled1) { scaled1.recycle() }
                    if (template2 != scaled2) { scaled2.recycle() }
                    if (template3 != scaled3) { scaled3.recycle() }
                }
            }
            "4x2" -> {
                // 5mm padding each side
                val gutter = mmToPxLocal(2f, targetDpi)
                val leftMargin = mmToPxLocal(5f, targetDpi)
                val rightMargin = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftMargin - rightMargin
                val cellWidth = (availableWidth - gutter) / 2
                // Use available height accounting for header
                val headerImageGap = mmToPxLocal(1f, targetDpi) // Gap between header and images
                val maxTotalH = availableHeight - mmToPxLocal(1f, targetDpi) // Small bottom margin
                val cellHeight = ((maxTotalH - gutter * 3) / 4f).toInt()
                val startY = logoBottom + headerImageGap + mmToPxLocal(0.5f, targetDpi) // Start after header with gap
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (row in 0 until 4) {
                        val b = decodeBitmapWithExifOrientation(photoPaths[row], mirrorHorizontally = false) ?: croppedBitmap
                        val scaled = Bitmap.createScaledBitmap(b, cellWidth, cellHeight, true)
                        val bitmapWithTemplate = applyTemplateIfEnabled(scaled)
                        val left1 = leftMargin
                        val right1 = left1 + cellWidth
                        val left2 = right1 + gutter
                        val right2 = left2 + cellWidth
                        val topY = startY + row * (cellHeight + gutter)
                        val rect1 = android.graphics.Rect(left1, topY, right1, topY + cellHeight)
                        val rect2 = android.graphics.Rect(left2, topY, right2, topY + cellHeight)
                        canvas.drawBitmap(bitmapWithTemplate, null, rect1, null)
                        canvas.drawBitmap(bitmapWithTemplate, null, rect2, null)
                        // Recycle if template was applied
                        if (bitmapWithTemplate != scaled) {
                            scaled.recycle()
                        }
                    }
                }
            }
        }

        // Draw footer
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.typeface = getFooterTypeface()
        paint.color = getFooterTextColorInt()
        paint.textSize = (frameWidth * (110f / 80f) * footerFontSize)
        paint.isFakeBoldText = true
        val footerBaselineY = if (layoutMode == "4x2") {
            val gutter = mmToPxLocal(2f, targetDpi)
            val startY = logoBottom // No gap below logo for print/preview
            val cellHeight = ((availableHeight - gutter * 3) / 4).toInt()
            val imageGridBottom = startY + cellHeight * 4 + gutter * 3
            // Use smaller gap for image footer, add +2dp to text footer gap
            val textFooterGapDp = 2f
            val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
            val gap = if (footerType == "image") mmToPxLocal(2f, targetDpi) else mmToPxLocal(5f, targetDpi) + textFooterGapPx
            (imageGridBottom + gap).toFloat()
        } else if (layoutMode == "trio") {
            // Calculate footer position based on actual trio image grid (match image drawing with aspect ratio)
            val evenMargin = mmToPxLocal(2f, targetDpi)
            val gutter = mmToPxLocal(2f, targetDpi)
            val aspect = 5f / 4f
            val cellWidth = mmToPxLocal(80f, targetDpi)
            val cellHeight = (cellWidth / aspect).toInt()
            val totalImageHeight = cellHeight * 3 + gutter * 2
            val availableH = availableHeight - (evenMargin * 2)
            val headerImageGap = mmToPxLocal(5f, targetDpi)
            val startY = logoBottom + headerImageGap + evenMargin + (availableH - totalImageHeight - headerImageGap) / 2
            val imageGridBottom = startY + totalImageHeight
            // Use smaller gap for image footer, add +2dp to text footer gap, add 3mm for trio
            val textFooterGapDp = 2f
            val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
            val baseGap = mmToPxLocal(3f, targetDpi) // 3mm base gap for trio
            val gap = if (footerType == "image") baseGap + mmToPxLocal(1f, targetDpi) else baseGap + mmToPxLocal(5f, targetDpi) + textFooterGapPx
            (imageGridBottom + gap).toFloat()
        } else if (layoutMode == "2x2") {
            val gutter = mmToPxLocal(2f, targetDpi)
            val headerImageGap = 0  // No gap - images start right after header
            val startY = logoBottom + headerImageGap
            val cellHeight = ((availableHeight - gutter) / 2).toInt()
            val imageGridBottom = startY + cellHeight * 2 + gutter
            val gap = if (footerType == "text") mmToPxLocal(3f, targetDpi) else 0  // 3mm gap (match print)
            (imageGridBottom + gap).toFloat()
        } else {
            // Solo: use fixed photo size (same calculation as in photo drawing)
            val photoAspectW = 8f
            val photoAspectH = 11f
            val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
            // Use fixed reference height (110mm content height) to calculate photo size
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
            val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
            val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
            val imageBottom = logoBottom + mmToPxLocal(2.5f, targetDpi) + photoHeight
            // 4.5mm gap between main image and footer text for solo shot on print
            val gap = if (footerType == "text") mmToPxLocal(4.5f, targetDpi) else 0
            (imageBottom + gap).toFloat()
        }

        // Calculate content boundaries for footer alignment
        val contentLeftForFooter: Int
        val contentRightForFooter: Int
        if (layoutMode == "single") {
            val photoAspectW = 8f
            val photoAspectH = 11f
            val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
            val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
            val photoLeft = (frameWidth - photoWidth) / 2
            contentLeftForFooter = photoLeft
            contentRightForFooter = photoLeft + photoWidth
        } else if (layoutMode == "4x2") {
            val gutter = mmToPxLocal(2f, targetDpi)
            val leftMargin = mmToPxLocal(5f, targetDpi)
            val rightMargin = mmToPxLocal(5f, targetDpi)
            val availableWidth = frameWidth - leftMargin - rightMargin
            val cellWidth = (availableWidth - gutter) / 2
            contentLeftForFooter = leftMargin
            contentRightForFooter = leftMargin + cellWidth * 2 + gutter
        } else if (layoutMode == "trio") {
            val evenMargin = mmToPxLocal(0.5f, targetDpi)
            val gutter = mmToPxLocal(1f, targetDpi)
            val aspect = 5f / 4f
            val availableW = frameWidth - (evenMargin * 2)
            val availableH = availableHeight - (evenMargin * 2)
            val hByW = (availableW / aspect).toInt()
            val hByH = (availableH - gutter * 2) / 3
            val cellHeight: Int
            val cellWidth: Int
            if (hByW * 3 + gutter * 2 <= availableH) {
                cellWidth = availableW
                cellHeight = hByW
            } else {
                cellHeight = kotlin.math.max(1, hByH)
                cellWidth = kotlin.math.max(1, (cellHeight * aspect).toInt())
            }
            val left = evenMargin + (availableW - cellWidth) / 2
            contentLeftForFooter = left
            contentRightForFooter = left + cellWidth
        } else {
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val availableW = frameWidth - leftPad - rightPad
            val photoAspectW = 8f
            val photoAspectH = 11f
            val maxPhotoWidth = availableW * 1.0f
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
            val soloPhotoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
            val gutter = mmToPxLocal(2f, targetDpi)
            val cellWidth = (soloPhotoWidth - gutter) / 2
            val gridLeft = leftPad + (availableW - soloPhotoWidth) / 2
            contentLeftForFooter = gridLeft
            contentRightForFooter = gridLeft + cellWidth * 2 + gutter
        }

        // Draw footer (text or image) - skip for trio and 4x2 layouts to maximize image space
        if (layoutMode != "trio" && layoutMode != "4x2") {
            if (footerType == "image") {
                val footerBitmap = getFooterBitmap()
                if (footerBitmap != null) {
                    val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                    val footerWidth = if (layoutMode == "single") {
                        // Solo: use photo width
                        val photoAspectW = 8f
                        val photoAspectH = 11f
                        val maxPhotoWidth = (frameWidth - mmToPxLocal(11f, targetDpi)) * 1.0f
                        val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                        val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                        kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                    } else {
                        mmToPxLocal(80f, targetDpi) // Always 80mm width for other layouts
                    }
                    val footerHeight = (footerWidth / footerAspectRatio).toInt() // Calculate height from aspect ratio
                    val footerLeft = (frameWidth - footerWidth) / 2
                    // Position footer image with proper gap below images (footerBaselineY already includes gap)
                    val footerTop = footerBaselineY.toInt()
                    val footerRect = android.graphics.Rect(footerLeft, footerTop, footerLeft + footerWidth, footerTop + footerHeight)
                    canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(footerBitmap, footerWidth, footerHeight, true), null, footerRect, null)
                }
            } else {
                val leftText = footerLeftTextPrint
                val dateText = if (showDateInFooter) printDateText else ""
                when (footerAlign) {
                    "left" -> {
                        if (leftText.isNotEmpty()) {
                            canvas.drawText(leftText, footerTextLeftX(contentLeftForFooter, paint, leftText), footerBaselineY, paint)
                        }
                        if (dateText.isNotEmpty()) {
                            val dw = paint.measureText(dateText)
                            paint.color = getFooterTextColorInt()
                            canvas.drawText(dateText, (contentRightForFooter - dw).toFloat(), footerBaselineY, paint)
                        }
                    }
                    "center" -> {
                        val combinedText = if (leftText.isNotEmpty() && dateText.isNotEmpty()) "$leftText  $dateText" else leftText + dateText
                        if (combinedText.isNotEmpty()) {
                            val tw = paint.measureText(combinedText)
                            val centerX = (contentLeftForFooter + contentRightForFooter) / 2f
                            canvas.drawText(combinedText, centerX - tw / 2, footerBaselineY, paint)
                        }
                    }
                    "right" -> {
                        if (dateText.isNotEmpty()) {
                            val dw = paint.measureText(dateText)
                            paint.color = getFooterTextColorInt()
                            canvas.drawText(dateText, (contentRightForFooter - dw).toFloat(), footerBaselineY, paint)
                        }
                        if (leftText.isNotEmpty()) {
                            val lw = paint.measureText(leftText)
                            canvas.drawText(leftText, (contentRightForFooter - lw).toFloat(), footerBaselineY, paint)
                        }
                    }
                }
            }

            // Draw QR code below footer if enabled
            val currentDownloadUrl = downloadUrl // Store in local variable to avoid smart cast issue
            if (qrCodeBelowFooter && currentDownloadUrl != null) {
                try {
                    // Generate QR code if not already generated
                    val qrBitmap = qrCodeBitmap ?: QRCodeGenerator.generateQRCode(currentDownloadUrl, 512)
                    if (qrBitmap != null) {
                        // Calculate footer bottom position
                        val footerBottom = if (footerType == "image") {
                            val footerBitmap = getFooterBitmap()
                            if (footerBitmap != null) {
                                val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                                val footerWidth = if (layoutMode == "single") {
                                    val photoAspectW = 8f
                                    val photoAspectH = 11f
                                    val maxPhotoWidth = (frameWidth - mmToPxLocal(11f, targetDpi)) * 1.0f
                                    val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                                    val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                                    kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                                } else {
                                    mmToPxLocal(80f, targetDpi)
                                }
                                val footerHeight = (footerWidth / footerAspectRatio).toInt()
                                footerBaselineY.toInt() + footerHeight
                            } else {
                                footerBaselineY.toInt() + (paint.textSize * 0.25f).toInt() // Approximate text height
                            }
                        } else {
                            footerBaselineY.toInt() + (paint.textSize * 0.25f).toInt() // Approximate text height
                        }

                        // Add gap between footer and QR code (5mm)
                        val qrGap = mmToPxLocal(5f, targetDpi)
                        val qrTop = footerBottom + qrGap

                        // Calculate QR code size (25mm width, maintain aspect ratio)
                        val qrWidth = mmToPxLocal(25f, targetDpi)
                        val qrHeight = qrWidth // QR codes are square
                        val qrLeft = (frameWidth - qrWidth) / 2 // Center horizontally

                        // Draw QR code
                        val qrRect = android.graphics.Rect(qrLeft, qrTop, qrLeft + qrWidth, qrTop + qrHeight)
                        canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(qrBitmap, qrWidth, qrHeight, true), null, qrRect, null)
                    }
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error drawing QR code below footer: ${e.message}", e)
                }
            }
        }

        return canvasBmp
    }

    private fun createPreviewComposition(): Bitmap? {
        var croppedBitmap = printCroppedBitmap ?: return null
        if (useCanonSelphyReferenceComposition()) {
            return composeCanonSelphyReferenceBitmapWithOverlay(croppedBitmap, portraitDualStripPreview = true)
        }
        if (mirrorImage) {
            try {
                val m = Matrix().apply { preScale(-1f, 1f) }
                croppedBitmap = Bitmap.createBitmap(croppedBitmap, 0, 0, croppedBitmap.width, croppedBitmap.height, m, true)
            } catch (_: Exception) { }
        }
        var layoutMode = intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
        if (layoutMode == "duo") layoutMode = "trio"
        val targetDpi = 203
        // Use print dimensions: 576 (80mm @ 203dpi) for classic4/2x2 and twin strip/4x2 to match print per-image resolution
        // 86mm for trio (2mm left + 4mm right)
        val frameWidth = when (layoutMode) {
            "trio" -> mmToPxLocal(86f, targetDpi)
            "2x2", "4x2" -> 576  // Same as print - avoid horizontal stretch on preview/gallery/upload
            else -> 576 + mmToPxLocal(11f, targetDpi)
        }
        // Get logo for aspect ratio calculation
        val logo = getHeaderBitmap()
        val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()

        // For trio layout, calculate image dimensions first to determine exact frame height
        var logoWidth = mmToPxLocal(80f, targetDpi)
        var trioImageWidth: Int? = null
        var trioImageHeight: Int? = null
        var trioTotalHeight: Int? = null

        // Calculate trio image dimensions first - fixed 80mm width with 5:4 aspect ratio
        if (layoutMode == "trio") {
            val evenMargin = mmToPxLocal(2f, targetDpi) // 2mm margin on all sides
            val gutter = mmToPxLocal(2f, targetDpi) // 2mm gutter between images
            val aspect = 5f / 4f // width/height ratio
            // Fixed 80mm width for trio images
            val cellWidth = mmToPxLocal(80f, targetDpi)
            // Calculate height from 80mm width using 5:4 aspect ratio
            val cellHeight = (cellWidth / aspect).toInt() // 80mm / (5/4) = 64mm height
            trioImageWidth = cellWidth
            trioImageHeight = cellHeight
            // Calculate total height needed: top margin + 3 images + 2 gutters + bottom margin
            trioTotalHeight = (evenMargin * 2) + (cellHeight * 3) + (gutter * 2)
            // Use 80mm width for logo to match images
            logoWidth = mmToPxLocal(80f, targetDpi)
        }

        // Set content height based on calculated trio dimensions or default
        // Increase content height for trio and 4x2 to accommodate header + gap + images
        val contentHeightPx = if (layoutMode == "trio" && trioTotalHeight != null) {
            // Add header height + gap to trio total height
            val logo = getHeaderBitmap()
            val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
            val logoH = (mmToPxLocal(80f, targetDpi) / logoAspectRatio).toInt()
            val headerImageGap = mmToPxLocal(7f, targetDpi) // 7mm gap for trio
            trioTotalHeight!! + logoH + headerImageGap // Add header height and gap
        } else if (layoutMode == "4x2") {
            // Increase 4x2 height to accommodate header + gap
            val logo = getHeaderBitmap()
            val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
            val evenMargin = mmToPxLocal(2f, targetDpi)
            val gutter = mmToPxLocal(2f, targetDpi)
            val contentWidth = (576 + mmToPxLocal(9f, targetDpi)) - mmToPxLocal(9f, targetDpi)
            val availableW = contentWidth - (evenMargin * 2)
            val cellWidth = (availableW - gutter) / 2
            val logoW = (cellWidth * 2 + gutter).toFloat()
            val logoH = (logoW / logoAspectRatio).toInt()
            val headerImageGap = mmToPxLocal(1f, targetDpi)
            mmToPxLocal(170f, targetDpi) + logoH + headerImageGap // Add header height and gap
        } else {
            mmToPxLocal(110f, targetDpi)
        }
        // No tail for all layouts in preview (tail removed, space moved to after QR code in print)
        val tailPx = 0 // No tail for any layout

        // logoHeight will be declared later when drawing the logo

        // Calculate footer height if footer type is image
        val footerHeightPx = if (footerType == "image") {
            val footerBitmap = getFooterBitmap()
            if (footerBitmap != null) {
                val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                // Use trio image width for trio, photo width for solo, 80mm for others
                val footerWidthPx = if (layoutMode == "trio" && trioImageWidth != null) {
                    trioImageWidth.toFloat() // Match image width for trio
                } else if (layoutMode == "single") {
                    val photoAspectW = 8f
                    val photoAspectH = 11f
                    val maxPhotoWidth = (frameWidth - mmToPxLocal(11f, targetDpi)) * 1.0f
                    val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                    val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                    kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight).toFloat()
                } else {
                    mmToPxLocal(80f, targetDpi).toFloat() // Always 80mm width for other layouts to maintain aspect ratio
                }
                (footerWidthPx / footerAspectRatio).toInt() // Calculate height from aspect ratio
            } else {
                0
            }
        } else {
            0 // Text footer doesn't add extra height
        }
        val footerGapPx = if (footerType == "image") mmToPxLocal(1f, targetDpi) else 0 // 1mm gap for image footer

        // Add 10mm total height (+5mm top + 5mm bottom) for preview borders
        // Include footer area height (gap + footer height)
        val footerAreaHeight = footerGapPx + footerHeightPx
        // For trio layout, use minimal bottom border since images fill the frame exactly
        // For 4x2 layout, no bottom border (only evenMargin)
        val bottomBorderPx = when (layoutMode) {
            "trio" -> mmToPxLocal(5f, targetDpi)
            "4x2" -> 0
            else -> mmToPxLocal(5f, targetDpi)
        }
        val topBorderPx = mmToPxLocal(5f, targetDpi)
        // For 2x2 layout, calculate frame height based on actual image grid + footer
        val frameHeight = if (layoutMode == "2x2") {
            val logo = getHeaderBitmap()
            val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
            val estimatedLogoWidth = mmToPxLocal(80f, targetDpi)
            val estimatedLogoHeight = (estimatedLogoWidth / logoAspectRatio).toInt()
            // 5mm padding each side, 8:11 cells
            val gutter = (frameWidth * 0.01).toInt()
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val availableW = frameWidth - leftPad - rightPad
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val availableHeightWithMargins = fixedReferenceHeight - (gutter * 2)
            val cellWidthFromW = (availableW - gutter) / 2
            val cellHeightFromH = (availableHeightWithMargins - gutter) / 2
            val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
            val cellHeight = (cellWidth * 11 / 8).toInt()
            val totalImageHeight = cellHeight * 2 + gutter
            val headerImageGap = 0
            val startY = topBorderPx + estimatedLogoHeight + headerImageGap // No vertical centering - images start right after header
            val imageGridBottom = startY + totalImageHeight
            // For 2x2 (Classic 4) use 3mm gap for text footer (match print); others 4mm
            val footerGap = if (footerType == "text") {
                if (layoutMode == "2x2") mmToPxLocal(3f, targetDpi) else mmToPxLocal(4f, targetDpi)
            } else 0
            val footerHeight = if (footerType == "image") footerHeightPx else 0
            val footerBottom = imageGridBottom + footerGap + footerHeight
            // Check if QR code is enabled
            val qrCodeEnabled = try {
                getPrefs().getBoolean(PREF_QR_CODE_ENABLED, true)
            } catch (e: Exception) {
                true // Default to enabled
            }
            // Add 20mm space after footer when QR is disabled, otherwise 1mm for main preview
            val spaceAfterFooter = if (!qrCodeEnabled) mmToPxLocal(20f, targetDpi) else mmToPxLocal(1f, targetDpi)
            footerBottom + spaceAfterFooter + bottomBorderPx
        } else if (layoutMode == "trio" || layoutMode == "4x2") {
            val evenMargin = mmToPxLocal(2f, targetDpi)
            val gutter = mmToPxLocal(2f, targetDpi)
            val topBorderPx = mmToPxLocal(5f, targetDpi)
            // 4x2: 5mm padding each side; trio: 2mm margins
            val availableW = if (layoutMode == "4x2") frameWidth - mmToPxLocal(10f, targetDpi) else frameWidth - (evenMargin * 2)
            val availableH = contentHeightPx - (evenMargin * 2) // Subtract top and bottom margins

            // Calculate logo height for header
            val logo = getHeaderBitmap()
            val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
            val logoW = if (layoutMode == "trio" && trioImageWidth != null) {
                trioImageWidth.toFloat()
            } else if (layoutMode == "4x2") {
                val cellWidth = (availableW - gutter) / 2
                (cellWidth * 2 + gutter).toFloat()
            } else {
                mmToPxLocal(80f, targetDpi).toFloat()
            }
            val logoH = (logoW / logoAspectRatio).toInt()
            val headerImageGap = when (layoutMode) {
                "4x2" -> mmToPxLocal(1f, targetDpi)
                "trio" -> mmToPxLocal(7f, targetDpi)
                else -> mmToPxLocal(5f, targetDpi)
            } // Gap between header and images (1mm for 4x2, 7mm for trio, 5mm for others)
            val availableHWithHeader = availableH - logoH - headerImageGap // Subtract header height and gap

            if (layoutMode == "trio") {
                val aspect = 5f / 4f // width/height ratio
                // Fixed 80mm width for trio images
                val cellWidth = mmToPxLocal(80f, targetDpi)
                val cellHeight = (cellWidth / aspect).toInt() // Calculate height from 80mm width (64mm)
                val totalImageHeight = cellHeight * 3 + gutter * 2
                val startY = topBorderPx + logoH + headerImageGap + evenMargin + (availableHWithHeader - totalImageHeight) / 2 // Account for header and gap
                val imageGridBottom = startY + totalImageHeight
                // Include footer space for trio layout - add 3mm gap between images and footer
                val baseGap = mmToPxLocal(3f, targetDpi) // 3mm base gap for trio
                val footerGap = if (footerType == "text") baseGap + mmToPxLocal(4f, targetDpi) else baseGap + mmToPxLocal(1f, targetDpi)
                val footerHeight = if (footerType == "image") footerHeightPx else 0
                val footerBottom = imageGridBottom + footerGap + footerHeight
                // In main preview: do NOT reserve space for QR code - QR code is NOT shown in main preview
                // No extra space after footer for trio layout in main preview
                val qrCodeSpacePx = 0 // No space after footer for trio in main preview
                footerBottom + qrCodeSpacePx + evenMargin + bottomBorderPx
            } else { // 4x2 - 8:11 per image, no vertical centering (dynamic height)
                val cellWidthFromW = (availableW - gutter) / 2
                val cellHeightFromH = ((availableHWithHeader - gutter * 3) / 4f).toInt()
                val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
                val cellHeight = (cellWidth * 11 / 8).toInt()
                val totalImageHeight = cellHeight * 4 + gutter * 3
                val startY = topBorderPx + logoH + headerImageGap + evenMargin // No centering - images start right after header
                val imageGridBottom = startY + totalImageHeight
                // Include footer space for 4x2 layout - footer sits at bottom with no margin below
                val footerGap = if (footerType == "text") {
                    val textFooterGapDp = 2f
                    val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
                    mmToPxLocal(5f, targetDpi) + textFooterGapPx // Match footerBaselineY calculation
                } else {
                    mmToPxLocal(1f, targetDpi)
                }
                val footerHeight = if (footerType == "image") {
                    footerHeightPx
                } else {
                    // For text footer, estimate text descent (text extends below baseline)
                    // Approximate: text size * 0.25 for typical font descent
                    val estimatedTextSize = (frameWidth * (110f / 80f) * footerFontSize)
                    (estimatedTextSize * 0.25f).toInt()
                }
                val footerBottom = imageGridBottom + footerGap + footerHeight
                // In main preview: do NOT reserve space for QR code - QR code is NOT shown in main preview
                // No extra space after footer for 4x2 layout in main preview
                val qrCodeSpacePx = 0 // No space after footer for 4x2 in main preview
                // Footer sits at bottom edge
                footerBottom + qrCodeSpacePx + bottomBorderPx
            }
        } else {
            // For solo and other layouts: add 20mm space after footer when QR is disabled
            val qrCodeEnabled = try {
                getPrefs().getBoolean(PREF_QR_CODE_ENABLED, true)
            } catch (e: Exception) {
                true // Default to enabled
            }
            val spaceAfterFooter = if (!qrCodeEnabled) mmToPxLocal(20f, targetDpi) else 0
            contentHeightPx + footerAreaHeight + tailPx + spaceAfterFooter + topBorderPx + bottomBorderPx
        }
        var canvasBmp = Bitmap.createBitmap(frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
        var canvas = Canvas(canvasBmp)
        canvas.drawColor(android.graphics.Color.WHITE)

        // Draw logo on top for preview (no top margin) - now include header for trio and 4x2
        // logoWidth already declared above, just declare other variables
        var logoBottom: Int
        var availableHeight: Int
        var logoLeft = 0
        var logoTop = 0
        var logoHeight = 0

        // Calculate logo dimensions for all layouts
        // Trio: 2mm+4mm; 2x2/4x2: 5mm padding each side; others: 5mm+6mm
        val leftMarginPx = when (layoutMode) {
            "trio" -> mmToPxLocal(2f, targetDpi)
            "2x2", "4x2" -> mmToPxLocal(5f, targetDpi)  // 5mm left padding
            else -> mmToPxLocal(5f, targetDpi)
        }
        val rightMarginPx = when (layoutMode) {
            "trio" -> mmToPxLocal(4f, targetDpi)
            "2x2", "4x2" -> mmToPxLocal(5f, targetDpi)  // 5mm right padding
            else -> mmToPxLocal(6f, targetDpi)
        }
        val availableWidth = frameWidth - leftMarginPx - rightMarginPx

        if (layoutMode == "trio") {
            logoWidth = mmToPxLocal(80f, targetDpi) // Fixed 80mm width for trio to match images
            logoLeft = leftMarginPx + (availableWidth - logoWidth) / 2
        } else if (layoutMode == "4x2") {
            // For 4x2: 5mm padding each side, 8:11 cells, logo matches grid width
            val gutter = mmToPxLocal(2f, targetDpi)
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val evenMargin = mmToPxLocal(2f, targetDpi) // Vertical margins for height calc
            val availableW = frameWidth - leftPad - rightPad
            val availableH = contentHeightPx - (evenMargin * 2)
            val cellWidthFromW = (availableW - gutter) / 2
            val cellHeightFromH = ((availableH - gutter * 3) / 4f).toInt()
            val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
            logoWidth = (cellWidth * 2 + gutter).toInt()
            logoLeft = leftMarginPx + (availableWidth - logoWidth) / 2
        } else if (layoutMode == "single") {
            // Solo: calculate photo left position and match header to it
            val photoAspectW = 8f
            val photoAspectH = 11f
            val maxPhotoWidth = (frameWidth - mmToPxLocal(9f, targetDpi)) * 1.0f
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
            val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
            val photoLeft = leftMarginPx + (availableWidth - photoWidth) / 2
            // Match header width to photo width and align left
            logoWidth = photoWidth
            logoLeft = photoLeft
        } else if (layoutMode == "2x2") {
            // 2x2: 5mm padding, 8:11 taller grid
            val gutter = (frameWidth * 0.01).toInt()
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val availW = frameWidth - leftPad - rightPad
            val fixedRefH = mmToPxLocal(110f, targetDpi)
            val availH = fixedRefH - (gutter * 2)
            val cellWidthFromW = (availW - gutter) / 2
            val cellHeightFromH = (availH - gutter) / 2
            val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
            val gridWidth = cellWidth * 2 + gutter
            val gridLeft = leftPad + (frameWidth - leftPad - rightPad - gridWidth) / 2
            logoWidth = gridWidth
            logoLeft = gridLeft
        } else {
            logoWidth = mmToPxLocal(80f, targetDpi) // Default 80mm width
            // Position with 5mm left margin and 6mm right margin
            val leftMarginPx = mmToPxLocal(5f, targetDpi)
            val rightMarginPx = mmToPxLocal(6f, targetDpi)
            val availableWidth = frameWidth - leftMarginPx - rightMarginPx
            logoLeft = leftMarginPx + (availableWidth - logoWidth) / 2
        }

        logoHeight = (logoWidth / logoAspectRatio).toInt()
        logoTop = topBorderPx // Start after top border
        // Add 4dp left and right margins to header for proper centering
        val headerMarginDp = 4f
        val headerMarginPx = (headerMarginDp * resources.displayMetrics.density).toInt()
        // Use the already declared leftMarginPx and rightMarginPx from above
        // Calculate total width including header margins, then position it starting from left margin
        val totalHeaderWidth = logoWidth + (headerMarginPx * 2)
        val centeredLeft = leftMarginPx + (availableWidth - totalHeaderWidth) / 2
        // Logo starts after the left margin within the centered position
        val logoLeftWithMargin = centeredLeft + headerMarginPx
        val logoRect = android.graphics.Rect(logoLeftWithMargin, logoTop, logoLeftWithMargin + logoWidth, logoTop + logoHeight)
        canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, logoRect, null)
        logoBottom = logoTop + logoHeight

        // Calculate available height accounting for header and gap
        val marginBottomPxForHeight = (20f * resources.displayMetrics.density).toInt()
        // Use appropriate gap size: 0 for 2x2 (no space between header and images), 1mm for 4x2, 5mm for trio
        val headerImageGap = when (layoutMode) {
            "2x2" -> 0  // No space between header and main images for classic 4
            "4x2" -> mmToPxLocal(1f, targetDpi)
            "trio" -> mmToPxLocal(5f, targetDpi)
            else -> mmToPxLocal(5f, targetDpi)
        }
        val textTop = contentHeightPx - (marginBottomPxForHeight + mmToPxLocal(5f, targetDpi)) + mmToPxLocal(5f, targetDpi)
        // For trio, 4x2, and 2x2, account for header gap in available height
        if (layoutMode == "trio" || layoutMode == "4x2" || layoutMode == "2x2") {
            availableHeight = textTop - logoBottom - headerImageGap - (contentHeightPx * 0.01).toInt()
        } else {
            availableHeight = textTop - logoBottom - (contentHeightPx * 0.01).toInt()
        }

        // For solo layout, use fixed photo size regardless of header height
        if (layoutMode == "single") {
            val photoAspectW = 8f
            val photoAspectH = 11f
            // Use fixed maximum photo width (don't depend on availableHeight which changes with header)
            val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
            // Use a fixed reference height (110mm content height) to calculate photo size, not availableHeight
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
            val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
            val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
            val imageBottom = logoBottom + mmToPxLocal(2.5f, targetDpi) + photoHeight // 2mm gap below logo + photo height
            // Calculate footer height if footer type is image
            // 4.5mm gap between main image and footer text only on print for solo; no extra gap for image footer
            val footerGapForSolo = if (footerType == "text") mmToPxLocal(4.5f, targetDpi) else 0
            val footerHeightForSolo = if (footerType == "image") {
                val footerBitmap = getFooterBitmap()
                if (footerBitmap != null) {
                    val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                    val footerWidthPx = mmToPxLocal(80f, targetDpi) // Use 80mm width for footer
                    (footerWidthPx / footerAspectRatio).toInt()
                } else {
                    0
                }
            } else {
                0 // Text footer doesn't add extra height
            }
            val footerBottom = imageBottom + footerGapForSolo + footerHeightForSolo
            // 2mm space after text footer, 2mm for image footer
            val bottomMargin = if (footerType == "text") mmToPxLocal(4f, targetDpi) else mmToPxLocal(2f, targetDpi)
            val newFrameHeight = footerBottom + bottomMargin

            // Recreate canvas with correct height
            canvasBmp = Bitmap.createBitmap(frameWidth, newFrameHeight.toInt(), Bitmap.Config.ARGB_8888)
            canvas = Canvas(canvasBmp)
            canvas.drawColor(android.graphics.Color.WHITE)

            // Redraw logo with correct positioning
            val newLogoRect = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoWidth, logoTop + logoHeight)
            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, newLogoRect, null)
        } else if (layoutMode == "2x2") {
            // 5mm padding each side, 8:11 taller cells, no header gap
            val gutter = (frameWidth * 0.01).toInt()
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val availableW = frameWidth - leftPad - rightPad
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val availableHeightWithMargins = fixedReferenceHeight - (gutter * 2)
            val cellWidthFromW = (availableW - gutter) / 2
            val cellHeightFromH = (availableHeightWithMargins - gutter) / 2
            val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
            val cellHeight = (cellWidth * 11 / 8).toInt()
            val totalImageHeight = cellHeight * 2 + gutter
            val headerImageGap = 0
            val startY = logoBottom + headerImageGap // No vertical centering - images start right after header
            val imageGridBottom = startY + totalImageHeight

            // Calculate footer position
            // For 2x2 layout (Classic 4), use 3mm gap for text footer (match print); others 4mm
            val footerGap = if (footerType == "text") {
                if (layoutMode == "2x2") mmToPxLocal(3f, targetDpi) else mmToPxLocal(4f, targetDpi)
            } else {
                0 // 0mm gap for image footer
            }
            val footerHeight = if (footerType == "image") footerHeightPx else 0
            val footerBottom = imageGridBottom + footerGap + footerHeight
            // 10mm space between text footer and bottom border, 2mm for image footer (main preview only)
            val bottomMargin = if (footerType == "text") mmToPxLocal(10f, targetDpi) else mmToPxLocal(2f, targetDpi)
            val newFrameHeight = footerBottom + bottomMargin

            // Recreate canvas with correct height
            canvasBmp = Bitmap.createBitmap(frameWidth, newFrameHeight.toInt(), Bitmap.Config.ARGB_8888)
            canvas = Canvas(canvasBmp)
            canvas.drawColor(android.graphics.Color.WHITE)

            // Redraw logo with correct positioning
            val newLogoRect = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoWidth, logoTop + logoHeight)
            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, newLogoRect, null)
            // Update logoBottom after redrawing
            logoBottom = logoTop + logoHeight
        }

        // Draw images and footer (same logic as composeFinalFrameAfterEdit but with logo)
        when (layoutMode) {
            "single" -> {
                // Solo layout
                // Solo: use fixed photo size regardless of header height
                val photoAspectW = 8f
                val photoAspectH = 11f
                // Use fixed maximum photo width (don't depend on availableHeight which changes with header)
                val maxPhotoWidth = (frameWidth - mmToPxLocal(9f, targetDpi)) * 1.0f
                // Use a fixed reference height (110mm content height) to calculate photo size
                val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
                // Position with 5mm left margin and 6mm right margin, then add 4dp image margins
                val leftMarginPx = mmToPxLocal(5f, targetDpi)
                val rightMarginPx = mmToPxLocal(6f, targetDpi)
                val availableWidth = frameWidth - leftMarginPx - rightMarginPx
                val imageMarginDp = 4f
                val imageMarginPx = (imageMarginDp * resources.displayMetrics.density).toInt()
                val photoLeft = leftMarginPx + (availableWidth - photoWidth) / 2 + imageMarginPx
                val photoTop = logoBottom // No gap below logo for print/preview
                val rect = android.graphics.Rect(photoLeft, photoTop, photoLeft + photoWidth, photoTop + photoHeight)
                canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(croppedBitmap, photoWidth, photoHeight, true), null, rect, null)
            }
            "2x2" -> {
                // 5mm left/right padding, 8:11 taller cells (classic 4)
                val gutter = (frameWidth * 0.01).toInt()
                val leftMargin = mmToPxLocal(5f, targetDpi)
                val rightMargin = mmToPxLocal(5f, targetDpi)
                val availableW = frameWidth - leftMargin - rightMargin
                val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                val availableHeightWithMargins = fixedReferenceHeight - (gutter * 2)
                // 8:11 taller cells: cellHeight = cellWidth * 11/8
                val cellWidthFromW = (availableW - gutter) / 2
                val cellHeightFromH = (availableHeightWithMargins - gutter) / 2
                val cellWidthFromH = (cellHeightFromH * 8 / 11)
                val cellWidth = min(cellWidthFromW, cellWidthFromH)
                val cellHeight = (cellWidth * 11 / 8).toInt()
                val totalImageHeight = cellHeight * 2 + gutter
                // Center grid horizontally (match print)
                val gridLeft = leftMargin + (availableW - (cellWidth * 2 + gutter)) / 2
                val headerImageGap = 0  // No space between header and images for classic 4
                val startY = logoBottom + headerImageGap // No vertical centering - images start right after header

                val positions = arrayOf(
                    android.graphics.Rect(gridLeft, startY, gridLeft + cellWidth, startY + cellHeight),
                    android.graphics.Rect(gridLeft + cellWidth + gutter, startY, gridLeft + cellWidth * 2 + gutter, startY + cellHeight),
                    android.graphics.Rect(gridLeft, startY + cellHeight + gutter, gridLeft + cellWidth, startY + cellHeight * 2 + gutter),
                    android.graphics.Rect(gridLeft + cellWidth + gutter, startY + cellHeight + gutter, gridLeft + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
                )
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (i in 0 until 4) {
                        val photoPath = photoPaths[i]
                        val photoBitmap = decodeBitmapWithExifOrientation(photoPath, mirrorHorizontally = false)
                        if (photoBitmap != null) {
                            val cropped = cropCenterToAspect(photoBitmap, 8f/11f)
                            val adjustedRect = applyQuadrantOffset(layoutMode, i, positions[i])
                            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true), null, adjustedRect, null)
                        }
                    }
                }
            }
            "duo" -> {
                // Two images stacked vertically (one above the other)
                val gutter = (frameHeight * 0.01).toInt()
                val cellWidth = (frameWidth * 0.98f).toInt()
                val cellHeight = (availableHeight - gutter) / 2
                // Position with 5mm left margin and 6mm right margin
                val leftMarginPx = mmToPxLocal(5f, targetDpi)
                val rightMarginPx = mmToPxLocal(6f, targetDpi)
                val availableWidth = frameWidth - leftMarginPx - rightMarginPx
                val left = leftMarginPx + (availableWidth - cellWidth) / 2
                val startY = logoBottom + (frameHeight * 0.02).toInt()

                val topRect = android.graphics.Rect(left, startY, left + cellWidth, startY + cellHeight)
                val bottomRect = android.graphics.Rect(left, startY + cellHeight + gutter, left + cellWidth, startY + cellHeight * 2 + gutter)

                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 2) {
                    val topBmp = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false)
                    val bottomBmp = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false)
                    if (topBmp != null && bottomBmp != null) {
                        val topCropped = cropCenterToAspect(topBmp, 16f/9f)
                        val bottomCropped = cropCenterToAspect(bottomBmp, 16f/9f)
                        val topScaled = Bitmap.createScaledBitmap(topCropped, cellWidth, cellHeight, true)
                        val bottomScaled = Bitmap.createScaledBitmap(bottomCropped, cellWidth, cellHeight, true)
                        canvas.drawBitmap(topScaled, null, topRect, null)
                        canvas.drawBitmap(bottomScaled, null, bottomRect, null)
                    }
                } else {
                    val sc = cropCenterToAspect(croppedBitmap, 16f/9f)
                    canvas.drawBitmap(Bitmap.createScaledBitmap(sc, cellWidth, cellHeight, true), null, topRect, null)
                    canvas.drawBitmap(Bitmap.createScaledBitmap(sc, cellWidth, cellHeight, true), null, bottomRect, null)
                }
            }
            "trio" -> {
                // Three images stacked vertically with fixed 80mm width and 5:4 aspect ratio
                val evenMargin = mmToPxLocal(2f, targetDpi) // 2mm margin on all sides
                val gutter = mmToPxLocal(2f, targetDpi) // 2mm gutter between images
                val aspect = 5f / 4f // width/height ratio
                val topBorderPx = mmToPxLocal(5f, targetDpi) // Top border
                // Fixed 80mm width for trio images
                val cellWidth = mmToPxLocal(80f, targetDpi)
                // Calculate height from 80mm width using 5:4 aspect ratio (80mm / (5/4) = 64mm)
                val cellHeight = (cellWidth / aspect).toInt()
                // Update logoWidth and trioImageWidth to match fixed 80mm width
                logoWidth = cellWidth
                trioImageWidth = cellWidth
                // Add 4dp left and right margins to main images
                val imageMarginDp = 4f
                val imageMarginPx = (imageMarginDp * resources.displayMetrics.density).toInt()
                // Position images with margins: trio uses 2mm left + 4mm right, others use 5mm left + 6mm right
                val leftMarginPx = if (layoutMode == "trio") mmToPxLocal(2f, targetDpi) else mmToPxLocal(5f, targetDpi)
                val rightMarginPx = if (layoutMode == "trio") mmToPxLocal(4f, targetDpi) else mmToPxLocal(6f, targetDpi)
                val availableWidth = frameWidth - leftMarginPx - rightMarginPx
                val contentWidth = if (layoutMode == "trio") {
                    frameWidth - mmToPxLocal(6f, targetDpi) // Frame width minus borders (2mm left + 4mm right)
                } else {
                    frameWidth - mmToPxLocal(11f, targetDpi) // Frame width minus borders (5mm left + 6mm right)
                }
                val left = leftMarginPx + (availableWidth - cellWidth) / 2 + imageMarginPx // Position with margins + image margin
                val totalImageHeight = cellHeight * 3 + gutter * 2
                // Use available height to center vertically
                val availableH = availableHeight - (evenMargin * 2) // Subtract top and bottom margins
                // Add gap between header and images (7mm gap for trio)
                val headerImageGap = mmToPxLocal(7f, targetDpi)
                // Start after header with gap, then center vertically in remaining space
                val startY = logoBottom + headerImageGap + evenMargin + (availableH - totalImageHeight - headerImageGap) / 2

                val r1 = android.graphics.Rect(left, startY, left + cellWidth, startY + cellHeight)
                val r2 = android.graphics.Rect(left, startY + cellHeight + gutter, left + cellWidth, startY + cellHeight * 2 + gutter)
                val r3 = android.graphics.Rect(left, startY + cellHeight * 2 + gutter * 2, left + cellWidth, startY + cellHeight * 3 + gutter * 2)

                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 3) {
                    val b1 = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: croppedBitmap
                    val b2 = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: croppedBitmap
                    val b3 = decodeBitmapWithExifOrientation(photoPaths[2], mirrorHorizontally = false) ?: croppedBitmap
                    // Crop images to 5:4 aspect ratio to maintain consistent sizing
                    val c1 = cropCenterToAspect(b1, 5f/4f)
                    val c2 = cropCenterToAspect(b2, 5f/4f)
                    val c3 = cropCenterToAspect(b3, 5f/4f)
                    // Scale to exact cell dimensions while maintaining aspect ratio
                    canvas.drawBitmap(Bitmap.createScaledBitmap(c1, cellWidth, cellHeight, true), null, r1, null)
                    canvas.drawBitmap(Bitmap.createScaledBitmap(c2, cellWidth, cellHeight, true), null, r2, null)
                    canvas.drawBitmap(Bitmap.createScaledBitmap(c3, cellWidth, cellHeight, true), null, r3, null)
                } else {
                    val sc = cropCenterToAspect(croppedBitmap, 5f/4f)
                    val scaled = Bitmap.createScaledBitmap(sc, cellWidth, cellHeight, true)
                    canvas.drawBitmap(scaled, null, r1, null)
                    canvas.drawBitmap(scaled, null, r2, null)
                    canvas.drawBitmap(scaled, null, r3, null)
                }
            }
            "4x2" -> {
                // 5mm padding each side, 8:11 per image (twin strip) - same resolution as print
                val gutter = mmToPxLocal(2f, targetDpi)
                val evenMargin = mmToPxLocal(2f, targetDpi) // Vertical margins
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftPad - rightPad
                val availableHeightWithMargins = availableHeight - (evenMargin * 2)
                // Per-image 8:11: constrain by both width and height to avoid stretch
                val cellWidthFromW = (availableWidth - gutter) / 2
                val cellHeightFromH = ((availableHeightWithMargins - gutter * 3) / 4f).toInt()
                val cellWidthFromH = (cellHeightFromH * 8 / 11)
                val cellWidth = min(cellWidthFromW, cellWidthFromH)
                val cellHeight = (cellWidth * 11 / 8).toInt()
                val leftMargin = leftPad + (availableWidth - (cellWidth * 2 + gutter)) / 2
                val totalImageHeight = cellHeight * 4 + gutter * 3
                val headerImageGap = mmToPxLocal(1f, targetDpi)
                val startY = logoBottom + headerImageGap + evenMargin // No centering - images start right after header
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (row in 0 until 4) {
                        val photoPath = photoPaths[row]
                        val photoBitmap = decodeBitmapWithExifOrientation(photoPath, mirrorHorizontally = false)
                        if (photoBitmap != null) {
                            val cropped = cropCenterToAspect(photoBitmap, 8f/11f)
                            val leftRect = android.graphics.Rect(leftMargin, startY + row * (cellHeight + gutter), leftMargin + cellWidth, startY + (row + 1) * cellHeight + row * gutter)
                            val rightRect = android.graphics.Rect(leftMargin + cellWidth + gutter, startY + row * (cellHeight + gutter), leftMargin + cellWidth * 2 + gutter, startY + (row + 1) * cellHeight + row * gutter)
                            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true), null, leftRect, null)
                            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true), null, rightRect, null)
                        }
                    }
                }
            }
        }

        // Draw footer
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.typeface = getFooterTypeface()
        paint.color = getFooterTextColorInt()
        paint.textSize = (frameWidth * (110f / 80f) * footerFontSize)
        paint.isFakeBoldText = true

        // Declare marginBottomPx for use in footerBaselineY calculation
        val marginBottomPx = (20f * resources.displayMetrics.density).toInt()

        val footerBaselineY = if (layoutMode == "4x2") {
            // Match image drawing: 5mm padding each side, 8:11 cells
            val gutter = mmToPxLocal(2f, targetDpi)
            val evenMargin = mmToPxLocal(2f, targetDpi) // Vertical margins
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val availableWidth = frameWidth - leftPad - rightPad
            val availableHeightWithMargins = availableHeight - (evenMargin * 2)
            val cellWidthFromW = (availableWidth - gutter) / 2
            val cellHeightFromH = ((availableHeightWithMargins - gutter * 3) / 4f).toInt()
            val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
            val cellHeight = (cellWidth * 11 / 8).toInt()
            val totalImageHeight = cellHeight * 4 + gutter * 3
            // Match the image drawing - start right after header with gap (no vertical centering)
            val headerImageGap = mmToPxLocal(1f, targetDpi)
            val startY = logoBottom + headerImageGap + evenMargin
            val imageGridBottom = startY + totalImageHeight
            // Use smaller gap for image footer, add +2dp to text footer gap
            val textFooterGapDp = 2f
            val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
            val gap = if (footerType == "image") mmToPxLocal(1f, targetDpi) else mmToPxLocal(5f, targetDpi) + textFooterGapPx
            (imageGridBottom + gap).toFloat()
        } else if (layoutMode == "duo") {
            // For Duo, calculate footer position based on actual image grid bottom
            val gutter = (frameHeight * 0.02).toInt()
            val startY = logoBottom // No gap below logo for print/preview // 0.5mm from top
            val cellHeight = ((availableHeight - gutter) / 2).toInt()
            val imageGridBottom = startY + cellHeight * 2 + gutter
            // Use smaller gap for image footer, add +2dp to text footer gap
            val textFooterGapDp = 2f
            val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
            val gap = if (footerType == "image") mmToPxLocal(1f, targetDpi) else mmToPxLocal(5f, targetDpi) + textFooterGapPx
            (imageGridBottom + gap).toFloat()
        } else if (layoutMode == "2x2") {
            // 5mm padding each side, 8:11 taller cells
            val gutter = (frameWidth * 0.01).toInt()
            val leftMargin = mmToPxLocal(5f, targetDpi)
            val rightMargin = mmToPxLocal(5f, targetDpi)
            val availableW = frameWidth - leftMargin - rightMargin
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val availableHeightWithMargins = fixedReferenceHeight - (gutter * 2)
            val cellWidthFromW = (availableW - gutter) / 2
            val cellHeightFromH = (availableHeightWithMargins - gutter) / 2
            val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
            val cellHeight = (cellWidth * 11 / 8).toInt()
            val totalImageHeight = cellHeight * 2 + gutter
            val headerImageGap = 0
            val startY = logoBottom + headerImageGap // No vertical centering - images start right after header
            val imageGridBottom = startY + totalImageHeight
            // Use smaller gap for image footer, add +2dp to text footer gap
            // For 2x2 layout (Classic 4), use 3mm gap for text footer (match print)
            val textFooterGapDp = 2f
            val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
            val gap = if (footerType == "image") mmToPxLocal(1f, targetDpi) else mmToPxLocal(3f, targetDpi) + textFooterGapPx
            val footerBottom = imageGridBottom + gap
            // Add 2mm margin between footer and bottom border for classic4
            (footerBottom + mmToPxLocal(2f, targetDpi)).toFloat()
        } else if (layoutMode == "single") {
            // Solo: anchor footer to actual photo bottom (independent of paper length)
            // Use fixed photo size (same calculation as in photo drawing)
            val startY = logoBottom + mmToPxLocal(2.5f, targetDpi) // 2mm gap below logo + 0.5mm original
            val photoAspectW = 8f
            val photoAspectH = 11f
            val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
            // Use fixed reference height (110mm content height) to calculate photo size
            val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
            val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
            val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
            val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
            val imageBottom = startY + photoHeight
            // 0.5mm gap between main image and footer text for solo shot on print; +2dp for text footer
            val textFooterGapDp = 2f
            val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
            val gap = if (footerType == "image") mmToPxLocal(1f, targetDpi) else mmToPxLocal(4.5f, targetDpi) + textFooterGapPx
            (imageBottom + gap).toFloat()
        } else if (layoutMode == "trio") {
            // Calculate footer position based on fixed 80mm width trio images
            val evenMargin = mmToPxLocal(2f, targetDpi) // 2mm margin on all sides
            val gutter = mmToPxLocal(2f, targetDpi) // 2mm gutter between images
            val aspect = 5f / 4f // width/height ratio
            // Fixed 80mm width for trio images
            val cellWidth = mmToPxLocal(80f, targetDpi)
            val cellHeight = (cellWidth / aspect).toInt() // Calculate height from 80mm width (64mm)
            val totalImageHeight = cellHeight * 3 + gutter * 2
            // Match the image drawing calculation - start after header
            val availableH = availableHeight - (evenMargin * 2) // Subtract top and bottom margins
            val startY = logoBottom + evenMargin + (availableH - totalImageHeight) / 2
            val imageGridBottom = startY + totalImageHeight
            // Use smaller gap for image footer, add +2dp to text footer gap, add 3mm for trio
            val textFooterGapDp = 2f
            val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
            val baseGap = mmToPxLocal(3f, targetDpi) // 3mm base gap for trio
            val gap = if (footerType == "image") baseGap + mmToPxLocal(1f, targetDpi) else baseGap + mmToPxLocal(5f, targetDpi) + textFooterGapPx
            (imageGridBottom + gap).toFloat()
        } else if (layoutMode == "4x2") {
            // Calculate footer position based on actual 4x2 image grid (5mm padding each side)
            val evenMargin = mmToPxLocal(2f, targetDpi) // Vertical margins
            val gutter = mmToPxLocal(2f, targetDpi)
            val leftPad = mmToPxLocal(5f, targetDpi)
            val rightPad = mmToPxLocal(5f, targetDpi)
            val availableWidth = frameWidth - leftPad - rightPad
            val cellWidth = (availableWidth - gutter) / 2
            val availableHeightWithMargins = availableHeight - (evenMargin * 2)
            val cellHeight = ((availableHeightWithMargins - gutter * 3) / 4f).toInt()
            val totalImageHeight = cellHeight * 4 + gutter * 3
            // Match the image drawing calculation - start after header with gap
            val headerImageGap = mmToPxLocal(1f, targetDpi)
            // availableHeightWithMargins already accounts for margins, and availableHeight accounts for logoBottom
            val startY = logoBottom + headerImageGap + evenMargin + (availableHeightWithMargins - totalImageHeight - headerImageGap) / 2
            val imageGridBottom = startY + totalImageHeight
            // Use smaller gap for image footer, add +2dp to text footer gap
            val textFooterGapDp = 2f
            val textFooterGapPx = (textFooterGapDp * resources.displayMetrics.density).toInt()
            val gap = if (footerType == "image") mmToPxLocal(1f, targetDpi) else mmToPxLocal(5f, targetDpi) + textFooterGapPx
            (imageGridBottom + gap).toFloat()
        } else {
            (contentHeightPx - marginBottomPx).toFloat()
        }

        val (contentLeftForFooter, contentRightForFooter) = previewFooterContentBounds(
            layoutMode, frameWidth, availableHeight, targetDpi
        )
        val footerMarginDp = 4f
        val footerMarginPx = (footerMarginDp * resources.displayMetrics.density).toInt()

        // Draw footer (text or image) - include for all layouts
        if (footerType == "image") {
            val footerBitmap = getFooterBitmap()
            if (footerBitmap != null) {
                val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                // Calculate footer width to match image width for each layout
                val footerWidth = if (layoutMode == "single") {
                    // Solo: use photo width
                    val photoAspectW = 8f
                    val photoAspectH = 11f
                    val maxPhotoWidth = (frameWidth - mmToPxLocal(11f, targetDpi)) * 1.0f
                    val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                    val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                    kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                } else if (layoutMode == "trio") {
                    mmToPxLocal(80f, targetDpi).toFloat() // Always 80mm width for trio footer
                } else if (layoutMode == "4x2") {
                    // Match image grid width for 4x2 (5mm padding each side)
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val leftPad = mmToPxLocal(5f, targetDpi)
                    val rightPad = mmToPxLocal(5f, targetDpi)
                    val availableW = frameWidth - leftPad - rightPad
                    val cellWidth = (availableW - gutter) / 2
                    (cellWidth * 2 + gutter).toFloat()
                } else {
                    mmToPxLocal(80f, targetDpi).toFloat() // Always 80mm width for other layouts
                }
                val footerHeight = (footerWidth.toInt() / footerAspectRatio).toInt() // Calculate height from aspect ratio
                // Add 4dp left and right margins to footer
                val footerMarginDp = 4f
                val footerMarginPx = (footerMarginDp * resources.displayMetrics.density).toInt()
                val footerLeft = (frameWidth - footerWidth.toInt()) / 2 + footerMarginPx // Center the footer + margin
                // Position footer image at baseline (no extra offset for 4x2 to eliminate margin below)
                val footerTop = if (layoutMode == "4x2") footerBaselineY.toInt() else footerBaselineY.toInt() + mmToPxLocal(1f, targetDpi)
                val footerRect = android.graphics.Rect(footerLeft, footerTop, footerLeft + footerWidth.toInt(), footerTop + footerHeight)
                canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(footerBitmap, footerWidth.toInt(), footerHeight, true), null, footerRect, null)
            }
        } else {
            val leftText = footerLeftTextPrint
            val dateText = if (showDateInFooter) printDateText else ""

            if (leftText.isNotEmpty() || dateText.isNotEmpty()) {
                when (footerAlign) {
                    "left" -> {
                        if (leftText.isNotEmpty()) {
                            canvas.drawText(leftText, footerTextLeftX(contentLeftForFooter, paint, leftText), footerBaselineY, paint)
                        }
                        if (dateText.isNotEmpty()) {
                            val dw = paint.measureText(dateText)
                            paint.color = getFooterTextColorInt()
                            canvas.drawText(dateText, (contentRightForFooter - dw).toFloat(), footerBaselineY, paint)
                        }
                    }
                    "center" -> {
                        val combinedText = if (leftText.isNotEmpty() && dateText.isNotEmpty()) "$leftText  $dateText" else leftText + dateText
                        if (combinedText.isNotEmpty()) {
                            val tw = paint.measureText(combinedText)
                            val centerX = (contentLeftForFooter + contentRightForFooter) / 2f
                            canvas.drawText(combinedText, centerX - tw / 2, footerBaselineY, paint)
                        }
                    }
                    "right" -> {
                        if (dateText.isNotEmpty()) {
                            val dw = paint.measureText(dateText)
                            paint.color = getFooterTextColorInt()
                            canvas.drawText(dateText, (contentRightForFooter - dw).toFloat(), footerBaselineY, paint)
                        }
                        if (leftText.isNotEmpty()) {
                            val lw = paint.measureText(leftText)
                            canvas.drawText(leftText, (contentRightForFooter - lw).toFloat(), footerBaselineY, paint)
                        }
                    }
                }
            }
        }

        return canvasBmp
    }

    // Create preview bitmap with header and footer inside the border
    private fun createMainImageOnly(): Bitmap? {
        // Use createPreviewComposition which already includes header and footer
        return createPreviewComposition()
    }

    // Legacy function - kept for compatibility but now just calls createPreviewComposition
    private fun createMainImageOnlyLegacy(): Bitmap? {
        var croppedBitmap = printCroppedBitmap ?: return null
        if (mirrorImage) {
            try {
                val m = Matrix().apply { preScale(-1f, 1f) }
                croppedBitmap = Bitmap.createBitmap(croppedBitmap, 0, 0, croppedBitmap.width, croppedBitmap.height, m, true)
            } catch (_: Exception) { }
        }
        var layoutMode = intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
        if (layoutMode == "duo") layoutMode = "trio"
        val targetDpi = 203
        val frameWidth = 576 + mmToPxLocal(10f, targetDpi)

        // Calculate image dimensions based on layout
        val contentHeightPx = if (layoutMode == "4x2" || layoutMode == "trio") mmToPxLocal(170f, targetDpi) else mmToPxLocal(110f, targetDpi)
        val topBorderPx = mmToPxLocal(5f, targetDpi)
        val bottomBorderPx = mmToPxLocal(5f, targetDpi)

        // Calculate frame height for images only (no header/footer space)
        val frameHeight = when (layoutMode) {
            "trio" -> {
                val evenMargin = mmToPxLocal(2f, targetDpi)
                val gutter = mmToPxLocal(2f, targetDpi)
                val contentWidth = frameWidth - mmToPxLocal(10f, targetDpi)
                val availableW = contentWidth - (evenMargin * 2)
                val availableH = contentHeightPx - (evenMargin * 2)
                val aspect = 5f / 4f
                val hByW = (availableW / aspect).toInt()
                val hByH = (availableH - gutter * 2) / 3
                val cellHeight = kotlin.math.max(1, if (hByW * 3 + gutter * 2 <= availableH) hByW else hByH)
                val totalImageHeight = cellHeight * 3 + gutter * 2
                topBorderPx + evenMargin + totalImageHeight + evenMargin + bottomBorderPx
            }
            "4x2" -> {
                val gutter = mmToPxLocal(2f, targetDpi)
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val evenMargin = mmToPxLocal(2f, targetDpi) // Vertical margins
                val availableW = frameWidth - leftPad - rightPad
                val availableH = contentHeightPx - (evenMargin * 2)
                val cellWidth = (availableW - gutter) / 2
                val cellHeight = ((availableH - gutter * 3) / 4f).toInt()
                val totalImageHeight = cellHeight * 4 + gutter * 3
                topBorderPx + evenMargin + totalImageHeight + evenMargin + bottomBorderPx
            }
            "2x2" -> {
                val evenMargin = mmToPxLocal(0.25f, targetDpi)
                val gutter = mmToPxLocal(0.5f, targetDpi)
                val contentWidth = frameWidth - mmToPxLocal(10f, targetDpi)
                val availableW = (contentWidth * 0.995f).toInt()
                val availableH = contentHeightPx - (evenMargin * 2)
                val cellWidth = ((availableW - gutter) / 2).toInt()
                val cellHeight = ((availableH - gutter) / 2).toInt()
                topBorderPx + evenMargin + cellHeight * 2 + gutter + evenMargin + bottomBorderPx
            }
            else -> { // single
                val photoAspectW = 8f
                val photoAspectH = 11f
                val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
                val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
                topBorderPx + photoHeight + bottomBorderPx
            }
        }

        var canvasBmp = Bitmap.createBitmap(frameWidth, frameHeight.toInt(), Bitmap.Config.ARGB_8888)
        var canvas = Canvas(canvasBmp)
        canvas.drawColor(android.graphics.Color.WHITE)

        // Draw images only (no header/footer)
        when (layoutMode) {
            "single" -> {
                val photoAspectW = 8f
                val photoAspectH = 11f
                val maxPhotoWidth = (frameWidth - mmToPxLocal(10f, targetDpi)) * 1.0f
                val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
                val photoLeft = (frameWidth - photoWidth) / 2
                val photoTop = topBorderPx
                val rect = android.graphics.Rect(photoLeft, photoTop, photoLeft + photoWidth, photoTop + photoHeight)
                canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(croppedBitmap, photoWidth, photoHeight, true), null, rect, null)
            }
            "2x2" -> {
                val evenMargin = mmToPxLocal(0.25f, targetDpi)
                val gutter = mmToPxLocal(0.5f, targetDpi)
                val contentWidth = frameWidth - mmToPxLocal(10f, targetDpi)
                val availableW = (contentWidth * 0.995f).toInt()
                val availableH = contentHeightPx - (evenMargin * 2)
                val cellWidth = ((availableW - gutter) / 2).toInt()
                val cellHeight = ((availableH - gutter) / 2).toInt()
                val gridLeft = mmToPxLocal(5f, targetDpi) + (contentWidth - (cellWidth * 2 + gutter)) / 2
                val startY = topBorderPx + evenMargin
                val positions = arrayOf(
                    android.graphics.Rect(gridLeft, startY, gridLeft + cellWidth, startY + cellHeight),
                    android.graphics.Rect(gridLeft + cellWidth + gutter, startY, gridLeft + cellWidth * 2 + gutter, startY + cellHeight),
                    android.graphics.Rect(gridLeft, startY + cellHeight + gutter, gridLeft + cellWidth, startY + cellHeight * 2 + gutter),
                    android.graphics.Rect(gridLeft + cellWidth + gutter, startY + cellHeight + gutter, gridLeft + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
                )
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (i in 0 until 4) {
                        val photoPath = photoPaths[i]
                        val photoBitmap = decodeBitmapWithExifOrientation(photoPath, mirrorHorizontally = false)
                        if (photoBitmap != null) {
                            val cropped = cropCenterToAspect(photoBitmap, 1f)
                            val adjustedRect = applyQuadrantOffset(layoutMode, i, positions[i])
                            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true), null, adjustedRect, null)
                        }
                    }
                }
            }
            "trio" -> {
                val evenMargin = mmToPxLocal(2f, targetDpi)
                val gutter = mmToPxLocal(2f, targetDpi)
                val aspect = 5f / 4f
                val contentWidth = frameWidth - mmToPxLocal(10f, targetDpi)
                val availableW = contentWidth - (evenMargin * 2)
                val availableH = contentHeightPx - (evenMargin * 2)
                val hByW = (availableW / aspect).toInt()
                val hByH = (availableH - gutter * 2) / 3
                val cellHeight = kotlin.math.max(1, if (hByW * 3 + gutter * 2 <= availableH) hByW else hByH)
                val cellWidth = kotlin.math.max(1, (cellHeight * aspect).toInt())
                val left = mmToPxLocal(5f, targetDpi) + evenMargin + (contentWidth - (evenMargin * 2) - cellWidth) / 2
                val totalImageHeight = cellHeight * 3 + gutter * 2
                val startY = topBorderPx + evenMargin + (availableH - totalImageHeight) / 2
                val r1 = android.graphics.Rect(left, startY, left + cellWidth, startY + cellHeight)
                val r2 = android.graphics.Rect(left, startY + cellHeight + gutter, left + cellWidth, startY + cellHeight * 2 + gutter)
                val r3 = android.graphics.Rect(left, startY + cellHeight * 2 + gutter * 2, left + cellWidth, startY + cellHeight * 3 + gutter * 2)
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 3) {
                    val b1 = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: croppedBitmap
                    val b2 = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: croppedBitmap
                    val b3 = decodeBitmapWithExifOrientation(photoPaths[2], mirrorHorizontally = false) ?: croppedBitmap
                    val c1 = cropCenterToAspect(b1, 5f/4f)
                    val c2 = cropCenterToAspect(b2, 5f/4f)
                    val c3 = cropCenterToAspect(b3, 5f/4f)
                    canvas.drawBitmap(Bitmap.createScaledBitmap(c1, cellWidth, cellHeight, true), null, r1, null)
                    canvas.drawBitmap(Bitmap.createScaledBitmap(c2, cellWidth, cellHeight, true), null, r2, null)
                    canvas.drawBitmap(Bitmap.createScaledBitmap(c3, cellWidth, cellHeight, true), null, r3, null)
                } else {
                    val sc = cropCenterToAspect(croppedBitmap, 5f/4f)
                    val scaled = Bitmap.createScaledBitmap(sc, cellWidth, cellHeight, true)
                    canvas.drawBitmap(scaled, null, r1, null)
                    canvas.drawBitmap(scaled, null, r2, null)
                    canvas.drawBitmap(scaled, null, r3, null)
                }
            }
            "4x2" -> {
                val gutter = mmToPxLocal(2f, targetDpi)
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftPad - rightPad
                val cellWidth = (availableWidth - gutter) / 2
                val evenMargin = mmToPxLocal(2f, targetDpi)
                val availableHeightWithMargins = contentHeightPx - (evenMargin * 2)
                val cellHeight = ((availableHeightWithMargins - gutter * 3) / 4f).toInt()
                val leftMargin = leftPad + (availableWidth - (cellWidth * 2 + gutter)) / 2
                val totalImageHeight = cellHeight * 4 + gutter * 3
                val startY = topBorderPx + evenMargin + (availableHeightWithMargins - totalImageHeight) / 2
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (row in 0 until 4) {
                        val photoPath = photoPaths[row]
                        val photoBitmap = decodeBitmapWithExifOrientation(photoPath, mirrorHorizontally = false)
                        if (photoBitmap != null) {
                            val cropped = cropCenterToAspect(photoBitmap, 1f)
                            val leftRect = android.graphics.Rect(leftMargin, startY + row * (cellHeight + gutter), leftMargin + cellWidth, startY + (row + 1) * cellHeight + row * gutter)
                            val rightRect = android.graphics.Rect(leftMargin + cellWidth + gutter, startY + row * (cellHeight + gutter), leftMargin + cellWidth * 2 + gutter, startY + (row + 1) * cellHeight + row * gutter)
                            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true), null, leftRect, null)
                            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true), null, rightRect, null)
                        }
                    }
                }
            }
        }

        return canvasBmp
    }

    // Update preview view with header and footer inside the border
    private fun updatePreviewViews() {
        // Update preview with header and footer included in the bitmap
        try {
            createMainImageOnly()?.let { composed ->
                borderAndSetCapturedImageView(composed)
            }
        } catch (_: Exception) {}
    }

    private fun createGalleryComposition(
        croppedBitmap: Bitmap,
        layoutMode: String,
        targetDpi: Int,
        frameWidth: Int,
        contentHeightPx: Int,
        tailPx: Int
    ): Bitmap? {
        return try {
            // Gallery composition: logo on top, 5mm margins, no tail
            val leftMargin = mmToPxLocal(5f, targetDpi)  // 5mm left margin
            val rightMargin = mmToPxLocal(5f, targetDpi)  // 5mm right margin
            val availableWidth = frameWidth - leftMargin - rightMargin
            val spaceBeforeHeaderPx = mmToPxLocal(10f, targetDpi) // 10mm before header
            val layoutForGallerySizing = if (layoutMode == "duo") "trio" else layoutMode

            // For all dynamic layouts: compute actual image grid height + 1mm gap to avoid excess space
            val actualContentHeightPx: Int = when (layoutForGallerySizing) {
                "2x2" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val cellWidth = (availableWidth - gutter) / 2
                    val cellHeight = (cellWidth * 11 / 8).toInt() // 8:11 aspect
                    (cellHeight * 2 + gutter).toInt() + mmToPxLocal(1f, targetDpi)
                }
                "4x2" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val cellWidth = (availableWidth - gutter) / 2
                    val cellHeight = (cellWidth * 11 / 8).toInt() // 8:11 aspect
                    (cellHeight * 4 + gutter * 3).toInt() + mmToPxLocal(1f, targetDpi)
                }
                "trio" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val cellWidth = availableWidth
                    val aspect = 5f / 4f
                    val cellHeight = (cellWidth / aspect).toInt()
                    (cellHeight * 3 + gutter * 2).toInt() + mmToPxLocal(1f, targetDpi)
                }
                "single" -> {
                    val photoAspectW = 8f
                    val photoAspectH = 11f
                    val maxAvailableH = contentHeightPx - mmToPxLocal(1f, targetDpi)
                    val widthFromH = (maxAvailableH * (photoAspectW / photoAspectH)).toInt()
                    val drawW = kotlin.math.min(availableWidth, widthFromH)
                    val drawH = (drawW * (photoAspectH / photoAspectW)).toInt()
                    drawH + mmToPxLocal(1f, targetDpi)
                }
                else -> contentHeightPx
            }

            var frameHeight = actualContentHeightPx

            // First calculate available height with estimated footer height, then refine
            val gapBeforeFooterPx = footerImageGridGapPx()
            val spaceAfterFooterPx = mmToPxLocal(5f, targetDpi) // 5mm after footer

            // Estimate footer height for initial frame height calculation
            val footerBitmap = getFooterBitmap()
            var estimatedFooterHeightPx = 0
            if (footerType == "image" && footerBitmap != null) {
                val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                // Use estimated footer width based on layout
                val estimatedFooterWidth = when (layoutForGallerySizing) {
                    "single" -> availableWidth.toFloat() * 0.95f // Estimate ~95% of available width
                    "trio" -> availableWidth.toFloat()
                    else -> mmToPxLocal(80f, targetDpi).toFloat()
                }
                estimatedFooterHeightPx = (estimatedFooterWidth / footerAspectRatio).toInt()
            }

            // Header uses same padding as main image (5mm each side) so it aligns
            val headerWidthPx = availableWidth // same content width as main image
            val logoForSizing = getHeaderBitmap()
            val estimatedLogoHeightPx = if (logoForSizing != null) {
                val logoAspectRatio = logoForSizing.width.toFloat() / logoForSizing.height.toFloat()
                (headerWidthPx / logoAspectRatio).toInt()
            } else 0
            // Add 10mm before header, header height (80mm width), footer gap, footer, 5mm after to frame height
            frameHeight = frameHeight + spaceBeforeHeaderPx + estimatedLogoHeightPx + gapBeforeFooterPx + estimatedFooterHeightPx + spaceAfterFooterPx

            val galleryBitmap = Bitmap.createBitmap(frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(galleryBitmap)
            canvas.drawColor(android.graphics.Color.WHITE)

            // Draw images with 5mm margins
            val effectiveLayout = if (layoutMode == "duo") "trio" else layoutMode
            val textTop = frameHeight - (spaceAfterFooterPx + estimatedFooterHeightPx + gapBeforeFooterPx) // Position before footer

            val logo = logoForSizing
            val estimatedLogoBottom = spaceBeforeHeaderPx + estimatedLogoHeightPx
            val availableHeight = textTop - estimatedLogoBottom - mmToPxLocal(1f, targetDpi) // 1mm gap below logo

            // Calculate main image width for each layout (for image positioning only; header is always 80mm)
            val mainImageWidthPx: Int = when (effectiveLayout) {
                "single" -> {
                    val photoAspectW = 8f
                    val photoAspectH = 11f
                    val maxPhotoWidth = availableWidth
                    val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
                    min(maxPhotoWidth, widthFromHeight)
                }
                "2x2" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val cellWidth = (availableWidth - gutter) / 2
                    cellWidth * 2 + gutter // Full grid width
                }
                "trio" -> {
                    availableWidth // Full width for trio
                }
                "4x2" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val cellWidth = (availableWidth - gutter) / 2
                    cellWidth * 2 + gutter // Full grid width
                }
                else -> availableWidth
            }

            // Draw logo with same padding as main image so it aligns
            val logoBottom = if (logo != null) {
                val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
                val logoWidth = headerWidthPx
                val logoHeight = (logoWidth / logoAspectRatio).toInt()
                val logoLeft = leftMargin // align with main image (5mm padding)
                val logoTop = spaceBeforeHeaderPx // 10mm before header
                val logoRect = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoWidth, logoTop + logoHeight)
                canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, logoRect, null)
                logoTop + logoHeight
            } else {
                spaceBeforeHeaderPx
            }
            // Draw log
            when (effectiveLayout) {
                "single" -> {
                    val photoAspectW = 8f
                    val photoAspectH = 11f
                    val photoWidth = mainImageWidthPx
                    val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
                    val photoLeft = leftMargin + (availableWidth - photoWidth) / 2
                    val photoTop = logoBottom + mmToPxLocal(1f, targetDpi)
                    val photoRect = Rect(photoLeft, photoTop, photoLeft + photoWidth, photoTop + photoHeight)
                    val srcForDraw = if (mirrorImage) {
                        val m = Matrix().apply { preScale(-1f, 1f) }
                        Bitmap.createBitmap(croppedBitmap, 0, 0, croppedBitmap.width, croppedBitmap.height, m, true)
                    } else croppedBitmap
                    canvas.drawBitmap(Bitmap.createScaledBitmap(srcForDraw, photoWidth, photoHeight, true), null, photoRect, null)
                }
                "2x2" -> {
                    // Match print: 8:11 taller cells, no header gap
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val cellWidthFromW = (availableWidth - gutter) / 2
                    val cellHeightFromH = (availableHeight - gutter) / 2
                    val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
                    val cellHeight = (cellWidth * 11 / 8).toInt()
                    val gridLeft = leftMargin + (availableWidth - (cellWidth * 2 + gutter)) / 2
                    val startY = logoBottom

                    val positions = arrayOf(
                        android.graphics.Rect(gridLeft, startY, gridLeft + cellWidth, startY + cellHeight),
                        android.graphics.Rect(gridLeft + cellWidth + gutter, startY, gridLeft + cellWidth * 2 + gutter, startY + cellHeight),
                        android.graphics.Rect(gridLeft, startY + cellHeight + gutter, gridLeft + cellWidth, startY + cellHeight * 2 + gutter),
                        android.graphics.Rect(gridLeft + cellWidth + gutter, startY + cellHeight + gutter, gridLeft + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
                    )

                    val photoPaths = intent.getStringArrayListExtra("photoPaths")
                    if (photoPaths != null && photoPaths.size >= 4) {
                        for (i in 0 until 4) {
                            val photoPath = photoPaths[i]
                            val photoBitmap = decodeBitmapWithExifOrientation(photoPath, mirrorHorizontally = false)
                            if (photoBitmap != null) {
                                val cropped = cropCenterToAspect(photoBitmap, 8f/11f)
                                val adjustedRect = applyQuadrantOffset(layoutMode, i, positions[i])
                                canvas.drawBitmap(Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true), null, adjustedRect, null)
                            }
                        }
                    }
                }
                "trio" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val photoPaths = intent.getStringArrayListExtra("photoPaths")

                    val aspect = 5f / 4f
                    val maxCellW = availableWidth
                    val maxCellH = (availableHeight - gutter * 2) / 3

                    val hByW = (maxCellW / aspect).toInt()
                    val cellHeight = if (hByW <= maxCellH) hByW else maxCellH
                    val cellWidth = (cellHeight * aspect).toInt()

                    val startX = leftMargin + (availableWidth - cellWidth) / 2
                    val totalImageHeight = cellHeight * 3 + gutter * 2
                    val startY = logoBottom + mmToPxLocal(1f, targetDpi) + (availableHeight - totalImageHeight) / 2

                    val r1 = android.graphics.Rect(startX, startY, startX + cellWidth, startY + cellHeight)
                    val r2 = android.graphics.Rect(startX, startY + cellHeight + gutter, startX + cellWidth, startY + cellHeight * 2 + gutter)
                    val r3 = android.graphics.Rect(startX, startY + cellHeight * 2 + gutter * 2, startX + cellWidth, startY + cellHeight * 3 + gutter * 2)

                    if (photoPaths != null && photoPaths.size >= 3) {
                        val b1 = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: croppedBitmap
                        val b2 = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: croppedBitmap
                        val b3 = decodeBitmapWithExifOrientation(photoPaths[2], mirrorHorizontally = false) ?: croppedBitmap
                        val c1 = cropCenterToAspect(b1, 5f/4f)
                        val c2 = cropCenterToAspect(b2, 5f/4f)
                        val c3 = cropCenterToAspect(b3, 5f/4f)
                        val adjustedR1 = applyQuadrantOffset(layoutMode, 0, r1)
                        val adjustedR2 = applyQuadrantOffset(layoutMode, 1, r2)
                        val adjustedR3 = applyQuadrantOffset(layoutMode, 2, r3)
                        canvas.drawBitmap(Bitmap.createScaledBitmap(c1, cellWidth, cellHeight, true), null, adjustedR1, null)
                        canvas.drawBitmap(Bitmap.createScaledBitmap(c2, cellWidth, cellHeight, true), null, adjustedR2, null)
                        canvas.drawBitmap(Bitmap.createScaledBitmap(c3, cellWidth, cellHeight, true), null, adjustedR3, null)
                    } else {
                        val sc = cropCenterToAspect(croppedBitmap, 5f/4f)
                        val scaled = Bitmap.createScaledBitmap(sc, cellWidth, cellHeight, true)
                        val adjustedR1 = applyQuadrantOffset(layoutMode, 0, r1)
                        val adjustedR2 = applyQuadrantOffset(layoutMode, 1, r2)
                        val adjustedR3 = applyQuadrantOffset(layoutMode, 2, r3)
                        canvas.drawBitmap(scaled, null, adjustedR1, null)
                        canvas.drawBitmap(scaled, null, adjustedR2, null)
                        canvas.drawBitmap(scaled, null, adjustedR3, null)
                    }
                }
                "4x2" -> {
                    // Match print: 8:11 per image (twin strip)
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val cellWidthFromW = (availableWidth - gutter) / 2
                    val cellHeightFromH = ((availableHeight - gutter * 3) / 4).toInt()
                    val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
                    val cellHeight = (cellWidth * 11 / 8).toInt()
                    val gridLeft = leftMargin + (availableWidth - (cellWidth * 2 + gutter)) / 2
                    val startY = logoBottom + mmToPxLocal(1f, targetDpi)

                    val photoPaths = intent.getStringArrayListExtra("photoPaths")
                    if (photoPaths != null && photoPaths.size >= 4) {
                        for (row in 0 until 4) {
                            val b = decodeBitmapWithExifOrientation(photoPaths[row], mirrorHorizontally = false) ?: croppedBitmap
                            val cropped = cropCenterToAspect(b, 8f/11f)
                            val scaled = Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true)
                            val topY = startY + row * (cellHeight + gutter)
                            val rect1 = android.graphics.Rect(gridLeft, topY, gridLeft + cellWidth, topY + cellHeight)
                            val rect2 = android.graphics.Rect(gridLeft + cellWidth + gutter, topY, gridLeft + cellWidth * 2 + gutter, topY + cellHeight)
                            val adjustedRect1 = applyQuadrantOffset(layoutMode, row, rect1)
                            val adjustedRect2 = applyQuadrantOffset(layoutMode, row, rect2)
                            canvas.drawBitmap(scaled, null, adjustedRect1, null)
                            canvas.drawBitmap(scaled, null, adjustedRect2, null)
                        }
                    }
                }

            }

            // Draw footer - calculate actual footer height and position accordingly
            var actualFooterHeightPx = 0
            if (footerType == "image") {
                // Draw image footer
                val footerBitmap = getFooterBitmap()
                if (footerBitmap != null) {
                    val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                    // Calculate footer width based on layout
                    val footerWidth = when (effectiveLayout) {
                        "single" -> {
                            // Match photo width for solo
                            val photoAspectW = 8f
                            val photoAspectH = 11f
                            val maxPhotoWidth = availableWidth
                            val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
                            min(maxPhotoWidth, widthFromHeight).toFloat()
                        }
                        "trio" -> availableWidth.toFloat() // Match image width for trio
                        else -> mmToPxLocal(80f, targetDpi).toFloat() // 80mm for others
                    }
                    actualFooterHeightPx = (footerWidth / footerAspectRatio).toInt()
                    // For other layouts, use frame-based positioning
                    val footerBaselineY = (frameHeight - spaceAfterFooterPx - actualFooterHeightPx).toFloat()
                    val footerLeft = (frameWidth - footerWidth.toInt()) / 2
                    val footerTop = footerBaselineY.toInt()
                    val footerRect = android.graphics.Rect(footerLeft, footerTop, footerLeft + footerWidth.toInt(), footerTop + actualFooterHeightPx)
                    canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(footerBitmap, footerWidth.toInt(), actualFooterHeightPx, true), null, footerRect, null)
                }
            }

            // Draw text footer (if not image footer)
            if (footerType != "image") {
                // For other layouts, use frame-based positioning
                val footerBaselineY = (frameHeight - spaceAfterFooterPx).toFloat()
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                paint.typeface = getFooterTypeface()
                paint.color = getFooterTextColorInt()
                paint.textSize = (frameWidth * (110f / 80f) * footerFontSize)
                paint.isFakeBoldText = true

                val contentLeftForFooter = leftMargin
                val contentRightForFooter = frameWidth - rightMargin

                val leftText = footerLeftTextPrint
                val dateText = if (showDateInFooter) printDateText else ""
                when (footerAlign) {
                    "center" -> {
                        val combined = if (showDateInFooter && dateText.isNotEmpty()) "$leftText   $dateText" else leftText
                        val totalWidth = paint.measureText(combined)
                        val startX = (contentLeftForFooter + contentRightForFooter - totalWidth) / 2f
                        canvas.drawText(combined, startX, footerBaselineY, paint)
                    }
                    "right" -> {
                        val combined = if (showDateInFooter) "$leftText   $dateText" else leftText
                        val totalWidth = paint.measureText(combined)
                        canvas.drawText(combined, (contentRightForFooter - totalWidth).toFloat(), footerBaselineY, paint)
                    }
                    else -> {
                        canvas.drawText(leftText, footerTextLeftX(contentLeftForFooter, paint, leftText), footerBaselineY, paint)
                        if (showDateInFooter) {
                            val dateWidth = paint.measureText(dateText)
                            paint.color = getFooterTextColorInt()
                            canvas.drawText(dateText, (contentRightForFooter - dateWidth).toFloat(), footerBaselineY, paint)
                        }
                    }
                }
            }

            galleryBitmap
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
    private fun composeFinalFrameAfterEdit() {
        try {
            // Re-run the composition block by simulating a minimal recompute using existing state
            // Preconditions: printCroppedBitmap and printDateText must be set from capture phase
            var cropped = printCroppedBitmap ?: return
            if (useCanonSelphyReferenceComposition()) {
                try {
                    val composed =
                        composeCanonSelphyReferenceBitmapWithOverlay(cropped, portraitDualStripPreview = false)
                    finalCompositedBitmap = composed
                    gallerySavedBitmap = finalCompositedBitmap
                } catch (_: Exception) {
                }
                return
            }
            if (mirrorImage) {
                try {
                    val m = android.graphics.Matrix().apply { preScale(-1f, 1f) }
                    cropped = android.graphics.Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, m, true)
                } catch (_: Exception) { }
            }
            val targetDpi = 203
            val frameWidth = if (isCanonSelphyPhotoMode()) {
                previewFrameWidthPx(
                    (intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single").let {
                        when (it) {
                            "duo" -> "trio"
                            "classic4" -> "2x2"
                            else -> it
                        }
                    },
                    targetDpi
                )
            } else {
                576 // Full paper width in pixels (80mm @ 203 DPI)
            }
            val layoutModeForCompose = (intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single").let { if (it == "duo") "trio" else it }
            // Content heights: 190mm for 4x2, 130mm for others. Tail will be appended OUTSIDE border.
            // For print and print preview only: reduce non-4x2 paper content length by 20mm (110mm -> 90mm)
            // Reduce 4x2 content by 30mm (190mm -> 160mm). Others stay as is (90mm for non-4x2 here).
            val contentHeightMm = if (layoutModeForCompose == "4x2" || layoutModeForCompose == "trio") 170f else 110f

            // Calculate logo dimensions first to adjust paper length - use same width as main image
            val logo = getHeaderBitmap()
            val logoTopMargin = 5f // 5mm top margin
            val logoGapBelow = 0f // No gap below logo before images for print/preview

            val layoutMode = (intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single").let { if (it == "duo") "trio" else it }

            // Calculate main image width for each layout to match header width
            val mainImageWidthPx: Int = when (layoutMode) {
                "single" -> (frameWidth * 0.98f).toInt() // Solo uses 98% of frame width
                "2x2" -> {
                    val gutter = (frameWidth * 0.01).toInt()
                    val leftPad = mmToPxLocal(5f, targetDpi)
                    val rightPad = mmToPxLocal(5f, targetDpi)
                    val availableWidth = frameWidth - leftPad - rightPad
                    ((availableWidth - gutter) / 2).toInt() * 2 + gutter // Full grid width
                }
                "trio" -> (frameWidth * 0.98f).toInt() // Trio uses 98% of frame width
                "4x2" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val leftPad = mmToPxLocal(5f, targetDpi)
                    val rightPad = mmToPxLocal(5f, targetDpi)
                    val availableWidth = frameWidth - leftPad - rightPad
                    ((availableWidth - gutter) / 2).toInt() * 2 + gutter // Full grid width
                }
                else -> frameWidth // Default to full width
            }

            // Calculate logo dimensions from aspect ratio (same width as main image)
            val logoHeightPx = if (logo != null) {
                val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
                (mainImageWidthPx / logoAspectRatio).toInt() // Calculate height from aspect ratio
            } else 0

            val logoTopPx = mmToPxLocal(logoTopMargin, targetDpi)
            val logoBottomPx = logoTopPx + logoHeightPx
            val logoGapPx = mmToPxLocal(logoGapBelow, targetDpi)

            val marginBottomDp = 20f
            val marginBottomPx = (marginBottomDp * resources.displayMetrics.density).toInt()

            // For 2x2 and 4x2: use actual image grid height to avoid excess space (dynamic height)
            val contentHeightPx = when (layoutMode) {
                "2x2" -> {
                    val gutter = (frameWidth * 0.01).toInt()
                    val leftPad = mmToPxLocal(5f, targetDpi)
                    val rightPad = mmToPxLocal(5f, targetDpi)
                    val availableWidth = frameWidth - leftPad - rightPad
                    val cellWidth = (availableWidth - gutter) / 2
                    val cellHeight = (cellWidth * 11 / 8).toInt() // 8:11 aspect
                    val totalImageHeight = cellHeight * 2 + gutter
                    val footerGap = footerImageGridGapPx()
                    totalImageHeight + footerGap + marginBottomPx
                }
                "4x2" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val leftPad = mmToPxLocal(5f, targetDpi)
                    val rightPad = mmToPxLocal(5f, targetDpi)
                    val availableWidth = frameWidth - leftPad - rightPad
                    val cellWidth = (availableWidth - gutter) / 2
                    val cellHeight = (cellWidth * 11 / 8).toInt() // 8:11 aspect
                    val totalImageHeight = cellHeight * 4 + gutter * 3
                    val footerGap = footerImageGridGapPx()
                    totalImageHeight + footerGap + marginBottomPx
                }
                "trio" -> {
                    val gutter = mmToPxLocal(2f, targetDpi)
                    val cellWidth = mainImageWidthPx
                    val aspect = 5f / 4f
                    val cellHeight = (cellWidth / aspect).toInt()
                    val totalImageHeight = cellHeight * 3 + gutter * 2
                    val footerGap = footerImageGridGapPx()
                    totalImageHeight + footerGap + marginBottomPx
                }
                else -> mmToPxLocal(contentHeightMm, targetDpi)
            }

            // Calculate footer height if footer type is image
            val footerHeightPx = if (footerType == "image") {
                val footerBitmap = getFooterBitmap()
                if (footerBitmap != null) {
                    val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                    val footerWidthPx = mainImageWidthPx.toFloat() // Use same width as main image
                    (footerWidthPx / footerAspectRatio).toInt() // Calculate height from aspect ratio
                } else {
                    0
                }
            } else {
                0 // Text footer doesn't add extra height
            }
            val footerGapPx = footerImageGridGapPx()

            // Calculate total frame height: logo area + content area + footer area
            // Logo area: top margin + logo height + gap below logo
            val logoAreaHeight = logoTopPx + logoHeightPx + logoGapPx
            // Content area: images + footer
            // No tail for any layout (space after QR is handled in qrCodeSpacePx)
            val tailPx = 0
            // Footer area: gap + footer height
            val footerAreaHeight = footerGapPx + footerHeightPx
            // Check if QR code is enabled
            val qrCodeEnabled = try {
                getPrefs().getBoolean(PREF_QR_CODE_ENABLED, true)
            } catch (e: Exception) {
                true // Default to enabled
            }
            // Get qrCodeBelowFooter setting (QR ON PRINT)
            val qrCodeBelowFooter = try {
                getPrefs().getBoolean(PREF_QR_CODE_BELOW_FOOTER, false)
            } catch (e: Exception) {
                false // Default to disabled
            }
            // Determine if QR should be shown on print
            // Only show QR code if qrCodeBelowFooter is enabled (required for print)
            val shouldShowQR = qrCodeBelowFooter
            // Standardized spacing for all layouts:
            // - If QR below footer is enabled: 25mm QR + 5mm gap + 20mm after QR = 50mm total (60mm if footer is image)
            // - If QR below footer is NOT enabled: 20mm after footer (less space)
            // - Add 10mm extra space after QR if footer type is "image" on print
            // Only reserve extra space if QR code will actually be shown below footer
            val qrCodeSpacePx = if (qrCodeBelowFooter) {
                // QR code below footer is enabled: reserve full space for QR code
                val qrHeight = mmToPxLocal(25f, targetDpi) // QR code height
                val qrGap = mmToPxLocal(5f, targetDpi) // Gap between footer and QR
                val qrSpaceAfter = mmToPxLocal(20f, targetDpi) // 20mm space after QR code
                val extraSpaceForImageFooter = if (footerType == "image") mmToPxLocal(10f, targetDpi) else 0 // 10mm extra for image footer
                qrHeight + qrGap + qrSpaceAfter + extraSpaceForImageFooter // Total: 50mm (or 60mm if image footer)
            } else {
                // QR below footer is disabled: use less space (only 20mm after footer)
                mmToPxLocal(20f, targetDpi)
            }
            val frameHeightRaw = logoAreaHeight + contentHeightPx + footerAreaHeight + tailPx + qrCodeSpacePx
            val frameHeight = capSelphyFrameHeight(frameHeightRaw, targetDpi)

            val canvasBmp = Bitmap.createBitmap(frameWidth, frameHeight.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(canvasBmp)
            canvas.drawColor(android.graphics.Color.WHITE)

            // Draw logo at the very top (before photos) - use same width as main image, maintain aspect ratio
            var logoBottom = 0
            if (logo != null) {
                val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
                val logoWidth = mainImageWidthPx // Use same width as main image
                val logoHeight = (logoWidth / logoAspectRatio).toInt() // Calculate height from aspect ratio
                val logoLeft = (frameWidth - logoWidth) / 2
                val logoTop = logoTopPx
                val logoBottomCalc = logoTop + logoHeight
                // Place logo at the top with no top margin - utilize space effectively
                val logoRect = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoWidth, logoBottomCalc)
                canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, logoRect, null)
                logoBottom = logoBottomCalc
            }

            // Images start after logo + gap
            val imageStartY = logoBottom + logoGapPx

            // Draw content within effective content height; tail is outside border area
            val gapBetweenImageAndFooter = footerImageGridGapPx()
            // Footer is at the bottom of content area
            val textTop = logoAreaHeight + contentHeightPx - (marginBottomPx + gapBetweenImageAndFooter)
            val scale = 1.0f // Use full available space
            val availableHeight = textTop - imageStartY // No gap above footer for print/preview

            if (layoutMode == "single") {
                // Fit-inside (no crop) for Solo: preserve source aspect and fit within max width/height
                val maxW = (frameWidth * 0.98f).toInt()
                val maxH = availableHeight.toInt()
                val scaleFit = kotlin.math.min(maxW.toFloat() / cropped.width, maxH.toFloat() / cropped.height)
                val drawW = kotlin.math.max(1, (cropped.width * scaleFit).toInt())
                val drawH = kotlin.math.max(1, (cropped.height * scaleFit).toInt())
                val left = (frameWidth - drawW) / 2
                val top = imageStartY
                val rect = android.graphics.Rect(left, top, left + drawW, top + drawH)
                val scaledBitmap = android.graphics.Bitmap.createScaledBitmap(cropped, drawW, drawH, true)
                val bitmapWithTemplate = applyTemplateIfEnabled(scaledBitmap, currentPrintTemplateId)
                canvas.drawBitmap(bitmapWithTemplate, null, rect, null)
                // Recycle scaled bitmap if template was applied
                if (bitmapWithTemplate != scaledBitmap) {
                    scaledBitmap.recycle()
                }
            } else if (layoutMode == "2x2") {
                // 5mm padding each side, 8:11 taller cells, no header gap (imageStartY already at logo bottom)
                val gutter = (frameWidth * 0.01).toInt()
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftPad - rightPad
                val cellWidthFromW = (availableWidth - gutter) / 2
                val cellHeightFromH = (availableHeight - gutter) / 2
                val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
                val cellHeight = (cellWidth * 11 / 8).toInt()
                val gridLeft = leftPad + (availableWidth - (cellWidth * 2 + gutter)) / 2
                val startY = imageStartY

                val positions = arrayOf(
                    android.graphics.Rect(gridLeft, startY, gridLeft + cellWidth, startY + cellHeight),
                    android.graphics.Rect(gridLeft + cellWidth + gutter, startY, gridLeft + cellWidth * 2 + gutter, startY + cellHeight),
                    android.graphics.Rect(gridLeft, startY + cellHeight + gutter, gridLeft + cellWidth, startY + cellHeight * 2 + gutter),
                    android.graphics.Rect(gridLeft + cellWidth + gutter, startY + cellHeight + gutter, gridLeft + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
                )
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (i in 0 until 4) {
                        val photoPath = photoPaths[i]
                        val photoBitmap = decodeBitmapWithExifOrientation(photoPath, mirrorHorizontally = false)
                        if (photoBitmap != null) {
                            val cropped = cropCenterToAspect(photoBitmap, 8f/11f)
                            val scaledBitmap = Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true)
                            val bitmapWithTemplate = applyTemplateIfEnabled(scaledBitmap, currentPrintTemplateId)
                            val adjustedRect = applyQuadrantOffset(layoutMode, i, positions[i])
                            canvas.drawBitmap(bitmapWithTemplate, null, adjustedRect, null)
                            // Recycle scaled bitmap if template was applied
                            if (bitmapWithTemplate != scaledBitmap) {
                                scaledBitmap.recycle()
                            }
                        }
                    }
                }
            } else if (layoutMode == "duo") {
                val gutter = (frameHeight * 0.02).toInt()
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                val startY = imageStartY
                val cellHeight = (((availableHeight - gutter) / 2) * scale).toInt()
                val cellWidth = ((frameWidth * 0.98f) * scale).toInt() // Use 98% like single
                val leftMargin = (frameWidth * 0.01f).toInt()  // 1% margin
                val left = leftMargin
                val topRect = android.graphics.Rect(left, startY, left + cellWidth, startY + cellHeight)
                val bottomRect = android.graphics.Rect(left, startY + cellHeight + gutter, left + cellWidth, startY + cellHeight * 2 + gutter)
                if (photoPaths != null && photoPaths.size >= 2) {
                    val rawTop = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: cropped
                    val rawBottom = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: cropped
                    val topCropped = cropCenterToAspect(rawTop, 16f/9f)
                    val bottomCropped = cropCenterToAspect(rawBottom, 16f/9f)
                    val topScaled = Bitmap.createScaledBitmap(topCropped, cellWidth, cellHeight, true)
                    val bottomScaled = Bitmap.createScaledBitmap(bottomCropped, cellWidth, cellHeight, true)
                    val topWithTemplate = applyTemplateIfEnabled(topScaled, currentPrintTemplateId)
                    val bottomWithTemplate = applyTemplateIfEnabled(bottomScaled, currentPrintTemplateId)
                    canvas.drawBitmap(topWithTemplate, null, topRect, null)
                    canvas.drawBitmap(bottomWithTemplate, null, bottomRect, null)
                    // Recycle if template was applied
                    if (topWithTemplate != topScaled) { topScaled.recycle() }
                    if (bottomWithTemplate != bottomScaled) { bottomScaled.recycle() }
                }
            } else if (layoutMode == "trio") {
                val gutter = mmToPxLocal(2f, targetDpi) // 2mm fixed gutter
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                val startY = imageStartY
                // Calculate aspect-correct cells (5:4 aspect ratio as in preview)
                val aspect = 5f / 4f
                val maxCellW = (frameWidth * 0.98f).toInt()
                val maxCellH = (availableHeight - gutter * 2) / 3

                val hByW = (maxCellW / aspect).toInt()
                val cellHeight = if (hByW <= maxCellH) hByW else maxCellH
                val cellWidth = (cellHeight * aspect).toInt()

                val leftMargin = (frameWidth * 0.01f).toInt()
                val left = leftMargin + (maxCellW - cellWidth) / 2

                val totalImageHeight = cellHeight * 3 + gutter * 2
                val startYCenter = imageStartY + (availableHeight - totalImageHeight) / 2

                val r1 = android.graphics.Rect(left, startYCenter, left + cellWidth, startYCenter + cellHeight)
                val r2 = android.graphics.Rect(left, startYCenter + cellHeight + gutter, left + cellWidth, startYCenter + cellHeight * 2 + gutter)
                val r3 = android.graphics.Rect(left, startYCenter + cellHeight * 2 + gutter * 2, left + cellWidth, startYCenter + cellHeight * 3 + gutter * 2)
                if (photoPaths != null && photoPaths.size >= 3) {
                    val b1 = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: cropped
                    val b2 = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: cropped
                    val b3 = decodeBitmapWithExifOrientation(photoPaths[2], mirrorHorizontally = false) ?: cropped
                    val c1 = cropCenterToAspect(b1, 5f/4f)
                    val c2 = cropCenterToAspect(b2, 5f/4f)
                    val c3 = cropCenterToAspect(b3, 5f/4f)
                    val scaled1 = Bitmap.createScaledBitmap(c1, cellWidth, cellHeight, true)
                    val scaled2 = Bitmap.createScaledBitmap(c2, cellWidth, cellHeight, true)
                    val scaled3 = Bitmap.createScaledBitmap(c3, cellWidth, cellHeight, true)
                    val template1 = applyTemplateIfEnabled(scaled1, currentPrintTemplateId)
                    val template2 = applyTemplateIfEnabled(scaled2, currentPrintTemplateId)
                    val template3 = applyTemplateIfEnabled(scaled3, currentPrintTemplateId)
                    canvas.drawBitmap(template1, null, r1, null)
                    canvas.drawBitmap(template2, null, r2, null)
                    canvas.drawBitmap(template3, null, r3, null)
                    // Recycle if template was applied
                    if (template1 != scaled1) { scaled1.recycle() }
                    if (template2 != scaled2) { scaled2.recycle() }
                    if (template3 != scaled3) { scaled3.recycle() }
                }
            } else if (layoutMode == "4x2") {
                // 5mm padding each side, 8:11 cells (dynamic - no vertical centering)
                val gutter = mmToPxLocal(2f, targetDpi)
                val leftMargin = mmToPxLocal(5f, targetDpi)
                val rightMargin = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftMargin - rightMargin
                val cellWidth = ((availableWidth - gutter) / 2 * scale).toInt()
                val cellHeight = (cellWidth * 11 / 8 * scale).toInt() // 8:11 aspect
                val startY = imageStartY // No extra margin - images start right after logo
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (row in 0 until 4) {
                        val b = decodeBitmapWithExifOrientation(photoPaths[row], mirrorHorizontally = false) ?: cropped
                        val cropped8x11 = cropCenterToAspect(b, 8f/11f)  // No stretch - match preview
                        val scaled = Bitmap.createScaledBitmap(cropped8x11, cellWidth, cellHeight, true)
                        val bitmapWithTemplate = applyTemplateIfEnabled(scaled, currentPrintTemplateId)
                        val left1 = leftMargin
                        val right1 = left1 + cellWidth
                        val left2 = right1 + gutter
                        val right2 = left2 + cellWidth
                        val topY = startY + row * (cellHeight + gutter)
                        val rect1 = android.graphics.Rect(left1, topY, right1, topY + cellHeight)
                        val rect2 = android.graphics.Rect(left2, topY, right2, topY + cellHeight)
                        canvas.drawBitmap(bitmapWithTemplate, null, rect1, null)
                        canvas.drawBitmap(bitmapWithTemplate, null, rect2, null)
                        // Recycle if template was applied
                        if (bitmapWithTemplate != scaled) {
                            scaled.recycle()
                        }
                    }
                }
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.typeface = getFooterTypeface()
            paint.color = getFooterTextColorInt()
            paint.textSize = (frameWidth * (110f / 80f) * footerFontSize)
            paint.isFakeBoldText = true
            val footerBaselineY = if (layoutMode == "4x2") {
                // For 4x2, calculate footer position based on actual image grid (8:11 cells, width-constrained)
                val gutter = mmToPxLocal(2f, targetDpi)
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftPad - rightPad
                val cellWidth = (availableWidth - gutter) / 2
                val cellHeight = (cellWidth * 11 / 8).toInt() // 8:11 aspect
                val startY = imageStartY // No extra margin - images start right after logo
                val imageGridBottom = startY + cellHeight * 4 + gutter * 3
                (imageGridBottom + footerImageGridGapPx()).toFloat()
            } else if (layoutMode == "trio") {
                // For Trio, calculate footer position based on actual image grid bottom
                val gutter = mmToPxLocal(2f, targetDpi) // 2mm fixed gutter

                val aspect = 5f / 4f
                val maxCellW = (frameWidth * 0.98f).toInt()
                val maxCellH = (availableHeight - gutter * 2) / 3
                val hByW = (maxCellW / aspect).toInt()
                val cellHeight = if (hByW <= maxCellH) hByW else maxCellH
                val totalImageHeight = cellHeight * 3 + gutter * 2
                val startYCenter = imageStartY + (availableHeight - totalImageHeight) / 2

                val imageGridBottom = startYCenter + totalImageHeight
                (imageGridBottom + footerImageGridGapPx()).toFloat()
            } else if (layoutMode == "single") {
                // Solo: anchor footer to actual photo bottom
                val photoAspectW = 8f
                val photoAspectH = 11f
                val maxPhotoWidth = (frameWidth * 0.98f).toInt()
                val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
                val photoWidth = kotlin.math.min(maxPhotoWidth, widthFromHeight)
                val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
                val imageBottom = imageStartY + photoHeight
                (imageBottom + footerImageGridGapPx()).toFloat()
            } else if (layoutMode == "2x2") {
                // 2x2: calculate footer position based on actual image grid bottom
                val gutter = (frameWidth * 0.01).toInt()
                val cellHeight = ((availableHeight - gutter) / 2).toInt()
                val imageGridBottom = imageStartY + cellHeight * 2 + gutter
                (imageGridBottom + footerImageGridGapPx()).toFloat()
            } else {
                (logoAreaHeight + contentHeightPx - marginBottomPx).toFloat()
            }

            var contentLeftForFooter: Int = 0
            var contentRightForFooter: Int = 0
            if (layoutMode == "single") {
                val maxW = (frameWidth * 0.98f).toInt()
                val maxH = availableHeight.toInt()
                val scaleFit = kotlin.math.min(maxW.toFloat() / cropped.width, maxH.toFloat() / cropped.height)
                val drawW = kotlin.math.max(1, (cropped.width * scaleFit).toInt())
                val photoLeft = (frameWidth - drawW) / 2
                contentLeftForFooter = photoLeft
                contentRightForFooter = photoLeft + drawW
            } else if (layoutMode == "trio") {
                val gutter = mmToPxLocal(2f, targetDpi)
                val aspect = 5f / 4f
                val maxCellW = (frameWidth * 0.98f).toInt()
                val maxCellH = (availableHeight - gutter * 2) / 3
                val hByW = (maxCellW / aspect).toInt()
                val cellHeight = if (hByW <= maxCellH) hByW else maxCellH
                val cellWidth = (cellHeight * aspect).toInt()
                val leftMargin = (frameWidth * 0.01f).toInt()
                val left = leftMargin + (maxCellW - cellWidth) / 2
                contentLeftForFooter = left
                contentRightForFooter = left + cellWidth
            } else if (layoutMode == "4x2") {
                val gutter = mmToPxLocal(2f, targetDpi)
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftPad - rightPad
                val cellWidth = (availableWidth - gutter) / 2
                val gridLeft = leftPad
                val gridRight = leftPad + cellWidth * 2 + gutter
                contentLeftForFooter = gridLeft
                contentRightForFooter = gridRight
            } else {
                val gutter = (frameWidth * 0.01).toInt()
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftPad - rightPad
                val cellWidthFromW = (availableWidth - gutter) / 2
                val cellHeightFromH = (availableHeight - gutter) / 2
                val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
                val gridLeft = leftPad + (availableWidth - (cellWidth * 2 + gutter)) / 2
                contentLeftForFooter = gridLeft
                contentRightForFooter = gridLeft + cellWidth * 2 + gutter
            }

            // Footer image spans exactly the main image bounds so both edges line up on print
            val footerImageWidth = kotlin.math.max(1, contentRightForFooter - contentLeftForFooter)
            val footerImageHeight = getFooterBitmap()?.let { fb ->
                val ar = fb.width.toFloat() / fb.height.toFloat()
                if (ar > 0f) kotlin.math.max(1, (footerImageWidth / ar).toInt()) else 0
            } ?: 0

            // Draw footer (text or image)
            if (footerType == "image") {
                val footerBitmap = getFooterBitmap()
                if (footerBitmap != null && footerImageHeight > 0) {
                    val footerLeft = contentLeftForFooter
                    // Position footer image with proper gap below images (footerBaselineY already includes gap)
                    val footerTop = footerBaselineY.toInt()
                    val footerRect = android.graphics.Rect(footerLeft, footerTop, footerLeft + footerImageWidth, footerTop + footerImageHeight)
                    canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(footerBitmap, footerImageWidth, footerImageHeight, true), null, footerRect, null)
                }
            } else {
                val leftText = footerLeftTextPrint
                val dateText = if (showDateInFooter) printDateText else ""
                when (footerAlign) {
                    "center" -> {
                        val combined = if (showDateInFooter && dateText.isNotEmpty()) "$leftText   $dateText" else leftText
                        val totalWidth = paint.measureText(combined)
                        val startX = (contentLeftForFooter + contentRightForFooter - totalWidth) / 2f
                        canvas.drawText(combined, startX, footerBaselineY, paint)
                    }
                    "right" -> {
                        val combined = if (showDateInFooter) "$leftText   $dateText" else leftText
                        val totalWidth = paint.measureText(combined)
                        canvas.drawText(combined, (contentRightForFooter - totalWidth).toFloat(), footerBaselineY, paint)
                    }
                    else -> {
                        canvas.drawText(leftText, footerTextLeftX(contentLeftForFooter, paint, leftText), footerBaselineY, paint)
                        if (showDateInFooter) {
                            val dw = paint.measureText(dateText)
                            paint.color = getFooterTextColorInt()
                            canvas.drawText(dateText, (contentRightForFooter - dw).toFloat(), footerBaselineY, paint)
                        }
                    }
                }
            }

            // Draw QR code below footer if enabled
            val currentDownloadUrl = downloadUrl // Store in local variable to avoid smart cast issue
            // Reuse shouldShowQR from space calculation above (already calculated earlier in function)
            val shouldDrawQR = shouldShowQR && currentDownloadUrl != null
            if (shouldDrawQR) {
                try {
                    // Generate QR code if not already generated
                    val qrBitmap = qrCodeBitmap ?: QRCodeGenerator.generateQRCode(currentDownloadUrl!!, 512)
                    if (qrBitmap != null) {
                        Log.d("PhotoPreviewActivity", "Drawing QR code on print - URL: $currentDownloadUrl")
                        // Calculate footer bottom position
                        val footerBottom = if (footerType == "image") {
                            if (footerImageHeight > 0) {
                                footerBaselineY.toInt() + footerImageHeight
                            } else {
                                footerBaselineY.toInt() + (paint.textSize * 0.25f).toInt() // Approximate text height
                            }
                        } else {
                            footerBaselineY.toInt() + (paint.textSize * 0.25f).toInt() // Approximate text height
                        }

                        // Add gap between footer and QR code (5mm)
                        val qrGap = mmToPxLocal(5f, targetDpi)
                        val qrTop = footerBottom + qrGap

                        // Calculate QR code size (25mm width, maintain aspect ratio)
                        val qrWidth = mmToPxLocal(25f, targetDpi)
                        val qrHeight = qrWidth // QR codes are square
                        val qrLeft = (frameWidth - qrWidth) / 2 // Center horizontally

                        // Draw QR code
                        val qrRect = android.graphics.Rect(qrLeft, qrTop, qrLeft + qrWidth, qrTop + qrHeight)
                        canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(qrBitmap, qrWidth, qrHeight, true), null, qrRect, null)
                    }
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error drawing QR code below footer: ${e.message}", e)
                }
            } else {
                // Log why QR code is not being drawn
                if (shouldShowQR && currentDownloadUrl == null) {
                    Log.w("PhotoPreviewActivity", "QR code enabled but downloadUrl is null - upload may not have completed yet")
                } else if (!shouldShowQR) {
                    Log.d("PhotoPreviewActivity", "QR code not shown - qrCodeEnabled: $qrCodeEnabled, qrCodeBelowFooter: $qrCodeBelowFooter, layoutMode: $layoutMode")
                }
            }


            // Draw border for visual reference (around content area including logo)
            val borderPaint = android.graphics.Paint().apply {
                color = android.graphics.Color.BLACK
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 2f
            }
            // Extend border to include logo area
            // val borderHeight = footerBaselineY.toInt() + mmToPxLocal(15f, targetDpi) + mmToPxLocal(8.2f, targetDpi) + mmToPxLocal(2f, targetDpi)
            // canvas.drawRect(0f, 0f, frameWidth.toFloat(), borderHeight.toFloat(), borderPaint) // Border removed for print

            // Keep unrotated; rotation happens at print time only
            finalCompositedBitmap = canvasBmp

            // Don't upload here - upload happens when gallery bitmap is saved
            // This function is called during edits, and we only want to upload the original gallery save
        } catch (_: Exception) {
        }
    }

    /**
     * Converts a bitmap to black and white (grayscale)
     */
    private fun convertToBlackAndWhite(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val bwBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bwBitmap)

        val colorMatrix = android.graphics.ColorMatrix()
        colorMatrix.setSaturation(0f) // Remove saturation to make grayscale
        val paint = android.graphics.Paint()
        paint.colorFilter = android.graphics.ColorMatrixColorFilter(colorMatrix)

        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        return bwBitmap
    }

    /**
     * Removes the tail from the bottom of the bitmap (legacy function, no longer needed)
     * All layouts now have 0mm tail by default (space after QR code instead)
     */
    private fun removeTailFromBitmap(bitmap: Bitmap): Bitmap {
        // No tail to remove for any layout (solo tail removed, space moved to after QR code)
        return bitmap // No tail to remove
    }

    /**
     * Main QR entry point. The QR is generated immediately from a pre-chosen link
     * ([QrUploadQueue.publicLink]) and the photo is queued for background upload, so this never
     * waits on the network and works offline. The landing page shows "still uploading" until done.
     */
    private fun uploadImageForQR(bitmap: Bitmap) {
        if (isUploading) return
        isUploading = true
        val uploadBitmap = if (isCanonSelphyPhotoMode()) {
            prepareSelphyFilteredUploadBitmap(bitmap) ?: bitmap
        } else {
            bitmap
        }
        val motionRequest = buildMotionRequest()
        GlobalScope.launch(Dispatchers.IO) {
            try {
                val sessionId = QrUploadQueue.newSessionId()
                val link = QrUploadQueue.publicLink(applicationContext, sessionId)
                val qr = QRCodeGenerator.generateQRCode(link, 512)
                    ?: throw IllegalStateException("QR generation failed")
                val logo = try { getHeaderBitmap() } catch (_: Exception) { null }
                QrUploadQueue.enqueue(
                    applicationContext, sessionId, removeTailFromBitmap(uploadBitmap), logo,
                    deferUpload = motionRequest != null,
                )
                downloadUrl = link
                qrCodeBitmap = qr
                Log.d("PhotoPreviewActivity", "Instant QR ready ($link); upload queued")
                launch(Dispatchers.Main) {
                    isUploading = false
                    onQrReady()
                }
                // GIF / loop frames are prepared after the QR is already on screen; the upload job
                // starts once they are saved (or immediately if there is nothing to add).
                if (motionRequest != null) {
                    try {
                        MotionFrameBuilder.build(applicationContext, sessionId, motionRequest)
                    } finally {
                        QrUploadQueue.finishMotion(applicationContext, sessionId)
                    }
                }
            } catch (e: Exception) {
                Log.e("PhotoPreviewActivity", "Instant QR failed: ${e.message}", e)
                launch(Dispatchers.Main) {
                    isUploading = false
                    Toast.makeText(this@PhotoPreviewActivity, "Could not prepare QR code", Toast.LENGTH_SHORT).show()
                    dismissUploadUiAndNavigateHomeAfterPrintIfNeeded()
                }
            }
        }
    }

    private class GalleryParams(
        val layoutMode: String,
        val dpi: Int,
        val frameWidth: Int,
        val contentHeightPx: Int,
        val tailPx: Int,
    )

    /** Inputs of the last digital-copy ("colored") composition, reused to render the loop frames. */
    @Volatile private var galleryParams: GalleryParams? = null
    private val loopFrameOverrides = ThreadLocal<Map<String, Bitmap>?>()

    /**
     * Renders one loop frame with the real receipt design (header, layout, footer — identical to the
     * colored copy) by swapping each photo for the matching frame of its clip.
     * [frames] are upright, un-mirrored, one per photo path in order. Returns null if unavailable.
     */
    private fun composeReceiptLoopFrame(photoPaths: List<String>, frames: List<Bitmap>): Bitmap? {
        val p = galleryParams ?: return null
        if (photoPaths.isEmpty() || frames.isEmpty()) return null
        val overrides = HashMap<String, Bitmap>()
        photoPaths.forEachIndexed { i, path -> frames.getOrNull(i)?.let { overrides[path] = it } }
        loopFrameOverrides.set(overrides)
        try {
            // Same 8:11 centre crop the preview uses for the main (solo) photo.
            val first = decodeBitmapWithExifOrientation(photoPaths.first(), mirrorHorizontally = true) ?: return null
            val targetRatio = 8f / 11f
            var cropW = first.width
            var cropH = first.height
            if (first.width.toFloat() / first.height > targetRatio) {
                cropW = (first.height * targetRatio).toInt()
            } else {
                cropH = (first.width / targetRatio).toInt()
            }
            val cropped = Bitmap.createBitmap(
                first, (first.width - cropW) / 2, (first.height - cropH) / 2, cropW, cropH,
            )
            return createGalleryComposition(cropped, p.layoutMode, p.dpi, p.frameWidth, p.contentHeightPx, p.tailPx)
        } finally {
            loopFrameOverrides.remove()
        }
    }

    /**
     * Snapshot of everything needed to build the GIF / loop extras (so it keeps working after this
     * screen closes). Null when both are off, this is a reprint, or there are no photos.
     */
    private fun buildMotionRequest(): MotionFrameBuilder.Request? {
        if (intent.getBooleanExtra("reprint_mode", false)) return null
        val wantBoomerang = OperatorSettings.isGifEnabled(this)
        val wantLoop = OperatorSettings.isLoopEnabled(this)
        if (!wantBoomerang && !wantLoop) return null
        val photos = intent.getStringArrayListExtra("photoPaths").orEmpty().filter { it.isNotBlank() }
        if (photos.isEmpty()) return null
        val layout = intent.getStringExtra("layoutMode")
            ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
        val selphyId = if (useCanonSelphyReferenceComposition()) canonSelphyTemplateId() else 0
        return MotionFrameBuilder.Request(
            photoPaths = photos,
            clipPaths = intent.getStringArrayListExtra(PhotoBoothActivity.EXTRA_VIDEO_PATHS).orEmpty(),
            layoutMode = layout,
            mirror = mirrorImage,
            selphyTemplateId = selphyId,
            wantBoomerang = wantBoomerang,
            wantLoop = wantLoop,
            selphyFilter = { applySelphyPhotoFilter(it) },
            receiptComposer = { frames -> composeReceiptLoopFrame(photos, frames) },
        )
    }

    /** UI hand-off once [qrCodeBitmap]/[downloadUrl] are set. Must run on the main thread. */
    private fun onQrReady() {
        if (isFinishing || isDestroyed) return
        stopDotsAnimation()
        stopPreviewLoadingAnimation()
        previewLoadingDialog?.dismiss()
        previewLoadingDialog = null
        previewLoadingText = null
        if (qrCodeBelowFooter) {
            try {
                composeFinalFrameAfterEdit()
                updatePreviewViews()
            } catch (e: Exception) { Log.e("PhotoPreviewActivity", "Error refreshing: ${e.message}") }
        }
        val shouldShow = pendingQRDialog || shouldAutoShowQRAfterUpload
        val returnHome = if (pendingQRDialog) pendingQRDialogReturnHome else shouldReturnHomeAfterQR
        val holdForSelphyParallelPrint = selphyQrUploadParallelWaitingForPrint && !shouldShow
        uploadingDialog?.dismiss()
        uploadingDialog = null
        uploadProgressText = null
        uploadingDialogTitleText = null
        if (shouldShow) {
            pendingQRDialog = false
            pendingQRDialogReturnHome = false
            shouldAutoShowQRAfterUpload = false
            shouldReturnHomeAfterQR = false
            selphyQrUploadParallelWaitingForPrint = false
            showQRCodeDialogInternalNow(returnHome)
        } else if (holdForSelphyParallelPrint) {
            (printingProgressOverlay as? SelphyPrintingOverlay)?.setQrStatus(false)
        }
    }

    /**
     * Uploads via ImageKit (parallel colored, B&W, logo). Fallback to ImgBB on failure.
     */
    private fun uploadImageToImageKit(bitmap: Bitmap) {
        val bitmapWithoutTail = removeTailFromBitmap(bitmap)
        if (isUploading) return
        isUploading = true

        GlobalScope.launch(Dispatchers.IO) {
            try {
                val timestamp = System.currentTimeMillis()
                val baseFileName = "photo_${timestamp}"

                val bwBitmap = try {
                    convertToBlackAndWhite(bitmapWithoutTail)
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error converting to B&W: ${e.message}", e)
                    bitmapWithoutTail
                }

                val logoBitmap = try { getHeaderBitmap() } catch (e: Exception) { null }

                Log.d("PhotoPreviewActivity", "Starting ImageKit parallel upload (3 images)...")
                val coloredResult = async(Dispatchers.IO) {
                    imageKitStorageHelper.uploadImage(bitmapWithoutTail, name = "${baseFileName}_colored", quality = 95)
                }
                val bwResult = async(Dispatchers.IO) {
                    imageKitStorageHelper.uploadImage(bwBitmap, name = "${baseFileName}_bw", quality = 95)
                }
                val logoResult = async(Dispatchers.IO) {
                    logoBitmap?.let {
                        imageKitStorageHelper.uploadImage(it, name = "${baseFileName}_logo", quality = 100, usePNG = true)
                    } ?: ImageKitStorageHelper.UploadResult(null, null)
                }

                val colRes = coloredResult.await()
                val bwRes = bwResult.await()
                val logoRes = logoResult.await()
                val coloredUrl = colRes.url
                val bwUrl = bwRes.url
                val logoUrl = logoRes.url

                if (coloredUrl != null && bwUrl != null) {
                    val createdSeconds = timestamp / 1000
                    val htmlContent = createDownloadPageHTML(coloredUrl, bwUrl, logoUrl, createdSeconds)
                    val htmlUrl = try {
                        firebaseStorageHelper.uploadHTML(htmlContent, fileName = "${baseFileName}_downloads.html")
                    } catch (e: Exception) {
                        Log.e("PhotoPreviewActivity", "HTML upload failed: ${e.message}")
                        coloredUrl
                    }
                    downloadUrl = htmlUrl ?: coloredUrl
                    qrCodeBitmap = QRCodeGenerator.generateQRCode(downloadUrl!!, 512)
                    Log.d("PhotoPreviewActivity", "ImageKit upload successful, QR code generated")

                    launch(Dispatchers.Main) {
                        stopDotsAnimation()
                        stopPreviewLoadingAnimation()
                        previewLoadingDialog?.dismiss()
                        previewLoadingDialog = null
                        previewLoadingText = null
                        if (qrCodeBelowFooter) {
                            try {
                                composeFinalFrameAfterEdit()
                                updatePreviewViews()
                            } catch (e: Exception) { Log.e("PhotoPreviewActivity", "Error refreshing: ${e.message}") }
                        }
                        val shouldShow = pendingQRDialog || shouldAutoShowQRAfterUpload
                        val returnHome = if (pendingQRDialog) pendingQRDialogReturnHome else shouldReturnHomeAfterQR
                        val holdForSelphyParallelPrint = selphyQrUploadParallelWaitingForPrint && !shouldShow
                        if (shouldShow) {
                            pendingQRDialog = false
                            pendingQRDialogReturnHome = false
                            shouldAutoShowQRAfterUpload = false
                            shouldReturnHomeAfterQR = false
                            selphyQrUploadParallelWaitingForPrint = false
                            stopDotsAnimation()
                            uploadingDialog?.dismiss()
                            uploadingDialog = null
                            uploadProgressText = null
                            uploadingDialogTitleText = null
                            showQRCodeDialogInternalNow(returnHome)
                        } else if (holdForSelphyParallelPrint) {
                            (printingProgressOverlay as? SelphyPrintingOverlay)?.setQrStatus(false)
                            stopDotsAnimation()
                            uploadingDialog?.dismiss()
                            uploadingDialog = null
                            uploadProgressText = null
                            uploadingDialogTitleText = null
                        } else {
                            stopDotsAnimation()
                            uploadingDialog?.dismiss()
                            uploadingDialog = null
                            uploadProgressText = null
                            uploadingDialogTitleText = null
                        }
                    }
                } else {
                    val errorMsg = when {
                        coloredUrl == null && bwUrl == null -> "Both image uploads failed"
                        coloredUrl == null -> "Colored version upload failed"
                        else -> "B&W version upload failed"
                    }
                    val detailParts = mutableListOf<String>()
                    if (coloredUrl == null && colRes.errorDetail != null) detailParts.add("COLORED:\n${colRes.errorDetail}")
                    if (bwUrl == null && bwRes.errorDetail != null) detailParts.add("B&W:\n${bwRes.errorDetail}")
                    if (logoUrl == null && logoRes.errorDetail != null) detailParts.add("LOGO:\n${logoRes.errorDetail}")
                    val fullDetail = if (detailParts.isNotEmpty()) detailParts.joinToString("\n\n---\n\n") else "No detail returned"
                    Log.e("PhotoPreviewActivity", "ImageKit upload failed - $errorMsg\n$fullDetail")

                    if (imgbbStorageHelper.isConfigured()) {
                        Log.d("PhotoPreviewActivity", "Falling back to ImgBB...")
                        launch(Dispatchers.Main) { uploadProgressText?.text = "Trying backup upload..." }
                        isUploading = false
                        uploadImageToImgBB(bitmap)
                    } else {
                        launch(Dispatchers.Main) {
                            stopPreviewLoadingAnimation()
                            previewLoadingDialog?.dismiss()
                            previewLoadingDialog = null
                            previewLoadingText = null
                            stopDotsAnimation()
                            uploadProgressText?.text = "ImageKit upload failed"
                            val scrollView = android.widget.ScrollView(this@PhotoPreviewActivity)
                            val tv = android.widget.TextView(this@PhotoPreviewActivity).apply {
                                text = "$errorMsg\n\n--- Logcat-style detail ---\n\n$fullDetail"
                                setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
                                textSize = 12f
                                setMovementMethod(android.text.method.ScrollingMovementMethod())
                            }
                            scrollView.addView(tv)
                            AlertDialog.Builder(this@PhotoPreviewActivity)
                                .setTitle("ImageKit Upload Failed")
                                .setView(scrollView)
                                .setPositiveButton("OK") { _, _ ->
                                    dismissUploadUiAndNavigateHomeAfterPrintIfNeeded()
                                }
                                .show()
                        }
                        isUploading = false
                    }
                }
            } catch (e: Exception) {
                Log.e("PhotoPreviewActivity", "ImageKit error: ${e.message}", e)
                if (imgbbStorageHelper.isConfigured()) {
                    Log.d("PhotoPreviewActivity", "Falling back to ImgBB after ImageKit exception...")
                    launch(Dispatchers.Main) { uploadProgressText?.text = "Trying backup upload..." }
                    isUploading = false
                    uploadImageToImgBB(bitmap)
                } else {
                    val fullDetail = "Exception: ${e.javaClass.simpleName}\n${e.message}\n\n${e.stackTraceToString().take(800)}"
                    launch(Dispatchers.Main) {
                        stopPreviewLoadingAnimation()
                        previewLoadingDialog?.dismiss()
                        previewLoadingDialog = null
                        previewLoadingText = null
                        stopDotsAnimation()
                        uploadProgressText?.text = "ImageKit error"
                        val scrollView = android.widget.ScrollView(this@PhotoPreviewActivity)
                        val tv = android.widget.TextView(this@PhotoPreviewActivity).apply {
                            text = "--- Logcat-style detail ---\n\n$fullDetail"
                            setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
                            textSize = 12f
                            setMovementMethod(android.text.method.ScrollingMovementMethod())
                        }
                        scrollView.addView(tv)
                        AlertDialog.Builder(this@PhotoPreviewActivity)
                            .setTitle("ImageKit Upload Error")
                            .setView(scrollView)
                            .setPositiveButton("OK") { _, _ ->
                                dismissUploadUiAndNavigateHomeAfterPrintIfNeeded()
                            }
                            .show()
                    }
                    isUploading = false
                }
            } finally {
                if (isUploading) isUploading = false
            }
        }
    }

    /**
     * Uploads the final composited image to Firebase Storage and generates QR code
     * Uploads colored and B&W versions, then creates an HTML page with all downloads
     */
    private fun uploadImageToFirebase(bitmap: Bitmap) {
        // Remove tail before uploading for clean gallery/website appearance
        val bitmapWithoutTail = removeTailFromBitmap(bitmap)
        if (isUploading) return // Prevent multiple uploads
        isUploading = true

        GlobalScope.launch(Dispatchers.IO) {
            try {
                val timestamp = System.currentTimeMillis()
                val baseFileName = "photo_${timestamp}"

                var coloredUrl: String? = null
                var bwUrl: String? = null
                var logoUrl: String? = null

                // Upload logo
                try {
                    val logoBitmap = getHeaderBitmap()
                    if (logoBitmap != null) {
                        logoUrl = firebaseStorageHelper.uploadImage(
                            logoBitmap,
                            null,
                            fileName = "${baseFileName}_logo.png"
                        )
                    }
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error uploading logo: ${e.message}", e)
                    // Continue without logo
                }

                // Create B&W version from bitmap without tail
                val bwBitmapWithoutTail = try {
                    convertToBlackAndWhite(bitmapWithoutTail)
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error converting to B&W: ${e.message}", e)
                    bitmapWithoutTail // Fallback to original
                }

                // Upload colored version (without tail)
                coloredUrl = firebaseStorageHelper.uploadImage(
                    bitmapWithoutTail,
                    null, // No progress callback needed for animated dots
                    fileName = "${baseFileName}_colored.jpg"
                )

                // Upload B&W version (without tail)
                bwUrl = firebaseStorageHelper.uploadImage(
                    bwBitmapWithoutTail,
                    null, // No progress callback needed for animated dots
                    fileName = "${baseFileName}_bw.jpg"
                )

                // Create HTML page with all download links (with 30-day expiry for page message)
                if (coloredUrl != null && bwUrl != null) {
                    val createdSeconds = timestamp / 1000
                    val htmlContent = createDownloadPageHTML(coloredUrl, bwUrl, logoUrl, createdSeconds)

                    // Upload HTML page (90-100%)
                    val htmlUrl = firebaseStorageHelper.uploadHTML(
                        htmlContent,
                        fileName = "${baseFileName}_downloads.html"
                    )

                    if (htmlUrl != null) {
                        downloadUrl = htmlUrl
                        // Generate single QR code for HTML page
                        qrCodeBitmap = QRCodeGenerator.generateQRCode(htmlUrl, 512)
                        Log.d("PhotoPreviewActivity", "Upload successful (colored + B&W + HTML), QR code generated")

                        // Stop animation and show QR dialog
                        launch(Dispatchers.Main) {
                            stopDotsAnimation()

                            // Dismiss preview loading dialog if it's showing (for QR code below footer)
                            stopPreviewLoadingAnimation()
                            previewLoadingDialog?.dismiss()
                            previewLoadingDialog = null
                            previewLoadingText = null

                            // Refresh preview to show QR code now that it's ready
                            if (qrCodeBelowFooter) {
                                try {
                                    composeFinalFrameAfterEdit()
                                    updatePreviewViews()
                                } catch (e: Exception) {
                                    Log.e("PhotoPreviewActivity", "Error refreshing preview with QR code: ${e.message}", e)
                                }
                            }

                            // Always show QR dialog if it was requested or if we should auto-show after upload
                            val shouldShow = pendingQRDialog || shouldAutoShowQRAfterUpload
                            val returnHome = if (pendingQRDialog) pendingQRDialogReturnHome else shouldReturnHomeAfterQR
                            val holdForSelphyParallelPrint = selphyQrUploadParallelWaitingForPrint && !shouldShow

                            if (shouldShow) {
                                pendingQRDialog = false
                                pendingQRDialogReturnHome = false
                                shouldAutoShowQRAfterUpload = false
                                shouldReturnHomeAfterQR = false
                                selphyQrUploadParallelWaitingForPrint = false

                                // Stop animation and dismiss the uploading dialog if it's showing
                                stopDotsAnimation()
                                uploadingDialog?.dismiss()
                                uploadingDialog = null
                                uploadProgressText = null
                                uploadingDialogTitleText = null

                                // Show the QR code dialog
                                showQRCodeDialogInternalNow(returnHome)
                            } else if (holdForSelphyParallelPrint) {
                            (printingProgressOverlay as? SelphyPrintingOverlay)?.setQrStatus(false)
                                stopDotsAnimation()
                                uploadingDialog?.dismiss()
                                uploadingDialog = null
                                uploadProgressText = null
                                uploadingDialogTitleText = null
                            } else {
                                stopDotsAnimation()
                                uploadingDialog?.dismiss()
                                uploadingDialog = null
                                uploadProgressText = null
                                uploadingDialogTitleText = null
                            }
                        }
                    } else {
                        throw Exception("Failed to upload HTML page")
                    }
                } else {
                    val errorMsg = when {
                        coloredUrl == null && bwUrl == null -> "Both image uploads failed"
                        coloredUrl == null -> "Colored version upload failed"
                        else -> "B&W version upload failed"
                    }
                    Log.e("PhotoPreviewActivity", "Upload failed - $errorMsg")
                    // Stop animation, dismiss "Preparing Preview", and show error
                    launch(Dispatchers.Main) {
                        stopDotsAnimation()
                        stopPreviewLoadingAnimation()
                        previewLoadingDialog?.dismiss()
                        previewLoadingDialog = null
                        previewLoadingText = null
                        uploadProgressText?.text = "Upload failed"
                        // Show error dialog
                        AlertDialog.Builder(this@PhotoPreviewActivity)
                            .setTitle("Upload Failed")
                            .setMessage("$errorMsg. Please check:\n\n1. Internet connection\n2. Firebase Storage rules\n3. Check Logcat for details")
                            .setPositiveButton("OK") { _, _ ->
                                dismissUploadUiAndNavigateHomeAfterPrintIfNeeded()
                            }
                            .show()
                    }
                }
            } catch (e: Exception) {
                Log.e("PhotoPreviewActivity", "Error uploading to Firebase Storage: ${e.message}", e)
                launch(Dispatchers.Main) {
                    stopDotsAnimation()
                    stopPreviewLoadingAnimation()
                    previewLoadingDialog?.dismiss()
                    previewLoadingDialog = null
                    previewLoadingText = null
                    uploadProgressText?.text = "Error: ${e.message}"
                    AlertDialog.Builder(this@PhotoPreviewActivity)
                        .setTitle("Upload Error")
                        .setMessage("Error: ${e.message}\n\nCheck Logcat for full details.")
                        .setPositiveButton("OK") { _, _ ->
                            dismissUploadUiAndNavigateHomeAfterPrintIfNeeded()
                        }
                        .show()
                }
            } finally {
                isUploading = false
            }
        }
    }

    /**
     * Fast upload using ImgBB with parallel uploads (3x faster than Firebase)
     * Uploads colored, B&W, and logo images simultaneously
     */
    private fun uploadImageToImgBB(bitmap: Bitmap) {
        // Remove tail before uploading for clean gallery/website appearance
        val bitmapWithoutTail = removeTailFromBitmap(bitmap)
        if (isUploading) return // Prevent multiple uploads
        isUploading = true

        GlobalScope.launch(Dispatchers.IO) {
            try {
                val timestamp = System.currentTimeMillis()
                val baseFileName = "photo_${timestamp}"

                // Create B&W version
                val bwBitmap = try {
                    convertToBlackAndWhite(bitmapWithoutTail)
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error converting to B&W: ${e.message}", e)
                    bitmapWithoutTail // Fallback to original
                }

                // Get logo
                val logoBitmap = try {
                    getHeaderBitmap()
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error loading logo: ${e.message}", e)
                    null
                }

                // PARALLEL UPLOAD - All 3 images upload simultaneously (3x faster!)
                Log.d("PhotoPreviewActivity", "Starting parallel upload of 3 images...")
                val startTime = System.currentTimeMillis()

                val coloredUrlDeferred = async(Dispatchers.IO) {
                    imgbbStorageHelper.uploadImage(bitmapWithoutTail, name = "${baseFileName}_colored", quality = 95)
                }

                val bwUrlDeferred = async(Dispatchers.IO) {
                    imgbbStorageHelper.uploadImage(bwBitmap, name = "${baseFileName}_bw", quality = 95)
                }

                val logoUrlDeferred = async(Dispatchers.IO) {
                    if (logoBitmap != null) {
                        Log.d("PhotoPreviewActivity", "Logo bitmap size: ${logoBitmap.width}x${logoBitmap.height}")
                        imgbbStorageHelper.uploadImage(
                            logoBitmap,
                            name = "${baseFileName}_logo",
                            quality = 100,
                            usePNG = true // Use PNG for logo to preserve transparency
                        )
                    } else {
                        Log.w("PhotoPreviewActivity", "Logo bitmap is null, skipping logo upload")
                        ImgBBStorageHelper.UploadResult(null, null)
                    }
                }

                // Wait for all uploads to complete
                val coloredResult = coloredUrlDeferred.await()
                val bwResult = bwUrlDeferred.await()
                val logoResult = logoUrlDeferred.await()
                val coloredUrl = coloredResult.url
                val bwUrl = bwResult.url
                val logoUrl = logoResult.url

                val uploadTime = System.currentTimeMillis() - startTime
                Log.d("PhotoPreviewActivity", "All uploads completed in ${uploadTime}ms")
                Log.d("PhotoPreviewActivity", "Upload results - Colored: ${coloredUrl != null}, B&W: ${bwUrl != null}, Logo: ${logoUrl != null}")
                if (logoUrl != null) {
                    Log.d("PhotoPreviewActivity", "Logo URL: $logoUrl")
                } else {
                    Log.w("PhotoPreviewActivity", "Logo URL is null - logo will not appear on download page")
                }

                // Check if uploads succeeded
                if (coloredUrl != null && bwUrl != null) {
                    val createdSeconds = timestamp / 1000
                    val htmlContent = createDownloadPageHTML(coloredUrl, bwUrl, logoUrl, createdSeconds)

                    // Use Firebase for HTML (it's good for HTML hosting)
                    val htmlUrl = try {
                        firebaseStorageHelper.uploadHTML(
                            htmlContent,
                            fileName = "${baseFileName}_downloads.html"
                        )
                    } catch (e: Exception) {
                        Log.e("PhotoPreviewActivity", "HTML upload failed, using direct image link: ${e.message}")
                        coloredUrl // Fallback to direct image link
                    }

                    downloadUrl = htmlUrl ?: coloredUrl

                    // Generate QR code
                    qrCodeBitmap = QRCodeGenerator.generateQRCode(downloadUrl!!, 512)
                    Log.d("PhotoPreviewActivity", "Upload successful (colored + B&W), QR code generated")

                    // Stop animation and show QR dialog
                    launch(Dispatchers.Main) {
                        stopDotsAnimation()

                        // Dismiss "Preparing Preview" dialog and stop its animation (same as Firebase path)
                        stopPreviewLoadingAnimation()
                        previewLoadingDialog?.dismiss()
                        previewLoadingDialog = null
                        previewLoadingText = null

                        // Refresh preview to show QR code now that it's ready
                        if (qrCodeBelowFooter) {
                            try {
                                composeFinalFrameAfterEdit()
                                updatePreviewViews()
                            } catch (e: Exception) {
                                Log.e("PhotoPreviewActivity", "Error refreshing preview with QR code: ${e.message}", e)
                            }
                        }

                        val shouldShow = pendingQRDialog || shouldAutoShowQRAfterUpload
                        val returnHome = if (pendingQRDialog) pendingQRDialogReturnHome else shouldReturnHomeAfterQR
                        val holdForSelphyParallelPrint = selphyQrUploadParallelWaitingForPrint && !shouldShow

                        if (shouldShow) {
                            pendingQRDialog = false
                            pendingQRDialogReturnHome = false
                            shouldAutoShowQRAfterUpload = false
                            shouldReturnHomeAfterQR = false
                            selphyQrUploadParallelWaitingForPrint = false

                            stopDotsAnimation()
                            uploadingDialog?.dismiss()
                            uploadingDialog = null
                            uploadProgressText = null
                            uploadingDialogTitleText = null

                            showQRCodeDialogInternalNow(returnHome)
                        } else if (holdForSelphyParallelPrint) {
                            (printingProgressOverlay as? SelphyPrintingOverlay)?.setQrStatus(false)
                            stopDotsAnimation()
                            uploadingDialog?.dismiss()
                            uploadingDialog = null
                            uploadProgressText = null
                            uploadingDialogTitleText = null
                        } else {
                            stopDotsAnimation()
                            uploadingDialog?.dismiss()
                            uploadingDialog = null
                            uploadProgressText = null
                            uploadingDialogTitleText = null
                        }
                    }
                } else {
                    val errorMsg = when {
                        coloredUrl == null && bwUrl == null -> "Both image uploads failed"
                        coloredUrl == null -> "Colored version upload failed"
                        else -> "B&W version upload failed"
                    }
                    val detailParts = mutableListOf<String>()
                    if (coloredUrl == null && coloredResult.errorDetail != null) detailParts.add("COLORED:\n${coloredResult.errorDetail}")
                    if (bwUrl == null && bwResult.errorDetail != null) detailParts.add("B&W:\n${bwResult.errorDetail}")
                    if (logoUrl == null && logoResult.errorDetail != null) detailParts.add("LOGO:\n${logoResult.errorDetail}")
                    val fullDetail = if (detailParts.isNotEmpty()) detailParts.joinToString("\n\n---\n\n") else "No detail returned"
                    Log.e("PhotoPreviewActivity", "Upload failed - $errorMsg\n$fullDetail")

                    if (FIREBASE_FALLBACK_ENABLED) {
                        Log.d("PhotoPreviewActivity", "Falling back to Firebase Storage...")
                        isUploading = false
                        uploadImageToFirebase(bitmap)
                    } else {
                        launch(Dispatchers.Main) {
                            stopPreviewLoadingAnimation()
                            previewLoadingDialog?.dismiss()
                            previewLoadingDialog = null
                            previewLoadingText = null
                            stopDotsAnimation()
                            uploadProgressText?.text = "ImgBB upload failed"
                            val scrollView = android.widget.ScrollView(this@PhotoPreviewActivity)
                            val tv = android.widget.TextView(this@PhotoPreviewActivity).apply {
                                text = "$errorMsg\n\n--- Logcat-style detail ---\n\n$fullDetail"
                                setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
                                textSize = 12f
                                setMovementMethod(android.text.method.ScrollingMovementMethod())
                            }
                            scrollView.addView(tv)
                            AlertDialog.Builder(this@PhotoPreviewActivity)
                                .setTitle("ImgBB Upload Failed")
                                .setView(scrollView)
                                .setPositiveButton("OK") { _, _ ->
                                    dismissUploadUiAndNavigateHomeAfterPrintIfNeeded()
                                }
                                .show()
                        }
                        isUploading = false
                    }
                }
            } catch (e: Exception) {
                Log.e("PhotoPreviewActivity", "Error uploading to ImgBB: ${e.message}", e)

                if (FIREBASE_FALLBACK_ENABLED) {
                    launch(Dispatchers.Main) {
                        stopDotsAnimation()
                        uploadProgressText?.text = "Trying backup upload..."
                    }
                    isUploading = false
                    uploadImageToFirebase(bitmap)
                } else {
                    launch(Dispatchers.Main) {
                        stopPreviewLoadingAnimation()
                        previewLoadingDialog?.dismiss()
                        previewLoadingDialog = null
                        previewLoadingText = null
                        stopDotsAnimation()
                        uploadProgressText?.text = "ImgBB error"
                        val fullDetail = "Exception: ${e.javaClass.simpleName}\n${e.message}\n\n${e.stackTraceToString().take(800)}"
                        val scrollView = android.widget.ScrollView(this@PhotoPreviewActivity)
                        val tv = android.widget.TextView(this@PhotoPreviewActivity).apply {
                            text = "--- Logcat-style detail ---\n\n$fullDetail"
                            setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
                            textSize = 12f
                            setMovementMethod(android.text.method.ScrollingMovementMethod())
                        }
                        scrollView.addView(tv)
                        AlertDialog.Builder(this@PhotoPreviewActivity)
                            .setTitle("ImgBB Upload Error")
                            .setView(scrollView)
                            .setPositiveButton("OK") { _, _ ->
                                dismissUploadUiAndNavigateHomeAfterPrintIfNeeded()
                            }
                            .show()
                    }
                    isUploading = false
                }
            } finally {
                if (isUploading) { // Only reset if we didn't trigger fallback
                    isUploading = false
                }
            }
        }
    }

    /**
     * Creates an HTML page with download links for colored and B&W photos.
     * @param createdTimestampSeconds Unix timestamp (seconds) when the page was created; used to show "QR code has expired" after 30 days
     */
    private fun createDownloadPageHTML(coloredUrl: String, bwUrl: String, logoUrl: String? = null, createdTimestampSeconds: Long = (System.currentTimeMillis() / 1000)): String {
        // Delegated to DownloadPageGenerator
        return DownloadPageGenerator.createDownloadPageHTML(coloredUrl, bwUrl, logoUrl, createdTimestampSeconds)
    }
    @Suppress("unused") // Legacy inline version kept for reference
    private fun createDownloadPageHTMLLegacy(coloredUrl: String, bwUrl: String, logoUrl: String? = null, createdTimestampSeconds: Long = (System.currentTimeMillis() / 1000)): String {
        val expiryDays = 30L
        val expirySeconds = expiryDays * 24 * 60 * 60
        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Download Your Photos</title>
    <script>
        (function() {
            var created = $createdTimestampSeconds;
            var expirySec = $expirySeconds;
            function updateCountdown() {
                var now = Math.floor(Date.now() / 1000);
                var expiryTime = created + expirySec;
                var expired = now >= expiryTime;
                var content = document.getElementById('download-content');
                var expiredMsg = document.getElementById('expired-message');
                var countdownEl = document.getElementById('countdown');
                if (expired && expiredMsg && content) {
                    expiredMsg.style.display = 'block';
                    content.style.display = 'none';
                    if (countdownEl) countdownEl.style.display = 'none';
                    return;
                }
                if (countdownEl) {
                    var secLeft = expiryTime - now;
                    var days = Math.floor(secLeft / 86400);
                    var hours = Math.floor((secLeft % 86400) / 3600);
                    var mins = Math.floor((secLeft % 3600) / 60);
                    var text = days > 0 ? days + ' day' + (days === 1 ? '' : 's')
                        : (hours > 0 ? hours + ' hour' + (hours === 1 ? '' : 's') + ', ' + mins + ' min'
                        : mins + ' min');
                    countdownEl.textContent = 'Link expires in ' + text;
                    countdownEl.style.display = 'block';
                }
            }
            document.addEventListener('DOMContentLoaded', function() {
                updateCountdown();
                setInterval(updateCountdown, 60000);
            });
        })();
    </script>
    <style>
        * {
            margin: 0;
            padding: 0;
            box-sizing: border-box;
        }
        body {
            font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'Helvetica Neue', Arial, sans-serif;
            background: linear-gradient(135deg, #f5f7fa 0%, #c3cfe2 100%);
            min-height: 100vh;
            padding: 20px;
            display: flex;
            flex-direction: column;
            justify-content: center;
            align-items: center;
            color: #333;
        }
        .container {
            background: white;
            border-radius: 16px;
            padding: 48px 40px;
            max-width: 640px;
            width: 100%;
            box-shadow: 0 10px 40px rgba(0,0,0,0.1);
        }
        .header-logo {
            text-align: center;
            margin-bottom: 32px;
        }
        .header-logo img {
            max-width: 200px;
            height: auto;
            display: block;
            margin: 0 auto;
        }
        h1 {
            color: #2c3e50;
            text-align: center;
            margin-bottom: 8px;
            font-size: 32px;
            font-weight: 700;
            letter-spacing: -0.5px;
        }
        .subtitle {
            text-align: center;
            color: #7f8c8d;
            margin-bottom: 40px;
            font-size: 16px;
        }
        .download-item {
            margin-bottom: 24px;
            padding: 24px;
            background: #f8f9fa;
            border-radius: 12px;
            border: 1px solid #e9ecef;
            transition: transform 0.2s, box-shadow 0.2s;
            text-align: center;
        }
        .download-item:hover {
            transform: translateY(-2px);
            box-shadow: 0 4px 12px rgba(0,0,0,0.1);
        }
        .download-item h2 {
            margin: 0 0 16px 0;
            color: #2c3e50;
            font-size: 18px;
            font-weight: 600;
        }
        .preview-image {
            width: 100%;
            max-width: 500px;
            height: auto;
            border-radius: 8px;
            margin-bottom: 16px;
            box-shadow: 0 2px 8px rgba(0,0,0,0.1);
            display: block;
            cursor: pointer;
            transition: transform 0.2s, box-shadow 0.2s;
        }
        .preview-image:hover {
            transform: scale(1.02);
            box-shadow: 0 4px 12px rgba(0,0,0,0.15);
        }
        .download-btn {
            display: inline-block;
            padding: 14px 28px;
            background: #3498db;
            color: white;
            text-decoration: none;
            border-radius: 8px;
            font-weight: 600;
            font-size: 15px;
            transition: background 0.3s, transform 0.2s;
            border: none;
            cursor: pointer;
        }
        .download-btn:hover {
            background: #2980b9;
            transform: translateY(-1px);
        }
        .download-btn:active {
            transform: translateY(0);
        }
        .bw-item {
            border-left: 3px solid #34495e;
        }
        .bw-item .download-btn {
            background: #34495e;
        }
        .bw-item .download-btn:hover {
            background: #2c3e50;
        }
        .video-item {
            border-left: 3px solid #9b59b6;
        }
        .video-item .download-btn {
            background: #9b59b6;
        }
        .video-item .download-btn:hover {
            background: #8e44ad;
        }
        .footer {
            margin-top: 48px;
            padding-top: 24px;
            border-top: 1px solid #e9ecef;
            text-align: center;
        }
        .copyright {
            color: #95a5a6;
            font-size: 13px;
            margin-bottom: 8px;
        }
        .copyright a {
            color: #3498db;
            text-decoration: none;
            transition: color 0.2s;
        }
        .copyright a:hover {
            color: #2980b9;
            text-decoration: underline;
        }
        .expired-message {
            display: none;
            text-align: center;
            padding: 48px 24px;
        }
        .expired-message h2 {
            color: #e74c3c;
            font-size: 24px;
            margin-bottom: 16px;
        }
        .expired-message p {
            color: #7f8c8d;
            font-size: 16px;
        }
        .countdown {
            text-align: center;
            margin-bottom: 24px;
            padding: 12px 20px;
            background: #e8f4fd;
            border-radius: 10px;
            color: #2980b9;
            font-size: 15px;
            font-weight: 600;
        }
        @media (max-width: 640px) {
            .container {
                padding: 32px 24px;
            }
            h1 {
                font-size: 26px;
            }
            .download-item {
                padding: 20px;
            }
        }
    </style>
</head>
<body>
    <div class="container">
        <div id="expired-message" class="expired-message">
            <h2>This QR code has expired</h2>
            <p>Photo links expire after 30 days. Please take a new photo to get a fresh link.</p>
        </div>
        <div id="download-content">
        ${if (logoUrl != null) """<div class="header-logo"><img src="$logoUrl" alt="Logo" /></div>""" else ""}
        <h1>Download Your Photos</h1>
        <p class="subtitle">Select the files you'd like to download</p>
        <p id="countdown" class="countdown" style="display:none;"></p>
        
        <div class="download-item">
            <h2>Colored Photo</h2>
            <a href="$coloredUrl" target="_blank"><img src="$coloredUrl" alt="Colored Photo Preview" class="preview-image" /></a>
            <a href="$coloredUrl" download class="download-btn">Download Colored Photo</a>
        </div>
        
        <div class="download-item bw-item">
            <h2>Black & White Photo</h2>
            <a href="$bwUrl" target="_blank"><img src="$bwUrl" alt="Black & White Photo Preview" class="preview-image" /></a>
            <a href="$bwUrl" download class="download-btn">Download B&W Photo</a>
        </div>
        
        <div class="footer">
            <div class="copyright">
                Copyright &copy; <a href="https://lancesamaniego.xyz" target="_blank">lancesamaniego.xyz</a>
            </div>
        </div>
        </div>
    </div>
</body>
</html>
        """.trimIndent()
    }

    private fun navigateHomeAfterPrint() {
        releasePrintIdle()
        try {
            if (!isFinishing && !isDestroyed) {
                val intent = Intent(this, ThankYouActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                startActivity(intent)
                finish()
            }
        } catch (e: Exception) {
            Log.e("PhotoPreviewActivity", "Error returning to home after print: ${e.message}", e)
        }
    }

    /**
     * Dismiss upload/preview overlays after a failed upload. If we were waiting to show the QR
     * dialog after a successful print, return home (print already completed).
     */
    private fun dismissUploadUiAndNavigateHomeAfterPrintIfNeeded() {
        val goHome = shouldAutoShowQRAfterUpload
        (printingProgressOverlay as? SelphyPrintingOverlay)?.setQrStatus(null)
        shouldAutoShowQRAfterUpload = false
        pendingQRDialog = false
        selphyQrUploadParallelWaitingForPrint = false
        stopDotsAnimation()
        stopPreviewLoadingAnimation()
        previewLoadingDialog?.dismiss()
        previewLoadingDialog = null
        previewLoadingText = null
        uploadingDialog?.dismiss()
        uploadingDialog = null
        uploadProgressText = null
        uploadingDialogTitleText = null
        if (goHome) navigateHomeAfterPrint()
    }

    /**
     * For "QR below footer": show scan dialog using the URL from the post-capture upload.
     * If that upload has not started yet (e.g. gallery save still running), start it once; if it is
     * still in progress, [showQRCodeDialogInternal] waits with the progress overlay.
     */
    private fun showQrDialogReusingCaptureUploadIfPossible() {
        if (qrCodeBitmap == null && downloadUrl == null && !isUploading) {
            val b = gallerySavedBitmap
            if (b != null) {
                try {
                    uploadImageForQR(b)
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error starting QR upload: ${e.message}", e)
                }
            }
        }
        showQRCodeDialogInternal(false)
    }

    /**
     * After a successful print: if QR downloads are enabled, show the scan dialog.
     * When "QR below footer" is on, the photo was already uploaded right after capture — reuse that
     * URL/QR and skip a second upload and "Generating QR Code" when ready.
     */
    private fun afterPrintHandleQrFlow(notifyBluetoothPrintOk: Boolean) {
        val qrEnabled = try {
            getPrefs().getBoolean(PREF_QR_CODE_ENABLED, true)
        } catch (e: Exception) {
            Log.e("PhotoPreviewActivity", "Error reading QR preference: ${e.message}", e)
            true
        }
        if (!qrEnabled) {
            if (notifyBluetoothPrintOk) {
                Toast.makeText(this, "Print completed successfully!", Toast.LENGTH_SHORT).show()
            }
            navigateHomeAfterPrint()
            return
        }
        // Selphy parallel flow: QR upload started while the system print job was running.
        if (selphyQrUploadParallelWaitingForPrint && (qrCodeBitmap != null && downloadUrl != null)) {
            selphyQrUploadParallelWaitingForPrint = false
            shouldAutoShowQRAfterUpload = false
            pendingQRDialog = false
            showQRCodeDialogInternalNow(returnToHome = true)
            return
        }
        if (selphyQrUploadParallelWaitingForPrint) {
            // Upload still in flight — show QR when it finishes (and go home after).
            selphyQrUploadParallelWaitingForPrint = false
            shouldAutoShowQRAfterUpload = true
            shouldReturnHomeAfterQR = true
            showUploadProgressDialog(title = "Generating QR Code")
            return
        }
        if (qrCodeBelowFooter) {
            showQrDialogReusingCaptureUploadIfPossible()
            return
        }
        val bitmapToUpload = gallerySavedBitmap ?: if (isCanonSelphyPhotoMode()) finalCompositedBitmap else null
        if (bitmapToUpload != null && !isUploading) {
            shouldAutoShowQRAfterUpload = true
            showUploadProgressDialog()
            try {
                uploadImageForQR(bitmapToUpload)
            } catch (e: Exception) {
                Log.e("PhotoPreviewActivity", "Error uploading after print: ${e.message}", e)
                dismissUploadUiAndNavigateHomeAfterPrintIfNeeded()
            }
        } else {
            if (notifyBluetoothPrintOk) {
                Toast.makeText(this, "Print completed successfully!", Toast.LENGTH_SHORT).show()
            }
            navigateHomeAfterPrint()
        }
    }

    /**
     * Shows QR code dialog after successful print (for USB prints)
     */
    private fun showQRCodeDialog() {
        showQRCodeDialogInternal(false)
    }

    /**
     * Shows QR code dialog and returns to home when closed (for Bluetooth prints)
     */
    private fun showQRCodeDialogWithHomeReturn() {
        showQRCodeDialogInternal(true)
    }

    /**
     * Internal method to show QR code dialog
     */
    private fun showQRCodeDialogInternal(returnToHome: Boolean) {
        // If QR code is ready, show it immediately
        if (qrCodeBitmap != null && downloadUrl != null) {
            showQRCodeDialogInternalNow(returnToHome)
            return
        }

        // If upload is in progress or about to start (shouldAutoShowQRAfterUpload), wait for it to complete
        if (isUploading || shouldAutoShowQRAfterUpload) {
            pendingQRDialog = true
            pendingQRDialogReturnHome = returnToHome
            // Show a waiting dialog with progress bar
            showUploadProgressDialog()
            return
        }

        // Upload not started or failed, show error
        AlertDialog.Builder(this)
            .setTitle("Upload Failed")
            .setMessage("Photo upload was not completed. Please try again.")
            .setPositiveButton("OK", null)
            .show()
    }

    /**
     * Shows the upload progress dialog with animated jumping dots
     * Styled as a dimmed overlay with a happy face and no white modal background.
     */
    private fun showUploadProgressDialog(title: String = "Generating QR Code") {
        try {
            if (isFinishing || isDestroyed) return

            val density = resources.displayMetrics.density

            // Root overlay
            val overlay = android.widget.FrameLayout(this).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(android.graphics.Color.TRANSPARENT) // no bar behind dots
            }

            // Container for title + dots
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }

            val titleText = TextView(this).apply {
                text = title
                textSize = 16f
                setTextColor(android.graphics.Color.parseColor("#f8fafc"))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, (8 * density).toInt())
            }
            container.addView(titleText)
            uploadingDialogTitleText = titleText

            val progressText = TextView(this).apply {
                text = "..."
                textSize = 40f
                setTextColor(android.graphics.Color.parseColor("#f8fafc"))
                gravity = Gravity.CENTER
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
            container.addView(progressText)

            // Center container in overlay
            val containerParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            overlay.addView(container, containerParams)

            // Store reference for animation
            uploadProgressText = progressText

            uploadingDialog = AlertDialog.Builder(this)
                .setView(overlay)
                .setCancelable(false)
                .create()

            uploadingDialog?.setOnShowListener {
                uploadingDialog?.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            }

            uploadingDialog?.show()

            // Start animated dots
            startDotsAnimation()
        } catch (e: Exception) {
            Log.e("PhotoPreviewActivity", "Error showing upload progress dialog: ${e.message}", e)
        }
    }

    /**
     * Starts the animated jumping dots
     */
    private fun startDotsAnimation() {
        stopDotsAnimation() // Stop any existing animation

        dotsAnimationHandler = Handler(Looper.getMainLooper())
        var dotCount = 0

        dotsAnimationRunnable = object : Runnable {
            override fun run() {
                uploadProgressText?.let { textView ->
                    dotCount = (dotCount + 1) % 4
                    val dots = when (dotCount) {
                        0 -> "..."
                        1 -> "."
                        2 -> ".."
                        else -> "..."
                    }
                    textView.text = dots
                }
                dotsAnimationHandler?.postDelayed(this, 500) // Update every 500ms
            }
        }

        dotsAnimationHandler?.post(dotsAnimationRunnable!!)
    }

    /**
     * Stops the animated dots animation
     */
    private fun stopDotsAnimation() {
        dotsAnimationRunnable?.let { runnable ->
            dotsAnimationHandler?.removeCallbacks(runnable)
        }
        dotsAnimationHandler = null
        dotsAnimationRunnable = null
    }

    /**
     * Shows the preview loading dialog with animated jumping dots
     */
    private fun showPreviewLoadingDialog() {
        try {
            if (isFinishing || isDestroyed) return

            val density = resources.displayMetrics.density

            // Root overlay
            val overlay = android.widget.FrameLayout(this).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }

            // Container for title + dots
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }

            val titleText = TextView(this).apply {
                text = "Preparing Preview"
                textSize = 16f
                setTextColor(android.graphics.Color.parseColor("#f8fafc"))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, (8 * density).toInt())
            }
            container.addView(titleText)

            val progressText = TextView(this).apply {
                text = "..."
                textSize = 40f
                setTextColor(android.graphics.Color.parseColor("#f8fafc"))
                gravity = Gravity.CENTER
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
            container.addView(progressText)

            // Center container in overlay
            val containerParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            overlay.addView(container, containerParams)

            // Store reference for animation
            previewLoadingText = progressText

            previewLoadingDialog = AlertDialog.Builder(this)
                .setView(overlay)
                .setCancelable(false)
                .create()

            previewLoadingDialog?.setOnShowListener {
                previewLoadingDialog?.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            }

            previewLoadingDialog?.show()

            // Start animated dots
            startPreviewLoadingAnimation()
        } catch (e: Exception) {
            Log.e("PhotoPreviewActivity", "Error showing preview loading dialog: ${e.message}", e)
        }
    }

    /**
     * Starts the animated jumping dots for preview loading
     */
    private fun startPreviewLoadingAnimation() {
        stopPreviewLoadingAnimation() // Stop any existing animation

        previewLoadingHandler = Handler(Looper.getMainLooper())
        var dotCount = 0

        previewLoadingRunnable = object : Runnable {
            override fun run() {
                previewLoadingText?.let { textView ->
                    dotCount = (dotCount + 1) % 4
                    val dots = when (dotCount) {
                        0 -> "..."
                        1 -> "."
                        2 -> ".."
                        else -> "..."
                    }
                    textView.text = dots
                }
                previewLoadingHandler?.postDelayed(this, 500) // Update every 500ms
            }
        }

        previewLoadingHandler?.post(previewLoadingRunnable!!)
    }

    /**
     * Stops the animated dots animation for preview loading
     */
    private fun stopPreviewLoadingAnimation() {
        previewLoadingRunnable?.let { runnable ->
            previewLoadingHandler?.removeCallbacks(runnable)
        }
        previewLoadingHandler = null
        previewLoadingRunnable = null
    }

    /**
     * Actually displays the QR code dialog
     */
    private fun showQRCodeDialogInternalNow(returnToHome: Boolean) {
        if (qrCodeBitmap == null || downloadUrl == null) {
            Log.w("PhotoPreviewActivity", "Cannot show QR dialog: QR code or URL is null")
            return // Should not happen, but safety check
        }

        try {
            if (isFinishing || isDestroyed) {
                Log.w("PhotoPreviewActivity", "Cannot show QR dialog: activity is finishing or destroyed")
                return
            }
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(
                    (32 * resources.displayMetrics.density).toInt(),
                    (24 * resources.displayMetrics.density).toInt(),
                    (32 * resources.displayMetrics.density).toInt(),
                    (16 * resources.displayMetrics.density).toInt()
                )
            }

            // QR Code Image
            val qrImageView = ImageView(this).apply {
                setImageBitmap(qrCodeBitmap)
                layoutParams = LinearLayout.LayoutParams(
                    (400 * resources.displayMetrics.density).toInt(),
                    (400 * resources.displayMetrics.density).toInt()
                )
            }
            container.addView(qrImageView)

            // Instructions text
            val instructionText = TextView(this).apply {
                text = "Scan to download your photos.\nIf they're not ready yet, the page will update once the upload finishes."
                textSize = 16f
                gravity = Gravity.CENTER
                setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, 0)
            }
            container.addView(instructionText)

            // Keep idle paused while the guest scans — same hold as printing.
            holdPrintIdle()
            dismissPrintingProgressOverlay(animated = true)
            var leftForHome = false
            fun leaveToThankYou() {
                if (leftForHome) return
                leftForHome = true
                navigateHomeAfterPrint()
            }
            AlertDialog.Builder(this)
                .setTitle("")
                .setView(container)
                .setPositiveButton("Close") { _, _ -> leaveToThankYou() }
                .setOnDismissListener { leaveToThankYou() }
                .show()
        } catch (e: Exception) {
            Log.e("PhotoPreviewActivity", "Error showing QR dialog", e)
            releasePrintIdle()
            Toast.makeText(this, "Error displaying QR code", Toast.LENGTH_SHORT).show()
        }
    }
    private fun refreshFooterPreviewUI() {
        val baseSp = 18f
        val scaledSp = baseSp * (footerFontSize / 0.035f)
        val leftView = uiBottomLeftTextView
        val rightView = uiBottomRightTextView
        leftView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp)
        rightView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, scaledSp)

        // Date visibility
        rightView?.text = if (showDateInFooter) printDateText else ""
        rightView?.visibility = if (showDateInFooter) View.VISIBLE else View.GONE

        // Keep live UI fixed: text left, date right
        leftView?.text = footerLeftTextPrint
        leftView?.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        leftView?.let {
            val lp = it.layoutParams
            lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            it.layoutParams = lp
        }
    }


    private fun selectTransportDialog() {
        val ctx = this
        val current = getPrefs().getString(PREF_PRINT_TRANSPORT, "usb") ?: "usb"
        val transports = arrayOf("Bluetooth", "USB")
        val checked = if (current == "usb") 1 else 0
        AlertDialog.Builder(ctx)
            .setTitle("Select transport")
            .setSingleChoiceItems(transports, checked) { d, which ->
                val choice = if (which == 1) "usb" else "bluetooth"
                getPrefs().edit().putString(PREF_PRINT_TRANSPORT, choice).apply()
                Toast.makeText(ctx, "Transport: ${transports[which]}", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptSelectUsbPrinter() {
        try {
            val usbManager = getSystemService(android.content.Context.USB_SERVICE) as android.hardware.usb.UsbManager
            val devices = usbManager.deviceList.values.toList()
            if (devices.isEmpty()) {
                Toast.makeText(this, "No USB devices detected", Toast.LENGTH_SHORT).show()
                return
            }
            val labels = devices.map { d ->
                val name = d.deviceName ?: "USB"
                val vid = String.format("%04X", d.vendorId)
                val pid = String.format("%04X", d.productId)
                "$name (VID:PID $vid:$pid)"
            }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Select USB printer")
                .setItems(labels) { d, which ->
                    val sel = devices[which]
                    getPrefs().edit()
                        .putString(PREF_PRINT_TRANSPORT, "usb")
                        .putString(PREF_USB_DEVICE, BoothPrinters.usbKey(sel))
                        .apply()
                    Toast.makeText(this, "Selected USB: ${labels[which]}", Toast.LENGTH_SHORT).show()
                    d.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "USB select error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun printViaUsb(sourcePhoto: Bitmap, copies: Int, doCutAfter: Boolean, useGrayscaleDither: Boolean = true): Boolean {
        try {
            val usbManager = getSystemService(android.content.Context.USB_SERVICE) as android.hardware.usb.UsbManager
            val target = BoothPrinters.resolveUsbPrinter(this) ?: run {
                runOnUiThread { Toast.makeText(this, "No USB printer found. Hold PRINT to select one.", Toast.LENGTH_LONG).show() }
                return false
            }

            if (!BoothPrinters.ensureUsbPermission(this, target)) {
                runOnUiThread { Toast.makeText(this, "Allow USB printer access, then print again.", Toast.LENGTH_LONG).show() }
                return false
            }

            val connection = usbManager.openDevice(target) ?: run {
                runOnUiThread { Toast.makeText(this, "Failed to open USB device", Toast.LENGTH_LONG).show() }
                return false
            }

            val intf = (0 until target.interfaceCount).map { target.getInterface(it) }
                .firstOrNull { it.endpointCount > 0 } ?: run {
                runOnUiThread { Toast.makeText(this, "No USB interface with endpoints", Toast.LENGTH_LONG).show() }
                connection.close(); return false
            }
            if (!connection.claimInterface(intf, true)) {
                runOnUiThread { Toast.makeText(this, "Cannot claim USB interface", Toast.LENGTH_LONG).show() }
                connection.close(); return false
            }
            val outEp = (0 until intf.endpointCount)
                .map { intf.getEndpoint(it) }
                .firstOrNull { it.type == android.hardware.usb.UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == android.hardware.usb.UsbConstants.USB_DIR_OUT }
                ?: run {
                    runOnUiThread { Toast.makeText(this, "No USB bulk OUT endpoint", Toast.LENGTH_LONG).show() }
                    connection.releaseInterface(intf); connection.close(); return false
                }

            // Build ESC/POS bytes using existing conversion
            val deviceWidth = 576 // common for 80mm @ 203dpi
            val targetWidth = deviceWidth
            val targetHeight = (sourcePhoto.height * targetWidth / sourcePhoto.width.toFloat()).toInt()
            val scaledPhoto = Bitmap.createScaledBitmap(sourcePhoto, targetWidth, targetHeight, true)
            val adjustedPhoto = if (brightnessOffsetPercent != 0) {
                this@PhotoPreviewActivity.applyBrightnessOffset(scaledPhoto, brightnessOffsetPercent)
            } else scaledPhoto
            val mono = toThermalMonochromeEnhanced(
                adjustedPhoto,
                gamma = if (autoExposureEnabled) estimateGammaForAutoExposure(adjustedPhoto) else gammaValue,
                contrast = if (autoExposureEnabled) 1.2f else contrastValue,
                sharpenAmount = if (autoExposureEnabled) 0.3f else sharpeningValue,
                useOtsu = false,
                dithering = getDitheringType() != "None",
                shadowLift = 0.0f,
                localThresholdTile = 1,
                localK = 0.0f,
                errorDiffusionType = getDitheringType().lowercase().replace("-", "_")
            )

            fun bulkWrite(bytes: ByteArray) {
                var offset = 0
                while (offset < bytes.size) {
                    val len = kotlin.math.min(4096, bytes.size - offset)
                    val written = connection.bulkTransfer(outEp, bytes, offset, len, 3000)
                    if (written <= 0) throw RuntimeException("USB write failed")
                    offset += written
                }
            }

            fun packRasterBytes(bmp: Bitmap): ByteArray {
                val widthBytes = (bmp.width + 7) / 8
                val xL = (widthBytes and 0xFF).toByte()
                val xH = ((widthBytes shr 8) and 0xFF).toByte()
                val yL = (bmp.height and 0xFF).toByte()
                val yH = ((bmp.height shr 8) and 0xFF).toByte()
                val data = ByteArray(widthBytes * bmp.height)
                var di = 0
                val row = IntArray(bmp.width)
                for (y in 0 until bmp.height) {
                    bmp.getPixels(row, 0, bmp.width, 0, y, bmp.width, 1)
                    var bit = 7
                    var b = 0
                    for (x in 0 until bmp.width) {
                        val px = row[x]
                        val isBlack = ((px ushr 24) != 0) && (px and 0x00FFFFFF) == 0 // pure black from mono
                        if (isBlack) b = b or (1 shl bit)
                        bit--
                        if (bit < 0) {
                            data[di++] = b.toByte()
                            bit = 7
                            b = 0
                        }
                    }
                    if (bit != 7) {
                        data[di++] = b.toByte()
                    }
                }
                val header = byteArrayOf(0x1D, 0x76, 0x30, 0x00, xL, xH, yL, yH)
                val out = ByteArray(header.size + di)
                System.arraycopy(header, 0, out, 0, header.size)
                System.arraycopy(data, 0, out, header.size, di)
                return out
            }

            repeat(copies) {
                // Reset and left align
                bulkWrite(byteArrayOf(0x1B, 0x40))
                bulkWrite(byteArrayOf(0x1B, 0x61, 0x00))
                // Send in slices to avoid large buffers
                var y = 0
                val sliceH = 192
                while (y < mono.height) {
                    val h = kotlin.math.min(sliceH, mono.height - y)
                    val slice = Bitmap.createBitmap(mono, 0, y, mono.width, h)
                    val bytes = packRasterBytes(slice)
                    bulkWrite(bytes)
                    slice.recycle()
                    y += h
                }
                if (doCutAfter) {
                    bulkWrite(byteArrayOf(0x1D, 0x56, 0x00))
                }
            }

            connection.releaseInterface(intf)
            connection.close()

            // Return true to indicate successful print
            // Don't finish activity here - let the caller handle QR code and activity lifecycle
            return true
        } catch (e: Exception) {
            e.printStackTrace()
            runOnUiThread { Toast.makeText(this, "USB print error: ${e.message}", Toast.LENGTH_LONG).show() }
            return false
        }
    }

    private fun Boolean.thenFlag(): Int {
        return if (this) android.app.PendingIntent.FLAG_MUTABLE else 0
    }

    private fun showPrintPreviewDialog() {
        try {
            // Ensure we have the latest composition
            composeFinalFrameAfterEdit()
            val bmp = finalCompositedBitmap
            if (bmp == null) {
                Toast.makeText(this, "No composed image yet. Take/compose again.", Toast.LENGTH_SHORT).show()
                return
            }

            // Calculate paper length before cut
            val layoutModeForCompose = (intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single").let { if (it == "duo") "trio" else it }
            val contentHeightMm = if (layoutModeForCompose == "4x2" || layoutModeForCompose == "trio") 170f else 110f
            val logoTopMargin = 0f // No top margin - utilize space effectively
            val logoGapBelow = 5f // 5mm gap below logo
            val tailMm = 20f // 20mm tail
            val logoHeightMm = if (getHeaderBitmap() != null) headerHeightMm else 0f
            // Calculate footer height in mm if footer type is image
            val footerHeightMm = if (footerType == "image") {
                val footerBitmap = getFooterBitmap()
                if (footerBitmap != null) {
                    val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                    // Use same width as main image (80mm for most layouts)
                    val footerWidthMm = 80f
                    footerWidthMm / footerAspectRatio
                } else {
                    0f
                }
            } else {
                0f // Text footer doesn't add extra height
            }
            val footerGapMm = if (footerType == "image") 1f else 0f // 1mm gap for image footer
            val totalPaperLengthMm = logoTopMargin + logoHeightMm + logoGapBelow + contentHeightMm + footerGapMm + footerHeightMm + tailMm

            // Create a dialog to show the print preview with guides
            val dialog = AlertDialog.Builder(this@PhotoPreviewActivity)
                .setTitle("Print Preview (80mm thermal paper)")
                .setMessage("Paper length before cut: ${String.format("%.1f", totalPaperLengthMm)}mm\nThis is exactly what will be printed")
                .setView(createPrintPreviewView(bmp))
                .setPositiveButton("Close", null)
                .create()

            dialog.show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Error showing preview: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun createPrintPreviewView(bitmap: Bitmap): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }

        // Add title
        val titleView = TextView(this).apply {
            text = "Print Preview (80mm thermal paper)"
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(android.graphics.Color.BLACK)
            gravity = Gravity.CENTER
        }
        layout.addView(titleView)

        // Add spacing
        val spacing = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 32)
        }
        layout.addView(spacing)

        // Create preview with borders and guides
        val previewView = createPreviewWithGuides(bitmap)
        layout.addView(previewView)

        // Add cut guide info
        val cutInfo = TextView(this).apply {
            text = "Cut line will be at the bottom of the preview"
            textSize = 12f
            setTextColor(android.graphics.Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 0)
        }
        layout.addView(cutInfo)

        return layout
    }

    private fun createPreviewWithGuides(bitmap: Bitmap): View {
        return object : View(this) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)

                val width = width
                val height = height

                // Calculate preview dimensions (maintain aspect ratio)
                val bitmapAspect = bitmap.width.toFloat() / bitmap.height.toFloat()
                val viewAspect = width.toFloat() / height.toFloat()

                val previewWidth: Int
                val previewHeight: Int
                val offsetX: Int
                val offsetY: Int

                if (bitmapAspect > viewAspect) {
                    // Bitmap is wider, fit to width
                    previewWidth = width - 64 // 32px margin on each side
                    previewHeight = (previewWidth / bitmapAspect).toInt()
                    offsetX = 32
                    offsetY = (height - previewHeight) / 2
                } else {
                    // Bitmap is taller, fit to height
                    previewHeight = height - 64 // 32px margin on each side
                    previewWidth = (previewHeight * bitmapAspect).toInt()
                    offsetX = (width - previewWidth) / 2
                    offsetY = 32
                }

                // Draw background
                canvas.drawColor(android.graphics.Color.WHITE)

                // Draw paper outline (80mm width guide)
                val paperPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.LTGRAY
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = 2f
                }
                canvas.drawRect(
                    offsetX.toFloat(),
                    offsetY.toFloat(),
                    (offsetX + previewWidth).toFloat(),
                    (offsetY + previewHeight).toFloat(),
                    paperPaint
                )

                // Draw the actual bitmap
                val srcRect = android.graphics.Rect(0, 0, bitmap.width, bitmap.height)
                val dstRect = android.graphics.Rect(offsetX, offsetY, offsetX + previewWidth, offsetY + previewHeight)
                canvas.drawBitmap(bitmap, srcRect, dstRect, null)

                // Draw cut line at bottom
                val cutPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.RED
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = 3f
                    pathEffect = android.graphics.DashPathEffect(floatArrayOf(10f, 5f), 0f)
                }
                canvas.drawLine(
                    offsetX.toFloat(),
                    (offsetY + previewHeight).toFloat(),
                    (offsetX + previewWidth).toFloat(),
                    (offsetY + previewHeight).toFloat(),
                    cutPaint
                )

                // Add cut line label
                val textPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.RED
                    textSize = 24f
                    isAntiAlias = true
                }
                canvas.drawText(
                    "CUT HERE",
                    (offsetX + previewWidth / 2 - 60).toFloat(),
                    (offsetY + previewHeight + 30).toFloat(),
                    textPaint
                )
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = MeasureSpec.getSize(widthMeasureSpec)
                val height = (width * 1.4f).toInt() // Approximate thermal paper aspect ratio
                setMeasuredDimension(width, height)
            }
        }
    }
    // Temporary print tuning state
    private var brightnessOffsetPercent: Int = 0      // 0..60 max
    private var autoExposureEnabled: Boolean = false
    private var contrastValue: Float = 1.0f
    private var gammaValue: Float = 1.0f
    private var sharpeningValue: Float = 0.0f
    private fun mmToPxLocal(mm: Float, dpi: Int): Int = BitmapUtils.mmToPx(mm, dpi)

    /** 25dp gap between main image grid and footer on print / digital copy outputs. */
    private fun footerImageGridGapPx(): Int =
        (25f * resources.displayMetrics.density).toInt()

    private fun toFastBlackWhite(source: Bitmap, exposure: Float = 1.0f): Bitmap = BitmapUtils.toFastBlackWhite(source, exposure)

    private fun cropCenterToAspect(src: Bitmap, targetAspect: Float): Bitmap = BitmapUtils.cropCenterToAspect(src, targetAspect)

    private fun decodeBitmapWithExifOrientation(path: String, mirrorHorizontally: Boolean = true): Bitmap? {
        // While a loop frame is being composed (see composeReceiptLoopFrame) the photo is swapped for a
        // clip frame. Thread-local, so previews on other threads are never affected.
        loopFrameOverrides.get()?.get(path)?.let { frame ->
            return if (mirrorHorizontally || mirrorImage) {
                Bitmap.createBitmap(
                    frame, 0, 0, frame.width, frame.height,
                    Matrix().apply { preScale(-1f, 1f) }, true,
                )
            } else {
                frame
            }
        }
        return BitmapUtils.decodeBitmapWithExifOrientation(path, mirrorHorizontally, mirrorImage)
    }
    // Save a bitmap into app-specific external storage: Android/data/com.../files/Photobooth
    private fun saveBitmapToAppExternal(bitmap: Bitmap, quality: Int = 95): java.io.File? =
        GallerySaver.saveBitmapToAppExternal(this, bitmap, quality)

    // Save a bitmap directly to the user's Gallery under Pictures/Photobooth App
    private fun saveBitmapToGallery(bitmap: Bitmap, quality: Int = 95): Boolean =
        GallerySaver.saveBitmapToGallery(this, bitmap, quality)
    private fun enterFullscreen() {
        try {
            supportActionBar?.hide()
        } catch (_: Throwable) { }
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = window.insetsController
            if (controller != null) {
                controller.hide(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                            View.SYSTEM_UI_FLAG_FULLSCREEN or
                            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    )
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
    }

    /** Left/right pixel bounds for footer text — must match image placement in [createPreviewComposition]. */
    private fun previewFooterContentBounds(
        layoutMode: String,
        frameWidth: Int,
        availableHeight: Int,
        targetDpi: Int
    ): Pair<Int, Int> {
        val imageMarginPx = (4f * resources.displayMetrics.density).toInt()
        return when (layoutMode) {
            "single" -> {
                val photoAspectW = 8f
                val photoAspectH = 11f
                val maxPhotoWidth = (frameWidth - mmToPxLocal(9f, targetDpi)) * 1.0f
                val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                val widthFromHeight = (fixedReferenceHeight * (photoAspectW / photoAspectH)).toInt()
                val photoWidth = kotlin.math.min(maxPhotoWidth.toInt(), widthFromHeight)
                val leftMarginPx = mmToPxLocal(5f, targetDpi)
                val rightMarginPx = mmToPxLocal(6f, targetDpi)
                val availableWidth = frameWidth - leftMarginPx - rightMarginPx
                val left = leftMarginPx + (availableWidth - photoWidth) / 2 + imageMarginPx
                left to (left + photoWidth)
            }
            "4x2" -> {
                val gutter = mmToPxLocal(2f, targetDpi)
                val evenMargin = mmToPxLocal(2f, targetDpi)
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftPad - rightPad
                val availableHeightWithMargins = availableHeight - (evenMargin * 2)
                val cellWidthFromW = (availableWidth - gutter) / 2
                val cellHeightFromH = ((availableHeightWithMargins - gutter * 3) / 4f).toInt()
                val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
                val gridLeft = leftPad + (availableWidth - (cellWidth * 2 + gutter)) / 2
                gridLeft to (gridLeft + cellWidth * 2 + gutter)
            }
            "trio" -> {
                val cellWidth = mmToPxLocal(80f, targetDpi)
                val leftMarginPx = mmToPxLocal(2f, targetDpi)
                val rightMarginPx = mmToPxLocal(4f, targetDpi)
                val availableWidth = frameWidth - leftMarginPx - rightMarginPx
                val left = leftMarginPx + (availableWidth - cellWidth) / 2 + imageMarginPx
                left to (left + cellWidth)
            }
            else -> {
                val gutter = mmToPxLocal(2f, targetDpi)
                val leftPad = mmToPxLocal(5f, targetDpi)
                val rightPad = mmToPxLocal(5f, targetDpi)
                val availableWidth = frameWidth - leftPad - rightPad
                val fixedReferenceHeight = mmToPxLocal(110f, targetDpi)
                val availableHeightWithMargins = fixedReferenceHeight - gutter
                val cellWidthFromW = (availableWidth - gutter) / 2
                val cellHeightFromH = (availableHeightWithMargins - gutter) / 2
                val cellWidthFromH = (cellHeightFromH * 8 / 11)
                val cellWidth = min(cellWidthFromW, cellWidthFromH)
                val gridLeft = leftPad + (availableWidth - (cellWidth * 2 + gutter)) / 2
                gridLeft to (gridLeft + cellWidth * 2 + gutter)
            }
        }
    }

    private fun footerTextLeftX(contentLeft: Int, paint: Paint, text: String): Float {
        if (text.isEmpty()) return contentLeft.toFloat()
        val bounds = Rect()
        paint.getTextBounds(text, 0, text.length, bounds)
        return contentLeft.toFloat() - bounds.left.toFloat()
    }

    // --- Print tuning helpers ---
    private fun applyBrightnessOffset(src: Bitmap, percent: Int): Bitmap = BitmapUtils.applyBrightnessOffset(src, percent)
    private fun estimateGammaForAutoExposure(src: Bitmap): Float = BitmapUtils.estimateGammaForAutoExposure(src)
    companion object {
        private const val REQ_BT_CONNECT = 2001
        private const val REQ_BT_ENABLE = 2002
        private const val REQ_BT_SETTINGS = 2003
        private const val PREF_PRINTER_MAC = "pref_printer_mac"
        private const val PREF_PRINT_BRIGHTNESS = "pref_print_brightness"
        private const val PREF_PRINT_AUTO_EXPOSURE = "pref_print_auto_exposure"
        private const val PREF_FOOTER_TEXT = "pref_footer_text"
        private const val PREF_FOOTER_FONT = "pref_footer_font"
        private const val PREF_FOOTER_FONT_FAMILY = "pref_footer_font_family"
        private const val PREF_FOOTER_COLOR = "pref_footer_color"
        private const val PREF_SHOW_DATE = "pref_show_date"
        private const val PREF_FOOTER_ALIGN = "pref_footer_align"
        private const val PREF_COPIES_ENABLED = "pref_copies_enabled"
        private const val PREF_MAX_COPIES = "pref_max_copies"
        private const val PREFS_QUADRANT_POSITIONS = "QuadrantPositionsPrefs"
        private const val KEY_QUADRANT_POSITION_PREFIX = "quadrant_position_"
    }

    /** Font entry: (displayName, storageKey). StorageKey: "default"|"sans"|"serif"|"mono"|"file:/path"|"system:/path" */
    private fun getAvailableFonts(): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        list.add("Default" to "default")
        list.add("Sans-serif" to "sans")
        list.add("Serif" to "serif")
        list.add("Monospace" to "mono")
        // Add custom font if one is saved
        if (footerFontFamily.startsWith("file:")) {
            val f = java.io.File(footerFontFamily.removePrefix("file:"))
            if (f.exists()) list.add("Custom: ${f.name}" to footerFontFamily)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                @Suppress("NewApi")
                val fonts = android.graphics.fonts.SystemFonts.getAvailableFonts()
                fonts?.forEach { font ->
                    try {
                        @Suppress("NewApi")
                        val file = font.file
                        if (file != null && file.exists()) {
                            val name = file.nameWithoutExtension
                            list.add(name to "system:${file.absolutePath}")
                        }
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        } else {
            try {
                val fontsDir = java.io.File("/system/fonts")
                if (fontsDir.isDirectory) {
                    fontsDir.listFiles()?.filter { it.name.endsWith(".ttf") || it.name.endsWith(".otf") }
                        ?.sortedBy { it.name.lowercase() }
                        ?.forEach { list.add(it.nameWithoutExtension to "system:${it.absolutePath}") }
                }
            } catch (_: Exception) {}
        }
        return list
    }

    private fun getFooterTypeface(): android.graphics.Typeface {
        return when {
            footerFontFamily.startsWith("file:") -> try {
                android.graphics.Typeface.createFromFile(footerFontFamily.removePrefix("file:"))
            } catch (_: Exception) { android.graphics.Typeface.DEFAULT }
            footerFontFamily.startsWith("system:") -> try {
                android.graphics.Typeface.createFromFile(footerFontFamily.removePrefix("system:"))
            } catch (_: Exception) { android.graphics.Typeface.DEFAULT }
            footerFontFamily == "sans" -> android.graphics.Typeface.SANS_SERIF
            footerFontFamily == "serif" -> android.graphics.Typeface.SERIF
            footerFontFamily == "mono" -> android.graphics.Typeface.MONOSPACE
            else -> android.graphics.Typeface.DEFAULT
        }
    }

    private fun getFooterFontDisplayName(): String =
        when {
            footerFontFamily.startsWith("file:") -> "Custom: ${java.io.File(footerFontFamily.removePrefix("file:")).name}"
            else -> getAvailableFonts().find { it.second == footerFontFamily }?.first ?: footerFontFamily
        }

    private fun getFooterTextColorInt(): Int = try {
        val hex = footerTextColor.trim()
        android.graphics.Color.parseColor(if (hex.startsWith("#")) hex else "#$hex")
    } catch (_: Exception) {
        android.graphics.Color.BLACK
    }

    private fun hasBtConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
    }
    private fun hasBtScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else true
    }
    private fun ensureBluetoothReady(): Boolean {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) {
            runOnUiThread { android.widget.Toast.makeText(this, "Bluetooth not available", android.widget.Toast.LENGTH_SHORT).show() }
            return false
        }
        if (!adapter.isEnabled) {
            runOnUiThread { android.widget.Toast.makeText(this, "Enabling Bluetooth...", android.widget.Toast.LENGTH_SHORT).show() }
            adapter.enable()
            // Give it a moment
        }
        if (!hasBtConnectPermission()) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT_CONNECT)
            runOnUiThread { android.widget.Toast.makeText(this, "Grant Bluetooth permission to print", android.widget.Toast.LENGTH_SHORT).show() }
            return false
        }
        if (!hasBtScanPermission()) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.BLUETOOTH_SCAN), REQ_BT_CONNECT)
            return false
        }
        return true
    }
    private fun getPrefs(): SharedPreferences = getSharedPreferences("printer_prefs", MODE_PRIVATE)
    private fun getSavedPrinterMac(): String? = getPrefs().getString(PREF_PRINTER_MAC, null)

    // Helper function to apply quadrant position offset
    private fun applyQuadrantOffset(layoutMode: String, quadrantIndex: Int, originalRect: Rect): Rect {
        val quadrantPositionsPrefs = getSharedPreferences(PREFS_QUADRANT_POSITIONS, MODE_PRIVATE)

        // Get layout combination from SharedPreferences (same as PhotoModeSelectionActivity)
        val layoutCombinationPrefs = getSharedPreferences("BackgroundPrefs", MODE_PRIVATE)
        val layoutCombination = layoutCombinationPrefs.getString("layout_combination", "all") ?: "all"

        // Normalize layout mode to match storage keys (classic4 -> 2x2)
        val normalizedLayoutMode = if (layoutMode == "classic4") "2x2" else layoutMode

        // Include layout combination in position key
        val positionKey = "${KEY_QUADRANT_POSITION_PREFIX}${layoutCombination}_${normalizedLayoutMode}_${quadrantIndex + 1}"
        val offsetXPercent = quadrantPositionsPrefs.getFloat("${positionKey}_x", 0f)
        val offsetYPercent = quadrantPositionsPrefs.getFloat("${positionKey}_y", 0f)

        // Convert percentage offset to canvas pixels
        val canvasOffsetX = offsetXPercent * originalRect.width()
        val canvasOffsetY = offsetYPercent * originalRect.height()

        return Rect(
            originalRect.left + canvasOffsetX.toInt(),
            originalRect.top + canvasOffsetY.toInt(),
            originalRect.right + canvasOffsetX.toInt(),
            originalRect.bottom + canvasOffsetY.toInt()
        )
    }
    private fun savePrinterMac(mac: String) { getPrefs().edit().putString(PREF_PRINTER_MAC, mac).apply() }
    private fun clearSavedPrinterMac() { getPrefs().edit().remove(PREF_PRINTER_MAC).apply() }

    // Analytics — delegated to AnalyticsManager
    private fun getCurrentDate(): String = analyticsManager.getCurrentDate()
    private fun resolveLayoutMode(): String = AnalyticsManager.normalizeLayoutMode(
        intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
    )
    private fun recordPhotoPrint(count: Int, source: AnalyticsManager.PrintSource = AnalyticsManager.PrintSource.SESSION) =
        analyticsManager.recordPhotoPrint(count, resolveLayoutMode(), source)
    private fun resetCurrentCounter() = analyticsManager.resetTodayPhotoCopies()

    private fun showPrintCopiesDialog() {
        val currentDate = getCurrentDate()
        val previousDate = analyticsManager.getPreviousDayDate()
        val todayCount = analyticsManager.getPhotoCopies(currentDate)
        val previousCount = analyticsManager.getPreviousDayPhotoCopies()
        val weekCount = analyticsManager.getWeekPhotoCopies()
        val monthCount = analyticsManager.getMonthPhotoCopies()
        val allDates = analyticsManager.getAllTrackedDates()

        val density = resources.displayMetrics.density
        val scrollView = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (16 * density).toInt(),
                (16 * density).toInt(),
                (16 * density).toInt(),
                (16 * density).toInt()
            )
        }

        fun addSummaryRow(label: String, value: String, bold: Boolean = false) {
            val row = TextView(this).apply {
                text = "$label: $value"
                textSize = if (bold) 18f else 16f
                if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
            }
            container.addView(row)
        }

        addSummaryRow("Today ($currentDate)", "$todayCount copies", bold = true)
        addSummaryRow("Previous day ($previousDate)", "$previousCount copies")
        addSummaryRow("This week (7 days)", "$weekCount copies")
        addSummaryRow("This month", "$monthCount copies")

        val divider = TextView(this).apply {
            setBackgroundColor(0xFFE0E0E0.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (1 * density).toInt()
            ).apply {
                topMargin = (12 * density).toInt()
                bottomMargin = (12 * density).toInt()
            }
        }
        container.addView(divider)

        if (allDates.isNotEmpty()) {
            val historyLabel = TextView(this).apply {
                text = "Daily history"
                textSize = 16f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, (8 * density).toInt())
            }
            container.addView(historyLabel)

            allDates.forEach { date ->
                val count = analyticsManager.getPhotoCopies(date)
                if (count > 0 || date == currentDate) {
                    val historyItem = TextView(this).apply {
                        text = "$date: $count copies"
                        textSize = 14f
                        setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
                    }
                    container.addView(historyItem)
                }
            }
        } else {
            val emptyText = TextView(this).apply {
                text = "No print history yet."
                textSize = 14f
            }
            container.addView(emptyText)
        }

        scrollView.addView(container)

        AlertDialog.Builder(this)
            .setTitle("Print Copies")
            .setView(scrollView)
            .setPositiveButton("Reset Today") { _, _ ->
                resetCurrentCounter()
                Toast.makeText(this, "Today's prints cleared", Toast.LENGTH_SHORT).show()
                showPrintCopiesDialog()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private var headerWidthMm: Float = 8.2f // Default header width in mm
    private var headerHeightMm: Float = 8.2f // Default header height in mm

    private fun hasBundledFooterDrawable(): Boolean {
        val resId = resources.getIdentifier("bg_footer", "drawable", packageName)
        return resId != 0
    }

    private fun getBundledFooterBitmap(): Bitmap? {
        val resId = resources.getIdentifier("bg_footer", "drawable", packageName)
        if (resId == 0) return null
        return try {
            BitmapFactory.decodeResource(resources, resId)
        } catch (_: Exception) {
            null
        }
    }

    private fun loadPrintTuning() {
        val p = getPrefs()
        brightnessOffsetPercent = p.getInt(PREF_PRINT_BRIGHTNESS, 0)
        autoExposureEnabled = p.getBoolean(PREF_PRINT_AUTO_EXPOSURE, false)
        contrastValue = p.getFloat("pref_contrast", 1.0f)
        gammaValue = p.getFloat("pref_gamma", 1.0f)
        sharpeningValue = p.getFloat("pref_sharpening", 0.0f)
        val enabled = p.getBoolean(PREF_FOOTER_TEXT_ENABLED, true)
        val savedText = p.getString(PREF_FOOTER_TEXT, footerLeftTextPrint) ?: footerLeftTextPrint
        footerLeftTextPrint = if (enabled) savedText else ""
        footerFontSize = p.getFloat(PREF_FOOTER_FONT, footerFontSize)
        footerFontFamily = p.getString(PREF_FOOTER_FONT_FAMILY, footerFontFamily) ?: footerFontFamily
        footerTextColor = p.getString(PREF_FOOTER_COLOR, footerTextColor) ?: footerTextColor
        showDateInFooter = p.getBoolean(PREF_SHOW_DATE, true)
        footerAlign = p.getString(PREF_FOOTER_ALIGN, footerAlign) ?: footerAlign
        copiesEnabled = p.getBoolean(PREF_COPIES_ENABLED, true)
        maxCopies = p.getInt(PREF_MAX_COPIES, 10).coerceIn(1, 100)
        // Ensure copiesCount doesn't exceed maxCopies
        copiesCount = copiesCount.coerceAtMost(maxCopies)
        // Load header size
        headerWidthMm = p.getFloat(PREF_HEADER_WIDTH_MM, 8.2f).coerceIn(1f, 80f)
        headerHeightMm = p.getFloat(PREF_HEADER_HEIGHT_MM, 8.2f).coerceIn(1f, 50f)
        // Load footer settings
        val defaultFooterType = if (hasBundledFooterDrawable()) "image" else "text"
        footerType = p.getString(PREF_FOOTER_TYPE, defaultFooterType) ?: defaultFooterType
        footerWidthMm = p.getFloat(PREF_FOOTER_WIDTH_MM, 8.2f).coerceIn(1f, 80f)
        footerHeightMm = p.getFloat(PREF_FOOTER_HEIGHT_MM, 8.2f)
        qrCodeBelowFooter = p.getBoolean(PREF_QR_CODE_BELOW_FOOTER, false)
        // If no custom image and no bundled footer exists, stay on text footer.
        if (footerType == "image" && getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null).isNullOrBlank() && !hasBundledFooterDrawable()) {
            footerType = "text"
        }
    }

    private fun establishPrinterConnection(macAddress: String?): com.dantsu.escposprinter.connection.bluetooth.BluetoothConnection? {
        val maxRetries = 3
        var lastException: Exception? = null

        for (attempt in 1..maxRetries) {
            try {
                Log.d("PRINT", "Attempting printer connection (attempt $attempt/$maxRetries)")

                // Create connection based on MAC address or use first paired printer
                val connection = if (!macAddress.isNullOrBlank()) {
                    val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
                    if (adapter == null) {
                        Log.e("PRINT", "Bluetooth adapter not available")
                        return null
                    }

                    val device = adapter.getRemoteDevice(macAddress)
                    if (device.bondState != android.bluetooth.BluetoothDevice.BOND_BONDED) {
                        Log.e("PRINT", "Device $macAddress is not paired")
                        runOnUiThread {
                            android.widget.Toast.makeText(this, "Printer $macAddress is not paired. Please pair it first.", android.widget.Toast.LENGTH_LONG).show()
                        }
                        return null
                    }

                    com.dantsu.escposprinter.connection.bluetooth.BluetoothConnection(device)
                } else {
                    com.dantsu.escposprinter.connection.bluetooth.BluetoothPrintersConnections.selectFirstPaired()
                }

                if (connection == null) {
                    Log.e("PRINT", "No printer connection available")
                    if (attempt == maxRetries) {
                        runOnUiThread {
                            android.widget.Toast.makeText(this, "No paired thermal printer found", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                    continue
                }

                // Attempt to connect with timeout
                Log.d("PRINT", "Connecting to printer...")
                connection.connect()

                // Test the connection by sending a simple command
                try {
                    connection.write(byteArrayOf(0x1B, 0x40)) // ESC @ (Initialize printer)
                    Log.d("PRINT", "Printer connection successful")
                    return connection
                } catch (e: Exception) {
                    Log.e("PRINT", "Printer connection test failed: ${e.message}")
                    connection.disconnect()
                    lastException = e
                    if (attempt == maxRetries) {
                        runOnUiThread {
                            android.widget.Toast.makeText(this, "Printer connection test failed. Please check if printer is powered on and ready.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }

            } catch (e: Exception) {
                Log.e("PRINT", "Connection attempt $attempt failed: ${e.message}")
                lastException = e

                if (attempt != maxRetries) {
                    // Wait before retry
                    try {
                        Thread.sleep(1000L * attempt) // Progressive delay: 1s, 2s, 3s
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }

        Log.e("PRINT", "All connection attempts failed. Last error: ${lastException?.message}")
        return null
    }

    private fun printWithConnection(
        connection: com.dantsu.escposprinter.connection.bluetooth.BluetoothConnection,
        finalBitmap: Bitmap,
        useGrayscaleDither: Boolean,
        doCutAfter: Boolean = true,
        disconnectAfter: Boolean = true
    ) {
        try {
            val sourcePhoto: Bitmap = finalCompositedBitmap ?: printCroppedBitmap ?: finalBitmap

            // Max width: set printer width to 80mm and 32 cols (avoid aggressive text scaling)
            val printer = com.dantsu.escposprinter.EscPosPrinter(connection, 203, 80f, 32)
            printer.useEscAsteriskCommand(false)  // Use GS v 0 for better size control

            // Target physical size: full printable width in portrait orientation
            val dpi = try { printer.printerDpi } catch (_: Throwable) { 203 }
            val deviceWidth = try { printer.printerWidthPx } catch (_: Throwable) { 576 }
            // Use full paper width and preserve the full height (including tail with logo)
            val targetWidth = deviceWidth
            val targetHeight = sourcePhoto.height // Use full height to preserve logo in tail area

            // Scale the source photo to target size
            val scaledPhoto = Bitmap.createScaledBitmap(sourcePhoto, targetWidth, targetHeight, true)

            // Apply brightness adjustment if needed
            val adjustedPhoto = if (brightnessOffsetPercent != 0) {
                applyBrightnessOffset(scaledPhoto, brightnessOffsetPercent)
            } else {
                scaledPhoto
            }

            // Convert to thermal printer format
            val thermalPhoto = toThermalMonochromeEnhanced(
                adjustedPhoto,
                gamma = if (autoExposureEnabled) estimateGammaForAutoExposure(adjustedPhoto) else gammaValue,
                contrast = if (autoExposureEnabled) 1.2f else contrastValue,
                sharpenAmount = if (autoExposureEnabled) 0.3f else sharpeningValue,
                useOtsu = false,
                dithering = getDitheringType() != "None",
                shadowLift = 0.0f,
                localThresholdTile = 1,
                localK = 0.0f,
                errorDiffusionType = getDitheringType().lowercase().replace("-", "_")
            )

            // Reset printer (ESC @) then RAW image bytes at forced width
            connection.write(byteArrayOf(0x1B, 0x40))
            // Left align for consistent positioning (we handle centering in the image)
            connection.write(byteArrayOf(0x1B, 0x61, 0x00)) // ESC a 0 (left align)
            // Always use zero left margin for predictable positioning
            connection.write(byteArrayOf(0x1D, 0x4C, 0x00, 0x00)) // GS L 0 0 (left margin)
            val cmds = com.dantsu.escposprinter.EscPosPrinterCommands(connection)

            // Print the main image (photo + footer, no logo)
            // Use conservative chunk sizes and recover from OOM by reducing slice height.
            var sliceHeight = 192
            var y = 0
            while (y < thermalPhoto.height) {
                val remaining = thermalPhoto.height - y
                val h = kotlin.math.min(sliceHeight, remaining)
                try {
                    val slice = Bitmap.createBitmap(thermalPhoto, 0, y, thermalPhoto.width, h)
                    val bytes = printer.bitmapToBytes(slice, useGrayscaleDither)
                    connection.write(bytes)
                    slice.recycle()
                    y += h
                } catch (oom: OutOfMemoryError) {
                    System.gc()
                    // Reduce slice height and retry smaller chunk once
                    sliceHeight = kotlin.math.max(96, sliceHeight / 2)
                }
            }

            // Cut the paper after the main image (logo is now included in the main bitmap)
            if (doCutAfter) {
                cmds.feedPaper(printer.mmToPx(5f))
                cmds.cutPaper()
            }

            if (disconnectAfter) {
                connection.disconnect()
            }

            // After successful print, show thank you screen
            runOnUiThread {
                try {
                    val intent = android.content.Intent(this, ThankYouActivity::class.java)
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    startActivity(intent)
                    finish()
                } catch (_: Exception) { }
            }

        } catch (e: Exception) {
            e.printStackTrace()
            runOnUiThread { android.widget.Toast.makeText(this, "Printing failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    private fun promptSelectPrinter(onSelected: (String) -> Unit) {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        val devices = adapter.bondedDevices?.toList()?.filter { it.name?.isNotBlank() == true } ?: emptyList()
        if (devices.isEmpty()) {
            android.widget.Toast.makeText(this, "No paired printers. Pair in Bluetooth settings.", android.widget.Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            return
        }
        val names = devices.map { d -> "${d.name} (${d.address})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Select thermal printer")
            .setItems(names) { _, which ->
                val mac = devices[which].address
                savePrinterMac(mac)
                onSelected(mac)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun printMultipleCopiesSingleConnection(finalBitmap: Bitmap, macAddress: String?, copies: Int, useGrayscaleDither: Boolean = true) {
        try {
            val connection = establishPrinterConnection(macAddress)
            if (connection == null) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, "Failed to connect to printer after 3 attempts. Please select a different printer.", android.widget.Toast.LENGTH_LONG).show()
                    if (this::printButtonRef.isInitialized) {
                        printButtonRef.isEnabled = true
                        printButtonRef.text = printActionButtonLabel()
                    }
                    promptSelectPrinter { newMac ->
                        savePrinterMac(newMac)
                        GlobalScope.launch(Dispatchers.IO) {
                            try { printMultipleCopiesSingleConnection(finalBitmap, newMac, copies, useGrayscaleDither) } catch (_: Exception) { }
                        }
                    }
                }
                return
            }

            val total = copies.coerceIn(1, 10)
            for (i in 1..total) {
                val isLast = (i == total)
                printWithConnection(connection, finalBitmap, useGrayscaleDither, doCutAfter = true, disconnectAfter = isLast)

                // Small delay between copies
                if (!isLast) {
                    try {
                        Thread.sleep(1000) // 1 second delay
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }

        } catch (e: Exception) {
            e.printStackTrace()
            runOnUiThread { android.widget.Toast.makeText(this, "Printing failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    private fun updateCopiesSelectorVisibility() {
        val copiesText = findViewById<TextView?>(R.id.copiesText)
        val minusBtn = findViewById<Button?>(R.id.minusCopyButton)
        val plusBtn = findViewById<Button?>(R.id.plusCopyButton)

        // Always hide the + and - buttons
        minusBtn?.alpha = 0.0f
        plusBtn?.alpha = 0.0f

        if (copiesEnabled) {
            // Show the number only when enabled
            copiesText?.alpha = 1.0f
            // Ensure copiesCount is within valid range
            copiesCount = copiesCount.coerceIn(1, maxCopies)
            copiesText?.text = copiesCount.toString()
        } else {
            // Show only "1" when disabled
            copiesText?.alpha = 1.0f
            copiesCount = 1 // Always stuck to 1 when disabled
            copiesText?.text = "1"
        }
    }

    private fun savePrintTuning() {
        getPrefs().edit()
            .putInt(PREF_PRINT_BRIGHTNESS, brightnessOffsetPercent)
            .putBoolean(PREF_PRINT_AUTO_EXPOSURE, autoExposureEnabled)
            .putFloat("pref_contrast", contrastValue)
            .putFloat("pref_gamma", gammaValue)
            .putFloat("pref_sharpening", sharpeningValue)
            .putString(PREF_FOOTER_TEXT, footerLeftTextPrint)
            .putFloat(PREF_FOOTER_FONT, footerFontSize)
            .putString(PREF_FOOTER_FONT_FAMILY, footerFontFamily)
            .putString(PREF_FOOTER_COLOR, footerTextColor)
            .putString(PREF_FOOTER_ALIGN, footerAlign)
            .putBoolean(PREF_SHOW_DATE, showDateInFooter)
            .putBoolean(PREF_FOOTER_TEXT_ENABLED, footerLeftTextPrint.isNotBlank())
            .putString(PREF_FOOTER_TYPE, footerType)
            .putFloat(PREF_FOOTER_WIDTH_MM, footerWidthMm)
            .putFloat(PREF_FOOTER_HEIGHT_MM, footerHeightMm)
            .putBoolean(PREF_COPIES_ENABLED, copiesEnabled)
            .putInt(PREF_MAX_COPIES, maxCopies)
            .putFloat(PREF_HEADER_WIDTH_MM, headerWidthMm)
            .putFloat(PREF_HEADER_HEIGHT_MM, headerHeightMm)
            .apply()
    }

    private fun getDitheringTypeIndex(): Int {
        val ditheringType = getPrefs().getString("dithering_type", "Atkinson") ?: "Atkinson"
        return when (ditheringType) {
            "Atkinson" -> 0
            "Floyd-Steinberg" -> 1
            "Ordered" -> 2
            "None" -> 3
            else -> 0
        }
    }

    private fun setDitheringType(type: String) {
        getPrefs().edit().putString("dithering_type", type).apply()
    }

    private fun getDitheringType(): String {
        return getPrefs().getString("dithering_type", "Atkinson") ?: "Atkinson"
    }

    private fun getHeaderBitmap(): Bitmap {
        val path = getPrefs().getString(PREF_HEADER_IMAGE_PATH, null)
        return try {
            if (!path.isNullOrBlank()) {
                val f = java.io.File(path)
                if (f.exists()) {
                    BitmapFactory.decodeFile(f.absolutePath) ?: BitmapFactory.decodeResource(resources, R.drawable.frame_logo)
                } else {
                    BitmapFactory.decodeResource(resources, R.drawable.frame_logo)
                }
            } else {
                BitmapFactory.decodeResource(resources, R.drawable.frame_logo)
            }
        } catch (_: Exception) {
            BitmapFactory.decodeResource(resources, R.drawable.frame_logo)
        }
    }

    private fun setHeaderImagePath(path: String?) {
        val e = getPrefs().edit()
        if (path.isNullOrBlank()) {
            e.remove(PREF_HEADER_IMAGE_PATH)
        } else {
            e.putString(PREF_HEADER_IMAGE_PATH, path)
        }
        e.apply()
    }

    private fun openHeaderImagePicker() {
        val intent = Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        intent.type = "image/*"
        startActivityForResult(intent, REQUEST_PICK_HEADER_IMAGE)
    }

    private fun openReprintImagePicker() {
        val intent = Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        intent.type = "image/*"
        startActivityForResult(intent, REQUEST_PICK_REPRINT_IMAGE)
    }

    private fun showReprintPreviewDialog(bitmap: Bitmap) {
        val selphyReprint = isCanonSelphyPhotoMode()
        val dialogView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (24 * resources.displayMetrics.density).toInt(),
                (24 * resources.displayMetrics.density).toInt(),
                (24 * resources.displayMetrics.density).toInt(),
                (24 * resources.displayMetrics.density).toInt()
            )
        }

        // Image preview
        val imageView = ImageView(this).apply {
            val screenWidth = resources.displayMetrics.widthPixels
            val maxWidth = (screenWidth * 0.8).toInt()
            val maxHeight = (resources.displayMetrics.heightPixels * 0.5).toInt()

            // Calculate dimensions maintaining aspect ratio
            val bitmapAspectRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
            val viewAspectRatio = maxWidth.toFloat() / maxHeight.toFloat()

            val displayWidth: Int
            val displayHeight: Int

            if (bitmapAspectRatio > viewAspectRatio) {
                // Bitmap is wider - constrain by width
                displayWidth = maxWidth
                displayHeight = (maxWidth / bitmapAspectRatio).toInt()
            } else {
                // Bitmap is taller - constrain by height
                displayHeight = maxHeight
                displayWidth = (maxHeight * bitmapAspectRatio).toInt()
            }

            layoutParams = LinearLayout.LayoutParams(displayWidth, displayHeight).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (16 * resources.displayMetrics.density).toInt()
            }
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        dialogView.addView(imageView)

        // Copies control
        var reprintCopies = 1
        val copiesLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (16 * resources.displayMetrics.density).toInt()
            }
        }

        // Declare copiesText first so it can be referenced in button click handlers
        val copiesText = TextView(this).apply {
            text = reprintCopies.toString()
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(
                (24 * resources.displayMetrics.density).toInt(),
                (8 * resources.displayMetrics.density).toInt(),
                (24 * resources.displayMetrics.density).toInt(),
                (8 * resources.displayMetrics.density).toInt()
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val minusButton = Button(this).apply {
            text = "-"
            layoutParams = LinearLayout.LayoutParams(
                (48 * resources.displayMetrics.density).toInt(),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                if (reprintCopies > 1) {
                    reprintCopies--
                    copiesText.text = reprintCopies.toString()
                }
            }
        }
        copiesLayout.addView(minusButton)
        copiesLayout.addView(copiesText)

        val plusButton = Button(this).apply {
            text = "+"
            layoutParams = LinearLayout.LayoutParams(
                (48 * resources.displayMetrics.density).toInt(),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                if (reprintCopies < maxCopies) {
                    reprintCopies++
                    copiesText.text = reprintCopies.toString()
                }
            }
        }
        copiesLayout.addView(plusButton)

        if (!selphyReprint) {
            dialogView.addView(copiesLayout)
        } else {
            val selphyHint = TextView(this).apply {
                text = getString(R.string.selphy_print_reprint_hint)
                textSize = 13f
                setPadding(0, 0, 0, (12 * resources.displayMetrics.density).toInt())
            }
            dialogView.addView(selphyHint)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (selphyReprint) "Reprint 4×6 (Selphy)" else "Reprint from Gallery")
            .setView(dialogView)
            .setPositiveButton("Print") { _, _ ->
                if (selphyReprint) {
                    try {
                        val copiesToPrint = if (copiesEnabled) copiesCount else 1
                        launchSystemPrintForSelphy4R(bitmap, copiesToPrint)
                    } catch (e: Exception) {
                        Log.e("PhotoPreviewActivity", "Gallery Selphy reprint: ${e.message}", e)
                        Toast.makeText(this, "Print failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                    return@setPositiveButton
                }
                // Reprint from gallery: print length is based on the image (no fixed paper length).
                // Image is already composed (80mm wide with header/footer). Add 20mm tail before printing.
                val targetDpi = 203
                val tailMm = 20f
                val tailPx = mmToPxLocal(tailMm, targetDpi)
                val bitmapWithTail = Bitmap.createBitmap(bitmap.width, bitmap.height + tailPx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmapWithTail)
                canvas.drawColor(android.graphics.Color.WHITE)
                canvas.drawBitmap(bitmap, 0f, 0f, null)
                // Tail is already white space (no need to draw anything)

                val transport = getPrefs().getString(PREF_PRINT_TRANSPORT, "usb") ?: "usb"
                if (transport == "usb") {
                    GlobalScope.launch(Dispatchers.IO) {
                        try {
                            // Print the image with 20mm tail - printViaUsb will scale it to printer resolution
                            val printSuccess = printViaUsb(bitmapWithTail, reprintCopies, true, true)
                            if (printSuccess) {
                                recordPhotoPrint(reprintCopies, AnalyticsManager.PrintSource.REPRINT)
                            }
                            launch(Dispatchers.Main) {
                                if (printSuccess) {
                                    Toast.makeText(this@PhotoPreviewActivity, "Print completed successfully!", Toast.LENGTH_SHORT).show()
                                    // Show thank you screen after print
                                    try {
                                        val intent = Intent(this@PhotoPreviewActivity, ThankYouActivity::class.java)
                                        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                                        startActivity(intent)
                                        finish()
                                    } catch (e: Exception) {
                                        Log.e("PhotoPreviewActivity", "Error returning to home: ${e.message}", e)
                                    }
                                } else {
                                    Toast.makeText(this@PhotoPreviewActivity, "Print failed", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } catch (e: Exception) {
                            launch(Dispatchers.Main) {
                                Toast.makeText(this@PhotoPreviewActivity, "Print error: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                } else {
                    // Bluetooth path
                    if (!ensureBluetoothReady()) {
                        Toast.makeText(this, "Bluetooth not ready. Please enable and grant permission.", Toast.LENGTH_LONG).show()
                        return@setPositiveButton
                    }

                    GlobalScope.launch(Dispatchers.IO) {
                        try {
                            // Print the image with 20mm tail - printMultipleCopiesSingleConnection will scale it to printer resolution
                            printMultipleCopiesSingleConnection(bitmapWithTail, getSavedPrinterMac(), reprintCopies, true)
                            recordPhotoPrint(reprintCopies, AnalyticsManager.PrintSource.REPRINT)
                            launch(Dispatchers.Main) {
                                Toast.makeText(this@PhotoPreviewActivity, "Print completed successfully!", Toast.LENGTH_SHORT).show()
                                // Show thank you screen after print
                                try {
                                    val intent = Intent(this@PhotoPreviewActivity, ThankYouActivity::class.java)
                                    intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                                    startActivity(intent)
                                    finish()
                                } catch (e: Exception) {
                                    Log.e("PhotoPreviewActivity", "Error returning to home: ${e.message}", e)
                                }
                            }
                        } catch (e: Exception) {
                            launch(Dispatchers.Main) {
                                Toast.makeText(this@PhotoPreviewActivity, "Print error: ${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                // Return to splash home when cancel is clicked
                try {
                    val intent = Intent(this@PhotoPreviewActivity, HomeActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                    startActivity(intent)
                    finish()
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error returning to home: ${e.message}", e)
                }
            }
            .setOnDismissListener {
                // Return to splash home when dialog is dismissed
                try {
                    val intent = Intent(this@PhotoPreviewActivity, HomeActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                    startActivity(intent)
                    finish()
                } catch (e: Exception) {
                    Log.e("PhotoPreviewActivity", "Error returning to home: ${e.message}", e)
                }
            }
            .create()

        dialog.show()
    }

    private fun saveHeaderFromUri(uri: android.net.Uri): String? {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return null
            val bmp = BitmapFactory.decodeStream(input)
            input.close()
            if (bmp == null) return null

            // Calculate aspect ratio and automatically set dimensions
            val imageWidth = bmp.width
            val imageHeight = bmp.height
            val aspectRatio = imageWidth.toFloat() / imageHeight.toFloat()

            // Always use maximum width (80mm) and calculate height to maintain aspect ratio
            val maxWidth = 80f
            val calculatedHeight = maxWidth / aspectRatio

            // If calculated height exceeds 50mm limit, adjust width to fit within height limit
            val finalWidth = if (calculatedHeight > 50f) {
                (50f * aspectRatio).coerceIn(1f, 80f)
            } else {
                maxWidth
            }
            val finalHeight = if (calculatedHeight > 50f) {
                50f
            } else {
                calculatedHeight.coerceIn(1f, 50f)
            }

            // Save the dimensions
            headerWidthMm = finalWidth
            headerHeightMm = finalHeight
            getPrefs().edit()
                .putFloat(PREF_HEADER_WIDTH_MM, headerWidthMm)
                .putFloat(PREF_HEADER_HEIGHT_MM, headerHeightMm)
                .apply()

            val file = java.io.File(filesDir, "header_custom.png")
            val out = java.io.FileOutputStream(file)
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
            out.close()
            file.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun getFooterBitmap(): Bitmap? {
        if (footerType != "image") return null
        val path = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
        return try {
            if (!path.isNullOrBlank()) {
                val f = java.io.File(path)
                if (f.exists()) {
                    BitmapFactory.decodeFile(f.absolutePath)
                } else {
                    getBundledFooterBitmap()
                }
            } else {
                getBundledFooterBitmap()
            }
        } catch (_: Exception) {
            getBundledFooterBitmap()
        }
    }

    private fun setFooterImagePath(path: String?) {
        val e = getPrefs().edit()
        if (path.isNullOrBlank()) {
            e.remove(PREF_FOOTER_IMAGE_PATH)
        } else {
            e.putString(PREF_FOOTER_IMAGE_PATH, path)
        }
        e.apply()
    }

    private fun openFooterImagePicker() {
        val intent = Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        intent.type = "image/*"
        startActivityForResult(intent, REQUEST_PICK_FOOTER_IMAGE)
    }

    private fun openFooterFontPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
            "font/ttf", "font/otf",
            "application/x-font-ttf", "application/x-font-otf",
            "application/font-sfnt", "application/vnd.ms-opentype"
        ))
        startActivityForResult(Intent.createChooser(intent, "Select font file (.ttf or .otf)"), REQUEST_PICK_FOOTER_FONT)
    }

    private fun saveFooterFontFromUri(uri: android.net.Uri): String? {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return null
            val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "custom_font"
            if (!fileName.endsWith(".ttf", ignoreCase = true) && !fileName.endsWith(".otf", ignoreCase = true)) {
                input.close()
                Toast.makeText(this, "Please select a ttf or otf file", Toast.LENGTH_SHORT).show()
                return null
            }
            val fontsDir = java.io.File(filesDir, "fonts")
            if (!fontsDir.exists()) fontsDir.mkdirs()
            val destFile = java.io.File(fontsDir, "footer_custom_${System.currentTimeMillis()}.${fileName.takeLast(4)}")
            java.io.FileOutputStream(destFile).use { out ->
                input.copyTo(out)
            }
            input.close()
            destFile.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun saveFooterFromUri(uri: android.net.Uri): String? {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return null
            val bmp = BitmapFactory.decodeStream(input)
            input.close()
            if (bmp == null) return null

            // Calculate aspect ratio and automatically set dimensions
            val imageWidth = bmp.width
            val imageHeight = bmp.height
            val aspectRatio = imageWidth.toFloat() / imageHeight.toFloat()

            // Always use maximum width (80mm) and calculate height to maintain aspect ratio
            val maxWidth = 80f
            val calculatedHeight = maxWidth / aspectRatio

            // No height limitations - use calculated height directly
            val finalWidth = maxWidth
            val finalHeight = calculatedHeight.coerceAtLeast(1f) // Only ensure minimum 1mm

            // Save the dimensions
            footerWidthMm = finalWidth
            footerHeightMm = finalHeight
            getPrefs().edit()
                .putFloat(PREF_FOOTER_WIDTH_MM, footerWidthMm)
                .putFloat(PREF_FOOTER_HEIGHT_MM, footerHeightMm)
                .apply()

            val file = java.io.File(filesDir, "footer_custom.png")
            val out = java.io.FileOutputStream(file)
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
            out.close()
            file.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * Gets all frame templates
     */
    private fun getFrameTemplates(): List<FrameTemplate> {
        return try {
            val json = getPrefs().getString(PREF_FRAME_TEMPLATES, null)
            if (json.isNullOrBlank()) {
                // Migrate from old single template path if exists
                val oldPath = getPrefs().getString(PREF_FRAME_TEMPLATE_PATH, null)
                if (!oldPath.isNullOrBlank()) {
                    val template = FrameTemplate("1", "Template 1", oldPath)
                    saveFrameTemplates(listOf(template))
                    listOf(template)
                } else {
                    emptyList()
                }
            } else {
                org.json.JSONArray(json).let { array ->
                    (0 until array.length()).mapNotNull { i ->
                        try {
                            val obj = array.getJSONObject(i)
                            FrameTemplate(
                                obj.getString("id"),
                                obj.getString("name"),
                                obj.getString("path")
                            )
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Saves frame templates list
     */
    private fun saveFrameTemplates(templates: List<FrameTemplate>) {
        try {
            val jsonArray = org.json.JSONArray()
            templates.forEach { template ->
                val obj = org.json.JSONObject()
                obj.put("id", template.id)
                obj.put("name", template.name)
                obj.put("path", template.path)
                jsonArray.put(obj)
            }
            getPrefs().edit().putString(PREF_FRAME_TEMPLATES, jsonArray.toString()).apply()
        } catch (_: Exception) {}
    }

    /**
     * Gets the selected frame template (for preview/display)
     * Default is null (no frame) unless explicitly selected
     */
    private fun getSelectedFrameTemplate(): FrameTemplate? {
        val templates = getFrameTemplates()
        if (templates.isEmpty()) return null

        val selectedId = getPrefs().getString(PREF_FRAME_TEMPLATE_SELECTED_ID, null)
        return if (!selectedId.isNullOrBlank() && selectedId != "0") {
            templates.find { it.id == selectedId }
        } else {
            null // Default: no frame
        }
    }

    /**
     * Gets a specific frame template by ID
     */
    private fun getFrameTemplateById(id: String?): FrameTemplate? {
        if (id.isNullOrBlank() || id == "0") return null
        return getFrameTemplates().find { it.id == id }
    }

    /**
     * Sets the selected frame template ID
     */
    private fun setSelectedFrameTemplateId(id: String?) {
        getPrefs().edit().putString(PREF_FRAME_TEMPLATE_SELECTED_ID, id).apply()
    }

    /**
     * Gets the frame template bitmap if enabled and available
     * @param templateId Optional template ID to use. If null, uses selected template or returns null.
     */
    private fun getFrameTemplateBitmap(templateId: String? = null): Bitmap? {
        val template = if (templateId != null) {
            getFrameTemplateById(templateId)
        } else {
            val isEnabled = getPrefs().getBoolean(PREF_FRAME_TEMPLATE_ENABLED, false)
            if (!isEnabled) return null
            getSelectedFrameTemplate()
        } ?: return null

        return try {
            val f = java.io.File(template.path)
            if (f.exists()) {
                BitmapFactory.decodeFile(f.absolutePath)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Applies a frame template overlay to a bitmap
     * The template should be a PNG with transparency
     * The template is scaled to match the bitmap dimensions
     * @param templateId Optional template ID to use. If null, uses selected template or returns original.
     */
    private fun applyFrameTemplate(bitmap: Bitmap, templateId: String? = null): Bitmap {
        val template = getFrameTemplateBitmap(templateId) ?: return bitmap

        return try {
            // Create a new bitmap with the same dimensions as the input bitmap
            val result = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)

            // Draw the input bitmap first
            canvas.drawBitmap(bitmap, 0f, 0f, null)

            // Scale template to 80mm width (at 203 DPI, the standard print DPI)
            val targetDpi = 203
            val targetWidthPx = mmToPxLocal(80f, targetDpi)
            val templateAspectRatio = template.width.toFloat() / template.height.toFloat()
            val targetHeightPx = (targetWidthPx / templateAspectRatio).toInt()

            // Scale the template to 80mm width while maintaining aspect ratio
            val scaledTemplate = Bitmap.createScaledBitmap(template, targetWidthPx, targetHeightPx, true)

            // Center the template on the bitmap
            val left = (bitmap.width - targetWidthPx) / 2f
            val top = (bitmap.height - targetHeightPx) / 2f

            // Draw the template overlay on top (with transparency preserved)
            val paint = Paint().apply {
                isAntiAlias = true
                isFilterBitmap = true
            }
            canvas.drawBitmap(scaledTemplate, left, top, paint)

            // Recycle the scaled template to free memory
            if (scaledTemplate != template) {
                scaledTemplate.recycle()
            }

            result
        } catch (e: Exception) {
            Log.e("PhotoPreviewActivity", "Error applying frame template: ${e.message}", e)
            bitmap // Return original if template application fails
        }
    }

    /**
     * Helper function to apply template to a bitmap and return it (or original if template disabled)
     * @param templateId Optional template ID to use. If null, uses selected template or returns original.
     */
    private fun applyTemplateIfEnabled(bitmap: Bitmap, templateId: String? = null): Bitmap {
        return if (templateId != null || isFrameTemplateEnabled()) {
            applyFrameTemplate(bitmap, templateId)
        } else {
            bitmap
        }
    }

    private fun setFrameTemplatePath(path: String?) {
        val e = getPrefs().edit()
        if (path.isNullOrBlank()) {
            e.remove(PREF_FRAME_TEMPLATE_PATH)
        } else {
            e.putString(PREF_FRAME_TEMPLATE_PATH, path)
        }
        e.apply()
    }

    private fun setFrameTemplateEnabled(enabled: Boolean) {
        getPrefs().edit().putBoolean(PREF_FRAME_TEMPLATE_ENABLED, enabled).apply()
    }

    private fun isFrameTemplateEnabled(): Boolean {
        return getPrefs().getBoolean(PREF_FRAME_TEMPLATE_ENABLED, false)
    }

    private fun openFrameTemplatePicker() {
        val intent = Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        intent.type = "image/*"
        startActivityForResult(intent, REQUEST_PICK_FRAME_TEMPLATE)
    }

    private fun saveFrameTemplateFromUri(uri: android.net.Uri): String? {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return null
            val bmp = BitmapFactory.decodeStream(input)
            input.close()
            if (bmp == null) return null

            // Save as PNG to preserve transparency
            val file = java.io.File(filesDir, "frame_template_${System.currentTimeMillis()}.png")
            val out = java.io.FileOutputStream(file)
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
            out.close()
            file.absolutePath
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun showPrintTuningDialog() {
        val ctx = this
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        container.setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), 0)

        // Brightness: 0..50% max (10 ticks × 5%)
        val title = android.widget.TextView(ctx)
        val seek = android.widget.SeekBar(ctx)
        seek.max = 10 // 0..10 ticks -> 0%, 5%, ..., 50% max
        seek.progress = (brightnessOffsetPercent / 5).coerceIn(0, 10)
        title.text = "Brightness (${seek.progress * 5}%)"
        title.setPadding(0, 0, 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(title)
        container.addView(seek)

        val row = android.widget.LinearLayout(ctx)
        row.orientation = android.widget.LinearLayout.HORIZONTAL
        row.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        val minus5 = android.widget.Button(ctx)
        minus5.text = "-5%"
        val plus5 = android.widget.Button(ctx)
        plus5.text = "+5%"
        row.addView(minus5)
        row.addView(plus5)
        container.addView(row)

        // Contrast: 0.5..2.0 (20 ticks, 50 = 1.0)
        val contrastTitle = android.widget.TextView(ctx)
        val contrastSeek = android.widget.SeekBar(ctx)
        contrastSeek.max = 20
        contrastSeek.progress = ((contrastValue - 0.5f) / 1.5f * 20f).toInt().coerceIn(0, 20)
        contrastTitle.text = "Contrast (${String.format("%.1f", contrastValue)})"
        contrastTitle.setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(contrastTitle)
        container.addView(contrastSeek)

        // Gamma: 0.5..2.0 (20 ticks, 50 = 1.0)
        val gammaTitle = android.widget.TextView(ctx)
        val gammaSeek = android.widget.SeekBar(ctx)
        gammaSeek.max = 20
        gammaSeek.progress = ((gammaValue - 0.5f) / 1.5f * 20f).toInt().coerceIn(0, 20)
        gammaTitle.text = "Gamma (${String.format("%.1f", gammaValue)})"
        gammaTitle.setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(gammaTitle)
        container.addView(gammaSeek)

        // Sharpening: 0..1.0 (20 ticks)
        val sharpTitle = android.widget.TextView(ctx)
        val sharpSeek = android.widget.SeekBar(ctx)
        sharpSeek.max = 20
        sharpSeek.progress = (sharpeningValue * 20f).toInt().coerceIn(0, 20)
        sharpTitle.text = "Sharpening (${String.format("%.1f", sharpeningValue)})"
        sharpTitle.setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(sharpTitle)
        container.addView(sharpSeek)

        val autoCb = android.widget.CheckBox(ctx)
        autoCb.text = "Auto exposure"
        autoCb.isChecked = autoExposureEnabled
        container.addView(autoCb)

        val copiesCb = android.widget.CheckBox(ctx)
        copiesCb.text = "Enable number of copies"
        copiesCb.isChecked = copiesEnabled
        container.addView(copiesCb)

        // Max copies input
        val maxCopiesRow = android.widget.LinearLayout(ctx)
        maxCopiesRow.orientation = android.widget.LinearLayout.HORIZONTAL
        maxCopiesRow.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        val maxCopiesLabel = android.widget.TextView(ctx)
        maxCopiesLabel.text = "Max copies: "
        maxCopiesLabel.setPadding(0, 0, (8 * resources.displayMetrics.density).toInt(), 0)
        maxCopiesRow.addView(maxCopiesLabel)
        val maxCopiesInput = android.widget.EditText(ctx)
        maxCopiesInput.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        maxCopiesInput.setText(maxCopies.toString())
        maxCopiesInput.setPadding((8 * resources.displayMetrics.density).toInt(), 0, 0, 0)
        maxCopiesInput.layoutParams = android.widget.LinearLayout.LayoutParams(
            (80 * resources.displayMetrics.density).toInt(),
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        )
        maxCopiesRow.addView(maxCopiesInput)
        container.addView(maxCopiesRow)

        // Update max copies when checkbox state changes
        copiesCb.setOnCheckedChangeListener { _, isChecked ->
            if (!isChecked) {
                // When unchecked, set max copies to 1
                maxCopiesInput.setText("1")
            }
        }

        // Alignment controls are handled in Edit footer dialog, not here

        val dlg = AlertDialog.Builder(ctx)
            .setTitle("Print adjustments")
            .setView(container)
            .setPositiveButton("OK") { d, _ ->
                autoExposureEnabled = autoCb.isChecked
                brightnessOffsetPercent = (seek.progress * 5).coerceIn(0, 50)  // 5% per tick, 0..50% max
                contrastValue = 0.5f + (contrastSeek.progress / 20f) * 1.5f
                gammaValue = 0.5f + (gammaSeek.progress / 20f) * 1.5f
                sharpeningValue = sharpSeek.progress / 20f
                copiesEnabled = copiesCb.isChecked
                try {
                    val maxCopiesValue = if (!copiesCb.isChecked) {
                        // When checkbox is unchecked, set max copies to 1
                        1
                    } else {
                        maxCopiesInput.text.toString().toIntOrNull() ?: 10
                    }
                    maxCopies = maxCopiesValue.coerceIn(1, 100) // Limit between 1 and 100
                } catch (e: Exception) {
                    maxCopies = if (!copiesCb.isChecked) 1 else 10 // Default to 1 if unchecked, 10 if checked
                }
                // Ensure copiesCount doesn't exceed maxCopies
                copiesCount = copiesCount.coerceAtMost(maxCopies)
                savePrintTuning()
                updateCopiesSelectorVisibility()
                try { composeFinalFrameAfterEdit() } catch (_: Exception) {}
                d.dismiss()
            }
            .setNeutralButton("Reset") { _, _ ->
                // Reset to defaults: brightness 0%, contrast 1.0, gamma 1.0, sharpening 0, auto exposure off, copies enabled, max 10
                seek.progress = 0
                title.text = "Brightness (0%)"
                val defaultProgress = kotlin.math.round((1.0f - 0.5f) / 1.5f * 20f).toInt().coerceIn(0, 20) // 7 -> value 1.0
                contrastSeek.progress = defaultProgress
                contrastTitle.text = "Contrast (1.0)"
                gammaSeek.progress = defaultProgress
                gammaTitle.text = "Gamma (1.0)"
                sharpSeek.progress = 0
                sharpTitle.text = "Sharpening (0.0)"
                autoCb.isChecked = false
                copiesCb.isChecked = true
                maxCopiesInput.setText("10")
            }
            .setNegativeButton("Cancel", null)
            .create()

        seek.setOnSeekBarChangeListener(object: android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val value = progress * 5  // 5% per tick
                title.text = "Brightness (${value}%)"
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        minus5.setOnClickListener {
            val newVal = (seek.progress - 1).coerceIn(0, 10)  // -5% per tick, max 50%
            seek.progress = newVal
            title.text = "Brightness (${newVal * 5}%)"
        }
        plus5.setOnClickListener {
            val newVal = (seek.progress + 1).coerceIn(0, 10)  // +5% per tick, max 50%
            seek.progress = newVal
            title.text = "Brightness (${newVal * 5}%)"
        }
        contrastSeek.setOnSeekBarChangeListener(object: android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val v = 0.5f + (progress / 20f) * 1.5f
                contrastTitle.text = "Contrast (${String.format("%.1f", v)})"
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        gammaSeek.setOnSeekBarChangeListener(object: android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val v = 0.5f + (progress / 20f) * 1.5f
                gammaTitle.text = "Gamma (${String.format("%.1f", v)})"
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        sharpSeek.setOnSeekBarChangeListener(object: android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress / 20f
                sharpTitle.text = "Sharpening (${String.format("%.1f", v)})"
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        dlg.show()
    }

    private fun showDefaultFooterDialog() {
        try {
            val ctx = this
            val container = android.widget.LinearLayout(ctx)
            container.orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            container.setPadding(pad, pad, pad, 0)

            val leftInput = android.widget.EditText(ctx)
            leftInput.hint = "Default left text"
            leftInput.setText(footerLeftTextPrint)
            leftInput.filters = arrayOf(android.text.InputFilter.LengthFilter(25))
            container.addView(leftInput)

            // Date toggle
            val dateSwitch = android.widget.Switch(ctx)
            dateSwitch.text = "Show date"
            dateSwitch.isChecked = showDateInFooter
            container.addView(dateSwitch)

            // Alignment options
            val alignRow = android.widget.LinearLayout(ctx)
            alignRow.orientation = android.widget.LinearLayout.HORIZONTAL
            alignRow.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
            val leftRadio = android.widget.RadioButton(ctx).apply { text = "Left" }
            val centerRadio = android.widget.RadioButton(ctx).apply { text = "Center" }
            val rightRadio = android.widget.RadioButton(ctx).apply { text = "Right" }
            val group = android.widget.RadioGroup(ctx)
            group.orientation = android.widget.LinearLayout.HORIZONTAL
            group.addView(leftRadio)
            group.addView(centerRadio)
            group.addView(rightRadio)
            when (footerAlign) {
                "center" -> group.check(centerRadio.id)
                "right" -> group.check(rightRadio.id)
                else -> group.check(leftRadio.id)
            }
            alignRow.addView(group)
            container.addView(alignRow)

            val fontRow = android.widget.LinearLayout(ctx)
            fontRow.orientation = android.widget.LinearLayout.HORIZONTAL
            fontRow.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
            val label = android.widget.TextView(ctx)
            label.text = "Font size: ${(footerFontSize * 100).toInt()}%"
            label.setPadding(0, 0, (8 * resources.displayMetrics.density).toInt(), 0)
            val minus = android.widget.Button(ctx).apply { text = "-" }
            val plus = android.widget.Button(ctx).apply { text = "+" }
            fontRow.addView(label)
            fontRow.addView(minus)
            fontRow.addView(plus)
            container.addView(fontRow)

            val preview = android.widget.ImageView(ctx)
            preview.adjustViewBounds = true
            container.addView(preview)

            fun refreshPreview() {
                try {
                    // Use the final composed bitmap for preview instead of buildFooterPreviewBitmap
                    val txt = leftInput.text.toString()

                    // Temporarily update footer settings for preview
                    val originalText = footerLeftTextPrint
                    val originalDate = showDateInFooter
                    val originalAlign = footerAlign
                    footerLeftTextPrint = txt
                    showDateInFooter = dateSwitch.isChecked
                    footerAlign = when (group.checkedRadioButtonId) {
                        centerRadio.id -> "center"
                        rightRadio.id -> "right"
                        else -> "left"
                    }

                    // Generate preview bitmap with logo on top (for preview only)
                    val previewBitmap = createPreviewComposition()
                    if (previewBitmap != null) {
                        preview.setImageBitmap(previewBitmap)
                    }

                    // Restore original settings
                    footerLeftTextPrint = originalText
                    showDateInFooter = originalDate
                    footerAlign = originalAlign
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            refreshPreview()

            fun updateLabel() { label.text = "Font size: ${(footerFontSize * 100).toInt()}%" }
            leftInput.addTextChangedListener(object: android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refreshPreview() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })

            // Live preview for date toggle and alignment in default footer dialog
            dateSwitch.setOnCheckedChangeListener { _, isChecked ->
                showDateInFooter = isChecked
                refreshPreview()
            }
            group.setOnCheckedChangeListener { _, checkedId ->
                footerAlign = when (checkedId) {
                    centerRadio.id -> "center"
                    rightRadio.id -> "right"
                    else -> "left"
                }
                refreshPreview()
            }

            minus.setOnClickListener {
                try {
                    footerFontSize = (footerFontSize - 0.005f).coerceAtLeast(0.02f)
                    updateLabel()
                    refreshPreview()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            plus.setOnClickListener {
                try {
                    footerFontSize = (footerFontSize + 0.005f).coerceAtMost(0.06f)
                    updateLabel()
                    refreshPreview()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            AlertDialog.Builder(ctx)
                .setTitle("Edit default footer")
                .setView(container)
                .setPositiveButton("Save") { d, _ ->
                    try {
                        footerLeftTextPrint = leftInput.text.toString().ifBlank { "The Receipt Photobooth" }
                        // persist date visibility and alignment too
                        showDateInFooter = dateSwitch.isChecked
                        footerAlign = when (group.checkedRadioButtonId) {
                            centerRadio.id -> "center"
                            rightRadio.id -> "right"
                            else -> "left"
                        }
                        savePrintTuning()
                        // Save alignment to SharedPreferences
                        getPrefs().edit()
                            .putString(PREF_FOOTER_ALIGN, footerAlign)
                            .apply()
                        // Immediately refresh the on-screen preview text/size
                        refreshFooterPreviewUI()
                        // Recompose final bitmap so print preview shows latest footer
                        composeFinalFrameAfterEdit()
                        // Refresh main preview with updated settings
                        try {
                            updatePreviewViews()
                        } catch (_: Exception) {}
                        d.dismiss()
                    } catch (e: Exception) {
                        e.printStackTrace()
                        Toast.makeText(ctx, "Error saving: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Error opening dialog: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildFooterPreviewBitmap(leftText: String, dateText: String, fontSize: Float): Bitmap? {
        val src = printCroppedBitmap ?: return null
        val previewW = 600
        val layoutMode = intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
        // Preview heights: non-4x2 = 90mm, trio/4x2 = 170mm
        var previewH = (previewW * (9f / 8f)).toInt()
        if (layoutMode == "4x2" || layoutMode == "trio") {
            previewH = (previewW * (17f / 8f)).toInt() // 170mm/80mm ratio
        }
        val canvas = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvas)
        c.drawColor(android.graphics.Color.WHITE)
        val logo = getHeaderBitmap()
        // Use custom header size
        val logoH = (previewH * (headerHeightMm / (if (layoutMode == "4x2") 190f else 110f))).toInt()
        val logoW = (previewH * (headerWidthMm / (if (layoutMode == "4x2") 190f else 110f))).toInt()
        val logoLeft = (previewW - logoW) / 2
        val logoTop = (previewH * 0.03f).toInt()
        c.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoW, logoH, true), null, android.graphics.Rect(logoLeft, logoTop, logoLeft + logoW, logoTop + logoH), null)
        val logoBottom = logoTop + logoH
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = getFooterTypeface()
            color = getFooterTextColorInt()
        }
        // Image area - use more space for images
        val availableHeight = (previewH * 0.88f).toInt() - logoBottom
        val photoAR = 8f / 11f
        val maxPhotoW = (previewW * 0.98f).toInt() // Use 98% of preview width
        val widthFromHeight = (availableHeight * photoAR).toInt()
        val photoW = kotlin.math.min(maxPhotoW, widthFromHeight)
        val photoH = (photoW / photoAR).toInt()
        val photoLeft = (previewW - photoW) / 2
        val photoTop = logoBottom + (previewH * 0.02f).toInt()

        // Render per layout for live footer editor preview as well
        if (layoutMode == "2x2") {
            // Draw 2x2 grid
            val gutter = (previewW * (2f / 80f)).toInt() // 2mm equivalent in preview
            val leftMargin = (previewW * 0.1f).toInt()  // 10% margin for better spacing
            val rightMargin = (previewW * 0.1f).toInt()  // 10% margin for better spacing
            val availableWidth = previewW - leftMargin - rightMargin
            val cellWidth = ((availableWidth - gutter) / 2).toInt()
            val cellHeight = ((availableHeight - gutter) / 2).toInt()
            val startY = logoBottom + (previewH * 0.02f).toInt()

            val positions = arrayOf(
                android.graphics.Rect(leftMargin, startY, leftMargin + cellWidth, startY + cellHeight),
                android.graphics.Rect(leftMargin + cellWidth + gutter, startY, leftMargin + cellWidth * 2 + gutter, startY + cellHeight),
                android.graphics.Rect(leftMargin, startY + cellHeight + gutter, leftMargin + cellWidth, startY + cellHeight * 2 + gutter),
                android.graphics.Rect(leftMargin + cellWidth + gutter, startY + cellHeight + gutter, leftMargin + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
            )

            val photoPaths = intent.getStringArrayListExtra("photoPaths")
            val list = arrayListOf<Bitmap>()
            if (photoPaths != null && photoPaths.size >= 4) {
                for (i in 0 until 4) {
                    val b = decodeBitmapWithExifOrientation(photoPaths[i]) ?: src
                    val scaled = Bitmap.createScaledBitmap(b, cellWidth, cellHeight, true)
                    val adjustedRect = applyQuadrantOffset(layoutMode, i, positions[i])
                    c.drawBitmap(scaled, null, adjustedRect, null)
                }
            } else {
                for (i in 0 until 4) {
                    val scaled = Bitmap.createScaledBitmap(src, cellWidth, cellHeight, true)
                    val adjustedRect = applyQuadrantOffset(layoutMode, i, positions[i])
                    c.drawBitmap(scaled, null, adjustedRect, null)
                }
            }

            // Footer aligned to grid bounds
            paint.color = getFooterTextColorInt()
            paint.textSize = previewH * fontSize
            paint.isFakeBoldText = true
            val gapBelowImage = (previewH * 0.025f) // 5mm equivalent gap (2.5% of preview height ≈ 5mm)
            val baseline = (startY + cellHeight * 2 + gutter + gapBelowImage + 8f)
            // Footer should align with the actual image grid bounds with small padding (same as print)
            val padding = (previewW * 0.005f).toInt() // 0.5% padding to keep text within image bounds
            val gridLeft = (leftMargin + padding).toFloat()
            val gridRight = (leftMargin + cellWidth * 2 + gutter - padding).toFloat()
            when (footerAlign) {
                "center" -> {
                    val totalWidth = paint.measureText(leftText)
                    c.drawText(leftText, (gridLeft + gridRight - totalWidth) / 2f, baseline, paint)
                    if (showDateInFooter) {
                        // date centered under right edge
                        val dw = paint.measureText(dateText)
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, gridRight - dw, baseline, paint)
                    }
                }
                "right" -> {
                    // Show text first then date across layouts
                    val combined = if (showDateInFooter) "$leftText   $dateText" else leftText
                    val totalWidth = paint.measureText(combined)
                    c.drawText(combined, gridRight - totalWidth, baseline, paint)
                }
                else -> {
                    c.drawText(leftText, gridLeft, baseline, paint)
                    if (showDateInFooter) {
                        val dateWidth = paint.measureText(dateText)
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, gridRight - dateWidth, baseline, paint)
                    }
                }
            }
        } else if (layoutMode == "duo") {
            // Duo: two photos stacked vertically (one above the other)
            val gutter = (previewW * 0.01).toInt() // ~2mm equivalent
            val cellW = (previewW * 0.98f).toInt()
            val cellH = ((availableHeight - gutter) / 2)
            val left = (previewW - cellW) / 2
            val startY = logoBottom + (previewH * 0.02f).toInt()

            val topRect = android.graphics.Rect(left, startY, left + cellW, startY + cellH)
            val bottomRect = android.graphics.Rect(left, startY + cellH + gutter, left + cellW, startY + cellH * 2 + gutter)
            val photoPaths = intent.getStringArrayListExtra("photoPaths")
            if (photoPaths != null && photoPaths.size >= 2) {
                val t = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: src
                val b = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: src
                val tc = cropCenterToAspect(t, 16f/9f)
                val bc = cropCenterToAspect(b, 16f/9f)
                c.drawBitmap(Bitmap.createScaledBitmap(tc, cellW, cellH, true), null, topRect, null)
                c.drawBitmap(Bitmap.createScaledBitmap(bc, cellW, cellH, true), null, bottomRect, null)
            } else {
                val sc = cropCenterToAspect(src, 16f/9f)
                c.drawBitmap(Bitmap.createScaledBitmap(sc, cellW, cellH, true), null, topRect, null)
                c.drawBitmap(Bitmap.createScaledBitmap(sc, cellW, cellH, true), null, bottomRect, null)
            }

            paint.color = getFooterTextColorInt()
            paint.textSize = previewH * fontSize
            paint.isFakeBoldText = true
            val baseline = (bottomRect.bottom + (previewH * 0.045f) + 8f)
            when (footerAlign) {
                "center" -> {
                    val totalWidth = paint.measureText(leftText)
                    c.drawText(leftText, (left + cellW - totalWidth) / 2f, baseline, paint)
                    if (showDateInFooter) {
                        val dw = paint.measureText(dateText)
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, (left + cellW - dw), baseline, paint)
                    }
                }
                "right" -> {
                    val combined = if (showDateInFooter) "$leftText   $dateText" else leftText
                    val totalWidth = paint.measureText(combined)
                    c.drawText(combined, (left + cellW - totalWidth), baseline, paint)
                }
                else -> {
                    c.drawText(leftText, left.toFloat(), baseline, paint)
                    if (showDateInFooter) {
                        val dw = paint.measureText(dateText)
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, (left + cellW - dw), baseline, paint)
                    }
                }
            }
        } else if (layoutMode == "4x2") {
            // 4x2: 4 rows, duplicated columns per row, on long paper
            val gutter = (previewW * (2f / 80f)).toInt() // 2mm equivalent in preview
            // Use minimal margins: 1% left, 1% right (same as other layouts)
            val twinLeftMargin = (previewW * 0.01f).toInt()  // 1% left margin
            val twinRightMargin = (previewW * 0.01f).toInt()  // 1% right margin
            val availableWidth = previewW - twinLeftMargin - twinRightMargin
            val cellW = (availableWidth - gutter) / 2 // Full size images
            val cellH = (previewH - (previewH * 0.18f).toInt() - gutter * 3) / 4 // leave space for logo/header
            val startY = logoBottom + (previewH * 0.02f).toInt()
            val photoPaths = intent.getStringArrayListExtra("photoPaths")
            for (row in 0 until 4) {
                val b = if (photoPaths != null && photoPaths.size > row) {
                    decodeBitmapWithExifOrientation(photoPaths[row]) ?: src
                } else src
                val scaled = Bitmap.createScaledBitmap(b, cellW, cellH, true)
                val topY = startY + row * (cellH + gutter)
                val rect1 = android.graphics.Rect(twinLeftMargin, topY, twinLeftMargin + cellW, topY + cellH)
                val rect2 = android.graphics.Rect(twinLeftMargin + cellW + gutter, topY, twinLeftMargin + cellW * 2 + gutter, topY + cellH)
                c.drawBitmap(scaled, null, rect1, null)
                c.drawBitmap(scaled, null, rect2, null)
            }
            // Debug guides removed
            // Footer aligned to Twin Strip image grid boundaries
            paint.color = getFooterTextColorInt()
            // Twin Strip uses fixed-physical sizing based on 110mm, scaled by user-selected fontSize
            paint.textSize = (previewW * (110f / 80f) * fontSize)
            paint.isFakeBoldText = true
            val baseline = (previewH - (previewH * 0.045f)) // 5mm gap equivalent (4.5% of preview height ≈ 5mm)

            // Calculate actual image grid boundaries (same as images above)
            val gridLeft = twinLeftMargin
            val gridRight = twinLeftMargin + cellW * 2 + gutter

            // Respect selected alignment live in the editor; show text first then date
            // Match single-photo footer logic exactly
            when (footerAlign) {
                "center" -> {
                    val textWidth = paint.measureText(leftText)
                    c.drawText(leftText, (gridLeft + gridRight - textWidth) / 2f, baseline, paint)
                    if (showDateInFooter) {
                        val dw = paint.measureText(dateText)
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, (gridRight - dw).toFloat(), baseline, paint)
                    }
                }
                "right" -> {
                    // Twin Strip end-to-end: left text anchored to gridLeft, date anchored to gridRight
                    val dateW = if (showDateInFooter) paint.measureText(dateText) else 0f
                    val maxTextW = (gridRight - gridLeft).toFloat() - dateW
                    var render = leftText
                    if (maxTextW > 0f) {
                        val count = paint.breakText(leftText, true, maxTextW, null)
                        if (count < leftText.length) {
                            val safe = if (count <= 0) 1 else count
                            render = leftText.substring(0, safe) + "…"
                        }
                    }
                    c.drawText(render, gridLeft.toFloat(), baseline, paint)
                    if (showDateInFooter) {
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, (gridRight - dateW), baseline, paint)
                    }
                }
                else -> {
                    c.drawText(leftText, gridLeft.toFloat(), baseline, paint)
                    if (showDateInFooter) {
                        val dw = paint.measureText(dateText)
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, (gridRight - dw).toFloat(), baseline, paint)
                    }
                }
            }
        } else {
            // Single photo layout
            c.drawBitmap(Bitmap.createScaledBitmap(src, photoW, photoH, true), null, android.graphics.Rect(photoLeft, photoTop, photoLeft + photoW, photoTop + photoH), null)
            // Footer (slightly lower from the image, ~10px more)
            paint.color = getFooterTextColorInt()
            paint.textSize = previewH * fontSize
            paint.isFakeBoldText = true
            val gapBelowImage = (previewH * 0.012f)
            val baseline = (photoTop + photoH + gapBelowImage + 15f)
            when (footerAlign) {
                "center" -> {
                    val totalWidth = paint.measureText(leftText)
                    c.drawText(leftText, (photoLeft + (photoW - totalWidth) / 2f), baseline, paint)
                    if (showDateInFooter) {
                        val dateWidth = paint.measureText(dateText)
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, (photoLeft + photoW - dateWidth), baseline, paint)
                    }
                }
                "right" -> {
                    val combined = if (showDateInFooter) "$leftText   $dateText" else leftText
                    val totalWidth = paint.measureText(combined)
                    c.drawText(combined, (photoLeft + photoW - totalWidth), baseline, paint)
                }
                else -> {
                    c.drawText(leftText, photoLeft.toFloat(), baseline, paint)
                    if (showDateInFooter) {
                        val dateWidth = paint.measureText(dateText)
                        paint.color = getFooterTextColorInt()
                        c.drawText(dateText, (photoLeft + photoW - dateWidth), baseline, paint)
                    }
                }
            }
        }
        return canvas
    }

    private fun showFrameTemplateDialog() {
        val ctx = this
        val scrollView = android.widget.ScrollView(ctx)
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        container.setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), 0)
        scrollView.addView(container)

        // Enable/Disable frame template switch
        val enabledSwitch = android.widget.Switch(ctx).apply {
            text = "Enable frame template"
            isChecked = isFrameTemplateEnabled()
        }
        enabledSwitch.setPadding(0, 0, 0, (16 * resources.displayMetrics.density).toInt())
        container.addView(enabledSwitch)

        // Templates list label
        val templatesLabel = android.widget.TextView(ctx)
        templatesLabel.text = "Frame Templates:"
        templatesLabel.setPadding(0, 0, 0, (8 * resources.displayMetrics.density).toInt())
        container.addView(templatesLabel)

        // Templates list container
        val templatesContainer = android.widget.LinearLayout(ctx)
        templatesContainer.orientation = android.widget.LinearLayout.VERTICAL
        container.addView(templatesContainer)

        // Function to refresh templates list
        fun refreshTemplatesList() {
            templatesContainer.removeAllViews()
            val templates = getFrameTemplates()
            val selectedId = getPrefs().getString(PREF_FRAME_TEMPLATE_SELECTED_ID, null)

            templates.forEachIndexed { index, template ->
                val templateRow = android.widget.LinearLayout(ctx)
                templateRow.orientation = android.widget.LinearLayout.HORIZONTAL
                templateRow.setPadding(0, (4 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())

                // Radio button for selection
                val radio = android.widget.RadioButton(ctx)
                radio.isChecked = template.id == selectedId || (selectedId.isNullOrBlank() && index == 0)
                radio.setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) {
                        setSelectedFrameTemplateId(template.id)
                        // Uncheck all other radios
                        (0 until templatesContainer.childCount).forEach { i ->
                            val row = templatesContainer.getChildAt(i) as? android.widget.LinearLayout
                            row?.getChildAt(0)?.let { if (it != radio && it is android.widget.RadioButton) (it as android.widget.RadioButton).isChecked = false }
                        }
                    }
                }
                templateRow.addView(radio)

                // Template name
                val nameText = android.widget.TextView(ctx)
                nameText.text = template.name
                nameText.setPadding((8 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt(), 0)
                nameText.layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                templateRow.addView(nameText)

                // Edit name button
                val editButton = android.widget.Button(ctx)
                editButton.text = "Edit"
                editButton.layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                )
                editButton.setOnClickListener {
                    val editDialog = android.widget.EditText(ctx)
                    editDialog.setText(template.name)
                    editDialog.setSelection(template.name.length)

                    AlertDialog.Builder(ctx)
                        .setTitle("Edit Template Name")
                        .setView(editDialog)
                        .setPositiveButton("Save") { _, _ ->
                            val newName = editDialog.text.toString().trim()
                            if (newName.isNotEmpty()) {
                                val updatedTemplates = templates.map {
                                    if (it.id == template.id) it.copy(name = newName) else it
                                }
                                saveFrameTemplates(updatedTemplates)
                                refreshTemplatesList()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                templateRow.addView(editButton)

                // Delete button
                val deleteButton = android.widget.Button(ctx)
                deleteButton.text = "Delete"
                deleteButton.layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                )
                deleteButton.setOnClickListener {
                    AlertDialog.Builder(ctx)
                        .setTitle("Delete Template")
                        .setMessage("Are you sure you want to delete \"${template.name}\"?")
                        .setPositiveButton("Delete") { _, _ ->
                            val updatedTemplates = templates.filter { it.id != template.id }
                            saveFrameTemplates(updatedTemplates)
                            // Delete file
                            try {
                                java.io.File(template.path).delete()
                            } catch (_: Exception) {}
                            // Clear selection if deleted template was selected
                            if (template.id == selectedId) {
                                setSelectedFrameTemplateId(updatedTemplates.firstOrNull()?.id)
                            }
                            refreshTemplatesList()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                templateRow.addView(deleteButton)

                templatesContainer.addView(templateRow)
            }
        }

        // Initial refresh
        refreshTemplatesList()

        // Add template button
        val addButton = android.widget.Button(ctx)
        addButton.text = "Add Template"
        addButton.setPadding((16 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
        container.addView(addButton)

        // Info text
        val infoText = android.widget.TextView(ctx)
        infoText.text = "Template should be a PNG image with transparency. It will overlay on all captured photos at 80mm width."
        infoText.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        infoText.setTextColor(android.graphics.Color.parseColor("#666666"))
        infoText.textSize = 12f
        container.addView(infoText)

        val dialog = AlertDialog.Builder(ctx)
            .setTitle("Frame Templates")
            .setView(scrollView)
            .setPositiveButton("OK") { dialog, _ ->
                // Save enabled state
                setFrameTemplateEnabled(enabledSwitch.isChecked)

                // Refresh preview if template is enabled
                if (enabledSwitch.isChecked) {
                    try {
                        composeFinalFrameAfterEdit()
                        createPreviewComposition()?.let { composed ->
                            val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                            val c = Canvas(bordered)
                            val p = android.graphics.Paint().apply {
                                color = android.graphics.Color.parseColor("#000000")
                                style = android.graphics.Paint.Style.STROKE
                                strokeWidth = 4f
                            }
                            c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                            findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
                        }
                    } catch (_: Exception) {}
                }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .create()

        dialog.show()

        addButton.setOnClickListener {
            dialog.dismiss()
            // Store reference to reopen dialog after image selection
            pendingFrameTemplateDialog = dialog
            openFrameTemplatePicker()
        }
    }

    private var pendingFrameTemplateDialog: AlertDialog? = null
    private var currentPrintTemplateId: String? = null // Temporary template ID for current print session

    /**
     * Shows a dialog with frame templates before printing
     */
    private fun showFrameSelectionDialogBeforePrint(printButton: Button) {
        // If frame templates are disabled, proceed directly to print without dialog
        if (!isFrameTemplateEnabled()) {
            proceedWithPrint(printButton, null)
            return
        }

        val templates = getFrameTemplates()

        // If no templates, proceed directly to print
        if (templates.isEmpty()) {
            proceedWithPrint(printButton, null)
            return
        }

        val ctx = this
        val scrollView = android.widget.ScrollView(ctx)
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        val paddingDp = (16 * resources.displayMetrics.density).toInt()
        container.setPadding(paddingDp, paddingDp, paddingDp, 0)
        scrollView.addView(container)

        val titleText = android.widget.TextView(ctx)
        titleText.text = "Select a frame (or no frame):"
        titleText.setPadding(0, 0, 0, (16 * resources.displayMetrics.density).toInt())
        titleText.textSize = 16f
        container.addView(titleText)

        // Calculate item width for 3 per row with 2mm spacing
        val screenWidth = resources.displayMetrics.widthPixels
        val spacingPx = mmToPxLocal(2f, resources.displayMetrics.densityDpi)
        val availableWidth = screenWidth - (paddingDp * 2) - (spacingPx * 2) // 2 gaps between 3 items
        val itemWidth = availableWidth / 3

        // All templates including "No Frame" in grid (3 per row)
        val allOptions = listOf(null) + templates.map { it.id } // null = "No Frame", then all templates

        var currentRow: android.widget.LinearLayout? = null
        allOptions.forEachIndexed { index, templateId ->
            // Create new row every 3 items
            if (index % 3 == 0) {
                currentRow = android.widget.LinearLayout(ctx)
                currentRow!!.orientation = android.widget.LinearLayout.HORIZONTAL
                if (index > 0) {
                    currentRow!!.setPadding(0, spacingPx, 0, 0) // 2mm spacing between rows
                }
                container.addView(currentRow)
            }

            // Template container (vertical layout for image + text)
            val templateContainer = android.widget.LinearLayout(ctx)
            templateContainer.orientation = android.widget.LinearLayout.VERTICAL
            templateContainer.gravity = android.view.Gravity.CENTER
            val layoutParams = android.widget.LinearLayout.LayoutParams(
                itemWidth,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
            // Add spacing between items (but not after last item in row)
            if (index % 3 < 2) {
                layoutParams.setMargins(0, 0, spacingPx, 0)
            }
            templateContainer.layoutParams = layoutParams

            // Template preview image
            val previewImage = android.widget.ImageView(ctx)
            previewImage.layoutParams = android.widget.LinearLayout.LayoutParams(
                itemWidth,
                itemWidth
            )
            previewImage.scaleType = ImageView.ScaleType.CENTER_CROP

            val displayText: String
            if (templateId == null) {
                // No Frame option - show blank/transparent
                displayText = "No Frame"
                previewImage.setImageBitmap(null) // Blank/transparent
                previewImage.setBackgroundColor(android.graphics.Color.parseColor("#F0F0F0")) // Light gray background
            } else {
                // Template option
                val template = templates.find { it.id == templateId }
                displayText = template?.name ?: "Template"
                previewImage.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                try {
                    val templateBitmap = getFrameTemplateBitmap(templateId)
                    if (templateBitmap != null) {
                        previewImage.setImageBitmap(templateBitmap)
                    } else {
                        previewImage.setImageResource(android.R.drawable.ic_menu_gallery)
                    }
                } catch (_: Exception) {
                    previewImage.setImageResource(android.R.drawable.ic_menu_gallery)
                }
            }
            templateContainer.addView(previewImage)

            // Template name (below image)
            val nameText = android.widget.TextView(ctx)
            nameText.text = displayText
            nameText.textSize = 12f
            nameText.gravity = android.view.Gravity.CENTER
            nameText.setPadding(0, (4 * resources.displayMetrics.density).toInt(), 0, 0)
            nameText.maxLines = 2
            nameText.ellipsize = android.text.TextUtils.TruncateAt.END
            templateContainer.addView(nameText)

            templateContainer.setOnClickListener {
                proceedWithPrint(printButton, templateId)
            }

            currentRow!!.addView(templateContainer)
        }

        val dialog = AlertDialog.Builder(ctx)
            .setTitle("Select Frame")
            .setView(scrollView)
            .setNegativeButton("Cancel") { dialog, _ ->
                dialog.dismiss()
            }
            .create()

        dialog.show()
    }

    /**
     * Proceeds with printing using the selected frame template
     */
    private fun proceedWithPrint(printButton: Button, selectedTemplateId: String?) {
        // Set the template ID for this print session
        currentPrintTemplateId = selectedTemplateId

        // Disable the print button to prevent multiple clicks
        printButton.isEnabled = false
        printButton.text = "PRINTING..."

        // Test mode no longer skips the Selphy flow: it runs the same printing page with a
        // simulated job (see [simulateSelphyPrintForTest]) so the screen can be tried without a printer.
        if (isCanonSelphyPhotoMode()) {
            try {
                composeFinalFrameAfterEdit()
            } catch (_: Exception) {
            }
            val selphyBmp = finalCompositedBitmap
            if (selphyBmp == null) {
                currentPrintTemplateId = null
                Toast.makeText(this, "No image to print", Toast.LENGTH_SHORT).show()
                printButton.isEnabled = true
                printButton.text = printActionButtonLabel()
                return
            }
            try {
                val copiesToPrint = if (copiesEnabled) copiesCount else 1
                launchSystemPrintForSelphy4R(selphyBmp, copiesToPrint)
            } catch (e: Exception) {
                Log.e("PhotoPreviewActivity", "Selphy system print: ${e.message}", e)
                currentPrintTemplateId = null
                dismissPrintingProgressOverlay()
                printButton.isEnabled = true
                printButton.text = printActionButtonLabel()
                Toast.makeText(this, "Print failed: ${e.message}", Toast.LENGTH_LONG).show()
                return
            }
            currentPrintTemplateId = null
            // Overlay + disabled PRINT button stay until SelphySystemPrintHelper completes
            return
        }

        getPrefs().edit().putString(PREF_PRINT_TRANSPORT, "usb").apply()
        try { composeFinalFrameAfterEdit() } catch (_: Exception) { }
        val bmp: Bitmap? = finalCompositedBitmap
        if (bmp == null) {
            currentPrintTemplateId = null
            Toast.makeText(this, "No image to print", Toast.LENGTH_SHORT).show()
            printButton.isEnabled = true
            printButton.text = printActionButtonLabel()
            return
        }
        holdPrintIdle()
        GlobalScope.launch(Dispatchers.IO) {
            try {
                val copiesToPrint = if (copiesEnabled) copiesCount else 1
                val printSuccess = printViaUsb(bmp, copiesToPrint, true, true)

                if (printSuccess) {
                    recordPhotoPrint(copiesToPrint)
                }

                if (!printSuccess) {
                    launch(Dispatchers.Main) {
                        releasePrintIdle()
                        currentPrintTemplateId = null
                        printButton.isEnabled = true
                        printButton.text = printActionButtonLabel()
                    }
                    return@launch
                }

                launch(Dispatchers.Main) {
                    currentPrintTemplateId = null
                    printButton.isEnabled = true
                    printButton.text = printActionButtonLabel()
                    afterPrintHandleQrFlow(notifyBluetoothPrintOk = false)
                }
            } catch (e: Exception) {
                Log.e("PhotoPreviewActivity", "Error during print: ${e.message}", e)
                launch(Dispatchers.Main) {
                    releasePrintIdle()
                    currentPrintTemplateId = null
                    printButton.isEnabled = true
                    printButton.text = printActionButtonLabel()
                    Toast.makeText(this@PhotoPreviewActivity, "Print error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showFooterEditorDialog() {
        val ctx = this
        // Create ScrollView first, then container inside it
        val scrollView = android.widget.ScrollView(ctx)
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        container.setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), 0)
        // Add container to ScrollView immediately
        scrollView.addView(container, android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // Footer type selection (Text or Image) - show first
        val typeLabel = android.widget.TextView(ctx)
        typeLabel.text = "Footer Type:"
        typeLabel.setPadding(0, 0, 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(typeLabel)

        val typeOptions = arrayOf("Text", "Image")
        val typeSpinner = android.widget.Spinner(ctx)
        val typeAdapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_item, typeOptions)
        typeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        typeSpinner.adapter = typeAdapter
        typeSpinner.setSelection(if (footerType == "image") 1 else 0)
        container.addView(typeSpinner)

        // Text enable/disable (only shown when Text type is selected)
        val textSwitch = android.widget.Switch(ctx).apply { text = "Enable footer text"; isChecked = footerLeftTextPrint.isNotBlank() }
        container.addView(textSwitch)

        val leftInput = android.widget.EditText(ctx)
        leftInput.hint = "Footer text"
        leftInput.setText(footerLeftTextPrint)
        container.addView(leftInput)

        val dateSwitch = android.widget.Switch(ctx).apply { text = "Show date"; isChecked = showDateInFooter }
        container.addView(dateSwitch)

        // Alignment options (Left / Center / Right) (only shown when Text type is selected)
        val alignRow = android.widget.LinearLayout(ctx)
        alignRow.orientation = android.widget.LinearLayout.HORIZONTAL
        alignRow.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        val leftRadio = android.widget.RadioButton(ctx).apply { text = "Left" }
        val centerRadio = android.widget.RadioButton(ctx).apply { text = "Center" }
        val rightRadio = android.widget.RadioButton(ctx).apply { text = "Right" }
        val group = android.widget.RadioGroup(ctx)
        group.orientation = android.widget.LinearLayout.HORIZONTAL
        group.addView(leftRadio)
        group.addView(centerRadio)
        group.addView(rightRadio)
        when (footerAlign) {
            "center" -> group.check(centerRadio.id)
            "right" -> group.check(rightRadio.id)
            else -> group.check(leftRadio.id)
        }
        alignRow.addView(group)
        container.addView(alignRow)

        val fontRow = android.widget.LinearLayout(ctx)
        fontRow.orientation = android.widget.LinearLayout.HORIZONTAL
        fontRow.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        val label = android.widget.TextView(ctx)
        label.text = "Font size: ${(footerFontSize * 100).toInt()}%"
        val minus = android.widget.Button(ctx).apply { text = "-" }
        val plus = android.widget.Button(ctx).apply { text = "+" }
        fontRow.addView(label)
        fontRow.addView(minus)
        fontRow.addView(plus)
        container.addView(fontRow)

        // Font family - searchable list + upload
        val fontFamilyLabel = android.widget.TextView(ctx).apply { text = "Font family:" }
        fontFamilyLabel.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(fontFamilyLabel)
        val allFonts = getAvailableFonts().sortedBy { it.first.lowercase() }  // A-Z when no filter
        val fontDisplayNames = allFonts.map { it.first }.toTypedArray()
        val fontStorageKeys = allFonts.map { it.second }.toTypedArray()
        val fontFamilyInput = android.widget.AutoCompleteTextView(ctx).apply {
            setText(getFooterFontDisplayName())
            hint = "Click to show all fonts"
            setPadding((8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
            threshold = 0  // Show all fonts on first click (no typing required)
            setDropDownHeight((350 * resources.displayMetrics.density).toInt())  // Scrollable dropdown
        }
        footerEditorFontInput = fontFamilyInput
        val fontAdapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_dropdown_item_1line, fontDisplayNames)
        fontFamilyInput.setAdapter(fontAdapter)
        fontFamilyInput.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) fontFamilyInput.post { fontFamilyInput.showDropDown() } }
        fontFamilyInput.setOnClickListener { fontFamilyInput.post { fontFamilyInput.showDropDown() } }
        fontFamilyInput.setOnItemClickListener { _, _, position, _ ->
            if (position in fontStorageKeys.indices) {
                footerFontFamily = fontStorageKeys[position]
            }
        }
        container.addView(fontFamilyInput)
        val uploadFontButton = android.widget.Button(ctx).apply {
            text = "Upload font (.ttf/.otf)"
            setPadding((12 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (12 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
        }
        container.addView(uploadFontButton)

        // Color - dropdown of hex codes (click to show all), or type custom hex
        val colorLabel = android.widget.TextView(ctx).apply { text = "Text color (hex):" }
        colorLabel.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(colorLabel)
        val colorPresets = arrayOf(
            "#0000FF Blue", "#000000 Black", "#00FFFF Cyan", "#008000 Green",
            "#808080 Gray", "#FF00FF Magenta", "#FFA500 Orange", "#800080 Purple",
            "#FF0000 Red", "#C0C0C0 Silver", "#FFFFFF White", "#FFD700 Gold"
        ).sortedBy { it.substringAfter(" ").lowercase() }  // A-Z by color name when no filter
        val colorInput = android.widget.AutoCompleteTextView(ctx).apply {
            setText(if (footerTextColor.matches(Regex("^#[0-9A-Fa-f]{6}$"))) footerTextColor else "#000000")
            hint = "Click for hex codes or type custom"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or android.text.InputType.TYPE_CLASS_TEXT
            setPadding((8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
            threshold = 0  // Show all colors on first click
            setDropDownHeight((280 * resources.displayMetrics.density).toInt())  // Scrollable dropdown
        }
        val colorAdapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_dropdown_item_1line, colorPresets.toTypedArray())
        colorInput.setAdapter(colorAdapter)
        colorInput.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) colorInput.post { colorInput.showDropDown() } }
        colorInput.setOnClickListener { colorInput.post { colorInput.showDropDown() } }
        colorInput.setOnItemClickListener { parent, _, position, _ ->
            val s = (parent?.getItemAtPosition(position) as? String) ?: return@setOnItemClickListener
            val hex = s.take(7).takeIf { it.matches(Regex("^#[0-9A-Fa-f]{6}$")) }
            if (hex != null) {
                colorInput.setText(hex)
                footerTextColor = hex
            }
        }
        val colorRow = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }
        colorRow.addView(colorInput)
        container.addView(colorRow)

        // Footer image upload button (only shown when Image type is selected)
        val imageSelectionLabel = android.widget.TextView(ctx)
        imageSelectionLabel.text = "Footer Image:"
        imageSelectionLabel.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(imageSelectionLabel)

        val uploadImageButton = android.widget.Button(ctx)
        val currentPath = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
        uploadImageButton.text = if (currentPath.isNullOrBlank()) "Upload Footer Image" else "Change Footer Image"
        uploadImageButton.setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt())
        container.addView(uploadImageButton)

        // Info text explaining automatic sizing (only shown when Image type is selected)
        val infoText = android.widget.TextView(ctx)
        infoText.text = "Footer will automatically use 80mm width and maintain aspect ratio"
        infoText.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        infoText.setTextColor(android.graphics.Color.parseColor("#666666"))
        infoText.textSize = 12f
        container.addView(infoText)

        // QR code below footer option (shown for both text and image footer types)
        val qrCodeBelowFooterSwitch = android.widget.Switch(ctx).apply {
            text = "Add QR code below footer"
            isChecked = qrCodeBelowFooter
        }
        qrCodeBelowFooterSwitch.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
        container.addView(qrCodeBelowFooterSwitch)

        // Update visibility based on footer type
        fun updateControlsVisibility() {
            val isImageType = typeSpinner.selectedItemPosition == 1
            // Show image controls only when Image type is selected
            imageSelectionLabel.visibility = if (isImageType) View.VISIBLE else View.GONE
            uploadImageButton.visibility = if (isImageType) View.VISIBLE else View.GONE
            infoText.visibility = if (isImageType) View.VISIBLE else View.GONE
            // Show text controls only when Text type is selected
            textSwitch.visibility = if (isImageType) View.GONE else View.VISIBLE
            leftInput.visibility = if (isImageType) View.GONE else View.VISIBLE
            dateSwitch.visibility = if (isImageType) View.GONE else View.VISIBLE
            alignRow.visibility = if (isImageType) View.GONE else View.VISIBLE
            fontRow.visibility = if (isImageType) View.GONE else View.VISIBLE
            fontFamilyLabel.visibility = if (isImageType) View.GONE else View.VISIBLE
            fontFamilyInput.visibility = if (isImageType) View.GONE else View.VISIBLE
            uploadFontButton.visibility = if (isImageType) View.GONE else View.VISIBLE
            colorLabel.visibility = if (isImageType) View.GONE else View.VISIBLE
            colorRow.visibility = if (isImageType) View.GONE else View.VISIBLE
        }
        updateControlsVisibility()

        val preview = android.widget.ImageView(ctx)
        preview.adjustViewBounds = true
        container.addView(preview)

        fun refresh() {
            // Update button text
            val path = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
            uploadImageButton.text = if (path.isNullOrBlank()) "Upload Footer Image" else "Change Footer Image"

            // Use the final composed bitmap for preview instead of buildFooterPreviewBitmap
            val txt = if (textSwitch.isChecked) leftInput.text.toString() else ""
            val dateTxt = if (dateSwitch.isChecked) printDateText else ""

            // Temporarily update footer settings for preview
            val originalText = footerLeftTextPrint
            val originalDate = showDateInFooter
            val originalAlign = footerAlign
            val originalFontFamily = footerFontFamily
            val originalColor = footerTextColor
            val originalType = footerType
            val originalWidth = footerWidthMm
            val originalHeight = footerHeightMm
            val originalQrBelowFooter = qrCodeBelowFooter

            footerLeftTextPrint = txt
            footerFontFamily = allFonts.find { it.first.equals(fontFamilyInput.text.toString().trim(), ignoreCase = true) }?.second ?: footerFontFamily
            footerTextColor = colorInput.text.toString().trim().takeIf { it.matches(Regex("^#?[0-9A-Fa-f]{6}$")) }?.let { if (it.startsWith("#")) it else "#$it" } ?: "#000000"
            showDateInFooter = dateSwitch.isChecked
            footerAlign = when (group.checkedRadioButtonId) {
                centerRadio.id -> "center"
                rightRadio.id -> "right"
                else -> "left"
            }
            footerType = if (typeSpinner.selectedItemPosition == 1) "image" else "text"
            qrCodeBelowFooter = qrCodeBelowFooterSwitch.isChecked

            // If image type, calculate dimensions automatically
            if (footerType == "image") {
                val aspectRatio: Float? = run {
                    val path = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
                    if (!path.isNullOrBlank()) {
                        try {
                            val f = java.io.File(path)
                            if (f.exists()) {
                                val bmp = BitmapFactory.decodeFile(f.absolutePath)
                                if (bmp != null) {
                                    return@run bmp.width.toFloat() / bmp.height.toFloat()
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    null
                }

                val autoWidth = 80f // Always 80mm width
                val autoHeight = if (aspectRatio != null) {
                    val calculatedHeight = 80f / aspectRatio
                    calculatedHeight.coerceAtLeast(1f) // Only ensure minimum 1mm, no maximum limit
                } else {
                    8.2f // Default height
                }
                footerWidthMm = autoWidth
                footerHeightMm = autoHeight
            }

            // Generate preview bitmap - use composeFinalFrameAfterEdit for accurate preview
            try {
                composeFinalFrameAfterEdit()
                val previewBitmap = finalCompositedBitmap
                if (previewBitmap != null) {
                    preview.setImageBitmap(previewBitmap)
                }

                // Also update main preview with temporary settings (before restoring)
                createPreviewComposition()?.let { composed ->
                    val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                    val c = Canvas(bordered)
                    val p = android.graphics.Paint().apply {
                        color = android.graphics.Color.parseColor("#000000")
                        style = android.graphics.Paint.Style.STROKE
                        strokeWidth = 4f
                    }
                    c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                    findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            // Restore original settings
            footerLeftTextPrint = originalText
            showDateInFooter = originalDate
            footerAlign = originalAlign
            footerFontFamily = originalFontFamily
            footerTextColor = originalColor
            footerType = originalType
            footerWidthMm = originalWidth
            footerHeightMm = originalHeight
            qrCodeBelowFooter = originalQrBelowFooter
        }
        refresh()

        textSwitch.setOnCheckedChangeListener { _, _ -> refresh() }
        dateSwitch.setOnCheckedChangeListener { _, _ -> refresh() }
        group.setOnCheckedChangeListener { _, _ -> refresh() }
        qrCodeBelowFooterSwitch.setOnCheckedChangeListener { _, _ -> refresh() }
        typeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                updateControlsVisibility()
                refresh()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        fontFamilyInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val match = allFonts.find { it.first.equals(s?.toString()?.trim(), ignoreCase = true) }
                if (match != null) footerFontFamily = match.second
                refresh()
            }
        })
        fontFamilyInput.setOnItemClickListener { _, _, position, _ ->
            if (position in fontStorageKeys.indices) {
                footerFontFamily = fontStorageKeys[position]
                refresh()
            }
        }
        colorInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val raw = s?.toString()?.trim() ?: ""
                val hex = raw.takeIf { it.matches(Regex("^#?[0-9A-Fa-f]{6}$")) }?.let { if (it.startsWith("#")) it else "#$it" }
                if (hex != null) footerTextColor = hex
                refresh()
            }
        })

        uploadImageButton.setOnClickListener {
            footerEditorRefresh = { refresh() }
            openFooterImagePicker()
        }
        uploadFontButton.setOnClickListener {
            footerEditorRefresh = { refresh() }
            openFooterFontPicker()
        }
        leftInput.addTextChangedListener(object: android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refresh() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        minus.setOnClickListener {
            footerFontSize = (footerFontSize - 0.005f).coerceAtLeast(0.02f)
            label.text = "Font size: ${(footerFontSize * 100).toInt()}%"
            refresh()
        }
        plus.setOnClickListener {
            footerFontSize = (footerFontSize + 0.005f).coerceAtMost(0.06f)
            label.text = "Font size: ${(footerFontSize * 100).toInt()}%"
            refresh()
        }

        footerEditorDialog = AlertDialog.Builder(ctx)
            .setTitle("Edit footer")
            .setView(scrollView)
            .setPositiveButton("Save") { d, _ ->
                val enabledNow = textSwitch.isChecked
                footerLeftTextPrint = if (enabledNow) leftInput.text.toString() else ""
                showDateInFooter = dateSwitch.isChecked
                // Update alignment from radio group selection
                footerAlign = when (group.checkedRadioButtonId) {
                    centerRadio.id -> "center"
                    rightRadio.id -> "right"
                    else -> "left"
                }
                footerFontFamily = allFonts.find { it.first.equals(fontFamilyInput.text.toString().trim(), ignoreCase = true) }?.second ?: footerFontFamily
                footerTextColor = colorInput.text.toString().trim().takeIf { it.matches(Regex("^#?[0-9A-Fa-f]{6}$")) }?.let { if (it.startsWith("#")) it else "#$it" } ?: "#000000"

                // Handle footer type
                footerType = if (typeSpinner.selectedItemPosition == 1) "image" else "text"

                // Automatically calculate and save dimensions if image type
                if (footerType == "image") {
                    val aspectRatio: Float? = run {
                        val path = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
                        if (!path.isNullOrBlank()) {
                            try {
                                val f = java.io.File(path)
                                if (f.exists()) {
                                    val bmp = BitmapFactory.decodeFile(f.absolutePath)
                                    if (bmp != null) {
                                        return@run bmp.width.toFloat() / bmp.height.toFloat()
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                        null
                    }

                    val autoWidth = 80f // Always 80mm width
                    val autoHeight = if (aspectRatio != null) {
                        val calculatedHeight = 80f / aspectRatio
                        calculatedHeight.coerceIn(1f, 50f)
                    } else {
                        8.2f // Default height
                    }

                    footerWidthMm = autoWidth
                    footerHeightMm = autoHeight
                }

                qrCodeBelowFooter = qrCodeBelowFooterSwitch.isChecked

                getPrefs().edit()
                    .putBoolean(PREF_FOOTER_TEXT_ENABLED, enabledNow)
                    .putString(PREF_FOOTER_TEXT, footerLeftTextPrint)
                    .putFloat(PREF_FOOTER_FONT, footerFontSize)
                    .putString(PREF_FOOTER_FONT_FAMILY, footerFontFamily)
                    .putString(PREF_FOOTER_COLOR, footerTextColor)
                    .putBoolean(PREF_SHOW_DATE, showDateInFooter)
                    .putString(PREF_FOOTER_ALIGN, footerAlign)
                    .putString(PREF_FOOTER_TYPE, footerType)
                    .putFloat(PREF_FOOTER_WIDTH_MM, footerWidthMm)
                    .putFloat(PREF_FOOTER_HEIGHT_MM, footerHeightMm)
                    .putBoolean(PREF_QR_CODE_BELOW_FOOTER, qrCodeBelowFooter)
                    .apply()

                refreshFooterPreviewUI()
                composeFinalFrameAfterEdit()
                // Refresh main preview with updated settings
                try {
                    createPreviewComposition()?.let { composed ->
                        val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                        val c = Canvas(bordered)
                        val p = android.graphics.Paint().apply {
                            color = android.graphics.Color.parseColor("#000000")
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = 4f
                        }
                        c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                        findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
                    }
                } catch (_: Exception) {}
                footerEditorDialog = null
                footerEditorRefresh = null
                footerEditorFontInput = null
                d.dismiss()
            }
            .setNegativeButton("Cancel") { d, _ ->
                footerEditorDialog = null
                footerEditorRefresh = null
                footerEditorFontInput = null
                d.dismiss()
            }
            .show()

        // Update button text when image is uploaded
        val updateButtonText = {
            val path = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
            uploadImageButton.text = if (path.isNullOrBlank()) "Upload Footer Image" else "Change Footer Image"
        }
        updateButtonText()
    }

    private fun showFooterImageEditorDialog() {
        val ctx = this
        // Create ScrollView first, then container inside it
        val scrollView = android.widget.ScrollView(ctx)
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        container.setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), 0)

        // Add container to ScrollView
        scrollView.addView(container, android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // Footer type selection
        val typeLabel = android.widget.TextView(ctx)
        typeLabel.text = "Footer Type:"
        typeLabel.setPadding(0, 0, 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(typeLabel)

        val typeOptions = arrayOf("Text", "Image")
        val typeSpinner = android.widget.Spinner(ctx)
        val typeAdapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_item, typeOptions)
        typeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        typeSpinner.adapter = typeAdapter
        typeSpinner.setSelection(if (footerType == "image") 1 else 0)
        container.addView(typeSpinner)

        // Footer image selection
        val imageSelectionLabel = android.widget.TextView(ctx)
        imageSelectionLabel.text = "Footer Image:"
        imageSelectionLabel.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(imageSelectionLabel)

        val imageOptions = arrayOf("No footer image", "Choose from gallery")
        val imageSpinner = android.widget.Spinner(ctx)
        val adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_item, imageOptions)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        imageSpinner.adapter = adapter
        val currentPath = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
        imageSpinner.setSelection(if (currentPath.isNullOrBlank()) 0 else 1)
        container.addView(imageSpinner)

        // Info text explaining automatic sizing
        val infoText = android.widget.TextView(ctx)
        infoText.text = "Footer will automatically use 80mm width and maintain aspect ratio"
        infoText.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        infoText.setTextColor(android.graphics.Color.parseColor("#666666"))
        infoText.textSize = 12f
        container.addView(infoText)

        // Preview ImageView
        val preview = android.widget.ImageView(ctx)
        preview.adjustViewBounds = true
        preview.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, 0)
        container.addView(preview)

        // Define refresh function - creates preview with automatic 80mm width
        fun refresh() {
            // Get aspect ratio of uploaded footer image (if exists)
            val aspectRatio: Float? = run {
                val path = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
                if (!path.isNullOrBlank()) {
                    try {
                        val f = java.io.File(path)
                        if (f.exists()) {
                            val bmp = BitmapFactory.decodeFile(f.absolutePath)
                            if (bmp != null) {
                                return@run bmp.width.toFloat() / bmp.height.toFloat()
                            }
                        }
                    } catch (_: Exception) {}
                }
                null
            }

            // Calculate height from aspect ratio (80mm width)
            val autoHeight = if (aspectRatio != null) {
                val calculatedHeight = 80f / aspectRatio
                calculatedHeight.coerceIn(1f, 50f)
            } else {
                // Default aspect ratio if no image
                8.2f
            }

            // Temporarily update footer settings for preview
            val originalType = footerType
            val originalWidth = footerWidthMm
            val originalHeight = footerHeightMm

            // Update footer settings temporarily for preview
            footerType = if (typeSpinner.selectedItemPosition == 1) "image" else "text"
            footerWidthMm = 80f // Always 80mm width
            footerHeightMm = autoHeight // Auto-calculated height

            // Generate preview using composeFinalFrameAfterEdit to show footer image
            try {
                composeFinalFrameAfterEdit()
                val previewBitmap = finalCompositedBitmap
                if (previewBitmap != null) {
                    preview.setImageBitmap(previewBitmap)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            // Restore original settings immediately (so main screen is not affected)
            footerType = originalType
            footerWidthMm = originalWidth
            footerHeightMm = originalHeight
        }

        // Update preview when image selection changes
        imageSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                if (position == 1 && currentPath.isNullOrBlank()) {
                    openFooterImagePicker()
                }
                refresh()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        // Update preview when type changes
        typeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                refresh()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        // Initial refresh
        refresh()

        AlertDialog.Builder(ctx)
            .setTitle("Edit footer")
            .setView(scrollView)
            .setPositiveButton("Save") { d, _ ->
                // Handle image selection
                when (imageSpinner.selectedItemPosition) {
                    0 -> setFooterImagePath(null)
                    1 -> {
                        // If switching to gallery but no image selected yet, open picker
                        if (currentPath.isNullOrBlank()) {
                            openFooterImagePicker()
                        }
                    }
                }

                // Automatically calculate and save dimensions based on aspect ratio
                val aspectRatio: Float? = run {
                    val path = getPrefs().getString(PREF_FOOTER_IMAGE_PATH, null)
                    if (!path.isNullOrBlank()) {
                        try {
                            val f = java.io.File(path)
                            if (f.exists()) {
                                val bmp = BitmapFactory.decodeFile(f.absolutePath)
                                if (bmp != null) {
                                    return@run bmp.width.toFloat() / bmp.height.toFloat()
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    null
                }

                val autoWidth = 80f // Always 80mm width
                val autoHeight = if (aspectRatio != null) {
                    val calculatedHeight = 80f / aspectRatio
                    calculatedHeight.coerceIn(1f, 50f)
                } else {
                    // Default height if no image
                    8.2f
                }

                // Update global variables and save to preferences
                footerWidthMm = autoWidth
                footerHeightMm = autoHeight
                footerType = if (typeSpinner.selectedItemPosition == 1) "image" else "text"
                getPrefs().edit()
                    .putFloat(PREF_FOOTER_WIDTH_MM, footerWidthMm)
                    .putFloat(PREF_FOOTER_HEIGHT_MM, footerHeightMm)
                    .putString(PREF_FOOTER_TYPE, footerType)
                    .apply()

                Toast.makeText(ctx, "Footer settings saved", Toast.LENGTH_SHORT).show()

                // Update the final composed frame for printing
                try {
                    composeFinalFrameAfterEdit()
                } catch (_: Exception) {}

                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Choose Image") { _, _ ->
                openFooterImagePicker()
            }
            .show()
    }

    private fun createPreviewCompositionWithCustomFooter(customWidth: Float, customHeight: Float): Bitmap? {
        // This will be similar to createPreviewCompositionWithCustomHeader but for footer
        // For now, return createPreviewComposition() - we'll update footer drawing code separately
        return createPreviewComposition()
    }

    private fun showHeaderEditorDialog() {
        val ctx = this
        // Create ScrollView first, then container inside it
        val scrollView = android.widget.ScrollView(ctx)
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        container.setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), 0)

        // Add container to ScrollView
        scrollView.addView(container, android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val currentPath = getPrefs().getString(PREF_HEADER_IMAGE_PATH, null)
        val isGalleryImage = !currentPath.isNullOrBlank()

        // Upload Header Image button
        val uploadButton = android.widget.Button(ctx)
        uploadButton.text = if (isGalleryImage) "Change Header Image" else "Upload Header Image"
        uploadButton.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
        uploadButton.setOnClickListener {
            // Dismiss dialog before opening image picker (will be reopened in onActivityResult)
            headerEditorDialog?.dismiss()
            openHeaderImagePicker()
        }
        container.addView(uploadButton)

        // Show "Use Default Header" button below upload button if gallery image is selected
        val useDefaultButton = android.widget.Button(ctx)
        useDefaultButton.text = "Use Default Header"
        useDefaultButton.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
        if (isGalleryImage) {
            container.addView(useDefaultButton)
        }

        // Info text explaining automatic sizing
        val infoText = android.widget.TextView(ctx)
        infoText.text = "Header will automatically use 80mm width and maintain aspect ratio"
        infoText.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
        infoText.setTextColor(android.graphics.Color.parseColor("#666666"))
        infoText.textSize = 12f
        container.addView(infoText)

        // Preview ImageView
        val preview = android.widget.ImageView(ctx)
        preview.adjustViewBounds = true
        preview.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, 0)
        container.addView(preview)

        // Define refresh function - creates preview with automatic 80mm width
        fun refresh() {
            // Get aspect ratio of uploaded header image (if exists)
            val aspectRatio: Float? = run {
                val path = getPrefs().getString(PREF_HEADER_IMAGE_PATH, null)
                if (!path.isNullOrBlank()) {
                    try {
                        val f = java.io.File(path)
                        if (f.exists()) {
                            val bmp = BitmapFactory.decodeFile(f.absolutePath)
                            if (bmp != null) {
                                return@run bmp.width.toFloat() / bmp.height.toFloat()
                            }
                        }
                    } catch (_: Exception) {}
                }
                null
            }

            // Calculate height from aspect ratio (80mm width)
            val autoHeight = if (aspectRatio != null) {
                val calculatedHeight = 80f / aspectRatio
                calculatedHeight.coerceAtLeast(1f) // Only ensure minimum 1mm, no maximum limit
            } else {
                // Default logo aspect ratio
                val logo = getHeaderBitmap()
                val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
                (80f / logoAspectRatio).coerceAtLeast(1f) // Only ensure minimum 1mm, no maximum limit
            }

            // Temporarily update header settings for preview
            val originalHeaderWidth = headerWidthMm
            val originalHeaderHeight = headerHeightMm

            headerWidthMm = 80f // Always 80mm width
            headerHeightMm = autoHeight // Auto-calculated height

            // Create a preview composition using composeFinalFrameAfterEdit to show footer as well
            try {
                composeFinalFrameAfterEdit()
                val previewBitmap = finalCompositedBitmap
                if (previewBitmap != null) {
                    preview.setImageBitmap(previewBitmap)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            // Restore original header settings
            headerWidthMm = originalHeaderWidth
            headerHeightMm = originalHeaderHeight
        }

        // Function to update button visibility and refresh preview
        fun updateButtons() {
            val path = getPrefs().getString(PREF_HEADER_IMAGE_PATH, null)
            val isGallery = !path.isNullOrBlank()

            // Update upload button text
            uploadButton.text = if (isGallery) "Change Header Image" else "Upload Header Image"

            // Show/hide use default header button
            if (isGallery && useDefaultButton.parent == null) {
                // Find position after upload button
                val uploadIndex = container.indexOfChild(uploadButton)
                container.addView(useDefaultButton, uploadIndex + 1)
            } else if (!isGallery && useDefaultButton.parent != null) {
                container.removeView(useDefaultButton)
            }

            // Refresh preview
            refresh()
        }

        // Set up use default button click listener (after updateButtons is defined)
        useDefaultButton.setOnClickListener {
            setHeaderImagePath(null)
            updateButtons()
        }

        // Initial refresh
        refresh()

        val dialog = AlertDialog.Builder(ctx)
            .setTitle("Edit header")
            .setView(scrollView)
            .setPositiveButton("Save") { d, _ ->
                // Save current state (image path is already saved when selected)
                // If no image path, use default logo
                if (currentPath.isNullOrBlank()) {
                    setHeaderImagePath(null)
                }

                // Temporarily update header settings for save
                val originalHeaderWidth = headerWidthMm
                val originalHeaderHeight = headerHeightMm

                // Automatically calculate and save dimensions based on aspect ratio
                val aspectRatio: Float? = run {
                    val path = getPrefs().getString(PREF_HEADER_IMAGE_PATH, null)
                    if (!path.isNullOrBlank()) {
                        try {
                            val f = java.io.File(path)
                            if (f.exists()) {
                                val bmp = BitmapFactory.decodeFile(f.absolutePath)
                                if (bmp != null) {
                                    return@run bmp.width.toFloat() / bmp.height.toFloat()
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    null
                }

                val autoWidth = 80f // Always 80mm
                val autoHeight = if (aspectRatio != null) {
                    val calculatedHeight = 80f / aspectRatio
                    calculatedHeight.coerceAtLeast(1f) // Only ensure minimum 1mm, no maximum limit
                } else {
                    // Default logo aspect ratio
                    val logo = getHeaderBitmap()
                    val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
                    (80f / logoAspectRatio).coerceAtLeast(1f) // Only ensure minimum 1mm, no maximum limit
                }

                headerWidthMm = autoWidth
                headerHeightMm = autoHeight

                // Update global variables and save to preferences
                getPrefs().edit()
                    .putFloat(PREF_HEADER_WIDTH_MM, headerWidthMm)
                    .putFloat(PREF_HEADER_HEIGHT_MM, headerHeightMm)
                    .apply()

                Toast.makeText(ctx, "Header settings saved", Toast.LENGTH_SHORT).show()

                // Update the final composed frame for printing
                try {
                    composeFinalFrameAfterEdit()
                    // Also update main preview with updated header and footer
                    createPreviewComposition()?.let { composed ->
                        val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                        val c = Canvas(bordered)
                        val p = android.graphics.Paint().apply {
                            color = android.graphics.Color.parseColor("#000000")
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = 4f
                        }
                        c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                        findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
                    }
                } catch (_: Exception) {}

                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .create()

        // Store dialog and refresh callback for onActivityResult
        headerEditorDialog = dialog
        headerEditorRefresh = { updateButtons() }

        dialog.show()
    }

    private fun showOptionsDialog() {
        try {
            val qrEnabled = getPrefs().getBoolean(PREF_QR_CODE_ENABLED, true)
            val options = arrayOf(
                "Adjust print",
                "Edit footer",
                "Edit header",
                "Select printer",
                if (qrEnabled) "Disable QR code" else "Enable QR code",
                "Print Copies",
            )
            AlertDialog.Builder(this@PhotoPreviewActivity)
                .setTitle("Options")
                .setItems(options) { _, which ->
                    try {
                        when (which) {
                            0 -> showPrintTuningDialog()
                            1 -> showFooterEditorDialog()
                            2 -> showHeaderEditorDialog()
                            3 -> {
                                getPrefs().edit().putString(PREF_PRINT_TRANSPORT, "usb").apply()
                                promptSelectUsbPrinter()
                            }
                            4 -> {
                                val currentValue = getPrefs().getBoolean(PREF_QR_CODE_ENABLED, true)
                                getPrefs().edit().putBoolean(PREF_QR_CODE_ENABLED, !currentValue).apply()
                                Toast.makeText(
                                    this@PhotoPreviewActivity,
                                    if (!currentValue) "QR code enabled" else "QR code disabled",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            5 -> showPrintCopiesDialog()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                        Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                .show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Error opening options: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showFooterEditDialog(onConfirm: () -> Unit) {
        val ctx = this
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        val pad = (16 * resources.displayMetrics.density).toInt()
        container.setPadding(pad, pad, pad, 0)

        val leftInput = android.widget.EditText(ctx)
        leftInput.hint = "Left text"
        leftInput.setText(footerLeftTextPrint)
        // Enforce max length for left text (25 characters)
        leftInput.filters = arrayOf(android.text.InputFilter.LengthFilter(25))
        container.addView(leftInput)

        // Date toggle
        val dateSwitch = android.widget.Switch(ctx)
        dateSwitch.text = "Show date"
        dateSwitch.isChecked = showDateInFooter
        container.addView(dateSwitch)

        // Alignment options
        val alignRow = android.widget.LinearLayout(ctx)
        alignRow.orientation = android.widget.LinearLayout.HORIZONTAL
        alignRow.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        val leftRadio = android.widget.RadioButton(ctx).apply { text = "Left" }
        val centerRadio = android.widget.RadioButton(ctx).apply { text = "Center" }
        val rightRadio = android.widget.RadioButton(ctx).apply { text = "Right" }
        val group = android.widget.RadioGroup(ctx)
        group.orientation = android.widget.LinearLayout.HORIZONTAL
        group.addView(leftRadio)
        group.addView(centerRadio)
        group.addView(rightRadio)
        when (footerAlign) {
            "center" -> group.check(centerRadio.id)
            "right" -> group.check(rightRadio.id)
            else -> group.check(leftRadio.id)
        }
        alignRow.addView(group)
        container.addView(alignRow)

        // Font size controls
        val fontSizeRow = android.widget.LinearLayout(ctx)
        fontSizeRow.orientation = android.widget.LinearLayout.HORIZONTAL
        fontSizeRow.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)

        val fontSizeLabel = android.widget.TextView(ctx)
        fontSizeLabel.text = "Font size: ${(footerFontSize * 100).toInt()}%"
        fontSizeLabel.setPadding(0, 0, (8 * resources.displayMetrics.density).toInt(), 0)

        val minusBtn = android.widget.Button(ctx)
        minusBtn.text = "-"
        minusBtn.layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 0.2f)

        val plusBtn = android.widget.Button(ctx)
        plusBtn.text = "+"
        plusBtn.layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 0.2f)

        fontSizeRow.addView(fontSizeLabel)
        fontSizeRow.addView(minusBtn)
        fontSizeRow.addView(plusBtn)
        container.addView(fontSizeRow)

        val preview = android.widget.ImageView(ctx)
        preview.adjustViewBounds = true
        container.addView(preview)

        fun refreshPreview() {
            // Use the final composed bitmap for preview instead of buildFooterPreviewBitmap
            val txt = leftInput.text.toString()

            // Temporarily update footer settings for preview
            val originalText = footerLeftTextPrint
            val originalDate = showDateInFooter
            val originalAlign = footerAlign
            footerLeftTextPrint = txt
            showDateInFooter = dateSwitch.isChecked
            footerAlign = when (group.checkedRadioButtonId) {
                centerRadio.id -> "center"
                rightRadio.id -> "right"
                else -> "left"
            }

            // Generate preview bitmap with logo on top (for preview only)
            try {
                val previewBitmap = createPreviewComposition()
                if (previewBitmap != null) {
                    preview.setImageBitmap(previewBitmap)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            // Restore original settings
            footerLeftTextPrint = originalText
            showDateInFooter = originalDate
            footerAlign = originalAlign
        }
        refreshPreview()

        leftInput.addTextChangedListener(object: android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refreshPreview() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        dateSwitch.setOnCheckedChangeListener { _, _ ->
            showDateInFooter = dateSwitch.isChecked
            refreshPreview()
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            footerAlign = when (checkedId) {
                centerRadio.id -> "center"
                rightRadio.id -> "right"
                else -> "left"
            }
            refreshPreview()
        }

        minusBtn.setOnClickListener {
            footerFontSize = (footerFontSize - 0.005f).coerceAtLeast(0.02f)
            fontSizeLabel.text = "Font size: ${(footerFontSize * 100).toInt()}%"
            refreshPreview()
        }

        plusBtn.setOnClickListener {
            footerFontSize = (footerFontSize + 0.005f).coerceAtMost(0.06f)
            fontSizeLabel.text = "Font size: ${(footerFontSize * 100).toInt()}%"
            refreshPreview()
        }

        AlertDialog.Builder(ctx)
            .setTitle("Edit footer")
            .setView(container)
            .setPositiveButton("Print") { d, _ ->
                footerLeftTextPrint = leftInput.text.toString().ifBlank { "The Receipt Photobooth" }
                showDateInFooter = dateSwitch.isChecked
                footerAlign = when (group.checkedRadioButtonId) {
                    centerRadio.id -> "center"
                    rightRadio.id -> "right"
                    else -> "left"
                }
                savePrintTuning()
                // Save alignment to SharedPreferences
                getPrefs().edit()
                    .putString(PREF_FOOTER_ALIGN, footerAlign)
                    .apply()
                // Update on-screen preview as well
                refreshFooterPreviewUI()
                // Recompose final bitmap so print preview shows latest footer
                composeFinalFrameAfterEdit()
                // Refresh main preview with updated settings
                try {
                    createPreviewComposition()?.let { composed ->
                        val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                        val c = Canvas(bordered)
                        val p = android.graphics.Paint().apply {
                            color = android.graphics.Color.parseColor("#000000")
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = 4f
                        }
                        c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                        findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
                    }
                } catch (_: Exception) {}
                // Font size is already updated in footerFontSize
                // Date/time remains unchanged
                d.dismiss()
                onConfirm()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_photo_preview)
        analyticsManager = AnalyticsManager(this)
        loadPrintTuning()  // Load before reprint so reprint uses same adjust-print settings
        // Check if this is a reprint from HomeActivity
        if (intent.getBooleanExtra("reprint_mode", false) && intent.data != null) {
            val uri = intent.data
            if (uri != null) {
                try {
                    val inputStream = contentResolver.openInputStream(uri) ?: return
                    val bitmap = BitmapFactory.decodeStream(inputStream)
                    inputStream.close()
                    if (bitmap != null) {
                        showReprintPreviewDialog(bitmap)
                        // Don't continue with normal onCreate setup - just show reprint dialog
                        return
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
                    finish()
                    return
                }
            }
        }
        enterFullscreen()
        // Background management
        rootLayout = findViewById(R.id.rootLayout)
        bgPrefs = getSharedPreferences("BackgroundPrefs", MODE_PRIVATE)
        ensureCanonSelphyPrintPrefForPhotoSession()
        disableQrCodeForCanonSelphySessionIfNeeded()
        if (isCanonSelphyPhotoMode()) syncSelphyPhotoFilterFromIntent()
        loadBackground()

        // Back button in upper left corner
        val backButton = findViewById<ImageButton>(R.id.backButton)
        backButton.setOnClickListener {
            if (cameFromSelphyFilterScreen() || cameFromSelphyTemplateScreen()) {
                finish()
                return@setOnClickListener
            }
            val intent = Intent(this, PhotoModeSelectionActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            startActivity(intent)
            finish()
        }

        // Menu button in upper right corner - for background editing
        val menuButton = findViewById<ImageButton>(R.id.menuButton)
        menuButton.setOnClickListener {
            showBackgroundSelectionDialog()
        }

        val imageView = findViewById<ImageView>(R.id.capturedImageView)
        // Mirror button (replaces retake button)
        val mirrorButton = findViewById<Button>(R.id.mirrorButton)
        // Initialize button text based on current mirror state (default is unmirrored)
        mirrorButton.text = if (mirrorImage) "UNMIRROR" else "MIRROR"
        mirrorButton.setOnClickListener {
            mirrorImage = !mirrorImage
            // Update button text to show current state
            mirrorButton.text = if (mirrorImage) "UNMIRROR" else "MIRROR"
            invalidateCanonSelphyPhotoSourcesCache()
            // Recompose for printing state
            try { composeFinalFrameAfterEdit() } catch (_: Exception) {}
            // Refresh preview
            updatePreviewViews()
        }
        val printButton = findViewById<Button>(R.id.printButton)
        printButtonRef = printButton
        wireSelphyFilterButtons()
        if (useTestUploadInsteadOfThermalPrint()) {
            printButton.text = printActionButtonLabel()
            printButton.setTextColor(android.graphics.Color.parseColor("#FFA500"))
        }

        // Wire mirror switch from layout
        findViewById<Switch?>(R.id.mirrorSwitch)?.let { sw ->
            sw.isChecked = mirrorImage
            sw.setOnCheckedChangeListener { _, checked ->
                mirrorImage = checked
                try {
                    composeFinalFrameAfterEdit()
                    createPreviewComposition()?.let { composed ->
                        val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                        val c = Canvas(bordered)
                        val p = android.graphics.Paint().apply {
                            color = android.graphics.Color.parseColor("#000000")
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = 4f
                        }
                        c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                        imageView.setImageBitmap(bordered)
                    }
                } catch (_: Exception) {}
            }
        }
//        val saveButton = findViewById<Button>(R.id.saveButton)
        uiBottomLeftTextView = null
        uiBottomRightTextView = null

        // Copies selector wiring
        findViewById<TextView?>(R.id.copiesText)?.let { copiesText ->
            copiesText.text = copiesCount.toString()
            val minusBtn = findViewById<Button?>(R.id.minusCopyButton)
            val plusBtn = findViewById<Button?>(R.id.plusCopyButton)
            minusBtn?.setOnClickListener {
                copiesCount = (copiesCount - 1).coerceAtLeast(1)
                copiesText.text = copiesCount.toString()
            }
            plusBtn?.setOnClickListener {
                copiesCount = (copiesCount + 1).coerceAtMost(maxCopies)
                copiesText.text = copiesCount.toString()
            }
        }

        // Update copies selector visibility based on preference
        updateCopiesSelectorVisibility()

        val photoPaths = intent.getStringArrayListExtra("photoPaths")
        val singlePhotoPath = intent.getStringExtra("photoPath")
        val layoutMode = intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
        val normalizedLayoutMode = when (layoutMode) {
            "duo" -> "trio"
            "classic4" -> "2x2"
            else -> layoutMode
        }

        applyPreviewScrollViewLayoutForSelphyOrDefault(normalizedLayoutMode)
        if (useCanonSelphyReferenceComposition()) {
            SelphyCustomTemplateStore.ensureActiveDesignIsPreviewSelectable(this, canonSelphyTemplateId())
        }

        val firstPath: String? = when {
            photoPaths != null && photoPaths.isNotEmpty() -> photoPaths.first()
            singlePhotoPath != null -> singlePhotoPath
            else -> null
        }

        // Load and prepare preview on background thread to avoid ANR
        GlobalScope.launch(Dispatchers.IO) {
            val selphyQuickId = intent.getIntExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, 0)
            val isSelphyLayout = CanonSelphyLayoutRegistry.isSelphyLayoutId(selphyQuickId)
            // Selphy: EXIF only (compose applies [mirrorImage] once). Receipt: keep existing decode mirror.
            val displayBitmap: Bitmap? = firstPath?.let {
                if (isSelphyLayout) {
                    BitmapUtils.decodeBitmapWithExifOrientation(it, mirrorHorizontally = false, globalMirror = false)
                } else {
                    decodeBitmapWithExifOrientation(it, mirrorHorizontally = true)
                }
            }
            if (displayBitmap != null) {
                val rotatedBitmap = displayBitmap

                val targetRatio = when {
                    CanonSelphyLayoutRegistry.isCustomLayoutId(selphyQuickId) ->
                        SelphyCustomLayoutStore.firstSlotAspectRatio(this@PhotoPreviewActivity, selphyQuickId)
                    isSelphyLayout ->
                        CanonSelphyGeometry.dualStripCellAspectRatioForTemplate(selphyQuickId)
                    else -> 8f / 11f
                }

                val bmpW = rotatedBitmap.width
                val bmpH = rotatedBitmap.height
                val bmpRatio = bmpW.toFloat() / bmpH.toFloat()
                var cropW = bmpW
                var cropH = bmpH
                if (bmpRatio > targetRatio) {
                    cropW = (bmpH * targetRatio).toInt()
                } else {
                    cropH = (bmpW / targetRatio).toInt()
                }
                val cropX = (bmpW - cropW) / 2
                val cropY = (bmpH - cropH) / 2
                val croppedNeutral = Bitmap.createBitmap(rotatedBitmap, cropX, cropY, cropW, cropH)
                if (isSelphyLayout) {
                    selphyUnfilteredCrop = croppedNeutral
                }

                val filteredNeutral =
                    if (isSelphyLayout) applySelphyPhotoFilter(croppedNeutral) else croppedNeutral
                val croppedBitmap = if (isSelphyLayout) {
                    if (mirrorImage) {
                        try {
                            val m = Matrix().apply {
                                postScale(-1f, 1f, filteredNeutral.width / 2f, filteredNeutral.height / 2f)
                            }
                            Bitmap.createBitmap(
                                filteredNeutral,
                                0,
                                0,
                                filteredNeutral.width,
                                filteredNeutral.height,
                                m,
                                true,
                            )
                        } catch (_: Exception) {
                            filteredNeutral
                        }
                    } else {
                        filteredNeutral
                    }
                } else {
                    croppedNeutral
                }

                val selectedCount = intent.getIntExtra("numPhotos", 1)
                if (isSelphyLayout && photoPaths != null) {
                    val need = CanonSelphyLayoutRegistry.photoCount(this@PhotoPreviewActivity, selphyQuickId)
                        .coerceAtLeast(1)
                    val sourcesQ = mutableListOf<Bitmap?>()
                    for (i in 0 until need) {
                        val p = photoPaths.getOrNull(i)
                        sourcesQ.add(
                            if (p != null) decodeSelphyPhotoSource(p) else null
                        )
                    }
                    canonSelphyPhotoSources = sourcesQ
                    val quickBmpRaw = CanonSelphyTemplateCompositor.compose(
                        this@PhotoPreviewActivity,
                        selphyQuickId,
                        72,
                        sourcesQ,
                        filteredNeutral,
                        ::cropCenterToAspect,
                        portraitDualStripPreview = selphyQuickId in 1..4,
                        mirrorPhotosHorizontally = mirrorImage,
                        pageBackgroundColor = SelphyCustomTemplateStore.activeDesignBackgroundColor(
                            this@PhotoPreviewActivity,
                            selphyQuickId,
                        ),
                        beforeDrawPhotos = { c, pw, ph ->
                            SelphyCustomTemplateStore.drawOverlayLayers(
                                this@PhotoPreviewActivity,
                                c,
                                selphyQuickId,
                                pw,
                                ph,
                                behindPhotosOnly = true
                            )
                        },
                        afterDrawPhotos = { c, pw, ph ->
                            SelphyCustomTemplateStore.drawOverlayLayers(
                                this@PhotoPreviewActivity,
                                c,
                                selphyQuickId,
                                pw,
                                ph,
                                behindPhotosOnly = false
                            )
                        }
                    )
                    runOnUiThread {
                        imageView.setImageBitmap(quickBmpRaw)
                    }
                } else if (layoutMode == "2x2" && photoPaths != null && photoPaths.isNotEmpty()) {
                    // Build a 2x2 grid preview using up to 4 photos (duplicate first if fewer)
                    val paths = photoPaths
                    val items = ArrayList<Bitmap>(4)
                    for (i in 0 until 4) {
                        val p = if (i < paths.size) paths[i] else paths.first()
                        // Use proper EXIF orientation handling for 2x2 grid (mirrored by default)
                        val b = decodeBitmapWithExifOrientation(p, mirrorHorizontally = true) ?: croppedBitmap
                        // Crop to 8:11
                        val bw = b.width
                        val bh = b.height
                        val tr = 8f / 11f
                        val br = bw.toFloat() / bh.toFloat()
                        var cw = bw
                        var ch = bh
                        if (br > tr) cw = (bh * tr).toInt() else ch = (bw / tr).toInt()
                        val cx = (bw - cw) / 2
                        val cy = (bh - ch) / 2
                        val c = Bitmap.createBitmap(b, cx, cy, cw, ch)
                        items.add(c)
                    }
                    // Composite grid bitmap (preview only) - 8:11 taller cells
                    val previewW = 1000
                    val gutter = 16
                    val cellW = (previewW - gutter) / 2
                    val cellH = (cellW * 11 / 8)  // 8:11 taller ratio
                    val previewH = cellH * 2 + gutter
                    val gridBmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
                    val gc = Canvas(gridBmp)
                    gc.drawColor(android.graphics.Color.WHITE)
                    val rects = arrayOf(
                        android.graphics.Rect(0, 0, cellW, cellH),
                        android.graphics.Rect(cellW + gutter, 0, cellW * 2 + gutter, cellH),
                        android.graphics.Rect(0, cellH + gutter, cellW, cellH * 2 + gutter),
                        android.graphics.Rect(cellW + gutter, cellH + gutter, cellW * 2 + gutter, cellH * 2 + gutter)
                    )
                    for (i in 0 until 4) {
                        val scaled = Bitmap.createScaledBitmap(items[i], cellW, cellH, true)
                        gc.drawBitmap(scaled, null, rects[i], null)
                    }
                } else if (layoutMode == "duo" && photoPaths != null && photoPaths.size >= 2) {
                    // Crop each portrait source to landscape aspect so they stack nicely (mirrored by default)
                    val rawTop = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = true) ?: croppedBitmap
                    val rawBottom = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = true) ?: croppedBitmap
                    val top = cropCenterToAspect(rawTop, targetAspect = 16f/9f)
                    val bottom = cropCenterToAspect(rawBottom, targetAspect = 16f/9f)
                    val previewW = 1000
                    // Duo preview uses reduced 90mm paper height
                    val previewH = (previewW * (9f / 8f)).toInt()
                    val gutter = 16
                    val cellW = previewW
                    val cellH = (previewH - gutter) / 2
                    val gridBmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
                    val gc = Canvas(gridBmp)
                    gc.drawColor(android.graphics.Color.WHITE)
                    val rects = arrayOf(
                        android.graphics.Rect(0, 0, cellW, cellH),
                        android.graphics.Rect(0, cellH + gutter, cellW, cellH * 2 + gutter)
                    )
                    val bitmaps = arrayOf(top, bottom)
                    for (i in 0..1) {
                        val scaled = Bitmap.createScaledBitmap(bitmaps[i], cellW, cellH, true)
                        gc.drawBitmap(scaled, null, rects[i], null)
                    }
                } else if (layoutMode == "trio" && photoPaths != null && photoPaths.size >= 3) {
                    val b1raw = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = true) ?: croppedBitmap
                    val b2raw = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = true) ?: croppedBitmap
                    val b3raw = decodeBitmapWithExifOrientation(photoPaths[2], mirrorHorizontally = true) ?: croppedBitmap
                    val b1 = cropCenterToAspect(b1raw, targetAspect = 5f/4f)
                    val b2 = cropCenterToAspect(b2raw, targetAspect = 5f/4f)
                    val b3 = cropCenterToAspect(b3raw, targetAspect = 5f/4f)
                    val previewW = 1000
                    // Trio should match twin strip height (170mm equivalent)
                    val previewH = (previewW * (17f / 8f)).toInt()
                    val gutter = 16
                    val cellW = previewW
                    val cellH = (previewH - gutter * 2) / 3
                    val gridBmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
                    val gc = Canvas(gridBmp)
                    gc.drawColor(android.graphics.Color.WHITE)
                    val rects = arrayOf(
                        android.graphics.Rect(0, 0, cellW, cellH),
                        android.graphics.Rect(0, cellH + gutter, cellW, cellH * 2 + gutter),
                        android.graphics.Rect(0, cellH * 2 + gutter * 2, cellW, cellH * 3 + gutter * 2)
                    )
                    val bitmaps = arrayOf(b1, b2, b3)
                    for (i in 0..2) {
                        val scaled = Bitmap.createScaledBitmap(bitmaps[i], cellW, cellH, true)
                        gc.drawBitmap(scaled, null, rects[i], null)
                    }
                } else if (layoutMode == "4x2" && photoPaths != null && photoPaths.size >= 4) {
                    val previewW = 1000
                    // 4x2 preview height set to 170mm-equivalent here for consistency
                    val previewH = (previewW * (17f / 8f)).toInt()
                    val gutter = 16
                    val cellW = (previewW - gutter) / 2
                    val cellH = (previewH - gutter * 3) / 4
                    val gridBmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
                    val gc = Canvas(gridBmp)
                    gc.drawColor(android.graphics.Color.WHITE)
                    for (row in 0 until 4) {
                        val b = decodeBitmapWithExifOrientation(photoPaths[row], mirrorHorizontally = true) ?: croppedBitmap
                        val left1 = 0
                        val right1 = cellW
                        val left2 = cellW + gutter
                        val right2 = previewW
                        val topY = row * (cellH + gutter)
                        val rect1 = android.graphics.Rect(left1, topY, right1, topY + cellH)
                        val rect2 = android.graphics.Rect(left2, topY, right2, topY + cellH)
                        val scaled = Bitmap.createScaledBitmap(b, cellW, cellH, true)
                        gc.drawBitmap(scaled, null, rect1, null)
                        gc.drawBitmap(scaled, null, rect2, null)
                    }
                } else if (layoutMode == "single") {
                    // Solo: use same aspect ratio logic as print composition
                    val previewW = 1000
                    val previewH = (previewW * (11f / 8f)).toInt() // 8:11 aspect ratio
                    val soloBmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
                    val gc = Canvas(soloBmp)
                    gc.drawColor(android.graphics.Color.WHITE)

                    // Scale and center the image
                    val srcRatio = croppedBitmap.width.toFloat() / croppedBitmap.height.toFloat()
                    val targetRatio = 8f / 11f

                    val scaledWidth: Int
                    val scaledHeight: Int
                    if (srcRatio > targetRatio) {
                        // Image is wider, fit to width
                        scaledWidth = previewW
                        scaledHeight = (previewW / srcRatio).toInt()
                    } else {
                        // Image is taller, fit to height
                        scaledHeight = previewH
                        scaledWidth = (previewH * srcRatio).toInt()
                    }

                    val left = (previewW - scaledWidth) / 2
                    val top = (previewH - scaledHeight) / 2
                    val rect = android.graphics.Rect(left, top, left + scaledWidth, top + scaledHeight)
                    gc.drawBitmap(Bitmap.createScaledBitmap(croppedBitmap, scaledWidth, scaledHeight, true), null, rect, null)
                }
                // Receipt mode: no raw placeholder is shown; the guest sees only the final composite.

                val dateFormat = java.text.SimpleDateFormat("MM-dd-yy", java.util.Locale.getDefault())
                val dateString = dateFormat.format(java.util.Date())
                // Save data for thermal / Selphy composition
                // Selphy: unfiltered-neutral + filter (compose applies mirror). Receipt: keep prior crop bitmap.
                printCroppedBitmap = if (isSelphyLayout) filteredNeutral else croppedBitmap
                printDateText = dateString

                // Show "Preparing Preview" on main thread (this block runs on IO thread when coming from proceed/capture)
                // Show always so user sees feedback; when QR disabled we skip upload (no internet required)
                this@PhotoPreviewActivity.runOnUiThread { showPreviewLoadingDialog() }
                // Delay so dialog can render before heavy work runs
                val delayMs = 200L
                val heavyWork = Runnable {
                    // Reflect current footer settings in on-screen preview (text/date labels below)
                    refreshFooterPreviewUI()

                    if (useCanonSelphyReferenceComposition()) {
                        val croppedRef = printCroppedBitmap ?: return@Runnable
                        val composedRef = composeCanonSelphyReferenceBitmapWithOverlay(croppedRef, portraitDualStripPreview = false)
                        finalCompositedBitmap = composedRef
                        gallerySavedBitmap = composedRef
                        val selphyQrBelow = try {
                            getPrefs().getBoolean(PREF_QR_CODE_BELOW_FOOTER, false)
                        } catch (_: Exception) {
                            false
                        }
                        if (!hasSavedToGallery) {
                            hasSavedToGallery = true
                            GlobalScope.launch(Dispatchers.IO) {
                                val ok = saveBitmapToGallery(composedRef, quality = 95)
                                if (!ok) saveBitmapToAppExternal(composedRef, quality = 95)
                                if (selphyQrBelow && !isUploading) {
                                    launch(Dispatchers.Main) {
                                        try {
                                            gallerySavedBitmap?.let { uploadImageForQR(it) }
                                        } catch (e: Exception) {
                                            Log.e("PhotoPreviewActivity", "Error uploading after capture: ${e.message}", e)
                                        }
                                    }
                                }
                            }
                        }
                        this@PhotoPreviewActivity.runOnUiThread {
                            stopPreviewLoadingAnimation()
                            previewLoadingDialog?.dismiss()
                            previewLoadingDialog = null
                            updatePreviewViews()
                        }
                        return@Runnable
                    }

                    // Save the composited frame as a single image automatically (manual compositing, no distortion)
                    // Target physical size: full paper width (80mm) x 110mm at 203 dpi
                    val targetDpi = 203
                    val frameWidth = 576 // Full paper width in pixels (80mm @ 203 DPI)
                    val layoutModeForCompose = (intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single").let { if (it == "duo") "trio" else it }
                    val marginBottomPx = (20f * resources.displayMetrics.density).toInt()
                    // For 2x2 and 4x2: use actual image grid height to avoid excess space (dynamic height)
                    val contentHeightPxHeavy = when (layoutModeForCompose) {
                        "2x2" -> {
                            val gutter = (frameWidth * 0.01).toInt()
                            val leftPad = mmToPxLocal(5f, targetDpi)
                            val rightPad = mmToPxLocal(5f, targetDpi)
                            val availableWidth = frameWidth - leftPad - rightPad
                            val cellWidth = (availableWidth - gutter) / 2
                            val cellHeight = (cellWidth * 11 / 8).toInt() // 8:11 aspect
                            val totalImageHeight = cellHeight * 2 + gutter
                            val footerGap = footerImageGridGapPx()
                            totalImageHeight + footerGap + marginBottomPx
                        }
                        "4x2" -> {
                            val gutter = mmToPxLocal(2f, targetDpi)
                            val leftPad = mmToPxLocal(5f, targetDpi)
                            val rightPad = mmToPxLocal(5f, targetDpi)
                            val availableWidth = frameWidth - leftPad - rightPad
                            val cellWidth = (availableWidth - gutter) / 2
                            val cellHeight = (cellWidth * 11 / 8).toInt() // 8:11 aspect
                            val totalImageHeight = cellHeight * 4 + gutter * 3
                            val footerGap = footerImageGridGapPx()
                            totalImageHeight + footerGap + marginBottomPx
                        }
                        else -> mmToPxLocal(if (layoutModeForCompose == "trio") 170f else 110f, targetDpi)
                    }

                    // Calculate logo dimensions first (same padding as main image so header aligns)
                    val logo = getHeaderBitmap()
                    val logoTopMargin = 0f // No top margin - utilize space effectively
                    val logoGapBelow = when (layoutModeForCompose) {
                        "2x2" -> 0f      // No gap for Classic 4
                        "4x2" -> 1f      // 1mm for Twin Strip
                        else -> 5f       // 5mm for others
                    }
                    val headerPaddingPx = mmToPxLocal(5f, targetDpi)
                    val headerContentWidthPx = frameWidth - headerPaddingPx * 2
                    val logoHeightPx = if (logo != null) {
                        val logoAspect = logo.width.toFloat() / logo.height.toFloat()
                        (headerContentWidthPx / logoAspect).toInt()
                    } else 0
                    val logoTopPx = mmToPxLocal(logoTopMargin, targetDpi)
                    val logoBottomPx = logoTopPx + logoHeightPx
                    val logoGapPx = mmToPxLocal(logoGapBelow, targetDpi)

                    val contentHeightPx = contentHeightPxHeavy

                    // Calculate footer height if footer type is image
                    val footerHeightPx = if (footerType == "image") {
                        val footerBitmap = getFooterBitmap()
                        if (footerBitmap != null) {
                            val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                            // Calculate main image width for footer width
                            val mainImageWidthPx: Int = when (layoutModeForCompose) {
                                "single" -> (frameWidth * 0.98f).toInt()
                                "2x2" -> {
                                    val gutter = (frameWidth * 0.01).toInt()
                                    val leftPad = mmToPxLocal(5f, targetDpi)
                                    val rightPad = mmToPxLocal(5f, targetDpi)
                                    val availableWidth = frameWidth - leftPad - rightPad
                                    ((availableWidth - gutter) / 2).toInt() * 2 + gutter
                                }
                                "trio" -> (frameWidth * 0.98f).toInt()
                                "4x2" -> {
                                    val gutter = mmToPxLocal(2f, targetDpi)
                                    val leftPad = mmToPxLocal(5f, targetDpi)
                                    val rightPad = mmToPxLocal(5f, targetDpi)
                                    val availableWidth = frameWidth - leftPad - rightPad
                                    ((availableWidth - gutter) / 2).toInt() * 2 + gutter
                                }
                                else -> frameWidth
                            }
                            val footerWidthPx = mainImageWidthPx.toFloat() // Use same width as main image
                            (footerWidthPx / footerAspectRatio).toInt() // Calculate height from aspect ratio
                        } else {
                            0
                        }
                    } else {
                        0 // Text footer doesn't add extra height
                    }
                    // For trio, 4x2, 2x2: footerBaselineY already includes gap from images, so don't add extra gap here
                    val footerGapPx = if (layoutMode == "trio" || layoutMode == "4x2" || layoutMode == "2x2") {
                        0 // Gap already included in footerBaselineY / contentHeightPxHeavy
                    } else {
                        footerImageGridGapPx()
                    }

                    // Calculate total frame height: logo area + content area + footer area
                    // Logo area: top margin + logo height + gap below logo
                    val logoAreaHeight = logoTopPx + logoHeightPx + logoGapPx
                    // Content area: images + footer
                    // No tail for all layouts in preview (tail removed, space moved to after QR code in print)
                    val tailMm = 0f // No tail for any layout
                    val tailPx = mmToPxLocal(tailMm, targetDpi)
                    // Footer area: for trio/4x2/2x2, only actual footer height (text/image), gap already in footerBaselineY/content
                    val footerAreaHeight = if (layoutMode == "trio" || layoutMode == "4x2" || layoutMode == "2x2") {
                        // For text footer, include text descent (~25% of text size), gap already in layout
                        if (footerType == "text") {
                            val paint = android.graphics.Paint()
                            paint.textSize = (frameWidth * (110f / 80f) * footerFontSize)
                            (paint.textSize * 0.25f).toInt() // Text descent, no extra gap
                        } else {
                            footerHeightPx // Image footer height
                        }
                    } else {
                        footerGapPx + footerHeightPx // Gap + footer height for other layouts
                    }
                    // In main preview: do NOT reserve space for QR code - QR code is NOT shown in main preview
                    // QR code only appears in print preview and edit footer/header dialogs
                    val qrCodeSpacePx = 0 // No space reserved for QR in main preview
                    // For trio/4x2: calculate estimated image start and available height for frame height calculation
                    // These will be recalculated exactly later, but we need estimates now for frame height
                    val estimatedImageStartY = logoAreaHeight // logoTopPx + logoHeightPx + logoGapPx
                    val estimatedAvailableHeight = contentHeightPx - logoGapPx // Approximate available height for images
                    // Frame height calculation: for trio/4x2, calculate footer position and use footer bottom (like 2x2) instead of fixed contentHeightPx
                    // This eliminates extra space below footer image
                    val frameHeight = if ((layoutMode == "trio" || layoutMode == "4x2")) {
                        // Calculate image grid bottom position (same logic as footerBaselineY calculation later)
                        val imageGridBottom = if (layoutMode == "4x2") {
                            val gutter = mmToPxLocal(2f, targetDpi)
                            val availW = frameWidth - mmToPxLocal(10f, targetDpi)
                            val cw = (availW - gutter) / 2
                            val cellHeight = (cw * 11 / 8).toInt()
                            estimatedImageStartY + cellHeight * 4 + gutter * 3
                        } else { // trio
                            val gutter = mmToPxLocal(2f, targetDpi)
                            val cellHeight = ((estimatedAvailableHeight - gutter * 2) / 3).toInt()
                            estimatedImageStartY + cellHeight * 3 + gutter * 2
                        }
                        // Calculate footer baseline (gap between image grid and footer)
                        val footerBaselineYValue = imageGridBottom + footerImageGridGapPx()
                        // Calculate actual footer bottom position
                        val footerBottom = if (footerType == "image") {
                            footerBaselineYValue.toInt() + footerHeightPx // Image footer: baseline is top, add height
                        } else {
                            // Text footer: baseline is text baseline, add descent
                            val paint = android.graphics.Paint()
                            paint.textSize = (frameWidth * (110f / 80f) * footerFontSize)
                            footerBaselineYValue.toInt() + (paint.textSize * 0.25f).toInt()
                        }
                        // Frame height = footer bottom + small margin (2mm like 2x2 uses)
                        footerBottom + mmToPxLocal(2f, targetDpi)
                    } else {
                        // For other layouts, use standard calculation
                        logoAreaHeight + contentHeightPx + footerAreaHeight + qrCodeSpacePx + tailPx
                    }

                    val finalBitmap = Bitmap.createBitmap(frameWidth, frameHeight.toInt(), Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(finalBitmap)
                    canvas.drawColor(android.graphics.Color.WHITE) // White background

                    // No border for print output

                    // Draw logo at the very top with same padding as main image so it aligns
                    var logoBottom = 0
                    if (logo != null) {
                        val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
                        val logoWidth = headerContentWidthPx
                        val logoHeight = (logoWidth / logoAspectRatio).toInt()
                        val logoLeft = headerPaddingPx
                        val logoTop = logoTopPx
                        val logoBottomCalc = logoTop + logoHeight
                        val logoRect = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoWidth, logoBottomCalc)
                        canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, logoRect, null)
                        logoBottom = logoBottomCalc
                    }

                    // Draw the photo (ensure it fits within available space)
                    val imageStartY = logoBottom + logoGapPx
                    val gapImageToFooter = footerImageGridGapPx()
                    val textTop = logoAreaHeight + contentHeightPx - (marginBottomPx + gapImageToFooter)
                    val availableHeight = textTop - imageStartY

                    // Handle both single photo and 4-photo grid layouts
                    val numPhotos = intent.getIntExtra("numPhotos", 1)
                    if (layoutMode == "single") {
                        // Single photo layout
                        // Preserve 8:11 aspect; make it as large as possible within width/height limits
                        val photoAspectW = 8f
                        val photoAspectH = 11f
                        val maxPhotoWidth = (frameWidth * 0.98f).toInt() // Use 98% of full paper width
                        val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
                        val photoWidth = min(maxPhotoWidth, widthFromHeight)
                        val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
                        val photoLeft = (frameWidth - photoWidth) / 2
                        val photoTop = imageStartY
                        val photoRect = Rect(photoLeft, photoTop, photoLeft + photoWidth, photoTop + photoHeight)
                        canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(croppedBitmap, photoWidth, photoHeight, true), null, photoRect, null)
                    } else if (layoutMode == "2x2") {
                        // 4-photo grid layout (2x2) - 5mm padding, 8:11 taller cells, no header gap
                        val gutter = (frameWidth * 0.01).toInt()
                        val leftMargin = mmToPxLocal(5f, targetDpi)
                        val rightMargin = mmToPxLocal(5f, targetDpi)
                        val availableWidth = frameWidth - leftMargin - rightMargin
                        val cellWidthFromW = (availableWidth - gutter) / 2
                        val cellHeightFromH = (availableHeight - gutter) / 2
                        val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
                        val cellHeight = (cellWidth * 11 / 8).toInt()
                        val gridLeft = leftMargin + (availableWidth - (cellWidth * 2 + gutter)) / 2
                        val startY = imageStartY

                        val positions = arrayOf(
                            android.graphics.Rect(gridLeft, startY, gridLeft + cellWidth, startY + cellHeight),
                            android.graphics.Rect(gridLeft + cellWidth + gutter, startY, gridLeft + cellWidth * 2 + gutter, startY + cellHeight),
                            android.graphics.Rect(gridLeft, startY + cellHeight + gutter, gridLeft + cellWidth, startY + cellHeight * 2 + gutter),
                            android.graphics.Rect(gridLeft + cellWidth + gutter, startY + cellHeight + gutter, gridLeft + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
                        )

                        val photoPaths = intent.getStringArrayListExtra("photoPaths")
                        if (photoPaths != null && photoPaths.size >= 4) {
                            for (i in 0 until 4) {
                                val photoPath = photoPaths[i]
                                val photoBitmap = decodeBitmapWithExifOrientation(photoPath, mirrorHorizontally = false)
                                if (photoBitmap != null) {
                                    val cropped = cropCenterToAspect(photoBitmap, 8f/11f)
                                    val scaledBitmap = Bitmap.createScaledBitmap(cropped, cellWidth, cellHeight, true)
                                    val adjustedRect = applyQuadrantOffset(layoutMode, i, positions[i])
                                    canvas.drawBitmap(scaledBitmap, null, adjustedRect, null)
                                }
                            }
                        }
                    } else if (layoutMode == "duo") {
                        // Duo stacked layout (2 photos), crop portrait sources to landscape aspect
                        val gutter = (frameHeight * 0.02).toInt()
                        val photoPaths = intent.getStringArrayListExtra("photoPaths")
                        val startY = imageStartY
                        val cellHeight = ((availableHeight - gutter) / 2)
                        // Use 98% of full paper width for duo layout (same as single)
                        val cellWidth = (frameWidth * 0.98f).toInt()
                        // Minimal margins for Duo: 1% left, 1% right
                        val leftMargin = (frameWidth * 0.01f).toInt()  // 1%
                        val left = leftMargin
                        val topRect = android.graphics.Rect(left, startY, left + cellWidth, startY + cellHeight)
                        val bottomRect = android.graphics.Rect(left, startY + cellHeight + gutter, left + cellWidth, startY + cellHeight * 2 + gutter)
                        if (photoPaths != null && photoPaths.size >= 2) {
                            val rawTop = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: croppedBitmap
                            val rawBottom = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: croppedBitmap
                            val topCropped = cropCenterToAspect(rawTop, 16f/9f)
                            val bottomCropped = cropCenterToAspect(rawBottom, 16f/9f)
                            val topScaled = Bitmap.createScaledBitmap(topCropped, cellWidth, cellHeight, true)
                            val bottomScaled = Bitmap.createScaledBitmap(bottomCropped, cellWidth, cellHeight, true)
                            canvas.drawBitmap(topScaled, null, topRect, null)
                            canvas.drawBitmap(bottomScaled, null, bottomRect, null)
                        }
                    } else if (layoutMode == "4x2") {
                        // 4x2 layout: 4 rows, 5mm padding each side, 8:11 cells (no stretch - match preview)
                        val gutter = mmToPxLocal(2f, targetDpi)
                        val leftMargin = mmToPxLocal(5f, targetDpi)
                        val rightMargin = mmToPxLocal(5f, targetDpi)
                        val availableWidth = frameWidth - leftMargin - rightMargin
                        val cellWidth = (availableWidth - gutter) / 2
                        val cellHeight = (cellWidth * 11 / 8).toInt()  // 8:11 aspect
                        val startY = imageStartY
                        val photoPaths = intent.getStringArrayListExtra("photoPaths")
                        if (photoPaths != null && photoPaths.size >= 4) {
                            for (row in 0 until 4) {
                                val b = decodeBitmapWithExifOrientation(photoPaths[row], mirrorHorizontally = false) ?: croppedBitmap
                                val cropped8x11 = cropCenterToAspect(b, 8f/11f)  // No stretch - match preview
                                val scaled = Bitmap.createScaledBitmap(cropped8x11, cellWidth, cellHeight, true)
                                // Use even margins: 4mm left, 4mm right
                                val left1 = leftMargin
                                val right1 = left1 + cellWidth
                                val left2 = right1 + gutter
                                val right2 = left2 + cellWidth
                                val topY = startY + row * (cellHeight + gutter)
                                val rect1 = android.graphics.Rect(left1, topY, right1, topY + cellHeight)
                                val rect2 = android.graphics.Rect(left2, topY, right2, topY + cellHeight)
                                canvas.drawBitmap(scaled, null, rect1, null)
                                canvas.drawBitmap(scaled, null, rect2, null)
                            }
                        }
                    }

                    // Footer texts aligned with image bounds (single or grid)
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                    paint.typeface = getFooterTypeface()
                    paint.color = getFooterTextColorInt()
                    // Use fixed footer text size for all layouts (110mm * 0.035f = 3.85mm)
                    paint.textSize = (frameWidth * (110f / 80f) * footerFontSize)
                    paint.isFakeBoldText = true
                    val footerBaselineY = if (layoutMode == "4x2") {
                        // For 4x2, calculate footer position based on actual image grid (8:11 cells)
                        val gutter = mmToPxLocal(2f, targetDpi)
                        val leftPad = mmToPxLocal(5f, targetDpi)
                        val rightPad = mmToPxLocal(5f, targetDpi)
                        val availW = frameWidth - leftPad - rightPad
                        val cw = (availW - gutter) / 2
                        val cellHeight = (cw * 11 / 8).toInt()
                        val imageGridBottom = imageStartY + cellHeight * 4 + gutter * 3
                        (imageGridBottom + footerImageGridGapPx()).toFloat()
                    } else if (layoutMode == "duo") {
                        // For Duo, calculate footer position based on actual image grid bottom
                        val gutter = (frameHeight * 0.02).toInt()
                        val cellHeight = ((availableHeight - gutter) / 2).toInt()
                        val imageGridBottom = imageStartY + cellHeight * 2 + gutter
                        (imageGridBottom + footerImageGridGapPx()).toFloat()
                    } else if (layoutMode == "2x2") {
                        val gutter = mmToPxLocal(2f, targetDpi)
                        val cellHeight = ((availableHeight - gutter) / 2).toInt()
                        val imageGridBottom = imageStartY + cellHeight * 2 + gutter
                        (imageGridBottom + footerImageGridGapPx()).toFloat()
                    } else if (layoutMode == "trio") {
                        val gutter = mmToPxLocal(2f, targetDpi)
                        val cellHeight = ((availableHeight - gutter * 2) / 3).toInt()
                        val imageGridBottom = imageStartY + cellHeight * 3 + gutter * 2
                        (imageGridBottom + footerImageGridGapPx()).toFloat()
                    } else if (layoutMode == "single") {
                        val photoAspectW = 8f
                        val photoAspectH = 11f
                        val maxPhotoWidth = (frameWidth * 0.98f).toInt()
                        val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
                        val photoWidth = kotlin.math.min(maxPhotoWidth, widthFromHeight)
                        val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
                        val imageBottom = imageStartY + photoHeight
                        (imageBottom + footerImageGridGapPx()).toFloat()
                    } else {
                        (logoAreaHeight + contentHeightPx - marginBottomPx).toFloat()
                    }

                    val contentLeftForFooter: Int
                    val contentRightForFooter: Int
                    if (layoutMode == "single") {
                        // Align to single photo bounds
                        val photoAspectW = 8f
                        val photoAspectH = 11f
                        val maxPhotoWidth = (frameWidth * 0.98f).toInt() // Use 98% of full paper width
                        val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
                        val photoWidth = min(maxPhotoWidth, widthFromHeight)
                        val photoLeft = (frameWidth - photoWidth) / 2
                        contentLeftForFooter = photoLeft
                        contentRightForFooter = photoLeft + photoWidth
                    } else if (layoutMode == "2x2") {
                        val gutter = (frameWidth * 0.01).toInt()
                        val leftMargin = mmToPxLocal(5f, targetDpi)
                        val rightMargin = mmToPxLocal(5f, targetDpi)
                        val availableWidth = frameWidth - leftMargin - rightMargin
                        val cellWidthFromW = (availableWidth - gutter) / 2
                        val cellHeightFromH = (availableHeight - gutter) / 2
                        val cellWidth = min(cellWidthFromW, (cellHeightFromH * 8 / 11))
                        val gridLeft = leftMargin + (availableWidth - (cellWidth * 2 + gutter)) / 2
                        contentLeftForFooter = gridLeft
                        contentRightForFooter = gridLeft + cellWidth * 2 + gutter
                    } else if (layoutMode == "duo") {
                        // Use same margins as Duo images: 1% left, 1% right
                        val leftMargin = (frameWidth * 0.01f).toInt()  // 1% left margin
                        val rightMargin = (frameWidth * 0.01f).toInt()  // 1% right margin
                        val availableWidth = frameWidth - leftMargin - rightMargin
                        contentLeftForFooter = leftMargin
                        contentRightForFooter = leftMargin + availableWidth
                    } else {
                        // 4x2 grid bounds - align to actual image grid boundaries with minimal margins
                        val gutter = mmToPxLocal(2f, targetDpi) // 2mm fixed gutter
                        val leftMargin = (frameWidth * 0.01f).toInt()  // 1% left margin
                        val rightMargin = (frameWidth * 0.01f).toInt()  // 1% right margin
                        val availableWidth = frameWidth - leftMargin - rightMargin
                        val cellWidth = (availableWidth - gutter) / 2 // Full size images
                        val gridLeft = leftMargin
                        val gridRight = leftMargin + cellWidth * 2 + gutter
                        contentLeftForFooter = gridLeft
                        contentRightForFooter = gridRight
                    }

                    // Draw footer (text or image) for all layouts including trio and 4x2
                    if (footerType == "image") {
                        val footerBitmap = getFooterBitmap()
                        if (footerBitmap != null) {
                            val footerAspectRatio = footerBitmap.width.toFloat() / footerBitmap.height.toFloat()
                            // Calculate footer width to match image width for trio and 4x2
                            val footerWidth = if (layoutMode == "trio") {
                                mmToPxLocal(80f, targetDpi).toFloat() // 80mm width for trio
                            } else if (layoutMode == "4x2") {
                                // Match image grid width for 4x2 (5mm padding each side)
                                val gutter = mmToPxLocal(2f, targetDpi)
                                val leftPad = mmToPxLocal(5f, targetDpi)
                                val rightPad = mmToPxLocal(5f, targetDpi)
                                val availableWidth = frameWidth - leftPad - rightPad
                                val cellWidth = (availableWidth - gutter) / 2
                                (cellWidth * 2 + gutter).toFloat()
                            } else if (layoutMode == "single") {
                                val photoAspectW = 8f
                                val photoAspectH = 11f
                                val maxPhotoWidth = (frameWidth * 0.98f).toInt()
                                val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
                                kotlin.math.min(maxPhotoWidth, widthFromHeight).toFloat()
                            } else {
                                mmToPxLocal(80f, targetDpi).toFloat() // Default 80mm width
                            }
                            val footerHeight = (footerWidth / footerAspectRatio).toInt()
                            val footerLeft = (frameWidth - footerWidth.toInt()) / 2
                            // Position footer image at footerBaselineY (gap already included in footerBaselineY)
                            val footerTop = footerBaselineY.toInt()
                            val footerRect = android.graphics.Rect(footerLeft, footerTop, footerLeft + footerWidth.toInt(), footerTop + footerHeight)
                            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(footerBitmap, footerWidth.toInt(), footerHeight, true), null, footerRect, null)
                        }
                    } else {
                        // Footer text and date based on current editor settings
                        val leftText = footerLeftTextPrint
                        val dateText = if (showDateInFooter) dateString else ""

                        // Use the user's selected alignment for all layouts
                        val effectiveAlign = footerAlign
                        when (effectiveAlign) {
                            "center" -> {
                                val textWidth = paint.measureText(leftText)
                                val centerX = (contentLeftForFooter + contentRightForFooter - textWidth) / 2f
                                canvas.drawText(leftText, centerX, footerBaselineY, paint)
                                if (showDateInFooter) {
                                    val dw = paint.measureText(dateText)
                                    paint.color = getFooterTextColorInt()
                                    canvas.drawText(dateText, (contentRightForFooter - dw).toFloat(), footerBaselineY, paint)
                                }
                            }
                            "right" -> {
                                val combined = if (showDateInFooter) "$leftText   $dateText" else leftText
                                val totalWidth = paint.measureText(combined)
                                canvas.drawText(combined, (contentRightForFooter - totalWidth).toFloat(), footerBaselineY, paint)
                            }
                            else -> {
                                canvas.drawText(leftText, footerTextLeftX(contentLeftForFooter, paint, leftText), footerBaselineY, paint)
                                if (showDateInFooter) {
                                    val dw = paint.measureText(dateText)
                                    paint.color = getFooterTextColorInt()
                                    canvas.drawText(dateText, (contentRightForFooter - dw).toFloat(), footerBaselineY, paint)
                                }
                            }
                        }
                    }

                    // QR code is NOT drawn in main preview - only in print preview and edit footer/header dialogs
                    // This keeps the main preview clean without the QR code

                    // Create a separate composition for gallery save (logo on top, 5mm margins)
                    galleryParams = GalleryParams(layoutMode, targetDpi, frameWidth, contentHeightPx, tailPx)
                    val galleryBitmap = createGalleryComposition(croppedBitmap, layoutMode, targetDpi, frameWidth, contentHeightPx, tailPx)

                    // Store gallery bitmap for upload
                    gallerySavedBitmap = galleryBitmap

                    // Save to gallery always (only once when preview is first created)
                    if (!hasSavedToGallery && galleryBitmap != null) {
                        hasSavedToGallery = true
                        // Save directly to Gallery album "Photobooth App" (on a background thread)
                        GlobalScope.launch(Dispatchers.IO) {
                            val ok = saveBitmapToGallery(galleryBitmap, quality = 95)
                            if (!ok) {
                                // Fallback to app-specific external if gallery write fails
                                saveBitmapToAppExternal(galleryBitmap, quality = 95)
                            }

                            // Upload immediately after capture ONLY if QR code below footer is enabled (requires internet)
                            if (qrCodeBelowFooter && !isUploading) {
                                // Upload the gallery bitmap (no QR code space) for web
                                launch(Dispatchers.Main) {
                                    try {
                                        val bitmapToUpload = gallerySavedBitmap
                                        if (bitmapToUpload != null) {
                                            uploadImageForQR(bitmapToUpload)
                                        }
                                    } catch (e: Exception) {
                                        Log.e("PhotoPreviewActivity", "Error uploading after capture: ${e.message}", e)
                                    }
                                }
                            }
                        }
                    }

                    // When QR is disabled, no upload runs — dismiss "Preparing Preview" and show full preview (border, header, footer)
                    if (!qrCodeBelowFooter) {
                        stopPreviewLoadingAnimation()
                        previewLoadingDialog?.dismiss()
                        previewLoadingDialog = null
                        updatePreviewViews()  // Replace temporary image with full composition (border, header, footer)
                    }
                }

                Handler(Looper.getMainLooper()).postDelayed(heavyWork, delayMs)
            }

            // Retake button removed - replaced with mirror button


            printButton.setOnClickListener {
                // Show frame selection dialog before printing
                showFrameSelectionDialogBeforePrint(printButton)
            }

            // Long-press on print button to open options dialog
            printButton.setOnLongClickListener {
                showOptionsDialog()
                true
            }
//        saveButton.setOnClickListener {
//            // For now, just go back to home
//            finishAffinity()
//        }
        }

    } // end onCreate

    private fun toThermalMonochrome(source: Bitmap, contrast: Float = 1.3f, brightness: Float = 0f): Bitmap {
        // Resize to printer width for 80mm @ 203dpi (≈640px). Library will scale as needed.
        val targetWidth = mmToPxLocal(80f, 203)
        val scaled = if (source.width != targetWidth) {
            val ratio = targetWidth.toFloat() / source.width
            Bitmap.createScaledBitmap(source, targetWidth, (source.height * ratio).toInt(), true)
        } else source

        val bmp = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        val cm = ColorMatrix()
        // Contrast
        val c = contrast
        val scale = c
        val translate = (-0.5f * scale + 0.5f) * 255f + brightness
        cm.set(floatArrayOf(
            scale, 0f,    0f,    0f, translate,
            0f,    scale, 0f,    0f, translate,
            0f,    0f,    scale, 0f, translate,
            0f,    0f,    0f,    1f, 0f
        ))
        paint.colorFilter = ColorMatrixColorFilter(cm)
        canvas.drawBitmap(scaled, 0f, 0f, paint)

        // Optional Floyd–Steinberg dithering approximation via threshold
        val gray = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        val p2 = Paint()
        p2.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        Canvas(gray).drawBitmap(bmp, 0f, 0f, p2)

        // Simple threshold for thermal clarity
        val threshold = 160
        val out = gray.copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(out.width * out.height)
        out.getPixels(pixels, 0, out.width, 0, 0, out.width, out.height)
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val l = (0.299f * r + 0.587f * g + 0.114f * b).toInt()
            pixels[i] = if (l < threshold) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        out.setPixels(pixels, 0, out.width, 0, 0, out.width, out.height)
        return out
    }

    private fun toThermalMonochromeEnhanced(
        source: Bitmap,
        gamma: Float = 0.9f,
        contrast: Float = 1.0f,
        sharpenAmount: Float = 0.6f,
        useOtsu: Boolean = true,
        dithering: Boolean = true,
        shadowLift: Float = 0.15f,          // 0..0.4 lift shadows for faces
        localThresholdTile: Int = 16,       // tile size for local threshold
        localK: Float = 0.25f,              // threshold = mean - k*std
        errorDiffusionType: String = "atkinson"  // "floyd-steinberg", "atkinson", "sierra", "jarvis"
    ): Bitmap {
        val width = source.width
        val height = source.height
        val srcPixels = IntArray(width * height)
        source.getPixels(srcPixels, 0, width, 0, 0, width, height)

        // 1) Grayscale + gamma
        val gray = IntArray(srcPixels.size)
        for (i in srcPixels.indices) {
            val p = srcPixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            var l = (0.299f * r + 0.587f * g + 0.114f * b)
            // Shadow lift for better facial visibility in dark regions
            if (shadowLift > 0f && l < 128f) {
                l = (l + shadowLift * (128f - l)).coerceIn(0f, 255f)
            }
            // Gamma (gamma < 1 brightens midtones)
            val norm = (l / 255f).coerceIn(0f, 1f)
            l = (norm.toDouble().pow(gamma.toDouble()) * 255.0).toFloat()

            // Contrast adjustment (contrast > 1 increases contrast)
            l = ((l - 128f) * contrast + 128f).coerceIn(0f, 255f)

            gray[i] = l.toInt().coerceIn(0, 255)
        }

        // 2) Unsharp mask (3x3 Gaussian blur)
        if (sharpenAmount > 0f) {
            val blurred = IntArray(gray.size)
            val k = intArrayOf(1, 2, 1, 2, 4, 2, 1, 2, 1) // sum = 16
            var idx = 0
            for (y in 0 until height) {
                for (x in 0 until width) {
                    var acc = 0
                    var ki = 0
                    for (dy in -1..1) {
                        val yy = (y + dy).coerceIn(0, height - 1)
                        val base = yy * width
                        for (dx in -1..1) {
                            val xx = (x + dx).coerceIn(0, width - 1)
                            acc += gray[base + xx] * k[ki]
                            ki++
                        }
                    }
                    blurred[idx] = (acc / 16)
                    idx++
                }
            }
            for (i in gray.indices) {
                val high = gray[i] - blurred[i]
                val s = (gray[i] + sharpenAmount * high).toInt().coerceIn(0, 255)
                gray[i] = s
            }
        }

        // 3) Determine global threshold (Otsu) if requested
        var thr = 160
        if (useOtsu) {
            val hist = IntArray(256)
            for (v in gray) hist[v]++
            val total = width * height
            var sum = 0L
            for (t in 0..255) sum += t * hist[t]
            var sumB = 0L
            var wB = 0
            var maxVar = 0.0
            var threshold = 160
            for (t in 0..255) {
                wB += hist[t]
                if (wB == 0) continue
                val wF = total - wB
                if (wF == 0) break
                sumB += t.toLong() * hist[t]
                val mB = sumB.toDouble() / wB
                val mF = (sum - sumB).toDouble() / wF
                val between = wB.toDouble() * wF.toDouble() * (mB - mF) * (mB - mF)
                if (between > maxVar) {
                    maxVar = between
                    threshold = t
                }
            }
            thr = threshold
        }

        // 4) Local adaptive threshold map (mean-std in tiles) for faces
        val tile = localThresholdTile.coerceAtLeast(8)
        val tilesX = (width + tile - 1) / tile
        val tilesY = (height + tile - 1) / tile
        val tileThr = IntArray(tilesX * tilesY)
        for (ty in 0 until tilesY) {
            for (tx in 0 until tilesX) {
                val x0 = tx * tile
                val y0 = ty * tile
                val x1 = kotlin.math.min(x0 + tile, width)
                val y1 = kotlin.math.min(y0 + tile, height)
                var sum = 0.0
                var sum2 = 0.0
                var count = 0
                for (yy in y0 until y1) {
                    val base = yy * width
                    for (xx in x0 until x1) {
                        val v = gray[base + xx]
                        sum += v
                        sum2 += v * v
                        count++
                    }
                }
                val mean = sum / count
                val varr = (sum2 / count) - mean * mean
                val std = kotlin.math.sqrt(varr.coerceAtLeast(0.0))
                val t = (mean - localK * std).toInt().coerceIn(32, 224)
                tileThr[ty * tilesX + tx] = t
            }
        }

        // 5) Dither or threshold with local thresholds
        val out = IntArray(gray.size)
        if (dithering) {
            val buf = FloatArray(gray.size)
            for (i in gray.indices) buf[i] = gray[i].toFloat()
            fun setPixel(x: Int, y: Int, delta: Float, factor: Float) {
                if (x in 0 until width && y in 0 until height) {
                    val idx2 = y * width + x
                    buf[idx2] = (buf[idx2] + delta * factor)
                }
            }
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val i = y * width + x
                    val old = buf[i]
                    val tt = tileThr[(y / tile) * tilesX + (x / tile)]
                    val newVal = if (old > tt) 255f else 0f
                    val err = old - newVal
                    out[i] = if (newVal == 0f) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()

                    // Different error diffusion algorithms
                    when (errorDiffusionType.lowercase()) {
                        "atkinson" -> {
                            // Atkinson dithering - better for thermal printers, less noise
                            setPixel(x + 1, y,     err, 1f / 8f)
                            setPixel(x + 2, y,     err, 1f / 8f)
                            setPixel(x - 1, y + 1, err, 1f / 8f)
                            setPixel(x,     y + 1, err, 1f / 8f)
                            setPixel(x + 1, y + 1, err, 1f / 8f)
                            setPixel(x,     y + 2, err, 1f / 8f)
                        }
                        "sierra" -> {
                            // Sierra dithering - good balance
                            setPixel(x + 1, y,     err, 5f / 32f)
                            setPixel(x + 2, y,     err, 3f / 32f)
                            setPixel(x - 2, y + 1, err, 2f / 32f)
                            setPixel(x - 1, y + 1, err, 4f / 32f)
                            setPixel(x,     y + 1, err, 5f / 32f)
                            setPixel(x + 1, y + 1, err, 4f / 32f)
                            setPixel(x + 2, y + 1, err, 2f / 32f)
                            setPixel(x - 1, y + 2, err, 2f / 32f)
                            setPixel(x,     y + 2, err, 3f / 32f)
                            setPixel(x + 1, y + 2, err, 2f / 32f)
                        }
                        "jarvis" -> {
                            // Jarvis-Judice-Ninke dithering - high quality
                            setPixel(x + 1, y,     err, 7f / 48f)
                            setPixel(x + 2, y,     err, 5f / 48f)
                            setPixel(x - 2, y + 1, err, 3f / 48f)
                            setPixel(x - 1, y + 1, err, 5f / 48f)
                            setPixel(x,     y + 1, err, 7f / 48f)
                            setPixel(x + 1, y + 1, err, 5f / 48f)
                            setPixel(x + 2, y + 1, err, 3f / 48f)
                            setPixel(x - 2, y + 2, err, 1f / 48f)
                            setPixel(x - 1, y + 2, err, 3f / 48f)
                            setPixel(x,     y + 2, err, 5f / 48f)
                            setPixel(x + 1, y + 2, err, 3f / 48f)
                            setPixel(x + 2, y + 2, err, 1f / 48f)
                        }
                        else -> {
                            // Floyd–Steinberg (default)
                            setPixel(x + 1, y,     err, 7f / 16f)
                            setPixel(x - 1, y + 1, err, 3f / 16f)
                            setPixel(x,     y + 1, err, 5f / 16f)
                            setPixel(x + 1, y + 1, err, 1f / 16f)
                        }
                    }
                }
            }
        } else {
            for (i in gray.indices) {
                val x = i % width
                val y = i / width
                val tt = tileThr[(y / tile) * tilesX + (x / tile)]
                out[i] = if (gray[i] > tt) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            }
        }

        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, width, 0, 0, width, height)
        return result
    }






    private fun printFinalBitmapOverBluetooth(finalBitmap: Bitmap, macAddress: String?, useGrayscaleDither: Boolean = true) {
        try {
            // Compose a thermal-friendly framed image at printer resolution
            // Fallback to cropped photo if available to maximize photo area inside frame
            val sourcePhoto: Bitmap = printCroppedBitmap ?: finalBitmap

            // Enhanced printer connection with retry logic
            val connection = establishPrinterConnection(macAddress)
            if (connection == null) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, "Failed to connect to printer after 3 attempts. Please select a different printer.", android.widget.Toast.LENGTH_LONG).show()
                    if (this::printButtonRef.isInitialized) {
                        printButtonRef.isEnabled = true
                        printButtonRef.text = printActionButtonLabel()
                    }
                    // Prompt user to select another printer, then retry automatically
                    promptSelectPrinter { newMac ->
                        savePrinterMac(newMac)
                        GlobalScope.launch(Dispatchers.IO) {
                            try {
                                printFinalBitmapOverBluetooth(finalBitmap, newMac, useGrayscaleDither)
                            } catch (_: Exception) { }
                        }
                    }
                }
                return
            }
            // Use the established connection to print
            printWithConnection(connection, finalBitmap, useGrayscaleDither)
        } catch (e: Exception) {
            e.printStackTrace()
            runOnUiThread { android.widget.Toast.makeText(this, "Printing failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_HEADER_IMAGE && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            val savedPath = saveHeaderFromUri(uri)
            if (savedPath != null) {
                setHeaderImagePath(savedPath)
                Toast.makeText(this, "Custom header set", Toast.LENGTH_SHORT).show()
                // Reopen header editor dialog if it was open
                if (headerEditorDialog == null || !headerEditorDialog!!.isShowing) {
                    showHeaderEditorDialog()
                } else {
                    // Refresh header editor dialog if still open
                    headerEditorRefresh?.invoke()
                }
                try {
                    composeFinalFrameAfterEdit()
                    // Refresh main preview with updated header and footer
                    createPreviewComposition()?.let { composed ->
                        val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                        val c = Canvas(bordered)
                        val p = android.graphics.Paint().apply {
                            color = android.graphics.Color.parseColor("#000000")
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = 4f
                        }
                        c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                        findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
                    }
                } catch (_: Exception) {}
            } else {
                Toast.makeText(this, "Failed to set header", Toast.LENGTH_SHORT).show()
            }
        }

        if (requestCode == REQUEST_PICK_FOOTER_FONT && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            val savedPath = saveFooterFontFromUri(uri)
            if (savedPath != null) {
                footerFontFamily = "file:$savedPath"
                getPrefs().edit().putString(PREF_FOOTER_FONT_FAMILY, footerFontFamily).apply()
                Toast.makeText(this, "Custom font loaded", Toast.LENGTH_SHORT).show()
                footerEditorFontInput?.setText(getFooterFontDisplayName())
                footerEditorRefresh?.invoke()
            }
        }

        if (requestCode == REQUEST_PICK_FOOTER_IMAGE && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            val savedPath = saveFooterFromUri(uri)
            if (savedPath != null) {
                setFooterImagePath(savedPath)
                footerType = "image"
                getPrefs().edit().putString(PREF_FOOTER_TYPE, "image").apply()
                Toast.makeText(this, "Custom footer image set", Toast.LENGTH_SHORT).show()

                // If footer editor dialog is open, refresh it without closing
                footerEditorRefresh?.invoke()

                // Also update main preview
                try {
                    composeFinalFrameAfterEdit()
                    createPreviewComposition()?.let { composed ->
                        val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                        val c = Canvas(bordered)
                        val p = android.graphics.Paint().apply {
                            color = android.graphics.Color.parseColor("#000000")
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = 4f
                        }
                        c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                        findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
                    }
                } catch (_: Exception) {}
            } else {
                Toast.makeText(this, "Failed to set footer image", Toast.LENGTH_SHORT).show()
            }
        }

        if (requestCode == REQUEST_PICK_FRAME_TEMPLATE && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            val savedPath = saveFrameTemplateFromUri(uri)
            if (savedPath != null) {
                // Get existing templates
                val templates = getFrameTemplates()
                val newId = System.currentTimeMillis().toString()
                val defaultName = "Template ${templates.size + 1}"

                // Show dialog to enter name
                val nameInput = android.widget.EditText(this)
                nameInput.setText(defaultName)
                nameInput.setSelection(defaultName.length)

                AlertDialog.Builder(this)
                    .setTitle("Template Name")
                    .setMessage("Enter a name for this template:")
                    .setView(nameInput)
                    .setPositiveButton("Add") { _, _ ->
                        val templateName = nameInput.text.toString().trim().takeIf { it.isNotEmpty() } ?: defaultName
                        val newTemplate = FrameTemplate(newId, templateName, savedPath)
                        val updatedTemplates = templates + newTemplate
                        saveFrameTemplates(updatedTemplates)
                        setSelectedFrameTemplateId(newId)

                        Toast.makeText(this, "Template added: $templateName", Toast.LENGTH_SHORT).show()

                        // Reopen the dialog if it was pending
                        pendingFrameTemplateDialog?.dismiss()
                        pendingFrameTemplateDialog = null
                        showFrameTemplateDialog()

                        // Refresh preview with template applied
                        try {
                            composeFinalFrameAfterEdit()
                            createPreviewComposition()?.let { composed ->
                                val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
                                val c = Canvas(bordered)
                                val p = android.graphics.Paint().apply {
                                    color = android.graphics.Color.parseColor("#000000")
                                    style = android.graphics.Paint.Style.STROKE
                                    strokeWidth = 4f
                                }
                                c.drawRect(2f, 2f, bordered.width - 2f, bordered.height - 2f, p)
                                findViewById<ImageView>(R.id.capturedImageView)?.setImageBitmap(bordered)
                            }
                        } catch (_: Exception) {}
                    }
                    .setNegativeButton("Cancel") { _, _ ->
                        // Delete the saved file if cancelled
                        try {
                            java.io.File(savedPath).delete()
                        } catch (_: Exception) {}
                        // Reopen the dialog if it was pending
                        pendingFrameTemplateDialog?.dismiss()
                        pendingFrameTemplateDialog = null
                        showFrameTemplateDialog()
                    }
                    .setOnCancelListener {
                        // Delete the saved file if cancelled
                        try {
                            java.io.File(savedPath).delete()
                        } catch (_: Exception) {}
                        // Reopen the dialog if it was pending
                        pendingFrameTemplateDialog?.dismiss()
                        pendingFrameTemplateDialog = null
                        showFrameTemplateDialog()
                    }
                    .show()
            } else {
                Toast.makeText(this, "Failed to save frame template", Toast.LENGTH_SHORT).show()
                // Reopen the dialog if it was pending
                pendingFrameTemplateDialog?.dismiss()
                pendingFrameTemplateDialog = null
                showFrameTemplateDialog()
            }
        }

        if (requestCode == REQUEST_PICK_REPRINT_IMAGE && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            try {
                // Load image from URI
                val inputStream = contentResolver.openInputStream(uri) ?: return
                val bitmap = BitmapFactory.decodeStream(inputStream)
                inputStream.close()

                if (bitmap != null) {
                    // Show preview dialog with print options
                    showReprintPreviewDialog(bitmap)
                } else {
                    Toast.makeText(this, "Failed to load image", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        // Printing page background chosen from the gallery
        if (requestCode == SelphyPrintingOverlay.REQUEST_PICK_BG && resultCode == RESULT_OK && data != null) {
            val uri: Uri? = data.data
            if (uri != null) {
                try {
                    val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, uri)
                    val savedPath = saveImageToInternalStorage(bitmap, "printing")
                    if (savedPath != null) {
                        bgPrefs.edit().putString(SelphyPrintingOverlay.PREF_BG, savedPath).apply()
                        (printingProgressOverlay as? SelphyPrintingOverlay)?.loadBackground()
                        Toast.makeText(this, R.string.selphy_printing_bg_updated, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Error saving image", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Handle background image selection
        if (requestCode == 1004 && resultCode == RESULT_OK && data != null) {
            val selectedImageUri: Uri? = data.data
            if (selectedImageUri != null) {
                try {
                    val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, selectedImageUri)
                    val savedPath = saveImageToInternalStorage(bitmap, "preview")
                    if (savedPath != null) {
                        setBackground(savedPath)
                    } else {
                        Toast.makeText(this, "Error saving image", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadBackground() {
        val overridePath = bgPrefs.getString(PREF_PREVIEW_BG, null)
        val pageId = if (isCanonSelphyPhotoMode()) {
            EditedDefaultBackgrounds.PREVIEW_PHOTO
        } else {
            EditedDefaultBackgrounds.PREVIEW
        }
        val bgPath = EditedDefaultBackgrounds.resolvePath(this, overridePath, pageId)
        val defaultRes = previewDefaultBackgroundRes()
        if (bgPath != null) {
            try {
                val bitmap = BitmapFactory.decodeFile(bgPath)
                rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            } catch (e: Exception) {
                rootLayout.setBackgroundResource(defaultRes)
            }
        } else {
            rootLayout.setBackgroundResource(defaultRes)
        }
    }

    override fun onDestroy() {
        testPrintHandler.removeCallbacksAndMessages(null)
        SelphySystemPrintHelper.stopWatching()
        dismissPrintingProgressOverlay()
        releasePrintIdle()
        super.onDestroy()
    }

    private fun showBackgroundSelectionDialog() {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        // Add default option — clears override; uses edited default from home editor if set
        options.add("Default Image")
        actions.add {
            bgPrefs.edit().remove(PREF_PREVIEW_BG).apply()
            loadBackground()
            Toast.makeText(this, "Background set to default", Toast.LENGTH_SHORT).show()
        }

        // Add gallery option
        options.add("Choose from Gallery")
        actions.add {
            openGallery()
        }

        AlertDialog.Builder(this)
            .setTitle("Change Background")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setBackground(imagePath: String) {
        try {
            val bitmap = BitmapFactory.decodeFile(imagePath)
            rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            bgPrefs.edit().putString(PREF_PREVIEW_BG, imagePath).apply()
            Toast.makeText(this, "Background updated", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, 1004)
    }

    private fun saveImageToInternalStorage(bitmap: Bitmap, prefix: String): String? {
        return try {
            val fileName = "${prefix}_bg_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            val fos = java.io.FileOutputStream(file)
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            fos.close()
            file.absolutePath
        } catch (e: java.io.IOException) {
            e.printStackTrace()
            null
        }
    }
} 
