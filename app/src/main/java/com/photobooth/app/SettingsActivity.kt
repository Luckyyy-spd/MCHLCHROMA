package com.photobooth.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream

class SettingsActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private var pendingLutFilter: CanonSelphyPhotoFilter? = null
    private var pendingReceiptLayoutKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        container = findViewById(R.id.settingsContainer)
        findViewById<Button>(R.id.backButton).setOnClickListener { finish() }
        findViewById<Button>(R.id.exitButton).setOnClickListener { KioskLock.promptExit(this) }
        rebuild()
    }

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    private fun rebuild() {
        container.removeAllViews()
        section("Booth")
        addRow(
            getString(R.string.booth_mode_menu),
            modeSubtitle(),
            modeValue(),
        ) { showModeDialog() }
        if (OperatorSettings.TEST_MODE_AVAILABLE) {
            addSwitchRow(
                getString(R.string.settings_test_mode_title),
                getString(R.string.settings_test_mode_subtitle),
                OperatorSettings.isTestMode(this),
            ) { OperatorSettings.setTestMode(this, it) }
        }
        val waitingUploads = QrUploadQueue.pendingCount(this)
        addRow(
            "Upload queue",
            "Photos behind guest QR codes: progress, errors, retry",
            if (waitingUploads == 0) "All uploaded" else "$waitingUploads waiting",
        ) { startActivity(Intent(this, UploadQueueActivity::class.java)) }
        addRow(
            getString(R.string.settings_idle_title),
            getString(R.string.settings_idle_subtitle),
            idleValue(),
        ) { showIdleTimeoutDialog() }
        addRow(
            getString(R.string.settings_countdown_title),
            getString(R.string.settings_countdown_subtitle),
            countdownValue(),
        ) { showCountdownTimeDialog() }
        addRow(
            getString(R.string.settings_countdown_sound_title),
            getString(R.string.settings_countdown_sound_subtitle),
            CountdownSettings.soundLabel(this, CountdownSettings.soundId(this)),
        ) { showCountdownSoundDialog() }
        addSwitchRow(
            getString(R.string.settings_kiosk_title),
            getString(R.string.settings_kiosk_subtitle),
            OperatorSettings.isKioskLockEnabled(this),
        ) { enabled ->
            OperatorSettings.setKioskLockEnabled(this, enabled)
            if (enabled) {
                KioskLock.clearLockTaskLatch()
                KioskLock.applyLockTask(this)
            } else {
                KioskLock.clearLockTaskLatch()
                try {
                    stopLockTask()
                } catch (_: Exception) {
                }
            }
        }
        addRow(
            getString(R.string.settings_backgrounds_title),
            getString(R.string.settings_backgrounds_subtitle),
        ) { startActivity(Intent(this, DefaultBackgroundEditorActivity::class.java)) }

        section("Photo")
        addRow(
            getString(R.string.settings_photo_quadrants_title),
            getString(R.string.settings_photo_quadrants_subtitle),
        ) {
            PhotoModeSelectionActivity.startAdminEditor(
                this, photo = true, open = PhotoModeSelectionActivity.ADMIN_OPEN_QUADRANTS,
            )
        }
        addRow(
            getString(R.string.settings_templates_title),
            getString(R.string.settings_templates_subtitle),
        ) { startActivity(SelphyTemplateEditorActivity.createIntent(this)) }
        addRow(
            getString(R.string.settings_template_picker_title),
            getString(R.string.settings_template_picker_subtitle),
            templatePickerValue(),
        ) { showTemplatePickerDialog() }
        addRow(
            getString(R.string.settings_filter_picker_title),
            getString(R.string.settings_filter_picker_subtitle),
            filterPickerValue(),
        ) { showFilterPickerDialog() }
        addRow(
            getString(R.string.settings_filters_title),
            getString(R.string.settings_filters_subtitle),
        ) { startActivity(SelphyFilterEditorActivity.createIntent(this)) }
        addSwitchRow(
            getString(R.string.settings_gif_title),
            getString(R.string.settings_gif_subtitle),
            OperatorSettings.isGifEnabled(this),
        ) { OperatorSettings.setGifEnabled(this, it) }
        addSwitchRow(
            getString(R.string.settings_website_gif_title),
            getString(R.string.settings_website_gif_subtitle),
            OperatorSettings.isLoopEnabled(this),
        ) { OperatorSettings.setLoopEnabled(this, it) }

        section("Print photo")
        addRow(
            getString(R.string.settings_print_copies_title),
            getString(R.string.settings_print_copies_subtitle),
            copiesValue(photo = true),
        ) { PrintOperatorDialogs.showEditCopies(this, photo = true) { rebuild() } }
        addRow(
            getString(R.string.photo_printer_scan_title),
            getString(R.string.settings_print_photo_printer_subtitle),
        ) { PrintOperatorDialogs.showPhotoPrinterScan(this) }
        addRow(
            getString(R.string.selphy_direct_title),
            getString(R.string.selphy_direct_subtitle),
            if (SelphyDirectPrint.isEnabled(this)) getString(R.string.settings_print_on) else getString(R.string.settings_print_off),
        ) { PrintOperatorDialogs.showSelphyDirectPrint(this) { rebuild() } }
        addSwitchRow(
            getString(R.string.settings_print_qr_title),
            getString(R.string.settings_print_qr_subtitle),
            PrintOperatorDialogs.qrEnabled(this),
        ) { enabled ->
            PrintOperatorDialogs.setQrEnabled(this, enabled)
            rebuild()
        }
        addRow(
            getString(R.string.settings_print_history_title),
            getString(R.string.settings_print_history_subtitle),
        ) { PrintOperatorDialogs.showPrintCopiesHistory(this, photo = true) }

        section("Receipt")
        addSwitchRow(
            getString(R.string.settings_gif_title),
            getString(R.string.settings_gif_subtitle),
            OperatorSettings.isGifEnabled(this),
        ) { OperatorSettings.setGifEnabled(this, it) }
        addSwitchRow(
            getString(R.string.settings_website_gif_title),
            getString(R.string.settings_website_gif_subtitle),
            OperatorSettings.isLoopEnabled(this),
        ) { OperatorSettings.setLoopEnabled(this, it) }
        addRow(
            getString(R.string.settings_layouts_title),
            getString(R.string.settings_layouts_subtitle),
        ) { showReceiptLayoutsDialog() }
        addRow(
            getString(R.string.settings_receipt_quadrants_title),
            getString(R.string.settings_receipt_quadrants_subtitle),
        ) {
            PhotoModeSelectionActivity.startAdminEditor(
                this, photo = false, open = PhotoModeSelectionActivity.ADMIN_OPEN_QUADRANTS,
            )
        }

        section("Print receipt")
        addRow(
            getString(R.string.settings_print_adjust_title),
            getString(R.string.settings_print_adjust_subtitle),
        ) { PrintOperatorDialogs.showAdjustPrint(this) { rebuild() } }
        addRow(
            getString(R.string.settings_print_footer_title),
            getString(R.string.settings_print_footer_subtitle),
        ) { PrintOperatorDialogs.showFooterEditor(this) }
        addRow(
            getString(R.string.settings_print_header_title),
            getString(R.string.settings_print_header_subtitle),
        ) { PrintOperatorDialogs.showHeaderEditor(this) }
        addRow(
            getString(R.string.settings_print_receipt_printer_title),
            getString(R.string.settings_print_receipt_printer_subtitle),
            receiptPrinterValue(),
        ) { PrintOperatorDialogs.showReceiptPrinter(this) { rebuild() } }
        addSwitchRow(
            getString(R.string.settings_print_qr_title),
            getString(R.string.settings_print_qr_subtitle),
            PrintOperatorDialogs.qrEnabled(this),
        ) { enabled ->
            PrintOperatorDialogs.setQrEnabled(this, enabled)
            rebuild()
        }
        addRow(
            getString(R.string.settings_print_history_title),
            getString(R.string.settings_print_history_subtitle),
        ) { PrintOperatorDialogs.showPrintCopiesHistory(this, photo = false) }

        section("Money")
        addRow(
            getString(R.string.settings_payment_title),
            getString(R.string.settings_payment_subtitle),
        ) { startActivity(Intent(this, VoucherActivity::class.java)) }
        addRow(
            getString(R.string.settings_analytics_title),
            getString(R.string.settings_analytics_subtitle),
        ) { startActivity(Intent(this, AnalyticsActivity::class.java)) }

        section("Security")
        addRow(
            getString(R.string.settings_admin_password_title),
            getString(R.string.settings_admin_password_subtitle),
        ) { changeAdminPassword() }
        addRow(
            getString(R.string.settings_exit_pin_title),
            getString(R.string.settings_exit_pin_subtitle, OperatorSettings.getExitPin(this)),
        ) { changeExitPin() }

        section("About")
        addRow(
            getString(R.string.settings_about_title),
            getString(R.string.settings_about_subtitle),
        ) { showAboutDialog() }
    }

    private fun section(title: String) {
        val view = TextView(this).apply {
            text = title.uppercase()
            textSize = 12f
            setTextColor(0xFF888888.toInt())
            setPadding(4, if (container.childCount == 0) 4 else 22, 4, 8)
        }
        container.addView(view)
    }

    private fun addRow(title: String, subtitle: String, value: String = "", onClick: () -> Unit) {
        val row = LayoutInflater.from(this).inflate(R.layout.item_settings_row, container, false)
        row.findViewById<TextView>(R.id.settingsRowTitle).text = title
        row.findViewById<TextView>(R.id.settingsRowSubtitle).text = subtitle
        row.findViewById<TextView>(R.id.settingsRowValue).text = value
        (row.layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(8)
        row.setOnClickListener { onClick() }
        container.addView(row)
    }

    private fun addSwitchRow(title: String, subtitle: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
        val row = LayoutInflater.from(this).inflate(R.layout.item_settings_row, container, false)
        row.findViewById<TextView>(R.id.settingsRowTitle).text = title
        row.findViewById<TextView>(R.id.settingsRowSubtitle).text = subtitle
        val value = row.findViewById<TextView>(R.id.settingsRowValue)
        value.visibility = View.GONE
        val toggle = Switch(this).apply { isChecked = checked }
        toggle.setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
        (row as LinearLayout).addView(toggle)
        (row.layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(8)
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        container.addView(row)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun modeSubtitle(): String = when (
        PhotoModeSelectionActivity.readBoothMode(getSharedPreferences("BackgroundPrefs", MODE_PRIVATE))
    ) {
        PhotoModeSelectionActivity.BOOTH_MODE_PHOTO -> getString(R.string.booth_mode_photo_only)
        PhotoModeSelectionActivity.BOOTH_MODE_RECEIPT -> getString(R.string.booth_mode_receipt_only)
        else -> getString(R.string.booth_mode_both)
    }

    private fun modeValue(): String = modeSubtitle()

    private fun idleValue(): String {
        val seconds = OperatorSettings.getIdleTimeoutSeconds(this)
        return if (seconds <= 0) getString(R.string.settings_idle_off) else "${seconds}s"
    }

    private fun countdownValue(): String =
        getString(R.string.settings_countdown_seconds, CountdownSettings.durationSeconds(this))

    private fun showCountdownTimeDialog() {
        val presets = intArrayOf(3, 5, 7, 10)
        val labels = presets.map { getString(R.string.settings_countdown_seconds, it) } +
            getString(R.string.settings_countdown_custom)
        val current = CountdownSettings.durationSeconds(this)
        val checked = presets.indexOf(current).takeIf { it >= 0 } ?: presets.size
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_countdown_title)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                if (which >= presets.size) {
                    dialog.dismiss()
                    showCustomCountdownDialog()
                } else {
                    CountdownSettings.setDurationSeconds(this, presets[which])
                    dialog.dismiss()
                    rebuild()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showCustomCountdownDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.settings_countdown_custom_hint)
            setText(CountdownSettings.durationSeconds(this@SettingsActivity).toString())
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_countdown_custom_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val value = input.text?.toString()?.toIntOrNull()
                if (value != null && value in 1..60) {
                    CountdownSettings.setDurationSeconds(this, value)
                    rebuild()
                } else {
                    Toast.makeText(this, R.string.settings_countdown_custom_hint, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showCountdownSoundDialog() {
        val ids = CountdownSettings.SOUND_IDS
        val labels = ids.map { CountdownSettings.soundLabel(this, it) }.toTypedArray()
        val current = CountdownSettings.soundId(this)
        val checked = ids.indexOf(current).takeIf { it >= 0 } ?: 0
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.settings_countdown_sound_title)
            .setSingleChoiceItems(labels, checked) { _, which ->
                val id = ids[which]
                CountdownSettings.setSoundId(this, id)
                CountdownSettings.play(this, id)
            }
            .setPositiveButton(android.R.string.ok) { _, _ -> rebuild() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { CountdownSettings.play(this, CountdownSettings.soundId(this)) }
        dialog.show()
    }

    private fun showIdleTimeoutDialog() {
        val choices = intArrayOf(0, 30, 45, 60, 90, 120, 180)
        val labels = choices.map { sec ->
            if (sec <= 0) getString(R.string.settings_idle_off) else "${sec}s"
        }.toTypedArray()
        val current = OperatorSettings.getIdleTimeoutSeconds(this)
        val checked = choices.indexOf(current).takeIf { it >= 0 } ?: choices.indexOf(90)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_idle_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                OperatorSettings.setIdleTimeoutSeconds(this, choices[which])
                dialog.dismiss()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun templatePickerValue(): String =
        if (OperatorSettings.isTemplatePickerScrollable(this)) {
            getString(R.string.settings_template_picker_scroll)
        } else {
            getString(R.string.settings_template_picker_grid)
        }

    private fun showTemplatePickerDialog() {
        val scrollable = OperatorSettings.isTemplatePickerScrollable(this)
        val labels = arrayOf(
            getString(R.string.settings_template_picker_grid),
            getString(R.string.settings_template_picker_scroll),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_template_picker_title)
            .setSingleChoiceItems(labels, if (scrollable) 1 else 0) { dialog, which ->
                OperatorSettings.setTemplatePickerStyle(
                    this,
                    if (which == 1) OperatorSettings.TEMPLATE_PICKER_SCROLL
                    else OperatorSettings.TEMPLATE_PICKER_GRID,
                )
                dialog.dismiss()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun filterPickerValue(): String =
        if (OperatorSettings.isFilterPickerScrollable(this)) {
            getString(R.string.settings_filter_picker_scroll)
        } else {
            getString(R.string.settings_filter_picker_grid)
        }

    private fun showFilterPickerDialog() {
        val scrollable = OperatorSettings.isFilterPickerScrollable(this)
        val labels = arrayOf(
            getString(R.string.settings_filter_picker_grid),
            getString(R.string.settings_filter_picker_scroll),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_filter_picker_title)
            .setSingleChoiceItems(labels, if (scrollable) 1 else 0) { dialog, which ->
                OperatorSettings.setFilterPickerStyle(
                    this,
                    if (which == 1) OperatorSettings.FILTER_PICKER_SCROLL
                    else OperatorSettings.FILTER_PICKER_GRID,
                )
                dialog.dismiss()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showModeDialog() {
        val boothPrefs = getSharedPreferences("BackgroundPrefs", MODE_PRIVATE)
        val current = PhotoModeSelectionActivity.readBoothMode(boothPrefs)
        val options = arrayOf(
            getString(R.string.booth_mode_photo_only),
            getString(R.string.booth_mode_receipt_only),
            getString(R.string.booth_mode_both),
        )
        val checked = when (current) {
            PhotoModeSelectionActivity.BOOTH_MODE_PHOTO -> 0
            PhotoModeSelectionActivity.BOOTH_MODE_RECEIPT -> 1
            else -> 2
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.booth_mode_dialog_title)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                val mode = when (which) {
                    0 -> PhotoModeSelectionActivity.BOOTH_MODE_PHOTO
                    1 -> PhotoModeSelectionActivity.BOOTH_MODE_RECEIPT
                    else -> PhotoModeSelectionActivity.BOOTH_MODE_BOTH
                }
                PhotoModeSelectionActivity.setBoothMode(boothPrefs, mode)
                dialog.dismiss()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showReceiptLayoutsDialog() {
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
            "Classic 4 + Trio + Twin Strip",
        )
        val values = arrayOf(
            "all", "solo", "classic4", "trio", "twinstrip",
            "solo_classic4", "solo_trio", "solo_twinstrip",
            "classic4_trio", "classic4_twinstrip", "trio_twinstrip",
            "solo_classic4_trio", "solo_classic4_twinstrip", "solo_trio_twinstrip",
            "classic4_trio_twinstrip",
        )
        val prefs = getSharedPreferences("BackgroundPrefs", MODE_PRIVATE)
        val current = prefs.getString(PhotoModeSelectionActivity.KEY_LAYOUT_COMBINATION, "all") ?: "all"
        val checked = values.indexOf(current).takeIf { it >= 0 } ?: 0
        AlertDialog.Builder(this)
            .setTitle(R.string.menu_select_layout_combination)
            .setSingleChoiceItems(combinations, checked) { dialog, which ->
                prefs.edit().putString(PhotoModeSelectionActivity.KEY_LAYOUT_COMBINATION, values[which]).apply()
                Toast.makeText(this, combinations[which], Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private data class ReceiptLayoutPreview(
        val key: String,
        val name: String,
        val prefsKey: String,
    )

    private fun receiptLayoutPreviews(): List<ReceiptLayoutPreview> = listOf(
        ReceiptLayoutPreview("solo", "Solo", PhotoModeSelectionActivity.KEY_SOLO_PREVIEW),
        ReceiptLayoutPreview("classic4", "Classic 4", PhotoModeSelectionActivity.KEY_CLASSIC4_PREVIEW),
        ReceiptLayoutPreview("trio", "Trio", PhotoModeSelectionActivity.KEY_TRIO_PREVIEW),
        ReceiptLayoutPreview("twinstrip", "Twin Strip", PhotoModeSelectionActivity.KEY_TWINSTRIP_PREVIEW),
    )

    private fun receiptPreviewPrefs() =
        getSharedPreferences(PhotoModeSelectionActivity.PREFS_LAYOUT_PREVIEW_IMAGES, MODE_PRIVATE)

    private fun showReceiptQuadrantsDialog() {
        val layouts = receiptLayoutPreviews()
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_receipt_quadrants_title)
            .setItems(layouts.map { it.name }.toTypedArray()) { _, which ->
                showReceiptQuadrantEditDialog(layouts[which])
            }
            .setPositiveButton(R.string.canon_selphy_preview_use_all_defaults) { _, _ ->
                val editor = receiptPreviewPrefs().edit()
                layouts.forEach { editor.remove(it.prefsKey) }
                editor.apply()
                Toast.makeText(this, "All layout images restored to defaults", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showReceiptQuadrantEditDialog(layout: ReceiptLayoutPreview) {
        val existingPath = receiptPreviewPrefs().getString(layout.prefsKey, null)
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        options.add("Edit")
        actions.add {
            pendingReceiptLayoutKey = layout.key
            startActivityForResult(
                Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                REQUEST_PICK_RECEIPT_PREVIEW,
            )
        }
        options.add("Use Default")
        actions.add {
            receiptPreviewPrefs().edit().remove(layout.prefsKey).apply()
            Toast.makeText(this, "Default image restored", Toast.LENGTH_SHORT).show()
        }
        if (existingPath != null && File(existingPath).exists()) {
            options.add("Preview")
            actions.add { showReceiptImagePreview(existingPath, layout.name) }
            options.add("Remove")
            actions.add {
                receiptPreviewPrefs().edit().remove(layout.prefsKey).apply()
                Toast.makeText(this, "Custom image removed, default restored", Toast.LENGTH_SHORT).show()
            }
        }
        AlertDialog.Builder(this)
            .setTitle("${layout.name} - Preview Image")
            .setItems(options.toTypedArray()) { _, which -> actions[which].invoke() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showReceiptImagePreview(imagePath: String, layoutName: String) {
        val bitmap = try {
            BitmapFactory.decodeFile(imagePath)
        } catch (_: Exception) {
            null
        }
        if (bitmap == null) {
            Toast.makeText(this, "Error loading image", Toast.LENGTH_SHORT).show()
            return
        }
        val dialogView = layoutInflater.inflate(R.layout.dialog_image_preview, null)
        dialogView.findViewById<ImageView>(R.id.previewImageView).setImageBitmap(bitmap)
        AlertDialog.Builder(this)
            .setTitle("$layoutName - Preview")
            .setView(dialogView)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun saveReceiptPreviewImage(bitmap: Bitmap, layoutKey: String): Boolean {
        val prefsKey = receiptLayoutPreviews().find { it.key == layoutKey }?.prefsKey ?: return false
        return try {
            val file = File(filesDir, "layout_preview_${layoutKey}_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            receiptPreviewPrefs().edit().putString(prefsKey, file.absolutePath).apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun showFilterLutAdminDialog() {
        val filters = SelphyFilterLutStore.guestFilters()
        val labels = filters.map { filter ->
            val name = SelphyFilterLutStore.displayName(this, filter)
                ?: getString(R.string.selphy_filter_lut_none)
            "${filter.label}  —  $name"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.selphy_filter_lut_title)
            .setItems(labels) { _, which -> showLutPicker(filters[which]) }
            .setNeutralButton(R.string.selphy_filter_lut_use_default) { _, _ ->
                SelphyFilterLutStore.clearAllGuest(this)
                Toast.makeText(this, R.string.selphy_filter_lut_defaults_restored, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showLutPicker(filter: CanonSelphyPhotoFilter) {
        val items = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        items.add(getString(R.string.selphy_filter_lut_use_default))
        actions.add { SelphyFilterLutStore.clear(this, filter) }
        SelphyFilterLutStore.bundledLuts(this).forEach { bundled ->
            items.add(bundled.label)
            actions.add { SelphyFilterLutStore.applyBundled(this, filter, bundled) }
        }
        items.add(getString(R.string.selphy_filter_lut_from_files))
        actions.add {
            pendingLutFilter = filter
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                },
                REQUEST_PICK_LUT,
            )
        }
        SelphyFilterLutStore.uploadedLuts(this).forEach { uploaded ->
            items.add(uploaded.label)
            actions.add { SelphyFilterLutStore.applyUploaded(this, filter, uploaded) }
        }
        AlertDialog.Builder(this)
            .setTitle(filter.label)
            .setItems(items.toTypedArray()) { _, which ->
                actions[which].invoke()
                Toast.makeText(this, filter.label, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun copiesValue(photo: Boolean): String {
        val p = PrintOperatorDialogs.prefs(this)
        if (!PrintOperatorDialogs.copiesEnabled(p, photo)) {
            return getString(R.string.settings_print_off)
        }
        return PrintOperatorDialogs.maxCopies(p, photo).toString()
    }

    private fun receiptPrinterValue(): String {
        val p = PrintOperatorDialogs.prefs(this)
        val key = p.getString(PrintOperatorDialogs.PREF_USB_DEVICE, null)
        if (key.isNullOrBlank()) {
            return getString(R.string.settings_printer_none)
        }
        val parts = key.split(':')
        if (parts.size >= 2) {
            val vid = parts[0].toIntOrNull()
            val pid = parts[1].toIntOrNull()
            if (vid != null && pid != null) {
                return String.format("USB %04X:%04X", vid, pid)
            }
        }
        return key
    }

    private fun changeAdminPassword() {
        val input = EditText(this).apply {
            hint = getString(R.string.settings_password_new_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(48, 32, 48, 32)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_admin_password_title)
            .setView(input)
            .setPositiveButton(R.string.selphy_editor_save) { _, _ ->
                val next = input.text?.toString().orEmpty().trim()
                if (next.isBlank()) {
                    Toast.makeText(this, R.string.settings_password_blank, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                VoucherManager.setAccessPassword(this, next)
                Toast.makeText(this, R.string.settings_password_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAboutDialog() {
        val message = """
            App Name: ${getString(R.string.app_name)}
            Developer: Lance Amiel Samaniego
            Website: https://lancesamaniego.xyz
            Version: CHROMA
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_about_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun changeExitPin() {
        val input = EditText(this).apply {
            hint = getString(R.string.settings_pin_hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(48, 32, 48, 32)
            setText(OperatorSettings.getExitPin(this@SettingsActivity))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_exit_pin_title)
            .setView(input)
            .setPositiveButton(R.string.selphy_editor_save) { _, _ ->
                val next = input.text?.toString().orEmpty().trim()
                if (next.length < 4) {
                    Toast.makeText(this, R.string.settings_pin_too_short, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                OperatorSettings.setExitPin(this, next)
                Toast.makeText(this, R.string.settings_pin_saved, Toast.LENGTH_SHORT).show()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PrintOperatorDialogs.REQUEST_PICK_HEADER && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val ok = PrintOperatorDialogs.savePickedImage(this, uri, header = true)
            Toast.makeText(this, if (ok) "Header image saved" else "Error saving image", Toast.LENGTH_SHORT).show()
            if (ok) PrintOperatorDialogs.showHeaderEditor(this)
            return
        }
        if (requestCode == PrintOperatorDialogs.REQUEST_PICK_FOOTER && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val ok = PrintOperatorDialogs.savePickedImage(this, uri, header = false)
            Toast.makeText(this, if (ok) "Footer image saved" else "Error saving image", Toast.LENGTH_SHORT).show()
            if (ok) PrintOperatorDialogs.showFooterEditor(this)
            return
        }
        if (requestCode == PrintOperatorDialogs.REQUEST_PICK_FOOTER_FONT && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val ok = PrintOperatorDialogs.savePickedFont(this, uri)
            Toast.makeText(this, if (ok) "Custom font loaded" else "Please select a ttf or otf file", Toast.LENGTH_SHORT).show()
            if (ok) PrintOperatorDialogs.showFooterEditor(this)
            return
        }
        if (requestCode == REQUEST_PICK_RECEIPT_PREVIEW && resultCode == RESULT_OK) {
            val layoutKey = pendingReceiptLayoutKey
            pendingReceiptLayoutKey = null
            val uri = data?.data
            if (layoutKey.isNullOrBlank() || uri == null) return
            try {
                @Suppress("DEPRECATION")
                val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, uri)
                val ok = saveReceiptPreviewImage(bitmap, layoutKey)
                Toast.makeText(
                    this,
                    if (ok) "Preview image updated" else "Error saving image",
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Error loading image: ${e.message}", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (requestCode != REQUEST_PICK_LUT || resultCode != RESULT_OK) return
        val filter = pendingLutFilter ?: return
        pendingLutFilter = null
        val uri = data?.data ?: return
        val ok = SelphyFilterLutStore.saveFromUri(this, filter, uri)
        Toast.makeText(
            this,
            if (ok) getString(R.string.selphy_filter_lut_saved, filter.label)
            else getString(R.string.selphy_filter_lut_failed),
            Toast.LENGTH_SHORT,
        ).show()
    }

    companion object {
        private const val REQUEST_PICK_LUT = 1701
        private const val REQUEST_PICK_RECEIPT_PREVIEW = 1702
    }
}
