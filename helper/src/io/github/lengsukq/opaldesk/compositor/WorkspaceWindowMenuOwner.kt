package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow

internal enum class WorkspaceWindowMenuSurface { FULLSCREEN, CANVAS }

/** A slot reload or renderer/mode replacement must invalidate an outstanding popup even
 * when the daemon still reports the same Int window ID. Capture when rendering, not on UP. */
internal data class WorkspaceWindowMenuContext(
    val rendererGeneration: Long?,
    val slot: Int,
    val profileRevision: Long,
    val modeRevision: Long,
    val mode: WorkspaceMode,
    val stageGroupId: Int?,
)

internal class WorkspaceWindowMenuOwner(
    private val context: WorkspaceWindowMenuContext,
    private val window: CompositorWindow,
    private val surface: WorkspaceWindowMenuSurface,
) {
    fun matches(current: WorkspaceWindowMenuContext, scene: CompositorScene): Boolean {
        if (context.rendererGeneration == null || context != current) return false
        // The fullscreen pill belongs to the same first fullscreen window as the renderer.
        val fullscreen = scene.visibleWindows.firstOrNull { it.isFullscreen }
        return when (surface) {
            WorkspaceWindowMenuSurface.FULLSCREEN ->
                window.isFullscreen && fullscreen != null && sameWindowMenuIdentity(window, fullscreen)
            WorkspaceWindowMenuSurface.CANVAS ->
                current.mode == WorkspaceMode.CANVAS && fullscreen == null && !window.isFullscreen &&
                    scene.visibleWindows.any { sameWindowHeaderOwner(window, it) }
        }
    }
}

private fun menuContext(
    ui: WorkspaceUiState, profile: ProfileStoreState, grant: DesktopRenderGrant?,
) = WorkspaceWindowMenuContext(
    grant?.generation, profile.activeSlotId, profile.loadRevision, ui.workspaceModeRevision,
    ui.workMode, if (ui.stageRequested) ui.stage.groups?.activeId else null,
)

internal class WorkspaceWindowMenuScope(
    private val ui: WorkspaceUiState,
    private val grant: DesktopRenderGrant?,
    private val context: WorkspaceWindowMenuContext,
) {
    fun guard(window: CompositorWindow, surface: WorkspaceWindowMenuSurface): () -> Boolean {
        val owner = WorkspaceWindowMenuOwner(context, window, surface)
        return {
            grant != null && DesktopSessionCoordinator.isCurrent(grant) &&
                BridgeClient.statusFlow.value.connected && !ui.memory.switching && !ui.memory.exiting &&
                owner.matches(menuContext(ui, ProfileConfigStore.stateFlow.value, grant), BridgeClient.sceneFlow.value)
        }
    }
}

@Composable
internal fun rememberWorkspaceWindowMenuScope(ui: WorkspaceUiState): WorkspaceWindowMenuScope {
    val profile by ProfileConfigStore.stateFlow.collectAsState()
    val grant = LocalDesktopRenderGrant.current
    val context = menuContext(ui, profile, grant)
    return remember(ui, grant, context) { WorkspaceWindowMenuScope(ui, grant, context) }
}
