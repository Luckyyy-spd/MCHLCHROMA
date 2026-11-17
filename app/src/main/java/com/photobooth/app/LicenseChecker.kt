package com.photobooth.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object LicenseChecker {

    private const val TAG = "LicenseChecker"
    private val SECRET_KEY = BuildConfig.LICENSE_SECRET_KEY

    fun deviceFingerprint(context: Context): String {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        val deviceInfo = "${Build.MANUFACTURER}_${Build.MODEL}_${Build.SERIAL}_${Build.BOARD}_${Build.HARDWARE}"
        val combined = "$androidId$deviceInfo"
        val hash = MessageDigest.getInstance("SHA-256").digest(combined.toByteArray())
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }

    fun readLicenseUri(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                BufferedReader(InputStreamReader(input)).use { it.readText() }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error reading license file", e)
            null
        }
    }

    fun isValidForThisDevice(context: Context, licenseContent: String): Boolean {
        return try {
            val licenseJson = JSONObject(decryptLicense(licenseContent))
            val deviceFingerprint = licenseJson.getString("device_fingerprint")
            val expiryDate = licenseJson.getLong("expiry_date")
            if (deviceFingerprint != deviceFingerprint(context)) {
                Log.w(TAG, "Device fingerprint mismatch")
                return false
            }
            if (System.currentTimeMillis() > expiryDate) {
                Log.w(TAG, "License expired")
                return false
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "License validation failed", e)
            false
        }
    }

    private fun decryptLicense(encryptedContent: String): String {
        val keyBytes = SECRET_KEY.toByteArray()
        val paddedKey = ByteArray(32)
        System.arraycopy(keyBytes, 0, paddedKey, 0, minOf(keyBytes.size, 32))
        val key = SecretKeySpec(paddedKey, "AES")
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val encryptedBytes = Base64.decode(encryptedContent, Base64.DEFAULT)
        val iv = ByteArray(16)
        System.arraycopy(encryptedBytes, 0, iv, 0, 16)
        val encryptedData = ByteArray(encryptedBytes.size - 16)
        System.arraycopy(encryptedBytes, 16, encryptedData, 0, encryptedData.size)
        cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv))
        return String(cipher.doFinal(encryptedData))
    }
}
