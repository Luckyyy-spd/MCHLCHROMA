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
import android.graphics.Color
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt
import java.util.IdentityHashMap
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

/**
 * Canon Selphy filter picker shown **after** template selection (or directly when only one template)
 * and **before** [PhotoPreviewActivity].
 */
class SelphyFilterPreviewActivity : AppCompatActivity() {

    private lateinit var rootLayout: ConstraintLayout
    private lateinit var sampleImageView: ImageView
    private lateinit var previewLoadingIndicator: ProgressBar
    private lateinit var filterGrid: LinearLayout
    private lateinit var filterScroll: HorizontalScrollView
    private lateinit var filterStrip: LinearLayout
    private lateinit var bgPrefs: SharedPreferences

    private var decodedPhotos: List<Bitmap?>? = null
    private var fallbackCropped: Bitmap? = null
    private var lastPreviewBitmap: Bitmap? = null
    private var previewComposeGeneration = 0
    private var activeFilter: SelphyFilterLutStore.FilterEntry =
        SelphyFilterLutStore.FilterEntry(CanonSelphyPhotoFilter.NONE.name, CanonSelphyPhotoFilter.NONE.label)
    private var pendingLutFilter: SelphyFilterLutStore.FilterEntry? = null
    private var lutChooserPhotos: List<Bitmap?>? = null
    private var lutChooserFallback: Bitmap? = null
    private var lutChooserPreviewGen = 0

    private val templateId: Int
        get() = intent.getIntExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, 0)

    private val guestFilters: List<SelphyFilterLutStore.FilterEntry>
        get() = SelphyFilterLutStore.previewFilters(this)

    private val filterThumbBitmaps = mutableMapOf<String, Bitmap>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FullscreenMode.apply(this)
        if (!CanonSelphyLayoutRegistry.isSelphyLayoutId(templateId)) {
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
        filterGrid = findViewById(R.id.filterGrid)
        filterScroll = findViewById(R.id.filterScroll)
        filterStrip = findViewById(R.id.filterStrip)

        SelphyCustomTemplateStore.ensureActiveDesignIsPreviewSelectable(this, templateId)
        activeFilter = guestFilters.firstOrNull()
            ?: SelphyFilterLutStore.FilterEntry(CanonSelphyPhotoFilter.NONE.name, CanonSelphyPhotoFilter.NONE.label)
        loadBackground()
        applyPreviewLeftPaneExtraVerticalMarginPct()
        wireChromeButtons()
        lifecycleScope.launch(Dispatchers.IO) {
            SelphyFilterLutStore.preloadAssigned(this@SelphyFilterPreviewActivity)
        }
        loadPhotosAndComposePreview()
        findViewById<ConstraintLayout>(R.id.filterRightPane).post {
            buildFilterChooser()
        }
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
        recycleLutChooserBitmaps()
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
        filterThumbBitmaps.values.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        filterThumbBitmaps.clear()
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
            isClickable = true
            isFocusable = true
            setOnClickListener { openPhotoPreview() }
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

    private fun setPreviewLoading(loading: Boolean) {
        previewLoadingIndicator.visibility = if (loading) View.VISIBLE else View.GONE
        if (::sampleImageView.isInitialized) {
            sampleImageView.alpha = if (loading) 0.35f else 1f
        }
    }

    private fun populateFilterLayoutTiles() {
        val fallback = fallbackCropped ?: return
        val sources = decodedPhotos ?: return
        prepareAndShowLayoutPreview(activeFilter)
        buildFilterThumbnails(fallback, sources)
    }

    private fun buildFilterChooser() {
        if (OperatorSettings.isFilterPickerScrollable(this)) {
            buildFilterScroll()
        } else {
            buildFilterGrid()
        }
    }

    private fun bindFilterOption(item: View, filter: SelphyFilterLutStore.FilterEntry) {
        item.tag = filter.id
        item.isClickable = true
        item.isFocusable = true
        item.foreground = null
        item.setOnClickListener { selectFilter(filter) }
        item.setOnLongClickListener {
            showLutChooser(filter)
            true
        }
    }

    private fun buildFilterScroll() {
        filterGrid.removeAllViews()
        filterGrid.visibility = View.GONE
        filterScroll.visibility = View.VISIBLE
        filterStrip.removeAllViews()
        val filters = guestFilters
        if (filters.isEmpty()) return
        val gridContainer = findViewById<FrameLayout>(R.id.filterGridContainer)
        val runBuild = Runnable {
            if (isFinishing) return@Runnable
            val inflater = LayoutInflater.from(this)
            val count = filters.size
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
            filterStrip.layoutDirection = View.LAYOUT_DIRECTION_LTR
            filterStrip.setPadding(padPx, padPx, padPx, padPx)
            filterStrip.gravity = Gravity.CENTER_VERTICAL or
                if (canScroll) Gravity.START else Gravity.CENTER_HORIZONTAL
            filters.forEachIndexed { index, filter ->
                val item = inflater.inflate(R.layout.item_selphy_template_option, filterStrip, false)
                bindFilterOption(item, filter)
                val lp = LinearLayout.LayoutParams(cellWidth, cellHeight).apply {
                    if (index > 0) marginStart = gapPx
                }
                filterStrip.addView(item, lp)
            }
            refreshFilterSelection()
            updateFilterThumbnailsIfReady()
        }
        if (gridContainer.width <= 0 || gridContainer.height <= 0) {
            gridContainer.post(runBuild)
        } else {
            runBuild.run()
        }
    }

    private fun buildFilterGrid() {
        filterScroll.visibility = View.GONE
        filterGrid.visibility = View.VISIBLE
        filterGrid.removeAllViews()
        val filters = guestFilters
        if (filters.isEmpty()) return
        val rightPane = findViewById<ConstraintLayout>(R.id.filterRightPane)
        val gridContainer = findViewById<FrameLayout>(R.id.filterGridContainer)
        val nextButton = findViewById<Button>(R.id.filterNextButton)
        val runBuild = Runnable {
            if (isFinishing) return@Runnable
            val inflater = LayoutInflater.from(this)
            val count = filters.size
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

            val (columnCount, rowCount) = gridShapeForFilterCount(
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
            filterGrid.layoutParams = FrameLayout.LayoutParams(blockWidth, blockHeight).apply {
                gravity = Gravity.CENTER
            }
            filterGrid.layoutDirection = View.LAYOUT_DIRECTION_LTR
            filterGrid.gravity = Gravity.START or Gravity.TOP
            filterGrid.setPadding(gapPx, gapPx, gapPx, gapPx)

            for (row in 0 until rowCount) {
                val rowStart = row * columnCount
                if (rowStart >= count) break
                val rowEnd = minOf(rowStart + columnCount, count)
                val itemsInRow = rowEnd - rowStart
                val isPartialRow = itemsInRow < columnCount

                val rowLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    gravity = if (isPartialRow) Gravity.END else Gravity.START
                }
                for (index in rowStart until rowEnd) {
                    val filter = filters[index]
                    val item = inflater.inflate(
                        R.layout.item_selphy_template_option,
                        rowLayout,
                        false,
                    )
                    bindFilterOption(item, filter)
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
                filterGrid.addView(rowLayout, rowLp)
            }
            refreshFilterSelection()
            updateFilterThumbnailsIfReady()
        }
        if (gridContainer.height <= 0) {
            rightPane.post(runBuild)
        } else {
            runBuild.run()
        }
    }

    private fun gridShapeForFilterCount(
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

    private fun selectFilter(filter: SelphyFilterLutStore.FilterEntry) {
        if (guestFilters.none { it.id == filter.id }) return
        activeFilter = filter
        refreshFilterSelection()
        prepareAndShowLayoutPreview(filter)
    }

    private fun refreshFilterSelection() {
        val selected = ContextCompat.getDrawable(this, R.drawable.bg_selphy_filter_layout_selected)
        forEachFilterOptionView { item ->
            item.background = if (item.tag == activeFilter.id) selected else null
        }
    }

    private fun templatePageAspectWidthOverHeight(): Float {
        val (pw, ph) = CanonSelphyTemplateCompositor.pageDimensionsPx(templateId, 72)
        return pw.toFloat() / ph.toFloat().coerceAtLeast(1f)
    }

    private fun prepareAndShowLayoutPreview(filter: SelphyFilterLutStore.FilterEntry) {
        val designId = activeDesignId() ?: return
        val fallback = fallbackCropped ?: return
        val sources = decodedPhotos ?: return
        setPreviewLoading(true)
        val gen = ++previewComposeGeneration
        lifecycleScope.launch(Dispatchers.Default) {
            try {
                val composed = composeLayoutPreviewForDesign(
                    sources,
                    fallback,
                    designId,
                    PREVIEW_DPI,
                    filter,
                )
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

    private fun buildFilterThumbnails(fallback: Bitmap, sources: List<Bitmap?>) {
        val designId = activeDesignId() ?: return
        lifecycleScope.launch(Dispatchers.Default) {
            val thumbSources = sources.map { src -> src?.let { scaleIfNeeded(it, THUMB_PHOTO_MAX) } }
            val thumbFallback = scaleIfNeeded(fallback, THUMB_PHOTO_MAX)
            try {
                for (filter in guestFilters) {
                    if (isFinishing) return@launch
                    val composed = composeLayoutPreviewForDesign(
                        thumbSources,
                        thumbFallback,
                        designId,
                        THUMB_DPI,
                        filter,
                    )
                    val bordered = borderPreviewBitmap(composed, strokePx = 2f)
                    if (composed !== bordered) composed.recycle()
                    withContext(Dispatchers.Main) {
                        if (isFinishing) {
                            if (!bordered.isRecycled) bordered.recycle()
                            return@withContext
                        }
                        filterThumbBitmaps.remove(filter.id)?.let { old ->
                            if (!old.isRecycled) old.recycle()
                        }
                        filterThumbBitmaps[filter.id] = bordered
                        applyThumbToViews(filter.id, bordered)
                    }
                }
            } finally {
                thumbSources.forEachIndexed { i, bmp ->
                    if (bmp != null && bmp !== sources.getOrNull(i) && !bmp.isRecycled) bmp.recycle()
                }
                if (thumbFallback !== fallback && !thumbFallback.isRecycled) thumbFallback.recycle()
            }
        }
    }

    private fun applyThumbToViews(filterId: String, bmp: Bitmap) {
        forEachFilterOptionView { child ->
            if (child.tag == filterId) {
                child.findViewById<ImageView>(R.id.templateThumb).setImageBitmap(bmp)
            }
        }
    }

    private fun updateFilterThumbnailsIfReady() {
        if (filterThumbBitmaps.isEmpty()) return
        forEachFilterOptionView { child ->
            val name = child.tag as? String ?: return@forEachFilterOptionView
            filterThumbBitmaps[name]?.let { bmp ->
                child.findViewById<ImageView>(R.id.templateThumb).setImageBitmap(bmp)
            }
        }
    }

    private inline fun forEachFilterOptionView(action: (View) -> Unit) {
        if (filterScroll.visibility == View.VISIBLE) {
            for (i in 0 until filterStrip.childCount) {
                action(filterStrip.getChildAt(i))
            }
            return
        }
        for (rowIndex in 0 until filterGrid.childCount) {
            val row = filterGrid.getChildAt(rowIndex) as? LinearLayout ?: continue
            for (itemIndex in 0 until row.childCount) {
                action(row.getChildAt(itemIndex))
            }
        }
    }

    private fun loadPhotosAndComposePreview() {
        setPreviewLoading(true)
        lifecycleScope.launch {
            val paths = intent.getStringArrayListExtra("photoPaths")
            val need = CanonSelphyLayoutRegistry.photoCount(this@SelphyFilterPreviewActivity, templateId)

            val loaded = withContext(Dispatchers.IO) {
                val photos = mutableListOf<Bitmap?>()
                for (i in 0 until need) {
                    val p = paths?.getOrNull(i)
                    photos.add(
                        p?.let {
                            BitmapUtils.decodeBitmapWithExifOrientation(
                                it,
                                mirrorHorizontally = false,
                                globalMirror = false,
                                maxSide = PHOTO_DECODE_MAX,
                            )
                        },
                    )
                }
                photos
            }

            val fallback = withContext(Dispatchers.Default) {
                loaded.firstOrNull { it != null }?.let { cropForSelphyFallback(it) }
            }

            decodedPhotos = loaded
            fallbackCropped = fallback
            if (fallback != null && activeDesignId() != null) {
                populateFilterLayoutTiles()
            } else {
                setPreviewLoading(false)
                Toast.makeText(this@SelphyFilterPreviewActivity, "Could not load photos", Toast.LENGTH_SHORT).show()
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

    private fun applyFilterCopy(source: Bitmap, filter: SelphyFilterLutStore.FilterEntry): Bitmap =
        SelphyFilterLutStore.applyToBitmap(this, filter.id, source)

    private fun composePreviewRaw(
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

    private fun composeLayoutPreviewForDesign(
        sources: List<Bitmap?>,
        fallback: Bitmap,
        designId: String,
        dpi: Int,
        filter: SelphyFilterLutStore.FilterEntry,
    ): Bitmap {
        val mapped = IdentityHashMap<Bitmap, Bitmap>()
        fun filtered(src: Bitmap): Bitmap {
            mapped[src]?.let { return it }
            val out = applyFilterCopy(src, filter)
            mapped[src] = out
            return out
        }
        val filteredFallback = filtered(fallback)
        val filteredSources = sources.map { src -> src?.let(::filtered) }
        return try {
            composePreviewRaw(filteredSources, filteredFallback, designId, dpi)
        } finally {
            mapped.forEach { (src, out) ->
                if (out !== src && !out.isRecycled) out.recycle()
            }
        }
    }

    private fun cropCenterToAspect(src: Bitmap, targetAspect: Float): Bitmap =
        BitmapUtils.cropCenterToAspect(src, targetAspect)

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

    private fun openPhotoPreview() {
        val preview = Intent(this, PhotoPreviewActivity::class.java)
        intent.extras?.let { preview.putExtras(it) }
        preview.putExtra(EXTRA_FROM_SELPHY_FILTER, true)
        preview.putExtra("selphy_photo_filter", activeFilter.id)
        startActivity(preview)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_FILTER_LUT && resultCode == RESULT_OK && data?.data != null) {
            val filter = pendingLutFilter
            pendingLutFilter = null
            if (filter != null) {
                val ok = SelphyFilterLutStore.saveFromUri(this, filter.id, data.data!!)
                Toast.makeText(
                    this,
                    if (ok) getString(R.string.selphy_filter_lut_saved, filter.name)
                    else getString(R.string.selphy_filter_lut_failed),
                    Toast.LENGTH_SHORT,
                ).show()
                if (ok) {
                    populateFilterLayoutTiles()
                    showLutChooser(filter)
                }
            }
            return
        }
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
        val options = mutableListOf(
            "Default Image",
            "Choose from Gallery",
        )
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

    private data class LutChoice(
        val title: String,
        val bundled: SelphyFilterLutStore.BundledLut? = null,
        val uploaded: SelphyFilterLutStore.UploadedLut? = null,
        val fromFiles: Boolean = false,
        val header: Boolean = false,
    )

    private fun isSharedPhotoBitmap(bmp: Bitmap): Boolean {
        if (bmp === fallbackCropped) return true
        decodedPhotos?.forEach { if (it === bmp) return true }
        return false
    }

    private fun recycleLutChooserBitmaps() {
        lutChooserPhotos?.forEach { bmp ->
            if (bmp != null && !isSharedPhotoBitmap(bmp) && !bmp.isRecycled) bmp.recycle()
        }
        lutChooserPhotos = null
        lutChooserFallback?.let { fb ->
            if (!isSharedPhotoBitmap(fb) && !fb.isRecycled) fb.recycle()
        }
        lutChooserFallback = null
    }

    private fun scaleIfNeeded(src: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= maxEdge) return src
        val scale = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src,
            (src.width * scale).toInt().coerceAtLeast(1),
            (src.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun prepareLutChooserBitmaps() {
        recycleLutChooserBitmaps()
        lutChooserPhotos = decodedPhotos?.map { src -> src?.let { scaleIfNeeded(it, LUT_CHOOSER_PHOTO_MAX) } }
        lutChooserFallback = fallbackCropped?.let { scaleIfNeeded(it, LUT_CHOOSER_PHOTO_MAX) }
    }

    private fun composeChooserSheet(transform: (Bitmap) -> Bitmap): Bitmap? {
        val designId = activeDesignId() ?: return null
        val fallback = lutChooserFallback ?: fallbackCropped ?: return null
        val sources = lutChooserPhotos ?: decodedPhotos ?: return null
        val filteredFallback = transform(fallback)
        val recycleFallback = filteredFallback !== fallback
        val filteredSources = sources.map { src -> src?.let { transform(it) } }
        val recycleSources = filteredSources.mapIndexed { index, filtered ->
            filtered != null && filtered !== sources[index]
        }
        return try {
            val raw = composePreviewRaw(filteredSources, filteredFallback, designId, LUT_CHOOSER_DPI)
            val bordered = borderPreviewBitmap(raw)
            if (raw !== bordered) raw.recycle()
            bordered
        } finally {
            if (recycleFallback) filteredFallback.recycle()
            filteredSources.forEachIndexed { index, filtered ->
                if (recycleSources[index]) filtered?.recycle()
            }
        }
    }

    private fun showLutChooser(filter: SelphyFilterLutStore.FilterEntry) {
        val view = layoutInflater.inflate(R.layout.dialog_lut_chooser, null)
        val preview = view.findViewById<ImageView>(R.id.lutChooserPreview)
        val loading = view.findViewById<ProgressBar>(R.id.lutChooserLoading)
        val label = view.findViewById<TextView>(R.id.lutChooserLabel)
        val list = view.findViewById<ListView>(R.id.lutChooserList)

        val items = mutableListOf(
            LutChoice(getString(R.string.selphy_filter_lut_use_default)),
        )
        SelphyFilterLutStore.bundledLuts(this).forEach { bundled ->
            items.add(LutChoice(bundled.label, bundled = bundled))
        }
        items.add(LutChoice(getString(R.string.selphy_filter_lut_from_files), fromFiles = true))
        items.add(LutChoice(getString(R.string.selphy_filter_lut_uploaded_section), header = true))
        SelphyFilterLutStore.uploadedLuts(this).forEach { uploaded ->
            items.add(LutChoice(uploaded.label, uploaded = uploaded))
        }

        val current = SelphyFilterLutStore.displayName(this, filter.id)
        var selected = if (!SelphyFilterLutStore.hasLut(this, filter.id)) {
            0
        } else {
            items.indexOfFirst { choice ->
                when {
                    choice.bundled != null ->
                        choice.bundled.label.equals(current, true) ||
                            choice.bundled.fileName.equals(current, true)
                    choice.uploaded != null ->
                        choice.uploaded.label.equals(current, true)
                    else -> false
                }
            }.let { if (it >= 0) it else 0 }
        }

        list.adapter = LutChooserAdapter(items)
        list.choiceMode = ListView.CHOICE_MODE_SINGLE
        if (!items[selected].header) list.setItemChecked(selected, true)

        prepareLutChooserBitmaps()

        fun render(index: Int) {
            val choice = items.getOrNull(index) ?: return
            if (choice.fromFiles || choice.header) return
            label.text = choice.title
            val gen = ++lutChooserPreviewGen
            loading.visibility = View.VISIBLE
            lifecycleScope.launch {
                val bmp = withContext(Dispatchers.Default) {
                    composeChooserSheet { src ->
                        when {
                            choice.bundled != null -> {
                                val lut = SelphyFilterLutStore.loadBundled(
                                    this@SelphyFilterPreviewActivity,
                                    choice.bundled.assetPath,
                                )
                                lut?.applyTo(src) ?: src
                            }
                            choice.uploaded != null -> {
                                val lut = SelphyFilterLutStore.loadUploaded(
                                    this@SelphyFilterPreviewActivity,
                                    choice.uploaded,
                                )
                                lut?.applyTo(src) ?: src
                            }
                            else -> {
                                val slot = runCatching { CanonSelphyPhotoFilter.valueOf(filter.id) }.getOrNull()
                                slot?.apply(src, null) ?: src
                            }
                        }
                    }
                }
                if (gen != lutChooserPreviewGen || isFinishing) {
                    if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    return@launch
                }
                if (bmp != null) preview.setImageBitmap(bmp)
                loading.visibility = View.GONE
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.selphy_filter_lut_chooser_title, filter.name))
            .setView(view)
            .setPositiveButton(R.string.selphy_filter_lut_use) { _, _ ->
                val choice = items.getOrNull(selected) ?: return@setPositiveButton
                when {
                    choice.header -> return@setPositiveButton
                    choice.fromFiles -> openLutPicker(filter)
                    choice.bundled != null -> {
                        val ok = SelphyFilterLutStore.applyBundled(this, filter.id, choice.bundled)
                        Toast.makeText(
                            this,
                            if (ok) getString(R.string.selphy_filter_lut_saved, filter.name)
                            else getString(R.string.selphy_filter_lut_failed),
                            Toast.LENGTH_SHORT,
                        ).show()
                        if (ok) populateFilterLayoutTiles()
                    }
                    choice.uploaded != null -> {
                        val ok = SelphyFilterLutStore.applyUploaded(this, filter.id, choice.uploaded)
                        Toast.makeText(
                            this,
                            if (ok) getString(R.string.selphy_filter_lut_saved, filter.name)
                            else getString(R.string.selphy_filter_lut_failed),
                            Toast.LENGTH_SHORT,
                        ).show()
                        if (ok) populateFilterLayoutTiles()
                    }
                    else -> {
                        SelphyFilterLutStore.clear(this, filter.id)
                        Toast.makeText(
                            this,
                            getString(R.string.selphy_filter_lut_removed, filter.name),
                            Toast.LENGTH_SHORT,
                        ).show()
                        populateFilterLayoutTiles()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        list.setOnItemClickListener { _, _, position, _ ->
            val choice = items[position]
            if (choice.header) return@setOnItemClickListener
            if (choice.fromFiles) {
                dialog.dismiss()
                openLutPicker(filter)
                return@setOnItemClickListener
            }
            selected = position
            list.setItemChecked(position, true)
            render(position)
        }

        render(selected)
        dialog.show()
    }

    private inner class LutChooserAdapter(
        private val items: List<LutChoice>,
    ) : ArrayAdapter<LutChoice>(this@SelphyFilterPreviewActivity, 0, items) {
        override fun isEnabled(position: Int): Boolean = !items[position].header
        override fun areAllItemsEnabled(): Boolean = false
        override fun getItemViewType(position: Int): Int = if (items[position].header) 1 else 0
        override fun getViewTypeCount(): Int = 2

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = items[position]
            if (item.header) {
                val view = (convertView as? TextView) ?: TextView(context).apply {
                    setPadding(
                        (16 * resources.displayMetrics.density).toInt(),
                        (12 * resources.displayMetrics.density).toInt(),
                        (16 * resources.displayMetrics.density).toInt(),
                        (8 * resources.displayMetrics.density).toInt(),
                    )
                    textSize = 14f
                    setTextColor(Color.parseColor("#666666"))
                    setBackgroundColor(Color.parseColor("#F0F0F0"))
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }
                view.text = item.title
                return view
            }
            val view = (convertView as? CheckedTextView)
                ?: layoutInflater.inflate(
                    android.R.layout.simple_list_item_single_choice,
                    parent,
                    false,
                ) as CheckedTextView
            view.text = item.title
            return view
        }
    }

    private fun openLutPicker(filter: SelphyFilterLutStore.FilterEntry) {
        pendingLutFilter = filter
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(
            Intent.createChooser(intent, getString(R.string.selphy_filter_lut_pick)),
            REQUEST_PICK_FILTER_LUT,
        )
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

        private const val MAX_PREVIEW_GRID = SelphyFilterLutStore.MAX_GUEST_FILTER_COUNT
        private const val PREVIEW_DPI = 110
        private const val THUMB_DPI = 48
        private const val PHOTO_DECODE_MAX = 960
        private const val THUMB_PHOTO_MAX = 280
        private const val LUT_CHOOSER_DPI = 72
        private const val LUT_CHOOSER_PHOTO_MAX = 320
        private const val BG_PREFS_NAME = "BackgroundPrefs"
        private const val PREF_FILTER_BG = "filter_bg_path"
        private const val REQUEST_PICK_FILTER_BG = 1007
        private const val REQUEST_PICK_FILTER_LUT = 1008
    }
}
