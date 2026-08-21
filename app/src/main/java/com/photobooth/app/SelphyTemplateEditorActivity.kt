package com.photobooth.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.EditText
import android.widget.GridLayout
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Client overlay editor per **layout A–L**: photo slot guides, draggable + corner-resizable image layers.
 * Activity stays **landscape**; portrait layouts use a **4×6-shaped** page preview matching portrait print.
 */
class SelphyTemplateEditorActivity : AppCompatActivity() {

    private lateinit var pageCanvas: FrameLayout
    private lateinit var previewEnabledSwitch: SwitchCompat
    private lateinit var layoutSpinner: Spinner
    private lateinit var designSpinner: Spinner
    private lateinit var undoButton: Button
    private lateinit var redoButton: Button

    private var editingLayoutId: Int = 1
    private var editingDesignId: String = ""
    private var editingBackgroundColorArgb: Int = SelphyCustomTemplateStore.DEFAULT_PAGE_BACKGROUND_COLOR
    private var suppressSpinnerSelection: Boolean = false
    private var suppressDesignSpinnerSelection: Boolean = false
    /** Cancels stale canvas loads after rapid design/layout changes. */
    private var designLoadGeneration: Int = 0
    /** Cancels stale layout-ratio reloads waiting on canvas measure. */
    private var canvasLayoutReloadToken: Int = 0
    private val layerBitmapCache = android.util.LruCache<String, Bitmap>(24)

    private var selectedWrapper: FrameLayout? = null
    private val layerFileById = mutableMapOf<String, String>()
    /** When true, layer is drawn under blue slot guides in the editor (print order unchanged). */
    private val layerBehindSlots = mutableMapOf<String, Boolean>()

    private data class EditorSnapshot(
        val layers: List<SelphyCustomTemplateStore.Layer>
    )

    private val undoStack = ArrayDeque<EditorSnapshot>()
    private val redoStack = ArrayDeque<EditorSnapshot>()
    private var undoRedoSuppress = false
    /** While true, [saveCurrentUiToStore] must not run (canvas may be cleared mid-load). */
    private var isLoadingDocument = false
    private lateinit var alignmentGuideOverlay: SelphyEditorGuideOverlayView

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                pageCanvas.post { addImageFromUri(uri) }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FullscreenMode.apply(this)
        editingLayoutId =
            CanonSelphyLayoutRegistry.coerceToChooserLayoutId(
                intent.getIntExtra(EXTRA_LAYOUT_ID, CanonSelphyLayoutRegistry.chooserVisibleLayoutIds.first()),
            )

        setContentView(R.layout.activity_selphy_template_editor)
        ChromeNavButtons.applyLargeSize(this)
        pageCanvas = findViewById(R.id.pageCanvas)
        alignmentGuideOverlay = SelphyEditorGuideOverlayView(this)
        pageCanvas.overlay.add(alignmentGuideOverlay)
        pageCanvas.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncAlignmentGuideOverlayBounds()
        }
        previewEnabledSwitch = findViewById(R.id.previewEnabledSwitch)
        layoutSpinner = findViewById(R.id.layoutSpinner)
        designSpinner = findViewById(R.id.designSpinner)

        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<Button>(R.id.saveButton).setOnClickListener {
            saveCurrentUiToStore()
            toast(R.string.selphy_editor_saved)
        }

        val chooser = CanonSelphyLayoutRegistry.chooserEntriesByDisplayNumber
        val labels = chooser.map { e ->
            getString(
                R.string.selphy_editor_layout_spinner_item,
                CanonSelphyLayoutRegistry.editorChooserDisplayNumber(e.id).toString(),
            )
        }
        val adapter = ArrayAdapter(
            this,
            R.layout.item_selphy_editor_spinner,
            labels
        )
        adapter.setDropDownViewResource(R.layout.item_selphy_editor_spinner_dropdown)
        layoutSpinner.adapter = adapter
        layoutSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerSelection) return
                val newId = chooser.getOrNull(position)?.id ?: return
                if (newId == editingLayoutId) return
                saveCurrentUiToStore()
                editingLayoutId = newId
                syncEditingDesignForLayout()
                refreshDesignSpinner()
                updatePageAspectRatio()
                scheduleLoadDocumentAfterCanvasLayout()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        designSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressDesignSpinnerSelection) return
                val book = SelphyCustomTemplateStore.loadDesignBook(this@SelphyTemplateEditorActivity, editingLayoutId)
                    ?: return
                val design = book.designs.getOrNull(position) ?: return
                if (design.id == editingDesignId) return
                switchToDesign(design)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        wirePreviewEnabledSwitch()

        findViewById<Button>(R.id.newDesignButton).setOnClickListener { createNewDesign() }
        findViewById<Button>(R.id.copyDesignButton).setOnClickListener { copyCurrentDesign() }
        findViewById<Button>(R.id.renameDesignButton).setOnClickListener { renameCurrentDesign() }
        findViewById<Button>(R.id.deleteDesignButton).setOnClickListener { deleteCurrentDesign() }

        undoButton = findViewById(R.id.undoButton)
        redoButton = findViewById(R.id.redoButton)
        undoButton.setOnClickListener { performUndo() }
        redoButton.setOnClickListener { performRedo() }

        findViewById<Button>(R.id.addImageButton).setOnClickListener {
            launchOverlayImagePicker()
        }
        findViewById<Button>(R.id.backgroundColorButton).setOnClickListener {
            showBackgroundColorDialog()
        }
        findViewById<Button>(R.id.duplicateLayerButton).setOnClickListener { duplicateSelectedLayer() }
        findViewById<Button>(R.id.deleteLayerButton).setOnClickListener { deleteSelectedLayer() }
        findViewById<Button>(R.id.bringFrontButton).setOnClickListener { bringSelectedToFront() }
        findViewById<Button>(R.id.bringBackButton).setOnClickListener { bringSelectedToBack() }
        findViewById<Button>(R.id.clearAllButton).setOnClickListener { clearAllLayers() }

        suppressSpinnerSelection = true
        val selIdx = chooser.indexOfFirst { it.id == editingLayoutId }.let { if (it >= 0) it else 0 }
        layoutSpinner.setSelection(selIdx)
        suppressSpinnerSelection = false

        syncEditingDesignForLayout()
        refreshDesignSpinner()
        updatePageAspectRatio()
        previewEnabledSwitch.isChecked = currentEditingDesign()?.showInPreview == true
        scheduleLoadDocumentAfterCanvasLayout()

        // Tap empty canvas / slot guides (not on an image layer) clears selection
        pageCanvas.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN &&
                !touchHitsEditableLayer(pageCanvas, event.x, event.y)
            ) {
                clearSelection()
                clearAlignmentGuides()
            }
            false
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



    /** True if (x,y) in [canvas] coords hits a draggable image layer (not slot outline dummies). */
    private fun touchHitsEditableLayer(canvas: FrameLayout, x: Float, y: Float): Boolean {
        for (i in canvas.childCount - 1 downTo 0) {
            val c = canvas.getChildAt(i) as? FrameLayout ?: continue
            if (c.tag == SLOT_DUMMY_TAG) continue
            val id = c.tag as? String ?: continue
            if (!layerFileById.containsKey(id)) continue
            val lp = c.layoutParams as FrameLayout.LayoutParams
            val l = lp.leftMargin.toFloat()
            val t = lp.topMargin.toFloat()
            val r = l + c.width
            val b = t + c.height
            if (x >= l && x < r && y >= t && y < b) return true
        }
        return false
    }

    override fun onPause() {
        super.onPause()
        saveCurrentUiToStore()
    }

    private fun updatePageAspectRatio() {
        val lp = pageCanvas.layoutParams as ConstraintLayout.LayoutParams
        lp.dimensionRatio =
            if (CanonSelphyLayoutRegistry.portraitEditorCanvas(editingLayoutId)) "W,4:6" else "W,6:4"
        pageCanvas.layoutParams = lp
        pageCanvas.requestLayout()
    }

    private fun syncEditingDesignForLayout() {
        editingDesignId =
            SelphyCustomTemplateStore.loadDesignBook(this, editingLayoutId)?.activeDesignId.orEmpty()
    }

    private fun currentEditingDesign(): SelphyCustomTemplateStore.Design? =
        SelphyCustomTemplateStore.designById(this, editingLayoutId, editingDesignId)

    private fun designLayerFile(fileName: String) =
        SelphyCustomTemplateStore.resolveFileForDesign(this, editingLayoutId, editingDesignId, fileName)

    private fun refreshDesignSpinner() {
        val book = SelphyCustomTemplateStore.loadDesignBook(this, editingLayoutId) ?: return
        val names = book.designs.map { it.name }
        val adapter = ArrayAdapter(this, R.layout.item_selphy_editor_spinner, names)
        adapter.setDropDownViewResource(R.layout.item_selphy_editor_spinner_dropdown)
        suppressDesignSpinnerSelection = true
        designSpinner.adapter = adapter
        val idx = book.designs.indexOfFirst { it.id == editingDesignId }.coerceAtLeast(0)
        designSpinner.setSelection(idx)
        suppressDesignSpinnerSelection = false
    }

    private fun createNewDesign() {
        saveCurrentUiToStore()
        val design = SelphyCustomTemplateStore.createDesign(this, editingLayoutId, "")
        editingDesignId = design.id
        refreshDesignSpinner()
        scheduleLoadDocumentAfterCanvasLayout()
    }

    private fun copyCurrentDesign() {
        saveCurrentUiToStore()
        val copy = SelphyCustomTemplateStore.duplicateDesign(this, editingLayoutId, editingDesignId) ?: return
        editingDesignId = copy.id
        refreshDesignSpinner()
        scheduleLoadDocumentAfterCanvasLayout()
    }

    private fun renameCurrentDesign() {
        val design = currentEditingDesign() ?: return
        val input = EditText(this).apply {
            setText(design.name)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.selphy_editor_rename_design_title)
            .setView(input)
            .setPositiveButton(R.string.selphy_editor_save) { _, _ ->
                if (SelphyCustomTemplateStore.renameDesign(
                        this,
                        editingLayoutId,
                        editingDesignId,
                        input.text.toString(),
                    )
                ) {
                    refreshDesignSpinner()
                    toast(R.string.selphy_editor_design_renamed)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteCurrentDesign() {
        saveCurrentUiToStore()
        if (!SelphyCustomTemplateStore.deleteDesign(this, editingLayoutId, editingDesignId)) {
            toast(R.string.selphy_editor_cannot_delete_last_design)
            return
        }
        syncEditingDesignForLayout()
        refreshDesignSpinner()
        scheduleLoadDocumentAfterCanvasLayout()
        toast(R.string.selphy_editor_design_deleted)
    }

    private fun persistCurrentDesign(
        showInPreview: Boolean,
        layers: List<SelphyCustomTemplateStore.Layer>,
    ) {
        val design = currentEditingDesign() ?: return
        SelphyCustomTemplateStore.saveDesign(
            this,
            editingLayoutId,
            design.copy(
                showInPreview = showInPreview,
                layers = layers,
                backgroundColorArgb = editingBackgroundColorArgb,
            ),
        )
    }

    private fun switchToDesign(design: SelphyCustomTemplateStore.Design) {
        val outgoing = currentEditingDesign() ?: return
        val layers = collectLayersFromCanvas()
        if (layers.isEmpty() && outgoing.layers.isNotEmpty()) {
            SelphyCustomTemplateStore.saveDesignAndSwitchActive(
                this,
                editingLayoutId,
                outgoing.copy(
                    showInPreview = previewEnabledSwitch.isChecked,
                    layers = outgoing.layers,
                    backgroundColorArgb = editingBackgroundColorArgb,
                ),
                design.id,
            )
        } else {
            SelphyCustomTemplateStore.saveDesignAndSwitchActive(
                this,
                editingLayoutId,
                outgoing.copy(
                    showInPreview = previewEnabledSwitch.isChecked,
                    layers = layers,
                    backgroundColorArgb = editingBackgroundColorArgb,
                ),
                design.id,
            )
        }
        editingDesignId = design.id
        previewEnabledSwitch.setOnCheckedChangeListener(null)
        previewEnabledSwitch.isChecked = design.showInPreview == true
        wirePreviewEnabledSwitch()
        resetUndoRedoStacks()
        loadDesignIntoCanvasAsync()
    }

    /** After [updatePageAspectRatio], sizes are wrong until the next measure — avoid mapping norms with stale pw/ph. */
    private fun scheduleLoadDocumentAfterCanvasLayout() {
        val token = ++canvasLayoutReloadToken
        val runLoad: () -> Unit = {
            if (token == canvasLayoutReloadToken) {
                loadDesignIntoCanvasAsync()
                resetUndoRedoStacks()
            }
        }
        val observer = pageCanvas.viewTreeObserver
        if (!observer.isAlive) {
            pageCanvas.post { runLoad() }
            return
        }
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val o = pageCanvas.viewTreeObserver
                if (o.isAlive) o.removeOnPreDrawListener(this)
                runLoad()
                return true
            }
        })
    }

    private fun slotGuideNormRects(): List<RectF> =
        if (editingLayoutId in 1..4 && CanonSelphyLayoutRegistry.portraitEditorCanvas(editingLayoutId)) {
            CanonSelphyGeometry.normalizedRectsPortraitDualStripPreview(editingLayoutId)
        } else {
            CanonSelphyGeometry.normalizedRectsPrintOrder(editingLayoutId)
        }

    private fun addPhotoSlotOutlines() {
        val rects = slotGuideNormRects()
        val pw = pageCanvas.width
        val ph = pageCanvas.height
        if (pw <= 0 || ph <= 0) return
        for (r in rects) {
            val v = View(this)
            v.tag = SLOT_DUMMY_TAG
            v.isClickable = false
            v.isFocusable = false
            val wPx = ((r.right - r.left) * pw).toInt().coerceAtLeast(2)
            val hPx = ((r.bottom - r.top) * ph).toInt().coerceAtLeast(2)
            val lp = FrameLayout.LayoutParams(wPx, hPx).apply {
                leftMargin = (r.left * pw).toInt().coerceAtLeast(0)
                topMargin = (r.top * ph).toInt().coerceAtLeast(0)
            }
            v.setBackgroundResource(R.drawable.bg_selphy_slot_dummy)
            pageCanvas.addView(v, lp)
        }
    }

    private data class LoadedLayer(
        val layer: SelphyCustomTemplateStore.Layer,
        val bitmap: Bitmap,
        val rect: PixelRect,
    )

    private fun loadDesignIntoCanvasAsync() {
        val pw = pageCanvas.width
        val ph = pageCanvas.height
        if (pw <= 0 || ph <= 0) {
            pageCanvas.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    pageCanvas.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    loadDesignIntoCanvasAsync()
                }
            })
            return
        }

        val gen = ++designLoadGeneration
        val layoutId = editingLayoutId
        val designId = editingDesignId
        isLoadingDocument = true
        pageCanvas.removeAllViews()
        layerFileById.clear()
        layerBehindSlots.clear()
        clearSelection()

        lifecycleScope.launch {
            val design = withContext(Dispatchers.IO) {
                SelphyCustomTemplateStore.designById(this@SelphyTemplateEditorActivity, layoutId, designId)
            }
            if (gen != designLoadGeneration) {
                isLoadingDocument = false
                return@launch
            }
            if (design == null) {
                isLoadingDocument = false
                return@launch
            }

            suspend fun loadLayerList(
                layers: List<SelphyCustomTemplateStore.Layer>,
            ): List<LoadedLayer> = withContext(Dispatchers.IO) {
                val maxPx = max(pw, ph) * 2
                layers.mapNotNull { layer ->
                    val file = SelphyCustomTemplateStore.resolveFileForDesign(
                        this@SelphyTemplateEditorActivity,
                        layoutId,
                        designId,
                        layer.fileName,
                    )
                    if (!file.exists()) return@mapNotNull null
                    val bmp = decodeLayerBitmapForCanvasCached(file, maxPx) ?: return@mapNotNull null
                    val q = printToEditorNorm(layer.normLeft, layer.normTop, layer.normWidth, layer.normHeight)
                    LoadedLayer(
                        layer = layer,
                        bitmap = bmp,
                        rect = PixelRect(
                            w = max(1, (q.nw * pw).toInt()),
                            h = max(1, (q.nh * ph).toInt()),
                            lm = (q.nl * pw).toInt(),
                            tm = (q.nt * ph).toInt(),
                        ),
                    )
                }
            }

            val behindL = design.layers.filter { it.behindPhotoSlots }.sortedBy { it.zOrder }
            val frontL = design.layers.filter { !it.behindPhotoSlots }.sortedBy { it.zOrder }
            val behindLoaded = loadLayerList(behindL)
            val frontLoaded = loadLayerList(frontL)
            if (gen != designLoadGeneration) {
                isLoadingDocument = false
                return@launch
            }

            withContext(Dispatchers.Main) {
                if (gen != designLoadGeneration || isFinishing) {
                    isLoadingDocument = false
                    return@withContext
                }
                previewEnabledSwitch.setOnCheckedChangeListener(null)
                previewEnabledSwitch.isChecked = design.showInPreview == true
                wirePreviewEnabledSwitch()
                applyPageBackgroundColor(design.backgroundColorArgb)
                mountLoadedLayersOnCanvas(behindLoaded, frontLoaded)
                isLoadingDocument = false
                clearAlignmentGuides()
                syncAlignmentGuideOverlayBounds()
            }
        }
    }

    /** Stack: behind overlays → slot guides → front overlays (matches print compositor). */
    private fun mountLoadedLayersOnCanvas(
        behindLoaded: List<LoadedLayer>,
        frontLoaded: List<LoadedLayer>,
    ) {
        for (load in behindLoaded) {
            layerBehindSlots[load.layer.id] = true
            addLayerView(
                load.layer.id,
                load.layer.fileName,
                load.bitmap,
                load.rect.w,
                load.rect.h,
                load.rect.lm,
                load.rect.tm,
                selectAfter = false,
                behindSlots = true,
            )
        }
        addPhotoSlotOutlines()
        for (load in frontLoaded) {
            layerBehindSlots[load.layer.id] = false
            addLayerView(
                load.layer.id,
                load.layer.fileName,
                load.bitmap,
                load.rect.w,
                load.rect.h,
                load.rect.lm,
                load.rect.tm,
                selectAfter = false,
                behindSlots = false,
            )
        }
        rebuildCanvasStack()
    }

    private fun loadDocumentIntoCanvas() {
        loadDesignIntoCanvasAsync()
    }

    /** Stored layer uses print norm; remapped only when print is landscape and editor is portrait. */
    private fun editorPixelRectFromStoredLayer(
        layer: SelphyCustomTemplateStore.Layer,
        pw: Int,
        ph: Int
    ): PixelRect {
        val q = printToEditorNorm(layer.normLeft, layer.normTop, layer.normWidth, layer.normHeight)
        return PixelRect(
            w = max(1, (q.nw * pw).toInt()),
            h = max(1, (q.nh * ph).toInt()),
            lm = (q.nl * pw).toInt(),
            tm = (q.nt * ph).toInt()
        )
    }

    private data class PixelRect(val w: Int, val h: Int, val lm: Int, val tm: Int)

    /**
     * Persists the current canvas. Pass [allowEmptyLayers] when the user intentionally removed all layers.
     * Never overwrites stored layers with an empty list during load/transient layout states.
     */
    private fun saveCurrentUiToStore(allowEmptyLayers: Boolean = false) {
        if (isLoadingDocument) return
        val pw = pageCanvas.width
        val ph = pageCanvas.height
        if (pw <= 0 || ph <= 0) return

        val layers = collectLayersFromCanvas()
        if (layers.isEmpty() && !allowEmptyLayers) {
            val existing = currentEditingDesign()?.layers
            if (!existing.isNullOrEmpty()) {
                persistCurrentDesign(previewEnabledSwitch.isChecked, existing)
                return
            }
        }
        persistCurrentDesign(previewEnabledSwitch.isChecked, layers)
    }

    private fun collectLayersFromCanvas(): List<SelphyCustomTemplateStore.Layer> {
        val pw = pageCanvas.width
        val ph = pageCanvas.height
        if (pw <= 0 || ph <= 0) return emptyList()
        val out = mutableListOf<SelphyCustomTemplateStore.Layer>()
        var z = 0
        for (i in 0 until pageCanvas.childCount) {
            val child = pageCanvas.getChildAt(i) as? FrameLayout ?: continue
            if (child.tag == SLOT_DUMMY_TAG) continue
            val id = child.tag as? String ?: continue
            val fileName = layerFileById[id] ?: continue
            val lp = child.layoutParams as FrameLayout.LayoutParams
            val ew = (lp.width.toFloat() / pw).coerceIn(0.01f, 1f)
            val eh = (lp.height.toFloat() / ph).coerceIn(0.01f, 1f)
            val eu = (lp.leftMargin.toFloat() / pw).coerceIn(0f, 1f)
            val ev = (lp.topMargin.toFloat() / ph).coerceIn(0f, 1f)
            val behind = layerBehindSlots[id] == true
            val stored = editorToPrintNorm(eu, ev, ew, eh)
            val nl = stored.nl
            val nt = stored.nt
            val nw = stored.nw
            val nh = stored.nh
            out.add(
                SelphyCustomTemplateStore.Layer(
                    id = id,
                    fileName = fileName,
                    zOrder = z++,
                    normLeft = nl,
                    normTop = nt,
                    normWidth = nw,
                    normHeight = nh,
                    behindPhotoSlots = behind
                )
            )
        }
        return out
    }

    private data class NormQuad(val nl: Float, val nt: Float, val nw: Float, val nh: Float)

    private fun usesOverlayPrintRemap(): Boolean =
        SelphyEditorOverlayNorm.needsLandscapePrintEditorRemap(editingLayoutId)

    private fun printToEditorNorm(nl: Float, nt: Float, nw: Float, nh: Float): NormQuad {
        if (!usesOverlayPrintRemap()) return NormQuad(nl, nt, nw, nh)
        val q = SelphyEditorOverlayNorm.dualStripPrintNormToEditorPortrait(nl, nt, nw, nh)
        return NormQuad(q.a, q.b, q.c, q.d)
    }

    private fun editorToPrintNorm(eu: Float, ev: Float, ew: Float, eh: Float): NormQuad {
        if (!usesOverlayPrintRemap()) return NormQuad(eu, ev, ew, eh)
        val q = SelphyEditorOverlayNorm.dualStripEditorPortraitToPrintNorm(eu, ev, ew, eh)
        return NormQuad(q.a, q.b, q.c, q.d)
    }

    private fun captureSnapshot(): EditorSnapshot =
        EditorSnapshot(collectLayersFromCanvas())

    private fun pushUndoState() {
        if (undoRedoSuppress) return
        undoStack.addLast(captureSnapshot())
        while (undoStack.size > 50) undoStack.removeFirst()
        redoStack.clear()
        updateUndoRedoButtons()
    }

    private fun resetUndoRedoStacks() {
        undoStack.clear()
        redoStack.clear()
        updateUndoRedoButtons()
    }

    private fun updateUndoRedoButtons() {
        undoButton.isEnabled = undoStack.isNotEmpty()
        redoButton.isEnabled = redoStack.isNotEmpty()
    }

    private fun performUndo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(captureSnapshot())
        restoreSnapshot(undoStack.removeLast())
    }

    private fun performRedo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(captureSnapshot())
        restoreSnapshot(redoStack.removeLast())
    }

    private fun restoreSnapshot(snapshot: EditorSnapshot) {
        undoRedoSuppress = true
        SelphyCustomTemplateStore.saveDesign(
            this,
            editingLayoutId,
            SelphyCustomTemplateStore.Design(
                id = editingDesignId,
                name = currentEditingDesign()?.name ?: "Design",
                enabled = snapshot.layers.isNotEmpty(),
                layers = snapshot.layers,
                showInPreview = currentEditingDesign()?.showInPreview == true,
                backgroundColorArgb = editingBackgroundColorArgb,
            ),
        )
        loadDocumentIntoCanvas()
        undoRedoSuppress = false
        updateUndoRedoButtons()
    }

    private fun applyPageBackgroundColor(colorArgb: Int) {
        editingBackgroundColorArgb = colorArgb
        pageCanvas.setBackgroundColor(colorArgb)
    }

    private fun showBackgroundColorDialog() {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val preview = View(this).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * density).toInt(),
            )
            setBackgroundColor(editingBackgroundColorArgb)
        }
        container.addView(preview)

        val hexInput = EditText(this).apply {
            setText(SelphyCustomTemplateStore.backgroundColorHex(editingBackgroundColorArgb))
            hint = getString(R.string.selphy_editor_background_color_hint)
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                android.text.InputType.TYPE_CLASS_TEXT
        }

        var selectedSwatch: View? = null

        fun swatchDrawable(color: Int, selected: Boolean): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 4f * density
                setColor(color)
                val strokeColor = if (selected) Color.parseColor("#00BFFF") else Color.parseColor("#666666")
                val strokeW = if (selected) (3f * density).toInt().coerceAtLeast(2) else (1f * density).toInt().coerceAtLeast(1)
                setStroke(strokeW, strokeColor)
            }

        fun selectPaletteColor(swatch: View, color: Int) {
            preview.setBackgroundColor(color)
            hexInput.setText(SelphyCustomTemplateStore.backgroundColorHex(color))
            (selectedSwatch?.tag as? Int)?.let { prev ->
                selectedSwatch?.background = swatchDrawable(prev, false)
            }
            swatch.background = swatchDrawable(color, true)
            selectedSwatch = swatch
        }

        val swatchSize = (40 * density).toInt()
        val swatchGap = (6 * density).toInt()
        val columns = 6
        val paletteGrid = GridLayout(this).apply {
            columnCount = columns
            setPadding(0, (12 * density).toInt(), 0, 0)
        }
        for (color in TEMPLATE_BACKGROUND_PALETTE) {
            val isInitial = colorsMatchForPalette(color, editingBackgroundColorArgb)
            val swatch = View(this).apply {
                tag = color
                background = swatchDrawable(color, isInitial)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = swatchSize
                    height = swatchSize
                    val half = swatchGap / 2
                    setMargins(half, half, half, half)
                }
                setOnClickListener { selectPaletteColor(this, color) }
            }
            if (isInitial) selectedSwatch = swatch
            paletteGrid.addView(swatch)
        }
        container.addView(paletteGrid)

        hexInput.setPadding(0, (12 * density).toInt(), 0, 0)
        container.addView(hexInput)

        AlertDialog.Builder(this)
            .setTitle(R.string.selphy_editor_background_color_title)
            .setView(container)
            .setPositiveButton(R.string.selphy_editor_save) { _, _ ->
                val parsed = SelphyCustomTemplateStore.parseBackgroundColorHex(hexInput.text.toString())
                applyPageBackgroundColor(parsed)
                saveCurrentUiToStore()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun colorsMatchForPalette(a: Int, b: Int): Boolean =
        (a and 0xFFFFFF) == (b and 0xFFFFFF)

    private fun launchOverlayImagePicker() {
        pickImageLauncher.launch(OVERLAY_IMPORT_MIME_TYPES)
    }

    private fun layerFileExtensionForUri(uri: Uri): String {
        val mime = contentResolver.getType(uri)?.lowercase().orEmpty()
        return when {
            mime.contains("png") -> "png"
            mime.contains("webp") -> "webp"
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            else -> {
                val name = uri.lastPathSegment?.lowercase().orEmpty()
                when {
                    name.endsWith(".png") -> "png"
                    name.endsWith(".webp") -> "webp"
                    name.endsWith(".jpg") || name.endsWith(".jpeg") -> "jpg"
                    else -> "jpg"
                }
            }
        }
    }

    private fun bitmapCacheKey(file: File): String = "${file.absolutePath}:${file.lastModified()}"

    private fun decodeLayerBitmapForCanvasCached(file: File, targetMaxPx: Int): Bitmap? {
        val key = bitmapCacheKey(file)
        layerBitmapCache.get(key)?.let { return it }
        val decoded = decodeLayerBitmapForCanvas(file.absolutePath, targetMaxPx) ?: return null
        layerBitmapCache.put(key, decoded)
        return decoded
    }

    private fun decodeLayerBitmapForCanvas(path: String, targetMaxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > targetMaxPx || bounds.outHeight / sample > targetMaxPx) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(path, options)
    }

    private fun decodeLayerBitmap(path: String): Bitmap? {
        val pw = pageCanvas.width
        val ph = pageCanvas.height
        val maxPx = if (pw > 0 && ph > 0) max(pw, ph) * 2 else 2048
        return decodeLayerBitmapForCanvas(path, maxPx)
    }

    private fun addImageFromUri(uri: Uri) {
        pushUndoState()
        val id = UUID.randomUUID().toString()
        val fileName = SelphyCustomTemplateStore.newLayerFileName(layerFileExtensionForUri(uri))
        val dest = designLayerFile(fileName)
        try {
            contentResolver.openInputStream(uri).use { input ->
                if (input == null) return
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
        } catch (_: Exception) {
            toast(R.string.selphy_editor_import_failed)
            dest.delete()
            return
        }
        val bmp = decodeLayerBitmap(dest.absolutePath) ?: run {
            dest.delete()
            toast(R.string.selphy_editor_import_failed)
            return
        }
        val pw = pageCanvas.width
        val ph = pageCanvas.height
        if (pw <= 0 || ph <= 0) return
        val w0 = (pw * 0.35f).toInt()
        val h0 = (ph * 0.35f).toInt()
        addLayerView(id, fileName, bmp, w0, h0, (pw - w0) / 2, (ph - h0) / 2)
        saveCurrentUiToStore()
    }

    private fun addLayerView(
        id: String,
        fileName: String,
        bitmap: android.graphics.Bitmap,
        width: Int,
        height: Int,
        marginLeft: Int,
        marginTop: Int,
        selectAfter: Boolean = true,
        behindSlots: Boolean = false
    ) {
        layerFileById[id] = fileName
        layerBehindSlots[id] = behindSlots
        val wrapper = FrameLayout(this)
        wrapper.tag = id
        val image = ImageView(this)
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        image.setBackgroundColor(Color.TRANSPARENT)
        image.setImageBitmap(bitmap)
        wrapper.addView(
            image,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.TOP or Gravity.START
            )
        )
        val lp = FrameLayout.LayoutParams(width, height).apply {
            leftMargin = marginLeft
            topMargin = marginTop
        }
        pageCanvas.addView(wrapper, lp)
        wrapper.setOnTouchListener(LayerDragListener(wrapper) { selectLayer(wrapper) })
        if (selectAfter) selectLayer(wrapper)
    }

    private fun rebuildCanvasStack(
        bringToFrontOfStackId: String? = null,
        sendToBackOfStackId: String? = null,
    ) {
        val behind = ArrayList<Pair<FrameLayout, FrameLayout.LayoutParams>>()
        val dummies = ArrayList<Pair<View, FrameLayout.LayoutParams>>()
        val front = ArrayList<Pair<FrameLayout, FrameLayout.LayoutParams>>()
        for (i in 0 until pageCanvas.childCount) {
            val v = pageCanvas.getChildAt(i)
            val olp = v.layoutParams as FrameLayout.LayoutParams
            val lp = FrameLayout.LayoutParams(olp)
            when {
                v.tag == SLOT_DUMMY_TAG -> dummies.add(v to lp)
                v is FrameLayout && layerFileById.containsKey(v.tag as String) -> {
                    val id = v.tag as String
                    if (layerBehindSlots[id] == true) behind.add(v to lp)
                    else front.add(v to lp)
                }
            }
        }
        if (sendToBackOfStackId != null) {
            val idx = behind.indexOfFirst { (view, _) -> view.tag == sendToBackOfStackId }
            if (idx > 0) {
                val item = behind.removeAt(idx)
                behind.add(0, item)
            }
        }
        if (bringToFrontOfStackId != null) {
            val idx = front.indexOfFirst { (view, _) -> view.tag == bringToFrontOfStackId }
            if (idx >= 0 && idx < front.lastIndex) {
                val item = front.removeAt(idx)
                front.add(item)
            }
        }
        pageCanvas.removeAllViews()
        behind.forEach { pageCanvas.addView(it.first, it.second) }
        dummies.forEach { pageCanvas.addView(it.first, it.second) }
        front.forEach { pageCanvas.addView(it.first, it.second) }
        pageCanvas.invalidate()
    }

    private fun removeResizeHandles(wrapper: FrameLayout?) {
        if (wrapper == null) return
        for (i in wrapper.childCount - 1 downTo 0) {
            val c = wrapper.getChildAt(i)
            if (c.tag == RESIZE_HANDLE_TAG) wrapper.removeViewAt(i)
        }
    }

    private fun attachResizeHandles(wrapper: FrameLayout) {
        removeResizeHandles(wrapper)
        val dp = (26 * resources.displayMetrics.density).roundToInt().coerceAtLeast(24)
        val out = (6 * resources.displayMetrics.density).roundToInt()
        fun add(corner: ResizeCorner, gravity: Int, leftM: Int, topM: Int, rightM: Int, botM: Int) {
            val h = View(this)
            h.tag = RESIZE_HANDLE_TAG
            h.elevation = 8f
            val lp = FrameLayout.LayoutParams(dp, dp, gravity).apply {
                leftMargin = leftM
                topMargin = topM
                rightMargin = rightM
                bottomMargin = botM
            }
            h.setBackgroundResource(R.drawable.bg_resize_handle)
            h.setOnTouchListener(ResizeHandleListener(corner, wrapper))
            wrapper.addView(h, lp)
        }
        add(ResizeCorner.NW, Gravity.TOP or Gravity.START, -out, -out, 0, 0)
        add(ResizeCorner.NE, Gravity.TOP or Gravity.END, 0, -out, -out, 0)
        add(ResizeCorner.SW, Gravity.BOTTOM or Gravity.START, -out, 0, 0, -out)
        add(ResizeCorner.SE, Gravity.BOTTOM or Gravity.END, 0, 0, -out, -out)
    }

    private fun selectLayer(wrapper: FrameLayout) {
        if (selectedWrapper !== wrapper) {
            removeResizeHandles(selectedWrapper)
        }
        selectedWrapper?.background = null
        selectedWrapper = wrapper
        wrapper.setBackgroundResource(R.drawable.bg_layer_editor_selected)
        attachResizeHandles(wrapper)
    }

    private fun clearSelection() {
        removeResizeHandles(selectedWrapper)
        selectedWrapper?.background = null
        selectedWrapper = null
        clearAlignmentGuides()
    }

    private fun duplicateSelectedLayer() {
        val w = selectedWrapper ?: run {
            toast(R.string.selphy_editor_none_selected)
            return
        }
        val id = w.tag as? String ?: return
        val srcFileName = layerFileById[id] ?: return
        val srcFile = designLayerFile(srcFileName)
        if (!srcFile.exists()) return
        pushUndoState()
        val newId = UUID.randomUUID().toString()
        val ext = srcFileName.substringAfterLast('.', "jpg")
        val newFileName = SelphyCustomTemplateStore.newLayerFileName(ext)
        val dest = designLayerFile(newFileName)
        try {
            srcFile.inputStream().use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (_: Exception) {
            dest.delete()
            toast(R.string.selphy_editor_import_failed)
            return
        }
        val bmp = decodeLayerBitmap(dest.absolutePath) ?: run {
            dest.delete()
            toast(R.string.selphy_editor_import_failed)
            return
        }
        val pw = pageCanvas.width
        val ph = pageCanvas.height
        if (pw <= 0 || ph <= 0) return
        val lp = w.layoutParams as FrameLayout.LayoutParams
        val ew = (lp.width.toFloat() / pw).coerceIn(0.01f, 1f)
        val eh = (lp.height.toFloat() / ph).coerceIn(0.01f, 1f)
        val offset = 0.05f
        val eu = (lp.leftMargin.toFloat() / pw + offset).coerceIn(0f, 1f - ew)
        val ev = (lp.topMargin.toFloat() / ph + offset).coerceIn(0f, 1f - eh)
        val behind = layerBehindSlots[id] == true
        addLayerView(
            newId,
            newFileName,
            bmp,
            max(1, (ew * pw).toInt()),
            max(1, (eh * ph).toInt()),
            (eu * pw).toInt(),
            (ev * ph).toInt(),
            selectAfter = true,
            behindSlots = behind
        )
        rebuildCanvasStack()
        selectLayer(pageCanvas.findViewWithTag(newId) as? FrameLayout ?: w)
        saveCurrentUiToStore()
    }

    private fun deleteSelectedLayer() {
        val w = selectedWrapper ?: run {
            toast(R.string.selphy_editor_none_selected)
            return
        }
        pushUndoState()
        if (w.tag == SLOT_DUMMY_TAG) return
        val id = w.tag as? String ?: return
        val fileName = layerFileById.remove(id)
        layerBehindSlots.remove(id)
        if (fileName != null) {
            designLayerFile(fileName).delete()
        }
        pageCanvas.removeView(w)
        clearSelection()
        saveCurrentUiToStore(allowEmptyLayers = layerFileById.isEmpty())
    }

    private fun bringSelectedToFront() {
        val w = selectedWrapper ?: run {
            toast(R.string.selphy_editor_none_selected)
            return
        }
        pushUndoState()
        val id = w.tag as String
        layerBehindSlots[id] = false
        rebuildCanvasStack(bringToFrontOfStackId = id)
        selectLayer(w)
        saveCurrentUiToStore()
    }

    private fun bringSelectedToBack() {
        val w = selectedWrapper ?: run {
            toast(R.string.selphy_editor_none_selected)
            return
        }
        pushUndoState()
        val id = w.tag as String
        layerBehindSlots[id] = true
        rebuildCanvasStack(sendToBackOfStackId = id)
        selectLayer(w)
        saveCurrentUiToStore()
    }

    private fun clearAllLayers() {
        pushUndoState()
        val layers = collectLayersFromCanvas()
        for (L in layers) {
            designLayerFile(L.fileName).delete()
        }
        layerFileById.clear()
        layerBehindSlots.clear()
        persistCurrentDesign(previewEnabledSwitch.isChecked, emptyList())
        loadDocumentIntoCanvas()
        toast(R.string.selphy_editor_cleared)
    }

    private fun wirePreviewEnabledSwitch() {
        previewEnabledSwitch.setOnCheckedChangeListener { _, isChecked ->
            onPreviewEnabledChanged(isChecked)
        }
    }

    private fun onPreviewEnabledChanged(isChecked: Boolean) {
        if (isChecked) {
            val book = SelphyCustomTemplateStore.loadDesignBook(this, editingLayoutId)
            if (book != null && editingDesignId.isNotEmpty() &&
                SelphyCustomTemplateStore.wouldExceedPreviewLimit(book, editingDesignId, enable = true)
            ) {
                previewEnabledSwitch.setOnCheckedChangeListener(null)
                previewEnabledSwitch.isChecked = false
                wirePreviewEnabledSwitch()
                toast(R.string.selphy_editor_max_preview_layouts)
                return
            }
        }
        saveCurrentUiToStore()
    }

    private fun toast(msg: Int) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private enum class ResizeCorner { NW, NE, SW, SE }

    private fun applyResize(
        corner: ResizeCorner,
        lp: FrameLayout.LayoutParams,
        dx: Int,
        dy: Int,
        pw: Int,
        ph: Int
    ) {
        when (corner) {
            ResizeCorner.SE -> {
                lp.width += dx
                lp.height += dy
            }
            ResizeCorner.NE -> {
                lp.width += dx
                val nh = lp.height - dy
                val nt = lp.topMargin + dy
                if (nh >= minLayerPx() && nt >= 0) {
                    lp.height = nh
                    lp.topMargin = nt
                }
            }
            ResizeCorner.SW -> {
                val nw = lp.width - dx
                val nl = lp.leftMargin + dx
                if (nw >= minLayerPx() && nl >= 0) {
                    lp.width = nw
                    lp.leftMargin = nl
                }
                lp.height += dy
            }
            ResizeCorner.NW -> {
                val nw = lp.width - dx
                val nl = lp.leftMargin + dx
                if (nw >= minLayerPx() && nl >= 0) {
                    lp.width = nw
                    lp.leftMargin = nl
                }
                val nh = lp.height - dy
                val nt = lp.topMargin + dy
                if (nh >= minLayerPx() && nt >= 0) {
                    lp.height = nh
                    lp.topMargin = nt
                }
            }
        }
        clampLayerInParent(lp, pw, ph)
    }

    private fun clampLayerInParent(lp: FrameLayout.LayoutParams, pw: Int, ph: Int) {
        val minPx = minLayerPx()
        lp.width = lp.width.coerceAtLeast(minPx)
        lp.height = lp.height.coerceAtLeast(minPx)
        lp.leftMargin = lp.leftMargin.coerceIn(0, max(0, pw - minPx))
        lp.topMargin = lp.topMargin.coerceIn(0, max(0, ph - minPx))
        if (lp.leftMargin + lp.width > pw) {
            lp.width = max(minPx, pw - lp.leftMargin)
        }
        if (lp.topMargin + lp.height > ph) {
            lp.height = max(minPx, ph - lp.topMargin)
        }
    }

    private fun minLayerPx(): Int =
        (36 * resources.displayMetrics.density).roundToInt().coerceAtLeast(32)

    private fun alignmentThresholdPx(): Int =
        (4f * resources.displayMetrics.density).roundToInt().coerceAtLeast(3)

    private fun syncAlignmentGuideOverlayBounds() {
        val w = pageCanvas.width
        val h = pageCanvas.height
        if (w <= 0 || h <= 0) return
        alignmentGuideOverlay.layout(0, 0, w, h)
    }

    private fun otherLayerRects(exclude: FrameLayout): List<SelphyEditorAlignmentGuides.Rect> {
        val out = ArrayList<SelphyEditorAlignmentGuides.Rect>()
        for (i in 0 until pageCanvas.childCount) {
            val child = pageCanvas.getChildAt(i) as? FrameLayout ?: continue
            if (child === exclude || child.tag == SLOT_DUMMY_TAG) continue
            val id = child.tag as? String ?: continue
            if (!layerFileById.containsKey(id)) continue
            out.add(SelphyEditorAlignmentGuides.rectFromLayoutParams(child.layoutParams as FrameLayout.LayoutParams))
        }
        return out
    }

    private fun applyAlignmentWhileEditing(
        lp: FrameLayout.LayoutParams,
        wrapper: FrameLayout,
        pw: Int,
        ph: Int,
    ) {
        val moving = SelphyEditorAlignmentGuides.rectFromLayoutParams(lp)
        val result = SelphyEditorAlignmentGuides.compute(
            moving = moving,
            others = otherLayerRects(wrapper),
            canvasW = pw,
            canvasH = ph,
            thresholdPx = alignmentThresholdPx(),
        )
        lp.leftMargin += result.snapDx
        lp.topMargin += result.snapDy
        clampLayerInParent(lp, pw, ph)
        syncAlignmentGuideOverlayBounds()
        alignmentGuideOverlay.setGuides(result.horizontalLines, result.verticalLines)
    }

    private fun clearAlignmentGuides() {
        alignmentGuideOverlay.clearGuides()
    }

    private inner class ResizeHandleListener(
        private val corner: ResizeCorner,
        private val wrapper: FrameLayout
    ) : View.OnTouchListener {
        private var lastRawX = 0f
        private var lastRawY = 0f
        private var resizeUndoPushed = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val lp = wrapper.layoutParams as FrameLayout.LayoutParams
            val pw = pageCanvas.width
            val ph = pageCanvas.height
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    resizeUndoPushed = false
                    pageCanvas.requestDisallowInterceptTouchEvent(true)
                    selectLayer(wrapper)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!resizeUndoPushed) {
                        pushUndoState()
                        resizeUndoPushed = true
                    }
                    val dx = (event.rawX - lastRawX).toInt()
                    val dy = (event.rawY - lastRawY).toInt()
                    applyResize(corner, lp, dx, dy, pw, ph)
                    applyAlignmentWhileEditing(lp, wrapper, pw, ph)
                    wrapper.layoutParams = lp
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pageCanvas.requestDisallowInterceptTouchEvent(false)
                    clearAlignmentGuides()
                    saveCurrentUiToStore()
                }
            }
            return true
        }
    }

    private inner class LayerDragListener(
        private val target: FrameLayout,
        private val onTap: () -> Unit
    ) : View.OnTouchListener {

        private var lastRawX = 0f
        private var lastRawY = 0f
        private var dragging = false
        private var dragUndoPushed = false

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val parent = target.parent as? FrameLayout ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    dragUndoPushed = false
                    parent.requestDisallowInterceptTouchEvent(true)
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - lastRawX).toInt()
                    val dy = (event.rawY - lastRawY).toInt()
                    if (abs(dx) + abs(dy) > DRAG_SLOP) dragging = true
                    if (dragging && !dragUndoPushed) {
                        pushUndoState()
                        dragUndoPushed = true
                    }
                    if (dragging) {
                        val lp = target.layoutParams as FrameLayout.LayoutParams
                        lp.leftMargin += dx
                        lp.topMargin += dy
                        applyAlignmentWhileEditing(lp, target, parent.width, parent.height)
                        target.layoutParams = lp
                    }
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent.requestDisallowInterceptTouchEvent(false)
                    clearAlignmentGuides()
                    if (!dragging) onTap()
                    else saveCurrentUiToStore()
                }
            }
            return true
        }
    }

    companion object {
        private const val DRAG_SLOP = 6

        private val TEMPLATE_BACKGROUND_PALETTE = intArrayOf(
            Color.BLACK,
            Color.parseColor("#1A1A1A"),
            Color.parseColor("#333333"),
            Color.parseColor("#666666"),
            Color.parseColor("#999999"),
            Color.parseColor("#CCCCCC"),
            Color.WHITE,
            Color.parseColor("#FFF8E7"),
            Color.parseColor("#8B0000"),
            Color.parseColor("#FF0000"),
            Color.parseColor("#FF6600"),
            Color.parseColor("#FFA500"),
            Color.parseColor("#FFD700"),
            Color.parseColor("#FFFF00"),
            Color.parseColor("#ADFF2F"),
            Color.parseColor("#008000"),
            Color.parseColor("#00FF00"),
            Color.parseColor("#00FFFF"),
            Color.parseColor("#008080"),
            Color.parseColor("#0000FF"),
            Color.parseColor("#000080"),
            Color.parseColor("#800080"),
            Color.parseColor("#FF00FF"),
            Color.parseColor("#FF69B4"),
            Color.parseColor("#A52A2A"),
            Color.parseColor("#D2691E"),
            Color.parseColor("#F5F5DC"),
            Color.parseColor("#E6E6FA"),
            Color.parseColor("#B0C4DE"),
            Color.parseColor("#2F4F4F"),
        )

        private val OVERLAY_IMPORT_MIME_TYPES = arrayOf(
            "image/png",
            "image/jpeg",
            "image/jpg",
            "image/webp",
        )

        const val EXTRA_LAYOUT_ID = "selphy_editor_layout_id"
        private const val SLOT_DUMMY_TAG = "selphy_outline_dummy"
        private const val RESIZE_HANDLE_TAG = "selphy_resize_handle"

        fun createIntent(activity: android.app.Activity, layoutId: Int = CanonSelphyLayoutRegistry.chooserVisibleLayoutIds.first()): Intent =
            Intent(activity, SelphyTemplateEditorActivity::class.java).apply {
                putExtra(EXTRA_LAYOUT_ID, CanonSelphyLayoutRegistry.coerceToChooserLayoutId(layoutId))
            }
    }
}
