package com.photobooth.app

/**
 * When the editor canvas is **portrait** (4×6) but **print** is **landscape** (6×4), overlay rects
 * are stored in print norm and must be transposed for the editor. Portrait print layouts (**A–D**, **H**, **K**)
 * use the same norm space in editor and on paper — no remap.
 */
object SelphyEditorOverlayNorm {

    /** True only when editor is portrait-shaped but print page is landscape (legacy dual-strip on 6×4). */
    fun needsLandscapePrintEditorRemap(layoutId: Int): Boolean =
        CanonSelphyLayoutRegistry.portraitEditorCanvas(layoutId) &&
            !CanonSelphyTemplateCompositor.isPortraitPage(layoutId)

    /** Print (landscape) normalized rect → editor portrait norm (left, top, width, height). */
    fun dualStripPrintNormToEditorPortrait(
        nl: Float,
        nt: Float,
        nw: Float,
        nh: Float
    ): Quad {
        return Quad(nt, nl, nh, nw)
    }

    /** Editor portrait norm → print landscape norm for storage / [SelphyCustomTemplateStore.drawOverlayLayers]. */
    fun dualStripEditorPortraitToPrintNorm(
        eu: Float,
        ev: Float,
        ew: Float,
        eh: Float
    ): Quad {
        return Quad(ev, eu, eh, ew)
    }

    data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)
}
