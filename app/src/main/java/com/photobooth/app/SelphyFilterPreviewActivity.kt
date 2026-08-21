package com.photobooth.app

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Canon Selphy filter picker shown **after** template selection (or directly when only one template)
 * and **before** [PhotoPreviewActivity].
 */
class SelphyFilterPreviewActivity : AppCompatActivity() {

    private lateinit var rootLayout: ConstraintLayout
    private lateinit var sampleImageView: ImageView
    private lateinit var previewLoadingIndicator: ProgressBar
    private lateinit var bgPrefs: SharedPreferences

    private var decodedPhotos: List<Bitmap?>? = null
    private var fallbackCropped: Bitmap? = null
    private var lastPreviewBitmap: Bitmap? = null
    private var previewComposeGeneration = 0
    private var activeFilter: CanonSelphyPhotoFilter = CanonSelphyPhotoFilter.NONE

    private val templateId: Int
        get() = intent.getIntExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, 0)

    private var filterThumbBitmaps: MutableList<Bitmap> = mutableListOf()
    private var filterThumbSourceSquare: Bitmap? = null

    private val filterButtons: List<Pair<Int, CanonSelphyPhotoFilter>>
        get() = listOf(
            R.id.filterOriginal to CanonSelphyPhotoFilter.NONE,
            R.id.filterBw to CanonSelphyPhotoFilter.MONO,
            R.id.filterVivid to CanonSelphyPhotoFilter.VIVID,
            R.id.filterVintage to CanonSelphyPhotoFilter.SILVERTONE,
        )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FullscreenMode.apply(this)
        if (templateId !in 1..12) {
            Toast.makeText(this, "Invalid Selphy layout", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        bgPrefs = getSharedPreferences(BG_PREFS_NAME, MODE_PRIVATE)
        setContentView(R.layout.activity_selphy_filter_preview)
        ChromeNavButtons.applyLargeSize(this)

        rootLayout = findViewById(R.id.rootLayout)
        sampleImageView = findViewById(R.id.sampleImageView)
        previewLoadingIndicator = findViewById(R.id.previewLoadingIndicator)

        SelphyCustomTemplateStore.ensureActiveDesignIsPreviewSelectable(this, templateId)
        loadBackground()
        applyPreviewLeftPaneExtraVerticalMarginPct()
        wireChromeButtons()
        wireFilterButtons()
        loadPhotosAndComposePreview()
    }

    override fun onResume() {
        super.onResume()
        FullscreenMode.apply(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) FullscreenMode.apply(this)
    }



    override fun onDestroy() {
        lastPreviewBitmap?.recycle()
        lastPreviewBitmap = null
        fallbackCropped?.recycle()
        fallbackCropped = null
        decodedPhotos?.forEach { it?.recycle() }
        decodedPhotos = null
        clearFilterThumbnails()
        super.onDestroy()
    }

    private fun clearFilterThumbnails() {
        filterThumbBitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        filterThumbBitmaps.clear()
        filterThumbSourceSquare?.let { if (!it.isRecycled) it.recycle() }
        filterThumbSourceSquare = null
    }

    private fun activeDesignId(): String? {
        val book = SelphyCustomTemplateStore.loadDesignBook(this, templateId) ?: return null
        val activeId = book.activeDesignId
        if (book.designs.any { it.id == activeId }) return activeId
        return book.designs.firstOrNull()?.id
    }

    private fun wireChromeButtons() {
        findViewById<ImageButton>(R.id.backButton).apply {
            alpha = 0f
            setOnClickListener {
                if (intent.getBooleanExtra(SelphyTemplatePreviewActivity.EXTRA_FROM_SELPHY_TEMPLATE, false)) {
                    finish()
                    return@setOnClickListener
                }
                val i = Intent(this@SelphyFilterPreviewActivity, PhotoModeSelectionActivity::class.java)
                i.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                startActivity(i)
                finish()
            }
        }
        findViewById<ImageButton>(R.id.menuButton).apply {
            alpha = 0f
            setOnClickListener { showBackgroundSelectionDialog() }
        }
        findViewById<Button>(R.id.filterNextButton).apply {
            alpha = 0f
            setOnClickListener { openPhotoPreview() }
        }
        findViewById<ConstraintLayout>(R.id.filterRightPane).post {
            applySquareFilterButtonSizes()
        }
    }

    private fun wireFilterButtons() {
        fun refreshFilterButtonStyles() {
            for ((buttonId, filter) in filterButtons) {
                findViewById<ImageView>(buttonId).background = ContextCompat.getDrawable(
                    this,
                    if (filter == activeFilter) {
                        R.drawable.bg_selphy_filter_item_selected
                    } else {
                        R.drawable.bg_selphy_filter_item
                    },
                )
            }
        }

        for ((buttonId, filter) in filterButtons) {
            findViewById<ImageView>(buttonId).apply {
                alpha = 1f
                setOnClickListener {
                    if (activeFilter == filter) return@setOnClickListener
                    activeFilter = filter
                    refreshFilterButtonStyles()
                    refreshLayoutPreview()
                }
            }
        }
        refreshFilterButtonStyles()
    }

    private fun applySquareFilterButtonSizes() {
        val container = findViewById<FrameLayout>(R.id.filterGridContainer)
        val grid = findViewById<LinearLayout>(R.id.filterGrid)
        if (container.width <= 0) {
            container.post { applySquareFilterButtonSizes() }
            return
        }
        val density = resources.displayMetrics.density
        val gapPx = (14f * density).roundToInt()
        val innerWidth = container.width.coerceAtLeast(1)
        val innerHeight = container.height.coerceAtLeast(1)
        val cellSize = minOf(
            (innerWidth - gapPx) / 2,
            (innerHeight - gapPx) / 2,
        ).coerceAtLeast(1)

        for ((buttonId, _) in filterButtons) {
            val thumb = findViewById<ImageView>(buttonId)
            val lp = thumb.layoutParams as LinearLayout.LayoutParams
            lp.width = cellSize
            lp.height = cellSize
            lp.weight = 0f
            thumb.layoutParams = lp
            thumb.alpha = 1f
        }

        val blockWidth = cellSize * 2 + gapPx
        val blockHeight = cellSize * 2 + gapPx
        grid.layoutParams = FrameLayout.LayoutParams(blockWidth, blockHeight).apply {
            gravity = android.view.Gravity.CENTER
        }
    }

    /** Center-crop one session photo to a square, apply each filter, show as opaque thumbs. */
    private fun populateFilterThumbnailsFromPhotos() {
        val source = decodedPhotos?.firstOrNull { it != null && !it.isRecycled }
            ?: fallbackCropped
            ?: return
        lifecycleScope.launch(Dispatchers.Default) {
            val square = cropCenterSquare(source)
            val maxEdge = 512
            val sized = if (square.width > maxEdge) {
                val scaled = Bitmap.createScaledBitmap(square, maxEdge, maxEdge, true)
                if (scaled !== square) square.recycle()
                scaled
            } else {
                square
            }
            val thumbs = filterButtons.map { (_, filter) ->
                applyFilterCopy(sized, filter)
            }
            withContext(Dispatchers.Main) {
                if (isFinishing) {
                    thumbs.forEach { if (it !== sized && !it.isRecycled) it.recycle() }
                    if (!sized.isRecycled) sized.recycle()
                    return@withContext
                }
                clearFilterThumbnails()
                filterThumbSourceSquare = sized
                filterButtons.forEachIndexed { index, (viewId, _) ->
                    val thumbBmp = thumbs[index]
                    if (thumbBmp !== sized) filterThumbBitmaps.add(thumbBmp)
                    findViewById<ImageView>(viewId).apply {
                        alpha = 1f
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageBitmap(thumbBmp)
                    }
                }
            }
        }
    }

    private fun cropCenterSquare(source: Bitmap): Bitmap {
        val size = minOf(source.width, source.height).coerceAtLeast(1)
        val x = (source.width - size) / 2
        val y = (source.height - size) / 2
        return Bitmap.createBitmap(source, x, y, size, size)
    }

    private fun setPreviewLoading(loading: Boolean) {
        previewLoadingIndicator.visibility = if (loading) View.VISIBLE else View.GONE
        sampleImageView.alpha = if (loading) 0.35f else 1f
    }

    private fun refreshLayoutPreview() {
        val designId = activeDesignId() ?: return
        prepareAndShowLayoutPreview(designId)
    }

    private fun prepareAndShowLayoutPreview(designId: String) {
        val fallback = fallbackCropped ?: return
        val sources = decodedPhotos ?: return
        setPreviewLoading(true)
        val filter = activeFilter
        val gen = ++previewComposeGeneration
        lifecycleScope.launch(Dispatchers.Default) {
            try {
                val composed = composeLayoutPreviewForDesign(sources, fallback, designId, PREVIEW_DPI, filter)
                val bordered = borderPreviewBitmap(composed)
                if (composed !== bordered) composed.recycle()
                withContext(Dispatchers.Main) {
                    if (gen != previewComposeGeneration || isFinishing) {
                        bordered.recycle()
                        return@withContext
                    }
                    lastPreviewBitmap?.recycle()
                    lastPreviewBitmap = bordered
                    sampleImageView.setImageBitmap(bordered)
                    setPreviewLoading(false)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    if (gen == previewComposeGeneration && !isFinishing) {
                        setPreviewLoading(false)
                    }
                }
            }
        }
    }

    private fun borderPreviewBitmap(composed: Bitmap, strokePx: Float = 4f): Bitmap {
        val bordered = composed.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(bordered)
        val inset = strokePx / 2f
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.parseColor("#000000")
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = strokePx
        }
        canvas.drawRect(inset, inset, bordered.width - inset, bordered.height - inset, paint)
        return bordered
    }

    private fun loadPhotosAndComposePreview() {
        setPreviewLoading(true)
        lifecycleScope.launch {
            val paths = intent.getStringArrayListExtra("photoPaths")
            val need = CanonSelphyLayoutRegistry.boothMapping(templateId).photoCount
            val firstPath = paths?.firstOrNull { !it.isNullOrBlank() }

            val loaded = withContext(Dispatchers.IO) {
                val photos = mutableListOf<Bitmap?>()
                for (i in 0 until need) {
                    val p = paths?.getOrNull(i)
                    photos.add(
                        p?.let {
                            BitmapUtils.decodeBitmapWithExifOrientation(it, mirrorHorizontally = false, globalMirror = false)
                        },
                    )
                }
                photos
            }

            val fallback = withContext(Dispatchers.Default) {
                firstPath?.let { path ->
                    val display = BitmapUtils.decodeBitmapWithExifOrientation(
                        path,
                        mirrorHorizontally = false,
                        globalMirror = false,
                    ) ?: return@withContext null
                    cropForSelphyFallback(display)
                }
            }

            decodedPhotos = loaded
            fallbackCropped = fallback
            populateFilterThumbnailsFromPhotos()
            if (fallback != null) {
                val designId = activeDesignId()
                if (designId != null) {
                    prepareAndShowLayoutPreview(designId)
                } else {
                    setPreviewLoading(false)
                }
            } else {
                setPreviewLoading(false)
                Toast.makeText(this@SelphyFilterPreviewActivity, "Could not load photos", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun cropForSelphyFallback(source: Bitmap): Bitmap {
        val targetRatio = CanonSelphyGeometry.dualStripCellAspectRatioForTemplate(templateId)
        val bmpW = source.width
        val bmpH = source.height
        val bmpRatio = bmpW.toFloat() / bmpH.toFloat()
        var cropW = bmpW
        var cropH = bmpH
        if (bmpRatio > targetRatio) {
            cropW = (bmpH * targetRatio).toInt()
        } else {
            cropH = (bmpW / targetRatio).toInt()
        }
        val cropX = (bmpW - cropW) / 2
        val cropY = (bmpH - cropH) / 2
        return Bitmap.createBitmap(source, cropX, cropY, cropW, cropH)
    }

    private fun applyFilterCopy(source: Bitmap, filter: CanonSelphyPhotoFilter): Bitmap =
        if (filter == CanonSelphyPhotoFilter.NONE) source else filter.apply(source)

    private fun composeLayoutPreviewForDesign(
        sources: List<Bitmap?>,
        fallback: Bitmap,
        designId: String,
        dpi: Int,
        filter: CanonSelphyPhotoFilter,
    ): Bitmap {
        val filteredFallback = applyFilterCopy(fallback, filter)
        val recycleFallback = filteredFallback !== fallback
        val filteredSources = sources.map { src ->
            src?.let { applyFilterCopy(it, filter) }
        }
        val recycleSources = filteredSources.mapIndexed { index, filtered ->
            filtered != null && filtered !== sources[index]
        }
        return try {
            CanonSelphyTemplateCompositor.compose(
                templateId,
                dpi,
                filteredSources,
                filteredFallback,
                ::cropCenterToAspect,
                portraitDualStripPreview = false,
                mirrorPhotosHorizontally = true,
                pageBackgroundColor = SelphyCustomTemplateStore.designBackgroundColor(this, templateId, designId),
                beforeDrawPhotos = { canvas, pw, ph ->
                    SelphyCustomTemplateStore.drawOverlayLayersForDesign(
                        this,
                        canvas,
                        templateId,
                        designId,
                        pw,
                        ph,
                        behindPhotosOnly = true,
                    )
                },
                afterDrawPhotos = { canvas, pw, ph ->
                    SelphyCustomTemplateStore.drawOverlayLayersForDesign(
                        this,
                        canvas,
                        templateId,
                        designId,
                        pw,
                        ph,
                        behindPhotosOnly = false,
                    )
                },
            )
        } finally {
            if (recycleFallback) filteredFallback.recycle()
            filteredSources.forEachIndexed { index, filtered ->
                if (recycleSources[index]) filtered?.recycle()
            }
        }
    }

    private fun cropCenterToAspect(src: Bitmap, targetAspect: Float): Bitmap =
        BitmapUtils.cropCenterToAspect(src, targetAspect)

    private fun openPhotoPreview() {
        val preview = Intent(this, PhotoPreviewActivity::class.java)
        intent.extras?.let { preview.putExtras(it) }
        preview.putExtra(EXTRA_FROM_SELPHY_FILTER, true)
        preview.putExtra("selphy_photo_filter", activeFilter.name)
        startActivity(preview)
    }

    private fun applyPreviewLeftPaneExtraVerticalMarginPct() {
        if (resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) return
        val pane = findViewById<FrameLayout>(R.id.previewLeftPane) ?: return
        val apply = Runnable {
            val h = rootLayout.height
            if (h <= 0) {
                rootLayout.post(this::applyPreviewLeftPaneExtraVerticalMarginPct)
                return@Runnable
            }
            val delta = (h * 0.05f).roundToInt()
            val lp = pane.layoutParams as? ConstraintLayout.LayoutParams ?: return@Runnable
            lp.topMargin = lp.topMargin + delta
            lp.bottomMargin = lp.bottomMargin + delta
            pane.layoutParams = lp
        }
        rootLayout.post(apply)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_FILTER_BG && resultCode == RESULT_OK && data?.data != null) {
            try {
                val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, data.data)
                val savedPath = saveImageToInternalStorage(bitmap, "filter")
                if (savedPath != null) {
                    setBackground(savedPath)
                } else {
                    Toast.makeText(this, "Error saving image", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadBackground() {
        val overridePath = bgPrefs.getString(PREF_FILTER_BG, null)
        val bgPath = EditedDefaultBackgrounds.resolvePath(
            this, overridePath, EditedDefaultBackgrounds.FILTER
        )
        if (bgPath != null) {
            try {
                val bitmap = BitmapFactory.decodeFile(bgPath)
                rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            } catch (_: Exception) {
                rootLayout.setBackgroundResource(R.drawable.bg_filter)
            }
        } else {
            rootLayout.setBackgroundResource(R.drawable.bg_filter)
        }
    }

    private fun showBackgroundSelectionDialog() {
        val options = mutableListOf("Default Image", "Choose from Gallery")
        AlertDialog.Builder(this)
            .setTitle(R.string.selphy_filter_bg_dialog_title)
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        bgPrefs.edit().remove(PREF_FILTER_BG).apply()
                        loadBackground()
                        Toast.makeText(this, R.string.selphy_filter_bg_default, Toast.LENGTH_SHORT).show()
                    }
                    1 -> openGalleryForBackground()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setBackground(imagePath: String) {
        try {
            val bitmap = BitmapFactory.decodeFile(imagePath)
            rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            bgPrefs.edit().putString(PREF_FILTER_BG, imagePath).apply()
            Toast.makeText(this, R.string.selphy_filter_bg_updated, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openGalleryForBackground() {
        val pick = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(pick, REQUEST_PICK_FILTER_BG)
    }

    private fun saveImageToInternalStorage(bitmap: Bitmap, prefix: String): String? {
        return try {
            val fileName = "${prefix}_bg_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }

    companion object {
        const val EXTRA_FROM_SELPHY_FILTER = "selphy_filter_step"

        private const val PREVIEW_DPI = 203
        private const val BG_PREFS_NAME = "BackgroundPrefs"
        private const val PREF_FILTER_BG = "filter_bg_path"
        private const val REQUEST_PICK_FILTER_BG = 1007
    }
}
