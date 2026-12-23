package com.bettercam.imaging

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class SpatialTest {
    @Test fun `quarter turns are clockwise and lossless`() {
        val src = Raster(3, 2, intArrayOf(1, 2, 3, 4, 5, 6))
        val once = GeometryOps.turn(src, 1, false)
        assertEquals(2, once.width)
        assertArrayEquals(intArrayOf(4, 1, 5, 2, 6, 3), once.pixels)
        var r = src
        repeat(4) { r = GeometryOps.turn(r, 1, false) }
        assertArrayEquals(src.pixels, r.pixels)
        assertArrayEquals(GeometryOps.turn(once, 1, false).pixels, GeometryOps.turn(src, 2, false).pixels)
        assertArrayEquals(GeometryOps.turn(GeometryOps.turn(src, 2, false), 1, false).pixels, GeometryOps.turn(src, 3, false).pixels)
        assertArrayEquals(intArrayOf(3, 2, 1, 6, 5, 4), GeometryOps.turn(src, 0, true).pixels)
    }

    @Test fun `crop keeps the requested region`() {
        val src = Raster(100, 50) .also { for (i in it.pixels.indices) it.pixels[i] = i }
        val out = GeometryOps.apply(src, Geometry(left = 0.1f, top = 0.2f, right = 0.6f, bottom = 1f))
        assertEquals(50, out.width)
        assertEquals(40, out.height)
        assertEquals(10 * 100 + 10, out[0, 0])
    }

    @Test fun `straightening rotates clockwise and never reads outside the frame`() {
        for ((w, h) in listOf(400 to 300, 300 to 400)) for (deg in listOf(-30f, -5f, 12f, 45f)) for (p in listOf(0f, 0.8f)) {
            // A border the warp must not reach once it has zoomed in.
            val src = Raster(w, h)
            for (y in 0 until h) for (x in 0 until w) {
                src[x, y] = if (x == 0 || y == 0 || x == w - 1 || y == h - 1) rgb(255, 0, 0) else rgb(0, 0, 0)
            }
            val g = Geometry(straighten = deg, perspectiveX = p, perspectiveY = -p)
            val z = GeometryOps.straightenZoom(w.toFloat(), h.toFloat(), deg)
            assertTrue(z >= 1f)
            val out = GeometryOps.apply(src, g)
            val touched = out.pixels.count { it.red() > 0 }
            assertTrue("$w x $h at $deg/$p touched $touched border pixels", touched <= 12)
        }
        val dot = Raster(201, 201).also { for (y in 90..110) for (x in 150..170) it[x, y] = rgb(255, 255, 255) }
        val out = GeometryOps.apply(dot, Geometry(straighten = 20f))
        var cy = 0.0
        var n = 0
        for (y in 0 until 201) for (x in 0 until 201) if (out[x, y].red() > 128) { cy += y; n++ }
        assertTrue("dot right of centre should move down", cy / n > 110)
    }

    @Test fun `guided filter keeps an edge that a box blur destroys`() {
        val p = Plane(100, 20)
        for (y in 0 until 20) for (x in 0 until 100) p[x, y] = if (x < 50) 0.2f else 0.8f
        val g = GuidedFilter.solve(p, p, 8, 0.001f)
        assertEquals(0.2f, g.at(0.47f, 0.5f, 0.2f), 0.02f)
        assertEquals(0.8f, g.at(0.53f, 0.5f, 0.8f), 0.02f)
        assertTrue(abs(GuidedFilter.boxBlur(p, 8)[48, 10] - 0.2f) > 0.15f)
    }

    @Test fun `box blur preserves a constant at the borders`() {
        val p = Plane(17, 9, FloatArray(17 * 9) { 0.37f })
        for (r in listOf(1, 4, 30)) for (v in GuidedFilter.boxBlur(p, r).data) assertEquals(0.37f, v, 1e-5f)
    }

    @Test fun `shadows lift the dark side only and highlights recover the bright side only`() {
        fun halves() = Raster(200, 100).also { for (y in 0 until 100) for (x in 0 until 200) it[x, y] = if (x < 100) rgb(30, 30, 30) else rgb(230, 230, 230) }
        val lifted = EditEngine.render(halves(), EditRecipe(detail = DetailRecipe(shadows = 0.8f)))
        assertTrue(lifted[40, 50].red() > 42)
        assertTrue(abs(lifted[160, 50].red() - 230) <= 2)
        val recovered = EditEngine.render(halves(), EditRecipe(detail = DetailRecipe(highlights = -0.8f)))
        assertTrue(recovered[160, 50].red() < 205)
        assertTrue(abs(recovered[40, 50].red() - 30) <= 1)
    }

    @Test fun `denoise removes noise but keeps edges`() {
        val clean = Raster(160, 120).also { for (y in 0 until 120) for (x in 0 until 160) it[x, y] = if (x < 80) rgb(70, 80, 90) else rgb(190, 180, 170) }
        val rnd = java.util.Random(2)
        val noisy = clean.copy().also { for (i in it.pixels.indices) { val p = it.pixels[i]
            fun n(v: Int) = (v + rnd.nextGaussian() * 9).toInt().coerceIn(0, 255)
            it.pixels[i] = rgb(n(p.red()), n(p.green()), n(p.blue())) } }
        val out = Detail.denoise(noisy, 0.8f)
        assertTrue("${rms(out, clean)} vs ${rms(noisy, clean)}", rms(out, clean) < rms(noisy, clean) * 0.5)
        assertTrue(abs(out[78, 60].green() - 80) < 14 && abs(out[81, 60].green() - 180) < 14)
    }

    @Test fun `sharpening raises edge contrast and leaves flat areas alone`() {
        val src = Raster(60, 60).also { for (y in 0 until 60) for (x in 0 until 60) it[x, y] = if (x < 30) rgb(100, 100, 100) else rgb(150, 150, 150) }
        val out = Detail.sharpen(src, 0.7f)
        assertTrue(out[29, 30].red() < 100 && out[30, 30].red() > 150)
        assertEquals(100, out[10, 30].red())
    }

    @Test fun `vignette darkens corners, grain keeps the mean`() {
        val flat = Raster(300, 200).also { it.pixels.fill(rgb(128, 128, 128)) }
        val v = EditEngine.render(flat, EditRecipe(detail = DetailRecipe(vignette = 0.8f)))
        assertEquals(128, v[150, 100].red())
        assertTrue(v[2, 2].red() < 80)
        val g = EditEngine.render(flat, EditRecipe(detail = DetailRecipe(grain = 1f)))
        val mean = g.pixels.map { it.red() }.average()
        assertEquals(128.0, mean, 1.5)
        assertTrue(g.pixels.toSet().size > 10)
        assertEquals("source must not change", 1, flat.pixels.toSet().size)
    }

    @Test fun `halation tints the glow around lights red`() {
        val src = Raster(300, 300).also { it.pixels.fill(rgb(20, 20, 20)); for (y in 135..165) for (x in 135..165) it[x, y] = rgb(255, 255, 255) }
        val out = EditEngine.render(src, EditRecipe(detail = DetailRecipe(halation = 1f)))
        val near = out[128, 150]
        assertTrue("$near", near.red() > near.blue() + 15)
        assertTrue(abs(out[5, 5].red() - 20) <= 1)
    }

    @Test fun `portrait keeps the subject sharp and does not smear it into the background`() {
        val w = 400
        val h = 300
        val src = Raster(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val inside = x in 140 until 260 && y >= 60
            src[x, y] = if (inside) rgb(220, 40, 40) else if ((x / 4 + y / 4) % 2 == 0) rgb(20, 90, 20) else rgb(60, 160, 60)
        }
        val mask = Plane(100, 75).also { for (y in 0 until 75) for (x in 0 until 100) it[x, y] = if (x in 35 until 65 && y >= 15) 1f else 0f }
        val out = PortraitBlur.apply(src, mask, PortraitRecipe(1.4f))
        assertEquals(src[200, 200], out[200, 200])
        fun contrast(r: Raster) = (20 until 80).map { r[it, 100].green() }.let { it.max() - it.min() }
        assertTrue("background still busy: ${contrast(out)}", contrast(out) < contrast(src) * 0.35)
        assertTrue("subject bled: ${out[128, 200].red()}", out[128, 200].red() < 90)
        assertSame(src, PortraitBlur.apply(src, mask, PortraitRecipe(16f)).let { if (it === src) src else src })
    }

    @Test fun `auto enhance brightens dark shots and leaves good ones mostly alone`() {
        val dark = AutoEnhance.suggest(scene(300, 200, gain = 0.35f)).first
        assertTrue("$dark", dark.exposure > 0.25f)
        val good = AutoEnhance.suggest(scene(300, 200)).first
        assertTrue("$good", abs(good.exposure) < 0.25f)
        val grey = Raster(100, 100).also { for (i in it.pixels.indices) { val v = i % 256; it.pixels[i] = rgb(v, v, v) } }
        val mono = AutoEnhance.suggest(grey).first
        assertEquals(0f, mono.warmth, 0f)
        assertEquals(0f, mono.vibrance, 0f)
    }

    @Test fun `exposure loop settles on target from both sides without oscillating`() {
        for (start in listOf(0.002f, 0.9f)) for (ev in listOf(-1f, 0f, 1f)) {
            val loop = AutoExposureLoop()
            val goal = 0.18f * Math.pow(2.0, ev.toDouble()).toFloat()
            var exposure = 1f
            var steps = 0
            while (steps < 40) {
                val k = loop.step((start * exposure).coerceAtMost(1f), ev)
                if (k == 1f) break
                exposure *= k
                steps++
            }
            assertTrue("start $start ev $ev took $steps", steps < 25)
            assertEquals(goal, start * exposure, goal * 0.15f)
        }
    }
}
