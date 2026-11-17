package com.photobooth.app

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
 * Canon Selphy template picker shown **before** [PhotoPreviewActivity].
 * Pick a design (up to 10), then tap Next to continue to print preview.
 */
class SelphyTemplatePreviewActivity : AppCompatActivity() {

    private lateinit var rootLayout: ConstraintLayout
    private lateinit var sampleImageView: ImageView
    private lateinit var previewLoadingIndicator: ProgressBar
    private lateinit var templateGrid: LinearLayout
    private lateinit var templateScroll: HorizontalScrollView
    private lateinit var templateStrip: LinearLayout
    private lateinit var bgPrefs: SharedPreferences

    private var decodedPhotos: List<Bitmap?>? = null
    private var fallbackCropped: Bitmap? = null
    private var templateDesigns: List<SelphyCustomTemplateStore.Design> = emptyList()
    private val templateThumbBitmaps = mutableMapOf<String, Bitmap>()
    private var lastPreviewBitmap: Bitmap? = null
    private var previewComposeGeneration = 0
    private var selectedDesignId: String? = null

    private val templateId: Int
        get() = intent.getIntExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FullscreenMode.apply(this)
        if (!CanonSelphyLayoutRegistry.isSelphyLayoutId(templateId)) {
            Toast.makeText(this, "Invalid Selphy layout", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        bgPrefs = getSharedPreferences(BG_PREFS_NAME, MODE_PRIVATE)
        setContentView(R.layout.activity_selphy_template_preview)
        ChromeNavButtons.applyLargeSize(this)

        rootLayout = findViewById(R.id.rootLayout)
        sampleImageView = findViewById(R.id.sampleImageView)
        previewLoadingIndicator = findViewById(R.id.previewLoadingIndicator)
        templateGrid = findViewById(R.id.templateGrid)
        templateScroll = findViewById(R.id.templateScroll)
        templateStrip = findViewById(R.id.templateStrip)

        SelphyCustomTemplateStore.ensureActiveDesignIsPreviewSelectable(this, templateId)
        templateDesigns = selectableTemplateDesigns()
        selectedDesignId = templateDesigns.firstOrNull()?.id
        selectedDesignId?.let { SelphyCustomTemplateStore.setActiveDesign(this, templateId, it) }

        loadBackground()
        applyPreviewLeftPaneExtraVerticalMarginPct()
        wireChromeButtons()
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
        templateThumbBitmaps.values.forEach { it.recycle() }
        templateThumbBitmaps.clear()
        decodedPhotos?.forEach { it?.recycle() }
        decodedPhotos = null
        super.onDestroy()
    }

    private fun selectableTemplateDesigns(): List<SelphyCustomTemplateStore.Design> {
        val book = SelphyCustomTemplateStore.loadDesignBook(this, templateId) ?: return emptyList()
        return SelphyCustomTemplateStore.previewSelectableDesigns(book)
            .take(SelphyCustomTemplateStore.MAX_PREVIEW_TEMPLATE_COUNT)
    }

    private fun wireChromeButtons() {
        findViewById<ImageButton>(R.id.backButton).apply {
            alpha = 0f
            setOnClickListener {
                val i = Intent(this@SelphyTemplatePreviewActivity, PhotoModeSelectionActivity::class.java)
                i.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                startActivity(i)
                finish()
            }
        }
        findViewById<ImageButton>(R.id.menuButton).apply {
            alpha = 0f
            setOnClickListener { showBackgroundSelectionDialog() }
        }
        findViewById<Button>(R.id.templateNextButton).apply {
            alpha = 0f
            setOnClickListener { openPreviewWithSelectedTemplate() }
        }
        findViewById<ConstraintLayout>(R.id.templateRightPane).post {
            buildTemplateChooser()
        }
    }

    private fun buildTemplateChooser() {
        if (OperatorSettings.isTemplatePickerScrollable(this)) {
            buildTemplateScroll()
        } else {
            buildTemplateGrid()
        }
    }

    private fun buildTemplateScroll() {
        templateGrid.removeAllViews()
        templateGrid.visibility = View.GONE
        templateScroll.visibility = View.VISIBLE
        templateStrip.removeAllViews()
        if (templateDesigns.isEmpty()) return
        val gridContainer = findViewById<FrameLayout>(R.id.templateGridContainer)
        val runBuild = Runnable {
            if (isFinishing) return@Runnable
            val inflater = LayoutInflater.from(this)
            val count = templateDesigns.size
            val density = resources.displayMetrics.density
            val gapPx = (12f * density).roundToInt()
            val padPx = (8f * density).roundToInt()
            val availableWidth = gridContainer.width.takeIf { it > 0 }
                ?: resources.displayMetrics.widthPixels
            val availableHeight = gridContainer.height.takeIf { it > 0 }
                ?: (resources.displayMetrics.heightPixels * 0.28f).roundToInt()
            val innerHeight = (availableHeight - padPx * 2).coerceAtLeast(1)
            val canScroll = count > 3
            val visibleSlots = if (canScroll) 3.5f else count.coerceAtLeast(1).toFloat()
            val gapsInView = if (canScroll) 3 else (count - 1).coerceAtLeast(0)
            val sidePad = if (canScroll) padPx else padPx * 2
            val widthForCells = (availableWidth - sidePad - gapPx * gapsInView).coerceAtLeast(1)
            val pageAspect = templatePageAspectWidthOverHeight()
            val cellWidthF = widthForCells / visibleSlots
            val cellHeightF = (cellWidthF / pageAspect).coerceAtMost(innerHeight.toFloat())
            val cellWidth = cellWidthF.roundToInt().coerceAtLeast(1)
            val cellHeight = cellHeightF.roundToInt().coerceAtLeast(1)
            templateStrip.layoutDirection = View.LAYOUT_DIRECTION_LTR
            templateStrip.setPadding(padPx, padPx, padPx, padPx)
            templateStrip.gravity = Gravity.CENTER_VERTICAL or
                if (canScroll) Gravity.START else Gravity.CENTER_HORIZONTAL
            templateDesigns.forEachIndexed { index, design ->
                val item = inflater.inflate(R.layout.item_selphy_template_option, templateStrip, false)
                item.tag = design.id
                item.isClickable = true
                item.isFocusable = true
                item.foreground = null
                item.setOnClickListener { selectTemplate(design.id) }
                val lp = LinearLayout.LayoutParams(cellWidth, cellHeight).apply {
                    if (index > 0) marginStart = gapPx
                }
                templateStrip.addView(item, lp)
            }
            refreshTemplateSelection()
            updateTemplateThumbnailsIfReady()
        }
        if (gridContainer.width <= 0 || gridContainer.height <= 0) {
            gridContainer.post(runBuild)
        } else {
            runBuild.run()
        }
    }

    private fun buildTemplateGrid() {
        templateScroll.visibility = View.GONE
        templateGrid.visibility = View.VISIBLE
        templateGrid.removeAllViews()
        if (templateDesigns.isEmpty()) return
        val rightPane = findViewById<ConstraintLayout>(R.id.templateRightPane)
        val gridContainer = findViewById<FrameLayout>(R.id.templateGridContainer)
        val nextButton = findViewById<Button>(R.id.templateNextButton)
        val runBuild = Runnable {
            if (isFinishing) return@Runnable
            val inflater = LayoutInflater.from(this)
            val count = templateDesigns.size
            val density = resources.displayMetrics.density
            val gapPx = when {
                count >= 9 -> (8f * density).roundToInt()
                count >= 7 -> (10f * density).roundToInt()
                else -> (14f * density).roundToInt()
            }
            val gridWidth = rightPane.width.takeIf { it > 0 }?.let {
                it - rightPane.paddingLeft - rightPane.paddingRight
            } ?: ((resources.displayMetrics.widthPixels * 0.5f) - (86f * density)).toInt()
            val pageAspect = templatePageAspectWidthOverHeight()
            val innerGridWidth = (gridWidth - gapPx * 2).coerceAtLeast(1)

            val availableHeight = gridContainer.height.takeIf { it > 0 }
                ?: (nextButton.top - rightPane.top).takeIf { it > 0 }
                ?: (rightPane.height * 0.75f).roundToInt().coerceAtLeast(1)
            val innerGridHeight = (availableHeight - gapPx * 2).coerceAtLeast(1)

            val (columnCount, rowCount) = gridShapeForTemplateCount(
                count,
                innerGridWidth,
                innerGridHeight,
                pageAspect,
                gapPx,
            )

            val maxCellWidth = (innerGridWidth - gapPx * (columnCount - 1)) / columnCount.toFloat()
            val maxCellHeight = (innerGridHeight - gapPx * (rowCount - 1)) / rowCount.toFloat()

            var cellWidthF = maxCellWidth
            var cellHeightF = maxCellWidth / pageAspect
            if (cellHeightF > maxCellHeight) {
                cellHeightF = maxCellHeight
                cellWidthF = maxCellHeight * pageAspect
            }
            val cellWidth = cellWidthF.roundToInt().coerceAtLeast(1)
            val cellHeight = cellHeightF.roundToInt().coerceAtLeast(1)

            val fullRowWidth = cellWidth * columnCount + gapPx * (columnCount - 1)
            val blockWidth = fullRowWidth + gapPx * 2
            val blockHeight = cellHeight * rowCount + gapPx * (rowCount - 1) + gapPx * 2
            templateGrid.layoutParams = FrameLayout.LayoutParams(blockWidth, blockHeight).apply {
                gravity = Gravity.CENTER
            }
            templateGrid.layoutDirection = View.LAYOUT_DIRECTION_LTR
            templateGrid.gravity = Gravity.START or Gravity.TOP
            templateGrid.setPadding(gapPx, gapPx, gapPx, gapPx)

            fun bindTemplateOption(item: View, design: SelphyCustomTemplateStore.Design) {
                item.tag = design.id
                item.isClickable = true
                item.isFocusable = true
                item.foreground = null
                item.setOnClickListener { selectTemplate(design.id) }
            }

            for (row in 0 until rowCount) {
                val rowStart = row * columnCount
                if (rowStart >= count) break
                val rowEnd = minOf(rowStart + columnCount, count)
                val itemsInRow = rowEnd - rowStart
                val isPartialRow = itemsInRow < columnCount

                val rowLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    // Full rows start at left; a short last row sits on the right so the
                    // last template is bottom-right.
                    gravity = if (isPartialRow) Gravity.END else Gravity.START
                }
                for (index in rowStart until rowEnd) {
                    val design = templateDesigns[index]
                    val item = inflater.inflate(
                        R.layout.item_selphy_template_option,
                        rowLayout,
                        false,
                    )
                    bindTemplateOption(item, design)
                    val itemLp = LinearLayout.LayoutParams(cellWidth, cellHeight).apply {
                        if (index > rowStart) marginStart = gapPx
                    }
                    rowLayout.addView(item, itemLp)
                }
                val rowLp = LinearLayout.LayoutParams(
                    fullRowWidth,
                    cellHeight,
                ).apply {
                    if (row > 0) topMargin = gapPx
                    gravity = Gravity.START
                }
                templateGrid.addView(rowLayout, rowLp)
            }
            refreshTemplateSelection()
            updateTemplateThumbnailsIfReady()
        }
        if (gridContainer.height <= 0) {
            rightPane.post(runBuild)
        } else {
            runBuild.run()
        }
    }

    /** Picks column/row counts so 1–10 templates scale to fill the grid area. */
    private fun gridShapeForTemplateCount(
        count: Int,
        innerGridWidth: Int,
        innerGridHeight: Int,
        pageAspect: Float,
        gapPx: Int,
    ): Pair<Int, Int> {
        val n = count.coerceIn(1, MAX_PREVIEW_GRID)
        return (1..n).map { cols ->
            cols to ((n + cols - 1) / cols)
        }.maxWith(
            compareBy<Pair<Int, Int>> { (cols, rows) ->
                maxCellArea(cols, rows, innerGridWidth, innerGridHeight, pageAspect, gapPx)
            }.thenBy { (_, rows) -> -rows },
        )
    }

    private fun maxCellArea(
        columnCount: Int,
        rowCount: Int,
        innerGridWidth: Int,
        innerGridHeight: Int,
        pageAspect: Float,
        gapPx: Int,
    ): Float {
        val maxCellWidth = (innerGridWidth - gapPx * (columnCount - 1)) / columnCount.toFloat()
        val maxCellHeight = (innerGridHeight - gapPx * (rowCount - 1)) / rowCount.toFloat()
        var cellWidthF = maxCellWidth
        var cellHeightF = maxCellWidth / pageAspect
        if (cellHeightF > maxCellHeight) {
            cellHeightF = maxCellHeight
            cellWidthF = maxCellHeight * pageAspect
        }
        return cellWidthF * cellHeightF
    }

    private fun selectTemplate(designId: String) {
        if (templateDesigns.none { it.id == designId }) return
        selectedDesignId = designId
        SelphyCustomTemplateStore.setActiveDesign(this, templateId, designId)
        refreshTemplateSelection()
        updateLayoutPreview(designId)
    }

    private fun refreshTemplateSelection() {
        val selected = ContextCompat.getDrawable(this, R.drawable.bg_selphy_filter_layout_selected)
        forEachTemplateOptionView { item ->
            item.background = if (item.tag == selectedDesignId) selected else null
        }
    }

    /** 4R page width ÷ height for the active layout (portrait or landscape sheet). */
    private fun templatePageAspectWidthOverHeight(): Float {
        val (pw, ph) = CanonSelphyTemplateCompositor.pageDimensionsPx(templateId, 72)
        return pw.toFloat() / ph.toFloat().coerceAtLeast(1f)
    }

    private fun setPreviewLoading(loading: Boolean) {
        previewLoadingIndicator.visibility = if (loading) View.VISIBLE else View.GONE
        sampleImageView.alpha = if (loading) 0.35f else 1f
    }

    private fun updateLayoutPreview(designId: String) {
        if (fallbackCropped == null) return
        prepareAndShowLayoutPreview(designId)
    }

    private fun prepareAndShowLayoutPreview(designId: String) {
        val fallback = fallbackCropped ?: return
        val sources = decodedPhotos ?: return
        setPreviewLoading(true)
        val gen = ++previewComposeGeneration
        lifecycleScope.launch(Dispatchers.Default) {
            try {
                val composed = composeLayoutPreviewForDesign(sources, fallback, designId, PREVIEW_DPI)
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
            val need = CanonSelphyLayoutRegistry.photoCount(this@SelphyTemplatePreviewActivity, templateId)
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
            if (fallback != null) {
                val designId = selectedDesignId ?: templateDesigns.firstOrNull()?.id
                if (designId != null) {
                    prepareAndShowLayoutPreview(designId)
                } else {
                    setPreviewLoading(false)
                }
                buildTemplateThumbnails(fallback, loaded)
            } else {
                setPreviewLoading(false)
                Toast.makeText(this@SelphyTemplatePreviewActivity, "Could not load photos", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun buildTemplateThumbnails(fallback: Bitmap, sources: List<Bitmap?>) {
        lifecycleScope.launch(Dispatchers.Default) {
            val thumbs = templateDesigns.associate { design ->
                val composed = composeLayoutPreviewForDesign(sources, fallback, design.id, THUMB_DPI)
                val bordered = borderPreviewBitmap(composed, strokePx = 2f)
                if (composed !== bordered) composed.recycle()
                design.id to bordered
            }
            withContext(Dispatchers.Main) {
                if (isFinishing) return@withContext
                templateThumbBitmaps.values.forEach { it.recycle() }
                templateThumbBitmaps.clear()
                templateThumbBitmaps.putAll(thumbs)
                updateTemplateThumbnailsIfReady()
            }
        }
    }

    private fun updateTemplateThumbnailsIfReady() {
        if (templateThumbBitmaps.isEmpty()) return
        forEachTemplateOptionView { child ->
            val designId = child.tag as? String ?: return@forEachTemplateOptionView
            templateThumbBitmaps[designId]?.let { bmp ->
                child.findViewById<ImageView>(R.id.templateThumb).setImageBitmap(bmp)
            }
        }
    }

    private inline fun forEachTemplateOptionView(action: (View) -> Unit) {
        if (templateScroll.visibility == View.VISIBLE) {
            for (i in 0 until templateStrip.childCount) {
                action(templateStrip.getChildAt(i))
            }
            return
        }
        for (rowIndex in 0 until templateGrid.childCount) {
            val row = templateGrid.getChildAt(rowIndex) as? LinearLayout ?: continue
            for (itemIndex in 0 until row.childCount) {
                action(row.getChildAt(itemIndex))
            }
        }
    }

    private fun cropForSelphyFallback(source: Bitmap): Bitmap {
        val targetRatio = if (CanonSelphyLayoutRegistry.isCustomLayoutId(templateId)) {
            SelphyCustomLayoutStore.firstSlotAspectRatio(this, templateId)
        } else {
            CanonSelphyGeometry.dualStripCellAspectRatioForTemplate(templateId)
        }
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

    private fun composeLayoutPreviewForDesign(
        sources: List<Bitmap?>,
        fallback: Bitmap,
        designId: String,
        dpi: Int,
    ): Bitmap = CanonSelphyTemplateCompositor.compose(
        this,
        templateId,
        dpi,
        sources,
        fallback,
        ::cropCenterToAspect,
        portraitDualStripPreview = false,
        mirrorPhotosHorizontally = true,
        pageBackgroundColor = SelphyCustomTemplateStore.designBackgroundColor(this, templateId, designId),
        designId = designId,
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

    private fun cropCenterToAspect(src: Bitmap, targetAspect: Float): Bitmap =
        BitmapUtils.cropCenterToAspect(src, targetAspect)

    private fun openPreviewWithSelectedTemplate() {
        val filter = Intent(this, SelphyFilterPreviewActivity::class.java)
        intent.extras?.let { filter.putExtras(it) }
        filter.putExtra(EXTRA_FROM_SELPHY_TEMPLATE, true)
        startActivity(filter)
    }

    private fun applyPreviewLeftPaneExtraVerticalMarginPct() {
        if (resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) return
        val pane = findViewById<android.widget.FrameLayout>(R.id.previewLeftPane) ?: return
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
        if (requestCode == REQUEST_PICK_TEMPLATE_BG && resultCode == RESULT_OK && data?.data != null) {
            try {
                val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, data.data)
                val savedPath = saveImageToInternalStorage(bitmap, "template")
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
        val overridePath = bgPrefs.getString(PREF_TEMPLATE_BG, null)
            ?: bgPrefs.getString(LEGACY_FILTER_BG, null)
        val bgPath = EditedDefaultBackgrounds.resolvePath(
            this, overridePath, EditedDefaultBackgrounds.TEMPLATE
        )
        if (bgPath != null) {
            try {
                val bitmap = BitmapFactory.decodeFile(bgPath)
                rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
            } catch (_: Exception) {
                rootLayout.setBackgroundResource(R.drawable.bg_template)
            }
        } else {
            rootLayout.setBackgroundResource(R.drawable.bg_template)
        }
    }

    private fun showBackgroundSelectionDialog() {
        val options = mutableListOf("Default Image", "Choose from Gallery")
        AlertDialog.Builder(this)
            .setTitle(R.string.selphy_template_bg_dialog_title)
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        bgPrefs.edit().remove(PREF_TEMPLATE_BG).apply()
                        loadBackground()
                        Toast.makeText(this, R.string.selphy_template_bg_default, Toast.LENGTH_SHORT).show()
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
            bgPrefs.edit().putString(PREF_TEMPLATE_BG, imagePath).apply()
            Toast.makeText(this, R.string.selphy_template_bg_updated, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openGalleryForBackground() {
        val pick = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(pick, REQUEST_PICK_TEMPLATE_BG)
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
        const val EXTRA_FROM_SELPHY_TEMPLATE = "selphy_template_step"

        private const val MAX_PREVIEW_GRID = SelphyCustomTemplateStore.MAX_PREVIEW_TEMPLATE_COUNT
        private const val PREVIEW_DPI = 203
        private const val THUMB_DPI = 96
        private const val BG_PREFS_NAME = "BackgroundPrefs"
        private const val PREF_TEMPLATE_BG = "template_bg_path"
        private const val LEGACY_FILTER_BG = "filter_bg_path"
        private const val REQUEST_PICK_TEMPLATE_BG = 1006
    }
}
