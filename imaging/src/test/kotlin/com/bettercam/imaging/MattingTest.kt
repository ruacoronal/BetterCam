package com.bettercam.imaging

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin

class MattingTest {
    private val w = 960
    private val h = 720

    /** A head with thin strands of hair, and its exact opacity. */
    private val truth = Plane(w, h).also { p ->
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - w / 2f
            val dy = y - h / 2f
            val r = hypot(dx, dy)
            val head = 1f - smoothstep(199f, 201f, r)
            // Strands up to 34 pixels long, about 5 wide.
            val turn = atan2(dy, dx) / (2 * PI.toFloat()) * 90f
            val strand = 1f - smoothstep(0.12f, 0.24f, abs(turn - Math.round(turn)))
            val length = 1f - smoothstep(216f, 236f, r + 8f * sin(turn * 2.3f))
            p[x, y] = maxOf(head, strand * length * 0.9f)
        }
    }

    private fun photo(front: Int, back: (Int, Int) -> Int) = Raster(w, h).also { r ->
        for (y in 0 until h) for (x in 0 until w) {
            val a = truth[x, y]
            val b = back(x, y)
            fun c(s: Int) = Math.round((front ushr s and 0xFF) * a + (b ushr s and 0xFF) * (1 - a))
            r[x, y] = pack(c(16), c(8), c(0))
        }
    }

    /** What a segmentation network returns: small, soft and blind to single hairs. */
    private val coarse = Plane(256, 192).also { m ->
        for (y in 0 until 192) for (x in 0 until 256) m[x, y] = 1f - smoothstep(203f, 224f, hypot((x + 0.5f) * 3.75f - w / 2f, (y + 0.5f) * 3.75f - h / 2f))
    }

    private fun error(a: (Int, Int) -> Float): Float {
        var sum = 0f
        var n = 0
        for (y in 0 until h) for (x in 0 until w) {
            if (hypot(x - w / 2f, y - h / 2f) !in 185f..250f) continue
            sum += abs(a(x, y) - truth[x, y])
            n++
        }
        return sum / n
    }

    private val backs: Map<String, (Int, Int) -> Int> = mapOf(
        "sky" to { _, y -> pack(120 + y / 12, 165 + y / 14, 215) },
        "leaves" to { x, y -> val t = (40 * sin(x * 0.11f) * sin(y * 0.13f)).toInt(); pack(70 + t, 130 + t, 60 + t / 2) },
    )

    @Test fun `hair is found that the mask does not contain`() {
        for ((name, back) in backs) {
            val src = photo(pack(52, 34, 26), back)
            val before = error { x, y -> coarse.sample((x + 0.5f) / w, (y + 0.5f) / h) }
            val cut = Matting.cut(src, coarse).plane(src)
            val after = error { x, y -> cut[x, y] }
            println("MATTE $name before=$before after=$after")
            assertTrue("$name: $before -> $after", after < before * 0.45f)
        }
    }

    @Test fun `no trace of the old background stays around the subject`() {
        val back = backs.getValue("sky")
        val src = photo(pack(52, 34, 26), back)
        val out = PortraitBlur.apply(src, coarse, PortraitRecipe(1.4f))
        // The sky is smooth, so its blur looks like the sky itself and the photo should not change at all.
        var sum = 0f
        var n = 0
        for (y in 0 until h) for (x in 0 until w) if (hypot(x - w / 2f, y - h / 2f) in 190f..245f) { sum += maxDiff(src[x, y], out[x, y]); n++ }
        println("HALO ${sum / n}")
        assertTrue("mean change ${sum / n}", sum / n < 9f)
    }

    @Test fun `similar colours fall back to the mask instead of tearing holes`() {
        val src = photo(pack(120, 118, 116)) { x, y -> val t = (12 * sin(x * 0.2f) * sin(y * 0.17f)).toInt(); pack(122 + t, 120 + t, 118 + t) }
        val cut = Matting.cut(src, coarse).plane(src)
        for (y in 0 until h step 5) for (x in 0 until w step 5) {
            val r = hypot(x - w / 2f, y - h / 2f)
            if (r < 170) assertTrue("hole at $x,$y: ${cut[x, y]}", cut[x, y] > 0.97f)
            if (r > 270) assertTrue("ghost at $x,$y: ${cut[x, y]}", cut[x, y] < 0.03f)
        }
    }
}
