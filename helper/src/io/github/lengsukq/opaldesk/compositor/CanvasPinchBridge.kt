package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent

/**
 * A two-finger gesture owns the whole stream, even when the first finger landed on live app
 * content. Compose cannot take an already-dispatched pointer away from a sibling surface, so
 * the activity offers the event before normal dispatch and sends ACTION_CANCEL on takeover.
 */
internal object CanvasPinchBridge {
    @Volatile
    var handler: CanvasPinchHandler? = null

    fun handle(event: MotionEvent, cancelCurrent: () -> Unit): Boolean =
        handler?.handle(event, cancelCurrent) == true

    fun intercept(event: MotionEvent, dispatch: (MotionEvent) -> Unit): Boolean = handle(event) {
        val cancel = MotionEvent.obtain(event)
        try {
            cancel.action = MotionEvent.ACTION_CANCEL
            dispatch(cancel)
        } finally {
            cancel.recycle()
        }
    }
}

internal class CanvasPinchHandler(
    private val state: CanvasSessionState,
    private val viewport: CanvasViewport,
    private val touchSlop: Float,
) {
    private var capturing = false
    private var lastSpan = 0f
    private var lastX = 0f
    private var lastY = 0f

    fun handle(event: MotionEvent, cancelCurrent: () -> Unit): Boolean {
        if (!capturing) {
            val begins = event.actionMasked == MotionEvent.ACTION_POINTER_DOWN &&
                event.pointerCount == 2 && state.attention == CanvasAttention.READING && !state.cropEditing
            if (!begins) return false
            capturing = true
            state.grabCamera()
            lastSpan = span(event)
            lastX = centroidX(event)
            lastY = centroidY(event)
            // The first pointer belongs to the app until the second one claims the stream.
            cancelCurrent()
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val span = span(event)
                    val x = centroidX(event)
                    val y = centroidY(event)
                    if (lastSpan > touchSlop && span > touchSlop && lastSpan > 0f) {
                        val zoomed = CanvasGeometry.zoomAt(
                            androidx.compose.ui.geometry.Offset(lastX, lastY),
                            state.camera.zoom * span / lastSpan,
                            state.camera, viewport, state.minimumZoom,
                        )
                        state.direct(CanvasGeometry.panBy(zoomed, x - lastX, y - lastY, viewport))
                    }
                    lastSpan = span
                    lastX = x
                    lastY = y
                } else {
                    lastSpan = 0f
                }
            }
            MotionEvent.ACTION_POINTER_UP -> lastSpan = 0f
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> capturing = false
        }
        return true
    }

    private fun span(event: MotionEvent): Float =
        kotlin.math.hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))

    private fun centroidX(event: MotionEvent): Float {
        var sum = 0f
        for (index in 0 until event.pointerCount) sum += event.getX(index)
        return sum / event.pointerCount
    }

    private fun centroidY(event: MotionEvent): Float {
        var sum = 0f
        for (index in 0 until event.pointerCount) sum += event.getY(index)
        return sum / event.pointerCount
    }
}
