package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * Canon Selphy **4R** print/preview: layouts **A–L** on a single 4×6 sheet.
 * - **H** and **K** are portrait (4\"×6\"); all others are landscape (6\"×4\").
 * - Non-photo areas use the template page background color (default **black**).
 *
 * **Dual-strip** layouts (A–D): each captures 3 or 4 poses (one strip); the same poses are drawn again on the other strip.
 * A/B differ by strip spacing; C/D differ by strip spacing (looser vs compact on the print).
 * A–D can include a print-only **Guideline** overlay (editable in the template editor).
 *
 * Slot geometry is shared with the capture screen via [CanonSelphyGeometry].
 */
object CanonSelphyTemplateCompositor {

    private fun duplicateHalfStrip3(s: List<Bitmap?>): List<Bitmap?> {
        val a = s.getOrNull(0)
        val b = s.getOrNull(1)
        val c = s.getOrNull(2)
        return listOf(a, b, c, a, b, c)
    }

    private fun duplicateHalfStrip4(s: List<Bitmap?>): List<Bitmap?> {
        val p0 = s.getOrNull(0)
        val p1 = s.getOrNull(1)
        val p2 = s.getOrNull(2)
        val p3 = s.getOrNull(3)
        return listOf(p0, p1, p2, p3, p0, p1, p2, p3)
    }

    private fun permutedSourcesForCompose(templateId: Int, sources: List<Bitmap?>): List<Bitmap?> = when (templateId) {
        1, 2 -> duplicateHalfStrip3(sources)
        3, 4 -> duplicateHalfStrip4(sources)
        else -> sources
    }

    fun pageDimensionsPx(templateId: Int, dpi: Int): Pair<Int, Int> {
        val wShort = ((100f * dpi) / 25.4f).roundToInt()
        val hLong = ((148f * dpi) / 25.4f).roundToInt()
        // SELPHY CP1500 postcard in the print dialog is Hagaki (100 × 148 mm).
        return if (isPortraitPage(templateId)) wShort to hLong else hLong to wShort
    }

    fun isPortraitPage(templateId: Int): Boolean =
        templateId in 1..4 || templateId == 8 || templateId == 11 ||
            CanonSelphyLayoutRegistry.isCustomLayoutId(templateId)

    fun isLandscapePage(templateId: Int): Boolean =
        CanonSelphyLayoutRegistry.isBuiltInLayoutId(templateId) && !isPortraitPage(templateId)

    fun compose(
        templateId: Int,
        dpi: Int,
        sources: List<Bitmap?>,
        fallback: Bitmap,
        cropCenterToAspect: (Bitmap, Float) -> Bitmap,
        portraitDualStripPreview: Boolean = false,
        landscapeKChooserPreview: Boolean = false,
        mirrorPhotosHorizontally: Boolean = false,
        pageBackgroundColor: Int = android.graphics.Color.BLACK,
        beforeDrawPhotos: ((Canvas, Int, Int) -> Unit)? = null,
        afterDrawPhotos: ((Canvas, Int, Int) -> Unit)? = null,
        photoNormRects: List<RectF>? = null,
        photoSourceIndices: IntArray? = null,
    ): Bitmap {
        val w4 = ((100f * dpi) / 25.4f).roundToInt()
        val h6 = ((148f * dpi) / 25.4f).roundToInt()
        val landscapeKChooser = landscapeKChooserPreview && templateId == 11
        val (pw, ph) = when {
            portraitDualStripPreview && templateId in 1..4 -> w4 to h6
            landscapeKChooser -> h6 to w4
            else -> pageDimensionsPx(templateId, dpi)
        }
        val out = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(pageBackgroundColor)

        beforeDrawPhotos?.invoke(canvas, pw, ph)

        fun bmp(list: List<Bitmap?>, i: Int): Bitmap = list.getOrNull(i) ?: fallback

        fun drawPhoto(rect: Rect, b: Bitmap, mirrorHorizontally: Boolean) {
            val ar = rect.width().toFloat() / rect.height().toFloat().coerceAtLeast(0.01f)
            val c = cropCenterToAspect(b, ar)
            val fitted = BitmapUtils.scaleCenterCropToSize(c, rect.width(), rect.height())
            if (!mirrorHorizontally) {
                canvas.drawBitmap(fitted, null, rect, null)
            } else {
                // Mirror inside the rect (matches physical “other strip” orientation after cut).
                val cx = rect.exactCenterX()
                canvas.save()
                canvas.translate(cx, 0f)
                canvas.scale(-1f, 1f)
                canvas.translate(-cx, 0f)
                canvas.drawBitmap(fitted, null, rect, null)
                canvas.restore()
            }
            if (c !== b) c.recycle()
            if (fitted !== b) fitted.recycle()
        }

        val rawRects = when {
            photoNormRects != null -> photoNormRects
            portraitDualStripPreview && templateId in 1..4 ->
                CanonSelphyGeometry.normalizedRectsPortraitDualStripPreview(templateId)
            landscapeKChooser -> CanonSelphyGeometry.normalizedRectsLandscapeKChooserPreview()
            else -> CanonSelphyGeometry.normalizedRectsPrintOrder(templateId)
        }
        val normRects = rawRects
        val permuted = if (photoNormRects != null) sources else permutedSourcesForCompose(templateId, sources)

        for (j in normRects.indices) {
            val r = normRects[j]
            val rect = CanonSelphyGeometry.rectNormToPixels(r, pw, ph)
            val srcIndex = photoSourceIndices?.getOrNull(j) ?: j
            drawPhoto(rect, bmp(permuted, srcIndex), mirrorHorizontally = mirrorPhotosHorizontally)
        }

        afterDrawPhotos?.invoke(canvas, pw, ph)

        return out
    }

    fun compose(
        context: Context,
        templateId: Int,
        dpi: Int,
        sources: List<Bitmap?>,
        fallback: Bitmap,
        cropCenterToAspect: (Bitmap, Float) -> Bitmap,
        portraitDualStripPreview: Boolean = false,
        landscapeKChooserPreview: Boolean = false,
        mirrorPhotosHorizontally: Boolean = false,
        pageBackgroundColor: Int = android.graphics.Color.BLACK,
        beforeDrawPhotos: ((Canvas, Int, Int) -> Unit)? = null,
        afterDrawPhotos: ((Canvas, Int, Int) -> Unit)? = null,
        designId: String? = null,
    ): Bitmap = compose(
        templateId,
        dpi,
        sources,
        fallback,
        cropCenterToAspect,
        portraitDualStripPreview,
        landscapeKChooserPreview,
        mirrorPhotosHorizontally,
        pageBackgroundColor,
        beforeDrawPhotos,
        afterDrawPhotos,
        photoNormRects = SelphyCustomLayoutStore.photoNormRectsOrNull(context, templateId, designId),
        photoSourceIndices = SelphyCustomLayoutStore.photoSourceIndicesOrNull(context, templateId, designId),
    )
}
