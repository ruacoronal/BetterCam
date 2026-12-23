package com.bettercam.app

import com.bettercam.app.camera.FrameWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FrameWatchTest {
    private fun FrameWatch.alarms(times: LongProgression, lastFrame: (Long) -> Long) = times.filter { stalled(it, lastFrame(it)) }

    @Test fun `a running camera is left alone`() {
        val watch = FrameWatch().apply { rest(1_000) }
        assertEquals(emptyList<Long>(), watch.alarms(2_000L..120_000L step 1_000) { it - 30 })
    }

    @Test fun `a silent camera is opened again, less and less often`() {
        val watch = FrameWatch().apply { rest(0) }
        assertEquals(listOf(5_000L, 15_000L, 35_000L, 75_000L, 115_000L), watch.alarms(1_000L..120_000L step 1_000) { 0 })
    }

    @Test fun `frames that stop later raise the alarm too, and coming back restores the patience`() {
        val watch = FrameWatch().apply { rest(0) }
        assertEquals(listOf(15_000L, 35_000L), watch.alarms(1_000L..36_000L step 1_000) { if (it < 20_000) minOf(it, 10_000) else minOf(it, 30_000) })
    }

    @Test fun `resting starts the wait over`() {
        val watch = FrameWatch().apply { rest(0) }
        for (t in 1_000L..30_000L step 1_000) watch.rest(t)
        assertFalse(watch.stalled(34_000, 500))
    }
}
