package com.bettercam.imaging

/** `alpha = a · colour + b`, solved small and evaluated on full-size pixels, so single hairs survive the enlargement. */
class ColourMap internal constructor(private val r: Plane, private val g: Plane, private val b: Plane, private val o: Plane) {
    fun at(u: Float, v: Float, argb: Int): Float =
        (r.sample(u, v) * (argb ushr 16 and 0xFF) + g.sample(u, v) * (argb ushr 8 and 0xFF) + b.sample(u, v) * (argb and 0xFF)) / 255f + o.sample(u, v)
}

/** A subject cut out of its background. */
class Cutout internal constructor(
    private val map: ColourMap,
    /** How likely a place belongs to the subject before colours are compared. */
    private val prior: Plane,
    /** The colour the background has around each edge pixel, and how far it can be trusted. */
    internal val back: Array<Plane>, internal val trust: Plane,
) {
    /** Opacity of the subject for the pixel [argb] at the normalised place ([u], [v]). */
    fun alpha(u: Float, v: Float, argb: Int): Float {
        val p = prior.sample(u, v)
        if (p <= 0.015f) return 0f
        if (p >= 0.985f) return 1f
        val a = smoothstep(0.06f, 0.94f, map.at(u, v, argb).coerceIn(0f, 1f))
        // Deep inside and far outside, the segmentation knows better than the colours do.
        val inside = smoothstep(0.86f, 0.985f, p)
        val outside = 1f - smoothstep(0.015f, 0.12f, p)
        return (a + (1f - a) * inside) * (1f - outside)
    }

    /** The opacity as a plane the size of [src]. */
    fun plane(src: Raster): Plane {
        val out = Plane(src.width, src.height)
        Parallel.rows(src.height) { from, to ->
            for (y in from until to) for (x in 0 until src.width) out[x, y] = alpha((x + 0.5f) / src.width, (y + 0.5f) / src.height, src[x, y])
        }
        return out
    }
}

/**
 * Turns a coarse segmentation into a soft, exact outline.
 *
 * Neural masks are small and round off everything thin. So the mask only says where the outline roughly runs. In the band
 * around it, each pixel is compared with the subject's and the background's own colours nearby: the share it has of both is
 * its opacity. Where the two look alike, that says nothing, and the mask, snapped to edges in the photo, decides.
 */
object Matting {
    fun cut(src: Raster, mask: Plane, workSize: Int = 1024): Cutout {
        val k = maxOf(1f, maxOf(src.width, src.height) / workSize.toFloat())
        val w = (src.width / k).toInt().coerceAtLeast(8)
        val h = (src.height / k).toInt().coerceAtLeast(8)
        val small = if (k > 1f) PortraitBlur.areaResize(src, w, h) else src
        val n = w * h
        val rgb = Array(3) { c -> Plane(w, h, FloatArray(n) { (small.pixels[it] ushr (16 - 8 * c) and 0xFF) / 255f }) }
        val coarse = Plane(w, h)
        for (y in 0 until h) for (x in 0 until w) coarse[x, y] = mask.sample((x + 0.5f) / w, (y + 0.5f) / h)

        val long = maxOf(w, h)
        val band = maxOf(2, long / 64)
        val guide = Guide(rgb, maxOf(2, long / 80), 0.0015f)
        val snapped = guide.solve(coarse).let { m -> Plane(w, h, FloatArray(n) { m.at((it % w + 0.5f) / w, (it / w + 0.5f) / h, small.pixels[it]).coerceIn(0f, 1f) }) }
        val prior = blur(blur(coarse, band), maxOf(1, band / 2))

        // Colours of the certain parts, averaged around every pixel.
        val sureIn = Plane(w, h, FloatArray(n) { smoothstep(0.90f, 0.97f, prior.data[it]) })
        val sureOut = Plane(w, h, FloatArray(n) { 1f - smoothstep(0.03f, 0.10f, prior.data[it]) })
        val reach = band * 2 + 1
        val front = Around(rgb, sureIn, reach)
        val back = Around(rgb, sureOut, reach)

        val alpha = Plane(w, h)
        val trust = Plane(w, h)
        for (i in 0 until n) {
            val f = front.weight.data[i]
            val b = back.weight.data[i]
            val guess = snapped.data[i]
            if (f < 1e-4f || b < 1e-4f) { alpha.data[i] = guess; continue }
            var apart = 0f
            var along = 0f
            for (c in 0..2) {
                val d = front.mean[c].data[i] - back.mean[c].data[i]
                apart += d * d
                along += (rgb[c].data[i] - back.mean[c].data[i]) * d
            }
            // Busy or similar surroundings make the comparison meaningless.
            val clear = apart / (apart + 0.7f * (front.spread.data[i] + back.spread.data[i]) + 0.004f)
            val sure = smoothstep(0.35f, 0.85f, clear) * minOf(1f, minOf(f, b) * 30f)
            val share = if (apart > 1e-6f) (along / apart).coerceIn(0f, 1f) else guess
            alpha.data[i] = lerp(guess, share, sure)
            trust.data[i] = sure
        }
        for (i in 0 until n) if (sureIn.data[i] >= 1f) alpha.data[i] = 1f else if (sureOut.data[i] >= 1f) alpha.data[i] = 0f
        return Cutout(Guide(rgb, 2, 0.0002f).solve(alpha), prior, back.mean, blur(trust, 1))
    }

    private fun blur(p: Plane, r: Int) = GuidedFilter.boxBlur(p, r)

    /** Mean colour and spread of the pixels picked by [pick], within [r]. */
    private class Around(rgb: Array<Plane>, pick: Plane, r: Int) {
        val weight: Plane
        val mean: Array<Plane>
        val spread: Plane

        init {
            val n = pick.data.size
            val w = pick.width
            val h = pick.height
            val sums = blurAll(5, r) { k ->
                when (k) {
                    0 -> pick
                    4 -> Plane(w, h, FloatArray(n) { i -> pick.data[i] * rgb.sumOf { (it.data[i] * it.data[i]).toDouble() }.toFloat() })
                    else -> Plane(w, h, FloatArray(n) { pick.data[it] * rgb[k - 1].data[it] })
                }
            }
            weight = sums[0]
            for (k in 1..4) for (i in 0 until n) sums[k].data[i] /= maxOf(weight.data[i], 1e-6f)
            mean = arrayOf(sums[1], sums[2], sums[3])
            spread = Plane(w, h, FloatArray(n) { i -> maxOf(0f, sums[4].data[i] - mean.sumOf { (it.data[i] * it.data[i]).toDouble() }.toFloat()) })
        }
    }

    /** Guided filter with a colour guide: it also sees edges between equally bright colours. */
    private class Guide(private val rgb: Array<Plane>, private val r: Int, eps: Float) {
        private val w = rgb[0].width
        private val h = rgb[0].height
        private val n = w * h
        private val mean = blurAll(3, r) { rgb[it] }
        private val inverse = Array(6) { FloatArray(n) }

        init {
            val pairs = arrayOf(0 to 0, 0 to 1, 0 to 2, 1 to 1, 1 to 2, 2 to 2)
            val s = blurAll(6, r) { k -> val (a, b) = pairs[k]; Plane(w, h, FloatArray(n) { rgb[a].data[it] * rgb[b].data[it] }) }
            for (i in 0 until n) {
                fun v(k: Int): Float { val (a, b) = pairs[k]; return s[k].data[i] - mean[a].data[i] * mean[b].data[i] + if (a == b) eps else 0f }
                val rr = v(0); val rg = v(1); val rb = v(2); val gg = v(3); val gb = v(4); val bb = v(5)
                val c0 = gg * bb - gb * gb
                val c1 = gb * rb - rg * bb
                val c2 = rg * gb - gg * rb
                val d = 1f / (rr * c0 + rg * c1 + rb * c2).coerceAtLeast(1e-14f)
                inverse[0][i] = c0 * d
                inverse[1][i] = c1 * d
                inverse[2][i] = c2 * d
                inverse[3][i] = (rr * bb - rb * rb) * d
                inverse[4][i] = (rb * rg - rr * gb) * d
                inverse[5][i] = (rr * gg - rg * rg) * d
            }
        }

        fun solve(p: Plane): ColourMap {
            val s = blurAll(4, r) { k -> if (k == 3) p else Plane(w, h, FloatArray(n) { rgb[k].data[it] * p.data[it] }) }
            val a = Array(3) { Plane(w, h) }
            val b = Plane(w, h)
            for (i in 0 until n) {
                val m = s[3].data[i]
                val x = s[0].data[i] - mean[0].data[i] * m
                val y = s[1].data[i] - mean[1].data[i] * m
                val z = s[2].data[i] - mean[2].data[i] * m
                val ar = inverse[0][i] * x + inverse[1][i] * y + inverse[2][i] * z
                val ag = inverse[1][i] * x + inverse[3][i] * y + inverse[4][i] * z
                val ab = inverse[2][i] * x + inverse[4][i] * y + inverse[5][i] * z
                a[0].data[i] = ar
                a[1].data[i] = ag
                a[2].data[i] = ab
                b.data[i] = m - ar * mean[0].data[i] - ag * mean[1].data[i] - ab * mean[2].data[i]
            }
            val out = blurAll(4, r) { if (it == 3) b else a[it] }
            return ColourMap(out[0], out[1], out[2], out[3])
        }
    }

    /** Blurs several planes side by side, one per core. */
    private fun blurAll(count: Int, r: Int, plane: (Int) -> Plane): Array<Plane> {
        val out = arrayOfNulls<Plane>(count)
        Parallel.rows(count, minRows = 1) { from, to -> for (k in from until to) out[k] = GuidedFilter.boxBlur(plane(k), r) }
        return Array(count) { out[it]!! }
    }
}
