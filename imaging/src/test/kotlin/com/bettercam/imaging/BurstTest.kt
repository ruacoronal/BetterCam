package com.bettercam.imaging

import org.junit.Assert.*
import org.junit.Test

class BurstTest {
    private val shifts = listOf(5.3f to -3.6f, -7.0f to 2.4f, 11.5f to 8.2f, -2.7f to -9.1f, 1.4f to 0.5f, 14.0f to -12.5f, 3.3f to 6.6f)

    @Test fun `eight shaky noisy frames beat one by more than half the noise`() {
        val clean = scene(640, 480)
        val merger = BurstMerger(scene(640, 480, noise = 14f, seed = 100))
        shifts.forEachIndexed { i, (dx, dy) ->
            val used = merger.add(scene(640, 480, dx, dy, noise = 14f, seed = 200L + i))
            assertTrue("frame $i used $used", used > 0.75f)
        }
        val merged = merger.result().toneMap(1f)
        val before = rms(scene(640, 480, noise = 14f, seed = 100), clean, 24)
        val after = rms(merged, clean, 24)
        println("noise rms: single $before, merged $after")
        assertTrue("single $before, merged $after", after < before * 0.45)
    }

    @Test fun `unaligned averaging would be far worse than what we get`() {
        val clean = scene(640, 480)
        val frames = shifts.map { (dx, dy) -> scene(640, 480, dx, dy) }
        val naive = Raster(640, 480)
        for (i in naive.pixels.indices) {
            val g = (frames.sumOf { it.pixels[i].green() } + clean.pixels[i].green()) / (frames.size + 1)
            naive.pixels[i] = rgb(g, g, g)
        }
        val merger = BurstMerger(clean)
        frames.forEach { merger.add(it) }
        val merged = rms(merger.result().toneMap(1f), clean, 24)
        assertTrue("merged $merged naive ${rms(naive, clean, 24)}", merged < 1.6 && rms(naive, clean, 24) > 10)
    }

    @Test fun `a moving object leaves no ghost`() {
        fun withCar(r: Raster, x0: Int) = r.also { for (y in 200 until 280) for (x in x0 until x0 + 90) it[x, y] = rgb(250, 245, 240) }
        val merger = BurstMerger(withCar(scene(640, 480, noise = 6f, seed = 1), 100))
        for (i in 1..5) merger.add(withCar(scene(640, 480, noise = 6f, seed = 1L + i), 100 + i * 60))
        val out = merger.result().toneMap(1f)
        val clean = scene(640, 480)
        var worst = 0.0
        for (i in 2..5) {
            var d = 0.0
            for (y in 215 until 265) for (x in 115 + i * 60 until 175 + i * 60) d += out[x, y].green() - clean[x, y].green()
            worst = maxOf(worst, Math.abs(d / (50 * 60)))
        }
        println("ghost level: $worst / 255")
        assertTrue("ghost $worst", worst < 4)
        assertTrue("car faded: ${out[145, 240].green()}", out[145, 240].green() > 235)
    }

    @Test fun `an unrelated frame is rejected`() {
        val merger = BurstMerger(scene(320, 240))
        val other = Raster(320, 240).also { it.pixels.fill(rgb(255, 0, 255)) }
        merger.add(other)
        assertTrue(rms(merger.result().toneMap(1f), scene(320, 240)) < 1.0)
    }

    @Test fun `an equally bright object of another colour leaves no tint`() {
        fun withBox(x0: Int, c: Int) = scene(640, 480).also { for (y in 200 until 260) for (x in x0 until x0 + 80) it[x, y] = c }
        val merger = BurstMerger(withBox(100, rgb(110, 110, 110)))
        repeat(4) { merger.add(withBox(100, rgb(255, 74, 40))) }
        val p = merger.result().toneMap(1f)[140, 230]
        assertTrue("tinted $p", maxDiff(p, rgb(110, 110, 110)) <= 2)
    }

    @Test fun `local gain is monotone, continuous and never clips the base`() {
        for (gain in listOf(1.2f, 2f, 4f, 8f)) {
            var last = 0f
            for (i in 1..1000) {
                val b = i / 1000f
                val y = b * MergedFrame.localGain(b, gain)
                assertTrue("gain $gain at $b: $y after $last", y >= last - 1e-4f && y - last < 0.02f * gain && y <= 1.0005f)
                last = y
            }
            assertEquals(1f, last, 0.002f)
            assertEquals(gain, MergedFrame.localGain(0.001f, gain), 1e-4f)
        }
    }

    @Test fun `night tone mapping lifts the dark without blowing lamps`() {
        val dark = Raster(400, 300)
        for (y in 0 until 300) for (x in 0 until 400) dark[x, y] = if (x in 180..220 && y in 40..70) rgb(200 + (x % 2) * 30, 190, 150) else rgb(18, 20, 26)
        val merged = BurstMerger(dark).result()
        val gain = merged.autoGain(0.10f, 6f)
        assertTrue("$gain", gain > 4f)
        val out = merged.toneMap(gain)
        assertTrue(out[50, 200].green() > 42)
        assertTrue("lamp texture gone", Math.abs(out[200, 55].red() - out[201, 55].red()) >= 6)
        assertTrue(out[200, 55].blue() < 250)
    }

    @Test fun `sharpest frame is picked as reference`() {
        val sharp = scene(300, 200).lumaPlane(300)
        val soft = GuidedFilter.boxBlur(sharp, 3)
        assertEquals(1, BurstMerger.sharpest(listOf(soft, sharp, soft)))
    }

    @Test fun `twelve megapixel throughput`() {
        val src = scene(4000, 3000)
        fun time(name: String, block: () -> Unit) {
            block()
            val t = System.nanoTime()
            block()
            println("12MP %-12s %d ms".format(name, (System.nanoTime() - t) / 1_000_000))
        }
        val lut = bakeColor(ColorRecipe(), Looks.byId("chrome"), 1f)
        time("lut bake") { bakeColor(ColorRecipe(), Looks.byId("chrome"), 1f) }
        time("lut apply") { lut.apply(src) }
        time("local tone") { LocalTone.apply(src, DetailRecipe(shadows = 0.4f, clarity = 0.2f)) }
        time("finish") { Finish.apply(src, DetailRecipe(grain = 0.3f, halation = 0.4f, vignette = 0.2f)) }
        time("denoise") { Detail.denoise(src, 0.5f) }
        val merger = BurstMerger(src)
        time("merge frame") { merger.add(src) }
    }
}
