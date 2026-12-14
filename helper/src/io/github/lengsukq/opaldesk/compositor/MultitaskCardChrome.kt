package io.github.lengsukq.opaldesk.compositor

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*

/** No duplicate Surface or GPU copy. Only the primary's title and the secondary cards accept drags. */
@Composable
internal fun MultitaskCardChrome(
    ui: WorkspaceUiState, layout: MultitaskLayout, window: CompositorWindow, title: String, secondary: Boolean,
) {
    val id = window.windowId
    val state = ui.multitask
    val drag = state.drag
    val hovered = drag?.target == id
    fun command(action: Int) {
        val target = BridgeClient.sceneFlow.value.windows.firstOrNull {
            it.windowId == id && it.appKey == window.appKey && !it.isMinimized
        } ?: return
        if (!ui.multitaskRequested || state.drag != null || state.launchInProgress) return
        ui.dexSettingsFocused = false
        if (action == BridgeProtocol.WinAction.FOCUS) WorkspaceWindowActions.focus(ui, target)
        else BridgeClient.sendWindowActionAsync(id, action)
    }
    val label = stringResource(R.string.multitask_activate, title)
    val earlier = stringResource(R.string.multitask_earlier)
    val later = stringResource(R.string.multitask_later)
    val index = layout.order.indexOf(id)
    fun move(delta: Int): Boolean {
        if (state.order != layout.order || index < layout.mainIds.size || index + delta !in layout.mainIds.size until layout.order.size) return false
        state.order = state.order.toMutableList().apply { removeAt(index); add(index + delta, id) }
        return true
    }
    val source = rememberMultitaskSource(ui, layout, id)
    // The live primary app owns every pixel. Its drag handle is the selected app icon in
    // the toolbar; the side tiles are whole-surface touch targets, never miniature DeX windows.
    if (!secondary) {
        if (layout.preset.isTwin) Box(Modifier.fillMaxSize()) {
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(if (window.focused) 1.dp else .5.dp)
                .background(if (window.focused) OpalPalette.AccentBlue.copy(alpha = .65f) else OpalPalette.DividerColor))
        }
        if (hovered || drag?.source == id) Box(Modifier.fillMaxSize()
            .border(2.dp, OpalPalette.AccentBlue))
        return
    }
    Box(Modifier.fillMaxSize().then(source)
        .semantics {
            contentDescription = label
            customActions = buildList {
                if (index > layout.mainIds.size) add(CustomAccessibilityAction(earlier) { move(-1) })
                if (index < layout.order.lastIndex) add(CustomAccessibilityAction(later) { move(1) })
            }
        }.clickable(onClickLabel = label) { command(BridgeProtocol.WinAction.FOCUS) }) {
        // A hairline is a boundary, not a margin. Avoid covering the application with header controls.
        if (layout.horizontalRail) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(0.5.dp).background(OpalPalette.DividerColor))
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(0.5.dp).background(OpalPalette.DividerColor))
        } else {
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(0.5.dp).background(OpalPalette.DividerColor))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(0.5.dp).background(OpalPalette.DividerColor))
        }
        if (hovered || drag?.source == id) Box(Modifier.fillMaxSize()
            .background(if (hovered) OpalPalette.AccentBlue.copy(alpha = .16f) else Color.Black.copy(alpha = .12f))
            .border(2.dp, OpalPalette.AccentBlue))
    }

}

@Composable
internal fun MultitaskIcon(pkg: String, userId: Int, profile: String, size: Dp) {
    val icon = rememberCatalogAppIcon(pkg, userId, profile)
    if (icon != null) DesktopStyledAppIcon(bitmap = icon, preserveProfileBadge = userId > 0,
        contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(size * .25f)))
    else OpalGlyphIcon(ChromeGlyph.APPS_GRID, tint = OpalPalette.TextSecondary, size = size)
}

@Composable
internal fun MultitaskButton(glyph: ChromeGlyph, label: String, size: Dp = 44.dp, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).semantics { contentDescription = label }.clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        OpalGlyphIcon(glyph, tint = if (glyph == ChromeGlyph.CLOSE) OpalPalette.AccentDanger else OpalPalette.TextPrimary,
            size = if (size <= 40.dp) 15.dp else 18.dp)
    }
}

@Composable
internal fun rememberMultitaskSource(ui: WorkspaceUiState, layout: MultitaskLayout, source: Int, toolbar: Boolean = false): Modifier {
    val geometry = LocalWindowVisualGeometry.current
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val state = ui.multitask
    return Modifier.onGloballyPositioned { coordinates = it }.pointerInput(layout, source, toolbar) {
        fun canvas(point: Offset): Offset? = coordinates?.takeIf { it.isAttached }?.let {
            it.localToRoot(point) - (geometry?.canvasOrigin ?: Offset.Zero)
        }
        fun finish(commit: Boolean) {
            val drag = state.drag?.takeIf { it.source == source && it.layout == layout } ?: return
            state.drag = null
            if (!commit || !ui.multitaskRequested) return
            val latest = BridgeClient.sceneFlow.value
            if (latest.visibleWindows.any { it.isFullscreen } ||
                (if (layout.preset.isTwin)
                    MultitaskLayoutPolicy.reconcileTwin(state.order, latest, state.lastMainFocus)
                else MultitaskLayoutPolicy.reconcile(state.order, latest)) != layout.order) return
            when (val result = drag.release()) {
                is MultitaskDrop.Reorder -> state.order = result.order
                is MultitaskDrop.Activate -> latest.visibleWindows.firstOrNull { it.windowId == result.id }?.let {
                    state.pendingMainTarget = result.takeIf { it.mainIndex != null }
                    WorkspaceWindowActions.focus(ui, it)
                }
                null -> Unit
            }
        }
        fun start(point: Offset) {
            if (layout.slots.size > 1 && state.drag == null && !state.launchInProgress) canvas(point)?.let {
                ui.dexSettingsFocused = false
                state.drag = MultitaskDrag(layout, source, it)
            }
        }
        fun move(change: PointerInputChange) {
            val drag = state.drag
            if (drag?.source == source) {
                change.consume()
                val next = canvas(change.position)
                if (next == null) state.drag = null else drag.move(next)
            }
        }
        try {
            if (toolbar) detectDragGesturesAfterLongPress(
                onDragStart = ::start, onDragCancel = { finish(false) }, onDragEnd = { finish(true) }
            ) { change, _ -> move(change) }
            else detectDragGestures(
                onDragStart = ::start, onDragCancel = { finish(false) }, onDragEnd = { finish(true) }
            ) { change, _ -> move(change) }
        } finally { finish(false) }
    }
}

/** Finger-following glass badge. Never reads a bitmap or remeasures the app on MOVE. */
@Composable
internal fun MultitaskDragBadge(ui: WorkspaceUiState, layout: MultitaskLayout, windows: Map<Int, CompositorWindow>) {
    val drag = ui.multitask.drag?.takeIf { it.layout == layout }
    var last by remember(layout) { mutableStateOf<MultitaskDrag?>(null) }
    val progress = remember(layout) { Animatable(0f) }
    val duration = LocalDesktopChromeAppearance.current.duration(DesktopMotion.RELEASE)
    SideEffect { if (drag != null) last = drag }
    LaunchedEffect(drag, layout) {
        val previous = last
        if (drag == null && previous != null) {
            if (!previous.committed && duration > 0) {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(duration, easing = DesktopMotion.Ease))
            }
            last = null
        }
    }
    val item = drag ?: last?.takeUnless { it.committed || duration == 0 } ?: return
    val app = item.app
    val window = windows[item.source]
    if (app == null && window == null) return
    val target = item.target
    val hint = when {
        target == null -> R.string.multitask_drag
        app != null -> R.string.multitask_launch_drop
        layout.isMain(target) || layout.isMain(item.source) -> R.string.multitask_swap
        else -> R.string.multitask_move
    }
    val tone = if (target == null) OpalPalette.TextPrimary else OpalPalette.AccentBlue
    Row(
        Modifier.graphicsLayer {
            val p = if (drag == null) progress.value else 0f
            val origin = item.badgeOrigin(size.width, size.height, 52.dp.toPx(), p)
            translationX = origin.x
            translationY = origin.y
            scaleX = 1f - p * .14f
            scaleY = scaleX
            alpha = 1f - p
        }.liquidGlassSurface(OpalShapes.capsule, elevation = 12.dp)
            .padding(start = 8.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (app != null) MultitaskIcon(app.pkg, app.userId, app.profileType, 30.dp)
        else if (window != null) MultitaskIcon(window.pkg, window.userId, window.profileType, 30.dp)
        OpalText(stringResource(hint), color = tone, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
