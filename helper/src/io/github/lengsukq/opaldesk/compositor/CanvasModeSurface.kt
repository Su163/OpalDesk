package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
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

/** The interaction surface below windows. It only receives pointers that no window claimed. */
@Composable
internal fun CanvasModeBackdrop(ui: WorkspaceUiState, viewport: CanvasViewport, modifier: Modifier = Modifier) {
    val state = ui.canvas
    Box(
        modifier
            .fillMaxSize()
            .canvasGrabOnDown(state)
            .pointerInput(state, viewport) {
                detectTransformGestures(panZoomLock = false) { centroid, pan, zoom, _ ->
                    val current = state.camera
                    val zoomed = if (zoom != 1f) {
                        CanvasGeometry.zoomAt(centroid, current.zoom * zoom, current, viewport)
                    } else current
                    state.direct(CanvasGeometry.panBy(zoomed, pan.x, pan.y, viewport))
                }
            }
            .pointerInput(state, viewport) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Scroll) continue
                        val change = event.changes.firstOrNull {
                            it.scrollDelta.x != 0f || it.scrollDelta.y != 0f
                        } ?: continue
                        val meta = event.motionEvent?.metaState ?: 0
                        val ctrl = meta and KeyEvent.META_CTRL_ON != 0
                        val shift = meta and KeyEvent.META_SHIFT_ON != 0
                        state.grabCamera()
                        val current = state.camera
                        val next = when {
                            ctrl -> CanvasGeometry.zoomAt(change.position,
                                current.zoom * exp(-change.scrollDelta.y * .13f), current, viewport)
                            shift -> CanvasGeometry.panBy(current, 0f, -change.scrollDelta.y * 48f, viewport)
                            else -> CanvasGeometry.panBy(current,
                                -change.scrollDelta.x * 48f, -change.scrollDelta.y * 48f, viewport)
                        }
                        state.direct(next)
                        change.consume()
                    }
                }
            }
    )
}

@Composable
internal fun CanvasModeSurface(
    ui: WorkspaceUiState,
    scene: CompositorScene,
    viewport: CanvasViewport,
    fitPaddingPx: Float,
    topInsetDp: Float,
    modifier: Modifier = Modifier,
) {
    val state = ui.canvas
    val density = LocalDensity.current
    val appearance = LocalDesktopChromeAppearance.current
    val systemMotionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val systemAnimatorsEnabled = remember { android.animation.ValueAnimator.areAnimatorsEnabled() }
    val animationsEnabled = appearance.speed > 0 && systemMotionScale > 0f && systemAnimatorsEnabled
    val focusKey = scene.focusedWindow?.let { WorkspaceSnapshotPolicy.key(it) }
    val validKeys = remember(scene.windows) { scene.windows.mapTo(hashSetOf()) { WorkspaceSnapshotPolicy.key(it) } }
    val visibleKeys = remember(scene.windows) { scene.visibleWindows.mapTo(hashSetOf()) { WorkspaceSnapshotPolicy.key(it) } }
    val visibleTiles = state.tiles.values.filter { it.key in visibleKeys }

    fun motionTravel(style: DesktopMotionStyle): Int =
        (style.duration(appearance) * systemMotionScale).toInt().coerceAtLeast(1)

    fun focusOn(window: CompositorWindow) {
        val tile = state.tiles[WorkspaceSnapshotPolicy.key(window)] ?: return
        val target = CanvasGeometry.alignedTo(tile, viewport, fitPaddingPx) ?: return
        state.recordHistory(focusKey)
        if (scene.focusedWindow?.windowId != window.windowId) WorkspaceWindowActions.focus(ui, window)
        if (animationsEnabled) {
            state.animateTo(target, CanvasAnchor.FOCUS, motionTravel(DesktopMotionStyle.CANVAS_FOCUS),
                CanvasAttention.READING)
        } else {
            state.snapTo(target, CanvasAnchor.FOCUS, CanvasAttention.READING)
        }
    }

    fun fitAll() {
        if (visibleTiles.isEmpty()) return
        val target = CanvasGeometry.fit(visibleTiles, viewport, fitPaddingPx) ?: return
        state.recordHistory(focusKey)
        val nextAttention = if (target.zoom >= CanvasGeometry.OVERVIEW_EXIT_ZOOM) CanvasAttention.READING
            else CanvasAttention.OVERVIEW
        if (animationsEnabled) {
            state.animateTo(target, CanvasAnchor.FIT, motionTravel(DesktopMotionStyle.CANVAS_FIT), nextAttention)
        } else {
            state.snapTo(target, CanvasAnchor.FIT, nextAttention)
        }
    }

    fun zoomBy(factor: Float) {
        val target = CanvasGeometry.zoomAt(viewport.center, state.camera.zoom * factor, state.camera, viewport)
        if (animationsEnabled) {
            state.animateTo(target, CanvasAnchor.FREE, motionTravel(DesktopMotionStyle.CANVAS_ZOOM))
        } else {
            state.snapTo(target, CanvasAnchor.FREE, CanvasGeometry.attentionAfterZoom(state.attention, target.zoom))
        }
    }

    fun goBack() {
        val entry = state.popHistory(validKeys) ?: return
        entry.focusKey?.let { key ->
            scene.windows.firstOrNull { WorkspaceSnapshotPolicy.key(it) == key }?.let { window ->
                if (window.windowId != scene.focusedWindow?.windowId) WorkspaceWindowActions.focus(ui, window)
            }
        }
        if (animationsEnabled) {
            state.animateTo(entry.camera, entry.anchor, motionTravel(DesktopMotionStyle.CANVAS_FOCUS),
                entry.attention)
        } else {
            state.snapTo(entry.camera, entry.anchor, entry.attention)
        }
    }

    fun tapAt(position: Offset) {
        val hit = scene.visibleWindows
            .sortedByDescending { CompositorGeometry.effectiveZOrder(it, emptySet()) }
            .firstOrNull { window ->
                val tile = state.tiles[WorkspaceSnapshotPolicy.key(window)] ?: return@firstOrNull false
                CanvasGeometry.screenRect(tile, state.camera, viewport).contains(position)
            }
        if (hit != null) focusOn(hit)
    }

    DisposableEffect(state) {
        onDispose { state.inputHeld = false }
    }
    SideEffect {
        CanvasShortcutBridge.handler = { keyCode ->
            when (keyCode) {
                KeyEvent.KEYCODE_EQUALS -> zoomBy(1.25f)
                KeyEvent.KEYCODE_MINUS -> zoomBy(.8f)
                KeyEvent.KEYCODE_0 -> fitAll()
            }
        }
    }
    DisposableEffect(ui) {
        onDispose { CanvasShortcutBridge.handler = null }
    }

    // One frame clock for the whole camera. Only the draw layer reads the camera while it moves.
    LaunchedEffect(ui, animationsEnabled) {
        if (!ui.canvasRequested) return@LaunchedEffect
        if (!animationsEnabled) {
            snapshotFlow { state.navigating }.collect { if (it) state.completeMotionNow() }
            return@LaunchedEffect
        }
        while (isActive) {
            snapshotFlow { state.navigating }.first { it }
            var lastFrameNanos = 0L
            while (state.navigating && ui.canvasRequested && isActive) {
                val now = withFrameNanos { it }
                val seconds = if (lastFrameNanos == 0L) 0f else (now - lastFrameNanos) / 1_000_000_000f
                lastFrameNanos = now
                if (!state.advance(seconds)) break
            }
        }
    }

    // History identity and camera anchors survive window removal and rotation only if re-resolved.
    LaunchedEffect(validKeys) { state.pruneHistory(validKeys) }
    var previousViewport by remember { mutableStateOf(viewport) }
    LaunchedEffect(viewport) {
        if (previousViewport == viewport) return@LaunchedEffect
        previousViewport = viewport
        if (!state.hasSeed || state.anchor == CanvasAnchor.FREE) return@LaunchedEffect
        val tiles = state.tiles.values.filter { it.key in visibleKeys }
        val target = when (state.anchor) {
            CanvasAnchor.FIT -> CanvasGeometry.fit(tiles, viewport, fitPaddingPx)
            CanvasAnchor.FOCUS -> focusKey?.let(state.tiles::get)
                ?.let { CanvasGeometry.alignedTo(it, viewport, fitPaddingPx) }
            CanvasAnchor.FREE -> null
        }
        if (target == null) {
            state.snapTo(state.camera, CanvasAnchor.FREE, state.attention)
        } else {
            val attention = if (state.anchor == CanvasAnchor.FOCUS) CanvasAttention.READING
            else if (target.zoom >= CanvasGeometry.OVERVIEW_EXIT_ZOOM) CanvasAttention.READING else CanvasAttention.OVERVIEW
            state.snapTo(target, state.anchor, attention)
        }
    }
    // A session can keep its camera while another mode temporarily changes the scene.
    // Re-resolve FOCUS/FIT when Canvas becomes the active surface again, never during a frame.
    LaunchedEffect(state.hasSeed, ui.workspaceModeRevision) {
        if (!state.hasSeed || state.anchor == CanvasAnchor.FREE) return@LaunchedEffect
        val tiles = state.tiles.values.filter { it.key in visibleKeys }
        val target = when (state.anchor) {
            CanvasAnchor.FIT -> CanvasGeometry.fit(tiles, viewport, fitPaddingPx)
            CanvasAnchor.FOCUS -> focusKey?.let(state.tiles::get)
                ?.let { CanvasGeometry.alignedTo(it, viewport, fitPaddingPx) }
            CanvasAnchor.FREE -> null
        }
        if (target == null) {
            state.snapTo(state.camera, CanvasAnchor.FREE, state.attention)
        } else {
            val attention = if (state.anchor == CanvasAnchor.FOCUS) CanvasAttention.READING
            else if (target.zoom >= CanvasGeometry.OVERVIEW_EXIT_ZOOM) CanvasAttention.READING else CanvasAttention.OVERVIEW
            state.snapTo(target, state.anchor, attention)
        }
    }

    val mapWidth = with(density) {
        minOf(118.dp, (viewport.width.toDp() * .32f).coerceAtLeast(74.dp))
    }
    val topDp = (topInsetDp + 8f).dp

    Box(modifier.fillMaxSize()) {
        // Above windows only while they must not receive input. Tap/drag/pinch stay live here.
        if (state.attention == CanvasAttention.OVERVIEW || state.navigating || state.inputHeld) {
            Box(
                Modifier.fillMaxSize().zIndex(1f)
                    .pointerInput(state) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                state.inputHeld = event.changes.any { it.pressed }
                            }
                        }
                    }
                    .canvasGrabOnDown(state)
                    .pointerInput(state, viewport) {
                        detectTransformGestures(panZoomLock = false) { centroid, pan, zoom, _ ->
                            val current = state.camera
                            val zoomed = if (zoom != 1f) {
                                CanvasGeometry.zoomAt(centroid, current.zoom * zoom, current, viewport)
                            } else current
                            state.direct(CanvasGeometry.panBy(zoomed, pan.x, pan.y, viewport))
                        }
                    }
                    .pointerInput(scene.windows, viewport) {
                        detectTapGestures { position -> tapAt(position) }
                    }
            )
        }

        Row(
            Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = topDp).zIndex(2f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.hasHistory()) {
                CanvasHudIconButton(ChromeGlyph.BACK, stringResource(R.string.canvas_previous_view), onBack = ::goBack)
            }
            CanvasHudTextButton(ChromeGlyph.CANVAS, stringResource(R.string.canvas_fit_all), onClick = ::fitAll)
        }

        CanvasMinimap(
            state = state,
            tiles = state.tiles.values.toList(),
            camera = state.camera,
            focusKey = focusKey,
            viewport = viewport,
            width = mapWidth,
            topDp = topDp,
            onZoomIn = { zoomBy(1.25f) },
            onZoomOut = { zoomBy(.8f) },
            onTapWorld = { world ->
                state.grabCamera()
                val target = CanvasCamera(world.x, world.y, state.camera.zoom)
                if (animationsEnabled) state.animateTo(target, CanvasAnchor.FREE,
                    motionTravel(DesktopMotionStyle.CANVAS_FOCUS)) else state.snapTo(target, CanvasAnchor.FREE,
                    CanvasGeometry.attentionAfterZoom(state.attention, target.zoom))
            },
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = topDp).zIndex(2f),
        )

        if (scene.visibleWindows.isEmpty()) {
            CanvasEmptyState(onOpenApp = { ui.toggleAppPicker() }, modifier = Modifier.align(Alignment.Center).zIndex(2f))
        }

        var showHint by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            delay(6_000)
            showHint = false
        }
        if (showHint && scene.visibleWindows.isNotEmpty()) {
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp).zIndex(2f)
                    .desktopMenuGlass(OpalShapes.capsule, elevation = 6.dp, overWindow = true)
                    .desktopMotionClick { showHint = false }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                OpalText(stringResource(R.string.canvas_hint), fontSize = 12.sp,
                    color = OpalPalette.TextSecondary, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** Active only while a Canvas surface is composed; DesktopActivity asks before forwarding keys. */
internal object CanvasShortcutBridge {
    @Volatile
    var handler: ((Int) -> Unit)? = null

    fun handle(event: KeyEvent): Boolean {
        val supported = event.keyCode == KeyEvent.KEYCODE_EQUALS ||
            event.keyCode == KeyEvent.KEYCODE_MINUS || event.keyCode == KeyEvent.KEYCODE_0
        if (!supported || !event.isCtrlPressed || !event.isAltPressed) return false
        val action = handler ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) action(event.keyCode)
        return true
    }
}

private fun Modifier.canvasGrabOnDown(state: CanvasSessionState): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            state.grabCamera()
        }
    }
}

@Composable
private fun CanvasHudIconButton(glyph: ChromeGlyph, description: String, onBack: () -> Unit) {
    Box(
        Modifier.desktopMenuGlass(OpalShapes.capsule, elevation = 6.dp, overWindow = true)
            .desktopMotionClick(onClick = onBack)
            .semantics { contentDescription = description }
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        OpalGlyphIcon(glyph, tint = OpalPalette.TextPrimary, size = 15.dp)
    }
}

@Composable
private fun CanvasHudTextButton(glyph: ChromeGlyph, text: String, onClick: () -> Unit) {
    Row(
        Modifier.desktopMenuGlass(OpalShapes.capsule, elevation = 6.dp, overWindow = true)
            .desktopMotionClick(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        OpalGlyphIcon(glyph, tint = OpalPalette.AccentCyan, size = 13.dp)
        OpalText(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = OpalPalette.TextPrimary)
    }
}

@Composable
private fun CanvasMiniButton(text: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier.desktopMotionClick(onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 5.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        OpalText(text, fontSize = 15.sp, color = OpalPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CanvasEmptyState(onOpenApp: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.desktopMenuGlass(OpalShapes.card, elevation = 10.dp, overWindow = true)
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OpalText(stringResource(R.string.canvas_empty_title), fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold, color = OpalPalette.TextPrimary)
        OpalText(stringResource(R.string.canvas_empty_body), fontSize = 12.sp,
            color = OpalPalette.TextSecondary)
        Row(
            Modifier.padding(top = 3.dp).desktopMotionClick(onClick = onOpenApp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OpalGlyphIcon(ChromeGlyph.APPS_GRID, tint = OpalPalette.AccentBlue, size = 14.dp)
            OpalText(stringResource(R.string.canvas_open_app), fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, color = OpalPalette.AccentBlue)
        }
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
private fun CanvasMinimap(
    state: CanvasSessionState,
    tiles: List<CanvasTile>,
    camera: CanvasCamera,
    focusKey: String?,
    viewport: CanvasViewport,
    width: Dp,
    topDp: Dp,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onTapWorld: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val appearance = LocalDesktopChromeAppearance.current
    val animationsEnabled = appearance.speed > 0
    val accent = OpalPalette.AccentCyan
    val muted = OpalPalette.TextSecondary
    val mapHeight = if (state.minimapExpanded) 62.dp else 26.dp
    val innerWidth = width - 12.dp
    val density = LocalDensity.current
    val widthPx = with(density) { innerWidth.toPx() }
    val heightPx = with(density) { mapHeight.toPx() }
    val zoomPercent = (state.camera.zoom * 100f).toInt()
    Column(
        modifier.width(width).desktopMenuGlass(OpalShapes.card, elevation = 8.dp, overWindow = true)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (state.minimapExpanded) {
            Canvas(
                Modifier.fillMaxWidth().height(mapHeight)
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
                val projection = minimapProjection(tiles, camera, viewport, widthPx, heightPx)
                val radius = CornerRadius(2.dp.toPx())
                for (tile in tiles) {
                    if (!tile.valid) continue
                    val a = projection.toMap(Offset(tile.left, tile.top))
                    val b = projection.toMap(Offset(tile.right, tile.bottom))
                    val color = if (tile.key == focusKey) accent else muted.copy(alpha = .55f)
                    drawRoundRect(color = color, topLeft = a,
                        size = Size((b.x - a.x).coerceAtLeast(2f), (b.y - a.y).coerceAtLeast(2f)),
                        cornerRadius = radius)
                }
                val worldScale = viewport.basePx * camera.zoom
                val halfW = viewport.width / (2f * worldScale)
                val halfH = viewport.height / (2f * worldScale)
                val v = Rect(camera.centerX - halfW, camera.centerY - halfH,
                    camera.centerX + halfW, camera.centerY + halfH)
                val a = projection.toMap(Offset(v.left, v.top))
                val b = projection.toMap(Offset(v.right, v.bottom))
                drawRoundRect(color = Color.White.copy(alpha = .92f), topLeft = a,
                    size = Size((b.x - a.x).coerceAtLeast(4f), (b.y - a.y).coerceAtLeast(4f)),
                    cornerRadius = CornerRadius(1.5.dp.toPx()), style = Stroke(width = 1.25.dp.toPx()))
            }
        }
        Row(
            Modifier.fillMaxWidth().desktopMotionClick { state.minimapExpanded = !state.minimapExpanded }
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(
                if (state.minimapExpanded) {
                    if (state.attention == CanvasAttention.OVERVIEW) stringResource(R.string.canvas_overview_hint)
                    else stringResource(R.string.canvas_zoom_percent, zoomPercent)
                } else stringResource(R.string.canvas_zoom_percent, zoomPercent),
                modifier = Modifier.weight(1f),
                fontSize = 10.sp,
                color = if (state.attention == CanvasAttention.OVERVIEW) accent else OpalPalette.TextSecondary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            if (state.minimapExpanded) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    CanvasMiniButton("\u2212", stringResource(R.string.canvas_zoom_out), onZoomOut)
                    CanvasMiniButton("+", stringResource(R.string.canvas_zoom_in), onZoomIn)
                    OpalGlyphIcon(ChromeGlyph.CHEVRON_DOWN, tint = OpalPalette.TextSecondary, size = 10.dp)
                }
            } else {
                OpalGlyphIcon(ChromeGlyph.CHEVRON_UP, tint = OpalPalette.TextSecondary, size = 10.dp)
            }
        }
    }
}
