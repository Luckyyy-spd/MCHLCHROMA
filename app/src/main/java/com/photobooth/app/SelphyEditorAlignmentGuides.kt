package com.photobooth.app

import android.widget.FrameLayout
import kotlin.math.abs

/** Smart-alignment detection for overlay layers in [SelphyTemplateEditorActivity]. */
object SelphyEditorAlignmentGuides {

    data class Rect(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val centerX: Int get() = (left + right) / 2
        val centerY: Int get() = (top + bottom) / 2
    }

    data class Result(
        val snapDx: Int = 0,
        val snapDy: Int = 0,
        val horizontalLines: List<Int> = emptyList(),
        val verticalLines: List<Int> = emptyList(),
    )

    private data class AxisMatch(val delta: Int)

    fun rectFromLayoutParams(lp: FrameLayout.LayoutParams): Rect =
        Rect(
            left = lp.leftMargin,
            top = lp.topMargin,
            right = lp.leftMargin + lp.width,
            bottom = lp.topMargin + lp.height,
        )

    fun compute(
        moving: Rect,
        others: List<Rect>,
        canvasW: Int,
        canvasH: Int,
        thresholdPx: Int,
        includeCanvas: Boolean = true,
    ): Result {
        if (thresholdPx <= 0) return Result()

        val targets = others.toMutableList()
        if (includeCanvas && canvasW > 0 && canvasH > 0) {
            targets.add(Rect(0, 0, canvasW, canvasH))
        }
        if (targets.isEmpty()) return Result()

        val hLines = mutableListOf<Int>()
        val vLines = mutableListOf<Int>()
        var bestDx: AxisMatch? = null
        var bestDy: AxisMatch? = null

        fun considerX(movingEdge: Int, targetEdge: Int, lineX: Int) {
            val delta = targetEdge - movingEdge
            if (abs(delta) > thresholdPx) return
            vLines.add(lineX)
            if (bestDx == null || abs(delta) < abs(bestDx!!.delta)) {
                bestDx = AxisMatch(delta)
            }
        }

        fun considerY(movingEdge: Int, targetEdge: Int, lineY: Int) {
            val delta = targetEdge - movingEdge
            if (abs(delta) > thresholdPx) return
            hLines.add(lineY)
            if (bestDy == null || abs(delta) < abs(bestDy!!.delta)) {
                bestDy = AxisMatch(delta)
            }
        }

        for (other in targets) {
            considerX(moving.left, other.left, other.left)
            considerX(moving.right, other.right, other.right)
            considerX(moving.centerX, other.centerX, other.centerX)
            considerX(moving.left, other.right, other.right)
            considerX(moving.right, other.left, other.left)

            considerY(moving.top, other.top, other.top)
            considerY(moving.bottom, other.bottom, other.bottom)
            considerY(moving.centerY, other.centerY, other.centerY)
            considerY(moving.top, other.bottom, other.bottom)
            considerY(moving.bottom, other.top, other.top)
        }

        return Result(
            snapDx = bestDx?.delta ?: 0,
            snapDy = bestDy?.delta ?: 0,
            horizontalLines = hLines.distinct(),
            verticalLines = vLines.distinct(),
        )
    }
}
