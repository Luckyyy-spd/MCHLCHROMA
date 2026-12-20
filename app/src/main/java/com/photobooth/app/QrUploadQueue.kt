package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Instant-QR upload queue.
 *
 * The QR encodes a link the app picks up front (`<base>/p/<sessionId>`), so it can be shown and
 * printed immediately — even offline. Photos are saved to app storage and uploaded by
 * [QrUploadWorker] whenever the device is online; the work survives app restarts and reboots.
 *
 * Sessions upload one at a time, oldest first (a slow connection finishes each one quickly instead of
 * splitting bandwidth across all of them). Each session goes live as soon as its photos are up; the
 * GIF / loop extras follow and are added to the page afterwards.
 *
 * Progress and errors of every session are kept in its `meta.json` and shown on the "Upload queue" screen.
 */
object QrUploadQueue {
    private const val TAG = "QrUploadQueue"
    private const val QUEUE_DIR = "qr_upload_queue"
    private const val CHAIN_NAME = "qr_upload_chain"
    const val COLORED_FILE = "colored.jpg"
    const val LOGO_FILE = "logo.png"
    const val META_FILE = "meta.json"
    private const val MOTION_PENDING_FILE = "motion.pending"
    private const val MOTION_DELAY_FILE = "delay.txt"
    private const val ID_ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"

    /** Tries (with growing pauses of 20 s, 40 s, ...) before a session is parked until the next retry. */
    const val MAX_ATTEMPTS = 6

    private val random = SecureRandom()

    fun workTag(sessionId: String) = "qr_$sessionId"

    /** Short, URL-safe, unguessable id (keeps the QR small). */
    fun newSessionId(): String {
        val ts = System.currentTimeMillis().toString(36)
        val suffix = (1..6).map { ID_ALPHABET[random.nextInt(ID_ALPHABET.length)] }.joinToString("")
        return "$ts$suffix"
    }

    fun publicLink(context: Context, sessionId: String): String {
        val configured = BuildConfig.QR_LINK_BASE.trim()
        val base = if (configured.isNotEmpty()) {
            configured
        } else {
            val projectId = try {
                FirebaseApp.getInstance().options.projectId
            } catch (_: Exception) {
                null
            } ?: FirebaseApp.initializeApp(context)?.options?.projectId
            "https://$projectId.web.app/p/"
        }
        return if (base.endsWith("/")) "$base$sessionId" else "$base/$sessionId"
    }

    private fun root(context: Context) = File(context.filesDir, QUEUE_DIR)

    fun sessionDir(context: Context, sessionId: String): File = File(root(context), sessionId)

    /**
     * Persists the photo for upload and schedules the background job. Blocking — call off the main thread.
     *
     * With [deferUpload] the job is NOT scheduled yet: the caller is about to add GIF/loop frames with
     * [saveMotionFrames] and must then call [finishMotion] (which schedules the upload).
     */
    fun enqueue(context: Context, sessionId: String, colored: Bitmap, logo: Bitmap?, deferUpload: Boolean = false) {
        val dir = sessionDir(context, sessionId).apply { mkdirs() }
        FileOutputStream(File(dir, COLORED_FILE)).use { colored.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        if (logo != null) {
            FileOutputStream(File(dir, LOGO_FILE)).use { logo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        File(dir, META_FILE).writeText(
            JSONObject()
                .put("createdSeconds", System.currentTimeMillis() / 1000)
                .put("state", if (deferUpload) STATE_PREPARING else STATE_QUEUED)
                .put("step", if (deferUpload) "Preparing GIFs" else "Waiting in line")
                .put("attempts", 0)
                .put("updatedAt", System.currentTimeMillis())
                .toString()
        )
        if (deferUpload) {
            File(dir, MOTION_PENDING_FILE).writeText("1")
        } else {
            schedule(context, sessionId)
        }
    }

    /** Saves frames for the boomerang ("gif") or "loop" GIF; the worker encodes + uploads them. */
    fun saveMotionFrames(context: Context, sessionId: String, kind: String, frames: List<Bitmap>, delayCs: Int) {
        if (frames.size < 2) return
        val dir = File(sessionDir(context, sessionId), "${kind}_frames")
        dir.deleteRecursively()
        dir.mkdirs()
        frames.forEachIndexed { i, bmp ->
            FileOutputStream(File(dir, "%02d.jpg".format(i))).use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        }
        File(dir, MOTION_DELAY_FILE).writeText(delayCs.toString())
    }

    /** Motion frames are ready (or giving up): lets the upload job run. */
    fun finishMotion(context: Context, sessionId: String) {
        val dir = sessionDir(context, sessionId)
        if (!File(dir, COLORED_FILE).exists()) return
        File(dir, MOTION_PENDING_FILE).delete()
        schedule(context, sessionId)
    }

    class MotionFrames(val frames: List<Bitmap>, val delayCs: Int)

    fun loadMotionFrames(sessionDir: File, kind: String): MotionFrames? {
        val dir = File(sessionDir, "${kind}_frames")
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("jpg", true) }?.sortedBy { it.name }.orEmpty()
        if (files.size < 2) return null
        val frames = files.mapNotNull { decode(it) }
        if (frames.size < 2) return null
        val delay = runCatching { File(dir, MOTION_DELAY_FILE).readText().trim().toInt() }.getOrDefault(12)
        return MotionFrames(frames, delay)
    }

    // ---------------------------------------------------------------- scheduling

    private fun schedule(context: Context, sessionId: String) {
        val dir = sessionDir(context, sessionId)
        MetaStore.update(dir) {
            if (optString("state") != STATE_UPLOADING) {
                put("state", STATE_QUEUED)
                put("step", "Waiting in line")
            }
        }
        val request = OneTimeWorkRequestBuilder<QrUploadWorker>()
            .setInputData(workDataOf(QrUploadWorker.KEY_SESSION_ID to sessionId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .addTag(QrUploadWorker.TAG_QR_UPLOAD)
            .addTag(workTag(sessionId))
            .build()
        // One chain: sessions upload strictly one after another, oldest first.
        WorkManager.getInstance(context.applicationContext)
            .beginUniqueWork(CHAIN_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
            .enqueue()
        Log.d(TAG, "Queued QR upload $sessionId")
    }

    private fun isScheduled(context: Context, sessionId: String): Boolean = try {
        WorkManager.getInstance(context.applicationContext)
            .getWorkInfosByTag(workTag(sessionId)).get()
            .any { !it.state.isFinished }
    } catch (_: Exception) {
        false
    }

    /**
     * Makes sure every session still on disk has live work: called when the app starts, when the
     * connection comes back, and from the queue screen. Safe to call repeatedly; blocking.
     */
    fun kick(context: Context) {
        val sessions = root(context).listFiles()
            ?.filter { File(it, COLORED_FILE).exists() && !File(it, MOTION_PENDING_FILE).exists() }
            ?.sortedBy { it.name }
            .orEmpty()
        sessions.forEach { if (!isScheduled(context, it.name)) schedule(context, it.name) }
    }

    /** App start: anything left half-prepared (app died while building GIFs) just uploads as is. */
    fun resumePending(context: Context) {
        root(context).listFiles()?.forEach { File(it, MOTION_PENDING_FILE).delete() }
        kick(context)
    }

    /** Retry one session right now (resets its attempts). Blocking. */
    fun retryNow(context: Context, sessionId: String) {
        val dir = sessionDir(context, sessionId)
        if (!File(dir, COLORED_FILE).exists()) return
        MetaStore.update(dir) {
            put("attempts", 0)
            put("lastError", "")
            put("state", STATE_QUEUED)
            put("step", "Waiting in line")
        }
        // Drops any backoff wait; later sessions are re-added by kick() below.
        WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag(workTag(sessionId))
        kick(context)
    }

    fun retryAll(context: Context) {
        root(context).listFiles()?.filter { File(it, COLORED_FILE).exists() }?.forEach { dir ->
            MetaStore.update(dir) {
                put("attempts", 0)
                put("lastError", "")
                if (optString("state") != STATE_UPLOADING) {
                    put("state", STATE_QUEUED)
                    put("step", "Waiting in line")
                }
            }
        }
        WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag(QrUploadWorker.TAG_QR_UPLOAD)
        kick(context)
    }

    /** Throws a session away (its QR will keep saying "on the way"). Blocking. */
    fun discard(context: Context, sessionId: String) {
        WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag(workTag(sessionId))
        sessionDir(context, sessionId).deleteRecursively()
        kick(context)
    }

    // ---------------------------------------------------------------- status

    const val STATE_PREPARING = "preparing"
    const val STATE_QUEUED = "queued"
    const val STATE_UPLOADING = "uploading"
    const val STATE_RETRYING = "retrying"
    const val STATE_STALLED = "stalled"

    class SessionStatus(
        val id: String,
        val createdMs: Long,
        val state: String,
        val step: String,
        val attempts: Int,
        val lastError: String,
        /** True once the guest's page is live (only extras like GIFs may still be uploading). */
        val pageReady: Boolean,
        val bytesDone: Long,
        val bytesTotal: Long,
        val sizeBytes: Long,
        val updatedMs: Long,
    )

    fun snapshot(context: Context): List<SessionStatus> =
        root(context).listFiles().orEmpty()
            .filter { File(it, COLORED_FILE).exists() }
            .map { dir ->
                val m = MetaStore.read(dir)
                val created = runCatching { dir.name.dropLast(6).toLong(36) }.getOrNull()
                    ?: (m.optLong("createdSeconds") * 1000)
                SessionStatus(
                    id = dir.name,
                    createdMs = created,
                    state = m.optString("state", STATE_QUEUED),
                    step = m.optString("step"),
                    attempts = m.optInt("attempts"),
                    lastError = m.optString("lastError"),
                    pageReady = m.optBoolean("ready"),
                    bytesDone = m.optLong("bytesDone"),
                    bytesTotal = m.optLong("bytesTotal"),
                    sizeBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                    updatedMs = m.optLong("updatedAt"),
                )
            }
            .sortedBy { it.createdMs }

    fun pendingCount(context: Context): Int =
        root(context).listFiles().orEmpty().count { File(it, COLORED_FILE).exists() }

    @Suppress("DEPRECATION")
    fun isOnline(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: Exception) {
        true
    }

    // ---------------------------------------------------------------- images

    fun toBlackAndWhite(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }

    fun decode(file: File): Bitmap? = if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
}

/** Small thread-safe reader/writer for a session's `meta.json` (cached URLs, progress, errors). */
internal object MetaStore {
    private val lock = Any()

    fun read(dir: File): JSONObject = synchronized(lock) {
        try {
            JSONObject(File(dir, QrUploadQueue.META_FILE).readText())
        } catch (_: Exception) {
            JSONObject()
        }
    }

    fun update(dir: File, block: JSONObject.() -> Unit) {
        synchronized(lock) {
            if (!dir.exists()) return
            val file = File(dir, QrUploadQueue.META_FILE)
            val meta = try {
                JSONObject(file.readText())
            } catch (_: Exception) {
                JSONObject().put("createdSeconds", System.currentTimeMillis() / 1000)
            }
            meta.block()
            meta.put("updatedAt", System.currentTimeMillis())
            val tmp = File(dir, "meta.tmp")
            try {
                tmp.writeText(meta.toString())
                if (!tmp.renameTo(file)) {
                    file.writeText(meta.toString())
                    tmp.delete()
                }
            } catch (_: Exception) {
            }
        }
    }
}

class QrUploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private var lastProgressWrite = 0L

    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(KEY_SESSION_ID) ?: return Result.success()
        val dir = QrUploadQueue.sessionDir(applicationContext, sessionId)
        // Already finished or discarded: succeed quietly so the rest of the chain keeps going.
        if (!File(dir, QrUploadQueue.COLORED_FILE).exists()) return Result.success()

        MetaStore.update(dir) {
            put("state", QrUploadQueue.STATE_UPLOADING)
            put("attempts", optInt("attempts") + 1)
            put("bytesDone", 0L)
            put("bytesTotal", 0L)
        }
        return try {
            runUpload(sessionId, dir)
            dir.deleteRecursively()
            Log.d(TAG, "Uploaded QR session $sessionId")
            Result.success()
        } catch (e: TimeoutCancellationException) {
            failed(dir, sessionId, "Timed out - connection too slow")
        } catch (e: CancellationException) {
            MetaStore.update(dir) {
                put("state", QrUploadQueue.STATE_QUEUED)
                put("step", "Interrupted - will resume")
            }
            throw e
        } catch (e: Exception) {
            failed(dir, sessionId, e.message ?: e::class.java.simpleName)
        }
    }

    private fun failed(dir: File, sessionId: String, reason: String): Result {
        val message = reason.take(200)
        Log.w(TAG, "QR upload $sessionId failed (attempt ${runAttemptCount + 1}): $message")
        val lastTry = runAttemptCount + 1 >= QrUploadQueue.MAX_ATTEMPTS
        val pageIsLive = MetaStore.read(dir).optBoolean("ready")
        return when {
            lastTry && pageIsLive -> {
                // Guest already has their photos; only the GIF extras were left. Not worth keeping.
                dir.deleteRecursively()
                Result.success()
            }
            lastTry -> {
                // Park it (stays on the queue screen, retried when the connection returns) so the
                // sessions behind it can upload.
                MetaStore.update(dir) {
                    put("state", QrUploadQueue.STATE_STALLED)
                    put("lastError", message)
                    put("step", "Stopped after ${QrUploadQueue.MAX_ATTEMPTS} tries")
                }
                Result.success()
            }
            else -> {
                MetaStore.update(dir) {
                    put("state", QrUploadQueue.STATE_RETRYING)
                    put("lastError", message)
                    put("step", "Retrying...")
                }
                Result.retry()
            }
        }
    }

    private suspend fun runUpload(sessionId: String, dir: File) {
        val metaFile = MetaStore.read(dir)
        val createdSeconds = metaFile.optLong("createdSeconds", System.currentTimeMillis() / 1000)

        // ---- Phase 1: photos + page. After this the guest's QR link works. ----
        if (!MetaStore.read(dir).optBoolean("ready")) {
            val colored = QrUploadQueue.decode(File(dir, QrUploadQueue.COLORED_FILE))
                ?: throw IllegalStateException("Saved photo is missing")
            val coloredUrl = cachedUrl(dir, "coloredUrl", "Uploading colored photo") {
                uploadImage(dir, colored, "${sessionId}_colored", "sessions/$sessionId/colored.jpg", png = false)
            }
            val bwUrl = cachedUrl(dir, "bwUrl", "Uploading black & white photo") {
                val bw = QrUploadQueue.toBlackAndWhite(colored)
                try {
                    uploadImage(dir, bw, "${sessionId}_bw", "sessions/$sessionId/bw.jpg", png = false)
                } finally {
                    if (!bw.isRecycled) bw.recycle()
                }
            }
            val logoUrl = QrUploadQueue.decode(File(dir, QrUploadQueue.LOGO_FILE))?.let { logo ->
                runCatching {
                    cachedUrl(dir, "logoUrl", "Uploading logo") {
                        uploadImage(dir, logo, "${sessionId}_logo", "sessions/$sessionId/logo.png", png = true)
                    }
                }.getOrNull()
            }
            if (!colored.isRecycled) colored.recycle()

            val pageUrl = publishPage(dir, sessionId, createdSeconds, coloredUrl, bwUrl, logoUrl, null, null, "Publishing page")
            MetaStore.update(dir) {
                put("ready", true)
                put("pageUrl", pageUrl)
                put("lastError", "")
            }
        }

        // ---- Phase 2: GIF / loop extras, added to the already-live page. ----
        val hasMotion = File(dir, "gif_frames").exists() || File(dir, "loop_frames").exists()
        if (hasMotion && !MetaStore.read(dir).optBoolean("motionDone")) {
            val gifUrl = motionUrl(dir, "gif", "gifUrl", "boomerang.gif", pingPong = true, label = "Uploading GIF")
            val loopUrl = motionUrl(dir, "loop", "loopUrl", "loop.gif", pingPong = false, label = "Uploading loop")
            if (gifUrl != null || loopUrl != null) {
                val m = MetaStore.read(dir)
                val logoUrl = m.optString("logoUrl").takeIf { it.isNotBlank() }
                publishPage(
                    dir, sessionId, createdSeconds,
                    m.optString("coloredUrl"), m.optString("bwUrl"), logoUrl, gifUrl, loopUrl,
                    "Adding GIFs to the page",
                )
            }
            MetaStore.update(dir) { put("motionDone", true) }
        }
    }

    /** Writes the download page, then the ready marker (written last: its presence flips the landing page). */
    private suspend fun publishPage(
        dir: File,
        sessionId: String,
        createdSeconds: Long,
        coloredUrl: String,
        bwUrl: String,
        logoUrl: String?,
        gifUrl: String?,
        loopUrl: String?,
        label: String,
    ): String {
        setStep(dir, label)
        val html = DownloadPageGenerator.createDownloadPageHTML(
            coloredUrl, bwUrl, logoUrl, createdSeconds, gifUrl = gifUrl, loopUrl = loopUrl,
        )
        val pageUrl = withTimeout(UPLOAD_TIMEOUT_MS) {
            firebase.uploadBytesAt(
                "sessions/$sessionId/index.html",
                html.toByteArray(Charsets.UTF_8),
                "text/html; charset=utf-8",
            )
        }
        val manifest = JSONObject()
            .put("pageUrl", pageUrl)
            .put("coloredUrl", coloredUrl)
            .put("bwUrl", bwUrl)
            .put("createdSeconds", createdSeconds)
        withTimeout(UPLOAD_TIMEOUT_MS) {
            firebase.uploadBytesAt(
                "sessions/$sessionId.js",
                "window.PB_SESSION = $manifest;".toByteArray(Charsets.UTF_8),
                "application/javascript; charset=utf-8",
            )
        }
        return pageUrl
    }

    private fun setStep(dir: File, text: String) {
        MetaStore.update(dir) {
            put("step", text)
            put("bytesDone", 0L)
            put("bytesTotal", 0L)
        }
    }

    /** URLs already uploaded on a previous attempt are reused so retries never duplicate or redo work. */
    private suspend fun cachedUrl(dir: File, key: String, step: String, upload: suspend () -> String): String {
        MetaStore.read(dir).optString(key).takeIf { it.isNotBlank() }?.let { return it }
        setStep(dir, step)
        val url = withTimeout(UPLOAD_TIMEOUT_MS) { upload() }
        MetaStore.update(dir) { put(key, url) }
        return url
    }

    private suspend fun motionUrl(
        dir: File,
        kind: String,
        key: String,
        fileName: String,
        pingPong: Boolean,
        label: String,
    ): String? {
        MetaStore.read(dir).optString(key).takeIf { it.isNotBlank() }?.let { return it }
        val motion = QrUploadQueue.loadMotionFrames(dir, kind) ?: return null
        setStep(dir, "Encoding ${if (kind == "gif") "GIF" else "loop"}")
        val bytes = try {
            BoomerangGifEncoder.encode(motion.frames, pingPong = pingPong, delayCs = motion.delayCs)
        } catch (e: Throwable) {
            Log.w(TAG, "GIF encode ($kind) failed: ${e.message}")
            null
        } finally {
            motion.frames.forEach { if (!it.isRecycled) it.recycle() }
        } ?: return null
        val sessionId = dir.name
        val url = withTimeout(UPLOAD_TIMEOUT_MS) {
            firebase.uploadBytesAt("sessions/$sessionId/$fileName", bytes, "image/gif") { done, total ->
                reportProgress(dir, "$label", done, total)
            }
        }
        MetaStore.update(dir) { put(key, url) }
        return url
    }

    private fun reportProgress(dir: File, label: String, done: Long, total: Long) {
        val now = SystemClock.elapsedRealtime()
        if (done < total && now - lastProgressWrite < 600) return
        lastProgressWrite = now
        MetaStore.update(dir) {
            put("step", label)
            put("bytesDone", done)
            put("bytesTotal", total)
        }
    }

    private val firebase by lazy { FirebaseStorageHelper() }
    private val imageKit by lazy { ImageKitStorageHelper() }
    private val imgbb by lazy { ImgBBStorageHelper() }

    /** ImageKit → ImgBB → Firebase, same priority as the old foreground upload. */
    private suspend fun uploadImage(dir: File, bitmap: Bitmap, name: String, firebasePath: String, png: Boolean): String {
        val quality = if (png) 100 else 95
        if (imageKit.isConfigured()) {
            imageKit.uploadImage(bitmap, name = name, quality = quality, usePNG = png).url?.let { return it }
        }
        if (imgbb.isConfigured()) {
            imgbb.uploadImage(bitmap, name = name, quality = quality, usePNG = png).url?.let { return it }
        }
        val bytes = java.io.ByteArrayOutputStream().use { out ->
            bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        }
        return firebase.uploadBytesAt(firebasePath, bytes, if (png) "image/png" else "image/jpeg") { done, total ->
            reportProgress(dir, MetaStore.read(dir).optString("step"), done, total)
        }
    }

    companion object {
        const val KEY_SESSION_ID = "session_id"
        const val TAG_QR_UPLOAD = "qr_upload"
        private const val TAG = "QrUploadWorker"
        private const val UPLOAD_TIMEOUT_MS = 6 * 60 * 1000L
    }
}
