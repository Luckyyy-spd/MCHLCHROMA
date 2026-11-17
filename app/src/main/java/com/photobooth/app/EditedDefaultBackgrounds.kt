package com.photobooth.app

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.ImageView
import java.io.File

/**
 * Edited "brand defaults" set from the home Default Background Editor.
 * Page menus still store temporary overrides in their own prefs keys.
 * Resolve order: page override → edited default → APK drawable.
 */
object EditedDefaultBackgrounds {
    const val PREFS_NAME = "EditedDefaultBackgroundPrefs"

    const val HOME = "home"
    const val MODE_CHOOSER = "mode_chooser"
    const val CHOOSE_LAYOUT = "chooselayout"
    /** Separate choose-layout default for Canon Selphy 4R mode. */
    const val CHOOSE_LAYOUT_4R = "chooselayout_4r"
    const val TAKEPHOTO_SOLO = "takephoto_solo"
    const val TAKEPHOTO_CLASSIC = "takephoto_classic"
    const val TAKEPHOTO_TWIN = "takephoto_twin"
    const val TAKEPHOTO_TRIO = "takephoto_trio"
    const val PROCEED_SOLO = "proceed_solo"
    const val PROCEED_CLASSIC = "proceed_classic"
    const val PROCEED_TWIN = "proceed_twin"
    const val PROCEED_TRIO = "proceed_trio"
    const val PREVIEW = "preview"
    /** Preview / print screen default when in Canon Selphy 4R mode. */
    const val PREVIEW_PHOTO = "preview_photo"
    const val FILTER = "filter"
    const val TEMPLATE = "template"
    const val THANK_YOU = "thankyou"
    const val VOUCHER = "voucher"
    const val PAYMENT = "payment"
    const val PAYMENT_REF = "payment_ref"

    /** Shared across both print modes. */
    val OVERALL_PAGE_IDS: List<String> = listOf(HOME, MODE_CHOOSER, VOUCHER, THANK_YOU, PAYMENT, PAYMENT_REF)

    /** Receipt / thermal flow backgrounds. */
    val RECEIPT_PAGE_IDS: List<String> = listOf(
        CHOOSE_LAYOUT,
        TAKEPHOTO_SOLO,
        TAKEPHOTO_CLASSIC,
        TAKEPHOTO_TWIN,
        TAKEPHOTO_TRIO,
        PROCEED_SOLO,
        PROCEED_CLASSIC,
        PROCEED_TWIN,
        PROCEED_TRIO,
        PREVIEW,
    )

    /** Canon Selphy 4R flow backgrounds. */
    val SELPHY_PAGE_IDS: List<String> = listOf(
        CHOOSE_LAYOUT_4R,
        TAKEPHOTO_SOLO,
        TAKEPHOTO_CLASSIC,
        FILTER,
        TEMPLATE,
        PREVIEW_PHOTO,
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getPath(context: Context, pageId: String): String? {
        val path = prefs(context).getString(pageId, null) ?: return null
        return if (File(path).exists()) path else null
    }

    fun setPath(context: Context, pageId: String, path: String) {
        prefs(context).edit().putString(pageId, path).apply()
    }

    fun clear(context: Context, pageId: String) {
        prefs(context).edit().remove(pageId).apply()
    }

    /** Prefer override, then edited default. Null means use APK drawable. */
    fun resolvePath(context: Context, overridePath: String?, pageId: String): String? {
        if (!overridePath.isNullOrBlank() && File(overridePath).exists()) return overridePath
        return getPath(context, pageId)
    }

    fun takePhotoPageId(layoutMode: String): String = when (layoutMode) {
        "single" -> TAKEPHOTO_SOLO
        "2x2", "classic4", "selphy6", "selphy8" -> TAKEPHOTO_CLASSIC
        "4x2" -> TAKEPHOTO_TWIN
        "trio" -> TAKEPHOTO_TRIO
        else -> TAKEPHOTO_CLASSIC
    }

    fun proceedPageId(layoutMode: String): String = when (layoutMode) {
        "single" -> PROCEED_SOLO
        "2x2", "classic4", "selphy6", "selphy8" -> PROCEED_CLASSIC
        "4x2" -> PROCEED_TWIN
        "trio" -> PROCEED_TRIO
        else -> PROCEED_CLASSIC
    }

    fun applyToViewBackground(view: View, context: Context, path: String?, drawableRes: Int) {
        if (!path.isNullOrBlank() && File(path).exists()) {
            try {
                val bitmap = BitmapFactory.decodeFile(path)
                if (bitmap != null) {
                    view.background = BitmapDrawable(context.resources, bitmap)
                    return
                }
            } catch (_: Exception) {
            }
        }
        view.setBackgroundResource(drawableRes)
    }

    fun applyToImageView(imageView: ImageView, context: Context, path: String?, drawableRes: Int) {
        if (!path.isNullOrBlank() && File(path).exists()) {
            try {
                val bitmap = BitmapFactory.decodeFile(path)
                if (bitmap != null) {
                    imageView.setImageBitmap(bitmap)
                    return
                }
            } catch (_: Exception) {
            }
        }
        imageView.setImageResource(drawableRes)
    }
}
