package com.photobooth.app

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class QrPaymentRefActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "QrPaymentRefPrefs"
        private const val KEY_BG_PATH = "qr_payment_ref_bg_path"
        private const val REQUEST_PICK_BACKGROUND = 1502
        private const val VERIFY_DELAY_MS = 10_000L
        private const val REF_LENGTH = 4
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var backgroundImage: ImageView
    private lateinit var refInput: TextView
    private lateinit var verifyOverlay: LinearLayout
    private var boothIntent: Intent? = null
    private val entered = StringBuilder()
    private var verifying = false
    private val handler = Handler(Looper.getMainLooper())
    private val finishVerify = Runnable { completePayment() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FullscreenMode.apply(this)
        setContentView(R.layout.activity_qr_payment_ref)
        ChromeNavButtons.applyLargeSize(this)

        @Suppress("DEPRECATION")
        boothIntent = intent.getParcelableExtra(PaymentQrStore.EXTRA_BOOTH_INTENT)
        if (boothIntent == null) {
            finish()
            return
        }

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        backgroundImage = findViewById(R.id.paymentRefBackgroundImage)
        refInput = findViewById(R.id.refInput)
        verifyOverlay = findViewById(R.id.verifyOverlay)
        loadBackground()

        findViewById<ImageButton>(R.id.backButton).setOnClickListener {
            if (verifying) cancelVerify() else finish()
        }
        findViewById<ImageButton>(R.id.menuButton).setOnClickListener { showBackgroundMenu() }

        val digitKeys = mapOf(
            R.id.key0 to "0",
            R.id.key1 to "1",
            R.id.key2 to "2",
            R.id.key3 to "3",
            R.id.key4 to "4",
            R.id.key5 to "5",
            R.id.key6 to "6",
            R.id.key7 to "7",
            R.id.key8 to "8",
            R.id.key9 to "9",
        )
        digitKeys.forEach { (id, digit) ->
            findViewById<Button>(id).setOnClickListener { appendDigit(digit) }
        }
        findViewById<Button>(R.id.keyBackspace).setOnClickListener {
            if (verifying) return@setOnClickListener
            if (entered.isNotEmpty()) {
                entered.deleteCharAt(entered.length - 1)
                refreshDisplay()
            }
        }
        findViewById<Button>(R.id.keyClear).setOnClickListener {
            if (verifying) return@setOnClickListener
            entered.clear()
            refreshDisplay()
        }
        findViewById<Button>(R.id.submitButton).setOnClickListener { submitReference() }
        refreshDisplay()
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

    override fun onDestroy() {
        handler.removeCallbacks(finishVerify)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (verifying) {
            cancelVerify()
            return
        }
        super.onBackPressed()
    }

    private fun appendDigit(digit: String) {
        if (verifying) return
        if (entered.length >= REF_LENGTH) return
        entered.append(digit)
        refreshDisplay()
    }

    private fun refreshDisplay() {
        refInput.text = entered.toString()
    }

    private fun submitReference() {
        if (verifying) return
        if (entered.length != REF_LENGTH) {
            Toast.makeText(this, getString(R.string.payment_ref_need_four), Toast.LENGTH_SHORT).show()
            return
        }
        verifying = true
        verifyOverlay.visibility = View.VISIBLE
        handler.postDelayed(finishVerify, VERIFY_DELAY_MS)
    }

    private fun cancelVerify() {
        handler.removeCallbacks(finishVerify)
        verifying = false
        verifyOverlay.visibility = View.GONE
    }

    private fun completePayment() {
        val booth = boothIntent ?: return
        val layoutKey = PaymentQrStore.layoutKeyFromBoothIntent(booth)
        AnalyticsManager(this).recordQrPaid(PaymentQrStore.priceCents(this, layoutKey))
        startActivity(booth)
        setResult(RESULT_OK)
        finish()
    }

    private fun loadBackground() {
        val overridePath = prefs.getString(KEY_BG_PATH, null)
        val path = EditedDefaultBackgrounds.resolvePath(
            this, overridePath, EditedDefaultBackgrounds.PAYMENT_REF
        )
        EditedDefaultBackgrounds.applyToImageView(
            backgroundImage, this, path, R.drawable.referencebg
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
                        Toast.makeText(this, getString(R.string.payment_ref_bg_default), Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, getString(R.string.payment_ref_bg_updated), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveImageToInternalStorage(bitmap: Bitmap): String? {
        return try {
            val file = File(filesDir, "qr_payment_ref_bg_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            file.absolutePath
        } catch (_: IOException) {
            null
        }
    }
}
