package com.photobooth.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finds the USB thermal printer without a picker, matching VID/PID across replug.
 */
object BoothPrinters {

    private const val USB_PERMISSION_ACTION = "com.photobooth.app.USB_PERMISSION"

    fun usbKey(device: UsbDevice): String = "${device.vendorId}:${device.productId}"

    fun resolveUsbPrinter(context: Context): UsbDevice? {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val devices = usbManager.deviceList.values.toList()
        if (devices.isEmpty()) return null

        val prefs = context.getSharedPreferences(PrintOperatorDialogs.PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(PrintOperatorDialogs.PREF_USB_DEVICE, null)
        val matched = devices.firstOrNull { matchesSaved(saved, it) }
        val target = matched
            ?: devices.singleOrNull { isUsbPrinterClass(it) }
            ?: devices.filter { hasBulkOut(it) }.let { bulk ->
                bulk.singleOrNull { isUsbPrinterClass(it) }
                    ?: bulk.singleOrNull()
                    ?: bulk.firstOrNull { isUsbPrinterClass(it) }
            }
            ?: devices.singleOrNull()
            ?: return null

        prefs.edit().putString(PrintOperatorDialogs.PREF_USB_DEVICE, usbKey(target)).apply()
        return target
    }

    fun ensureUsbPermission(context: Context, device: UsbDevice): Boolean {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        if (usbManager.hasPermission(device)) return true

        val onMain = Looper.myLooper() == Looper.getMainLooper()
        val latch = CountDownLatch(1)
        val granted = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action != USB_PERMISSION_ACTION) return
                val extraDevice = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                if (extraDevice != null && extraDevice.deviceId != device.deviceId) return
                granted.set(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                latch.countDown()
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(USB_PERMISSION_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(
            context,
            0,
            Intent(USB_PERMISSION_ACTION).setPackage(context.packageName),
            flags,
        )
        usbManager.requestPermission(device, pi)
        if (onMain) {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
            return usbManager.hasPermission(device)
        }
        val finished = try {
            latch.await(25, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }
        try {
            context.unregisterReceiver(receiver)
        } catch (_: Exception) {
        }
        return finished && (granted.get() || usbManager.hasPermission(device))
    }

    private fun matchesSaved(saved: String?, device: UsbDevice): Boolean {
        if (saved.isNullOrBlank()) return false
        val parts = saved.split(':')
        if (parts.size < 2) return false
        val vid = parts[0].toIntOrNull() ?: return false
        val pid = parts[1].toIntOrNull() ?: return false
        return device.vendorId == vid && device.productId == pid
    }

    private fun isUsbPrinterClass(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_PRINTER) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_PRINTER) return true
        }
        return false
    }

    private fun hasBulkOut(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_HID) continue
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                    ep.direction == UsbConstants.USB_DIR_OUT
                ) {
                    return true
                }
            }
        }
        return false
    }
}
