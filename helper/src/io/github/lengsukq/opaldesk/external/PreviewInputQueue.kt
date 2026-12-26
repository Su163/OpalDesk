package io.github.lengsukq.opaldesk.external

import java.util.ArrayDeque

/** Keep ordered pointer edges; only consecutive MOVE samples may replace each other. */
internal class PreviewInputQueue<T>(
    private val execute: (Runnable) -> Unit,
    private val send: (T) -> Boolean,
    private val recycle: (T) -> Unit,
    private val onFailure: () -> Unit,
    private val capacity: Int = 24,
) {
    private data class Sample<T>(val event: T, val move: Boolean)
    private val pending = ArrayDeque<Sample<T>>()
    private var draining = false
    private var closed = false

    @Synchronized fun offer(event: T, move: Boolean) {
        if (closed) { recycle(event); return }
        if (move && pending.peekLast()?.move == true) recycle(pending.removeLast().event)
        if (pending.size >= capacity) {
            recycle(event); fail()
            return
        }
        pending.addLast(Sample(event,move))
        if (!draining) {
            draining = true
            try { execute(Runnable(::drain)) } catch (_: java.util.concurrent.RejectedExecutionException) { fail() }
        }
    }

    private fun drain() {
        while (true) {
            val item = synchronized(this) { pending.pollFirst() ?: run { draining = false; return } }
            val accepted = try { send(item.event) } catch (_: RuntimeException) { false } finally { recycle(item.event) }
            if (!accepted) { fail(); return }
        }
    }

    @Synchronized fun close() {
        closed = true
        while (pending.isNotEmpty()) recycle(pending.removeFirst().event)
    }

    @Synchronized private fun fail() {
        if (closed) return
        close()
        // Never continue a gesture after losing a non-replaceable edge.
        onFailure()
    }
}
