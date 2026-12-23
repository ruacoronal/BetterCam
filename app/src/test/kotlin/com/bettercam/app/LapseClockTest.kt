package com.bettercam.app

import com.bettercam.app.gl.LapseClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LapseClockTest {
    private val frame = 1_000_000_000L / 30

    @Test fun `a minute at 15x becomes four seconds of 30 fps video`() {
        val clock = LapseClock(15)
        val stamps = (0L..1800L).mapNotNull { clock.stamp(5_000_000_000L + it * frame) }
        assertEquals(5_000_000_000L, stamps.first())
        assertEquals(4.0, (stamps.last() - stamps.first()) / 1e9, 0.05)
        assertTrue(stamps.size in 112..121)
        assertTrue(stamps.zipWithNext().all { (a, b) -> b - a >= frame })
    }

    @Test fun `a pause leaves no gap`() {
        val clock = LapseClock(5)
        val before = (0L until 300L).mapNotNull { clock.stamp(it * frame) }.last()
        clock.paused = true
        for (i in 300L until 3000L) assertNull(clock.stamp(i * frame))
        clock.paused = false
        val after = (3000L until 3010L).firstNotNullOf { clock.stamp(it * frame) }
        assertTrue(after - before in frame..3 * frame)
    }
}
