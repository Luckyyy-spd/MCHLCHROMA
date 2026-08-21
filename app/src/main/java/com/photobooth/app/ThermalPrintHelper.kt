package com.photobooth.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.widget.Toast

/**
 * Lightweight USB thermal print helper for voucher (and similar) bitmaps.
 * Uses the same printer prefs as PhotoPreviewActivity (`printer_prefs`).
 */
object ThermalPrintHelper {

    private const val PREFS_NAME = "printer_prefs"
    private const val PREF_USB_DEVICE = "pref_usb_device"
    private const val DEVICE_WIDTH = 576 // 80mm @ 203dpi

    fun printBitmapUsb(context: Context, source: Bitmap, copies: Int = 1, doCutAfter: Boolean = true): Boolean {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
            val saved = prefs.getString(PREF_USB_DEVICE, null) ?: run {
                Toast.makeText(context, "No USB printer selected. Set one in Print Options first.", Toast.LENGTH_LONG).show()
                return false
            }
            val target = usbManager.deviceList.values.firstOrNull { d ->
                "${d.vendorId}:${d.productId}:${d.deviceName}" == saved
            } ?: run {
                Toast.makeText(context, "Selected USB device not found", Toast.LENGTH_LONG).show()
                return false
            }

            if (!usbManager.hasPermission(target)) {
                val intent = Intent(context, context.javaClass).setAction("USB_PERMISSION")
                val pi = PendingIntent.getBroadcast(
                    context, 0, intent, PendingIntent.FLAG_IMMUTABLE
                )
                usbManager.requestPermission(target, pi)
                Toast.makeText(context, "Grant USB permission and retry", Toast.LENGTH_LONG).show()
                return false
            }

            val connection = usbManager.openDevice(target) ?: run {
                Toast.makeText(context, "Failed to open USB device", Toast.LENGTH_LONG).show()
                return false
            }

            val intf = (0 until target.interfaceCount).map { target.getInterface(it) }
                .firstOrNull { it.endpointCount > 0 } ?: run {
                Toast.makeText(context, "No USB interface with endpoints", Toast.LENGTH_LONG).show()
                connection.close()
                return false
            }
            if (!connection.claimInterface(intf, true)) {
                Toast.makeText(context, "Cannot claim USB interface", Toast.LENGTH_LONG).show()
                connection.close()
                return false
            }
            val outEp = (0 until intf.endpointCount)
                .map { intf.getEndpoint(it) }
                .firstOrNull {
                    it.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                        it.direction == UsbConstants.USB_DIR_OUT
                } ?: run {
                Toast.makeText(context, "No USB bulk OUT endpoint", Toast.LENGTH_LONG).show()
                connection.releaseInterface(intf)
                connection.close()
                return false
            }

            val targetHeight = (source.height * DEVICE_WIDTH / source.width.toFloat()).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(source, DEVICE_WIDTH, targetHeight, true)
            val mono = toThermalMonochrome(scaled)

            fun bulkWrite(bytes: ByteArray) {
                var offset = 0
                while (offset < bytes.size) {
                    val len = minOf(4096, bytes.size - offset)
                    val written = connection.bulkTransfer(outEp, bytes, offset, len, 3000)
                    if (written <= 0) throw RuntimeException("USB write failed")
                    offset += written
                }
            }

            fun packRasterBytes(bmp: Bitmap): ByteArray {
                val widthBytes = (bmp.width + 7) / 8
                val xL = (widthBytes and 0xFF).toByte()
                val xH = ((widthBytes shr 8) and 0xFF).toByte()
                val yL = (bmp.height and 0xFF).toByte()
                val yH = ((bmp.height shr 8) and 0xFF).toByte()
                val data = ByteArray(widthBytes * bmp.height)
                var di = 0
                val row = IntArray(bmp.width)
                for (y in 0 until bmp.height) {
                    bmp.getPixels(row, 0, bmp.width, 0, y, bmp.width, 1)
                    var bit = 7
                    var b = 0
                    for (x in 0 until bmp.width) {
                        val px = row[x]
                        val isBlack = ((px ushr 24) != 0) && (px and 0x00FFFFFF) == 0
                        if (isBlack) b = b or (1 shl bit)
                        bit--
                        if (bit < 0) {
                            data[di++] = b.toByte()
                            bit = 7
                            b = 0
                        }
                    }
                    if (bit != 7) data[di++] = b.toByte()
                }
                val header = byteArrayOf(0x1D, 0x76, 0x30, 0x00, xL, xH, yL, yH)
                val out = ByteArray(header.size + di)
                System.arraycopy(header, 0, out, 0, header.size)
                System.arraycopy(data, 0, out, header.size, di)
                return out
            }

            repeat(copies.coerceAtLeast(1)) {
                bulkWrite(byteArrayOf(0x1B, 0x40))
                bulkWrite(byteArrayOf(0x1B, 0x61, 0x00))
                var y = 0
                val sliceH = 192
                while (y < mono.height) {
                    val h = minOf(sliceH, mono.height - y)
                    val slice = Bitmap.createBitmap(mono, 0, y, mono.width, h)
                    bulkWrite(packRasterBytes(slice))
                    slice.recycle()
                    y += h
                }
                if (doCutAfter) {
                    bulkWrite(byteArrayOf(0x1D, 0x56, 0x00))
                }
            }

            connection.releaseInterface(intf)
            connection.close()
            return true
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(context, "USB print error: ${e.message}", Toast.LENGTH_LONG).show()
            return false
        }
    }

    private fun toThermalMonochrome(source: Bitmap, contrast: Float = 1.3f): Bitmap {
        val bmp = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val scale = contrast
        val translate = (-0.5f * scale + 0.5f) * 255f
        val cm = ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, translate,
                0f, scale, 0f, 0f, translate,
                0f, 0f, scale, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        paint.colorFilter = ColorMatrixColorFilter(cm)
        canvas.drawBitmap(source, 0f, 0f, paint)

        val gray = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        val p2 = Paint()
        p2.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        Canvas(gray).drawBitmap(bmp, 0f, 0f, p2)

        val out = gray.copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(out.width * out.height)
        out.getPixels(pixels, 0, out.width, 0, 0, out.width, out.height)
        val threshold = 160
        for (i in pixels.indices) {
            val px = pixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val l = (0.299f * r + 0.587f * g + 0.114f * b).toInt()
            pixels[i] = if (l < threshold) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        out.setPixels(pixels, 0, out.width, 0, 0, out.width, out.height)
        return out
    }
}
