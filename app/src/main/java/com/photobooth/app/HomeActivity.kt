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
import androidx.activity.OnBackPressedCallback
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
        const val EXTRA_ATTRACT_RESET = "attract_reset"
        const val EXTRA_REPRINT_MODE = "reprint_mode"
        const val EXTRA_REPRINT_PHOTO = "reprint_photo"
        private const val PREFS_NAME = "HomeWallpaperPrefs"
        private const val KEY_WALLPAPER_PATH = "wallpaper_path"
        private const val KEY_WALLPAPER_TYPE = "wallpaper_type" // "image" or "video"
    }

    private var pendingReprintPhoto = false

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
        lifecycleScope.launch(Dispatchers.IO) {
            ChooserBackgroundCache.preload(this@HomeActivity)
            SelphyFilterLutStore.preloadAssigned(this@HomeActivity)
        }

        val tapOverlay = findViewById<View>(R.id.tapOverlay)
        tapOverlay.setOnClickListener {
            ChooserBackgroundCache.preload(this)
            if (PaymentQrStore.shouldPromptGuest(this)) {
                PhotoModeSelectionActivity.startGuestFlow(this)
            } else if (VoucherManager.isPaymentEnabled(this)) {
                startActivity(Intent(this, VoucherEntryActivity::class.java))
            } else {
                PhotoModeSelectionActivity.startGuestFlow(this)
            }
        }
        
        // Menu button in upper right corner
        val menuButton = findViewById<android.widget.ImageButton>(R.id.menuButton)
        menuButton.setOnClickListener {
            showWallpaperSelectionDialog()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                KioskLock.promptExit(this@HomeActivity)
            }
        })
    }
    
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_ATTRACT_RESET, false)) {
            intent.removeExtra(EXTRA_ATTRACT_RESET)
            restartAttractLoop()
        }
    }

    override fun onResume() {
        super.onResume()
        // Re-enable fullscreen when activity resumes
        enterFullscreen()
        KioskLock.applyLockTask(this)
        // Reload wallpaper so edited defaults from the BG editor apply immediately
        lifecycleScope.launch { loadWallpaperAsync() }
        lifecycleScope.launch(Dispatchers.IO) { ChooserBackgroundCache.preload(this@HomeActivity) }
        if (intent.getBooleanExtra(EXTRA_ATTRACT_RESET, false)) {
            intent.removeExtra(EXTRA_ATTRACT_RESET)
            restartAttractLoop()
        } else if (splashVideo.visibility == View.VISIBLE && splashVideo.isPlaying.not()) {
            splashVideo.start()
        }
    }

    private fun restartAttractLoop() {
        if (splashVideo.visibility != View.VISIBLE) return
        try {
            if (splashVideo.isPlaying) splashVideo.pause()
            splashVideo.seekTo(1)
            splashVideo.start()
        } catch (_: Exception) {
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
        
        options.add(getString(R.string.settings_title))
        actions.add {
            KioskLock.promptAdminPassword(this, getString(R.string.settings_password_title)) {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        }

        options.add(getString(R.string.reprint_from_gallery))
        actions.add {
            showReprintTypeDialog()
        }

        options.add(getString(R.string.settings_exit_app))
        actions.add {
            KioskLock.promptExit(this)
        }
        
        AlertDialog.Builder(this)
            .setTitle("Options")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showBoothModeDialog() {
        val boothPrefs = getSharedPreferences("BackgroundPrefs", MODE_PRIVATE)
        val current = PhotoModeSelectionActivity.readBoothMode(boothPrefs)
        val options = arrayOf(
            getString(R.string.booth_mode_photo_only),
            getString(R.string.booth_mode_receipt_only),
            getString(R.string.booth_mode_both)
        )
        val checked = when (current) {
            PhotoModeSelectionActivity.BOOTH_MODE_PHOTO -> 0
            PhotoModeSelectionActivity.BOOTH_MODE_RECEIPT -> 1
            else -> 2
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.booth_mode_dialog_title)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                val mode = when (which) {
                    0 -> PhotoModeSelectionActivity.BOOTH_MODE_PHOTO
                    1 -> PhotoModeSelectionActivity.BOOTH_MODE_RECEIPT
                    else -> PhotoModeSelectionActivity.BOOTH_MODE_BOTH
                }
                PhotoModeSelectionActivity.setBoothMode(boothPrefs, mode)
                Toast.makeText(this, options[which], Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptAnalyticsPassword() {
        KioskLock.promptAdminPassword(this, "Analytics Access") {
            startActivity(Intent(this, AnalyticsActivity::class.java))
        }
    }

    private fun promptVoucherPassword() {
        KioskLock.promptAdminPassword(this, "Payment Access") {
            startActivity(Intent(this, VoucherActivity::class.java))
        }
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
    
    private fun showReprintTypeDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.reprint_choose_title)
            .setItems(
                arrayOf(
                    getString(R.string.reprint_photo),
                    getString(R.string.reprint_receipt)
                )
            ) { _, which ->
                pendingReprintPhoto = which == 0
                openReprintImagePicker()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openReprintImagePicker() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        intent.type = "image/*"
        startActivityForResult(intent, 2004)
    }
    
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (KioskLock.onActivityResult(this, requestCode, resultCode, data)) return

        if (requestCode == 2004 && resultCode == RESULT_OK && data != null) {
            // Reprint image selected - open image picker in PhotoPreviewActivity
            val uri = data.data ?: return
            try {
                // Start PhotoPreviewActivity which will handle the reprint
                val intent = Intent(this, PhotoPreviewActivity::class.java)
                intent.data = uri
                intent.putExtra(EXTRA_REPRINT_MODE, true)
                intent.putExtra(EXTRA_REPRINT_PHOTO, pendingReprintPhoto)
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