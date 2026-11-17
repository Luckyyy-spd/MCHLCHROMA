package com.photobooth.app

import android.view.View
import android.widget.FrameLayout
import androidx.constraintlayout.widget.ConstraintLayout

/** Positions Selphy capture slots to match [CanonSelphyGeometry] / print preview. */
object CanonSelphyCaptureGridBinder {

    fun bind(activity: PhotoBoothActivity, templateId: Int) {
        if (!CanonSelphyLayoutRegistry.isSelphyLayoutId(templateId)) return
        val grid = activity.findViewById<FrameLayout>(R.id.gridContainer) ?: return
        val n = CanonSelphyLayoutRegistry.photoCount(activity, templateId)
        // A–D: full dual-strip grid on take-photo; only N poses captured (mirrored on second strip).
        val rectsForPositioning = when {
            CanonSelphyLayoutRegistry.isCustomLayoutId(templateId) -> {
                listOf(android.graphics.RectF(0f, 0f, 1f, 1f))
            }
            templateId in 1..4 -> CanonSelphyGeometry.normalizedRectsBoothDualStrip(templateId)
            templateId == 5 -> CanonSelphyGeometry.normalizedRectsBoothSelphyE()
            else -> {
                val r = CanonSelphyGeometry.normalizedRectsCaptureOrder(templateId)
                if (r.size != n) return
                r
            }
        }

        val gridLp = grid.layoutParams as? ConstraintLayout.LayoutParams
        if (gridLp != null) {
            gridLp.dimensionRatio =
                if (templateId == 11 || templateId == 8 || CanonSelphyLayoutRegistry.isCustomLayoutId(templateId)) {
                    "W,4:6"
                } else {
                    "W,6:4"
                }
            grid.layoutParams = gridLp
        }

        var lastW = -1
        var lastH = -1
        val positionSlots: () -> Unit = {
            val w = grid.width.toFloat()
            val h = grid.height.toFloat()
            if (w > 0f && h > 0f) {
                val slotCount = rectsForPositioning.size
                for (i in 0 until slotCount) {
                    val boxId = activity.resources.getIdentifier("photoBox${i + 1}", "id", activity.packageName)
                    val box = grid.findViewById<FrameLayout>(boxId) ?: continue
                    box.visibility = View.VISIBLE
                    val r = rectsForPositioning[i]
                    val lp = FrameLayout.LayoutParams(
                        ((r.right - r.left) * w).toInt().coerceAtLeast(1),
                        ((r.bottom - r.top) * h).toInt().coerceAtLeast(1)
                    )
                    lp.leftMargin = (r.left * w).toInt()
                    lp.topMargin = (r.top * h).toInt()
                    box.layoutParams = lp
                }
                val maxSlots = when {
                    CanonSelphyLayoutRegistry.isCustomLayoutId(templateId) -> 8
                    templateId in 1..2 -> 6
                    templateId in 3..4 -> 8
                    templateId == 8 -> 4
                    templateId == 9 || templateId == 11 -> 3
                    else -> n
                }
                for (i in slotCount until maxSlots) {
                    val boxId = activity.resources.getIdentifier("photoBox${i + 1}", "id", activity.packageName)
                    grid.findViewById<FrameLayout>(boxId)?.visibility = View.GONE
                }
            }
        }
        grid.post {
            positionSlots()
            lastW = grid.width
            lastH = grid.height
        }
        grid.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int
            ) {
                val nw = grid.width
                val nh = grid.height
                if (nw != lastW || nh != lastH) {
                    lastW = nw
                    lastH = nh
                    positionSlots()
                }
            }
        })
    }
}
