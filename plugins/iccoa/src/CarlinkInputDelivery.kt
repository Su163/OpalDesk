package io.github.lengsukq.opaldesk.extensions.iccoa

import java.io.Closeable
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal sealed interface CarlinkInput {
    data class Touch(val value: CarlinkWireTouch) : CarlinkInput
    data class Key(val value: Int) : CarlinkInput
    data object Cancel : CarlinkInput
}
internal data class TimedCarlinkInput(val command: CarlinkInput, val receivedAt: Long)
internal enum class InputEnqueue { ACCEPTED, COALESCED, DROPPED, OVERFLOW }

/** Ordered edges are never coalesced. Overload cancels the contact, not a synthetic tap. */
internal class CarlinkInputBuffer(private val capacity: Int = 48) {
    private val values = ArrayDeque<TimedCarlinkInput>()
    private var awaitDown = false

    init { require(capacity >= 2) }

    fun push(command: CarlinkInput, now: Long): InputEnqueue {
        val event = (command as? CarlinkInput.Touch)?.value?.points
        if (event?.action == 0) awaitDown = false
        if (event != null && awaitDown) return InputEnqueue.DROPPED
        val tail = (values.peekLast()?.command as? CarlinkInput.Touch)?.value?.points
        if (event?.action == 2 && tail?.action == 2 && (event.x2 >= 0) == (tail.x2 >= 0)) {
            values.removeLast()
            values.addLast(TimedCarlinkInput(command, now))
            return InputEnqueue.COALESCED
        }
        if (values.size >= capacity) {
            if (command is CarlinkInput.Key) return InputEnqueue.DROPPED
            values.clear()
            values.addLast(TimedCarlinkInput(CarlinkInput.Cancel, now))
            awaitDown = event?.action != 0
            if (!awaitDown) values.addLast(TimedCarlinkInput(command, now))
            return InputEnqueue.OVERFLOW
        }
        values.addLast(TimedCarlinkInput(command, now))
        if (command == CarlinkInput.Cancel) awaitDown = true
        return InputEnqueue.ACCEPTED
    }

    fun reset() {
        values.clear()
        awaitDown = true
    }
    fun poll(): TimedCarlinkInput? = values.pollFirst()
}

/** Independent serialized input lane. Video/control/RTSP processing cannot delay parsing of UP. */
internal class CarlinkInputDelivery(
    private val deliver: (CarlinkInput) -> Unit,
    private val failure: () -> Unit,
    private val report: (String) -> Unit,
) : Closeable {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "ICCOA-input") }
    private val lock = Any()
    private val deliveryGate = Any()
    private var generation = 0L
    private val buffer = CarlinkInputBuffer()
    private var draining = false
    private var closed = false
    private var down = 0; private var up = 0; private var move = 0; private var cancel = 0
    private var bad = 0; private var coalesced = 0; private var dropped = 0
    private var waitingMs = 0; private var durationMs = 0
    private var changed = false
    private val rawDiagnostics = CarlinkRawDiagnostics()
    private val observedBases = linkedSetOf<String>()
    private val pendingBases = ArrayDeque<String>()

    private fun bump(value: Int) = (value + 1).coerceAtMost(999999)
    private fun millis(ns: Long) = TimeUnit.NANOSECONDS.toMillis(ns).coerceIn(0L,99999L).toInt()

    fun enqueue(command: CarlinkInput) = synchronized(lock) {
        if (closed) return@synchronized
        changed = true
        when (command) {
            is CarlinkInput.Touch -> when (command.value.points.action) {
                0 -> down = bump(down)
                1 -> up = bump(up)
                2 -> move = bump(move)
                else -> Unit
            }
            CarlinkInput.Cancel -> { cancel = bump(cancel); rawDiagnostics.cancelGesture() }
            is CarlinkInput.Key -> Unit
        }
        when (buffer.push(command,System.nanoTime())) {
            InputEnqueue.COALESCED -> coalesced = bump(coalesced)
            InputEnqueue.DROPPED, InputEnqueue.OVERFLOW -> dropped = bump(dropped)
            InputEnqueue.ACCEPTED -> Unit
        }
        if (!draining) {
            draining = true
            worker.execute(::drain)
        }
    }

    private fun drain() {
        try {
            while (true) {
                val (item, epoch) = synchronized(lock) {
                    val next = buffer.poll() ?: run { draining=false; return }
                    next to generation
                }
                synchronized(deliveryGate) {
                    if (synchronized(lock) { !closed && generation == epoch }) {
                        val start = System.nanoTime()
                        // Host-side durations, not receiver rendering latency.
                        deliver(item.command)
                        synchronized(lock) {
                            waitingMs = maxOf(waitingMs,millis(start-item.receivedAt))
                            durationMs = maxOf(durationMs,millis(System.nanoTime()-start))
                            changed = true
                        }
                    }
                }
            }
        } catch (_: Exception) {
            synchronized(lock) { buffer.reset(); draining=false }
            failure()
        }
    }

    fun invalidPacket() = synchronized(lock) { bad=bump(bad); changed=true; rawDiagnostics.cancelGesture() }
    fun observeRaw(wire: CarlinkWireTouch, video: IccoaVideoConfig) = synchronized(lock) {
        if (!closed) rawDiagnostics.accept(wire,video,System.nanoTime())
    }
    fun reset() = synchronized(deliveryGate) {
        synchronized(lock) { generation++; buffer.reset(); rawDiagnostics.cancelGesture() }
    }

    /** Bounded dimension-only evidence: no contact positions or receiver identifiers. */
    fun observeBasis(width: Int, height: Int, video: IccoaVideoConfig) = synchronized(lock) {
        if (width !in 0..8192 || height !in 0..8192 || observedBases.size >= 4) return@synchronized
        val value = "iccoa_basis sw$width sh$height vw${video.width} vh${video.height}"
        if (observedBases.add(value)) pendingBases.add(value)
    }

    fun report() {
        val summaries = synchronized(lock) {
            val values = pendingBases.toMutableList()
            pendingBases.clear()
            rawDiagnostics.summary()?.let(values::add)
            if (changed) {
                changed=false
                values.add("iccoa_input d$down u$up m$move c$cancel bad$bad coal$coalesced drop$dropped wait$waitingMs ms$durationMs")
            }
            values
        }
        summaries.forEach(report)
    }

    override fun close() {
        synchronized(lock) { closed=true; generation++; buffer.reset(); rawDiagnostics.cancelGesture() }
        worker.shutdownNow()
    }
}
