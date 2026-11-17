package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Client-editable **4R** decoration layers per **layout A–L** (ids **1–12**).
 * Each layout supports **multiple named designs**; one design is **active** for printing.
 */
object SelphyCustomTemplateStore {

    const val PREFS_NAME = "SelphyTemplatePrefs"
    /** Blank template slots created for new layouts A–L. */
    const val DEFAULT_PREVIEW_DESIGN_COUNT = 1
    /** Max templates shown in the template picker grid. */
    const val MAX_PREVIEW_TEMPLATE_COUNT = 10
    /** Default page fill behind photo slots and overlay layers. */
    const val DEFAULT_PAGE_BACKGROUND_COLOR = Color.BLACK
    const val KIND_IMAGE = "image"
    const val KIND_GUIDELINE = "guideline"
    const val KIND_PHOTO_SLOT = "photo_slot"
    const val GUIDELINE_FILE = "guideline"
    val DEFAULT_GUIDELINE_COLOR: Int = Color.argb(210, 55, 55, 55)

    fun defaultGuidelineLayer(): Layer = Layer(
        id = UUID.randomUUID().toString(),
        fileName = GUIDELINE_FILE,
        zOrder = 1000,
        normLeft = 0.48f,
        normTop = 0f,
        normWidth = 0.04f,
        normHeight = 1f,
        behindPhotoSlots = false,
        kind = KIND_GUIDELINE,
        colorArgb = DEFAULT_GUIDELINE_COLOR,
        printOnly = true,
    )

    fun layoutUsesCutGuideline(layoutId: Int): Boolean = layoutId in 1..4

    fun isPersistableLayoutId(layoutId: Int): Boolean =
        CanonSelphyLayoutRegistry.isSelphyLayoutId(layoutId)

    fun defaultLayersForNewDesign(layoutId: Int): List<Layer> = when {
        layoutUsesCutGuideline(layoutId) -> listOf(defaultGuidelineLayer())
        CanonSelphyLayoutRegistry.isCustomLayoutId(layoutId) ->
            listOf(SelphyCustomLayoutStore.defaultPhotoSlotLayer(0))
        else -> emptyList()
    }

    private const val KEY_ENABLED_LAND = "selphy_tpl_enabled_land"
    private const val KEY_ENABLED_PORT = "selphy_tpl_enabled_port"
    private const val KEY_JSON_LAND = "selphy_tpl_json_land"
    private const val KEY_JSON_PORT = "selphy_tpl_json_port"

    private const val DIR_LAND = "selphy_template_land"
    private const val DIR_PORT = "selphy_template_port"

    private fun keyEnabled(layoutId: Int) = "selphy_tpl_en_$layoutId"
    private fun keyJson(layoutId: Int) = "selphy_tpl_json_$layoutId"
    private fun keyDesignBook(layoutId: Int) = "selphy_tpl_book_$layoutId"

    private fun dirLayout(ctx: Context, layoutId: Int) =
        File(ctx.filesDir, "selphy_template_l$layoutId").apply { mkdirs() }

    private fun dirDesign(ctx: Context, layoutId: Int, designId: String): File =
        File(dirLayout(ctx, layoutId), "d_$designId").apply { mkdirs() }

    data class Layer(
        val id: String,
        val fileName: String,
        val zOrder: Int,
        val normLeft: Float,
        val normTop: Float,
        val normWidth: Float,
        val normHeight: Float,
        val behindPhotoSlots: Boolean = false,
        val kind: String = KIND_IMAGE,
        val colorArgb: Int = DEFAULT_GUIDELINE_COLOR,
        val printOnly: Boolean = false,
        /** Which captured photo this slot uses (0-based). Shared by reflected copies. */
        val photoIndex: Int = -1,
        /** When true, this slot is a copy of [photoIndex] and shows the same facing/crop. */
        val reflected: Boolean = false,
    )

    data class Design(
        val id: String,
        val name: String,
        val enabled: Boolean, // derived: true when [layers] is non-empty
        val layers: List<Layer>,
        /** When false, hidden from preview ◀ ▶ design selector (still editable in template editor). */
        val showInPreview: Boolean = false,
        val backgroundColorArgb: Int = DEFAULT_PAGE_BACKGROUND_COLOR,
    )

    data class LayoutDesignBook(
        val activeDesignId: String,
        val designs: List<Design>,
    )

    /** Active design only — used by print pipeline. */
    data class Document(val enabled: Boolean, val layers: List<Layer>)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun legacyDir(ctx: Context, portrait: Boolean): File {
        val name = if (portrait) DIR_PORT else DIR_LAND
        return File(ctx.filesDir, name).apply { mkdirs() }
    }

    fun loadForLayout(ctx: Context, layoutId: Int): Document? {
        val design = activeDesign(ctx, layoutId) ?: return null
        return Document(design.layers.isNotEmpty(), design.layers)
    }

    fun saveForLayout(ctx: Context, layoutId: Int, layers: List<Layer>) {
        if (!isPersistableLayoutId(layoutId)) return
        val book = loadDesignBook(ctx, layoutId) ?: return
        val activeId = book.activeDesignId
        val updated = book.designs.map { d ->
            if (d.id == activeId) d.copy(enabled = layers.isNotEmpty(), layers = layers) else d
        }
        saveDesignBook(ctx, layoutId, book.copy(designs = updated))
    }

    fun loadDesignBook(ctx: Context, layoutId: Int): LayoutDesignBook? {
        if (!isPersistableLayoutId(layoutId)) return null
        ensureDesignBookMigrated(ctx, layoutId)
        val jsonStr = prefs(ctx).getString(keyDesignBook(layoutId), null) ?: return null
        val parsed = parseDesignBook(jsonStr) ?: return null
        return seedDefaultGuidelineIfNeeded(ctx, layoutId, parsed)
    }

    private fun seedKey(layoutId: Int) = "selphy_gl_seeded_$layoutId"

    private fun seedDefaultGuidelineIfNeeded(
        ctx: Context,
        layoutId: Int,
        book: LayoutDesignBook,
    ): LayoutDesignBook {
        if (!layoutUsesCutGuideline(layoutId)) return book
        if (prefs(ctx).getBoolean(seedKey(layoutId), false)) return book
        val updated = book.designs.map { d ->
            if (d.layers.any { it.kind == KIND_GUIDELINE }) d
            else d.copy(layers = d.layers + defaultGuidelineLayer(), enabled = true)
        }
        val next = book.copy(designs = updated)
        saveDesignBook(ctx, layoutId, next)
        prefs(ctx).edit().putBoolean(seedKey(layoutId), true).apply()
        return next
    }

    fun activeDesign(ctx: Context, layoutId: Int): Design? {
        val book = loadDesignBook(ctx, layoutId) ?: return null
        return book.designs.find { it.id == book.activeDesignId } ?: book.designs.firstOrNull()
    }

    fun designById(ctx: Context, layoutId: Int, designId: String): Design? =
        loadDesignBook(ctx, layoutId)?.designs?.find { it.id == designId }

    fun previewSelectableDesigns(book: LayoutDesignBook): List<Design> =
        book.designs.filter { it.showInPreview }

    fun previewSelectableDesigns(ctx: Context, layoutId: Int): List<Design> =
        loadDesignBook(ctx, layoutId)?.let { previewSelectableDesigns(it) } ?: emptyList()

    /** True when turning [designId] on would exceed [MAX_PREVIEW_TEMPLATE_COUNT]. */
    fun wouldExceedPreviewLimit(book: LayoutDesignBook, designId: String, enable: Boolean): Boolean {
        if (!enable) return false
        val design = book.designs.find { it.id == designId } ?: return false
        if (design.showInPreview) return false
        return previewSelectableDesigns(book).size >= MAX_PREVIEW_TEMPLATE_COUNT
    }

    /** If active design is hidden from preview, switch to the first preview-visible design. */
    fun ensureActiveDesignIsPreviewSelectable(ctx: Context, layoutId: Int): Boolean {
        val book = loadDesignBook(ctx, layoutId) ?: return false
        val selectable = previewSelectableDesigns(book)
        if (selectable.isEmpty()) return false
        val active = book.designs.find { it.id == book.activeDesignId }
        if (active?.showInPreview == true) return false
        setActiveDesign(ctx, layoutId, selectable.first().id)
        return true
    }

    fun setActiveDesign(ctx: Context, layoutId: Int, designId: String) {
        val book = loadDesignBook(ctx, layoutId) ?: return
        if (book.designs.none { it.id == designId }) return
        saveDesignBook(ctx, layoutId, book.copy(activeDesignId = designId))
    }

    /** One disk write when saving the outgoing design and switching the active design. */
    fun saveDesignAndSwitchActive(ctx: Context, layoutId: Int, savedDesign: Design, newActiveDesignId: String) {
        val book = loadDesignBook(ctx, layoutId) ?: return
        if (book.designs.none { it.id == newActiveDesignId }) return
        val normalized = savedDesign.copy(enabled = savedDesign.layers.isNotEmpty())
        val updated = book.designs.map { if (it.id == normalized.id) normalized else it }
        saveDesignBook(ctx, layoutId, book.copy(activeDesignId = newActiveDesignId, designs = updated))
    }

    fun saveDesign(ctx: Context, layoutId: Int, design: Design) {
        val book = loadDesignBook(ctx, layoutId) ?: return
        val normalized = design.copy(enabled = design.layers.isNotEmpty())
        val updated = book.designs.map { if (it.id == normalized.id) normalized else it }
        saveDesignBook(ctx, layoutId, book.copy(designs = updated))
    }

    fun createDesign(ctx: Context, layoutId: Int, name: String): Design {
        val book = loadDesignBook(ctx, layoutId) ?: defaultBook(ctx, layoutId)
        val layers = defaultLayersForNewDesign(layoutId)
        val design = Design(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { nextDesignName(book.designs) },
            enabled = layers.isNotEmpty(),
            layers = layers,
        )
        dirDesign(ctx, layoutId, design.id)
        val next = book.copy(
            activeDesignId = design.id,
            designs = book.designs + design,
        )
        saveDesignBook(ctx, layoutId, next)
        return design
    }

    fun duplicateDesign(ctx: Context, layoutId: Int, sourceDesignId: String): Design? {
        val book = loadDesignBook(ctx, layoutId) ?: return null
        val src = book.designs.find { it.id == sourceDesignId } ?: return null
        val newId = UUID.randomUUID().toString()
        val newDir = dirDesign(ctx, layoutId, newId)
        val newLayers = src.layers.map { layer ->
            if (layer.kind == KIND_GUIDELINE || layer.kind == KIND_PHOTO_SLOT) {
                layer.copy(id = UUID.randomUUID().toString())
            } else {
                val ext = layer.fileName.substringAfterLast('.', "jpg")
                val newFileName = newLayerFileName(ext)
                val srcFile = resolveFileForDesign(ctx, layoutId, sourceDesignId, layer.fileName)
                val dstFile = File(newDir, newFileName)
                if (srcFile.exists()) {
                    try {
                        srcFile.copyTo(dstFile, overwrite = true)
                    } catch (_: Exception) { }
                }
                layer.copy(
                    id = UUID.randomUUID().toString(),
                    fileName = newFileName,
                )
            }
        }
        val copy = Design(
            id = newId,
            name = "${src.name} copy",
            enabled = newLayers.isNotEmpty(),
            layers = newLayers,
            showInPreview = false,
            backgroundColorArgb = src.backgroundColorArgb,
        )
        val next = book.copy(activeDesignId = newId, designs = book.designs + copy)
        saveDesignBook(ctx, layoutId, next)
        return copy
    }

    fun renameDesign(ctx: Context, layoutId: Int, designId: String, newName: String): Boolean {
        val book = loadDesignBook(ctx, layoutId) ?: return false
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val updated = book.designs.map { if (it.id == designId) it.copy(name = trimmed) else it }
        saveDesignBook(ctx, layoutId, book.copy(designs = updated))
        return true
    }

    fun deleteDesign(ctx: Context, layoutId: Int, designId: String): Boolean {
        val book = loadDesignBook(ctx, layoutId) ?: return false
        if (book.designs.size <= 1) return false
        val target = book.designs.find { it.id == designId } ?: return false
        dirDesign(ctx, layoutId, designId).deleteRecursively()
        val remaining = book.designs.filter { it.id != designId }
        val newActive =
            if (book.activeDesignId == designId) remaining.first().id else book.activeDesignId
        saveDesignBook(ctx, layoutId, LayoutDesignBook(newActive, remaining))
        return true
    }

    fun resolveFileForDesign(ctx: Context, layoutId: Int, designId: String, fileName: String): File =
        File(dirDesign(ctx, layoutId, designId), fileName)

    fun resolveFileForLayout(ctx: Context, layoutId: Int, fileName: String): File {
        val book = loadDesignBook(ctx, layoutId) ?: return File(dirLayout(ctx, layoutId), fileName)
        return resolveFileForDesign(ctx, layoutId, book.activeDesignId, fileName)
    }

    fun newLayerFileName(extension: String = "jpg"): String {
        val ext = extension.trim().removePrefix(".").lowercase().ifBlank { "jpg" }
        return "layer_${UUID.randomUUID()}.$ext"
    }

    fun backgroundColorHex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    fun parseBackgroundColorHex(hex: String?): Int {
        if (hex.isNullOrBlank()) return DEFAULT_PAGE_BACKGROUND_COLOR
        val normalized = hex.trim().let { if (it.startsWith("#")) it else "#$it" }
        return try {
            Color.parseColor(normalized)
        } catch (_: Exception) {
            DEFAULT_PAGE_BACKGROUND_COLOR
        }
    }

    fun colorHexArgb(color: Int): String = String.format("#%08X", color)

    fun parseColorArgb(hex: String?, fallback: Int): Int {
        if (hex.isNullOrBlank()) return fallback
        val normalized = hex.trim().let { if (it.startsWith("#")) it else "#$it" }
        return try {
            Color.parseColor(normalized)
        } catch (_: Exception) {
            fallback
        }
    }

    fun activeDesignBackgroundColor(ctx: Context, layoutId: Int): Int =
        activeDesign(ctx, layoutId)?.backgroundColorArgb ?: DEFAULT_PAGE_BACKGROUND_COLOR

    fun designBackgroundColor(ctx: Context, layoutId: Int, designId: String): Int =
        designById(ctx, layoutId, designId)?.backgroundColorArgb ?: DEFAULT_PAGE_BACKGROUND_COLOR

    fun drawOverlayLayers(
        ctx: Context,
        canvas: Canvas,
        layoutId: Int,
        pw: Int,
        ph: Int,
        behindPhotosOnly: Boolean,
        includePrintOnly: Boolean = false,
    ) {
        if (!isPersistableLayoutId(layoutId)) return
        val doc = loadForLayout(ctx, layoutId) ?: return
        if (doc.layers.isEmpty()) return
        val book = loadDesignBook(ctx, layoutId) ?: return
        val designId = book.activeDesignId
        drawOverlayLayersForDesign(
            ctx, canvas, layoutId, designId, doc.layers, pw, ph, behindPhotosOnly, includePrintOnly
        )
    }

    /** Draw overlay layers for a specific design (template picker / previews). */
    fun drawOverlayLayersForDesign(
        ctx: Context,
        canvas: Canvas,
        layoutId: Int,
        designId: String,
        pw: Int,
        ph: Int,
        behindPhotosOnly: Boolean,
        includePrintOnly: Boolean = false,
    ) {
        if (!isPersistableLayoutId(layoutId)) return
        val design = designById(ctx, layoutId, designId) ?: return
        if (design.layers.isEmpty()) return
        drawOverlayLayersForDesign(
            ctx, canvas, layoutId, designId, design.layers, pw, ph, behindPhotosOnly, includePrintOnly
        )
    }

    private fun drawOverlayLayersForDesign(
        ctx: Context,
        canvas: Canvas,
        layoutId: Int,
        designId: String,
        layers: List<Layer>,
        pw: Int,
        ph: Int,
        behindPhotosOnly: Boolean,
        includePrintOnly: Boolean = false,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
        val w = pw.toFloat()
        val h = ph.toFloat()
        val layersToDraw = layers
            .filter { it.behindPhotoSlots == behindPhotosOnly }
            .filter { includePrintOnly || !it.printOnly }
            .sortedBy { it.zOrder }
        for (layer in layersToDraw) {
            if (layer.kind == KIND_PHOTO_SLOT) continue
            if (layer.kind == KIND_GUIDELINE) {
                drawGuideline(canvas, layer, pw, ph)
                continue
            }
            val f = resolveFileForDesign(ctx, layoutId, designId, layer.fileName)
            if (!f.exists()) continue
            val lw = (layer.normWidth * w).toInt().coerceAtLeast(1)
            val lh = (layer.normHeight * h).toInt().coerceAtLeast(1)
            val lx = (layer.normLeft * w).toInt()
            val ly = (layer.normTop * h).toInt()
            val bmp = decodeOverlayCached(f, lw, lh) ?: continue
            val fitted = BitmapUtils.scaleCenterCropToSize(bmp, lw, lh)
            canvas.drawBitmap(fitted, lx.toFloat(), ly.toFloat(), paint)
            if (fitted !== bmp) fitted.recycle()
        }
    }

    private val overlayDecodeCache = object : LruCache<String, Bitmap>(12) {}
    private val overlayCacheLock = Any()

    private fun decodeOverlayCached(file: File, targetW: Int, targetH: Int): Bitmap? {
        val key = "${file.absolutePath}:${file.lastModified()}:${file.length()}:${targetW}x${targetH}"
        synchronized(overlayCacheLock) {
            overlayDecodeCache.get(key)?.let { if (!it.isRecycled) return it }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val maxSide = maxOf(targetW, targetH).coerceAtLeast(1) * 2
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = BitmapUtils.decodeSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        synchronized(overlayCacheLock) {
            overlayDecodeCache.put(key, bmp)
        }
        return bmp
    }

    private fun drawGuideline(canvas: Canvas, layer: Layer, pw: Int, ph: Int) {
        val w = pw.toFloat()
        val h = ph.toFloat()
        val left = layer.normLeft * w
        val top = layer.normTop * h
        val right = (layer.normLeft + layer.normWidth) * w
        val bottom = (layer.normTop + layer.normHeight) * h
        val cx = (left + right) / 2f
        val dashPx = (pw.coerceAtLeast(ph) / 120f).coerceIn(6f, 24f)
        val gapPx = dashPx * 0.65f
        val stroke = (pw.coerceAtLeast(ph) / 500f).coerceIn(1.5f, 6f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = layer.colorArgb
            style = Paint.Style.STROKE
            strokeWidth = stroke
            pathEffect = DashPathEffect(floatArrayOf(dashPx, gapPx), 0f)
        }
        val path = Path().apply {
            moveTo(cx, top)
            lineTo(cx, bottom)
        }
        canvas.drawPath(path, paint)
    }

    fun renderOverlayOnBitmap(ctx: Context, base: Bitmap, layoutId: Int): Bitmap {
        if (!isPersistableLayoutId(layoutId)) return base
        val doc = loadForLayout(ctx, layoutId) ?: return base
        if (doc.layers.none { !it.behindPhotoSlots }) return base
        val book = loadDesignBook(ctx, layoutId) ?: return base
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        drawOverlayLayersForDesign(
            ctx,
            canvas,
            layoutId,
            book.activeDesignId,
            doc.layers,
            out.width,
            out.height,
            behindPhotosOnly = false,
        )
        return out
    }

    private fun ensureDesignBookMigrated(ctx: Context, layoutId: Int) {
        val p = prefs(ctx)
        if (p.contains(keyDesignBook(layoutId))) return
        if (CanonSelphyLayoutRegistry.isCustomLayoutId(layoutId)) {
            saveDesignBook(ctx, layoutId, defaultBook(ctx, layoutId))
            return
        }
        migrateLegacyIntoLayout(ctx, layoutId)
        if (p.getString(keyJson(layoutId), null) != null) {
            migrateSingleDocumentToDesignBook(ctx, layoutId)
        } else if (!p.contains(keyDesignBook(layoutId))) {
            saveDesignBook(ctx, layoutId, defaultBook(ctx, layoutId))
        }
    }

    private fun blankDesign(ctx: Context, layoutId: Int, name: String): Design {
        val id = UUID.randomUUID().toString()
        dirDesign(ctx, layoutId, id)
        val layers = defaultLayersForNewDesign(layoutId)
        return Design(
            id = id,
            name = name,
            enabled = layers.isNotEmpty(),
            layers = layers,
            showInPreview = false,
        )
    }

    fun ensureBookForLayout(ctx: Context, layoutId: Int) {
        if (!isPersistableLayoutId(layoutId)) return
        if (prefs(ctx).contains(keyDesignBook(layoutId))) return
        saveDesignBook(ctx, layoutId, defaultBook(ctx, layoutId))
    }

    fun purgeLayout(ctx: Context, layoutId: Int) {
        prefs(ctx).edit().remove(keyDesignBook(layoutId)).remove(keyJson(layoutId)).remove(keyEnabled(layoutId)).apply()
        dirLayout(ctx, layoutId).deleteRecursively()
    }

    private fun defaultBook(ctx: Context, layoutId: Int): LayoutDesignBook {
        val design = blankDesign(ctx, layoutId, "Design 1")
        return LayoutDesignBook(activeDesignId = design.id, designs = listOf(design))
    }

    private fun nextDesignName(existing: List<Design>): String {
        var n = existing.size + 1
        var candidate = "Design $n"
        val names = existing.map { it.name.lowercase() }.toSet()
        while (candidate.lowercase() in names) {
            n++
            candidate = "Design $n"
        }
        return candidate
    }

    private fun migrateSingleDocumentToDesignBook(ctx: Context, layoutId: Int) {
        val p = prefs(ctx)
        val jsonStr = p.getString(keyJson(layoutId), null) ?: return
        val enabled = p.getBoolean(keyEnabled(layoutId), false)
        val layers = parseLayersJson(jsonStr)
        val designId = UUID.randomUUID().toString()
        val designDir = dirDesign(ctx, layoutId, designId)
        val layoutDir = dirLayout(ctx, layoutId)
        layoutDir.listFiles()?.forEach { f ->
            if (f.isFile && !f.name.startsWith(".")) {
                try {
                    f.copyTo(File(designDir, f.name), overwrite = true)
                } catch (_: Exception) { }
            }
        }
        val first = Design(designId, "Design 1", enabled, layers, showInPreview = true)
        val book = LayoutDesignBook(
            activeDesignId = designId,
            designs = listOf(first),
        )
        saveDesignBook(ctx, layoutId, book)
    }

    private fun migrateLegacyIntoLayout(ctx: Context, layoutId: Int) {
        val p = prefs(ctx)
        val tryKeys = if (layoutId == 11 || layoutId == 8) {
            listOf(KEY_JSON_PORT to KEY_ENABLED_PORT, KEY_JSON_LAND to KEY_ENABLED_LAND)
        } else {
            listOf(KEY_JSON_LAND to KEY_ENABLED_LAND, KEY_JSON_PORT to KEY_ENABLED_PORT)
        }
        for ((jk, ek) in tryKeys) {
            val jsonStr = p.getString(jk, null) ?: continue
            val enabled = p.getBoolean(ek, false)
            val portrait = jk == KEY_JSON_PORT
            val oldDir = legacyDir(ctx, portrait)
            val newDir = dirLayout(ctx, layoutId)
            try {
                val root = JSONObject(jsonStr)
                val arr = root.optJSONArray("layers") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val fn = arr.getJSONObject(i).optString("file")
                    if (fn.isEmpty()) continue
                    val src = File(oldDir, fn)
                    val dst = File(newDir, fn)
                    if (src.exists()) try {
                        src.copyTo(dst, overwrite = false)
                    } catch (_: Exception) { }
                }
            } catch (_: Exception) { }
            p.edit()
                .putBoolean(keyEnabled(layoutId), enabled)
                .putString(keyJson(layoutId), jsonStr)
                .commit()
            return
        }
    }

    private fun parseDesignBook(jsonStr: String): LayoutDesignBook? = try {
        val root = JSONObject(jsonStr)
        val activeId = root.getString("activeDesignId")
        val arr = root.getJSONArray("designs")
        val designs = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val layers = parseLayersArray(o.optJSONArray("layers") ?: JSONArray())
                add(
                    Design(
                        id = o.getString("id"),
                        name = o.optString("name", "Design ${i + 1}"),
                        enabled = layers.isNotEmpty(),
                        layers = layers,
                        showInPreview = o.optBoolean("preview", true),
                        backgroundColorArgb = parseBackgroundColorHex(o.optString("bgColor", null)),
                    ),
                )
            }
        }
        if (designs.isEmpty()) null
        else LayoutDesignBook(
            activeDesignId = designs.find { it.id == activeId }?.id ?: designs.first().id,
            designs = designs,
        )
    } catch (_: Exception) {
        null
    }

    private fun parseLayersJson(jsonStr: String): List<Layer> = try {
        val root = JSONObject(jsonStr)
        parseLayersArray(root.optJSONArray("layers") ?: JSONArray())
    } catch (_: Exception) {
        emptyList()
    }

    private fun assignDefaultPhotoIndices(layers: List<Layer>): List<Layer> {
        val slots = layers.filter { it.kind == KIND_PHOTO_SLOT }
        if (slots.isEmpty() || slots.all { it.photoIndex >= 0 }) return layers
        var next = 0
        return layers.map { layer ->
            if (layer.kind != KIND_PHOTO_SLOT) layer
            else if (layer.photoIndex >= 0) layer
            else layer.copy(photoIndex = next++)
        }
    }

    private fun parseLayersArray(arr: JSONArray): List<Layer> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            add(
                Layer(
                    id = o.getString("id"),
                    fileName = o.getString("file"),
                    zOrder = o.optInt("z", i),
                    normLeft = o.getDouble("l").toFloat().coerceIn(0f, 1f),
                    normTop = o.getDouble("t").toFloat().coerceIn(0f, 1f),
                    normWidth = o.getDouble("w").toFloat().coerceIn(0.01f, 1f),
                    normHeight = o.getDouble("h").toFloat().coerceIn(0.01f, 1f),
                    behindPhotoSlots = o.optBoolean("behind", false),
                    kind = o.optString("kind", KIND_IMAGE).ifBlank { KIND_IMAGE },
                    colorArgb = if (o.has("color")) {
                        parseColorArgb(o.optString("color"), DEFAULT_GUIDELINE_COLOR)
                    } else {
                        DEFAULT_GUIDELINE_COLOR
                    },
                    printOnly = o.optBoolean("printOnly", o.optString("kind") == KIND_GUIDELINE),
                    photoIndex = o.optInt("photo", -1),
                    reflected = o.optBoolean("reflected", false),
                ),
            )
        }
        }.sortedBy { it.zOrder }.let { assignDefaultPhotoIndices(it) }

    private fun saveDesignBook(ctx: Context, layoutId: Int, book: LayoutDesignBook) {
        val designsArr = JSONArray()
        book.designs.forEach { d ->
            val layersArr = JSONArray()
            val orderedLayers =
                d.layers.filter { it.behindPhotoSlots }.sortedBy { it.zOrder } +
                    d.layers.filter { !it.behindPhotoSlots }.sortedBy { it.zOrder }
            orderedLayers.forEachIndexed { idx, L ->
                layersArr.put(
                    JSONObject().apply {
                        put("id", L.id)
                        put("file", L.fileName)
                        put("z", idx)
                        put("l", L.normLeft.toDouble())
                        put("t", L.normTop.toDouble())
                        put("w", L.normWidth.toDouble())
                        put("h", L.normHeight.toDouble())
                        put("behind", L.behindPhotoSlots)
                        put("kind", L.kind)
                        put("color", colorHexArgb(L.colorArgb))
                        put("printOnly", L.printOnly)
                        put("photo", L.photoIndex)
                        put("reflected", L.reflected)
                    },
                )
            }
            designsArr.put(
                JSONObject().apply {
                    put("id", d.id)
                    put("name", d.name)
                    put("enabled", d.layers.isNotEmpty())
                    put("preview", d.showInPreview)
                    put("bgColor", backgroundColorHex(d.backgroundColorArgb))
                    put("layers", layersArr)
                },
            )
        }
        val root = JSONObject().apply {
            put("activeDesignId", book.activeDesignId)
            put("designs", designsArr)
        }
        prefs(ctx).edit()
            .putString(keyDesignBook(layoutId), root.toString())
            .commit()
    }
}
