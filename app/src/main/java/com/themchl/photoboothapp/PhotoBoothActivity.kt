package com.themchl.photoboothapp

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_photo_booth)

        previewView = findViewById(R.id.previewView)
//        captureButton = findViewById(R.id.captureButton)

        // Request camera permission
        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.CAMERA), 10
            )
        }

        countdownText = findViewById(R.id.countdownText)

        val takePhotoButton = findViewById<Button>(R.id.takePhotoButton)
        
        // Get photo mode from intent
        val photoMode = intent.getIntExtra("photoMode", 1)
        val layoutMode = intent.getStringExtra("layoutMode") ?: if (photoMode == 4) "2x2" else "single"
        
        takePhotoButton.setOnClickListener {
            takePhotoButton.isEnabled = false
            startCountdownAndTakePhoto(photoMode) {
                takePhotoButton.isEnabled = true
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

    private fun startCountdownAndTakePhoto(numPhotos: Int, onFinish: (() -> Unit)? = null) {
        countdownText.visibility = View.VISIBLE
        var countdownValue = 5
        object : CountDownTimer(5000, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                countdownText.text = countdownValue.toString()
                countdownValue--
            }
            override fun onFinish() {
                countdownText.visibility = View.GONE
                takePhoto(numPhotos, onFinish)
            }
        }.start()
    }

    private fun startTimedBatchCapture() {
        // Use interval countdown and capture without UI button presses
        var countdownValue = 5
        object : CountDownTimer(batchIntervalMs, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                countdownText.visibility = View.VISIBLE
                countdownText.text = countdownValue.toString()
                countdownValue--
            }
            override fun onFinish() {
                countdownText.visibility = View.GONE
                takePhoto(4) {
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
            if (batchRemaining > 0) {
                        // Continue batch capture
                        batchPaths.add(path)
                        batchRemaining -= 1
                        if (batchRemaining > 0) {
                            // Schedule next timed capture
                            startTimedBatchCapture()
                        } else {
                            // Done capturing: go to preview with all paths
                            val intent = Intent(this@PhotoBoothActivity, PhotoPreviewActivity::class.java)
                            intent.putStringArrayListExtra("photoPaths", batchPaths)
                    intent.putExtra("numPhotos", 4)
                    intent.putExtra("layoutMode", this@PhotoBoothActivity.intent.getStringExtra("layoutMode") ?: "2x2")
                            startActivity(intent)
                            finish() // Close this activity
                        }
            } else if (numPhotos == 4) {
                        // Start batch capture for 4 photos
                        batchPaths.clear()
                        batchPaths.add(path)
                        batchRemaining = 3
                        startTimedBatchCapture()
            } else if (numPhotos == 2) {
                // Start batch capture for 2 photos (duo)
                batchPaths.clear()
                batchPaths.add(path)
                batchRemaining = 1
                startTimedBatchCapture()
            } else {
                // Single photo
                        val intent = Intent(this@PhotoBoothActivity, PhotoPreviewActivity::class.java)
                        intent.putExtra("photoPath", path)
                        intent.putExtra("numPhotos", 1)
                intent.putExtra("layoutMode", this@PhotoBoothActivity.intent.getStringExtra("layoutMode") ?: "single")
                        startActivity(intent)
                        finish() // Close this activity
                    }
                    onFinish?.invoke()
                }
            }
        )
    }

    private fun showPhotoPreview(photoFile: File) {
        // No longer used
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
} 