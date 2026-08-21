package com.photobooth.app

import android.app.Activity
import android.widget.ImageButton

/** Shared back / menu floating buttons used across photobooth screens. */
object ChromeNavButtons {

    fun applyLargeSize(activity: Activity) {
        val size = activity.resources.getDimensionPixelSize(R.dimen.chrome_nav_button_size)
        val pad = activity.resources.getDimensionPixelSize(R.dimen.chrome_nav_button_padding)
        listOf(R.id.backButton, R.id.menuButton).forEach { id ->
            val button = activity.findViewById<ImageButton?>(id) ?: return@forEach
            val lp = button.layoutParams ?: return@forEach
            lp.width = size
            lp.height = size
            button.layoutParams = lp
            button.setPadding(pad, pad, pad, pad)
        }
    }
}
