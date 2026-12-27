package io.github.lengsukq.opaldesk.compositor

import android.graphics.Matrix
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.input.pointer.RequestDisallowInterceptTouchEvent
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import io.github.lengsukq.opaldesk.input.RectInputMatrix
import kotlin.math.abs

/**
 * The interop filter translates MotionEvent's origin but does not undo ancestor graphics layers.
 * Handle projected tiles before AndroidViewHolder's *unscaled* child hit test: zoomed-in points
 * can be outside those bounds even though Compose correctly hit the visible app.
 * Compose's separate hover/scroll route already receives local coordinates and does not use this.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun CanvasSurfaceInput(modifier: Modifier, relay: CanvasSurfaceInputRelay, target: () -> View?) {
    val disallowIntercept = remember { RequestDisallowInterceptTouchEvent() }
    DisposableEffect(relay) { onDispose { relay.cancel() } }
    Box(modifier.onGloballyPositioned { relay.coordinates = it }
        .pointerInteropFilter(disallowIntercept) { event ->
            val handled = relay.dispatch(target(), event)
            if (event.actionMasked == MotionEvent.ACTION_DOWN && handled) disallowIntercept(true)
            handled
        })
}

/** Screen-space offsets map to the original View; translation was already removed by Compose. */
internal data class CanvasInputInverse(val xx: Float, val xy: Float, val yx: Float, val yy: Float) {
    companion object {
        fun inside(x: Float, y: Float, width: Int, height: Int): Boolean =
            RectInputMatrix.contains(x, y, 0f, 0f, width.toFloat(), height.toFloat())

        fun from(node: LayoutCoordinates): CanvasInputInverse? {
            if (!node.isAttached) return null
            val w = node.size.width
            val h = node.size.height
            return from(w, h, node.localToRoot(Offset.Zero),
                node.localToRoot(Offset(w.toFloat(), 0f)), node.localToRoot(Offset(0f, h.toFloat())))
        }

        fun from(width: Int, height: Int, origin: Offset, endX: Offset, endY: Offset): CanvasInputInverse? {
            if (width <= 0 || height <= 0 || !origin.isFinite || !endX.isFinite || !endY.isFinite) return null
            val x = (endX - origin) / width.toFloat()
            val y = (endY - origin) / height.toFloat()
            val det = x.x * y.y - x.y * y.x
            if (!det.isFinite() || abs(det) < 0.000001f) return null
            return CanvasInputInverse(y.y / det, -y.x / det, -x.y / det, x.x / det)
        }
    }
}

/** AndroidViewHolder can receive the same hit as its interop sibling. Only translated or
 * verified grip events may enter the texture. The one exception to a frozen image is cleanup
 * of an already accepted contact, never a new click. The identity is scoped to one UI call. */
internal class CanvasDispatchGate {
    private var owner: Any? = null
    fun withOwner(event: Any, send: () -> Boolean): Boolean {
        val previous = owner
        owner = event
        return try { send() } finally { owner = previous }
    }
    fun allows(event: Any, contentVisible: Boolean, cancel: Boolean): Boolean =
        owner === event && (contentVisible || cancel)
}

internal fun WindowSurfaceContainerView?.showsCanvasContent(live: Boolean) =
    live && this != null && !isResizeBridgeShowing && resizeBridgeBitmap == null

internal class CanvasSurfaceInputRelay {
    private val gate = CanvasDispatchGate()
    fun sendProjected(view: View, event: MotionEvent): Boolean =
        gate.withOwner(event) { view.dispatchTouchEvent(event) }

    fun accepts(event: MotionEvent, visible: Boolean) =
        gate.allows(event, visible, event.actionMasked == MotionEvent.ACTION_CANCEL)

    var coordinates: LayoutCoordinates? = null
    private val matrix = Matrix()
    private val values = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private var activeView: View? = null
    private var lastTouch: MotionEvent? = null

    val busy: Boolean get() = activeView != null

    fun dispatch(view: View?, event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            val interopCancel = event.source == InputDevice.SOURCE_UNKNOWN && event.deviceId == 0
            return (interopCancel || sameContact(event)) && cancel()
        }
        val touch = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP ||
            action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_DOWN ||
            action == MotionEvent.ACTION_POINTER_UP
        if (action == MotionEvent.ACTION_DOWN || (activeView != null && activeView !== view)) cancel()
        if (view == null) return false
        if (touch && action != MotionEvent.ACTION_DOWN && !sameContact(event)) return false
        val projection = inverse(view) ?: return if (touch) cancel() else false
        values[Matrix.MSCALE_X] = projection.xx
        values[Matrix.MSKEW_X] = projection.xy
        values[Matrix.MSKEW_Y] = projection.yx
        values[Matrix.MSCALE_Y] = projection.yy
        matrix.setValues(values)
        // Copy includes every pointer, historical samples, button/axis values, and the contact ID.
        val local = MotionEvent.obtain(event)
        try {
            local.transform(matrix)
            // Compose can expand a tiny tile's hit target. Margins must not become edge clicks;
            // an admitted drag and its release may legitimately continue outside the content.
            val newHit = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_BUTTON_PRESS ||
                action == MotionEvent.ACTION_HOVER_ENTER || action == MotionEvent.ACTION_HOVER_MOVE ||
                action == MotionEvent.ACTION_SCROLL
            if (newHit && !CanvasInputInverse.inside(local.x, local.y, view.width, view.height)) return false
            if (!touch) return view.dispatchGenericMotionEvent(local)
            val handled = sendProjected(view, local)
            clearLastTouch()
            if (handled && action != MotionEvent.ACTION_UP) {
                activeView = view
                lastTouch = local
            }
            return handled
        } finally {
            if (local !== lastTouch) local.recycle()
        }
    }

    // The projection can disappear mid-gesture (zoom, view replacement, pinch takeover). Use the
    // last delivered local event: a synthetic Compose CANCEL need not retain the original device.
    fun cancel(): Boolean {
        val event = lastTouch ?: return false
        val view = activeView
        activeView = null
        lastTouch = null
        return try {
            event.action = MotionEvent.ACTION_CANCEL
            view != null && sendProjected(view, event)
        } finally { event.recycle() }
    }

    private fun sameContact(event: MotionEvent): Boolean = lastTouch?.let {
        it.downTime == event.downTime && it.deviceId == event.deviceId && it.source == event.source
    } == true

    private fun clearLastTouch() {
        lastTouch?.recycle()
        lastTouch = null
        activeView = null
    }

    private fun inverse(view: View): CanvasInputInverse? {
        val node = coordinates?.takeIf { it.isAttached } ?: return null
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0 || node.size.width != width || node.size.height != height) return null
        // Do not use boundsInRoot(): it gets clipped at the viewport, crop, or screen edge.
        return CanvasInputInverse.from(node)
    }
}

/** A grip tap may pass through only to the same visible pixels as a normal surface tap. */
internal fun WindowSurfaceContainerView?.appliedCanvasGripCrop(
    layoutSize: IntSize, contentHeight: Int, expectedCrop: Int,
): Int? {
    val view = this?.textureView ?: return null
    if (!view.isAvailable || !view.isShown || isResizeBridgeShowing || resizeBridgeBitmap != null ||
        view.width != layoutSize.width || view.height != layoutSize.height) return null
    if (!view.hasCustomTopCropTransform) return 0.takeIf { expectedCrop == 0 }
    return view.lastAppliedCropPx.takeIf { it == expectedCrop && view.lastAppliedCropContentH == contentHeight &&
        view.lastAppliedCropViewH == view.height }
}
