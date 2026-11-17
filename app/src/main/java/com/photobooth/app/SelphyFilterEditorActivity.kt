package com.photobooth.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap

class SelphyFilterEditorActivity : AppCompatActivity() {

    private lateinit var filterSpinner: Spinner
    private lateinit var previewEnabledSwitch: SwitchCompat
    private lateinit var lutStatusText: TextView
    private lateinit var previewImage: ImageView
    private lateinit var previewLoading: ProgressBar

    private var entries: List<SelphyFilterLutStore.FilterEntry> = emptyList()
    private var editingId: String = ""
    private var suppressSpinner = false
    private var suppressSwitch = false
    private var previewGen = 0
    private var lastPreview: Bitmap? = null
    private var samplePhotos: List<Bitmap>? = null
    private var sampleFallback: Bitmap? = null
    private var pendingPickFilterId: String? = null

    private val previewLayoutId: Int
        get() = CanonSelphyLayoutRegistry.selectedChooserEntries(this).firstOrNull()?.id
            ?: CanonSelphyLayoutRegistry.chooserVisibleLayoutIds.first()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FullscreenMode.apply(this)
        setContentView(R.layout.activity_selphy_filter_editor)

        filterSpinner = findViewById(R.id.filterSpinner)
        previewEnabledSwitch = findViewById(R.id.previewEnabledSwitch)
        lutStatusText = findViewById(R.id.lutStatusText)
        previewImage = findViewById(R.id.filterPreviewImage)
        previewLoading = findViewById(R.id.filterPreviewLoading)

        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        findViewById<Button>(R.id.saveButton).setOnClickListener {
            Toast.makeText(this, R.string.selphy_filter_editor_saved, Toast.LENGTH_SHORT).show()
        }
        findViewById<ImageButton>(R.id.filterMoreButton).setOnClickListener { showFilterMoreMenu(it) }
        findViewById<Button>(R.id.chooseLutButton).setOnClickListener { showLutChooser() }
        findViewById<Button>(R.id.resetLutButton).setOnClickListener { resetLut() }

        previewEnabledSwitch.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitch || editingId.isBlank()) return@setOnCheckedChangeListener
            if (!SelphyFilterLutStore.setShowInPreview(this, editingId, checked)) {
                suppressSwitch = true
                previewEnabledSwitch.isChecked = !checked
                suppressSwitch = false
                toast(
                    if (checked) R.string.selphy_filter_editor_max_preview
                    else R.string.selphy_filter_editor_need_one_preview,
                )
            } else {
                reload(selectId = editingId)
            }
        }

        filterSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinner) return
                val entry = entries.getOrNull(position) ?: return
                if (entry.id == editingId) return
                editingId = entry.id
                bindCurrent()
                renderPreview()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        reload()
        renderPreview()
    }

    override fun onDestroy() {
        lastPreview?.recycle()
        lastPreview = null
        samplePhotos?.forEach { if (!it.isRecycled) it.recycle() }
        samplePhotos = null
        sampleFallback?.let { if (!it.isRecycled) it.recycle() }
        sampleFallback = null
        super.onDestroy()
    }

    private fun reload(selectId: String? = editingId) {
        entries = SelphyFilterLutStore.catalog(this)
        if (entries.isEmpty()) {
            entries = SelphyFilterLutStore.defaultCatalog()
            SelphyFilterLutStore.saveCatalog(this, entries)
        }
        val labels = entries.map { entry ->
            val lut = SelphyFilterLutStore.displayName(this, entry.id)
                ?: getString(R.string.selphy_filter_lut_none)
            val mark = if (entry.showInPreview) "" else "  · hidden"
            "${entry.name}  —  $lut$mark"
        }
        suppressSpinner = true
        filterSpinner.adapter = ArrayAdapter(this, R.layout.item_selphy_editor_spinner, labels).also {
            it.setDropDownViewResource(R.layout.item_selphy_editor_spinner_dropdown)
        }
        val idx = entries.indexOfFirst { it.id == selectId }.let { if (it >= 0) it else 0 }
        editingId = entries.getOrNull(idx)?.id.orEmpty()
        filterSpinner.setSelection(idx)
        suppressSpinner = false
        bindCurrent()
    }

    private fun current(): SelphyFilterLutStore.FilterEntry? =
        entries.find { it.id == editingId } ?: entries.firstOrNull()

    private fun bindCurrent() {
        val entry = current() ?: return
        editingId = entry.id
        suppressSwitch = true
        previewEnabledSwitch.isChecked = entry.showInPreview
        suppressSwitch = false
        val lut = SelphyFilterLutStore.displayName(this, entry.id)
            ?: getString(R.string.selphy_filter_lut_none)
        lutStatusText.text = getString(R.string.selphy_filter_editor_lut_status, lut)
    }

    private fun showFilterMoreMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, R.string.selphy_editor_new_design)
            menu.add(0, 2, 1, R.string.selphy_editor_copy_design)
            menu.add(0, 3, 2, R.string.selphy_editor_rename_design)
            menu.add(0, 4, 3, R.string.selphy_editor_delete_design)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> addFilter()
                    2 -> copyFilter()
                    3 -> renameFilter()
                    4 -> deleteFilter()
                }
                true
            }
            show()
        }
    }

    private fun addFilter() {
        val created = SelphyFilterLutStore.addFilter(this) ?: run {
            toast(R.string.selphy_filter_editor_limit)
            return
        }
        reload(created.id)
        renderPreview()
        toast(R.string.selphy_filter_editor_created)
    }

    private fun copyFilter() {
        val created = SelphyFilterLutStore.duplicateFilter(this, editingId) ?: run {
            toast(R.string.selphy_filter_editor_limit)
            return
        }
        reload(created.id)
        renderPreview()
        toast(R.string.selphy_filter_editor_copied)
    }

    private fun renameFilter() {
        val entry = current() ?: return
        val input = EditText(this).apply {
            setText(entry.name)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.selphy_filter_editor_rename_title)
            .setView(input)
            .setPositiveButton(R.string.selphy_editor_save) { _, _ ->
                if (SelphyFilterLutStore.renameFilter(this, entry.id, input.text?.toString().orEmpty())) {
                    reload(entry.id)
                    toast(R.string.selphy_filter_editor_renamed)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteFilter() {
        if (entries.size <= 1) {
            toast(R.string.selphy_filter_editor_need_one)
            return
        }
        AlertDialog.Builder(this)
            .setMessage(R.string.selphy_filter_editor_delete_confirm)
            .setPositiveButton(R.string.selphy_editor_delete_design) { _, _ ->
                if (SelphyFilterLutStore.deleteFilter(this, editingId)) {
                    reload()
                    renderPreview()
                    toast(R.string.selphy_filter_editor_deleted)
                } else {
                    toast(R.string.selphy_filter_editor_need_one)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun resetLut() {
        SelphyFilterLutStore.clear(this, editingId)
        reload(editingId)
        renderPreview()
        toast(R.string.selphy_filter_lut_defaults_restored)
    }

    private fun showLutChooser() {
        val entry = current() ?: return
        val view = layoutInflater.inflate(R.layout.dialog_lut_chooser, null)
        val preview = view.findViewById<ImageView>(R.id.lutChooserPreview)
        val loading = view.findViewById<ProgressBar>(R.id.lutChooserLoading)
        val label = view.findViewById<TextView>(R.id.lutChooserLabel)
        val list = view.findViewById<ListView>(R.id.lutChooserList)

        data class Choice(
            val title: String,
            val bundled: SelphyFilterLutStore.BundledLut? = null,
            val uploaded: SelphyFilterLutStore.UploadedLut? = null,
            val fromFiles: Boolean = false,
            val header: Boolean = false,
        )
        val items = mutableListOf(Choice(getString(R.string.selphy_filter_lut_use_default)))
        SelphyFilterLutStore.bundledLuts(this).forEach { items.add(Choice(it.label, bundled = it)) }
        items.add(Choice(getString(R.string.selphy_filter_lut_from_files), fromFiles = true))
        items.add(Choice(getString(R.string.selphy_filter_lut_uploaded_section), header = true))
        SelphyFilterLutStore.uploadedLuts(this).forEach { items.add(Choice(it.label, uploaded = it)) }

        val currentLut = SelphyFilterLutStore.displayName(this, entry.id)
        var selected = if (!SelphyFilterLutStore.hasLut(this, entry.id)) 0 else {
            items.indexOfFirst { choice ->
                choice.bundled?.label.equals(currentLut, true) ||
                    choice.uploaded?.label.equals(currentLut, true)
            }.let { if (it >= 0) it else 0 }
        }

        list.adapter = object : ArrayAdapter<Choice>(this, android.R.layout.simple_list_item_single_choice, items) {
            override fun isEnabled(position: Int) = !items[position].header
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val v = super.getView(position, convertView, parent) as CheckedTextView
                v.text = items[position].title
                v.isEnabled = !items[position].header
                return v
            }
        }
        list.choiceMode = ListView.CHOICE_MODE_SINGLE
        if (!items[selected].header) list.setItemChecked(selected, true)

        fun render(index: Int) {
            val choice = items.getOrNull(index) ?: return
            if (choice.fromFiles || choice.header) return
            label.text = choice.title
            val gen = ++previewGen
            loading.visibility = View.VISIBLE
            lifecycleScope.launch {
                val bmp = withContext(Dispatchers.Default) {
                    composeSample { src ->
                        when {
                            choice.bundled != null ->
                                SelphyFilterLutStore.loadBundled(
                                    this@SelphyFilterEditorActivity,
                                    choice.bundled.assetPath,
                                )?.applyTo(src) ?: src
                            choice.uploaded != null ->
                                SelphyFilterLutStore.loadUploaded(
                                    this@SelphyFilterEditorActivity,
                                    choice.uploaded,
                                )?.applyTo(src) ?: src
                            else -> src
                        }
                    }
                }
                if (gen != previewGen || isFinishing) {
                    bmp?.recycle()
                    return@launch
                }
                loading.visibility = View.GONE
                preview.setImageBitmap(bmp)
            }
        }
        render(selected)
        list.setOnItemClickListener { _, _, which, _ ->
            if (items[which].header) return@setOnItemClickListener
            if (items[which].fromFiles) {
                pendingPickFilterId = entry.id
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    },
                    REQUEST_PICK_LUT,
                )
                return@setOnItemClickListener
            }
            selected = which
            list.setItemChecked(which, true)
            render(which)
        }

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.selphy_filter_lut_chooser_title, entry.name))
            .setView(view)
            .setPositiveButton(R.string.selphy_filter_lut_use) { _, _ ->
                val choice = items.getOrNull(selected) ?: return@setPositiveButton
                when {
                    choice.bundled != null ->
                        SelphyFilterLutStore.applyBundled(this, entry.id, choice.bundled)
                    choice.uploaded != null ->
                        SelphyFilterLutStore.applyUploaded(this, entry.id, choice.uploaded)
                    else -> SelphyFilterLutStore.clear(this, entry.id)
                }
                reload(entry.id)
                renderPreview()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderPreview() {
        val entry = current() ?: return
        val gen = ++previewGen
        previewLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.Default) {
                composeSample { src ->
                    SelphyFilterLutStore.applyToBitmap(this@SelphyFilterEditorActivity, entry.id, src)
                }
            }
            if (gen != previewGen || isFinishing) {
                bmp?.recycle()
                return@launch
            }
            lastPreview?.recycle()
            lastPreview = bmp
            previewImage.setImageBitmap(bmp)
            previewLoading.visibility = View.GONE
        }
    }

    private fun composeSample(transform: (Bitmap) -> Bitmap): Bitmap? {
        val layoutId = previewLayoutId
        val need = CanonSelphyLayoutRegistry.photoCount(this, layoutId).coerceAtLeast(1)
        val photos = samplePhotos ?: buildSamplePhotos(need).also { samplePhotos = it }
        val fallback = sampleFallback ?: photos.first().also { sampleFallback = it }
        val sources = (0 until need).map { photos[it % photos.size] }
        val mapped = IdentityHashMap<Bitmap, Bitmap>()
        fun filtered(src: Bitmap): Bitmap {
            mapped[src]?.let { return it }
            val out = transform(src)
            mapped[src] = out
            return out
        }
        val filteredFallback = filtered(fallback)
        val filteredSources = sources.map(::filtered)
        val designId = SelphyCustomTemplateStore.activeDesign(this, layoutId)?.id
        return try {
            CanonSelphyTemplateCompositor.compose(
                this,
                layoutId,
                PREVIEW_DPI,
                filteredSources,
                filteredFallback,
                BitmapUtils::cropCenterToAspect,
                pageBackgroundColor = SelphyCustomTemplateStore.activeDesignBackgroundColor(this, layoutId),
                designId = designId,
                beforeDrawPhotos = { canvas, pw, ph ->
                    if (designId != null) {
                        SelphyCustomTemplateStore.drawOverlayLayersForDesign(
                            this, canvas, layoutId, designId, pw, ph, behindPhotosOnly = true,
                        )
                    }
                },
                afterDrawPhotos = { canvas, pw, ph ->
                    if (designId != null) {
                        SelphyCustomTemplateStore.drawOverlayLayersForDesign(
                            this, canvas, layoutId, designId, pw, ph, behindPhotosOnly = false,
                        )
                    }
                },
            )
        } finally {
            mapped.forEach { (src, out) ->
                if (out !== src && !out.isRecycled) out.recycle()
            }
        }
    }

    private fun buildSamplePhotos(count: Int): List<Bitmap> {
        val palettes = listOf(
            intArrayOf(Color.parseColor("#F2D2BD"), Color.parseColor("#8D6E63"), Color.parseColor("#4FC3F7")),
            intArrayOf(Color.parseColor("#FFE0B2"), Color.parseColor("#A5D6A7"), Color.parseColor("#EF9A9A")),
            intArrayOf(Color.parseColor("#D7CCC8"), Color.parseColor("#90CAF9"), Color.parseColor("#FFF59D")),
            intArrayOf(Color.parseColor("#FFCCBC"), Color.parseColor("#CE93D8"), Color.parseColor("#80CBC4")),
        )
        return (0 until count.coerceAtLeast(1)).map { i ->
            samplePortrait(palettes[i % palettes.size])
        }
    }

    private fun samplePortrait(colors: IntArray): Bitmap {
        val w = 240
        val h = 320
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors[0], colors[1], Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = colors[2]
        canvas.drawCircle(w * 0.5f, h * 0.38f, w * 0.22f, paint)
        paint.color = Color.WHITE
        canvas.drawRect(0f, h * 0.78f, w.toFloat(), h.toFloat(), paint)
        val step = w / 8f
        for (i in 0 until 8) {
            val g = (i * 255 / 7)
            paint.color = Color.rgb(g, g, g)
            canvas.drawRect(i * step, h * 0.78f, (i + 1) * step, h * 0.88f, paint)
        }
        paint.color = Color.parseColor("#E53935")
        canvas.drawRect(0f, h * 0.88f, w / 3f, h.toFloat(), paint)
        paint.color = Color.parseColor("#43A047")
        canvas.drawRect(w / 3f, h * 0.88f, w * 2 / 3f, h.toFloat(), paint)
        paint.color = Color.parseColor("#1E88E5")
        canvas.drawRect(w * 2 / 3f, h * 0.88f, w.toFloat(), h.toFloat(), paint)
        return bmp
    }

    private fun toast(res: Int) {
        Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_LUT || resultCode != RESULT_OK) return
        val filterId = pendingPickFilterId ?: editingId
        pendingPickFilterId = null
        val uri = data?.data ?: return
        val ok = SelphyFilterLutStore.saveFromUri(this, filterId, uri)
        Toast.makeText(
            this,
            if (ok) getString(R.string.selphy_filter_lut_saved, current()?.name ?: "")
            else getString(R.string.selphy_filter_lut_failed),
            Toast.LENGTH_SHORT,
        ).show()
        reload(filterId)
        renderPreview()
    }

    companion object {
        private const val PREVIEW_DPI = 90
        private const val REQUEST_PICK_LUT = 1801

        fun createIntent(activity: android.app.Activity): Intent =
            Intent(activity, SelphyFilterEditorActivity::class.java)
    }
}
