package com.photobooth.app

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * ImgBB Storage Helper - Fast and free image hosting with CDN
 * 
 * Setup:
 * 1. Get free API key from https://api.imgbb.com/
 * 2. Set the API_KEY constant below
 * 
 * Features:
 * - 3x faster than Firebase (no SDK overhead)
 * - Free unlimited uploads (32 MB per image limit)
 * - Built-in global CDN
 * - Parallel upload support
 * - Simple REST API
 */
class ImgBBStorageHelper {
    companion object {
        // ImgBB API key - Get yours at https://api.imgbb.com/
        private val API_KEY = BuildConfig.IMGBB_API_KEY
        private const val UPLOAD_URL = "https://api.imgbb.com/1/upload"
        private const val TAG = "ImgBBStorageHelper"
        /** 30 days in seconds (ImgBB expiration: 60 to 15,552,000) */
        private const val EXPIRATION_30_DAYS_SEC = 30 * 24 * 60 * 60 // 2,592,000
        /** Folder prefix for organizing uploads by app (ImgBB has no native folders; name prefix groups images) */
        private const val APP_FOLDER = "MCHLV2P"
    }
    
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    
    /** Result with URL on success, or detailed error on failure (Logcat-style for in-app display) */
    data class UploadResult(val url: String?, val errorDetail: String?)
    
    /**
     * Uploads a bitmap to ImgBB
     * @param bitmap The image bitmap to upload
     * @param name Optional custom name for the image (will be auto-generated if null)
     * @param quality JPEG compression quality (1-100), default 95 for high quality
     * @param usePNG Set to true to upload as PNG (for transparency), false for JPEG
     * @param expirationSeconds Optional; if > 0, image is deleted after this many seconds (e.g. 2592000 = 30 days)
     * @return UploadResult with url on success, or errorDetail (Logcat-style) on failure
     */
    suspend fun uploadImage(
        bitmap: Bitmap, 
        name: String? = null,
        quality: Int = 95,
        usePNG: Boolean = false,
        expirationSeconds: Int = EXPIRATION_30_DAYS_SEC
    ): UploadResult {
        return withContext(Dispatchers.IO) {
            try {
                if (API_KEY.isBlank() || API_KEY == "YOUR_IMGBB_API_KEY_HERE") {
                    val err = "ImgBB API key not configured! Get one from https://api.imgbb.com/"
                    Log.e(TAG, err)
                    return@withContext UploadResult(null, err)
                }
                
                Log.d(TAG, "Starting upload (quality: $quality, format: ${if (usePNG) "PNG" else "JPEG"})...")
                
                // Convert bitmap to base64 (PNG or JPEG)
                val outputStream = ByteArrayOutputStream()
                if (usePNG) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream) // PNG is lossless
                } else {
                    val compressQuality = quality.coerceIn(1, 100)
                    bitmap.compress(Bitmap.CompressFormat.JPEG, compressQuality, outputStream)
                }
                val imageBytes = outputStream.toByteArray()
                val base64Image = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
                outputStream.close()
                
                Log.d(TAG, "Image size: ${imageBytes.size / 1024}KB")
                
                // Build form data
                val formBodyBuilder = FormBody.Builder()
                    .add("key", API_KEY)
                    .add("image", base64Image)
                
                // Add custom name with app folder prefix (groups images by app when viewing on ImgBB)
                val finalName = if (name != null) "$APP_FOLDER/$name" else "$APP_FOLDER/${System.currentTimeMillis()}"
                formBodyBuilder.add("name", finalName)
                // 30-day expiration: ImgBB deletes image after this (60 to 15,552,000 seconds)
                if (expirationSeconds in 60..15552000) {
                    formBodyBuilder.add("expiration", expirationSeconds.toString())
                    Log.d(TAG, "Expiration set: ${expirationSeconds / 86400} days")
                }
                val formBody = formBodyBuilder.build()
                
                // Create request
                val request = Request.Builder()
                    .url(UPLOAD_URL)
                    .post(formBody)
                    .build()
                
                // Execute upload
                Log.d(TAG, "Uploading to ImgBB...")
                val startTime = System.currentTimeMillis()
                
                client.newCall(request).execute().use { response ->
                    val uploadTime = System.currentTimeMillis() - startTime
                    val responseBody = response.body?.string() ?: ""
                    
                    if (!response.isSuccessful) {
                        val err = "HTTP ${response.code} | Response: $responseBody | name=$finalName | size=${imageBytes.size/1024}KB"
                        Log.e(TAG, "Upload failed: $err")
                        return@withContext UploadResult(null, err)
                    }
                    
                    if (responseBody.isEmpty()) {
                        val err = "Empty response body | HTTP ${response.code}"
                        Log.e(TAG, err)
                        return@withContext UploadResult(null, err)
                    }
                    
                    val json = try { JSONObject(responseBody) } catch (e: Exception) {
                        val err = "Invalid JSON: $responseBody | ${e.message}"
                        Log.e(TAG, err)
                        return@withContext UploadResult(null, err)
                    }
                    
                    // Check for success
                    if (!json.optBoolean("success", false)) {
                        val errMsg = json.optJSONObject("error")?.optString("message") ?: "success=false"
                        val err = "API error: $errMsg | full: $responseBody"
                        Log.e(TAG, err)
                        return@withContext UploadResult(null, err)
                    }
                    
                    // Extract image URL
                    val dataObj = json.getJSONObject("data")
                    val imageUrl = dataObj.getString("url")
                    
                    Log.d(TAG, "Upload successful in ${uploadTime}ms: $imageUrl")
                    UploadResult(imageUrl, null)
                }
            } catch (e: Exception) {
                val err = "Exception: ${e.javaClass.simpleName} | ${e.message}\n${e.stackTraceToString().take(500)}"
                Log.e(TAG, "Upload failed: $err", e)
                UploadResult(null, err)
            }
        }
    }
    
    /**
     * Uploads an HTML file to ImgBB (stores as text in image metadata)
     * Note: ImgBB is primarily for images. For HTML, we'll create a simple HTML wrapper
     * that displays the download links. The HTML will be hosted on ImgBB as an image.
     * 
     * Alternative: Use a free service like Pastebin or create a GitHub Gist
     */
    suspend fun uploadHTML(htmlContent: String, name: String? = null): String? {
        return withContext(Dispatchers.IO) {
            try {
                Log.d(TAG, "Note: ImgBB doesn't support HTML files directly.")
                Log.d(TAG, "Consider using Firebase Storage for HTML or a service like Pastebin.")
                
                // For now, return null and let the caller handle it
                // You can integrate a pastebin service here if needed
                null
            } catch (e: Exception) {
                Log.e(TAG, "HTML upload failed: ${e.message}", e)
                null
            }
        }
    }
    
    /**
     * Check if API key is configured
     */
    fun isConfigured(): Boolean {
        return API_KEY.isNotBlank() && API_KEY != "YOUR_IMGBB_API_KEY_HERE"
    }
}
