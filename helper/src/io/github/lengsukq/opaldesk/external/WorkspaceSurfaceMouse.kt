package io.github.lengsukq.opaldesk.external

import android.os.SystemClock
import android.view.InputDevice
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
    private val reportWindowFocus: (Boolean) -> Unit = {},
    private val pendingAuthority: () -> Any? = { null },
    private val moveTo: (Offset) -> Unit,
) {
    private val contact = WorkspaceMouseContact()
    private val pending = PendingPhoneMousePress()

    private fun geometry(width: Int, height: Int) = PendingPhoneMousePress.Geometry(width, height, bounds())

    private fun obscured(event: MotionEvent): Boolean =
        event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0

    fun handle(event: MotionEvent, width: Int, height: Int, windowFocused: Boolean = true): Boolean {
        pending.expire(SystemClock.uptimeMillis())
        if (pending.active) return handlePending(event, geometry(width, height), windowFocused)
        if (!windowFocused && retainsOutputFocus && event.actionMasked == MotionEvent.ACTION_DOWN && !contact.active) {
            // A fresh physical DOWN itself can cause Android to return focus to Display 0.
            // Do not require pointer.isAvailable yet, and never inject this DOWN until actual focus.
            return stagePress(event, geometry(width, height))
        }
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
        if (obscured(event)) {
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

    private fun stagePress(event: MotionEvent, geometry: PendingPhoneMousePress.Geometry): Boolean {
        if (obscured(event) || event.buttonState != MotionEvent.BUTTON_PRIMARY ||
            !WorkspacePeripheralAccess.followsWorkspace()) return false
        val authority = pendingAuthority() ?: return false
        val deviceIdentity = event.device?.descriptor?.takeIf { it.isNotBlank() } ?: return false
        val position = WorkspaceMousePosition.map(event.x, event.y, geometry.width, geometry.height, geometry.output) ?: return false
        return pending.begin(event.deviceId, event.downTime, SystemClock.uptimeMillis(), authority,
            geometry, position, event.eventTime, deviceIdentity)
    }

    private fun handlePending(event: MotionEvent, geometry: PendingPhoneMousePress.Geometry,
                              windowFocused: Boolean): Boolean {
        val position = if (obscured(event)) null else
            WorkspaceMousePosition.map(event.x, event.y, geometry.width, geometry.height, geometry.output)
        val stillHeld = pending.observe(event.actionMasked, event.deviceId, event.downTime,
            event.buttonState, position, pendingAuthority(), geometry, SystemClock.uptimeMillis())
        if (stillHeld && windowFocused) onWindowFocusChanged(true, geometry.width, geometry.height)
        return true
    }

    fun onWindowFocusChanged(focused: Boolean, width: Int, height: Int) {
        reportWindowFocus(focused)
        if (!focused) {
            pending.clear()
            return
        }
        val press = pending.take(pendingAuthority(), geometry(width, height), SystemClock.uptimeMillis()) ?: return
        if (!pointer.isAvailable() || contact.active || !stillSameMouse(press)) return
        contact.begin(press.deviceId, press.downTime)
        moveTo(press.down)
        pointer.primary(true)
        if (press.latest != press.down) moveTo(press.latest)
    }

    private fun stillSameMouse(press: PendingPhoneMousePress.Press): Boolean {
        val device = InputDevice.getDevice(press.deviceId) ?: return false
        return device.descriptor == press.deviceIdentity &&
            device.supportsSource(InputDevice.SOURCE_MOUSE) &&
            WorkspacePeripheralAccess.externalSource(device.id,device.isVirtual,device.isExternal,device.name,device.sources)
    }

    fun clearPending() { pending.clear() }

    fun rejectDevice() { pending.clear() }

    fun cancelDevice(id: Int) {
        pending.clearDevice(id)
        if (contact.clearDevice(id)) pointer.cancel()
    }

    fun cancel() {
        pending.clear()
        contact.clear()
        pointer.cancel()
    }
}
