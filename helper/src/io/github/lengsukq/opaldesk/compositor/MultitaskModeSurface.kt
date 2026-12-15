package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.*

/** Keep a full app target visible. In a very narrow split pane, scroll the whole
 * strip instead of crushing the last tool or leaving a zero-width app scroller. */
internal data class MultitaskToolbar(
    val twoRows: Boolean, val presetOnTop: Boolean, val extraControls: Boolean,
    val scrollControls: Boolean, val scrollAll: Boolean,
) {
    companion object {
        const val TILE_DP = 44
        const val CONTROL_DP = 40
        const val GLYPH_DP = 20
        const val ICON_DP = 26
        const val PAGE_DP = 56
        private const val BOTH_EDGES_DP = 8

        fun resolve(width: Float, height: Float, hasWindow: Boolean, paged: Boolean): MultitaskToolbar {
            val rows = height >= 80f
            val preset = rows && width >= 290f
            val extra = !rows && hasWindow && width >= 520f
            val top = 2 + (if (hasWindow) 4 else 0) + (if (preset) 1 else 0)
            val bottom = 1 + (if (!rows) 2 else 0) + (if (!preset) 1 else 0) + (if (extra) 2 else 0)
            val needed = BOTH_EDGES_DP * 2 + (bottom + 1) * TILE_DP + (if (paged) PAGE_DP else 0)
            return MultitaskToolbar(rows, preset, extra, rows && width < BOTH_EDGES_DP + top * CONTROL_DP,
                width < needed)
        }
    }
}

@Composable
internal fun Modifier.multitaskSlot(r: WindowRect) = with(LocalDensity.current) {
    offset { IntOffset(r.left, r.top) }.size(r.width.toDp(), r.height.toDp())
}

/** Both running and pinned apps share the same hit area and transient state treatment.
 * The app gesture owner below is intentionally not wrapped in another clickable. */
@Composable
private fun Modifier.multitaskTile(active: Boolean = false): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val fill = when {
        active -> OpalPalette.ChipActiveFill
        hovered || focused -> OpalPalette.ChipFill
        else -> Color.Transparent
    }
    return size(MultitaskToolbar.TILE_DP.dp).clip(OpalShapes.control)
        .pointerHoverIcon(PointerIcon.Hand).hoverable(interaction)
        .onFocusChanged { focused = it.isFocused }.background(fill)
}

/** Replaces the Dock only while this mode is selected. Keep shortcuts reachable even with zero apps. */
@Composable
internal fun MultitaskModeSurface(
    ui: WorkspaceUiState, scene: CompositorScene, layout: MultitaskLayout, tray: SystemTrayInfo,
    pinned: List<String>, appLabels: Map<String, String>, modifier: Modifier,
) {
    val launcher = rememberMultitaskLauncher(ui)
    val density = LocalDensity.current
    val width = with(density) { layout.toolbar.width.toDp() }
    val stacked = layout.split != null
    val height = with(density) { if (stacked) 88.dp else layout.toolbar.height.toDp() }
    val room = layout.canvasBottom - layout.workspaceTop
    val canStack = MultitaskSplit.resolve(layout.toolbar.width, room, density.density) != null
    val bodyHeight = with(density) { room.toDp() - height }
    val availablePresets = MultitaskLayoutPolicy.availablePresets(width.value, bodyHeight.value, canStack)
    val toolbar = MultitaskToolbar.resolve(width.value, height.value, layout.primary != null, layout.pages > 1)
    val twoRows = toolbar.twoRows
    fun togglePicker() {
        val open = !ui.multitask.pickerOpen
        ui.dismissAllPopovers()
        ui.multitask.pickerOpen = open
    }
    val presetLabels = mapOf(
        MultitaskPreset.AUTO to R.string.multitask_layout_auto,
        MultitaskPreset.STACKED to R.string.multitask_layout_stacked,
        MultitaskPreset.STACKED_RIGHT to R.string.multitask_layout_stacked_right,
        MultitaskPreset.LEFT to R.string.multitask_layout_left,
        MultitaskPreset.RIGHT to R.string.multitask_layout_right,
        MultitaskPreset.TOP to R.string.multitask_layout_top,
        MultitaskPreset.DUAL to R.string.multitask_layout_dual,
        MultitaskPreset.GRID4 to R.string.multitask_layout_grid4,
        MultitaskPreset.GRID6 to R.string.multitask_layout_grid6,
        MultitaskPreset.TWIN to R.string.multitask_layout_twin,
        MultitaskPreset.TWIN_LEFT to R.string.multitask_layout_twin_left,
        MultitaskPreset.GRID4_RIGHT to R.string.multitask_layout_grid4_right,
        MultitaskPreset.GRID6_RIGHT to R.string.multitask_layout_grid6_right,
    )
    fun command(action: Int) {
        val target = BridgeClient.sceneFlow.value.focusedWindow ?: return
        if (!ui.multitaskRequested || ui.multitask.interacting || ui.multitask.launchInProgress) return
        ui.multitask.splitToolsOpen = false
        BridgeClient.sendWindowActionAsync(target.windowId, action)
    }
    val byId = remember(scene.windows) { scene.windows.associateBy { it.windowId } }
    val favorites = remember(pinned, ui.allApps, scene.windows) {
        val running = scene.windows.mapTo(mutableSetOf()) { it.appKey }
        val apps = ui.allApps.associateBy { it.appKey }
        pinned.filterNot { it in running }.mapNotNull { apps[it] }
    }
    Box(modifier) {
        layout.emptyLower?.let { area ->
            Box(Modifier.multitaskSlot(area).pointerInput(Unit) { detectTapGestures {} },
                contentAlignment = Alignment.Center) {
                Row(Modifier.clip(OpalShapes.capsule).background(OpalPalette.ChipActiveFill)
                    .desktopMotionClick { ui.toggleAppPicker() }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OpalGlyphIcon(ChromeGlyph.APPS_GRID, OpalPalette.AccentBlue, 20.dp)
                    OpalText(stringResource(R.string.multitask_split_add), color = OpalPalette.AccentBlue,
                        fontWeight = FontWeight.Medium, fontSize = 14.sp)
                }
            }
        }
        if (stacked) MultitaskSplitBar(ui, layout, byId, ::togglePicker)
        // Overlay, never reserve another row or cover the video. Retain the original app
        // strip and gesture owner while its active shortcut is being dragged out.
        if (stacked && ui.multitask.splitToolsOpen) {
            Box(Modifier.multitaskSlot(WindowRect(0, layout.toolbar.bottom, layout.toolbar.width, layout.canvasBottom))
                .pointerInput(Unit) { detectTapGestures { ui.multitask.splitToolsOpen = false } })
        }
        val tools = if (stacked && ui.multitask.splitToolsOpen) Modifier.offset { IntOffset(0, layout.toolbar.bottom) }
            .fillMaxWidth().height(height).desktopPanelEntrance()
            .graphicsLayer { alpha = if (ui.multitask.drag != null) 0f else 1f }
            .pointerInput(Unit) { detectTapGestures {} }
            .desktopMenuGlass(OpalShapes.panel, elevation = 12.dp, overWindow = true)
        else Modifier.multitaskSlot(layout.toolbar).background(OpalPalette.WindowCanvasBg)
        if (!stacked || ui.multitask.splitToolsOpen) Column(tools) {
            if (twoRows) {
                Row(Modifier.fillMaxWidth().height(MultitaskToolbar.CONTROL_DP.dp)
                    .then(if (toolbar.scrollControls) Modifier.desktopHorizontalScroll(rememberScrollState(), mapWheelToRow = true) else Modifier)
                    .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    MultitaskButton(ChromeGlyph.HOME_DESKTOP, stringResource(R.string.workspace_switch_to_desktop), MultitaskToolbar.CONTROL_DP.dp) {
                        ui.multitaskRequested = false
                    }
                    if (width >= 360.dp) OpalText("DeX", fontSize = 12.sp, color = OpalPalette.TextSecondary)
                    if (!toolbar.scrollControls) Spacer(Modifier.weight(1f))
                    if (width >= 460.dp) {
                        OpalText(tray.clockText, fontSize = 12.sp, color = OpalPalette.TextSecondary)
                        if (tray.batteryPct >= 0) OpalText("  ${tray.batteryPct}%", fontSize = 12.sp, color = OpalPalette.TextSecondary)
                    }
                    if (width >= 600.dp) {
                        Row(Modifier.height(MultitaskToolbar.CONTROL_DP.dp).clip(OpalShapes.control).desktopMotionClick { togglePicker() }
                            .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            MultitaskPresetDiagram(layout.preset, false)
                            OpalText(stringResource(R.string.multitask_layouts), fontSize = 12.sp)
                        }
                    } else if (toolbar.presetOnTop) {
                        MultitaskButton(ChromeGlyph.STAGE_MANAGER, stringResource(R.string.multitask_layouts), MultitaskToolbar.CONTROL_DP.dp) {
                            togglePicker()
                        }
                    }
                    if (layout.primary != null) {
                        MultitaskButton(ChromeGlyph.BACK, stringResource(R.string.window_header_back), MultitaskToolbar.CONTROL_DP.dp) { command(BridgeProtocol.WinAction.SEND_BACK) }
                        MultitaskButton(ChromeGlyph.MINIMIZE, stringResource(R.string.multitask_minimize), MultitaskToolbar.CONTROL_DP.dp) { command(BridgeProtocol.WinAction.MINIMIZE) }
                        MultitaskButton(ChromeGlyph.MAXIMIZE, stringResource(R.string.stage_true_fullscreen), MultitaskToolbar.CONTROL_DP.dp) { command(BridgeProtocol.WinAction.TOGGLE_FULLSCREEN) }
                        MultitaskButton(ChromeGlyph.CLOSE, stringResource(R.string.taskbar_ctx_close_win), MultitaskToolbar.CONTROL_DP.dp) { command(BridgeProtocol.WinAction.CLOSE) }
                    }
                    MultitaskButton(ChromeGlyph.CONTROL_CENTER, stringResource(R.string.taskbar_cc_title), MultitaskToolbar.CONTROL_DP.dp) {
                        ui.dismissAllPopovers()
                        ui.controlCenterAnchor = PopoverAnchorSource.TOP_BAR
                        ui.controlCenterInitialTab = 0
                        ui.showControlCenter = true
                    }
                }
            }
            Row(Modifier.fillMaxWidth().weight(1f)
                .then(if (toolbar.scrollAll) Modifier.desktopHorizontalScroll(rememberScrollState(), mapWheelToRow = true) else Modifier)
                .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!twoRows) MultitaskButton(ChromeGlyph.HOME_DESKTOP, stringResource(R.string.workspace_switch_to_desktop)) {
                    ui.multitaskRequested = false
                }
                MultitaskButton(ChromeGlyph.APPS_GRID, stringResource(R.string.taskbar_hidden_dock_apps)) { ui.toggleAppPicker() }
            val strip = if (toolbar.scrollAll) Modifier else Modifier.weight(1f)
                .desktopHorizontalScroll(rememberScrollState(), mapWheelToRow = true)
            Row(strip.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                // Stable launch order here, independent of rail swaps. Minimized windows remain restorable.
                for (window in scene.windows.sortedBy { it.windowId }) key(window.windowId) {
                    val active = layout.primary == window.windowId
                    val name = rememberWindowAppTitle(window, appLabels[window.appKey])
                    Box(Modifier.multitaskTile(active)
                        .multitaskAppActions(ui, launcher, name, window = window)
                        .semantics { contentDescription = name; selected = active },
                        contentAlignment = Alignment.Center) {
                        MultitaskIcon(window.pkg, window.userId, window.profileType, MultitaskToolbar.ICON_DP.dp)
                        if (!window.isMinimized) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp)
                            .size(if (active) 13.dp else 4.dp, 3.dp).clip(OpalShapes.capsule)
                            .background(if (active) OpalPalette.AccentBlue else if (layout.isMain(window.windowId)) OpalPalette.AccentBlue.copy(alpha = .5f) else OpalPalette.TextSecondary))
                    }
                }
                if (favorites.isNotEmpty() && byId.isNotEmpty()) OpalTopPillDivider()
                for (app in favorites) key(app.appKey) {
                    Box(Modifier.multitaskTile()
                        .multitaskAppActions(ui, launcher, app.label, app = app)
                        .semantics { contentDescription = app.label },
                        contentAlignment = Alignment.Center) {
                        MultitaskIcon(app.pkg, app.userId, app.profileType, MultitaskToolbar.ICON_DP.dp)
                    }
                }
            }
            if (layout.pages > 1) {
                val page = stringResource(R.string.multitask_page, layout.page + 1, layout.pages)
                Box(Modifier.size(MultitaskToolbar.PAGE_DP.dp, MultitaskToolbar.TILE_DP.dp).clip(OpalShapes.control).background(OpalPalette.ChipActiveFill)
                    .semantics { contentDescription = page }
                    .desktopMotionClick { ui.multitask.page = (layout.page + 1) % layout.pages }, contentAlignment = Alignment.Center) {
                    OpalText("${layout.page + 1}/${layout.pages} ›", color = OpalPalette.AccentBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (!toolbar.presetOnTop) {
                MultitaskButton(ChromeGlyph.STAGE_MANAGER, stringResource(R.string.multitask_layouts)) {
                    togglePicker()
                }
            }
            if (!twoRows) {
                if (toolbar.extraControls) {
                    MultitaskButton(ChromeGlyph.BACK, stringResource(R.string.window_header_back)) { command(BridgeProtocol.WinAction.SEND_BACK) }
                    MultitaskButton(ChromeGlyph.CLOSE, stringResource(R.string.taskbar_ctx_close_win)) { command(BridgeProtocol.WinAction.CLOSE) }
                }
                MultitaskButton(ChromeGlyph.CONTROL_CENTER, stringResource(R.string.taskbar_cc_title)) {
                    ui.dismissAllPopovers()
                    ui.controlCenterAnchor = PopoverAnchorSource.TOP_BAR
                    ui.controlCenterInitialTab = 0
                    ui.showControlCenter = true
                }
            }
            }
        }
        if (layout.primary == null) {
            Box(Modifier.multitaskSlot(layout.main).background(
                if (ui.multitask.drag?.target == 0) OpalPalette.AccentBlue.copy(alpha = .14f) else Color.Transparent), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 350.dp).liquidGlassSurface(OpalShapes.panel)
                    .desktopMotionClick { ui.toggleAppPicker() }.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    OpalGlyphIcon(ChromeGlyph.APPS_GRID, OpalPalette.AccentBlue, 28.dp)
                    OpalText(stringResource(R.string.multitask_open), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    OpalText(stringResource(if (layout.preset.isStacked) R.string.multitask_split_hint else R.string.multitask_hint),
                        fontSize = 12.sp, color = OpalPalette.TextSecondary,
                        textAlign = TextAlign.Center)
                }
            }
        }
        if (ui.multitask.pickerOpen) {
            MultitaskPresetPicker(ui, layout, presetLabels, availablePresets) { ui.multitask.pickerOpen = false }
        }
        // A one-window canvas has no permanent rail. Reveal the exact future rail only
        // while a new shortcut is dragged; the main app stays mounted underneath.
        val launcherDrag = ui.multitask.drag?.takeIf { it.app != null }
        if (launcherDrag != null) layout.newAppRail?.let { rail ->
            val selected = launcherDrag.target == MultitaskLayout.NEW_RAIL_TARGET
            Box(Modifier.multitaskSlot(rail)
                .background(OpalPalette.AccentBlue.copy(alpha = if (selected) .23f else .10f))
                .border(if (selected) 2.dp else 1.dp, OpalPalette.AccentBlue),
                contentAlignment = Alignment.Center) {
                OpalGlyphIcon(ChromeGlyph.APPS_GRID, OpalPalette.AccentBlue, 24.dp)
            }
        }
        MultitaskDragBadge(ui, layout, byId)
    }
}

/** Reuse DeX's layout-preview component, backed by the independent topology rather than a snap command. */
@Composable
internal fun MultitaskPresetDiagram(preset: MultitaskPreset, selected: Boolean) {
    val panes = remember(preset) {
        val count = when (preset) {
            MultitaskPreset.GRID4, MultitaskPreset.GRID4_RIGHT -> 5
            MultitaskPreset.GRID6, MultitaskPreset.GRID6_RIGHT -> 7
            MultitaskPreset.TWIN, MultitaskPreset.TWIN_LEFT -> 12
            else -> 4
        }
        val sample = MultitaskLayoutPolicy.plan(1000, 800, 1f, 0f, (1..count).toList(), 0, preset)!!
        val top = if (sample.split == null) sample.toolbar.bottom else sample.workspaceTop
        val height = (800 - top).toFloat()
        sample.slots.values.map { r ->
            Rect(r.left / 1000f, (r.top - top) / height, r.right / 1000f, (r.bottom - top) / height)
        }
    }
    TilingLayoutPreviewIcon(panes, primary = 0, secondaryPrimary = if (preset.isTwin || preset.isStacked) 1 else null, tint = if (selected) OpalPalette.AccentBlue else OpalPalette.TextSecondary, size = 28.dp)
}
