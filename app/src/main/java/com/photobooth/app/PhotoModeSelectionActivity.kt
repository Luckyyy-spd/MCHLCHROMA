package com.photobooth.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.photobooth.app.HomeActivity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class PhotoModeSelectionActivity : AppCompatActivity() {
    private lateinit var rootLayout: ConstraintLayout
    private lateinit var prefs: SharedPreferences
    private var topLeftQuadrant: View? = null
    private var topRightQuadrant: View? = null
    private var bottomLeftQuadrant: View? = null
    private var bottomRightQuadrant: View? = null
    
    companion object {
        private const val PREFS_NAME = "BackgroundPrefs"
        private const val KEY_CHOOSELAYOUT_BG = "chooselayout_bg_path" // Legacy key, kept for backward compatibility
        private const val KEY_CHOOSELAYOUT_BG_SOLO_CLASSIC = "chooselayout_bg_solo_classic_path"
        private const val KEY_CHOOSELAYOUT_BG_TWIN_TRIO = "chooselayout_bg_twin_trio_path"
        private const val KEY_SOLO_VISIBLE = "solo_visible"
        private const val KEY_CLASSIC4_VISIBLE = "classic4_visible"
        private const val KEY_TRIO_VISIBLE = "trio_visible"
        private const val KEY_TWINSTRIP_VISIBLE = "twinstrip_visible"
        const val KEY_LAYOUT_COMBINATION = "layout_combination"
        
        /** Thermal receipt layouts (default) vs Canon Selphy 4×6 photo output. */
        const val KEY_PRINT_OUTPUT_MODE = "print_output_mode"
        const val PRINT_OUTPUT_RECEIPT = "receipt"
        const val PRINT_OUTPUT_CANON_SELPHY = "canon_selphy"

        /** Operator setting: photo-only, receipt-only, or guest chooses. */
        const val KEY_BOOTH_MODE = "booth_guest_mode"
        const val BOOTH_MODE_PHOTO = "photo"
        const val BOOTH_MODE_RECEIPT = "receipt"
        const val BOOTH_MODE_BOTH = "both"

        const val EXTRA_LAYOUT_COMBINATION = "layout_combination"
        /** Passed to [PhotoBoothActivity] / [PhotoPreviewActivity] when a Canon Selphy layout A–L (ids 1–12) is chosen. */
        const val EXTRA_CANON_SELPHY_LAYOUT_ID = "canon_selphy_layout_id"
        const val EXTRA_FROM_GUEST_MODE = "from_guest_mode"
        const val EXTRA_FORCE_PHOTO = "force_photo_chooser"
        const val EXTRA_ADMIN_CHOOSER = "admin_chooser"
        const val EXTRA_ADMIN_OPEN = "admin_open"
        const val ADMIN_OPEN_QUADRANTS = "quadrants"
        const val ADMIN_OPEN_SLOTS = "slots"

        private const val SHOWCASE_ASSET_W = 800
        private const val SHOWCASE_ASSET_H = 1340
        private const val SHOWCASE_CARD_H = 1222
        private const val SHOWCASE_BORDER_PX = 3
        private const val SHOWCASE_LABEL_TEXT_PX = 62f
        private const val SHOWCASE_LABEL_BASELINE_Y = 1308f

        @JvmStatic
        fun readPrintOutputMode(prefs: SharedPreferences): String =
            prefs.getString(KEY_PRINT_OUTPUT_MODE, PRINT_OUTPUT_RECEIPT) ?: PRINT_OUTPUT_RECEIPT

        @JvmStatic
        fun isCanonSelphyPrintMode(prefs: SharedPreferences): Boolean =
            readPrintOutputMode(prefs) == PRINT_OUTPUT_CANON_SELPHY

        @JvmStatic
        fun readBoothMode(prefs: SharedPreferences): String {
            val stored = prefs.getString(KEY_BOOTH_MODE, null)
            if (stored == BOOTH_MODE_PHOTO || stored == BOOTH_MODE_RECEIPT || stored == BOOTH_MODE_BOTH) {
                return stored
            }
            return if (isCanonSelphyPrintMode(prefs)) BOOTH_MODE_PHOTO else BOOTH_MODE_RECEIPT
        }

        @JvmStatic
        fun setBoothMode(prefs: SharedPreferences, mode: String) {
            val editor = prefs.edit().putString(KEY_BOOTH_MODE, mode)
            when (mode) {
                BOOTH_MODE_PHOTO -> editor.putString(KEY_PRINT_OUTPUT_MODE, PRINT_OUTPUT_CANON_SELPHY)
                BOOTH_MODE_RECEIPT -> editor.putString(KEY_PRINT_OUTPUT_MODE, PRINT_OUTPUT_RECEIPT)
            }
            editor.apply()
        }

        @JvmStatic
        fun applySessionPrintOutput(prefs: SharedPreferences, photo: Boolean) {
            prefs.edit().putString(
                KEY_PRINT_OUTPUT_MODE,
                if (photo) PRINT_OUTPUT_CANON_SELPHY else PRINT_OUTPUT_RECEIPT
            ).apply()
        }

        @JvmStatic
        fun startChooser(context: Context, fromGuestMode: Boolean = false) {
            ChooserBackgroundCache.preload(context)
            val intent = Intent(context, PhotoModeSelectionActivity::class.java)
            if (fromGuestMode) intent.putExtra(EXTRA_FROM_GUEST_MODE, true)
            context.startActivity(intent)
        }

        @JvmStatic
        fun startAdminEditor(context: Context, photo: Boolean, open: String) {
            ChooserBackgroundCache.preload(context)
            context.startActivity(
                Intent(context, PhotoModeSelectionActivity::class.java).apply {
                    putExtra(EXTRA_FORCE_PHOTO, photo)
                    putExtra(EXTRA_ADMIN_CHOOSER, true)
                    putExtra(EXTRA_ADMIN_OPEN, open)
                },
            )
        }

        @JvmStatic
        fun startGuestFlow(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            when (readBoothMode(prefs)) {
                BOOTH_MODE_PHOTO -> {
                    applySessionPrintOutput(prefs, photo = true)
                    startChooser(context)
                }
                BOOTH_MODE_RECEIPT -> {
                    applySessionPrintOutput(prefs, photo = false)
                    startChooser(context)
                }
                else -> {
                    context.startActivity(Intent(context, GuestModeSelectionActivity::class.java))
                }
            }
        }
        
        const val PREFS_LAYOUT_PREVIEW_IMAGES = "LayoutPreviewImagesPrefs"
        const val KEY_SOLO_PREVIEW = "solo_preview_image"
        const val KEY_CLASSIC4_PREVIEW = "classic4_preview_image"
        const val KEY_TRIO_PREVIEW = "trio_preview_image"
        const val KEY_TWINSTRIP_PREVIEW = "twinstrip_preview_image"
        private const val KEY_HEADER_IMAGE = "header_image_path"
        
        private const val PREFS_UPLOADED_IMAGES = "UploadedImagesPrefs"
        private const val KEY_UPLOADED_IMAGE_PREFIX = "uploaded_image_"
        private const val PREFS_QUADRANT_POSITIONS = "QuadrantPositionsPrefs"
        private const val KEY_QUADRANT_POSITION_PREFIX = "quadrant_position_"
        private const val KEY_PADDING_TOP = "padding_top_dp"
        private const val KEY_PADDING_BOTTOM = "padding_bottom_dp"
        private const val KEY_PADDING_START = "padding_start_dp"
        private const val KEY_PADDING_END = "padding_end_dp"

        /** Second segment for quadrant prefs keys for Canon Selphy chooser previews. */
        private const val CANON_SELPHY_PREVIEW_COMBO = "canon_selphy"
    }
    
    private lateinit var layoutPreviewImagesPrefs: SharedPreferences
    private lateinit var uploadedImagesPrefs: SharedPreferences
    private lateinit var quadrantPositionsPrefs: SharedPreferences
    private var currentEditLayoutKey: String = ""
    private var headerImage: android.widget.ImageView? = null
    
    private var soloPreviewImage: android.widget.ImageView? = null
    private var classic4PreviewImage: android.widget.ImageView? = null
    private var trioPreviewImage: android.widget.ImageView? = null
    private var twinStripPreviewImage: android.widget.ImageView? = null
    
    private var layoutCombination: String = "all"
    private var usingPhotoChooser: Boolean = false
    private var isAdminChooser: Boolean = false

    fun isAdminChooserSession(): Boolean = isAdminChooser

    private var canonSelphyThumbLoadGeneration: Int = 0

    private val canonPreviewPositionLayoutKeyRegex = Regex("^tid\\d+$")

    private data class CanonChooserSlotUi(val container: FrameLayout, val image: ImageView, val label: TextView)

    private val canonChooserSlotUi = arrayOfNulls<CanonChooserSlotUi>(4)

    /** Default tile assignments: layouts 1–4 (ids 1, 3, 11, 8). */
    private val defaultCanonChooserSlotLayoutIds = intArrayOf(1, 3, 11, 8)
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        layoutPreviewImagesPrefs = getSharedPreferences(PREFS_LAYOUT_PREVIEW_IMAGES, MODE_PRIVATE)
        uploadedImagesPrefs = getSharedPreferences(PREFS_UPLOADED_IMAGES, MODE_PRIVATE)
        quadrantPositionsPrefs = getSharedPreferences(PREFS_QUADRANT_POSITIONS, MODE_PRIVATE)
        
        // Get layout combination from intent or preference
        layoutCombination = intent.getStringExtra(EXTRA_LAYOUT_COMBINATION) 
            ?: prefs.getString(KEY_LAYOUT_COMBINATION, "all") 
            ?: "all"
        
        ChooserBackgroundCache.applyToWindow(window, this)
        isAdminChooser = intent.getBooleanExtra(EXTRA_ADMIN_CHOOSER, false)
        usingPhotoChooser = if (intent.hasExtra(EXTRA_FORCE_PHOTO)) {
            intent.getBooleanExtra(EXTRA_FORCE_PHOTO, false)
        } else {
            isCanonSelphyPrintMode(prefs)
        }
        if (usingPhotoChooser) {
            setContentView(R.layout.activity_photo_mode_selection_canon_selphy)
            rootLayout = findViewById(R.id.rootLayout)
            ChooserBackgroundCache.applyToWindowAndView(this, rootLayout)
            loadBackground()
            loadPadding()
            headerImage = findViewById(R.id.headerImage)
            lifecycleScope.launch { loadHeaderImageAsync() }
            setupHeaderLongPressListener()
            setupCanonSelphyChooserGrid()
            applyInvisibleChooserChromeButtons()
            findViewById<ImageButton>(R.id.backButton).setOnClickListener { leaveChooser() }
            findViewById<ImageButton>(R.id.menuButton).setOnClickListener {
                showMainMenuDialog()
            }
            maybeOpenAdminTool()
            return
        }
        
        // Load the appropriate layout (receipt / thermal quadrant chooser)
        val layoutResId = getLayoutResourceForCombination(layoutCombination)
        setContentView(layoutResId)
        
        rootLayout = findViewById(R.id.rootLayout)
        ChooserBackgroundCache.applyToWindowAndView(this, rootLayout)
        
        applyInvisibleChooserChromeButtons()
        
        // Load saved background
        loadBackground()
        
        // Load and apply saved padding
        loadPadding()
        
        // Get layout containers (may be null if not in layout)
        topLeftQuadrant = findViewById(R.id.topLeftQuadrant)
        topRightQuadrant = findViewById(R.id.topRightQuadrant)
        bottomLeftQuadrant = findViewById(R.id.bottomLeftQuadrant)
        bottomRightQuadrant = findViewById(R.id.bottomRightQuadrant)
        
        // Get preview ImageViews
        soloPreviewImage = findViewById(R.id.soloPreviewImage)
        classic4PreviewImage = findViewById(R.id.classic4PreviewImage)
        trioPreviewImage = findViewById(R.id.trioPreviewImage)
        twinStripPreviewImage = findViewById(R.id.twinStripPreviewImage)
        headerImage = findViewById(R.id.headerImage)
        
        // Load and display preview images and header on background thread to avoid ANR
        lifecycleScope.launch { loadPreviewImagesAsync(); loadHeaderImageAsync() }
        setupHeaderLongPressListener()
        
        // Set up click listeners only for visible quadrants
        setupClickListeners()
        
        // Back button in upper left corner (may be null in some layout combinations)
        val backButton = findViewById<android.widget.ImageButton>(R.id.backButton)
        backButton?.setOnClickListener { leaveChooser() }
        
        // Menu button in upper right corner (may be null in some layout combinations)
        val menuButton = findViewById<android.widget.ImageButton>(R.id.menuButton)
        menuButton?.setOnClickListener {
            showMainMenuDialog()
        }
        maybeOpenAdminTool()
    }

    override fun onResume() {
        super.onResume()
        if (usingPhotoChooser && findViewById<View?>(R.id.canonSelphyGrid) != null) {
            refreshCanonSelphyChooserTiles()
        }
    }

    private fun leaveChooser() {
        if (isAdminChooser || intent.getBooleanExtra(EXTRA_FROM_GUEST_MODE, false)) {
            finish()
            return
        }
        val home = Intent(this, HomeActivity::class.java)
        home.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        startActivity(home)
        finish()
    }

    private fun maybeOpenAdminTool() {
        if (!isAdminChooser) return
        val open = intent.getStringExtra(EXTRA_ADMIN_OPEN) ?: return
        rootLayout.post {
            when (open) {
                ADMIN_OPEN_QUADRANTS -> showChooseLayoutImagesDialog()
                ADMIN_OPEN_SLOTS -> showCanonSelphyChooserSlotsDialog()
            }
        }
    }
    
    private suspend fun loadBackgroundAsync() {
        withContext(Dispatchers.Main) {
            ChooserBackgroundCache.applyToWindowAndView(this@PhotoModeSelectionActivity, rootLayout)
        }
    }
    
    private fun loadBackground() {
        lifecycleScope.launch { loadBackgroundAsync() }
    }
    
    private fun disableChooserTilePressHighlight(view: View?) {
        view ?: return
        view.foreground = null
        view.isLongClickable = false
        view.isFocusable = false
        view.isFocusableInTouchMode = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
        view.isClickable = true
    }

    private fun setupClickListeners() {
        disableChooserTilePressHighlight(topLeftQuadrant)
        disableChooserTilePressHighlight(topRightQuadrant)
        disableChooserTilePressHighlight(bottomLeftQuadrant)
        disableChooserTilePressHighlight(bottomRightQuadrant)

        // Top Left Quadrant - Solo Frame
        topLeftQuadrant?.setOnClickListener {
            if (isAdminChooser) {
                showLayoutEditDialog("solo", "Solo")
                return@setOnClickListener
            }
            startBoothAfterPayment(
                Intent(this, PhotoBoothActivity::class.java).apply {
                    putExtra("photoMode", 1)
                    putExtra("layoutMode", "single")
                }
            )
        }
        
        // Top Right Quadrant - Classic 4
        topRightQuadrant?.setOnClickListener {
            if (isAdminChooser) {
                showLayoutEditDialog("classic4", "Classic 4")
                return@setOnClickListener
            }
            startBoothAfterPayment(
                Intent(this, PhotoBoothActivity::class.java).apply {
                    putExtra("photoMode", 4)
                    putExtra("layoutMode", "2x2")
                }
            )
        }

        // Bottom Left Quadrant - Trio Shot
        bottomLeftQuadrant?.setOnClickListener {
            if (isAdminChooser) {
                showLayoutEditDialog("trio", "Trio")
                return@setOnClickListener
            }
            startBoothAfterPayment(
                Intent(this, PhotoBoothActivity::class.java).apply {
                    putExtra("photoMode", 3)
                    putExtra("layoutMode", "trio")
                }
            )
        }

        // Bottom Right Quadrant - Twin Strip
        bottomRightQuadrant?.setOnClickListener {
            if (isAdminChooser) {
                showLayoutEditDialog("twinstrip", "Twin Strip")
                return@setOnClickListener
            }
            startBoothAfterPayment(
                Intent(this, PhotoBoothActivity::class.java).apply {
                    putExtra("photoMode", 4)
                    putExtra("layoutMode", "4x2")
                }
            )
        }
    }
    
    private fun getLayoutResourceForCombination(combination: String): Int {
        return when (combination) {
            "solo" -> R.layout.activity_photo_mode_selection_solo
            "classic4" -> R.layout.activity_photo_mode_selection_classic4
            "trio" -> R.layout.activity_photo_mode_selection_trio
            "twinstrip" -> R.layout.activity_photo_mode_selection_twinstrip
            "solo_classic4" -> R.layout.activity_photo_mode_selection_solo_classic4
            "solo_trio" -> R.layout.activity_photo_mode_selection_solo_trio
            "solo_twinstrip" -> R.layout.activity_photo_mode_selection_solo_twinstrip
            "classic4_trio" -> R.layout.activity_photo_mode_selection_classic4_trio
            "classic4_twinstrip" -> R.layout.activity_photo_mode_selection_classic4_twinstrip
            "trio_twinstrip" -> R.layout.activity_photo_mode_selection_trio_twinstrip
            "solo_classic4_trio" -> R.layout.activity_photo_mode_selection_solo_classic4_trio
            "solo_classic4_twinstrip" -> R.layout.activity_photo_mode_selection_solo_classic4_twinstrip
            "solo_trio_twinstrip" -> R.layout.activity_photo_mode_selection_solo_trio_twinstrip
            "classic4_trio_twinstrip" -> R.layout.activity_photo_mode_selection_classic4_trio_twinstrip
            "all" -> R.layout.activity_photo_mode_selection
            else -> R.layout.activity_photo_mode_selection
        }
    }
    
    /** Back / menu stay tappable but fully invisible on choose-layout screens. */
    private fun applyInvisibleChooserChromeButtons() {
        findViewById<ImageButton?>(R.id.backButton)?.alpha = 0f
        findViewById<ImageButton?>(R.id.menuButton)?.alpha = 0f
    }

    private fun showMainMenuDialog() {
        showBackgroundSelectionDialog()
    }

    private fun canonSelphyChooserSlotKey(slotIndex: Int): String = "canon_selphy_chooser_slot_$slotIndex"

    private fun canonSelphyChooserSlotEnabledKey(slotIndex: Int): String =
        "canon_selphy_chooser_slot_${slotIndex}_enabled"

    private fun readCanonSelphyChooserSlotEnabled(slotIndex: Int): Boolean =
        prefs.getBoolean(canonSelphyChooserSlotEnabledKey(slotIndex), true)

    private fun readCanonSelphyChooserSlot(slotIndex: Int): Int {
        require(slotIndex in 0..3)
        val key = canonSelphyChooserSlotKey(slotIndex)
        val fallback = defaultCanonChooserSlotLayoutIds[slotIndex]
        val raw =
            if (prefs.contains(key)) prefs.getInt(key, fallback) else fallback
        return CanonSelphyLayoutRegistry.coerceToChooserLayoutId(this, raw)
    }

    private fun setupCanonSelphyChooserGrid() {
        cacheCanonChooserSlotUiFromInflatedLayout()
        wireCanonChooserSlotClickListeners()
        refreshCanonSelphyChooserTiles()
    }

    private fun cacheCanonChooserSlotUiFromInflatedLayout() {
        if (canonChooserSlotUi[0] != null) return
        val ids = listOf(
            Triple(R.id.canonSelphySlot0, R.id.canonSelphySlotImage0, R.id.canonSelphySlotLabel0),
            Triple(R.id.canonSelphySlot1, R.id.canonSelphySlotImage1, R.id.canonSelphySlotLabel1),
            Triple(R.id.canonSelphySlot2, R.id.canonSelphySlotImage2, R.id.canonSelphySlotLabel2),
            Triple(R.id.canonSelphySlot3, R.id.canonSelphySlotImage3, R.id.canonSelphySlotLabel3),
        )
        ids.forEachIndexed { idx, (frameId, imageId, labelId) ->
            canonChooserSlotUi[idx] = CanonChooserSlotUi(
                findViewById(frameId),
                findViewById(imageId),
                findViewById(labelId),
            )
        }
    }

    private fun detachCanonChooserSlotViewsFromParent() {
        for (i in 0..3) {
            val shell = canonChooserSlotUi[i] ?: continue
            val p = shell.container.parent as? ViewGroup ?: continue
            p.removeView(shell.container)
        }
    }

    /**
     * Auto-fit the visible Choose layout tiles: 1 centered, 2 side-by-side,
     * 3 as two on top plus one centered below, 4 as a 2×2 grid.
     */
    private fun rebuildCanonSelphyChooserGridTopology() {
        cacheCanonChooserSlotUiFromInflatedLayout()
        val root = findViewById<ConstraintLayout>(R.id.rootLayout) ?: return
        var enabledIdx = (0..3).filter { readCanonSelphyChooserSlotEnabled(it) }
        if (enabledIdx.isEmpty()) {
            enabledIdx = listOf(0)
            prefs.edit().putBoolean(canonSelphyChooserSlotEnabledKey(0), true).apply()
            Toast.makeText(this, R.string.canon_selphy_chooser_need_one_slot, Toast.LENGTH_SHORT).show()
        }
        val slotViewIds = intArrayOf(
            R.id.canonSelphySlot0,
            R.id.canonSelphySlot1,
            R.id.canonSelphySlot2,
            R.id.canonSelphySlot3,
        )
        for (i in 0..3) {
            val ui = canonChooserSlotUi[i] ?: continue
            val enabled = i in enabledIdx
            ui.container.visibility = if (enabled) View.VISIBLE else View.GONE
            ui.image.visibility = if (enabled) View.VISIBLE else View.GONE
            val lp = ui.container.layoutParams
            if (lp is ViewGroup.MarginLayoutParams) {
                lp.setMargins(0, 0, 0, 0)
                ui.container.layoutParams = lp
            }
        }
        val visibleIds = enabledIdx.map { slotViewIds[it] }
        val cs = ConstraintSet()
        cs.clone(root)
        val parent = ConstraintSet.PARENT_ID
        val topG = R.id.guidelineCanonChooserTop
        val midH = R.id.guidelineHorizontal
        val midV = R.id.guidelineVertical
        fun reset(id: Int) {
            cs.clear(id, ConstraintSet.START)
            cs.clear(id, ConstraintSet.END)
            cs.clear(id, ConstraintSet.TOP)
            cs.clear(id, ConstraintSet.BOTTOM)
            cs.constrainWidth(id, ConstraintSet.MATCH_CONSTRAINT)
            cs.constrainHeight(id, ConstraintSet.MATCH_CONSTRAINT)
            cs.constrainDefaultWidth(id, ConstraintSet.MATCH_CONSTRAINT_SPREAD)
            cs.constrainDefaultHeight(id, ConstraintSet.MATCH_CONSTRAINT_SPREAD)
            cs.setHorizontalBias(id, 0.5f)
            cs.setVerticalBias(id, 0.5f)
        }
        visibleIds.forEach { reset(it) }
        when (visibleIds.size) {
            1 -> {
                val id = visibleIds[0]
                cs.connect(id, ConstraintSet.START, parent, ConstraintSet.START)
                cs.connect(id, ConstraintSet.END, parent, ConstraintSet.END)
                cs.connect(id, ConstraintSet.TOP, topG, ConstraintSet.TOP)
                cs.connect(id, ConstraintSet.BOTTOM, parent, ConstraintSet.BOTTOM)
            }
            2 -> {
                val a = visibleIds[0]
                val b = visibleIds[1]
                cs.connect(a, ConstraintSet.START, parent, ConstraintSet.START)
                cs.connect(a, ConstraintSet.END, midV, ConstraintSet.START)
                cs.connect(a, ConstraintSet.TOP, topG, ConstraintSet.TOP)
                cs.connect(a, ConstraintSet.BOTTOM, parent, ConstraintSet.BOTTOM)
                cs.connect(b, ConstraintSet.START, midV, ConstraintSet.START)
                cs.connect(b, ConstraintSet.END, parent, ConstraintSet.END)
                cs.connect(b, ConstraintSet.TOP, topG, ConstraintSet.TOP)
                cs.connect(b, ConstraintSet.BOTTOM, parent, ConstraintSet.BOTTOM)
            }
            3 -> {
                val a = visibleIds[0]
                val b = visibleIds[1]
                val c = visibleIds[2]
                cs.connect(a, ConstraintSet.START, parent, ConstraintSet.START)
                cs.connect(a, ConstraintSet.END, midV, ConstraintSet.START)
                cs.connect(a, ConstraintSet.TOP, topG, ConstraintSet.TOP)
                cs.connect(a, ConstraintSet.BOTTOM, midH, ConstraintSet.TOP)
                cs.connect(b, ConstraintSet.START, midV, ConstraintSet.START)
                cs.connect(b, ConstraintSet.END, parent, ConstraintSet.END)
                cs.connect(b, ConstraintSet.TOP, topG, ConstraintSet.TOP)
                cs.connect(b, ConstraintSet.BOTTOM, midH, ConstraintSet.TOP)
                cs.connect(c, ConstraintSet.START, parent, ConstraintSet.START)
                cs.connect(c, ConstraintSet.END, parent, ConstraintSet.END)
                cs.connect(c, ConstraintSet.TOP, midH, ConstraintSet.BOTTOM)
                cs.connect(c, ConstraintSet.BOTTOM, parent, ConstraintSet.BOTTOM)
                cs.constrainDefaultWidth(c, ConstraintSet.MATCH_CONSTRAINT_PERCENT)
                cs.constrainPercentWidth(c, 0.5f)
                cs.setHorizontalBias(c, 0.5f)
            }
            else -> {
                val a = visibleIds[0]
                val b = visibleIds.getOrNull(1)
                val c = visibleIds.getOrNull(2)
                val d = visibleIds.getOrNull(3)
                cs.connect(a, ConstraintSet.START, parent, ConstraintSet.START)
                cs.connect(a, ConstraintSet.END, midV, ConstraintSet.START)
                cs.connect(a, ConstraintSet.TOP, topG, ConstraintSet.TOP)
                cs.connect(a, ConstraintSet.BOTTOM, midH, ConstraintSet.TOP)
                if (b != null) {
                    cs.connect(b, ConstraintSet.START, midV, ConstraintSet.START)
                    cs.connect(b, ConstraintSet.END, parent, ConstraintSet.END)
                    cs.connect(b, ConstraintSet.TOP, topG, ConstraintSet.TOP)
                    cs.connect(b, ConstraintSet.BOTTOM, midH, ConstraintSet.TOP)
                }
                if (c != null) {
                    cs.connect(c, ConstraintSet.START, parent, ConstraintSet.START)
                    cs.connect(c, ConstraintSet.END, midV, ConstraintSet.START)
                    cs.connect(c, ConstraintSet.TOP, midH, ConstraintSet.BOTTOM)
                    cs.connect(c, ConstraintSet.BOTTOM, parent, ConstraintSet.BOTTOM)
                }
                if (d != null) {
                    cs.connect(d, ConstraintSet.START, midV, ConstraintSet.START)
                    cs.connect(d, ConstraintSet.END, parent, ConstraintSet.END)
                    cs.connect(d, ConstraintSet.TOP, midH, ConstraintSet.BOTTOM)
                    cs.connect(d, ConstraintSet.BOTTOM, parent, ConstraintSet.BOTTOM)
                }
            }
        }
        cs.applyTo(root)
    }

    private fun wireCanonChooserSlotClickListeners() {
        for (i in 0..3) {
            val shell = canonChooserSlotUi[i] ?: continue
            disableChooserTilePressHighlight(shell.container)
            shell.image.isClickable = false
            shell.image.isFocusable = false
            shell.container.setOnClickListener {
                if (!readCanonSelphyChooserSlotEnabled(i)) return@setOnClickListener
                val id = readCanonSelphyChooserSlot(i)
                if (isAdminChooser) {
                    val name = CanonSelphyLayoutRegistry.chooserDisplayLabel(this, id)
                    showCanonSelphyPreviewEditDialog(id, name)
                    return@setOnClickListener
                }
                CanonSelphyLayoutRegistry.resolveEntry(this, id)?.let { launchCanonSelphyBooth(it) }
            }
        }
    }

    private fun canonPreviewPositionLayoutKey(templateId: Int) = "tid$templateId"

    private fun refreshCanonSelphyChooserTiles() {
        rebuildCanonSelphyChooserGridTopology()
        updateCanonSelphyChooserLabels()
        refreshCanonSelphyChooserThumbnailBitmaps()
    }

    private fun updateCanonSelphyChooserLabels() {
        // Overlay labels removed from layout (visibility gone); thumbnails are self-explanatory.
    }

    private fun refreshCanonSelphyChooserThumbnailBitmaps() {
        canonSelphyThumbLoadGeneration++
        val gen = canonSelphyThumbLoadGeneration
        for (idx in 0..3) {
            if (!readCanonSelphyChooserSlotEnabled(idx)) continue
            val imageView = canonChooserSlotUi[idx]?.image ?: continue
            val templateId = readCanonSelphyChooserSlot(idx)
            lifecycleScope.launch {
                val raw = resolveCanonSelphyChooserThumbnailBitmap(templateId)
                val presented = raw?.let { presentCanonSelphyChooserThumbnail(templateId, it) }
                if (presented != null && raw != null && presented !== raw && !raw.isRecycled) {
                    raw.recycle()
                }
                withContext(Dispatchers.Main) {
                    if (!isFinishing && gen == canonSelphyThumbLoadGeneration) {
                        if (presented == null) {
                            imageView.setImageDrawable(null)
                            return@withContext
                        }
                        imageView.adjustViewBounds = true
                        imageView.scaleType = ImageView.ScaleType.FIT_CENTER
                        imageView.setImageBitmap(presented)
                        imageView.visibility = View.VISIBLE
                        imageView.post {
                            if (isFinishing || gen != canonSelphyThumbLoadGeneration) return@post
                            applyPositionOffsetToPreviewImage(canonPreviewPositionLayoutKey(templateId), imageView)
                        }
                    } else presented?.recycle()
                }
            }
        }
    }

    /**
     * Receipt chooser assets are narrow strips, so FIT_CENTER leaves side/gap margins.
     * Selphy layout_*.png pages fill the cell and look too big. Draw the page smaller
     * on a transparent canvas so the visible card matches receipt footprint.
     *
     * @param verticalBias 0 = top, 0.5 = center, 1 = bottom
     */
    private fun letterboxCanonChooserThumbnailToMatchReceipt(
        src: Bitmap,
        contentScale: Float = 0.90f,
        verticalBias: Float = 0.5f,
    ): Bitmap {
        val scale = contentScale.coerceIn(0.55f, 1f)
        if (scale >= 0.999f || src.width <= 0 || src.height <= 0) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.TRANSPARENT)
        val dw = src.width * scale
        val dh = src.height * scale
        val left = (src.width - dw) / 2f
        val freeY = (src.height - dh).coerceAtLeast(0f)
        val top = freeY * verticalBias.coerceIn(0f, 1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), paint)
        return out
    }

    /** Live custom templates get a black card border + ALL CAPS name like bundled showcase assets. */
    private fun shouldDecorateCustomChooserThumbnail(templateId: Int): Boolean {
        if (!CanonSelphyLayoutRegistry.isCustomLayoutId(templateId)) return false
        if (isCanonSelphyPreviewRaw(templateId)) return true
        val path = layoutPreviewImagesPrefs.getString(canonSelphyPreviewPrefsKey(templateId), null)
        return path.isNullOrBlank() || !File(path).exists()
    }

    private fun presentCanonSelphyChooserThumbnail(templateId: Int, src: Bitmap): Bitmap {
        val decorated = if (shouldDecorateCustomChooserThumbnail(templateId)) {
            val name = CanonSelphyLayoutRegistry.chooserDisplayLabel(this, templateId)
                .uppercase(Locale.US)
            decorateCustomChooserThumbnail(
                src,
                name,
                typefaceFromChooserLabelFamily(readCanonSelphyChooserLabelFont(templateId)),
            )
        } else {
            src
        }
        // Decorated custom cards use the bundled asset frame, so letterbox them identically.
        val letterboxed = letterboxCanonChooserThumbnailToMatchReceipt(decorated)
        if (decorated !== src && letterboxed !== decorated && !decorated.isRecycled) {
            decorated.recycle()
        }
        return letterboxed
    }

    /**
     * Renders into the same 800×1340 frame as bundled `layout_*.png`: card 800×1222 with a 3px
     * border, ALL CAPS label in the band below (cap height ~44px, bottom at ~y=1308).
     */
    private fun decorateCustomChooserThumbnail(
        page: Bitmap,
        labelUpper: String,
        typeface: Typeface,
    ): Bitmap {
        val outW = SHOWCASE_ASSET_W
        val outH = SHOWCASE_ASSET_H
        val cardH = SHOWCASE_CARD_H
        val stroke = SHOWCASE_BORDER_PX
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.TRANSPARENT)

        val innerL = stroke.toFloat()
        val innerT = stroke.toFloat()
        val innerR = (outW - stroke).toFloat()
        val innerB = (cardH - stroke).toFloat()
        val innerW = innerR - innerL
        val innerH = innerB - innerT
        val fit = min(innerW / page.width, innerH / page.height)
        val dw = page.width * fit
        val dh = page.height * fit
        val dl = innerL + (innerW - dw) / 2f
        val dt = innerT + (innerH - dh) / 2f
        canvas.drawBitmap(
            page,
            null,
            RectF(dl, dt, dl + dw, dt + dh),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke.toFloat()
            color = Color.BLACK
        }
        val half = stroke / 2f
        canvas.drawRect(half, half, outW - half, cardH - half, borderPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            this.typeface = Typeface.create(typeface, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = SHOWCASE_LABEL_TEXT_PX
        }
        val maxTextW = outW * 0.92f
        while (textPaint.measureText(labelUpper) > maxTextW && textPaint.textSize > 20f) {
            textPaint.textSize -= 1f
        }
        canvas.drawText(labelUpper, outW / 2f, SHOWCASE_LABEL_BASELINE_Y, textPaint)
        return out
    }

    private fun canonSelphyChooserLabelFontKey(layoutId: Int) = "canon_selphy_label_font_$layoutId"

    private fun readCanonSelphyChooserLabelFont(layoutId: Int): String =
        layoutPreviewImagesPrefs.getString(canonSelphyChooserLabelFontKey(layoutId), "sans") ?: "sans"

    private fun writeCanonSelphyChooserLabelFont(layoutId: Int, family: String) {
        layoutPreviewImagesPrefs.edit().putString(canonSelphyChooserLabelFontKey(layoutId), family).apply()
    }

    private fun typefaceFromChooserLabelFamily(family: String): Typeface =
        try {
            when {
                family.startsWith("file:") -> Typeface.createFromFile(family.removePrefix("file:"))
                family.startsWith("system:") -> Typeface.createFromFile(family.removePrefix("system:"))
                family == "sans" -> Typeface.SANS_SERIF
                family == "serif" -> Typeface.SERIF
                family == "mono" -> Typeface.MONOSPACE
                else -> Typeface.DEFAULT
            }
        } catch (_: Exception) {
            Typeface.DEFAULT
        }

    private fun availableChooserLabelFonts(currentFamily: String): List<Pair<String, String>> {
        val list = mutableListOf(
            "Default" to "default",
            "Sans-serif" to "sans",
            "Serif" to "serif",
            "Monospace" to "mono",
        )
        if (currentFamily.startsWith("file:")) {
            val f = File(currentFamily.removePrefix("file:"))
            if (f.exists()) list.add("Custom: ${f.name}" to currentFamily)
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                @Suppress("NewApi")
                android.graphics.fonts.SystemFonts.getAvailableFonts()?.forEach { font ->
                    try {
                        @Suppress("NewApi")
                        val file = font.file
                        if (file != null && file.exists()) {
                            list.add(file.nameWithoutExtension to "system:${file.absolutePath}")
                        }
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        } else {
            File("/system/fonts").listFiles()
                ?.filter { it.name.endsWith(".ttf") || it.name.endsWith(".otf") }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { list.add(it.nameWithoutExtension to "system:${it.absolutePath}") }
        }
        return list.distinctBy { it.second }
    }

    /** Raw template → custom gallery path → default `assets/layout_*.png` → compositor wireframe. */
    private suspend fun resolveCanonSelphyChooserThumbnailBitmap(templateId: Int): Bitmap? {
        if (isCanonSelphyPreviewRaw(templateId)) {
            return composeCanonSelphyChooserThumbnail(templateId)
        }
        val prefsPath = layoutPreviewImagesPrefs.getString(canonSelphyPreviewPrefsKey(templateId), null)
        if (!prefsPath.isNullOrBlank() && File(prefsPath).exists()) {
            val decoded = withContext(Dispatchers.IO) {
                try {
                    BitmapFactory.decodeFile(prefsPath)
                } catch (e: Exception) {
                    null
                }
            }
            if (decoded != null) return decoded
        }
        val assetName = canonSelphyDefaultPreviewAssetFile(templateId)
        if (assetName != null) {
            val fromAsset = withContext(Dispatchers.IO) { loadDefaultImageFromAssets(assetName) }
            if (fromAsset != null) return fromAsset
        }
        return composeCanonSelphyChooserThumbnail(templateId)
    }

    /** Live template thumbnail: page color, photo slots, and overlay layers. */
    private suspend fun composeCanonSelphyChooserThumbnail(templateId: Int): Bitmap? =
        withContext(Dispatchers.Default) {
            val appCtx = applicationContext
            val entry = CanonSelphyLayoutRegistry.resolveEntry(appCtx, templateId) ?: return@withContext null
            val placeholder = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
                .apply {
                    Canvas(this).drawColor(android.graphics.Color.rgb(222, 222, 228))
                }
            try {
                val sources = List(entry.photoCount) { null as Bitmap? }
                val portraitDual =
                    CanonSelphyLayoutRegistry.portraitPhonePreview(templateId) && templateId in 1..4
                CanonSelphyTemplateCompositor.compose(
                    appCtx,
                    templateId,
                    72,
                    sources,
                    placeholder,
                    { src, asp -> BitmapUtils.cropCenterToAspect(src, asp) },
                    portraitDualStripPreview = portraitDual,
                    landscapeKChooserPreview = false,
                    pageBackgroundColor = SelphyCustomTemplateStore.activeDesignBackgroundColor(appCtx, templateId),
                    beforeDrawPhotos = { c, pw, ph ->
                        SelphyCustomTemplateStore.drawOverlayLayers(
                            appCtx, c, templateId, pw, ph,
                            behindPhotosOnly = true
                        )
                    },
                    afterDrawPhotos = { c, pw, ph ->
                        SelphyCustomTemplateStore.drawOverlayLayers(
                            appCtx, c, templateId, pw, ph,
                            behindPhotosOnly = false
                        )
                    },
                )
            } finally {
                if (!placeholder.isRecycled) placeholder.recycle()
            }
        }

    private fun showCanonSelphyChooserSlotsDialog() {
        val scroll = layoutInflater.inflate(R.layout.dialog_canon_selphy_chooser_slots, null) as android.widget.ScrollView
        val spinners = listOf(
            scroll.findViewById<Spinner>(R.id.spinnerCanonSelphySlot0),
            scroll.findViewById<Spinner>(R.id.spinnerCanonSelphySlot1),
            scroll.findViewById<Spinner>(R.id.spinnerCanonSelphySlot2),
            scroll.findViewById<Spinner>(R.id.spinnerCanonSelphySlot3),
        )
        val switches = listOf(
            scroll.findViewById<Switch>(R.id.switchCanonSelphySlot0),
            scroll.findViewById<Switch>(R.id.switchCanonSelphySlot1),
            scroll.findViewById<Switch>(R.id.switchCanonSelphySlot2),
            scroll.findViewById<Switch>(R.id.switchCanonSelphySlot3),
        )
        val chooser = CanonSelphyLayoutRegistry.chooserEntries(this)
        val spinLabels = chooser.map { e ->
            val label = CanonSelphyLayoutRegistry.chooserDisplayLabel(this, e.id)
            val row = "$label: ${e.subtitle.take(52)}"
            if (e.subtitle.length > 52) "$row…" else row
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, spinLabels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinners.forEach { it.adapter = adapter }
        spinners.forEachIndexed { idx, spin ->
            val tid = readCanonSelphyChooserSlot(idx)
            val pos = chooser.indexOfFirst { it.id == tid }.let { ix ->
                if (ix >= 0) ix else idx.coerceAtMost(chooser.lastIndex)
            }
            spin.setSelection(pos)
        }
        switches.forEachIndexed { idx, sw ->
            sw.isChecked = readCanonSelphyChooserSlotEnabled(idx)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.menu_select_layout_combination))
            .setView(scroll)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                var enabledCount = 0
                switches.forEach { if (it.isChecked) enabledCount++ }
                if (enabledCount == 0) {
                    Toast.makeText(this, R.string.canon_selphy_chooser_need_one_slot, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val editor = prefs.edit()
                spinners.forEachIndexed { idx, sp ->
                    val e = chooser[sp.selectedItemPosition]
                    editor.putInt(canonSelphyChooserSlotKey(idx), e.id)
                }
                switches.forEachIndexed { idx, sw ->
                    editor.putBoolean(canonSelphyChooserSlotEnabledKey(idx), sw.isChecked)
                }
                editor.apply()
                refreshCanonSelphyChooserTiles()
                Toast.makeText(this, R.string.canon_selphy_chooser_saved, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun launchCanonSelphyBooth(entry: CanonSelphyLayoutRegistry.Entry) {
        if (CanonSelphyLayoutRegistry.isCustomLayoutId(entry.id) &&
            SelphyCustomLayoutStore.photoCount(this, entry.id) < 1
        ) {
            Toast.makeText(this, R.string.selphy_editor_need_photo_slot, Toast.LENGTH_LONG).show()
            return
        }
        if (!entry.feasibleWithCurrentBooth) {
            Toast.makeText(this, entry.caveat, Toast.LENGTH_LONG).show()
        }
        val count = CanonSelphyLayoutRegistry.photoCount(this, entry.id)
        val i = Intent(this, PhotoBoothActivity::class.java)
        i.putExtra("photoMode", count)
        i.putExtra("layoutMode", entry.boothLayoutMode)
        i.putExtra(EXTRA_CANON_SELPHY_LAYOUT_ID, entry.id)
        startBoothAfterPayment(i)
    }

    private fun startBoothAfterPayment(intent: Intent) {
        if (PaymentQrStore.shouldPromptGuest(this)) {
            QrPaymentActivity.start(this, intent)
        } else {
            startActivity(intent)
        }
    }

    private fun showLayoutCombinationDialog() {
        val combinations = arrayOf(
            "All Layouts",
            "Solo Only",
            "Classic 4 Only",
            "Trio Only",
            "Twin Strip Only",
            "Solo + Classic 4",
            "Solo + Trio",
            "Solo + Twin Strip",
            "Classic 4 + Trio",
            "Classic 4 + Twin Strip",
            "Trio + Twin Strip",
            "Solo + Classic 4 + Trio",
            "Solo + Classic 4 + Twin Strip",
            "Solo + Trio + Twin Strip",
            "Classic 4 + Trio + Twin Strip"
        )
        
        val combinationValues = arrayOf(
            "all",
            "solo",
            "classic4",
            "trio",
            "twinstrip",
            "solo_classic4",
            "solo_trio",
            "solo_twinstrip",
            "classic4_trio",
            "classic4_twinstrip",
            "trio_twinstrip",
            "solo_classic4_trio",
            "solo_classic4_twinstrip",
            "solo_trio_twinstrip",
            "classic4_trio_twinstrip"
        )
        
        val currentIndex = combinationValues.indexOf(layoutCombination).takeIf { it >= 0 } ?: 0
        
        AlertDialog.Builder(this)
            .setTitle("Select Layout Combination")
            .setSingleChoiceItems(combinations, currentIndex) { dialog, which ->
                val selectedCombination = combinationValues[which]
                prefs.edit().putString(KEY_LAYOUT_COMBINATION, selectedCombination).apply()
                layoutCombination = selectedCombination
                ChooserBackgroundCache.preload(this)
                val intent = Intent(this, PhotoModeSelectionActivity::class.java)
                intent.putExtra(EXTRA_LAYOUT_COMBINATION, selectedCombination)
                finish()
                startActivity(intent)
                overridePendingTransition(0, 0)
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun showBackgroundSelectionDialog() {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        // Add default option — clears override; uses edited default from home editor if set
        options.add("Default Image")
        actions.add {
            prefs.edit().remove(KEY_CHOOSELAYOUT_BG).apply()
            ChooserBackgroundCache.invalidate()
            ChooserBackgroundCache.preload(this)
            ChooserBackgroundCache.applyToWindowAndView(this, rootLayout)
            Toast.makeText(this, "Background set to default", Toast.LENGTH_SHORT).show()
        }
        
        // Add gallery option
        options.add("Choose from Gallery")
        actions.add {
            openGallery()
        }
        
        AlertDialog.Builder(this)
            .setTitle("Change Background")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    
    private fun setBackground(imagePath: String) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try { BitmapFactory.decodeFile(imagePath) } catch (e: Exception) { null }
            }
            withContext(Dispatchers.Main) {
                if (bitmap != null) {
                    ChooserBackgroundCache.remember(imagePath, bitmap)
                    rootLayout.background = android.graphics.drawable.BitmapDrawable(resources, bitmap)
                    prefs.edit().putString(KEY_CHOOSELAYOUT_BG, imagePath).apply()
                    Toast.makeText(this@PhotoModeSelectionActivity, "Background updated", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@PhotoModeSelectionActivity, "Error loading image", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    private fun openGallery() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, 1002)
    }
    
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        
        if (requestCode == 1002 && resultCode == RESULT_OK && data != null) {
            val selectedImageUri: Uri? = data.data
            if (selectedImageUri != null) {
                lifecycleScope.launch {
                    try {
                        val bitmap = withContext(Dispatchers.IO) { MediaStore.Images.Media.getBitmap(contentResolver, selectedImageUri) }
                        val savedPath = withContext(Dispatchers.IO) { saveImageToInternalStorage(bitmap) }
                        withContext(Dispatchers.Main) {
                            if (savedPath != null) setBackground(savedPath)
                            else Toast.makeText(this@PhotoModeSelectionActivity, "Error saving image", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { Toast.makeText(this@PhotoModeSelectionActivity, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show() }
                    }
                }
            }
        } else if (requestCode == 1004 && resultCode == RESULT_OK && data != null && currentEditLayoutKey.isNotEmpty()) {
            val selectedImageUri: Uri? = data.data
            val layoutKey = currentEditLayoutKey
            currentEditLayoutKey = ""
            if (selectedImageUri != null) {
                lifecycleScope.launch {
                    try {
                        val bitmap = withContext(Dispatchers.IO) { MediaStore.Images.Media.getBitmap(contentResolver, selectedImageUri) }
                        val savedPath = withContext(Dispatchers.IO) { savePreviewImageToStorage(bitmap, layoutKey) }
                        withContext(Dispatchers.Main) {
                            if (savedPath != null) {
                                when {
                                    layoutKey.startsWith("selphy_") -> {
                                        if (findViewById<View?>(R.id.canonSelphyGrid) != null) {
                                            refreshCanonSelphyChooserTiles()
                                        }
                                    }
                                    layoutKey == "solo" -> loadPreviewImageWithOffset("single", soloPreviewImage, KEY_SOLO_PREVIEW, "solo.png")
                                    layoutKey == "classic4" -> loadPreviewImageWithOffset("2x2", classic4PreviewImage, KEY_CLASSIC4_PREVIEW, "classic.png")
                                    layoutKey == "trio" -> loadPreviewImageWithOffset("trio", trioPreviewImage, KEY_TRIO_PREVIEW, "trio.png")
                                    layoutKey == "twinstrip" -> loadPreviewImageWithOffset("4x2", twinStripPreviewImage, KEY_TWINSTRIP_PREVIEW, "twin.png")
                                }
                                Toast.makeText(this@PhotoModeSelectionActivity, "Preview image updated", Toast.LENGTH_SHORT).show()
                            } else Toast.makeText(this@PhotoModeSelectionActivity, "Error saving image", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { Toast.makeText(this@PhotoModeSelectionActivity, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show() }
                    }
                }
            }
        } else if (requestCode == 1005 && resultCode == RESULT_OK && data != null) {
            val selectedImageUri: Uri? = data.data
            if (selectedImageUri != null) {
                lifecycleScope.launch {
                    try {
                        val bitmap = withContext(Dispatchers.IO) { MediaStore.Images.Media.getBitmap(contentResolver, selectedImageUri) }
                        val savedPath = withContext(Dispatchers.IO) { saveHeaderImageToStorage(bitmap) }
                        withContext(Dispatchers.Main) {
                            if (savedPath != null) {
                                headerImage?.setImageBitmap(bitmap)
                                headerImage?.visibility = android.view.View.VISIBLE
                                Toast.makeText(this@PhotoModeSelectionActivity, "Header image updated", Toast.LENGTH_SHORT).show()
                            } else Toast.makeText(this@PhotoModeSelectionActivity, "Error saving image", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { Toast.makeText(this@PhotoModeSelectionActivity, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show() }
                    }
                }
            }
        }
    }
    
    private suspend fun loadHeaderImageAsync() {
        val headerPath = prefs.getString(KEY_HEADER_IMAGE, null)
        val bitmap = withContext(Dispatchers.IO) {
            if (headerPath != null && File(headerPath).exists()) {
                try { BitmapFactory.decodeFile(headerPath) } catch (e: Exception) { null }
            } else null
        }
        withContext(Dispatchers.Main) {
            if (bitmap != null) {
                headerImage?.setImageBitmap(bitmap)
                headerImage?.visibility = android.view.View.VISIBLE
            }
        }
    }
    
    private fun loadHeaderImage() {
        lifecycleScope.launch { loadHeaderImageAsync() }
    }
    
    private fun setupHeaderLongPressListener() {
        // Long press removed - use menu button instead
    }
    
    private fun showHeaderEditDialog() {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        val existingPath = prefs.getString(KEY_HEADER_IMAGE, null)
        
        // Always show Edit option (upload or replace)
        options.add("Edit")
        actions.add {
            openGalleryForHeader()
        }
        
        if (existingPath != null && File(existingPath).exists()) {
            // Show preview option if image exists
            options.add("Preview")
            actions.add {
                showImagePreviewDialog(existingPath, "Header")
            }
            // Show remove option if image exists
            options.add("Remove")
            actions.add {
                removeHeaderImage()
            }
        }
        
        AlertDialog.Builder(this)
            .setTitle("Header Image")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun removeHeaderImage() {
        prefs.edit().remove(KEY_HEADER_IMAGE).apply()
        headerImage?.visibility = android.view.View.GONE
        Toast.makeText(this, "Header image removed", Toast.LENGTH_SHORT).show()
    }
    
    private fun openGalleryForHeader() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, 1005)
    }
    
    
    private fun loadPadding() {
        val paddingTop = prefs.getInt(KEY_PADDING_TOP, 50) // Default 50dp
        val paddingBottom = prefs.getInt(KEY_PADDING_BOTTOM, 50) // Default 50dp
        val paddingStart = prefs.getInt(KEY_PADDING_START, 50) // Default 50dp
        val paddingEnd = prefs.getInt(KEY_PADDING_END, 50) // Default 50dp
        
        val density = resources.displayMetrics.density
        rootLayout.setPadding(
            (paddingStart * density).toInt(),
            (paddingTop * density).toInt(),
            (paddingEnd * density).toInt(),
            (paddingBottom * density).toInt()
        )
    }
    
    private fun applyPadding(top: Int, bottom: Int, start: Int, end: Int) {
        val density = resources.displayMetrics.density
        rootLayout.setPadding(
            (start * density).toInt(),
            (top * density).toInt(),
            (end * density).toInt(),
            (bottom * density).toInt()
        )
    }
    
    private fun showEditPaddingDialog() {
        val ctx = this
        val container = android.widget.LinearLayout(ctx)
        container.orientation = android.widget.LinearLayout.VERTICAL
        container.setPadding(
            (16 * resources.displayMetrics.density).toInt(),
            (16 * resources.displayMetrics.density).toInt(),
            (16 * resources.displayMetrics.density).toInt(),
            (16 * resources.displayMetrics.density).toInt()
        )
        
        // Get current padding values (convert from pixels to dp)
        val density = resources.displayMetrics.density
        val currentTop = (rootLayout.paddingTop / density).toInt()
        val currentBottom = (rootLayout.paddingBottom / density).toInt()
        val currentStart = (rootLayout.paddingStart / density).toInt()
        val currentEnd = (rootLayout.paddingEnd / density).toInt()
        
        // Padding Top
        val topLabel = android.widget.TextView(ctx)
        topLabel.text = "Top Padding (dp):"
        topLabel.setPadding(0, 0, 0, (8 * density).toInt())
        container.addView(topLabel)
        
        val topEditText = android.widget.EditText(ctx)
        topEditText.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        topEditText.setText(currentTop.toString())
        topEditText.setPadding(
            (8 * density).toInt(),
            (4 * density).toInt(),
            (8 * density).toInt(),
            (4 * density).toInt()
        )
        topEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val value = s?.toString()?.toIntOrNull() ?: 0
                if (value >= 0 && value <= 1000) {
                    val bottom = (rootLayout.paddingBottom / density).toInt()
                    val start = (rootLayout.paddingStart / density).toInt()
                    val end = (rootLayout.paddingEnd / density).toInt()
                    applyPadding(value, bottom, start, end)
                }
            }
        })
        container.addView(topEditText)
        
        // Padding Bottom
        val bottomLabel = android.widget.TextView(ctx)
        bottomLabel.text = "Bottom Padding (dp):"
        bottomLabel.setPadding(0, (16 * density).toInt(), 0, (8 * density).toInt())
        container.addView(bottomLabel)
        
        val bottomEditText = android.widget.EditText(ctx)
        bottomEditText.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        bottomEditText.setText(currentBottom.toString())
        bottomEditText.setPadding(
            (8 * density).toInt(),
            (4 * density).toInt(),
            (8 * density).toInt(),
            (4 * density).toInt()
        )
        bottomEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val value = s?.toString()?.toIntOrNull() ?: 0
                if (value >= 0 && value <= 1000) {
                    val top = (rootLayout.paddingTop / density).toInt()
                    val start = (rootLayout.paddingStart / density).toInt()
                    val end = (rootLayout.paddingEnd / density).toInt()
                    applyPadding(top, value, start, end)
                }
            }
        })
        container.addView(bottomEditText)
        
        // Padding Left/Start
        val startLabel = android.widget.TextView(ctx)
        startLabel.text = "Left Padding (dp):"
        startLabel.setPadding(0, (16 * density).toInt(), 0, (8 * density).toInt())
        container.addView(startLabel)
        
        val startEditText = android.widget.EditText(ctx)
        startEditText.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        startEditText.setText(currentStart.toString())
        startEditText.setPadding(
            (8 * density).toInt(),
            (4 * density).toInt(),
            (8 * density).toInt(),
            (4 * density).toInt()
        )
        startEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val value = s?.toString()?.toIntOrNull() ?: 0
                if (value >= 0 && value <= 1000) {
                    val top = (rootLayout.paddingTop / density).toInt()
                    val bottom = (rootLayout.paddingBottom / density).toInt()
                    val end = (rootLayout.paddingEnd / density).toInt()
                    applyPadding(top, bottom, value, end)
                }
            }
        })
        container.addView(startEditText)
        
        // Padding Right/End
        val endLabel = android.widget.TextView(ctx)
        endLabel.text = "Right Padding (dp):"
        endLabel.setPadding(0, (16 * density).toInt(), 0, (8 * density).toInt())
        container.addView(endLabel)
        
        val endEditText = android.widget.EditText(ctx)
        endEditText.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        endEditText.setText(currentEnd.toString())
        endEditText.setPadding(
            (8 * density).toInt(),
            (4 * density).toInt(),
            (8 * density).toInt(),
            (4 * density).toInt()
        )
        endEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val value = s?.toString()?.toIntOrNull() ?: 0
                if (value >= 0 && value <= 1000) {
                    val top = (rootLayout.paddingTop / density).toInt()
                    val bottom = (rootLayout.paddingBottom / density).toInt()
                    val start = (rootLayout.paddingStart / density).toInt()
                    applyPadding(top, bottom, start, value)
                }
            }
        })
        container.addView(endEditText)
        
        AlertDialog.Builder(ctx)
            .setTitle("Edit Padding")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val topValue = topEditText.text.toString().toIntOrNull() ?: currentTop
                val bottomValue = bottomEditText.text.toString().toIntOrNull() ?: currentBottom
                val startValue = startEditText.text.toString().toIntOrNull() ?: currentStart
                val endValue = endEditText.text.toString().toIntOrNull() ?: currentEnd
                
                // Clamp values to valid range
                val clampedTop = topValue.coerceIn(0, 1000)
                val clampedBottom = bottomValue.coerceIn(0, 1000)
                val clampedStart = startValue.coerceIn(0, 1000)
                val clampedEnd = endValue.coerceIn(0, 1000)
                
                prefs.edit()
                    .putInt(KEY_PADDING_TOP, clampedTop)
                    .putInt(KEY_PADDING_BOTTOM, clampedBottom)
                    .putInt(KEY_PADDING_START, clampedStart)
                    .putInt(KEY_PADDING_END, clampedEnd)
                    .apply()
                
                Toast.makeText(ctx, "Padding saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel") { _, _ ->
                // Restore original padding
                loadPadding()
            }
            .setNeutralButton("Reset") { _, _ ->
                // Reset to defaults
                prefs.edit()
                    .remove(KEY_PADDING_TOP)
                    .remove(KEY_PADDING_BOTTOM)
                    .remove(KEY_PADDING_START)
                    .remove(KEY_PADDING_END)
                    .apply()
                loadPadding()
                Toast.makeText(ctx, "Padding reset to defaults", Toast.LENGTH_SHORT).show()
            }
            .show()
    }
    
    private fun saveHeaderImage(bitmap: android.graphics.Bitmap): String? {
        val path = saveHeaderImageToStorage(bitmap) ?: return null
        headerImage?.setImageBitmap(bitmap)
        headerImage?.visibility = android.view.View.VISIBLE
        return path
    }
    
    private fun saveHeaderImageToStorage(bitmap: android.graphics.Bitmap): String? {
        return try {
            val fileName = "header_image_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            val fos = FileOutputStream(file)
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fos)
            fos.close()
            prefs.edit().putString(KEY_HEADER_IMAGE, file.absolutePath).apply()
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }
    
    private fun saveImageToInternalStorage(bitmap: android.graphics.Bitmap): String? {
        return try {
            val fileName = "chooselayout_bg_${System.currentTimeMillis()}.jpg"
            val file = File(filesDir, fileName)
            val fos = FileOutputStream(file)
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fos)
            fos.close()
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }
    
    private fun loadDefaultImageFromAssets(fileName: String): android.graphics.Bitmap? {
        return try {
            // Load from drawable resources (images are in drawable folder)
            val resourceName = fileName.replace(".png", "").replace(".jpg", "")
            val resourceId = resources.getIdentifier(resourceName, "drawable", packageName)
            if (resourceId != 0) {
                BitmapFactory.decodeResource(resources, resourceId)
            } else {
                // Fallback to assets folder if not found in drawable
                try {
                    val inputStream: InputStream = assets.open(fileName)
                    val bitmap = BitmapFactory.decodeStream(inputStream)
                    inputStream.close()
                    bitmap
                } catch (e: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }
    
    private suspend fun loadPreviewImagesAsync() {
        data class Entry(val imageView: android.widget.ImageView, val layoutKey: String, val previewKey: String, val defaultFileName: String)
        val entries = withContext(Dispatchers.Main) {
            listOfNotNull(
                soloPreviewImage?.let { Entry(it, "single", KEY_SOLO_PREVIEW, "solo.png") },
                classic4PreviewImage?.let { Entry(it, "2x2", KEY_CLASSIC4_PREVIEW, "classic.png") },
                trioPreviewImage?.let { Entry(it, "trio", KEY_TRIO_PREVIEW, "trio.png") },
                twinStripPreviewImage?.let { Entry(it, "4x2", KEY_TWINSTRIP_PREVIEW, "twin.png") }
            )
        }
        val results = withContext(Dispatchers.IO) {
            entries.map { entry ->
                val previewPath = layoutPreviewImagesPrefs.getString(entry.previewKey, null)
                val bitmap = if (previewPath != null && File(previewPath).exists()) {
                    try { BitmapFactory.decodeFile(previewPath) } catch (e: Exception) { null }
                } else loadDefaultImageFromAssets(entry.defaultFileName)
                Triple(entry.imageView, entry.layoutKey, bitmap)
            }
        }
        withContext(Dispatchers.Main) {
            results.forEach { (imageView, layoutKey, bitmap) ->
                if (bitmap != null) {
                    imageView.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    imageView.setImageBitmap(bitmap)
                    imageView.visibility = android.view.View.VISIBLE
                    imageView.post {
                        if (imageView.width > 0 && imageView.height > 0) {
                            imageView.scaleType = android.widget.ImageView.ScaleType.MATRIX
                            applyPositionOffsetToPreviewImage(layoutKey, imageView)
                        } else {
                            imageView.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                                override fun onGlobalLayout() {
                                    imageView.viewTreeObserver.removeOnGlobalLayoutListener(this)
                                    imageView.scaleType = android.widget.ImageView.ScaleType.MATRIX
                                    applyPositionOffsetToPreviewImage(layoutKey, imageView)
                                }
                            })
                        }
                    }
                }
            }
        }
    }
    
    private fun loadPreviewImages() {
        loadPreviewImageWithOffset("single", soloPreviewImage, KEY_SOLO_PREVIEW, "solo.png")
        loadPreviewImageWithOffset("2x2", classic4PreviewImage, KEY_CLASSIC4_PREVIEW, "classic.png")
        loadPreviewImageWithOffset("trio", trioPreviewImage, KEY_TRIO_PREVIEW, "trio.png")
        loadPreviewImageWithOffset("4x2", twinStripPreviewImage, KEY_TWINSTRIP_PREVIEW, "twin.png")
    }
    
    private fun loadPreviewImageWithOffset(layoutKey: String, imageView: android.widget.ImageView?, previewKey: String, defaultFileName: String) {
        if (imageView == null) {
            // ImageView doesn't exist in current layout combination, skip
            return
        }
        
        // Load image
        val previewPath = layoutPreviewImagesPrefs.getString(previewKey, null)
        val bitmap = if (previewPath != null && File(previewPath).exists()) {
            try {
                BitmapFactory.decodeFile(previewPath)
            } catch (e: Exception) {
                null
            }
        } else {
            loadDefaultImageFromAssets(defaultFileName)
        }
        
        if (bitmap != null) {
            // Set initial scale type to FIT_CENTER to ensure image displays correctly
            imageView.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            imageView.setImageBitmap(bitmap)
            imageView.visibility = android.view.View.VISIBLE
            
            // Use post to ensure view is measured, then apply transformation
            imageView.post {
                // Check if view is laid out now
                if (imageView.width > 0 && imageView.height > 0) {
                    // View is laid out, switch to MATRIX and apply transformation
                    imageView.scaleType = android.widget.ImageView.ScaleType.MATRIX
                    applyPositionOffsetToPreviewImage(layoutKey, imageView)
                } else {
                    // Still not laid out, wait for layout
                    imageView.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                        override fun onGlobalLayout() {
                            imageView.viewTreeObserver.removeOnGlobalLayoutListener(this)
                            imageView.scaleType = android.widget.ImageView.ScaleType.MATRIX
                            applyPositionOffsetToPreviewImage(layoutKey, imageView)
                        }
                    })
                }
            }
        }
    }
    
    private fun applyPositionOffsetToPreviewImage(layoutKey: String, imageView: android.widget.ImageView) {
        val isCanonChooserPreviewPosition = canonPreviewPositionLayoutKeyRegex.matches(layoutKey)
        val positionCombo =
            if (isCanonChooserPreviewPosition) CANON_SELPHY_PREVIEW_COMBO else layoutCombination
        val numQuadrants = when {
            isCanonChooserPreviewPosition -> 1
            layoutKey == "single" -> 1
            layoutKey == "2x2" -> 4
            layoutKey == "trio" -> 3
            layoutKey == "4x2" -> 4
            else -> 1
        }
        
        // Get position offsets for all quadrants - include layout combination
        var totalOffsetX = 0f
        var totalOffsetY = 0f
        var validOffsets = 0
        
        for (i in 1..numQuadrants) {
            val positionKey = "${KEY_QUADRANT_POSITION_PREFIX}${positionCombo}_${layoutKey}_${i}"
            val offsetXPercent = quadrantPositionsPrefs.getFloat("${positionKey}_x", 0f)
            val offsetYPercent = quadrantPositionsPrefs.getFloat("${positionKey}_y", 0f)
            
            if (offsetXPercent != 0f || offsetYPercent != 0f) {
                totalOffsetX += offsetXPercent
                totalOffsetY += offsetYPercent
                validOffsets++
            }
        }
        
        if (validOffsets > 0) {
            // Use average offset for preview display (since preview shows entire layout)
            val avgOffsetX = totalOffsetX / validOffsets
            val avgOffsetY = totalOffsetY / validOffsets
            
            // Get image view dimensions
            val viewWidth = imageView.width.toFloat()
            val viewHeight = imageView.height.toFloat()
            
            if (viewWidth > 0 && viewHeight > 0) {
                // Convert percentage offset to pixels
                val offsetX = avgOffsetX * viewWidth
                val offsetY = avgOffsetY * viewHeight
                
                // Apply matrix transformation
                val matrix = android.graphics.Matrix()
                
                // Get current drawable bounds
                val drawable = imageView.drawable
                if (drawable != null) {
                    val drawableWidth = drawable.intrinsicWidth.toFloat()
                    val drawableHeight = drawable.intrinsicHeight.toFloat()
                    
                    if (drawableWidth > 0 && drawableHeight > 0) {
                        // Calculate scale to fit
                        val scaleX = viewWidth / drawableWidth
                        val scaleY = viewHeight / drawableHeight
                        val scale = min(scaleX, scaleY)
                        
                        // Center the image
                        val scaledWidth = drawableWidth * scale
                        val scaledHeight = drawableHeight * scale
                        val dx = (viewWidth - scaledWidth) / 2f
                        val dy = (viewHeight - scaledHeight) / 2f
                        
                        // Apply scale, translation, and offset
                        matrix.setScale(scale, scale)
                        matrix.postTranslate(dx, dy)
                        matrix.postTranslate(offsetX, offsetY)

                        imageView.scaleType = android.widget.ImageView.ScaleType.MATRIX
                        imageView.imageMatrix = matrix
                    }
                }
            }
        } else {
            // No offsets, use default center fit
            imageView.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
    }
    
    private fun showChooseLayoutImagesDialog() {
        if (usingPhotoChooser) {
            showCanonSelphyPreviewImagesDialog()
            return
        }
        val layouts = listOf("Solo", "Classic 4", "Trio", "Twin Strip")
        val layoutKeys = listOf("solo", "classic4", "trio", "twinstrip")
        
        AlertDialog.Builder(this)
            .setTitle("Edit Layout Preview Images")
            .setItems(layouts.toTypedArray()) { _, which ->
                showLayoutEditDialog(layoutKeys[which], layouts[which])
            }
            .setPositiveButton("Use Default") { _, _ ->
                // Restore all layout images to defaults
                useDefaultPreviewImage("solo")
                useDefaultPreviewImage("classic4")
                useDefaultPreviewImage("trio")
                useDefaultPreviewImage("twinstrip")
                Toast.makeText(this, "All layout images restored to defaults", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun canonSelphyPreviewPrefsKey(layoutId: Int): String = "canon_selphy_preview_$layoutId"

    private fun canonSelphyPreviewRawPrefsKey(layoutId: Int): String = "canon_selphy_preview_raw_$layoutId"

    private fun isCanonSelphyPreviewRaw(layoutId: Int): Boolean =
        layoutPreviewImagesPrefs.getBoolean(canonSelphyPreviewRawPrefsKey(layoutId), false)

    private fun setCanonSelphyPreviewRaw(layoutId: Int, raw: Boolean) {
        layoutPreviewImagesPrefs.edit().putBoolean(canonSelphyPreviewRawPrefsKey(layoutId), raw).apply()
    }

    /** Default asset files in `assets/` (replace with your artwork). */
    private fun canonSelphyDefaultPreviewAssetFile(layoutId: Int): String? =
        CanonSelphyLayoutRegistry.chooserDefaultPreviewAssetFile(layoutId)

    private fun showCanonSelphyPreviewImagesDialog() {
        val entries = CanonSelphyLayoutRegistry.selectedChooserEntries(this)
        val ids = entries.map { it.id }
        val labels = entries.map { CanonSelphyLayoutRegistry.chooserDisplayLabel(this, it.id) }
        AlertDialog.Builder(this)
            .setTitle(R.string.canon_selphy_preview_images_title)
            .setItems(labels.toTypedArray()) { _, which ->
                val layoutId = ids[which]
                showCanonSelphyPreviewEditDialog(layoutId, labels[which])
            }
            .setPositiveButton(R.string.canon_selphy_preview_use_all_defaults) { _, _ ->
                useDefaultAllCanonSelphyPreviewImages()
            }
            .setNeutralButton(R.string.canon_selphy_preview_use_all_raw) { _, _ ->
                useRawAllCanonSelphyPreviewImages()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCanonSelphyPreviewEditDialog(layoutId: Int, layoutName: String) {
        val prefsKey = canonSelphyPreviewPrefsKey(layoutId)
        val existingPath = layoutPreviewImagesPrefs.getString(prefsKey, null)
        val layoutEditKey = "selphy_$layoutId"
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        options.add("Edit")
        actions.add {
            currentEditLayoutKey = layoutEditKey
            openGalleryForPreviewUpload()
        }

        options.add("Use Default")
        actions.add {
            useDefaultCanonSelphyPreviewImage(layoutId)
        }

        options.add(
            if (isCanonSelphyPreviewRaw(layoutId)) {
                getString(R.string.canon_selphy_preview_raw_on)
            } else {
                getString(R.string.canon_selphy_preview_raw)
            },
        )
        actions.add {
            useRawCanonSelphyPreviewImage(layoutId)
        }

        if (CanonSelphyLayoutRegistry.isCustomLayoutId(layoutId) || isCanonSelphyPreviewRaw(layoutId)) {
            options.add(getString(R.string.canon_selphy_preview_label_font))
            actions.add {
                showCanonSelphyChooserLabelFontDialog(layoutId, layoutName)
            }
        }

        if (existingPath != null && File(existingPath).exists()) {
            options.add("Preview")
            actions.add {
                showImagePreviewDialog(existingPath, layoutName)
            }
            options.add("Remove")
            actions.add {
                removeCanonSelphyPreviewImage(layoutId)
            }
        }

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.canon_selphy_preview_image_dialog_title, layoutName))
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCanonSelphyChooserLabelFontDialog(layoutId: Int, layoutName: String) {
        var family = readCanonSelphyChooserLabelFont(layoutId)
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }
        val allFonts = availableChooserLabelFonts(family).sortedBy { it.first.lowercase(Locale.US) }
        val displayNames = allFonts.map { it.first }.toTypedArray()
        val storageKeys = allFonts.map { it.second }.toTypedArray()
        val preview = TextView(this).apply {
            text = layoutName.uppercase(Locale.US)
            textSize = 18f
            setTextColor(Color.BLACK)
            typeface = Typeface.create(typefaceFromChooserLabelFamily(family), Typeface.BOLD)
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        container.addView(preview)
        val input = AutoCompleteTextView(this).apply {
            setText(
                when {
                    family.startsWith("file:") -> "Custom: ${File(family.removePrefix("file:")).name}"
                    else -> allFonts.find { it.second == family }?.first ?: family
                },
            )
            hint = getString(R.string.canon_selphy_preview_label_font_hint)
            threshold = 0
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            setDropDownHeight((320 * density).toInt())
            setAdapter(ArrayAdapter(this@PhotoModeSelectionActivity, android.R.layout.simple_dropdown_item_1line, displayNames))
            setOnFocusChangeListener { _, hasFocus -> if (hasFocus) post { showDropDown() } }
            setOnClickListener { post { showDropDown() } }
            setOnItemClickListener { _, _, position, _ ->
                family = storageKeys[position]
                preview.typeface = Typeface.create(typefaceFromChooserLabelFamily(family), Typeface.BOLD)
            }
        }
        container.addView(input)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.canon_selphy_preview_label_font_title, layoutName))
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val typed = input.text?.toString()?.trim().orEmpty()
                val matched = allFonts.find { it.first.equals(typed, ignoreCase = true) }
                if (matched != null) family = matched.second
                writeCanonSelphyChooserLabelFont(layoutId, family)
                refreshCanonSelphyChooserThumbnailBitmaps()
                Toast.makeText(this, R.string.canon_selphy_preview_label_font_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun useDefaultAllCanonSelphyPreviewImages() {
        val ed = layoutPreviewImagesPrefs.edit()
        for (id in CanonSelphyLayoutRegistry.selectedChooserEntries(this).map { it.id }) {
            ed.remove(canonSelphyPreviewPrefsKey(id))
            ed.putBoolean(canonSelphyPreviewRawPrefsKey(id), false)
        }
        ed.apply()
        if (findViewById<View?>(R.id.canonSelphyGrid) != null) {
            refreshCanonSelphyChooserTiles()
        }
        Toast.makeText(this, R.string.canon_selphy_preview_all_defaults, Toast.LENGTH_SHORT).show()
    }

    private fun useRawAllCanonSelphyPreviewImages() {
        val ed = layoutPreviewImagesPrefs.edit()
        for (id in CanonSelphyLayoutRegistry.selectedChooserEntries(this).map { it.id }) {
            ed.putBoolean(canonSelphyPreviewRawPrefsKey(id), true)
        }
        ed.apply()
        if (findViewById<View?>(R.id.canonSelphyGrid) != null) {
            refreshCanonSelphyChooserTiles()
        }
        Toast.makeText(this, R.string.canon_selphy_preview_all_raw, Toast.LENGTH_SHORT).show()
    }

    private fun useDefaultCanonSelphyPreviewImage(layoutId: Int) {
        setCanonSelphyPreviewRaw(layoutId, false)
        clearCanonSelphyPreviewStoredPath(layoutId)
        Toast.makeText(this, R.string.canon_selphy_preview_default_restored, Toast.LENGTH_SHORT).show()
    }

    private fun useRawCanonSelphyPreviewImage(layoutId: Int) {
        setCanonSelphyPreviewRaw(layoutId, true)
        if (findViewById<View?>(R.id.canonSelphyGrid) != null) {
            refreshCanonSelphyChooserTiles()
        }
        Toast.makeText(this, R.string.canon_selphy_preview_raw_enabled, Toast.LENGTH_SHORT).show()
    }

    private fun removeCanonSelphyPreviewImage(layoutId: Int) {
        clearCanonSelphyPreviewStoredPath(layoutId)
        Toast.makeText(this, R.string.canon_selphy_preview_removed, Toast.LENGTH_SHORT).show()
    }

    private fun clearCanonSelphyPreviewStoredPath(layoutId: Int) {
        layoutPreviewImagesPrefs.edit().remove(canonSelphyPreviewPrefsKey(layoutId)).apply()
        if (findViewById<View?>(R.id.canonSelphyGrid) != null) {
            refreshCanonSelphyChooserTiles()
        }
    }
    
    private fun showLayoutEditDialog(layoutKey: String, layoutName: String) {
        val key = when (layoutKey) {
            "solo" -> KEY_SOLO_PREVIEW
            "classic4" -> KEY_CLASSIC4_PREVIEW
            "trio" -> KEY_TRIO_PREVIEW
            "twinstrip" -> KEY_TWINSTRIP_PREVIEW
            else -> ""
        }
        
        val existingPath = layoutPreviewImagesPrefs.getString(key, null)
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        
        // Always show Edit option (upload or replace)
        options.add("Edit")
        actions.add {
            currentEditLayoutKey = layoutKey
            openGalleryForPreviewUpload()
        }
        
        // Always show Use Default option
        options.add("Use Default")
        actions.add {
            useDefaultPreviewImage(layoutKey)
        }
        
        if (existingPath != null && File(existingPath).exists()) {
            // Show preview option if custom image exists
            options.add("Preview")
            actions.add {
                showImagePreviewDialog(existingPath, layoutName)
            }
            // Show remove option if custom image exists
            options.add("Remove")
            actions.add {
                removePreviewImage(layoutKey)
            }
        }
        
        AlertDialog.Builder(this)
            .setTitle("$layoutName - Preview Image")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun useDefaultPreviewImage(layoutKey: String) {
        val key = when (layoutKey) {
            "solo" -> KEY_SOLO_PREVIEW
            "classic4" -> KEY_CLASSIC4_PREVIEW
            "trio" -> KEY_TRIO_PREVIEW
            "twinstrip" -> KEY_TWINSTRIP_PREVIEW
            else -> ""
        }
        
        val defaultFileName = when (layoutKey) {
            "solo" -> "solo.png"
            "classic4" -> "classic.png"
            "trio" -> "trio.png"
            "twinstrip" -> "twin.png"
            else -> ""
        }
        
        // Remove custom image path
        layoutPreviewImagesPrefs.edit().remove(key).apply()
        
        // Reload preview image with offsets
        when (layoutKey) {
            "solo" -> loadPreviewImageWithOffset("single", soloPreviewImage, KEY_SOLO_PREVIEW, "solo.png")
            "classic4" -> loadPreviewImageWithOffset("2x2", classic4PreviewImage, KEY_CLASSIC4_PREVIEW, "classic.png")
            "trio" -> loadPreviewImageWithOffset("trio", trioPreviewImage, KEY_TRIO_PREVIEW, "trio.png")
            "twinstrip" -> loadPreviewImageWithOffset("4x2", twinStripPreviewImage, KEY_TWINSTRIP_PREVIEW, "twin.png")
        }
        Toast.makeText(this, "Default image restored", Toast.LENGTH_SHORT).show()
    }
    
    private fun showImagePreviewDialog(imagePath: String, layoutName: String) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try { BitmapFactory.decodeFile(imagePath) } catch (e: Exception) { null }
            }
            withContext(Dispatchers.Main) {
                if (bitmap == null) {
                    Toast.makeText(this@PhotoModeSelectionActivity, "Error loading image", Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                val dialogView = android.view.LayoutInflater.from(this@PhotoModeSelectionActivity).inflate(R.layout.dialog_image_preview, null)
                val previewImageView = dialogView.findViewById<android.widget.ImageView>(R.id.previewImageView)
                previewImageView.setImageBitmap(bitmap)
                AlertDialog.Builder(this@PhotoModeSelectionActivity)
                    .setTitle("$layoutName - Preview")
                    .setView(dialogView)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }
    
    private fun removePreviewImage(layoutKey: String) {
        val key = when (layoutKey) {
            "solo" -> KEY_SOLO_PREVIEW
            "classic4" -> KEY_CLASSIC4_PREVIEW
            "trio" -> KEY_TRIO_PREVIEW
            "twinstrip" -> KEY_TWINSTRIP_PREVIEW
            else -> ""
        }
        
        layoutPreviewImagesPrefs.edit().remove(key).apply()
        
        // Load default image from assets after removing custom image
        val defaultFileName = when (layoutKey) {
            "solo" -> "solo.png"
            "classic4" -> "classic.png"
            "trio" -> "trio.png"
            "twinstrip" -> "twin.png"
            else -> ""
        }
        
        // Reload preview image with offsets
        when (layoutKey) {
            "solo" -> loadPreviewImageWithOffset("single", soloPreviewImage, KEY_SOLO_PREVIEW, "solo.png")
            "classic4" -> loadPreviewImageWithOffset("2x2", classic4PreviewImage, KEY_CLASSIC4_PREVIEW, "classic.png")
            "trio" -> loadPreviewImageWithOffset("trio", trioPreviewImage, KEY_TRIO_PREVIEW, "trio.png")
            "twinstrip" -> loadPreviewImageWithOffset("4x2", twinStripPreviewImage, KEY_TWINSTRIP_PREVIEW, "twin.png")
        }
        Toast.makeText(this, "Custom image removed, default restored", Toast.LENGTH_SHORT).show()
    }
    
    private fun openGalleryForPreviewUpload() {
        val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        startActivityForResult(intent, 1004)
    }
    
    private fun savePreviewImage(bitmap: android.graphics.Bitmap, layoutKey: String): String? {
        val path = savePreviewImageToStorage(bitmap, layoutKey) ?: return null
        when {
            layoutKey.startsWith("selphy_") -> {
                if (findViewById<View?>(R.id.canonSelphyGrid) != null) refreshCanonSelphyChooserTiles()
            }
            layoutKey == "solo" -> loadPreviewImageWithOffset("single", soloPreviewImage, KEY_SOLO_PREVIEW, "solo.png")
            layoutKey == "classic4" -> loadPreviewImageWithOffset("2x2", classic4PreviewImage, KEY_CLASSIC4_PREVIEW, "classic.png")
            layoutKey == "trio" -> loadPreviewImageWithOffset("trio", trioPreviewImage, KEY_TRIO_PREVIEW, "trio.png")
            layoutKey == "twinstrip" -> loadPreviewImageWithOffset("4x2", twinStripPreviewImage, KEY_TWINSTRIP_PREVIEW, "twin.png")
        }
        return path
    }
    
    private fun savePreviewImageToStorage(bitmap: android.graphics.Bitmap, layoutKey: String): String? {
        return try {
            val safeKeyPart = layoutKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val fileName = "layout_preview_${safeKeyPart}_${System.currentTimeMillis()}.png"
            val file = File(filesDir, fileName)
            val fos = FileOutputStream(file)
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
            fos.close()
            val prefsKey = when (layoutKey) {
                "solo" -> KEY_SOLO_PREVIEW
                "classic4" -> KEY_CLASSIC4_PREVIEW
                "trio" -> KEY_TRIO_PREVIEW
                "twinstrip" -> KEY_TWINSTRIP_PREVIEW
                else -> if (layoutKey.startsWith("selphy_")) {
                    val id = layoutKey.removePrefix("selphy_").toIntOrNull() ?: return null
                    layoutPreviewImagesPrefs.edit()
                        .putBoolean(canonSelphyPreviewRawPrefsKey(id), false)
                        .apply()
                    canonSelphyPreviewPrefsKey(id)
                } else {
                    return null
                }
            }
            layoutPreviewImagesPrefs.edit().putString(prefsKey, file.absolutePath).apply()
            file.absolutePath
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
    }
    
    private fun showRepositionQuadrantsDialog() {
        val layouts = listOf("Solo", "Classic 4", "Trio", "Twin Strip")
        // Use normalized layout keys that match PhotoPreviewActivity
        val layoutKeys = listOf("single", "2x2", "trio", "4x2")
        
        AlertDialog.Builder(this)
            .setTitle("Reposition Quadrant Images")
            .setItems(layouts.toTypedArray()) { _, which ->
                showQuadrantSelectionDialog(layoutKeys[which], layouts[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    
    private fun showQuadrantSelectionDialog(layoutKey: String, layoutName: String) {
        // Normalize layout key (classic4 -> 2x2 to match PhotoPreviewActivity)
        val normalizedLayoutKey = if (layoutKey == "classic4") "2x2" else layoutKey
        
        // For solo, classic4, trio, and twin strip - show single reposition dialog (like solo)
        // Find first available image (uploaded or default)
        var imagePath: String? = null
        var isUploaded = false
        
        // Try to find an uploaded image first (check first quadrant)
        val uploadedKey1 = "${KEY_UPLOADED_IMAGE_PREFIX}${layoutKey}_1"
        val uploadedKey2 = "${KEY_UPLOADED_IMAGE_PREFIX}${normalizedLayoutKey}_1"
        
        imagePath = uploadedImagesPrefs.getString(uploadedKey1, null)
        if (imagePath == null || !File(imagePath).exists()) {
            imagePath = uploadedImagesPrefs.getString(uploadedKey2, null)
        }
        
        if (imagePath != null && File(imagePath).exists()) {
            isUploaded = true
        } else {
            // Use default/preview image if no uploaded image exists
            val previewKey = when (normalizedLayoutKey) {
                "single" -> KEY_SOLO_PREVIEW
                "2x2" -> KEY_CLASSIC4_PREVIEW
                "trio" -> KEY_TRIO_PREVIEW
                "4x2" -> KEY_TWINSTRIP_PREVIEW
                else -> ""
            }
            imagePath = layoutPreviewImagesPrefs.getString(previewKey, null)
            isUploaded = false
        }
        
        // Show reposition dialog for all quadrants at once (applies to all)
        showRepositionImageDialog(normalizedLayoutKey, 1, imagePath, isUploaded, true)
    }
    
    private fun showRepositionImageDialog(layoutKey: String, quadrantNumber: Int, imagePath: String?, isUploaded: Boolean, applyToAllQuadrants: Boolean = false) {
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                if (isUploaded && imagePath != null) {
                    try { BitmapFactory.decodeFile(imagePath) } catch (e: Exception) { null }
                } else {
                    val previewKey = when (layoutKey) {
                        "single" -> KEY_SOLO_PREVIEW
                        "2x2" -> KEY_CLASSIC4_PREVIEW
                        "trio" -> KEY_TRIO_PREVIEW
                        "4x2" -> KEY_TWINSTRIP_PREVIEW
                        else -> ""
                    }
                    val previewImagePath = layoutPreviewImagesPrefs.getString(previewKey, null)
                    if (previewImagePath != null && File(previewImagePath).exists()) {
                        try { BitmapFactory.decodeFile(previewImagePath) } catch (e: Exception) { null }
                    } else {
                        val defaultFileName = when (layoutKey) {
                            "single" -> "solo.png"
                            "2x2" -> "classic.png"
                            "trio" -> "trio.png"
                            "4x2" -> "twin.png"
                            else -> null
                        }
                        defaultFileName?.let { loadDefaultImageFromAssets(it) }
                    }
                }
            }
            if (bitmap == null) {
                withContext(Dispatchers.Main) { Toast.makeText(this@PhotoModeSelectionActivity, "Error loading image", Toast.LENGTH_SHORT).show() }
                return@launch
            }
            withContext(Dispatchers.Main) { showRepositionImageDialogWithBitmap(bitmap, layoutKey, quadrantNumber, applyToAllQuadrants) }
        }
    }
    
    private fun showRepositionImageDialogWithBitmap(bitmap: android.graphics.Bitmap, layoutKey: String, quadrantNumber: Int, applyToAllQuadrants: Boolean) {
        val dialogView = android.view.LayoutInflater.from(this).inflate(R.layout.dialog_reposition_image, null)
        val quadrantContainer = dialogView.findViewById<android.widget.FrameLayout>(R.id.quadrantContainer)
        val draggableImageView = dialogView.findViewById<android.widget.ImageView>(R.id.draggableImageView)
        val resetButton = dialogView.findViewById<android.widget.Button>(R.id.resetPositionButton)
        val saveButton = dialogView.findViewById<android.widget.Button>(R.id.savePositionButton)
        val prefsCombo =
            if (canonPreviewPositionLayoutKeyRegex.matches(layoutKey)) CANON_SELPHY_PREVIEW_COMBO else layoutCombination
        
        // Calculate container dimensions
        val containerWidth = resources.displayMetrics.widthPixels - 64 // Account for padding
        val containerHeight = 400.dpToPx()
        val containerAspect = containerWidth.toFloat() / containerHeight.toFloat()
        
        // For layouts with multiple quadrants (trio, 4x2, 2x2), show full preview image
        // For solo, use quadrant aspect ratio
        val targetAspect = when {
            canonPreviewPositionLayoutKeyRegex.matches(layoutKey) ->
                bitmap.width.toFloat().coerceAtLeast(1f) / bitmap.height.toFloat().coerceAtLeast(1f)
            layoutKey == "single" -> 8f / 11f
            layoutKey == "trio" || layoutKey == "4x2" || layoutKey == "2x2" -> {
                // Use the actual image aspect ratio to show full preview
                bitmap.width.toFloat() / bitmap.height.toFloat()
            }
            else -> 1f / 1f
        }
        
        // Calculate image size within container (maintain aspect ratio)
        val imageWidth: Int
        val imageHeight: Int
        
        val imageAspect = bitmap.width.toFloat() / bitmap.height.toFloat()
        
        if (imageAspect > containerAspect) {
            // Image is wider than container - fit to width
            imageWidth = containerWidth
            imageHeight = (containerWidth / imageAspect).toInt()
        } else {
            // Image is taller than container - fit to height
            imageHeight = containerHeight
            imageWidth = (containerHeight * imageAspect).toInt()
        }
        
        // Scale bitmap to fit container (don't crop, show full image)
        val scaledBitmap = android.graphics.Bitmap.createScaledBitmap(
            bitmap,
            imageWidth,
            imageHeight,
            true
        )
        
        // Use scaled dimensions for positioning
        val quadrantWidth = imageWidth
        val quadrantHeight = imageHeight
        
        // Set up image view with matrix for positioning
        draggableImageView.setImageBitmap(scaledBitmap)
        draggableImageView.layoutParams = android.widget.FrameLayout.LayoutParams(
            quadrantWidth,
            quadrantHeight
        )
        
        // Load saved position offset (as percentages) - include layout combination
        val positionKey = "${KEY_QUADRANT_POSITION_PREFIX}${prefsCombo}_${layoutKey}_${quadrantNumber}"
        val savedOffsetXPercent = quadrantPositionsPrefs.getFloat("${positionKey}_x", 0f)
        val savedOffsetYPercent = quadrantPositionsPrefs.getFloat("${positionKey}_y", 0f)
        
        // Set initial position after view is laid out
        val viewTreeObserver = draggableImageView.viewTreeObserver
        viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                draggableImageView.viewTreeObserver.removeOnGlobalLayoutListener(this)
                
                // Convert percentages back to pixels for dialog display
                val savedOffsetX = savedOffsetXPercent * quadrantWidth
                val savedOffsetY = savedOffsetYPercent * quadrantHeight
                
                val matrix = android.graphics.Matrix()
                matrix.setTranslate(savedOffsetX, savedOffsetY)
                draggableImageView.imageMatrix = matrix
                
                // Update live preview with initial position
                updateLivePreview(layoutKey, savedOffsetX, savedOffsetY, quadrantWidth, quadrantHeight, applyToAllQuadrants)
            }
        })
        
        // Touch handling for dragging
        var lastX = 0f
        var lastY = 0f
        var isDragging = false
        
        draggableImageView.setOnTouchListener { view, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    isDragging = true
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (isDragging) {
                        val deltaX = event.rawX - lastX
                        val deltaY = event.rawY - lastY
                        
                        val currentMatrix = android.graphics.Matrix()
                        draggableImageView.imageMatrix?.let { currentMatrix.set(it) }
                        
                        val values = FloatArray(9)
                        currentMatrix.getValues(values)
                        val currentX = values[android.graphics.Matrix.MTRANS_X]
                        val currentY = values[android.graphics.Matrix.MTRANS_Y]
                        
                        // Calculate bounds - allow unlimited movement in all directions
                        val containerW = quadrantContainer.width.toFloat()
                        val containerH = quadrantContainer.height.toFloat()
                        
                        // For all layouts, allow unlimited movement in all directions
                        // Use very large bounds to allow free movement up, down, left, right
                        val maxMovementX = quadrantWidth * 2.0f // Allow 2x image width movement in both directions
                        val maxMovementY = quadrantHeight * 2.0f // Allow 2x image height movement in both directions
                        
                        // Allow movement in all directions (negative and positive) with generous bounds
                        val newX = (currentX + deltaX).coerceIn(-maxMovementX, maxMovementX)
                        val newY = (currentY + deltaY).coerceIn(-maxMovementY, maxMovementY)
                        
                        currentMatrix.setTranslate(newX, newY)
                        draggableImageView.imageMatrix = currentMatrix
                        
                        // Update live preview on layout selection screen
                        updateLivePreview(layoutKey, newX, newY, quadrantWidth, quadrantHeight, applyToAllQuadrants)
                        
                        lastX = event.rawX
                        lastY = event.rawY
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    true
                }
                else -> false
            }
        }
        
        // Save button
        var dialog: AlertDialog? = null
        saveButton.setOnClickListener {
            val values = FloatArray(9)
            draggableImageView.imageMatrix?.getValues(values)
            val offsetX = values[android.graphics.Matrix.MTRANS_X]
            val offsetY = values[android.graphics.Matrix.MTRANS_Y]
            
            // Store offset as percentage of quadrant size for scaling across different resolutions
            val offsetXPercent = if (quadrantWidth > 0) offsetX / quadrantWidth else 0f
            val offsetYPercent = if (quadrantHeight > 0) offsetY / quadrantHeight else 0f
            
            // Save position offsets (as percentages)
            val editor = quadrantPositionsPrefs.edit()
            
            if (applyToAllQuadrants) {
                // Apply same offset to all quadrants in this layout
                val numQuadrants = when {
                    canonPreviewPositionLayoutKeyRegex.matches(layoutKey) -> 1
                    layoutKey == "single" -> 1
                    layoutKey == "2x2" -> 4
                    layoutKey == "trio" -> 3
                    layoutKey == "4x2" -> 4
                    else -> 1
                }
                
                for (i in 1..numQuadrants) {
                    val key = "${KEY_QUADRANT_POSITION_PREFIX}${prefsCombo}_${layoutKey}_${i}"
                    editor.putFloat("${key}_x", offsetXPercent)
                    editor.putFloat("${key}_y", offsetYPercent)
                }
                
                val layoutName = when {
                    canonPreviewPositionLayoutKeyRegex.matches(layoutKey) -> {
                        val tid = layoutKey.removePrefix("tid").toIntOrNull()
                        tid?.let { CanonSelphyLayoutRegistry.chooserDisplayLabel(this@PhotoModeSelectionActivity, it) }
                            ?: layoutKey
                    }
                    layoutKey == "single" -> "Solo"
                    layoutKey == "2x2" -> "Classic 4"
                    layoutKey == "trio" -> "Trio"
                    layoutKey == "4x2" -> "Twin Strip"
                    else -> ""
                }
                Toast.makeText(this, "Position saved for all quadrants in $layoutName", Toast.LENGTH_SHORT).show()
            } else {
                // Save for single quadrant only - include layout combination
                val singlePositionKey = "${KEY_QUADRANT_POSITION_PREFIX}${prefsCombo}_${layoutKey}_${quadrantNumber}"
                editor.putFloat("${singlePositionKey}_x", offsetXPercent)
                editor.putFloat("${singlePositionKey}_y", offsetYPercent)
                Toast.makeText(this, "Position saved for quadrant $quadrantNumber", Toast.LENGTH_SHORT).show()
            }
            
            editor.apply()
            dialog?.dismiss()
        }
        
        // Reset button - also reset all if applyToAllQuadrants
        resetButton.setOnClickListener {
            val resetMatrix = android.graphics.Matrix()
            resetMatrix.setTranslate(0f, 0f)
            draggableImageView.imageMatrix = resetMatrix
            
            // Update live preview
            updateLivePreview(layoutKey, 0f, 0f, quadrantWidth, quadrantHeight, applyToAllQuadrants)
            
            // If applying to all quadrants, also reset saved positions
            if (applyToAllQuadrants) {
                val numQuadrants = when {
                    canonPreviewPositionLayoutKeyRegex.matches(layoutKey) -> 1
                    layoutKey == "single" -> 1
                    layoutKey == "2x2" -> 4
                    layoutKey == "trio" -> 3
                    layoutKey == "4x2" -> 4
                    else -> 1
                }
                
                val editor = quadrantPositionsPrefs.edit()
                for (i in 1..numQuadrants) {
                    val key = "${KEY_QUADRANT_POSITION_PREFIX}${prefsCombo}_${layoutKey}_${i}"
                    editor.putFloat("${key}_x", 0f)
                    editor.putFloat("${key}_y", 0f)
                }
                editor.apply()
            }
        }
        
        val dialogTitle = if (applyToAllQuadrants) {
            val layoutName = when {
                canonPreviewPositionLayoutKeyRegex.matches(layoutKey) -> {
                    val tid = layoutKey.removePrefix("tid").toIntOrNull()
                    tid?.let { CanonSelphyLayoutRegistry.chooserDisplayLabel(this@PhotoModeSelectionActivity, it) }
                        ?: layoutKey
                }
                layoutKey == "single" -> "Solo"
                layoutKey == "2x2" -> "Classic 4"
                layoutKey == "trio" -> "Trio"
                layoutKey == "4x2" -> "Twin Strip"
                else -> ""
            }
            "Reposition $layoutName"
        } else {
            "Reposition Quadrant $quadrantNumber"
        }
        
        dialog = AlertDialog.Builder(this)
            .setTitle(dialogTitle)
            .setView(dialogView)
            .setNegativeButton("Cancel", null)
            .create()
        
        // Make dialog background transparent
        dialog?.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog?.show()
    }
    
    private fun cropCenterToAspect(bitmap: android.graphics.Bitmap, targetAspect: Float): android.graphics.Bitmap = BitmapUtils.cropCenterToAspect(bitmap, targetAspect)
    
    private fun Int.dpToPx(): Int {
        return (this * resources.displayMetrics.density).toInt()
    }
    
    @Suppress("UNUSED_PARAMETER")
    private fun updateLivePreview(layoutKey: String, offsetX: Float, offsetY: Float, quadrantWidth: Int, quadrantHeight: Int, applyToAllQuadrants: Boolean) {
        // Convert pixel offset to percentage
        val offsetXPercent = if (quadrantWidth > 0) offsetX / quadrantWidth else 0f
        val offsetYPercent = if (quadrantHeight > 0) offsetY / quadrantHeight else 0f
        
        fun applyPanToPreviewImageView(previewImageView: ImageView) {
            previewImageView.scaleType = ImageView.ScaleType.MATRIX
            previewImageView.post {
                val viewWidth = previewImageView.width.toFloat()
                val viewHeight = previewImageView.height.toFloat()
                
                if (viewWidth > 0 && viewHeight > 0) {
                    val previewOffsetX = offsetXPercent * viewWidth
                    val previewOffsetY = offsetYPercent * viewHeight
                    
                    val drawable = previewImageView.drawable ?: return@post
                    val drawableWidth = drawable.intrinsicWidth.toFloat()
                    val drawableHeight = drawable.intrinsicHeight.toFloat()
                    
                    if (drawableWidth > 0 && drawableHeight > 0) {
                        val scaleX = viewWidth / drawableWidth
                        val scaleY = viewHeight / drawableHeight
                        val scale = min(scaleX, scaleY)
                        
                        val scaledWidth = drawableWidth * scale
                        val scaledHeight = drawableHeight * scale
                        val dx = (viewWidth - scaledWidth) / 2f
                        val dy = (viewHeight - scaledHeight) / 2f
                        
                        val matrix = android.graphics.Matrix()
                        matrix.setScale(scale, scale)
                        matrix.postTranslate(dx, dy)
                        matrix.postTranslate(previewOffsetX, previewOffsetY)
                        
                        previewImageView.imageMatrix = matrix
                        previewImageView.invalidate()
                    }
                }
            }
        }
        
        if (canonPreviewPositionLayoutKeyRegex.matches(layoutKey)) {
            val tid = layoutKey.removePrefix("tid").toIntOrNull() ?: return
            for (slot in 0..3) {
                if (!readCanonSelphyChooserSlotEnabled(slot)) continue
                if (readCanonSelphyChooserSlot(slot) != tid) continue
                val iv = canonChooserSlotUi[slot]?.image ?: continue
                if (iv.visibility != View.VISIBLE) continue
                applyPanToPreviewImageView(iv)
            }
            return
        }
        
        // Thermal receipt chooser previews
        val previewImageView = when (layoutKey) {
            "single" -> soloPreviewImage
            "2x2" -> classic4PreviewImage
            "trio" -> trioPreviewImage
            "4x2" -> twinStripPreviewImage
            else -> null
        }
        
        if (previewImageView != null && previewImageView.visibility == View.VISIBLE) {
            applyPanToPreviewImageView(previewImageView)
        }
    }
}