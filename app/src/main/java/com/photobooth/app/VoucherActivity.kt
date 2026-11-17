package com.photobooth.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class VoucherActivity : AppCompatActivity() {

    private lateinit var previewImage: ImageView
    private lateinit var selectedCodeText: TextView
    private lateinit var printButton: Button
    private lateinit var printAllUnprintedButton: Button
    private lateinit var voucherList: ListView
    private lateinit var quantitySpinner: Spinner

    private var selectedVoucher: VoucherManager.Voucher? = null
    private var previewBitmap: Bitmap? = null
    private var vouchers: List<VoucherManager.Voucher> = emptyList()
    private var isPrintingBatch = false

    companion object {
        private const val PREF_HEADER_IMAGE_PATH = "pref_header_image_path"
        private const val PRINT_WIDTH_PX = 576
        private const val DPI = 203
        private const val REQUEST_PICK_PAYMENT_QR = 1401
    }

    private var pendingPaymentQrSlot: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterFullscreen()
        setContentView(R.layout.activity_vouchers)

        previewImage = findViewById(R.id.previewImage)
        selectedCodeText = findViewById(R.id.selectedCodeText)
        printButton = findViewById(R.id.printButton)
        printAllUnprintedButton = findViewById(R.id.printAllUnprintedButton)
        voucherList = findViewById(R.id.voucherList)
        quantitySpinner = findViewById(R.id.quantitySpinner)

        quantitySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            (1..10).map { it.toString() }
        )

        val paymentSwitch = findViewById<Switch>(R.id.voucherPaymentSwitch)
        paymentSwitch.isChecked = VoucherManager.isPaymentEnabled(this)
        paymentSwitch.setOnCheckedChangeListener { _, isChecked ->
            VoucherManager.setPaymentEnabled(this, isChecked)
            Toast.makeText(
                this,
                if (isChecked) "Voucher payment enabled" else "Voucher payment disabled",
                Toast.LENGTH_SHORT
            ).show()
        }

        val paymentQrSwitch = findViewById<Switch>(R.id.paymentQrSwitch)
        paymentQrSwitch.isChecked = PaymentQrStore.isEnabled(this)
        paymentQrSwitch.setOnCheckedChangeListener { _, isChecked ->
            PaymentQrStore.setEnabled(this, isChecked)
            Toast.makeText(
                this,
                if (isChecked) getString(R.string.payment_qr_enabled_toast)
                else getString(R.string.payment_qr_disabled_toast),
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }

        bindPaymentQrSlots()
        findViewById<Button>(R.id.layoutPricesButton).setOnClickListener {
            savePaymentQrNames()
            showPaymentQrPricesDialog()
        }

        findViewById<Button>(R.id.generateButton).setOnClickListener {
            val qty = quantitySpinner.selectedItem?.toString()?.toIntOrNull() ?: 1
            val created = VoucherManager.generate(this, qty)
            refreshList()
            if (created.isNotEmpty()) {
                selectVoucher(created.first())
                Toast.makeText(this, "Generated ${created.size} voucher(s)", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.selectPrinterButton).setOnClickListener {
            promptSelectUsbPrinter()
        }

        printButton.setOnClickListener {
            val voucher = selectedVoucher
            if (voucher == null) {
                Toast.makeText(this, "Generate or select a voucher first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            printVoucher(voucher)
        }

        printAllUnprintedButton.setOnClickListener {
            printAllUnprinted()
        }

        findViewById<Button>(R.id.clearAllButton).setOnClickListener {
            confirmClearAllVouchers()
        }

        voucherList.setOnItemClickListener { _, _, position, _ ->
            if (position in vouchers.indices) {
                selectVoucher(vouchers[position])
            }
        }

        refreshList()
        vouchers.firstOrNull()?.let { selectVoucher(it) }
    }

    override fun onResume() {
        super.onResume()
        enterFullscreen()
    }

    override fun onPause() {
        savePaymentQrNames()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterFullscreen()
    }

    private fun refreshList() {
        vouchers = VoucherManager.listAll(this)
        val labels = vouchers.map { v ->
            val date = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(v.createdAt))
            val printStatus = if (v.printed) "Printed" else "Not printed"
            "${v.code}  ·  ${v.status.name.lowercase()}  ·  $printStatus  ·  $date"
        }
        voucherList.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        val unprintedCount = VoucherManager.listUnprinted(this).size
        printButton.isEnabled = selectedVoucher != null && !isPrintingBatch
        printAllUnprintedButton.isEnabled = unprintedCount > 0 && !isPrintingBatch
        printAllUnprintedButton.text = if (unprintedCount > 0) {
            "Print All Unprinted ($unprintedCount)"
        } else {
            "Print All Unprinted"
        }
        selectedVoucher?.let { selected ->
            selectedVoucher = vouchers.firstOrNull { it.code == selected.code } ?: selected
            updateSelectedLabel()
        }
    }

    private fun updateSelectedLabel() {
        val voucher = selectedVoucher ?: return
        val printStatus = if (voucher.printed) "Printed" else "Not printed"
        selectedCodeText.text = "${voucher.code}  ·  $printStatus"
    }

    private fun selectVoucher(voucher: VoucherManager.Voucher) {
        selectedVoucher = voucher
        updateSelectedLabel()
        printButton.isEnabled = !isPrintingBatch
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.Default) { composeVoucherBitmap(voucher) }
            previewBitmap?.recycle()
            previewBitmap = bmp
            previewImage.setImageBitmap(bmp)
        }
    }

    private fun setPrintingUi(active: Boolean, label: String? = null) {
        isPrintingBatch = active
        printButton.isEnabled = !active && selectedVoucher != null
        printAllUnprintedButton.isEnabled = !active && VoucherManager.listUnprinted(this).isNotEmpty()
        printButton.text = if (active && label != null) label else "Print Selected"
        if (!active) {
            printAllUnprintedButton.text = run {
                val count = VoucherManager.listUnprinted(this).size
                if (count > 0) "Print All Unprinted ($count)" else "Print All Unprinted"
            }
        } else if (label != null) {
            printAllUnprintedButton.text = label
        }
    }

    private fun printVoucher(voucher: VoucherManager.Voucher) {
        setPrintingUi(true, "PRINTING...")
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.Default) {
                previewBitmap?.takeIf { selectedVoucher?.code == voucher.code }
                    ?: composeVoucherBitmap(voucher)
            }
            val ok = withContext(Dispatchers.IO) {
                ThermalPrintHelper.printBitmapUsb(this@VoucherActivity, bmp, copies = 1, doCutAfter = true)
            }
            if (ok) {
                VoucherManager.markPrinted(this@VoucherActivity, voucher.code)
                refreshList()
                Toast.makeText(this@VoucherActivity, "Voucher printed", Toast.LENGTH_SHORT).show()
            }
            setPrintingUi(false)
        }
    }

    private fun promptSelectUsbPrinter() {
        try {
            val usbManager = getSystemService(USB_SERVICE) as android.hardware.usb.UsbManager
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
                    getSharedPreferences("printer_prefs", MODE_PRIVATE)
                        .edit()
                        .putString("pref_usb_device", BoothPrinters.usbKey(sel))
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

    private fun confirmClearAllVouchers() {
        val count = VoucherManager.listAll(this).size
        if (count == 0) {
            Toast.makeText(this, "No vouchers to clear", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Clear All Vouchers")
            .setMessage("Remove all $count generated voucher(s)? This cannot be undone.")
            .setPositiveButton("Clear") { _, _ ->
                VoucherManager.clearAll(this)
                selectedVoucher = null
                previewBitmap?.recycle()
                previewBitmap = null
                previewImage.setImageBitmap(null)
                selectedCodeText.text = "No voucher selected"
                refreshList()
                Toast.makeText(this, "All vouchers cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun printAllUnprinted() {
        val pending = VoucherManager.listUnprinted(this)
        if (pending.isEmpty()) {
            Toast.makeText(this, "No unprinted vouchers", Toast.LENGTH_SHORT).show()
            return
        }
        setPrintingUi(true, "PRINTING 0/${pending.size}...")
        lifecycleScope.launch {
            var printedCount = 0
            for ((index, voucher) in pending.withIndex()) {
                printAllUnprintedButton.text = "PRINTING ${index + 1}/${pending.size}..."
                selectedVoucher = voucher
                updateSelectedLabel()
                val bmp = withContext(Dispatchers.Default) { composeVoucherBitmap(voucher) }
                previewBitmap?.recycle()
                previewBitmap = bmp
                previewImage.setImageBitmap(bmp)
                val ok = withContext(Dispatchers.IO) {
                    ThermalPrintHelper.printBitmapUsb(this@VoucherActivity, bmp, copies = 1, doCutAfter = true)
                }
                if (ok) {
                    VoucherManager.markPrinted(this@VoucherActivity, voucher.code)
                    printedCount++
                } else {
                    Toast.makeText(
                        this@VoucherActivity,
                        "Stopped after printing $printedCount of ${pending.size}",
                        Toast.LENGTH_LONG
                    ).show()
                    break
                }
            }
            refreshList()
            setPrintingUi(false)
            if (printedCount > 0) {
                Toast.makeText(
                    this@VoucherActivity,
                    "Printed $printedCount voucher(s)",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun composeVoucherBitmap(voucher: VoucherManager.Voucher): Bitmap {
        val logo = getHeaderBitmap()
        val logoMaxW = mmToPx(70f)
        val logoAspect = logo.width.toFloat() / logo.height.toFloat().coerceAtLeast(1f)
        val logoW = logoMaxW
        val logoH = (logoW / logoAspect).roundToInt().coerceAtLeast(1)
        val scaledLogo = Bitmap.createScaledBitmap(logo, logoW, logoH, true)

        val topPad = mmToPx(4f)
        val gapAfterLogo = mmToPx(6f)
        val bottomPad = mmToPx(18f)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = mmToPx(5.5f).toFloat()
        }
        val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = mmToPx(7f).toFloat()
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT
            textSize = mmToPx(3.8f).toFloat()
        }

        val title = "VOUCHER"
        val dateText = SimpleDateFormat("MMM dd, yyyy  HH:mm", Locale.getDefault())
            .format(Date(voucher.createdAt))
        val hint = "Input this code on the Machine"

        val contentH = topPad + logoH + gapAfterLogo +
            (titlePaint.textSize * 1.4f).roundToInt() +
            (codePaint.textSize * 1.8f).roundToInt() +
            (metaPaint.textSize * 1.4f).roundToInt() +
            (metaPaint.textSize * 1.4f).roundToInt() +
            bottomPad

        val bmp = Bitmap.createBitmap(PRINT_WIDTH_PX, contentH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        var y = topPad
        val logoLeft = (PRINT_WIDTH_PX - logoW) / 2
        canvas.drawBitmap(scaledLogo, logoLeft.toFloat(), y.toFloat(), null)
        y += logoH + gapAfterLogo

        canvas.drawText(title, PRINT_WIDTH_PX / 2f, y + titlePaint.textSize, titlePaint)
        y += (titlePaint.textSize * 1.4f).roundToInt()

        canvas.drawText(voucher.code, PRINT_WIDTH_PX / 2f, y + codePaint.textSize, codePaint)
        y += (codePaint.textSize * 1.8f).roundToInt()

        canvas.drawText(dateText, PRINT_WIDTH_PX / 2f, y + metaPaint.textSize, metaPaint)
        y += (metaPaint.textSize * 1.4f).roundToInt()
        canvas.drawText(hint, PRINT_WIDTH_PX / 2f, y + metaPaint.textSize, metaPaint)

        return bmp
    }

    private fun getHeaderBitmap(): Bitmap {
        val prefs = getSharedPreferences("printer_prefs", MODE_PRIVATE)
        val path = prefs.getString(PREF_HEADER_IMAGE_PATH, null)
        return try {
            if (!path.isNullOrBlank()) {
                val f = java.io.File(path)
                if (f.exists()) {
                    BitmapFactory.decodeFile(f.absolutePath)
                        ?: BitmapFactory.decodeResource(resources, R.drawable.frame_logo)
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

    private fun bindPaymentQrSlots() {
        val container = findViewById<LinearLayout>(R.id.paymentQrSlotList)
        container.removeAllViews()
        for (slot in 0 until PaymentQrStore.SLOT_COUNT) {
            val row = layoutInflater.inflate(R.layout.item_payment_qr_slot, container, false)
            val preview = row.findViewById<ImageView>(R.id.slotPreview)
            val name = row.findViewById<EditText>(R.id.slotName)
            val choose = row.findViewById<Button>(R.id.slotChoose)
            val clear = row.findViewById<Button>(R.id.slotClear)

            name.setText(PaymentQrStore.slotName(this, slot))
            refreshPaymentQrThumb(preview, slot)

            name.setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) {
                    PaymentQrStore.setSlotName(this, slot, name.text?.toString().orEmpty())
                    name.setText(PaymentQrStore.slotName(this, slot))
                }
            }

            choose.setOnClickListener {
                name.clearFocus()
                PaymentQrStore.setSlotName(this, slot, name.text?.toString().orEmpty())
                pendingPaymentQrSlot = slot
                val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                intent.type = "image/*"
                startActivityForResult(intent, REQUEST_PICK_PAYMENT_QR)
            }

            clear.setOnClickListener {
                name.clearFocus()
                PaymentQrStore.setSlotName(this, slot, name.text?.toString().orEmpty())
                PaymentQrStore.clearSlot(this, slot)
                refreshPaymentQrThumb(preview, slot)
                Toast.makeText(this, getString(R.string.payment_qr_removed), Toast.LENGTH_SHORT).show()
            }

            container.addView(row)
        }
    }

    private fun showPaymentQrPricesDialog() {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        fun section(title: String) {
            container.addView(TextView(this).apply {
                text = title
                textSize = 15f
                setTextColor(Color.BLACK)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, (10 * density).toInt(), 0, (6 * density).toInt())
            })
        }

        val inputs = linkedMapOf<String, EditText>()
        fun addPriceRow(layout: PaymentQrStore.PricedLayout) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
            }
            row.addView(TextView(this).apply {
                text = layout.label
                textSize = 15f
                setTextColor(Color.BLACK)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val input = EditText(this).apply {
                hint = getString(R.string.payment_qr_price_hint)
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(PaymentQrStore.pesosInputText(PaymentQrStore.priceCents(this@VoucherActivity, layout.key)))
                layoutParams = LinearLayout.LayoutParams((96 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
                gravity = android.view.Gravity.END
            }
            inputs[layout.key] = input
            row.addView(input)
            container.addView(row)
        }

        section(getString(R.string.payment_qr_prices_receipt))
        PaymentQrStore.receiptPriceLayouts().forEach { addPriceRow(it) }
        section(getString(R.string.payment_qr_prices_selphy))
        PaymentQrStore.selphyPriceLayouts(this).forEach { addPriceRow(it) }

        val scroll = android.widget.ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.payment_qr_prices_title))
            .setView(scroll)
            .setPositiveButton(R.string.selphy_editor_save) { _, _ ->
                inputs.forEach { (key, input) ->
                    PaymentQrStore.setPriceCents(this, key, PaymentQrStore.parsePesosToCents(input.text?.toString()))
                }
                Toast.makeText(this, getString(R.string.payment_qr_prices_saved), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun savePaymentQrNames() {
        val container = findViewById<LinearLayout>(R.id.paymentQrSlotList) ?: return
        for (i in 0 until container.childCount) {
            val name = container.getChildAt(i).findViewById<EditText>(R.id.slotName) ?: continue
            PaymentQrStore.setSlotName(this, i, name.text?.toString().orEmpty())
        }
    }

    private fun refreshPaymentQrThumb(preview: ImageView, slot: Int) {
        val bmp = PaymentQrStore.loadBitmap(this, slot)
        if (bmp != null) {
            preview.setImageBitmap(bmp)
            preview.setBackgroundColor(android.graphics.Color.WHITE)
        } else {
            preview.setImageDrawable(null)
            preview.setBackgroundColor(android.graphics.Color.parseColor("#EEEEEE"))
        }
    }

    private fun mmToPx(mm: Float): Int = ((mm * DPI) / 25.4f).roundToInt()

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_PAYMENT_QR && resultCode == RESULT_OK && data?.data != null) {
            val ok = PaymentQrStore.saveFromUri(this, pendingPaymentQrSlot, data.data!!)
            Toast.makeText(
                this,
                if (ok) getString(R.string.payment_qr_saved) else getString(R.string.payment_qr_save_failed),
                Toast.LENGTH_SHORT
            ).show()
            bindPaymentQrSlots()
        }
    }

    private fun enterFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController?.let {
                it.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        }
        supportActionBar?.hide()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
