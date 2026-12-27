package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.CompositorScene

internal fun StageSessionState.railScope(grant: DesktopRenderGrant?, scene: CompositorScene): StageRailScope {
    val profile = ProfileConfigStore.stateFlow.value
    return StageRailScope(profile.activeSlotId, slotRevision.takeIf { it == profile.loadRevision },
        grant ?: DesktopSessionCoordinator.commandGrant(), scene.chromeRendererGeneration)
}

/** Keep menu merge commands independent. Drag releases must never be replayed as ordinary requests
 * for the same numeric group ID after an owner, task, display or focus replacement. */
@Composable
internal fun ConsumeStageRailDrop(ui: WorkspaceUiState, connected: Boolean, visible: Boolean,
    grant: DesktopRenderGrant?, merge: (StageTaskGroups, Int, (CompositorScene) -> Boolean) -> Unit) {
    val request = ui.stage.railDropRequest
    LaunchedEffect(request) {
        if (request == null || ui.stage.railDropRequest !== request) return@LaunchedEffect
        ui.stage.railDropRequest = null

        // Read live session/UI ownership again before admission and after any ghost capture suspension.
        fun available(ownTransition: Boolean): Boolean {
            val liveGrant = grant ?: DesktopSessionCoordinator.commandGrant() ?: return false
            return connected && visible && ui.stageRequested && !ui.memory.busy &&
                !ui.hasAnyOpenOverlay() && ui.stage.railDropAvailable(ownTransition) &&
                StageLaunchController.isCurrent(request.owner.revision) && DesktopSessionCoordinator.isCurrent(liveGrant)
        }
        val groups = ui.stage.groups ?: return@LaunchedEffect
        val scene = BridgeClient.sceneFlow.value
        if (!available(false) || !request.consume(groups, ui.stage.railScope(grant, scene), scene)) return@LaunchedEffect
        when (val drop = request.drop) {
            StageRailDrop.Merge -> {
                val source = request.owner.source
                val active = request.owner.active
                if (StageCatalogDropPolicy.conflicts(source, active, scene.windows.associate { it.windowId to it.appKey })) return@LaunchedEffect
                merge(groups.mergeIntoActive(source.id), active.id) { fresh ->
                    available(true) && request.matches(ui.stage.groups, ui.stage.railScope(grant, fresh), fresh)
                }
            }
            is StageRailDrop.Reorder -> ui.stage.groups = groups.reorderTo(request.owner.source.id, drop.targetId)
        }
    }
}
