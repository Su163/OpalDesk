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
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop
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
                        CanvasGeometry.zoomAt(centroid, current.zoom * zoom, current, viewport,
                            state.minimumZoom)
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
                                current.zoom * exp(-change.scrollDelta.y * .13f), current, viewport,
                                state.minimumZoom)
                            shift -> CanvasGeometry.panBy(current, -change.scrollDelta.y * 48f, 0f, viewport)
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
    bottomInsetDp: Float,
    modifier: Modifier = Modifier,
) {
    val state = ui.canvas
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val appearance = LocalDesktopChromeAppearance.current
    val systemMotionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val systemAnimatorsEnabled = remember { android.animation.ValueAnimator.areAnimatorsEnabled() }
    val animationsEnabled = appearance.speed > 0 && systemMotionScale > 0f && systemAnimatorsEnabled
    val focusKey = scene.focusedWindow?.let { WorkspaceSnapshotPolicy.key(it) }
    val validKeys = remember(scene.windows) { scene.windows.mapTo(hashSetOf()) { WorkspaceSnapshotPolicy.key(it) } }
    val visibleKeys = remember(scene.windows) { scene.visibleWindows.mapTo(hashSetOf()) { WorkspaceSnapshotPolicy.key(it) } }
    val visibleTiles = state.tiles.values.filter { it.key in visibleKeys }
    var showSettings by remember { mutableStateOf(false) }
    var cropEditingWindowId by remember { mutableStateOf<Int?>(null) }
    var cropEditPrevious by remember { mutableStateOf<SavedCanvasCrop?>(null) }
    val focusActionLabel = stringResource(R.string.canvas_action_focus)
    val originalActionLabel = stringResource(R.string.canvas_action_original)
    val closeActionLabel = stringResource(R.string.canvas_action_close)
    val cropActionLabel = stringResource(R.string.canvas_action_crop)
    val adjustCropActionLabel = stringResource(R.string.canvas_action_adjust_crop)
    val restoreCropActionLabel = stringResource(R.string.canvas_action_restore_crop)

    fun focusOn(window: CompositorWindow) {
        val tile = state.tiles[WorkspaceSnapshotPolicy.key(window)] ?: return
        val target = CanvasGeometry.alignedTo(tile, viewport, fitPaddingPx) ?: return
        state.recordHistory(focusKey)
        if (scene.focusedWindow?.windowId != window.windowId) WorkspaceWindowActions.focus(ui, window)
        if (animationsEnabled) {
            state.animateTo(target, CanvasAnchor.FOCUS, CanvasAttention.READING)
        } else {
            state.snapTo(target, CanvasAnchor.FOCUS, CanvasAttention.READING)
        }
    }

    fun fitAll() {
        if (visibleTiles.isEmpty()) return
        val target = CanvasGeometry.fit(visibleTiles, viewport, fitPaddingPx) ?: return
        state.recordHistory(focusKey)
        state.allowZoomOutTo(target.zoom)
        val nextAttention = CanvasGeometry.attentionAfterZoom(CanvasAttention.READING, target.zoom)
        if (animationsEnabled) state.animateTo(target, CanvasAnchor.FIT, nextAttention)
        else state.snapTo(target, CanvasAnchor.FIT, nextAttention)
    }

    fun zoomBy(factor: Float) {
        val target = CanvasGeometry.zoomAt(viewport.center, state.camera.zoom * factor, state.camera, viewport,
            state.minimumZoom)
        if (animationsEnabled) state.animateTo(target, CanvasAnchor.FREE,
            CanvasGeometry.attentionAfterZoom(state.attention, target.zoom))
        else state.snapTo(target, CanvasAnchor.FREE, CanvasGeometry.attentionAfterZoom(state.attention, target.zoom))
    }

    fun goBack() {
        val entry = state.popHistory(validKeys) ?: return
        entry.focusKey?.let { key ->
            scene.windows.firstOrNull { WorkspaceSnapshotPolicy.key(it) == key }?.let { window ->
                if (window.windowId != scene.focusedWindow?.windowId) WorkspaceWindowActions.focus(ui, window)
            }
        }
        if (animationsEnabled) {
            state.animateTo(entry.camera, entry.anchor, entry.attention)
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

    fun selectWindow(window: CompositorWindow) {
        if (scene.focusedWindow?.windowId != window.windowId) WorkspaceWindowActions.focus(ui, window)
    }

    fun beginCrop(window: CompositorWindow, existing: SavedCanvasCrop?) {
        val key = WorkspaceSnapshotPolicy.key(window)
        val sourceAspect = window.contentWidth.coerceAtLeast(1).toFloat() /
            window.contentHeight.coerceAtLeast(1).toFloat()
        if (existing != null) state.setCrop(key, null, sourceAspect)
        cropEditPrevious = existing
        val tile = state.tiles[key] ?: return
        val target = CanvasGeometry.alignedTo(tile, viewport, fitPaddingPx) ?: return
        state.recordHistory(focusKey)
        state.cropEditing = true
        cropEditingWindowId = window.windowId
        state.snapTo(target, CanvasAnchor.FOCUS, CanvasAttention.READING)
    }

    fun openWindowMenu(window: CompositorWindow, anchor: Offset) {
        WorkspaceWindowActions.focus(ui, window)
        val actions = buildList {
            add(WindowHeaderAction(focusActionLabel, run = { focusOn(window) }))
            if (state.hasHistory()) {
                add(WindowHeaderAction(originalActionLabel, run = ::goBack))
            }
            val key = WorkspaceSnapshotPolicy.key(window)
            val existingCrop = state.crops[key]
            if (existingCrop == null) {
                add(WindowHeaderAction(cropActionLabel, run = { beginCrop(window, null) }))
            } else {
                add(WindowHeaderAction(adjustCropActionLabel, run = { beginCrop(window, existingCrop) }))
                add(WindowHeaderAction(restoreCropActionLabel, run = {
                    state.setCrop(key, null, window.contentWidth.coerceAtLeast(1).toFloat() /
                        window.contentHeight.coerceAtLeast(1).toFloat())
                    focusOn(window)
                }))
            }
            add(WindowHeaderAction(closeActionLabel, dividerBefore = true,
                icon = WindowMenuIcon.CLOSE,
                run = { BridgeClient.sendWindowActionAsync(window.windowId, BridgeProtocol.WinAction.CLOSE) }))
        }
        ui.openWindowHeaderMenu(WindowHeaderMenuRequest(window.windowId, anchor, actions, title = window.title))
    }

    DisposableEffect(state) {
        onDispose { state.inputHeld = false; state.cropEditing = false }
    }
    DisposableEffect(ui.canvasRequested, viewport, touchSlop, state) {
        val handler = if (ui.canvasRequested) CanvasPinchHandler(state, viewport, touchSlop) else null
        CanvasPinchBridge.handler = handler
        onDispose { if (CanvasPinchBridge.handler === handler) CanvasPinchBridge.handler = null }
    }
    DisposableEffect(ui.canvasRequested, viewport, state) {
        val scroll = if (ui.canvasRequested) CanvasScrollHandler(state, viewport) else null
        val bridge: ((android.view.MotionEvent) -> Boolean)? = scroll?.let { handler ->
            { event -> handler.handle(event) }
        }
        CanvasScrollBridge.handler = bridge
        onDispose { if (CanvasScrollBridge.handler === bridge) CanvasScrollBridge.handler = null }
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
        resolveAnchor(state, state.anchor, focusKey, visibleTiles, viewport, fitPaddingPx)
    }
    LaunchedEffect(state.hasSeed, ui.workspaceModeRevision) {
        if (!state.hasSeed || state.anchor == CanvasAnchor.FREE) return@LaunchedEffect
        resolveAnchor(state, state.anchor, focusKey, visibleTiles, viewport, fitPaddingPx)
    }

    val mapWidth = with(density) {
        minOf(118.dp, (viewport.width.toDp() * .31f).coerceAtLeast(64.dp))
    }
    val mapHeight = with(density) {
        minOf(76.dp, (viewport.height.toDp() * .18f).coerceAtLeast(30.dp))
    }
    val top = (topInsetDp + 10f).dp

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
                                CanvasGeometry.zoomAt(centroid, current.zoom * zoom, current, viewport,
                                    state.minimumZoom)
                            } else current
                            state.direct(CanvasGeometry.panBy(zoomed, pan.x, pan.y, viewport))
                        }
                    }
                    .pointerInput(scene.windows, viewport) {
                        detectTapGestures { position -> tapAt(position) }
                    }
            )
        }

        if (cropEditingWindowId == null) {
        CanvasWindowOutline(scene, state, viewport, focusKey)

        if (state.attention == CanvasAttention.READING && !state.navigating) {
            CanvasWindowHandles(
                ui = ui,
                scene = scene,
                state = state,
                viewport = viewport,
                visibleKeys = visibleKeys,
                onFocus = ::selectWindow,
                onMenu = ::openWindowMenu,
            )
        }

        CanvasMinimap(
            state = state,
            tiles = state.tiles.values.toList(),
            camera = state.camera,
            focusKey = focusKey,
            viewport = viewport,
            width = mapWidth,
            height = mapHeight,
            onTapWorld = { world ->
                state.grabCamera()
                val target = CanvasCamera(world.x, world.y, state.camera.zoom)
                if (animationsEnabled) state.animateTo(target, CanvasAnchor.FREE)
                else state.snapTo(target, CanvasAnchor.FREE,
                    CanvasGeometry.attentionAfterZoom(state.attention, target.zoom))
            },
            onOpenSettings = { showSettings = true },
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 10.dp, top = top).zIndex(2f),
        )
        }

        if (scene.visibleWindows.isEmpty()) {
            CanvasEmptyState(onOpenApp = { ui.toggleAppPicker() }, modifier = Modifier.align(Alignment.Center).zIndex(2f))
        }

        var showHint by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            delay(6_000)
            showHint = false
        }
        if (showHint && scene.visibleWindows.isNotEmpty() && state.attention == CanvasAttention.READING &&
            cropEditingWindowId == null) {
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

        if (showSettings) {
            CanvasSettingsPanel(
                state = state,
                currentWindow = scene.focusedWindow,
                onDismiss = { showSettings = false },
                onFitAll = { showSettings = false; fitAll() },
                onFocusCurrent = { showSettings = false; scene.focusedWindow?.let(::focusOn) },
                onZoomIn = { zoomBy(1.25f) },
                onZoomOut = { zoomBy(.8f) },
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 10.dp, top = top + 108.dp).zIndex(3f),
            )
        }

        val cropWindow = cropEditingWindowId?.let { id -> scene.windows.firstOrNull { it.windowId == id } }
        val cropKey = cropWindow?.let(WorkspaceSnapshotPolicy::key)
        val cropTile = cropKey?.let(state.tiles::get)
        if (cropWindow != null && cropTile != null) {
            val sourceAspect = cropWindow.contentWidth.coerceAtLeast(1).toFloat() /
                cropWindow.contentHeight.coerceAtLeast(1).toFloat()
            CanvasCropEditor(
                windowTitle = cropWindow.title,
                sourceAspect = sourceAspect,
                tile = cropTile,
                state = state,
                viewport = viewport,
                initial = cropEditPrevious ?: SavedCanvasCrop(.1f, .15f, .9f, .85f),
                topInsetDp = topInsetDp,
                bottomInsetDp = bottomInsetDp,
                onCancel = {
                    val window = cropWindow
                    val previous = cropEditPrevious
                    if (previous != null) {
                        state.setCrop(cropKey, previous, window.contentWidth.coerceAtLeast(1).toFloat() /
                            window.contentHeight.coerceAtLeast(1).toFloat())
                        state.tiles[cropKey]?.let { CanvasGeometry.alignedTo(it, viewport, fitPaddingPx) }
                            ?.let { state.snapTo(it, CanvasAnchor.FOCUS, CanvasAttention.READING) }
                    }
                    state.cropEditing = false
                    cropEditingWindowId = null
                    cropEditPrevious = null
                },
                onApply = { draft ->
                    state.setCrop(cropKey, draft, sourceAspect)
                    state.cropEditing = false
                    cropEditingWindowId = null
                    cropEditPrevious = null
                    state.tiles[cropKey]?.let { CanvasGeometry.alignedTo(it, viewport, fitPaddingPx) }?.let { target ->
                        state.recordHistory(focusKey)
                        state.snapTo(target, CanvasAnchor.FOCUS, CanvasAttention.READING)
                    }
                },
            )
        }
    }
}

private fun resolveAnchor(
    state: CanvasSessionState,
    anchor: CanvasAnchor,
    focusKey: String?,
    visibleTiles: List<CanvasTile>,
    viewport: CanvasViewport,
    fitPaddingPx: Float,
) {
    val target = when (anchor) {
        CanvasAnchor.FIT -> CanvasGeometry.fit(visibleTiles, viewport, fitPaddingPx)
        CanvasAnchor.FOCUS -> focusKey?.let(state.tiles::get)
            ?.let { CanvasGeometry.alignedTo(it, viewport, fitPaddingPx) }
        CanvasAnchor.FREE -> null
    }
    if (target == null) {
        state.snapTo(state.camera, CanvasAnchor.FREE, state.attention)
        return
    }
    if (anchor == CanvasAnchor.FIT) state.allowZoomOutTo(target.zoom)
    val attention = if (anchor == CanvasAnchor.FOCUS) CanvasAttention.READING
    else CanvasGeometry.attentionAfterZoom(CanvasAttention.READING, target.zoom)
    state.snapTo(target, anchor, attention)
}

/** Screen-space outline shared by every window, independent of the per-window content scale. */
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
