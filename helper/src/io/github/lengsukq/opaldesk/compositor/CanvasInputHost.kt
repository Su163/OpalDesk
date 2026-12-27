package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration

private class CanvasHostCoordinates {
    var layout: LayoutCoordinates? = null

    fun fromWindow(point: Offset): Offset? {
        val current = layout?.takeIf { it.isAttached } ?: return null
        if (!point.x.isFinite() || !point.y.isFinite()) return null
        return current.windowToLocal(point).takeIf { it.x.isFinite() && it.y.isFinite() }
    }
}

/** A Presentation and its controller Activity have different input roots even when both are on this process. */
@Composable
internal fun Modifier.canvasInputHost(
    state: CanvasSessionState,
    viewport: CanvasViewport,
    allowAt: (Offset) -> Boolean,
): Modifier {
    val owner = LocalView.current.rootView
    val coords = remember(owner) { CanvasHostCoordinates() }
    val currentViewport by rememberUpdatedState(viewport)
    val density by rememberUpdatedState(LocalDensity.current.density)
    val slop by rememberUpdatedState(LocalViewConfiguration.current.touchSlop)
    val latestGate by rememberUpdatedState(allowAt)

    DisposableEffect(owner, state) {
        val allowed: (Offset) -> Boolean = { point ->
            val v = currentViewport
            point.x >= v.left && point.x < v.right && point.y >= v.top && point.y < v.bottom &&
                !state.cropEditing && latestGate(point)
        }
        val scroll = CanvasScrollHandler(state, { currentViewport }, { density }, coords::fromWindow, allowed)
        val pinch = CanvasPinchHandler(state, { currentViewport }, { slop }, coords::fromWindow, allowed)
        CanvasScrollBridge.install(owner, scroll)
        CanvasPinchBridge.install(owner, pinch)
        onDispose {
            CanvasScrollBridge.remove(owner, scroll)
            CanvasPinchBridge.remove(owner, pinch)
        }
    }
    return onGloballyPositioned { coords.layout = it }
}
