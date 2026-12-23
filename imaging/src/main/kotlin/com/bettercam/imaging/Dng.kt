package com.bettercam.imaging

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** Lens shading as measured by the camera: multiply each colour site by the map to even out the corners. */
class GainMap(
    val top: Int, val left: Int, val rowPitch: Int, val colPitch: Int, val rows: Int, val cols: Int,
    val spacingV: Double, val spacingH: Double, val originV: Double, val originH: Double, val gains: FloatArray,
)

/** Unprocessed sensor data with what is needed to turn it into a picture. */
class RawImage(
    val width: Int, val height: Int, val data: ShortArray,
    /** Colour of each site in the 2x2 pattern, row by row: 0 red, 1 green, 2 blue. */
    val pattern: IntArray,
    val black: FloatArray, val white: Float,
    /** What a neutral grey looks like to the sensor, green = 1. */
    val neutral: FloatArray,
    /** White-balanced camera colour to linear sRGB, row by row. */
    val toSrgb: FloatArray,
    val gainMaps: List<GainMap> = emptyList(),
    /** Clockwise degrees to upright. */
    val rotation: Int = 0,
    val crop: IntArray = intArrayOf(0, 0, width, height),
)

/** Reads the uncompressed DNG files Android cameras write. Anything else is refused. */
object Dng {
    private class Tag(val type: Int, val count: Int, val at: Int)

    fun read(file: File, maxPixels: Int = Int.MAX_VALUE): RawImage = RandomAccessFile(file, "r").use { f ->
        if (f.length() > Int.MAX_VALUE) throw IOException("File too large")
        read(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length()), maxPixels)
    }

    fun read(b: ByteBuffer, maxPixels: Int = Int.MAX_VALUE): RawImage = try { parse(b, maxPixels) }
    catch (e: IndexOutOfBoundsException) { throw IOException("Damaged DNG", e) }
    catch (e: IllegalArgumentException) { throw IOException("Damaged DNG", e) }
    catch (e: java.nio.BufferUnderflowException) { throw IOException("Damaged DNG", e) }

    private fun parse(b: ByteBuffer, maxPixels: Int): RawImage {
        b.order(if (b.get(0) == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        if (b.getShort(2).toInt() != 42) throw IOException("Not a TIFF file")
        val first = directory(b, b.getInt(4))
        val all = listOf(first) + (first[330]?.let { t -> List(t.count) { directory(b, number(b, t, it).toInt()) } }.orEmpty())
        val raw = all.firstOrNull { d -> d[262]?.let { number(b, it).toInt() } == 32803 } ?: throw IOException("No sensor data")
        fun tag(id: Int) = raw[id] ?: first[id]
        fun ints(id: Int) = tag(id)?.let { t -> IntArray(t.count) { number(b, t, it).toInt() } }
        fun floats(id: Int) = tag(id)?.let { t -> FloatArray(t.count) { number(b, t, it).toFloat() } }

        val w = ints(256)!![0]
        val h = ints(257)!![0]
        if (w < 8 || h < 8 || w.toLong() * h > maxPixels) throw IOException("Unsuitable size ${w}x$h")
        if ((ints(259)?.get(0) ?: 1) != 1 || (ints(258)?.get(0) ?: 16) != 16) throw IOException("Compressed or packed data")
        val pattern = tag(33422)?.let { t -> IntArray(t.count) { b.get(t.at + it).toInt() } }
        if (pattern == null || pattern.sorted() != listOf(0, 1, 1, 2)) throw IOException("Not a Bayer sensor")

        // Checked before reserving memory: a damaged header can claim any size.
        if (w.toLong() * h * 2 > b.capacity()) throw IOException("Data missing")
        val data = ShortArray(w * h)
        val offsets = ints(273) ?: throw IOException("No strips")
        val perStrip = ints(278)?.get(0)?.takeIf { it > 0 } ?: h
        for ((i, offset) in offsets.withIndex()) {
            val row = i * perStrip
            if (row >= h) break
            val strip = b.duplicate().order(b.order())
            strip.position(offset)
            strip.asShortBuffer().get(data, row * w, minOf(perStrip, h - row) * w)
        }
        val black = floats(50714) ?: floatArrayOf(0f)
        val neutral = floats(50728)?.takeIf { n -> n.size == 3 && n.all { it > 0.01f } } ?: throw IOException("No white balance")
        val green = neutral[1]
        for (i in 0..2) neutral[i] /= green
        // Android writes DefaultCrop relative to the active area.
        val active = ints(50829) ?: intArrayOf(0, 0, h, w)
        val origin = floats(50719) ?: floatArrayOf(0f, 0f)
        val size = floats(50720) ?: floatArrayOf((active[3] - active[1]).toFloat(), (active[2] - active[0]).toFloat())
        val x = (active[1] + origin[0].toInt()).coerceIn(0, w - 1)
        val y = (active[0] + origin[1].toInt()).coerceIn(0, h - 1)
        return RawImage(
            w, h, data, pattern, FloatArray(4) { black[if (black.size >= 4) it else 0] }, floats(50717)?.get(0) ?: 65535f, neutral,
            matrix(neutral, floats(50721), floats(50722), floats(50964), floats(50965)),
            tag(51009)?.let { gainMaps(b, it) }.orEmpty(),
            when (ints(274)?.get(0)) { 3 -> 180; 6 -> 90; 8 -> 270; else -> 0 },
            intArrayOf(x, y, size[0].toInt().coerceIn(1, w - x), size[1].toInt().coerceIn(1, h - y)),
        )
    }

    private val SIZES = intArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8, 4)

    private fun directory(b: ByteBuffer, at: Int): Map<Int, Tag> {
        val n = b.getShort(at).toInt() and 0xFFFF
        return (0 until n).associate { i ->
            val e = at + 2 + i * 12
            val type = b.getShort(e + 2).toInt()
            val count = b.getInt(e + 4)
            val long = count.toLong() * (SIZES.getOrNull(type) ?: 1) > 4
            (b.getShort(e).toInt() and 0xFFFF) to Tag(type, count, if (long) b.getInt(e + 8) else e + 8)
        }
    }

    private fun number(b: ByteBuffer, t: Tag, i: Int = 0): Double {
        if (i >= t.count) throw IOException("Missing value")
        val at = t.at + i * SIZES[t.type]
        fun u(p: Int) = (b.getInt(p).toLong() and 0xFFFFFFFFL).toDouble()
        return when (t.type) {
            1, 7 -> (b.get(at).toInt() and 0xFF).toDouble()
            3 -> (b.getShort(at).toInt() and 0xFFFF).toDouble()
            4, 13 -> u(at)
            5 -> u(at) / u(at + 4).coerceAtLeast(1.0)
            8 -> b.getShort(at).toDouble()
            9 -> b.getInt(at).toDouble()
            10 -> b.getInt(at).toDouble() / b.getInt(at + 4).let { if (it == 0) 1 else it }
            11 -> b.getFloat(at).toDouble()
            12 -> b.getDouble(at)
            else -> throw IOException("Unexpected type ${t.type}")
        }
    }

    /** Opcode lists are big-endian whatever the file says. */
    private fun gainMaps(source: ByteBuffer, t: Tag): List<GainMap> {
        val b = source.duplicate().order(ByteOrder.BIG_ENDIAN)
        val out = ArrayList<GainMap>()
        var at = t.at + 4
        repeat(b.getInt(t.at)) {
            val id = b.getInt(at)
            val length = b.getInt(at + 12)
            val p = at + 16
            if (id == 9) {
                val v = b.getInt(p + 32)
                val h = b.getInt(p + 36)
                // One plane per map, as Android writes them.
                if (v in 1..512 && h in 1..512 && b.getInt(p + 72) == 1) out += GainMap(
                    b.getInt(p), b.getInt(p + 4), b.getInt(p + 24), b.getInt(p + 28), v, h,
                    b.getDouble(p + 40), b.getDouble(p + 48), b.getDouble(p + 56), b.getDouble(p + 64), FloatArray(v * h) { b.getFloat(p + 76 + it * 4) },
                )
            }
            at = p + length
        }
        return out
    }

    private val WARM = floatArrayOf(1.0985f, 1f, 0.3558f)   // illuminant A, XYZ
    private val COOL = floatArrayOf(0.9505f, 1f, 1.0890f)   // D65
    private val D50_TO_SRGB = floatArrayOf(3.1338561f, -1.6168667f, -0.4906146f, -0.9787684f, 1.9161415f, 0.0334540f, 0.0719453f, -0.2289914f, 1.4052427f)
    private val XYZ_TO_SRGB = floatArrayOf(3.2404542f, -1.5371385f, -0.4985314f, -0.9692660f, 1.8760108f, 0.0415560f, 0.0556434f, -0.2040259f, 1.0572252f)

    /**
     * Sensors are calibrated under a warm and a cool light; the measured white tells how far this scene lies between them.
     * Android always writes the warm calibration first or gives both the same light, in which case the two agree anyway.
     */
    private fun matrix(neutral: FloatArray, colour1: FloatArray?, colour2: FloatArray?, forward1: FloatArray?, forward2: FloatArray?): FloatArray {
        var t = 1f
        if (colour1 != null && colour2 != null) {
            fun balance(m: FloatArray, light: FloatArray) = times(m, light).let { Math.log((it[0] / it[2]).coerceAtLeast(1e-3f).toDouble()) }
            val warm = balance(colour1, WARM)
            val cool = balance(colour2, COOL)
            if (Math.abs(warm - cool) > 0.05) t = ((Math.log((neutral[0] / neutral[2]).toDouble()) - warm) / (cool - warm)).toFloat().coerceIn(0f, 1f)
        }
        fun blend(a: FloatArray?, b: FloatArray?): FloatArray? = if (a == null || b == null) b ?: a else FloatArray(9) { lerp(a[it], b[it], t) }
        val forward = blend(forward1, forward2)?.takeIf { it.any { v -> v != 0f } }
        val m = if (forward != null) product(D50_TO_SRGB, forward)
        else invert(product(blend(colour1, colour2) ?: throw IOException("No colour matrix"), invert(XYZ_TO_SRGB)))
        // White has to stay white, whatever rounding the calibration went through.
        for (r in 0..2) {
            val sum = m[r * 3] + m[r * 3 + 1] + m[r * 3 + 2]
            if (sum < 0.05f) throw IOException("Unusable colour matrix")
            if (forward != null) for (c in 0..2) m[r * 3 + c] /= sum
        }
        if (forward == null) {
            for (r in 0..2) for (c in 0..2) m[r * 3 + c] *= neutral[c]
            for (r in 0..2) { val sum = m[r * 3] + m[r * 3 + 1] + m[r * 3 + 2]; for (c in 0..2) m[r * 3 + c] /= sum }
        }
        return m
    }

    private fun times(m: FloatArray, v: FloatArray) = FloatArray(3) { m[it * 3] * v[0] + m[it * 3 + 1] * v[1] + m[it * 3 + 2] * v[2] }
    private fun product(a: FloatArray, b: FloatArray) = FloatArray(9) { i -> (0..2).sumOf { (a[i / 3 * 3 + it] * b[it * 3 + i % 3]).toDouble() }.toFloat() }
    private fun invert(m: FloatArray): FloatArray {
        val c0 = m[4] * m[8] - m[5] * m[7]
        val c1 = m[5] * m[6] - m[3] * m[8]
        val c2 = m[3] * m[7] - m[4] * m[6]
        val d = m[0] * c0 + m[1] * c1 + m[2] * c2
        if (Math.abs(d) < 1e-9f) throw IOException("Unusable colour matrix")
        return floatArrayOf(
            c0 / d, (m[2] * m[7] - m[1] * m[8]) / d, (m[1] * m[5] - m[2] * m[4]) / d,
            c1 / d, (m[0] * m[8] - m[2] * m[6]) / d, (m[2] * m[3] - m[0] * m[5]) / d,
            c2 / d, (m[1] * m[6] - m[0] * m[7]) / d, (m[0] * m[4] - m[1] * m[3]) / d,
        )
    }
}
