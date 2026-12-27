package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import kotlin.math.hypot

/** A pinch is always tracked in the stable compositor coordinate space, not inside a moving tile. */
internal class CanvasPinchPair private constructor(
    val lowId: Int,
    val highId: Int,
    val center: Offset,
    val span: Float,
) {
    companion object {
        fun of(idA: Int, a: Offset, idB: Int, b: Offset, eligible: ((Offset) -> Boolean)? = null): CanvasPinchPair? {
            if (idA == idB || !a.x.isFinite() || !a.y.isFinite() || !b.x.isFinite() || !b.y.isFinite()) return null
            if (eligible != null && (!eligible(a) || !eligible(b))) return null
            val span = hypot(b.x - a.x, b.y - a.y)
            val center = Offset(a.x / 2f + b.x / 2f, a.y / 2f + b.y / 2f)
            if (!span.isFinite() || !center.x.isFinite() || !center.y.isFinite()) return null
            return CanvasPinchPair(minOf(idA, idB), maxOf(idA, idB), center, span)
        }
    }
}

/** Gesture streams are identified by both device and original DOWN, not by the current pointer index. */
internal data class CanvasTouchStream(val deviceId: Int, val downTime: Long)

internal class CanvasPinchTrack {
    private var observed: CanvasTouchStream? = null
    var claim: CanvasTouchStream? = null
        private set
    private var previous: CanvasPinchPair? = null

    fun down(stream: CanvasTouchStream, eligible: Boolean) {
        clear()
        observed = stream.takeIf { eligible }
    }

    fun take(stream: CanvasTouchStream, pair: CanvasPinchPair?): Boolean {
        if (stream != observed || claim != null || pair == null) return false
        claim = stream
        previous = pair
        return true
    }

    /** Rebase on membership changes rather than mixing the old center with a new finger or a third finger. */
    fun rebase(pair: CanvasPinchPair?) {
        previous = pair
    }

    fun move(
        pair: CanvasPinchPair?,
        camera: CanvasCamera,
        viewport: CanvasViewport,
        slop: Float,
        minimumZoom: Float,
    ): CanvasCamera? {
        val from = previous
        previous = pair
        if (claim == null || pair == null || from == null ||
            from.lowId != pair.lowId || from.highId != pair.highId ||
            from.span <= slop || pair.span <= slop || from.span == 0f) return null
        val zoomed = CanvasGeometry.zoomAt(from.center, camera.zoom * (pair.span / from.span), camera, viewport, minimumZoom)
        return CanvasGeometry.panBy(zoomed, pair.center.x - from.center.x, pair.center.y - from.center.y, viewport)
            .takeIf { it.valid }
    }

    fun end(stream: CanvasTouchStream) {
        if (stream == observed) clear()
    }

    private fun clear() {
        observed = null
        claim = null
        previous = null
    }
}
