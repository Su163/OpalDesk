package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop
import kotlin.math.abs

/** Snap only the handle being dragged. A translation must not resize a selection. */
internal fun snapDraggedCrop(
    crop: SavedCanvasCrop, handle: Int, toleranceX: Float, toleranceY: Float,
    ratio: Float = 0f, strokeStart: Offset? = null,
): SavedCanvasCrop {
    if (!crop.valid) return crop
    val left = crop.left
    val top = crop.top
    val right = crop.right
    val bottom = crop.bottom
    if (handle == CanvasCropGeometry.MOVE) {
        val dx = moveSnap(left, right, toleranceX)
        val dy = moveSnap(top, bottom, toleranceY)
        return SavedCanvasCrop((left + dx).coerceAtLeast(0f), (top + dy).coerceAtLeast(0f),
            (right + dx).coerceAtMost(1f), (bottom + dy).coerceAtMost(1f))
    }
    // For a newly drawn frame the original DOWN corner must remain fixed.
    val moving = if (handle == CanvasCropGeometry.DRAW && strokeStart != null) {
        val x = if (strokeStart.x <= (left + right) * .5f) CanvasCropGeometry.RIGHT else CanvasCropGeometry.LEFT
        val y = if (strokeStart.y <= (top + bottom) * .5f) CanvasCropGeometry.BOTTOM else CanvasCropGeometry.TOP
        x or y
    } else handle
    val horizontal = when {
        moving and CanvasCropGeometry.LEFT != 0 -> guideDelta(left)
        moving and CanvasCropGeometry.RIGHT != 0 -> guideDelta(right)
        else -> Float.NaN
    }
    val vertical = when {
        moving and CanvasCropGeometry.TOP != 0 -> guideDelta(top)
        moving and CanvasCropGeometry.BOTTOM != 0 -> guideDelta(bottom)
        else -> Float.NaN
    }
    var dx = horizontal.takeIf { abs(it) <= toleranceX } ?: Float.NaN
    var dy = vertical.takeIf { abs(it) <= toleranceY } ?: Float.NaN
    if (dx.isNaN() && dy.isNaN()) return crop
    if (ratio > 0f && ratio.isFinite() && dx.isFinite() && dy.isFinite()) {
        // A fixed aspect has only one degree of freedom. Choose the closest guide in screen pixels.
        if (abs(dx) * toleranceY <= abs(dy) * toleranceX) dy = Float.NaN else dx = Float.NaN
    }
    return CanvasCropGeometry.drag(crop, moving, 0f, 0f,
        if (dx.isFinite()) dx else 0f, if (dy.isFinite()) dy else 0f, ratio)
}

private fun moveSnap(a: Float, b: Float, tolerance: Float): Float {
    val start = guideDelta(a)
    val center = guideDelta((a + b) * .5f)
    val end = guideDelta(b)
    val best = if (abs(start) <= abs(center)) start else center
    val delta = if (abs(best) <= abs(end)) best else end
    return if (abs(delta) <= tolerance) delta.coerceIn(-a, 1f - b) else 0f
}

private val CROP_GUIDES = floatArrayOf(0f, 1f / 3f, .5f, 2f / 3f, 1f)
private fun guideDelta(point: Float): Float = CROP_GUIDES.minBy { abs(it - point) } - point
