package com.bettercam.imaging

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Lens blur behind a segmented subject. */
object PortraitBlur {
    private const val WORK_SIZE = 1280
    private const val TAPS = 88

    /**
     * [mask] is 1 on the subject and 0 on the background, at any resolution.
     * The blur gathers in linear light with bright points weighted up, which is what makes discs of light.
     */
    fun apply(src: Raster, mask: Plane, recipe: PortraitRecipe): Raster = apply(src, Matting.cut(src, mask), recipe)

    fun apply(src: Raster, cut: Cutout, recipe: PortraitRecipe): Raster {
        val w = src.width
        val h = src.height
        val scale = maxOf(1f, maxOf(w, h) / WORK_SIZE.toFloat())
        val sw = (w / scale).toInt().coerceAtLeast(2)
        val sh = (h / scale).toInt().coerceAtLeast(2)
        val radius = maxOf(sw, sh) * 0.034f * (1.8f / recipe.aperture.coerceIn(1.4f, 16f))
        if (radius < 0.6f) return src
        val small = if (scale > 1f) areaResize(src, sw, sh) else src
        val blurred = gather(small, cut.plane(small), radius)
        val out = Raster(w, h)
        Parallel.rows(h) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                val i = y * w + x
                val u = (x + 0.5f) / w
                val v = (y + 0.5f) / h
                val s = src.pixels[i]
                val a = cut.alpha(u, v, s)
                if (a >= 0.999f) {
                    out.pixels[i] = s
                    continue
                }
                val b = GeometryOps.bilinear(blurred, u * sw - 0.5f, v * sh - 0.5f)
                if (a <= 0.001f) {
                    out.pixels[i] = b
                    continue
                }
                // A half-transparent pixel still carries the old, sharp background. Swapping that share for the
                // blurred one, instead of mixing the pixel as it is, is what avoids a halo around hair.
                val swap = cut.trust.sample(u, v) * smoothstep(0f, 0.3f, a)
                var argb = 0
                for (c in 0..2) {
                    val shift = 16 - 8 * c
                    val sharp = (s ushr shift and 0xFF).toFloat()
                    val soft = (b ushr shift and 0xFF).toFloat()
                    val plain = soft + (sharp - soft) * a
                    val clean = sharp + (1f - a) * (soft - cut.back[c].sample(u, v) * 255f)
                    argb = argb shl 8 or (plain + (clean - plain) * swap + 0.5f).toInt().coerceIn(0, 255)
                }
                out.pixels[i] = (0xFF shl 24) or argb
            }
        }
        return out
    }

    private fun gather(src: Raster, matte: Plane, radius: Float): Raster {
        val w = src.width
        val h = src.height
        val out = Raster(w, h)
        // Golden-angle spiral: even disc coverage without a visible grid.
        val golden = PI * (3 - sqrt(5.0))
        val dx = IntArray(TAPS) { (cos(it * golden) * sqrt((it + 0.5) / TAPS) * radius).let { v -> Math.round(v).toInt() } }
        val dy = IntArray(TAPS) { (sin(it * golden) * sqrt((it + 0.5) / TAPS) * radius).let { v -> Math.round(v).toInt() } }
        val linear = ColorMath.linearOf
        Parallel.rows(h, minRows = 8) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                var r = 0f
                var g = 0f
                var b = 0f
                var total = 0f
                for (k in 0 until TAPS) {
                    val xx = (x + dx[k]).coerceIn(0, w - 1)
                    val yy = (y + dy[k]).coerceIn(0, h - 1)
                    val j = yy * w + xx
                    val p = src.pixels[j]
                    val lr = linear[p ushr 16 and 0xFF]
                    val lg = linear[p ushr 8 and 0xFF]
                    val lb = linear[p and 0xFF]
                    val peak = maxOf(lr, lg, lb)
                    // Subject pixels must not smear into the background.
                    val open = 1f - matte.data[j]
                    val weight = (open * open + 0.0002f) * (1f + 5f * peak * peak * peak)
                    r += lr * weight
                    g += lg * weight
                    b += lb * weight
                    total += weight
                }
                out.pixels[y * w + x] = pack(
                    toByte(ColorMath.encodeFast(r / total)),
                    toByte(ColorMath.encodeFast(g / total)),
                    toByte(ColorMath.encodeFast(b / total)),
                )
            }
        }
        return out
    }

    internal fun areaResize(src: Raster, w: Int, h: Int): Raster {
        val out = Raster(w, h)
        Parallel.rows(h, minRows = 8) { from, to ->
            for (y in from until to) {
                val y0 = (y.toLong() * src.height / h).toInt()
                val y1 = ((y + 1L) * src.height / h).toInt().coerceAtLeast(y0 + 1)
                for (x in 0 until w) {
                    val x0 = (x.toLong() * src.width / w).toInt()
                    val x1 = ((x + 1L) * src.width / w).toInt().coerceAtLeast(x0 + 1)
                    var r = 0
                    var g = 0
                    var b = 0
                    for (yy in y0 until y1) for (xx in x0 until x1) {
                        val p = src.pixels[yy * src.width + xx]
                        r += p ushr 16 and 0xFF
                        g += p ushr 8 and 0xFF
                        b += p and 0xFF
                    }
                    val n = (y1 - y0) * (x1 - x0)
                    out.pixels[y * w + x] = pack((r + n / 2) / n, (g + n / 2) / n, (b + n / 2) / n)
                }
            }
        }
        return out
    }
}
