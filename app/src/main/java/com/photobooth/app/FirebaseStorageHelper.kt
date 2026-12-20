package com.photobooth.app

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.*
import com.google.firebase.storage.StorageMetadata
import com.google.firebase.storage.UploadTask

class FirebaseStorageHelper {
    private val storage = FirebaseStorage.getInstance()
    private val storageRef = storage.reference
    
    // Custom domain configuration - set this to your custom domain
    // Example: "https://photos.yourdomain.com" or "https://cdn.yourdomain.com"
    // Leave as null to use Firebase Storage URLs directly
    private val customDomain: String? = BuildConfig.FIREBASE_CUSTOM_DOMAIN.ifBlank { null }
    
    init {
        Log.d("FirebaseStorageHelper", "Initialized with customDomain: $customDomain")
    }
    
    /**
     * Transforms a Firebase Storage URL to use a custom domain if configured
     */
    private fun transformUrl(firebaseUrl: String): String {
        Log.d("FirebaseStorageHelper", "transformUrl called with customDomain: $customDomain")
        Log.d("FirebaseStorageHelper", "Original URL: $firebaseUrl")
        
        if (customDomain == null) {
            Log.w("FirebaseStorageHelper", "customDomain is null, returning original URL")
            return firebaseUrl
        }
        
        // Extract the file path from Firebase URL
        // Firebase URLs look like: https://firebasestorage.googleapis.com/v0/b/bucket/o/path%2Fto%2Ffile.jpg?alt=media&token=...
        try {
            val url = java.net.URL(firebaseUrl)
            val path = url.path
            val query = url.query
            
            Log.d("FirebaseStorageHelper", "Parsed path: $path, query: $query")
            
            // Verify this is a Firebase Storage URL (has alt=media in query)
            if (query == null || !query.contains("alt=media")) {
                Log.w("FirebaseStorageHelper", "URL doesn't appear to be a Firebase Storage URL (missing alt=media)")
                return firebaseUrl
            }
            
            // Extract the file path after /o/
            // Path format: /v0/b/bucket-name/o/encoded-path
            val pathMatch = Regex("/o/(.+)$").find(path)
            if (pathMatch != null) {
                val filePath = pathMatch.groupValues[1]
                Log.d("FirebaseStorageHelper", "Extracted filePath: $filePath")
                
                // Decode URL encoding
                val decodedPath = java.net.URLDecoder.decode(filePath, "UTF-8")
                Log.d("FirebaseStorageHelper", "Decoded path: $decodedPath")
                
                // Build custom domain URL
                val customUrl = if (customDomain.endsWith("/")) {
                    "$customDomain$decodedPath"
                } else {
                    "$customDomain/$decodedPath"
                }
                
                Log.d("FirebaseStorageHelper", "Transformed URL: $firebaseUrl -> $customUrl")
                return customUrl
            } else {
                Log.w("FirebaseStorageHelper", "Could not extract path from Firebase URL: $path (regex /o/(.+)$ did not match)")
            }
        } catch (e: Exception) {
            Log.e("FirebaseStorageHelper", "Failed to transform URL: ${e.message}", e)
            e.printStackTrace()
        }
        
        // Fallback to original URL if transformation fails
        Log.w("FirebaseStorageHelper", "Transformation failed, returning original URL")
        return firebaseUrl
    }
    
    /**
     * Callback interface for upload progress
     */
    interface UploadProgressCallback {
        fun onProgress(progress: Int) // Progress from 0-100
    }
    
    /**
     * Uploads a bitmap to Firebase Storage
     * @param bitmap The image bitmap to upload
     * @param progressCallback Optional callback for upload progress (0-100)
     * @param fileName Optional custom filename (without path prefix). If null, auto-generates.
     * @return The download URL of the uploaded image, or null if upload failed
     */
    suspend fun uploadImage(bitmap: Bitmap, progressCallback: UploadProgressCallback? = null, fileName: String? = null): String? {
        return withContext(Dispatchers.IO) {
            try {
                Log.d("FirebaseStorageHelper", "Starting upload...")
                // Upload at 100% quality, no resizing
                // Convert bitmap to byte array - use PNG if filename ends with .png, otherwise JPEG
                val outputStream = ByteArrayOutputStream()
                val usePNG = fileName?.endsWith(".png", ignoreCase = true) == true
                if (usePNG) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                } else {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 100, outputStream)
                }
                val imageBytes = outputStream.toByteArray()
                outputStream.close()
                
                Log.d("FirebaseStorageHelper", "Uploading image: ${imageBytes.size / 1024}KB")
                
                // Create a unique filename with timestamp or use provided filename
                val finalFileName = fileName ?: "photobooth/photo_${System.currentTimeMillis()}.jpg"
                val filePath = if (finalFileName.startsWith("photobooth/")) finalFileName else "photobooth/$finalFileName"
                val imageRef: StorageReference = storageRef.child(filePath)
                
                // Upload the image with progress tracking
                Log.d("FirebaseStorageHelper", "Starting upload to: $filePath")
                val uploadTask = imageRef.putBytes(imageBytes)
                
                // Add progress listener if callback provided
                progressCallback?.let { callback ->
                    uploadTask.addOnProgressListener { taskSnapshot ->
                        val totalBytes = taskSnapshot.totalByteCount
                        val transferredBytes = taskSnapshot.bytesTransferred
                        if (totalBytes > 0) {
                            val progress = ((100.0 * transferredBytes / totalBytes).toInt()).coerceIn(0, 100)
                            callback.onProgress(progress)
                        }
                    }
                }
                
                Log.d("FirebaseStorageHelper", "Waiting for upload to complete...")
                val snapshot = uploadTask.await()
                Log.d("FirebaseStorageHelper", "Upload task completed, getting download URL...")
                
                // Get the download URL from the reference
                val downloadUrl = imageRef.downloadUrl.await()
                val firebaseUrl = downloadUrl.toString()
                val url = transformUrl(firebaseUrl)
                
                Log.d("FirebaseStorageHelper", "Upload successful: $url (${imageBytes.size / 1024}KB)")
                url
            } catch (e: Exception) {
                Log.e("FirebaseStorageHelper", "Upload failed: ${e.message}", e)
                Log.e("FirebaseStorageHelper", "Exception type: ${e.javaClass.simpleName}")
                e.printStackTrace()
                null
            }
        }
    }
    
    /**
     * Uploads a video file to Firebase Storage
     * @param videoFile The video file to upload
     * @param progressCallback Optional callback for upload progress (0-100)
     * @param fileName Optional custom filename (without path prefix). If null, auto-generates.
     * @return The download URL of the uploaded video, or null if upload failed
     */
    suspend fun uploadVideo(videoFile: File, progressCallback: UploadProgressCallback? = null, fileName: String? = null): String? {
        return withContext(Dispatchers.IO) {
            try {
                Log.d("FirebaseStorageHelper", "Starting video upload...")
                
                val fileBytes = videoFile.readBytes()
                Log.d("FirebaseStorageHelper", "Uploading video: ${fileBytes.size / 1024}KB")
                
                // Create a unique filename with timestamp or use provided filename
                val finalFileName = fileName ?: "photobooth/video_${System.currentTimeMillis()}.mp4"
                val filePath = if (finalFileName.startsWith("photobooth/")) finalFileName else "photobooth/$finalFileName"
                val videoRef: StorageReference = storageRef.child(filePath)
                
                // Upload the video with progress tracking
                Log.d("FirebaseStorageHelper", "Starting upload to: $filePath")
                val contentType = when {
                    finalFileName.endsWith(".gif", ignoreCase = true) -> "image/gif"
                    finalFileName.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
                    else -> "application/octet-stream"
                }
                val metadata = StorageMetadata.Builder().setContentType(contentType).build()
                val uploadTask = videoRef.putBytes(fileBytes, metadata)
                
                // Add progress listener if callback provided
                progressCallback?.let { callback ->
                    uploadTask.addOnProgressListener { taskSnapshot ->
                        val totalBytes = taskSnapshot.totalByteCount
                        val transferredBytes = taskSnapshot.bytesTransferred
                        if (totalBytes > 0) {
                            val progress = ((100.0 * transferredBytes / totalBytes).toInt()).coerceIn(0, 100)
                            callback.onProgress(progress)
                        }
                    }
                }
                
                Log.d("FirebaseStorageHelper", "Waiting for upload to complete...")
                val snapshot = uploadTask.await()
                Log.d("FirebaseStorageHelper", "Upload task completed, getting download URL...")
                
                // Get the download URL from the reference
                val downloadUrl = videoRef.downloadUrl.await()
                val firebaseUrl = downloadUrl.toString()
                val url = transformUrl(firebaseUrl)
                
                Log.d("FirebaseStorageHelper", "Upload successful: $url (${fileBytes.size / 1024}KB)")
                url
            } catch (e: Exception) {
                Log.e("FirebaseStorageHelper", "Video upload failed: ${e.message}", e)
                Log.e("FirebaseStorageHelper", "Exception type: ${e.javaClass.simpleName}")
                e.printStackTrace()
                null
            }
        }
    }
    
    /**
     * Uploads an HTML file (as string) to Firebase Storage
     * @param htmlContent The HTML content as a string
     * @param fileName Optional custom filename (without path prefix). If null, auto-generates.
     * @return The download URL of the uploaded HTML file, or null if upload failed
     */
    suspend fun uploadHTML(htmlContent: String, fileName: String? = null): String? {
        return withContext(Dispatchers.IO) {
            try {
                Log.d("FirebaseStorageHelper", "Starting HTML upload...")
                
                val htmlBytes = htmlContent.toByteArray(Charsets.UTF_8)
                Log.d("FirebaseStorageHelper", "Uploading HTML: ${htmlBytes.size} bytes")
                
                // Create a unique filename with timestamp or use provided filename
                val finalFileName = fileName ?: "photobooth/page_${System.currentTimeMillis()}.html"
                val filePath = if (finalFileName.startsWith("photobooth/")) finalFileName else "photobooth/$finalFileName"
                val htmlRef: StorageReference = storageRef.child(filePath)
                
                // Upload the HTML
                Log.d("FirebaseStorageHelper", "Starting upload to: $filePath")
                val uploadTask = htmlRef.putBytes(htmlBytes)
                
                Log.d("FirebaseStorageHelper", "Waiting for upload to complete...")
                val snapshot = uploadTask.await()
                Log.d("FirebaseStorageHelper", "Upload task completed, getting download URL...")
                
                // Get the download URL from the reference
                val downloadUrl = htmlRef.downloadUrl.await()
                val firebaseUrl = downloadUrl.toString()
                val url = transformUrl(firebaseUrl)
                
                Log.d("FirebaseStorageHelper", "HTML upload successful: $url")
                url
            } catch (e: Exception) {
                Log.e("FirebaseStorageHelper", "HTML upload failed: ${e.message}", e)
                e.printStackTrace()
                null
            }
        }
    }
    
    /**
     * Uploads raw bytes to an exact path under `photobooth/` with an explicit content type.
     * Throws on failure so callers (e.g. the background queue) can retry.
     * @return The (custom-domain-transformed) download URL.
     */
    suspend fun uploadBytesAt(
        path: String,
        bytes: ByteArray,
        contentType: String,
        onProgress: ((done: Long, total: Long) -> Unit)? = null,
    ): String =
        withContext(Dispatchers.IO) {
            val filePath = if (path.startsWith("photobooth/")) path else "photobooth/$path"
            val ref = storageRef.child(filePath)
            val metadata = StorageMetadata.Builder()
                .setContentType(contentType)
                .setCacheControl("no-cache")
                .build()
            val task = ref.putBytes(bytes, metadata)
            if (onProgress != null) {
                task.addOnProgressListener { snap -> onProgress(snap.bytesTransferred, snap.totalByteCount) }
            }
            task.await()
            transformUrl(ref.downloadUrl.await().toString())
        }

    /**
     * Deletes an image from Firebase Storage
     */
    suspend fun deleteImage(fileName: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val imageRef = storageRef.child(fileName)
                imageRef.delete().await()
                true
            } catch (e: Exception) {
                Log.e("FirebaseStorageHelper", "Delete failed", e)
                false
            }
        }
    }
}

