package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.performWindowActionSync
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Toolbar shortcuts use long-press drag so horizontal wheel/touch scrolling still works. */
@Composable
internal fun rememberMultitaskLauncherSource(
    ui: WorkspaceUiState, layout: MultitaskLayout, app: InstalledAppEntry, scope: CoroutineScope,
): Modifier {
    val geometry = LocalWindowVisualGeometry.current
    val state = ui.multitask
    val grant = LocalDesktopRenderGrant.current
    val ctx = LocalContext.current
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return Modifier.onGloballyPositioned { coordinates = it }.pointerInput(layout, app.appKey, grant) {
        fun canvas(point: Offset): Offset? = coordinates?.takeIf { it.isAttached }?.let {
            it.localToRoot(point) - (geometry?.canvasOrigin ?: Offset.Zero)
        }
        fun finish(commit: Boolean) {
            val drag = state.drag?.takeIf { it.app?.appKey == app.appKey && it.layout == layout } ?: return
            state.drag = null
            if (!commit || !ui.multitaskRequested || state.launchInProgress || grant == null ||
                !DesktopSessionCoordinator.isCurrent(grant)) return
            val target = drag.releaseLaunch() ?: return
            val before = BridgeClient.sceneFlow.value
            if (before.visibleWindows.any { it.isFullscreen } ||
                (if (layout.preset.isTwin)
                    MultitaskLayoutPolicy.reconcileTwin(state.order, before, state.lastMainFocus)
                else MultitaskLayoutPolicy.reconcile(state.order, before)) != layout.order) return
            // A stale shortcut must not launch a duplicate or minimize a running instance.
            if (before.windows.any { it.appKey == app.appKey }) return
            val oldMain = before.focusedWindow
            val twin = layout.preset.isTwin
            val toRail = oldMain != null && target != 0 && !layout.isMain(target) &&
                (!twin || target != MultitaskLayout.NEW_RAIL_TARGET || layout.mainIds.size == 2)
            state.launchInProgress = true
            state.launchHoldPrimary = oldMain?.windowId?.takeIf { toRail || twin }
            AppPrefs.recordAppLaunch(ctx, app.appKey)
            scope.launch {
                try {
                    val (id, opened) = withContext(Dispatchers.IO) {
                        val id = BridgeClient.openWindow(app.pkg, app.activityClass, userId = app.userId)
                        id to BridgeClient.refreshSceneSnapshot()
                    }
                    if (id <= 0 || !ui.multitaskRequested || !DesktopSessionCoordinator.isCurrent(grant)) return@launch
                    if (toRail &&
                        opened.windows.any { it.windowId == id && it.appKey == app.appKey } &&
                        opened.focusedWindow?.windowId == id &&
                        opened.visibleWindows.any { it.windowId == oldMain.windowId && it.appKey == oldMain.appKey }) {
                        // Keep the old main visual until the real focus transaction succeeds.
                        state.order = MultitaskLayoutPolicy.insertLaunchedApp(layout.order, id, target, layout.mainIds.size)
                        withContext(Dispatchers.IO) {
                            val current = BridgeClient.sceneFlow.value
                            if (current.focusedWindow?.windowId == id && DesktopSessionCoordinator.isCurrent(grant))
                                BridgeClient.performWindowActionSync(oldMain.windowId, BridgeProtocol.WinAction.FOCUS, grant)
                            BridgeClient.refreshSceneSnapshot()
                        }
                    } else if (twin && opened.focusedWindow?.windowId == id) {
                        val slot = layout.mainIds.indexOf(target)
                        if (slot >= 0 && layout.mainIds.size == 2)
                            state.pendingMainTarget = MultitaskDrop.Activate(id, slot)
                    }
                } finally {
                    state.launchHoldPrimary = null
                    state.launchInProgress = false
                }
            }
        }
        try {
            detectDragGesturesAfterLongPress(
                onDragStart = { point ->
                    if (state.drag == null && !state.launchInProgress && ui.multitaskRequested) {
                        canvas(point)?.let { state.drag = MultitaskDrag(layout, -1, it, app) }
                    }
                },
                onDragCancel = { finish(false) },
                onDragEnd = { finish(true) },
            ) { change, _ ->
                val drag = state.drag?.takeIf { it.app?.appKey == app.appKey } ?: return@detectDragGesturesAfterLongPress
                change.consume()
                val next = canvas(change.position)
                if (next == null) state.drag = null else drag.move(next)
            }
        } finally { finish(false) }
    }
}
