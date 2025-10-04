package com.themchl.photoboothapp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.Button
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.widget.TextView
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Canvas
import android.graphics.Paint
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
import androidx.appcompat.app.AlertDialog
import android.content.SharedPreferences
import kotlin.math.pow
import android.widget.Toast
import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import android.util.TypedValue
import android.provider.MediaStore
import android.content.ContentValues
import android.os.Environment
import android.media.MediaScannerConnection

class PhotoPreviewActivity : AppCompatActivity() {
    private var finalCompositedBitmap: Bitmap? = null
    private var printCroppedBitmap: Bitmap? = null
    private var printDateText: String = ""
    private lateinit var printButtonRef: Button
    private var footerLeftTextPrint: String = "@THE.MCHL"
    private var footerFontSize: Float = 0.035f  // Relative to frame height
    private var uiBottomLeftTextView: TextView? = null
    private var uiBottomRightTextView: TextView? = null
    private var copiesCount: Int = 1
    private var showDateInFooter: Boolean = true
    private var footerAlign: String = "left" // left, center, right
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

        // Alignment for footer text
        when (footerAlign) {
            "center" -> {
                leftView?.text = footerLeftTextPrint
                leftView?.textAlignment = View.TEXT_ALIGNMENT_CENTER
                leftView?.let {
                    val lp = it.layoutParams
                    lp.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    it.layoutParams = lp
                }
            }
            "right" -> {
                leftView?.text = ""
                rightView?.visibility = if (showDateInFooter) View.VISIBLE else View.GONE
                // Put footer text on right view when aligning right
                rightView?.text = (if (showDateInFooter) "$printDateText   " else "") + footerLeftTextPrint
                rightView?.textAlignment = View.TEXT_ALIGNMENT_VIEW_END
                leftView?.let {
                    val lp = it.layoutParams
                    lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    it.layoutParams = lp
                }
            }
            else -> { // left
                leftView?.text = footerLeftTextPrint
                leftView?.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                leftView?.let {
                    val lp = it.layoutParams
                    lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    it.layoutParams = lp
                }
            }
        }
    }

    private fun showPrintPreviewDialog() {
        try {
            val bmp = finalCompositedBitmap
            if (bmp == null) {
                Toast.makeText(this, "No composed image yet. Take/compose again.", Toast.LENGTH_SHORT).show()
                return
            }
            val iv = ImageView(this)
            iv.adjustViewBounds = true
            iv.setImageBitmap(bmp)
            AlertDialog.Builder(this)
                .setTitle("Print preview")
                .setView(iv)
                .setPositiveButton("Close", null)
                .show()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Error showing preview: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    // Temporary print tuning state
    private var brightnessOffsetPercent: Int = 0      // -20..+20
    private var autoExposureEnabled: Boolean = false
    private fun mmToPxLocal(mm: Float, dpi: Int): Int = ((mm * dpi) / 25.4f).roundToInt()

    private fun cropCenterToAspect(src: Bitmap, targetAspect: Float): Bitmap {
        val srcW = src.width
        val srcH = src.height
        val srcAspect = srcW.toFloat() / srcH.toFloat()
        return if (srcAspect > targetAspect) {
            // Too wide, crop width
            val newW = (srcH * targetAspect).toInt()
            val x = (srcW - newW) / 2
            Bitmap.createBitmap(src, x.coerceAtLeast(0), 0, newW.coerceAtMost(srcW), srcH)
        } else if (srcAspect < targetAspect) {
            // Too tall, crop height
            val newH = (srcW / targetAspect).toInt()
            val y = (srcH - newH) / 2
            Bitmap.createBitmap(src, 0, y.coerceAtLeast(0), srcW, newH.coerceAtMost(srcH))
        } else src
    }

    private fun decodeBitmapWithExifOrientation(path: String, mirrorHorizontally: Boolean = true): Bitmap? {
        try {
            val bmp = BitmapFactory.decodeFile(path) ?: return null
            val exif = ExifInterface(path)
            val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_NORMAL -> {}
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                    matrix.setRotate(180f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            }
            // Optional horizontal mirror (selfie correction)
            if (mirrorHorizontally) {
                matrix.postScale(-1f, 1f, bmp.width / 2f, bmp.height / 2f)
            }
            return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        } catch (_: Exception) {
            return BitmapFactory.decodeFile(path)
        }
    }
    // Save a bitmap into app-specific external storage: Android/data/com.../files/Photobooth
    private fun saveBitmapToAppExternal(bitmap: Bitmap, quality: Int = 95): java.io.File? {
        return try {
            val dir = getExternalFilesDir("Photobooth")
            if (dir != null && !dir.exists()) {
                dir.mkdirs()
            }
            val outFile = java.io.File(dir, "photobooth_output_" + System.currentTimeMillis() + ".jpg")
            val fos = java.io.FileOutputStream(outFile)
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, fos)
            fos.flush()
            fos.close()
            outFile
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    // Save a bitmap directly to the user's Gallery under Pictures/THE MCHL
    private fun saveBitmapToGallery(bitmap: Bitmap, quality: Int = 95): Boolean {
        return try {
            val filename = "THE_MCHL_" + System.currentTimeMillis() + ".jpg"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.WIDTH, bitmap.width)
                    put(MediaStore.Images.Media.HEIGHT, bitmap.height)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/THE MCHL")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                    true
                } else false
            } else {
                // Pre-Android 10: write to Pictures/THE MCHL and scan
                val dir = java.io.File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "THE MCHL")
                if (!dir.exists()) dir.mkdirs()
                val outFile = java.io.File(dir, filename)
                java.io.FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, fos)
                    fos.flush()
                }
                MediaScannerConnection.scanFile(this, arrayOf(outFile.absolutePath), arrayOf("image/jpeg"), null)
                true
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }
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

    // --- Print tuning helpers ---
    private fun applyBrightnessOffset(src: Bitmap, percent: Int): Bitmap {
        if (percent == 0) return src
        val translate = (percent.coerceIn(-20, 20) / 100f) * 255f
        val cm = ColorMatrix(
            floatArrayOf(
                1f, 0f, 0f, 0f, translate,
                0f, 1f, 0f, 0f, translate,
                0f, 0f, 1f, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.colorFilter = ColorMatrixColorFilter(cm)
        c.drawBitmap(src, 0f, 0f, p)
        return out
    }
    private fun estimateGammaForAutoExposure(src: Bitmap): Float {
        // Sample pixels to estimate average luminance
        var sum = 0f
        var count = 0
        val stepX = (src.width / 80).coerceAtLeast(1)
        val stepY = (src.height / 80).coerceAtLeast(1)
        val pixels = IntArray(src.width * src.height)
        src.getPixels(pixels, 0, src.width, 0, 0, src.width, src.height)
        var y = 0
        while (y < src.height) {
            var x = 0
            while (x < src.width) {
                val p = pixels[y * src.width + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val l = 0.299f * r + 0.587f * g + 0.114f * b
                sum += l
                count++
                x += stepX
            }
            y += stepY
        }
        val avg = if (count > 0) sum / count else 128f
        // Target midtone ~130. Adjust gamma gently
        return when {
            avg < 115f -> 0.88f  // brighten
            avg < 130f -> 0.94f
            avg > 160f -> 1.12f  // darken
            avg > 140f -> 1.05f
            else -> 1.0f
        }
    }
    companion object {
        private const val REQ_BT_CONNECT = 2001
        private const val REQ_BT_ENABLE = 2002
        private const val REQ_BT_SETTINGS = 2003
        private const val PREF_PRINTER_MAC = "pref_printer_mac"
        private const val PREF_PRINT_BRIGHTNESS = "pref_print_brightness"
        private const val PREF_PRINT_AUTO_EXPOSURE = "pref_print_auto_exposure"
        private const val PREF_FOOTER_TEXT = "pref_footer_text"
        private const val PREF_FOOTER_FONT = "pref_footer_font"
        private const val PREF_SHOW_DATE = "pref_show_date"
        private const val PREF_FOOTER_ALIGN = "pref_footer_align"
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
    private fun savePrinterMac(mac: String) { getPrefs().edit().putString(PREF_PRINTER_MAC, mac).apply() }
    private fun clearSavedPrinterMac() { getPrefs().edit().remove(PREF_PRINTER_MAC).apply() }
    private fun loadPrintTuning() {
        val p = getPrefs()
        brightnessOffsetPercent = p.getInt(PREF_PRINT_BRIGHTNESS, 0)
        autoExposureEnabled = p.getBoolean(PREF_PRINT_AUTO_EXPOSURE, false)
        footerLeftTextPrint = p.getString(PREF_FOOTER_TEXT, footerLeftTextPrint) ?: footerLeftTextPrint
        footerFontSize = p.getFloat(PREF_FOOTER_FONT, footerFontSize)
        showDateInFooter = p.getBoolean(PREF_SHOW_DATE, true)
        footerAlign = p.getString(PREF_FOOTER_ALIGN, footerAlign) ?: footerAlign
    }
    private fun savePrintTuning() {
        getPrefs().edit()
            .putInt(PREF_PRINT_BRIGHTNESS, brightnessOffsetPercent)
            .putBoolean(PREF_PRINT_AUTO_EXPOSURE, autoExposureEnabled)
            .putString(PREF_FOOTER_TEXT, footerLeftTextPrint)
            .putFloat(PREF_FOOTER_FONT, footerFontSize)
            .apply()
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
            val sourcePhoto: Bitmap = printCroppedBitmap ?: finalBitmap
            
            // Max width: set printer width to 80mm and 32 cols (avoid aggressive text scaling)
            val printer = com.dantsu.escposprinter.EscPosPrinter(connection, 203, 80f, 32)
            printer.useEscAsteriskCommand(false)  // Use GS v 0 for better size control

            // Target physical size: full printable width in portrait orientation
            val dpi = try { printer.printerDpi } catch (_: Throwable) { 203 }
            val deviceWidth = try { printer.printerWidthPx } catch (_: Throwable) { 576 }
            // In portrait mode: use full paper width, height will be determined by aspect ratio
            val paperWidthMm = 80f  // 80mm paper width
            val paperWidthPx = printer.mmToPx(paperWidthMm)
            // Use full printer width, must be multiple of 8 for ESC/POS
            val targetW = ((paperWidthPx / 8) * 8).coerceAtMost(deviceWidth)
            // Ensure we're using the maximum available printer width
            val actualPrinterWidth = kotlin.math.min(targetW, deviceWidth)
            // Decide layout: use explicit layoutMode instead of numPhotos to avoid Duo misclassification
            val layoutModeForPrint = intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
            val isGrid2x2 = layoutModeForPrint == "2x2"
            val isDuo = layoutModeForPrint == "duo"
            val is4x2 = layoutModeForPrint == "4x2"
            
            // Paper length: 110mm for most layouts, 190mm for 4x2 (longer strip)
            val targetH = if (is4x2) printer.mmToPx(190f) else printer.mmToPx(110f)
            Log.d("PRINT", "dpi=$dpi actualPrinterWidth=$actualPrinterWidth targetH=$targetH")

            val canvasBmp = Bitmap.createBitmap(actualPrinterWidth, targetH, Bitmap.Config.ARGB_8888)
            val c = Canvas(canvasBmp)
            c.drawColor(android.graphics.Color.WHITE)

            // Draw main logo at the top (matching preview)
            val logoBmp = android.graphics.BitmapFactory.decodeResource(resources, R.drawable.frame_logo)
            // Use consistent logo height for all layouts (7.7mm)
            val logoH = (targetH * 0.07f).toInt()  // 7.7mm for all layouts
            // Logo width will be calculated after photo width is determined
            // Alignment controls (you can change these to "north|center|south" and "west|center|east")
            val verticalAlign = "north"
            val horizontalAlign = "west"
            // Gaps and pads
            val gapAfterLogo = (targetH * 0.01f).toInt()  // Reduced gap after logo
            val gapBeforeFooter = 0  // No gap before footer - text right next to photo
            // Use fixed footer text size for all layouts to keep consistent sizing
            val footerTextSize = if (is4x2) printer.mmToPx(3.5f).toFloat() else targetH * 0.035f
            val sidePad = (actualPrinterWidth * 0.005f).toInt()  // Much smaller side padding for west alignment
            val topPadPx = 0   // No top margin - logo from previous print will be at the very top
            val bottomPadPx = 0  // No bottom margin - logo will be at the very bottom
            // Enforced side margins: 5 mm left/right
            val sideMarginPx = printer.mmToPx(4f)  // 4 mm side margins
            val contentWidthPx = (actualPrinterWidth - (2 * sideMarginPx)).coerceAtLeast(8)
            // Photo sizing (maintain AR)
            // Defer logo/photo/text placement until we compute block origin

            // Draw photo maintaining original aspect ratio while filling at least 85% of paper width
            val targetPhotoW = printer.mmToPx(68f)  // 6.8 cm photo width
            val maxPhotoH = (targetH * 0.75f).toInt()  // Allow space for logo and footer with longer paper
            
            // Calculate photo size maintaining original aspect ratio
            val srcRatio = sourcePhoto.width.toFloat() / sourcePhoto.height
            val finalPhotoW = kotlin.math.min(targetPhotoW, contentWidthPx)
            val finalPhotoH = (finalPhotoW / srcRatio).toInt()
            
            // Ensure the photo doesn't exceed the available height
            val adjustedPhotoH = if (finalPhotoH > maxPhotoH) maxPhotoH else finalPhotoH
            val adjustedPhotoW = (adjustedPhotoH * srcRatio).toInt()

            val gridGutterPx = printer.mmToPx(2f) // ~2 mm gutter
            val (blockWidth, blockHeightCalc) = when {
                isDuo -> {
                    // Duo: two stacked landscape crops, 68mm width like single
                    val cellW = printer.mmToPx(68f)  // 68mm width like single photo
                    val cellH = (maxPhotoH - gridGutterPx) / 2
                    cellW to (cellH * 2 + gridGutterPx)
                }
                is4x2 -> {
                    // 4x2: 4 rows x 2 columns, longer paper, 33mm per image
                    val cellW = printer.mmToPx(33f)  // 33mm per image
                    val cellH = (maxPhotoH - gridGutterPx * 3) / 4
                    (cellW * 2 + gridGutterPx) to (cellH * 4 + gridGutterPx * 3)
                }
                isGrid2x2 -> {
                    // 2x2 grid within content area; each cell width fits two columns plus one gutter
                    val cellW = ((contentWidthPx - gridGutterPx) / 2)
                    // Keep aspect ratio per cell
                    val cellHByAR = (cellW / srcRatio).toInt()
                    // Available vertical for grid (cap by maxPhotoH area)
                    val totalGridH = (cellHByAR * 2) + gridGutterPx
                    // Limit by maxPhotoH too
                    val gridH = kotlin.math.min(totalGridH, maxPhotoH)
                    val adjustedCellH = ((gridH - gridGutterPx) / 2)
                    val adjustedCellW = (adjustedCellH * srcRatio).toInt().coerceAtMost(cellW)
                    (adjustedCellW * 2 + gridGutterPx) to (adjustedCellH * 2 + gridGutterPx)
                }
                else -> {
                    // Single photo block dims
                    adjustedPhotoW to adjustedPhotoH
                }
            }
            
            // Calculate logo width maintaining original aspect ratio
            val logoAspectRatio = logoBmp.width.toFloat() / logoBmp.height.toFloat()
            val logoW = (logoH * logoAspectRatio).toInt()  // Maintain original logo proportions
            
            // Compute whole-block size and origin by alignment (no logo at top)
            val blockHeight = blockHeightCalc + gapBeforeFooter + footerTextSize.toInt()
            val blockTop = when (verticalAlign.lowercase()) {
                "north" -> topPadPx
                "south" -> (targetH - blockHeight - bottomPadPx).coerceAtLeast(0)
                else -> ((targetH - blockHeight) / 2).coerceAtLeast(0)
            }
            
            // Left align everything on the paper, with custom margins for specific layouts
            val blockLeft = when {
                is4x2 -> {
                    // Custom margins for 4x2: 3mm left, 5mm right
                    printer.mmToPx(3f)  // 3mm left margin
                }
                isDuo -> {
                    // Custom margins for Duo: 5mm left, 7mm right
                    printer.mmToPx(5f)  // 5mm left margin
                }
                else -> {
                    // Default centering for other layouts
                    (sideMarginPx + ((contentWidthPx - blockWidth) / 2) - printer.mmToPx(2f))
                        .coerceAtLeast(sideMarginPx)
                }
            }
            
            // Ensure we don't go negative (safety check)
            val safeBlockLeft = blockLeft.coerceAtLeast(0)
            
            // Log centering information for debugging
            Log.d("PRINT", "Paper width: $actualPrinterWidth, Block width: $blockWidth, Block left: $safeBlockLeft")

            // Place photo at the top (no logo above)
            val photoLeft = safeBlockLeft
            val photoTop = blockTop
            when {
                isDuo -> {
                    // Duo: two stacked landscape crops
                    val cellW = blockWidth
                    val cellH = (blockHeightCalc - gridGutterPx) / 2
                    val photoPaths = intent.getStringArrayListExtra("photoPaths")
                    val topRect = android.graphics.Rect(photoLeft, photoTop, photoLeft + cellW, photoTop + cellH)
                    val bottomRect = android.graphics.Rect(photoLeft, photoTop + cellH + gridGutterPx, photoLeft + cellW, photoTop + cellH * 2 + gridGutterPx)
                    
                    if (photoPaths != null && photoPaths.size >= 2) {
                        val topBmp = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: sourcePhoto
                        val bottomBmp = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: sourcePhoto
                        val topCropped = cropCenterToAspect(topBmp, 16f/9f)
                        val bottomCropped = cropCenterToAspect(bottomBmp, 16f/9f)
                        val topScaled = Bitmap.createScaledBitmap(topCropped, cellW, cellH, true)
                        val bottomScaled = Bitmap.createScaledBitmap(bottomCropped, cellW, cellH, true)
                        c.drawBitmap(topScaled, null, topRect, null)
                        c.drawBitmap(bottomScaled, null, bottomRect, null)
                    } else {
                        val cropped = cropCenterToAspect(sourcePhoto, 16f/9f)
                        val scaled = Bitmap.createScaledBitmap(cropped, cellW, cellH, true)
                        c.drawBitmap(scaled, null, topRect, null)
                        c.drawBitmap(scaled, null, bottomRect, null)
                    }
                }
                is4x2 -> {
                    // 4x2: 4 rows x 2 columns, duplicated per row
                    val cellW = (blockWidth - gridGutterPx) / 2
                    val cellH = (blockHeightCalc - gridGutterPx * 3) / 4
                    val photoPaths = intent.getStringArrayListExtra("photoPaths")
                    
                    for (row in 0 until 4) {
                        val bmp = if (photoPaths != null && photoPaths.size > row) {
                            decodeBitmapWithExifOrientation(photoPaths[row], mirrorHorizontally = false) ?: sourcePhoto
                        } else sourcePhoto
                        val scaled = Bitmap.createScaledBitmap(bmp, cellW, cellH, true)
                        val topY = photoTop + row * (cellH + gridGutterPx)
                        val rect1 = android.graphics.Rect(photoLeft, topY, photoLeft + cellW, topY + cellH)
                        val rect2 = android.graphics.Rect(photoLeft + cellW + gridGutterPx, topY, photoLeft + cellW * 2 + gridGutterPx, topY + cellH)
                        c.drawBitmap(scaled, null, rect1, null)
                        c.drawBitmap(scaled, null, rect2, null)
                    }
                }
                isGrid2x2 -> {
                    // 2x2 grid draw
                    val cellW = (blockWidth - gridGutterPx) / 2
                    val cellH = (cellW / srcRatio).toInt()
                    val rowH = cellH
                    val colW = cellW
                    // positions
                    val x0 = photoLeft
                    val x1 = photoLeft + colW + gridGutterPx
                    val y0 = photoTop
                    val y1 = photoTop + rowH + gridGutterPx
                    val cells = arrayOf(
                        android.graphics.Rect(x0, y0, x0 + colW, y0 + rowH),
                        android.graphics.Rect(x1, y0, x1 + colW, y0 + rowH),
                        android.graphics.Rect(x0, y1, x0 + colW, y1 + rowH),
                        android.graphics.Rect(x1, y1, x1 + colW, y1 + rowH),
                    )
                    // Load up to 4 images from intent extras; if fewer, duplicate first
                    val paths = intent.getStringArrayListExtra("photoPaths")
                    val bitmaps = ArrayList<Bitmap>(4)
                    for (i in 0 until 4) {
                        val bmp: Bitmap = if (paths != null && i < paths.size) {
                            BitmapFactory.decodeFile(paths[i]) ?: sourcePhoto
                        } else sourcePhoto
                        // Scale maintaining AR to fit cell
                        val srcR = bmp.width.toFloat() / bmp.height.toFloat()
                        val dstR = colW.toFloat() / rowH.toFloat()
                        val scaledW: Int
                        val scaledH: Int
                        if (srcR > dstR) {
                            scaledW = colW
                            scaledH = (colW / srcR).toInt()
                        } else {
                            scaledH = rowH
                            scaledW = (rowH * srcR).toInt()
                        }
                        val scaled = Bitmap.createScaledBitmap(bmp, scaledW, scaledH, true)
                        // Center inside destination rect by drawing into that rect (will scale to fill)
                        c.drawBitmap(scaled, null, cells[i], null)
                    }
                }
                else -> {
                    // Single photo
                    val photoDst = android.graphics.Rect(photoLeft, photoTop, photoLeft + adjustedPhotoW, photoTop + adjustedPhotoH)
                    c.drawBitmap(android.graphics.Bitmap.createScaledBitmap(sourcePhoto, adjustedPhotoW, adjustedPhotoH, true), null, photoDst, null)
                }
            }

            // Draw footer texts closer to photo
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.parseColor("#32620e")
                textSize = footerTextSize
                isFakeBoldText = true
            }
            val leftText = footerLeftTextPrint.ifBlank { "@THE.MCHL" }
            val footerTopY = when {
                isDuo || is4x2 || isGrid2x2 -> photoTop + blockHeightCalc
                else -> photoTop + adjustedPhotoH
            }
            val footerBaseline = (footerTopY + gapBeforeFooter + footerTextSize * 0.9f)
            // Footer inline with image bounds
            val contentLeft = photoLeft
            val contentRight = photoLeft + blockWidth
            c.drawText(leftText, contentLeft.toFloat(), footerBaseline, textPaint)
            val rightText = printDateText.ifBlank { "" }
            val dateWidth = textPaint.measureText(rightText)
            c.drawText(rightText, (contentRight - dateWidth).toFloat(), footerBaseline, textPaint)

            // Place logo at the very bottom and shift 0.5 cm to the left (bounded)
            val logoLeft = (((actualPrinterWidth - logoW) / 2) - printer.mmToPx(2f)).coerceAtLeast(0)
            val logoTop = targetH - logoH - 1  // 1px from bottom edge (even lower)
            val logoDstBottom = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoW, logoTop + logoH)
            c.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logoBmp, logoW, logoH, true), null, logoDstBottom, null)

            // Convert to high-contrast mono for thermal (includes logo at bottom)
            // Apply print tuning: brightness and optional auto-exposure gamma tweak
            val tunedCanvasBmp = applyBrightnessOffset(canvasBmp, brightnessOffsetPercent)
            val gammaForRun = if (autoExposureEnabled) estimateGammaForAutoExposure(tunedCanvasBmp) else 1.0f
            val processed = toThermalMonochromeEnhanced(
                tunedCanvasBmp,
                gamma = gammaForRun,       // auto exposure may tweak gamma slightly
                sharpenAmount = 0.0f,     // no sharpening to preserve natural dithering
                useOtsu = false,          // disable Otsu for better facial detail
                dithering = true,
                shadowLift = 0.0f,        // no shadow lift to preserve natural contrast
                localThresholdTile = 1,   // single pixel for true error diffusion
                localK = 0.0f,            // no local threshold for natural dithering
                errorDiffusionType = "atkinson"  // Atkinson dithering - better for thermal printers
            )
            // No rotation - print in portrait orientation
            val rotatedProcessed = processed

            // Reset printer (ESC @) then RAW image bytes at forced width
            connection.write(byteArrayOf(0x1B, 0x40))
            // Left align for consistent positioning (we handle centering in the image)
            connection.write(byteArrayOf(0x1B, 0x61, 0x00)) // ESC a 0 (left align)
            // Always use zero left margin for predictable positioning
            connection.write(byteArrayOf(0x1D, 0x4C, 0x00, 0x00)) // GS L 0 0 (left margin)
            val cmds = com.dantsu.escposprinter.EscPosPrinterCommands(connection)
            
            // Print the full image (photo + footer + logo at bottom)
            // Use conservative chunk sizes and recover from OOM by reducing slice height.
            var sliceHeight = 192
            var y = 0
            while (y < rotatedProcessed.height) {
                val remaining = rotatedProcessed.height - y
                val h = kotlin.math.min(sliceHeight, remaining)
                try {
                    val slice = Bitmap.createBitmap(rotatedProcessed, 0, y, rotatedProcessed.width, h)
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

            // Cut the paper after the full image (optional)
            if (doCutAfter) {
                cmds.feedPaper(printer.mmToPx(0f))
                cmds.cutPaper()
            }

            // Disconnect after printing (optional)
            if (disconnectAfter) {
                connection.disconnect()
            }
            
            // Success toast handled by caller when appropriate
            
        } catch (e: Exception) {
            e.printStackTrace()
            runOnUiThread { android.widget.Toast.makeText(this, "Printing failed: ${e.message}", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }

    private fun printMultipleCopiesSingleConnection(finalBitmap: Bitmap, macAddress: String?, copies: Int, useGrayscaleDither: Boolean = true) {
        try {
            val connection = establishPrinterConnection(macAddress)
            if (connection == null) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, "Failed to connect to printer after 3 attempts. Please select a different printer.", android.widget.Toast.LENGTH_LONG).show()
                    if (this::printButtonRef.isInitialized) {
                        printButtonRef.isEnabled = true
                        printButtonRef.text = "PRINT"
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
    private fun showPrintTuningDialog() {
        val ctx = this
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        container.setPadding((16 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (16 * resources.displayMetrics.density).toInt(), 0)

        val title = android.widget.TextView(ctx)
        title.text = "Brightness (${brightnessOffsetPercent}%)"
        title.setPadding(0, 0, 0, (4 * resources.displayMetrics.density).toInt())
        container.addView(title)

        val seek = android.widget.SeekBar(ctx)
        seek.max = 40 // -20 .. +20
        seek.progress = brightnessOffsetPercent + 20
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

        val autoCb = android.widget.CheckBox(ctx)
        autoCb.text = "Auto exposure"
        autoCb.isChecked = autoExposureEnabled
        container.addView(autoCb)

        val dlg = AlertDialog.Builder(ctx)
            .setTitle("Print adjustments")
            .setView(container)
            .setPositiveButton("OK") { d, _ ->
                autoExposureEnabled = autoCb.isChecked
                brightnessOffsetPercent = seek.progress - 20
                savePrintTuning()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .create()

        seek.setOnSeekBarChangeListener(object: android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val value = progress - 20
                title.text = "Brightness (${value}%)"
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        minus5.setOnClickListener {
            val newVal = (brightnessOffsetPercent - 5).coerceIn(-20, 20)
            seek.progress = newVal + 20
        }
        plus5.setOnClickListener {
            val newVal = (brightnessOffsetPercent + 5).coerceIn(-20, 20)
            seek.progress = newVal + 20
        }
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
                    val bmp = buildFooterPreviewBitmap(leftInput.text.toString(), printDateText, footerFontSize)
                    if (bmp != null) preview.setImageBitmap(bmp)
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
                        footerLeftTextPrint = leftInput.text.toString().ifBlank { "@THE.MCHL" }
                        // persist date visibility and alignment too
                        showDateInFooter = dateSwitch.isChecked
                        footerAlign = when (group.checkedRadioButtonId) {
                            centerRadio.id -> "center"
                            rightRadio.id -> "right"
                            else -> "left"
                        }
                        savePrintTuning()
                        // Immediately refresh the on-screen preview text/size
                        refreshFooterPreviewUI()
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
        var previewH = (previewW * (11f / 8f)).toInt()
        if (layoutMode == "4x2") {
            // Make the preview paper longer for 4x2 to place footer at the bottom (190mm vs 110mm)
            previewH = (previewW * (19f / 8f)).toInt() // 190mm/80mm ratio
        }
        val canvas = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvas)
        c.drawColor(android.graphics.Color.WHITE)
        val logo = android.graphics.BitmapFactory.decodeResource(resources, R.drawable.frame_logo)
        val logoAR = logo.width.toFloat() / logo.height.toFloat()
        // Use consistent logo height for all layouts (7.7mm equivalent)
        val logoH = (previewH * 0.07f).toInt()  // Consistent sizing for all layouts
        val logoW = (logoH * logoAR).toInt()
        val logoLeft = (previewW - logoW) / 2
        val logoTop = (previewH * 0.03f).toInt()
        c.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoW, logoH, true), null, android.graphics.Rect(logoLeft, logoTop, logoLeft + logoW, logoTop + logoH), null)
        val logoBottom = logoTop + logoH
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Image area
        val availableHeight = (previewH * 0.82f).toInt() - logoBottom
        val photoAR = 8f / 11f
        val maxPhotoW = (previewW * 0.92f).toInt()
        val widthFromHeight = (availableHeight * photoAR).toInt()
        val photoW = kotlin.math.min(maxPhotoW, widthFromHeight)
        val photoH = (photoW / photoAR).toInt()
        val photoLeft = (previewW - photoW) / 2
        val photoTop = logoBottom + (previewH * 0.02f).toInt()
        
        // Render per layout for live footer editor preview as well
        if (layoutMode == "2x2") {
            // Draw 2x2 grid
            val gutter = (previewW * 0.02).toInt()
            val cellWidth = ((previewW * 0.92f - gutter) / 2).toInt()
            val cellHeight = ((availableHeight - gutter) / 2).toInt()
            val startY = logoBottom + (previewH * 0.02f).toInt()
            
            val positions = arrayOf(
                android.graphics.Rect(20, startY, 20 + cellWidth, startY + cellHeight),
                android.graphics.Rect(20 + cellWidth + gutter, startY, 20 + cellWidth * 2 + gutter, startY + cellHeight),
                android.graphics.Rect(20, startY + cellHeight + gutter, 20 + cellWidth, startY + cellHeight * 2 + gutter),
                android.graphics.Rect(20 + cellWidth + gutter, startY + cellHeight + gutter, 20 + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
            )
            
            val photoPaths = intent.getStringArrayListExtra("photoPaths")
            val list = arrayListOf<Bitmap>()
            if (photoPaths != null && photoPaths.size >= 4) {
                for (i in 0 until 4) {
                    val b = decodeBitmapWithExifOrientation(photoPaths[i]) ?: src
                    val scaled = Bitmap.createScaledBitmap(b, cellWidth, cellHeight, true)
                    c.drawBitmap(scaled, null, positions[i], null)
                }
            } else {
                for (i in 0 until 4) {
                    val scaled = Bitmap.createScaledBitmap(src, cellWidth, cellHeight, true)
                    c.drawBitmap(scaled, null, positions[i], null)
                }
            }
            
            // Footer aligned to grid bounds
            paint.color = android.graphics.Color.parseColor("#32620e")
            paint.textSize = previewH * fontSize
            paint.isFakeBoldText = true
            val gapBelowImage = (previewH * 0.012f)
            val baseline = (startY + cellHeight * 2 + gutter + gapBelowImage + 15f)
            val gridLeft = 20f
            val gridRight = (20 + cellWidth * 2 + gutter).toFloat()
            when (footerAlign) {
                "center" -> {
                    val totalWidth = paint.measureText(leftText)
                    c.drawText(leftText, (gridLeft + gridRight - totalWidth) / 2f, baseline, paint)
                    if (showDateInFooter) {
                        // date centered under right edge
                        val dw = paint.measureText(dateText)
                        c.drawText(dateText, gridRight - dw, baseline, paint)
                    }
                }
                "right" -> {
                    val combined = if (showDateInFooter) "$dateText   $leftText" else leftText
                    val totalWidth = paint.measureText(combined)
                    c.drawText(combined, gridRight - totalWidth, baseline, paint)
                }
                else -> {
                    c.drawText(leftText, gridLeft, baseline, paint)
                    if (showDateInFooter) {
                        val dateWidth = paint.measureText(dateText)
                        c.drawText(dateText, gridRight - dateWidth, baseline, paint)
                    }
                }
            }
        } else if (layoutMode == "duo") {
            // Duo: crop each to landscape and stack
            val gutter = (previewW * 0.02).toInt()
            val cellW = (previewW * 0.92f).toInt()
            val cellH = ((availableHeight - gutter) / 2)
            val left = (previewW - cellW) / 2
            val startY = logoBottom + (previewH * 0.02f).toInt()
            val topRect = android.graphics.Rect(left, startY, left + cellW, startY + cellH)
            val bottomRect = android.graphics.Rect(left, startY + cellH + gutter, left + cellW, startY + cellH * 2 + gutter)
            val photoPaths = intent.getStringArrayListExtra("photoPaths")
            if (photoPaths != null && photoPaths.size >= 2) {
                // For Duo, do NOT mirror; keep natural orientation like Image 1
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
            paint.color = android.graphics.Color.parseColor("#32620e")
            paint.textSize = previewH * fontSize
            paint.isFakeBoldText = true
            val baseline = (bottomRect.bottom + (previewH * 0.012f) + 15f)
            when (footerAlign) {
                "center" -> {
                    val totalWidth = paint.measureText(leftText)
                    c.drawText(leftText, (left + cellW - totalWidth) / 2f, baseline, paint)
                    if (showDateInFooter) {
                        val dw = paint.measureText(dateText)
                        c.drawText(dateText, (left + cellW - dw), baseline, paint)
                    }
                }
                "right" -> {
                    val combined = if (showDateInFooter) "$dateText   $leftText" else leftText
                    val totalWidth = paint.measureText(combined)
                    c.drawText(combined, (left + cellW - totalWidth), baseline, paint)
                }
                else -> {
                    c.drawText(leftText, left.toFloat(), baseline, paint)
                    if (showDateInFooter) {
                        val dw = paint.measureText(dateText)
                        c.drawText(dateText, (left + cellW - dw), baseline, paint)
                    }
                }
            }
        } else if (layoutMode == "4x2") {
            // 4x2: 4 rows, duplicated columns per row, on long paper
            val gutter = (previewW * 0.02f).toInt()
            val cellW = (previewW - gutter) / 2
            val cellH = (previewH - (previewH * 0.18f).toInt() - gutter * 3) / 4 // leave space for logo/header
            val startY = logoBottom + (previewH * 0.02f).toInt()
            val photoPaths = intent.getStringArrayListExtra("photoPaths")
            for (row in 0 until 4) {
                val b = if (photoPaths != null && photoPaths.size > row) {
                    decodeBitmapWithExifOrientation(photoPaths[row]) ?: src
                } else src
                val scaled = Bitmap.createScaledBitmap(b, cellW, cellH, true)
                val topY = startY + row * (cellH + gutter)
                val rect1 = android.graphics.Rect(0, topY, cellW, topY + cellH)
                val rect2 = android.graphics.Rect(cellW + gutter, topY, previewW, topY + cellH)
                c.drawBitmap(scaled, null, rect1, null)
                c.drawBitmap(scaled, null, rect2, null)
            }
            // Footer along full width
            paint.color = android.graphics.Color.parseColor("#32620e")
            // Use consistent footer text size for all layouts
            paint.textSize = if (layoutMode == "4x2") (previewW * 0.035f) else (previewH * fontSize)
            paint.isFakeBoldText = true
            val baseline = (previewH - (previewH * 0.035f))
            when (footerAlign) {
                "center" -> {
                    val totalWidth = paint.measureText(leftText)
                    c.drawText(leftText, (previewW - totalWidth) / 2f, baseline, paint)
                    if (showDateInFooter) {
                        val dw = paint.measureText(dateText)
                        c.drawText(dateText, (previewW - dw).toFloat(), baseline, paint)
                    }
                }
                "right" -> {
                    val combined = if (showDateInFooter) "$dateText   $leftText" else leftText
                    val totalWidth = paint.measureText(combined)
                    c.drawText(combined, (previewW - totalWidth), baseline, paint)
                }
                else -> {
                    c.drawText(leftText, 0f, baseline, paint)
                    if (showDateInFooter) {
                        val dw = paint.measureText(dateText)
                        c.drawText(dateText, (previewW - dw), baseline, paint)
                    }
                }
            }
        } else {
            // Single photo layout
            c.drawBitmap(Bitmap.createScaledBitmap(src, photoW, photoH, true), null, android.graphics.Rect(photoLeft, photoTop, photoLeft + photoW, photoTop + photoH), null)
            // Footer (slightly lower from the image, ~10px more)
            paint.color = android.graphics.Color.parseColor("#32620e")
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
                        c.drawText(dateText, (photoLeft + photoW - dateWidth), baseline, paint)
                    }
                }
                "right" -> {
                    val combined = if (showDateInFooter) "$dateText   $leftText" else leftText
                    val totalWidth = paint.measureText(combined)
                    c.drawText(combined, (photoLeft + photoW - totalWidth), baseline, paint)
                }
                else -> {
                    c.drawText(leftText, photoLeft.toFloat(), baseline, paint)
                    if (showDateInFooter) {
                        val dateWidth = paint.measureText(dateText)
                        c.drawText(dateText, (photoLeft + photoW - dateWidth), baseline, paint)
                    }
                }
            }
        }
        return canvas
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
            val bmp = buildFooterPreviewBitmap(leftInput.text.toString(), printDateText, footerFontSize)
            if (bmp != null) preview.setImageBitmap(bmp)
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
                footerLeftTextPrint = leftInput.text.toString().ifBlank { "@THE.MCHL" }
                showDateInFooter = dateSwitch.isChecked
                footerAlign = when (group.checkedRadioButtonId) {
                    centerRadio.id -> "center"
                    rightRadio.id -> "right"
                    else -> "left"
                }
                savePrintTuning()
                // Update on-screen preview as well
                refreshFooterPreviewUI()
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
        enterFullscreen()
        loadPrintTuning()

        val imageView = findViewById<ImageView>(R.id.capturedImageView)
        val retakeButton = findViewById<Button>(R.id.retakeButton)
        val printButton = findViewById<Button>(R.id.printButton)
        printButtonRef = printButton
//        val saveButton = findViewById<Button>(R.id.saveButton)
        uiBottomLeftTextView = findViewById(R.id.bottomLeftText)
        uiBottomRightTextView = findViewById(R.id.bottomRightText)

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
                copiesCount = (copiesCount + 1).coerceAtMost(10)
                copiesText.text = copiesCount.toString()
            }
        }

        val photoPaths = intent.getStringArrayListExtra("photoPaths")
        val singlePhotoPath = intent.getStringExtra("photoPath")
        val layoutMode = intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
        val firstPath: String? = when {
            photoPaths != null && photoPaths.isNotEmpty() -> photoPaths.first()
            singlePhotoPath != null -> singlePhotoPath
            else -> null
        }
        val displayBitmap: Bitmap? = firstPath?.let { BitmapFactory.decodeFile(it) }
        if (displayBitmap != null) {
            val bitmap = displayBitmap
            val exif = ExifInterface(firstPath!!)
            val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_NORMAL -> { /* no change */ }
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                    matrix.setRotate(180f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            }
            // Mirror horizontally to match selfie preview, except for Duo where we keep natural orientation
            if (layoutMode != "duo") {
            matrix.postScale(-1f, 1f, bitmap.width / 2f, bitmap.height / 2f)
            }
            val rotatedBitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)

            // --- Crop to 8:11 aspect ratio (portrait) ---
            val aspectW = 8f
            val aspectH = 11f
            val bmpW = rotatedBitmap.width
            val bmpH = rotatedBitmap.height
            val targetRatio = aspectW / aspectH
            val bmpRatio = bmpW.toFloat() / bmpH.toFloat()
            var cropW = bmpW
            var cropH = bmpH
            if (bmpRatio > targetRatio) {
                // Image is too wide, crop width
                cropW = (bmpH * targetRatio).toInt()
            } else {
                // Image is too tall, crop height
                cropH = (bmpW / targetRatio).toInt()
            }
            val cropX = (bmpW - cropW) / 2
            val cropY = (bmpH - cropH) / 2
            val croppedBitmap = Bitmap.createBitmap(rotatedBitmap, cropX, cropY, cropW, cropH)
            // --- End crop ---

            val selectedCount = intent.getIntExtra("numPhotos", 1)
            if (layoutMode == "2x2" && photoPaths != null && photoPaths.isNotEmpty()) {
                // Build a 2x2 grid preview using up to 4 photos (duplicate first if fewer)
                val paths = photoPaths
                val items = ArrayList<Bitmap>(4)
                for (i in 0 until 4) {
                    val p = if (i < paths.size) paths[i] else paths.first()
                    val b = BitmapFactory.decodeFile(p) ?: croppedBitmap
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
                // Composite grid bitmap (preview only)
                val previewW = 1000
                val previewH = (previewW * (11f / 8f)).toInt()
                val gutter = 16
                val cellW = (previewW - gutter) / 2
                val cellH = (previewH - gutter) / 2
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
                imageView.setImageBitmap(gridBmp)
            } else if (layoutMode == "duo" && photoPaths != null && photoPaths.size >= 2) {
                // Crop each portrait source to landscape aspect so they stack nicely (respect EXIF, no mirror)
                val rawTop = decodeBitmapWithExifOrientation(photoPaths[0], mirrorHorizontally = false) ?: croppedBitmap
                val rawBottom = decodeBitmapWithExifOrientation(photoPaths[1], mirrorHorizontally = false) ?: croppedBitmap
                val top = cropCenterToAspect(rawTop, targetAspect = 16f/9f)
                val bottom = cropCenterToAspect(rawBottom, targetAspect = 16f/9f)
                val previewW = 1000
                val previewH = (previewW * (11f / 8f)).toInt()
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
                imageView.setImageBitmap(gridBmp)
            } else if (layoutMode == "4x2" && photoPaths != null && photoPaths.size >= 4) {
                val previewW = 1000
                val previewH = (previewW * (11f / 8f)).toInt()
                val gutter = 16
                val cellW = (previewW - gutter) / 2
                val cellH = (previewH - gutter * 3) / 4
                val gridBmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
                val gc = Canvas(gridBmp)
                gc.drawColor(android.graphics.Color.WHITE)
                for (row in 0 until 4) {
                    val b = decodeBitmapWithExifOrientation(photoPaths[row], mirrorHorizontally = false) ?: croppedBitmap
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
                imageView.setImageBitmap(gridBmp)
            } else {
            imageView.setImageBitmap(croppedBitmap)
            }

            val bottomRightText = findViewById<TextView>(R.id.bottomRightText)
            val dateFormat = java.text.SimpleDateFormat("MM-dd-yy", java.util.Locale.getDefault())
            val dateString = dateFormat.format(java.util.Date())
            bottomRightText.text = dateString
            // Save data for thermal composition
            printCroppedBitmap = croppedBitmap
            printDateText = dateString
            // Reflect current footer settings in on-screen preview
            refreshFooterPreviewUI()

            // Save the composited frame as a single image automatically (manual compositing, no distortion)
            // Target physical size: 80mm x 110mm at 203 dpi
            val targetDpi = 203
            val frameWidth = mmToPxLocal(80f, targetDpi)
            val layoutModeForCompose = intent.getStringExtra("layoutMode") ?: if (intent.getIntExtra("numPhotos", 1) == 4) "2x2" else "single"
            val baseHeightMm = if (layoutModeForCompose == "4x2") 190f else 110f
            val frameHeight = mmToPxLocal(baseHeightMm, targetDpi)
            val finalBitmap = Bitmap.createBitmap(frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(finalBitmap)
            canvas.drawColor(android.graphics.Color.WHITE) // White background

            // Draw black frame (2dp thickness)
            val paint = android.graphics.Paint()
            paint.style = android.graphics.Paint.Style.STROKE
            paint.color = android.graphics.Color.BLACK
            paint.strokeWidth = 2 * resources.displayMetrics.density // 2dp to px
            canvas.drawRect(0f, 0f, frameWidth.toFloat(), frameHeight.toFloat(), paint)

            // Calculate margins early for photo positioning
            val marginBottomDp = 40f  // Increased from 24f to 40f to move text down
            val marginBottomPx = (marginBottomDp * resources.displayMetrics.density).toInt()

            // Draw logo at the top - maintain original aspect ratio
            val logo = android.graphics.BitmapFactory.decodeResource(resources, R.drawable.frame_logo)
            val logoAspectRatio = logo.width.toFloat() / logo.height.toFloat()
            // Use consistent logo height for all layouts (7.7mm)
            val logoHeight = (frameHeight * 0.07f).toInt()  // 7.7mm for all layouts
            val logoWidth = (logoHeight * logoAspectRatio).toInt() // Maintain original aspect ratio
            val logoLeft = (frameWidth - logoWidth) / 2
            val logoTop = (frameHeight * 0.03).toInt()
            val logoRect = android.graphics.Rect(logoLeft, logoTop, logoLeft + logoWidth, logoTop + logoHeight)
            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(logo, logoWidth, logoHeight, true), null, logoRect, null)

            // Draw the photo (ensure it fits within available space)
            val logoBottom = logoTop + logoHeight
            val textTop = frameHeight - (marginBottomPx + (frameHeight * 0.035).toInt()) // Approximate text area
            val availableHeight = textTop - logoBottom - (frameHeight * 0.02).toInt() // Leave some margin

            // Handle both single photo and 4-photo grid layouts
            val numPhotos = intent.getIntExtra("numPhotos", 1)
            if (layoutMode == "single") {
                // Single photo layout
            // Preserve 8:11 aspect; make it as large as possible within width/height limits
            val photoAspectW = 8f
            val photoAspectH = 11f
            val maxPhotoWidth = (frameWidth * 0.92f).toInt()
            val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
            val photoWidth = min(maxPhotoWidth, widthFromHeight)
            val photoHeight = (photoWidth * (photoAspectH / photoAspectW)).toInt()
            val photoLeft = (frameWidth - photoWidth) / 2
            val photoTop = logoBottom + (frameHeight * 0.02).toInt() // Small margin below logo
                val photoRect = Rect(photoLeft, photoTop, photoLeft + photoWidth, photoTop + photoHeight)
            canvas.drawBitmap(android.graphics.Bitmap.createScaledBitmap(croppedBitmap, photoWidth, photoHeight, true), null, photoRect, null)
            } else if (layoutMode == "2x2") {
                // 4-photo grid layout (2x2)
                val gutter = (frameWidth * 0.02).toInt() // 2% of frame width for gutter
                val cellWidth = ((frameWidth * 0.92f - gutter) / 2).toInt()
                val cellHeight = ((availableHeight - gutter) / 2).toInt()
                val startY = logoBottom + (frameHeight * 0.02).toInt()
                
                // Create 2x2 grid positions
                val positions = arrayOf(
                    android.graphics.Rect(20, startY, 20 + cellWidth, startY + cellHeight),
                    android.graphics.Rect(20 + cellWidth + gutter, startY, 20 + cellWidth * 2 + gutter, startY + cellHeight),
                    android.graphics.Rect(20, startY + cellHeight + gutter, 20 + cellWidth, startY + cellHeight * 2 + gutter),
                    android.graphics.Rect(20 + cellWidth + gutter, startY + cellHeight + gutter, 20 + cellWidth * 2 + gutter, startY + cellHeight * 2 + gutter)
                )
                
                // Get photo paths for 4-photo mode
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (i in 0 until 4) {
                        val photoPath = photoPaths[i]
                        val photoBitmap = BitmapFactory.decodeFile(photoPath)
                        if (photoBitmap != null) {
                            // Scale photo to fit cell while maintaining aspect ratio
                            val srcRatio = photoBitmap.width.toFloat() / photoBitmap.height.toFloat()
                            val cellRatio = cellWidth.toFloat() / cellHeight.toFloat()
                            
                            val scaledWidth: Int
                            val scaledHeight: Int
                            if (srcRatio > cellRatio) {
                                // Photo is wider than cell, fit to width
                                scaledWidth = cellWidth
                                scaledHeight = (cellWidth / srcRatio).toInt()
                            } else {
                                // Photo is taller than cell, fit to height
                                scaledHeight = cellHeight
                                scaledWidth = (cellHeight * srcRatio).toInt()
                            }
                            
                            val scaledBitmap = Bitmap.createScaledBitmap(photoBitmap, scaledWidth, scaledHeight, true)
                            canvas.drawBitmap(scaledBitmap, null, positions[i], null)
                        }
                    }
                }
            } else if (layoutMode == "duo") {
                // Duo stacked layout (2 photos), crop portrait sources to landscape aspect
                val gutter = (frameHeight * 0.02).toInt()
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                val logoBottom = logoTop + logoHeight
                val startY = logoBottom + (frameHeight * 0.02).toInt()
                val cellHeight = ((availableHeight - gutter) / 2)
                // Use 68mm width like single photo (68mm out of 80mm = 85%)
                val cellWidth = (frameWidth * 0.85f).toInt()
                // Custom margins for Duo: 5mm left, 7mm right (5mm = 6.25%, 7mm = 8.75%)
                val leftMargin = (frameWidth * 0.0625f).toInt()  // 5mm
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
                // 4x2 layout: 4 rows, duplicated columns per row
                val gutter = (frameWidth * 0.02).toInt()
                // Use 33mm per image (33mm out of 80mm = 41.25%)
                val cellWidth = (frameWidth * 0.4125f).toInt()
                val cellHeight = ((availableHeight - gutter * 3) / 4).toInt()
                val startY = logoBottom + (frameHeight * 0.02).toInt()
                val photoPaths = intent.getStringArrayListExtra("photoPaths")
                if (photoPaths != null && photoPaths.size >= 4) {
                    for (row in 0 until 4) {
                        val b = decodeBitmapWithExifOrientation(photoPaths[row], mirrorHorizontally = false) ?: croppedBitmap
                        val scaled = Bitmap.createScaledBitmap(b, cellWidth, cellHeight, true)
                        // Custom margins: 3mm left, 5mm right (3mm = 3.75%, 5mm = 6.25%)
                        val leftMargin = (frameWidth * 0.0375f).toInt()  // 3mm
                        val rightMargin = (frameWidth * 0.0625f).toInt()  // 5mm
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
            paint.reset()
            paint.color = android.graphics.Color.parseColor("#32620e")
            // Use consistent footer text size for all layouts
            paint.textSize = if (layoutModeForCompose == "4x2") (frameWidth * 0.035f) else (frameHeight * 0.035f)
            paint.isFakeBoldText = true
            val footerBaselineY = (frameHeight - marginBottomPx).toFloat()

            val contentLeftForFooter: Int
            val contentRightForFooter: Int
            if (layoutMode == "single") {
                // Align to single photo bounds
                val photoAspectW = 8f
                val photoAspectH = 11f
                val maxPhotoWidth = (frameWidth * 0.92f).toInt()
                val widthFromHeight = (availableHeight * (photoAspectW / photoAspectH)).toInt()
                val photoWidth = min(maxPhotoWidth, widthFromHeight)
                val photoLeft = (frameWidth - photoWidth) / 2
                contentLeftForFooter = photoLeft
                contentRightForFooter = photoLeft + photoWidth
            } else if (layoutMode == "2x2") {
                // Align to grid total bounds (left of first col, right of second col)
                val gutter = (frameWidth * 0.02).toInt()
                val cellWidth = ((frameWidth * 0.92f - gutter) / 2).toInt()
                val gridLeft = 20
                val gridRight = 20 + cellWidth * 2 + gutter
                contentLeftForFooter = gridLeft
                contentRightForFooter = gridRight
            } else if (layoutMode == "duo") {
                // Align to stacked cell bounds
                val cellWidth = (frameWidth * 0.92f).toInt()
                val left = (frameWidth - cellWidth) / 2
                contentLeftForFooter = left
                contentRightForFooter = left + cellWidth
            } else {
                // 4x2 grid bounds
                val gutter = (frameWidth * 0.02).toInt()
                val cellWidth = ((frameWidth * 0.92f - gutter) / 2).toInt()
                val gridLeft = 20
                val gridRight = 20 + cellWidth * 2 + gutter
                contentLeftForFooter = gridLeft
                contentRightForFooter = gridRight
            }

            // Left label
            canvas.drawText("@THE.MCHL", contentLeftForFooter.toFloat(), footerBaselineY, paint)
            // Right date
            val dateText = dateString
            val dateWidth = paint.measureText(dateText)
            canvas.drawText(dateText, (contentRightForFooter - dateWidth).toFloat(), footerBaselineY, paint)

            // Save directly to Gallery album "THE MCHL" (on a background thread)
            GlobalScope.launch(Dispatchers.IO) {
                val ok = saveBitmapToGallery(finalBitmap, quality = 95)
                if (!ok) {
                    // Fallback to app-specific external if gallery write fails
                    saveBitmapToAppExternal(finalBitmap, quality = 95)
                }
            }

            // Keep a reference for printing
            finalCompositedBitmap = finalBitmap
        }

        retakeButton.setOnClickListener {
            retakeButton.isEnabled = false
            printButton.isEnabled = false
            finish() // Go back to camera
        }


        printButton.setOnClickListener {
            // Disable the print button to prevent multiple clicks
            printButton.isEnabled = false
            printButton.text = "PRINTING..."
            
            // Ensure Bluetooth is ready (adapter + runtime permissions on Android 12+)
            if (!ensureBluetoothReady()) {
                printButton.isEnabled = true
                printButton.text = "PRINT"
                Toast.makeText(this, "Bluetooth not ready. Please enable and grant permission.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            // Get the bitmap to print
            val photoPaths = this.intent.getStringArrayListExtra("photoPaths")
            val singlePhotoPath = this.intent.getStringExtra("photoPath")
            val numPhotos = this.intent.getIntExtra("numPhotos", 1)
            
            val bitmapToPrint = if (singlePhotoPath != null) {
                BitmapFactory.decodeFile(singlePhotoPath)
            } else if (photoPaths != null && photoPaths.isNotEmpty()) {
                BitmapFactory.decodeFile(photoPaths.first())
            } else {
                null
            }

            if (bitmapToPrint == null) {
                Toast.makeText(this, "No image to print", Toast.LENGTH_SHORT).show()
                printButton.isEnabled = true
                printButton.text = "PRINT"
                return@setOnClickListener
            }

            // Perform actual printing in background (single continuous session for all copies)
            GlobalScope.launch(Dispatchers.IO) {
                try {
                    printMultipleCopiesSingleConnection(bitmapToPrint, getSavedPrinterMac(), copiesCount, true)
                    
                    // Re-enable button and show success on UI thread, then return to home
                launch(Dispatchers.Main) {
                    printButton.isEnabled = true
                        printButton.text = "PRINT"
                        Toast.makeText(this@PhotoPreviewActivity, "Print completed successfully!", Toast.LENGTH_SHORT).show()
                        
                        // Return to home screen
                        val intent = Intent(this@PhotoPreviewActivity, HomeActivity::class.java)
                        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                        startActivity(intent)
                        finish()
                    }
                } catch (e: Exception) {
                    // Re-enable button and show error on UI thread
                launch(Dispatchers.Main) {
                    printButton.isEnabled = true
                        printButton.text = "PRINT"
                        Toast.makeText(this@PhotoPreviewActivity, "Print failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        }
        // Long-press to open adjustments, edit default footer, or change printer
        printButton.setOnLongClickListener {
            try {
                val options = arrayOf("Adjust print", "Edit default footer", "Select printer", "View print preview")
                AlertDialog.Builder(this)
                    .setTitle("Options")
                    .setItems(options) { _, which ->
                        try {
                            when (which) {
                                0 -> showPrintTuningDialog()
                                1 -> showDefaultFooterDialog()
                                2 -> promptSelectPrinter { }
                                3 -> showPrintPreviewDialog()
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
            true
        }
//        saveButton.setOnClickListener {
//            // For now, just go back to home
//            finishAffinity()
//        }
    }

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
                    // Re-enable button for user interaction
                    if (this::printButtonRef.isInitialized) {
                        printButtonRef.isEnabled = true
                        printButtonRef.text = "PRINT"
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
} 