package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.external.AirMouseDispatchScope
import io.github.lengsukq.opaldesk.injectNativeWindowMotionOneway
import io.github.lengsukq.opaldesk.input.WindowMouseLifecycleDiagnostics
import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/** Android can cancel a physical mouse drag at the Activity without dispatching to its TextureView. */
internal class DesktopMouseCancelRelay {
    private val pending = DesktopMouseCancelContact<NativeAdmission>()

    private class NativeAdmission(
        val window: CompositorWindow,
        val grant: DesktopRenderGrant,
        val cancel: (MotionEvent) -> Unit,
    ) {
        fun matches(target: CompositorWindow, currentGrant: DesktopRenderGrant?): Boolean =
            grant === currentGrant && window.windowId == target.windowId && window.displayId == target.displayId &&
                window.displayUniqueId == target.displayUniqueId && window.taskId == target.taskId &&
                window.contentWidth == target.contentWidth && window.contentHeight == target.contentHeight
    }

    fun dispatch(event: MotionEvent?, deliver: () -> Boolean): Boolean {
        val action = event?.actionMasked ?: return deliver()
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) return deliver()
        val contact = event.physicalMouseContact() ?: return deliver()
        if (action == MotionEvent.ACTION_DOWN) pending.clear()
        val previous = current.get()
        current.set(this)
        val handled = try {
            deliver()
        } finally {
            if (previous == null) current.remove() else current.set(previous)
        }
        return when (action) {
            MotionEvent.ACTION_CANCEL -> {
                val fallback = pending.take(contact) ?: return handled
                fallback.cancel(event)
                true
            }
            MotionEvent.ACTION_UP -> {
                pending.take(contact)
                handled
            }
            else -> handled
        }
    }

    companion object {
        private val current = ThreadLocal<DesktopMouseCancelRelay>()

        private fun MotionEvent.physicalMouseContact(): WindowContactSequence.Contact? =
            if (deviceId > 0 && isMouseMotionEvent(this) && device?.isVirtual != true && !AirMouseDispatchScope.active) {
                WindowContactSequence.Contact(downTime, deviceId, source)
            } else null

        fun forward(window: CompositorWindow, event: MotionEvent, width: Int, height: Int, crop: Int) {
            val relay = current.get()
            val contact = relay?.let { event.physicalMouseContact() }
            if (relay == null || contact == null) {
                BridgeClient.injectNativeWindowMotionOneway(window, event, width, height, crop)
                return
            }
            val grant = DesktopSessionCoordinator.commandGrant()
            if (event.actionMasked == MotionEvent.ACTION_DOWN && grant != null) {
                val x = event.x
                val y = event.y
                val admission = NativeAdmission(window, grant) { terminal ->
                    val copy = MotionEvent.obtain(terminal)
                    try {
                        copy.setLocation(x, y)
                        WindowMouseLifecycleDiagnostics.route(copy, window.windowId, window.displayId, "host-cancel-fallback")
                        // Cancel the admitted window, never a newly focused or restored task.
                        BridgeClient.injectNativeWindowMotionOneway(window, copy, width, height, crop, expectedGrant = grant)
                    } finally {
                        copy.recycle()
                    }
                }
                relay.pending.begin(contact, admission)
            } else if (relay.pending.owns(contact)) {
                // A stale child cannot retire a different window's admission or
                // receive its terminal edge. Leave the old admission for the host.
                if (relay.pending.take(contact) { it.matches(window, grant) } == null) return
            }
            BridgeClient.injectNativeWindowMotionOneway(window, event, width, height, crop, expectedGrant = grant)
        }
    }
}

internal class DesktopMouseCancelContact<T> {
    private var pending: Pair<WindowContactSequence.Contact, T>? = null

    fun begin(contact: WindowContactSequence.Contact, target: T) {
        pending = contact to target
    }

    fun owns(contact: WindowContactSequence.Contact): Boolean = pending?.first == contact

    fun take(contact: WindowContactSequence.Contact, acceptsTarget: (T) -> Boolean = { true }): T? {
        val (owner, target) = pending ?: return null
        if (owner != contact || !acceptsTarget(target)) return null
        clear()
        return target
    }

    fun clear() {
        pending = null
    }
}
