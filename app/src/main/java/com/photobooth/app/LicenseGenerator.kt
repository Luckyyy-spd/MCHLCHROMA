package com.photobooth.app

import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Admin tool for generating license files
 * This should be used by the app administrator to create license files for authorized devices
 */
object LicenseGenerator {
    
    private val SECRET_KEY = BuildConfig.LICENSE_SECRET_KEY
    
    /**
     * Generate a license file for a specific device
     * @param deviceFingerprint The device fingerprint from the target device
     * @param expiryDays Number of days until license expires (0 for no expiry)
     * @param appVersion The app version this license is for
     * @param licenseType Type of license (e.g., "standard", "premium", "demo")
     * @return Encrypted license content as Base64 string
     */
    fun generateLicense(
        deviceFingerprint: String,
        expiryDays: Int = 365, // Default 1 year
        appVersion: String = "1.0.0",
        licenseType: String = "standard"
    ): String {
        
        val expiryDate = if (expiryDays > 0) {
            System.currentTimeMillis() + (expiryDays * 24 * 60 * 60 * 1000L)
        } else {
            Long.MAX_VALUE // No expiry
        }
        
        val licenseData = JSONObject().apply {
            put("device_fingerprint", deviceFingerprint)
            put("expiry_date", expiryDate)
            put("app_version", appVersion)
            put("license_type", licenseType)
            put("issued_date", System.currentTimeMillis())
            put("license_id", generateLicenseId())
        }
        
        return encryptLicense(licenseData.toString())
    }
    
    /**
     * Generate a demo license that expires in 7 days
     */
    fun generateDemoLicense(deviceFingerprint: String): String {
        return generateLicense(
            deviceFingerprint = deviceFingerprint,
            expiryDays = 7,
            appVersion = "1.0.0",
            licenseType = "demo"
        )
    }
    
    /**
     * Generate a permanent license (no expiry)
     */
    fun generatePermanentLicense(deviceFingerprint: String): String {
        return generateLicense(
            deviceFingerprint = deviceFingerprint,
            expiryDays = 0, // No expiry
            appVersion = "1.0.0",
            licenseType = "permanent"
        )
    }
    
    private fun encryptLicense(licenseContent: String): String {
        // Pad the key to 32 bytes for AES-256
        val keyBytes = SECRET_KEY.toByteArray()
        val paddedKey = ByteArray(32)
        System.arraycopy(keyBytes, 0, paddedKey, 0, minOf(keyBytes.size, 32))
        val key = SecretKeySpec(paddedKey, "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        
        // Generate random IV
        val iv = ByteArray(16)
        SecureRandom().nextBytes(iv)
        
        cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(iv))
        val encryptedBytes = cipher.doFinal(licenseContent.toByteArray())
        
        // Prepend IV to encrypted data
        val result = ByteArray(iv.size + encryptedBytes.size)
        System.arraycopy(iv, 0, result, 0, iv.size)
        System.arraycopy(encryptedBytes, 0, result, iv.size, encryptedBytes.size)
        
        return Base64.encodeToString(result, Base64.DEFAULT)
    }
    
    private fun generateLicenseId(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val random = SecureRandom()
        return (1..8)
            .map { chars[random.nextInt(chars.length)] }
            .joinToString("")
    }
    
    /**
     * Utility function to save license to file
     * This would typically be used in a desktop admin tool
     */
    fun saveLicenseToFile(licenseContent: String, filename: String = "license.lic"): String {
        // This would be implemented in a desktop application
        // For now, just return the content
        return licenseContent
    }
    
    /**
     * Decode and display license information (for admin verification)
     */
    fun decodeLicenseInfo(encryptedLicense: String): String {
        return try {
            // Pad the key to 32 bytes for AES-256
            val keyBytes = SECRET_KEY.toByteArray()
            val paddedKey = ByteArray(32)
            System.arraycopy(keyBytes, 0, paddedKey, 0, minOf(keyBytes.size, 32))
            val key = SecretKeySpec(paddedKey, "AES")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            
            val encryptedBytes = Base64.decode(encryptedLicense, Base64.DEFAULT)
            val iv = ByteArray(16)
            System.arraycopy(encryptedBytes, 0, iv, 0, 16)
            
            val encryptedData = ByteArray(encryptedBytes.size - 16)
            System.arraycopy(encryptedBytes, 16, encryptedData, 0, encryptedData.size)
            
            cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv))
            val decryptedBytes = cipher.doFinal(encryptedData)
            val licenseJson = JSONObject(String(decryptedBytes))
            
            buildString {
                appendLine("License Information:")
                appendLine("==================")
                appendLine("License ID: ${licenseJson.getString("license_id")}")
                appendLine("Device Fingerprint: ${licenseJson.getString("device_fingerprint").take(16)}...")
                appendLine("License Type: ${licenseJson.getString("license_type")}")
                appendLine("App Version: ${licenseJson.getString("app_version")}")
                appendLine("Issued Date: ${java.util.Date(licenseJson.getLong("issued_date"))}")
                
                val expiryDate = licenseJson.getLong("expiry_date")
                if (expiryDate == Long.MAX_VALUE) {
                    appendLine("Expiry: Never")
                } else {
                    appendLine("Expiry Date: ${java.util.Date(expiryDate)}")
                }
            }
        } catch (e: Exception) {
            "Error decoding license: ${e.message}"
        }
    }
}

/**
 * Example usage for admin:
 * 
 * // Generate license for a device
 * val deviceFingerprint = "abc123..." // Get this from the device
 * val license = LicenseGenerator.generateLicense(deviceFingerprint, 365, "1.0.0", "standard")
 * 
 * // Save to file
 * val licenseFile = LicenseGenerator.saveLicenseToFile(license, "device_license.lic")
 * 
 * // Verify license content
 * val licenseInfo = LicenseGenerator.decodeLicenseInfo(license)
 * println(licenseInfo)
 */
