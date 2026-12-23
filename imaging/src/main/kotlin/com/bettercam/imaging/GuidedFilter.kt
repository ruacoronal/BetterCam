package com.bettercam.imaging

/** Local linear model `out = a * guide + b`, solved at low resolution and evaluated at full resolution. */
class GuidedMap(private val a: Plane, private val b: Plane) {
    fun at(u: Float, v: Float, guide: Float) = a.sample(u, v) * guide + b.sample(u, v)
}

/** Fast guided filter (He & Sun): an edge-aware blur whose cost does not depend on the output size. */
object GuidedFilter {
    /** [guide] steers the edges, [input] is smoothed. Pass the same plane twice for a base layer. */
    fun solve(guide: Plane, input: Plane, radius: Int, epsilon: Float): GuidedMap {
        val n = guide.data.size
        val same = guide === input
        val meanI = boxBlur(guide, radius)
        val meanP = if (same) meanI else boxBlur(input, radius)
        val corrII = boxBlur(Plane(guide.width, guide.height, FloatArray(n) { guide.data[it] * guide.data[it] }), radius)
        val corrIP = if (same) corrII
        else boxBlur(Plane(guide.width, guide.height, FloatArray(n) { guide.data[it] * input.data[it] }), radius)
        val a = Plane(guide.width, guide.height)
        val b = Plane(guide.width, guide.height)
        for (i in 0 until n) {
            val variance = corrII.data[i] - meanI.data[i] * meanI.data[i]
            val covariance = corrIP.data[i] - meanI.data[i] * meanP.data[i]
            a.data[i] = covariance / (variance + epsilon)
            b.data[i] = meanP.data[i] - a.data[i] * meanI.data[i]
        }
        return GuidedMap(boxBlur(a, radius), boxBlur(b, radius))
    }

    /** Separable running-sum box blur with shrinking windows at the borders. */
    fun boxBlur(src: Plane, radius: Int): Plane {
        val w = src.width
        val h = src.height
        val tmp = FloatArray(w * h)
        val out = Plane(w, h)
        for (y in 0 until h) {
            val row = y * w
            var sum = 0.0
            for (x in 0 until minOf(radius, w)) sum += src.data[row + x]
            for (x in 0 until w) {
                if (x + radius < w) sum += src.data[row + x + radius]
                if (x - radius - 1 >= 0) sum -= src.data[row + x - radius - 1]
                val count = minOf(x + radius, w - 1) - maxOf(x - radius, 0) + 1
                tmp[row + x] = (sum / count).toFloat()
            }
        }
        val sums = DoubleArray(w)
        for (y in 0 until minOf(radius, h)) for (x in 0 until w) sums[x] += tmp[y * w + x].toDouble()
        for (y in 0 until h) {
            val add = y + radius
            val drop = y - radius - 1
            val count = minOf(add, h - 1) - maxOf(y - radius, 0) + 1
            for (x in 0 until w) {
                if (add < h) sums[x] += tmp[add * w + x].toDouble()
                if (drop >= 0) sums[x] -= tmp[drop * w + x].toDouble()
                out.data[y * w + x] = (sums[x] / count).toFloat()
            }
        }
        return out
    }
}

/** Area-averaged luminance, at most [longSide] pixels on its longer edge. */
fun Raster.lumaPlane(longSide: Int): Plane {
    val scale = maxOf(1f, maxOf(width, height) / longSide.toFloat())
    val w = (width / scale).toInt().coerceAtLeast(1)
    val h = (height / scale).toInt().coerceAtLeast(1)
    val out = Plane(w, h)
    Parallel.rows(h, minRows = 8) { from, to ->
        for (y in from until to) {
            val y0 = (y.toLong() * height / h).toInt()
            val y1 = ((y + 1L) * height / h).toInt().coerceAtLeast(y0 + 1)
            for (x in 0 until w) {
                val x0 = (x.toLong() * width / w).toInt()
                val x1 = ((x + 1L) * width / w).toInt().coerceAtLeast(x0 + 1)
                // Up to 4x4 taps are plenty for a map that gets blurred anyway.
                val sx = maxOf(1, (x1 - x0) / 4)
                val sy = maxOf(1, (y1 - y0) / 4)
                var sum = 0f
                var count = 0
                var yy = y0
                while (yy < y1) {
                    var xx = x0
                    while (xx < x1) {
                        sum += luma(pixels[yy * width + xx])
                        count++
                        xx += sx
                    }
                    yy += sy
                }
                out.data[y * w + x] = sum / count
            }
        }
    }
    return out
}
