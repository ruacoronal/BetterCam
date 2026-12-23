package com.bettercam.imaging

/** An RGB cube of [size]^3 nodes; red varies fastest, as in .cube files and GL 3D textures. */
class Lut3D(val size: Int, val data: FloatArray) {
    init {
        require(size in 2..65) { "Unsupported LUT size $size" }
        require(data.size == size * size * size * 3) { "LUT data does not match its size" }
    }

    /** Tetrahedral interpolation: keeps the grey axis neutral, unlike trilinear. */
    fun sample(c: FloatArray) {
        val n = size - 1
        val fr = c[0].coerceIn(0f, 1f) * n
        val fg = c[1].coerceIn(0f, 1f) * n
        val fb = c[2].coerceIn(0f, 1f) * n
        val r = fr.toInt().coerceAtMost(n - 1)
        val g = fg.toInt().coerceAtMost(n - 1)
        val b = fb.toInt().coerceAtMost(n - 1)
        interpolate((r + (g + b * size) * size) * 3, fr - r, fg - g, fb - b, c)
    }

    private fun interpolate(base: Int, r: Float, g: Float, b: Float, out: FloatArray) {
        val dr = 3
        val dg = size * 3
        val db = size * size * 3
        val end = base + dr + dg + db
        // Walk from the darkest to the brightest corner along the axes in order of their fractions.
        val first: Int
        val second: Int
        val hi: Float
        val mid: Float
        val lo: Float
        if (r >= g) {
            if (g >= b) { first = dr; second = dr + dg; hi = r; mid = g; lo = b }
            else if (r >= b) { first = dr; second = dr + db; hi = r; mid = b; lo = g }
            else { first = db; second = db + dr; hi = b; mid = r; lo = g }
        } else {
            if (b >= g) { first = db; second = db + dg; hi = b; mid = g; lo = r }
            else if (b >= r) { first = dg; second = dg + db; hi = g; mid = b; lo = r }
            else { first = dg; second = dg + dr; hi = g; mid = r; lo = b }
        }
        val w0 = 1f - hi
        val w1 = hi - mid
        val w2 = mid - lo
        for (i in 0..2) {
            out[i] = data[base + i] * w0 + data[base + first + i] * w1 + data[base + second + i] * w2 + data[end + i] * lo
        }
    }

    /** Applies the cube to 8-bit pixels in place. */
    fun apply(raster: Raster) {
        val n = size - 1
        val cell = IntArray(256) { (it * n / 255f).toInt().coerceAtMost(n - 1) }
        val frac = FloatArray(256) { it * n / 255f - cell[it] }
        val px = raster.pixels
        val w = raster.width
        Parallel.rows(raster.height) { from, to ->
            val c = FloatArray(3)
            var lastIn = 0
            var lastOut = 0
            var primed = false
            for (i in from * w until to * w) {
                val p = px[i]
                if (primed && p == lastIn) {
                    px[i] = lastOut
                    continue
                }
                val r = p ushr 16 and 0xFF
                val g = p ushr 8 and 0xFF
                val b = p and 0xFF
                interpolate((cell[r] + (cell[g] + cell[b] * size) * size) * 3, frac[r], frac[g], frac[b], c)
                lastIn = p
                lastOut = pack(toByte(c[0]), toByte(c[1]), toByte(c[2]))
                primed = true
                px[i] = lastOut
            }
        }
    }

    /** RGBA8 texels for a GL_TEXTURE_3D upload. */
    fun toRgba8(): ByteArray {
        val out = ByteArray(size * size * size * 4)
        for (i in 0 until size * size * size) {
            for (k in 0..2) out[i * 4 + k] = toByte(data[i * 3 + k]).toByte()
            out[i * 4 + 3] = -1
        }
        return out
    }

    companion object {
        const val DEFAULT_SIZE = 33

        fun bake(size: Int = DEFAULT_SIZE, transform: (FloatArray) -> Unit): Lut3D {
            val data = FloatArray(size * size * size * 3)
            val n = (size - 1).toFloat()
            Parallel.rows(size, minRows = 2) { from, to ->
                val c = FloatArray(3)
                for (b in from until to) for (g in 0 until size) for (r in 0 until size) {
                    c[0] = r / n
                    c[1] = g / n
                    c[2] = b / n
                    transform(c)
                    val i = (r + (g + b * size) * size) * 3
                    for (k in 0..2) data[i + k] = c[k].coerceIn(0f, 1f)
                }
            }
            return Lut3D(size, data)
        }

        val IDENTITY: Lut3D by lazy { bake(2) { } }
    }
}

/** Reads and writes Adobe/Resolve .cube files. */
object CubeFile {
    class FormatException(message: String) : Exception(message)

    fun parse(lines: Sequence<String>): Lut3D {
        var size = 0
        var data = FloatArray(0)
        var filled = 0
        val min = floatArrayOf(0f, 0f, 0f)
        val max = floatArrayOf(1f, 1f, 1f)
        for (raw in lines) {
            val line = raw.substringBefore('#').trim().removePrefix("\uFEFF")
            if (line.isEmpty()) continue
            val t = line.split(WHITESPACE)
            when (t[0].uppercase()) {
                "TITLE", "LUT_3D_INPUT_RANGE" -> Unit
                "LUT_1D_SIZE" -> throw FormatException("1D LUTs are not supported")
                "LUT_3D_SIZE" -> {
                    size = t.getOrNull(1)?.toIntOrNull() ?: 0
                    if (size !in 2..65) throw FormatException("LUT size must be 2..65")
                    data = FloatArray(size * size * size * 3)
                }
                "DOMAIN_MIN" -> readTriple(t, 1, min)
                "DOMAIN_MAX" -> readTriple(t, 1, max)
                else -> {
                    if (size == 0) throw FormatException("Missing LUT_3D_SIZE")
                    if (filled + 3 > data.size) throw FormatException("Too many entries")
                    val c = FloatArray(3)
                    readTriple(t, 0, c)
                    for (k in 0..2) data[filled++] = c[k].coerceIn(0f, 1f)
                }
            }
        }
        if (size == 0) throw FormatException("Missing LUT_3D_SIZE")
        if (filled != data.size) throw FormatException("Expected ${data.size / 3} entries, found ${filled / 3}")
        if (min.any { it != 0f } || max.any { it != 1f }) throw FormatException("Only the 0..1 domain is supported")
        // Large cubes cost memory bandwidth for no visible gain on 8-bit sources.
        val lut = Lut3D(size, data)
        return if (size <= Lut3D.DEFAULT_SIZE) lut else Lut3D.bake { lut.sample(it) }
    }

    private val WHITESPACE = Regex("\\s+")

    private fun readTriple(t: List<String>, offset: Int, out: FloatArray) {
        for (k in 0..2) {
            val v = t.getOrNull(offset + k)?.toFloatOrNull()
            if (v == null || v.isNaN() || v.isInfinite()) throw FormatException("Bad number in: ${t.joinToString(" ").take(60)}")
            out[k] = v
        }
    }

    fun write(lut: Lut3D, title: String, out: Appendable) {
        out.append("TITLE \"").append(title.replace('"', '\'')).append("\"\n")
        out.append("LUT_3D_SIZE ").append(lut.size.toString()).append('\n')
        for (i in 0 until lut.data.size / 3) {
            for (k in 0..2) {
                out.append(String.format(java.util.Locale.ROOT, "%.6f", lut.data[i * 3 + k]))
                out.append(if (k == 2) '\n' else ' ')
            }
        }
    }
}
