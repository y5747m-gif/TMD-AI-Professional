package com.handmotion.ai.util

import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Await a Guava [ListenableFuture] from coroutines (no extra dependency). */
suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { cont ->
    addListener(
        {
            try {
                @Suppress("UNCHECKED_CAST")
                cont.resume(get() as T)
            } catch (e: Exception) {
                if (e is InterruptedException) cont.resumeWithException(e)
                else cont.resumeWithException(e)
            }
        },
        Executor { it.run() }
    )
    cont.invokeOnCancellation { cancel(false) }
}

/** Clamp helper. */
fun Double.clamp(min: Double, max: Double): Double = coerceIn(min, max)
