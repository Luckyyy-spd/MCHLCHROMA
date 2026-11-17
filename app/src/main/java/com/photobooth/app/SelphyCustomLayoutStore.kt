package com.photobooth.app

import android.content.Context
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject

/**
 * User-created 4R layouts (ids **101+**) with editable photo holders.
 * Overlay designs still live in [SelphyCustomTemplateStore].
 */
object SelphyCustomLayoutStore {

    const val ID_MIN = 101
    const val MAX_PHOTO_SLOTS = 8
    const val MAX_LAYOUTS = 16
    const val MAX_ON_CHOOSER = 4
    const val PHOTO_SLOT_FILE = "photo_slot"

    private const val PREFS_NAME = SelphyCustomTemplateStore.PREFS_NAME
    private const val KEY_CATALOG = "selphy_custom_layouts_json"
    private const val CHOOSER_PREFS = "BackgroundPrefs"

    data class CustomLayout(
        val id: Int,
        val name: String,
        val portrait: Boolean = true,
    )

    fun isCustom(layoutId: Int): Boolean = layoutId >= ID_MIN

    fun contains(ctx: Context, layoutId: Int): Boolean = list(ctx).any { it.id == layoutId }

    fun list(ctx: Context): List<CustomLayout> = loadCatalog(ctx)

    fun find(ctx: Context, layoutId: Int): CustomLayout? = list(ctx).find { it.id == layoutId }

    fun photoSlotLayers(
        ctx: Context,
        layoutId: Int,
        designId: String? = null,
    ): List<SelphyCustomTemplateStore.Layer> {
        if (!isCustom(layoutId)) return emptyList()
        val design = if (designId.isNullOrBlank()) {
            SelphyCustomTemplateStore.activeDesign(ctx, layoutId)
        } else {
            SelphyCustomTemplateStore.designById(ctx, layoutId, designId)
        } ?: return emptyList()
        return design.layers
            .filter { it.kind == SelphyCustomTemplateStore.KIND_PHOTO_SLOT }
            .sortedBy { it.zOrder }
    }

    fun photoSlotRects(
        ctx: Context,
        layoutId: Int,
        designId: String? = null,
    ): List<RectF> = photoSlotLayers(ctx, layoutId, designId).map { layer ->
        RectF(
            layer.normLeft,
            layer.normTop,
            (layer.normLeft + layer.normWidth).coerceAtMost(1f),
            (layer.normTop + layer.normHeight).coerceAtMost(1f),
        )
    }

    fun photoCount(ctx: Context, layoutId: Int, designId: String? = null): Int {
        val slots = photoSlotLayers(ctx, layoutId, designId)
        if (slots.isEmpty()) return 0
        return slots.map { it.photoIndex.coerceAtLeast(0) }.distinct().size
    }

    fun photoSlotCount(ctx: Context, layoutId: Int, designId: String? = null): Int =
        photoSlotLayers(ctx, layoutId, designId).size

    fun photoNormRectsOrNull(
        ctx: Context,
        layoutId: Int,
        designId: String? = null,
    ): List<RectF>? = if (isCustom(layoutId)) photoSlotRects(ctx, layoutId, designId) else null

    fun photoSourceIndicesOrNull(
        ctx: Context,
        layoutId: Int,
        designId: String? = null,
    ): IntArray? {
        if (!isCustom(layoutId)) return null
        val slots = photoSlotLayers(ctx, layoutId, designId)
        if (slots.isEmpty()) return null
        return IntArray(slots.size) { slots[it].photoIndex.coerceAtLeast(0) }
    }

    fun firstSlotAspectRatio(ctx: Context, layoutId: Int): Float {
        val r = photoSlotRects(ctx, layoutId).firstOrNull() ?: return 4f / 6f
        val dx = (r.right - r.left).coerceAtLeast(0.001f)
        val dy = (r.bottom - r.top).coerceAtLeast(0.001f)
        return (dx / dy) * (4f / 6f)
    }

    fun asEntry(ctx: Context, layoutId: Int): CanonSelphyLayoutRegistry.Entry? {
        val layout = find(ctx, layoutId) ?: return null
        val unique = photoCount(ctx, layoutId)
        val holders = photoSlotCount(ctx, layoutId)
        return CanonSelphyLayoutRegistry.Entry(
            id = layout.id,
            letter = "C",
            title = layout.name,
            subtitle = if (holders == 1) "1 photo holder" else "$holders photo holders",
            photoCount = unique.coerceAtLeast(1),
            boothLayoutMode = "custom",
            paperInchesHint = "4R portrait",
            feasibleWithCurrentBooth = true,
            caveat = "",
        )
    }

    fun create(ctx: Context, name: String): CustomLayout? {
        val existing = loadCatalog(ctx)
        if (existing.size >= MAX_LAYOUTS) return null
        val id = nextId(existing)
        val layout = CustomLayout(
            id = id,
            name = uniqueName(name.trim().ifBlank { defaultName(existing) }, existing),
        )
        saveCatalog(ctx, existing + layout)
        SelphyCustomTemplateStore.ensureBookForLayout(ctx, id)
        assignToChooser(ctx, id)
        return layout
    }

    fun rename(ctx: Context, layoutId: Int, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val existing = loadCatalog(ctx)
        if (existing.none { it.id == layoutId }) return false
        val others = existing.filter { it.id != layoutId }
        saveCatalog(
            ctx,
            existing.map { if (it.id == layoutId) it.copy(name = uniqueName(trimmed, others)) else it },
        )
        return true
    }

    fun delete(ctx: Context, layoutId: Int): Boolean {
        if (!isCustom(layoutId)) return false
        val existing = loadCatalog(ctx)
        if (existing.none { it.id == layoutId }) return false
        saveCatalog(ctx, existing.filter { it.id != layoutId })
        SelphyCustomTemplateStore.purgeLayout(ctx, layoutId)
        unassignFromChooser(ctx, layoutId)
        return true
    }

    fun defaultName(existing: List<CustomLayout> = emptyList()): String {
        var n = existing.size + 5
        var candidate = "Layout $n"
        val names = existing.map { it.name.lowercase() }.toSet()
        while (candidate.lowercase() in names) {
            n++
            candidate = "Layout $n"
        }
        return candidate
    }

    fun defaultPhotoSlotLayer(index: Int = 0): SelphyCustomTemplateStore.Layer {
        val (left, top, w, h) = if (index == 0) {
            listOf(0.08f, 0.08f, 0.84f, 0.84f)
        } else {
            val col = (index - 1) % 2
            val row = (index - 1) / 2
            listOf(0.08f + col * 0.46f, 0.08f + row * 0.30f, 0.38f, 0.28f)
        }
        return SelphyCustomTemplateStore.Layer(
            id = java.util.UUID.randomUUID().toString(),
            fileName = PHOTO_SLOT_FILE,
            zOrder = index,
            normLeft = left.coerceIn(0f, 0.9f),
            normTop = top.coerceIn(0f, 0.9f),
            normWidth = w,
            normHeight = h,
            behindPhotoSlots = true,
            kind = SelphyCustomTemplateStore.KIND_PHOTO_SLOT,
            printOnly = false,
            photoIndex = index,
            reflected = false,
        )
    }

    private fun nextId(existing: List<CustomLayout>): Int {
        val used = existing.map { it.id }.toSet()
        var id = ID_MIN
        while (id in used) id++
        return id
    }

    private fun uniqueName(desired: String, existing: List<CustomLayout>): String {
        val names = existing.map { it.name.lowercase() }.toSet()
        if (desired.lowercase() !in names) return desired
        var n = 2
        var candidate = "$desired $n"
        while (candidate.lowercase() in names) {
            n++
            candidate = "$desired $n"
        }
        return candidate
    }

    private fun loadCatalog(ctx: Context): List<CustomLayout> {
        val raw = prefs(ctx).getString(KEY_CATALOG, null) ?: return emptyList()
        return try {
            val arr = JSONObject(raw).optJSONArray("layouts") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id", 0)
                    if (id < ID_MIN) continue
                    add(
                        CustomLayout(
                            id = id,
                            name = o.optString("name", "Layout $id"),
                            portrait = o.optBoolean("portrait", true),
                        ),
                    )
                }
            }.sortedBy { it.id }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveCatalog(ctx: Context, layouts: List<CustomLayout>) {
        val arr = JSONArray()
        layouts.forEach { layout ->
            arr.put(
                JSONObject().apply {
                    put("id", layout.id)
                    put("name", layout.name)
                    put("portrait", layout.portrait)
                },
            )
        }
        prefs(ctx).edit().putString(KEY_CATALOG, JSONObject().put("layouts", arr).toString()).commit()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun chooserPrefs(ctx: Context) =
        ctx.getSharedPreferences(CHOOSER_PREFS, Context.MODE_PRIVATE)

    private fun chooserSlotKey(slot: Int) = "canon_selphy_chooser_slot_$slot"
    private fun chooserEnabledKey(slot: Int) = "canon_selphy_chooser_slot_${slot}_enabled"

    private val defaultChooserIds = intArrayOf(1, 3, 11, 8)

    fun isValidChooserLayout(ctx: Context, layoutId: Int): Boolean =
        layoutId in CanonSelphyLayoutRegistry.chooserVisibleLayoutIds || contains(ctx, layoutId)

    /** Layouts currently shown on Choose layout, in tile order (1–4). */
    fun selectedLayoutIds(ctx: Context): List<Int> {
        val p = chooserPrefs(ctx)
        val ids = (0 until MAX_ON_CHOOSER).mapNotNull { slot ->
            if (!p.getBoolean(chooserEnabledKey(slot), true)) return@mapNotNull null
            val raw =
                if (p.contains(chooserSlotKey(slot))) p.getInt(chooserSlotKey(slot), defaultChooserIds[slot])
                else defaultChooserIds[slot]
            raw.takeIf { isValidChooserLayout(ctx, it) }
        }.distinct()
        return if (ids.isEmpty()) defaultChooserIds.toList() else ids
    }

    fun setSelectedLayoutIds(ctx: Context, layoutIds: List<Int>): List<Int> {
        val cleaned = layoutIds.filter { isValidChooserLayout(ctx, it) }.distinct().take(MAX_ON_CHOOSER)
        val final = if (cleaned.isEmpty()) listOf(defaultChooserIds[0]) else cleaned
        val p = chooserPrefs(ctx)
        val ed = p.edit()
        for (slot in 0 until MAX_ON_CHOOSER) {
            if (slot < final.size) {
                ed.putInt(chooserSlotKey(slot), final[slot])
                ed.putBoolean(chooserEnabledKey(slot), true)
            } else {
                ed.putBoolean(chooserEnabledKey(slot), false)
            }
        }
        ed.apply()
        return final
    }

    fun assignToChooser(ctx: Context, layoutId: Int): Boolean {
        if (!isValidChooserLayout(ctx, layoutId)) return false
        val current = selectedLayoutIds(ctx)
        if (layoutId in current) return true
        if (current.size >= MAX_ON_CHOOSER) return false
        setSelectedLayoutIds(ctx, current + layoutId)
        return true
    }

    fun unassignFromChooser(ctx: Context, layoutId: Int) {
        setSelectedLayoutIds(ctx, selectedLayoutIds(ctx).filter { it != layoutId })
    }
}
