package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.CanvasFrameTarget
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.input.WindowPresetSizing
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.updateWindowFrameSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * World size, never camera magnification, determines the requested layout. Scale both edges together
 * to fit the daemon's native limits; impossible ratios remain a letterboxed visual viewport.
 */
internal fun canvasNativeArea(tile: CanvasTile, width: Int, height: Int, topInsetPx: Int): WindowRect? {
    if (!tile.valid || !tile.freeSize || width <= 0 || height <= 0) return null
    val top = topInsetPx.coerceIn(0, height)
    val maxW = minOf(width, MAX_BUFFER_EDGE) and -2
    val maxH = minOf(height - top, MAX_BUFFER_EDGE) and -2
    val minEdge = WindowPresetSizing.MIN_EDGE_PX
    if (minOf(maxW, maxH) < minEdge) return null
    val w = tile.width.toDouble()
    val h = tile.height.toDouble()
    val lower = maxOf(minEdge / w, minEdge / h)
    val upper = minOf(maxW / w, maxH / h)
    if (upper < lower) return null
    val nativeScale = (minOf(width, height).toDouble() / CanvasGeometry.WORLD_SPAN).coerceIn(lower, upper)
    fun even(edge: Double, maximum: Int) = (2 * (edge * nativeScale / 2).roundToInt()).coerceIn(minEdge, maximum)
    val targetW = even(w, maxW)
    val targetH = even(h, maxH)
    val x = (width - targetW) / 2
    val y = top + (height - top - targetH) / 2
    return WindowRect(x, y, x + targetW, y + targetH)
}

private const val MAX_BUFFER_EDGE = 4096

/** Snapshot of the actual receiving task. No title, focus, z-order, camera or Surface animation. */
internal data class CanvasFrameCommand(
    val id: Int, val instance: String, val display: Int, val uniqueDisplay: String,
    val task: Int, val area: WindowRect?,
)

/** Keep a refusal sticky for this concrete identity and target, never for the user's next resize. */
internal class CanvasFrameAttempts {
    private val sent = mutableSetOf<CanvasFrameCommand>()

    fun pending(commands: List<CanvasFrameCommand>): List<CanvasFrameCommand> {
        sent.retainAll(commands.toSet())
        return commands.filterNot(sent::contains)
    }

    fun finish(command: CanvasFrameCommand) { sent += command }
}

internal fun canvasFrameCommands(
    scene: CompositorScene, active: Boolean, tiles: Map<String, CanvasTile>, frozen: Set<String>, topInset: Int,
): List<CanvasFrameCommand> {
    val fullscreen = scene.windows.any { it.isFullscreen && !it.isMinimized }
    return scene.windows.mapNotNull { w ->
        if (w.canvasFrame == null) return@mapNotNull null // Old daemon: cannot safely send unknown presentations.
        val key = WorkspaceSnapshotPolicy.key(w)
        if (active && fullscreen) return@mapNotNull null // Let real fullscreen and its restore frame finish first.
        val eligible = active && w.canvasResizeAllowed && w.isLive && w.taskVerified &&
            w.taskId > 0 && w.displayId > 0 && w.displayUniqueId.isNotEmpty() && !w.isMinimized && !w.renderResolutionPinned &&
            !w.stageParked && !w.stageFrame && w.multitaskFrame != true && w.orientationBaseFrame == null &&
            w.appOrientationDirection == 0
        // An existing crop describes *this* source. Changing its backing VD would reflow the app out
        // from under the selected region. Keep a still-valid lease, but never acquire one for a crop.
        if (eligible && key in frozen) return@mapNotNull null
        val desired = if (eligible) tiles[key]?.let {
            canvasNativeArea(it, scene.canvasWidth, scene.canvasHeight, topInset)
        } else null
        if (desired == null && w.canvasFrame != true || desired != null && w.confirmsCanvasFrame(desired)) return@mapNotNull null
        CanvasFrameCommand(w.windowId, key, w.displayId, w.displayUniqueId, w.taskId, desired)
    }.sortedWith(compareBy<CanvasFrameCommand> { it.area != null }.thenBy { it.id })
}

private fun CompositorWindow.confirmsCanvasFrame(area: WindowRect): Boolean {
    if (canvasFrame != true || abs(frame.width - area.width) > 1 || abs(frame.height - area.height) > 1 ||
        contentWidth <= 0 || contentHeight <= 0) return false
    // Compare actual content, not just the compositor rectangle. Supersampling and even-pixel
    // rounding preserve the ratio; a previous producer size from a rejected fit generally does not.
    return abs(contentWidth.toLong() * area.height - contentHeight.toLong() * area.width) <=
        2L * (area.width + area.height)
}

/**
 * One serial coroutine owns frame commands for the current render grant. It observes only committed
 * layout, not drag previews. A refusal is not retried on every scene tick, and switching modes while
 * the optional preview is being read back cannot send a stale resize to the new owner.
 */
@Composable
internal fun CanvasNativeFrameHost(
    ui: WorkspaceUiState, scene: CompositorScene, connected: Boolean, topInsetPx: Int,
) {
    val grant = LocalDesktopRenderGrant.current
    val latestScene by rememberUpdatedState(scene)
    val latestInset by rememberUpdatedState(topInsetPx)
    LaunchedEffect(ui, grant, connected) {
        if (!connected || grant == null) return@LaunchedEffect
        fun plan(s: CompositorScene): List<CanvasFrameCommand> {
            if (ui.memory.holdFrames(ui, s, WorkspaceMode.CANVAS)) return emptyList()
            val frozen = ui.canvas.crops.keys + listOfNotNull(ui.canvas.cropEdit?.key)
            return canvasFrameCommands(s, ui.canvasRequested, ui.canvas.committedTiles, frozen, latestInset)
        }
        val attempts = CanvasFrameAttempts()
        snapshotFlow { plan(latestScene) }.collect { commands ->
            for (command in attempts.pending(commands)) {
                fun current() = DesktopSessionCoordinator.isCurrent(grant) &&
                    command in plan(BridgeClient.sceneFlow.value)
                if (!current()) continue
                val before = BridgeClient.sceneFlow.value.windows.firstOrNull { it.windowId == command.id }
                var frozen = false
                ui.canvasFrameBusy = true
                try {
                    frozen = LiveWindowPreviewRegistry.armCachedResizeBridge(command.id, preserveAspect = true)
                    if (!current()) continue
                    var ok = sendCanvasFrame(command, grant)
                    // Permit one bounded retry for a transient restore refusal, without spinning on an immutable scene.
                    if (!ok && command.area == null) {
                        delay(150)
                        if (current()) ok = sendCanvasFrame(command, grant)
                    }
                    attempts.finish(command)
                    if (ok && before != null && DesktopSessionCoordinator.isCurrent(grant)) {
                        val owner = if (command.area != null) SurfaceFitOwner.CANVAS else SurfaceFitOwner.RETURN_FROM_CANVAS
                        val after = BridgeClient.sceneFlow.value.windows.firstOrNull { it.windowId == command.id }
                        if (after != null && owner.changed(before, after) &&
                            (command.area == null || after.confirmsCanvasFrame(command.area))) {
                            LiveWindowPreviewRegistry.refreshCommittedSurface(after, grant.generation, owner)
                        }
                    }
                } finally {
                    val after = BridgeClient.sceneFlow.value.windows.firstOrNull { it.windowId == command.id }
                    // An actual buffer resize releases its own overlay on the first settled frame; a
                    // no-op, failure or cancellation must release ours even when no scene tick follows.
                    if (frozen && before != null && after != null && after.displayUniqueId == before.displayUniqueId &&
                        after.taskId == before.taskId && before.contentWidth == after.contentWidth &&
                        before.contentHeight == after.contentHeight) {
                        LiveWindowPreviewRegistry.clearUnusedMultitaskResizeBridge(command.id)
                    }
                    ui.canvasFrameBusy = false
                }
            }
        }
    }
}

private suspend fun sendCanvasFrame(command: CanvasFrameCommand, grant: DesktopRenderGrant): Boolean =
    withContext(Dispatchers.IO) {
        val r = command.area ?: WindowRect(0, 0, 0, 0)
        val type = if (command.area == null) BridgeProtocol.Presentation.CANVAS_RESTORE
            else BridgeProtocol.Presentation.CANVAS_AREA
        val ok = BridgeClient.updateWindowFrameSync(command.id, r.left, r.top, r.right, r.bottom, type, grant,
            canvasTarget = CanvasFrameTarget(command.display, command.task, command.uniqueDisplay))
        if (DesktopSessionCoordinator.isCurrent(grant)) BridgeClient.refreshSceneSnapshot()
        ok
    }
