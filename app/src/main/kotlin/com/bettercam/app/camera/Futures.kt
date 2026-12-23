package com.bettercam.app.camera

import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** Suspends until a CameraX future is done, and rethrows its failure. */
internal suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { next ->
    addListener({
        try {
            next.resume(get())
        } catch (e: ExecutionException) {
            next.resumeWithException(e.cause ?: e)
        } catch (e: java.util.concurrent.CancellationException) {
            next.cancel(e)
        }
    }, Runnable::run)
    next.invokeOnCancellation { cancel(false) }
}
