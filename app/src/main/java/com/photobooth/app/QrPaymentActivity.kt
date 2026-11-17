package com.photobooth.app

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class QrPaymentActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "QrPaymentPrefs"
        private const val KEY_BG_PATH = "qr_payment_bg_path"
        private const val REQUEST_PICK_BACKGROUND = 1501

        fun start(activity: Activity, boothIntent: Intent) {
            val pay = Intent(activity, QrPaymentActivity::class.java)
            pay.putExtra(PaymentQrStore.EXTRA_BOOTH_INTENT, boothIntent)
            activity.startActivity(pay)
        }
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var backgroundImage: ImageView
    private lateinit var methodList: LinearLayout
    private lateinit var qrImage: ImageView
    private lateinit var paidButton: Button
    private lateinit var amountText: TextView
    private var boothIntent: Intent? = null
    private var selectedSlot: Int? = null
    private var layoutPriceKey: String = "receipt_single"
    private val methodButtons = mutableListOf<Pair<Int, Button>>()
    private var voucherButton: Button? = null

    private val refLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FullscreenMode.apply(this)
        setContentView(R.layout.activity_qr_payment)
        ChromeNavButtons.applyLargeSize(this)

        @Suppress("DEPRECATION")
        boothIntent = intent.getParcelableExtra(PaymentQrStore.EXTRA_BOOTH_INTENT)
        if (boothIntent == null) {
            finish()
            return
        }

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        backgroundImage = findViewById(R.id.paymentBackgroundImage)
        methodList = findViewById(R.id.paymentMethodList)
        qrImage = findViewById(R.id.paymentQrImage)
        paidButton = findViewById(R.id.paidButton)
        amountText = findViewById(R.id.paymentAmountText)
        layoutPriceKey = PaymentQrStore.layoutKeyFromBoothIntent(boothIntent!!)

        loadBackground()
        bindMethods()

        paidButton.setOnClickListener { goToReference() }
        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.menuButton).setOnClickListener { showBackgroundMenu() }
    }

    override fun onResume() {
        super.onResume()
        FullscreenMode.apply(this)
        if (::backgroundImage.isInitialized) loadBackground()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) FullscreenMode.apply(this)
    }

    private fun bindMethods() {
        methodList.removeAllViews()
        methodButtons.clear()
        val methods = PaymentQrStore.configuredMethods(this)
        if (methods.isEmpty()) {
            startActivity(boothIntent)
            finish()
            return
        }
        val density = resources.displayMetrics.density
        methods.forEach { method ->
            val cents = PaymentQrStore.priceCents(this, layoutPriceKey)
            val label = if (cents > 0) {
                "${method.name} \u2013 ${PaymentQrStore.formatPesos(cents)}"
            } else {
                method.name
            }
            val button = Button(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 20f
                maxLines = 1
                isSingleLine = true
                setBackgroundResource(R.drawable.rounded_button_green)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = (12 * density).toInt()
                }
                setPadding(24, 28, 24, 28)
                setOnClickListener { selectMethod(method.slot) }
            }
            methodList.addView(button)
            methodButtons.add(method.slot to button)
        }
        if (VoucherManager.isPaymentEnabled(this)) {
            val voucher = Button(this).apply {
                text = getString(R.string.payment_qr_have_voucher)
                setTextColor(Color.WHITE)
                textSize = 20f
                setBackgroundResource(R.drawable.rounded_button_green)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = (8 * density).toInt()
                    bottomMargin = (12 * density).toInt()
                }
                setPadding(24, 28, 24, 28)
                setOnClickListener { goToVoucher() }
            }
            methodList.addView(voucher)
            voucherButton = voucher
        }
    }

    private fun selectMethod(slot: Int) {
        selectedSlot = slot
        val bmp = PaymentQrStore.loadBitmap(this, slot)
        if (bmp == null) {
            Toast.makeText(this, getString(R.string.payment_qr_missing), Toast.LENGTH_SHORT).show()
            return
        }
        qrImage.setImageBitmap(bmp)
        qrImage.visibility = android.view.View.VISIBLE
        paidButton.visibility = android.view.View.VISIBLE
        val cents = PaymentQrStore.priceCents(this, layoutPriceKey)
        if (cents > 0) {
            amountText.text = PaymentQrStore.formatPesos(cents)
            amountText.visibility = android.view.View.VISIBLE
        } else {
            amountText.visibility = android.view.View.GONE
        }
        methodButtons.forEach { (id, button) ->
            button.alpha = if (id == slot) 1f else 0.55f
        }
        voucherButton?.alpha = 0.55f
    }

    private fun goToVoucher() {
        qrImage.visibility = android.view.View.GONE
        paidButton.visibility = android.view.View.GONE
        amountText.visibility = android.view.View.GONE
        methodButtons.forEach { (_, button) -> button.alpha = 0.55f }
        voucherButton?.alpha = 1f
        val next = Intent(this, VoucherEntryActivity::class.java)
        next.putExtra(PaymentQrStore.EXTRA_BOOTH_INTENT, boothIntent)
        refLauncher.launch(next)
    }

    private fun goToReference() {
        if (selectedSlot == null) {
            Toast.makeText(this, getString(R.string.payment_qr_pick_method), Toast.LENGTH_SHORT).show()
            return
        }
        val next = Intent(this, QrPaymentRefActivity::class.java)
        next.putExtra(PaymentQrStore.EXTRA_BOOTH_INTENT, boothIntent)
        refLauncher.launch(next)
    }

    private fun loadBackground() {
        val overridePath = prefs.getString(KEY_BG_PATH, null)
        val path = EditedDefaultBackgrounds.resolvePath(
            this, overridePath, EditedDefaultBackgrounds.PAYMENT
        )
        EditedDefaultBackgrounds.applyToImageView(
            backgroundImage, this, path, R.drawable.paymentbg
        )
    }

    private fun showBackgroundMenu() {
        AlertDialog.Builder(this)
            .setTitle("Change Background")
            .setItems(
                arrayOf("Default Image", "Choose from Gallery")
            ) { _, which ->
                when (which) {
                    0 -> {
                        prefs.edit().remove(KEY_BG_PATH).apply()
                        loadBackground()
                        Toast.makeText(this, getString(R.string.payment_qr_bg_default), Toast.LENGTH_SHORT).show()
                    }
                    1 -> startActivityForResult(
                        Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                        REQUEST_PICK_BACKGROUND
                    )
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_BACKGROUND || resultCode != RESULT_OK) return
        val selectedUri: Uri = data?.data ?: return
        try {
            val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, selectedUri)
            val savedPath = saveImageToInternalStorage(bitmap) ?: return
            prefs.edit().putString(KEY_BG_PATH, savedPath).apply()
            backgroundImage.setImageBitmap(bitmap)
            Toast.makeText(this, getString(R.string.payment_qr_bg_updated), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveImageToInternalStorage(bitmap: Bitmap): String? {
        return try {
            val file = File(filesDir, "qr_payment_bg_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            file.absolutePath
        } catch (_: IOException) {
            null
        }
    }
}
