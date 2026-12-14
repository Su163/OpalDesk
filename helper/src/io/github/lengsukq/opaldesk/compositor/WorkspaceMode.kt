package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.ui.onTapOrContextAction

internal enum class WorkspaceMode { DESKTOP, STAGE, MULTITASK }

/** Sequence distinguishes a repeated SINGLE_TOP shortcut from a recomposition. */
internal class WorkspaceLaunchRequest(
    val sequence: Long,
    val mode: io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode?,
    val allowAutomatic: Boolean = true,
) {
    // The Activity owns the ticket. Replacing a renderer/composition must not replay it.
    private var consumed = false
    @Synchronized fun claim(): WorkspaceLaunchRequest? {
        if (consumed) return null
        consumed = true
        return this
    }
}

/** Shared input surface, with explicit mode-owned commands. */
@Composable
internal fun WorkspaceModeBackdrop(ui: WorkspaceUiState, stage: Boolean, fullscreen: Boolean) {
    val ctx = LocalContext.current
    val theme by remember(ctx) { io.github.lengsukq.opaldesk.prefs.DesktopThemePrefs.observe(ctx) }.collectAsState()
    Box(Modifier.fillMaxSize().then(if (ui.multitaskRequested && !fullscreen) Modifier.background(io.github.lengsukq.opaldesk.ui.OpalPalette.WindowCanvasBg) else Modifier)
        .desktopTouchGestures(theme.desktopGestures && !ui.isWidgetEditMode && !ui.hasAnyOpenOverlay() && !fullscreen) { gesture ->
            when (gesture) {
                DesktopGesture.OVERVIEW -> ui.openExposeOverview()
                DesktopGesture.SHOW_DESKTOP -> if (stage || ui.multitaskRequested) ui.openExposeOverview() else minimizeAllVisibleWindows(BridgeClient.sceneFlow.value)
                DesktopGesture.PREVIOUS_GROUP, DesktopGesture.NEXT_GROUP -> if (ui.multitaskRequested) {
                    val windows = BridgeClient.sceneFlow.value.visibleWindows.sortedBy { it.windowId }
                    val index = windows.indexOfFirst { it.focused }
                    val delta = if (gesture == DesktopGesture.NEXT_GROUP) 1 else -1
                    if (windows.size > 1) WorkspaceWindowActions.focus(ui, windows[(index + delta + windows.size) % windows.size])
                } else if (stage) {
                    val groups = ui.stage.groups
                    if (groups != null && groups.groups.size > 1) {
                        val current = groups.groups.indexOfFirst { it.id == groups.activeId }
                        val delta = if (gesture == DesktopGesture.NEXT_GROUP) 1 else -1
                        ui.stage.switchRequest = StageGroupSwitchRequest(groups.groups[(current + delta + groups.groups.size) % groups.groups.size].id)
                    }
                }
            }
        }
        .onTapOrContextAction(stage, fullscreen, ui.showSpotlight, ui.showAppDrawer, ui.showExposeOverview, ui.showControlCenter,
            ui.showDpiPopover, ui.showResolutionModal, ui.showShortcutsPopover, ui.showFeatureGuide, ui.showDexSettings,
            ui.showFaqModal, ui.contextMenuTarget, ui.guideIconMenuPos, ui.wallpaperMenuPos,
            onPrimaryTap = { ui.dexSettingsFocused = false; ui.dismissAllPopovers() },
            onContextAction = { pos ->
                ui.dismissAllPopovers()
                if (stage || ui.multitaskRequested) {
                    ui.controlCenterAnchor = PopoverAnchorSource.TOP_BAR
                    ui.controlCenterInitialTab = 0
                    ui.showControlCenter = true
                } else ui.wallpaperMenuPos = pos
            }))
}
