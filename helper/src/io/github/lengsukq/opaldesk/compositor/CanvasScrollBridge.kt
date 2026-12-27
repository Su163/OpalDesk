package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import kotlin.math.exp

/** Mouse-wheel / touchpad zoom over live app content; unmodified wheel remains an app event. */
internal object CanvasScrollBridge {
    @Volatile
    var handler: ((MotionEvent) -> Boolean)? = null

    fun handle(event: MotionEvent): Boolean = handler?.invoke(event) == true
}

internal class CanvasScrollHandler(
    private val state: CanvasSessionState,
    private val viewport: CanvasViewport,
) {
    fun handle(event: MotionEvent): Boolean {
        if (state.cropEditing || event.actionMasked != MotionEvent.ACTION_SCROLL) return false
        val ctrl = event.metaState and KeyEvent.META_CTRL_ON != 0
        val shift = event.metaState and KeyEvent.META_SHIFT_ON != 0
        if (!ctrl && !shift) return false
        val delta = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        if (!delta.isFinite() || delta == 0f) return false
        state.grabCamera()
        val current = state.camera
        val next = if (ctrl) {
            CanvasGeometry.zoomAt(Offset(event.x, event.y), current.zoom * exp(delta * .13f), current,
                viewport, state.minimumZoom)
        } else {
            CanvasGeometry.panBy(current, delta * 48f, 0f, viewport)
        }
        state.direct(next)
        return true
    }
}
