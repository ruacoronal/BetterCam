package com.bettercam.imaging

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object ColorMath {
    fun toLinear(v: Float): Float =
        if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

    fun toEncoded(v: Float): Float =
        if (v <= 0.0031308f) v * 12.92f else (1.055 * v.toDouble().pow(1 / 2.4) - 0.055).toFloat()

    /** 8-bit sRGB code value to linear light. */
    val linearOf = FloatArray(256) { toLinear(it / 255f) }

    private const val ENCODE_STEPS = 4096
    private val encodeTable = FloatArray(ENCODE_STEPS + 2) { toEncoded(it / ENCODE_STEPS.toFloat()) }

    /** Table-driven [toEncoded] for pixel loops; input is clamped to 0..1. */
    fun encodeFast(v: Float): Float {
        if (v <= 0f) return 0f
        if (v >= 1f) return 1f
        if (v < 0.004f) return toEncoded(v)
        val f = v * ENCODE_STEPS
        val i = f.toInt()
        return encodeTable[i] + (encodeTable[i + 1] - encodeTable[i]) * (f - i)
    }

    /** Linear sRGB to OkLab, in place. */
    fun linearToOklab(c: FloatArray) {
        val l = cbrt(0.4122214708f * c[0] + 0.5363325363f * c[1] + 0.0514459929f * c[2])
        val m = cbrt(0.2119034982f * c[0] + 0.6806995451f * c[1] + 0.1073969566f * c[2])
        val s = cbrt(0.0883024619f * c[0] + 0.2817188376f * c[1] + 0.6299787005f * c[2])
        c[0] = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s
        c[1] = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
        c[2] = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
    }

    /** OkLab to linear sRGB, in place. May leave the 0..1 gamut. */
    fun oklabToLinear(c: FloatArray) {
        val l = c[0] + 0.3963377774f * c[1] + 0.2158037573f * c[2]
        val m = c[0] - 0.1055613458f * c[1] - 0.0638541728f * c[2]
        val s = c[0] - 0.0894841775f * c[1] - 1.2914855480f * c[2]
        val l3 = l * l * l
        val m3 = m * m * m
        val s3 = s * s * s
        c[0] = 4.0767416621f * l3 - 3.3077115913f * m3 + 0.2309699292f * s3
        c[1] = -1.2684380046f * l3 + 2.6097574011f * m3 - 0.3413193965f * s3
        c[2] = -0.0041960863f * l3 - 0.7034186147f * m3 + 1.7076147010f * s3
    }

    /** Pulls an out-of-gamut linear colour toward the grey of equal luminance; hue stays put. */
    fun fitGamut(c: FloatArray) {
        val y = (0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]).coerceIn(0f, 1f)
        var t = 1f
        for (i in 0..2) {
            val d = c[i] - y
            if (c[i] > 1f && d > 1e-6f) t = minOf(t, (1f - y) / d)
            if (c[i] < 0f && d < -1e-6f) t = minOf(t, -y / d)
        }
        t = t.coerceIn(0f, 1f)
        for (i in 0..2) c[i] = (y + (c[i] - y) * t).coerceIn(0f, 1f)
    }

    fun chroma(a: Float, b: Float) = sqrt(a * a + b * b)

    fun hueDegrees(a: Float, b: Float): Float {
        val h = Math.toDegrees(atan2(b, a).toDouble()).toFloat()
        return if (h < 0f) h + 360f else h
    }

    fun cosDeg(d: Float) = cos(Math.toRadians(d.toDouble())).toFloat()
    fun sinDeg(d: Float) = sin(Math.toRadians(d.toDouble())).toFloat()

    /**
     * Linear RGB of a black-body radiator, normalised so green = 1 (Tanner Helland's fit, linearised).
     */
    fun kelvinToRgb(kelvin: Float): FloatArray {
        val t = kelvin.coerceIn(1500f, 15000f) / 100.0
        val r = if (t <= 66) 255.0 else 329.698727446 * (t - 60).pow(-0.1332047592)
        val g = if (t <= 66) 99.4708025861 * ln(t) - 161.1195681661
        else 288.1221695283 * (t - 60).pow(-0.0755148492)
        val b = if (t >= 66) 255.0 else if (t <= 19) 0.0 else 138.5177312231 * ln(t - 10) - 305.0447927307
        val out = FloatArray(3)
        out[0] = toLinear((r / 255).coerceIn(0.0, 1.0).toFloat())
        out[1] = toLinear((g / 255).coerceIn(0.0, 1.0).toFloat())
        out[2] = toLinear((b / 255).coerceIn(0.02, 1.0).toFloat())
        val n = out[1]
        for (i in 0..2) out[i] /= n
        return out
    }

    /**
     * Sensor white-balance gains (R, G, B) that render a [kelvin] light source neutral.
     * [tint] is -1 (green) .. 1 (magenta). [daylightRed]/[daylightBlue] describe the sensor: the gains
     * it needs under 5500 K light. The smallest gain is kept at 1 so highlights never clip to a cast.
     */
    fun whiteBalanceGains(
        kelvin: Float,
        tint: Float = 0f,
        daylightRed: Float = 2.0f,
        daylightBlue: Float = 1.7f,
    ): FloatArray {
        val source = kelvinToRgb(kelvin)
        val daylight = kelvinToRgb(5500f)
        val gains = floatArrayOf(
            daylightRed * daylight[0] / source[0],
            2f.pow(-tint * 0.35f),
            daylightBlue * daylight[2] / source[2],
        )
        val low = minOf(gains[0], gains[1], gains[2])
        for (i in 0..2) gains[i] = (gains[i] / low).coerceIn(1f, 8f)
        return gains
    }
}
