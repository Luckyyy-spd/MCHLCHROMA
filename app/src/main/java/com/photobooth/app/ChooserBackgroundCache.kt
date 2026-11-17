package com.photobooth.app

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.Window
import androidx.core.content.ContextCompat

/**
 * Keeps the choose-layout background decoded so switching layout/print mode
 * does not flash the XML default drawable first.
 */
object ChooserBackgroundCache {
    private const val BG_PREFS = "BackgroundPrefs"
    private const val KEY_OVERRIDE = "chooselayout_bg_path"

    @Volatile private var cacheKey: String? = null
    @Volatile private var cacheBitmap: Bitmap? = null

    fun currentKey(context: Context): String {
        val prefs = context.getSharedPreferences(BG_PREFS, Context.MODE_PRIVATE)
        val override = prefs.getString(KEY_OVERRIDE, null)
        val pageId = pageId(prefs)
        val resolved = EditedDefaultBackgrounds.resolvePath(context, override, pageId)
        return resolved ?: "res:$pageId"
    }

    fun preload(context: Context) {
        val app = context.applicationContext
        val key = currentKey(app)
        synchronized(this) {
            if (key == cacheKey && isUsable(cacheBitmap)) return
        }
        val bmp = decodeCurrent(app) ?: return
        synchronized(this) {
            cacheKey = key
            cacheBitmap = bmp
        }
    }

    fun drawable(context: Context): Drawable {
        val ready = synchronized(this) {
            if (currentKey(context) == cacheKey && isUsable(cacheBitmap)) cacheBitmap else null
        }
        if (ready != null) return BitmapDrawable(context.resources, ready)
        preload(context)
        val loaded = synchronized(this) { cacheBitmap }
        return if (isUsable(loaded)) {
            BitmapDrawable(context.resources, loaded)
        } else {
            ContextCompat.getDrawable(context, R.drawable.bg_chooselayout)
                ?: BitmapDrawable(context.resources, Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        }
    }

    fun applyToWindow(window: Window, context: Context) {
        window.setBackgroundDrawable(drawable(context))
    }

    fun applyToWindowAndView(context: Context, view: View?) {
        val d = drawable(context)
        (context as? Activity)?.window?.setBackgroundDrawable(d)
        view?.background = d
    }

    fun remember(path: String, bitmap: Bitmap) {
        synchronized(this) {
            cacheKey = path
            cacheBitmap = bitmap
        }
    }

    fun invalidate() {
        synchronized(this) {
            cacheKey = null
            cacheBitmap = null
        }
    }

    private fun pageId(prefs: android.content.SharedPreferences): String =
        if (PhotoModeSelectionActivity.isCanonSelphyPrintMode(prefs)) {
            EditedDefaultBackgrounds.CHOOSE_LAYOUT_4R
        } else {
            EditedDefaultBackgrounds.CHOOSE_LAYOUT
        }

    private fun decodeCurrent(context: Context): Bitmap? {
        val prefs = context.getSharedPreferences(BG_PREFS, Context.MODE_PRIVATE)
        val override = prefs.getString(KEY_OVERRIDE, null)
        val resolved = EditedDefaultBackgrounds.resolvePath(context, override, pageId(prefs))
        return try {
            if (resolved != null) BitmapFactory.decodeFile(resolved)
            else BitmapFactory.decodeResource(context.resources, R.drawable.bg_chooselayout)
        } catch (_: Exception) {
            null
        }
    }

    private fun isUsable(bitmap: Bitmap?): Boolean =
        bitmap != null && !bitmap.isRecycled
}
