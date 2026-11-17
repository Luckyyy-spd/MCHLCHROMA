package com.photobooth.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/** Admin-configured QR payment methods shown on the guest payment screen. */
object PaymentQrStore {
    const val SLOT_COUNT = 4
    const val EXTRA_BOOTH_INTENT = "booth_intent"

    private const val LEGACY_FILE_NAME = "admin_payment_qr.png"
    private const val PREFS_NAME = "payment_qr_prefs"
    private const val KEY_ENABLED = "payment_qr_enabled"
    private const val KEY_MIGRATED = "payment_qr_slots_migrated"

    data class Method(
        val slot: Int,
        val name: String,
        val file: File,
    )

    data class PricedLayout(
        val key: String,
        val label: String,
    )

    fun receiptPriceLayouts(): List<PricedLayout> = listOf(
        PricedLayout("receipt_single", "Solo"),
        PricedLayout("receipt_2x2", "Classic 4"),
        PricedLayout("receipt_trio", "Trio"),
        PricedLayout("receipt_4x2", "Twin Strip"),
    )

    fun selphyPriceLayouts(context: Context): List<PricedLayout> =
        CanonSelphyLayoutRegistry.selectedChooserEntries(context).map { entry ->
            PricedLayout(
                "selphy_${entry.id}",
                CanonSelphyLayoutRegistry.chooserDisplayLabel(context, entry.id),
            )
        }

    fun allPriceLayouts(context: Context): List<PricedLayout> =
        receiptPriceLayouts() + selphyPriceLayouts(context)

    fun layoutKeyFromBoothIntent(intent: android.content.Intent): String {
        val selphyId = intent.getIntExtra(PhotoModeSelectionActivity.EXTRA_CANON_SELPHY_LAYOUT_ID, 0)
        if (selphyId > 0) return "selphy_$selphyId"
        val mode = when (intent.getStringExtra("layoutMode")) {
            "classic4" -> "2x2"
            "duo" -> "trio"
            else -> intent.getStringExtra("layoutMode") ?: "single"
        }
        return "receipt_$mode"
    }

    fun priceCents(context: Context, layoutKey: String): Int {
        if (layoutKey.isBlank()) return 0
        val p = prefs(context)
        val key = priceKey(layoutKey)
        if (p.contains(key)) return p.getInt(key, 0).coerceAtLeast(0)
        var migrated = 0
        for (slot in 0 until SLOT_COUNT) {
            val legacy = p.getInt(legacyPriceKey(slot, layoutKey), 0)
            if (legacy > 0) {
                migrated = legacy
                break
            }
        }
        p.edit().putInt(key, migrated).apply()
        return migrated
    }

    fun setPriceCents(context: Context, layoutKey: String, cents: Int) {
        if (layoutKey.isBlank()) return
        prefs(context).edit().putInt(priceKey(layoutKey), cents.coerceAtLeast(0)).apply()
    }

    fun formatPesos(cents: Int): String {
        val safe = cents.coerceAtLeast(0)
        val pesos = safe / 100
        val remainder = safe % 100
        return if (remainder == 0) "₱$pesos" else String.format("₱%d.%02d", pesos, remainder)
    }

    fun parsePesosToCents(raw: String?): Int {
        val cleaned = raw.orEmpty().trim()
            .replace("₱", "")
            .replace(",", "")
            .replace(" ", "")
        if (cleaned.isEmpty()) return 0
        val value = cleaned.toDoubleOrNull() ?: return 0
        return (value * 100.0).toInt().coerceAtLeast(0)
    }

    fun pesosInputText(cents: Int): String {
        if (cents <= 0) return ""
        val pesos = cents / 100
        val remainder = cents % 100
        return if (remainder == 0) pesos.toString() else String.format("%d.%02d", pesos, remainder)
    }

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun shouldPromptGuest(context: Context): Boolean =
        isEnabled(context) && configuredMethods(context).isNotEmpty()

    fun configuredMethods(context: Context): List<Method> {
        migrateLegacyIfNeeded(context)
        return (0 until SLOT_COUNT).mapNotNull { slot ->
            val f = file(context, slot)
            if (!f.exists() || f.length() <= 0L) return@mapNotNull null
            Method(slot, slotName(context, slot), f)
        }
    }

    fun slotName(context: Context, slot: Int): String {
        val stored = prefs(context).getString(nameKey(slot), null)?.trim().orEmpty()
        return stored.ifBlank { defaultName(slot) }
    }

    fun setSlotName(context: Context, slot: Int, name: String) {
        val cleaned = name.trim().ifBlank { defaultName(slot) }
        prefs(context).edit().putString(nameKey(slot), cleaned).apply()
    }

    fun hasImage(context: Context, slot: Int): Boolean {
        migrateLegacyIfNeeded(context)
        val f = file(context, slot)
        return f.exists() && f.length() > 0L
    }

    fun loadBitmap(context: Context, slot: Int): Bitmap? {
        if (!hasImage(context, slot)) return null
        return try {
            BitmapFactory.decodeFile(file(context, slot).absolutePath)
        } catch (_: Exception) {
            null
        }
    }

    fun saveFromUri(context: Context, slot: Int, uri: Uri): Boolean {
        if (slot !in 0 until SLOT_COUNT) return false
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val decoded = BitmapFactory.decodeStream(input) ?: return false
                val scaled = scaleDown(decoded, 1200)
                FileOutputStream(file(context, slot)).use { out ->
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                if (scaled !== decoded) decoded.recycle()
                true
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun clearSlot(context: Context, slot: Int) {
        try {
            file(context, slot).delete()
        } catch (_: Exception) {
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun nameKey(slot: Int) = "payment_qr_name_$slot"

    private fun priceKey(layoutKey: String) = "payment_layout_price_$layoutKey"

    private fun legacyPriceKey(slot: Int, layoutKey: String) = "payment_qr_price_${slot}_$layoutKey"

    private fun defaultName(slot: Int) = "QR ${slot + 1}"

    private fun file(context: Context, slot: Int): File =
        File(context.filesDir, "payment_qr_$slot.png")

    private fun migrateLegacyIfNeeded(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_MIGRATED, false)) return
        val legacy = File(context.filesDir, LEGACY_FILE_NAME)
        val slot0 = file(context, 0)
        if (legacy.exists() && legacy.length() > 0L && (!slot0.exists() || slot0.length() <= 0L)) {
            try {
                legacy.copyTo(slot0, overwrite = true)
            } catch (_: Exception) {
            }
        }
        try {
            legacy.delete()
        } catch (_: Exception) {
        }
        p.edit().putBoolean(KEY_MIGRATED, true).apply()
    }

    private fun scaleDown(src: Bitmap, maxEdge: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (longest <= maxEdge) return src
        val scale = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src,
            (w * scale).toInt().coerceAtLeast(1),
            (h * scale).toInt().coerceAtLeast(1),
            true,
        )
    }
}
