package com.photobooth.app

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** Builds a looping GIF from still frames. */
object BoomerangGifEncoder {
    private const val MAX_SIDE = 720
    private const val DELAY_CS = 12
    private const val LOOP_DELAY_CS = 10
    private const val PALETTE_SIZE = 256
    private const val SAMPLE_CAP = 80_000

    fun encode(frames: List<Bitmap>, pingPong: Boolean = true, delayCs: Int = DELAY_CS): ByteArray? {
        val prepared = frames.mapNotNull { scale(it) }
        if (prepared.isEmpty()) return null
        val w = prepared.maxOf { it.width }
        val h = prepared.maxOf { it.height }
        val sized = prepared.map { padToCanvas(it, w, h) }
        val sequence = if (!pingPong || sized.size == 1) {
            sized
        } else {
            sized + sized.dropLast(1).reversed().dropLast(1)
        }
        val palette = buildPalette(sized)
        val delay = delayCs.coerceAtLeast(2)
        val out = ByteArrayOutputStream()
        writeHeader(out, w, h, palette)
        sequence.forEach { writeFrame(out, it, palette, delay) }
        out.write(0x3B)
        return out.toByteArray()
    }

    fun encodeLoop(frames: List<Bitmap>): ByteArray? =
        encode(frames, pingPong = false, delayCs = LOOP_DELAY_CS)

    private fun scale(src: Bitmap): Bitmap? {
        if (src.width < 2 || src.height < 2) return null
        val longest = max(src.width, src.height)
        if (longest <= MAX_SIDE) {
            return if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
        }
        val scale = MAX_SIDE.toFloat() / longest
        val w = (src.width * scale).toInt().coerceAtLeast(2)
        val h = (src.height * scale).toInt().coerceAtLeast(2)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun padToCanvas(src: Bitmap, w: Int, h: Int): Bitmap {
        if (src.width == w && src.height == h) return src
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(Color.BLACK)
        val left = ((w - src.width) / 2).toFloat()
        val top = ((h - src.height) / 2).toFloat()
        canvas.drawBitmap(src, left, top, null)
        return out
    }

    private fun writeHeader(out: ByteArrayOutputStream, w: Int, h: Int, palette: IntArray) {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(out, w)
        writeShort(out, h)
        out.write(0xF7)
        out.write(0)
        out.write(0)
        writePalette(out, palette)
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(1)
        writeShort(out, 0)
        out.write(0)
    }

    private fun writeFrame(out: ByteArrayOutputStream, bitmap: Bitmap, palette: IntArray, delayCs: Int) {
        out.write(0x21)
        out.write(0xF9)
        out.write(4)
        out.write(0x00)
        writeShort(out, delayCs)
        out.write(0)
        out.write(0)
        out.write(0x2C)
        writeShort(out, 0)
        writeShort(out, 0)
        writeShort(out, bitmap.width)
        writeShort(out, bitmap.height)
        out.write(0)
        writeLzwImage(out, indexPixels(bitmap, palette))
    }

    private fun writePalette(out: ByteArrayOutputStream, palette: IntArray) {
        for (i in 0 until PALETTE_SIZE) {
            val c = palette.getOrElse(i) { 0 }
            out.write(Color.red(c))
            out.write(Color.green(c))
            out.write(Color.blue(c))
        }
    }

    private fun buildPalette(bitmaps: List<Bitmap>): IntArray {
        val samples = ArrayList<Int>(SAMPLE_CAP)
        var total = 0
        bitmaps.forEach { total += it.width * it.height }
        val step = max(1, total / SAMPLE_CAP)
        var seen = 0
        bitmaps.forEach { bmp ->
            val w = bmp.width
            val h = bmp.height
            val row = IntArray(w)
            for (y in 0 until h) {
                bmp.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    if (seen % step == 0 && samples.size < SAMPLE_CAP) {
                        samples.add(row[x] and 0xFFFFFF)
                    }
                    seen++
                }
            }
        }
        if (samples.isEmpty()) return IntArray(PALETTE_SIZE)
        return medianCut(samples, PALETTE_SIZE)
    }

    private fun medianCut(colors: List<Int>, maxColors: Int): IntArray {
        data class Box(val items: MutableList<Int>) {
            var minR = 255
            var minG = 255
            var minB = 255
            var maxR = 0
            var maxG = 0
            var maxB = 0
            fun refresh() {
                minR = 255; minG = 255; minB = 255
                maxR = 0; maxG = 0; maxB = 0
                items.forEach { c ->
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    minR = min(minR, r); maxR = max(maxR, r)
                    minG = min(minG, g); maxG = max(maxG, g)
                    minB = min(minB, b); maxB = max(maxB, b)
                }
            }
            fun range(): Int = max(maxR - minR, max(maxG - minG, maxB - minB))
            fun channel(): Int {
                val r = maxR - minR
                val g = maxG - minG
                val b = maxB - minB
                return when {
                    r >= g && r >= b -> 0
                    g >= b -> 1
                    else -> 2
                }
            }
            fun average(): Int {
                if (items.isEmpty()) return 0
                var r = 0L
                var g = 0L
                var b = 0L
                items.forEach { c ->
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    b += c and 0xFF
                }
                val n = items.size.toLong()
                return Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
            }
        }

        val boxes = mutableListOf(Box(colors.toMutableList()).also { it.refresh() })
        while (boxes.size < maxColors) {
            val splitAt = boxes.indices.maxByOrNull { boxes[it].range() } ?: break
            val box = boxes[splitAt]
            if (box.items.size < 2 || box.range() == 0) break
            val ch = box.channel()
            box.items.sortBy { c ->
                when (ch) {
                    0 -> (c shr 16) and 0xFF
                    1 -> (c shr 8) and 0xFF
                    else -> c and 0xFF
                }
            }
            val mid = box.items.size / 2
            val left = Box(box.items.subList(0, mid).toMutableList()).also { it.refresh() }
            val right = Box(box.items.subList(mid, box.items.size).toMutableList()).also { it.refresh() }
            boxes[splitAt] = left
            boxes.add(right)
        }
        val palette = IntArray(maxColors)
        boxes.forEachIndexed { i, box -> palette[i] = box.average() }
        return palette
    }

    private fun indexPixels(bitmap: Bitmap, palette: IntArray): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val src = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        val indexed = ByteArray(w * h)
        val cache = IntArray(32 * 32 * 32) { -1 }
        val rErr = IntArray(w + 2)
        val gErr = IntArray(w + 2)
        val bErr = IntArray(w + 2)
        val rNext = IntArray(w + 2)
        val gNext = IntArray(w + 2)
        val bNext = IntArray(w + 2)
        fun nearest(r: Int, g: Int, b: Int): Int {
            val cr = (r shr 3).coerceIn(0, 31)
            val cg = (g shr 3).coerceIn(0, 31)
            val cb = (b shr 3).coerceIn(0, 31)
            val key = (cr shl 10) or (cg shl 5) or cb
            val cached = cache[key]
            if (cached >= 0) return cached
            var best = 0
            var bestD = Int.MAX_VALUE
            for (i in palette.indices) {
                val p = palette[i]
                val dr = r - Color.red(p)
                val dg = g - Color.green(p)
                val db = b - Color.blue(p)
                val d = dr * dr + dg * dg + db * db
                if (d < bestD) {
                    bestD = d
                    best = i
                }
            }
            cache[key] = best
            return best
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = src[y * w + x]
                val r = (Color.red(c) + rErr[x + 1]).coerceIn(0, 255)
                val g = (Color.green(c) + gErr[x + 1]).coerceIn(0, 255)
                val b = (Color.blue(c) + bErr[x + 1]).coerceIn(0, 255)
                val idx = nearest(r, g, b)
                indexed[y * w + x] = idx.toByte()
                val p = palette[idx]
                val er = r - Color.red(p)
                val eg = g - Color.green(p)
                val eb = b - Color.blue(p)
                rErr[x + 2] += er * 7 / 16
                gErr[x + 2] += eg * 7 / 16
                bErr[x + 2] += eb * 7 / 16
                rNext[x] += er * 3 / 16
                gNext[x] += eg * 3 / 16
                bNext[x] += eb * 3 / 16
                rNext[x + 1] += er * 5 / 16
                gNext[x + 1] += eg * 5 / 16
                bNext[x + 1] += eb * 5 / 16
                rNext[x + 2] += er / 16
                gNext[x + 2] += eg / 16
                bNext[x + 2] += eb / 16
            }
            for (i in rErr.indices) {
                rErr[i] = rNext[i]
                gErr[i] = gNext[i]
                bErr[i] = bNext[i]
                rNext[i] = 0
                gNext[i] = 0
                bNext[i] = 0
            }
        }
        return indexed
    }

    /** GIF image data: min code size, then the LZW stream split into sub-blocks. */
    private fun writeLzwImage(out: ByteArrayOutputStream, pixels: ByteArray) {
        out.write(8)
        val packed = lzwCompress(pixels)
        var offset = 0
        while (offset < packed.size) {
            val len = (packed.size - offset).coerceAtMost(255)
            out.write(len)
            out.write(packed, offset, len)
            offset += len
        }
        out.write(0)
    }

    /** Standard variable-width GIF LZW (the classic hash-table encoder) with 8-bit pixel indexes. */
    internal fun lzwCompress(pixels: ByteArray): ByteArray {
        val initCodeSize = 8
        val hSize = 5003
        val maxBits = 12
        val maxMaxCode = 1 shl maxBits
        val gInitBits = initCodeSize + 1
        val clearCode = 1 shl (gInitBits - 1)
        val eofCode = clearCode + 1

        val hTab = IntArray(hSize) { -1 }
        val codeTab = IntArray(hSize)
        val bits = BitPacker()
        var nBits = gInitBits
        var maxCode = (1 shl nBits) - 1
        var freeEnt = clearCode + 2
        var clearFlag = false

        var hShift = 0
        var f = hSize
        while (f < 65536) {
            hShift++
            f *= 2
        }
        hShift = 8 - hShift

        fun emit(code: Int) {
            bits.write(code, nBits)
            if (freeEnt > maxCode || clearFlag) {
                if (clearFlag) {
                    nBits = gInitBits
                    maxCode = (1 shl nBits) - 1
                    clearFlag = false
                } else {
                    nBits++
                    maxCode = if (nBits == maxBits) maxMaxCode else (1 shl nBits) - 1
                }
            }
        }

        fun clearBlock() {
            java.util.Arrays.fill(hTab, -1)
            freeEnt = clearCode + 2
            clearFlag = true
            emit(clearCode)
        }

        emit(clearCode)
        if (pixels.isNotEmpty()) {
            var ent = pixels[0].toInt() and 0xFF
            var idx = 1
            while (idx < pixels.size) {
                val c = pixels[idx++].toInt() and 0xFF
                val fCode = (c shl maxBits) + ent
                var i = (c shl hShift) xor ent
                var found = false
                if (hTab[i] == fCode) {
                    ent = codeTab[i]
                    found = true
                } else if (hTab[i] >= 0) {
                    var disp = hSize - i
                    if (i == 0) disp = 1
                    do {
                        i -= disp
                        if (i < 0) i += hSize
                        if (hTab[i] == fCode) {
                            ent = codeTab[i]
                            found = true
                            break
                        }
                    } while (hTab[i] >= 0)
                }
                if (found) continue
                emit(ent)
                ent = c
                if (freeEnt < maxMaxCode) {
                    codeTab[i] = freeEnt++
                    hTab[i] = fCode
                } else {
                    clearBlock()
                }
            }
            emit(ent)
        }
        emit(eofCode)
        return bits.toByteArray()
    }

    private fun writeShort(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    private class BitPacker {
        private val bytes = ByteArrayOutputStream()
        private var acc = 0
        private var bits = 0

        fun write(value: Int, width: Int) {
            acc = acc or ((value and ((1 shl width) - 1)) shl bits)
            bits += width
            while (bits >= 8) {
                bytes.write(acc and 0xFF)
                acc = acc ushr 8
                bits -= 8
            }
        }

        fun toByteArray(): ByteArray {
            if (bits > 0) bytes.write(acc and 0xFF)
            return bytes.toByteArray()
        }
    }
}
