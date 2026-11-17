package com.photobooth.app

import androidx.annotation.LayoutRes

/**
 * Capture screens for Selphy layouts **A–L** (ids 1–12). Reuses grid / mixed layouts where possible.
 */
object CanonSelphyCaptureLayouts {

    @LayoutRes
    fun captureLayoutRes(selphyId: Int): Int = when (selphyId) {
        1, 2 -> R.layout.activity_photo_booth_land_selphy6
        3, 4 -> R.layout.activity_photo_booth_land_selphy8
        5 -> R.layout.activity_photo_booth_selphy_capture_09
        6 -> R.layout.activity_photo_booth_land_classic4_selphy
        7 -> R.layout.activity_photo_booth_selphy_capture_07
        8, 9, 11 -> R.layout.activity_photo_booth_selphy_capture_10
        10 -> R.layout.activity_photo_booth_selphy_capture_11
        12 -> R.layout.activity_photo_booth_land_solo_selphy
        else -> if (CanonSelphyLayoutRegistry.isCustomLayoutId(selphyId)) {
            R.layout.activity_photo_booth_land_selphy8
        } else {
            R.layout.activity_photo_booth_land_solo
        }
    }
}
