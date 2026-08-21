package com.photobooth.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Generates and persists 6-digit numeric voucher codes for session currency.
 */
object VoucherManager {

    private const val PREFS_NAME = "voucher_prefs"
    private const val KEY_VOUCHERS = "vouchers_json"
    private const val KEY_PAYMENT_ENABLED = "voucher_payment_enabled"
    private const val KEY_ACCESS_PASSWORD = "voucher_access_password"
    private const val DEFAULT_ACCESS_PASSWORD = "@Admin123"

    enum class Status {
        UNUSED, USED, VOID
    }

    data class Voucher(
        val code: String,
        val createdAt: Long,
        val status: Status = Status.UNUSED,
        val printed: Boolean = false,
        val printedAt: Long? = null,
        val usedAt: Long? = null
    )

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isPaymentEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PAYMENT_ENABLED, false)

    fun setPaymentEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PAYMENT_ENABLED, enabled).apply()
    }

    fun getAccessPassword(context: Context): String =
        prefs(context).getString(KEY_ACCESS_PASSWORD, DEFAULT_ACCESS_PASSWORD)
            ?: DEFAULT_ACCESS_PASSWORD

    fun setAccessPassword(context: Context, password: String) {
        prefs(context).edit().putString(KEY_ACCESS_PASSWORD, password).apply()
    }

    fun verifyAccessPassword(context: Context, input: String): Boolean =
        input == getAccessPassword(context)

    fun listAll(context: Context): List<Voucher> {
        val raw = prefs(context).getString(KEY_VOUCHERS, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        Voucher(
                            code = o.getString("code"),
                            createdAt = o.optLong("createdAt", 0L),
                            status = Status.valueOf(o.optString("status", Status.UNUSED.name)),
                            printed = o.optBoolean("printed", false),
                            printedAt = o.optLong("printedAt", 0L).takeIf { it > 0L },
                            usedAt = o.optLong("usedAt", 0L).takeIf { it > 0L }
                        )
                    )
                }
            }.sortedByDescending { it.createdAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun findByCode(context: Context, code: String): Voucher? {
        val normalized = code.trim()
        return listAll(context).firstOrNull { it.code == normalized }
    }

    fun listUnprinted(context: Context): List<Voucher> =
        listAll(context).filter { !it.printed && it.status == Status.UNUSED }

    fun generate(context: Context, count: Int = 1): List<Voucher> {
        val existing = listAll(context).toMutableList()
        val existingCodes = existing.map { it.code }.toMutableSet()
        val created = mutableListOf<Voucher>()
        repeat(count.coerceIn(1, 50)) {
            var code: String
            do {
                code = newCode()
            } while (!existingCodes.add(code))
            val voucher = Voucher(code = code, createdAt = System.currentTimeMillis())
            existing.add(0, voucher)
            created.add(voucher)
        }
        saveAll(context, existing)
        return created
    }

    fun markPrinted(context: Context, code: String) {
        val now = System.currentTimeMillis()
        update(context, code) { it.copy(printed = true, printedAt = now) }
        AnalyticsManager(context).recordVoucherPrinted(1)
    }

    fun markUsed(context: Context, code: String): Boolean {
        val voucher = findByCode(context, code) ?: return false
        if (voucher.status != Status.UNUSED) return false
        val now = System.currentTimeMillis()
        update(context, code) { it.copy(status = Status.USED, usedAt = now) }
        AnalyticsManager(context).recordVoucherUsed(1)
        return true
    }

    fun void(context: Context, code: String) {
        update(context, code) { it.copy(status = Status.VOID) }
    }

    fun clearAll(context: Context) {
        prefs(context).edit().putString(KEY_VOUCHERS, "[]").apply()
    }

    /** Redeem an unused 6-digit voucher. Returns false if invalid, used, or void. */
    fun redeemIfValid(context: Context, code: String): Boolean {
        val normalized = code.trim()
        if (!normalized.matches(Regex("^\\d{6}$"))) return false
        return markUsed(context, normalized)
    }

    fun countByStatus(context: Context): Map<Status, Int> {
        val all = listAll(context)
        return Status.entries.associateWith { status -> all.count { it.status == status } }
    }

    fun countPrinted(context: Context): Int = listAll(context).count { it.printed }

    fun countUsedOnDate(context: Context, date: String): Int {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
        return listAll(context).count { v ->
            v.usedAt?.let { sdf.format(java.util.Date(it)) == date } == true
        }
    }

    fun countPrintedOnDate(context: Context, date: String): Int {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
        return listAll(context).count { v ->
            v.printedAt?.let { sdf.format(java.util.Date(it)) == date } == true
        }
    }

    private fun update(context: Context, code: String, transform: (Voucher) -> Voucher) {
        val updated = listAll(context).map {
            if (it.code == code) transform(it) else it
        }
        saveAll(context, updated)
    }

    private fun saveAll(context: Context, vouchers: List<Voucher>) {
        val arr = JSONArray()
        vouchers.forEach { v ->
            arr.put(
                JSONObject()
                    .put("code", v.code)
                    .put("createdAt", v.createdAt)
                    .put("status", v.status.name)
                    .put("printed", v.printed)
                    .put("printedAt", v.printedAt ?: 0L)
                    .put("usedAt", v.usedAt ?: 0L)
            )
        }
        prefs(context).edit().putString(KEY_VOUCHERS, arr.toString()).apply()
    }

    /** Format: 6 digits (000000–999999), zero-padded. */
    private fun newCode(): String {
        val random = SecureRandom()
        return String.format("%06d", random.nextInt(1_000_000))
    }
}
