package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.util.Log

/**
 * Builds the frames for the download page's "GIF / Boomerang" and "Loop" extras and hands them to
 * [QrUploadQueue] (the upload worker encodes + uploads the actual GIFs in the background).
 *
 * - Boomerang: the guest's photos played forward then back (or, for a single photo, its recorded clip).
 * - Loop: the recorded clips of every photo played side by side in the chosen layout.
 */
object MotionFrameBuilder {
    private const val TAG = "MotionFrameBuilder"
    private const val MAX_SIDE = 960
    private const val CLIP_SAMPLES = 12

    /** Capture grabs a frame every 160 ms, so 16 cs plays the clip back in real time. */
    private const val CLIP_DELAY_CS = 16
    private const val STILL_DELAY_CS = 45
    private const val SELPHY_DPI = 150

    class Request(
        val photoPaths: List<String>,
        val clipPaths: List<String>,
        val layoutMode: String,
        val mirror: Boolean,
        /** > 0 when the booth is in a Canon Selphy layout; the Selphy template is used for the loop. */
        val selphyTemplateId: Int,
        val wantBoomerang: Boolean,
        val wantLoop: Boolean,
        val selphyFilter: (Bitmap) -> Bitmap = { it },
        /**
         * Receipt mode: renders one frame with the booth's real receipt design (same as the colored copy).
         * Gets one upright, un-mirrored bitmap per photo (in order). Null/failed → plain grid fallback.
         */
        val receiptComposer: ((List<Bitmap>) -> Bitmap?)? = null,
    )

    /** Blocking and heavy — call off the main thread. Never throws. */
    fun build(context: Context, sessionId: String, req: Request) {
        val app = context.applicationContext
        val photos = req.photoPaths.filter { it.isNotBlank() }
        if (photos.isEmpty()) return
        if (req.wantLoop) {
            try {
                buildLoop(app, sessionId, req, photos)
            } catch (t: Throwable) {
                Log.w(TAG, "Loop frames failed: ${t.message}", t)
            }
        }
        if (req.wantBoomerang) {
            try {
                buildBoomerang(app, sessionId, req, photos)
            } catch (t: Throwable) {
                Log.w(TAG, "Boomerang frames failed: ${t.message}", t)
            }
        }
    }

    // ---------------------------------------------------------------- loop

    private fun buildLoop(context: Context, sessionId: String, req: Request, photos: List<String>) {
        val clips = photos.indices.map { i ->
            VideoFrameSampler.sample(req.clipPaths.getOrNull(i).orEmpty(), CLIP_SAMPLES, MAX_SIDE)
        }
        val motion = clips.indices.filter { clips[it].size >= 2 }
        if (motion.isEmpty()) return
        val steps = motion.minOf { clips[it].size }

        // Photos without a clip hold their still for the whole loop.
        val stills = photos.indices.map { i ->
            if (clips[i].size >= 2) null else decodeStill(photos[i])
        }

        val frames = ArrayList<Bitmap>(steps)
        for (t in 0 until steps) {
            val anyMotion = pick(clips[motion.first()], t, steps)
            // One source per photo, in order; a photo whose clip/still is missing borrows a motion frame.
            val sources = photos.indices.map { i ->
                (if (clips[i].size >= 2) pick(clips[i], t, steps) else stills[i]) ?: anyMotion
            }
            val frame = if (req.selphyTemplateId > 0) {
                composeSelphy(context, req, sources)
            } else {
                val designed = try {
                    req.receiptComposer?.invoke(sources)
                } catch (e: Throwable) {
                    Log.w(TAG, "Receipt loop frame failed: ${e.message}")
                    null
                }
                designed ?: composeGrid(sources.map { orientForReceipt(it, req) }, req.layoutMode)
            }
            frames.add(frame)
        }
        QrUploadQueue.saveMotionFrames(context, sessionId, "loop", frames, CLIP_DELAY_CS)
        frames.forEach { if (!it.isRecycled) it.recycle() }
    }

    private fun composeSelphy(context: Context, req: Request, sources: List<Bitmap>): Bitmap {
        val id = req.selphyTemplateId
        val need = CanonSelphyLayoutRegistry.photoCount(context, id).coerceAtLeast(1)
        val padded: List<Bitmap?> = (0 until need).map { i -> sources.getOrNull(i)?.let(req.selphyFilter) }
        val fallback = padded.firstOrNull { it != null } ?: sources.first()
        return CanonSelphyTemplateCompositor.compose(
            context,
            id,
            SELPHY_DPI,
            padded,
            fallback,
            BitmapUtils::cropCenterToAspect,
            mirrorPhotosHorizontally = req.mirror,
            pageBackgroundColor = SelphyCustomTemplateStore.activeDesignBackgroundColor(context, id),
            beforeDrawPhotos = { c, pw, ph ->
                SelphyCustomTemplateStore.drawOverlayLayers(
                    context, c, id, pw, ph, behindPhotosOnly = true, includePrintOnly = true,
                )
            },
            afterDrawPhotos = { c, pw, ph ->
                SelphyCustomTemplateStore.drawOverlayLayers(
                    context, c, id, pw, ph, behindPhotosOnly = false, includePrintOnly = true,
                )
            },
        )
    }

    /** Fallback only (used if the receipt design can't be rendered): plain white sheet in the booth layout. */
    private fun composeGrid(sources: List<Bitmap>, layoutMode: String): Bitmap {
        val (cols, rows) = when (layoutMode) {
            "2x2", "classic4" -> 2 to 2
            "trio" -> 1 to 3
            "duo" -> 1 to 2
            "4x2" -> 2 to 4
            else -> 1 to 1
        }
        val cellW = if (cols == 1) 400 else 280
        val cellH = cellW * 11 / 8
        val gutter = 10
        val pad = 18
        val w = pad * 2 + cols * cellW + (cols - 1) * gutter
        val h = pad * 2 + rows * cellH + (rows - 1) * gutter
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        var i = 0
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val src = sources.getOrNull(i) ?: sources.last()
                i++
                val fitted = BitmapUtils.scaleCenterCropToSize(src, cellW, cellH)
                canvas.drawBitmap(fitted, (pad + c * (cellW + gutter)).toFloat(), (pad + r * (cellH + gutter)).toFloat(), null)
            }
        }
        return out
    }

    // ----------------------------------------------------------- boomerang

    private fun buildBoomerang(context: Context, sessionId: String, req: Request, photos: List<String>) {
        val distinct = photos.distinct()
        val frames: List<Bitmap>
        val delay: Int
        if (distinct.size >= 2) {
            frames = distinct.mapNotNull { decodeStill(it) }.map { orient(it, req) }
            delay = STILL_DELAY_CS
        } else {
            val clip = VideoFrameSampler.sample(req.clipPaths.firstOrNull().orEmpty(), CLIP_SAMPLES, MAX_SIDE)
            if (clip.size < 2) return
            frames = clip.map { orient(it, req) }
            delay = CLIP_DELAY_CS
        }
        QrUploadQueue.saveMotionFrames(context, sessionId, "gif", frames, delay)
        frames.forEach { if (!it.isRecycled) it.recycle() }
    }

    // -------------------------------------------------------------- helpers

    private fun decodeStill(path: String): Bitmap? = BitmapUtils.decodeBitmapWithExifOrientation(
        path,
        mirrorHorizontally = false,
        globalMirror = false,
        maxSide = MAX_SIDE,
    )

    private fun pick(list: List<Bitmap>, t: Int, steps: Int): Bitmap {
        if (steps <= 1 || list.size == 1) return list.first()
        return list[t * (list.size - 1) / (steps - 1)]
    }

    /** Receipt photos: solo stills are shown mirrored unless MIRROR is on; grid cells follow MIRROR only. */
    private fun receiptFlip(req: Request): Boolean =
        if (req.layoutMode == "single") !req.mirror else req.mirror

    private fun orientForReceipt(src: Bitmap, req: Request): Bitmap =
        if (receiptFlip(req)) flip(src) else src

    private fun orient(src: Bitmap, req: Request): Bitmap =
        if (req.selphyTemplateId > 0) {
            val filtered = req.selphyFilter(src)
            if (req.mirror) flip(filtered) else filtered
        } else {
            orientForReceipt(src, req)
        }

    private fun flip(src: Bitmap): Bitmap {
        val matrix = Matrix().apply { preScale(-1f, 1f) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }
}
