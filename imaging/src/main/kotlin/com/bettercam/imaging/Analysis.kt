package com.bettercam.imaging

import kotlin.math.ln
import kotlin.math.pow

/** RGB and luminance distribution of a frame. */
class Histogram private constructor(val red: IntArray, val green: IntArray, val blue: IntArray, val luma: IntArray, val count: Int) {
    /** Mean of the linearised luminance histogram. */
    val meanLinear: Float by lazy {
        var s = 0.0
        for (i in 0..255) s += ColorMath.linearOf[i].toDouble() * luma[i]
        (s / count).toFloat()
    }

    /** Encoded luminance (0..1) below which [share] of the pixels fall. */
    fun percentile(share: Float): Float {
        val goal = share * count
        var seen = 0
        for (i in 0..255) {
            seen += luma[i]
            if (seen >= goal) return i / 255f
        }
        return 1f
    }

    val clippedHighlights get() = (253..255).sumOf { maxOf(red[it], green[it], blue[it]) } / count.toFloat()
    val clippedShadows get() = (0..2).sumOf { luma[it] } / count.toFloat()

    companion object {
        fun of(raster: Raster, step: Int = 1): Histogram {
            val r = IntArray(256)
            val g = IntArray(256)
            val b = IntArray(256)
            val l = IntArray(256)
            var n = 0
            for (y in 0 until raster.height step step) for (x in 0 until raster.width step step) {
                val p = raster.pixels[y * raster.width + x]
                val pr = p ushr 16 and 0xFF
                val pg = p ushr 8 and 0xFF
                val pb = p and 0xFF
                r[pr]++
                g[pg]++
                b[pb]++
                l[(pr * 54 + pg * 183 + pb * 19) shr 8]++
                n++
            }
            return Histogram(r, g, b, l, n)
        }
    }
}

/** One-tap correction: gentle, and it always yields an ordinary, editable recipe. */
object AutoEnhance {
    fun suggest(preview: Raster): Pair<ColorRecipe, DetailRecipe> {
        val h = Histogram.of(preview, maxOf(1, minOf(preview.width, preview.height) / 300))
        val low = h.percentile(0.01f)
        val mid = h.percentile(0.5f)
        val high = h.percentile(0.99f)
        val midLinear = ColorMath.toLinear(mid).coerceAtLeast(0.004f)
        val wanted = (ln(0.19f / midLinear) / ln(2f)) * 0.42f
        val headroom = if (high > 0.97f) 0.25f else 0.8f
        val exposure = wanted.coerceIn(-0.7f, headroom)
        val spread = high - low

        var chroma = 0.0
        val sum = DoubleArray(3)
        var n = 0
        val c = FloatArray(3)
        for (i in preview.pixels.indices step 37) {
            if (i >= preview.width * preview.height) break
            val p = preview.pixels[i]
            c[0] = ColorMath.linearOf[p ushr 16 and 0xFF]
            c[1] = ColorMath.linearOf[p ushr 8 and 0xFF]
            c[2] = ColorMath.linearOf[p and 0xFF]
            for (k in 0..2) sum[k] += c[k].toDouble()
            ColorMath.linearToOklab(c)
            chroma += ColorMath.chroma(c[1], c[2])
            n++
        }
        val meanChroma = (chroma / n).toFloat()
        // Correct a third of the grey-world cast at most: sunsets should stay warm.
        val cast = (ln((sum[2] + 1e-4) / (sum[0] + 1e-4)) / ln(2.0)).toFloat()
        val isMono = meanChroma < 0.008f
        return ColorRecipe(
            exposure = round(exposure),
            contrast = round(((0.86f - spread) * 0.6f).coerceIn(0f, 0.35f) + 0.05f),
            blackPoint = round(((low - 0.03f) * 1.6f).coerceIn(0f, 0.4f)),
            vibrance = if (isMono) 0f else round(((0.10f - meanChroma) * 4f).coerceIn(0.04f, 0.32f)),
            warmth = if (isMono) 0f else round((cast * 0.3f).coerceIn(-0.18f, 0.18f)),
        ) to DetailRecipe(
            highlights = round(-((h.percentile(0.95f) - 0.82f) * 2.4f).coerceIn(0f, 0.45f)),
            shadows = round(((0.24f - h.percentile(0.2f)) * 1.7f).coerceIn(0f, 0.42f)),
            clarity = 0.08f,
            sharpness = 0.12f,
        )
    }

    private fun round(v: Float) = Math.round(v * 100f) / 100f
}

/**
 * Closes the exposure loop in software when the user pins only ISO or only shutter speed. Most Android
 * cameras turn auto exposure off entirely as soon as one of them is manual.
 */
class AutoExposureLoop(private val target: Float = 0.18f) {
    /** Factor to multiply the free parameter by. 1 means "close enough, leave it". */
    fun step(meanLinear: Float, compensationEv: Float = 0f): Float {
        val goal = target * 2f.pow(compensationEv)
        val stops = ln(goal / meanLinear.coerceAtLeast(0.0005f)) / ln(2f)
        if (kotlin.math.abs(stops) < DEAD_BAND) return 1f
        return 2f.pow((stops * DAMPING).coerceIn(-MAX_STEP, MAX_STEP))
    }

    companion object {
        const val DEAD_BAND = 0.15f
        const val DAMPING = 0.45f
        const val MAX_STEP = 1f
    }
}
