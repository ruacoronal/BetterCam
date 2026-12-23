package com.bettercam.imaging

import org.junit.Assert.assertTrue
import org.junit.Test

class LikenessTest {
    private val photo = scene(480, 360)

    @Test fun `the same view is recognised despite tone and noise`() {
        assertTrue(Likeness.structure(photo, scene(480, 360, noise = 6f, gain = 0.8f, seed = 4)) > 0.9f)
    }

    @Test fun `a turned or differently framed view is not`() {
        assertTrue(Likeness.structure(photo, GeometryOps.turn(photo, 2, false)) < 0.75f)
        assertTrue(Likeness.structure(photo, GeometryOps.crop(photo, 0, 0, 240, 180)) < 0.75f)
    }

    @Test fun `a blank wall never counts as a mismatch`() {
        val wall = Raster(200, 150).also { it.pixels.fill(rgb(180, 170, 160)) }
        assertTrue(Likeness.structure(photo, wall) == 1f)
    }

    @Test fun `a colour cast is noticed`() {
        val cast = photo.copy().also { r -> for (i in r.pixels.indices) { val p = r.pixels[i]; r.pixels[i] = pack(p.red(), p.green(), (p.blue() + 90).coerceAtMost(255)) } }
        assertTrue(Likeness.colour(photo, photo) == 0f)
        assertTrue(Likeness.colour(photo, cast) > 0.12f)
    }
}
