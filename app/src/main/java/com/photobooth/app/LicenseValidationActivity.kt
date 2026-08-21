package com.photobooth.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class LicenseValidationActivity : AppCompatActivity() {
    
    private val STORAGE_PERMISSION_REQUEST = 1001
    private val FILE_PICKER_REQUEST = 1002
    
    // License validation constants
    private val SECRET_KEY = BuildConfig.LICENSE_SECRET_KEY
    private val LICENSE_PREFS = "license_prefs"
    private val DEVICE_FINGERPRINT_KEY = "device_fingerprint"
    private val LICENSE_VALID_KEY = "license_valid"
    
    // UI elements
    private lateinit var uploadLicenseButton: android.widget.Button
    private lateinit var validateButton: android.widget.Button
    private lateinit var exitButton: android.widget.Button
    private lateinit var deviceFingerprintText: android.widget.TextView
    private lateinit var fullFingerprintText: android.widget.TextView
    private lateinit var statusText: android.widget.TextView
    private lateinit var licenseContentText: android.widget.TextView
    private lateinit var qrCodeImageView: ImageView
    
    private var licenseContent: String? = null
    private var isUploadRequested = false
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_license_validation)
        
        // Request storage permission first
        requestStoragePermissionOnStartup()
        
        setupUI()
        checkExistingLicense()
    }
    
    private fun setupUI() {
        // Initialize UI elements
        uploadLicenseButton = findViewById(R.id.uploadLicenseButton)
        validateButton = findViewById(R.id.validateButton)
        exitButton = findViewById(R.id.exitButton)
        deviceFingerprintText = findViewById(R.id.deviceFingerprintText)
        fullFingerprintText = findViewById(R.id.fullFingerprintText)
        statusText = findViewById(R.id.statusText)
        licenseContentText = findViewById(R.id.licenseContentText)
        qrCodeImageView = findViewById(R.id.qrCodeImageView)
        
        uploadLicenseButton.setOnClickListener {
            isUploadRequested = true
            requestStoragePermission()
        }
        
        validateButton.setOnClickListener {
            validateLicense()
        }
        
        exitButton.setOnClickListener {
            finishAffinity() // Close the entire app
        }
        
        // Show device fingerprint for admin reference
        val deviceFingerprint = generateDeviceFingerprint()
        deviceFingerprintText.text = "Device ID: ${deviceFingerprint.take(16)}..."
        fullFingerprintText.text = deviceFingerprint
        
        // Generate and display QR code
        generateQRCode(deviceFingerprint)
    }
    
    private fun checkExistingLicense() {
        val prefs = getSharedPreferences(LICENSE_PREFS, MODE_PRIVATE)
        val isValid = prefs.getBoolean(LICENSE_VALID_KEY, false)
        val storedFingerprint = prefs.getString(DEVICE_FINGERPRINT_KEY, "")
        val currentFingerprint = generateDeviceFingerprint()
        
        if (isValid && storedFingerprint == currentFingerprint) {
            // License is valid and device matches
            proceedToMainApp()
        } else {
            // Show license validation screen
            statusText.text = "License required. Please upload your license file. Contact developer if you need assistance."
        }
    }
    
    private fun requestStoragePermissionOnStartup() {
        // Don't request permission on startup - only when user clicks upload
        // This prevents the permission dialog from appearing immediately when app opens
    }
    
    private fun requestStoragePermission() {
        // On Android 10+ (API 29+), use Storage Access Framework; no runtime storage permission required
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Log.d("Permission", "Using SAF on API ${Build.VERSION.SDK_INT}, opening file picker without permission")
            openFilePicker()
            return
        }

        val hasPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        Log.d("Permission", "Storage permission granted: $hasPermission")
        if (!hasPermission) {
            // If user previously denied with "Don't ask again", direct to settings
            val shouldShow = ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.READ_EXTERNAL_STORAGE)
            if (!shouldShow) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
                    STORAGE_PERMISSION_REQUEST
                )
            } else {
                Toast.makeText(this, "Enable storage permission in Settings to select a file", Toast.LENGTH_LONG).show()
                try {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = android.net.Uri.parse("package:" + packageName)
                    }
                    startActivity(intent)
                } catch (_: Exception) { }
            }
        } else {
            openFilePicker()
        }
    }
    
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        Log.d("Permission", "Permission result: requestCode=$requestCode, grantResults=${grantResults.contentToString()}")
        
        if (requestCode == STORAGE_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Log.d("Permission", "Storage permission granted!")
                // Permission granted - check if this was from upload button click
                if (isUploadRequested) {
                    Log.d("Permission", "Opening file picker...")
                    openFilePicker()
                    isUploadRequested = false
                }
                // If it was from startup, just continue with normal flow
            } else {
                Log.d("Permission", "Storage permission denied!")
                if (isUploadRequested) {
                    Toast.makeText(this, "Storage permission required to upload license file", Toast.LENGTH_LONG).show()
                    isUploadRequested = false
                }
            }
        }
    }
    
    private fun openFilePicker() {
        // Prefer ACTION_OPEN_DOCUMENT for long-term access and better compatibility
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, FILE_PICKER_REQUEST)
    }
    
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        
        if (requestCode == FILE_PICKER_REQUEST && resultCode == Activity.RESULT_OK) {
            data?.data?.let { uri ->
                // Persist permission for ACTION_OPEN_DOCUMENT so we can read again later if needed
                try {
                    val takeFlags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    contentResolver.takePersistableUriPermission(uri, takeFlags)
                } catch (_: Exception) { }
                processLicenseFile(uri)
            }
        }
    }
    
    private fun processLicenseFile(uri: Uri) {
        try {
            val inputStream = contentResolver.openInputStream(uri)
            val reader = BufferedReader(InputStreamReader(inputStream))
            val licenseContent = reader.readText()
            reader.close()
            inputStream?.close()
            
            licenseContentText.text = "License file loaded successfully"
            validateButton.isEnabled = true
            
            // Store the license content for validation
            this.licenseContent = licenseContent
            
        } catch (e: Exception) {
            Log.e("LicenseValidation", "Error reading license file", e)
            Toast.makeText(this, "Error reading license file. Contact developer for assistance.", Toast.LENGTH_LONG).show()
        }
    }
    
    private fun validateLicense() {
        val licenseContent = this.licenseContent
        if (licenseContent.isNullOrEmpty()) {
            Toast.makeText(this, "Please upload a license file first", Toast.LENGTH_SHORT).show()
            return
        }
        
        validateButton.isEnabled = false
        statusText.text = "Validating license..."
        
        // Run validation in background
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val isValid = validateLicenseContent(licenseContent)
                
                withContext(Dispatchers.Main) {
                    if (isValid) {
                        // Save valid license
                        saveValidLicense()
                        statusText.text = "License validated successfully!"
                        Toast.makeText(this@LicenseValidationActivity, "License validated! Starting app...", Toast.LENGTH_SHORT).show()
                        
                        // Proceed to main app after a short delay
                        delay(1500)
                        proceedToMainApp()
                    } else {
                        statusText.text = "Invalid license file. Please contact developer for assistance."
                        validateButton.isEnabled = true
                        Toast.makeText(this@LicenseValidationActivity, "Invalid license file. Contact developer for assistance.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Log.e("LicenseValidation", "Error validating license", e)
                    statusText.text = "Error validating license. Please contact developer for assistance."
                    validateButton.isEnabled = true
                    Toast.makeText(this@LicenseValidationActivity, "Error validating license. Contact developer for assistance.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    
    private fun validateLicenseContent(licenseContent: String): Boolean {
        return try {
            // Try to decrypt the license content
            val decryptedContent = decryptLicense(licenseContent)
            val licenseJson = JSONObject(decryptedContent)
            
            // Validate license structure
            val deviceFingerprint = licenseJson.getString("device_fingerprint")
            val expiryDate = licenseJson.getLong("expiry_date")
            val appVersion = licenseJson.getString("app_version")
            val licenseType = licenseJson.getString("license_type")
            
            // Check if license is for this device
            val currentFingerprint = generateDeviceFingerprint()
            if (deviceFingerprint != currentFingerprint) {
                Log.w("LicenseValidation", "Device fingerprint mismatch")
                return false
            }
            
            // Check if license is expired
            val currentTime = System.currentTimeMillis()
            if (currentTime > expiryDate) {
                Log.w("LicenseValidation", "License expired")
                return false
            }
            
            // Check app version compatibility (optional)
            val currentVersion = packageManager.getPackageInfo(packageName, 0).versionName
            if (appVersion != currentVersion) {
                Log.w("LicenseValidation", "App version mismatch")
                // You can choose to be strict or lenient here
            }
            
            Log.i("LicenseValidation", "License validated successfully")
            true
            
        } catch (e: Exception) {
            Log.e("LicenseValidation", "License validation failed", e)
            false
        }
    }
    
    private fun decryptLicense(encryptedContent: String): String {
        // Pad the key to 32 bytes for AES-256
        val keyBytes = SECRET_KEY.toByteArray()
        val paddedKey = ByteArray(32)
        System.arraycopy(keyBytes, 0, paddedKey, 0, minOf(keyBytes.size, 32))
        val key = SecretKeySpec(paddedKey, "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        
        // Extract IV from the beginning of the encrypted content
        val encryptedBytes = Base64.decode(encryptedContent, Base64.DEFAULT)
        val iv = ByteArray(16)
        System.arraycopy(encryptedBytes, 0, iv, 0, 16)
        
        val encryptedData = ByteArray(encryptedBytes.size - 16)
        System.arraycopy(encryptedBytes, 16, encryptedData, 0, encryptedData.size)
        
        cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv))
        val decryptedBytes = cipher.doFinal(encryptedData)
        return String(decryptedBytes)
    }
    
    private fun saveValidLicense() {
        val prefs = getSharedPreferences(LICENSE_PREFS, MODE_PRIVATE)
        prefs.edit().apply {
            putBoolean(LICENSE_VALID_KEY, true)
            putString(DEVICE_FINGERPRINT_KEY, generateDeviceFingerprint())
            apply()
        }
    }
    
    private fun generateDeviceFingerprint(): String {
        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        val deviceInfo = "${Build.MANUFACTURER}_${Build.MODEL}_${Build.SERIAL}_${Build.BOARD}_${Build.HARDWARE}"
        val combined = "$androidId$deviceInfo"
        
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(combined.toByteArray())
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }
    
    private fun generateQRCode(deviceFingerprint: String) {
        try {
            val writer = QRCodeWriter()
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.MARGIN to 1
            )
            
            val bitMatrix = writer.encode(deviceFingerprint, BarcodeFormat.QR_CODE, 512, 512, hints)
            val width = bitMatrix.width
            val height = bitMatrix.height
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
            
            for (x in 0 until width) {
                for (y in 0 until height) {
                    bitmap.setPixel(x, y, if (bitMatrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }
            }
            
            qrCodeImageView.setImageBitmap(bitmap)
        } catch (e: WriterException) {
            Log.e("QRCode", "Error generating QR code", e)
            // Show error message or fallback
            qrCodeImageView.setImageResource(android.R.drawable.ic_menu_report_image)
        }
    }
    
    private fun proceedToMainApp() {
        val intent = Intent(this, HomeActivity::class.java)
        startActivity(intent)
        finish()
    }
}
