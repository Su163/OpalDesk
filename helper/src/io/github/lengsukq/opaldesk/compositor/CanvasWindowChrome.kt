package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalShapes
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.desktopMenuGlass
import io.github.lengsukq.opaldesk.ui.desktopMotionClick
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The interaction surface below windows. It only receives pointers that no window claimed. */
@Composable
internal fun CanvasWindowOutline(
    scene: CompositorScene,
    state: CanvasSessionState,
    viewport: CanvasViewport,
    focusKey: String?,
) {
    val density = LocalDensity.current
    val stroke = with(density) { 1.4.dp.toPx() }
    val radius = with(density) { 12.dp.toPx() }
    Canvas(Modifier.fillMaxSize()) {
        val window = scene.visibleWindows.firstOrNull { WorkspaceSnapshotPolicy.key(it) == focusKey } ?: return@Canvas
        val tile = state.tiles[WorkspaceSnapshotPolicy.key(window)] ?: return@Canvas
        val rect = CanvasGeometry.screenRect(tile, state.camera, viewport)
        drawRoundRect(Color(0xBB7CE9DB), rect.topLeft, rect.size, CornerRadius(radius), style = Stroke(stroke))
    }
}

@Composable
internal fun CanvasWindowHandles(
    ui: WorkspaceUiState,
    scene: CompositorScene,
    state: CanvasSessionState,
    viewport: CanvasViewport,
    visibleKeys: Set<String>,
    onFocus: (CompositorWindow) -> Unit,
    onMenu: (CompositorWindow, Offset) -> Unit,
) {
    val density = LocalDensity.current
    val tiles = scene.visibleWindows.filter { WorkspaceSnapshotPolicy.key(it) in visibleKeys }
    val screenRects = tiles.associate { window ->
        val key = WorkspaceSnapshotPolicy.key(window)
        val tile = state.tiles[key] ?: return@associate window.windowId to Rect.Zero
        window.windowId to CanvasGeometry.screenRect(tile, state.camera, viewport)
    }
    for (window in tiles.sortedBy { scene.windows.indexOf(it) }) {
        val rect = screenRects[window.windowId] ?: continue
        val tile = state.tiles[WorkspaceSnapshotPolicy.key(window)] ?: continue
        val covered = tiles.any { other ->
            other.windowId != window.windowId && screenRects[other.windowId]?.let { otherRect ->
                val centerX = rect.center.x
                val left = centerX - minOf(rect.width * .5f, with(density) { 36.dp.toPx() })
                val right = centerX + minOf(rect.width * .5f, with(density) { 36.dp.toPx() })
                val top = rect.top - with(density) { 4.dp.toPx() }
                val bottom = rect.top + with(density) { 24.dp.toPx() }
                otherRect.left < right && otherRect.right > left &&
                    otherRect.top < bottom && otherRect.bottom > top
            } == true
        }
        val wideEnough = rect.width >= with(density) { 36.dp.toPx() }
        val tallEnough = rect.height >= with(density) { 24.dp.toPx() }

        if (!covered && wideEnough && tallEnough) {
            CanvasTitleHandle(window, rect, state, viewport, onFocus, onMenu)
        }
        CanvasResizeHandle(window, rect, state, viewport, onFocus)
    }
}

@Composable
private fun CanvasTitleHandle(
    window: CompositorWindow,
    rect: Rect,
    state: CanvasSessionState,
    viewport: CanvasViewport,
    onFocus: (CompositorWindow) -> Unit,
    onMenu: (CompositorWindow, Offset) -> Unit,
) {
    val density = LocalDensity.current
    val width = with(density) { 72.dp.toPx() }.roundToInt()
    val height = with(density) { 28.dp.toPx() }.roundToInt()
    var pressed by remember(window.windowId) { mutableStateOf(false) }
    val latestFocus by rememberUpdatedState(onFocus)
    val latestMenu by rememberUpdatedState(onMenu)
    val key = WorkspaceSnapshotPolicy.key(window)
    Box(
        Modifier.offset {
            IntOffset(
                (rect.center.x - width * .5f).roundToInt(),
                (rect.top - with(density) { 4.dp.toPx() }).roundToInt(),
            )
        }.size(with(density) { width.toDp() }, with(density) { height.toDp() })
            .semantics { contentDescription = window.title }
            .pointerInput(window.windowId, key, state, viewport) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var moved = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (!moved && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                            pressed = true
                            state.grabCamera()
                            latestFocus(window)
                        }
                        if (moved) {
                            val delta = change.position - change.previousPosition
                            val scale = viewport.basePx * state.camera.zoom
                            if (scale > 0f && scale.isFinite()) state.moveTile(key, delta.x / scale, delta.y / scale)
                            change.consume()
                        }
                    }
                    if (moved) {
                        pressed = false
                    } else {
                        latestMenu(window, Offset(rect.center.x, rect.top))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val focused = window.focused
            val radius = with(density) {
                (if (pressed) 1.95f else if (focused) 1.75f else 1.60f).dp.toPx()
            }
            val spacing = with(density) { (if (pressed) 6.9f else 6.5f).dp.toPx() }
            val color = Color(if (pressed) 0xF59BA1AC else if (focused) 0xDC959BA5 else 0x75999FA9)
            for (i in -1..1) drawCircle(color, radius, Offset(center.x + i * spacing, center.y))
        }
    }
}

@Composable
private fun CanvasResizeHandle(
    window: CompositorWindow,
    rect: Rect,
    state: CanvasSessionState,
    viewport: CanvasViewport,
    onFocus: (CompositorWindow) -> Unit,
) {
    val density = LocalDensity.current
    val hitDp = 36.dp
    val key = WorkspaceSnapshotPolicy.key(window)
    val latestFocus by rememberUpdatedState(onFocus)
    val resizeDescription = stringResource(R.string.canvas_resize_window)
    var pressed by remember(window.windowId) { mutableStateOf(false) }
    Box(
        Modifier.offset {
            IntOffset((rect.right - with(density) { 10.dp.toPx() }).roundToInt(),
                (rect.bottom - with(density) { 10.dp.toPx() }).roundToInt())
        }.size(hitDp)
            .semantics { contentDescription = resizeDescription }
            .pointerInput(window.windowId, key, state, viewport) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var moved = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (!moved && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                            pressed = true
                            state.grabCamera()
                            latestFocus(window)
                        }
                        if (moved) {
                            val delta = change.position - change.previousPosition
                            val scale = viewport.basePx * state.camera.zoom
                            if (scale > 0f && scale.isFinite()) state.resizeTile(key, delta.x / scale, delta.y / scale)
                            change.consume()
                        }
                    }
                    if (moved) pressed = false else latestFocus(window)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(with(density) { 16.dp.toPx() }, with(density) { 16.dp.toPx() })
            val radius = with(density) { 11.dp.toPx() }
            drawCircle(Color(0xEE243441), radius, center)
            val half = with(density) { 4.dp.toPx() }
            val stroke = with(density) { 2.dp.toPx() }
            drawLine(Color(0xFFC4F3EA), center - Offset(half, 0f), center + Offset(half, 0f), stroke)
            drawLine(Color(0xFFC4F3EA), center - Offset(0f, half), center + Offset(0f, half), stroke)
        }
    }
}

@Composable
internal fun CanvasSettingsPanel(
    state: CanvasSessionState,
    currentWindow: CompositorWindow?,
    onDismiss: () -> Unit,
    onFitAll: () -> Unit,
    onFocusCurrent: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(Modifier.fillMaxSize().zIndex(31f)) {
        CanvasSettingsDismissLayer(onDismiss)
        Column(
            modifier.width(236.dp).zIndex(31f).desktopMenuGlass(OpalShapes.card, elevation = 10.dp, overWindow = true)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            OpalText(stringResource(R.string.canvas_settings_title), fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, color = OpalPalette.TextPrimary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
            CanvasSettingsRow(stringResource(R.string.canvas_bird_view), onFitAll)
            if (currentWindow != null) CanvasSettingsRow(stringResource(R.string.canvas_focus_current), onFocusCurrent)
            CanvasSettingsRow(stringResource(R.string.canvas_zoom_in), onZoomIn)
            CanvasSettingsRow(stringResource(R.string.canvas_zoom_out), onZoomOut)
            CanvasSettingsToggle(
                stringResource(R.string.canvas_show_minimap), state.minimapVisible,
                onToggle = { state.minimapVisible = !state.minimapVisible },
            )
            OpalText(stringResource(R.string.canvas_settings_shortcut), fontSize = 11.sp,
                color = OpalPalette.TextSecondary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
        }
    }
}

@Composable
private fun CanvasSettingsDismissLayer(onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } })
}

@Composable
private fun CanvasSettingsRow(label: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().desktopMotionClick(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp)) {
        OpalText(label, fontSize = 13.sp, color = OpalPalette.TextPrimary)
    }
}

@Composable
private fun CanvasSettingsToggle(label: String, checked: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().desktopMotionClick(onClick = onToggle)
        .padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        OpalText(label, Modifier.weight(1f), fontSize = 13.sp, color = OpalPalette.TextPrimary)
        OpalText(if (checked) "✓" else "", fontSize = 13.sp, color = OpalPalette.AccentCyan)
    }
}

private data class CanvasMinimapProjection(
    val bounds: Rect,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
) {
    fun toMap(world: Offset): Offset {
        val x = offsetX + (world.x - bounds.left) * scale
        val y = offsetY + (world.y - bounds.top) * scale
        return Offset(x, y)
    }

    fun toWorld(point: Offset): Offset = Offset(
        bounds.left + (point.x - offsetX) / scale,
        bounds.top + (point.y - offsetY) / scale,
    )
}

private fun minimapProjection(
    tiles: List<CanvasTile>, camera: CanvasCamera, viewport: CanvasViewport, width: Float, height: Float,
): CanvasMinimapProjection {
    val scalePerWorld = viewport.basePx * camera.zoom
    val halfW = viewport.width / (2f * scalePerWorld)
    val halfH = viewport.height / (2f * scalePerWorld)
    val view = Rect(camera.centerX - halfW, camera.centerY - halfH, camera.centerX + halfW, camera.centerY + halfH)
    var left = view.left
    var top = view.top
    var right = view.right
    var bottom = view.bottom
    for (tile in tiles) {
        if (!tile.valid) continue
        left = min(left, tile.left)
        top = min(top, tile.top)
        right = max(right, tile.right)
        bottom = max(bottom, tile.bottom)
    }
    val bounds = Rect(left, top, right, bottom)
    val pad = 4f
    val scale = min(
        (width - pad * 2f).coerceAtLeast(1f) / (bounds.width.coerceAtLeast(1f)),
        (height - pad * 2f).coerceAtLeast(1f) / (bounds.height.coerceAtLeast(1f)),
    )
    return CanvasMinimapProjection(
        bounds = bounds,
        scale = scale,
        offsetX = pad + (width - pad * 2f - bounds.width * scale) * .5f - bounds.left * scale,
        offsetY = pad + (height - pad * 2f - bounds.height * scale) * .5f - bounds.top * scale,
    )
}

@Composable
internal fun CanvasMinimap(
    state: CanvasSessionState,
    tiles: List<CanvasTile>,
    camera: CanvasCamera,
    focusKey: String?,
    viewport: CanvasViewport,
    width: Dp,
    height: Dp,
    onTapWorld: (Offset) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val widthPx = with(density) { (width - 12.dp).toPx() }
    val heightPx = with(density) { height.toPx() }
    val label = when {
        state.attention == CanvasAttention.OVERVIEW -> stringResource(R.string.canvas_overview_hint)
        else -> stringResource(R.string.canvas_map_label)
    }
    val settingsDescription = stringResource(R.string.canvas_settings_title)
    Column(
        modifier.width(width).background(Color(0xE4172737), RoundedCornerShape(13.dp)).padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.minimapVisible) {
            Canvas(
                Modifier.fillMaxWidth().height(height).padding(top = 6.dp)
                    .pointerInput(state, viewport, widthPx, heightPx, tiles) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var moved = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    if (!moved && (change.position - down.position).getDistance() >
                                        viewConfiguration.touchSlop) moved = true
                                    if (moved) {
                                        state.grabCamera()
                                        val current = minimapProjection(tiles, state.camera, viewport, widthPx, heightPx)
                                        val world = current.toWorld(change.position)
                                        state.direct(CanvasCamera(world.x, world.y, state.camera.zoom))
                                        change.consume()
                                    }
                                }
                            } finally {
                                if (!moved) {
                                    val current = minimapProjection(tiles, state.camera, viewport, widthPx, heightPx)
                                    onTapWorld(current.toWorld(down.position))
                                }
                            }
                        }
                    },
            ) {
                if (!state.minimapVisible) return@Canvas
                val padding = 4f
                val usableWidth = (size.width - padding * 2f).coerceAtLeast(1f)
                val usableHeight = (size.height - padding * 2f).coerceAtLeast(1f)
                val projection = minimapProjection(tiles, camera, viewport, usableWidth, usableHeight)
                for (tile in tiles) {
                    if (!tile.valid) continue
                    val a = projection.toMap(Offset(tile.left, tile.top))
                    val b = projection.toMap(Offset(tile.right, tile.bottom))
                    val color = if (tile.key == focusKey) Color(0xFF8BEFD9) else Color(0x9983A4C0)
                    drawRoundRect(color = color, topLeft = a,
                        size = Size((b.x - a.x).coerceAtLeast(2f), (b.y - a.y).coerceAtLeast(2f)),
                        cornerRadius = CornerRadius(2f))
                }
                val worldScale = viewport.basePx * camera.zoom
                val halfW = viewport.width / (2f * worldScale)
                val halfH = viewport.height / (2f * worldScale)
                val v = Rect(camera.centerX - halfW, camera.centerY - halfH,
                    camera.centerX + halfW, camera.centerY + halfH)
                val a = projection.toMap(Offset(v.left, v.top))
                val b = projection.toMap(Offset(v.right, v.bottom))
                drawRoundRect(color = Color.White, topLeft = a,
                    size = Size((b.x - a.x).coerceAtLeast(4f), (b.y - a.y).coerceAtLeast(4f)),
                    cornerRadius = CornerRadius(2f), style = Stroke(1.4f))
            }
        }
        Box(
            Modifier.fillMaxWidth().height(32.dp).desktopMotionClick(onClick = onOpenSettings)
                .semantics { contentDescription = settingsDescription },
            contentAlignment = Alignment.Center,
        ) {
            OpalText(label, fontSize = 11.sp, color = Color(0xFFEDF4F8), fontWeight = FontWeight.Medium)
        }
    }
}
