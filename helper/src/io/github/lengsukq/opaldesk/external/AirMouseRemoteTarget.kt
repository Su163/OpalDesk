package io.github.lengsukq.opaldesk.external

import android.os.IBinder
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

internal data class AirMousePacket(val action: Int, val x: Float, val y: Float,
    val h: Float = 0f, val v: Float = 0f, val buttons: Int = 0)

/** Latest positions can replace each other; button edges are ordered barriers. */
internal class AirMousePacketQueue {
    private val items = ArrayDeque<AirMousePacket>()
    fun offer(packet: AirMousePacket): Boolean {
        val last = items.lastOrNull()
        if (last != null && last.action == packet.action && last.buttons == packet.buttons) {
            if (packet.action == MotionEvent.ACTION_MOVE || packet.action == MotionEvent.ACTION_HOVER_MOVE) {
                items.removeLast()
            } else if (packet.action == MotionEvent.ACTION_SCROLL) {
                items.removeLast()
                items.addLast(packet.copy(h = (last.h+packet.h).coerceIn(-12f,12f),
                    v = (last.v+packet.v).coerceIn(-12f,12f)))
                return true
            }
        }
        if (items.size >= 32) return false
        items.addLast(packet)
        return true
    }
    fun poll(): AirMousePacket? = items.removeFirstOrNull()
    fun isEmpty(): Boolean = items.isEmpty()
    fun cancel(packet: AirMousePacket) {
        items.clear()
        cancelBeforePending(packet)
    }

    /** A rejected contact cannot poison the next independent gesture already queued. */
    fun cancelBeforePending(packet: AirMousePacket) {
        items.addFirst(packet.copy(action = MotionEvent.ACTION_CANCEL, h = 0f, v = 0f, buttons = 0))
    }
}

/** Scoped DOWN can be refused while another controller owns the remote display. */
internal class AirMouseContactAdmission(private val scoped: Boolean) {
    private var admitted = false
    val hasContact: Boolean get() = admitted

    fun allows(action: Int): Boolean = !scoped || when (action) {
        MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> admitted
        else -> true
    }

    /** Called for a packet actually attempted against this owner. Returns whether to cancel it. */
    fun complete(action: Int, accepted: Boolean): Boolean = when (action) {
        MotionEvent.ACTION_DOWN -> { admitted = accepted; !accepted }
        MotionEvent.ACTION_MOVE -> {
            if (!accepted) admitted = false
            !accepted
        }
        MotionEvent.ACTION_UP -> { admitted = false; !accepted }
        MotionEvent.ACTION_CANCEL -> { admitted = false; false }
        else -> false
    }

    fun reset() { admitted = false }
}

/** Bounded stream for one foreground controller. Button barriers are never merged with movement. */
internal class AirMouseRemoteTarget(
    private val displayId: Int,
    private val service: IBinder?,
    private val validSession: () -> Boolean,
    private val bounds: () -> Pair<Int,Int>,
    private val cursor: () -> Offset,
    private val updateCursor: (Offset) -> Unit,
    private val sceneOwner: Long = 0L,
    private val maySubmit: () -> Boolean = { true },
    private val sourceFocusLost: () -> Boolean = { false },
) : AirMouseTarget {
    private val queue = AirMousePacketQueue()
    private val admission = AirMouseContactAdmission(sceneOwner != 0L)
    private val ownerToken = SystemClock.elapsedRealtimeNanos().coerceAtLeast(1L)
    private var draining = false
    private var generation = 0L
    private var submitted = false
    private var primary = false
    @Volatile private var healthy = true
    private fun isCurrent() = BridgeClient.isCurrentBinderFast(service) && validSession()
    override fun isAvailable() = healthy && isCurrent() && (sceneOwner == 0L || maySubmit())

    fun hasPendingContact(): Boolean = synchronized(this) {
        draining || admission.hasContact
    }

    override fun move(dx: Float, dy: Float) {
        if (!isAvailable()) return
        val (w,h) = bounds()
        val current = cursor()
        val (x,y) = ExternalTrackpadPolicy.clampCursorPosition(current.x+dx,current.y+dy,w,h)
        moveTo(Offset(x, y))
    }

    fun moveTo(position: Offset) {
        if (!isAvailable()) return
        updateCursor(position)
        enqueue(AirMousePacket(if (primary) MotionEvent.ACTION_MOVE else MotionEvent.ACTION_HOVER_MOVE,
            position.x,position.y,buttons = if (primary) MotionEvent.BUTTON_PRIMARY else 0))
    }

    override fun primary(down: Boolean) {
        if (!isAvailable() || primary == down) return
        primary = down
        val p = cursor()
        enqueue(AirMousePacket(if (down) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP,p.x,p.y,
            buttons = if (down) MotionEvent.BUTTON_PRIMARY else 0))
    }

    override fun secondary() {
        if (!isAvailable() || primary) return
        val p = cursor()
        enqueue(AirMousePacket(MotionEvent.ACTION_DOWN,p.x,p.y,buttons = MotionEvent.BUTTON_SECONDARY))
        enqueue(AirMousePacket(MotionEvent.ACTION_UP,p.x,p.y))
    }

    override fun scroll(h: Float, v: Float) {
        if (!isAvailable() || primary) return
        val p = cursor()
        enqueue(AirMousePacket(MotionEvent.ACTION_SCROLL,p.x,p.y,h,v))
    }

    override fun cancel() {
        primary = false
        val p = cursor()
        synchronized(this) {
            if (!submitted) return
            submitted = false
            generation++
            draining = false
            admission.reset()
            queue.cancel(AirMousePacket(MotionEvent.ACTION_CANCEL,p.x,p.y))
            scheduleLocked()
        }
    }

    private fun enqueue(packet: AirMousePacket) = synchronized(this) {
        if (!healthy) return@synchronized
        submitted = true
        if (!queue.offer(packet)) {
            if (sceneOwner == 0L) healthy = false
            queue.cancel(packet)
        }
        scheduleLocked()
    }

    private fun scheduleLocked() {
        if (draining) return
        draining = true
        val epoch = generation
        BridgeClient.inputExec.execute {
            val packet = synchronized(this) {
                if (epoch != generation) return@execute
                val next = queue.poll() ?: run { draining = false; return@execute }
                if (!admission.allows(next.action)) {
                    draining = false
                    if (!queue.isEmpty()) scheduleLocked()
                    return@execute
                }
                next
            }
            val binder = service
            val lostFocus = sceneOwner != 0L && sourceFocusLost()
            val authorized = packet.action == MotionEvent.ACTION_CANCEL ||
                (maySubmit() && WorkspaceFocusHandoff.packetAllowed(lostFocus, packet.action))
            val ok = authorized && binder != null && isCurrent() && BridgeClient.transact(binder, BridgeProtocol.Tx.INJECT_REMOTE_TRACKPAD,
                    oneway = false, writeArgs = {
                        it.writeInt(packet.action)
                        it.writeFloat(packet.x); it.writeFloat(packet.y)
                        it.writeFloat(packet.h); it.writeFloat(packet.v)
                        it.writeInt(packet.buttons)
                        it.writeInt(displayId)
                        it.writeLong(ownerToken)
                        if (sceneOwner != 0L) {
                            it.writeLong(sceneOwner)
                            it.writeInt(if (lostFocus) 1 else 0)
                        }
                    }) { it.readInt() != 0 } == true
            synchronized(this) {
                if (epoch != generation) return@synchronized
                draining = false
                // CANCEL is authenticated by the daemon's original gesture token. Another
                // controller's contact remains intact even when acquisition was refused.
                if (admission.complete(packet.action, ok)) {
                    if (sceneOwner == 0L) { healthy = false; queue.cancel(packet) }
                    else if (!authorized) queue.cancel(packet) // Revoked permission invalidates all pending input.
                    else queue.cancelBeforePending(packet)
                } else if (sceneOwner != 0L && !authorized) {
                    queue.cancel(packet)
                }
                // Yield to already queued non-air input work between packets.
                if (!queue.isEmpty()) scheduleLocked()
            }
        }
    }
}
