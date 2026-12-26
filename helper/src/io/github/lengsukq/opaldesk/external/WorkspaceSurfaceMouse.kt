package io.github.lengsukq.opaldesk.external

import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus

/** Native generations and authenticated plugin leases occupy different wire namespaces. */
internal data class WorkspaceScene(val displayId: Int, val owner: Long) {
    companion object {
        fun from(state: RemoteStreamStatus): WorkspaceScene? {
            if (!state.hasActiveDesktopCast) return null
            val native = state.nativeDesktopSessionToken
            val projection = state.projectionTrackpadToken
            val owner = when {
                native > 0L && projection == 0L -> -native
                projection > 0L && native == 0L -> projection
                else -> return null
            }
            return WorkspaceScene(state.desktopDisplayId, owner)
        }
    }
}

/** Maps the entire visible pad onto the entire output without capturing the phone's pointer. */
internal object WorkspaceMousePosition {
    fun map(x: Float, y: Float, width: Int, height: Int, out: PhoneOutputSize): Offset? {
        if (!x.isFinite() || !y.isFinite() || width < 2 || height < 2 || out.width < 2 || out.height < 2) return null
        if (x < 0f || y < 0f || x >= width || y >= height) return null
        return Offset(axis(x,width,out.width), axis(y,height,out.height))
    }

    private fun axis(value: Float, size: Int, output: Int) =
        (value / (size - 1)).coerceAtMost(1f) * (output - 1)
}

/** A reused device id or a late packet cannot acquire an old contact. */
internal class WorkspaceMouseContact {
    private var device: Int? = null
    private var downTime = 0L

    val active: Boolean get() = device != null
    fun belongsTo(id: Int): Boolean = device == id
    fun permits(id: Int): Boolean = !active || belongsTo(id)
    fun matches(id: Int, time: Long): Boolean = belongsTo(id) && downTime == time
    fun begin(id: Int, time: Long) { device = id; downTime = time }
    fun clear() { device = null; downTime = 0L }

    fun clearDevice(id: Int): Boolean {
        if (!belongsTo(id)) return false
        clear()
        return true
    }
}

/** Exactly one external mouse owns a drag; the native touchscreen uses its separate path. */
internal class WorkspaceSurfaceMouse(
    private val pointer: AirMouseTarget,
    private val bounds: () -> PhoneOutputSize,
    val retainsOutputFocus: Boolean = false,
    val reportWindowFocus: (Boolean) -> Unit = {},
    private val moveTo: (Offset) -> Unit,
) {
    private val contact = WorkspaceMouseContact()

    fun handle(event: MotionEvent, width: Int, height: Int, windowFocused: Boolean = true): Boolean {
        if (!WorkspacePeripheralAccess.followsWorkspace() || !pointer.isAvailable()) {
            cancel()
            return false
        }
        val action = event.actionMasked
        if (!contact.permits(event.deviceId)) return true
        val tail = action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP
        // Reject stale tails before testing geometry/obscuration: an old UP outside the
        // new viewport must not cancel a replacement contact with this recycled device ID.
        val matched = contact.matches(event.deviceId, event.downTime)
        if (tail && !matched) return true
        // HOVER_EXIT accompanies an ordinary mouse DOWN on some systems and is not a
        // terminal contact event. Moving out of the pad or receiving CANCEL still cancels.
        if (action == MotionEvent.ACTION_HOVER_EXIT) return true
        if (action == MotionEvent.ACTION_CANCEL) {
            if (!contact.active || matched) cancel()
            return true
        }
        if (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) {
            return true // Companion events must not end the actual DOWN/UP sequence.
        }
        if (!windowFocused && (!retainsOutputFocus ||
                !WorkspaceFocusHandoff.eventAllowed(true, action, matched))) return false
        if (event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0) {
            cancel()
            return true
        }
        val pos = WorkspaceMousePosition.map(event.x, event.y, width, height, bounds())
        if (pos == null) { cancel(); return true }
        when (action) {
            MotionEvent.ACTION_HOVER_MOVE -> if (!contact.active) moveTo(pos)
            MotionEvent.ACTION_DOWN -> {
                if (contact.active) cancel()
                when (event.buttonState) {
                    MotionEvent.BUTTON_PRIMARY -> {
                        contact.begin(event.deviceId, event.downTime)
                        moveTo(pos)
                        pointer.primary(true)
                    }
                    MotionEvent.BUTTON_SECONDARY -> { moveTo(pos); pointer.secondary() }
                    else -> return false
                }
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                moveTo(pos)
                if (action == MotionEvent.ACTION_UP) { pointer.primary(false); contact.clear() }
            }
            MotionEvent.ACTION_SCROLL -> if (!contact.active) {
                moveTo(pos)
                pointer.scroll(event.getAxisValue(MotionEvent.AXIS_HSCROLL), event.getAxisValue(MotionEvent.AXIS_VSCROLL))
            }
            else -> return false
        }
        return true
    }

    fun cancelDevice(id: Int) { if (contact.clearDevice(id)) pointer.cancel() }

    fun cancel() { contact.clear(); pointer.cancel() }
}
