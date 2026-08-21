package com.photobooth.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import android.graphics.BitmapFactory
import android.widget.ImageView
import android.view.LayoutInflater
import android.content.Intent
import android.os.CountDownTimer
import android.view.View
import android.widget.TextView
import android.media.MediaPlayer
import android.media.AudioManager
import android.media.ToneGenerator
import android.media.ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD
import android.media.ToneGenerator.TONE_CDMA_CONFIRM
import android.util.Log
import android.util.TypedValue
import android.content.SharedPreferences
import android.net.Uri
import android.provider.MediaStore
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.io.IOException
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.Gravity
import android.widget.FrameLayout

class PhotoBoothActivity : AppCompatActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var captureButton: Button
    private var imageCapture: ImageCapture? = null
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var countdownText: TextView
    private var lensFacing = CameraSelector.LENS_FACING_FRONT
    private var batchRemaining: Int = 0
    private var batchIntervalMs: Long = 5000L
    private var batchPaths: ArrayList<String> = arrayListOf()
    private var toneGenerator: ToneGenerator? = null
    private var customSoundPlayer: MediaPlayer? = null
    
    // Sequential capture mode variables (for all layouts)
    private var isSequentialMode = false
    private var totalPhotos = 1
    private var currentPhotoIndex = 1
    private var sequentialPreviewViews: Array<PreviewView?> = arrayOfNulls(8)
    private var sequentialCountdownTexts: Array<TextView?> = arrayOfNulls(8)
    private var sequentialCapturedImages: Array<ImageView?> = arrayOfNulls(8)
    private var sequentialPaths: ArrayList<String> = arrayListOf()
    private var layoutMode: String = "single"
    /** Set when started from [PhotoModeSelectionActivity] Canon Selphy list (layouts A–L, ids 1–12). */
    private var canonSelphyLayoutId: Int = 0
    private var isRetakingSpecificPhoto = false // Flag to track if we're retaking a specific photo
    private var readyMessageRunnable: Runnable? = null // Store Runnable to cancel if needed
    private var currentCountDownTimer: android.os.CountDownTimer? = null // Store CountDownTimer to cancel if needed
    
    // Photo preview and retake (for non-sequential mode)
    private var currentPhotoPath: String? = null
    private var totalPhotosToTake: Int = 0
    
    // Background management
    private lateinit var rootLayout: ConstraintLayout
    private lateinit var prefs: SharedPreferences
    private var isShowingProceedBackground = false
    private var applyBackgroundToAllLayouts = false
    
    companion object {
        private const val PREFS_NAME = "BackgroundPrefs"
        private const val KEY_TAKEPHOTO_BG = "takephoto_bg_path" // Legacy key, kept for backward compatibility
        private const val KEY_TAKEPHOTO_BG_SOLO = "takephoto_bg_solo_path"
        private const val KEY_TAKEPHOTO_BG_CLASSIC = "takephoto_bg_classic_path"
        private const val KEY_TAKEPHOTO_BG_TWIN = "takephoto_bg_twin_path"
        private const val KEY_TAKEPHOTO_BG_TRIO = "takephoto_bg_trio_path"
        private const val KEY_PROCEED_BG = "proceed_bg_path" // Legacy key, kept for backward compatibility
        private const val KEY_PROCEED_BG_SOLO = "proceed_bg_solo_path"
        private const val KEY_PROCEED_BG_CLASSIC = "proceed_bg_classic_path"
        private const val KEY_PROCEED_BG_TWIN = "proceed_bg_twin_path"
        private const val KEY_PROCEED_BG_TRIO = "proceed_bg_trio_path"
        private const val PREFS_UPLOADED_IMAGES = "UploadedImagesPrefs"
        private const val KEY_UPLOADED_IMAGE_PREFIX = "uploaded_image_"
        private const val KEY_COUNTDOWN_DURATION = "countdown_duration"
        private const val KEY_CAPTURE_SOUND_ENABLED = "capture_sound_enabled"
        private const val KEY_CAPTURE_SOUND_PATH = "capture_sound_path"
        private const val DEFAULT_COUNTDOWN_DURATION = 5
        private const val REQUEST_CODE_SOUND_PICKER = 1006
        private const val REQUEST_CODE_PROCEED_BG_PICKER = 1007
    }

    /** Receipt "twin strip" booth only — not Canon Selphy A–D dual-strip templates. */
    private fun isTwinStripPhotoBoothLayout(): Boolean = layoutMode == "4x2" && canonSelphyLayoutId == 0

    /** Canon Selphy A–D: N poses captured; opposite strip duplicates those N thumbnails on take-photo / print. */
    private fun isCanonSelphyMirrorStripLayout(): Boolean = canonSelphyLayoutId in 1..4

    private fun canonSelphyMirrorStripDuplicateOffset(): Int = when (canonSelphyLayoutId) {
        1, 2 -> 3
        3, 4 -> 4
        else -> 0
    }

    /** Selphy 6/8 grid (Canon templates or legacy booth_selphy6/8): filled outlined slots, no letterboxing. */
    private fun usesSelphySlotGridCapture(): Boolean =
        canonSelphyLayoutId > 0 ||
            layoutMode == CanonSelphyLayoutRegistry.BOOTH_SELPHY6 ||
            layoutMode == CanonSelphyLayoutRegistry.BOOTH_SELPHY8

    /** Three-strip (selphy6) / four-strip (selphy8) cells are small — use compact countdown digits. */
    private fun sequentialCountdownNumberTextSizeSp(): Float {
        val boothMode = if (canonSelphyLayoutId > 0) {
            CanonSelphyLayoutRegistry.boothMapping(canonSelphyLayoutId).boothLayoutMode
        } else {
            layoutMode
        }
        return when {
            boothMode == CanonSelphyLayoutRegistry.BOOTH_SELPHY8 || canonSelphyLayoutId in 3..4 -> 40f
            boothMode == CanonSelphyLayoutRegistry.BOOTH_SELPHY6 || canonSelphyLayoutId in 1..2 -> 48f
            else -> 150f
        }
    }

    /**
     * Scale camera preview uniformly to **fill** each slot (crop overflow), matching the outlined frame.
     * Captured thumbnails use the same fill rule so live and frozen frames align.
     */
    private fun applySelphySlotCaptureFitting() {
        if (!usesSelphySlotGridCapture()) return
        for (i in 0 until 8) {
            sequentialPreviewViews[i]?.scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        for (box in 1..8) {
            val id = resources.getIdentifier("capturedImage$box", "id", packageName)
            if (id != 0) {
                findViewById<ImageView>(id)?.scaleType = ImageView.ScaleType.CENTER_CROP
            }
        }
    }

    private fun landCaptureTap(): View? = findViewById(R.id.rightSideCaptureTap)

    private fun setLandCaptureEnabled(enabled: Boolean) {
        landCaptureTap()?.isEnabled = enabled
        findViewById<Button>(R.id.takePhotoButton)?.isEnabled = enabled
    }

    /** Prefer Selphy right-column tap; fall back to receipt takePhotoButton. */
    private fun wireLandCaptureTakePhotoSequence() {
        val tap = landCaptureTap()
        if (tap != null) {
            tap.setOnClickListener {
                tap.isEnabled = false
                startSequentialCapture()
            }
            tap.isEnabled = true
            return
        }
        val takePhotoButton = findViewById<Button>(R.id.takePhotoButton) ?: return
        takePhotoButton.setOnClickListener {
            takePhotoButton.isEnabled = false
            startSequentialCapture()
        }
        takePhotoButton.isEnabled = true
    }

    private fun wireLandCaptureContinueToPreview() {
        val tap = landCaptureTap()
        if (tap != null) {
            tap.setOnClickListener { navigateToPreview() }
            tap.isEnabled = true
            return
        }
        val takePhotoButton = findViewById<Button>(R.id.takePhotoButton) ?: return
        takePhotoButton.text = "CONTINUE TO PREVIEW"
        takePhotoButton.setTextColor(android.graphics.Color.TRANSPARENT)
        takePhotoButton.alpha = 0f
        takePhotoButton.setOnClickListener { navigateToPreview() }
        takePhotoButton.isEnabled = true
    }
    
    // Storage for uploaded images per quadrant
    private lateinit var uploadedImagesPrefs: SharedPreferences
    private val uploadedImagePaths: MutableMap<Int, String> = mutableMapOf()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Get photo mode from intent
        var photoMode = intent.getIntExtra("photoMode", 1)
        layoutMode = intent.getStringExtra("layoutMode") ?: if (photoMode == 4) "2x2" else "single"
        totalPhotos = photoMode
        totalPhotosToTake = photoMode

        canonSelphyLayoutId = intent.getIntExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, 0)
        if (canonSelphyLayoutId > 0) {
            val mapping = CanonSelphyLayoutRegistry.boothMapping(canonSelphyLayoutId)
            layoutMode = mapping.boothLayoutMode
            totalPhotos = mapping.photoCount
            totalPhotosToTake = mapping.photoCount
            photoMode = mapping.photoCount
        }
        
        // Determine if we should use sequential mode (all layouts on tablets, plus Selphy grids on any device)
        val displayMetrics = resources.displayMetrics
        val isTablet = displayMetrics.widthPixels >= 1200 || displayMetrics.heightPixels >= 1200
        isSequentialMode =
            (isTablet &&
                (layoutMode == "single" || layoutMode == "trio" || layoutMode == "2x2" ||
                    layoutMode == "classic4" || layoutMode == "4x2")) ||
                layoutMode == CanonSelphyLayoutRegistry.BOOTH_SELPHY6 ||
                layoutMode == CanonSelphyLayoutRegistry.BOOTH_SELPHY8 ||
                canonSelphyLayoutId > 0
        
        // Use appropriate layout
        if (isSequentialMode) {
            if (canonSelphyLayoutId > 0) {
                setContentView(CanonSelphyCaptureLayouts.captureLayoutRes(canonSelphyLayoutId))
                initializeSequentialViews(totalPhotos)
                CanonSelphyCaptureGridBinder.bind(this, canonSelphyLayoutId)
                applySelphySlotCaptureFitting()
            } else {
                when (layoutMode) {
                    "single" -> {
                        setContentView(R.layout.activity_photo_booth_land_solo)
                        initializeSequentialViews(1)
                    }
                    "trio" -> {
                        setContentView(R.layout.activity_photo_booth_land_trio)
                        initializeSequentialViews(3)
                        // Set exact dimensions to match preview
                        setTrioBoxDimensions()
                    }
                    "2x2", "classic4" -> {
                        setContentView(R.layout.activity_photo_booth_land_classic4)
                        initializeSequentialViews(4)
                    }
                    CanonSelphyLayoutRegistry.BOOTH_SELPHY6 -> {
                        setContentView(R.layout.activity_photo_booth_land_selphy6)
                        initializeSequentialViews(6)
                        applySelphySlotCaptureFitting()
                    }
                    CanonSelphyLayoutRegistry.BOOTH_SELPHY8 -> {
                        setContentView(R.layout.activity_photo_booth_land_selphy8)
                        initializeSequentialViews(8)
                        applySelphySlotCaptureFitting()
                    }
                    "4x2" -> {
                        setContentView(R.layout.activity_photo_booth_land_twin)
                        // Twin strip: only capture 4 photos, they'll be duplicated to make 8
                        initializeSequentialViews(4)
                        // Set exact dimensions to match preview
                        setTwinStripBoxDimensions()
                    }
                    else -> {
                        setContentView(R.layout.activity_photo_booth)
                        previewView = findViewById(R.id.previewView)
                        countdownText = findViewById(R.id.countdownText)
                    }
                }
            }
            
            rootLayout = findViewById(R.id.rootConstraintLayout)
            prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            uploadedImagesPrefs = getSharedPreferences(PREFS_UPLOADED_IMAGES, MODE_PRIVATE)
            lifecycleScope.launch { loadBackgroundAsync() }
            loadUploadedImages()
            
            // Back button in upper left corner
            val backButton = findViewById<ImageButton>(R.id.backButton)
            backButton?.setOnClickListener {
                if (isShowingProceedBackground) {
                    // Reset to take photo state
                    isShowingProceedBackground = false
                    applySoloLandingPreviewWidthIfNeeded()
                    currentPhotoIndex = 1
                    lifecycleScope.launch { loadBackgroundAsync() }
                    val takePhotoButton = findViewById<Button>(R.id.takePhotoButton)
                    val displayTotal = if (isTwinStripPhotoBoothLayout()) 4 else totalPhotos
                    takePhotoButton?.text = "TAKE PHOTO ${currentPhotoIndex}/$displayTotal"
                    takePhotoButton?.setTextColor(android.graphics.Color.TRANSPARENT)
                    takePhotoButton?.alpha = 0f
                    wireLandCaptureTakePhotoSequence()
                } else {
                    // Go back to chooselayout
                    val intent = Intent(this, PhotoModeSelectionActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                    startActivity(intent)
                    finish()
                }
            }
            
            // Menu button in upper right corner
            val menuButton = findViewById<ImageButton>(R.id.menuButton)
            menuButton?.setOnClickListener {
                showMainMenuDialog()
            }
            
            // Request camera permission
            if (allPermissionsGranted()) {
                startCamera()
            } else {
                ActivityCompat.requestPermissions(
                    this, arrayOf(Manifest.permission.CAMERA), 10
                )
            }
            
            // Initialize tone generator for sounds
            try {
                toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
            } catch (e: Exception) {
                toneGenerator = null
            }
            
            wireLandCaptureTakePhotoSequence()
            
            // For twin strip, show 4 photos (they'll be duplicated)
            val displayTotal = if (isTwinStripPhotoBoothLayout()) 4 else totalPhotos
            findViewById<Button>(R.id.takePhotoButton)?.let { takePhotoButton ->
                takePhotoButton.text = "TAKE PHOTO ${currentPhotoIndex}/$displayTotal"
                takePhotoButton.setTextColor(android.graphics.Color.TRANSPARENT)
            }
        } else {
            // Non-sequential mode - use existing code
            setContentView(R.layout.activity_photo_booth)

            rootLayout = findViewById(R.id.rootConstraintLayout)
            prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            lifecycleScope.launch { loadBackgroundAsync() }
            
            // Back button in upper left corner
            val backButton = findViewById<android.widget.ImageButton>(R.id.backButton)
            backButton.setOnClickListener {
                if (isShowingProceedBackground) {
                    // Reset to take photo state
                    isShowingProceedBackground = false
                    applySoloLandingPreviewWidthIfNeeded()
                    currentPhotoIndex = 1
                    lifecycleScope.launch { loadBackgroundAsync() }
                    val takePhotoButton = findViewById<Button>(R.id.takePhotoButton)
                    takePhotoButton?.text = "TAKE PHOTO"
                    takePhotoButton?.setTextColor(android.graphics.Color.TRANSPARENT)
                    takePhotoButton?.alpha = 0f
                    takePhotoButton?.setOnClickListener {
                        takePhotoButton.isEnabled = false
                        startSequentialCapture()
                    }
                    takePhotoButton?.isEnabled = true
                } else {
                    // Go back to chooselayout
                    val intent = Intent(this, PhotoModeSelectionActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                    startActivity(intent)
                    finish()
                }
            }
            
            // Menu button in upper right corner
            val menuButton = findViewById<android.widget.ImageButton>(R.id.menuButton)
            menuButton.setOnClickListener {
                showMainMenuDialog()
            }

        previewView = findViewById(R.id.previewView)

        // Request camera permission
        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.CAMERA), 10
            )
        }

        countdownText = findViewById(R.id.countdownText)

        // Initialize tone generator for sounds
        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
        } catch (e: Exception) {
            toneGenerator = null
        }

        val takePhotoButton = findViewById<Button>(R.id.takePhotoButton)
        takePhotoButton.setOnClickListener {
            takePhotoButton.isEnabled = false
            startCountdownAndTakePhoto(photoMode) {
                takePhotoButton.isEnabled = true
                }
            }
        }
        cameraExecutor = Executors.newSingleThreadExecutor()

        // Batch capture mode setup
        batchRemaining = intent.getIntExtra("batchRemaining", 0)
        batchIntervalMs = intent.getLongExtra("batchIntervalMs", 5000L)
        val existing = intent.getStringArrayListExtra("existingPhotoPaths")
        if (existing != null) batchPaths.addAll(existing)
        if (batchRemaining > 0) {
            // Start first timed capture immediately
            startTimedBatchCapture()
        }
    }

    private fun allPermissionsGranted() =
        ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10 && allPermissionsGranted()) {
            startCamera()
        } else {
            Toast.makeText(this, "Camera permission required", Toast.LENGTH_SHORT).show()
            finish()

        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = androidx.camera.core.Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            imageCapture = ImageCapture.Builder().build()
            
            // Try to use front camera, fallback to back if not available
            val cameraSelector = try {
                CameraSelector.Builder().requireLensFacing(lensFacing).build()
            } catch (e: Exception) {
                CameraSelector.DEFAULT_BACK_CAMERA
            }
            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageCapture
                )
            } catch (exc: Exception) {
                Toast.makeText(this, "Failed to start camera", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun playCountdownSound() {
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 200)
        } catch (e: Exception) {
            // Ignore sound errors
        }
    }
    
    private fun playCaptureSound() {
        val soundEnabled = prefs.getBoolean(KEY_CAPTURE_SOUND_ENABLED, true)
        if (!soundEnabled) return
        
        // Check if custom sound is set
        val customSoundPath = prefs.getString(KEY_CAPTURE_SOUND_PATH, null)
        if (customSoundPath != null && File(customSoundPath).exists()) {
            try {
                // Stop any currently playing sound
                customSoundPlayer?.release()
                customSoundPlayer = MediaPlayer()
                customSoundPlayer?.setDataSource(customSoundPath)
                customSoundPlayer?.prepare()
                customSoundPlayer?.setOnCompletionListener {
                    customSoundPlayer?.release()
                    customSoundPlayer = null
                }
                customSoundPlayer?.start()
            } catch (e: Exception) {
                Log.e("PhotoBooth", "Error playing custom sound", e)
                // Fall back to default tone
                try {
                    toneGenerator?.startTone(ToneGenerator.TONE_CDMA_CONFIRM, 500)
                } catch (e2: Exception) {
                    // Ignore
                }
            }
        } else {
            // Use default tone
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_CONFIRM, 500)
        } catch (e: Exception) {
            // Ignore sound errors
            }
        }
    }
    
    private fun previewCaptureSound() {
        val soundEnabled = prefs.getBoolean(KEY_CAPTURE_SOUND_ENABLED, true)
        if (!soundEnabled) {
            Toast.makeText(this, "Capture sound is disabled", Toast.LENGTH_SHORT).show()
            return
        }
        
        // Check if custom sound is set
        val customSoundPath = prefs.getString(KEY_CAPTURE_SOUND_PATH, null)
        if (customSoundPath != null && File(customSoundPath).exists()) {
            try {
                // Stop any currently playing sound
                customSoundPlayer?.release()
                customSoundPlayer = MediaPlayer()
                customSoundPlayer?.setDataSource(customSoundPath)
                customSoundPlayer?.prepare()
                customSoundPlayer?.setOnCompletionListener {
                    customSoundPlayer?.release()
                    customSoundPlayer = null
                }
                customSoundPlayer?.start()
            } catch (e: Exception) {
                Toast.makeText(this, "Error playing sound: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } else {
            // Preview default tone
            try {
                toneGenerator?.startTone(ToneGenerator.TONE_CDMA_CONFIRM, 500)
            } catch (e: Exception) {
                Toast.makeText(this, "Error playing sound", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startCountdownAndTakePhoto(numPhotos: Int, onFinish: (() -> Unit)? = null) {
        countdownText.visibility = View.VISIBLE
        val countdownDuration = prefs.getInt(KEY_COUNTDOWN_DURATION, DEFAULT_COUNTDOWN_DURATION)
        var countdownValue = countdownDuration
        object : CountDownTimer(countdownDuration * 1000L, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                countdownText.text = countdownValue.toString()
                playCountdownSound() // Play sound for each countdown tick
                countdownValue--
            }
            override fun onFinish() {
                countdownText.visibility = View.GONE
                playCaptureSound() // Play capture sound
                takePhoto(numPhotos, onFinish)
            }
        }.start()
    }
    

    private fun startTimedBatchCapture() {
        // Use interval countdown and capture without UI button presses
        val countdownDuration = prefs.getInt(KEY_COUNTDOWN_DURATION, DEFAULT_COUNTDOWN_DURATION)
        var countdownValue = countdownDuration
        object : CountDownTimer(batchIntervalMs, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                countdownText.visibility = View.VISIBLE
                countdownText.text = countdownValue.toString()
                playCountdownSound() // Play sound for each countdown tick
                countdownValue--
            }
            override fun onFinish() {
                countdownText.visibility = View.GONE
                playCaptureSound() // Play capture sound
                takePhoto(totalPhotosToTake) {
                    // handled in callback
                }
            }
        }.start()
    }

    private fun takePhoto(numPhotos: Int, onFinish: (() -> Unit)? = null) {
        val imageCapture = imageCapture ?: run { onFinish?.invoke(); return }
        val photoFile = File(
            externalCacheDir,
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                .format(System.currentTimeMillis()) + ".jpg"
        )
        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()
        imageCapture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exc: ImageCaptureException) {
                    Toast.makeText(applicationContext, "Photo capture failed", Toast.LENGTH_SHORT).show()
                    onFinish?.invoke()
                }
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val path = photoFile.absolutePath
                    currentPhotoPath = path
                    currentPhotoIndex++
                    
                    // Handle batch mode differently - show preview but continue automatically after continue
            if (batchRemaining > 0) {
                        // Batch mode - show preview but auto-continue after user clicks continue
                        showPhotoPreviewDialogForBatch(path, numPhotos)
                    } else {
                        // Normal mode - show preview dialog for each photo
                        showPhotoPreviewDialog(path, numPhotos)
                    }
                    onFinish?.invoke()
                }
            }
        )
    }

    private fun mirrorBitmap(bitmap: Bitmap): Bitmap {
        val matrix = Matrix()
        matrix.preScale(-1.0f, 1.0f) // Mirror horizontally
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
    
    private fun cropCenterToAspect(src: Bitmap, targetAspect: Float): Bitmap = BitmapUtils.cropCenterToAspect(src, targetAspect)
    
    private fun showPhotoPreviewDialog(photoPath: String, numPhotos: Int) {
        val originalBitmap = BitmapFactory.decodeFile(photoPath) ?: return
        
        // Get aspect ratio based on layout mode
        val targetAspect = when (layoutMode) {
            "single", "4x2" -> 8f / 11f  // 8:11 for solo and twin strip
            "trio" -> 5f / 4f  // 5:4 for trio
            "2x2", "classic4" -> 8f / 11f  // 8:11 taller ratio for classic 4
            else -> 1f / 1f
        }
        
        // Crop to target aspect ratio
        val croppedBitmap = cropCenterToAspect(originalBitmap, targetAspect)
        val mirroredBitmap = mirrorBitmap(croppedBitmap)
        
        // Create dialog layout
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_photo_preview, null)
        val previewImageView = dialogView.findViewById<ImageView>(R.id.previewImageView)
        val retakeButton = dialogView.findViewById<Button>(R.id.retakeButton)
        val continueButton = dialogView.findViewById<Button>(R.id.continueButton)
        
        // Style buttons: transparent background, bold text only
        styleRetakeDialogButtons(retakeButton, continueButton)
        
        // Set image with correct aspect ratio
        previewImageView.setImageBitmap(mirroredBitmap)
        previewImageView.scaleType = ImageView.ScaleType.FIT_CENTER
        previewImageView.adjustViewBounds = true
        
        // Calculate preview size to match aspect ratio
        val displayMetrics = resources.displayMetrics
        val maxWidth = (displayMetrics.widthPixels * 0.7f).toInt()
        val maxHeight = (displayMetrics.heightPixels * 0.6f).toInt()
        
        val previewWidth: Int
        val previewHeight: Int
        if (targetAspect > 1f) {
            // Landscape
            previewWidth = Math.min(maxWidth, (maxHeight * targetAspect).toInt())
            previewHeight = (previewWidth / targetAspect).toInt()
        } else {
            // Portrait or square
            previewHeight = Math.min(maxHeight, (maxWidth / targetAspect).toInt())
            previewWidth = (previewHeight * targetAspect).toInt()
        }
        
        previewImageView.layoutParams = FrameLayout.LayoutParams(previewWidth, previewHeight).apply {
            gravity = android.view.Gravity.CENTER
        }
        
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        
        retakeButton.setOnClickListener {
            dialog.dismiss()
            retakePhoto()
        }
        
        continueButton.setOnClickListener {
            dialog.dismiss()
            continueToNextPhoto(numPhotos)
        }
        
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.argb(220, 0, 0, 0)))
        dialog.show()
    }
    
    private fun retakePhoto() {
        // Remove the last photo from paths if it was added
        if (currentPhotoPath != null) {
            try {
                File(currentPhotoPath!!).delete()
            } catch (e: Exception) {
                Log.e("PhotoBooth", "Error deleting photo file", e)
            }
            currentPhotoPath = null
        }
        
        // Decrement index to retake current photo
        if (currentPhotoIndex > 0) {
            currentPhotoIndex--
        }
        
        // Re-enable button to take photo again
        val takePhotoButton = findViewById<Button>(R.id.takePhotoButton)
        takePhotoButton?.isEnabled = true
    }
    
    private fun continueToNextPhoto(numPhotos: Int) {
        // Add current photo to batch paths
        if (currentPhotoPath != null) {
            batchPaths.add(currentPhotoPath!!)
        }
        
        // Check if we need to take more photos
        if (currentPhotoIndex < numPhotos) {
            // More photos to take - re-enable button
            val takePhotoButton = findViewById<Button>(R.id.takePhotoButton)
            takePhotoButton?.isEnabled = true
            takePhotoButton?.text = "TAKE PHOTO ${currentPhotoIndex + 1}/$numPhotos"
            takePhotoButton?.setTextColor(android.graphics.Color.TRANSPARENT)
        } else {
            // All photos taken - change background to proceed
            setProceedBackground()
            
            // All photos taken - navigate to preview
            // For twin strip (4x2), duplicate the 4 photos to make 8
            val finalPaths = if (isTwinStripPhotoBoothLayout() && batchPaths.size == 4) {
                val duplicated = ArrayList<String>()
                duplicated.addAll(batchPaths)
                duplicated.addAll(batchPaths) // Duplicate to make 8
                duplicated
            } else {
                batchPaths
            }
            
            startActivity(
                previewIntentForCapturedPhotos(
                    finalPaths,
                    if (isTwinStripPhotoBoothLayout()) 8 else batchPaths.size,
                ),
            )
            finish()
        }
    }
    
    private fun previewIntentForCapturedPhotos(photoPaths: ArrayList<String>, numPhotos: Int): Intent {
        val showTemplateChooser = canonSelphyLayoutId > 0 &&
            SelphyCustomTemplateStore.previewSelectableDesigns(this, canonSelphyLayoutId).size > 1
        if (canonSelphyLayoutId > 0 && !showTemplateChooser) {
            SelphyCustomTemplateStore.ensureActiveDesignIsPreviewSelectable(this, canonSelphyLayoutId)
            SelphyCustomTemplateStore.previewSelectableDesigns(this, canonSelphyLayoutId)
                .singleOrNull()
                ?.let { design ->
                    SelphyCustomTemplateStore.setActiveDesign(this, canonSelphyLayoutId, design.id)
                }
        }
        val target = when {
            showTemplateChooser -> SelphyTemplatePreviewActivity::class.java
            canonSelphyLayoutId > 0 -> SelphyFilterPreviewActivity::class.java
            else -> PhotoPreviewActivity::class.java
        }
        return Intent(this, target).apply {
            putStringArrayListExtra("photoPaths", photoPaths)
            putExtra("numPhotos", numPhotos)
            putExtra("layoutMode", layoutMode)
            if (canonSelphyLayoutId > 0) {
                putExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, canonSelphyLayoutId)
            }
        }
    }

    private fun showPhotoPreviewDialogForBatch(photoPath: String, numPhotos: Int) {
        val originalBitmap = BitmapFactory.decodeFile(photoPath) ?: return
        
        // Get aspect ratio based on layout mode
        val targetAspect = when (layoutMode) {
            "single", "4x2" -> 8f / 11f  // 8:11 for solo and twin strip
            "trio" -> 5f / 4f  // 5:4 for trio
            "2x2", "classic4" -> 8f / 11f  // 8:11 taller ratio for classic 4
            else -> 1f / 1f
        }
        
        // Crop to target aspect ratio
        val croppedBitmap = cropCenterToAspect(originalBitmap, targetAspect)
        val mirroredBitmap = mirrorBitmap(croppedBitmap)
        
        // Create dialog layout
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_photo_preview, null)
        val previewImageView = dialogView.findViewById<ImageView>(R.id.previewImageView)
        val retakeButton = dialogView.findViewById<Button>(R.id.retakeButton)
        val continueButton = dialogView.findViewById<Button>(R.id.continueButton)
        
        // Style buttons: transparent background, bold text only
        styleRetakeDialogButtons(retakeButton, continueButton)
        
        // Set image with correct aspect ratio
        previewImageView.setImageBitmap(mirroredBitmap)
        previewImageView.scaleType = ImageView.ScaleType.FIT_CENTER
        previewImageView.adjustViewBounds = true

        // Calculate preview size to match aspect ratio
        val displayMetrics = resources.displayMetrics
        val maxWidth = (displayMetrics.widthPixels * 0.7f).toInt()
        val maxHeight = (displayMetrics.heightPixels * 0.6f).toInt()
        
        val previewWidth: Int
        val previewHeight: Int
        if (targetAspect > 1f) {
            // Landscape
            previewWidth = Math.min(maxWidth, (maxHeight * targetAspect).toInt())
            previewHeight = (previewWidth / targetAspect).toInt()
        } else {
            // Portrait or square
            previewHeight = Math.min(maxHeight, (maxWidth / targetAspect).toInt())
            previewWidth = (previewHeight * targetAspect).toInt()
        }
        
        previewImageView.layoutParams = FrameLayout.LayoutParams(previewWidth, previewHeight).apply {
            gravity = android.view.Gravity.CENTER
        }
        
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        
        retakeButton.setOnClickListener {
            dialog.dismiss()
            retakePhotoForBatch()
        }
        
        continueButton.setOnClickListener {
            dialog.dismiss()
            continueToNextPhotoForBatch(numPhotos)
        }
        
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.argb(220, 0, 0, 0)))
        dialog.show()
    }
    
    private fun retakePhotoForBatch() {
        // Remove the last photo from paths if it was added
        if (currentPhotoPath != null) {
            try {
                File(currentPhotoPath!!).delete()
            } catch (e: Exception) {
                Log.e("PhotoBooth", "Error deleting photo file", e)
            }
            currentPhotoPath = null
        }
        
        // Decrement index to retake current photo
        if (currentPhotoIndex > 0) {
            currentPhotoIndex--
        }
        
        // Retake the photo immediately
        startTimedBatchCapture()
    }
    
    private fun continueToNextPhotoForBatch(numPhotos: Int) {
        // Add current photo to batch paths
        if (currentPhotoPath != null) {
            batchPaths.add(currentPhotoPath!!)
        }
        
                        // Continue batch capture
                        batchRemaining -= 1
                        if (batchRemaining > 0) {
                            // Schedule next timed capture
                            startTimedBatchCapture()
                        } else {
                        // Done capturing: change background to proceed
                            setProceedBackground()
                            
                        // Done capturing: go to preview with all paths
                            startActivity(
                                previewIntentForCapturedPhotos(
                                    batchPaths,
                                    if (this@PhotoBoothActivity.intent.getIntExtra("photoMode", 1) == 4) 4 else this@PhotoBoothActivity.intent.getIntExtra("photoMode", 1),
                                ),
                            )
                            finish() // Close this activity
                        }
    }

    // Sequential mode functions
    private fun initializeSequentialViews(numPhotos: Int) {
        totalPhotos = numPhotos
        currentPhotoIndex = 1
        
        // For twin strip (4x2), use special layout: 1 main capture + 4 right side previews
        if (isTwinStripPhotoBoothLayout()) {
            // Main capture preview (always visible)
            sequentialPreviewViews[0] = findViewById(R.id.previewView1)
            sequentialCountdownTexts[0] = findViewById(R.id.countdownText1)
            // No captured image in main capture box for twin strip
            
            // Right side captured image previews
            for (i in 0 until numPhotos) {
                val viewId = i + 1
                sequentialCapturedImages[i] = findViewById(
                    resources.getIdentifier("capturedImage$viewId", "id", packageName)
                )
            }
            
            // Use main preview view for camera
            previewView = sequentialPreviewViews[0]!!
            } else {
            // For other layouts, use standard sequential views
            for (i in 0 until numPhotos) {
                val viewId = i + 1
                sequentialPreviewViews[i] = findViewById(
                    resources.getIdentifier("previewView$viewId", "id", packageName)
                )
                sequentialCountdownTexts[i] = findViewById(
                    resources.getIdentifier("countdownText$viewId", "id", packageName)
                )
                sequentialCapturedImages[i] = findViewById(
                    resources.getIdentifier("capturedImage$viewId", "id", packageName)
                )
                
                // Hide all previews except the first one
                if (i > 0) {
                    sequentialPreviewViews[i]?.visibility = View.GONE
                }
            }

            // B/D: bind mirrored strip ImageViews (indices totalPhotos..totalPhotos+offset-1); not used for camera/countdown
            if (isCanonSelphyMirrorStripLayout()) {
                val off = canonSelphyMirrorStripDuplicateOffset()
                for (i in numPhotos until numPhotos + off) {
                    val viewId = i + 1
                    sequentialCapturedImages[i] = findViewById(
                        resources.getIdentifier("capturedImage$viewId", "id", packageName)
                    )
                }
            }
            
            // Use first preview view for camera
            previewView = sequentialPreviewViews[0]!!
        }
    }
    
    private fun startSequentialCapture() {
        if (currentPhotoIndex > totalPhotos) return
        
        // Check if there's an uploaded image for this quadrant
        val uploadedImagePath = uploadedImagePaths[currentPhotoIndex - 1]
        if (uploadedImagePath != null && File(uploadedImagePath).exists()) {
            // Use uploaded image instead of capturing
            sequentialPaths.add(uploadedImagePath)
            // Automatically continue without showing preview dialog
            continueToNextPhotoSequential()
            return
        }
        
        // For twin strip (4x2), always use the main capture box countdown (index 0)
        // For other layouts, use the countdown for the current photo box
        val countdownTextView = if (isTwinStripPhotoBoothLayout()) {
            sequentialCountdownTexts[0] // Always use main capture box for twin strip
        } else {
            sequentialCountdownTexts[currentPhotoIndex - 1]
        }
        countdownTextView?.visibility = View.VISIBLE
        
        // For photos after the first one, show "Get ready for X photo" message first
        // Only show for twin (4x2), classic (2x2/classic4), and trio layouts (not solo)
        // Don't show when in retake mode
        val shouldShowReadyMessage = currentPhotoIndex > 1 && totalPhotos > 1 && 
            !isRetakingSpecificPhoto &&
            (layoutMode == "4x2" || layoutMode == "2x2" || layoutMode == "classic4" || layoutMode == "trio" ||
                layoutMode == CanonSelphyLayoutRegistry.BOOTH_SELPHY6 ||
                layoutMode == CanonSelphyLayoutRegistry.BOOTH_SELPHY8 ||
                canonSelphyLayoutId > 0)
        
        if (shouldShowReadyMessage) {
            // Determine the ordinal text (2nd, 3rd, 4th, etc.)
            val ordinalText = when (currentPhotoIndex) {
                2 -> "2nd"
                3 -> "3rd"
                4 -> "4th"
                5 -> "5th"
                6 -> "6th"
                else -> "${currentPhotoIndex}th"
            }
            
            // Cancel any previous ready message runnable
            readyMessageRunnable?.let { countdownTextView?.removeCallbacks(it) }
            
            // Clear any animations and reset state before showing "Get ready" message
            countdownTextView?.clearAnimation()
            countdownTextView?.scaleX = 1f
            countdownTextView?.scaleY = 1f
            countdownTextView?.alpha = 1f
            countdownTextView?.translationX = 0f
            countdownTextView?.translationY = 0f
            
            // Show "Get ready" message with appropriate text size
            countdownTextView?.let { tv ->
                if (usesSelphySlotGridCapture()) {
                    tv.includeFontPadding = false
                    tv.gravity = Gravity.CENTER
                    tv.textAlignment = View.TEXT_ALIGNMENT_CENTER
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                } else {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 48f)
                }
                tv.text = "Get ready for $ordinalText photo"
            }
            
            // After 2 seconds, start the countdown
            readyMessageRunnable = Runnable {
                startCountdownTimer(countdownTextView)
            }
            countdownTextView?.postDelayed(readyMessageRunnable!!, 2000) // 2 second delay before countdown starts
        } else {
            // For first photo, solo layout, or single photo mode, start countdown immediately
            startCountdownTimer(countdownTextView)
        }
    }
    
    private fun startCountdownTimer(countdownTextView: TextView?) {
        if (countdownTextView == null) return
        
        // Cancel any existing countdown timer
        currentCountDownTimer?.cancel()
        
        // Cancel any pending ready message runnable
        readyMessageRunnable?.let { countdownTextView.removeCallbacks(it) }
        readyMessageRunnable = null
        
        // Clear any animations and reset transforms before changing to countdown
        countdownTextView.clearAnimation()
        countdownTextView.scaleX = 1f
        countdownTextView.scaleY = 1f
        countdownTextView.alpha = 1f
        countdownTextView.translationX = 0f
        countdownTextView.translationY = 0f
        
        val countdownDuration = prefs.getInt(KEY_COUNTDOWN_DURATION, DEFAULT_COUNTDOWN_DURATION)
        var countdownValue = countdownDuration
        
        // Set text size for countdown numbers (strip layouts use compact sizes to fit cells)
        countdownTextView.text = "" // Clear text first
        val countdownSp = sequentialCountdownNumberTextSizeSp()
        countdownTextView.textSize = countdownSp
        
        // Use post to ensure layout is complete before showing countdown
        countdownTextView.post {
            currentCountDownTimer = object : android.os.CountDownTimer(countdownDuration * 1000L, 1000) {
                override fun onTick(millisUntilFinished: Long) {
                    countdownTextView.text = countdownValue.toString()
                    playCountdownSound()
                    countdownValue--
                }
                override fun onFinish() {
                    // Properly clean up the TextView
                    countdownTextView.visibility = View.GONE
                    countdownTextView.text = "" // Clear text
                    countdownTextView.textSize = countdownSp
                    countdownTextView.clearAnimation() // Clear any animations
                    currentCountDownTimer = null // Clear reference
                    playCaptureSound()
                    takeSequentialPhoto()
                }
            }
            currentCountDownTimer?.start()
        }
    }
    
    private fun takeSequentialPhoto() {
        val imageCapture = imageCapture ?: return
        val photoFile = File(
            externalCacheDir,
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                .format(System.currentTimeMillis()) + "_${currentPhotoIndex}.jpg"
        )
        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()
        imageCapture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exc: ImageCaptureException) {
                    Toast.makeText(applicationContext, "Photo capture failed", Toast.LENGTH_SHORT).show()
                    setLandCaptureEnabled(true)
                    // Reset retake flag on error so user can try again
                    if (isRetakingSpecificPhoto) {
                        isRetakingSpecificPhoto = false
                    }
                }
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val path = photoFile.absolutePath
                    
                    // Insert at the correct position (currentPhotoIndex - 1) instead of just appending
                    // This ensures that if we're retaking a photo, it goes in the right place
                    val insertIndex = currentPhotoIndex - 1
                    
                    // Ensure sequentialPaths has enough space
                    while (sequentialPaths.size <= insertIndex) {
                        sequentialPaths.add("")
                    }
                    
                    // If there's already a photo at this position (from retake), delete the old file
                    val oldPath = sequentialPaths[insertIndex]
                    if (oldPath.isNotEmpty() && File(oldPath).exists()) {
                        try {
                            File(oldPath).delete()
                        } catch (e: Exception) {
                            Log.e("PhotoBooth", "Error deleting old photo", e)
                        }
                    }
                    
                    // Replace at the correct index
                    sequentialPaths[insertIndex] = path
                    
                    // If we're retaking a specific photo, stop after capturing it
                    // Otherwise, continue to next photo
                    if (isRetakingSpecificPhoto) {
                        // Display the captured photo
                        displayCapturedPhoto(insertIndex, path)
                        
                        // For twin strip, main preview stays visible (don't hide it)
                        // For other layouts, hide preview in current box
                        if (!isTwinStripPhotoBoothLayout()) {
                            sequentialPreviewViews[insertIndex]?.visibility = View.GONE
                        }
                        
                        // Re-enable click listeners for all captured images
                        setupCapturedImageClickListeners()
                        
                        // Update button / tap to continue to preview
                        wireLandCaptureContinueToPreview()
                        
                        // Reset retake flag
                        isRetakingSpecificPhoto = false
            } else {
                        // Normal sequential capture - automatically continue
                        continueToNextPhotoSequential()
                    }
                }
            }
        )
    }
    
    private fun switchPreviewToNextBox() {
        if (currentPhotoIndex > totalPhotos) return
        
        // Hide previous preview
        if (currentPhotoIndex > 1) {
            sequentialPreviewViews[currentPhotoIndex - 2]?.visibility = View.GONE
        }
        
        // Show next preview
        val nextPreview = sequentialPreviewViews[currentPhotoIndex - 1]
        nextPreview?.visibility = View.VISIBLE
        
        // Update camera preview to use new preview view
        previewView = nextPreview!!
        startCamera()
    }
    
    private fun showPhotoPreviewDialogForSequential(photoPath: String) {
        val originalBitmap = BitmapFactory.decodeFile(photoPath) ?: return
        
        // Get aspect ratio based on layout mode
        val targetAspect = when (layoutMode) {
            "single", "4x2" -> 8f / 11f  // 8:11 for solo and twin strip
            "trio" -> 5f / 4f  // 5:4 for trio
            "2x2", "classic4" -> 8f / 11f  // 8:11 taller ratio for classic 4
            else -> 1f / 1f
        }
        
        // Crop to target aspect ratio
        val croppedBitmap = cropCenterToAspect(originalBitmap, targetAspect)
        val mirroredBitmap = mirrorBitmap(croppedBitmap)
        
        // Create dialog layout
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_photo_preview, null)
        val previewImageView = dialogView.findViewById<ImageView>(R.id.previewImageView)
        val retakeButton = dialogView.findViewById<Button>(R.id.retakeButton)
        val continueButton = dialogView.findViewById<Button>(R.id.continueButton)
        
        // Style buttons: transparent background, bold text only
        styleRetakeDialogButtons(retakeButton, continueButton)
        
        // Set image with correct aspect ratio
        previewImageView.setImageBitmap(mirroredBitmap)
        previewImageView.scaleType = ImageView.ScaleType.FIT_CENTER
        previewImageView.adjustViewBounds = true
        
        // Calculate preview size to match aspect ratio
        val displayMetrics = resources.displayMetrics
        val maxWidth = (displayMetrics.widthPixels * 0.7f).toInt()
        val maxHeight = (displayMetrics.heightPixels * 0.6f).toInt()
        
        val previewWidth: Int
        val previewHeight: Int
        if (targetAspect > 1f) {
            // Landscape
            previewWidth = Math.min(maxWidth, (maxHeight * targetAspect).toInt())
            previewHeight = (previewWidth / targetAspect).toInt()
            } else {
            // Portrait or square
            previewHeight = Math.min(maxHeight, (maxWidth / targetAspect).toInt())
            previewWidth = (previewHeight * targetAspect).toInt()
        }
        
        previewImageView.layoutParams = FrameLayout.LayoutParams(previewWidth, previewHeight).apply {
            gravity = android.view.Gravity.CENTER
        }
        
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        
        retakeButton.setOnClickListener {
            dialog.dismiss()
            retakePhotoSequential()
        }
        
        continueButton.setOnClickListener {
            dialog.dismiss()
            continueToNextPhotoSequential()
        }
        
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.argb(220, 0, 0, 0)))
        dialog.show()
    }
    
    private fun retakePhotoSequential() {
        // Remove the last photo from paths
        if (sequentialPaths.isNotEmpty()) {
            val removedPath = sequentialPaths.removeAt(sequentialPaths.size - 1)
            
            // Check if it was an uploaded image (not in cache dir)
            val wasUploadedImage = uploadedImagePaths[currentPhotoIndex - 1] == removedPath
            
            if (!wasUploadedImage) {
                // Delete the file only if it was a captured photo
                try {
                    File(removedPath).delete()
                } catch (e: Exception) {
                    Log.e("PhotoBooth", "Error deleting photo file", e)
                }
            }
        }
        
        // Don't increment currentPhotoIndex, stay on the same photo
        // Show preview again for current box
        // For twin strip, main preview is always visible, just hide captured image
        // For other layouts, show preview and hide captured image
        if (!isTwinStripPhotoBoothLayout()) {
            sequentialPreviewViews[currentPhotoIndex - 1]?.visibility = View.VISIBLE
        }
        sequentialCapturedImages[currentPhotoIndex - 1]?.visibility = View.GONE
        if (isCanonSelphyMirrorStripLayout()) {
            val dup = currentPhotoIndex - 1 + canonSelphyMirrorStripDuplicateOffset()
            sequentialCapturedImages[dup]?.visibility = View.GONE
        }

        // Restart camera - for twin strip, use main preview (previewView1)
        // For other layouts, use the preview for current box
        if (isTwinStripPhotoBoothLayout()) {
            previewView = sequentialPreviewViews[0]!! // Always use main preview for twin strip
        } else {
            previewView = sequentialPreviewViews[currentPhotoIndex - 1]!!
        }
        startCamera()
        
        setLandCaptureEnabled(true)
    }
    
    private fun displayCapturedPhoto(photoIndex: Int, photoPath: String) {
        val capturedImageView = sequentialCapturedImages[photoIndex]
        
        if (capturedImageView != null && File(photoPath).exists()) {
            val originalBitmap = BitmapFactory.decodeFile(photoPath)
            
            // For twin strip (4x2), crop to 8:11 aspect ratio before mirroring (same as solo)
            val processedBitmap = if (isTwinStripPhotoBoothLayout()) {
                val croppedBitmap = cropCenterToAspect(originalBitmap!!, 8f / 11f) // 8:11 aspect ratio
                mirrorBitmap(croppedBitmap)
            } else {
                mirrorBitmap(originalBitmap!!)
            }
            
            capturedImageView.setImageBitmap(processedBitmap)
            capturedImageView.visibility = View.VISIBLE

            if (isCanonSelphyMirrorStripLayout()) {
                val dupIdx = photoIndex + canonSelphyMirrorStripDuplicateOffset()
                sequentialCapturedImages.getOrNull(dupIdx)?.let { dup ->
                    dup.setImageBitmap(processedBitmap)
                    dup.visibility = View.VISIBLE
                }
            }
            
            // For twin strip (4x2), captured images are displayed in right side boxes
            // No additional right side display needed
        }
    }
    
    private fun continueToNextPhotoSequential() {
        // Display captured image in the current box (mirrored)
        // Check if image is already displayed (uploaded image case)
        val capturedImageView = sequentialCapturedImages[currentPhotoIndex - 1]
        val isAlreadyDisplayed = capturedImageView?.visibility == View.VISIBLE
        
        if (!isAlreadyDisplayed) {
            // Get the photo path for the current index (currentPhotoIndex - 1 because we haven't incremented yet)
            val photoIndex = currentPhotoIndex - 1
            val photoPath = if (photoIndex < sequentialPaths.size) {
                sequentialPaths[photoIndex]
            } else {
                sequentialPaths.lastOrNull()
            }
            
            if (photoPath != null && File(photoPath).exists()) {
                displayCapturedPhoto(photoIndex, photoPath)
            }
        }
        
        // For twin strip (4x2), main preview stays visible (don't hide it)
        // For other layouts, hide preview in current box
        if (!isTwinStripPhotoBoothLayout()) {
            sequentialPreviewViews[currentPhotoIndex - 1]?.visibility = View.GONE
        }
        
        // Move to next photo
        currentPhotoIndex++
        
        if (currentPhotoIndex <= totalPhotos) {
            // For twin strip, main preview stays the same (no switching needed)
            // For other layouts, switch camera preview to next box
            if (!isTwinStripPhotoBoothLayout()) {
                switchPreviewToNextBox()
            }
            
            // For trio, twin strip, and classic 4, automatically continue capturing
            // Solo (single) still requires button click
            if (layoutMode != "single") {
                // Small delay to ensure camera preview is ready, then auto-continue
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    startSequentialCapture()
                }, 500) // 500ms delay
            } else {
                // Solo mode - re-enable button for next photo
                wireLandCaptureTakePhotoSequence()
                val displayTotal = if (isTwinStripPhotoBoothLayout()) 4 else totalPhotos
                findViewById<Button>(R.id.takePhotoButton)?.let { takePhotoButton ->
                    takePhotoButton.text = "TAKE PHOTO ${currentPhotoIndex}/$displayTotal"
                    takePhotoButton.setTextColor(android.graphics.Color.TRANSPARENT)
                }
            }
        } else {
            // All photos taken - change background to proceed
            setProceedBackground()
            
            // All photos taken - make captured images clickable and update button
            setupCapturedImageClickListeners()
            wireLandCaptureContinueToPreview()
        }
    }
    
    private fun setupCapturedImageClickListeners() {
        // Make all captured images clickable for preview/retake
        for (i in 0 until totalPhotos) {
            val capturedImageView = sequentialCapturedImages[i]
            capturedImageView?.setOnClickListener {
                showImagePreviewDialogForRetake(i)
            }
        }
        if (isCanonSelphyMirrorStripLayout()) {
            val off = canonSelphyMirrorStripDuplicateOffset()
            for (i in totalPhotos until totalPhotos + off) {
                val sourceIndex = i - off
                sequentialCapturedImages[i]?.setOnClickListener {
                    showImagePreviewDialogForRetake(sourceIndex)
                }
            }
        }
    }
    
    private fun showImagePreviewDialogForRetake(imageIndex: Int) {
        if (imageIndex >= sequentialPaths.size) return
        
        val photoPath = sequentialPaths[imageIndex]
        val originalBitmap = BitmapFactory.decodeFile(photoPath) ?: return
        
        // Get aspect ratio based on layout mode
        val targetAspect = when (layoutMode) {
            "single", "4x2" -> 8f / 11f  // 8:11 for solo and twin strip
            "trio" -> 5f / 4f  // 5:4 for trio
            "2x2", "classic4" -> 8f / 11f  // 8:11 taller ratio for classic 4
            else -> 1f / 1f
        }
        
        // Crop to target aspect ratio
        val croppedBitmap = cropCenterToAspect(originalBitmap, targetAspect)
        val mirroredBitmap = mirrorBitmap(croppedBitmap)
        
        // Create dialog layout
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_photo_preview, null)
        val previewImageView = dialogView.findViewById<ImageView>(R.id.previewImageView)
        val retakeButton = dialogView.findViewById<Button>(R.id.retakeButton)
        val continueButton = dialogView.findViewById<Button>(R.id.continueButton)
        
        // Style buttons: transparent background, bold text only
        styleRetakeDialogButtons(retakeButton, continueButton)
        
        // Set image with correct aspect ratio
        previewImageView.setImageBitmap(mirroredBitmap)
        previewImageView.scaleType = ImageView.ScaleType.FIT_CENTER
        previewImageView.adjustViewBounds = true
        
        // Calculate preview size to match aspect ratio
        val displayMetrics = resources.displayMetrics
        val maxWidth = (displayMetrics.widthPixels * 0.7f).toInt()
        val maxHeight = (displayMetrics.heightPixels * 0.6f).toInt()
        
        val previewWidth: Int
        val previewHeight: Int
        if (targetAspect > 1f) {
            // Landscape
            previewWidth = Math.min(maxWidth, (maxHeight * targetAspect).toInt())
            previewHeight = (previewWidth / targetAspect).toInt()
        } else {
            // Portrait or square
            previewHeight = Math.min(maxHeight, (maxWidth / targetAspect).toInt())
            previewWidth = (previewHeight * targetAspect).toInt()
        }
        
        previewImageView.layoutParams = FrameLayout.LayoutParams(previewWidth, previewHeight).apply {
            gravity = android.view.Gravity.CENTER
        }
        
        continueButton.text = "OK"
        
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(true)
            .create()
        
        retakeButton.setOnClickListener {
            dialog.dismiss()
            retakeSpecificPhoto(imageIndex)
        }
        
        continueButton.setOnClickListener {
            dialog.dismiss()
        }
        
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.argb(220, 0, 0, 0)))
        dialog.show()
    }
    
    private fun retakeSpecificPhoto(imageIndex: Int) {
        // Set retake flag so we know to stop after capturing this photo
        isRetakingSpecificPhoto = true
        
        // Reset to this photo index
        currentPhotoIndex = imageIndex + 1
        
        // Hide the captured image for this specific photo only
        sequentialCapturedImages[imageIndex]?.visibility = View.GONE
        if (isCanonSelphyMirrorStripLayout() && imageIndex < canonSelphyMirrorStripDuplicateOffset()) {
            sequentialCapturedImages[imageIndex + canonSelphyMirrorStripDuplicateOffset()]?.visibility = View.GONE
        }

        // For twin strip, also hide right side for this specific photo only
        if (isTwinStripPhotoBoothLayout()) {
            val rightImageView = findViewById<ImageView>(
                resources.getIdentifier("rightCapturedImage${imageIndex + 1}", "id", packageName)
            )
            rightImageView?.visibility = View.GONE
        }
        
        // Show preview again for this box only
        sequentialPreviewViews[imageIndex]?.visibility = View.VISIBLE
        
        // Hide previews for photos after this one (they'll be re-captured if needed)
        // But keep their captured images visible if they exist
        for (i in imageIndex + 1 until totalPhotos) {
            sequentialPreviewViews[i]?.visibility = View.GONE
        }
        
        // Restart camera - for twin strip, use main preview (previewView1)
        // For other layouts, use the preview for this box
        if (isTwinStripPhotoBoothLayout()) {
            previewView = sequentialPreviewViews[0]!! // Always use main preview for twin strip
        } else {
            previewView = sequentialPreviewViews[imageIndex]!!
        }
        startCamera()
        
        // Update button text and automatically start countdown
        val takePhotoButton = findViewById<Button>(R.id.takePhotoButton)
        val displayTotal = if (isTwinStripPhotoBoothLayout()) 4 else totalPhotos
        takePhotoButton?.text = "TAKE PHOTO ${currentPhotoIndex}/$displayTotal"
        takePhotoButton?.setTextColor(android.graphics.Color.TRANSPARENT)
        wireLandCaptureTakePhotoSequence()
        
        // Automatically start the countdown for retake (no need to click button again)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            startSequentialCapture()
        }, 300) // Small delay to ensure camera is ready
        
        // Remove click listeners from captured images temporarily
        // They will be re-added after the retake is complete
        for (i in 0 until totalPhotos) {
            sequentialCapturedImages[i]?.setOnClickListener(null)
        }
        if (isCanonSelphyMirrorStripLayout()) {
            val off = canonSelphyMirrorStripDuplicateOffset()
            for (i in totalPhotos until totalPhotos + off) {
                sequentialCapturedImages[i]?.setOnClickListener(null)
            }
        }
        
        // DON'T remove the photo from sequentialPaths - we'll replace it when capturing
        // This way, photos after the retaken one keep their correct indices and remain displayed
        // Just delete the old file if it exists
        if (imageIndex < sequentialPaths.size) {
            val oldPath = sequentialPaths[imageIndex]
            try {
                File(oldPath).delete()
            } catch (e: Exception) {
                Log.e("PhotoBooth", "Error deleting old photo file", e)
            }
            // Set to empty string as placeholder - will be replaced when capturing
            sequentialPaths[imageIndex] = ""
        }
        
        // Remove from uploaded images map for this specific photo
        uploadedImagePaths.remove(imageIndex)
        
        // Keep all photos after the retaken one displayed - they should NOT be affected
        // Their captured images should remain visible and unchanged
    }
    
    private fun navigateToPreview() {
        // Build ordered list ensuring each position has the correct photo
        // Use sequentialPaths directly, ensuring it has photos in correct order
        // sequentialPaths[i] should correspond to photo at position i (photo 1 = index 0, photo 2 = index 1, etc.)
        val orderedPaths = ArrayList<String>()
        
        // First, ensure sequentialPaths has the correct structure
        // Pad sequentialPaths to have exactly totalPhotos entries if needed
        while (sequentialPaths.size < totalPhotos) {
            val index = sequentialPaths.size
            // Check if there's an uploaded image for this position
            val uploadedPath = uploadedImagePaths[index]
            if (uploadedPath != null && File(uploadedPath).exists()) {
                sequentialPaths.add(uploadedPath)
            } else {
                // No uploaded image, add empty string as placeholder
                sequentialPaths.add("")
            }
        }
        
        // Build final ordered list - use sequentialPaths in order
        // Each index in sequentialPaths corresponds to photo position
        for (i in 0 until totalPhotos) {
            if (i < sequentialPaths.size) {
                val path = sequentialPaths[i]
                if (path.isNotEmpty() && File(path).exists()) {
                    orderedPaths.add(path)
                } else {
                    // Check uploaded images as fallback
                    val uploadedPath = uploadedImagePaths[i]
                    if (uploadedPath != null && File(uploadedPath).exists()) {
                        orderedPaths.add(uploadedPath)
                    }
                }
            } else {
                // Check uploaded images
                val uploadedPath = uploadedImagePaths[i]
                if (uploadedPath != null && File(uploadedPath).exists()) {
                    orderedPaths.add(uploadedPath)
                }
            }
        }
        
        // Ensure we have exactly totalPhotos valid paths
        // If we have fewer, use the last valid path to fill remaining slots
        if (orderedPaths.size < totalPhotos && orderedPaths.isNotEmpty()) {
            val lastPath = orderedPaths.last()
            while (orderedPaths.size < totalPhotos) {
                orderedPaths.add(lastPath)
            }
        }
        
        // Trim to exact size needed
        val finalOrderedPaths = orderedPaths.take(totalPhotos).filter { it.isNotEmpty() && File(it).exists() }
        
        // For twin strip (4x2), duplicate the 4 photos to make 8
        val finalPaths: ArrayList<String> = if (isTwinStripPhotoBoothLayout() && finalOrderedPaths.size == 4) {
            val duplicated = ArrayList<String>()
            duplicated.addAll(finalOrderedPaths)
            duplicated.addAll(finalOrderedPaths) // Duplicate to make 8
            duplicated
        } else {
            ArrayList(finalOrderedPaths)
        }
        
        // Change background to proceed before navigating
        setProceedBackground()
        
        startActivity(
            previewIntentForCapturedPhotos(
                finalPaths,
                if (isTwinStripPhotoBoothLayout()) 8 else totalPhotos,
            ),
        )
        finish()
    }
    
    private fun setTrioBoxDimensions() {
        // Calculate dimensions matching preview, but only for the photo cells (excluding logo/footer)
        val gridContainer = findViewById<androidx.constraintlayout.widget.ConstraintLayout>(R.id.gridContainer)
        gridContainer?.post {
            val targetDpi = 203
            val mmToPxLocal = { mm: Float, dpi: Int -> (mm * dpi / 25.4f).toInt() }
            val displayMetrics = resources.displayMetrics
            val density = displayMetrics.density
            
            // Replicate createPreviewComposition() calculation exactly
            val isTabletLandscape = displayMetrics.widthPixels >= 1200 && displayMetrics.widthPixels > displayMetrics.heightPixels
            val previewScale = if (isTabletLandscape) {
                val availableWidth = displayMetrics.widthPixels * 0.35f
                val baseWidth = 576f + mmToPxLocal(10f, targetDpi)
                (availableWidth / baseWidth).coerceIn(0.6f, 1.2f)
            } else {
                1.0f
            }
            val frameWidth = ((576 + mmToPxLocal(10f, targetDpi)) * previewScale).toInt()
            val contentHeightPx = mmToPxLocal(170f, targetDpi)
            val marginBottomPx = (20f * density).toInt()
            val baseLogoHeight = mmToPxLocal(8.2f, targetDpi)
            val logoTop = mmToPxLocal(4f, targetDpi)
            val logoBottom = logoTop + baseLogoHeight
            val textTop = contentHeightPx - (marginBottomPx + mmToPxLocal(5f, targetDpi)) + mmToPxLocal(5f, targetDpi)
            val availableHeight = textTop - logoBottom - (contentHeightPx * 0.01).toInt()
            val gutter = mmToPxLocal(2f, targetDpi)
            val cellWidth = (frameWidth * 0.94f).toInt()
            val cellHeight = ((availableHeight - gutter * 2) / 3).toInt()
            
            // Calculate where photos start and end in the bitmap
            val startY = logoBottom + mmToPxLocal(0.5f, targetDpi) // Where first photo starts
            val imageGridBottom = startY + cellHeight * 3 + gutter * 2 // Where last photo ends
            val photosTotalHeight = imageGridBottom - startY // Total height of all 3 photos + 2 gutters
            
            // Preview ImageView: 468dp x 616dp with centerInside
            val previewViewWidthPx = (468f * density).toInt()
            val previewViewHeightPx = (616f * density).toInt()
            val frameHeight = contentHeightPx + mmToPxLocal(10f, targetDpi)
            
            // Calculate scale factor for centerInside
            val bitmapAspect = frameWidth.toFloat() / frameHeight.toFloat()
            val viewAspect = previewViewWidthPx.toFloat() / previewViewHeightPx.toFloat()
            val scaleFactor = if (bitmapAspect > viewAspect) {
                previewViewHeightPx.toFloat() / frameHeight.toFloat()
            } else {
                previewViewWidthPx.toFloat() / frameWidth.toFloat()
            }
            
            // Calculate displayed dimensions - scale each component directly
            val displayedCellWidth = (cellWidth * scaleFactor).toInt()
            val displayedCellHeight = (cellHeight * scaleFactor).toInt()
            val displayedGutter = (gutter * scaleFactor).toInt()
            
            // Make boxes 70% of calculated size (maintain aspect ratio)
            val sizeScale = 0.70f // Make boxes 70% of calculated size
            val finalCellWidth = (displayedCellWidth * sizeScale).toInt()
            val finalCellHeight = (displayedCellHeight * sizeScale).toInt()
            
            // Reduce spacing between boxes (smaller gaps)
            val minSpacing = (8f * density).toInt() // Reduced from 16dp to 8dp
            val spacingBetweenBoxes = maxOf(displayedGutter, minSpacing)
            
            // Apply to photo boxes
            val photoBox1 = findViewById<android.widget.FrameLayout>(R.id.photoBox1)
            val photoBox2 = findViewById<android.widget.FrameLayout>(R.id.photoBox2)
            val photoBox3 = findViewById<android.widget.FrameLayout>(R.id.photoBox3)
            
            if (photoBox1 != null && photoBox2 != null && photoBox3 != null) {
                val containerWidth = gridContainer.width
                val leftMargin = (containerWidth - finalCellWidth) / 2
                
                val params1 = photoBox1.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
                val params2 = photoBox2.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
                val params3 = photoBox3.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
                
                params1.width = finalCellWidth
                params1.height = finalCellHeight
                params2.width = finalCellWidth
                params2.height = finalCellHeight
                params3.width = finalCellWidth
                params3.height = finalCellHeight
                
                // Reduced spacing between boxes: 8dp top/bottom margins (reduced from 16dp)
                val evenSpacing = (8f * density).toInt()
                params1.setMargins(leftMargin, 0, leftMargin, evenSpacing)
                params2.setMargins(leftMargin, evenSpacing, leftMargin, evenSpacing)
                params3.setMargins(leftMargin, evenSpacing, leftMargin, 0)
                
                photoBox1.layoutParams = params1
                photoBox2.layoutParams = params2
                photoBox3.layoutParams = params3
            }
        }
    }
    
    private fun setTwinStripBoxDimensions() {
        // Calculate dimensions matching preview for twin strip (4x2)
        val imagesContainer = findViewById<androidx.constraintlayout.widget.ConstraintLayout>(R.id.imagesContainer)
        imagesContainer?.post {
            val gridContainer = findViewById<androidx.constraintlayout.widget.ConstraintLayout>(R.id.gridContainer)
            val targetDpi = 203
            val mmToPxLocal = { mm: Float, dpi: Int -> (mm * dpi / 25.4f).toInt() }
            val displayMetrics = resources.displayMetrics
            val density = displayMetrics.density
            
            // Replicate createPreviewComposition() calculation for 4x2
            val isTabletLandscape = displayMetrics.widthPixels >= 1200 && displayMetrics.widthPixels > displayMetrics.heightPixels
            val previewScale = if (isTabletLandscape) {
                val availableWidth = displayMetrics.widthPixels * 0.35f
                val baseWidth = 576f + mmToPxLocal(10f, targetDpi)
                (availableWidth / baseWidth).coerceIn(0.6f, 1.2f)
            } else {
                1.0f
            }
            val frameWidth = ((576 + mmToPxLocal(10f, targetDpi)) * previewScale).toInt()
            val contentHeightPx = mmToPxLocal(170f, targetDpi)
            val marginBottomPx = (20f * density).toInt()
            val baseLogoHeight = mmToPxLocal(8.2f, targetDpi)
            val logoTop = mmToPxLocal(4f, targetDpi)
            val logoBottom = logoTop + baseLogoHeight
            val textTop = contentHeightPx - (marginBottomPx + mmToPxLocal(5f, targetDpi)) + mmToPxLocal(5f, targetDpi)
            val availableHeight = textTop - logoBottom - (contentHeightPx * 0.01).toInt()
            val gutter = mmToPxLocal(2f, targetDpi)
            
            // For twin strip, calculate square (1:1) boxes
            // Use the smaller dimension to ensure all boxes fit and are square
            val leftMargin = (frameWidth * 0.01f).toInt() + mmToPxLocal(5f, targetDpi)
            val rightMargin = (frameWidth * 0.01f).toInt() + mmToPxLocal(5f, targetDpi)
            val availableWidth = frameWidth - leftMargin - rightMargin
            val availableHeightForBoxes = availableHeight - (gutter * 3) // 3 gutters between 4 boxes
            
            // Calculate base size: use the smaller of width or height per box (keep 1:1 aspect)
            val maxWidthPerBox = availableWidth.toFloat()
            val maxHeightPerBox = (availableHeightForBoxes / 4f)
            val squareSize = Math.min(maxWidthPerBox, maxHeightPerBox).toInt()
            // Make boxes a bit smaller (85% of available) so there's room for even margins
            val cellWidth = (squareSize * 0.85f).toInt()
            val cellHeight = cellWidth
            
            // Preview ImageView: 468dp x 616dp with centerInside
            val previewViewWidthPx = (468f * density).toInt()
            val previewViewHeightPx = (616f * density).toInt()
            val frameHeight = contentHeightPx + mmToPxLocal(10f, targetDpi)
            
            // Calculate scale factor for centerInside
            val bitmapAspect = frameWidth.toFloat() / frameHeight.toFloat()
            val viewAspect = previewViewWidthPx.toFloat() / previewViewHeightPx.toFloat()
            val scaleFactor = if (bitmapAspect > viewAspect) {
                previewViewHeightPx.toFloat() / frameHeight.toFloat()
            } else {
                previewViewWidthPx.toFloat() / frameWidth.toFloat()
            }
            
            // Calculate displayed dimensions
            val displayedCellWidth = (cellWidth * scaleFactor).toInt()
            val displayedCellHeight = (cellHeight * scaleFactor).toInt()
            val displayedGutter = (gutter * scaleFactor).toInt()
            
            // Scale down the boxes to make them smaller (maintain aspect ratio)
            val sizeScale = 0.85f // Make boxes 85% of calculated size
            val finalCellWidth = (displayedCellWidth * sizeScale).toInt()
            val finalCellHeight = (displayedCellHeight * sizeScale).toInt()
            
            // Use consistent 4dp spacing for even gaps
            val evenSpacing = (4f * density).toInt()
            
            // For new twin strip layout: photoBox1-4 are horizontally arranged below capture area
            // Container uses 90% screen width, boxes maintain 1:1 aspect ratio, no gaps
            // Boxes are sized via XML constraints (1:1 ratio, equal width distribution)
            // No need to set explicit dimensions - XML constraints handle it
        }
    }

    override fun onDestroy() {
        // Clean up countdown timers and runnables
        currentCountDownTimer?.cancel()
        currentCountDownTimer = null
        readyMessageRunnable?.let { 
            sequentialCountdownTexts.forEach { it?.removeCallbacks(readyMessageRunnable!!) }
        }
        readyMessageRunnable = null
        
        super.onDestroy()
        cameraExecutor.shutdown()
        toneGenerator?.release()
        customSoundPlayer?.release()
        customSoundPlayer = null
    }
    
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        
        if (requestCode == 1003 && resultCode == RESULT_OK && data != null) {
            val selectedImageUri: Uri? = data.data
            if (selectedImageUri != null) {
                try {
                    val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, selectedImageUri)
                    val savedPath = saveImageToInternalStorage(bitmap)
                    if (savedPath != null) {
                        setBackground(savedPath)
                    } else {
                        Toast.makeText(this, "Error saving image", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        } else if (requestCode == REQUEST_CODE_PROCEED_BG_PICKER && resultCode == RESULT_OK && data != null) {
            val selectedImageUri: Uri? = data.data
            if (selectedImageUri != null) {
                try {
                    val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, selectedImageUri)
                    val savedPath = saveImageToInternalStorage(bitmap)
                    if (savedPath != null) {
                        setProceedBackground(savedPath)
                    } else {
                        Toast.makeText(this, "Error saving image", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        } else if (requestCode == 1004 && resultCode == RESULT_OK && data != null && currentUploadQuadrant >= 0 && currentUploadLayoutKey.isNotEmpty()) {
            val selectedImageUri: Uri? = data.data
            if (selectedImageUri != null) {
                try {
                    val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, selectedImageUri)
                    val savedPath = saveUploadedImage(bitmap, currentUploadQuadrant, currentUploadLayoutKey)
                    if (savedPath != null) {
                        // Only display if it's the current layout
                        if (layoutMode == currentUploadLayoutKey) {
                            displayUploadedImage(currentUploadQuadrant, savedPath)
                        }
                        Toast.makeText(this, "Image uploaded for ${currentUploadLayoutKey} quadrant ${currentUploadQuadrant + 1}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Error saving image", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
            currentUploadQuadrant = -1
            currentUploadLayoutKey = ""
        } else if (requestCode == REQUEST_CODE_SOUND_PICKER && resultCode == RESULT_OK && data != null) {
            val selectedSoundUri: Uri? = data.data
            if (selectedSoundUri != null) {
                try {
                    val savedPath = saveCustomSound(selectedSoundUri)
                    if (savedPath != null) {
                        Toast.makeText(this, "Custom sound uploaded successfully", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Error saving sound file", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Error loading sound: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    private fun getDefaultBackgroundResource(): Int {
        // Use different backgrounds based on layout mode - each layout has its own standalone background
        val resourceName = when (layoutMode) {
            "single" -> "bg_takephoto_solo"
            "2x2", "classic4", CanonSelphyLayoutRegistry.BOOTH_SELPHY6, CanonSelphyLayoutRegistry.BOOTH_SELPHY8 -> "bg_takephoto_classic"
            "4x2" -> "bg_takephoto_twin"
            "trio" -> "bg_takephoto_trio"
            else -> "bg_takephoto"
        }
        
        // Try to get the resource, fall back to bg_takephoto if not found
        val resourceId = resources.getIdentifier(resourceName, "drawable", packageName)
        return if (resourceId != 0) resourceId else R.drawable.bg_takephoto
    }
    
    private fun getDefaultProceedBackgroundResource(): Int {
        // Use different proceed backgrounds based on layout mode - each layout has its own standalone background
        val resourceName = when (layoutMode) {
            "single" -> "bg_proceed_solo"
            "2x2", "classic4", CanonSelphyLayoutRegistry.BOOTH_SELPHY6, CanonSelphyLayoutRegistry.BOOTH_SELPHY8 -> "bg_proceed_classic"
            "4x2" -> "bg_proceed_twin"
            "trio" -> "bg_proceed_trio"
            else -> "bg_proceed"
        }
        
        // Try to get the resource, fall back to bg_proceed if not found
        val resourceId = resources.getIdentifier(resourceName, "drawable", packageName)
        return if (resourceId != 0) resourceId else R.drawable.bg_proceed
    }
    
    private fun styleRetakeDialogButtons(retakeButton: Button, continueButton: Button) {
        // Make button backgrounds transparent (0 alpha), only text visible and bold
        retakeButton.background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        retakeButton.setTextColor(android.graphics.Color.BLACK)
        retakeButton.setTypeface(null, android.graphics.Typeface.BOLD)
        
        continueButton.background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        continueButton.setTextColor(android.graphics.Color.BLACK)
        continueButton.setTypeface(null, android.graphics.Typeface.BOLD)
    }
    
    private fun getBackgroundKey(): String {
        // Get the appropriate preference key based on layout mode - each layout has its own standalone key
        return when (layoutMode) {
            "single" -> KEY_TAKEPHOTO_BG_SOLO
            "2x2", "classic4", CanonSelphyLayoutRegistry.BOOTH_SELPHY6, CanonSelphyLayoutRegistry.BOOTH_SELPHY8 -> KEY_TAKEPHOTO_BG_CLASSIC
            "4x2" -> KEY_TAKEPHOTO_BG_TWIN
            "trio" -> KEY_TAKEPHOTO_BG_TRIO
            else -> KEY_TAKEPHOTO_BG // Legacy key
        }
    }
    
    private fun getProceedBackgroundKey(): String {
        // Get the appropriate preference key based on layout mode - each layout has its own standalone key
        return when (layoutMode) {
            "single" -> KEY_PROCEED_BG_SOLO
            "2x2", "classic4", CanonSelphyLayoutRegistry.BOOTH_SELPHY6, CanonSelphyLayoutRegistry.BOOTH_SELPHY8 -> KEY_PROCEED_BG_CLASSIC
            "4x2" -> KEY_PROCEED_BG_TWIN
            "trio" -> KEY_PROCEED_BG_TRIO
            else -> KEY_PROCEED_BG // Legacy key
        }
    }
    
    private suspend fun loadBackgroundAsync() {
        val bgKey = getBackgroundKey()
        var bgPath = prefs.getString(bgKey, null)
        if (bgPath == null) {
            val oldCombinedKey = when (layoutMode) {
                "single", "2x2", "classic4",
                CanonSelphyLayoutRegistry.BOOTH_SELPHY6, CanonSelphyLayoutRegistry.BOOTH_SELPHY8 ->
                    "takephoto_bg_solo_classic_path"
                "4x2", "trio" -> "takephoto_bg_twin_trio_path"
                else -> null
            }
            if (oldCombinedKey != null) {
                bgPath = prefs.getString(oldCombinedKey, null)
                if (bgPath != null && File(bgPath).exists()) {
                    prefs.edit().putString(bgKey, bgPath).remove(oldCombinedKey).apply()
                }
            }
        }
        if (bgPath == null) {
            bgPath = prefs.getString(KEY_TAKEPHOTO_BG, null)
            if (bgPath != null && File(bgPath).exists()) {
                prefs.edit().putString(bgKey, bgPath).remove(KEY_TAKEPHOTO_BG).apply()
            }
        }
        val resolvedPath = EditedDefaultBackgrounds.resolvePath(
            this@PhotoBoothActivity, bgPath, EditedDefaultBackgrounds.takePhotoPageId(layoutMode)
        )
        val bitmap = withContext(Dispatchers.IO) {
            if (resolvedPath != null) {
                try { BitmapFactory.decodeFile(resolvedPath) } catch (e: Exception) { null }
            } else null
        }
        withContext(Dispatchers.Main) {
            if (bitmap != null) {
                rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            } else {
                rootLayout.setBackgroundResource(getDefaultBackgroundResource())
            }
        }
    }
    
    private fun loadBackground() {
        lifecycleScope.launch { loadBackgroundAsync() }
    }
    
    private fun setProceedBackground() {
        isShowingProceedBackground = true
        lifecycleScope.launch { setProceedBackgroundAsync() }
    }

    private fun applySoloProceedPreviewWidthIfNeeded() {
        if (layoutMode != "single") return
        val photoBox1 = findViewById<android.widget.FrameLayout>(R.id.photoBox1) ?: return
        val params = photoBox1.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return
        params.matchConstraintPercentWidth = 0.82f
        photoBox1.layoutParams = params
    }

    private fun applySoloLandingPreviewWidthIfNeeded() {
        if (layoutMode != "single") return
        val photoBox1 = findViewById<android.widget.FrameLayout>(R.id.photoBox1) ?: return
        val params = photoBox1.layoutParams as? androidx.constraintlayout.widget.ConstraintLayout.LayoutParams ?: return
        params.matchConstraintPercentWidth = 0.70f
        photoBox1.layoutParams = params
    }
    
    private suspend fun setProceedBackgroundAsync() {
        val bgKey = getProceedBackgroundKey()
        var bgPath = prefs.getString(bgKey, null)
        if (bgPath == null) {
            val oldCombinedKey = when (layoutMode) {
                "single", "2x2", "classic4",
                CanonSelphyLayoutRegistry.BOOTH_SELPHY6, CanonSelphyLayoutRegistry.BOOTH_SELPHY8 ->
                    "proceed_bg_solo_classic_path"
                "4x2", "trio" -> "proceed_bg_twin_trio_path"
                else -> null
            }
            if (oldCombinedKey != null) {
                bgPath = prefs.getString(oldCombinedKey, null)
                if (bgPath != null && File(bgPath).exists()) {
                    prefs.edit().putString(bgKey, bgPath).remove(oldCombinedKey).apply()
                }
            }
        }
        if (bgPath == null) {
            bgPath = prefs.getString(KEY_PROCEED_BG, null)
            if (bgPath != null && File(bgPath).exists()) {
                prefs.edit().putString(bgKey, bgPath).remove(KEY_PROCEED_BG).apply()
            }
        }
        val resolvedPath = EditedDefaultBackgrounds.resolvePath(
            this@PhotoBoothActivity, bgPath, EditedDefaultBackgrounds.proceedPageId(layoutMode)
        )
        val bitmap = withContext(Dispatchers.IO) {
            if (resolvedPath != null) {
                try { BitmapFactory.decodeFile(resolvedPath) } catch (e: Exception) { null }
            } else null
        }
        withContext(Dispatchers.Main) {
            applySoloProceedPreviewWidthIfNeeded()
            if (bitmap != null) {
                rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            } else {
                rootLayout.setBackgroundResource(getDefaultProceedBackgroundResource())
            }
        }
    }
    
    private fun showProceedBackgroundSelectionDialog() {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        // Add default option
        options.add("Use Default")
        actions.add {
            // Remove layout-specific override; fall back to edited default from home editor
            val bgKey = getProceedBackgroundKey()
            prefs.edit().remove(bgKey).apply()
            lifecycleScope.launch { setProceedBackgroundAsync() }
            Toast.makeText(this, "Background set to default", Toast.LENGTH_SHORT).show()
        }
        
        // Add gallery option
        options.add("Choose from Gallery")
        actions.add {
            openGalleryForProceedBackground()
        }
        
        AlertDialog.Builder(this)
            .setTitle("Change Proceed Background")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun openGalleryForProceedBackground() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, REQUEST_CODE_PROCEED_BG_PICKER)
    }
    
    private fun setProceedBackground(imagePath: String) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try { BitmapFactory.decodeFile(imagePath) } catch (e: Exception) { null }
            }
            withContext(Dispatchers.Main) {
                applySoloProceedPreviewWidthIfNeeded()
                if (bitmap != null) {
                    rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
                    prefs.edit().putString(getProceedBackgroundKey(), imagePath).apply()
                    Toast.makeText(this@PhotoBoothActivity, "Background updated", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@PhotoBoothActivity, "Error loading image", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    private fun showMainMenuDialog() {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        // Add Change Background option - show proceed background dialog if in proceed mode
        if (isShowingProceedBackground) {
            options.add("Change Proceed Background")
            actions.add {
                showProceedBackgroundSelectionDialog()
            }
        } else {
            options.add("Change Background")
            actions.add {
                showBackgroundSelectionDialog()
            }
        }
        
        // Add Countdown Time option
        options.add("Countdown Time")
        actions.add {
            showCountdownTimeDialog()
        }
        
        // Add Capture Sound option
        options.add("Capture Sound")
        actions.add {
            showCaptureSoundDialog()
        }
        
        AlertDialog.Builder(this)
            .setTitle("Menu")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun showCountdownTimeDialog() {
        val currentDuration = prefs.getInt(KEY_COUNTDOWN_DURATION, DEFAULT_COUNTDOWN_DURATION)
        val durations = arrayOf("3 seconds", "5 seconds", "7 seconds", "10 seconds", "Custom")
        val durationValues = intArrayOf(3, 5, 7, 10, -1)
        
        // Find current index (check if it's a preset value)
        val currentIndex = durationValues.indexOf(currentDuration).takeIf { it >= 0 && it < 4 } ?: 
            if (currentDuration in 1..60) 4 else 1 // Show custom if it's a custom value, otherwise default to 5
        
        AlertDialog.Builder(this)
            .setTitle("Countdown Time")
            .setSingleChoiceItems(durations, currentIndex) { dialog, which ->
                if (which == 4) {
                    // Custom option selected
                    dialog.dismiss()
                    showCustomCountdownDialog()
                } else {
                    prefs.edit().putInt(KEY_COUNTDOWN_DURATION, durationValues[which]).apply()
                    Toast.makeText(this, "Countdown time set to ${durations[which]}", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun showCustomCountdownDialog() {
        val currentDuration = prefs.getInt(KEY_COUNTDOWN_DURATION, DEFAULT_COUNTDOWN_DURATION)
        val input = EditText(this)
        input.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        input.setText(if (currentDuration in 1..60) currentDuration.toString() else "")
        input.hint = "Enter seconds (1-60)"
        
        AlertDialog.Builder(this)
            .setTitle("Custom Countdown Time")
            .setView(input)
            .setPositiveButton("Set") { dialog, _ ->
                val value = input.text.toString().toIntOrNull()
                if (value != null && value in 1..60) {
                    prefs.edit().putInt(KEY_COUNTDOWN_DURATION, value).apply()
                    Toast.makeText(this, "Countdown time set to $value seconds", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Please enter a value between 1 and 60", Toast.LENGTH_SHORT).show()
                }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun showCaptureSoundDialog() {
        val soundEnabled = prefs.getBoolean(KEY_CAPTURE_SOUND_ENABLED, true)
        val customSoundPath = prefs.getString(KEY_CAPTURE_SOUND_PATH, null)
        val hasCustomSound = customSoundPath != null && File(customSoundPath).exists()
        
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        // Toggle On/Off
        options.add(if (soundEnabled) "Turn Off" else "Turn On")
        actions.add {
            val newState = !soundEnabled
            prefs.edit().putBoolean(KEY_CAPTURE_SOUND_ENABLED, newState).apply()
            Toast.makeText(this, "Capture sound ${if (newState) "enabled" else "disabled"}", Toast.LENGTH_SHORT).show()
        }
        
        // Preview sound
        options.add("Preview Sound")
        actions.add {
            previewCaptureSound()
        }
        
        // Upload custom sound
        options.add("Upload Custom Sound")
        actions.add {
            openSoundPicker()
        }
        
        // Remove custom sound if exists
        if (hasCustomSound) {
            options.add("Remove Custom Sound")
            actions.add {
                prefs.edit().remove(KEY_CAPTURE_SOUND_PATH).apply()
                Toast.makeText(this, "Custom sound removed, using default", Toast.LENGTH_SHORT).show()
            }
        }
        
        AlertDialog.Builder(this)
            .setTitle("Capture Sound")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun openSoundPicker() {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.type = "audio/*"
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        try {
            startActivityForResult(Intent.createChooser(intent, "Select Sound File"), REQUEST_CODE_SOUND_PICKER)
        } catch (e: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "No file manager found", Toast.LENGTH_SHORT).show()
        }
    }
    
    private fun saveCustomSound(uri: android.net.Uri): String? {
        return try {
            val inputStream = contentResolver.openInputStream(uri) ?: return null
            val fileName = "capture_sound_${System.currentTimeMillis()}.${getFileExtension(uri)}"
            val file = File(filesDir, fileName)
            val outputStream = FileOutputStream(file)
            
            inputStream.copyTo(outputStream)
            inputStream.close()
            outputStream.close()
            
            // Save path to SharedPreferences
            prefs.edit().putString(KEY_CAPTURE_SOUND_PATH, file.absolutePath).apply()
            
            file.absolutePath
        } catch (e: Exception) {
            Log.e("PhotoBooth", "Error saving sound file", e)
            null
        }
    }
    
    private fun getFileExtension(uri: android.net.Uri): String {
        val mimeType = contentResolver.getType(uri)
        return when (mimeType) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/wav" -> "wav"
            "audio/ogg" -> "ogg"
            "audio/aac" -> "aac"
            else -> "mp3"
        }
    }
    
    
    private fun showBackgroundSelectionDialog() {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        // Add default option for current layout
        options.add("Default Image")
        actions.add {
            // Remove layout-specific override; fall back to edited default from home editor
            val bgKey = getBackgroundKey()
            prefs.edit().remove(bgKey).apply()
            loadBackground()
            Toast.makeText(this, "Background set to default", Toast.LENGTH_SHORT).show()
        }
        
        // Add default option for all layouts
        options.add("Default Image (All Layouts)")
        actions.add {
            // Remove all layout-specific overrides
            prefs.edit()
                .remove(KEY_TAKEPHOTO_BG_SOLO)
                .remove(KEY_TAKEPHOTO_BG_CLASSIC)
                .remove(KEY_TAKEPHOTO_BG_TWIN)
                .remove(KEY_TAKEPHOTO_BG_TRIO)
                .apply()
            loadBackground()
            Toast.makeText(this, "Background set to default for all layouts", Toast.LENGTH_SHORT).show()
        }
        
        // Add gallery option for current layout
        options.add("Choose from Gallery")
        actions.add {
            applyBackgroundToAllLayouts = false
            openGallery()
        }
        
        // Add gallery option for all layouts
        options.add("Choose from Gallery (All Layouts)")
        actions.add {
            applyBackgroundToAllLayouts = true
            openGallery()
        }
        
        AlertDialog.Builder(this)
            .setTitle("Change Background")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun setBackground(imagePath: String) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try { BitmapFactory.decodeFile(imagePath) } catch (e: Exception) { null }
            }
            withContext(Dispatchers.Main) {
                if (bitmap != null) {
                    rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
                    if (applyBackgroundToAllLayouts) {
                        prefs.edit()
                            .putString(KEY_TAKEPHOTO_BG_SOLO, imagePath)
                            .putString(KEY_TAKEPHOTO_BG_CLASSIC, imagePath)
                            .putString(KEY_TAKEPHOTO_BG_TWIN, imagePath)
                            .putString(KEY_TAKEPHOTO_BG_TRIO, imagePath)
                            .apply()
                        Toast.makeText(this@PhotoBoothActivity, "Background updated for all layouts", Toast.LENGTH_SHORT).show()
                        applyBackgroundToAllLayouts = false
                    } else {
                        prefs.edit().putString(getBackgroundKey(), imagePath).apply()
                        Toast.makeText(this@PhotoBoothActivity, "Background updated", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this@PhotoBoothActivity, "Error loading image", Toast.LENGTH_SHORT).show()
                    applyBackgroundToAllLayouts = false
                }
            }
        }
    }
    
    private fun openGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, 1003)
    }
    
    private fun saveImageToInternalStorage(bitmap: android.graphics.Bitmap): String? {
        return try {
            val fileName = "takephoto_bg_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            val fos = FileOutputStream(file)
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fos)
            fos.close()
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }
    
    // Uploaded images per quadrant functions
    private var currentUploadQuadrant: Int = -1
    private var currentUploadLayoutKey: String = ""
    
    private fun loadUploadedImages() {
        if (!isSequentialMode) return
        
        for (i in 0 until totalPhotos) {
            val key = "${KEY_UPLOADED_IMAGE_PREFIX}${layoutMode}_${i + 1}"
            val imagePath = uploadedImagesPrefs.getString(key, null)
            if (imagePath != null && File(imagePath).exists()) {
                uploadedImagePaths[i] = imagePath
                displayUploadedImage(i, imagePath)
            }
        }
    }
    
    private fun displayUploadedImage(quadrantIndex: Int, imagePath: String) {
        val capturedImageView = sequentialCapturedImages[quadrantIndex]
        if (capturedImageView != null) {
            try {
                val bitmap = BitmapFactory.decodeFile(imagePath)
                if (bitmap != null) {
                    // Process bitmap based on layout mode
                    val targetAspect = when (layoutMode) {
                        "single" -> 8f / 11f
                        "trio", "4x2" -> 5f / 4f
                        "2x2", "classic4" -> 8f / 11f
                        else -> 1f / 1f
                    }
                    val croppedBitmap = cropCenterToAspect(bitmap, targetAspect)
                    val processedBitmap = mirrorBitmap(croppedBitmap)
                    
                    capturedImageView.setImageBitmap(processedBitmap)
                    capturedImageView.visibility = View.VISIBLE

                    if (isCanonSelphyMirrorStripLayout()) {
                        val dupIdx = quadrantIndex + canonSelphyMirrorStripDuplicateOffset()
                        sequentialCapturedImages.getOrNull(dupIdx)?.let { dup ->
                            dup.setImageBitmap(processedBitmap)
                            dup.visibility = View.VISIBLE
                        }
                    }
                    
                    // Hide preview view for this quadrant
                    sequentialPreviewViews[quadrantIndex]?.visibility = View.GONE
                    
                    // For twin strip, also display on right side
                    // For twin strip (4x2), captured images are displayed in right side boxes
                    // No additional right side display needed
                }
            } catch (e: Exception) {
                Log.e("PhotoBooth", "Error displaying uploaded image: ${e.message}")
            }
        }
    }
    
    private fun setupPhotoBoxLongPressListeners() {
        // Removed - quadrant editing moved to PhotoModeSelectionActivity
    }
    
    private fun showImageUploadDialog(quadrantNumber: Int) {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        // Add remove option if image exists
        val key = "${KEY_UPLOADED_IMAGE_PREFIX}${layoutMode}_${quadrantNumber}"
        val existingPath = uploadedImagesPrefs.getString(key, null)
        if (existingPath != null) {
            options.add("Remove Image")
            actions.add {
                uploadedImagesPrefs.edit().remove(key).apply()
                uploadedImagePaths.remove(quadrantNumber - 1)
                val capturedImageView = sequentialCapturedImages[quadrantNumber - 1]
                capturedImageView?.visibility = View.GONE
                sequentialPreviewViews[quadrantNumber - 1]?.visibility = View.VISIBLE
                
                // For twin strip, also remove right side
                // For twin strip (4x2), captured images are managed via sequentialCapturedImages
                
                Toast.makeText(this, "Image removed", Toast.LENGTH_SHORT).show()
            }
        }
        
        // Add gallery option
        options.add("Choose from Gallery")
        actions.add {
            currentUploadQuadrant = quadrantNumber - 1
            currentUploadLayoutKey = layoutMode
            openGalleryForUpload()
        }
        
        AlertDialog.Builder(this)
            .setTitle("Upload Image for Quadrant $quadrantNumber")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun openGalleryForUpload() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, 1004)
    }
    
    private fun saveUploadedImage(bitmap: Bitmap, quadrantIndex: Int, layoutKey: String = layoutMode): String? {
        return try {
            val fileName = "uploaded_image_${layoutKey}_${quadrantIndex + 1}_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            val fos = FileOutputStream(file)
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            fos.close()
            
            // Save to SharedPreferences
            val key = "${KEY_UPLOADED_IMAGE_PREFIX}${layoutKey}_${quadrantIndex + 1}"
            uploadedImagesPrefs.edit().putString(key, file.absolutePath).apply()
            
            // Only add to map if it's the current layout
            if (layoutMode == layoutKey) {
                uploadedImagePaths[quadrantIndex] = file.absolutePath
            }
            
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }
} 