package com.bettercam.imaging

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RawTest {
    private val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    /** What a sensor with a red-first pattern would record of [image]. */
    private fun mosaic(image: Raster, neutral: FloatArray, maps: List<GainMap> = emptyList(), shade: (Int, Int) -> Float = { _, _ -> 1f }): RawImage {
        val pattern = intArrayOf(0, 1, 1, 2)
        val data = ShortArray(image.width * image.height) { i ->
            val x = i % image.width
            val y = i / image.width
            val c = pattern[(y and 1) * 2 + (x and 1)]
            val v = ColorMath.linearOf[image.pixels[i] ushr (16 - 8 * c) and 0xFF] * neutral[c] * shade(x, y)
            (64 + v * (1023 - 64)).toInt().toShort()
        }
        return RawImage(image.width, image.height, data, pattern, FloatArray(4) { 64f }, 1023f, neutral, identity, maps)
    }

    private fun undone(v: Int) = toByte(RawDeveloper.tone(ColorMath.linearOf[v]))

    @Test fun `colours come back neutral and true`() {
        val flat = Raster(64, 64).also { it.pixels.fill(rgb(150, 110, 80)) }
        val out = RawDeveloper.develop(mosaic(flat, floatArrayOf(0.5f, 1f, 0.6f)), luma(rgb(undone(150), undone(110), undone(80))))
        val p = out[30, 31]
        assertTrue("got ${p.red()},${p.green()},${p.blue()}", maxDiff(p, rgb(undone(150), undone(110), undone(80))) <= 3)
    }

    @Test fun `edges are clean, without halos or coloured fringes`() {
        // A slanted edge, the hardest thing for a colour filter array.
        val edge = Raster(160, 160)
        for (y in 0 until 160) for (x in 0 until 160) { val v = lerp(50f, 200f, smoothstep(-0.8f, 0.8f, x - 60 - y * 0.3f)).toInt(); edge[x, y] = rgb(v, v, v) }
        val out = RawDeveloper.develop(mosaic(edge, floatArrayOf(0.5f, 1f, 0.6f)), edge.meanLuma())
        val dark = out[10, 80].green()
        val light = out[150, 80].green()
        var fringe = 0
        for (y in 8 until 152) for (x in 8 until 152) {
            val p = out[x, y]
            assertTrue("halo at $x,$y: ${p.green()}", p.green() in dark - 4..light + 4)
            fringe = maxOf(fringe, Math.abs(p.red() - p.green()), Math.abs(p.blue() - p.green()))
        }
        println("RAW fringe $fringe")
        assertTrue("fringe $fringe", fringe < 45)
    }

    @Test fun `lens shading is evened out`() {
        val flat = Raster(80, 60).also { it.pixels.fill(rgb(140, 140, 140)) }
        val map = { top: Int, left: Int -> GainMap(top, left, 2, 2, 1, 2, 1.0, 1.0, 0.0, 0.0, floatArrayOf(1f, 2f)) }
        val raw = mosaic(flat, floatArrayOf(1f, 1f, 1f), listOf(map(0, 0), map(0, 1), map(1, 0), map(1, 1))) { x, _ -> 1f / (1f + (x + 0.5f) / 80) }
        val out = RawDeveloper.develop(raw)
        assertTrue(maxDiff(out[4, 30], out[75, 30]) <= 4)
    }

    @Test fun `a DNG file is read back`() {
        val w = 16
        val h = 12
        val file = dng(w, h)
        val raw = Dng.read(file)
        assertEquals(w, raw.width)
        assertEquals(90, raw.rotation)
        assertEquals(1023f, raw.white)
        assertArrayEquals(intArrayOf(1, 0, 2, 1), raw.pattern)
        assertArrayEquals(floatArrayOf(0.5f, 1f, 0.6f), raw.neutral, 1e-3f)
        for (i in 0 until w * h) assertEquals(100 + i, raw.data[i].toInt())
        // A white object must turn out white.
        for (r in 0..2) assertEquals(1f, raw.toSrgb[r * 3] + raw.toSrgb[r * 3 + 1] + raw.toSrgb[r * 3 + 2], 1e-3f)
    }

    @Test fun `damaged files are refused, not crashed on`() {
        val good = dng(16, 12)
        assertThrows(IOException::class.java) { Dng.read(ByteBuffer.allocate(64)) }
        for (length in listOf(20, 90, 200, good.capacity() - 40)) assertThrows(IOException::class.java) {
            Dng.read(ByteBuffer.allocate(length).also { for (i in 0 until length) it.put(i, good.get(i)) })
        }
    }

    private fun dng(w: Int, h: Int): ByteBuffer {
        val b = ByteBuffer.allocate(1000 + w * h * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0, 'I'.code.toByte()).put(1, 'I'.code.toByte()).putShort(2, 42).putInt(4, 8)
        var extra = 400
        val pixels = 1000
        fun rationals(v: List<Int>): Int { val at = extra; for (x in v) { b.putInt(extra, x).putInt(extra + 4, 1000); extra += 8 }; return at }
        val tags = listOf(
            listOf(256, 4, 1, w), listOf(257, 4, 1, h), listOf(258, 3, 1, 16), listOf(259, 3, 1, 1), listOf(262, 3, 1, 32803), listOf(273, 4, 1, pixels),
            listOf(274, 3, 1, 6), listOf(278, 4, 1, h), listOf(279, 4, 1, w * h * 2), listOf(33422, 1, 4, 0x01020001), listOf(50714, 3, 1, 64), listOf(50717, 4, 1, 1023),
            listOf(50721, 10, 9, rationals(listOf(900, -200, -100, -400, 1300, 100, -50, 200, 600))),
            listOf(50728, 5, 3, rationals(listOf(500, 1000, 600))),
        )
        b.putShort(8, tags.size.toShort())
        tags.forEachIndexed { i, (id, type, n, v) -> val e = 10 + i * 12; b.putShort(e, id.toShort()).putShort(e + 2, type.toShort()).putInt(e + 4, n).putInt(e + 8, v) }
        for (i in 0 until w * h) b.putShort(pixels + i * 2, (100 + i).toShort())
        return b
    }

    @Test fun `instant frames keep the picture and add paper`() {
        val photo = scene(400, 300)
        for (frame in PhotoFrame.entries) {
            val out = InstantFrame.apply(photo, frame)
            if (frame == PhotoFrame.NONE) { assertEquals(photo, out); continue }
            val inner = InstantFrame.window(photo, frame)
            assertEquals(frame.name, inner.width + 2 * Math.round(inner.width * frame.side), out.width)
            // The centre of the window shows the centre of the photo.
            val x = Math.round(inner.width * frame.side) + inner.width / 2
            val y = Math.round(inner.width * frame.top) + inner.height / 2
            assertEquals(frame.name, inner[inner.width / 2, inner.height / 2], out[x, y])
            assertTrue(frame.name, maxDiff(out[1, out.height - 2], pack(frame.paper ushr 16 and 0xFF, frame.paper ushr 8 and 0xFF, frame.paper and 0xFF)) < 12)
        }
    }
}
