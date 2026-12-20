package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.os.Build
import android.view.View
import android.widget.ImageView
import android.widget.VideoView
import java.io.File

/** Applies the home splash (still / GIF / video) to ImageView + optional VideoView. */
object HomeSplashMedia {

    fun apply(
        context: Context,
        imageView: ImageView,
        videoView: VideoView?,
        fallbackRes: Int = R.drawable.splash_home,
    ) {
        val media = EditedDefaultBackgrounds.resolveHomeMedia(context)
        when {
            media.path != null && media.type == EditedDefaultBackgrounds.TYPE_VIDEO -> {
                if (videoView == null) {
                    showStill(imageView, videoView, media.path, fallbackRes)
                    return
                }
                imageView.visibility = View.GONE
                videoView.visibility = View.VISIBLE
                try {
                    videoView.setVideoPath(media.path)
                    videoView.setOnPreparedListener { mp ->
                        mp.isLooping = true
                        videoView.start()
                    }
                    videoView.setOnCompletionListener { videoView.start() }
                    videoView.setOnErrorListener { _, _, _ ->
                        showStill(imageView, videoView, null, fallbackRes)
                        true
                    }
                } catch (_: Exception) {
                    showStill(imageView, videoView, null, fallbackRes)
                }
            }
            media.path != null && media.type == EditedDefaultBackgrounds.TYPE_GIF -> {
                videoView?.visibility = View.GONE
                videoView?.stopPlayback()
                imageView.visibility = View.VISIBLE
                if (!applyAnimatedGif(imageView, media.path)) {
                    showStill(imageView, videoView, media.path, fallbackRes)
                }
            }
            media.path != null -> showStill(imageView, videoView, media.path, fallbackRes)
            else -> showStill(imageView, videoView, null, fallbackRes)
        }
    }

    fun thumbnail(context: Context, path: String, type: String, reqW: Int, reqH: Int): Bitmap? {
        return try {
            when (type) {
                EditedDefaultBackgrounds.TYPE_VIDEO -> {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(path)
                        r.getFrameAtTime(0L)
                    } finally {
                        try { r.release() } catch (_: Exception) { }
                    }
                }
                EditedDefaultBackgrounds.TYPE_GIF -> {
                    if (Build.VERSION.SDK_INT >= 28) {
                        val source = ImageDecoder.createSource(File(path))
                        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            decoder.isMutableRequired = false
                        }
                    } else {
                        BitmapFactory.decodeFile(path)
                    }
                }
                else -> decodeSampled(path, reqW, reqH)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun applyAnimatedGif(imageView: ImageView, path: String): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        return try {
            val source = ImageDecoder.createSource(File(path))
            val drawable = ImageDecoder.decodeDrawable(source)
            imageView.setImageDrawable(drawable)
            if (drawable is AnimatedImageDrawable) drawable.start()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun showStill(
        imageView: ImageView,
        videoView: VideoView?,
        path: String?,
        fallbackRes: Int,
    ) {
        try { videoView?.stopPlayback() } catch (_: Exception) { }
        videoView?.visibility = View.GONE
        imageView.visibility = View.VISIBLE
        if (!path.isNullOrBlank()) {
            val bmp = BitmapFactory.decodeFile(path)
            if (bmp != null) {
                imageView.setImageBitmap(bmp)
                return
            }
        }
        imageView.setImageResource(fallbackRes)
    }

    private fun decodeSampled(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        val w = bounds.outWidth.coerceAtLeast(1)
        val h = bounds.outHeight.coerceAtLeast(1)
        while (w / sample > reqWidth * 2 || h / sample > reqHeight * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) }
        return BitmapFactory.decodeFile(path, opts)
    }
}
