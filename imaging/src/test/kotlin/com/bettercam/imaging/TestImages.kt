package com.bettercam.imaging

import java.util.Random
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

internal fun rgb(r: Int, g: Int, b: Int) = pack(r, g, b)
internal fun Int.red() = this ushr 16 and 0xFF
internal fun Int.green() = this ushr 8 and 0xFF
internal fun Int.blue() = this and 0xFF

/** A textured scene without repeating structure, evaluated at sub-pixel positions. */
internal fun scene(w: Int, h: Int, dx: Float = 0f, dy: Float = 0f, noise: Float = 0f, gain: Float = 1f, seed: Long = 1): Raster {
    val rnd = Random(seed)
    val out = Raster(w, h)
    for (y in 0 until h) for (x in 0 until w) {
        val u = x + dx
        val v = y + dy
        val t = sin(u * 0.071f + 2.1f * sin(v * 0.013f)) + sin(v * 0.093f + 1.7f * sin(u * 0.017f)) +
            0.6f * sin((u + v) * 0.23f) + 0.5f * sin((u - 1.4f * v) * 0.31f)
        val l = 110f + 26f * t
        fun c(k: Float) = (l * k * gain + rnd.nextGaussian().toFloat() * noise).toInt().coerceIn(0, 255)
        out[x, y] = pack(c(1.05f), c(1f), c(0.9f))
    }
    return out
}

internal fun rms(a: Raster, b: Raster, margin: Int = 0): Double {
    var s = 0.0
    var n = 0
    for (y in margin until a.height - margin) for (x in margin until a.width - margin) {
        val d = a[x, y].green() - b[x, y].green()
        s += d * d
        n++
    }
    return sqrt(s / n)
}

internal fun maxDiff(a: Int, b: Int) =
    maxOf(abs(a.red() - b.red()), abs(a.green() - b.green()), abs(a.blue() - b.blue()))
