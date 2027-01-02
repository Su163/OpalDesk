package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.sendWindowActionAsyncImpl
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*
import io.github.lengsukq.opaldesk.ui.packText

/** Placement replaces desktop shortcuts and floating-window actions in the tiled workspace. */
@Composable
internal fun MultitaskContextMenu(
    ui: WorkspaceUiState, launcher: MultitaskLauncher, app: InstalledAppEntry?, request: CompositorWindow?,
    label: String, anchor: Offset, canvasW: Int, canvasH: Int, pinned: Boolean,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    fun text(cn: String, en: String) = if (zh) cn else en
    val scene by BridgeClient.sceneFlow.collectAsState()
    val layout = ui.multitask.currentLayout
    val key = request?.appKey ?: app?.appKey
    val opening = ui.contextMenuTarget
    val renderedGrant = LocalDesktopRenderGrant.current
    val grant = remember(opening) { renderedGrant }
    val window = remember(opening) {
        request ?: scene.windows.lastOrNull { it.appKey == key }
    }
    val owner = remember(opening) {
        layout?.let { MultitaskPlacementOwner.capture(ui.multitask.modeGeneration,
            ProfileConfigStore.stateFlow.value, scene, window, it) }
    }
    val profileId = window?.userId ?: app?.userId
    fun stillTargets(current: CompositorScene) = grant != null && multitaskProfileCurrent(ctx, ui, key, profileId) &&
        DesktopSessionCoordinator.isCurrent(grant) && BridgeClient.statusFlow.value.connected &&
        ui.multitaskRequested && !ui.memory.switching && !ui.memory.exiting &&
        owner?.ownsSource(ui.multitask.modeGeneration, ProfileConfigStore.stateFlow.value, current) == true &&
        current.visibleWindows.none { it.isFullscreen }
    if (layout == null || key == null || !stillTargets(scene)) {
        LaunchedEffect(opening) { if (ui.contextMenuTarget === opening) ui.contextMenuTarget = null }
        return
    }
    val invocation = remember(opening) { MultitaskMenuInvocation() }
    fun claim(): Boolean = invocation.claim(ui.contextMenuTarget === opening && stillTargets(BridgeClient.sceneFlow.value))
    fun place(target: Int? = null) {
        val current = BridgeClient.sceneFlow.value
        if (owner?.ownsDestination(target, current) == true && claim()) {
            if (!launcher.place(app, window, target)) invocation.retry()
        } else if (ui.contextMenuTarget === opening) ui.contextMenuTarget = null
    }
    val id = window?.windowId
    val rail = layout.previewTarget(id)
    val positions = layout.mainIds.size > 1
    if (canvasW <= 0 || canvasH <= 0) return
    val viewport = WindowMenuViewport(canvasW, canvasH, density.density, 0f, density.fontScale)
    val width = with(density) { viewport.menuWidth.toDp() }
    val firstFocus = remember(opening) { FocusRequester() }
    val view = LocalView.current
    LaunchedEffect(opening) {
        if (!view.isInTouchMode) {
            withFrameNanos { }
            runCatching { firstFocus.requestFocus() }
        }
    }
    Box(Modifier.fillMaxSize().zIndex(10_049f)
        .pointerInput(Unit) { detectTapGestures { ui.contextMenuTarget = null } })
    Layout(modifier = Modifier.fillMaxSize().zIndex(10_050f), content = {
        Column(Modifier.width(width)
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                    if (ui.contextMenuTarget === opening) ui.contextMenuTarget = null
                    true
                } else false
            }.focusGroup()
            .desktopPanelEntrance().desktopMenuGlass(OpalShapes.panel, elevation = 24.dp, overWindow = true)
            .pointerInput(Unit) { detectTapGestures {} }
            .desktopVerticalScroll(rememberScrollState()).padding(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (app != null) MultitaskIcon(app.pkg, app.userId, app.profileType, 22.dp)
                OpalText(label, maxLines = 1, color = OpalPalette.TextSecondary,
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            RetentionMenuRows(window, enabled = stillTargets(scene))
            PlacementRow(ChromeGlyph.MAXIMIZE, if (id == null) packText("ui.multitask_context_menu.open_in_main_area.79d83cc1", "Open in main area", "在主区打开", zh)
                else packText("ui.multitask_context_menu.focus_in_main_area.06ba0c99", "Focus in main area", "切换到主区", zh),
                modifier = Modifier.focusRequester(firstFocus)) { place() }
            if (rail != null) PlacementRow(ChromeGlyph.STAGE_MANAGER, if (id != null && layout.isMain(id))
                packText("ui.multitask_context_menu.swap_with_first_preview.e0bf6d0c", "Swap with first preview", "与首个预览交换", zh) else packText("ui.multitask_context_menu.add_to_previews.6961883d", "Add to previews", "加入预览栏", zh)) {
                place(rail)
            }
            if (positions) {
                OpalText(packText("ui.multitask_context_menu.choose_a_main_pane.fd5d6f65", "Choose a main pane", "选择主区位置", zh), fontSize = 11.sp,
                    color = OpalPalette.TextSecondary, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                val columns = ((width.value - 16) / 44f).toInt().coerceIn(1, 5)
                layout.mainIds.chunked(columns).forEachIndexed { row, ids ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        ids.forEachIndexed { col, pane ->
                            val cell = layout.slots[pane]
                            val physicalIndex = if (cell == null) -1 else layout.mainCells.indexOf(cell)
                            val number = if (physicalIndex >= 0) physicalIndex + 1 else row * columns + col + 1
                            val active = pane == id
                            val position = when {
                                layout.split == null -> null
                                number == 1 -> packText("ui.multitask_context_menu.upper.9be5b386", "Upper", "上屏", zh)
                                else -> packText("ui.multitask_context_menu.lower.3700a196", "Lower", "下屏", zh)
                            }
                            Box(Modifier.weight(1f).height(44.dp).padding(vertical = 2.dp).clip(OpalShapes.compact)
                                .background(if (active) OpalPalette.ChipActiveFill else OpalPalette.ChipFill)
                                .semantics { contentDescription = position ?: packText("ui.multitask_context_menu.pane_arg1.16f51bb0", "Pane {arg1}", "主区 {arg1}", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(number))); selected = active }
                                .desktopMotionClick { place(pane) },
                                contentAlignment = Alignment.Center) {
                                OpalText(position ?: number.toString(), color = if (active) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                .height(.5.dp).background(OpalPalette.DividerColor))
            PlacementRow(ChromeGlyph.APPS_GRID, if (pinned) packText("ui.multitask_context_menu.unpin_from_app_bar.986c8139", "Unpin from app bar", "从应用栏取消固定", zh)
                else text("固定到应用栏", "Pin to app bar")) {
                if (!claim()) return@PlacementRow
                AppPrefs.toggleDockPin(ctx, key)
                ui.contextMenuTarget = null
            }
            if (window != null && window.isLive && window.taskVerified && !window.isMinimized &&
                (request == null || MultitaskPlacementOwner.stillOccupiesCell(request, scene))) {
                val identity = MultitaskCellIdentity(window)
                val emphasisScope = MultitaskSlotScope(ui.multitask.modeGeneration, ProfileConfigStore.stateFlow.value, scene)
                val fixed = fixedBrowse(emphasisScope, layout, scene, window)
                if (fixed != null) PlacementRow(ChromeGlyph.MAXIMIZE, text("固定画面", "Pin picture")) {
                    if (!fixed.members.all { it.stillIn(BridgeClient.sceneFlow.value) } || !claim()) return@PlacementRow
                    ui.contextMenuTarget = null
                    ui.multitask.emphasis = null
                    ui.multitask.browsing = fixed
                }
                val magnifier = MultitaskEmphasis.capture(emphasisScope, layout, scene, window.windowId, density.density)
                if (magnifier != null && ui.multitask.emphasis == null) {
                    PlacementRow(ChromeGlyph.MAXIMIZE, text("临时放大此窗", "Enlarge this pane")) {
                        val fresh = BridgeClient.sceneFlow.value
                        val current = MultitaskSlotScope(ui.multitask.modeGeneration, ProfileConfigStore.stateFlow.value, fresh)
                        if (magnifier.render(current, ui.multitask.currentLayout, fresh) != null && claim()) {
                            ui.contextMenuTarget = null
                            ui.multitask.emphasis = magnifier
                        }
                    }
                }
                PlacementRow(ChromeGlyph.RELOAD, stringResource(R.string.window_header_reload)) {
                    if (!claim()) return@PlacementRow
                    BridgeClient.sendWindowActionAsyncImpl(window.windowId, BridgeProtocol.WinAction.RELOAD_APP,
                        grant, stillTargets = { current -> stillTargets(current) && identity.stillIn(current) })
                    ui.contextMenuTarget = null
                }
                PlacementRow(ChromeGlyph.MAXIMIZE, stringResource(R.string.taskbar_ctx_maximize)) {
                    if (!claim()) return@PlacementRow
                    BridgeClient.sendWindowActionAsyncImpl(window.windowId, BridgeProtocol.WinAction.TOGGLE_FULLSCREEN,
                        grant, stillTargets = { current -> stillTargets(current) && identity.stillIn(current) })
                    ui.contextMenuTarget = null
                }
            }
            if (window != null) PlacementRow(ChromeGlyph.CLOSE, stringResource(R.string.taskbar_ctx_close_win)) {
                if (!claim()) return@PlacementRow
                // Revalidate the task, display, workspace generation and slot both now and after the exit animation,
                // following the existing guarded tiled-drop dispatch. CLOSE_VERIFIED is restricted to floating windows.
                val identity = MultitaskCellIdentity(window)
                BridgeClient.sendWindowActionAsyncImpl(window.windowId, BridgeProtocol.WinAction.CLOSE, grant,
                    stillTargets = { current -> stillTargets(current) && identity.stillIn(current) })
                ui.contextMenuTarget = null
            }
        }
    }) { items, constraints ->
        val w = minOf(canvasW, constraints.maxWidth).coerceAtLeast(1)
        val h = minOf(canvasH, constraints.maxHeight).coerceAtLeast(1)
        val measuredViewport = WindowMenuViewport(w, h, density.density, 0f, density.fontScale)
        val panel = items.single().measure(Constraints(minWidth = measuredViewport.menuWidth,
            maxWidth = measuredViewport.menuWidth, maxHeight = measuredViewport.heightLimit))
        val at = measuredViewport.position(anchor, panel.height)
        layout(constraints.maxWidth, constraints.maxHeight) { panel.place(at.x, at.y) }
    }
}

/** A mouse release and a keyboard or accessibility action can arrive in the same frame. */
internal class MultitaskMenuInvocation {
    private var claimed = false
    fun claim(current: Boolean): Boolean {
        if (!current || claimed) return false
        claimed = true
        return true
    }
    fun retry() { claimed = false }
}

@Composable
private fun PlacementRow(icon: ChromeGlyph, title: String, modifier: Modifier = Modifier, action: () -> Unit) {
    val danger = icon == ChromeGlyph.CLOSE
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp).clip(OpalShapes.compact)
        .desktopMotionClick(onClick = action).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        OpalGlyphIcon(icon, if (danger) OpalPalette.AccentDanger else OpalPalette.AccentBlue, 16.dp)
        OpalText(title, color = if (danger) OpalPalette.AccentDanger else OpalPalette.TextPrimary,
            fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
