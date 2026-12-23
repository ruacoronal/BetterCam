package com.bettercam.imaging

import kotlinx.serialization.Serializable

/** Unless noted, every amount runs from -1 to 1 (or 0 to 1 for effects) and 0 means "untouched". */
@Serializable
data class HslBand(val hue: Float = 0f, val sat: Float = 0f, val lum: Float = 0f) {
    val isNeutral get() = hue == 0f && sat == 0f && lum == 0f
}

/** [hue] is an OkLCh angle in degrees, [amount] 0..1, [lum] -1..1. */
@Serializable
data class GradeWheel(val hue: Float = 0f, val amount: Float = 0f, val lum: Float = 0f) {
    val isNeutral get() = amount == 0f && lum == 0f
}

@Serializable
data class CurvePoint(val x: Float, val y: Float)

/** Channel weights for black and white conversion; normalised when applied. */
@Serializable
data class MonoMix(val red: Float = 0.30f, val green: Float = 0.59f, val blue: Float = 0.11f)

/** Everything that maps one colour to another, independent of position. Baked into a [Lut3D]. */
@Serializable
data class ColorRecipe(
    /** In stops. */
    val exposure: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val blackPoint: Float = 0f,
    val whitePoint: Float = 0f,
    val fade: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val hsl: List<HslBand> = NEUTRAL_BANDS,
    val curve: List<CurvePoint> = emptyList(),
    val curveRed: List<CurvePoint> = emptyList(),
    val curveGreen: List<CurvePoint> = emptyList(),
    val curveBlue: List<CurvePoint> = emptyList(),
    val shadows: GradeWheel = GradeWheel(),
    val midtones: GradeWheel = GradeWheel(),
    val highlights: GradeWheel = GradeWheel(),
    val mono: MonoMix? = null,
) {
    val isNeutral get() = this == NEUTRAL

    companion object {
        val NEUTRAL_BANDS = List(8) { HslBand() }
        val NEUTRAL = ColorRecipe()
    }
}

/** Everything that depends on a pixel's surroundings or position. */
@Serializable
data class DetailRecipe(
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val brilliance: Float = 0f,
    val clarity: Float = 0f,
    val sharpness: Float = 0f,
    val noise: Float = 0f,
    val vignette: Float = 0f,
    val grain: Float = 0f,
    val grainSize: Float = 0.3f,
    val bloom: Float = 0f,
    val halation: Float = 0f,
    /** Light that got into the camera: a warm streak from the right-hand edge. */
    val leak: Float = 0f,
) {
    val hasLocalTone get() = highlights != 0f || shadows != 0f || brilliance != 0f || clarity != 0f
    val hasGlow get() = bloom > 0f || halation > 0f
    val hasFinish get() = vignette != 0f || grain > 0f || leak > 0f || hasGlow

    /** Stacks a look's own effects under the user's. */
    operator fun plus(o: DetailRecipe) = DetailRecipe(
        highlights = (highlights + o.highlights).coerceIn(-1f, 1f),
        shadows = (shadows + o.shadows).coerceIn(-1f, 1f),
        brilliance = (brilliance + o.brilliance).coerceIn(-1f, 1f),
        clarity = (clarity + o.clarity).coerceIn(-1f, 1f),
        sharpness = (sharpness + o.sharpness).coerceIn(0f, 1f),
        noise = (noise + o.noise).coerceIn(0f, 1f),
        vignette = (vignette + o.vignette).coerceIn(-1f, 1f),
        grain = (grain + o.grain).coerceIn(0f, 1f),
        grainSize = if (o.grain > grain) o.grainSize else grainSize,
        bloom = (bloom + o.bloom).coerceIn(0f, 1f),
        halation = (halation + o.halation).coerceIn(0f, 1f),
        leak = (leak + o.leak).coerceIn(0f, 1f),
    )

    fun scaled(k: Float) = copy(
        highlights = highlights * k, shadows = shadows * k, brilliance = brilliance * k, clarity = clarity * k,
        sharpness = sharpness * k, noise = noise * k, vignette = vignette * k, grain = grain * k,
        bloom = bloom * k, halation = halation * k, leak = leak * k,
    )
}

/** Crop is normalised to the rotated and straightened frame. */
@Serializable
data class Geometry(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    /** Clockwise quarter turns, 0..3. */
    val turns: Int = 0,
    val flip: Boolean = false,
    /** Degrees, -45..45, clockwise. The frame is scaled up so no empty corner shows. */
    val straighten: Float = 0f,
    val perspectiveX: Float = 0f,
    val perspectiveY: Float = 0f,
) {
    val isIdentity get() = this == IDENTITY
    val isWarp get() = straighten != 0f || perspectiveX != 0f || perspectiveY != 0f

    companion object {
        val IDENTITY = Geometry()
    }
}

/** Synthetic depth of field. [aperture] is the simulated f-number, 1.4..16. */
@Serializable
data class PortraitRecipe(val aperture: Float = 2.8f)

@Serializable
data class EditRecipe(
    val color: ColorRecipe = ColorRecipe.NEUTRAL,
    val detail: DetailRecipe = DetailRecipe(),
    val lookId: String? = null,
    val lookIntensity: Float = 1f,
    val geometry: Geometry = Geometry.IDENTITY,
    val portrait: PortraitRecipe? = null,
    val frame: PhotoFrame = PhotoFrame.NONE,
) {
    val isNeutral get() = this == EditRecipe() || (lookId == null && copy(lookIntensity = 1f) == EditRecipe())
}
