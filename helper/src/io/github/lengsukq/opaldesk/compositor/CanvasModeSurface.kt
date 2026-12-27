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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.platform.LocalView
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
import io.github.lengsukq.opaldesk.protocol.OpalWindowPinStore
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
            .canvasScrollInput(state, viewport)
    )
}

@Composable
internal fun CanvasModeSurface(
    ui: WorkspaceUiState,
    scene: CompositorScene,
    viewport: CanvasViewport,
    fitPaddingPx: Float,
    visualGeometry: WindowVisualGeometryRegistry,
    topInsetDp: Float,
    bottomInsetDp: Float,
    leftInsetDp: Float = 0f,
    rightInsetDp: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val state = ui.canvas
    val density = LocalDensity.current
    val menuScope = rememberWorkspaceWindowMenuScope(ui)
    val appearance = LocalDesktopChromeAppearance.current
    val systemMotionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val systemAnimatorsEnabled = remember { android.animation.ValueAnimator.areAnimatorsEnabled() }
    val animationsEnabled = appearance.speed > 0 && systemMotionScale > 0f && systemAnimatorsEnabled
    val focusKey = scene.focusedWindow?.let { WorkspaceSnapshotPolicy.key(it) }
    val validKeys = remember(scene.windows) { scene.windows.mapTo(hashSetOf()) { WorkspaceSnapshotPolicy.key(it) } }
    val visibleKeys = remember(scene.windows) { scene.visibleWindows.mapTo(hashSetOf()) { WorkspaceSnapshotPolicy.key(it) } }
    val pinnedWindowIds by OpalWindowPinStore.pinnedIdsFlow.collectAsState()
    val visibleOrder = remember(scene.visibleWindows, pinnedWindowIds) {
        canvasWindowsBackToFront(scene.visibleWindows, pinnedWindowIds).map(WorkspaceSnapshotPolicy::key)
    }
    val visibleTiles = remember(state.tiles, visibleOrder) { visibleOrder.mapNotNull(state.tiles::get) }
    // A provisional corner drag affects the minimap, not the camera: retargeting a FOCUS anchor
    // while the finger is down would hide its handle, canceling the drag before UP.
    val anchorTiles = remember(state.committedTiles, visibleOrder) {
        visibleOrder.mapNotNull(state.committedTiles::get)
    }
    var mapAnchor by remember { mutableStateOf<Rect?>(null) }
    val cropEdit = state.cropEdit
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
        state.markFocusAnchor(tile.key)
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
        val restored = when (entry.anchor) {
            CanvasAnchor.FOCUS -> entry.focusKey?.let(state.tiles::get)
                ?.let { CanvasGeometry.alignedTo(it, viewport, fitPaddingPx) }
            CanvasAnchor.FIT -> CanvasGeometry.fit(visibleTiles, viewport, fitPaddingPx)
            CanvasAnchor.FREE -> entry.camera
        }
        state.markFocusAnchor(entry.focusKey)
        val anchor = if (restored == null) CanvasAnchor.FREE else entry.anchor
        val destination = restored ?: entry.camera
        if (anchor == CanvasAnchor.FIT) state.allowZoomOutTo(destination.zoom)
        if (animationsEnabled) state.animateTo(destination, anchor, entry.attention)
        else state.snapTo(destination, anchor, entry.attention)
    }

    fun tapAt(position: Offset) {
        val hit = canvasWindowsBackToFront(scene.visibleWindows, pinnedWindowIds).asReversed()
            .firstOrNull { window ->
                val tile = state.tiles[WorkspaceSnapshotPolicy.key(window)] ?: return@firstOrNull false
                CanvasGeometry.screenRect(tile, state.camera, viewport).contains(position)
            }
        if (hit != null) focusOn(hit)
    }

    fun selectWindow(window: CompositorWindow) {
        if (scene.focusedWindow?.windowId != window.windowId) WorkspaceWindowActions.focus(ui, window)
    }

    fun focusView(target: CanvasCamera, targetAnchor: CanvasAnchor = CanvasAnchor.FOCUS,
        attention: CanvasAttention = CanvasAttention.READING) {
        if (animationsEnabled) state.animateTo(target, targetAnchor, attention)
        else state.snapTo(target, targetAnchor, attention)
    }

    fun cancelCrop() {
        val previous = state.cancelCropEdit(animationsEnabled) ?: return
        previous.focusKey?.let { key ->
            scene.visibleWindows.firstOrNull { WorkspaceSnapshotPolicy.key(it) == key }?.let(::selectWindow)
        }
    }

    fun beginCrop(window: CompositorWindow) {
        val key = WorkspaceSnapshotPolicy.key(window)
        val sourceAspect = window.contentWidth.coerceAtLeast(1).toFloat() /
            window.contentHeight.coerceAtLeast(1).toFloat()
        val edit = state.beginCropEdit(key, window.windowId, sourceAspect, focusKey) ?: return
        val target = CanvasGeometry.alignedTo(edit.fullTile, viewport, fitPaddingPx)
        if (target == null) {
            state.cancelCropEdit()
            return
        }
        selectWindow(window)
        state.markFocusAnchor(key)
        state.settingsOpen = false
        focusView(target)
    }

    fun openWindowMenu(window: CompositorWindow, anchor: Offset) {
        val valid = menuScope.guard(window, WorkspaceWindowMenuSurface.CANVAS)
        if (!valid()) return
        WorkspaceWindowActions.focus(ui, window)
        val actions = buildList {
            add(WindowHeaderAction(focusActionLabel, run = { focusOn(window) }))
            if (state.hasHistory()) {
                add(WindowHeaderAction(originalActionLabel, run = ::goBack))
            }
            val key = WorkspaceSnapshotPolicy.key(window)
            val existingCrop = state.crops[key]
            if (existingCrop == null) {
                add(WindowHeaderAction(cropActionLabel, run = { beginCrop(window) }))
            } else {
                add(WindowHeaderAction(adjustCropActionLabel, run = { beginCrop(window) }))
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
        ui.openWindowHeaderMenu(WindowHeaderMenuRequest(window.windowId, anchor, actions, valid = valid, title = window.title))
    }

    DisposableEffect(state) {
        onDispose {
            state.inputHeld = false
            state.cancelCropEdit()
        }
    }

    // A closed/replaced/rotated source cannot continue an editor on stale coordinates.
    LaunchedEffect(scene.visibleWindows, cropEdit?.key, cropEdit?.windowId) {
        val edit = state.cropEdit ?: return@LaunchedEffect
        val matches = scene.visibleWindows.any {
            it.windowId == edit.windowId && WorkspaceSnapshotPolicy.key(it) == edit.key &&
                kotlin.math.abs(it.contentWidth.coerceAtLeast(1).toFloat() /
                    it.contentHeight.coerceAtLeast(1) - edit.sourceAspect) < .001f
        }
        if (!matches) cancelCrop()
    }
    val latestDismissCanvas by rememberUpdatedState<() -> Boolean> {
        when {
            state.cropEditing -> {
                cancelCrop()
                true
            }
            state.settingsOpen -> {
                state.settingsOpen = false
                true
            }
            else -> false
        }
    }
    DisposableEffect(ui, state) {
        val dismiss: () -> Boolean = { latestDismissCanvas() }
        ui.canvasOverlayDismiss = dismiss
        onDispose {
            if (ui.canvasOverlayDismiss === dismiss) ui.canvasOverlayDismiss = null
            state.settingsOpen = false
        }
    }
    val shortcutOwner = LocalView.current.rootView
    val latestShortcut by rememberUpdatedState<(Int) -> Boolean> { keyCode ->
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) latestDismissCanvas()
        else if (state.cropEditing || state.settingsOpen || ui.hasAnyOpenOverlay()) false
        else {
            when (keyCode) {
                KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS -> zoomBy(1.25f)
                KeyEvent.KEYCODE_MINUS -> zoomBy(.8f)
                KeyEvent.KEYCODE_0 -> fitAll()
            }
            true
        }
    }
    DisposableEffect(shortcutOwner, state) {
        val handler: (Int) -> Boolean = { latestShortcut(it) }
        CanvasShortcutBridge.install(shortcutOwner, handler, ui::canvasOverlayOpen)
        onDispose { CanvasShortcutBridge.remove(shortcutOwner, handler) }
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
        state.cropEdit?.let { edit ->
            CanvasGeometry.alignedTo(edit.fullTile, viewport, fitPaddingPx)?.let { focusView(it) }
            return@LaunchedEffect
        }
        if (!state.hasSeed || state.anchor == CanvasAnchor.FREE) return@LaunchedEffect
        resolveAnchor(state, state.anchor, state.focusAnchorKey ?: focusKey, anchorTiles, viewport, fitPaddingPx)
    }
    LaunchedEffect(state.hasSeed, ui.workspaceModeRevision, anchorTiles, state.focusAnchorKey, focusKey) {
        if (!state.hasSeed || state.anchor == CanvasAnchor.FREE || state.cropEditing) return@LaunchedEffect
        resolveAnchor(state, state.anchor, state.focusAnchorKey ?: focusKey, anchorTiles, viewport, fitPaddingPx,
            animate = animationsEnabled)
    }

    val mapWidth = with(density) {
        minOf(118.dp, (viewport.width.toDp() * .31f).coerceAtLeast(64.dp))
    }
    val mapHeight = with(density) {
        minOf(76.dp, (viewport.height.toDp() * .18f).coerceAtLeast(30.dp))
    }
    val top = (topInsetDp + 10f).dp

    Box(modifier.fillMaxSize().canvasInputHost(state, viewport) { point ->
        !state.settingsOpen && !ui.hasAnyOpenOverlay() && mapAnchor?.contains(point) != true
    }) {
        // Above windows only while they must not receive input. Tap/drag/pinch stay live here.
        if (!state.cropEditing && (state.attention == CanvasAttention.OVERVIEW || state.navigating || state.inputHeld)) {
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
                    .canvasScrollInput(state, viewport)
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

        if (!state.cropEditing) {
        CanvasWindowOutline(scene, state, viewport, focusKey)

        if (state.attention == CanvasAttention.READING && !state.navigating) {
            CanvasWindowHandles(
                ui = ui,
                scene = scene,
                state = state,
                viewport = viewport,
                visibleKeys = visibleKeys,
                visualGeometry = visualGeometry,
                onFocus = ::selectWindow,
                onMenu = ::openWindowMenu,
            )
        }

        CanvasMinimap(
            state = state,
            tiles = visibleTiles,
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
            onOpenSettings = { state.settingsOpen = true },
            onBoundsChanged = { mapAnchor = it },
            modifier = Modifier.align(Alignment.TopEnd).padding(end = (rightInsetDp + 10f).dp, top = top).zIndex(2f),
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
            !state.cropEditing) {
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = (bottomInsetDp + 12f).dp).zIndex(2f)
                    .desktopMenuGlass(OpalShapes.capsule, elevation = 6.dp, overWindow = true)
                    .desktopMotionClick { showHint = false }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                OpalText(stringResource(R.string.canvas_hint), fontSize = 12.sp,
                    color = OpalPalette.TextSecondary, fontWeight = FontWeight.Medium)
            }
        }

        if (state.settingsOpen && !state.cropEditing) {
            CanvasSettingsPanel(
                state = state,
                currentWindow = scene.focusedWindow,
                onDismiss = { state.settingsOpen = false },
                onFitAll = { state.settingsOpen = false; fitAll() },
                onFocusCurrent = { state.settingsOpen = false; scene.focusedWindow?.let(::focusOn) },
                onZoomIn = { zoomBy(1.25f) },
                onZoomOut = { zoomBy(.8f) },
                anchorInRoot = mapAnchor,
                topInsetDp = topInsetDp,
                bottomInsetDp = bottomInsetDp,
            )
        }

        val cropWindow = cropEdit?.let { edit ->
            scene.visibleWindows.firstOrNull { it.windowId == edit.windowId && WorkspaceSnapshotPolicy.key(it) == edit.key }
        }
        if (cropWindow != null && cropEdit != null) {
            key(cropEdit.key, cropEdit.windowId) {
                CanvasCropEditor(
                    windowTitle = cropWindow.title,
                    sourceAspect = cropEdit.sourceAspect,
                    tile = cropEdit.fullTile,
                    state = state,
                    viewport = viewport,
                    initial = cropEdit.initial,
                    topInsetDp = topInsetDp,
                    bottomInsetDp = bottomInsetDp,
                    leftInsetDp = leftInsetDp,
                    rightInsetDp = rightInsetDp,
                    onPreviewPoseChanged = { pose -> state.updateCropPreview(cropEdit.key, pose) },
                    onCancel = ::cancelCrop,
                    onApply = { draft ->
                        if (state.applyCropEdit(cropEdit.key, draft)) {
                            state.markFocusAnchor(cropEdit.key)
                            state.tiles[cropEdit.key]?.let { CanvasGeometry.alignedTo(it, viewport, fitPaddingPx) }
                                ?.let { focusView(it) }
                        }
                    },
                )
            }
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
    animate: Boolean = false,
) {
    val target = CanvasGeometry.anchorTarget(anchor, focusKey, visibleTiles, viewport, fitPaddingPx)
    if (target == null) {
        state.snapTo(state.camera, CanvasAnchor.FREE, state.attention)
        return
    }
    if (anchor == CanvasAnchor.FIT) state.allowZoomOutTo(target.zoom)
    val attention = if (anchor == CanvasAnchor.FOCUS) CanvasAttention.READING
    else CanvasGeometry.attentionAfterZoom(CanvasAttention.READING, target.zoom)
    if (anchor == CanvasAnchor.FOCUS) state.markFocusAnchor(focusKey)
    if (state.destination == target) return
    if (animate) state.animateTo(target, anchor, attention)
    else state.snapTo(target, anchor, attention)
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

private fun Modifier.canvasGrabOnDown(state: CanvasSessionState): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            state.grabCamera()
        }
    }
}
