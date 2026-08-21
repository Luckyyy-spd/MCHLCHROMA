package com.photobooth.app

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class HomeActivity : AppCompatActivity() {
    private lateinit var splashImage: ImageView
    private lateinit var splashVideo: VideoView
    private lateinit var prefs: SharedPreferences
    
    companion object {
        private const val PREFS_NAME = "HomeWallpaperPrefs"
        private const val KEY_WALLPAPER_PATH = "wallpaper_path"
        private const val KEY_WALLPAPER_TYPE = "wallpaper_type" // "image" or "video"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Enable fullscreen mode
        enterFullscreen()
        
        setContentView(R.layout.activity_home)

        splashImage = findViewById(R.id.splashImage)
        splashVideo = findViewById(R.id.splashVideo)
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        
        // Load saved wallpaper on background thread to avoid ANR
        lifecycleScope.launch { loadWallpaperAsync() }

        val tapOverlay = findViewById<View>(R.id.tapOverlay)
        tapOverlay.setOnClickListener {
            if (VoucherManager.isPaymentEnabled(this)) {
                startActivity(Intent(this, VoucherEntryActivity::class.java))
            } else {
                startActivity(Intent(this, PhotoModeSelectionActivity::class.java))
            }
        }
        
        // Menu button in upper right corner
        val menuButton = findViewById<android.widget.ImageButton>(R.id.menuButton)
        menuButton.setOnClickListener {
            showWallpaperSelectionDialog()
        }
    }
    
    override fun onResume() {
        super.onResume()
        // Re-enable fullscreen when activity resumes
        enterFullscreen()
        // Reload wallpaper so edited defaults from the BG editor apply immediately
        lifecycleScope.launch { loadWallpaperAsync() }
        // Resume video playback if video is active
        if (splashVideo.visibility == View.VISIBLE && splashVideo.isPlaying.not()) {
            splashVideo.start()
        }
    }
    
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enterFullscreen()
        }
    }
    
    private fun enterFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+ (API 30+)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController?.let {
                it.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars() or androidx.core.view.WindowInsetsCompat.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            // Android 10 and below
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
        
        // Hide action bar
        supportActionBar?.hide()
        
        // Keep screen on
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    
    override fun onPause() {
        super.onPause()
        // Pause video when activity is paused
        if (splashVideo.isPlaying) {
            splashVideo.pause()
        }
    }
    
    private suspend fun loadWallpaperAsync() {
        val wallpaperType = prefs.getString(KEY_WALLPAPER_TYPE, "image") ?: "image"
        val wallpaperPath = prefs.getString(KEY_WALLPAPER_PATH, null)
        
        if (wallpaperType == "video" && wallpaperPath != null && File(wallpaperPath).exists()) {
            withContext(Dispatchers.Main) {
                try {
                    splashImage.visibility = View.GONE
                    splashVideo.visibility = View.VISIBLE
                    splashVideo.setVideoPath(wallpaperPath)
                    splashVideo.setOnPreparedListener { mediaPlayer ->
                        mediaPlayer.isLooping = true
                        splashVideo.start()
                    }
                    splashVideo.setOnCompletionListener { splashVideo.start() }
                    splashVideo.setOnErrorListener { _, _, _ ->
                        splashVideo.visibility = View.GONE
                        splashImage.visibility = View.VISIBLE
                        val edited = EditedDefaultBackgrounds.getPath(this@HomeActivity, EditedDefaultBackgrounds.HOME)
                        EditedDefaultBackgrounds.applyToImageView(
                            splashImage, this@HomeActivity, edited, R.drawable.splash_home
                        )
                        true
                    }
                } catch (e: Exception) {
                    splashVideo.visibility = View.GONE
                    splashImage.visibility = View.VISIBLE
                    val edited = EditedDefaultBackgrounds.getPath(this@HomeActivity, EditedDefaultBackgrounds.HOME)
                    EditedDefaultBackgrounds.applyToImageView(
                        splashImage, this@HomeActivity, edited, R.drawable.splash_home
                    )
                }
            }
        } else {
            val resolvedPath = EditedDefaultBackgrounds.resolvePath(
                this@HomeActivity, wallpaperPath, EditedDefaultBackgrounds.HOME
            )
            val bitmap = withContext(Dispatchers.IO) {
                if (resolvedPath != null) {
                    try {
                        BitmapFactory.decodeFile(resolvedPath)
                    } catch (e: Exception) {
                        null
                    }
                } else null
            }
            withContext(Dispatchers.Main) {
                splashVideo.visibility = View.GONE
                splashImage.visibility = View.VISIBLE
                if (bitmap != null) {
                    splashImage.setImageBitmap(bitmap)
                } else {
                    splashImage.setImageResource(R.drawable.splash_home)
                }
            }
        }
    }
    
    private fun showWallpaperSelectionDialog() {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        // Add default option — clears page override only; falls back to edited default from home editor
        options.add("Default Image")
        actions.add {
            prefs.edit()
                .remove(KEY_WALLPAPER_PATH)
                .putString(KEY_WALLPAPER_TYPE, "image")
                .apply()
            splashVideo.visibility = View.GONE
            splashImage.visibility = View.VISIBLE
            lifecycleScope.launch { loadWallpaperAsync() }
            Toast.makeText(this, "Wallpaper set to default", Toast.LENGTH_SHORT).show()
        }
        
        // Add image gallery option
        options.add("Choose Image from Gallery")
        actions.add {
            openImageGallery()
        }
        
        // Add video gallery option
        options.add("Choose Video from Gallery")
        actions.add {
            openVideoGallery()
        }
        
        // Add reprint option
        options.add("Reprint from Gallery")
        actions.add {
            openReprintImagePicker()
        }

        options.add("Edit Default Backgrounds")
        actions.add {
            startActivity(Intent(this, DefaultBackgroundEditorActivity::class.java))
        }

        options.add("Vouchers")
        actions.add {
            promptVoucherPassword()
        }

        options.add("Analytics")
        actions.add {
            promptAnalyticsPassword()
        }
        
        AlertDialog.Builder(this)
            .setTitle("Options")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptAnalyticsPassword() {
        val input = android.widget.EditText(this).apply {
            hint = "Password"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle("Analytics Access")
            .setMessage("Enter password to open Analytics")
            .setView(input)
            .setPositiveButton("Open") { _, _ ->
                val password = input.text?.toString().orEmpty()
                if (VoucherManager.verifyAccessPassword(this, password)) {
                    startActivity(Intent(this, AnalyticsActivity::class.java))
                } else {
                    Toast.makeText(this, "Incorrect password", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptVoucherPassword() {
        val input = android.widget.EditText(this).apply {
            hint = "Password"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle("Vouchers Access")
            .setMessage("Enter password to open Vouchers")
            .setView(input)
            .setPositiveButton("Open") { _, _ ->
                val password = input.text?.toString().orEmpty()
                if (VoucherManager.verifyAccessPassword(this, password)) {
                    startActivity(Intent(this, VoucherActivity::class.java))
                } else {
                    Toast.makeText(this, "Incorrect password", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun setWallpaper(imagePath: String, type: String = "image") {
        lifecycleScope.launch {
            try {
                if (type == "video") {
                    withContext(Dispatchers.Main) {
                        splashImage.visibility = View.GONE
                        splashVideo.visibility = View.VISIBLE
                        splashVideo.setVideoPath(imagePath)
                        splashVideo.setOnPreparedListener { mediaPlayer ->
                            mediaPlayer.isLooping = true
                            splashVideo.start()
                        }
                        splashVideo.setOnCompletionListener { splashVideo.start() }
                        splashVideo.setOnErrorListener { _, _, _ ->
                            Toast.makeText(this@HomeActivity, "Error playing video", Toast.LENGTH_SHORT).show()
                            true
                        }
                    }
                } else {
                    val bitmap = withContext(Dispatchers.IO) {
                        try { BitmapFactory.decodeFile(imagePath) } catch (e: Exception) { null }
                    }
                    withContext(Dispatchers.Main) {
                        splashVideo.visibility = View.GONE
                        splashImage.visibility = View.VISIBLE
                        if (bitmap != null) {
                            splashImage.setImageBitmap(bitmap)
                        } else {
                            Toast.makeText(this@HomeActivity, "Error loading image", Toast.LENGTH_SHORT).show()
                            return@withContext
                        }
                    }
                }
                prefs.edit()
                    .putString(KEY_WALLPAPER_PATH, imagePath)
                    .putString(KEY_WALLPAPER_TYPE, type)
                    .apply()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@HomeActivity, "Wallpaper updated", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@HomeActivity, "Error loading file: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    private fun openImageGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, 1001)
    }
    
    private fun openVideoGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, 1002)
    }
    
    private fun openReprintImagePicker() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        intent.type = "image/*"
        startActivityForResult(intent, 2004)
    }
    
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        
        if (requestCode == 2004 && resultCode == RESULT_OK && data != null) {
            // Reprint image selected - open image picker in PhotoPreviewActivity
            val uri = data.data ?: return
            try {
                // Start PhotoPreviewActivity which will handle the reprint
                val intent = Intent(this, PhotoPreviewActivity::class.java)
                intent.data = uri
                intent.putExtra("reprint_mode", true)
                startActivity(intent)
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == 1001 && resultCode == RESULT_OK && data != null) {
            val selectedImageUri: Uri? = data.data
            if (selectedImageUri != null) {
                lifecycleScope.launch {
                    try {
                        val bitmap = withContext(Dispatchers.IO) {
                            MediaStore.Images.Media.getBitmap(contentResolver, selectedImageUri)
                        }
                        val savedPath = withContext(Dispatchers.IO) { saveImageToInternalStorage(bitmap) }
                        withContext(Dispatchers.Main) {
                            if (savedPath != null) {
                                setWallpaper(savedPath, "image")
                            } else {
                                Toast.makeText(this@HomeActivity, "Error saving image", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@HomeActivity, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        } else if (requestCode == 1002 && resultCode == RESULT_OK && data != null) {
            val selectedVideoUri: Uri? = data.data
            if (selectedVideoUri != null) {
                lifecycleScope.launch {
                    try {
                        val savedPath = withContext(Dispatchers.IO) { saveVideoToInternalStorage(selectedVideoUri) }
                        withContext(Dispatchers.Main) {
                            if (savedPath != null) {
                                setWallpaper(savedPath, "video")
                            } else {
                                Toast.makeText(this@HomeActivity, "Error saving video", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@HomeActivity, "Error loading video: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }
    
    private fun saveImageToInternalStorage(bitmap: Bitmap): String? {
        return try {
            val fileName = "wallpaper_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            val fos = FileOutputStream(file)
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            fos.close()
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }
    
    private fun saveVideoToInternalStorage(videoUri: Uri): String? {
        return try {
            val inputStream = contentResolver.openInputStream(videoUri)
            val fileName = "wallpaper_${System.currentTimeMillis()}.mp4"
            val file = File(filesDir, fileName)
            val outputStream = FileOutputStream(file)
            
            inputStream?.use { input ->
                outputStream.use { output ->
                    input.copyTo(output)
                }
            }
            
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }
} 