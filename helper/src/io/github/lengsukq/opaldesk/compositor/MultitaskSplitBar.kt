package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.MultitaskLayoutBook
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*
import kotlin.math.roundToInt

/** The two pane icons, not the app's video or scrolling surface, own swap gestures. */
@Composable
internal fun BoxScope.MultitaskSplitBar(
    ui: WorkspaceUiState, layout: MultitaskLayout, byId: Map<Int, CompositorWindow>, picker: () -> Unit,
) {
    val state = ui.multitask
    val upper = byId[layout.mainIds.first()] ?: return
    val lower = layout.mainIds.getOrNull(1)?.let(byId::get)
    val launcher = rememberMultitaskLauncher(ui)
    val wide = with(LocalDensity.current) { layout.toolbar.width.toDp() }
    val open = state.splitToolsOpen
    fun exchange(): Boolean {
        if (lower == null || !ui.multitaskRequested || state.interacting || state.currentLayout != layout) return false
        launcher.place(null, upper, lower.windowId)
        return true
    }
    Box(Modifier.multitaskSlot(layout.toolbar).background(OpalPalette.WindowCanvasBg)
        .pointerInput(Unit) { detectTapGestures {} }) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
            if (wide >= 480.dp)
                MultitaskButton(ChromeGlyph.HOME_DESKTOP, stringResource(R.string.workspace_switch_to_desktop)) {
                    ui.multitaskRequested = false
                }
            MultitaskButton(ChromeGlyph.APPS_GRID, stringResource(R.string.taskbar_hidden_dock_apps)) { ui.toggleAppPicker() }
            if (wide >= 360.dp) MultitaskButton(ChromeGlyph.STAGE_MANAGER, stringResource(R.string.multitask_layouts), onClick = picker)
        }
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
            if (lower != null) PaneGrip(ui, layout, upper, true, ::exchange)
            SplitHandle(ui, layout, roomy = wide >= 280.dp,
                exchange = if (lower == null) null else ::exchange)
            if (lower != null) PaneGrip(ui, layout, lower, false, ::exchange)
        }
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            if (layout.pages > 1 && wide >= 360.dp) {
                val page = stringResource(R.string.multitask_page, layout.page + 1, layout.pages)
                Box(Modifier.size(MultitaskToolbar.PAGE_DP.dp, MultitaskToolbar.TILE_DP.dp).clip(OpalShapes.control)
                    .semantics { contentDescription = page }.desktopMotionClick {
                        state.page = (layout.page + 1) % layout.pages
                    }, contentAlignment = Alignment.Center) {
                    OpalText("${layout.page + 1}/${layout.pages} ›", color = OpalPalette.AccentBlue,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            MultitaskButton(if (open) ChromeGlyph.CHEVRON_UP else ChromeGlyph.CHEVRON_DOWN,
                stringResource(R.string.multitask_split_tools), onClick = ui::toggleSplitTools)
        }
    }
    state.splitDrag?.takeIf { it.layout == layout }?.let { SplitGuide(it) }
}

@Composable
private fun PaneGrip(
    ui: WorkspaceUiState, layout: MultitaskLayout, window: CompositorWindow, upper: Boolean, exchange: () -> Boolean,
) {
    val name = rememberWindowAppTitle(window)
    val description = stringResource(if (upper) R.string.multitask_split_upper else R.string.multitask_split_lower, name)
    val swap = stringResource(R.string.multitask_split_exchange)
    val active = layout.primary == window.windowId
    val launcher = rememberMultitaskLauncher(ui)
    val drag = rememberMultitaskSource(ui, layout, window.windowId)
    Box(Modifier.size(MultitaskToolbar.TILE_DP.dp).clip(OpalShapes.control)
        .then(if (active) Modifier.background(OpalPalette.ChipActiveFill) else Modifier)
        .pointerHoverIcon(PointerIcon.Hand).then(drag)
        .semantics {
            contentDescription = description
            selected = active
            customActions = listOf(CustomAccessibilityAction(swap, exchange))
        }.desktopMotionClick { launcher.place(null, window) }, contentAlignment = Alignment.Center) {
        MultitaskIcon(window.pkg, window.userId, window.profileType, MultitaskToolbar.ICON_DP.dp)
        Box(Modifier.align(if (upper) Alignment.TopCenter else Alignment.BottomCenter)) {
            OpalGlyphIcon(if (upper) ChromeGlyph.CHEVRON_UP else ChromeGlyph.CHEVRON_DOWN,
                tint = if (active) OpalPalette.AccentBlue else OpalPalette.TextSecondary, size = 10.dp)
        }
    }
}

internal fun WorkspaceUiState.toggleSplitTools() {
    if (multitask.interacting) return
    val show = !multitask.splitToolsOpen
    dismissAllPopovers()
    multitask.splitToolsOpen = show
}

/**
 * The keyboard and both pointer detectors share one immutable owner. Transient state such as
 * the drag guide or tools visibility must not replace it during a gesture. A new owner cancels
 * the old detectors, rather than routing their release to another layout or profile.
 */
internal data class MultitaskSplitInput(
    val ui: WorkspaceUiState,
    val layout: MultitaskLayout,
    private val ctx: Context,
    private val slotId: Int,
    private val revision: Long,
    private val book: MultitaskLayoutBook,
    private val grant: DesktopRenderGrant?,
    private val generation: Long = ui.multitask.modeGeneration,
) {
    val state get() = ui.multitask
    val split = requireNotNull(layout.split)

    fun commit(permille: Int): Boolean {
        val profile = ProfileConfigStore.stateFlow.value
        if (!ui.multitaskRequested || state.interacting || state.launchInProgress || ui.memory.busy ||
            ui.memory.switching || ui.memory.exiting || state.modeGeneration != generation ||
            state.currentLayout != layout || slotId != profile.activeSlotId || revision != profile.loadRevision ||
            grant == null || !DesktopSessionCoordinator.isCurrent(grant)) return false
        val scene = BridgeClient.sceneFlow.value
        if (scene.visibleWindows.any { it.isFullscreen } || layout.reconcile(scene, state.lastMainFocus) != layout.order)
            return false
        val next = book.withSplit(layout.preset, permille)
        if (!ProfileConfigStore.updateMultitaskLayouts(ctx, slotId, book, next)) {
            Toast.makeText(ctx, R.string.multitask_split_not_saved, Toast.LENGTH_SHORT).show()
            return false
        }
        state.restoredSplitPermille = null
        return true
    }
}

@Composable
internal fun Modifier.splitGestures(input: MultitaskSplitInput): Modifier {
    val state = input.state
    val split = input.split
    DisposableEffect(input) {
        val handler: (KeyEvent) -> Boolean = { ev ->
            val delta = when (ev.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> -1
                KeyEvent.KEYCODE_DPAD_DOWN -> 1
                KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> 0
                else -> null
            }
            if (delta == null || !state.splitToolsOpen || !ev.hasNoModifiers()) false else {
                // Never flood the slot or the renderer with autorepeat.
                if (ev.action == KeyEvent.ACTION_UP && !ev.isCanceled) {
                    if (delta == 0) input.commit(0)
                    else input.commit(split.ratio(split.height + (delta * split.extent * .05f).roundToInt()))
                }
                true
            }
        }
        state.splitKeyHandler = handler
        onDispose { if (state.splitKeyHandler === handler) state.splitKeyHandler = null }
    }
    return pointerInput(input) {
        detectTapGestures(onTap = { input.ui.toggleSplitTools() }, onDoubleTap = { input.commit(0) })
    }.pointerInput(input) {
        var drag: MultitaskSplitDrag? = null
        fun finish(save: Boolean) {
            val owner = drag
            drag = null
            state.endSplit(owner, save)?.let { input.commit(it) }
        }
        try {
            detectDragGestures(
                onDragStart = {
                    if (!input.ui.memory.busy && !input.ui.memory.switching) drag = state.beginSplit(input.layout)
                },
                onDragCancel = { finish(false) }, onDragEnd = { finish(true) },
            ) { change, amount ->
                change.consume()
                drag?.takeIf { it === state.splitDrag }?.move(amount.y)
            }
        } finally { finish(false) }
    }
}

@Composable
private fun SplitHandle(
    ui: WorkspaceUiState, layout: MultitaskLayout, roomy: Boolean, exchange: (() -> Boolean)?,
) {
    val ctx = LocalContext.current
    val slot by ProfileConfigStore.stateFlow.collectAsState()
    val input = MultitaskSplitInput(ui, layout, ctx, slot.activeSlotId, slot.loadRevision,
        slot.workingConfig.multitaskLayouts, LocalDesktopRenderGrant.current)
    val state = input.state
    val split = input.split
    val cursor = remember(ctx) { PointerIcon(android.view.PointerIcon.getSystemIcon(ctx,
        android.view.PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW)) }
    val description = stringResource(R.string.multitask_split_adjust)
    val ratioLabel = stringResource(R.string.multitask_split_ratio, split.percent)
    val reset = stringResource(R.string.multitask_split_reset)
    val swap = stringResource(R.string.multitask_split_exchange)
    val tools = stringResource(R.string.multitask_split_tools)
    val active = state.splitDrag != null || state.splitToolsOpen
    Box(Modifier.width(if (roomy) 64.dp else 44.dp).fillMaxHeight().pointerHoverIcon(cursor)
        .semantics {
            contentDescription = description
            stateDescription = ratioLabel
            onClick(tools) { ui.toggleSplitTools(); true }
            progressBarRangeInfo = ProgressBarRangeInfo(split.height.toFloat(), split.minimum.toFloat()..split.maximum.toFloat())
            setProgress { px -> px.isFinite() && input.commit(split.ratio(px.roundToInt())) }
            customActions = buildList {
                add(CustomAccessibilityAction(reset) { input.commit(0) })
                if (exchange != null) add(CustomAccessibilityAction(swap, exchange))
            }
        }
        .splitGestures(input), contentAlignment = Alignment.Center) {
        val tint = if (active) OpalPalette.AccentBlue else OpalPalette.TextSecondary
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (state.splitToolsOpen) OpalText("${split.percent}%", color = tint,
                fontWeight = FontWeight.SemiBold, fontSize = 11.sp, maxLines = 1)
            Box(Modifier.size(if (roomy) 36.dp else 28.dp, 4.dp).background(tint, OpalShapes.capsule))
        }
    }
}

/** Draw a translucent pair of destination outlines without touching AndroidView layout or input. */
@Composable
private fun BoxScope.SplitGuide(drag: MultitaskSplitDrag) {
    val layout = drag.layout
    val split = requireNotNull(layout.split)
    val ink = OpalPalette.AccentBlue
    val percent by remember(drag) { derivedStateOf { (drag.height * 100f / split.extent).roundToInt() } }
    Canvas(Modifier.matchParentSize()) {
        val y = (layout.workspaceTop + drag.height).toFloat()
        val original = layout.toolbar.top.toFloat()
        drawRect(ink.copy(alpha = .17f), Offset(0f, minOf(original, y)), Size(size.width, kotlin.math.abs(y - original)))
        drawRect(ink.copy(alpha = .82f), Offset(0f, y), Size(size.width, layout.toolbar.height.toFloat()))
        drawLine(ink, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
    }
    Box(Modifier.align(Alignment.TopCenter).graphicsLayer {
        translationY = layout.workspaceTop + drag.height + (layout.toolbar.height - size.height) / 2f
    }.clip(OpalShapes.capsule).background(OpalPalette.WindowCanvasBg).padding(horizontal = 12.dp, vertical = 5.dp)) {
        OpalText(stringResource(R.string.multitask_split_ratio, percent), color = ink,
            fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    }
}
