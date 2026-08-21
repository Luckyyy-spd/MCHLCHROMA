package com.photobooth.app

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class ThankYouActivity : AppCompatActivity() {
    private lateinit var backgroundImage: ImageView
    private lateinit var prefs: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())

    companion object {
        private const val PREFS_NAME = "ThankYouScreenPrefs"
        private const val KEY_THANK_YOU_BG_PATH = "thank_you_bg_path"
        private const val REQUEST_PICK_BACKGROUND = 1101
        private const val AUTO_CLOSE_MS = 10_000L
    }

    private val autoCloseRunnable = Runnable {
        goToHome()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_thank_you)

        backgroundImage = findViewById(R.id.thankYouBackgroundImage)
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        loadBackground()

        findViewById<View>(R.id.tapOverlay).setOnClickListener {
            goToHome()
        }

        findViewById<ImageButton>(R.id.menuButton).setOnClickListener {
            showBackgroundMenu()
        }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(autoCloseRunnable)
        handler.postDelayed(autoCloseRunnable, AUTO_CLOSE_MS)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(autoCloseRunnable)
    }

    private fun loadBackground() {
        val overridePath = prefs.getString(KEY_THANK_YOU_BG_PATH, null)
        val path = EditedDefaultBackgrounds.resolvePath(
            this, overridePath, EditedDefaultBackgrounds.THANK_YOU
        )
        EditedDefaultBackgrounds.applyToImageView(
            backgroundImage, this, path, R.drawable.bg_thankyou
        )
    }

    private fun showBackgroundMenu() {
        val options = arrayOf(
            "Edit Thank You Background",
            "Default Thank you Background"
        )
        AlertDialog.Builder(this)
            .setTitle("Thank You Screen")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openGallery()
                    1 -> resetDefaultBackground()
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
        prefs.edit().remove(KEY_THANK_YOU_BG_PATH).apply()
        loadBackground()
        Toast.makeText(this, "Thank you background reset", Toast.LENGTH_SHORT).show()
    }

    private fun saveImageToInternalStorage(bitmap: Bitmap): String? {
        return try {
            val fileName = "thankyou_bg_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            file.absolutePath
        } catch (e: IOException) {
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
                    prefs.edit().putString(KEY_THANK_YOU_BG_PATH, savedPath).apply()
                    backgroundImage.setImageBitmap(bitmap)
                    Toast.makeText(this, "Thank you background updated", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Failed to save background", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun goToHome() {
        if (isFinishing || isDestroyed) return
        val intent = Intent(this, HomeActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        startActivity(intent)
        finish()
    }
}
