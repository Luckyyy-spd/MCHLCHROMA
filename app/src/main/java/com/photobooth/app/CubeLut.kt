package com.photobooth.app

import android.graphics.Bitmap

/** IRIDAS/Adobe `.cube` 3D LUT. */
class CubeLut(
    val title: String,
    val size: Int,
    private val table: FloatArray,
    private val domainMinR: Float,
    private val domainMinG: Float,
    private val domainMinB: Float,
    private val domainMaxR: Float,
    private val domainMaxG: Float,
    private val domainMaxB: Float,
) {
    fun applyTo(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val size = this.size
        val last = (size - 1).coerceAtLeast(1)
        val table = this.table
        val unitDomain = domainMinR == 0f && domainMinG == 0f && domainMinB == 0f &&
            domainMaxR == 1f && domainMaxG == 1f && domainMaxB == 1f
        val scale = last / 255f
        val invRangeR = last / ((domainMaxR - domainMinR).let { if (it == 0f) 1f else it })
        val invRangeG = last / ((domainMaxG - domainMinG).let { if (it == 0f) 1f else it })
        val invRangeB = last / ((domainMaxB - domainMinB).let { if (it == 0f) 1f else it })
        val minR = domainMinR
        val minG = domainMinG
        val minB = domainMinB

        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c ushr 24
            if (a == 0) continue
            val r255 = (c shr 16) and 0xff
            val g255 = (c shr 8) and 0xff
            val b255 = c and 0xff
            val rf = if (unitDomain) {
                r255 * scale
            } else {
                ((r255 / 255f - minR) * invRangeR).coerceIn(0f, last.toFloat())
            }
            val gf = if (unitDomain) {
                g255 * scale
            } else {
                ((g255 / 255f - minG) * invRangeG).coerceIn(0f, last.toFloat())
            }
            val bf = if (unitDomain) {
                b255 * scale
            } else {
                ((b255 / 255f - minB) * invRangeB).coerceIn(0f, last.toFloat())
            }

            val r0 = rf.toInt().coerceIn(0, last)
            val g0 = gf.toInt().coerceIn(0, last)
            val b0 = bf.toInt().coerceIn(0, last)
            val r1 = if (r0 >= last) last else r0 + 1
            val g1 = if (g0 >= last) last else g0 + 1
            val b1 = if (b0 >= last) last else b0 + 1
            val tr = rf - r0
            val tg = gf - g0
            val tb = bf - b0

            val i000 = (r0 + size * (g0 + size * b0)) * 3
            val i100 = (r1 + size * (g0 + size * b0)) * 3
            val i010 = (r0 + size * (g1 + size * b0)) * 3
            val i110 = (r1 + size * (g1 + size * b0)) * 3
            val i001 = (r0 + size * (g0 + size * b1)) * 3
            val i101 = (r1 + size * (g0 + size * b1)) * 3
            val i011 = (r0 + size * (g1 + size * b1)) * 3
            val i111 = (r1 + size * (g1 + size * b1)) * 3

            val or = lerp(
                lerp(lerp(table[i000], table[i100], tr), lerp(table[i010], table[i110], tr), tg),
                lerp(lerp(table[i001], table[i101], tr), lerp(table[i011], table[i111], tr), tg),
                tb,
            )
            val og = lerp(
                lerp(lerp(table[i000 + 1], table[i100 + 1], tr), lerp(table[i010 + 1], table[i110 + 1], tr), tg),
                lerp(lerp(table[i001 + 1], table[i101 + 1], tr), lerp(table[i011 + 1], table[i111 + 1], tr), tg),
                tb,
            )
            val ob = lerp(
                lerp(lerp(table[i000 + 2], table[i100 + 2], tr), lerp(table[i010 + 2], table[i110 + 2], tr), tg),
                lerp(lerp(table[i001 + 2], table[i101 + 2], tr), lerp(table[i011 + 2], table[i111 + 2], tr), tg),
                tb,
            )
            val ri = (or * 255f + 0.5f).toInt().coerceIn(0, 255)
            val gi = (og * 255f + 0.5f).toInt().coerceIn(0, 255)
            val bi = (ob * 255f + 0.5f).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (ri shl 16) or (gi shl 8) or bi
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    companion object {
        private const val MAX_SIZE = 65

        fun parse(text: String): CubeLut {
            var title = "LUT"
            var size = 0
            var size1d = 0
            var minR = 0f
            var minG = 0f
            var minB = 0f
            var maxR = 1f
            var maxG = 1f
            var maxB = 1f
            val triple = FloatArray(3)
            var table: FloatArray? = null
            var write = 0
            var skip1dLeft = -1

            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line[0] == '#') continue
                val first = line[0]
                if (first == 'T' || first == 't' || first == 'L' || first == 'l' || first == 'D' || first == 'd') {
                    when {
                        line.startsWith("TITLE", ignoreCase = true) -> {
                            title = line.substringAfter("TITLE", title).trim().trim('"')
                        }
                        line.startsWith("LUT_3D_SIZE", ignoreCase = true) -> {
                            size = line.substringAfter("LUT_3D_SIZE").trim().toIntOrNull() ?: 0
                        }
                        line.startsWith("LUT_1D_SIZE", ignoreCase = true) -> {
                            size1d = line.substringAfter("LUT_1D_SIZE").trim().toIntOrNull() ?: 0
                        }
                        line.startsWith("DOMAIN_MIN", ignoreCase = true) -> {
                            if (parseThreeFloats(line.substringAfter("DOMAIN_MIN"), triple)) {
                                minR = triple[0]
                                minG = triple[1]
                                minB = triple[2]
                            }
                        }
                        line.startsWith("DOMAIN_MAX", ignoreCase = true) -> {
                            if (parseThreeFloats(line.substringAfter("DOMAIN_MAX"), triple)) {
                                maxR = triple[0]
                                maxG = triple[1]
                                maxB = triple[2]
                            }
                        }
                    }
                    continue
                }
                if (!parseThreeFloats(line, triple)) continue
                if (size !in 2..MAX_SIZE) continue
                if (table == null) {
                    skip1dLeft = if (size1d in 2..MAX_SIZE) size1d else 0
                    table = FloatArray(size * size * size * 3)
                }
                if (skip1dLeft > 0) {
                    skip1dLeft--
                    continue
                }
                val dest = table
                if (write + 2 >= dest.size) continue
                dest[write++] = triple[0]
                dest[write++] = triple[1]
                dest[write++] = triple[2]
            }
            if (size !in 2..MAX_SIZE) {
                throw IllegalArgumentException("LUT_3D_SIZE must be 2–$MAX_SIZE")
            }
            val dest = table ?: throw IllegalArgumentException("LUT data is incomplete")
            if (write < dest.size) {
                throw IllegalArgumentException("LUT data is incomplete")
            }
            return CubeLut(title, size, dest, minR, minG, minB, maxR, maxG, maxB)
        }

        private fun parseThreeFloats(line: String, out: FloatArray): Boolean {
            var i = 0
            val n = line.length
            var count = 0
            while (i < n && count < 3) {
                while (i < n && line[i] <= ' ') i++
                if (i >= n) break
                val start = i
                while (i < n && line[i] > ' ') i++
                try {
                    out[count] = line.substring(start, i).toFloat()
                } catch (_: NumberFormatException) {
                    return false
                }
                count++
            }
            return count == 3
        }
    }
}
