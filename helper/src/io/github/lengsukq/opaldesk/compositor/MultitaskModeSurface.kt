package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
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

@Composable
private fun Modifier.multitaskSlot(r: WindowRect) = with(LocalDensity.current) {
    offset { IntOffset(r.left, r.top) }.size(r.width.toDp(), r.height.toDp())
}

/** Replaces the Dock only while this mode is selected. Keep shortcuts reachable even with zero apps. */
@Composable
internal fun MultitaskModeSurface(
    ui: WorkspaceUiState, scene: CompositorScene, layout: MultitaskLayout, tray: SystemTrayInfo,
    pinned: List<String>, appLabels: Map<String, String>, modifier: Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberDesktopCommandScope()
    val width = with(LocalDensity.current) { layout.toolbar.width.toDp() }
    val height = with(LocalDensity.current) { layout.toolbar.height.toDp() }
    val bodyHeight = with(LocalDensity.current) { (layout.main.bottom - layout.toolbar.bottom).toDp() }
    val availablePresets = MultitaskLayoutPolicy.availablePresets(width.value, bodyHeight.value)
    val twoRows = height >= 80.dp
    var layoutPicker by remember { mutableStateOf(false) }
    val presetLabels = mapOf(
        MultitaskPreset.AUTO to R.string.multitask_layout_auto,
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
        if (!ui.multitaskRequested || ui.multitask.drag != null || ui.multitask.launchInProgress) return
        BridgeClient.sendWindowActionAsync(target.windowId, action)
    }
    val byId = remember(scene.windows) { scene.windows.associateBy { it.windowId } }
    val favorites = remember(pinned, ui.allApps, scene.windows) {
        val running = scene.windows.mapTo(mutableSetOf()) { it.appKey }
        val apps = ui.allApps.associateBy { it.appKey }
        pinned.filterNot { it in running }.mapNotNull { apps[it] }
    }
    Box(modifier) {
        Column(Modifier.multitaskSlot(layout.toolbar)
            .background(OpalPalette.WindowCanvasBg)) {
            if (twoRows) {
                Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    MultitaskButton(ChromeGlyph.HOME_DESKTOP, stringResource(R.string.workspace_switch_to_desktop), 40.dp) {
                        ui.multitaskRequested = false
                    }
                    if (width >= 310.dp) OpalText("DeX", fontSize = 12.sp, color = OpalPalette.TextSecondary)
                    Spacer(Modifier.weight(1f))
                    if (width >= 460.dp) {
                        OpalText(tray.clockText, fontSize = 12.sp, color = OpalPalette.TextSecondary)
                        if (tray.batteryPct >= 0) OpalText("  ${tray.batteryPct}%", fontSize = 12.sp, color = OpalPalette.TextSecondary)
                    }
                    if (width >= 600.dp) {
                        Row(Modifier.height(40.dp).clip(OpalShapes.compact).clickable { layoutPicker = !layoutPicker }
                            .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            MultitaskPresetDiagram(layout.preset, false)
                            OpalText(stringResource(R.string.multitask_layouts), fontSize = 12.sp)
                        }
                    } else if (width >= 350.dp) {
                        MultitaskButton(ChromeGlyph.STAGE_MANAGER, stringResource(R.string.multitask_layouts), 40.dp) {
                            layoutPicker = !layoutPicker
                        }
                    }
                    if (layout.primary != null) {
                        MultitaskButton(ChromeGlyph.BACK, stringResource(R.string.window_header_back), 40.dp) { command(BridgeProtocol.WinAction.SEND_BACK) }
                        MultitaskButton(ChromeGlyph.MINIMIZE, stringResource(R.string.multitask_minimize), 40.dp) { command(BridgeProtocol.WinAction.MINIMIZE) }
                        MultitaskButton(ChromeGlyph.MAXIMIZE, stringResource(R.string.stage_true_fullscreen), 40.dp) { command(BridgeProtocol.WinAction.TOGGLE_FULLSCREEN) }
                        MultitaskButton(ChromeGlyph.CLOSE, stringResource(R.string.taskbar_ctx_close_win), 40.dp) { command(BridgeProtocol.WinAction.CLOSE) }
                    }
                    MultitaskButton(ChromeGlyph.CONTROL_CENTER, stringResource(R.string.taskbar_cc_title), 40.dp) {
                        ui.dismissAllPopovers()
                        ui.controlCenterAnchor = PopoverAnchorSource.TOP_BAR
                        ui.controlCenterInitialTab = 0
                        ui.showControlCenter = true
                    }
                }
            }
            Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (!twoRows) MultitaskButton(ChromeGlyph.HOME_DESKTOP, stringResource(R.string.workspace_switch_to_desktop)) {
                    ui.multitaskRequested = false
                }
                MultitaskButton(ChromeGlyph.APPS_GRID, stringResource(R.string.taskbar_hidden_dock_apps)) { ui.toggleAppPicker() }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                // Stable launch order here, independent of rail swaps. Minimized windows remain restorable.
                for (window in scene.windows.sortedBy { it.windowId }) key(window.windowId) {
                    val active = layout.primary == window.windowId
                    val name = rememberWindowAppTitle(window, appLabels[window.appKey])
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(9.dp))
                        .then(if (window.windowId in layout.slots && layout.slots.size > 1) rememberMultitaskSource(ui, layout, window.windowId, toolbar = true) else Modifier)
                        .background(if (active) OpalPalette.ChipActiveFill else Color.Transparent)
                        .semantics { contentDescription = name; selected = active }
                        .clickable(enabled = !ui.multitask.launchInProgress) {
                            ui.dismissAllPopovers()
                            ui.dexSettingsFocused = false
                            WorkspaceWindowActions.focus(ui, window)
                        }, contentAlignment = Alignment.Center) {
                        MultitaskIcon(window.pkg, window.userId, window.profileType, 26.dp)
                        if (!window.isMinimized) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp)
                            .size(if (active) 13.dp else 4.dp, 3.dp).clip(OpalShapes.capsule)
                            .background(if (active) OpalPalette.AccentBlue else if (layout.isMain(window.windowId)) OpalPalette.AccentBlue.copy(alpha = .5f) else OpalPalette.TextSecondary))
                    }
                }
                if (favorites.isNotEmpty() && byId.isNotEmpty()) OpalTopPillDivider()
                for (app in favorites) key(app.appKey) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp))
                        .then(rememberMultitaskLauncherSource(ui, layout, app, scope))
                        .semantics { contentDescription = app.label }
                        .clickable(enabled = !ui.multitask.launchInProgress) {
                            ui.dexSettingsFocused = false
                            launchOrToggleDockAppAction(ctx, scope, ui, scene, app.pkg, app.activityClass, app.userId)
                        }, contentAlignment = Alignment.Center) {
                        MultitaskIcon(app.pkg, app.userId, app.profileType, 26.dp)
                    }
                }
            }
            if (layout.pages > 1) {
                val page = stringResource(R.string.multitask_page, layout.page + 1, layout.pages)
                Box(Modifier.size(56.dp, 44.dp).clip(OpalShapes.compact).background(OpalPalette.ChipActiveFill)
                    .semantics { contentDescription = page }
                    .clickable { ui.multitask.page = (layout.page + 1) % layout.pages }, contentAlignment = Alignment.Center) {
                    OpalText("${layout.page + 1}/${layout.pages} ›", color = OpalPalette.AccentBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (!twoRows) {
                if (width >= 350.dp) MultitaskButton(ChromeGlyph.STAGE_MANAGER, stringResource(R.string.multitask_layouts)) {
                    layoutPicker = !layoutPicker
                }
                if (layout.primary != null && width >= 520.dp) {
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
                    .clickable { ui.toggleAppPicker() }.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    OpalGlyphIcon(ChromeGlyph.APPS_GRID, OpalPalette.AccentBlue, 28.dp)
                    OpalText(stringResource(R.string.multitask_open), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    OpalText(stringResource(R.string.multitask_hint), fontSize = 12.sp, color = OpalPalette.TextSecondary,
                        textAlign = TextAlign.Center)
                }
            }
        }
        if (layoutPicker) {
            Box(Modifier.fillMaxSize().clickable { layoutPicker = false })
            Column(Modifier.align(Alignment.TopEnd).padding(top = height, end = 8.dp)
                .width(220.dp).heightIn(max = bodyHeight).liquidGlassSurface(OpalShapes.panel).verticalScroll(rememberScrollState()).padding(8.dp)) {
                OpalText(stringResource(R.string.multitask_layouts), Modifier.padding(8.dp), fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold)
                val current = ui.multitask.preset ?: io.github.lengsukq.opaldesk.prefs.AppPrefs.sharedPrefs(ctx)
                    ?.getString("multitask_layout_preset", null)?.let { n -> MultitaskPreset.entries.firstOrNull { it.name == n } }
                    ?: MultitaskPreset.AUTO
                for ((preset, resource) in presetLabels) {
                    if (preset !in availablePresets) continue
                    Row(Modifier.fillMaxWidth().height(44.dp).clip(OpalShapes.compact)
                        .background(if (current == preset) OpalPalette.ChipActiveFill else Color.Transparent)
                        .semantics { selected = current == preset }
                        .clickable {
                            ui.multitask.preset = preset
                            ui.multitask.page = 0
                            io.github.lengsukq.opaldesk.prefs.AppPrefs.sharedPrefs(ctx)?.edit()
                                ?.putString("multitask_layout_preset", preset.name)?.apply()
                            layoutPicker = false
                        }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        MultitaskPresetDiagram(preset, current == preset)
                        Spacer(Modifier.width(10.dp))
                        OpalText(stringResource(resource), fontSize = 13.sp,
                            color = if (current == preset) OpalPalette.AccentBlue else OpalPalette.TextPrimary)
                    }
                }
                if (MultitaskPreset.GRID6 in availablePresets) {
                    OpalText(stringResource(R.string.multitask_layout_quota_hint), Modifier.padding(8.dp),
                        fontSize = 11.sp, color = OpalPalette.TextSecondary)
                }
                val slot by io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.stateFlow.collectAsState()
                WorkspaceMemoryButton(slot.activeSavedSlot, io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode.MULTITASK,
                    modifier = Modifier.fillMaxWidth(), compact = true)
            }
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
private fun MultitaskPresetDiagram(preset: MultitaskPreset, selected: Boolean) {
    val panes = remember(preset) {
        val count = when (preset) {
            MultitaskPreset.GRID4, MultitaskPreset.GRID4_RIGHT -> 5
            MultitaskPreset.GRID6, MultitaskPreset.GRID6_RIGHT -> 7
            else -> 4
        }
        val sample = MultitaskLayoutPolicy.plan(1000, 800, 1f, 0f, (1..count).toList(), 0, preset)!!
        val top = sample.toolbar.bottom
        val height = (800 - top).toFloat()
        sample.slots.values.map { r ->
            Rect(r.left / 1000f, (r.top - top) / height, r.right / 1000f, (r.bottom - top) / height)
        }
    }
    TilingLayoutPreviewIcon(panes, primary = 0, secondaryPrimary = if (preset.isTwin) 1 else null, tint = if (selected) OpalPalette.AccentBlue else OpalPalette.TextSecondary, size = 28.dp)
}
