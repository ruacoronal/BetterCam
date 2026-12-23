package com.bettercam.app.camera

/**
 * Notices a camera that says it is running but sends no pictures. That happens after a camera service error: the
 * session is reopened, yet nothing asks it for frames, and only a new session brings the viewfinder back.
 * Each try waits twice as long as the one before, so a camera that is truly gone is not hammered.
 */
class FrameWatch(private val firstMs: Long = 5_000, private val longestMs: Long = 40_000) {
    private var since = 0L
    private var patience = firstMs

    /** Starts the wait over: the camera was just opened, paused, or busy with something that may hold frames back. */
    fun rest(now: Long) { since = now }

    /** True when it is time to open the camera again. [lastFrame] is on the same clock as [now]. */
    fun stalled(now: Long, lastFrame: Long): Boolean {
        if (lastFrame > since) {
            since = lastFrame
            patience = firstMs
        }
        if (now - since < patience) return false
        since = now
        patience = minOf(patience * 2, longestMs)
        return true
    }
}
