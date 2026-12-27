package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import kotlin.math.exp

/** Axes use Android's directions: horizontal positive right, vertical positive up. */
internal data class CanvasWheelSample(
    val horizontal: Float,
    val vertical: Float,
    val touchpad: Boolean,
    val ctrl: Boolean,
    val shift: Boolean,
)

internal enum class CanvasWheelTarget { CANVAS, NATIVE_CONTENT }

internal object CanvasWheelPolicy {
    private const val DP_PER_SCROLL_UNIT = 48f
    private const val ZOOM_PER_UNIT = .13f

    /** Null means do not consume. Never forward a partially handled wheel event to an app. */
    fun resolve(
        sample: CanvasWheelSample,
        target: CanvasWheelTarget,
        point: Offset,
        camera: CanvasCamera,
        viewport: CanvasViewport,
        density: Float,
        minimumZoom: Float,
        plainWheelPans: Boolean = false,
    ): CanvasCamera? {
        val (x, y, pad, ctrl, shift) = sample
        if (!point.x.isFinite() || !point.y.isFinite() || !camera.valid ||
            !density.isFinite() || density <= 0f || !x.isFinite() || !y.isFinite() ||
            (x == 0f && y == 0f)) return null
        if (target == CanvasWheelTarget.NATIVE_CONTENT && !ctrl && !shift) return null

        val dpUnit = DP_PER_SCROLL_UNIT * density
        val next = when {
            ctrl -> {
                if (y == 0f) return null
                zoomAt(point, y, camera, viewport, minimumZoom)
            }
            // Some drivers deliver the Shift-wheel conversion as a native HSCROLL instead of VSCROLL.
            shift -> CanvasGeometry.panBy(camera, (if (y != 0f) y else -x) * dpUnit, 0f, viewport)
            pad || plainWheelPans || x != 0f -> CanvasGeometry.panBy(camera, -x * dpUnit, y * dpUnit, viewport)
            else -> zoomAt(point, y, camera, viewport, minimumZoom)
        }
        return next.takeIf { it.valid }
    }

    private fun zoomAt(
        point: Offset,
        axis: Float,
        camera: CanvasCamera,
        viewport: CanvasViewport,
        minimumZoom: Float,
    ): CanvasCamera {
        val logFactor = (axis * ZOOM_PER_UNIT).coerceIn(-12f, 12f)
        return CanvasGeometry.zoomAt(point, camera.zoom * exp(logFactor), camera, viewport, minimumZoom)
    }
}
