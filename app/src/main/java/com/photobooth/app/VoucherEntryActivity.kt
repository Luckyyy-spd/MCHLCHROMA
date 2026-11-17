package com.photobooth.app

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class VoucherEntryActivity : AppCompatActivity() {

    private lateinit var codeInput: TextView
    private lateinit var errorText: TextView
    private lateinit var backgroundImage: ImageView
    private lateinit var prefs: SharedPreferences
    private val entered = StringBuilder()
    private var showingInvalid = false

    companion object {
        private const val PREFS_NAME = "VoucherEntryPrefs"
        private const val KEY_BG_PATH = "voucher_entry_bg_path"
        private const val REQUEST_PICK_BACKGROUND = 1201
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterFullscreen()
        setContentView(R.layout.activity_voucher_entry)

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        backgroundImage = findViewById(R.id.voucherEntryBackgroundImage)
        codeInput = findViewById(R.id.codeInput)
        errorText = findViewById(R.id.errorText)

        loadBackground()

        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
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
            R.id.key9 to "9"
        )
        digitKeys.forEach { (id, digit) ->
            findViewById<Button>(id).setOnClickListener { appendDigit(digit) }
        }

        findViewById<Button>(R.id.keyBackspace).setOnClickListener {
            clearInvalidState()
            if (entered.isNotEmpty()) {
                entered.deleteCharAt(entered.length - 1)
                refreshDisplay()
            }
        }

        findViewById<Button>(R.id.keyClear).setOnClickListener {
            entered.clear()
            clearInvalidState()
            refreshDisplay()
            errorText.text = ""
        }

        findViewById<Button>(R.id.submitButton).setOnClickListener { submitCode() }

        refreshDisplay()
    }

    override fun onResume() {
        super.onResume()
        enterFullscreen()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterFullscreen()
    }

    private fun loadBackground() {
        val overridePath = prefs.getString(KEY_BG_PATH, null)
        val path = EditedDefaultBackgrounds.resolvePath(
            this, overridePath, EditedDefaultBackgrounds.VOUCHER
        )
        EditedDefaultBackgrounds.applyToImageView(
            backgroundImage, this, path, R.drawable.bg_voucher
        )
    }

    private fun showBackgroundMenu() {
        AlertDialog.Builder(this)
            .setTitle("Change Background")
            .setItems(arrayOf("Default Image", "Choose from Gallery")) { _, which ->
                when (which) {
                    0 -> resetDefaultBackground()
                    1 -> openGallery()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_PICK_BACKGROUND)
    }

    private fun resetDefaultBackground() {
        // Clear page override only; fall back to edited default from home editor
        prefs.edit().remove(KEY_BG_PATH).apply()
        loadBackground()
        Toast.makeText(this, "Voucher entry background reset", Toast.LENGTH_SHORT).show()
    }

    private fun saveImageToInternalStorage(bitmap: Bitmap): String? {
        return try {
            val fileName = "voucher_entry_bg_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            file.absolutePath
        } catch (_: IOException) {
            null
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_BACKGROUND && resultCode == RESULT_OK) {
            val selectedUri: Uri = data?.data ?: return
            try {
                val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, selectedUri)
                val savedPath = saveImageToInternalStorage(bitmap)
                if (savedPath != null) {
                    prefs.edit().putString(KEY_BG_PATH, savedPath).apply()
                    backgroundImage.setBackgroundColor(Color.TRANSPARENT)
                    backgroundImage.setImageBitmap(bitmap)
                    Toast.makeText(this, "Voucher entry background updated", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Failed to save background", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun appendDigit(digit: String) {
        if (showingInvalid) {
            clearInvalidState()
            entered.clear()
        }
        if (entered.length >= 6) return
        entered.append(digit)
        refreshDisplay()
        errorText.text = ""
    }

    private fun refreshDisplay() {
        if (!showingInvalid) {
            codeInput.text = entered.toString()
        }
    }

    private fun showInvalidOnField() {
        showingInvalid = true
        codeInput.text = "INVALID"
        codeInput.setTextColor(Color.WHITE)
        codeInput.background = ContextCompat.getDrawable(this, R.drawable.voucher_code_field_invalid_bg)
    }

    private fun clearInvalidState() {
        if (!showingInvalid) return
        showingInvalid = false
        codeInput.setTextColor(Color.WHITE)
        codeInput.background = ContextCompat.getDrawable(this, R.drawable.voucher_code_field_bg)
    }

    private fun submitCode() {
        val code = entered.toString()
        if (code.length != 6) {
            showInvalidOnField()
            entered.clear()
            return
        }
        if (VoucherManager.redeemIfValid(this, code)) {
            Toast.makeText(this, "Voucher accepted", Toast.LENGTH_SHORT).show()
            @Suppress("DEPRECATION")
            val boothIntent = intent.getParcelableExtra<Intent>(PaymentQrStore.EXTRA_BOOTH_INTENT)
            if (boothIntent != null) {
                startActivity(boothIntent)
                setResult(RESULT_OK)
            } else {
                PhotoModeSelectionActivity.startGuestFlow(this)
            }
            finish()
        } else {
            showInvalidOnField()
            entered.clear()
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
