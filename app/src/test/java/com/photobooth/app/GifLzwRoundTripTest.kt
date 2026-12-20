package com.photobooth.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

/** Round-trips the GIF LZW compressor through an independent decoder. */
class GifLzwRoundTripTest {

    private fun decode(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val prefix = IntArray(4096)
        val suffix = IntArray(4096)
        val stack = IntArray(4097)
        var codeSize = 9
        var next = 258
        var oldCode = -1
        var firstChar = 0
        var bitPos = 0
        fun read(): Int {
            if (bitPos + codeSize > data.size * 8) return -1
            var v = 0
            for (i in 0 until codeSize) {
                val byte = data[(bitPos + i) shr 3].toInt() and 0xFF
                if ((byte shr ((bitPos + i) and 7)) and 1 == 1) v = v or (1 shl i)
            }
            bitPos += codeSize
            return v
        }
        while (true) {
            val code = read()
            if (code < 0) break
            if (code == 256) {
                codeSize = 9
                next = 258
                oldCode = -1
                continue
            }
            if (code == 257) break
            if (oldCode == -1) {
                out.write(code)
                oldCode = code
                firstChar = code
                continue
            }
            var sp = 0
            var c = code
            if (c >= next) {
                stack[sp++] = firstChar
                c = oldCode
            }
            while (c >= 258) {
                stack[sp++] = suffix[c]
                c = prefix[c]
            }
            firstChar = c
            stack[sp++] = c
            while (sp > 0) out.write(stack[--sp])
            if (next < 4096) {
                prefix[next] = oldCode
                suffix[next] = firstChar
                next++
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            oldCode = code
        }
        return out.toByteArray()
    }

    private fun check(pixels: ByteArray) {
        val packed = BoomerangGifEncoder.lzwCompress(pixels)
        assertArrayEquals(pixels, decode(packed))
    }

    @Test fun tiny() {
        check(byteArrayOf(5))
        check(byteArrayOf(5, 5))
        check(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9))
    }

    @Test fun longRun() {
        check(ByteArray(200_000) { 7 })
    }

    @Test fun randomNoise() {
        val rnd = Random(42)
        check(ByteArray(300_000).also { rnd.nextBytes(it) })
    }

    @Test fun smallPalettes() {
        val rnd = Random(7)
        for (colors in intArrayOf(2, 3, 16, 64, 255)) {
            check(ByteArray(120_000) { rnd.nextInt(colors).toByte() })
        }
    }

    @Test fun photoLikeAndCompresses() {
        val rnd = Random(1)
        val w = 400
        val h = 600
        val pixels = ByteArray(w * h) { i ->
            val x = i % w
            val y = i / w
            // smooth gradients + a little noise, like a dithered photo
            (((x / 6) + (y / 9) * 3 + rnd.nextInt(3)) and 0xFF).toByte()
        }
        val packed = BoomerangGifEncoder.lzwCompress(pixels)
        assertArrayEquals(pixels, decode(packed))
        assertTrue("expected real compression, got ${packed.size} of ${pixels.size}", packed.size < pixels.size)
    }
}
