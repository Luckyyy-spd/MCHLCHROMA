package com.photobooth.app

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Print-operator overlays used from Settings (same prefs as the old Print long-press menu). */
object PrintOperatorDialogs {
    const val PREFS = "printer_prefs"
    const val PREF_QR_CODE_ENABLED = "pref_qr_code_enabled"
    const val PREF_QR_CODE_BELOW_FOOTER = "pref_qr_code_below_footer"
    const val PREF_PRINT_TRANSPORT = "pref_print_transport"
    const val PREF_USB_DEVICE = "pref_usb_device"
    const val PREF_PRINTER_MAC = "pref_printer_mac"
    const val PREF_PRINT_BRIGHTNESS = "pref_print_brightness"
    const val PREF_PRINT_AUTO_EXPOSURE = "pref_print_auto_exposure"
    const val PREF_COPIES_ENABLED = "pref_copies_enabled"
    const val PREF_MAX_COPIES = "pref_max_copies"
    const val PREF_PHOTO_COPIES_ENABLED = "pref_photo_copies_enabled"
    const val PREF_PHOTO_MAX_COPIES = "pref_photo_max_copies"
    const val PREF_RECEIPT_COPIES_ENABLED = "pref_receipt_copies_enabled"
    const val PREF_RECEIPT_MAX_COPIES = "pref_receipt_max_copies"
    const val PREF_FOOTER_TEXT = "pref_footer_text"
    const val PREF_FOOTER_FONT = "pref_footer_font"
    const val PREF_FOOTER_FONT_FAMILY = "pref_footer_font_family"
    const val PREF_FOOTER_COLOR = "pref_footer_color"
    const val PREF_FOOTER_ALIGN = "pref_footer_align"
    const val PREF_SHOW_DATE = "pref_show_date"
    const val PREF_FOOTER_TEXT_ENABLED = "pref_footer_text_enabled"
    const val PREF_FOOTER_TYPE = "pref_footer_type"
    const val PREF_FOOTER_IMAGE_PATH = "pref_footer_image_path"
    const val PREF_FOOTER_WIDTH_MM = "pref_footer_width_mm"
    const val PREF_FOOTER_HEIGHT_MM = "pref_footer_height_mm"
    const val PREF_HEADER_IMAGE_PATH = "pref_header_image_path"
    const val PREF_HEADER_WIDTH_MM = "pref_header_width_mm"
    const val PREF_HEADER_HEIGHT_MM = "pref_header_height_mm"

    const val REQUEST_PICK_HEADER = 1710
    const val REQUEST_PICK_FOOTER = 1711
    const val REQUEST_PICK_FOOTER_FONT = 1712
    private const val FOOTER_DATE_PATTERN = "MM-dd-yy"

    fun footerDate(date: Date = Date()): String =
        SimpleDateFormat(FOOTER_DATE_PATTERN, Locale.US).format(date)

    fun prefs(activity: Activity): SharedPreferences =
        activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)

    fun qrEnabled(activity: Activity): Boolean =
        prefs(activity).getBoolean(PREF_QR_CODE_ENABLED, true)

    fun setQrEnabled(activity: Activity, enabled: Boolean) {
        prefs(activity).edit().putBoolean(PREF_QR_CODE_ENABLED, enabled).apply()
    }

    fun copiesEnabled(p: SharedPreferences, photo: Boolean): Boolean {
        val key = if (photo) PREF_PHOTO_COPIES_ENABLED else PREF_RECEIPT_COPIES_ENABLED
        return if (p.contains(key)) p.getBoolean(key, true) else p.getBoolean(PREF_COPIES_ENABLED, true)
    }

    fun maxCopies(p: SharedPreferences, photo: Boolean): Int {
        val key = if (photo) PREF_PHOTO_MAX_COPIES else PREF_RECEIPT_MAX_COPIES
        val raw = if (p.contains(key)) p.getInt(key, 10) else p.getInt(PREF_MAX_COPIES, 10)
        return raw.coerceIn(1, 100)
    }

    fun saveCopies(p: SharedPreferences, photo: Boolean, enabled: Boolean, max: Int) {
        val enabledKey = if (photo) PREF_PHOTO_COPIES_ENABLED else PREF_RECEIPT_COPIES_ENABLED
        val maxKey = if (photo) PREF_PHOTO_MAX_COPIES else PREF_RECEIPT_MAX_COPIES
        p.edit()
            .putBoolean(enabledKey, enabled)
            .putInt(maxKey, if (enabled) max.coerceIn(1, 100) else 1)
            .apply()
    }

    fun showQrToggle(activity: AppCompatActivity, onChanged: (() -> Unit)? = null) {
        val enabled = qrEnabled(activity)
        AlertDialog.Builder(activity)
            .setTitle(R.string.settings_print_qr_title)
            .setMessage(
                if (enabled) activity.getString(R.string.settings_print_qr_on)
                else activity.getString(R.string.settings_print_qr_off),
            )
            .setPositiveButton(
                if (enabled) activity.getString(R.string.settings_print_qr_disable)
                else activity.getString(R.string.settings_print_qr_enable),
            ) { _, _ ->
                setQrEnabled(activity, !enabled)
                Toast.makeText(
                    activity,
                    if (!enabled) "QR code enabled" else "QR code disabled",
                    Toast.LENGTH_SHORT,
                ).show()
                onChanged?.invoke()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun showPrintCopiesHistory(activity: AppCompatActivity, photo: Boolean) {
        val analytics = AnalyticsManager(activity)
        val kind = if (photo) AnalyticsManager.PrintKind.PHOTO else AnalyticsManager.PrintKind.RECEIPT
        val currentDate = analytics.getCurrentDate()
        val previousDate = analytics.getPreviousDayDate()
        val density = activity.resources.displayMetrics.density
        val scrollView = ScrollView(activity)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt())
        }
        fun addRow(label: String, value: String, bold: Boolean = false) {
            container.addView(TextView(activity).apply {
                text = "$label: $value"
                textSize = if (bold) 18f else 16f
                if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, (6 * density).toInt(), 0, (6 * density).toInt())
            })
        }
        addRow("Today ($currentDate)", "${analytics.getCopies(currentDate, kind)} copies", bold = true)
        addRow("Previous day ($previousDate)", "${analytics.getPreviousDayCopies(kind)} copies")
        addRow("This week (7 days)", "${analytics.getWeekCopies(kind)} copies")
        addRow("This month", "${analytics.getMonthCopies(kind)} copies")
        scrollView.addView(container)
        AlertDialog.Builder(activity)
            .setTitle(if (photo) "Photo print copies" else "Receipt print copies")
            .setView(scrollView)
            .setPositiveButton("Reset Today") { _, _ ->
                analytics.resetTodayCopies(kind)
                Toast.makeText(activity, "Today's prints cleared", Toast.LENGTH_SHORT).show()
                showPrintCopiesHistory(activity, photo)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    fun showEditCopies(activity: AppCompatActivity, photo: Boolean, onChanged: (() -> Unit)? = null) {
        val p = prefs(activity)
        val density = activity.resources.displayMetrics.density
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).toInt(), (8 * density).toInt(), (16 * density).toInt(), 0)
        }
        val copiesCb = CheckBox(activity).apply {
            text = "Enable number of copies"
            isChecked = copiesEnabled(p, photo)
        }
        container.addView(copiesCb)
        val maxRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        maxRow.addView(TextView(activity).apply { text = "Max copies: " })
        val maxInput = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(maxCopies(p, photo).toString())
        }
        maxRow.addView(maxInput)
        container.addView(maxRow)
        copiesCb.setOnCheckedChangeListener { _, checked -> maxInput.isEnabled = checked }
        maxInput.isEnabled = copiesCb.isChecked
        AlertDialog.Builder(activity)
            .setTitle(if (photo) "Edit photo copies" else "Edit receipt copies")
            .setView(container)
            .setPositiveButton(android.R.string.ok) { d, _ ->
                val max = maxInput.text.toString().toIntOrNull()?.coerceIn(1, 100) ?: 10
                saveCopies(p, photo, copiesCb.isChecked, max)
                d.dismiss()
                onChanged?.invoke()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun showAdjustPrint(activity: AppCompatActivity, onChanged: (() -> Unit)? = null) {
        val p = prefs(activity)
        val density = activity.resources.displayMetrics.density
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).toInt(), (8 * density).toInt(), (16 * density).toInt(), 0)
        }
        val brightness = p.getInt(PREF_PRINT_BRIGHTNESS, 0)
        val title = TextView(activity)
        val seek = SeekBar(activity).apply {
            max = 10
            progress = (brightness / 5).coerceIn(0, 10)
        }
        title.text = "Brightness (${seek.progress * 5}%)"
        container.addView(title)
        container.addView(seek)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                title.text = "Brightness (${progress * 5}%)"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        fun addFloatSeek(label: String, value: Float, min: Float, span: Float): Pair<TextView, SeekBar> {
            val t = TextView(activity).apply {
                text = "$label (${String.format("%.1f", value)})"
                setPadding(0, (12 * density).toInt(), 0, (4 * density).toInt())
            }
            val s = SeekBar(activity).apply {
                max = 20
                progress = (((value - min) / span) * 20f).toInt().coerceIn(0, 20)
            }
            s.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = min + (progress / 20f) * span
                    t.text = "$label (${String.format("%.1f", v)})"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
            container.addView(t)
            container.addView(s)
            return t to s
        }
        val contrast = addFloatSeek("Contrast", p.getFloat("pref_contrast", 1.0f), 0.5f, 1.5f)
        val gamma = addFloatSeek("Gamma", p.getFloat("pref_gamma", 1.0f), 0.5f, 1.5f)
        val sharp = addFloatSeek("Sharpening", p.getFloat("pref_sharpening", 0.0f), 0f, 1f)

        val autoCb = CheckBox(activity).apply {
            text = "Auto exposure"
            isChecked = p.getBoolean(PREF_PRINT_AUTO_EXPOSURE, false)
        }
        container.addView(autoCb)
        val copiesCb = CheckBox(activity).apply {
            text = "Enable number of copies"
            isChecked = copiesEnabled(p, photo = false)
        }
        container.addView(copiesCb)
        val maxRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        maxRow.addView(TextView(activity).apply { text = "Max copies: " })
        val maxInput = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(maxCopies(p, photo = false).toString())
        }
        maxRow.addView(maxInput)
        container.addView(maxRow)

        AlertDialog.Builder(activity)
            .setTitle("Print adjustments")
            .setView(container)
            .setPositiveButton(android.R.string.ok) { d, _ ->
                val max = if (!copiesCb.isChecked) 1 else maxInput.text.toString().toIntOrNull()?.coerceIn(1, 100) ?: 10
                p.edit()
                    .putInt(PREF_PRINT_BRIGHTNESS, seek.progress * 5)
                    .putBoolean(PREF_PRINT_AUTO_EXPOSURE, autoCb.isChecked)
                    .putFloat("pref_contrast", 0.5f + (contrast.second.progress / 20f) * 1.5f)
                    .putFloat("pref_gamma", 0.5f + (gamma.second.progress / 20f) * 1.5f)
                    .putFloat("pref_sharpening", sharp.second.progress / 20f)
                    .apply()
                saveCopies(p, photo = false, copiesCb.isChecked, max)
                d.dismiss()
                onChanged?.invoke()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun showReceiptPrinter(activity: AppCompatActivity, onChanged: (() -> Unit)? = null) {
        prefs(activity).edit().putString(PREF_PRINT_TRANSPORT, "usb").apply()
        showUsbPrinter(activity, onChanged)
    }

    fun showUsbPrinter(activity: AppCompatActivity, onChanged: (() -> Unit)? = null) {
        try {
            val usbManager = activity.getSystemService(Activity.USB_SERVICE) as UsbManager
            val devices = usbManager.deviceList.values.toList()
            if (devices.isEmpty()) {
                Toast.makeText(activity, "No USB devices detected", Toast.LENGTH_SHORT).show()
                return
            }
            val labels = devices.map { d ->
                val name = d.deviceName ?: "USB"
                "$name (VID:PID ${String.format("%04X", d.vendorId)}:${String.format("%04X", d.productId)})"
            }.toTypedArray()
            AlertDialog.Builder(activity)
                .setTitle("Select USB printer")
                .setItems(labels) { d, which ->
                    val sel = devices[which]
                    prefs(activity).edit()
                        .putString(PREF_PRINT_TRANSPORT, "usb")
                        .putString(PREF_USB_DEVICE, BoothPrinters.usbKey(sel))
                        .apply()
                    Toast.makeText(activity, "Selected USB: ${labels[which]}", Toast.LENGTH_SHORT).show()
                    d.dismiss()
                    onChanged?.invoke()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } catch (e: Exception) {
            Toast.makeText(activity, "USB select error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun showPhotoPrinterScan(activity: AppCompatActivity) {
        val items = arrayOf(
            activity.getString(R.string.photo_printer_scan_wireless),
            activity.getString(R.string.photo_printer_scan_usb),
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.photo_printer_scan_title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        Toast.makeText(activity, activity.getString(R.string.photo_printer_scan_wireless_help), Toast.LENGTH_LONG).show()
                        openSystemPrintSettings(activity)
                    }
                    1 -> showUsbPhotoPrinterScan(activity)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun showSelphyDirectPrint(activity: AppCompatActivity, onChanged: () -> Unit) {
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val enabledSwitch = Switch(activity).apply {
            text = activity.getString(R.string.selphy_direct_enable)
            isChecked = SelphyDirectPrint.isSwitchedOn(activity)
        }
        val hostInput = EditText(activity).apply {
            hint = activity.getString(R.string.selphy_direct_ip_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(SelphyDirectPrint.host(activity))
        }
        val optimizeBox = CheckBox(activity).apply {
            text = activity.getString(R.string.selphy_direct_optimize)
            isChecked = SelphyDirectPrint.isOptimizeEnabled(activity)
        }
        val statusText = TextView(activity).apply {
            text = activity.getString(R.string.selphy_direct_help)
            setPadding(0, pad / 2, 0, 0)
        }
        val findButton = Button(activity).apply { text = activity.getString(R.string.selphy_direct_find) }
        val checkButton = Button(activity).apply { text = activity.getString(R.string.selphy_direct_check) }
        val buttons = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(findButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(checkButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        content.addView(enabledSwitch)
        content.addView(hostInput)
        content.addView(optimizeBox)
        content.addView(buttons)
        content.addView(statusText)

        findButton.setOnClickListener {
            statusText.text = activity.getString(R.string.selphy_direct_searching)
            activity.lifecycleScope.launch {
                val found = withContext(Dispatchers.IO) {
                    try {
                        SelphyCpnpClient.discover()
                    } catch (_: Exception) {
                        emptyMap()
                    }
                }
                when (found.size) {
                    0 -> statusText.text = activity.getString(R.string.selphy_direct_none_found)
                    1 -> {
                        hostInput.setText(found.keys.first())
                        statusText.text = activity.getString(R.string.selphy_direct_found, found.keys.first())
                    }
                    else -> {
                        val hosts = found.keys.toList()
                        statusText.text = ""
                        AlertDialog.Builder(activity)
                            .setTitle(R.string.selphy_direct_find)
                            .setItems(hosts.map { "$it  (${found[it]})" }.toTypedArray()) { _, which ->
                                hostInput.setText(hosts[which])
                                statusText.text = activity.getString(R.string.selphy_direct_found, hosts[which])
                            }
                            .show()
                    }
                }
            }
        }
        checkButton.setOnClickListener {
            val host = hostInput.text.toString().trim()
            if (host.isEmpty()) {
                statusText.text = activity.getString(R.string.selphy_direct_need_ip)
                return@setOnClickListener
            }
            statusText.text = activity.getString(R.string.selphy_direct_checking)
            activity.lifecycleScope.launch {
                statusText.text = withContext(Dispatchers.IO) {
                    try {
                        val client = SelphyCpnpClient(host)
                        val model = client.deviceId()["MDL"] ?: "SELPHY"
                        val st = client.status()
                        val state = st.problemMessage() ?: if (st.isIdle) "Ready" else "Busy"
                        "$model · $state\nPaper: ${st.trayLabel} · Ink: ${st.inkLabel} · Firmware ${st.firmware}"
                    } catch (e: Exception) {
                        e.message ?: activity.getString(R.string.selphy_direct_no_reply)
                    }
                }
            }
        }

        AlertDialog.Builder(activity)
            .setTitle(R.string.selphy_direct_title)
            .setView(ScrollView(activity).apply { addView(content) })
            .setPositiveButton(R.string.selphy_editor_save) { _, _ ->
                val host = hostInput.text.toString().trim()
                // Guest PRINT uses the IP whenever it is set (no Android print UI).
                if (host.isEmpty()) {
                    Toast.makeText(activity, R.string.selphy_direct_need_ip, Toast.LENGTH_LONG).show()
                }
                SelphyDirectPrint.save(
                    activity,
                    enabled = enabledSwitch.isChecked && host.isNotEmpty(),
                    host = host,
                    optimize = optimizeBox.isChecked,
                )
                onChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showUsbPhotoPrinterScan(activity: AppCompatActivity) {
        val usbManager = activity.getSystemService(Activity.USB_SERVICE) as UsbManager
        val devices = usbManager.deviceList.values.toList()
        if (devices.isEmpty()) {
            Toast.makeText(activity, activity.getString(R.string.photo_printer_scan_usb_none), Toast.LENGTH_LONG).show()
            openSystemPrintSettings(activity)
            return
        }
        val labels = devices.map { d ->
            val product = d.productName?.takeIf { it.isNotBlank() } ?: d.deviceName ?: "USB"
            "$product (VID:PID ${String.format("%04X", d.vendorId)}:${String.format("%04X", d.productId)})"
        }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle(R.string.photo_printer_scan_usb)
            .setItems(labels) { _, _ ->
                Toast.makeText(activity, activity.getString(R.string.photo_printer_scan_usb_help), Toast.LENGTH_LONG).show()
                openSystemPrintSettings(activity)
            }
            .setPositiveButton("Add in Printing settings") { _, _ ->
                Toast.makeText(activity, activity.getString(R.string.photo_printer_scan_usb_help), Toast.LENGTH_LONG).show()
                openSystemPrintSettings(activity)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private data class FooterPreviewState(
        val type: String,
        val textEnabled: Boolean,
        val text: String,
        val showDate: Boolean,
        val align: String,
        val fontSize: Float,
        val fontFamily: String,
        val textColor: String,
        val qrBelow: Boolean,
    )

    private var cachedDummyQr: Bitmap? = null

    private fun decodeImageFile(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (_: Exception) {
            null
        }
    }

    private fun headerBitmap(activity: AppCompatActivity): Bitmap {
        return decodeImageFile(prefs(activity).getString(PREF_HEADER_IMAGE_PATH, null))
            ?: BitmapFactory.decodeResource(activity.resources, R.drawable.frame_logo)
    }

    private fun footerImageBitmap(activity: AppCompatActivity): Bitmap? {
        return decodeImageFile(prefs(activity).getString(PREF_FOOTER_IMAGE_PATH, null))
    }

    private fun dummyPhotoCell(width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFD8D8D8.toInt())
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFB3B3B3.toInt()
            style = Paint.Style.FILL
        }
        val cx = width / 2f
        val cy = height * 0.40f
        val r = minOf(width, height) * 0.16f
        canvas.drawCircle(cx, cy, r, fill)
        val body = Path().apply {
            addOval(cx - r * 1.7f, cy + r * 0.55f, cx + r * 1.7f, height + r, Path.Direction.CW)
        }
        canvas.drawPath(body, fill)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF9A9A9A.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRect(1f, 1f, width - 1f, height - 1f, border)
        return bmp
    }

    private fun dummyQrBitmap(size: Int): Bitmap {
        val cached = cachedDummyQr
        if (cached != null && cached.width == size) return cached
        val generated = QRCodeGenerator.generateQRCode("https://example.com", size)
            ?: Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565).also { it.eraseColor(Color.BLACK) }
        cachedDummyQr = generated
        return generated
    }

    private fun footerStateFromPrefs(activity: AppCompatActivity): FooterPreviewState {
        val p = prefs(activity)
        return FooterPreviewState(
            type = p.getString(PREF_FOOTER_TYPE, "text") ?: "text",
            textEnabled = p.getBoolean(PREF_FOOTER_TEXT_ENABLED, true),
            text = p.getString(PREF_FOOTER_TEXT, "").orEmpty(),
            showDate = p.getBoolean(PREF_SHOW_DATE, true),
            align = p.getString(PREF_FOOTER_ALIGN, "left") ?: "left",
            fontSize = p.getFloat(PREF_FOOTER_FONT, 0.035f),
            fontFamily = p.getString(PREF_FOOTER_FONT_FAMILY, "default") ?: "default",
            textColor = p.getString(PREF_FOOTER_COLOR, "#000000") ?: "#000000",
            qrBelow = p.getBoolean(PREF_QR_CODE_BELOW_FOOTER, false),
        )
    }

    private fun buildDummyReceipt(activity: AppCompatActivity, footer: FooterPreviewState): Bitmap {
        val width = 480
        val pad = 18
        val contentW = width - pad * 2
        val header = headerBitmap(activity)
        val headerH = (contentW * header.height / header.width.toFloat()).toInt().coerceAtLeast(1)
        val gutter = 8
        val cellW = (contentW - gutter) / 2
        val cellH = (cellW * 11 / 8).coerceAtLeast(1)
        val gridH = cellH * 2 + gutter
        val footerImg = if (footer.type == "image") footerImageBitmap(activity) else null
        val textSize = width * (110f / 80f) * footer.fontSize
        val footerH = if (footer.type == "image") {
            if (footerImg != null) {
                (contentW * footerImg.height / footerImg.width.toFloat()).toInt().coerceAtLeast(1)
            } else {
                48
            }
        } else {
            (textSize * 1.7f).toInt().coerceAtLeast(28)
        }
        val qrSize = if (footer.qrBelow) ((25f / 80f) * width).toInt() else 0
        val qrGap = if (footer.qrBelow) 14 else 0
        val height = pad + headerH + 10 + gridH + 14 + footerH + qrGap + qrSize + pad
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val scaledHeader = Bitmap.createScaledBitmap(header, contentW, headerH, true)
        canvas.drawBitmap(scaledHeader, pad.toFloat(), pad.toFloat(), null)

        var y = pad + headerH + 10
        val dummy = dummyPhotoCell(cellW, cellH)
        canvas.drawBitmap(dummy, pad.toFloat(), y.toFloat(), null)
        canvas.drawBitmap(dummy, (pad + cellW + gutter).toFloat(), y.toFloat(), null)
        canvas.drawBitmap(dummy, pad.toFloat(), (y + cellH + gutter).toFloat(), null)
        canvas.drawBitmap(dummy, (pad + cellW + gutter).toFloat(), (y + cellH + gutter).toFloat(), null)

        y += gridH + 14
        val left = pad.toFloat()
        val right = (width - pad).toFloat()
        if (footer.type == "image") {
            if (footerImg != null) {
                val scaled = Bitmap.createScaledBitmap(footerImg, contentW, footerH, true)
                canvas.drawBitmap(scaled, pad.toFloat(), y.toFloat(), null)
            } else {
                val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFE6E6E6.toInt()
                    style = Paint.Style.FILL
                }
                canvas.drawRect(left, y.toFloat(), right, (y + footerH).toFloat(), fill)
                val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFF888888.toInt()
                    textAlign = Paint.Align.CENTER
                    this.textSize = 22f
                }
                canvas.drawText("Footer image", width / 2f, y + footerH / 2f + 8f, label)
            }
        } else if (footer.textEnabled || footer.showDate) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = parseFooterColor(footer.textColor)
                this.textSize = textSize
                isFakeBoldText = true
                typeface = typefaceFromFamily(footer.fontFamily)
            }
            val date = footerDate()
            val text = if (footer.textEnabled) footer.text else ""
            val baseline = y + paint.textSize
            when (footer.align) {
                "center" -> {
                    val combined = if (footer.showDate && date.isNotEmpty()) {
                        listOf(text, date).filter { it.isNotBlank() }.joinToString("   ")
                    } else text
                    val tw = paint.measureText(combined)
                    canvas.drawText(combined, (left + right - tw) / 2f, baseline, paint)
                }
                "right" -> {
                    val combined = if (footer.showDate && date.isNotEmpty()) {
                        listOf(text, date).filter { it.isNotBlank() }.joinToString("   ")
                    } else text
                    val tw = paint.measureText(combined)
                    canvas.drawText(combined, right - tw, baseline, paint)
                }
                else -> {
                    if (text.isNotBlank()) canvas.drawText(text, left, baseline, paint)
                    if (footer.showDate) {
                        val dw = paint.measureText(date)
                        canvas.drawText(date, right - dw, baseline, paint)
                    }
                }
            }
        }

        if (footer.qrBelow && qrSize > 0) {
            val qrY = y + footerH + qrGap
            val qr = dummyQrBitmap(qrSize)
            canvas.drawBitmap(qr, ((width - qrSize) / 2).toFloat(), qrY.toFloat(), null)
        }

        val border = Paint().apply {
            color = 0xFFCCCCCC.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRect(1f, 1f, width - 1f, height - 1f, border)
        return bmp
    }

    private fun parseFooterColor(hex: String): Int = try {
        Color.parseColor(if (hex.startsWith("#")) hex else "#$hex")
    } catch (_: Exception) {
        Color.BLACK
    }

    private fun typefaceFromFamily(family: String): Typeface {
        return try {
            when {
                family.startsWith("file:") -> Typeface.createFromFile(family.removePrefix("file:"))
                family.startsWith("system:") -> Typeface.createFromFile(family.removePrefix("system:"))
                family == "sans" -> Typeface.SANS_SERIF
                family == "serif" -> Typeface.SERIF
                family == "mono" -> Typeface.MONOSPACE
                else -> Typeface.DEFAULT
            }
        } catch (_: Exception) {
            Typeface.DEFAULT
        }
    }

    private fun availableFonts(activity: AppCompatActivity, currentFamily: String): List<Pair<String, String>> {
        val list = mutableListOf("Default" to "default", "Sans-serif" to "sans", "Serif" to "serif", "Monospace" to "mono")
        if (currentFamily.startsWith("file:")) {
            val f = File(currentFamily.removePrefix("file:"))
            if (f.exists()) list.add("Custom: ${f.name}" to currentFamily)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                @Suppress("NewApi")
                android.graphics.fonts.SystemFonts.getAvailableFonts()?.forEach { font ->
                    try {
                        @Suppress("NewApi")
                        val file = font.file
                        if (file != null && file.exists()) {
                            list.add(file.nameWithoutExtension to "system:${file.absolutePath}")
                        }
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        } else {
            File("/system/fonts").listFiles()
                ?.filter { it.name.endsWith(".ttf") || it.name.endsWith(".otf") }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { list.add(it.nameWithoutExtension to "system:${it.absolutePath}") }
        }
        return list.distinctBy { it.second }
    }

    private fun fontDisplayName(family: String, fonts: List<Pair<String, String>>): String =
        when {
            family.startsWith("file:") -> "Custom: ${File(family.removePrefix("file:")).name}"
            else -> fonts.find { it.second == family }?.first ?: family
        }

    private fun dummyPreviewView(activity: AppCompatActivity): Pair<TextView, ImageView> {
        val density = activity.resources.displayMetrics.density
        val label = TextView(activity).apply {
            text = "Preview"
            textSize = 13f
            setTextColor(0xFF666666.toInt())
            setPadding(0, 0, 0, (6 * density).toInt())
        }
        val preview = ImageView(activity).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(0xFFF2F2F2.toInt())
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
        }
        return label to preview
    }

    private fun openSystemPrintSettings(activity: AppCompatActivity) {
        val candidates = listOf(
            Intent(Settings.ACTION_PRINT_SETTINGS),
            Intent("android.settings.ACTION_PRINT_SETTINGS"),
        )
        for (intent in candidates) {
            try {
                activity.startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        try {
            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(activity, activity.getString(R.string.photo_printer_scan_settings_failed), Toast.LENGTH_LONG).show()
        }
    }

    fun showFooterEditor(activity: AppCompatActivity) {
        val p = prefs(activity)
        val density = activity.resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val scroll = ScrollView(activity)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }
        scroll.addView(container)

        container.addView(TextView(activity).apply {
            text = "Footer Type:"
            setPadding(0, 0, 0, (4 * density).toInt())
        })
        val typeSpinner = Spinner(activity)
        typeSpinner.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_item, arrayOf("Text", "Image")).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val footerType = p.getString(PREF_FOOTER_TYPE, "text") ?: "text"
        typeSpinner.setSelection(if (footerType == "image") 1 else 0)
        container.addView(typeSpinner)

        val savedText = p.getString(PREF_FOOTER_TEXT, "").orEmpty()
        val textSwitch = Switch(activity).apply {
            text = "Enable footer text"
            isChecked = p.getBoolean(PREF_FOOTER_TEXT_ENABLED, true) && savedText.isNotBlank()
        }
        container.addView(textSwitch)
        val textInput = EditText(activity).apply {
            hint = "Footer text"
            setText(savedText)
        }
        container.addView(textInput)
        val dateSwitch = Switch(activity).apply {
            text = "Show date"
            isChecked = p.getBoolean(PREF_SHOW_DATE, true)
        }
        container.addView(dateSwitch)

        val alignRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        val leftRadio = RadioButton(activity).apply { id = View.generateViewId(); text = "Left" }
        val centerRadio = RadioButton(activity).apply { id = View.generateViewId(); text = "Center" }
        val rightRadio = RadioButton(activity).apply { id = View.generateViewId(); text = "Right" }
        val group = RadioGroup(activity).apply { orientation = LinearLayout.HORIZONTAL }
        group.addView(leftRadio)
        group.addView(centerRadio)
        group.addView(rightRadio)
        when (p.getString(PREF_FOOTER_ALIGN, "left")) {
            "center" -> group.check(centerRadio.id)
            "right" -> group.check(rightRadio.id)
            else -> group.check(leftRadio.id)
        }
        alignRow.addView(group)
        container.addView(alignRow)

        var fontSize = p.getFloat(PREF_FOOTER_FONT, 0.035f)
        var fontFamily = p.getString(PREF_FOOTER_FONT_FAMILY, "default") ?: "default"
        var textColor = p.getString(PREF_FOOTER_COLOR, "#000000") ?: "#000000"
        val fontLabel = TextView(activity).apply { text = "Font size: ${(fontSize * 100).toInt()}%" }
        val fontRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        val minus = Button(activity).apply { text = "-" }
        val plus = Button(activity).apply { text = "+" }
        fontRow.addView(fontLabel)
        fontRow.addView(minus)
        fontRow.addView(plus)
        container.addView(fontRow)

        val allFonts = availableFonts(activity, fontFamily).sortedBy { it.first.lowercase() }
        val fontDisplayNames = allFonts.map { it.first }.toTypedArray()
        val fontStorageKeys = allFonts.map { it.second }.toTypedArray()
        val fontFamilyLabel = TextView(activity).apply {
            text = "Font family:"
            setPadding(0, (8 * density).toInt(), 0, (4 * density).toInt())
        }
        container.addView(fontFamilyLabel)
        val fontFamilyInput = AutoCompleteTextView(activity).apply {
            setText(fontDisplayName(fontFamily, allFonts))
            hint = "Click to show all fonts"
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            threshold = 0
            setDropDownHeight((350 * density).toInt())
        }
        fontFamilyInput.setAdapter(ArrayAdapter(activity, android.R.layout.simple_dropdown_item_1line, fontDisplayNames))
        fontFamilyInput.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) fontFamilyInput.post { fontFamilyInput.showDropDown() } }
        fontFamilyInput.setOnClickListener { fontFamilyInput.post { fontFamilyInput.showDropDown() } }
        container.addView(fontFamilyInput)
        val uploadFontButton = Button(activity).apply { text = "Upload font (.ttf/.otf)" }
        container.addView(uploadFontButton)

        val colorLabel = TextView(activity).apply {
            text = "Text color (hex):"
            setPadding(0, (8 * density).toInt(), 0, (4 * density).toInt())
        }
        container.addView(colorLabel)
        val colorPresets = arrayOf(
            "#0000FF Blue", "#000000 Black", "#00FFFF Cyan", "#008000 Green",
            "#808080 Gray", "#FF00FF Magenta", "#FFA500 Orange", "#800080 Purple",
            "#FF0000 Red", "#C0C0C0 Silver", "#FFFFFF White", "#FFD700 Gold",
        ).sortedBy { it.substringAfter(" ").lowercase() }
        val colorInput = AutoCompleteTextView(activity).apply {
            setText(if (textColor.matches(Regex("^#[0-9A-Fa-f]{6}$"))) textColor else "#000000")
            hint = "Click for hex codes or type custom"
            inputType = InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_CLASS_TEXT
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            threshold = 0
            setDropDownHeight((280 * density).toInt())
        }
        colorInput.setAdapter(ArrayAdapter(activity, android.R.layout.simple_dropdown_item_1line, colorPresets.toTypedArray()))
        colorInput.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) colorInput.post { colorInput.showDropDown() } }
        colorInput.setOnClickListener { colorInput.post { colorInput.showDropDown() } }
        container.addView(colorInput)

        val imageSelectionLabel = TextView(activity).apply {
            text = "Footer Image:"
            setPadding(0, (16 * density).toInt(), 0, (4 * density).toInt())
        }
        container.addView(imageSelectionLabel)
        val upload = Button(activity).apply {
            text = if (p.getString(PREF_FOOTER_IMAGE_PATH, null).isNullOrBlank()) {
                "Upload Footer Image"
            } else {
                "Change Footer Image"
            }
        }
        container.addView(upload)
        val infoText = TextView(activity).apply {
            text = "Footer will automatically use 80mm width and maintain aspect ratio"
            setPadding(0, (8 * density).toInt(), 0, (4 * density).toInt())
            setTextColor(0xFF666666.toInt())
            textSize = 12f
        }
        container.addView(infoText)

        val qrBelow = Switch(activity).apply {
            text = "Add QR code below footer"
            isChecked = p.getBoolean(PREF_QR_CODE_BELOW_FOOTER, false)
            setPadding(0, (16 * density).toInt(), 0, (8 * density).toInt())
        }
        container.addView(qrBelow)

        val (previewLabel, preview) = dummyPreviewView(activity)
        previewLabel.setPadding(0, (12 * density).toInt(), 0, (6 * density).toInt())
        container.addView(previewLabel)
        container.addView(preview)

        fun currentFooterState(): FooterPreviewState {
            val align = when (group.checkedRadioButtonId) {
                centerRadio.id -> "center"
                rightRadio.id -> "right"
                else -> "left"
            }
            return FooterPreviewState(
                type = if (typeSpinner.selectedItemPosition == 1) "image" else "text",
                textEnabled = textSwitch.isChecked,
                text = textInput.text?.toString().orEmpty(),
                showDate = dateSwitch.isChecked,
                align = align,
                fontSize = fontSize,
                fontFamily = fontFamily,
                textColor = textColor,
                qrBelow = qrBelow.isChecked,
            )
        }

        fun refreshPreview() {
            upload.text = if (p.getString(PREF_FOOTER_IMAGE_PATH, null).isNullOrBlank()) {
                "Upload Footer Image"
            } else {
                "Change Footer Image"
            }
            preview.setImageBitmap(buildDummyReceipt(activity, currentFooterState()))
        }

        fun updateVisibility() {
            val image = typeSpinner.selectedItemPosition == 1
            textSwitch.visibility = if (image) View.GONE else View.VISIBLE
            textInput.visibility = if (image) View.GONE else View.VISIBLE
            dateSwitch.visibility = if (image) View.GONE else View.VISIBLE
            alignRow.visibility = if (image) View.GONE else View.VISIBLE
            fontRow.visibility = if (image) View.GONE else View.VISIBLE
            fontFamilyLabel.visibility = if (image) View.GONE else View.VISIBLE
            fontFamilyInput.visibility = if (image) View.GONE else View.VISIBLE
            uploadFontButton.visibility = if (image) View.GONE else View.VISIBLE
            colorLabel.visibility = if (image) View.GONE else View.VISIBLE
            colorInput.visibility = if (image) View.GONE else View.VISIBLE
            imageSelectionLabel.visibility = if (image) View.VISIBLE else View.GONE
            upload.visibility = if (image) View.VISIBLE else View.GONE
            infoText.visibility = if (image) View.VISIBLE else View.GONE
        }
        updateVisibility()

        minus.setOnClickListener {
            fontSize = (fontSize - 0.005f).coerceAtLeast(0.02f)
            fontLabel.text = "Font size: ${(fontSize * 100).toInt()}%"
            refreshPreview()
        }
        plus.setOnClickListener {
            fontSize = (fontSize + 0.005f).coerceAtMost(0.06f)
            fontLabel.text = "Font size: ${(fontSize * 100).toInt()}%"
            refreshPreview()
        }
        textSwitch.setOnCheckedChangeListener { _, _ -> refreshPreview() }
        dateSwitch.setOnCheckedChangeListener { _, _ -> refreshPreview() }
        qrBelow.setOnCheckedChangeListener { _, _ -> refreshPreview() }
        group.setOnCheckedChangeListener { _, _ -> refreshPreview() }
        textInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { refreshPreview() }
        })
        fontFamilyInput.setOnItemClickListener { _, _, position, _ ->
            if (position in fontStorageKeys.indices) {
                fontFamily = fontStorageKeys[position]
                refreshPreview()
            }
        }
        fontFamilyInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val match = allFonts.find { it.first.equals(s?.toString()?.trim(), ignoreCase = true) }
                if (match != null) fontFamily = match.second
                refreshPreview()
            }
        })
        colorInput.setOnItemClickListener { parent, _, position, _ ->
            val s = (parent?.getItemAtPosition(position) as? String) ?: return@setOnItemClickListener
            val hex = s.take(7).takeIf { it.matches(Regex("^#[0-9A-Fa-f]{6}$")) } ?: return@setOnItemClickListener
            colorInput.setText(hex)
            textColor = hex
            refreshPreview()
        }
        colorInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val raw = s?.toString()?.trim().orEmpty()
                val hex = raw.takeIf { it.matches(Regex("^#?[0-9A-Fa-f]{6}$")) }?.let {
                    if (it.startsWith("#")) it else "#$it"
                }
                if (hex != null) textColor = hex
                refreshPreview()
            }
        })
        typeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateVisibility()
                refreshPreview()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        upload.setOnClickListener {
            activity.startActivityForResult(
                Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply { type = "image/*" },
                REQUEST_PICK_FOOTER,
            )
        }
        uploadFontButton.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf(
                        "font/ttf", "font/otf",
                        "application/x-font-ttf", "application/x-font-otf",
                        "application/font-sfnt", "application/vnd.ms-opentype",
                    ),
                )
            }
            activity.startActivityForResult(Intent.createChooser(intent, "Select font file (.ttf or .otf)"), REQUEST_PICK_FOOTER_FONT)
        }
        refreshPreview()

        AlertDialog.Builder(activity)
            .setTitle("Edit footer")
            .setView(scroll)
            .setPositiveButton("Save") { d, _ ->
                val type = if (typeSpinner.selectedItemPosition == 1) "image" else "text"
                val enabledNow = textSwitch.isChecked
                val text = if (enabledNow) textInput.text?.toString().orEmpty() else ""
                val align = when (group.checkedRadioButtonId) {
                    centerRadio.id -> "center"
                    rightRadio.id -> "right"
                    else -> "left"
                }
                val aspect = p.getString(PREF_FOOTER_IMAGE_PATH, null)?.takeIf { File(it).exists() }?.let { file ->
                    BitmapFactory.decodeFile(file)?.let { it.width.toFloat() / it.height.toFloat().coerceAtLeast(1f) }
                }
                val footerHeight = if (aspect != null) (80f / aspect).coerceIn(1f, 50f) else 8.2f
                p.edit()
                    .putString(PREF_FOOTER_TYPE, type)
                    .putBoolean(PREF_FOOTER_TEXT_ENABLED, enabledNow)
                    .putString(PREF_FOOTER_TEXT, text)
                    .putBoolean(PREF_SHOW_DATE, dateSwitch.isChecked)
                    .putString(PREF_FOOTER_ALIGN, align)
                    .putFloat(PREF_FOOTER_FONT, fontSize)
                    .putString(PREF_FOOTER_FONT_FAMILY, fontFamily)
                    .putString(PREF_FOOTER_COLOR, textColor)
                    .putBoolean(PREF_QR_CODE_BELOW_FOOTER, qrBelow.isChecked)
                    .putFloat(PREF_FOOTER_WIDTH_MM, 80f)
                    .putFloat(PREF_FOOTER_HEIGHT_MM, footerHeight)
                    .apply()
                Toast.makeText(activity, "Footer saved", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showHeaderEditor(activity: AppCompatActivity) {
        val p = prefs(activity)
        val density = activity.resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val scroll = ScrollView(activity)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }
        scroll.addView(container)
        val path = p.getString(PREF_HEADER_IMAGE_PATH, null)
        val upload = Button(activity).apply {
            text = if (path.isNullOrBlank()) "Upload Header Image" else "Change Header Image"
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }
        val useDefault = Button(activity).apply {
            text = "Use Default Header"
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }
        container.addView(upload)
        if (!path.isNullOrBlank()) container.addView(useDefault)
        container.addView(TextView(activity).apply {
            text = "Header will automatically use 80mm width and maintain aspect ratio"
            setPadding(0, (16 * density).toInt(), 0, (4 * density).toInt())
            setTextColor(0xFF666666.toInt())
            textSize = 12f
        })
        val (previewLabel, preview) = dummyPreviewView(activity)
        previewLabel.setPadding(0, (16 * density).toInt(), 0, (6 * density).toInt())
        container.addView(previewLabel)
        container.addView(preview)
        fun refreshPreview() {
            val current = p.getString(PREF_HEADER_IMAGE_PATH, null)
            upload.text = if (current.isNullOrBlank()) "Upload Header Image" else "Change Header Image"
            if (!current.isNullOrBlank() && useDefault.parent == null) {
                container.addView(useDefault, container.indexOfChild(upload) + 1)
            } else if (current.isNullOrBlank() && useDefault.parent != null) {
                container.removeView(useDefault)
            }
            preview.setImageBitmap(buildDummyReceipt(activity, footerStateFromPrefs(activity)))
        }
        upload.setOnClickListener {
            activity.startActivityForResult(
                Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply { type = "image/*" },
                REQUEST_PICK_HEADER,
            )
        }
        useDefault.setOnClickListener {
            p.edit().remove(PREF_HEADER_IMAGE_PATH).apply()
            refreshPreview()
            Toast.makeText(activity, "Default header restored", Toast.LENGTH_SHORT).show()
        }
        refreshPreview()
        AlertDialog.Builder(activity)
            .setTitle("Edit header")
            .setView(scroll)
            .setPositiveButton("Save") { d, _ ->
                val current = p.getString(PREF_HEADER_IMAGE_PATH, null)
                val aspect = current?.takeIf { File(it).exists() }?.let { file ->
                    BitmapFactory.decodeFile(file)?.let { it.width.toFloat() / it.height.toFloat().coerceAtLeast(1f) }
                }
                val height = if (aspect != null) (80f / aspect).coerceAtLeast(1f) else 8.2f
                p.edit()
                    .putFloat(PREF_HEADER_WIDTH_MM, 80f)
                    .putFloat(PREF_HEADER_HEIGHT_MM, height)
                    .apply()
                Toast.makeText(activity, "Header settings saved", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun savePickedFont(activity: AppCompatActivity, uri: Uri): Boolean {
        return try {
            val name = activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            val ext = when {
                name?.endsWith(".otf", true) == true -> "otf"
                name?.endsWith(".ttf", true) == true -> "ttf"
                else -> "ttf"
            }
            val dir = File(activity.filesDir, "fonts")
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, "footer_custom_${System.currentTimeMillis()}.$ext")
            activity.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { input.copyTo(it) }
            } ?: return false
            prefs(activity).edit().putString(PREF_FOOTER_FONT_FAMILY, "file:${dest.absolutePath}").apply()
            true
        } catch (_: Exception) {
            false
        }
    }


    fun savePickedImage(activity: AppCompatActivity, uri: Uri, header: Boolean): Boolean {
        return try {
            @Suppress("DEPRECATION")
            val bitmap: Bitmap = MediaStore.Images.Media.getBitmap(activity.contentResolver, uri)
            val file = File(activity.filesDir, "${if (header) "header" else "footer"}_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val key = if (header) PREF_HEADER_IMAGE_PATH else PREF_FOOTER_IMAGE_PATH
            prefs(activity).edit().putString(key, file.absolutePath).apply()
            true
        } catch (_: Exception) {
            false
        }
    }
}
