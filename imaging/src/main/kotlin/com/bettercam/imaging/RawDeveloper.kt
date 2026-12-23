package com.bettercam.imaging

import kotlin.math.abs
import kotlin.math.exp

/**
 * Turns sensor data into a photo without the phone maker's processing: no sharpening halos and no smeared texture.
 * Detail stays as the lens drew it, with its natural fine grain.
 */
object RawDeveloper {
    /** Fixed-point one; leaves room for a stop of overshoot. */
    private const val ONE = 32768f
    private const val TABLE = 8192

    /**
     * @param brightness mean encoded luminance to aim for, normally that of the phone's own picture of the same moment.
     * @param cleanColour how strongly blotches of false colour are removed, 0..1; brightness detail is never touched.
     */
    fun develop(raw: RawImage, brightness: Float = 0.42f, cleanColour: Float = 0.7f): Raster {
        val w = raw.width
        val h = raw.height
        val sites = CharArray(w * h)
        level(raw, sites)
        val green = green(sites, raw.pattern, w, h)

        val m = raw.toSrgb
        val gain = exposure(sites, green, raw, brightness)
        val table = FloatArray(TABLE + 2) { tone(it / TABLE.toFloat() * gain) }
        val (cx, cy, cw, ch) = raw.crop
        val out = Raster(cw, ch)
        Parallel.rows(ch) { from, to ->
            val c = FloatArray(3)
            for (y in from until to) for (x in 0 until cw) {
                colour(sites, green, raw.pattern, w, h, x + cx, y + cy, c)
                // Past the point where one channel is full, colour is a guess: white is the honest answer.
                val r = minOf(c[0], 1f)
                val g = minOf(c[1], 1f)
                val b = minOf(c[2], 1f)
                out.pixels[y * cw + x] = pack(
                    curve(table, m[0] * r + m[1] * g + m[2] * b), curve(table, m[3] * r + m[4] * g + m[5] * b), curve(table, m[6] * r + m[7] * g + m[8] * b),
                )
            }
        }
        return Detail.cleanColour(out, cleanColour)
    }

    private fun curve(table: FloatArray, v: Float): Int {
        if (v <= 0f) return 0
        if (v >= 1f) return toByte(table[TABLE])
        val f = v * TABLE
        val i = f.toInt()
        return toByte(table[i] + (table[i + 1] - table[i]) * (f - i))
    }

    /** A straight line for shadows and skin, a long shoulder for highlights, then a touch of contrast. */
    internal fun tone(v: Float): Float {
        val knee = 0.5f
        val x = if (v <= knee) v else knee + (1f - knee) * (1f - exp(-(v - knee) / (1f - knee)))
        val e = ColorMath.toEncoded(x.coerceIn(0f, 1f))
        return e + 0.22f * e * (1f - e) * (2f * e - 0.9f)
    }

    /** Black level, lens shading and white balance. */
    private fun level(raw: RawImage, out: CharArray) {
        val w = raw.width
        Parallel.rows(raw.height) { from, to ->
            for (y in from until to) for (side in 0..1) {
                val site = (y and 1) * 2 + side
                val black = raw.black[site]
                val scale = ONE / (raw.white - black) / raw.neutral[raw.pattern[site]]
                val map = raw.gainMaps.firstOrNull { g -> (y - g.top) % g.rowPitch == 0 && (side - g.left) % g.colPitch == 0 }
                var x = side
                while (x < w) {
                    var v = ((raw.data[y * w + x].toInt() and 0xFFFF) - black) * scale
                    if (map != null) v *= gain(map, (y + 0.5) / raw.height, (x + 0.5) / w)
                    out[y * w + x] = (v + 0.5f).coerceIn(0f, 65535f).toInt().toChar()
                    x += 2
                }
            }
        }
    }

    private fun gain(g: GainMap, v: Double, h: Double): Float {
        val fy = (if (g.rows > 1) (v - g.originV) / g.spacingV else 0.0).coerceIn(0.0, g.rows - 1.0)
        val fx = (if (g.cols > 1) (h - g.originH) / g.spacingH else 0.0).coerceIn(0.0, g.cols - 1.0)
        val y = fy.toInt()
        val x = fx.toInt()
        val y1 = minOf(y + 1, g.rows - 1)
        val x1 = minOf(x + 1, g.cols - 1)
        val tx = (fx - x).toFloat()
        return lerp(lerp(g.gains[y * g.cols + x], g.gains[y * g.cols + x1], tx), lerp(g.gains[y1 * g.cols + x], g.gains[y1 * g.cols + x1], tx), (fy - y).toFloat())
    }

    /** Fills in green along edges rather than across them (after Hamilton and Adams). */
    private fun green(s: CharArray, pattern: IntArray, w: Int, h: Int): CharArray {
        val out = CharArray(w * h)
        Parallel.rows(h) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                val i = y * w + x
                if (pattern[(y and 1) * 2 + (x and 1)] == 1) { out[i] = s[i]; continue }
                // Mirrored at the borders in steps of two, so that every sample keeps its colour.
                val l = if (x > 0) i - 1 else i + 1
                val r = if (x < w - 1) i + 1 else i - 1
                val u = if (y > 0) i - w else i + w
                val d = if (y < h - 1) i + w else i - w
                val l2 = if (x > 1) i - 2 else i + 2
                val r2 = if (x < w - 2) i + 2 else i - 2
                val u2 = if (y > 1) i - 2 * w else i + 2 * w
                val d2 = if (y < h - 2) i + 2 * w else i - 2 * w
                val c = 2 * s[i].code
                val bendH = c - s[l2].code - s[r2].code
                val bendV = c - s[u2].code - s[d2].code
                val slopeH = (abs(s[l].code - s[r].code) + abs(bendH)).toFloat() + 24f
                val slopeV = (abs(s[u].code - s[d].code) + abs(bendV)).toFloat() + 24f
                val gh = (s[l].code + s[r].code) * 0.5f + bendH * 0.25f
                val gv = (s[u].code + s[d].code) * 0.5f + bendV * 0.25f
                val wh = slopeV * slopeV
                val wv = slopeH * slopeH
                // Overshoot next to hard edges would draw the very halos this is meant to avoid.
                val low = minOf(minOf(s[l].code, s[r].code), minOf(s[u].code, s[d].code))
                val high = maxOf(maxOf(s[l].code, s[r].code), maxOf(s[u].code, s[d].code))
                out[i] = ((gh * wh + gv * wv) / (wh + wv)).coerceIn(low.toFloat(), high.toFloat()).toInt().toChar()
            }
        }
        return out
    }

    /** Red and blue follow green: their difference to it changes slowly, even across edges. */
    private fun colour(s: CharArray, green: CharArray, pattern: IntArray, w: Int, h: Int, x: Int, y: Int, out: FloatArray) {
        val i = y * w + x
        val g = green[i].code
        val here = pattern[(y and 1) * 2 + (x and 1)]
        val l = if (x > 0) -1 else 1
        val r = if (x < w - 1) 1 else -1
        val u = if (y > 0) -w else w
        val d = if (y < h - 1) w else -w
        fun gap(at: Int) = s[at].code - green[at].code
        out[1] = g / ONE
        if (here == 1) {
            val beside = pattern[(y and 1) * 2 + (x and 1 xor 1)]
            out[beside] = (g + (gap(i + l) + gap(i + r)) * 0.5f).coerceAtLeast(0f) / ONE
            out[2 - beside] = (g + (gap(i + u) + gap(i + d)) * 0.5f).coerceAtLeast(0f) / ONE
        } else {
            out[here] = s[i].code / ONE
            out[2 - here] = (g + (gap(i + u + l) + gap(i + u + r) + gap(i + d + l) + gap(i + d + r)) * 0.25f).coerceAtLeast(0f) / ONE
        }
    }

    /** The gain that brings the finished picture to the wanted mean brightness. */
    private fun exposure(s: CharArray, green: CharArray, raw: RawImage, wanted: Float): Float {
        val (cx, cy, cw, ch) = raw.crop
        val m = raw.toSrgb
        val samples = ArrayList<Float>()
        val c = FloatArray(3)
        val step = maxOf(1, maxOf(cw, ch) / 180)
        for (y in cy until cy + ch step step) for (x in cx until cx + cw step step) {
            colour(s, green, raw.pattern, raw.width, raw.height, x, y, c)
            for (k in 0..2) c[k] = minOf(c[k], 1f)
            samples += 0.2126f * (m[0] * c[0] + m[1] * c[1] + m[2] * c[2]) + 0.7152f * (m[3] * c[0] + m[4] * c[1] + m[5] * c[2]) + 0.0722f * (m[6] * c[0] + m[7] * c[1] + m[8] * c[2])
        }
        var low = 0.5f
        var high = 16f
        repeat(18) {
            val mid = (low + high) / 2
            var sum = 0f
            for (v in samples) sum += tone(maxOf(0f, v) * mid)
            if (sum / samples.size < wanted) low = mid else high = mid
        }
        return (low + high) / 2
    }
}

/** Mean encoded luminance. */
fun Raster.meanLuma(): Float = lumaPlane(160).data.average().toFloat()
