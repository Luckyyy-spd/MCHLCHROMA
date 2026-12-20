package com.photobooth.app

import android.content.Context

/**
 * Canon Selphy **4R** layouts **A–L** (ids **1–12**) plus user-created layouts (**101+**).
 * Composition: [CanonSelphyTemplateCompositor].
 * Intent extra: [PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID].
 */
object CanonSelphyLayoutRegistry {

    data class Entry(
        val id: Int,
        val letter: String,
        val title: String,
        val subtitle: String,
        val photoCount: Int,
        val boothLayoutMode: String,
        val paperInchesHint: String,
        val feasibleWithCurrentBooth: Boolean,
        val caveat: String
    )

    const val BOOTH_SELPHY6 = "selphy6"
    const val BOOTH_SELPHY8 = "selphy8"
    const val CUSTOM_LAYOUT_ID_MIN = SelphyCustomLayoutStore.ID_MIN

    fun isBuiltInLayoutId(id: Int): Boolean = id in 1..12
    fun isCustomLayoutId(id: Int): Boolean = id >= CUSTOM_LAYOUT_ID_MIN
    fun isSelphyLayoutId(id: Int): Boolean = isBuiltInLayoutId(id) || isCustomLayoutId(id)

    val entries: List<Entry> = listOf(
        Entry(1, "A", "Layout 1", "3 poses · mirrored on both strips", 3, BOOTH_SELPHY6, "4R landscape", true, ""),
        Entry(2, "B", "Layout B", "3 poses · mirrored (compact strip)", 3, BOOTH_SELPHY6, "4R landscape", true, ""),
        Entry(3, "C", "Layout 2", "4 poses · mirrored on both strips", 4, BOOTH_SELPHY8, "4R landscape", true, ""),
        Entry(4, "D", "Layout D", "4 poses · mirrored (compact strip)", 4, BOOTH_SELPHY8, "4R landscape", true, ""),
        Entry(5, "E", "Layout E", "Left 1½-cell landscape top + 3 landscape (row)", 4, "2x2", "4R landscape", true, ""),
        Entry(6, "F", "Layout F", "2×2 grid · bottom margin", 4, "2x2", "4R landscape", true, ""),
        Entry(7, "G", "Layout G", "2 left stack + 1 top-right", 3, "trio", "4R landscape", true, ""),
        Entry(8, "H", "Layout 4", "2×2 grid · portrait 4×6 · space below", 4, "2x2", "4R portrait", true, ""),
        Entry(9, "I", "Layout I", "2 left stack", 2, "2x2", "4R landscape", true, ""),
        Entry(10, "J", "Layout J", "2 across · full width", 2, "2x2", "4R landscape", true, ""),
        Entry(11, "K", "Layout 3", "2 stacked + ¼-cell band below", 2, "2x2", "4R portrait", true, ""),
        Entry(12, "L", "Layout L", "Full bleed photo + text strip", 1, "single", "4R landscape", true, "")
    )

    fun entry(id: Int): Entry? = entries.find { it.id == id }

    fun resolveEntry(ctx: Context, id: Int): Entry? =
        entry(id) ?: SelphyCustomLayoutStore.asEntry(ctx, id)

    fun boothMapping(id: Int): Entry =
        entry(id) ?: entries.last()

    fun photoCount(ctx: Context, id: Int): Int =
        if (isCustomLayoutId(id)) SelphyCustomLayoutStore.photoCount(ctx, id)
        else boothMapping(id).photoCount

    fun chooserEntries(ctx: Context): List<Entry> =
        chooserEntriesByDisplayNumber +
            SelphyCustomLayoutStore.list(ctx).mapNotNull { SelphyCustomLayoutStore.asEntry(ctx, it.id) }

    /** Guest Choose layout tiles — at most [SelphyCustomLayoutStore.MAX_ON_CHOOSER]. */
    fun selectedChooserEntries(ctx: Context): List<Entry> =
        SelphyCustomLayoutStore.selectedLayoutIds(ctx).mapNotNull { resolveEntry(ctx, it) }

    /**
     * Layouts allowed on the Choose layout showcase grid + template-editor picker (A,C,K,H only).
     * Full [entries] stays available for decoding / printing existing sessions.
     */
    val chooserVisibleLayoutIds: List<Int> = listOf(1, 3, 11, 8)

    val chooserEntries: List<Entry>
        get() = chooserVisibleLayoutIds.mapNotNull(::entry)

    /** Chooser + template-editor layouts in display order (Layout 1 → 4). */
    val chooserEntriesByDisplayNumber: List<Entry>
        get() = chooserEntries.sortedBy { editorChooserDisplayNumber(it.id) }

    fun isChooserSelectableLayout(id: Int): Boolean = id in chooserVisibleLayoutIds

    fun isChooserSelectableLayout(ctx: Context, id: Int): Boolean =
        id in chooserVisibleLayoutIds || SelphyCustomLayoutStore.contains(ctx, id)

    fun coerceToChooserLayoutId(id: Int): Int =
        id.takeIf { isChooserSelectableLayout(it) } ?: chooserEntries.firstOrNull()?.id ?: 1

    fun coerceToChooserLayoutId(ctx: Context, id: Int): Int {
        if (SelphyCustomLayoutStore.contains(ctx, id)) return id
        return coerceToChooserLayoutId(id)
    }

    /** Template-editor spinner label: A→1, C→2, K→3, H→4. */
    fun editorChooserDisplayNumber(id: Int): Int = when (id) {
        1 -> 1
        3 -> 2
        8 -> 4
        11 -> 3
        else -> id
    }

    fun chooserDisplayLabel(id: Int): String =
        entry(id)?.let { "Layout ${editorChooserDisplayNumber(id)}" } ?: "Layout $id"

    fun chooserDisplayLabel(ctx: Context, id: Int): String =
        SelphyCustomLayoutStore.find(ctx, id)?.name
            ?: builtInNameOverride(ctx, id)
            ?: chooserDisplayLabel(id)

    private const val BUILTIN_NAMES_PREFS = "selphy_builtin_layout_names"

    private fun builtInNameKey(id: Int) = "name_$id"

    fun builtInNameOverride(ctx: Context, id: Int): String? {
        if (!isBuiltInLayoutId(id)) return null
        return ctx.getSharedPreferences(BUILTIN_NAMES_PREFS, Context.MODE_PRIVATE)
            .getString(builtInNameKey(id), null)
            ?.takeIf { it.isNotBlank() }
    }

    /** Blank [newName] restores the default "Layout N" label. */
    fun renameBuiltIn(ctx: Context, id: Int, newName: String): Boolean {
        if (!isBuiltInLayoutId(id)) return false
        val trimmed = newName.trim()
        ctx.getSharedPreferences(BUILTIN_NAMES_PREFS, Context.MODE_PRIVATE).edit().apply {
            if (trimmed.isEmpty()) remove(builtInNameKey(id)) else putString(builtInNameKey(id), trimmed)
        }.apply()
        return true
    }

    /** Default preview thumbnail in `drawable/` or `assets/` for chooser-visible layouts. */
    fun chooserDefaultPreviewAssetFile(id: Int): String? = when (id) {
        1 -> "layout_1.png"
        3 -> "layout_2.png"
        8 -> "layout_4.png"
        11 -> "layout_3.png"
        else -> null
    }

    /** Used for preview screens; A–D dual strip + K/H portrait phone layout. */
    fun portraitPhonePreview(id: Int): Boolean =
        id in 1..4 || id == 11 || id == 8 || isCustomLayoutId(id)

    /** Portrait-shaped **page** in the template editor (4×6 preview) for **A–D**, **H**, **K**; activity stays landscape. */
    fun portraitEditorCanvas(id: Int): Boolean = portraitPhonePreview(id)

    /** Physical **4×6″ portrait** print (**A–D**, **H**, **K**); other Selphy layouts are 6×4″ landscape. */
    fun portraitPaper(id: Int): Boolean = id in 1..4 || id == 8 || id == 11 || isCustomLayoutId(id)
}
