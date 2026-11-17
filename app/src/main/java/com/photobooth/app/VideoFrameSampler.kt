package com.photobooth.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File

/** Pulls evenly spaced frames from a short capture clip or a JPEG sequence folder. */
object VideoFrameSampler {

    fun sample(path: String, count: Int, maxSide: Int): List<Bitmap> {
        if (path.isBlank()) return emptyList()
        val file = File(path)
        if (!file.exists()) return emptyList()
        if (file.isDirectory) return sampleDirectory(file, count, maxSide)
        return sampleVideo(file, count, maxSide)
    }

    private fun sampleDirectory(dir: File, count: Int, maxSide: Int): List<Bitmap> {
        val files = dir.listFiles { f ->
            f.isFile && f.extension.lowercase() in setOf("jpg", "jpeg", "png")
        }?.sortedBy { it.name }.orEmpty()
        if (files.isEmpty()) return emptyList()
        val n = count.coerceAtLeast(1)
        val chosen = if (files.size <= n) {
            files
        } else {
            (0 until n).map { i -> files[i * (files.size - 1) / (n - 1)] }
        }
        return chosen.mapNotNull { src ->
            val decoded = BitmapFactory.decodeFile(src.absolutePath) ?: return@mapNotNull null
            scale(BitmapUtils.ensurePortrait(decoded), maxSide)
        }
    }

    private fun sampleVideo(file: File, count: Int, maxSide: Int): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val n = count.coerceAtLeast(1)
            val indexed = if (Build.VERSION.SDK_INT >= 28) {
                val frameCount = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT,
                )?.toIntOrNull() ?: 0
                if (frameCount >= 2) {
                    (0 until n).mapNotNull { i ->
                        val idx = if (n == 1) 0 else i * (frameCount - 1) / (n - 1)
                        val frame = try {
                            retriever.getFrameAtIndex(idx)
                        } catch (_: Exception) {
                            null
                        } ?: return@mapNotNull null
                        scale(BitmapUtils.ensurePortrait(frame), maxSide)
                    }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }
            if (indexed.size >= 2) return indexed
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            (0 until n).mapNotNull { i ->
                val timeUs = if (durationMs <= 0L || n == 1) {
                    0L
                } else {
                    durationMs * 1000L * i / (n - 1)
                }
                val frame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: return@mapNotNull null
                scale(BitmapUtils.ensurePortrait(frame), maxSide)
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun scale(src: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (maxSide <= 0 || longest <= maxSide) return src
        val scale = maxSide.toFloat() / longest
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val out = Bitmap.createScaledBitmap(src, w, h, true)
        if (out !== src) src.recycle()
        return out
    }
}
