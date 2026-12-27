package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import kotlin.math.roundToInt

/** Measure the real scrollable content before positioning; title, wrapping and font scale affect its height. */
internal class WindowMenuViewport(
    val width: Int, val height: Int, private val density: Float, private val topBarDp: Float, fontScale: Float,
) {
    private fun px(dp: Float) = CompositorGeometry.dpToPx(dp, density)
    private val edge = px(10f)
    private val top = px(topBarDp.coerceAtLeast(0f) + 6f)
    val menuWidth = minOf(px(if (fontScale > 1.15f) 272f else 236f), (width - 2 * edge).coerceAtLeast(1))
        .coerceAtMost(width)
    val heightLimit = (height - top - edge).coerceIn(1, height)

    fun position(anchor: Offset, measuredHeight: Int): IntOffset {
        val h = measuredHeight.coerceIn(0, heightLimit)
        val x = anchor.x.takeIf(Float::isFinite)?.roundToInt() ?: width / 2
        val y = anchor.y.takeIf(Float::isFinite)?.roundToInt() ?: height / 2
        val (left, top) = CompositorGeometry.computeAnchoredMenuPosition(
            x, y, menuWidth, h, width, height, density, topBarDp,
        )
        return IntOffset(left.coerceIn(0, width - menuWidth), top.coerceIn(0, height - h))
    }
}

/** The keypad skips disabled choices; tabbing out of a scrollable menu must not activate an app. */
internal class WindowMenuNavigation(actions: List<WindowHeaderAction>) {
    private val enabled = actions.indices.filter { actions[it].enabled }
    val first: Int? = enabled.firstOrNull()
    val last: Int? = enabled.lastOrNull()
    val initial: Int? = enabled.firstOrNull { actions[it].selected }
        ?: enabled.firstOrNull { actions[it].icon !in unsafeInitialChoices }
        ?: first

    fun step(from: Int?, backwards: Boolean): Int? {
        if (enabled.isEmpty()) return null
        val index = from?.let(enabled::indexOf) ?: -1
        if (index < 0) return initial
        val step = if (backwards) -1 else 1
        return enabled[(index + step + enabled.size) % enabled.size]
    }

    private companion object {
        val unsafeInitialChoices = setOf(WindowMenuIcon.CLOSE, WindowMenuIcon.RELOAD, WindowMenuIcon.MINIMIZE)
    }
}

/** A replacing overlay or a second input modality must never run an old command. UI-thread only. */
internal class WindowMenuInvocation(private val request: WindowHeaderMenuRequest) {
    private var finished = false
    fun activate(index: Int, isCurrent: () -> Boolean, dismiss: () -> Unit) {
        if (finished) return
        val action = request.actions.getOrNull(index)?.takeIf { it.enabled } ?: return
        finished = true
        val allowed = isCurrent()
        dismiss()
        if (allowed) action.run()
    }
}

internal fun sameWindowMenuIdentity(opened: CompositorWindow, current: CompositorWindow): Boolean =
    opened.windowId == current.windowId && opened.taskId == current.taskId && opened.appKey == current.appKey &&
        opened.displayId == current.displayId && opened.displayUniqueId == current.displayUniqueId &&
        !current.isMinimized

internal fun sameWindowHeaderOwner(opened: CompositorWindow, current: CompositorWindow): Boolean =
    sameWindowMenuIdentity(opened, current) && !current.isFullscreen

internal fun classicWindowMenuRequest(
    window: CompositorWindow, anchor: Offset, actions: List<WindowHeaderAction>, scope: MinimalChromeRenderScope?,
): WindowHeaderMenuRequest {
    val contextStillValid = scope?.windowGuard(window) ?: {
        BridgeClient.sceneFlow.value.visibleWindows.any { sameWindowHeaderOwner(window, it) }
    }
    return WindowHeaderMenuRequest(window.windowId, anchor, actions, valid = contextStillValid)
}
