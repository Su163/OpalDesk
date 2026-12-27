package io.github.lengsukq.opaldesk.compositor

import android.graphics.Matrix
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/** Only modified native wheel events are intercepted here. Normal app scrolling still belongs to Android. */
internal object CanvasScrollBridge {
    private val owners = CanvasInputOwners<View, CanvasScrollHandler>()
    private val companionPan = ThreadLocal<Boolean>()

    fun install(root: View, handler: CanvasScrollHandler) {
        owners.install(root, handler)
    }

    fun remove(root: View, handler: CanvasScrollHandler) {
        owners.remove(root, handler)
    }

    fun handle(host: View?, event: MotionEvent): Boolean {
        if (!event.isModifiedCanvasWheel()) return false
        return host?.rootView?.let(owners::get)?.handle(event, Offset(event.x, event.y)) == true
    }

    /** Precision capture dispatches directly to a ComposeView. Do not mutate coordinates seen by its children. */
    fun handleViewLocal(target: View, event: MotionEvent): Boolean {
        if (!event.isModifiedCanvasWheel() || !target.isAttachedToWindow) return false
        val handler = owners[target.rootView] ?: return false
        // Map the displacement, not the origin: a Presentation's screen and window origins need not match.
        val points = floatArrayOf(0f, 0f, event.x, event.y)
        val transform = Matrix()
        target.transformMatrixToGlobal(transform)
        transform.mapPoints(points)
        val origin = IntArray(2)
        target.getLocationInWindow(origin)
        return handler.handle(event, Offset(origin[0] + (points[2] - points[0]), origin[1] + (points[3] - points[1])))
    }

    private fun MotionEvent.isModifiedCanvasWheel() = actionMasked == MotionEvent.ACTION_SCROLL && pointerCount > 0 &&
        metaState and (KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON) != 0

    /** Keep the mouse event that apps expect; only a canvas interprets the companion's two-finger scroll as pan. */
    fun <T> fromCompanion(dispatch: () -> T): T {
        val previous = companionPan.get()
        companionPan.set(true)
        return try { dispatch() } finally {
            if (previous == null) companionPan.remove() else companionPan.set(previous)
        }
    }

    fun isCompanionPan(): Boolean = companionPan.get() == true
}

internal class CanvasScrollHandler(
    private val state: CanvasSessionState,
    private val viewport: () -> CanvasViewport,
    private val density: () -> Float,
    private val localPoint: (Offset) -> Offset?,
    private val allowAt: (Offset) -> Boolean,
) {
    fun handle(event: MotionEvent, windowPoint: Offset): Boolean {
        if (state.cropEditing) return false
        val sample = wheelSample(event) ?: return false
        val point = localPoint(windowPoint) ?: return false
        if (!allowAt(point)) return false
        return state.scroll(sample, CanvasWheelTarget.NATIVE_CONTENT, point, viewport(), density())
    }
}

/** The Compose hit path decides if an unmodified wheel hit empty board / overview, not a copy of the app hit-test. */
internal fun Modifier.canvasScrollInput(
    state: CanvasSessionState,
    viewport: CanvasViewport,
    plainWheelPans: Boolean = false,
): Modifier = pointerInput(state, viewport, plainWheelPans) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll || state.cropEditing) continue
            val change = event.changes.firstOrNull { !it.isConsumed &&
                (it.scrollDelta.x != 0f || it.scrollDelta.y != 0f)
            } ?: continue
            val native = event.motionEvent
            val sample = if (native != null) wheelSample(native) ?: continue else {
                // Compose expresses vertical scroll as positive down, unlike Android's native axis.
                CanvasWheelSample(change.scrollDelta.x, -change.scrollDelta.y, false, false, false)
            }
            if (state.scroll(sample, CanvasWheelTarget.CANVAS, change.position, viewport, density, plainWheelPans)) {
                change.consume()
            }
        }
    }
}

private fun wheelSample(event: MotionEvent): CanvasWheelSample? {
    if (event.pointerCount < 1) return null
    val tool = event.getToolType(0)
    val pad = CanvasScrollBridge.isCompanionPan() || event.isFromSource(InputDevice.SOURCE_TOUCHPAD) ||
        tool == MotionEvent.TOOL_TYPE_FINGER
    if (!pad && tool != MotionEvent.TOOL_TYPE_MOUSE && !event.isFromSource(InputDevice.SOURCE_MOUSE)) return null
    return CanvasWheelSample(
        event.getAxisValue(MotionEvent.AXIS_HSCROLL),
        event.getAxisValue(MotionEvent.AXIS_VSCROLL), pad,
        event.metaState and KeyEvent.META_CTRL_ON != 0,
        event.metaState and KeyEvent.META_SHIFT_ON != 0,
    )
}

private fun CanvasSessionState.scroll(
    sample: CanvasWheelSample,
    target: CanvasWheelTarget,
    point: Offset,
    viewport: CanvasViewport,
    density: Float,
    plainWheelPans: Boolean = false,
): Boolean {
    val next = CanvasWheelPolicy.resolve(sample, target, point, camera, viewport, density, minimumZoom,
        plainWheelPans) ?: return false
    direct(next)
    return true
}
