package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import kotlin.math.hypot

/**
 * Title-bar drag for Canvas. The window's committed frame stays put; only its tile center
 * moves in world space. Pointer deltas are root pixels because this gesture can run inside
 * a scaled Compose layer.
 */
internal suspend fun AwaitPointerEventScope.awaitCanvasTitleDrag(
    down: PointerInputChange,
    rootPosition: (Offset) -> Offset,
    pressWindow: CompositorWindow,
    currentWindow: () -> CompositorWindow,
    slop: Float,
    onDrag: (Float, Float) -> Unit,
) {
    val startRoot = rootPosition(down.position)
    var lastRoot = startRoot
    var moved = false
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == down.id } ?: break
        if (change.isConsumed) break
        if (!change.pressed) break
        val curRoot = rootPosition(change.position)
        if (!moved && hypot(curRoot.x - startRoot.x, curRoot.y - startRoot.y) >= slop) moved = true
        if (moved) {
            change.consume()
            val current = currentWindow()
            val sameWindow = current.windowId == pressWindow.windowId && current.taskId == pressWindow.taskId &&
                current.displayId == pressWindow.displayId && current.displayUniqueId == pressWindow.displayUniqueId
            if (sameWindow) {
                val dx = curRoot.x - lastRoot.x
                val dy = curRoot.y - lastRoot.y
                if (dx != 0f || dy != 0f) onDrag(dx, dy)
            }
        }
        lastRoot = curRoot
    }
}
