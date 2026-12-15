package io.github.lengsukq.opaldesk.extensions.carplay

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Incoming and outgoing RFCOMM may race. One failed path is not a failed connection. */
internal class RfcommRace<T : AutoCloseable> {
    private val result = CompletableFuture<T>()
    private val remaining = AtomicInteger(2)

    val finished get() = result.isDone

    fun connected(socket: T) {
        if (!result.complete(socket)) runCatching { socket.close() }
    }

    fun failed(error: Throwable) {
        if (remaining.decrementAndGet() == 0) result.completeExceptionally(error)
    }

    fun await(timeout: Long, unit: TimeUnit): T = try {
        result.get(timeout, unit)
    } finally {
        // A socket arriving after a timeout or a cancellation must not be retained.
        result.cancel(false)
    }
}
