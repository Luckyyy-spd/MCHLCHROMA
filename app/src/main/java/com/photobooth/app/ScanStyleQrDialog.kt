package com.photobooth.app

import android.graphics.Bitmap
import android.view.Gravity
import android.view.animation.AlphaAnimation
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** Same layout/animation as the soft-copy scan QR dialog on photo preview. */
object ScanStyleQrDialog {
    fun show(
        activity: AppCompatActivity,
        title: String,
        instruction: String,
        qrBitmap: Bitmap,
        positiveText: String,
        cancelable: Boolean = true,
        onOk: () -> Unit = {},
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val density = activity.resources.displayMetrics.density
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(
                (32 * density).toInt(),
                (24 * density).toInt(),
                (32 * density).toInt(),
                (16 * density).toInt()
            )
        }
        val qrImageView = ImageView(activity).apply {
            setImageBitmap(qrBitmap)
            layoutParams = LinearLayout.LayoutParams(
                (400 * density).toInt(),
                (400 * density).toInt()
            )
            startAnimation(AlphaAnimation(0f, 1f).apply {
                duration = 280
                fillAfter = true
            })
        }
        container.addView(qrImageView)
        container.addView(TextView(activity).apply {
            text = instruction
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, (16 * density).toInt(), 0, 0)
        })
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(container)
            .setCancelable(cancelable)
            .setPositiveButton(positiveText) { _, _ -> onOk() }
            .create()
        dialog.window?.setWindowAnimations(android.R.style.Animation_Dialog)
        dialog.show()
    }
}
