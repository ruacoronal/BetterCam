package com.bettercam.imaging

/** An ARGB_8888 image held on the heap. Row-major, no padding. */
class Raster(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height)) {
    init {
        require(width > 0 && height > 0) { "Empty raster ${width}x$height" }
        require(pixels.size >= width * height) { "Pixel buffer too small" }
    }

    fun copy() = Raster(width, height, pixels.copyOf(width * height))

    operator fun get(x: Int, y: Int) = pixels[y * width + x]
    operator fun set(x: Int, y: Int, argb: Int) { pixels[y * width + x] = argb }
}

/** A single-channel float image, used for luminance, masks and guided-filter coefficients. */
class Plane(val width: Int, val height: Int, val data: FloatArray = FloatArray(width * height)) {
    operator fun get(x: Int, y: Int) = data[y * width + x]
    operator fun set(x: Int, y: Int, v: Float) { data[y * width + x] = v }

    /** Bilinear lookup at normalised coordinates (0..1), clamped at the borders. */
    fun sample(u: Float, v: Float): Float {
        val fx = (u * width - 0.5f).coerceIn(0f, (width - 1).toFloat())
        val fy = (v * height - 0.5f).coerceIn(0f, (height - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = if (x0 + 1 < width) x0 + 1 else x0
        val y1 = if (y0 + 1 < height) y0 + 1 else y0
        val tx = fx - x0
        val ty = fy - y0
        val r0 = y0 * width
        val r1 = y1 * width
        val top = data[r0 + x0] + (data[r0 + x1] - data[r0 + x0]) * tx
        val bottom = data[r1 + x0] + (data[r1 + x1] - data[r1 + x0]) * tx
        return top + (bottom - top) * ty
    }
}

internal fun pack(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

internal fun toByte(v: Float): Int {
    val i = (v * 255f + 0.5f).toInt()
    return if (i < 0) 0 else if (i > 255) 255 else i
}

internal fun smoothstep(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Rec.709 weights applied to encoded values: cheap, and close enough to perceived lightness. */
internal fun luma(argb: Int): Float =
    ((argb ushr 16 and 0xFF) * 0.2126f + (argb ushr 8 and 0xFF) * 0.7152f + (argb and 0xFF) * 0.0722f) / 255f
