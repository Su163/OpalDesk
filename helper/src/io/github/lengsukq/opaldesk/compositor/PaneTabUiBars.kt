package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalShapes
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.desktopMenuGlass
import io.github.lengsukq.opaldesk.ui.desktopMotionClick

/**
 * The visible dual-main pane tab bars.
 *
 * Only [PaneTabLayouts] presets (TWIN / TWIN_LEFT / STACKED / STACKED_RIGHT with two main slots)
 * compose this host, so every other layout keeps its existing interaction. The bars are overlays
 * inside the two main panes; they never reserve layout space or resize a native buffer.
 */

private sealed interface PaneTabPopup {
    data class Tab(val slot: PaneTabSlot, val key: String) : PaneTabPopup
    data class Add(val slot: PaneTabSlot) : PaneTabPopup
}

@Composable
internal fun PaneTabHost(
    ui: WorkspaceUiState,
    scene: CompositorScene,
    layout: MultitaskLayout,
    appLabels: Map<String, String>,
) {
    val capability = PaneTabLayouts.capability(layout) ?: return
    val state = ui.multitask
    val tabs = state.paneTabs
    val actions = rememberPaneTabUiActions(ui)
    // Read the reconcile inputs in composition so any change re-runs the SideEffect below.
    val switching = state.paneTabSwitching
    val seeded = state.paneTabSeededSlots
    val pendingTarget = state.pendingMainTarget
    val launching = state.launchInProgress
    val interacting = state.interacting
    var popup by remember(layout.preset) { mutableStateOf<PaneTabPopup?>(null) }
    val zh = LocalConfiguration.current.locales[0].language == "zh"

    SideEffect {
        val mains = List(PaneTabSlot.entries.size) { index ->
            layout.mainIds.getOrNull(index)
                ?.let { id -> scene.windows.firstOrNull { it.windowId == id } }
                ?.let(PaneTabEntry::from)
        }
        val adopt = state.paneTabs.pendingSwitch == null && !state.paneTabSwitching && state.pendingMainTarget == null &&
            !state.launchInProgress && !state.interacting
        val result = PaneTabUiPolicy.reconcile(state.paneTabs, mains, state.paneTabSeededSlots, scene.windows, adopt)
        if (result.state != state.paneTabs) state.paneTabs = result.state
        if (result.seeded != state.paneTabSeededSlots) state.paneTabSeededSlots = result.seeded
    }

    val activePopup = popup?.takeIf { p ->
        when (p) {
            is PaneTabPopup.Tab -> state.paneTabs.group(p.slot).contains(p.key)
            is PaneTabPopup.Add -> true
        }
    }
    @Suppress("UNUSED_VARIABLE")
    val observed = listOf(switching, seeded, pendingTarget, launching, interacting)

    Box(Modifier.fillMaxSize()) {
        if (activePopup != null) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { popup = null } })
        }
        for (slot in PaneTabSlot.entries) {
            val mainId = layout.mainIds.getOrNull(slot.ordinal) ?: continue
            val cell = layout.slots[mainId] ?: continue
            key(slot, mainId, capability.preset) {
                Box(Modifier.multitaskSlot(cell)) {
                    PaneTabBar(
                        ui = ui,
                        scene = scene,
                        layout = layout,
                        slot = slot,
                        capability = capability,
                        appLabels = appLabels,
                        zh = zh,
                        modifier = Modifier.align(Alignment.TopStart).fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        onSwitchTab = { key -> popup = null; actions.switchTo(slot, key) },
                        onCloseTab = { key -> popup = null; actions.closeTab(slot, key) },
                        onOpenTabMenu = { key -> popup = PaneTabPopup.Tab(slot, key) },
                        onOpenAddMenu = { popup = PaneTabPopup.Add(slot) },
                    )
                    val shown = activePopup
                    if (shown is PaneTabPopup.Tab && shown.slot == slot) {
                        PaneTabTabMenu(
                            ui, scene, layout, capability, slot, shown.key, appLabels, actions, zh,
                            onDismiss = { popup = null },
                            modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 46.dp),
                        )
                    }
                    if (shown is PaneTabPopup.Add && shown.slot == slot) {
                        PaneTabAddMenu(
                            ui, scene, layout, slot, appLabels, actions, zh,
                            onDismiss = { popup = null },
                            modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 46.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneTabBar(
    ui: WorkspaceUiState,
    scene: CompositorScene,
    layout: MultitaskLayout,
    slot: PaneTabSlot,
    capability: PaneTabLayoutCapability,
    appLabels: Map<String, String>,
    zh: Boolean,
    modifier: Modifier,
    onSwitchTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onOpenTabMenu: (String) -> Unit,
    onOpenAddMenu: () -> Unit,
) {
    val tabs = ui.multitask.paneTabs
    val group = tabs.group(slot)
    val pending = tabs.pendingSwitch?.takeIf { it.slot == slot }
    val scroll = rememberScrollState()
    Row(
        modifier.desktopMenuGlass(OpalShapes.capsule, elevation = 10.dp, overWindow = true)
            .heightIn(min = 36.dp)
            .padding(horizontal = 5.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f, fill = false).horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            group.tabs.forEach { entry ->
                val window = PaneTabUiPolicy.resolution(entry, scene.windows).window
                key(entry.key) {
                    PaneTabChip(
                        entry = entry,
                        window = window,
                        marks = PaneTabUiPolicy.marks(entry, window, group.selectedKey == entry.key, pending?.key == entry.key),
                        title = PaneTabUiPolicy.title(entry, window, appLabels),
                        selected = group.selectedKey == entry.key,
                        zh = zh,
                        onSwitch = { onSwitchTab(entry.key) },
                        onClose = { onCloseTab(entry.key) },
                        onMenu = { onOpenTabMenu(entry.key) },
                    )
                }
            }
            if (group.tabs.isEmpty()) {
                OpalText(
                    if (zh) "本区无标签 · 点＋添加" else "No tabs · + to add",
                    fontSize = 11.sp, color = OpalPalette.TextSecondary,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
        }
        PaneTabTextButton(
            label = "＋",
            description = if (zh) "添加标签" else "Add tab",
            tint = OpalPalette.AccentBlue,
            onClick = onOpenAddMenu,
        )
    }
}

@Composable
private fun PaneTabChip(
    entry: PaneTabEntry,
    window: CompositorWindow?,
    marks: PaneTabMarks,
    title: String,
    selected: Boolean,
    zh: Boolean,
    onSwitch: () -> Unit,
    onClose: () -> Unit,
    onMenu: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val fill = when {
        selected -> OpalPalette.ChipActiveFill
        marks.pending -> OpalPalette.AccentBlue.copy(alpha = .12f)
        else -> Color.Transparent
    }
    val stateText = buildString {
        if (selected) append(if (zh) "已选中 " else "Selected ")
        if (marks.unloaded) append(if (zh) "未加载 " else "Not loaded ")
        if (marks.pending) append(if (zh) "切换中 " else "Switching ")
        if (marks.manualProtected) append(if (zh) "手动保护 " else "Manually protected ")
        if (marks.temporaryProtected) append(if (zh) "临时保护 " else "Temporarily protected ")
        if (marks.appProtected) append(if (zh) "应用保护 " else "App protected ")
        if (marks.hibernated) append(if (zh) "休眠 " else "Hibernated ")
        else if (marks.minimized) append(if (zh) "后台 " else "Background ")
    }
    Row(
        Modifier.height(30.dp).clip(shape).background(fill)
            .then(if (marks.pending) Modifier.border(1.dp, OpalPalette.AccentBlue, shape) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.height(30.dp).desktopMotionClick(onClick = onSwitch).semantics {
                contentDescription = "$stateText$title"
                role = Role.Button
                this.selected = selected
            }.padding(start = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MultitaskIcon(entry.pkg, entry.userId, entry.profileType, 14.dp)
            OpalText(
                title,
                color = when {
                    marks.unloaded -> OpalPalette.TextMuted
                    selected -> OpalPalette.TextPrimary
                    else -> OpalPalette.TextSecondary
                },
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.widthIn(max = 112.dp),
            )
            if (marks.protected) OpalGlyphIcon(ChromeGlyph.LOCK, OpalPalette.AccentAmber, 11.dp)
            if (marks.sleeping) {
                OpalText(
                    if (marks.hibernated) "zz" else "z",
                    fontSize = 9.sp, color = OpalPalette.AccentAmber, fontWeight = FontWeight.SemiBold, maxLines = 1,
                )
            }
            if (marks.pending) OpalText("…", fontSize = 12.sp, color = OpalPalette.AccentBlue, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        PaneTabIconButton(
            glyph = ChromeGlyph.CLOSE,
            description = if (zh) "关闭标签 $title" else "Close tab $title",
            tint = OpalPalette.TextSecondary,
            size = 24.dp,
            onClick = onClose,
        )
        PaneTabTextButton(
            label = "⋯",
            description = if (zh) "标签菜单 $title" else "Tab menu $title",
            onClick = onMenu,
            size = 24.dp,
        )
    }
}

@Composable
private fun PaneTabIconButton(
    glyph: ChromeGlyph,
    description: String,
    tint: Color,
    size: Dp = 28.dp,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(8.dp)).semantics {
            contentDescription = description
            role = Role.Button
        }.desktopMotionClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        OpalGlyphIcon(glyph, tint, size * .48f)
    }
}

@Composable
private fun PaneTabTextButton(
    label: String,
    description: String,
    onClick: () -> Unit,
    size: Dp = 28.dp,
    tint: Color = OpalPalette.TextSecondary,
    fontSize: TextUnit = 15.sp,
) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(8.dp)).semantics {
            contentDescription = description
            role = Role.Button
        }.desktopMotionClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        OpalText(label, color = tint, fontSize = fontSize, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun PaneTabMenuDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp).height(.5.dp).background(OpalPalette.DividerColor))
}

@Composable
private fun PaneTabMenuRow(
    title: String,
    hint: String? = null,
    glyph: ChromeGlyph? = null,
    iconEntry: PaneTabEntry? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> OpalPalette.TextMuted
        danger -> OpalPalette.AccentDanger
        else -> OpalPalette.TextPrimary
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(OpalShapes.compact)
            .desktopMotionClick(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when {
            iconEntry != null -> MultitaskIcon(iconEntry.pkg, iconEntry.userId, iconEntry.profileType, 18.dp)
            glyph != null -> OpalGlyphIcon(
                glyph,
                if (danger) OpalPalette.AccentDanger else OpalPalette.AccentBlue.copy(alpha = if (enabled) 1f else .4f),
                14.dp,
            )
        }
        Column(Modifier.weight(1f)) {
            OpalText(title, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (hint != null) OpalText(hint, color = OpalPalette.TextSecondary, fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
private fun PaneTabTabMenu(
    ui: WorkspaceUiState,
    scene: CompositorScene,
    layout: MultitaskLayout,
    capability: PaneTabLayoutCapability,
    slot: PaneTabSlot,
    key: String,
    appLabels: Map<String, String>,
    actions: PaneTabUiActions,
    zh: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    val tabs = ui.multitask.paneTabs
    val group = tabs.group(slot)
    val entry = group.tabs.firstOrNull { it.key == key } ?: return
    val resolution = PaneTabUiPolicy.resolution(entry, scene.windows)
    val window = resolution.window
    val title = PaneTabUiPolicy.title(entry, window, appLabels)
    val status = when {
        resolution.ambiguous -> if (zh) "匹配到多个同名窗口" else "Multiple matching windows"
        window == null -> if (zh) "未加载 · 点击后启动" else "Not loaded · tap to launch"
        window.isHibernated -> if (zh) "休眠中" else "Hibernated"
        window.isMinimized -> if (zh) "后台运行" else "In background"
        else -> if (zh) "运行中" else "Running"
    }
    val index = group.indexOf(key)
    val lastIndex = group.tabs.lastIndex
    val vertical = capability.axis == PaneTabAxis.VERTICAL
    val prevLabel = if (vertical) (if (zh) "上移" else "Move up") else (if (zh) "左移" else "Move left")
    val nextLabel = if (vertical) (if (zh) "下移" else "Move down") else (if (zh) "右移" else "Move right")
    Column(
        modifier.desktopMenuGlass(OpalShapes.panel, elevation = 22.dp, overWindow = true)
            .widthIn(max = 286.dp).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MultitaskIcon(entry.pkg, entry.userId, entry.profileType, 22.dp)
            Column(Modifier.weight(1f)) {
                OpalText(title, color = OpalPalette.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                OpalText(status, color = OpalPalette.TextSecondary, fontSize = 10.sp, maxLines = 1)
            }
        }
        PaneTabMenuDivider()
        RetentionMenuRows(window, enabled = window != null && !resolution.ambiguous)
        if (group.selectedKey != key) {
            PaneTabMenuRow(
                title = if (zh) "切换到此标签" else "Switch to this tab",
                glyph = ChromeGlyph.MAXIMIZE,
                enabled = window != null && !resolution.ambiguous,
                onClick = { onDismiss(); actions.switchTo(slot, key) },
            )
        }
        PaneTabMenuRow(
            title = prevLabel, glyph = if (vertical) ChromeGlyph.CHEVRON_UP else ChromeGlyph.TILE_LEFT,
            enabled = index > 0,
            onClick = { actions.reorder(slot, key, index - 1) },
        )
        PaneTabMenuRow(
            title = nextLabel, glyph = if (vertical) ChromeGlyph.CHEVRON_DOWN else ChromeGlyph.TILE_RIGHT,
            enabled = index in 0 until lastIndex,
            onClick = { actions.reorder(slot, key, index + 1) },
        )
        PaneTabMenuDivider()
        PaneTabMenuRow(
            title = if (zh) "移到另一区" else "Move to other pane",
            hint = if (group.tabs.size <= 1) (if (zh) "先在本区添加另一个标签" else "Add another tab to this pane first") else null,
            glyph = ChromeGlyph.STAGE_MANAGER,
            enabled = group.tabs.size > 1,
            onClick = { onDismiss(); actions.moveToOtherGroup(slot, key) },
        )
        PaneTabMenuRow(
            title = if (zh) "移回预览（取消分组）" else "Move back to previews",
            hint = if (zh) "只取消分组，不关闭窗口" else "Ungroups only; the window stays open",
            glyph = ChromeGlyph.APPS_GRID,
            onClick = { onDismiss(); actions.moveToPreview(slot, key) },
        )
        PaneTabMenuDivider()
        PaneTabMenuRow(
            title = if (zh) "关闭标签并关闭窗口" else "Close tab and window",
            hint = if (zh) "仅在明确点击此项时关闭" else "Closes only on this explicit action",
            glyph = ChromeGlyph.CLOSE,
            danger = true,
            onClick = { onDismiss(); actions.closeTab(slot, key) },
        )
        // Keep layout unused warnings quiet: the tab menu is independent of the preset's cells.
        @Suppress("UNUSED_VARIABLE") val ignoredLayout = layout
    }
}

@Composable
private fun PaneTabAddMenu(
    ui: WorkspaceUiState,
    scene: CompositorScene,
    layout: MultitaskLayout,
    slot: PaneTabSlot,
    appLabels: Map<String, String>,
    actions: PaneTabUiActions,
    zh: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    val tabs = ui.multitask.paneTabs
    val exclude = layout.mainIds.filterIndexed { index, _ -> index != slot.ordinal }.toSet()
    val candidates = PaneTabUiPolicy.candidates(tabs, scene.windows, exclude)
    val slotName = when {
        slot == PaneTabSlot.PRIMARY && layout.preset.isStacked -> if (zh) "上区" else "top pane"
        slot == PaneTabSlot.SECONDARY && layout.preset.isStacked -> if (zh) "下区" else "bottom pane"
        slot == PaneTabSlot.PRIMARY -> if (zh) "左区" else "left pane"
        else -> if (zh) "右区" else "right pane"
    }
    Column(
        modifier.desktopMenuGlass(OpalShapes.panel, elevation = 22.dp, overWindow = true)
            .widthIn(max = 308.dp).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        OpalText(
            if (zh) "添加标签到$slotName" else "Add a tab to the $slotName",
            color = OpalPalette.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        )
        if (candidates.isEmpty()) {
            OpalText(
                if (zh) "没有可添加的窗口。先把应用打开到预览栏或主区。" else "Nothing to add. Open an app in a preview tile first.",
                color = OpalPalette.TextSecondary, fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
        Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
            candidates.forEach { candidate ->
                key(candidate.entry.key, candidate.fromPreview) {
                    PaneTabMenuRow(
                        title = PaneTabUiPolicy.title(candidate.entry, candidate.window, appLabels),
                        hint = PaneTabUiPolicy.candidateHint(candidate, layout.mainIds, zh),
                        iconEntry = candidate.entry,
                        onClick = { onDismiss(); actions.addCandidate(slot, candidate) },
                    )
                }
            }
        }
        PaneTabMenuDivider()
        OpalText(
            if (zh) "不会启动尚未加载的应用" else "Unloaded apps are never launched from here",
            color = OpalPalette.TextMuted, fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
