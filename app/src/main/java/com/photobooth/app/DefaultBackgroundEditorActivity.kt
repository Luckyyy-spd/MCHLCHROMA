package com.photobooth.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * One-page editor for brand-default backgrounds (drawables + optional edited files).
 * Each page's own "Default Image" option falls back to these edited defaults.
 * Home also accepts video and GIF.
 */
class DefaultBackgroundEditorActivity : AppCompatActivity() {

    data class BgPage(
        val id: String,
        val title: String,
        val defaultDrawableName: String,
        val fallbackDrawableRes: Int
    )

    private lateinit var pagesContainer: LinearLayout
    private lateinit var pages: List<BgPage>
    private val rowViews = mutableMapOf<String, View>()
    private var pendingPageId: String? = null
    private var pendingMediaType: String = EditedDefaultBackgrounds.TYPE_IMAGE

    companion object {
        private const val REQUEST_PICK_BG = 4101
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_default_bg_editor)

        pagesContainer = findViewById(R.id.pagesContainer)
        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }

        migrateLegacyOverridesIntoEditedDefaults()

        pages = buildPages()
        pages.forEach { page ->
            val row = LayoutInflater.from(this).inflate(R.layout.item_default_bg_row, pagesContainer, false)
            bindRow(row, page)
            rowViews[page.id] = row
            pagesContainer.addView(row)
        }
    }

    /**
     * Earlier version of this editor wrote into each page's override keys.
     * Promote those into edited defaults once so "Default Image" on pages keeps them.
     */
    private fun migrateLegacyOverridesIntoEditedDefaults() {
        data class Legacy(val pageId: String, val prefsName: String, val key: String, val typeKey: String? = null)
        val legacies = listOf(
            Legacy(EditedDefaultBackgrounds.HOME, "HomeWallpaperPrefs", "wallpaper_path", "wallpaper_type"),
            Legacy(EditedDefaultBackgrounds.CHOOSE_LAYOUT, "BackgroundPrefs", "chooselayout_bg_path"),
            Legacy(EditedDefaultBackgrounds.TAKEPHOTO_SOLO, "BackgroundPrefs", "takephoto_bg_solo_path"),
            Legacy(EditedDefaultBackgrounds.TAKEPHOTO_CLASSIC, "BackgroundPrefs", "takephoto_bg_classic_path"),
            Legacy(EditedDefaultBackgrounds.TAKEPHOTO_TWIN, "BackgroundPrefs", "takephoto_bg_twin_path"),
            Legacy(EditedDefaultBackgrounds.TAKEPHOTO_TRIO, "BackgroundPrefs", "takephoto_bg_trio_path"),
            Legacy(EditedDefaultBackgrounds.PROCEED_SOLO, "BackgroundPrefs", "proceed_bg_solo_path"),
            Legacy(EditedDefaultBackgrounds.PROCEED_CLASSIC, "BackgroundPrefs", "proceed_bg_classic_path"),
            Legacy(EditedDefaultBackgrounds.PROCEED_TWIN, "BackgroundPrefs", "proceed_bg_twin_path"),
            Legacy(EditedDefaultBackgrounds.PROCEED_TRIO, "BackgroundPrefs", "proceed_bg_trio_path"),
            Legacy(EditedDefaultBackgrounds.PREVIEW, "BackgroundPrefs", "preview_bg_path"),
            Legacy(EditedDefaultBackgrounds.FILTER, "BackgroundPrefs", "filter_bg_path"),
            Legacy(EditedDefaultBackgrounds.TEMPLATE, "BackgroundPrefs", "template_bg_path"),
            Legacy(EditedDefaultBackgrounds.THANK_YOU, "ThankYouScreenPrefs", "thank_you_bg_path"),
            Legacy(EditedDefaultBackgrounds.VOUCHER, "VoucherEntryPrefs", "voucher_entry_bg_path"),
            Legacy(EditedDefaultBackgrounds.PAYMENT, "QrPaymentPrefs", "qr_payment_bg_path"),
            Legacy(EditedDefaultBackgrounds.PAYMENT_REF, "QrPaymentRefPrefs", "qr_payment_ref_bg_path"),
        )
        legacies.forEach { legacy ->
            if (EditedDefaultBackgrounds.getPath(this, legacy.pageId) != null) return@forEach
            val prefs = getSharedPreferences(legacy.prefsName, MODE_PRIVATE)
            val path = prefs.getString(legacy.key, null) ?: return@forEach
            if (!File(path).exists()) return@forEach
            val type = when (prefs.getString(legacy.typeKey, EditedDefaultBackgrounds.TYPE_IMAGE)) {
                EditedDefaultBackgrounds.TYPE_VIDEO -> EditedDefaultBackgrounds.TYPE_VIDEO
                EditedDefaultBackgrounds.TYPE_GIF -> EditedDefaultBackgrounds.TYPE_GIF
                else -> EditedDefaultBackgrounds.TYPE_IMAGE
            }
            EditedDefaultBackgrounds.setPath(this, legacy.pageId, path, type)
            val editor = prefs.edit().remove(legacy.key)
            if (legacy.typeKey != null) editor.remove(legacy.typeKey)
            editor.apply()
        }
    }

    private fun buildPages(): List<BgPage> {
        val all = listOf(
            BgPage(EditedDefaultBackgrounds.HOME, "Home", "splash_home", R.drawable.splash_home),
            BgPage(EditedDefaultBackgrounds.MODE_CHOOSER, "Mode Chooser", "mode_chooser", R.drawable.mode_chooser),
            BgPage(EditedDefaultBackgrounds.CHOOSE_LAYOUT, "Choose Layout (Receipt)", "bg_chooselayout", R.drawable.bg_chooselayout),
            BgPage(EditedDefaultBackgrounds.CHOOSE_LAYOUT_4R, "Choose Layout (4R)", "bg_chooselayout", R.drawable.bg_chooselayout),
            BgPage(EditedDefaultBackgrounds.TAKEPHOTO_SOLO, "Take Photo — Solo", "bg_takephoto_solo", R.drawable.bg_takephoto_solo),
            BgPage(EditedDefaultBackgrounds.TAKEPHOTO_CLASSIC, "Take Photo — Classic / 4R", "bg_takephoto_classic", R.drawable.bg_takephoto),
            BgPage(EditedDefaultBackgrounds.TAKEPHOTO_TWIN, "Take Photo — Twin Strip", "bg_takephoto_twin", R.drawable.bg_takephoto),
            BgPage(EditedDefaultBackgrounds.TAKEPHOTO_TRIO, "Take Photo — Trio", "bg_takephoto_trio", R.drawable.bg_takephoto),
            BgPage(EditedDefaultBackgrounds.PROCEED_SOLO, "Proceed — Solo", "bg_proceed_solo", R.drawable.bg_proceed),
            BgPage(EditedDefaultBackgrounds.PROCEED_CLASSIC, "Proceed — Classic 4", "bg_proceed_classic", R.drawable.bg_proceed),
            BgPage(EditedDefaultBackgrounds.PROCEED_TWIN, "Proceed — Twin Strip", "bg_proceed_twin", R.drawable.bg_proceed),
            BgPage(EditedDefaultBackgrounds.PROCEED_TRIO, "Proceed — Trio", "bg_proceed_trio", R.drawable.bg_proceed),
            BgPage(EditedDefaultBackgrounds.PREVIEW, "Preview / Print (Receipt)", "bg_preview", R.drawable.bg_preview_receipt),
            BgPage(EditedDefaultBackgrounds.PREVIEW_PHOTO, "Preview / Print (4R)", "bg_preview_photo", R.drawable.bg_preview_photo),
            BgPage(EditedDefaultBackgrounds.PRINTING, "Printing (4R)", "bg_printing", R.drawable.bg_printing),
            BgPage(EditedDefaultBackgrounds.FILTER, "4R Filter", "bg_filter", R.drawable.bg_filter),
            BgPage(EditedDefaultBackgrounds.TEMPLATE, "4R Template", "bg_template", R.drawable.bg_template),
            BgPage(EditedDefaultBackgrounds.THANK_YOU, "Thank You", "bg_thankyou", R.drawable.bg_thankyou),
            BgPage(EditedDefaultBackgrounds.VOUCHER, "Voucher Entry", "bg_voucher", R.drawable.bg_voucher),
            BgPage(EditedDefaultBackgrounds.PAYMENT, "QR Payment", "paymentbg", R.drawable.paymentbg),
            BgPage(EditedDefaultBackgrounds.PAYMENT_REF, "Payment Reference", "referencebg", R.drawable.referencebg),
        )
        val bgPrefs = getSharedPreferences("BackgroundPrefs", MODE_PRIVATE)
        val selphy = PhotoModeSelectionActivity.isCanonSelphyPrintMode(bgPrefs)
        val allowed = if (selphy) {
            EditedDefaultBackgrounds.OVERALL_PAGE_IDS + EditedDefaultBackgrounds.SELPHY_PAGE_IDS
        } else {
            EditedDefaultBackgrounds.OVERALL_PAGE_IDS + EditedDefaultBackgrounds.RECEIPT_PAGE_IDS
        }
        return all.filter { it.id in allowed }
    }

    private fun bindRow(row: View, page: BgPage) {
        val title = row.findViewById<TextView>(R.id.pageTitle)
        val preview = row.findViewById<ImageView>(R.id.pagePreview)
        val status = row.findViewById<TextView>(R.id.statusLabel)
        val changeBtn = row.findViewById<Button>(R.id.changeButton)
        val resetBtn = row.findViewById<Button>(R.id.resetButton)

        title.text = page.title
        preview.post { refreshPreview(page, preview, status) }
        refreshPreview(page, preview, status)

        changeBtn.setOnClickListener {
            if (page.id == EditedDefaultBackgrounds.HOME) {
                showHomeMediaPicker(page)
            } else {
                pendingPageId = page.id
                pendingMediaType = EditedDefaultBackgrounds.TYPE_IMAGE
                startActivityForResult(
                    Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                    REQUEST_PICK_BG
                )
            }
        }

        resetBtn.setOnClickListener {
            EditedDefaultBackgrounds.clear(this, page.id)
            if (page.id == EditedDefaultBackgrounds.HOME) {
                getSharedPreferences("HomeWallpaperPrefs", MODE_PRIVATE).edit()
                    .remove("wallpaper_path")
                    .remove("wallpaper_type")
                    .apply()
            }
            refreshPreview(page, preview, status)
            Toast.makeText(this, "${page.title}: reset to APK drawable", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showHomeMediaPicker(page: BgPage) {
        AlertDialog.Builder(this)
            .setTitle("Home background")
            .setItems(arrayOf("Image", "Video", "GIF")) { _, which ->
                pendingPageId = page.id
                when (which) {
                    0 -> {
                        pendingMediaType = EditedDefaultBackgrounds.TYPE_IMAGE
                        startActivityForResult(
                            Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                            REQUEST_PICK_BG
                        )
                    }
                    1 -> {
                        pendingMediaType = EditedDefaultBackgrounds.TYPE_VIDEO
                        startActivityForResult(
                            Intent(Intent.ACTION_PICK, MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
                            REQUEST_PICK_BG
                        )
                    }
                    2 -> {
                        pendingMediaType = EditedDefaultBackgrounds.TYPE_GIF
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "image/gif"
                            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/gif"))
                        }
                        startActivityForResult(intent, REQUEST_PICK_BG)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshPreview(page: BgPage, preview: ImageView, status: TextView) {
        val editedPath = EditedDefaultBackgrounds.getPath(this, page.id)
        if (editedPath != null) {
            val type = EditedDefaultBackgrounds.getType(this, page.id)
            val bitmap = HomeSplashMedia.thumbnail(
                this, editedPath, type,
                preview.width.coerceAtLeast(720), preview.height.coerceAtLeast(400)
            )
            if (bitmap != null) {
                preview.setImageBitmap(bitmap)
                status.text = when (type) {
                    EditedDefaultBackgrounds.TYPE_VIDEO -> "Edited default · video"
                    EditedDefaultBackgrounds.TYPE_GIF -> "Edited default · GIF"
                    else -> "Edited default · image"
                }
                return
            }
        }
        preview.setImageResource(resolveDefaultDrawable(page))
        status.text = "Default drawable"
    }

    private fun resolveDefaultDrawable(page: BgPage): Int {
        val id = resources.getIdentifier(page.defaultDrawableName, "drawable", packageName)
        return if (id != 0) id else page.fallbackDrawableRes
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_BG || resultCode != RESULT_OK) return
        val pageId = pendingPageId ?: return
        pendingPageId = null
        val page = pages.firstOrNull { it.id == pageId } ?: return
        val uri: Uri = data?.data ?: return
        val mediaType = pendingMediaType

        try {
            val savedPath = when (mediaType) {
                EditedDefaultBackgrounds.TYPE_VIDEO -> saveUriToInternalStorage(uri, page.id, "mp4")
                EditedDefaultBackgrounds.TYPE_GIF -> saveUriToInternalStorage(uri, page.id, "gif")
                else -> {
                    val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, uri)
                    saveImageToInternalStorage(bitmap, page.id)
                }
            }
            if (savedPath == null) {
                Toast.makeText(this, "Error saving file", Toast.LENGTH_SHORT).show()
                return
            }
            EditedDefaultBackgrounds.setPath(this, page.id, savedPath, mediaType)
            if (page.id == EditedDefaultBackgrounds.HOME) {
                // Keep the home wallpaper prefs in sync for older load paths.
                getSharedPreferences("HomeWallpaperPrefs", MODE_PRIVATE).edit()
                    .putString("wallpaper_path", savedPath)
                    .putString(
                        "wallpaper_type",
                        if (mediaType == EditedDefaultBackgrounds.TYPE_VIDEO) "video" else "image"
                    )
                    .apply()
            }
            val row = rowViews[page.id]
            if (row != null) {
                refreshPreview(
                    page,
                    row.findViewById(R.id.pagePreview),
                    row.findViewById(R.id.statusLabel)
                )
            }
            val kind = when (mediaType) {
                EditedDefaultBackgrounds.TYPE_VIDEO -> "video"
                EditedDefaultBackgrounds.TYPE_GIF -> "GIF"
                else -> "image"
            }
            Toast.makeText(this, "${page.title}: $kind updated", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error loading file: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveImageToInternalStorage(bitmap: Bitmap, pageId: String): String? {
        return try {
            val fileName = "edited_default_bg_${pageId}_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }

    private fun saveUriToInternalStorage(uri: Uri, pageId: String, fallbackExt: String): String? {
        return try {
            val name = queryDisplayName(uri)
            val ext = name?.substringAfterLast('.', fallbackExt)?.lowercase()?.ifBlank { fallbackExt }
                ?: fallbackExt
            val fileName = "edited_default_bg_${pageId}_${System.currentTimeMillis()}.$ext"
            val file = File(filesDir, fileName)
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            } ?: return null
            if (!file.exists() || file.length() <= 0L) return null
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
