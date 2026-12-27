package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.LayoutCoordinates
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.OpalWindowPinStore
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.roundToInt

internal val LocalWindowVisualGeometry = staticCompositionLocalOf<WindowVisualGeometryRegistry?> { null }

/** One instance per workspace host. Coordinates are read on demand, including the live GPU layer matrix. */
internal class WindowVisualGeometryRegistry {
    private val nodes = mutableMapOf<Int, LayoutCoordinates>()
    private data class Content(val layout: LayoutCoordinates, val gripSurface: (CompositorWindow) -> CanvasGripSurface?)
    private val contentNodes = mutableMapOf<Int, Content>()
    var canvasOrigin = Offset.Zero
    var canvasProjectionActive = false

    fun update(id: Int, coordinates: LayoutCoordinates) { nodes[id] = coordinates }
    fun remove(id: Int) { nodes.remove(id); contentNodes.remove(id) }
    fun updateContent(id: Int, coordinates: LayoutCoordinates, gripSurface: (CompositorWindow) -> CanvasGripSurface? = { null }) {
        contentNodes[id] = Content(coordinates, gripSurface)
    }

    /** A tap on the DeX grip still belongs to the visible app. Do not synthesize input in fit margins. */
    fun canvasGripHit(target: CompositorWindow, root: Offset, visible: List<CompositorWindow>): CanvasGripHit? {
        if (!canvasProjectionActive) return null
        val content = contentNodes[target.windowId] ?: return null
        val node = content.layout.takeIf { it.isAttached } ?: return null
        if (!node.boundsInRoot().contains(root) || node.size.width <= 0 || node.size.height <= 0) return null
        val local = node.localPositionOf(node.findRootCoordinates(), root)
        if (!CanvasInputInverse.inside(local.x, local.y, node.size.width, node.size.height) ||
            isOccluded(target, local.x, local.y, visible, contentHeaderPx = 0)) return null
        val surface = content.gripSurface(target) ?: return null
        val inverse = CanvasInputInverse.from(node) ?: return null
        return CanvasGripHit(local, node.size.width, node.size.height, inverse, surface)
    }

    /** Use settled renderer geometry, never an estimated header height or animated logical frame. */
    fun directInputBounds(window: CompositorWindow): WindowRect? {
        if (!isSettledForDirectInput(window)) return null
        val node = contentNodes[window.windowId]?.layout?.takeIf { it.isAttached } ?: return null
        val a = node.localToRoot(Offset.Zero)
        val b = node.localToRoot(Offset(node.size.width.toFloat(), node.size.height.toFloat()))
        if (!a.x.isFinite() || !a.y.isFinite() || !b.x.isFinite() || !b.y.isFinite() ||
            kotlin.math.abs(b.x - a.x - node.size.width) > 1f || kotlin.math.abs(b.y - a.y - node.size.height) > 1f) return null
        return WindowRect(a.x.roundToInt(), a.y.roundToInt(), b.x.roundToInt(), b.y.roundToInt()).takeUnless { it.isEmpty }
    }

    fun isSettledForDirectInput(window: CompositorWindow): Boolean {
        if (canvasOrigin != Offset.Zero || WindowCloseMotion.token(window.windowId) != null) return false
        val outer = bounds(window.windowId) ?: return false
        val f = window.frame
        return kotlin.math.abs(outer.left - f.left) <= 1f && kotlin.math.abs(outer.top - f.top) <= 1f &&
            kotlin.math.abs(outer.right - f.right) <= 1f && kotlin.math.abs(outer.bottom - f.bottom) <= 1f
    }

    private fun coordinates(id: Int) = nodes[id]?.takeIf { it.isAttached }

    fun bounds(id: Int): Rect? {
        val node = coordinates(id) ?: return null
        val a = node.localToRoot(Offset.Zero)
        val b = node.localToRoot(Offset(node.size.width.toFloat(), node.size.height.toFloat()))
        if (!a.x.isFinite() || !a.y.isFinite() || !b.x.isFinite() || !b.y.isFinite()) return null
        return Rect(minOf(a.x,b.x), minOf(a.y,b.y), maxOf(a.x,b.x), maxOf(a.y,b.y))
    }

    fun frameOrLogical(window: CompositorWindow): WindowRect =
        bounds(window.windowId)?.let {
            WindowRect((it.left - canvasOrigin.x).roundToInt(), (it.top - canvasOrigin.y).roundToInt(),
                (it.right - canvasOrigin.x).roundToInt(), (it.bottom - canvasOrigin.y).roundToInt())
        }
            ?: window.frame

    fun dragFrameOrLogical(window: CompositorWindow): WindowRect = frameOrLogical(window).takeIf {
        it.width >= 220 && it.height >= 220
    } ?: window.frame

    fun isOccluded(target: CompositorWindow, localX: Float, localY: Float, visible: List<CompositorWindow>,
        contentHeaderPx: Int? = null): Boolean {
        if (!localX.isFinite() || !localY.isFinite()) return true
        val id = target.windowId
        // Surface events are in source-local pixels. A normal (unpinned) canvas window
        // can be cropped just as a pinned one can be letterboxed. Project from the layer
        // where the point was measured; the outer frame does not include the crop matrix.
        val contentPoint = contentHeaderPx?.let { header ->
            (contentNodes[id]?.layout).project(Offset(localX, localY - header))
        }
        val point = contentPoint ?: run {
            if (contentHeaderPx != null && contentProjectionRequired(target)) return true
            coordinates(id).project(Offset(localX, localY))
        }
        if (point == null) {
            if (canvasProjectionActive) return true
            return CompositorGeometry.isPointOccludedByHigherWindow(
                target, target.frame.left + localX, target.frame.top + localY, visible,
            )
        }
        // The transformed surface may extend beyond the visible tile's clipped bounds.
        if (canvasProjectionActive && contentHeaderPx != null && bounds(id)?.contains(point) != true) return true
        val pinned = OpalWindowPinStore.currentIds()
        val targetZ = CompositorGeometry.effectiveZOrder(target, pinned)
        return visible.any { other ->
            if (other.windowId == id) return@any false
            val otherZ = CompositorGeometry.effectiveZOrder(other, pinned)
            val higher = if (canvasProjectionActive) {
                // Equal zIndex windows are placed in stable windowId order on the canvas.
                otherZ > targetZ || (otherZ == targetZ && other.windowId > id)
            } else WindowVisualGeometryPolicy.isHigher(targetZ, target.focused, otherZ, other.focused)
            if (!higher) return@any false
            val visualBounds = bounds(other.windowId)?.takeUnless { it.isEmpty }
            if (visualBounds != null) visualBounds.contains(point)
            else canvasProjectionActive || other.frame.toVisualRect().translate(canvasOrigin).contains(point)
        }
    }

    private fun contentProjectionRequired(window: CompositorWindow): Boolean {
        if (canvasProjectionActive || window.renderResolutionPinned) return true
        val visual = bounds(window.windowId) ?: return false
        val logical = window.frame.toVisualRect().translate(canvasOrigin)
        return kotlin.math.abs(visual.left - logical.left) > 1f || kotlin.math.abs(visual.top - logical.top) > 1f ||
            kotlin.math.abs(visual.right - logical.right) > 1f || kotlin.math.abs(visual.bottom - logical.bottom) > 1f
    }
}

private fun LayoutCoordinates?.project(point: Offset): Offset? {
    if (this == null || !isAttached || size.width < 1 || size.height < 1) return null
    return localToRoot(point).takeIf { it.x.isFinite() && it.y.isFinite() }
}

internal object WindowVisualGeometryPolicy {
    fun isHigher(targetZ: Int, targetFocused: Boolean, otherZ: Int, otherFocused: Boolean): Boolean =
        otherZ > targetZ || (otherZ == targetZ && otherFocused && !targetFocused)
}

private fun WindowRect.toVisualRect() = Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

/** Callers supply window-local coordinates, not daemon-space coordinates. */
internal fun WindowVisualGeometryRegistry?.isWindowPointOccluded(
    target: CompositorWindow, localX: Float, localY: Float, visibleWindows: List<CompositorWindow>,
    contentHeaderPx: Int? = null,
): Boolean = this?.isOccluded(target, localX, localY, visibleWindows, contentHeaderPx)
    ?: CompositorGeometry.isPointOccludedByHigherWindow(target, target.frame.left + localX, target.frame.top + localY, visibleWindows)
