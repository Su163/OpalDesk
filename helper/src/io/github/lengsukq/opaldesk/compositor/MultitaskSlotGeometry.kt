package io.github.lengsukq.opaldesk.compositor

import android.content.res.Configuration
import io.github.lengsukq.opaldesk.prefs.MultitaskSlotOrientation
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.ceil

/** Fit inside the allocated cell; both drawing and hit-testing use the smaller visible card. */
internal fun orientedMultitaskSlot(cell: WindowRect, orientation: MultitaskSlotOrientation,
                                   source: Pair<Int, Int>?): WindowRect {
    val aspect = when (orientation) {
        MultitaskSlotOrientation.FILL -> return cell
        MultitaskSlotOrientation.FOLLOW_APP -> source ?: return cell
        MultitaskSlotOrientation.LANDSCAPE -> 16 to 10
        MultitaskSlotOrientation.PORTRAIT -> 9 to 16
    }
    if (cell.width <= 0 || cell.height <= 0 || aspect.first <= 0 || aspect.second <= 0) return cell
    val (width, height) = MultitaskLayoutPolicy.contentFit(aspect.first, aspect.second, cell.width, cell.height)
    val left = cell.left + (cell.width - width) / 2
    val top = cell.top + (cell.height - height) / 2
    return WindowRect(left, top, left + width, top + height)
}

/** Show only real uncovered space for the future drop affordance. Existing cards retain their bounds. */
internal fun freeMultitaskDropArea(candidate: WindowRect?, occupied: Collection<WindowRect>, minimum: Int): WindowRect? {
    var available = listOf(candidate ?: return null)
    for (card in occupied) available = available.flatMap { area ->
        val left = maxOf(area.left, card.left)
        val top = maxOf(area.top, card.top)
        val right = minOf(area.right, card.right)
        val bottom = minOf(area.bottom, card.bottom)
        if (left >= right || top >= bottom) listOf(area) else listOf(
            area.copy(bottom = top), area.copy(top = bottom),
            WindowRect(area.left, top, left, bottom), WindowRect(right, top, area.right, bottom),
        ).filter { it.width >= minimum && it.height >= minimum }
    }
    return available.filter { it.width >= minimum && it.height >= minimum }
        .maxByOrNull { it.width.toLong() * it.height }
}

/** Explicit application orientation wins; otherwise use pre-fit geometry, not our previous resize. */
internal fun multitaskAppAspect(window: CompositorWindow, original: MultitaskOriginal?, generation: Long?): Pair<Int, Int>? {
    if (window.renderResolutionPinned) return window.contentWidth to window.contentHeight
    return when (window.appOrientationDirection) {
        Configuration.ORIENTATION_PORTRAIT -> 9 to 16
        Configuration.ORIENTATION_LANDSCAPE -> 16 to 10
        else -> {
            val saved = original?.takeIf { it.fit.ownedBy(window, generation) }
            // Restored multitask-only windows may carry a previous fixed slot's buffer.
            // With no independent source/request, keep the cell flexible rather than
            // inferring the app's orientation from geometry we generated ourselves.
            when {
                saved?.hasDesktopFrame == true -> saved.frame.width to saved.frame.height
                saved != null || window.multitaskFrame == true -> null
                else -> window.contentWidth to window.contentHeight
            }
        }
    }
}

/** Cold replay uses the same native size limits as live fitting.
 * If an explicit ratio cannot fit, launch at the ordinary reference and retain the visual card. */
internal fun multitaskReplayFrame(layout: MultitaskLayout, syntheticId: Int): WindowRect {
    val reference = layout.nativeReference ?: layout.main
    if (layout.custom?.hasOrientedSlots != true) return reference
    val minimum = MultitaskGridPlanner.MAIN_MIN_PX
    fun legal(rect: WindowRect): Boolean = rect.width in minimum..4096 && rect.height in minimum..4096
    layout.nativeSlotFrames[syntheticId]?.takeIf(::legal)?.let { return it }
    val workspace = WindowRect(0, layout.toolbar.bottom, layout.toolbar.right, layout.canvasBottom)
    val safeReference = nativeOrientedMultitaskSlot(reference, workspace)
    // An exceptionally small workspace may not fit the daemon minimum at all.
    // Preserve the legacy launch route in that case, not an impossible explicit ratio.
    return safeReference.takeIf(::legal) ?: reference
}

/** Previews stay small on the canvas but can retain a minimally usable native VD.
 * Never enlarge beyond the workspace just to force a ratio. */
internal fun nativeOrientedMultitaskSlot(frame: WindowRect, bounds: WindowRect): WindowRect {
    if (frame.isEmpty || bounds.isEmpty) return frame
    val minimum = MultitaskGridPlanner.MAIN_MIN_PX
    val maxWidth = minOf(bounds.width, 4096)
    val maxHeight = minOf(bounds.height, 4096)
    val (width, height) = MultitaskLayoutPolicy.contentFit(frame.width, frame.height,
        minOf(frame.width, maxWidth), minOf(frame.height, maxHeight))
    val left = frame.left.coerceIn(bounds.left, bounds.right - width)
    val top = frame.top.coerceIn(bounds.top, bounds.bottom - height)
    val capped = WindowRect(left, top, left + width, top + height)
    if (minOf(width, height) >= minimum) return capped
    val scale = maxOf(minimum.toDouble() / width, minimum.toDouble() / height)
    val nativeWidth = ceil(width * scale).toInt()
    val nativeHeight = ceil(height * scale).toInt()
    if (nativeWidth > maxWidth || nativeHeight > maxHeight) return capped
    val nativeLeft = left.coerceIn(bounds.left, bounds.right - nativeWidth)
    val nativeTop = top.coerceIn(bounds.top, bounds.bottom - nativeHeight)
    return WindowRect(nativeLeft, nativeTop, nativeLeft + nativeWidth, nativeTop + nativeHeight)
}
