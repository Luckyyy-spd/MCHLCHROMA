package com.photobooth.app

import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * Normalized (0–1) slot rectangles on the **print page** — same space as [CanonSelphyTemplateCompositor].
 * **A–D:** [normalizedRectsPrintOrder] trims strips for even left/right margins when cut at page center;
 * take-photo still uses [normalizedRectsBoothDualStrip] (legacy strip width).
 * **H, K, L:** print may include a bottom margin/footer band; take-photo uses [normalizedRectsBoothSelphyH] / [normalizedRectsBoothSelphyK] / [normalizedRectsBoothSelphyL] (no print-only spacer where noted).
 */
object CanonSelphyGeometry {

    /**
     * Landscape dual-strip layout **only for booth take-photo** (A–D): wider strips, narrow center gap — unchanged
     * so grid + camera crop match what guests see when capturing.
     */
    fun normalizedRectsBoothDualStrip(templateId: Int): List<RectF> = when (templateId) {
        1 -> dualStripNormRects(3, compactVertically = false, forFinalPrint = false)
        2 -> dualStripNormRects(3, compactVertically = true, forFinalPrint = false)
        3 -> dualStripNormRects(4, compactVertically = false, forFinalPrint = false)
        4 -> dualStripNormRects(4, compactVertically = true, forFinalPrint = false)
        else -> normalizedRectsPrintOrder(templateId)
    }

    /**
     * Layout **E** take-photo only: top slot **full inner width**; print/editor use [normalizedRectsPrintOrder] (narrower top).
     */
    fun normalizedRectsBoothSelphyE(): List<RectF> = layoutESlotRects(fullWidthTop = true)

    /**
     * Layout **H** take-photo only: 2×2 grid fills capture frame (no print-only blank band below).
     * Print order matches **row-major** TL → TR → BL → BR ([normalizedRectsPrintOrder] for id **8**).
     */
    fun normalizedRectsBoothSelphyH(): List<RectF> {
        val m = 0.036f
        val top = 0.038f
        val bottom = m
        val g = 0.014f
        val wIn = 1f - 2f * m
        val hIn = (1f - top - bottom).coerceAtLeast(0.2f)
        val cellW = (wIn - g) / 2f
        val cellH = (hIn - g) / 2f
        val y1 = top
        val y2 = top + cellH + g
        val xL = m
        val xR = m + cellW + g
        return listOf(
            RectF(xL, y1, xL + cellW, y1 + cellH),
            RectF(xR, y1, xR + cellW, y1 + cellH),
            RectF(xL, y2, xL + cellW, y2 + cellH),
            RectF(xR, y2, xR + cellW, y2 + cellH),
        )
    }

    /**
     * Layout **K** take-photo only: two stacked cells fill the portrait grid (no print-only **¼-cell** band below).
     */
    fun normalizedRectsBoothSelphyK(): List<RectF> {
        val m = 0.038f
        val top = 0.034f
        val mid = 0.50f
        val gv = 0.018f
        val h = (mid - top - gv / 2)
        return listOf(
            RectF(m, top, 1f - m, top + h),
            RectF(m, mid + gv / 2, 1f - m, mid + gv / 2 + h)
        )
    }

    /**
     * Layout **L** take-photo only: single cell **fills the capture grid** edge-to-edge (full width);
     * print/editor still use [normalizedRectsPrintOrder] insets + footer band.
     */
    fun normalizedRectsBoothSelphyL(): List<RectF> =
        listOf(RectF(0f, 0f, 1f, 1f))

    /** Slot rectangles in **composition draw order** (indices match permuted source lists in compose). */
    fun normalizedRectsPrintOrder(templateId: Int): List<RectF> {
        val out = ArrayList<RectF>()
        when (templateId) {
            // A–D: same 4R page; narrower strips + gutter = 2×side margin so each half has matching side margins at cut
            1 -> return dualStripNormRects(
                3,
                compactVertically = false,
                bottomReserveBands = 1f,
                forFinalPrint = true,
                printSideMargin = DUAL_STRIP_PRINT_SIDE_MARGIN_LAYOUT_1_2,
            )
            2 -> return dualStripNormRects(3, compactVertically = true, topReserveBands = 0.5f, bottomReserveBands = 0.5f, forFinalPrint = true)
            3 -> return dualStripNormRects(
                4,
                compactVertically = false,
                bottomReserveBands = 0.5f,
                forFinalPrint = true,
                printSideMargin = DUAL_STRIP_PRINT_SIDE_MARGIN_LAYOUT_1_2,
            )
            4 -> return dualStripNormRects(4, compactVertically = true, topReserveBands = 0.5f, forFinalPrint = true)
            5 -> return layoutESlotRects(fullWidthTop = false)
            6 -> {
                // F: 2×2 grid; bottom margin = **¼ cell height** (taller cells, less empty space below)
                val g = 0.012f
                val top = 0.035f
                val m = 0.05f
                val cellW = (1f - 2f * m - g) / 2f
                val cellH = (1f - m - top - g) / 2.25f
                for (row in 0 until 2) {
                    for (col in 0 until 2) {
                        val l = m + col * (cellW + g)
                        val t = top + row * (cellH + g)
                        out += RectF(l, t, l + cellW, t + cellH)
                    }
                }
            }
            7 -> {
                val g = 0.01f
                val midX = 0.5f * (1f - g)
                val midXp = 0.5f * (1f + g)
                out += RectF(0.032f, 0.032f, midX, 0.50f)
                out += RectF(0.032f, 0.52f, midX, 0.968f)
                out += RectF(midXp, 0.032f, 0.968f, 0.50f)
            }
            8 -> {
                // H: portrait 4×6; 2×2 + reserved band below photo block (TL, TR, BL, BR — same as capture row-major).
                val m = 0.042f
                val top = 0.036f
                val g = 0.014f
                val bottomReserve = 0.12f
                val gridBottom = 1f - m - bottomReserve
                val wIn = (1f - 2f * m).coerceAtLeast(0.1f)
                val usableV = gridBottom - top - g
                val cellW = (wIn - g) / 2f
                val cellH = usableV / 2f
                val xL = m
                val xR = m + cellW + g
                val y1 = top
                val y2 = top + cellH + g
                out += RectF(xL, y1, xL + cellW, y1 + cellH)
                out += RectF(xR, y1, xR + cellW, y1 + cellH)
                out += RectF(xL, y2, xL + cellW, y2 + cellH)
                out += RectF(xR, y2, xR + cellW, y2 + cellH)
            }
            9 -> {
                val g = 0.01f
                val midX = 0.5f * (1f - g)
                out += RectF(0.032f, 0.032f, midX, 0.50f)
                out += RectF(0.032f, 0.52f, midX, 0.968f)
            }
            10 -> {
                // J: full side margins + gap; **landscape** row height, **vertically centered** on page
                val m = 0.030f
                val g = 0.012f
                val wIn = 1f - 2f * m
                val cellW = (wIn - g) / 2f
                val left1 = m
                val left2 = m + cellW + g
                val h = 0.435f
                val top = (1f - h) / 2f
                out += RectF(left1, top, left1 + cellW, top + h)
                out += RectF(left2, top, left2 + cellW, top + h)
            }
            11 -> {
                // K: portrait 4×6; two stacked cells + **¼ cell** blank below for overlays / balance
                val m = 0.038f
                val top = 0.034f
                val gv = 0.018f
                val h = (1f - m - top - gv) / 2.25f
                val y1b = top + h
                val y2t = y1b + gv
                val y2b = y2t + h
                out += RectF(m, top, 1f - m, y1b)
                out += RectF(m, y2t, 1f - m, y2b)
            }
            12 -> {
                // L: single landscape photo fills page; **narrow** band at bottom for footer text
                val m = 0.045f
                val textBand = 0.072f
                val photoBottom = 1f - m - textBand
                out += RectF(m, m, 1f - m, photoBottom)
            }
            else -> out += RectF(0.05f, 0.05f, 0.95f, 0.95f)
        }
        return out
    }

    /**
     * Layout **K** on a **landscape 6×4** page (chooser / combi thumbnails only): two cells **side by side** —
     * same relationship as portrait stacked pair **rotated counter-clockwise**.
     */
    fun normalizedRectsLandscapeKChooserPreview(): List<RectF> {
        val mv = 0.038f
        val mh = 0.034f
        val gh = 0.018f
        val cw = (1f - 2f * mh - gh) / 2f
        val x2 = mh + cw + gh
        return listOf(
            RectF(mh, mv, mh + cw, 1f - mv),
            RectF(x2, mv, x2 + cw, 1f - mv),
        )
    }

    /** Slot layout indexed for **booth capture order** (photo 1 … N as taken). */
    fun normalizedRectsCaptureOrder(templateId: Int): List<RectF> {
        val base = when {
            templateId in 1..4 -> normalizedRectsBoothDualStrip(templateId)
            templateId == 5 -> normalizedRectsBoothSelphyE()
            templateId == 8 -> normalizedRectsBoothSelphyH()
            templateId == 11 -> normalizedRectsBoothSelphyK()
            templateId == 12 -> normalizedRectsBoothSelphyL()
            else -> normalizedRectsPrintOrder(templateId)
        }
        return when (templateId) {
            1, 2 -> listOf(base[0], base[1], base[2])
            3, 4 -> listOf(base[0], base[1], base[2], base[3])
            else -> List(base.size) { base[it] }
        }
    }

    /**
     * One **dual-strip** photo cell’s width÷height for **camera / take-photo** (booth geometry for A–D, E top slot on E).
     */
    fun dualStripCellAspectRatioForTemplate(templateId: Int): Float {
        val r = when (templateId) {
            in 1..4 -> normalizedRectsBoothDualStrip(templateId).first()
            5 -> normalizedRectsBoothSelphyE().first()
            8 -> normalizedRectsBoothSelphyH().first()
            11 -> normalizedRectsBoothSelphyK().first()
            12 -> normalizedRectsBoothSelphyL().first()
            else -> normalizedRectsPrintOrder(templateId).first()
        }
        val dx = (r.right - r.left).coerceAtLeast(0.001f)
        val dy = (r.bottom - r.top).coerceAtLeast(0.001f)
        return (dx / dy) * (6f / 4f)
    }

    /**
     * Layout E: one top + three bottom. [fullWidthTop] true = full inner width (booth); false = 1.5× bottom cell (print/editor).
     */
    private fun layoutESlotRects(fullWidthTop: Boolean): List<RectF> {
        val m = 0.032f
        val gh = 0.012f
        val gv = 0.012f
        val wIn = 1f - 2f * m
        val hIn = 1f - 2f * m
        val hBot = 0.30f
        val hTop = (hIn - gv - hBot).coerceAtLeast(0.12f)
        val cw = (wIn - 2f * gh) / 3f
        val topW = if (fullWidthTop) wIn else 1.5f * cw
        val topLeft = m
        val rowY = m + hTop + gv
        return buildList {
            add(RectF(topLeft, m, topLeft + topW, m + hTop))
            var x = m
            repeat(3) {
                add(RectF(x, rowY, x + cw, rowY + hBot))
                x += cw + gh
            }
        }
    }

    /**
     * @param forFinalPrint when true (A–D output): `stripGap = 2×sideMargin`, `stripW = 0.5 − 2×sideMargin` so a center cut
     *        at 0.5 gives each half the same side inset to the photos as the outer page margin.
     * @param topReserveBands blank above first row, measured in units of one **photo cell** height
     * @param bottomReserveBands blank below last row, same units
     */
    private fun dualStripNormRects(
        perStrip: Int,
        compactVertically: Boolean,
        topReserveBands: Float = 0f,
        bottomReserveBands: Float = 0f,
        forFinalPrint: Boolean = false,
        printSideMargin: Float? = null,
    ): List<RectF> {
        val list = ArrayList<RectF>()
        val stripW: Float
        val stripGap: Float
        val m: Float
        val cellInset: Float
        if (forFinalPrint) {
            m = printSideMargin ?: DUAL_STRIP_PRINT_SIDE_MARGIN
            stripGap = 2f * m
            stripW = 0.5f - 2f * m
            cellInset = if (printSideMargin != null) 0.004f else 0.012f
        } else {
            stripW = DUAL_STRIP_BOOTH_STRIP_WIDTH
            stripGap = DUAL_STRIP_BOOTH_CENTER_GAP
            m = (1f - 2f * stripW - stripGap) / 2f
            cellInset = 0.012f
        }
        val lx = m
        val rx = m + stripW + stripGap
        val photoTop = if (compactVertically) 0.052f else 0.03f
        val photoBottom = if (compactVertically) 0.948f else 0.97f
        val gv = 0.008f
        val nGaps = perStrip - 1
        val denom = topReserveBands + perStrip + bottomReserveBands
        val band = (photoBottom - photoTop - nGaps * gv) / denom
        val y0 = photoTop + topReserveBands * band
        for (col in 0..1) {
            val x0 = if (col == 0) lx else rx
            var y = y0
            repeat(perStrip) {
                val b = y + band
                list += RectF(x0 + cellInset, y, x0 + stripW - cellInset, b)
                y = b + gv
            }
        }
        return list
    }

    /**
     * Dual-strip rects in **portrait 4×6** norm space (x = 4″, y = 6″): two columns, N rows.
     * Used for A–D on-phone preview so layout matches reference strips and fills the page.
     */
    fun normalizedRectsPortraitDualStripPreview(templateId: Int): List<RectF> = when (templateId) {
        1 -> dualStripPortraitPreviewNormRects(
            3,
            false,
            0f,
            1f,
            forFinalPrint = true,
            printSideMargin = DUAL_STRIP_PRINT_SIDE_MARGIN_LAYOUT_1_2,
        )
        2 -> dualStripPortraitPreviewNormRects(3, true, 0.5f, 0.5f, forFinalPrint = true)
        3 -> dualStripPortraitPreviewNormRects(
            4,
            false,
            0f,
            0.5f,
            forFinalPrint = true,
            printSideMargin = DUAL_STRIP_PRINT_SIDE_MARGIN_LAYOUT_1_2,
        )
        4 -> dualStripPortraitPreviewNormRects(4, true, 0.5f, 0f, forFinalPrint = true)
        else -> normalizedRectsPrintOrder(templateId)
    }

    private fun dualStripPortraitPreviewNormRects(
        perStrip: Int,
        compactVerticallyInStrip: Boolean,
        topReserveBands: Float = 0f,
        bottomReserveBands: Float = 0f,
        forFinalPrint: Boolean = false,
        printSideMargin: Float? = null,
    ): List<RectF> {
        val list = ArrayList<RectF>()
        // Portrait preview: x is strip axis — match final print strip math when [forFinalPrint], else legacy booth preview scale.
        val stripW: Float
        val stripGap: Float
        val m: Float
        val cellInset: Float
        if (forFinalPrint) {
            m = printSideMargin ?: DUAL_STRIP_PRINT_SIDE_MARGIN
            stripGap = 2f * m
            stripW = 0.5f - 2f * m
            cellInset = if (printSideMargin != null) 0.004f else 0.01f
        } else {
            stripW = 0.468f
            stripGap = 0.018f
            m = ((1f - 2f * stripW - stripGap) / 2f).coerceAtLeast(0.018f)
            cellInset = 0.01f
        }
        val lx = m
        val rx = m + stripW + stripGap
        val photoTop = if (compactVerticallyInStrip) 0.045f else 0.022f
        val photoBottom = if (compactVerticallyInStrip) 0.955f else 0.976f
        val gv = 0.007f
        val nGaps = perStrip - 1
        val denom = topReserveBands + perStrip + bottomReserveBands
        val band = (photoBottom - photoTop - nGaps * gv) / denom
        val y0 = photoTop + topReserveBands * band
        for (col in 0..1) {
            val x0 = if (col == 0) lx else rx
            var y = y0
            repeat(perStrip) {
                val b = y + band
                list += RectF(x0 + cellInset, y, x0 + stripW - cellInset, b)
                y = b + gv
            }
        }
        return list
    }

    fun rectNormToPixels(r: RectF, pageWidthPx: Int, pageHeightPx: Int): Rect {
        val l = (r.left * pageWidthPx).roundToInt().coerceIn(0, pageWidthPx)
        val t = (r.top * pageHeightPx).roundToInt().coerceIn(0, pageHeightPx)
        val right = (r.right * pageWidthPx).roundToInt().coerceIn(0, pageWidthPx)
        val bottom = (r.bottom * pageHeightPx).roundToInt().coerceIn(0, pageHeightPx)
        return Rect(l, t, kotlin.math.max(l + 1, right), kotlin.math.max(t + 1, bottom))
    }

    /** Booth take-photo dual strip (landscape 6″ axis): unchanged strip width vs legacy. */
    private const val DUAL_STRIP_BOOTH_STRIP_WIDTH = 0.41f
    private const val DUAL_STRIP_BOOTH_CENTER_GAP = 0.02f

    /** Final print: side margin `m`, gutter `2m`, strip `0.5−2m` ⇒ cut at 0.5 matches inset on each half. */
    private const val DUAL_STRIP_PRINT_SIDE_MARGIN = 0.07f

    /** Layout 1 & 2 (ids 1, 3): wider photo cells; gutter still 2× margin for symmetric center cut. */
    private const val DUAL_STRIP_PRINT_SIDE_MARGIN_LAYOUT_1_2 = 0.025f
}
