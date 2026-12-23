package com.bettercam.imaging

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln

/**
 * Merges a handheld burst into one frame with less noise and more tonal depth.
 *
 * Frames are added one at a time, so memory stays flat however long the burst is:
 *  1. align: global shift on a luminance pyramid, refined per tile down to sub-pixel level;
 *  2. compare: where a frame disagrees with the reference beyond noise, something moved, so its weight drops;
 *  3. average: a running weighted mean with 8 extra fractional bits per channel.
 */
class BurstMerger(reference: Raster) {
    val width = reference.width
    val height = reference.height

    /** Frames that contributed, the reference included. */
    var merged = 1
        private set

    private val r = ShortArray(width * height)
    private val g = ShortArray(width * height)
    private val b = ShortArray(width * height)
    private val weight = ByteArray(width * height) { UNIT.toByte() }
    private val factor = ceil(maxOf(width, height) / 2048f).toInt().coerceAtLeast(1)
    private val refPyramid = pyramid(reference)
    private val gridW = (refPyramid[0].width / TILE).coerceAtLeast(2)
    private val gridH = (refPyramid[0].height / TILE).coerceAtLeast(2)

    init {
        val px = reference.pixels
        Parallel.rows(height) { from, to ->
            for (i in from * width until to * width) {
                val p = px[i]
                r[i] = ((p ushr 16 and 0xFF) shl 8).toShort()
                g[i] = ((p ushr 8 and 0xFF) shl 8).toShort()
                b[i] = ((p and 0xFF) shl 8).toShort()
            }
        }
    }

    /** Returns the share of the frame that could be used, 0..1. */
    fun add(frame: Raster): Float {
        require(frame.width == width && frame.height == height) { "Burst frames must match in size" }
        check(merged < MAX_FRAMES) { "At most $MAX_FRAMES frames" }
        val pyramid = pyramid(frame)
        val motion = align(pyramid)
        val trust = trustMap(pyramid, motion)
        val usable = trust.data.average().toFloat()
        if (usable < MIN_USABLE) return 0f
        accumulate(frame, motion, trust)
        merged++
        return usable
    }

    fun result() = MergedFrame(width, height, r, g, b, merged)

    internal class Motion(val dx: Plane, val dy: Plane)

    private fun pyramid(frame: Raster): List<Plane> {
        val levels = ArrayList<Plane>()
        levels += frame.lumaPlane(maxOf(width, height) / factor)
        while (minOf(levels.last().width, levels.last().height) > 48) levels += half(levels.last())
        return levels
    }

    private fun half(p: Plane): Plane {
        val out = Plane(p.width / 2, p.height / 2)
        for (y in 0 until out.height) for (x in 0 until out.width) {
            val i = y * 2 * p.width + x * 2
            out.data[y * out.width + x] = (p.data[i] + p.data[i + 1] + p.data[i + p.width] + p.data[i + p.width + 1]) * 0.25f
        }
        return out
    }

    internal fun align(frame: List<Plane>): Motion {
        // Whole-frame shift, coarse to fine.
        var gx = 0
        var gy = 0
        for (level in refPyramid.lastIndex downTo 0) {
            if (level != refPyramid.lastIndex) {
                gx *= 2
                gy *= 2
            }
            val ref = refPyramid[level]
            val search = if (level == refPyramid.lastIndex) 6 else 1
            var best = Float.MAX_VALUE
            var bx = gx
            var by = gy
            for (dy in gy - search..gy + search) for (dx in gx - search..gx + search) {
                val cost = difference(ref, frame[level], ref.width / 2, ref.height / 2, ref.width / 2 - 1, ref.height / 2 - 1, dx, dy, maxOf(1, ref.width / 96))
                if (cost < best) {
                    best = cost
                    bx = dx
                    by = dy
                }
            }
            gx = bx
            gy = by
        }

        val mx = Plane(gridW, gridH)
        val my = Plane(gridW, gridH)
        val start = minOf(2, refPyramid.lastIndex)
        Parallel.rows(gridH, minRows = 1) { from, to ->
            for (ty in from until to) for (tx in 0 until gridW) {
                var dx = gx shr start
                var dy = gy shr start
                for (level in start downTo 0) {
                    if (level != start) {
                        dx *= 2
                        dy *= 2
                    }
                    val ref = refPyramid[level]
                    val cx = ((tx + 0.5f) / gridW * ref.width).toInt()
                    val cy = ((ty + 0.5f) / gridH * ref.height).toInt()
                    val search = if (level == start) 3 else 2
                    val ox = dx
                    val oy = dy
                    var best = Float.MAX_VALUE
                    for (yy in oy - search..oy + search) for (xx in ox - search..ox + search) {
                        // The small distance cost keeps flat tiles from drifting on noise.
                        val cost = difference(ref, frame[level], cx, cy, HALF_WINDOW, HALF_WINDOW, xx, yy, 1) +
                            DRIFT_COST * (abs(xx - ox) + abs(yy - oy))
                        if (cost < best) {
                            best = cost
                            dx = xx
                            dy = yy
                        }
                    }
                    if (level == 0) {
                        mx[tx, ty] = dx + subPixel(
                            difference(ref, frame[0], cx, cy, HALF_WINDOW, HALF_WINDOW, dx - 1, dy, 1), best,
                            difference(ref, frame[0], cx, cy, HALF_WINDOW, HALF_WINDOW, dx + 1, dy, 1))
                        my[tx, ty] = dy + subPixel(
                            difference(ref, frame[0], cx, cy, HALF_WINDOW, HALF_WINDOW, dx, dy - 1, 1), best,
                            difference(ref, frame[0], cx, cy, HALF_WINDOW, HALF_WINDOW, dx, dy + 1, 1))
                    }
                }
            }
        }
        return Motion(median3(mx), median3(my))
    }

    /** Mean absolute difference of a window, comparing ref(x, y) with frame(x + dx, y + dy). */
    private fun difference(ref: Plane, frame: Plane, cx: Int, cy: Int, hw: Int, hh: Int, dx: Int, dy: Int, step: Int): Float {
        val x0 = maxOf(cx - hw, 0, -dx)
        val x1 = minOf(cx + hw, ref.width - 1, frame.width - 1 - dx)
        val y0 = maxOf(cy - hh, 0, -dy)
        val y1 = minOf(cy + hh, ref.height - 1, frame.height - 1 - dy)
        if (x1 - x0 < 4 || y1 - y0 < 4) return 1f
        var sum = 0f
        var n = 0
        var y = y0
        while (y <= y1) {
            val rr = y * ref.width
            val fr = (y + dy) * frame.width + dx
            var x = x0
            while (x <= x1) {
                val d = ref.data[rr + x] - frame.data[fr + x]
                sum += if (d < 0f) -d else d
                n++
                x += step
            }
            y += step
        }
        return sum / n
    }

    /** Minimum of the V shape that absolute differences form around the best match. */
    private fun subPixel(before: Float, at: Float, after: Float): Float {
        val span = maxOf(before, after) - at
        if (span <= 1e-5f) return 0f
        return ((before - after) / (2f * span)).coerceIn(-0.5f, 0.5f)
    }

    private fun median3(p: Plane): Plane {
        val out = Plane(p.width, p.height)
        val v = FloatArray(9)
        for (y in 0 until p.height) for (x in 0 until p.width) {
            var n = 0
            for (yy in y - 1..y + 1) for (xx in x - 1..x + 1) {
                v[n++] = p[xx.coerceIn(0, p.width - 1), yy.coerceIn(0, p.height - 1)]
            }
            v.sort()
            out[x, y] = v[4]
        }
        return out
    }

    /** 1 where the frame agrees with the reference, 0 where the scene changed. */
    private fun trustMap(frame: List<Plane>, motion: Motion): Plane {
        val level = minOf(2, refPyramid.lastIndex)
        val ref = refPyramid[level]
        val cur = frame[level]
        val scale = 1f / (1 shl level)
        val w = ref.width
        val h = ref.height
        val diff = Plane(w, h)
        val slack = Plane(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val v = (y + 0.5f) / h
            val fx = x + motion.dx.sample(u, v) * scale
            val fy = y + motion.dy.sample(u, v) * scale
            diff[x, y] = abs(ref[x, y] - cur.sample((fx + 0.5f) / w, (fy + 0.5f) / h))
            // Steep edges differ a little even when perfectly aligned.
            val gx = abs(ref[minOf(x + 1, w - 1), y] - ref[maxOf(x - 1, 0), y])
            val gy = abs(ref[x, minOf(y + 1, h - 1)] - ref[x, maxOf(y - 1, 0)])
            slack[x, y] = (gx + gy) * 0.12f
        }
        val sorted = diff.data.copyOf().also { it.sort() }
        // Capped: if most of the frame changed, the median measures the change, not the noise.
        val sigma = minOf(sorted[sorted.size / 2] * 1.48f, MAX_NOISE) + 0.0035f
        val smooth = GuidedFilter.boxBlur(diff, 1)
        val raw = Plane(w, h)
        for (i in raw.data.indices) {
            raw.data[i] = 1f - smoothstep(2.2f * sigma, 4.5f * sigma, smooth.data[i] - slack.data[i])
        }
        val out = Plane(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            var low = 1f
            for (yy in maxOf(y - 1, 0)..minOf(y + 1, h - 1)) for (xx in maxOf(x - 1, 0)..minOf(x + 1, w - 1)) {
                low = minOf(low, raw[xx, yy])
            }
            out[x, y] = low
        }
        return out
    }

    private fun accumulate(frame: Raster, motion: Motion, trust: Plane) {
        val px = frame.pixels
        val w = width
        Parallel.rows(height) { from, to ->
            for (y in from until to) {
                val v = (y + 0.5f) / height
                var x = 0
                while (x < w) {
                    // Motion and trust vary slowly; one lookup per run of 8 pixels is enough.
                    val end = minOf(x + 8, w)
                    val u = (x + end) * 0.5f / w
                    val wNew = (trust.sample(u, v) * UNIT + 0.5f).toInt()
                    if (wNew == 0) {
                        x = end
                        continue
                    }
                    val mx = motion.dx.sample(u, v) * factor
                    val fy = y + motion.dy.sample(u, v) * factor
                    val inside = fy >= 0f && fy <= height - 1
                    val y0 = fy.coerceIn(0f, (height - 1).toFloat()).toInt()
                    val y1 = minOf(y0 + 1, height - 1)
                    val ty = ((fy - y0) * 16f + 0.5f).toInt().coerceIn(0, 16)
                    while (x < end) {
                        val fx = x + mx
                        if (inside && fx >= 0f && fx <= w - 1) {
                            val x0 = fx.toInt()
                            val x1 = if (x0 + 1 < w) x0 + 1 else x0
                            val tx = ((fx - x0) * 16f + 0.5f).toInt()
                            val a = px[y0 * w + x0]
                            val c = px[y0 * w + x1]
                            val d = px[y1 * w + x0]
                            val e = px[y1 * w + x1]
                            val wa = (16 - tx) * (16 - ty)
                            val wc = tx * (16 - ty)
                            val wd = (16 - tx) * ty
                            val we = tx * ty
                            val i = y * w + x
                            val old = weight[i].toInt() and 0xFF
                            val sum = old + wNew
                            val nr = (a ushr 16 and 0xFF) * wa + (c ushr 16 and 0xFF) * wc + (d ushr 16 and 0xFF) * wd + (e ushr 16 and 0xFF) * we
                            val ng = (a ushr 8 and 0xFF) * wa + (c ushr 8 and 0xFF) * wc + (d ushr 8 and 0xFF) * wd + (e ushr 8 and 0xFF) * we
                            val nb = (a and 0xFF) * wa + (c and 0xFF) * wc + (d and 0xFF) * wd + (e and 0xFF) * we
                            // The trust map only sees luminance; this catches equally bright, differently coloured things.
                            val green = ng - (g[i].toInt() and 0xFFFF)
                            if (abs(nr - (r[i].toInt() and 0xFFFF) - green) > MAX_CHROMA_SHIFT ||
                                abs(nb - (b[i].toInt() and 0xFFFF) - green) > MAX_CHROMA_SHIFT
                            ) {
                                x++
                                continue
                            }
                            r[i] = blend(r[i], nr, wNew, sum)
                            g[i] = blend(g[i], ng, wNew, sum)
                            b[i] = blend(b[i], nb, wNew, sum)
                            weight[i] = sum.toByte()
                        }
                        x++
                    }
                }
            }
        }
    }

    private fun blend(old: Short, value: Int, w: Int, sum: Int): Short {
        val o = old.toInt() and 0xFFFF
        val d = (value - o) * w
        return (o + (if (d >= 0) d + sum / 2 else d - sum / 2) / sum).toShort()
    }

    companion object {
        const val MAX_FRAMES = 15
        private const val UNIT = 16
        private const val TILE = 64
        private const val HALF_WINDOW = 16
        private const val MIN_USABLE = 0.25f

        /** Colour change, in 8.8 steps, that no plausible noise explains. */
        private const val MAX_CHROMA_SHIFT = 96 * 256
        private const val MAX_NOISE = 0.03f
        private const val DRIFT_COST = 0.0008f

        /** Index of the sharpest frame: the one to use as reference. */
        fun sharpest(frames: List<Plane>): Int = frames.indices.maxByOrNull { sharpness(frames[it]) } ?: 0

        fun sharpness(p: Plane): Float {
            var sum = 0.0
            for (y in 1 until p.height - 1) for (x in 1 until p.width - 1) {
                val lap = 4 * p[x, y] - p[x - 1, y] - p[x + 1, y] - p[x, y - 1] - p[x, y + 1]
                sum += lap * lap
            }
            return (sum / (p.width * p.height)).toFloat()
        }
    }
}

/** A merged burst with 8.8 fixed-point channels, still in the camera's sRGB encoding. */
class MergedFrame(
    val width: Int,
    val height: Int,
    private val r: ShortArray,
    private val g: ShortArray,
    private val b: ShortArray,
    val frames: Int,
) {
    private fun lin(v: Short) = LINEAR[(v.toInt() and 0xFFFF) ushr 4]

    /** Lift that puts the scene's log-average at [target] linear light, between 1 and [maxGain]. */
    fun autoGain(target: Float, maxGain: Float): Float {
        var sum = 0.0
        var n = 0
        val step = maxOf(1, minOf(width, height) / 200)
        for (y in 0 until height step step) for (x in 0 until width step step) {
            val i = y * width + x
            sum += ln(0.2126f * lin(r[i]) + 0.7152f * lin(g[i]) + 0.0722f * lin(b[i]) + 0.0008f)
            n++
        }
        return (target / exp(sum / n).toFloat()).coerceIn(1f, maxGain)
    }

    /**
     * Brightens by [gain] while compressing only the areas that would clip. The compression follows an
     * edge-aware base layer, so texture inside bright areas keeps its contrast.
     */
    fun toneMap(gain: Float): Raster {
        val out = Raster(width, height)
        val w = width
        Parallel.rows(height) { from, to ->
            for (i in from * w until to * w) {
                out.pixels[i] = pack(
                    (r[i].toInt() and 0xFFFF) + 128 ushr 8, (g[i].toInt() and 0xFFFF) + 128 ushr 8, (b[i].toInt() and 0xFFFF) + 128 ushr 8)
            }
        }
        if (gain <= 1.01f) return out
        val small = out.lumaPlane(480)
        val base = GuidedFilter.solve(small, small, maxOf(small.width, small.height) / 24 + 1, 0.01f)
        val gains = FloatArray(1025) { localGain(ColorMath.toLinear(it / 1024f), gain) }
        Parallel.rows(height) { from, to ->
            for (y in from until to) {
                val v = (y + 0.5f) / height
                for (x in 0 until w) {
                    val i = y * w + x
                    val l = luma(out.pixels[i])
                    val k = gains[(base.at((x + 0.5f) / w, v, l).coerceIn(0f, 1f) * 1024f).toInt()]
                    var lr = lin(r[i]) * k
                    var lg = lin(g[i]) * k
                    var lb = lin(b[i]) * k
                    val peak = maxOf(lr, lg, lb)
                    if (peak > 0.8f) {
                        val s = (0.8f + 0.2f * (1f - exp(-(peak - 0.8f) / 0.2f))) / peak
                        lr *= s
                        lg *= s
                        lb *= s
                    }
                    out.pixels[i] = pack(
                        toByte(ColorMath.encodeFast(lr)), toByte(ColorMath.encodeFast(lg)), toByte(ColorMath.encodeFast(lb)))
                }
            }
        }
        return out
    }

    companion object {
        private val LINEAR = FloatArray(4096) { ColorMath.toLinear((it / 4080f).coerceAtMost(1f)) }
        private const val KNEE = 0.35f

        /** Full [gain] in the shadows, falling so that a base of 1 still maps to 1. */
        internal fun localGain(base: Float, gain: Float): Float {
            if (gain <= 1f) return 1f
            val x = base * gain
            if (x <= KNEE) return gain
            // Solve mu / ln(1 + mu) = slope so the log shoulder leaves the knee without a kink.
            val slope = (gain - KNEE) / (1f - KNEE)
            var lo = 1e-4f
            var hi = 1e4f
            repeat(40) {
                val mid = kotlin.math.sqrt(lo * hi)
                if (mid / ln(1f + mid) < slope) lo = mid else hi = mid
            }
            val t = (x - KNEE) / (gain - KNEE)
            val y = KNEE + (1f - KNEE) * ln(1f + hi * t) / ln(1f + hi)
            return y / base
        }
    }
}
