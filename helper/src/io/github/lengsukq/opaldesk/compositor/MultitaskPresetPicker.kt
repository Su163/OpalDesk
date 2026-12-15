package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.ui.*

private data class LayoutDraft(val id: String?, val name: String, val grid: MultitaskGrid)

@Composable
internal fun MultitaskPresetPicker(
    ui: WorkspaceUiState, layout: MultitaskLayout, presetLabels: Map<MultitaskPreset, Int>,
    availablePresets: List<MultitaskPreset>, onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val zh = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "zh"
    fun label(cn: String, en: String) = if (zh) cn else en
    val slot by ProfileConfigStore.stateFlow.collectAsState()
    val book = slot.workingConfig.multitaskLayouts
    var draft by remember(slot.activeSlotId, slot.loadRevision) { mutableStateOf<LayoutDraft?>(null) }
    var deleting by remember(slot.activeSlotId, slot.loadRevision) { mutableStateOf<MultitaskNamedLayout?>(null) }
    var error by remember(slot.activeSlotId, slot.loadRevision) { mutableStateOf(false) }
    fun back() {
        when {
            deleting != null -> deleting = null
            draft != null -> { draft = null; error = false }
            else -> onDismiss()
        }
    }
    fun persist(next: MultitaskLayoutBook): Boolean {
        if (!ProfileConfigStore.updateMultitaskLayouts(ctx, slot.activeSlotId, book, next)) {
            error = true
            return false
        }
        ui.multitask.applyPreset(next.selectedKey(null))
        return true
    }
    val backAction by rememberUpdatedState<() -> Unit>(::back)
    DisposableEffect(ui.multitask) {
        val callback: () -> Unit = { backAction() }
        ui.multitask.pickerBack = callback
        onDispose { if (ui.multitask.pickerBack === callback) ui.multitask.pickerBack = null }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(draft?.let { it.id ?: "new" }, deleting?.id) { scroll.scrollTo(0) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .28f))
            .clickable(onClickLabel = label("关闭布局预设", "Close layout presets"), onClick = ::back))
        BoxWithConstraints(Modifier.fillMaxSize().imePadding().padding(16.dp),
            contentAlignment = Alignment.Center) {
            val limit = maxHeight
            Column(Modifier.widthIn(max = 548.dp).fillMaxWidth().heightIn(max = limit)
                .onPreviewKeyEvent {
                    if (it.key == Key.Escape && it.type == KeyEventType.KeyUp) { back(); true } else false
                }
                .desktopPanelEntrance().desktopMenuGlass(OpalShapes.panel, elevation = 16.dp, overWindow = true)
                .pointerInput(Unit) { detectTapGestures {} }
                .padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        OpalText(label("多任务工作区", "Multitask workspace"), fontSize = 11.sp, color = OpalPalette.TextSecondary)
                        OpalText(when {
                            deleting != null -> label("删除布局", "Delete layout")
                            draft == null -> label("布局预设", "Layout presets")
                            draft?.id == null -> label("新建布局", "New layout")
                            else -> label("编辑布局", "Edit layout")
                        },
                            fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    }
                    PresetAction(if (draft != null || deleting != null) label("返回", "Back") else label("完成", "Done"), onClick = ::back)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val entry = draft
                    val pending = deleting
                    if (pending != null) {
                        OpalText(label("删除「${pending.name}」？", "Delete “${pending.name}”?"), fontSize = 16.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PresetAction(label("取消", "Cancel")) { deleting = null }
                            PresetAction(label("删除预设", "Delete preset"), active = true) {
                                if (persist(book.remove(pending.id))) deleting = null
                            }
                        }
                    } else if (entry != null) {
                        LayoutGridEditor(entry, layout, zh, onChange = { draft = it; error = false })
                        PresetAction(label("保存并应用", "Save and apply"), active = true,
                            enabled = entry.name.isNotBlank()) {
                            val next = book.save(entry.id, entry.name, entry.grid)
                            if (next == null) error = true
                            else if (persist(next)) onDismiss()
                        }
                        if (entry.name.isBlank()) OpalText(label("输入名称后可保存。", "Enter a name to save the layout."),
                            fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    } else {
                        PresetAction(label("＋ 新建布局预设", "+ New layout preset"), active = true,
                            enabled = book.layouts.size < 12) {
                            draft = LayoutDraft(null, "", MultitaskGrid.fromKey(ui.multitask.requestedKey) ?: MultitaskGrid())
                        }
                        if (book.layouts.isNotEmpty())
                            OpalText(label("我的预设 · 当前槽位", "My presets · current slot"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
                        for (custom in book.layouts) key(custom.id) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                PresetAction(custom.name, Modifier.weight(1f), active = book.selected == custom.id) {
                                    if (persist(book.copy(selected = custom.id))) onDismiss()
                                }
                                PresetAction(label("编辑", "Edit")) { draft = LayoutDraft(custom.id, custom.name, custom.grid) }
                                PresetAction(label("删除", "Delete")) { deleting = custom }
                            }
                        }
                        OpalText(label("内置布局", "Built-in layouts"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
                        if (MultitaskPreset.STACKED in availablePresets)
                            OpalText(stringResource(R.string.multitask_split_hint), fontSize = 12.sp,
                                color = OpalPalette.TextSecondary)
                        for ((preset, resource) in presetLabels) {
                            if (preset !in availablePresets) continue
                            val selected = ui.multitask.requestedKey == preset.name
                            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(OpalShapes.compact)
                                .background(if (selected) OpalPalette.ChipActiveFill else OpalPalette.GlassSurface)
                                .semantics { this.selected = selected }.clickable(role = Role.RadioButton) {
                                    if (persist(book.copy(selected = preset.name))) onDismiss()
                                }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                MultitaskPresetDiagram(preset, selected)
                                OpalText(stringResource(resource), Modifier.padding(start = 9.dp), fontSize = 13.sp)
                            }
                        }
                        PresetAction(label("恢复自动布局", "Restore automatic layout")) {
                            if (persist(book.copy(selected = MultitaskPreset.AUTO.name))) onDismiss()
                        }
                        WorkspaceMemoryButton(slot.activeSavedSlot, WorkspaceLaunchMode.MULTITASK,
                            modifier = Modifier.fillMaxWidth(), compact = true)
                    }
                    if (error) OpalText(label("未保存。请检查名称是否重复，或槽位是否已切换。",
                        "Not saved. Check for a duplicate name or a slot change."), fontSize = 12.sp, color = OpalPalette.AccentDanger)
                }
            }
        }
    }
}

@Composable
private fun LayoutGridEditor(
    draft: LayoutDraft, layout: MultitaskLayout, zh: Boolean, onChange: (LayoutDraft) -> Unit,
) {
    fun label(cn: String, en: String) = if (zh) cn else en
    val grid = draft.grid
    fun change(next: MultitaskGrid) = onChange(draft.copy(grid = next))
    val density = LocalDensity.current.density
    val planned = remember(layout.toolbar.width, layout.workspaceTop, layout.canvasBottom, density, grid) {
        val count = grid.mainRows * grid.mainColumns + grid.railRows * grid.railColumns
        MultitaskLayoutPolicy.plan(layout.toolbar.width, layout.canvasBottom, density, layout.workspaceTop / density,
            (1..count).toList(), 0, MultitaskPreset.AUTO, custom = grid)
    }
    OpalText(label("预设名称", "Preset name"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
    BasicTextField(draft.name, { onChange(draft.copy(name = it.take(20))) },
        Modifier.fillMaxWidth().clip(OpalShapes.compact).background(OpalPalette.GlassSurface).padding(12.dp),
        singleLine = true, textStyle = TextStyle(color = OpalPalette.TextPrimary, fontSize = 15.sp),
        cursorBrush = SolidColor(OpalPalette.AccentBlue), decorationBox = { input ->
            Box {
                if (draft.name.isEmpty()) OpalText(label("例如：双主区＋10 格", "For example: Dual + 10"),
                    fontSize = 15.sp, color = OpalPalette.TextSecondary)
                input()
            }
        })
    val mainColor = OpalPalette.AccentBlue
    val railColor = OpalPalette.TextSecondary
    Canvas(Modifier.fillMaxWidth().height(104.dp).clip(OpalShapes.compact)
        .background(OpalPalette.WindowCanvasBg).padding(8.dp)) {
        val plan = planned ?: return@Canvas
        val height = (plan.canvasBottom - plan.toolbar.bottom).coerceAtLeast(1)
        val scale = minOf(size.width / plan.toolbar.width.coerceAtLeast(1), size.height / height)
        val dx = (size.width - plan.toolbar.width * scale) / 2f
        val dy = (size.height - height * scale) / 2f
        plan.slots.forEach { (id, rect) ->
            val inset = 1.dp.toPx()
            drawRoundRect(if (id in plan.mainIds) mainColor.copy(alpha = .72f) else railColor.copy(alpha = .45f),
                topLeft = Offset(dx + rect.left * scale + inset, dy + (rect.top - plan.toolbar.bottom) * scale + inset),
                size = Size((rect.width * scale - 2 * inset).coerceAtLeast(0f), (rect.height * scale - 2 * inset).coerceAtLeast(0f)),
                cornerRadius = CornerRadius(3.dp.toPx()))
        }
    }
    OpalText(label("此屏幕：主区 ${planned?.mainCapacity ?: 0} 格 · 预览栏 ${planned?.railCapacity ?: 0} 格",
        "On this screen: ${planned?.mainCapacity ?: 0} main · ${planned?.railCapacity ?: 0} preview"),
        fontSize = 12.sp, color = OpalPalette.TextSecondary)
    OpalText(label("窄屏会自动减少格数。预览格数不代表实时显示数量。",
        "Smaller screens fit fewer tiles. Preview slots do not increase the live display limit."),
        fontSize = 11.sp, color = OpalPalette.TextSecondary)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PresetAction(label("8 格预览", "8 previews"), Modifier.weight(1f),
            active = grid.railRows == 4 && grid.railColumns == 2) { change(grid.copy(railRows = 4, railColumns = 2)) }
        PresetAction(label("10 格预览", "10 previews"), Modifier.weight(1f),
            active = grid.railRows == 5 && grid.railColumns == 2) { change(grid.copy(railRows = 5, railColumns = 2)) }
    }
    OpalText(label("主区网格", "Main grid"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
    GridAxis(label("主区行数", "Main rows"), grid.mainRows, grid.mainColumns) { change(grid.copy(mainRows = it)) }
    GridAxis(label("主区列数", "Main columns"), grid.mainColumns, grid.mainRows) { change(grid.copy(mainColumns = it)) }
    OpalText(label("预览栏网格", "Preview rail grid"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
    GridAxis(label("预览栏行数", "Preview rows"), grid.railRows, grid.railColumns) { change(grid.copy(railRows = it)) }
    GridAxis(label("预览栏列数", "Preview columns"), grid.railColumns, grid.railRows) { change(grid.copy(railColumns = it)) }
    OpalText(label("预览栏位置", "Preview rail position"), fontSize = 12.sp)
    for (pair in MultitaskRailEdge.entries.chunked(2)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pair.forEach { edge ->
                val name = when (edge) {
                    MultitaskRailEdge.LEFT -> label("左侧", "Left")
                    MultitaskRailEdge.RIGHT -> label("右侧", "Right")
                    MultitaskRailEdge.TOP -> label("顶部", "Top")
                    MultitaskRailEdge.BOTTOM -> label("底部", "Bottom")
                }
                PresetAction(name, Modifier.weight(1f), active = edge == grid.edge) { change(grid.copy(edge = edge)) }
            }
        }
    }
}

@Composable
private fun GridAxis(name: String, value: Int, other: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OpalText(name, Modifier.weight(1f), fontSize = 13.sp)
        PresetAction("−", enabled = value > 1) { onChange(value - 1) }
        OpalText(value.toString(), Modifier.padding(horizontal = 12.dp), fontSize = 14.sp)
        PresetAction("+", enabled = value < 5 && (value + 1) * other <= 10) { onChange(value + 1) }
    }
}

@Composable
private fun PresetAction(
    text: String, modifier: Modifier = Modifier, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
) {
    Box(modifier.heightIn(min = 44.dp).widthIn(min = 44.dp).clip(OpalShapes.compact)
        .background(if (active) OpalPalette.ChipActiveFill else OpalPalette.GlassSurface)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center) {
        val color = if (!enabled) OpalPalette.TextSecondary.copy(alpha = .55f)
            else if (active) OpalPalette.AccentBlue else OpalPalette.TextPrimary
        BasicText(text, style = TextStyle(fontSize = 13.sp, color = color),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
