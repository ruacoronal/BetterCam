package com.bettercam.imaging

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class ColorTest {
    @Test fun `neutral recipe leaves every pixel untouched`() {
        val src = scene(64, 64)
        assertArrayEquals(src.pixels, EditEngine.render(src, EditRecipe()).pixels)
        assertSame(Lut3D.IDENTITY, bakeColor(ColorRecipe(), Looks.ORIGINAL, 1f))
    }

    @Test fun `full size identity cube is exact on all greys and random colours`() {
        val lut = Lut3D.bake { }
        val rnd = Random(3)
        val r = Raster(256, 5)
        for (i in 0..255) r[i, 0] = rgb(i, i, i)
        for (i in 256 until 1280) r.pixels[i] = rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256))
        val before = r.copy()
        lut.apply(r)
        assertArrayEquals(before.pixels, r.pixels)
    }

    @Test fun `baked looks match the exact transform`() {
        val rnd = Random(5)
        for (look in Looks.all) {
            val exact = ColorTransform(look.color)
            val lut = bakeColor(ColorRecipe(), look, 1f)
            val a = FloatArray(3)
            val b = FloatArray(3)
            var sum = 0.0
            repeat(4000) {
                for (k in 0..2) { a[k] = rnd.nextFloat(); b[k] = a[k] }
                exact.apply(a)
                lut.sample(b)
                for (k in 0..2) sum += abs(a[k] - b[k])
            }
            assertTrue("${look.id}: mean error ${sum / 12000 * 255}", sum / 12000 * 255 < 1.0)
        }
    }

    @Test fun `looks never invert or solarise the grey ramp`() {
        for (look in Looks.all) {
            val lut = bakeColor(ColorRecipe(), look, 1f)
            var last = -1f
            for (i in 0..255) {
                val c = FloatArray(3) { i / 255f }
                lut.sample(c)
                val y = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
                assertTrue("${look.id} at $i: $y after $last", y >= last - 0.002f)
                last = y
            }
            assertTrue("${look.id} is too flat: $last", last > 0.7f)
        }
    }

    @Test fun `look ids are unique and mono looks are neutral or toned evenly`() {
        assertEquals(Looks.all.size, Looks.all.map { it.id }.toSet().size)
        val lut = bakeColor(ColorRecipe(), Looks.byId("mono"), 1f)
        val c = floatArrayOf(0.9f, 0.2f, 0.4f)
        lut.sample(c)
        assertEquals(c[0], c[1], 0.004f)
        assertEquals(c[1], c[2], 0.004f)
    }

    @Test fun `intensity blends between original and look`() {
        val look = Looks.byId("noir")
        val c0 = floatArrayOf(0.6f, 0.4f, 0.3f)
        val full = c0.copyOf().also { bakeColor(ColorRecipe(), look, 1f).sample(it) }
        val half = c0.copyOf().also { bakeColor(ColorRecipe(), look, 0.5f).sample(it) }
        for (k in 0..2) assertEquals((c0[k] + full[k]) / 2, half[k], 0.01f)
        assertSame(Lut3D.IDENTITY, bakeColor(ColorRecipe(), look, 0f))
    }

    @Test fun `greys stay grey under exposure, contrast, saturation and hue edits`() {
        val recipe = ColorRecipe(exposure = 0.8f, contrast = 0.4f, saturation = 0.7f, vibrance = 0.5f, hsl = List(8) { HslBand(0.5f, 0.5f, 0.5f) })
        val lut = Lut3D.bake { ColorTransform(recipe).apply(it) }
        for (i in 0..255 step 5) {
            val c = FloatArray(3) { i / 255f }
            lut.sample(c)
            assertTrue("grey $i became ${c.toList()}", maxOf(c[0], c[1], c[2]) - minOf(c[0], c[1], c[2]) < 0.006f)
        }
    }

    @Test fun `warmth and tint push the expected channels`() {
        val warm = FloatArray(3) { 0.5f }.also { ColorTransform(ColorRecipe(warmth = 0.6f)).apply(it) }
        assertTrue(warm[0] > warm[1] && warm[1] > warm[2])
        val magenta = FloatArray(3) { 0.5f }.also { ColorTransform(ColorRecipe(tint = 0.6f)).apply(it) }
        assertTrue(magenta[1] < magenta[0] && magenta[1] < magenta[2])
    }

    @Test fun `hue band weights form a partition of unity`() {
        for (hue in 0 until 360) {
            val sum = (0 until 8).sumOf { ColorTransform.bandWeight(it, hue.toFloat()).toDouble() }
            assertEquals("hue $hue", 1.0, sum, 0.001)
        }
    }

    @Test fun `a hue band edit leaves the opposite hue alone`() {
        val bands = MutableList(8) { HslBand() }.also { it[5] = HslBand(sat = -1f) }
        val t = ColorTransform(ColorRecipe(hsl = bands))
        val blue = floatArrayOf(0.2f, 0.35f, 0.9f).also(t::apply)
        val orange = floatArrayOf(0.9f, 0.55f, 0.25f).also(t::apply)
        assertTrue("blue kept ${blue.toList()}", blue[2] - blue[0] < 0.25f)
        assertEquals(0.9f, orange[0], 0.01f)
        assertEquals(0.25f, orange[2], 0.01f)
    }

    @Test fun `tone curve passes through its points and never overshoots`() {
        val p = listOf(CurvePoint(0f, 0f), CurvePoint(0.3f, 0.6f), CurvePoint(0.35f, 0.62f), CurvePoint(1f, 1f))
        val curve = ToneCurve.of(p)!!
        for (q in p) assertEquals(q.y, curve.at(q.x), 0.004f)
        var last = 0f
        for (i in 0..1000) { val y = curve.at(i / 1000f); assertTrue(y >= last - 1e-5f && y <= 1f); last = y }
        assertNull(ToneCurve.of(listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))))
        assertNull(ToneCurve.of(emptyList()))
    }

    @Test fun `cube files survive a round trip`() {
        val lut = bakeColor(ColorRecipe(), Looks.byId("tealorange"), 1f)
        val text = StringBuilder().also { CubeFile.write(lut, "Test \"quoted\"", it) }
        val back = CubeFile.parse(text.lineSequence())
        assertEquals(lut.size, back.size)
        for (i in lut.data.indices) assertEquals(lut.data[i], back.data[i], 1e-5f)
    }

    @Test fun `oversized cubes are resampled and broken ones rejected`() {
        val big = Lut3D.bake(49) { it[0] = 1f - it[0] }
        val text = StringBuilder().also { CubeFile.write(big, "big", it) }
        assertEquals(33, CubeFile.parse(text.lineSequence()).size)
        for (bad in listOf("", "0 0 0", "LUT_3D_SIZE 2\n0 0 0", "LUT_3D_SIZE 999", "LUT_1D_SIZE 32", "LUT_3D_SIZE 2\n" + "a b c\n".repeat(8),
            "LUT_3D_SIZE 2\n" + "0 0 NaN\n".repeat(8), "LUT_3D_SIZE 2\n" + "0 0 0\n".repeat(9))) {
            try {
                CubeFile.parse(bad.lineSequence())
                fail("Accepted: $bad")
            } catch (_: CubeFile.FormatException) { }
        }
    }

    @Test fun `white balance gains follow the light source`() {
        val day = ColorMath.whiteBalanceGains(5500f)
        assertEquals(2.0f, day[0], 0.02f)
        assertEquals(1.7f, day[2], 0.02f)
        val bulb = ColorMath.whiteBalanceGains(2800f)
        val shade = ColorMath.whiteBalanceGains(8500f)
        assertTrue(bulb[2] / bulb[0] > day[2] / day[0])
        assertTrue(shade[2] / shade[0] < day[2] / day[0])
        for (k in 2000..10000 step 250) for (g in ColorMath.whiteBalanceGains(k.toFloat(), 0.5f)) assertTrue(g in 1f..8f)
    }

    @Test fun `recipes survive json`() {
        val recipe = EditRecipe(ColorRecipe(exposure = 0.5f, curve = listOf(CurvePoint(0f, 0.1f), CurvePoint(1f, 1f)), mono = MonoMix()),
            DetailRecipe(grain = 0.3f), "noir", 0.7f, Geometry(turns = 1, straighten = 3f), PortraitRecipe(2f))
        val json = kotlinx.serialization.json.Json
        assertEquals(recipe, json.decodeFromString(EditRecipe.serializer(), json.encodeToString(EditRecipe.serializer(), recipe)))
    }
}
