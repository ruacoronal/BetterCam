package com.bettercam.imaging

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

object GeometryOps {
    /** Turn, flip, then straighten/perspective, then crop. */
    fun apply(src: Raster, g: Geometry): Raster {
        var r = src
        if (g.turns % 4 != 0 || g.flip) r = turn(r, ((g.turns % 4) + 4) % 4, g.flip)
        if (g.isWarp) return warp(r, g)
        if (g.left == 0f && g.top == 0f && g.right == 1f && g.bottom == 1f) return r
        val box = cropBox(r.width, r.height, g)
        return crop(r, box[0], box[1], box[2], box[3])
    }

    /** Pixel box x, y, width, height for the normalised crop. */
    fun cropBox(w: Int, h: Int, g: Geometry): IntArray {
        val x0 = (g.left.coerceIn(0f, 1f) * w + 0.5f).toInt().coerceIn(0, w - 1)
        val y0 = (g.top.coerceIn(0f, 1f) * h + 0.5f).toInt().coerceIn(0, h - 1)
        val x1 = (g.right.coerceIn(0f, 1f) * w + 0.5f).toInt().coerceIn(x0 + 1, w)
        val y1 = (g.bottom.coerceIn(0f, 1f) * h + 0.5f).toInt().coerceIn(y0 + 1, h)
        return intArrayOf(x0, y0, x1 - x0, y1 - y0)
    }

    fun crop(src: Raster, x: Int, y: Int, w: Int, h: Int): Raster {
        val out = Raster(w, h)
        for (row in 0 until h) System.arraycopy(src.pixels, (y + row) * src.width + x, out.pixels, row * w, w)
        return out
    }

    /** Lossless clockwise quarter turns; [flip] mirrors the turned image left to right. */
    fun turn(src: Raster, turns: Int, flip: Boolean): Raster {
        val w = src.width
        val h = src.height
        val out = if (turns % 2 == 0) Raster(w, h) else Raster(h, w)
        Parallel.rows(out.height) { from, to ->
            for (y in from until to) for (x in 0 until out.width) {
                val tx = if (flip) out.width - 1 - x else x
                val s = when (turns) {
                    0 -> y * w + tx
                    1 -> (h - 1 - tx) * w + y
                    2 -> (h - 1 - y) * w + (w - 1 - tx)
                    else -> tx * w + (w - 1 - y)
                }
                out.pixels[y * out.width + x] = src.pixels[s]
            }
        }
        return out
    }

    /** Zoom that hides the corners exposed by rotating a [w] x [h] frame. */
    fun straightenZoom(w: Float, h: Float, degrees: Float): Float {
        val a = Math.toRadians(abs(degrees).toDouble())
        val s = sin(a).toFloat()
        val c = cos(a).toFloat()
        return maxOf(c + s * h / w, c + s * w / h)
    }

    private fun warp(src: Raster, g: Geometry): Raster {
        val w = src.width.toFloat()
        val h = src.height.toFloat()
        val box = cropBox(src.width, src.height, g)
        val out = Raster(box[2], box[3])
        val a = Math.toRadians(-g.straighten.toDouble())
        val s = sin(a).toFloat()
        val c = cos(a).toFloat()
        val px = g.perspectiveX.coerceIn(-1f, 1f) * 0.25f
        val py = g.perspectiveY.coerceIn(-1f, 1f) * 0.25f
        // The nearest corner sits at depth 1 - |px| - |py|; zooming by its inverse keeps the frame filled.
        // The last factor stays one pixel clear of the border, where interpolation would touch it.
        val zoom = straightenZoom(w, h, g.straighten) / (1f - abs(px) - abs(py)) * (1f + 3f / minOf(w, h))
        Parallel.rows(out.height) { from, to ->
            for (y in from until to) for (x in 0 until out.width) {
                val nx = (x + box[0] + 0.5f) / w * 2f - 1f
                val ny = (y + box[1] + 0.5f) / h * 2f - 1f
                val depth = 1f + px * nx + py * ny
                val dx = nx / depth * w * 0.5f / zoom
                val dy = ny / depth * h * 0.5f / zoom
                val sx = dx * c - dy * s + w * 0.5f - 0.5f
                val sy = dx * s + dy * c + h * 0.5f - 0.5f
                out.pixels[y * out.width + x] = bilinear(src, sx, sy)
            }
        }
        return out
    }

    internal fun bilinear(src: Raster, fx: Float, fy: Float): Int {
        val x = fx.coerceIn(0f, (src.width - 1).toFloat())
        val y = fy.coerceIn(0f, (src.height - 1).toFloat())
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = if (x0 + 1 < src.width) x0 + 1 else x0
        val y1 = if (y0 + 1 < src.height) y0 + 1 else y0
        val tx = ((x - x0) * 256f).toInt()
        val ty = ((y - y0) * 256f).toInt()
        val a = src.pixels[y0 * src.width + x0]
        val b = src.pixels[y0 * src.width + x1]
        val c = src.pixels[y1 * src.width + x0]
        val d = src.pixels[y1 * src.width + x1]
        val wa = (256 - tx) * (256 - ty)
        val wb = tx * (256 - ty)
        val wc = (256 - tx) * ty
        val wd = tx * ty
        val r = ((a ushr 16 and 0xFF) * wa + (b ushr 16 and 0xFF) * wb + (c ushr 16 and 0xFF) * wc + (d ushr 16 and 0xFF) * wd + 32768) ushr 16
        val gr = ((a ushr 8 and 0xFF) * wa + (b ushr 8 and 0xFF) * wb + (c ushr 8 and 0xFF) * wc + (d ushr 8 and 0xFF) * wd + 32768) ushr 16
        val bl = ((a and 0xFF) * wa + (b and 0xFF) * wb + (c and 0xFF) * wc + (d and 0xFF) * wd + 32768) ushr 16
        return pack(r, gr, bl)
    }

    /** Bilinear resize; for reductions over 2x, callers should decode at a smaller size instead. */
    fun resize(src: Raster, w: Int, h: Int): Raster {
        if (w == src.width && h == src.height) return src
        val out = Raster(w, h)
        val kx = src.width / w.toFloat()
        val ky = src.height / h.toFloat()
        Parallel.rows(h) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                out.pixels[y * w + x] = bilinear(src, (x + 0.5f) * kx - 0.5f, (y + 0.5f) * ky - 0.5f)
            }
        }
        return out
    }
}
