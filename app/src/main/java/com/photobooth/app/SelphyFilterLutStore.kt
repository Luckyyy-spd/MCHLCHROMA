package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Per-filter `.cube` LUTs for the guest SELPHY filter tiles. */
object SelphyFilterLutStore {
    private const val PREFS = "selphy_filter_lut_prefs"
    private const val DIR = "selphy_luts"
    private const val UPLOADED_DIR = "uploaded"
    private const val ASSET_DIR = "luts"
    private const val KEY_UPLOADED = "uploaded_json"
    private const val KEY_CATALOG = "filter_catalog_json"
    private const val KEY_CATALOG_VERSION = "filter_catalog_version"
    /** Bump when default guest filters / LUT mapping change (reseeds catalog). */
    private const val CATALOG_VERSION = 5

    /**
     * Polaroid FilterProcessor LUTs plus Retro:
     * Analog, Noir, Cinema, Faded, Retro.
     */
    private val DEFAULT_BUNDLED_LUTS: Map<String, String> = mapOf(
        CanonSelphyPhotoFilter.VIVID.name to "Analog.cube",
        CanonSelphyPhotoFilter.SOFT.name to "Noir.cube",
        CanonSelphyPhotoFilter.SILVERTONE.name to "Cinema.cube",
        CanonSelphyPhotoFilter.COOL.name to "Faded.cube",
        CanonSelphyPhotoFilter.WARM.name to "Retro.cube",
    )

    private val cache = mutableMapOf<String, CubeLut>()
    private val cacheLock = Any()

    data class BundledLut(val assetPath: String, val fileName: String, val label: String)

    data class UploadedLut(val id: String, val label: String)

    data class FilterEntry(
        val id: String,
        val name: String,
        val showInPreview: Boolean = true,
    )

    const val MAX_GUEST_FILTER_COUNT = 10

    /** Original + polaroid set + Retro. */
    fun defaultGuestSlots(): List<CanonSelphyPhotoFilter> = listOf(
        CanonSelphyPhotoFilter.NONE,
        CanonSelphyPhotoFilter.VIVID,
        CanonSelphyPhotoFilter.SOFT,
        CanonSelphyPhotoFilter.SILVERTONE,
        CanonSelphyPhotoFilter.COOL,
        CanonSelphyPhotoFilter.WARM,
    ).take(MAX_GUEST_FILTER_COUNT)

    fun guestFilters(): List<CanonSelphyPhotoFilter> = defaultGuestSlots()

    fun defaultCatalog(): List<FilterEntry> = defaultGuestSlots().map { slot ->
        FilterEntry(id = slot.name, name = slot.label, showInPreview = true)
    }

    fun catalog(context: Context): List<FilterEntry> {
        ensureDefaultLutCatalog(context)
        val raw = prefs(context).getString(KEY_CATALOG, null)
        if (raw.isNullOrBlank()) {
            val seeded = defaultCatalog()
            saveCatalog(context, seeded)
            return seeded
        }
        return try {
            val arr = JSONArray(raw)
            val parsed = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id").trim()
                    if (id.isBlank()) continue
                    add(
                        FilterEntry(
                            id = id,
                            name = o.optString("name").trim().ifBlank { "Filter" },
                            showInPreview = o.optBoolean("preview", true),
                        ),
                    )
                }
            }
            if (parsed.isEmpty()) defaultCatalog().also { saveCatalog(context, it) } else parsed
        } catch (_: Exception) {
            defaultCatalog()
        }
    }

    private fun ensureDefaultLutCatalog(context: Context) {
        val p = prefs(context)
        if (p.getInt(KEY_CATALOG_VERSION, 0) >= CATALOG_VERSION) return
        defaultGuestSlots().forEach { slot -> clear(context, slot.name) }
        saveCatalog(context, defaultCatalog())
        p.edit().putInt(KEY_CATALOG_VERSION, CATALOG_VERSION).apply()
    }

    private fun defaultBundledFileName(filterId: String): String? = DEFAULT_BUNDLED_LUTS[filterId]

    fun saveCatalog(context: Context, entries: List<FilterEntry>) {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.name)
                    .put("preview", entry.showInPreview),
            )
        }
        prefs(context).edit().putString(KEY_CATALOG, arr.toString()).apply()
    }

    fun previewFilters(context: Context): List<FilterEntry> {
        val shown = catalog(context).filter { it.showInPreview }.take(MAX_GUEST_FILTER_COUNT)
        return shown.ifEmpty { catalog(context).take(1) }
    }

    fun findEntry(context: Context, id: String): FilterEntry? =
        catalog(context).find { it.id == id }

    fun addFilter(context: Context): FilterEntry? {
        val current = catalog(context)
        if (current.size >= MAX_GUEST_FILTER_COUNT) return null
        val previewCount = current.count { it.showInPreview }
        val entry = FilterEntry(
            id = java.util.UUID.randomUUID().toString(),
            name = nextFilterName(current),
            showInPreview = previewCount < MAX_GUEST_FILTER_COUNT,
        )
        saveCatalog(context, current + entry)
        return entry
    }

    fun duplicateFilter(context: Context, id: String): FilterEntry? {
        val current = catalog(context)
        val source = current.find { it.id == id } ?: return null
        if (current.size >= MAX_GUEST_FILTER_COUNT) return null
        val copy = FilterEntry(
            id = java.util.UUID.randomUUID().toString(),
            name = uniqueFilterName(current, "${source.name} copy"),
            showInPreview = current.count { it.showInPreview } < MAX_GUEST_FILTER_COUNT,
        )
        val srcFile = file(context, source.id)
        if (srcFile.exists() && srcFile.length() > 0L) {
            try {
                val dest = file(context, copy.id)
                dest.parentFile?.mkdirs()
                srcFile.copyTo(dest, overwrite = true)
                val lutName = prefs(context).getString(nameKey(source.id), null)
                if (!lutName.isNullOrBlank()) {
                    prefs(context).edit().putString(nameKey(copy.id), lutName).apply()
                }
            } catch (_: Exception) {
            }
        }
        saveCatalog(context, current + copy)
        return copy
    }

    fun renameFilter(context: Context, id: String, name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        val current = catalog(context)
        if (current.none { it.id == id }) return false
        saveCatalog(
            context,
            current.map { if (it.id == id) it.copy(name = uniqueFilterName(current.filter { e -> e.id != id }, trimmed)) else it },
        )
        return true
    }

    fun deleteFilter(context: Context, id: String): Boolean {
        val current = catalog(context)
        if (current.size <= 1) return false
        if (current.none { it.id == id }) return false
        clear(context, id)
        saveCatalog(context, current.filter { it.id != id })
        return true
    }

    fun setShowInPreview(context: Context, id: String, show: Boolean): Boolean {
        val current = catalog(context)
        val entry = current.find { it.id == id } ?: return false
        if (entry.showInPreview == show) return true
        val shown = current.count { it.showInPreview }
        if (show && shown >= MAX_GUEST_FILTER_COUNT) return false
        if (!show && shown <= 1) return false
        saveCatalog(
            context,
            current.map { if (it.id == id) it.copy(showInPreview = show) else it },
        )
        return true
    }

    fun applyToBitmap(context: Context, filterId: String, source: Bitmap): Bitmap {
        load(context, filterId)?.let { return it.applyTo(source) }
        val slot = runCatching { CanonSelphyPhotoFilter.valueOf(filterId) }.getOrNull()
            ?: return source
        if (slot == CanonSelphyPhotoFilter.NONE) return source
        return slot.apply(source, null)
    }

    fun bundledLuts(context: Context): List<BundledLut> {
        val names = try {
            context.assets.list(ASSET_DIR)?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        return names.filter { it.endsWith(".cube", ignoreCase = true) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
            .map { BundledLut("$ASSET_DIR/$it", it, bundledLabel(it)) }
    }

    fun loadBundled(context: Context, assetPath: String): CubeLut? {
        val key = "asset:$assetPath"
        synchronized(cacheLock) { cache[key] }?.let { return it }
        return try {
            val text = context.assets.open(assetPath).bufferedReader().use { it.readText() }
            val lut = CubeLut.parse(text)
            synchronized(cacheLock) { cache[key] = lut }
            lut
        } catch (_: Exception) {
            null
        }
    }

    fun uploadedLuts(context: Context): List<UploadedLut> {
        val raw = prefs(context).getString(KEY_UPLOADED, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id")
                    val label = o.optString("label")
                    if (id.isBlank()) continue
                    val f = uploadedFile(context, id)
                    if (f.exists() && f.length() > 0L) add(UploadedLut(id, label.ifBlank { id }))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun loadUploaded(context: Context, uploaded: UploadedLut): CubeLut? {
        val f = uploadedFile(context, uploaded.id)
        if (!f.exists() || f.length() <= 0L) return null
        val key = "uploaded:${uploaded.id}:${f.lastModified()}:${f.length()}"
        synchronized(cacheLock) { cache[key] }?.let { return it }
        return try {
            val lut = CubeLut.parse(f.readText())
            synchronized(cacheLock) { cache[key] = lut }
            lut
        } catch (_: Exception) {
            null
        }
    }

    fun applyUploaded(context: Context, filter: CanonSelphyPhotoFilter, uploaded: UploadedLut): Boolean =
        applyUploaded(context, filter.name, uploaded)

    fun applyUploaded(context: Context, filterId: String, uploaded: UploadedLut): Boolean {
        return try {
            val src = uploadedFile(context, uploaded.id)
            if (!src.exists() || src.length() <= 0L) return false
            val dest = file(context, filterId)
            dest.parentFile?.mkdirs()
            src.copyTo(dest, overwrite = true)
            prefs(context).edit().putString(nameKey(filterId), uploaded.label).apply()
            evictFilter(filterId)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun importFromUri(context: Context, uri: Uri): UploadedLut? {
        return try {
            val rawName = queryDisplayName(context, uri) ?: "lut.cube"
            val fileName = rawName.substringAfterLast('/').substringAfterLast('\\')
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: return null
            CubeLut.parse(text)
            val id = System.currentTimeMillis().toString()
            val dest = uploadedFile(context, id)
            dest.parentFile?.mkdirs()
            dest.writeText(text)
            val label = uniqueUploadedLabel(context, bundledLabel(fileName))
            val uploaded = UploadedLut(id, label)
            val next = JSONArray(prefs(context).getString(KEY_UPLOADED, "[]") ?: "[]")
            next.put(JSONObject().put("id", id).put("label", label))
            prefs(context).edit().putString(KEY_UPLOADED, next.toString()).apply()
            uploaded
        } catch (_: Exception) {
            null
        }
    }

    fun applyBundled(context: Context, filter: CanonSelphyPhotoFilter, bundled: BundledLut): Boolean =
        applyBundled(context, filter.name, bundled)

    fun applyBundled(context: Context, filterId: String, bundled: BundledLut): Boolean {
        return try {
            val dest = file(context, filterId)
            dest.parentFile?.mkdirs()
            context.assets.open(bundled.assetPath).use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
            if (!dest.exists() || dest.length() <= 0L) return false
            prefs(context).edit().putString(nameKey(filterId), bundled.label).apply()
            evictFilter(filterId)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun hasLut(context: Context, filter: CanonSelphyPhotoFilter): Boolean = hasLut(context, filter.name)

    fun hasLut(context: Context, filterId: String): Boolean =
        hasCustomLut(context, filterId) || defaultBundledFileName(filterId) != null

    private fun hasCustomLut(context: Context, filterId: String): Boolean {
        val f = file(context, filterId)
        return f.exists() && f.length() > 0L
    }

    fun displayName(context: Context, filter: CanonSelphyPhotoFilter): String? = displayName(context, filter.name)

    fun displayName(context: Context, filterId: String): String? {
        if (hasCustomLut(context, filterId)) {
            return prefs(context).getString(nameKey(filterId), null)?.trim()?.ifBlank { null }
                ?: "LUT"
        }
        val bundled = defaultBundledFileName(filterId) ?: return null
        return bundledLabel(bundled)
    }

    fun load(context: Context, filter: CanonSelphyPhotoFilter): CubeLut? = load(context, filter.name)

    fun load(context: Context, filterId: String): CubeLut? {
        val f = file(context, filterId)
        if (!f.exists() || f.length() <= 0L) {
            evictFilter(filterId)
            val bundled = defaultBundledFileName(filterId) ?: return null
            return loadBundled(context, "$ASSET_DIR/$bundled")
        }
        val key = "$filterId:${f.lastModified()}:${f.length()}"
        synchronized(cacheLock) { cache[key] }?.let { return it }
        return try {
            val lut = CubeLut.parse(f.readText())
            synchronized(cacheLock) {
                cache.keys.filter { it.startsWith("$filterId:") }.forEach { cache.remove(it) }
                cache[key] = lut
            }
            lut
        } catch (_: Exception) {
            null
        }
    }

    /** Parse assigned guest-filter cubes so preview/print do not hitch on first use. */
    fun preloadAssigned(context: Context) {
        val app = context.applicationContext
        previewFilters(app).forEach { entry ->
            try {
                load(app, entry.id)
            } catch (_: Exception) {
            }
        }
    }

    fun saveFromUri(context: Context, filter: CanonSelphyPhotoFilter, uri: Uri): Boolean =
        saveFromUri(context, filter.name, uri)

    fun saveFromUri(context: Context, filterId: String, uri: Uri): Boolean {
        val uploaded = importFromUri(context, uri) ?: return false
        return applyUploaded(context, filterId, uploaded)
    }

    fun clear(context: Context, filter: CanonSelphyPhotoFilter) = clear(context, filter.name)

    fun clear(context: Context, filterId: String) {
        try {
            file(context, filterId).delete()
        } catch (_: Exception) {
        }
        prefs(context).edit().remove(nameKey(filterId)).apply()
        evictFilter(filterId)
    }

    fun clearAllGuest(context: Context) {
        catalog(context).forEach { clear(context, it.id) }
        defaultGuestSlots().forEach { clear(context, it) }
        saveCatalog(context, defaultCatalog())
        prefs(context).edit().putInt(KEY_CATALOG_VERSION, CATALOG_VERSION).apply()
    }

    fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun uniqueUploadedLabel(context: Context, raw: String): String {
        val base = raw.removeSuffix(".cube").removeSuffix(".CUBE").ifBlank { "LUT" }
        val existing = uploadedLuts(context).map { it.label.lowercase() }.toMutableSet()
        if (base.lowercase() !in existing) return base
        var n = 2
        while ("$base ($n)".lowercase() in existing) n++
        return "$base ($n)"
    }

    private fun bundledLabel(fileName: String): String {
        val base = fileName.removeSuffix(".cube").removeSuffix(".CUBE")
        if (base.equals("DramaticWarm", ignoreCase = true)) return "Retro"
        return base.replace(Regex("([a-z])([A-Z0-9])"), "$1 $2")
    }

    private fun uploadedFile(context: Context, id: String): File =
        File(File(File(context.filesDir, DIR), UPLOADED_DIR), "$id.cube")

    private fun file(context: Context, filterId: String): File =
        File(File(context.filesDir, DIR), "$filterId.cube")

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun nameKey(filterId: String) = "lut_name_$filterId"

    private fun evictFilter(filterId: String) {
        synchronized(cacheLock) {
            cache.keys.filter { it.startsWith("$filterId:") }.forEach { cache.remove(it) }
        }
    }

    private fun nextFilterName(existing: List<FilterEntry>): String {
        var n = existing.size + 1
        var candidate = "Filter $n"
        val names = existing.map { it.name.lowercase() }.toSet()
        while (candidate.lowercase() in names) {
            n++
            candidate = "Filter $n"
        }
        return candidate
    }

    private fun uniqueFilterName(existing: List<FilterEntry>, desired: String): String {
        val names = existing.map { it.name.lowercase() }.toSet()
        if (desired.lowercase() !in names) return desired
        var n = 2
        while ("$desired ($n)".lowercase() in names) n++
        return "$desired ($n)"
    }
}
