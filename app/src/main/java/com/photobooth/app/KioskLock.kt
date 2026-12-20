package com.photobooth.app

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.content.Intent
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

object KioskLock {

    const val REQUEST_LICENSE_RECOVERY = 1720
    private const val MAX_ATTEMPTS = 5
    private const val PREFS = "kiosk_lock_prefs"
    private const val KEY_PASSWORD_FAILS = "password_fails"
    private const val KEY_PIN_FAILS = "pin_fails"

    @Volatile
    private var adminUnlockedThisProcess = false

    @Volatile
    private var pendingAdminOnOk: (() -> Unit)? = null

    /**
     * Once we successfully call [Activity.startLockTask] in this process, skip further calls.
     * Android shows its "screen is pinned" system popup on every startLockTask; Home resumes after
     * every guest session, and some devices report lock-task as inactive during that resume even
     * though the app is still pinned — which would re-trigger the popup without this latch.
     */
    @Volatile
    private var lockTaskStartedThisProcess = false

    /**
     * Pins the app. Safe to call from every [HomeActivity.onResume]: after the first pin in this
     * process it is a no-op so the system popup does not keep appearing.
     */
    fun applyLockTask(activity: Activity) {
        if (!OperatorSettings.isKioskLockEnabled(activity)) {
            lockTaskStartedThisProcess = false
            return
        }
        if (lockTaskStartedThisProcess) return
        if (isLockTaskActive(activity)) {
            lockTaskStartedThisProcess = true
            return
        }
        try {
            activity.startLockTask()
            lockTaskStartedThisProcess = true
        } catch (_: Exception) {
        }
    }

    /** Clears the process latch after the operator turns kiosk lock off or exits the app. */
    fun clearLockTaskLatch() {
        lockTaskStartedThisProcess = false
    }

    private fun isLockTaskActive(activity: Activity): Boolean {
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 23) {
                am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
            } else {
                @Suppress("DEPRECATION")
                am.isInLockTaskMode
            }
        } catch (_: Exception) {
            false
        }
    }

    fun promptExit(activity: AppCompatActivity) {
        if (pinFails(activity) >= MAX_ATTEMPTS) {
            promptAdminPasswordForExit(activity)
            return
        }
        val input = pinInput(activity)
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.settings_exit_pin_title)
            .setMessage(pinDialogMessage(activity))
            .setView(input)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = input.text?.toString().orEmpty()
                if (OperatorSettings.verifyExitPin(activity, pin)) {
                    setPinFails(activity, 0)
                    dialog.dismiss()
                    exitApp(activity)
                    return@setOnClickListener
                }
                val fails = pinFails(activity) + 1
                setPinFails(activity, fails)
                Toast.makeText(activity, R.string.settings_pin_incorrect, Toast.LENGTH_SHORT).show()
                if (fails >= MAX_ATTEMPTS) {
                    dialog.dismiss()
                    promptAdminPasswordForExit(activity)
                } else {
                    input.text?.clear()
                    dialog.setMessage(pinDialogMessage(activity))
                }
            }
        }
        dialog.show()
    }

    fun promptAdminPassword(
        activity: AppCompatActivity,
        title: String,
        forcePrompt: Boolean = false,
        message: String? = null,
        onOk: () -> Unit
    ) {
        if (!forcePrompt && adminUnlockedThisProcess) {
            onOk()
            return
        }
        if (passwordFails(activity) >= MAX_ATTEMPTS) {
            promptLicenseRecovery(activity, onOk)
            return
        }
        showPasswordDialog(activity, title, message, onOk)
    }

    fun onActivityResult(
        activity: AppCompatActivity,
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ): Boolean {
        if (requestCode != REQUEST_LICENSE_RECOVERY) return false
        val onOk = pendingAdminOnOk
        if (resultCode != Activity.RESULT_OK || data?.data == null) {
            promptLicenseRecovery(activity, onOk ?: {})
            return true
        }
        val content = LicenseChecker.readLicenseUri(activity, data.data!!)
        if (!content.isNullOrBlank() && LicenseChecker.isValidForThisDevice(activity, content)) {
            setPasswordFails(activity, 0)
            adminUnlockedThisProcess = true
            pendingAdminOnOk = null
            Toast.makeText(activity, R.string.settings_password_recovered, Toast.LENGTH_LONG).show()
            onOk?.invoke()
        } else {
            Toast.makeText(activity, R.string.settings_password_license_invalid, Toast.LENGTH_LONG).show()
            promptLicenseRecovery(activity, onOk ?: {})
        }
        return true
    }

    fun promptPin(context: Context, title: String, onSubmit: (String) -> Unit) {
        val activity = context as? AppCompatActivity ?: return
        val input = pinInput(activity)
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(R.string.settings_exit_pin_message)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onSubmit(input.text?.toString().orEmpty())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showPasswordDialog(
        activity: AppCompatActivity,
        title: String,
        message: String?,
        onOk: () -> Unit
    ) {
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.settings_password_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(48, 32, 48, 32)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(passwordDialogMessage(activity, message))
            .setView(input)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = input.text?.toString().orEmpty()
                if (VoucherManager.verifyAccessPassword(activity, password)) {
                    setPasswordFails(activity, 0)
                    adminUnlockedThisProcess = true
                    dialog.dismiss()
                    onOk()
                    return@setOnClickListener
                }
                val fails = passwordFails(activity) + 1
                setPasswordFails(activity, fails)
                Toast.makeText(activity, R.string.settings_password_incorrect, Toast.LENGTH_SHORT).show()
                if (fails >= MAX_ATTEMPTS) {
                    dialog.dismiss()
                    promptLicenseRecovery(activity, onOk)
                } else {
                    input.text?.clear()
                    dialog.setMessage(passwordDialogMessage(activity, message))
                }
            }
        }
        dialog.show()
    }

    private fun promptAdminPasswordForExit(activity: AppCompatActivity) {
        promptAdminPassword(
            activity,
            activity.getString(R.string.settings_password_for_exit_title),
            forcePrompt = true,
            message = activity.getString(R.string.settings_pin_locked)
        ) {
            exitApp(activity)
        }
    }

    private fun promptLicenseRecovery(activity: AppCompatActivity, onOk: () -> Unit) {
        pendingAdminOnOk = onOk
        AlertDialog.Builder(activity)
            .setTitle(R.string.settings_password_locked_title)
            .setMessage(R.string.settings_password_locked)
            .setPositiveButton(R.string.settings_password_upload_license) { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivityForResult(intent, REQUEST_LICENSE_RECOVERY)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun exitApp(activity: AppCompatActivity) {
        setPinFails(activity, 0)
        clearLockTaskLatch()
        try {
            activity.stopLockTask()
        } catch (_: Exception) {
        }
        activity.finishAffinity()
    }

    private fun pinInput(activity: AppCompatActivity): EditText {
        return EditText(activity).apply {
            hint = activity.getString(R.string.settings_pin_hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(48, 32, 48, 32)
        }
    }

    private fun pinDialogMessage(activity: AppCompatActivity): String {
        val fails = pinFails(activity)
        return if (fails <= 0) {
            activity.getString(R.string.settings_exit_pin_message)
        } else {
            activity.getString(R.string.settings_pin_attempts_left, MAX_ATTEMPTS - fails)
        }
    }

    private fun passwordDialogMessage(activity: AppCompatActivity, extra: String?): String {
        val fails = passwordFails(activity)
        val attempts = if (fails <= 0) {
            null
        } else {
            activity.getString(R.string.settings_password_attempts_left, MAX_ATTEMPTS - fails)
        }
        return listOfNotNull(extra, attempts).joinToString("\n")
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun passwordFails(context: Context) =
        prefs(context).getInt(KEY_PASSWORD_FAILS, 0)

    private fun setPasswordFails(context: Context, count: Int) {
        prefs(context).edit().putInt(KEY_PASSWORD_FAILS, count).apply()
    }

    private fun pinFails(context: Context) =
        prefs(context).getInt(KEY_PIN_FAILS, 0)

    private fun setPinFails(context: Context, count: Int) {
        prefs(context).edit().putInt(KEY_PIN_FAILS, count).apply()
    }
}
