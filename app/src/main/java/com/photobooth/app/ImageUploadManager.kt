package com.photobooth.app

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Manages image uploads with a cascading fallback strategy:
 * ImageKit → ImgBB → Firebase Storage.
 *
 * Extracted from PhotoPreviewActivity to follow single-responsibility principle.
 * This class handles only upload orchestration — no UI, no dialogs.
 */
class ImageUploadManager(
    private val imageKitHelper: ImageKitStorageHelper = ImageKitStorageHelper(),
    private val imgBBHelper: ImgBBStorageHelper = ImgBBStorageHelper(),
    private val firebaseHelper: FirebaseStorageHelper = FirebaseStorageHelper(),
    private val firebaseFallbackEnabled: Boolean = true
) {
    companion object {
        private const val TAG = "ImageUploadManager"
    }

    /** Result of a complete upload flow. */
    data class UploadResult(
        val coloredUrl: String?,
        val bwUrl: String?,
        val logoUrl: String?,
        val htmlPageUrl: String?,      // The download page URL (used for QR code)
        val error: String? = null,
        val errorDetail: String? = null
    ) {
        val isSuccess: Boolean get() = htmlPageUrl != null || coloredUrl != null
    }

    /**
     * Uploads colored + B&W + logo images and creates an HTML download page.
     * Tries ImageKit first, then ImgBB, then Firebase, based on what's configured.
     *
     * @param coloredBitmap   The main composited photo (colored)
     * @param logoBitmap      Optional brand logo for the download page
     * @param onStatusUpdate  Callback for UI status text updates (runs on caller's dispatcher)
     * @return UploadResult with URLs on success, or error info on failure
     */
    suspend fun uploadWithFallback(
        coloredBitmap: Bitmap,
        logoBitmap: Bitmap?,
        onStatusUpdate: ((String) -> Unit)? = null
    ): UploadResult {
        return when {
            imageKitHelper.isConfigured() -> {
                val result = uploadViaImageKit(coloredBitmap, logoBitmap)
                if (result.isSuccess) result
                else {
                    Log.w(TAG, "ImageKit failed, trying fallback...")
                    onStatusUpdate?.invoke("Trying backup upload...")
                    if (imgBBHelper.isConfigured()) {
                        val fallback = uploadViaImgBB(coloredBitmap, logoBitmap)
                        if (fallback.isSuccess) fallback
                        else if (firebaseFallbackEnabled) {
                            onStatusUpdate?.invoke("Trying backup upload...")
                            uploadViaFirebase(coloredBitmap, logoBitmap)
                        } else fallback
                    } else if (firebaseFallbackEnabled) {
                        uploadViaFirebase(coloredBitmap, logoBitmap)
                    } else result
                }
            }
            imgBBHelper.isConfigured() -> {
                val result = uploadViaImgBB(coloredBitmap, logoBitmap)
                if (result.isSuccess) result
                else if (firebaseFallbackEnabled) {
                    onStatusUpdate?.invoke("Trying backup upload...")
                    uploadViaFirebase(coloredBitmap, logoBitmap)
                } else result
            }
            else -> uploadViaFirebase(coloredBitmap, logoBitmap)
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Provider-specific upload implementations
    // ──────────────────────────────────────────────────────────────────────

    private suspend fun uploadViaImageKit(coloredBitmap: Bitmap, logoBitmap: Bitmap?): UploadResult {
        return try {
            val timestamp = System.currentTimeMillis()
            val baseName = "photo_$timestamp"
            val bwBitmap = BitmapUtils.convertToBlackAndWhite(coloredBitmap)

            Log.d(TAG, "Starting ImageKit parallel upload (3 images)...")
            val (coloredUrl, bwUrl, logoUrl) = coroutineScope {
                val c = async(Dispatchers.IO) { imageKitHelper.uploadImage(coloredBitmap, name = "${baseName}_colored", quality = 95) }
                val b = async(Dispatchers.IO) { imageKitHelper.uploadImage(bwBitmap, name = "${baseName}_bw", quality = 95) }
                val l = async(Dispatchers.IO) {
                    logoBitmap?.let { imageKitHelper.uploadImage(it, name = "${baseName}_logo", quality = 100, usePNG = true) }
                        ?: ImageKitStorageHelper.UploadResult(null, null)
                }
                Triple(c.await(), b.await(), l.await())
            }

            if (coloredUrl.url != null && bwUrl.url != null) {
                val htmlUrl = uploadHtmlPage(baseName, coloredUrl.url, bwUrl.url, logoUrl.url, timestamp)
                UploadResult(coloredUrl.url, bwUrl.url, logoUrl.url, htmlUrl)
            } else {
                val detail = buildErrorDetail(coloredUrl.url, coloredUrl.errorDetail, bwUrl.url, bwUrl.errorDetail, logoUrl.url, logoUrl.errorDetail)
                UploadResult(coloredUrl.url, bwUrl.url, logoUrl.url, null, "ImageKit upload failed", detail)
            }
        } catch (e: Exception) {
            Log.e(TAG, "ImageKit error: ${e.message}", e)
            UploadResult(null, null, null, null, "ImageKit error", e.stackTraceToString().take(500))
        }
    }

    private suspend fun uploadViaImgBB(coloredBitmap: Bitmap, logoBitmap: Bitmap?): UploadResult {
        return try {
            val timestamp = System.currentTimeMillis()
            val baseName = "photo_$timestamp"
            val bwBitmap = BitmapUtils.convertToBlackAndWhite(coloredBitmap)

            Log.d(TAG, "Starting ImgBB parallel upload (3 images)...")
            val (coloredRes, bwRes, logoRes) = coroutineScope {
                val c = async(Dispatchers.IO) { imgBBHelper.uploadImage(coloredBitmap, name = "${baseName}_colored", quality = 95) }
                val b = async(Dispatchers.IO) { imgBBHelper.uploadImage(bwBitmap, name = "${baseName}_bw", quality = 95) }
                val l = async(Dispatchers.IO) {
                    logoBitmap?.let { imgBBHelper.uploadImage(it, name = "${baseName}_logo", quality = 100, usePNG = true) }
                        ?: ImgBBStorageHelper.UploadResult(null, null)
                }
                Triple(c.await(), b.await(), l.await())
            }

            if (coloredRes.url != null && bwRes.url != null) {
                val htmlUrl = uploadHtmlPage(baseName, coloredRes.url, bwRes.url, logoRes.url, timestamp)
                UploadResult(coloredRes.url, bwRes.url, logoRes.url, htmlUrl)
            } else {
                val detail = buildErrorDetail(coloredRes.url, coloredRes.errorDetail, bwRes.url, bwRes.errorDetail, logoRes.url, logoRes.errorDetail)
                UploadResult(coloredRes.url, bwRes.url, logoRes.url, null, "ImgBB upload failed", detail)
            }
        } catch (e: Exception) {
            Log.e(TAG, "ImgBB error: ${e.message}", e)
            UploadResult(null, null, null, null, "ImgBB error", e.stackTraceToString().take(500))
        }
    }

    private suspend fun uploadViaFirebase(coloredBitmap: Bitmap, logoBitmap: Bitmap?): UploadResult {
        return try {
            val timestamp = System.currentTimeMillis()
            val baseName = "photo_$timestamp"
            val bwBitmap = BitmapUtils.convertToBlackAndWhite(coloredBitmap)

            Log.d(TAG, "Starting Firebase upload...")
            // Upload logo
            val logoUrl = logoBitmap?.let {
                firebaseHelper.uploadImage(it, null, fileName = "${baseName}_logo.png")
            }
            // Upload colored
            val coloredUrl = firebaseHelper.uploadImage(coloredBitmap, null, fileName = "${baseName}_colored.jpg")
            // Upload B&W
            val bwUrl = firebaseHelper.uploadImage(bwBitmap, null, fileName = "${baseName}_bw.jpg")

            if (coloredUrl != null && bwUrl != null) {
                val htmlUrl = uploadHtmlPage(baseName, coloredUrl, bwUrl, logoUrl, timestamp)
                UploadResult(coloredUrl, bwUrl, logoUrl, htmlUrl)
            } else {
                val errorMsg = when {
                    coloredUrl == null && bwUrl == null -> "Both image uploads failed"
                    coloredUrl == null -> "Colored version upload failed"
                    else -> "B&W version upload failed"
                }
                UploadResult(coloredUrl, bwUrl, logoUrl, null, errorMsg)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Firebase error: ${e.message}", e)
            UploadResult(null, null, null, null, "Firebase error", e.stackTraceToString().take(500))
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────────────────────────────

    private suspend fun uploadHtmlPage(
        baseName: String,
        coloredUrl: String,
        bwUrl: String,
        logoUrl: String?,
        timestamp: Long
    ): String? {
        val createdSeconds = timestamp / 1000
        val htmlContent = DownloadPageGenerator.createDownloadPageHTML(
            coloredUrl, bwUrl, logoUrl, createdSeconds
        )
        return try {
            firebaseHelper.uploadHTML(htmlContent, fileName = "${baseName}_downloads.html")
        } catch (e: Exception) {
            Log.e(TAG, "HTML upload failed, using direct image link: ${e.message}")
            coloredUrl // Fallback to direct image link
        }
    }

    private fun buildErrorDetail(
        coloredUrl: String?, coloredError: String?,
        bwUrl: String?, bwError: String?,
        logoUrl: String?, logoError: String?
    ): String {
        val parts = mutableListOf<String>()
        if (coloredUrl == null && coloredError != null) parts.add("COLORED:\n$coloredError")
        if (bwUrl == null && bwError != null) parts.add("B&W:\n$bwError")
        if (logoUrl == null && logoError != null) parts.add("LOGO:\n$logoError")
        return parts.joinToString("\n\n---\n\n").ifEmpty { "No detail returned" }
    }
}
