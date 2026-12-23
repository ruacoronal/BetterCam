package com.bettercam.imaging

import kotlin.math.exp
import kotlin.math.pow

/** Highlights, shadows, brilliance and clarity: tone moves steered by an edge-aware base layer. */
object LocalTone {
    fun apply(raster: Raster, d: DetailRecipe) {
        if (!d.hasLocalTone) return
        val small = raster.lumaPlane(480)
        val radius = maxOf(small.width, small.height) / 24 + 1
        val base = GuidedFilter.solve(small, small, radius, 0.012f)
        val shadows = d.shadows + d.brilliance * 0.55f
        val highlights = d.highlights - d.brilliance * 0.40f
        val clarity = d.clarity + d.brilliance * 0.25f
        // Stops are applied to encoded values, hence the 1/2.2.
        val gainOf = FloatArray(1025) {
            val b = it / 1024f
            val ev = shadows * 1.7f * (1f - smoothstep(0f, 0.55f, b)) + highlights * 1.5f * smoothstep(0.42f, 1f, b)
            2f.pow(ev / 2.2f)
        }
        val w = raster.width
        val h = raster.height
        val px = raster.pixels
        Parallel.rows(h) { from, to ->
            for (y in from until to) {
                val v = (y + 0.5f) / h
                for (x in 0 until w) {
                    val i = y * w + x
                    val p = px[i]
                    val l = luma(p)
                    val b = base.at((x + 0.5f) / w, v, l).coerceIn(0f, 1f)
                    var gain = gainOf[(b * 1024f).toInt()]
                    if (clarity != 0f && l > 0.004f) {
                        val room = 4f * l * (1f - l)
                        gain *= ((l + clarity * 1.1f * (l - b) * room) / l).coerceIn(0.4f, 2.2f)
                    }
                    px[i] = scale(p, gain)
                }
            }
        }
    }

    /** Multiplies a pixel, bending its brightest channel under 1 so lifted areas keep their hue. */
    internal fun scale(p: Int, gain: Float): Int {
        val r = (p ushr 16 and 0xFF) / 255f
        val g = (p ushr 8 and 0xFF) / 255f
        val b = (p and 0xFF) / 255f
        var k = gain
        if (gain > 1f) {
            val peak = maxOf(r, g, b) * gain
            if (peak > 0.8f) {
                val rolled = 0.8f + 0.2f * (1f - exp(-(peak - 0.8f) / 0.2f))
                val t = ((gain - 1f) * 4f).coerceAtMost(1f)
                k = gain * lerp(minOf(1f, 1f / peak), rolled / peak, t)
            }
        }
        return pack(toByte(r * k), toByte(g * k), toByte(b * k))
    }
}

/** Noise reduction and sharpening. */
object Detail {
    /** Edge-preserving: smooths colour noise harder than luminance noise. */
    fun denoise(src: Raster, amount: Float): Raster {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val out = Raster(w, h)
        val px = src.pixels
        val sigma = 4f + amount * 22f
        val lumaW = FloatArray(256) { exp(-(it * it) / (2f * sigma * sigma)) }
        val chromaSigma = sigma * 2.6f
        val chromaW = FloatArray(256) { exp(-(it * it) / (2f * chromaSigma * chromaSigma)) }
        val space = floatArrayOf(1f, 0.80f, 0.41f)
        Parallel.rows(h) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                val p = px[y * w + x]
                val pr = p ushr 16 and 0xFF
                val pg = p ushr 8 and 0xFF
                val pb = p and 0xFF
                val py = (pr * 54 + pg * 183 + pb * 19) shr 8
                var yS = 0f
                var yW = 0f
                var rS = 0f
                var bS = 0f
                var cW = 0f
                for (dy in -2..2) {
                    val yy = (y + dy).coerceIn(0, h - 1) * w
                    val wy = space[if (dy < 0) -dy else dy]
                    for (dx in -2..2) {
                        val xx = x + dx
                        val q = px[yy + if (xx < 0) 0 else if (xx >= w) w - 1 else xx]
                        val qr = q ushr 16 and 0xFF
                        val qb = q and 0xFF
                        val qy = (qr * 54 + (q ushr 8 and 0xFF) * 183 + qb * 19) shr 8
                        val diff = if (qy > py) qy - py else py - qy
                        val s = wy * space[if (dx < 0) -dx else dx]
                        val a = s * lumaW[diff]
                        yS += a * qy
                        yW += a
                        val c = s * chromaW[diff]
                        rS += c * (qr - qy)
                        bS += c * (qb - qy)
                        cW += c
                    }
                }
                val ny = py + (yS / yW - py) * (0.35f + 0.65f * amount)
                val nr = ny + rS / cW
                val nb = ny + bS / cW
                val ng = (ny * 256f - nr * 54f - nb * 19f) / 183f
                out.pixels[y * w + x] = pack(clamp(nr), clamp(ng), clamp(nb))
            }
        }
        return out
    }

    /** Removes blotches of false colour. Brightness, and with it all texture, stays exactly as it is. */
    fun cleanColour(src: Raster, amount: Float): Raster {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val out = Raster(w, h)
        val px = src.pixels
        val lumaW = FloatArray(256) { exp(-(it * it) / (2f * 20f * 20f)) }
        val colourW = FloatArray(512) { exp(-(it * it) / (2f * 34f * 34f)) }
        Parallel.rows(h) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                val p = px[y * w + x]
                val py = y8(p)
                val pr = (p ushr 16 and 0xFF) - py
                val pb = (p and 0xFF) - py
                var rS = 0f
                var bS = 0f
                var sum = 0f
                for (dy in -4..4 step 2) {
                    val row = (y + dy).coerceIn(0, h - 1) * w
                    for (dx in -4..4 step 2) {
                        val q = px[row + (x + dx).coerceIn(0, w - 1)]
                        val qy = y8(q)
                        val qr = (q ushr 16 and 0xFF) - qy
                        val qb = (q and 0xFF) - qy
                        val k = lumaW[kotlin.math.abs(qy - py)] * colourW[kotlin.math.abs(qr - pr)] * colourW[kotlin.math.abs(qb - pb)]
                        rS += k * qr
                        bS += k * qb
                        sum += k
                    }
                }
                val r = pr + (rS / sum - pr) * amount
                val b = pb + (bS / sum - pb) * amount
                out.pixels[y * w + x] = pack(clamp(py + r), clamp(py - (r * 54f + b * 19f) / 183f), clamp(py + b))
            }
        }
        return out
    }

    /** Unsharp mask on luminance with coring, so flat areas and noise stay untouched. */
    fun sharpen(src: Raster, amount: Float, radiusScale: Float = 1f): Raster {
        if (amount <= 0f) return src
        val w = src.width
        val h = src.height
        val out = Raster(w, h)
        val px = src.pixels
        val step = maxOf(1, (radiusScale + 0.5f).toInt())
        val strength = amount * 1.8f
        val core = 2.5f
        Parallel.rows(h) { from, to ->
            for (y in from until to) {
                val up = maxOf(y - step, 0) * w
                val down = minOf(y + step, h - 1) * w
                val row = y * w
                for (x in 0 until w) {
                    val l = maxOf(x - step, 0)
                    val r = minOf(x + step, w - 1)
                    val p = px[row + x]
                    val c = y8(p)
                    val blur = (4 * c + 2 * (y8(px[row + l]) + y8(px[row + r]) + y8(px[up + x]) + y8(px[down + x])) +
                        y8(px[up + l]) + y8(px[up + r]) + y8(px[down + l]) + y8(px[down + r])) / 16f
                    var d = c - blur
                    d = if (d > core) d - core else if (d < -core) d + core else 0f
                    // Soft limit keeps halos from forming around hard edges.
                    val add = strength * d / (1f + kotlin.math.abs(d) * 0.045f)
                    out.pixels[row + x] = pack(
                        clamp((p ushr 16 and 0xFF) + add), clamp((p ushr 8 and 0xFF) + add), clamp((p and 0xFF) + add),
                    )
                }
            }
        }
        return out
    }

    private fun y8(p: Int) = ((p ushr 16 and 0xFF) * 54 + (p ushr 8 and 0xFF) * 183 + (p and 0xFF) * 19) shr 8
    private fun clamp(v: Float): Int = if (v <= 0f) 0 else if (v >= 255f) 255 else (v + 0.5f).toInt()
}

/** Vignette, film grain, bloom and halation. The live preview shader mirrors these formulas. */
object Finish {
    fun apply(raster: Raster, d: DetailRecipe) {
        if (!d.hasFinish) return
        val w = raster.width
        val h = raster.height
        val px = raster.pixels
        val glow = if (d.hasGlow) glowMap(raster) else null
        val cell = grainCell(w, h, d.grainSize)
        val aspect = w.toFloat() / h
        Parallel.rows(h) { from, to ->
            for (y in from until to) {
                val v = (y + 0.5f) / h
                for (x in 0 until w) {
                    val i = y * w + x
                    val p = px[i]
                    val u = (x + 0.5f) / w
                    var r = (p ushr 16 and 0xFF) / 255f
                    var g = (p ushr 8 and 0xFF) / 255f
                    var b = (p and 0xFF) / 255f
                    if (glow != null) {
                        val s = glow.sample(u, v)
                        // Halation is light bouncing off the film base: mostly red, a little orange.
                        r = screen(r, s * (d.bloom * 0.55f + d.halation * 0.75f))
                        g = screen(g, s * (d.bloom * 0.55f + d.halation * 0.20f))
                        b = screen(b, s * (d.bloom * 0.55f + d.halation * 0.04f))
                    }
                    if (d.leak > 0f) {
                        val s = leak(u, v) * d.leak
                        r = screen(r, s)
                        g = screen(g, s * 0.42f)
                        b = screen(b, s * 0.13f)
                    }
                    if (d.vignette != 0f) {
                        val k = vignette(u, v, aspect, d.vignette)
                        r *= k
                        g *= k
                        b *= k
                    }
                    if (d.grain > 0f) {
                        val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                        val n = grain(x / cell, y / cell) * d.grain * 0.17f * (0.35f + 2.6f * l * (1f - l))
                        r += n
                        g += n
                        b += n
                    }
                    px[i] = pack(toByte(r), toByte(g), toByte(b))
                }
            }
        }
    }

    /** A wavering streak, widest a third of the way down. Expects upright coordinates. */
    fun leak(u: Float, v: Float): Float {
        val edge = u + 0.07f * kotlin.math.sin(v * 5f + 0.6f) + 0.03f * kotlin.math.sin(v * 13f) - 0.12f * kotlin.math.abs(v - 0.35f)
        val s = smoothstep(0.70f, 1.04f, edge)
        return s * s * 0.95f
    }

    fun vignette(u: Float, v: Float, aspect: Float, amount: Float): Float {
        // Half-way between a circle and the frame's ellipse.
        val sx = if (aspect > 1f) 1f else lerp(1f, aspect, 0.5f)
        val sy = if (aspect > 1f) lerp(1f, 1f / aspect, 0.5f) else 1f
        val dx = (u - 0.5f) * 2f * sx
        val dy = (v - 0.5f) * 2f * sy
        val r2 = (dx * dx + dy * dy) / (sx * sx + sy * sy)
        return 1f - amount * 0.85f * smoothstep(0.12f, 1.05f, r2)
    }

    /** Grain is sized relative to the frame, so a 12 MP file and a preview look alike. */
    fun grainCell(w: Int, h: Int, size: Float) = maxOf(1f, minOf(w, h) / 1080f * (0.8f + size * 2.2f))

    /** Smoothed triangular noise in about -1..1, deterministic per cell. */
    fun grain(x: Float, y: Float): Float {
        val x0 = x.toInt()
        val y0 = y.toInt()
        val tx = x - x0
        val ty = y - y0
        val top = lerp(noise(x0, y0), noise(x0 + 1, y0), tx)
        val bottom = lerp(noise(x0, y0 + 1), noise(x0 + 1, y0 + 1), tx)
        return lerp(top, bottom, ty)
    }

    private fun noise(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return ((n and 0xFFFF) + (n ushr 16)) / 65535f - 1f
    }

    private fun screen(a: Float, b: Float) = 1f - (1f - a) * (1f - b.coerceIn(0f, 1f))

    private fun glowMap(raster: Raster): Plane {
        val small = raster.lumaPlane(256)
        for (i in small.data.indices) small.data[i] = smoothstep(0.72f, 1f, small.data[i])
        val r = maxOf(small.width, small.height) / 48 + 1
        return GuidedFilter.boxBlur(GuidedFilter.boxBlur(GuidedFilter.boxBlur(small, r), r), r)
    }
}
