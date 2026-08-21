package com.photobooth.app

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * ImageKit.io Storage Helper - CDN-backed image hosting
 *
 * Setup:
 * 1. Get API keys from https://imagekit.io/dashboard
 * 2. Set PRIVATE_KEY (you provided) and PUBLIC_KEY (from dashboard)
 * 3. Set URL_ENDPOINT (e.g. https://ik.imagekit.io/your_id)
 *
 * Flow: ImageKit first -> ImgBB fallback -> Firebase fallback
 */
class ImageKitStorageHelper {
    companion object {
        // Get from https://imagekit.io/dashboard -> Developer Options -> API Keys
        private val PRIVATE_KEY = BuildConfig.IMAGEKIT_PRIVATE_KEY
        private val PUBLIC_KEY = BuildConfig.IMAGEKIT_PUBLIC_KEY
        private const val URL_ENDPOINT = ""  // Optional - only needed for URL transforms; upload returns full URL
        private const val UPLOAD_URL = "https://upload.imagekit.io/api/v1/files/upload"
        private const val TAG = "ImageKitStorageHelper"
        private const val APP_FOLDER = "MCHLV2P"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Result with URL on success, or detailed error on failure */
    data class UploadResult(val url: String?, val errorDetail: String?)

    /**
     * Uploads a bitmap to ImageKit
     */
    suspend fun uploadImage(
        bitmap: Bitmap,
        name: String? = null,
        quality: Int = 95,
        usePNG: Boolean = false
    ): UploadResult {
        return withContext(Dispatchers.IO) {
            try {
                if (PUBLIC_KEY.isBlank()) {
                    val err = "ImageKit PUBLIC_KEY not configured. Get it from https://imagekit.io/dashboard"
                    Log.e(TAG, err)
                    return@withContext UploadResult(null, err)
                }
                if (PRIVATE_KEY.isBlank() || PRIVATE_KEY == "YOUR_IMAGEKIT_PRIVATE_KEY") {
                    val err = "ImageKit PRIVATE_KEY not configured"
                    Log.e(TAG, err)
                    return@withContext UploadResult(null, err)
                }

                val extension = if (usePNG) "png" else "jpg"
                val fileName = if (name != null) "$APP_FOLDER/$name.$extension" else "$APP_FOLDER/${System.currentTimeMillis()}.$extension"

                val tempFile = File.createTempFile("imgkit_", ".$extension")
                try {
                    FileOutputStream(tempFile).use { out ->
                        if (usePNG) {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        } else {
                            bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), out)
                        }
                    }
                    val fileSize = tempFile.length()
                    Log.d(TAG, "Uploading to ImageKit: $fileName (${fileSize / 1024}KB)")

                    val token = java.util.UUID.randomUUID().toString().replace("-", "")
                    // ImageKit requires expire as Unix time in SECONDS (not ms), less than 1 hour in future
                    val expire = (System.currentTimeMillis() / 1000 + 1800).toString()  // now + 30 min in seconds
                    val signature = hmacSha1("$token$expire", PRIVATE_KEY)

                    val requestBody = MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("file", tempFile.name, tempFile.asRequestBody("image/$extension".toMediaType()))
                        .addFormDataPart("publicKey", PUBLIC_KEY)
                        .addFormDataPart("signature", signature)
                        .addFormDataPart("token", token)
                        .addFormDataPart("expire", expire)
                        .addFormDataPart("fileName", fileName)
                        .build()

                    val request = Request.Builder()
                        .url(UPLOAD_URL)
                        .post(requestBody)
                        .build()

                    val startTime = System.currentTimeMillis()
                    client.newCall(request).execute().use { response ->
                        val responseBody = response.body?.string() ?: ""
                        val uploadTime = System.currentTimeMillis() - startTime

                        if (!response.isSuccessful) {
                            val err = "HTTP ${response.code} | Response: $responseBody | name=$fileName | size=${fileSize / 1024}KB"
                            Log.e(TAG, "Upload failed: $err")
                            return@withContext UploadResult(null, err)
                        }

                        if (responseBody.isEmpty()) {
                            val err = "Empty response body | HTTP ${response.code}"
                            Log.e(TAG, err)
                            return@withContext UploadResult(null, err)
                        }

                        val json = try {
                            JSONObject(responseBody)
                        } catch (e: Exception) {
                            val err = "Invalid JSON: $responseBody | ${e.message}"
                            Log.e(TAG, err)
                            return@withContext UploadResult(null, err)
                        }

                        val imageUrl = json.optString("url")
                        if (imageUrl.isBlank()) {
                            val err = "No URL in response: $responseBody"
                            Log.e(TAG, err)
                            return@withContext UploadResult(null, err)
                        }

                        Log.d(TAG, "Upload successful in ${uploadTime}ms: $imageUrl")
                        UploadResult(imageUrl, null)
                    }
                } finally {
                    tempFile.delete()
                }
            } catch (e: Exception) {
                val err = "Exception: ${e.javaClass.simpleName} | ${e.message}\n${e.stackTraceToString().take(500)}"
                Log.e(TAG, "Upload failed: $err", e)
                UploadResult(null, err)
            }
        }
    }

    private fun hmacSha1(data: String, key: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        val bytes = mac.doFinal(data.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun isConfigured(): Boolean =
        PUBLIC_KEY.isNotBlank() && PRIVATE_KEY.isNotBlank() && PRIVATE_KEY != "YOUR_IMAGEKIT_PRIVATE_KEY"
}
