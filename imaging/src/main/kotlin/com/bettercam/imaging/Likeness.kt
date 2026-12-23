package com.bettercam.imaging

import kotlin.math.abs
import kotlin.math.sqrt

/** Tells whether two pictures show the same thing in the same colours. */
object Likeness {
    private const val SIDE = 48

    /** Share of agreement in structure, -1..1. A scene without structure cannot disagree and gives 1. */
    fun structure(a: Raster, b: Raster): Float {
        val p = tones(a)
        val q = tones(b)
        val mp = p.average().toFloat()
        val mq = q.average().toFloat()
        var pq = 0f
        var pp = 0f
        var qq = 0f
        for (i in p.indices) {
            val x = p[i] - mp
            val y = q[i] - mq
            pq += x * y
            pp += x * x
            qq += y * y
        }
        if (sqrt(qq / q.size) < 0.012f) return 1f
        return pq / sqrt(pp * qq).coerceAtLeast(1e-6f)
    }

    /** Largest difference between the mean colours, 0..1, brightness left out. */
    fun colour(a: Raster, b: Raster): Float {
        val p = mean(a)
        val q = mean(b)
        val lp = p.average().toFloat()
        val lq = q.average().toFloat()
        return (0..2).maxOf { abs((p[it] - lp) - (q[it] - lq)) }
    }

    private fun tones(r: Raster): FloatArray {
        val s = PortraitBlur.areaResize(r, SIDE, SIDE)
        return FloatArray(s.pixels.size) { luma(s.pixels[it]) }
    }

    private fun mean(r: Raster): FloatArray {
        val s = PortraitBlur.areaResize(r, SIDE, SIDE)
        return FloatArray(3) { c -> s.pixels.sumOf { it ushr (16 - 8 * c) and 0xFF } / 255f / s.pixels.size }
    }
}
