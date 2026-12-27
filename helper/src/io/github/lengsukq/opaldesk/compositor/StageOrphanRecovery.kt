package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.performWindowActionSync
import io.github.lengsukq.opaldesk.updateWindowFrameSync
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class StageOrphan(val id: Int, val appKey: String, val parked: Boolean)

internal fun CompositorWindow.stageOrphan(): StageOrphan? =
    if ((stageParked || stageFrame) && multitaskFrame != true) StageOrphan(windowId, appKey, stageParked) else null

// An Activity can exit Stage without its normal transition. Both the parked tasks and
// the active app retain daemon geometry. Run outside either mode's conditional UI so
// restoring a different app in Multitask cannot unmount this recovery mid-handoff.
@Composable
internal fun RecoverOrphanedStageFrames(ui: WorkspaceUiState, scene: CompositorScene, connected: Boolean) {
    val grant = LocalDesktopRenderGrant.current
    fun idle() = !ui.stageRequested && ui.stage.groups == null && !ui.stage.busy && ui.stage.managedWindows.isEmpty() &&
        !ui.memory.holdFrames(ui, scene, WorkspaceMode.STAGE)
    if (!connected || grant == null || !idle()) return
    val orphans = scene.windows.mapNotNull { it.stageOrphan() }.sortedBy { it.id }
    if (orphans.isEmpty()) return
    LaunchedEffect(grant, orphans) {
        for (entry in orphans) {
            fun stillOwned() = BridgeClient.sceneFlow.value.windows.any { it.windowId == entry.id && it.stageOrphan() == entry }
            for (attempt in 0..1) {
                if (attempt > 0) delay(180L)
                if (!idle() || !DesktopSessionCoordinator.isCurrent(grant)) return@LaunchedEffect
                if (!stillOwned()) break
                val restored = withContext(Dispatchers.IO) {
                    BridgeClient.updateWindowFrameSync(entry.id, 0, 0, 0, 0, BridgeProtocol.Presentation.STAGE_RESTORE, grant)
                }
                if (!restored) continue
                // Releasing geometry must never focus a manually minimized or hibernated app.
                if (!entry.parked || !stillOwned() || !idle()) break
                if (withContext(Dispatchers.IO) {
                    BridgeClient.performWindowActionSync(entry.id, BridgeProtocol.WinAction.FOCUS, grant)
                }) break
            }
        }
        if (DesktopSessionCoordinator.isCurrent(grant)) withContext(Dispatchers.IO) { BridgeClient.refreshSceneSnapshot() }
    }
}
