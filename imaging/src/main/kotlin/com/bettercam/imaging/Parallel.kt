package com.bettercam.imaging

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Splits row loops over all cores. Calls must not be nested. */
object Parallel {
    private val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
    private val counter = AtomicInteger()
    private val pool = Executors.newFixedThreadPool(workers - 1) { task ->
        Thread(task, "bettercam-pixels-${counter.incrementAndGet()}").apply { isDaemon = true }
    }

    /** Runs [body] on `[from, to)` row bands. The calling thread takes part, so it never just waits. */
    fun rows(height: Int, minRows: Int = 16, body: (from: Int, to: Int) -> Unit) {
        val bands = (height / minRows).coerceIn(1, workers * 3)
        if (bands == 1) {
            body(0, height)
            return
        }
        val next = AtomicInteger()
        val error = AtomicReference<Throwable>()
        val drain = {
            while (error.get() == null) {
                val i = next.getAndIncrement()
                if (i >= bands) break
                try {
                    body((height.toLong() * i / bands).toInt(), (height.toLong() * (i + 1) / bands).toInt())
                } catch (t: Throwable) {
                    error.compareAndSet(null, t)
                }
            }
        }
        val helpers = minOf(workers - 1, bands - 1)
        val done = CountDownLatch(helpers)
        repeat(helpers) {
            pool.execute {
                try { drain() } finally { done.countDown() }
            }
        }
        drain()
        done.await()
        error.get()?.let { throw it }
    }
}
