package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.PointerInputScope
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import kotlin.math.min

/** Match WorkspaceWindowLayer's zIndex and its stable windowId placement order for ties. */
internal fun canvasWindowsBackToFront(windows: List<CompositorWindow>, pinned: Set<Int>): List<CompositorWindow> =
    windows.sortedWith(compareBy<CompositorWindow> { CompositorGeometry.effectiveZOrder(it, pinned) }.thenBy { it.windowId })

internal data class CanvasChromeSurface(val id: Int, val body: Rect)
internal data class CanvasHandleTargets(
    val id: Int,
    val titleArea: Rect?,
    val resizeArea: Rect,
    val titleVisible: Boolean,
    val resizeVisible: Boolean,
)

internal object CanvasChromeGeometry {
    /** Translation cannot affect occlusion. The caller only needs to recompute for zoom, z, tile or DPI changes. */
    fun handles(backToFront: List<CanvasChromeSurface>, density: Float): List<CanvasHandleTargets> =
        backToFront.mapIndexed { index, surface ->
            val r = surface.body
            val title = if (r.width >= 36f * density && r.height >= 24f * density) {
                val halfWidth = min(36f * density, r.width * .5f)
                Rect(r.center.x - halfWidth, r.top - 20f * density, r.center.x + halfWidth, r.top + 24f * density)
            } else null
            val hit = WindowCornerGrip.hitSize.value * density
            val resize = Rect(maxOf(r.left, r.right - hit), maxOf(r.top, r.bottom - hit), r.right, r.bottom)
            fun visible(target: Rect): Boolean {
                for (higher in index + 1 until backToFront.size) {
                    if (target.overlaps(backToFront[higher].body)) return false
                }
                return true
            }
            CanvasHandleTargets(surface.id, title, resize, title != null && visible(title), visible(resize))
        }
}

/** Slop is classified in a fixed coordinate space, including Android's final coalesced UP sample. */
internal class CanvasContactDrag(private val down: Offset, private val slop: Float) {
    private var last = down
    private var ended = false
    var dragging = false
        private set

    fun advance(point: Offset, onDrag: (Offset, Offset) -> Unit) {
        if (ended) return
        if (!dragging && (point - down).getDistance() <= slop) return
        dragging = true
        if (point != last) onDrag(point, point - last)
        last = point
    }

    /** A missing release is a cancellation, even when nothing moved. UP may be the first sample past slop. */
    fun end(release: Offset?, owner: CanvasContact, confirmed: (() -> Unit)? = null) {
        if (ended) return
        if (release != null) {
            advance(release, owner.drag)
            if (!dragging) {
                confirmed?.invoke()
                owner.tap(release)
            } else owner.commit()
        }
        ended = true
    }
}

internal class CanvasContact(
    val drag: (point: Offset, delta: Offset) -> Unit,
    val tap: (point: Offset) -> Unit,
    val finish: () -> Unit,
    val commit: () -> Unit = {},
    val captureTap: ((Offset, MotionEvent) -> CanvasGripPending?)? = null,
)

/** One contact owns a chrome control. Cancellation, a second finger or losing ownership never generates a tap. */
internal suspend fun PointerInputScope.trackCanvasContacts(
    position: (Offset) -> Offset = { it },
    begin: (Offset) -> CanvasContact?,
) {
    awaitEachGesture {
        val down = awaitFirstDown()
        if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        val start = position(down.position)
        if (!start.usable()) return@awaitEachGesture
        val owner = begin(start) ?: return@awaitEachGesture
        val dragSlop = if (down.type == PointerType.Mouse) maxOf(4f, 3f * density) else viewConfiguration.touchSlop
        val path = CanvasContactDrag(start, dragSlop)
        val deferred = currentEvent.motionEvent?.let { owner.captureTap?.invoke(start, it) }
        down.consume()
        try {
            while (true) {
                val event = awaitPointerEvent()
                val raw = event.motionEvent
                if (raw != null && (raw.actionMasked == MotionEvent.ACTION_CANCEL || raw.pointerCount != 1 ||
                    raw.flags and MotionEvent.FLAG_CANCELED != 0)) break
                if (event.changes.any { it.id != down.id && (it.pressed || it.previousPressed) }) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                val point = position(change.position)
                if (!point.usable()) break
                if (!change.pressed) {
                    if (change.previousPressed && event.type == PointerEventType.Release) {
                        path.end(point, owner) { deferred?.release(point, event.motionEvent, viewConfiguration.longPressTimeoutMillis) }
                        change.consume()
                    }
                    break
                }
                path.advance(point, owner.drag)
                change.consume()
            }
        } finally {
            deferred?.close()
            path.end(null, owner)
            owner.finish()
        }
    }
}

private fun Offset.usable() = this != Offset.Unspecified && x.isFinite() && y.isFinite()

internal data class CanvasMenuSlot(val left: Int, val start: Int, val end: Int, val fromBottom: Boolean) {
    val availableHeight: Int get() = end - start
    fun top(height: Int): Int = if (fromBottom) end - height else start
}

/** Anchor to the measured card, not its assumed expanded height. Scroll instead of clipping on short displays. */
internal fun canvasMenuSlot(
    anchor: Rect?, width: Int, height: Int, panelWidth: Int,
    safeTop: Int, safeBottom: Int, margin: Int, preferredHeight: Int,
): CanvasMenuSlot {
    val bottom = (height - safeBottom - margin).coerceAtLeast(0)
    val top = (safeTop + margin).coerceIn(0, bottom)
    val left = ((anchor?.right?.toInt() ?: (width - margin)) - panelWidth)
        .coerceIn(margin.coerceAtMost((width - panelWidth).coerceAtLeast(0)), (width - panelWidth).coerceAtLeast(0))
    if (anchor != null) {
        val below = (anchor.bottom.toInt() + margin).coerceIn(top, bottom)
        val above = (anchor.top.toInt() - margin).coerceIn(top, bottom)
        if (bottom - below >= preferredHeight) return CanvasMenuSlot(left, below, bottom, false)
        if (above - top >= preferredHeight) return CanvasMenuSlot(left, top, above, true)
    }
    return CanvasMenuSlot(left, top, bottom, false)
}
