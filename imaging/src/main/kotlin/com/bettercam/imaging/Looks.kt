package com.bettercam.imaging

import kotlinx.serialization.Serializable

enum class LookCategory { ESSENTIAL, INSTANT, FILM, CINEMA, MOOD, MONO, CUSTOM }

@Serializable
data class Look(
    val id: String,
    val name: String,
    val category: LookCategory,
    val color: ColorRecipe = ColorRecipe.NEUTRAL,
    val detail: DetailRecipe = DetailRecipe(),
    /** File name of an imported .cube; when set it replaces [color]. */
    val cube: String? = null,
)

/** The built-in looks. Each is a recipe, not a table, so it can be read, tweaked and tested. */
object Looks {
    private fun points(vararg p: Float) = List(p.size / 2) { CurvePoint(p[it * 2], p[it * 2 + 1]) }

    private fun bands(
        red: HslBand = HslBand(), orange: HslBand = HslBand(), yellow: HslBand = HslBand(), green: HslBand = HslBand(),
        aqua: HslBand = HslBand(), blue: HslBand = HslBand(), purple: HslBand = HslBand(), magenta: HslBand = HslBand(),
    ) = listOf(red, orange, yellow, green, aqua, blue, purple, magenta)

    val ORIGINAL = Look("original", "Original", LookCategory.ESSENTIAL)

    val all: List<Look> = listOf(
        ORIGINAL,
        Look("vivid", "Vivid", LookCategory.ESSENTIAL, ColorRecipe(contrast = 0.28f, vibrance = 0.45f, saturation = 0.08f)),
        Look("golden", "Golden", LookCategory.ESSENTIAL, ColorRecipe(
            contrast = 0.18f, vibrance = 0.25f, warmth = 0.32f, highlights = GradeWheel(75f, 0.22f))),
        Look("crisp", "Crisp", LookCategory.ESSENTIAL, ColorRecipe(
            contrast = 0.30f, vibrance = 0.20f, warmth = -0.22f, whitePoint = 0.2f), DetailRecipe(clarity = 0.15f)),
        Look("airy", "Airy", LookCategory.ESSENTIAL, ColorRecipe(
            exposure = 0.25f, brightness = 0.18f, contrast = -0.18f, fade = 0.12f, vibrance = 0.15f)),
        Look("dramatic", "Drama", LookCategory.ESSENTIAL, ColorRecipe(
            exposure = -0.1f, contrast = 0.55f, blackPoint = 0.25f, saturation = -0.12f), DetailRecipe(clarity = 0.35f, vignette = 0.2f)),

        Look("instant", "Instant", LookCategory.INSTANT, ColorRecipe(
            contrast = -0.05f, fade = 0.45f, warmth = 0.10f, saturation = -0.15f, tint = -0.06f,
            curveBlue = points(0f, 0.10f, 0.5f, 0.50f, 1f, 0.86f), curveRed = points(0f, 0.02f, 0.5f, 0.54f, 1f, 0.98f)), DetailRecipe(vignette = 0.28f, grain = 0.2f, bloom = 0.15f)),
        Look("sunfade", "Sunfade", LookCategory.INSTANT, ColorRecipe(
            contrast = -0.10f, fade = 0.55f, warmth = 0.30f, saturation = -0.22f,
            curveBlue = points(0f, 0.12f, 0.5f, 0.46f, 1f, 0.78f), curveRed = points(0f, 0.08f, 0.5f, 0.56f, 1f, 1f),
            hsl = bands(green = HslBand(-0.35f, -0.25f), blue = HslBand(-0.3f, -0.3f))), DetailRecipe(vignette = 0.22f, grain = 0.18f, bloom = 0.2f)),
        Look("flashcube", "Flashcube", LookCategory.INSTANT, ColorRecipe(
            exposure = 0.18f, contrast = 0.42f, fade = 0.16f, warmth = 0.06f, vibrance = 0.12f,
            shadows = GradeWheel(190f, 0.22f), highlights = GradeWheel(75f, 0.12f)), DetailRecipe(vignette = 0.55f, grain = 0.2f, bloom = 0.12f)),
        Look("peelapart", "Peel-Apart", LookCategory.INSTANT, ColorRecipe(
            contrast = 0.22f, fade = 0.20f, saturation = 0.06f, tint = 0.05f,
            curveGreen = points(0f, 0.03f, 0.5f, 0.52f, 1f, 0.97f), hsl = bands(red = HslBand(0.05f, 0.12f), blue = HslBand(-0.25f, 0.08f, -0.08f)),
            shadows = GradeWheel(165f, 0.26f), highlights = GradeWheel(50f, 0.16f)), DetailRecipe(vignette = 0.15f, grain = 0.12f)),
        Look("expired", "Expired", LookCategory.INSTANT, ColorRecipe(
            contrast = -0.18f, fade = 0.50f, saturation = -0.28f, tint = 0.22f,
            curveBlue = points(0f, 0.20f, 0.5f, 0.52f, 1f, 0.84f), curveGreen = points(0f, 0.05f, 0.5f, 0.47f, 1f, 0.92f),
            highlights = GradeWheel(40f, 0.25f)), DetailRecipe(vignette = 0.3f, grain = 0.42f, grainSize = 0.5f, leak = 0.45f)),
        Look("coldpack", "Cold Front", LookCategory.INSTANT, ColorRecipe(
            contrast = 0.04f, fade = 0.38f, warmth = -0.28f, saturation = -0.18f,
            curveBlue = points(0f, 0.14f, 0.5f, 0.55f, 1f, 0.96f), shadows = GradeWheel(225f, 0.25f)), DetailRecipe(vignette = 0.25f, grain = 0.16f, bloom = 0.18f)),
        Look("pastel", "Pastel", LookCategory.INSTANT, ColorRecipe(
            exposure = 0.22f, contrast = -0.22f, fade = 0.36f, vibrance = 0.20f, saturation = -0.12f, tint = 0.06f,
            highlights = GradeWheel(20f, 0.20f), shadows = GradeWheel(215f, 0.16f)), DetailRecipe(bloom = 0.28f, grain = 0.10f)),
        Look("lightleak", "Light Leak", LookCategory.INSTANT, ColorRecipe(
            contrast = 0.08f, fade = 0.30f, warmth = 0.16f, vibrance = 0.10f, highlights = GradeWheel(65f, 0.18f)), DetailRecipe(leak = 1f, grain = 0.2f, vignette = 0.12f, bloom = 0.15f)),
        Look("instantmono", "Instant Mono", LookCategory.INSTANT, ColorRecipe(
            contrast = 0.24f, fade = 0.26f, mono = MonoMix(0.40f, 0.50f, 0.10f), shadows = GradeWheel(65f, 0.10f), highlights = GradeWheel(75f, 0.10f)), DetailRecipe(vignette = 0.3f, grain = 0.26f, bloom = 0.1f)),

        Look("portrait160", "Porcelain 160", LookCategory.FILM, ColorRecipe(
            contrast = 0.08f, fade = 0.18f, warmth = 0.10f, saturation = -0.10f,
            curve = points(0f, 0f, 0.25f, 0.26f, 0.7f, 0.74f, 1f, 0.98f),
            hsl = bands(orange = HslBand(-0.05f, -0.08f, 0.15f), green = HslBand(0.15f, -0.25f, 0.05f), blue = HslBand(-0.15f, -0.15f, 0.1f)),
            shadows = GradeWheel(200f, 0.12f), highlights = GradeWheel(65f, 0.10f)), DetailRecipe(grain = 0.14f, grainSize = 0.2f)),
        Look("everyday400", "Everyday 400", LookCategory.FILM, ColorRecipe(
            contrast = 0.22f, fade = 0.12f, warmth = 0.14f, vibrance = 0.12f,
            curveRed = points(0f, 0f, 0.5f, 0.53f, 1f, 1f), curveBlue = points(0f, 0.04f, 0.5f, 0.48f, 1f, 0.95f),
            hsl = bands(green = HslBand(0.25f, -0.15f, -0.05f), blue = HslBand(-0.2f, 0f, -0.05f))), DetailRecipe(grain = 0.28f, grainSize = 0.35f)),
        Look("amber200", "Amber 200", LookCategory.FILM, ColorRecipe(
            contrast = 0.20f, warmth = 0.30f, saturation = 0.12f, fade = 0.10f,
            hsl = bands(red = HslBand(0.1f, 0.12f), yellow = HslBand(-0.25f, 0.15f), green = HslBand(-0.35f, -0.2f)),
            shadows = GradeWheel(150f, 0.10f), highlights = GradeWheel(80f, 0.25f)), DetailRecipe(grain = 0.25f, grainSize = 0.35f)),
        Look("slide50", "Slide 50", LookCategory.FILM, ColorRecipe(
            contrast = 0.45f, saturation = 0.28f, blackPoint = 0.18f,
            hsl = bands(green = HslBand(0.1f, 0.2f, -0.12f), blue = HslBand(0.08f, 0.2f, -0.18f), aqua = HslBand(0.1f, 0.1f, -0.1f))), DetailRecipe(grain = 0.08f, grainSize = 0.15f)),
        Look("chrome", "Chrome", LookCategory.FILM, ColorRecipe(
            contrast = 0.32f, saturation = -0.22f, warmth = 0.04f,
            curve = points(0f, 0f, 0.3f, 0.25f, 0.7f, 0.72f, 1f, 0.97f),
            hsl = bands(blue = HslBand(-0.25f, 0.05f, -0.15f), green = HslBand(-0.1f, -0.25f, -0.1f)),
            shadows = GradeWheel(210f, 0.14f)), DetailRecipe(grain = 0.12f)),
        Look("tungsten800", "Tungsten 800", LookCategory.FILM, ColorRecipe(
            contrast = 0.25f, warmth = -0.34f, tint = 0.06f, fade = 0.14f, vibrance = 0.15f,
            shadows = GradeWheel(215f, 0.30f), highlights = GradeWheel(45f, 0.20f)), DetailRecipe(grain = 0.38f, grainSize = 0.45f, halation = 0.65f, bloom = 0.15f)),

        Look("tealorange", "Blockbuster", LookCategory.CINEMA, ColorRecipe(
            contrast = 0.30f, saturation = 0.05f,
            hsl = bands(orange = HslBand(-0.05f, 0.18f, 0.05f), green = HslBand(0.6f, -0.35f), blue = HslBand(-0.6f, 0f), aqua = HslBand(0.05f, 0.05f)),
            shadows = GradeWheel(205f, 0.48f), highlights = GradeWheel(62f, 0.35f)), DetailRecipe(vignette = 0.15f)),
        Look("dune", "Dune", LookCategory.CINEMA, ColorRecipe(
            contrast = 0.12f, saturation = -0.28f, warmth = 0.34f, fade = 0.16f,
            shadows = GradeWheel(55f, 0.20f), highlights = GradeWheel(80f, 0.30f)), DetailRecipe(grain = 0.1f)),
        Look("nordic", "Nordic", LookCategory.CINEMA, ColorRecipe(
            contrast = 0.20f, saturation = -0.35f, warmth = -0.24f, fade = 0.10f,
            shadows = GradeWheel(240f, 0.28f), highlights = GradeWheel(200f, 0.10f)), DetailRecipe(clarity = 0.12f)),
        Look("neon", "Neon Night", LookCategory.CINEMA, ColorRecipe(
            contrast = 0.35f, saturation = 0.18f, warmth = -0.12f, tint = 0.20f,
            shadows = GradeWheel(275f, 0.45f), highlights = GradeWheel(350f, 0.22f)), DetailRecipe(bloom = 0.35f, halation = 0.2f)),
        Look("bleach", "Bleach Bypass", LookCategory.CINEMA, ColorRecipe(
            contrast = 0.62f, saturation = -0.52f, whitePoint = 0.15f), DetailRecipe(clarity = 0.3f, grain = 0.22f)),
        Look("matinee", "Matinee", LookCategory.CINEMA, ColorRecipe(
            contrast = 0.10f, fade = 0.32f, warmth = 0.12f, vibrance = 0.10f,
            shadows = GradeWheel(170f, 0.24f), highlights = GradeWheel(70f, 0.18f)), DetailRecipe(grain = 0.18f, vignette = 0.12f)),

        Look("rose", "Rosé", LookCategory.MOOD, ColorRecipe(
            exposure = 0.12f, contrast = -0.05f, fade = 0.18f, tint = 0.16f, warmth = 0.10f, highlights = GradeWheel(10f, 0.28f))),
        Look("haze", "Haze", LookCategory.MOOD, ColorRecipe(
            contrast = -0.28f, fade = 0.42f, saturation = -0.20f, warmth = 0.08f, highlights = GradeWheel(70f, 0.18f)), DetailRecipe(bloom = 0.35f)),
        Look("retro70", "Retro ’74", LookCategory.MOOD, ColorRecipe(
            contrast = 0.12f, fade = 0.30f, warmth = 0.28f, saturation = -0.05f,
            hsl = bands(green = HslBand(-0.45f, -0.25f), blue = HslBand(-0.35f, -0.35f)),
            shadows = GradeWheel(30f, 0.20f), highlights = GradeWheel(85f, 0.30f)), DetailRecipe(grain = 0.3f, vignette = 0.2f, grainSize = 0.4f)),
        Look("forest", "Forest", LookCategory.MOOD, ColorRecipe(
            contrast = 0.20f, saturation = -0.10f, warmth = 0.06f, fade = 0.12f,
            hsl = bands(green = HslBand(0.2f, -0.2f, -0.2f), yellow = HslBand(0.3f, -0.25f, -0.1f)), shadows = GradeWheel(165f, 0.25f))),
        Look("midnight", "Midnight", LookCategory.MOOD, ColorRecipe(
            exposure = -0.25f, contrast = 0.25f, saturation = -0.18f, warmth = -0.22f, shadows = GradeWheel(262f, 0.40f)), DetailRecipe(vignette = 0.35f)),

        Look("mono", "Mono", LookCategory.MONO, ColorRecipe(contrast = 0.12f, mono = MonoMix())),
        Look("silver", "Silver", LookCategory.MONO, ColorRecipe(
            contrast = -0.05f, brightness = 0.10f, fade = 0.10f, mono = MonoMix(0.35f, 0.50f, 0.15f)), DetailRecipe(clarity = 0.25f)),
        Look("noir", "Noir", LookCategory.MONO, ColorRecipe(
            contrast = 0.70f, blackPoint = 0.35f, mono = MonoMix(0.55f, 0.40f, 0.05f)), DetailRecipe(vignette = 0.35f, grain = 0.25f)),
        Look("press400", "Press 400", LookCategory.MONO, ColorRecipe(
            contrast = 0.40f, fade = 0.08f, mono = MonoMix(0.25f, 0.65f, 0.10f)), DetailRecipe(grain = 0.55f, grainSize = 0.5f, clarity = 0.2f)),
        Look("selenium", "Selenium", LookCategory.MONO, ColorRecipe(
            contrast = 0.28f, mono = MonoMix(), shadows = GradeWheel(300f, 0.22f), highlights = GradeWheel(60f, 0.06f))),
        Look("sepia", "Sepia", LookCategory.MONO, ColorRecipe(
            contrast = 0.10f, fade = 0.15f, mono = MonoMix(), shadows = GradeWheel(60f, 0.35f), midtones = GradeWheel(68f, 0.40f), highlights = GradeWheel(80f, 0.25f)), DetailRecipe(vignette = 0.2f)),
        Look("redfilter", "Red Filter", LookCategory.MONO, ColorRecipe(
            contrast = 0.35f, mono = MonoMix(1.25f, -0.05f, -0.20f)), DetailRecipe(grain = 0.12f)),
    )

    private val byId = all.associateBy { it.id }
    fun byId(id: String?): Look? = byId[id]
}

/** Bakes the user's colour edit, then the look at the given strength, into one cube. */
fun bakeColor(color: ColorRecipe, look: Look?, intensity: Float, cube: Lut3D? = null): Lut3D {
    val edit = ColorTransform(color)
    val k = intensity.coerceIn(0f, 1f)
    val film = if (look == null || look.cube != null) null else ColorTransform(look.color)
    val active = k > 0f && (cube != null || (film != null && !look!!.color.isNeutral))
    if (color.isNeutral && !active) return Lut3D.IDENTITY
    return Lut3D.bake { c ->
        edit.apply(c)
        if (active) {
            val r = c[0]
            val g = c[1]
            val b = c[2]
            if (cube != null) cube.sample(c) else film!!.apply(c)
            c[0] = lerp(r, c[0], k)
            c[1] = lerp(g, c[1], k)
            c[2] = lerp(b, c[2], k)
        }
    }
}
