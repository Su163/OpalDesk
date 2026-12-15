package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.performWindowActionSync
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.SpotlightDragController
import io.github.lengsukq.opaldesk.ui.spotlightDragGesture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keep the command lifetime with its workspace, not with a popup dismissed on selection. */
@Composable
internal fun rememberMultitaskLauncher(ui: WorkspaceUiState): MultitaskLauncher {
    val ctx = LocalContext.current
    val scope = rememberDesktopCommandScope()
    val grant = LocalDesktopRenderGrant.current
    return remember(ui, ctx, scope, grant) { MultitaskLauncher(ui, ctx, scope, grant) }
}

internal class MultitaskLauncher(
    private val ui: WorkspaceUiState,
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val grant: DesktopRenderGrant?,
) {
    private val state get() = ui.multitask

    fun place(app: InstalledAppEntry?, window: CompositorWindow?, target: Int? = null) {
        val layout = state.currentLayout ?: return
        if (!ui.multitaskRequested || state.interacting || state.launchInProgress || ui.memory.busy || grant == null ||
            !DesktopSessionCoordinator.isCurrent(grant)) return
        val before = BridgeClient.sceneFlow.value
        if (before.visibleWindows.any { it.isFullscreen } || state.order != layout.order ||
            layout.reconcile(before, state.lastMainFocus) != layout.order) return
        if (target != null && target !in layout.slots &&
            !(target == 0 && layout.order.isEmpty()) &&
            !(target == MultitaskLayout.NEW_RAIL_TARGET && (layout.newAppRail != null || layout.hasRail))) return
        val key = window?.appKey ?: app?.appKey ?: return
        val existing = if (window == null) before.windows.lastOrNull { it.appKey == key }
            else before.windows.firstOrNull { it.windowId == window.windowId && it.appKey == key } ?: return
        ui.dismissAllPopovers()
        ui.dexSettingsFocused = false
        if (existing != null && existing.windowId in layout.order) {
            if (target == null || target == existing.windowId) WorkspaceWindowActions.focus(ui, existing)
            else apply(layout.placeExisting(existing.windowId, target))
            return
        }
        if (existing != null && target == null) {
            WorkspaceWindowActions.focus(ui, existing)
            return
        }
        if (existing == null && app == null) return
        val oldMain = before.focusedWindow
        val toRail = oldMain != null && layout.isRailDestination(target)
        val slot = ProfileConfigStore.stateFlow.value
        val preset = state.requestedKey
        val modeGeneration = state.modeGeneration
        state.launchInProgress = true
        state.launchHoldPrimary = oldMain?.windowId?.takeIf { toRail || layout.hasMultipleMains }
        if (existing == null) AppPrefs.recordAppLaunch(ctx, key)
        scope.launch {
            try {
                val (id, opened) = withContext(Dispatchers.IO) {
                    val id = if (existing != null) {
                        val valid = BridgeClient.sceneFlow.value.windows.any {
                            it.windowId == existing.windowId && it.appKey == key
                        }
                        if (valid && BridgeClient.performWindowActionSync(existing.windowId,
                            BridgeProtocol.WinAction.FOCUS, grant)) existing.windowId else -1
                    } else {
                        val launch = requireNotNull(app)
                        BridgeClient.openWindow(launch.pkg, launch.activityClass, userId = launch.userId)
                    }
                    id to BridgeClient.refreshSceneSnapshot()
                }
                val currentSlot = ProfileConfigStore.stateFlow.value
                if (id <= 0 || !ui.multitaskRequested || !DesktopSessionCoordinator.isCurrent(grant) ||
                    state.modeGeneration != modeGeneration || preset != state.requestedKey ||
                    currentSlot.activeSlotId != slot.activeSlotId || currentSlot.loadRevision != slot.loadRevision ||
                    opened.focusedWindow?.windowId != id || opened.focusedWindow?.appKey != key) return@launch
                if (toRail && oldMain != null && target != null && opened.visibleWindows.any {
                        it.windowId == oldMain.windowId && it.appKey == oldMain.appKey
                    }) {
                    // Opening an Android task grants it focus. Restore only the same previously
                    // focused task, and only if no other pointer/key action changed focus meanwhile.
                    state.order = MultitaskLayoutPolicy.insertLaunchedApp(layout.order, id, target, layout.mainIds.size)
                    if (target == MultitaskLayout.NEW_RAIL_TARGET) state.page = 0
                    withContext(Dispatchers.IO) {
                        val latest = BridgeClient.sceneFlow.value
                        if (latest.focusedWindow?.windowId == id && latest.focusedWindow?.appKey == key &&
                            latest.visibleWindows.any { it.windowId == oldMain.windowId && it.appKey == oldMain.appKey } &&
                            DesktopSessionCoordinator.isCurrent(grant))
                            BridgeClient.performWindowActionSync(oldMain.windowId, BridgeProtocol.WinAction.FOCUS, grant)
                        BridgeClient.refreshSceneSnapshot()
                    }
                } else if (layout.hasMultipleMains && target != null) {
                    val index = layout.mainIds.indexOf(target)
                    if (index >= 0) state.pendingMainTarget = MultitaskDrop.Activate(id, index)
                }
            } finally {
                if (state.modeGeneration == modeGeneration) {
                    state.launchHoldPrimary = null
                    state.launchInProgress = false
                }
            }
        }
    }

    private fun apply(result: MultitaskDrop?) {
        when (result) {
            is MultitaskDrop.Reorder -> state.order = result.order
            is MultitaskDrop.Activate -> BridgeClient.sceneFlow.value.visibleWindows
                .firstOrNull { it.windowId == result.id }?.let {
                    state.pendingMainTarget = result.takeIf { it.mainIndex != null }
                    WorkspaceWindowActions.focus(ui, it)
                }
            null -> Unit
        }
    }
}

private class Lift {
    var drag: MultitaskDrag? = null
    var window: CompositorWindow? = null
}

/** Source-independent gesture relay. Only the badge's GPU layer follows raw pointer movement. */
@Composable
internal fun rememberMultitaskDragController(
    ui: WorkspaceUiState, launcher: MultitaskLauncher, fixed: CompositorWindow? = null, origin: () -> Offset,
): SpotlightDragController {
    val controller = remember(ui, fixed?.windowId, fixed?.appKey) { SpotlightDragController(holdForContext = true) }
    val lift = remember(controller) { Lift() }
    val state = ui.multitask
    fun finish(commit: Boolean, position: Offset = Offset.Zero) {
        val drag = lift.drag ?: return
        val win = lift.window
        lift.drag = null
        lift.window = null
        if (state.drag !== drag) return
        state.drag = null
        if (!commit || drag.layout != state.currentLayout || !ui.multitaskRequested) return
        drag.move(position - origin())
        val target = if (drag.app != null) drag.releaseLaunch()
            else drag.target?.also { drag.release() }
        if (target != null) launcher.place(drag.app, win, target)
    }
    SideEffect {
        controller.onStart = start@{ item ->
            val layout = state.currentLayout ?: return@start
            if (state.interacting || state.launchInProgress || !ui.multitaskRequested) return@start
            val win = fixed ?: BridgeClient.sceneFlow.value.windows.lastOrNull { it.appKey == item.appKey }
            val entry = ui.allApps.firstOrNull { it.appKey == item.appKey }
                ?: win?.let { InstalledAppEntry(it.pkg, "", item.title, it.userId, it.profileType) } ?: return@start
            val source = win?.windowId?.takeIf { it in layout.slots }
            lift.window = win
            val drag = MultitaskDrag(layout, source ?: -1, item.start - origin(), entry.takeIf { source == null })
            lift.drag = drag
            state.drag = drag
        }
        controller.onMove = { point ->
            lift.drag?.takeIf { state.drag === it }?.move(point - origin())
        }
        controller.onDrop = { finish(true, it.position) }
        controller.onCancel = { finish(false) }
    }
    DisposableEffect(controller) {
        onDispose { controller.cancel() }
    }
    return controller
}

@Composable
internal fun Modifier.multitaskAppActions(
    ui: WorkspaceUiState, launcher: MultitaskLauncher, title: String,
    app: InstalledAppEntry? = null, window: CompositorWindow? = null,
): Modifier {
    val key = window?.appKey ?: requireNotNull(app).appKey
    val geometry = LocalWindowVisualGeometry.current
    val controller = rememberMultitaskDragController(ui, launcher, window) { geometry?.canvasOrigin ?: Offset.Zero }
    return spotlightDragGesture(key, title, null, controller, onSecondaryTap = { point ->
        if (ui.multitaskRequested && !ui.multitask.interacting && !ui.multitask.launchInProgress) {
            ui.dismissAllPopovers()
            ui.contextMenuTarget = Triple(key, window, point)
        }
    }) { launcher.place(app, window) }
}
