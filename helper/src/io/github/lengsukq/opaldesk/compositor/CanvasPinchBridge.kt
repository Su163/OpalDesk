package io.github.lengsukq.opaldesk.compositor

import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.geometry.Offset

/** A native app must receive one CANCEL on pinch takeover and none of the subsequent pointer stream. */
internal object CanvasPinchBridge {
    private val owners = CanvasInputOwners<View, CanvasPinchHandler> { it.claim }

    fun install(root: View, handler: CanvasPinchHandler) = owners.install(root, handler)

    fun remove(root: View, handler: CanvasPinchHandler) = owners.remove(root, handler)

    fun intercept(host: View?, event: MotionEvent, dispatch: (MotionEvent) -> Unit): Boolean {
        val root = host?.rootView ?: return false
        if (owners.drain(root, event.deviceId, event.downTime,
                event.actionMasked == MotionEvent.ACTION_DOWN, event.isTerminal())) return true
        val handler = owners[root] ?: return false
        return handler.handle(event) {
            val cancel = MotionEvent.obtain(event)
            try { cancel.action = MotionEvent.ACTION_CANCEL; dispatch(cancel) }
            finally { cancel.recycle() }
        }
    }
}

internal class CanvasPinchHandler(
    private val state: CanvasSessionState,
    private val viewport: () -> CanvasViewport,
    private val slop: () -> Float,
    private val localPoint: (Offset) -> Offset?,
    private val allowAt: (Offset) -> Boolean,
) {
    private val track = CanvasPinchTrack()
    private var start: Offset? = null
    private var lastViewport: CanvasViewport? = null
    val claim get() = track.claim

    fun handle(event: MotionEvent, cancelCurrent: () -> Unit): Boolean {
        if (event.pointerCount < 1) return false
        val action = event.actionMasked
        val stream = CanvasTouchStream(event.deviceId, event.downTime)
        if (action == MotionEvent.ACTION_DOWN) {
            // Other independent devices (e.g. a mouse click) do not steal/terminate an active pinch.
            if (claim?.deviceId?.let { it != stream.deviceId } == true) return false
            if (!event.isFinger(0) && claim?.deviceId != stream.deviceId) return false
            start = event.point(0)?.takeIf { event.isFinger(0) && allowAt(it) }
            track.down(stream, start != null)
            return false
        }
        if (claim != stream) {
            if (event.isTerminal()) { track.end(stream); return false }
            if (action != MotionEvent.ACTION_POINTER_DOWN || event.pointerCount != 2 ||
                state.attention != CanvasAttention.READING || state.cropEditing ||
                start?.let(allowAt) != true) return false
            val pair = event.pair(eligible = allowAt) ?: return false
            if (!track.take(stream, pair)) return false
            lastViewport = viewport()
            state.grabCamera()
            cancelCurrent()
            return true
        }
        if (event.isTerminal()) {
            track.end(stream)
            start = null
            return true
        }
        if (state.cropEditing || start?.let(allowAt) != true) {
            track.rebase(null)
            return true
        }
        when (action) {
            MotionEvent.ACTION_MOVE -> move(event.pair())
            MotionEvent.ACTION_POINTER_DOWN -> track.rebase(event.pair())
            MotionEvent.ACTION_POINTER_UP -> {
                // Final movement may be coalesced into POINTER_UP. Never apply rejected/canceled palm movement.
                if (event.flags and FLAG_CANCELED == 0) move(event.pair())
                track.rebase(event.pair(excluding = event.actionIndex))
            }
        }
        return true
    }

    private fun move(pair: CanvasPinchPair?) {
        val currentViewport = viewport()
        if (lastViewport != currentViewport) {
            lastViewport = currentViewport
            track.rebase(pair)
            return
        }
        track.move(pair, state.camera, currentViewport, slop(), state.minimumZoom)?.let { state.direct(it) }
    }

    private fun MotionEvent.point(index: Int): Offset? = localPoint(Offset(getX(index), getY(index)))

    private fun MotionEvent.isFinger(index: Int): Boolean {
        val tool = getToolType(index)
        return tool == MotionEvent.TOOL_TYPE_FINGER || (tool == MotionEvent.TOOL_TYPE_UNKNOWN &&
            (isFromSource(InputDevice.SOURCE_TOUCHSCREEN) || isFromSource(InputDevice.SOURCE_TOUCHPAD)))
    }

    private fun MotionEvent.pair(excluding: Int = -1, eligible: ((Offset) -> Boolean)? = null): CanvasPinchPair? {
        val count = pointerCount - if (excluding < 0) 0 else 1
        if (count != 2) return null
        val a = if (excluding == 0) 1 else 0
        val b = if (excluding in 0..1) 2 else 1
        if (!isFinger(a) || !isFinger(b)) return null
        return CanvasPinchPair.of(getPointerId(a), point(a) ?: return null, getPointerId(b), point(b) ?: return null, eligible)
    }

    private companion object {
        // MotionEvent.FLAG_CANCELED is a primitive constant, inlined for Android 11–12.
        const val FLAG_CANCELED = MotionEvent.FLAG_CANCELED
    }
}

private fun MotionEvent.isTerminal() = actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_CANCEL
