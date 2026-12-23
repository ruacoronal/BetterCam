package com.bettercam.imaging

import kotlin.math.exp
import kotlin.math.pow

/** Executes a [ColorRecipe] on encoded sRGB triples. Slow and exact: bake it into a [Lut3D] for images. */
class ColorTransform(private val recipe: ColorRecipe) {
    private val gain = 2f.pow(recipe.exposure)
    private val wb = FloatArray(3).also {
        val r = 2f.pow(recipe.warmth * 0.42f + recipe.tint * 0.12f)
        val g = 2f.pow(-recipe.tint * 0.28f)
        val b = 2f.pow(-recipe.warmth * 0.55f + recipe.tint * 0.12f)
        val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
        it[0] = r / y
        it[1] = g / y
        it[2] = b / y
    }
    private val brightnessGamma = 2f.pow(-recipe.brightness * 0.8f)
    private val contrastGamma = 2f.pow(recipe.contrast.coerceAtLeast(0f) * 0.95f)
    private val master = ToneCurve.of(recipe.curve)
    private val channels = arrayOf(
        ToneCurve.of(recipe.curveRed), ToneCurve.of(recipe.curveGreen), ToneCurve.of(recipe.curveBlue),
    )
    private val mono = recipe.mono?.let {
        val sum = (it.red + it.green + it.blue).let { s -> if (s < 0.05f) 1f else s }
        floatArrayOf(it.red / sum, it.green / sum, it.blue / sum)
    }
    private val hslActive = recipe.hsl.any { !it.isNeutral }
    private val gradeActive = !recipe.shadows.isNeutral || !recipe.midtones.isNeutral || !recipe.highlights.isNeutral
    private val needsLab = hslActive || gradeActive || recipe.saturation != 0f || recipe.vibrance != 0f

    fun apply(c: FloatArray) {
        if (recipe.isNeutral) return
        for (i in 0..2) c[i] = ColorMath.toLinear(c[i].coerceIn(0f, 1f)) * wb[i] * gain
        if (mono != null) {
            val y = (c[0] * mono[0] + c[1] * mono[1] + c[2] * mono[2]).coerceAtLeast(0f)
            c[0] = y
            c[1] = y
            c[2] = y
        }
        shoulder(c)
        for (i in 0..2) c[i] = tone(ColorMath.toEncoded(c[i].coerceIn(0f, 1f)), i)
        if (needsLab) {
            for (i in 0..2) c[i] = ColorMath.toLinear(c[i])
            ColorMath.linearToOklab(c)
            lab(c)
            ColorMath.oklabToLinear(c)
            ColorMath.fitGamut(c)
            for (i in 0..2) c[i] = ColorMath.toEncoded(c[i])
        }
        for (i in 0..2) c[i] = c[i].coerceIn(0f, 1f)
    }

    /** Rolls highlights off instead of clipping them once exposure or white balance pushes past 1. */
    private fun shoulder(c: FloatArray) {
        val push = maxOf(gain * maxOf(wb[0], wb[1], wb[2]) - 1f, 0f)
        if (push == 0f) return
        val peak = maxOf(c[0], c[1], c[2])
        val knee = 0.7f
        if (peak <= knee) return
        val rolled = knee + (1f - knee) * (1f - exp(-(peak - knee) / (1f - knee)))
        val strength = (push * 3f).coerceAtMost(1f)
        val k = lerp(minOf(1f, 1f / peak), rolled / peak, strength)
        for (i in 0..2) c[i] *= k
    }

    private fun tone(input: Float, channel: Int): Float {
        var x = input
        val black = recipe.blackPoint * 0.12f
        x = if (black >= 0f) (x - black) / (1f - black) else x * (1f + black) - black
        x /= 1f - recipe.whitePoint * 0.16f
        x = x.coerceIn(0f, 1f)
        if (brightnessGamma != 1f) x = x.pow(brightnessGamma)
        if (recipe.contrast > 0f) {
            x = if (x < PIVOT) PIVOT * (x / PIVOT).pow(contrastGamma)
            else 1f - (1f - PIVOT) * ((1f - x) / (1f - PIVOT)).pow(contrastGamma)
        } else if (recipe.contrast < 0f) {
            x = PIVOT + (x - PIVOT) * (1f + recipe.contrast * 0.5f)
        }
        x = master?.at(x) ?: x
        x = channels[channel]?.at(x) ?: x
        if (recipe.fade > 0f) x = recipe.fade * 0.14f + x * (1f - recipe.fade * 0.20f)
        return x.coerceIn(0f, 1f)
    }

    private fun lab(c: FloatArray) {
        val hue = ColorMath.hueDegrees(c[1], c[2])
        var chroma = ColorMath.chroma(c[1], c[2])
        var shift = 0f
        if (recipe.vibrance != 0f) {
            // Muted colours move most; skin hues (roughly 40..75 degrees) are held back.
            val muted = 1f - (chroma / 0.2f).coerceAtMost(1f)
            val skin = 1f - 0.55f * smoothstep(25f, 45f, hue) * (1f - smoothstep(70f, 90f, hue))
            chroma *= 1f + recipe.vibrance * (0.25f + 0.85f * muted) * skin
        }
        if (recipe.saturation != 0f) chroma *= 1f + recipe.saturation * if (recipe.saturation > 0f) 0.85f else 1f
        if (hslActive) {
            var sat = 0f
            var lum = 0f
            for (i in 0 until 8) {
                val band = recipe.hsl[i]
                if (band.isNeutral) continue
                val w = bandWeight(i, hue)
                shift += w * band.hue * 28f
                sat += w * band.sat
                lum += w * band.lum
            }
            // Greys have no meaningful hue, so they are left out of luminance moves.
            c[0] += lum * 0.18f * (chroma / 0.08f).coerceAtMost(1f)
            chroma *= (1f + sat).coerceAtLeast(0f)
        }
        c[1] = chroma * ColorMath.cosDeg(hue + shift)
        c[2] = chroma * ColorMath.sinDeg(hue + shift)
        if (gradeActive) {
            val l = c[0].coerceIn(0f, 1f)
            val low = 1f - smoothstep(0.05f, 0.62f, l)
            val high = smoothstep(0.45f, 0.95f, l)
            grade(c, recipe.shadows, low)
            grade(c, recipe.midtones, (1f - low - high).coerceAtLeast(0f))
            grade(c, recipe.highlights, high)
        }
        c[0] = c[0].coerceIn(0f, 1f)
    }

    private fun grade(c: FloatArray, wheel: GradeWheel, weight: Float) {
        if (wheel.isNeutral) return
        c[1] += wheel.amount * 0.10f * weight * ColorMath.cosDeg(wheel.hue)
        c[2] += wheel.amount * 0.10f * weight * ColorMath.sinDeg(wheel.hue)
        c[0] += wheel.lum * 0.15f * weight
    }

    companion object {
        const val PIVOT = 0.46f

        /** OkLCh hue centres: red, orange, yellow, green, aqua, blue, purple, magenta. */
        val BAND_HUES = floatArrayOf(27f, 60f, 105f, 145f, 195f, 258f, 305f, 345f)

        /** Raised-cosine falloff to the neighbouring centres, so the eight weights always sum to 1. */
        fun bandWeight(band: Int, hue: Float): Float {
            val centre = BAND_HUES[band]
            var d = hue - centre
            if (d > 180f) d -= 360f
            if (d < -180f) d += 360f
            val span = if (d >= 0f) (BAND_HUES[(band + 1) % 8] - centre + 360f) % 360f
            else (centre - BAND_HUES[(band + 7) % 8] + 360f) % 360f
            val t = kotlin.math.abs(d) / span
            return if (t >= 1f) 0f else 0.5f + 0.5f * ColorMath.cosDeg(t * 180f)
        }
    }
}

/** Monotone cubic (Fritsch-Carlson) through control points: never overshoots between them. */
class ToneCurve private constructor(private val table: FloatArray) {
    fun at(x: Float): Float {
        val f = x.coerceIn(0f, 1f) * (table.size - 1)
        val i = f.toInt().coerceAtMost(table.size - 2)
        return table[i] + (table[i + 1] - table[i]) * (f - i)
    }

    companion object {
        /** Null when the points describe the identity. */
        fun of(points: List<CurvePoint>): ToneCurve? {
            val p = points.sortedBy { it.x }.distinctBy { it.x }
            if (p.size < 2 || p.all { it.x == it.y }) return null
            val n = p.size
            val slope = FloatArray(n - 1) { (p[it + 1].y - p[it].y) / (p[it + 1].x - p[it].x) }
            val m = FloatArray(n)
            m[0] = slope[0]
            m[n - 1] = slope[n - 2]
            for (i in 1 until n - 1) m[i] = if (slope[i - 1] * slope[i] <= 0f) 0f else (slope[i - 1] + slope[i]) / 2f
            for (i in 0 until n - 1) {
                if (slope[i] == 0f) {
                    m[i] = 0f
                    m[i + 1] = 0f
                    continue
                }
                val a = m[i] / slope[i]
                val b = m[i + 1] / slope[i]
                val s = a * a + b * b
                if (s > 9f) {
                    val t = 3f / kotlin.math.sqrt(s)
                    m[i] = t * a * slope[i]
                    m[i + 1] = t * b * slope[i]
                }
            }
            return ToneCurve(FloatArray(513) { k ->
                val x = k / 512f
                when {
                    x <= p[0].x -> p[0].y
                    x >= p[n - 1].x -> p[n - 1].y
                    else -> {
                        var i = 0
                        while (x > p[i + 1].x) i++
                        val h = p[i + 1].x - p[i].x
                        val t = (x - p[i].x) / h
                        val t2 = t * t
                        val t3 = t2 * t
                        (2 * t3 - 3 * t2 + 1) * p[i].y + (t3 - 2 * t2 + t) * h * m[i] +
                            (-2 * t3 + 3 * t2) * p[i + 1].y + (t3 - t2) * h * m[i + 1]
                    }
                }.coerceIn(0f, 1f)
            })
        }
    }
}
