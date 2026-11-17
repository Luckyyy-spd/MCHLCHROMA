package com.photobooth.app

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class GuestModeSelectionActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "GuestModeChooserPrefs"
        private const val KEY_BG_PATH = "mode_chooser_bg_path"
        private const val REQUEST_PICK_BACKGROUND = 1601
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var backgroundImage: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FullscreenMode.apply(this)
        setContentView(R.layout.activity_guest_mode_selection)
        ChromeNavButtons.applyLargeSize(this)

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        backgroundImage = findViewById(R.id.guestModeBackground)
        loadBackground()

        findViewById<Button>(R.id.photoModeButton).setOnClickListener { pick(photo = true) }
        findViewById<Button>(R.id.receiptModeButton).setOnClickListener { pick(photo = false) }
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

    private fun loadBackground() {
        val overridePath = prefs.getString(KEY_BG_PATH, null)
        val path = EditedDefaultBackgrounds.resolvePath(
            this, overridePath, EditedDefaultBackgrounds.MODE_CHOOSER
        )
        EditedDefaultBackgrounds.applyToImageView(
            backgroundImage, this, path, R.drawable.mode_chooser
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
                        Toast.makeText(this, "Background set to default", Toast.LENGTH_SHORT).show()
                    }
                    1 -> {
                        @Suppress("DEPRECATION")
                        startActivityForResult(
                            Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                            REQUEST_PICK_BACKGROUND
                        )
                    }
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
            Toast.makeText(this, "Background updated", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveImageToInternalStorage(bitmap: Bitmap): String? {
        return try {
            val file = File(filesDir, "mode_chooser_bg_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            file.absolutePath
        } catch (_: IOException) {
            null
        }
    }

    private fun pick(photo: Boolean) {
        val prefs = getSharedPreferences("BackgroundPrefs", MODE_PRIVATE)
        PhotoModeSelectionActivity.applySessionPrintOutput(prefs, photo)
        PhotoModeSelectionActivity.startChooser(this, fromGuestMode = true)
    }
}
