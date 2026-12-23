package com.bettercam.app

import com.bettercam.app.ui.editor.cropFor
import com.bettercam.app.ui.editor.moveCrop
import com.bettercam.imaging.Geometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CropTest {
    private val box = Geometry(left = 0.2f, top = 0.3f, right = 0.7f, bottom = 0.8f)

    @Test fun `moving the box keeps its size and stays inside`() {
        val g = moveCrop(box, 5f, -5f, false, false, false, false)
        assertEquals(0.5f, g.left, 1e-5f); assertEquals(1f, g.right, 1e-5f)
        assertEquals(0f, g.top, 1e-5f); assertEquals(0.5f, g.bottom, 1e-5f)
    }

    @Test fun `an edge never crosses the opposite one`() {
        val g = moveCrop(box, 3f, 3f, left = true, top = true, right = false, bottom = false)
        assertTrue(g.left < g.right && g.top < g.bottom)
        assertEquals(box.right, g.right, 0f); assertEquals(box.bottom, g.bottom, 0f)
    }

    @Test fun `ratio crop has the asked shape and is as large as possible`() {
        for (frame in listOf(4f / 3f, 3f / 4f, 1f)) for (ratio in listOf(1f, 16f / 9f, 9f / 16f, 0.8f)) {
            val g = cropFor(Geometry(), frame, ratio)
            val w = g.right - g.left; val h = g.bottom - g.top
            assertEquals(ratio, w * frame / h, 1e-3f)
            assertEquals(1f, maxOf(w, h), 1e-4f)
        }
    }
}
