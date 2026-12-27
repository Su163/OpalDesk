package io.github.lengsukq.opaldesk.compositor

import android.view.PointerIcon as AndroidCursor
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.OpalWindowPinStore
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalShapes
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.desktopMenuGlass
import io.github.lengsukq.opaldesk.ui.desktopMotionClick
import io.github.lengsukq.opaldesk.ui.desktopPanelEntrance
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import kotlin.math.roundToInt

@Composable
internal fun CanvasWindowOutline(
    scene: CompositorScene,
    state: CanvasSessionState,
    viewport: CanvasViewport,
    focusKey: String?,
) {
    val pinned by OpalWindowPinStore.pinnedIdsFlow.collectAsState()
    val stack = remember(scene.windows, pinned) { canvasWindowsBackToFront(scene.visibleWindows, pinned) }
    val focus = remember(stack, focusKey) { stack.indexOfFirst { WorkspaceSnapshotPolicy.key(it) == focusKey } }
    val color = OpalPalette.AccentCyan.copy(alpha = .78f)
    Canvas(Modifier.fillMaxSize()) {
        if (focus < 0 || focusKey == null) return@Canvas
        val tile = state.tiles[focusKey] ?: return@Canvas
        val rect = CanvasGeometry.screenRect(tile, state.camera, viewport)
        drawContext.canvas.save()
        try {
            // An always-on-top app can occlude even the focused app's outline.
            for (i in focus + 1 until stack.size) {
                val above = state.tiles[WorkspaceSnapshotPolicy.key(stack[i])] ?: continue
                val cover = CanvasGeometry.screenRect(above, state.camera, viewport)
                if (cover.overlaps(rect)) drawContext.canvas.clipRect(cover.left, cover.top, cover.right, cover.bottom, ClipOp.Difference)
            }
            drawRoundRect(color, rect.topLeft, rect.size, CornerRadius(12.dp.toPx()), style = Stroke(1.4.dp.toPx()))
        } finally {
            drawContext.canvas.restore()
        }
    }
}

@Composable
internal fun CanvasWindowHandles(
    ui: WorkspaceUiState,
    scene: CompositorScene,
    state: CanvasSessionState,
    viewport: CanvasViewport,
    visibleKeys: Set<String>,
    visualGeometry: WindowVisualGeometryRegistry,
    onFocus: (CompositorWindow) -> Unit,
    onMenu: (CompositorWindow, Offset) -> Unit,
) {
    if (!ui.canvasRequested) return
    val density = LocalDensity.current
    val pinned by OpalWindowPinStore.pinnedIdsFlow.collectAsState()
    val stack = remember(scene.windows, pinned, visibleKeys) {
        canvasWindowsBackToFront(scene.visibleWindows.filter { WorkspaceSnapshotPolicy.key(it) in visibleKeys }, pinned)
    }
    val zoom by remember(state) { derivedStateOf { state.camera.zoom } }
    val targets = remember(stack, state.tiles, zoom, viewport, density.density) {
        val basis = CanvasCamera(0f, 0f, zoom)
        val bodies = stack.mapNotNull { window ->
            state.tiles[WorkspaceSnapshotPolicy.key(window)]?.let {
                CanvasChromeSurface(window.windowId, CanvasGeometry.screenRect(it, basis, viewport))
            }
        }
        CanvasChromeGeometry.handles(bodies, density.density).associateBy { it.id }
    }
    for (window in stack) {
        val handles = targets[window.windowId] ?: continue
        key(window.windowId) {
            handles.titleArea?.let { CanvasHandle(window, it, resize = false, handles.titleVisible, state, viewport, visualGeometry, ui.memory::onInput, onFocus, onMenu) }
            CanvasHandle(window, handles.resizeArea, resize = true, handles.resizeVisible, state, viewport, visualGeometry, ui.memory::onInput, onFocus, onMenu)
        }
    }
}

private class HandlePosition {
    var layout: LayoutCoordinates? = null
    fun root(local: Offset): Offset = layout?.takeIf { it.isAttached }?.localToRoot(local) ?: Offset.Unspecified
}

/** The moving hit box reports samples in root pixels. Only the tile changes, never the app's committed Surface. */
@Composable
private fun CanvasHandle(
    window: CompositorWindow, box: Rect, resize: Boolean, visible: Boolean,
    state: CanvasSessionState, viewport: CanvasViewport, visualGeometry: WindowVisualGeometryRegistry,
    onInteraction: () -> Unit, onFocus: (CompositorWindow) -> Unit, onMenu: (CompositorWindow, Offset) -> Unit,
) {
    val density = LocalDensity.current
    val identity = WorkspaceSnapshotPolicy.key(window)
    val geometry = remember { HandlePosition() }
    var pressed by remember { mutableStateOf(false) }
    // Hide a covered control, but retain the gesture node if this finger already owns it.
    // Rebuilding it on overlap would stop a drag exactly at the edge of an always-on-top app.
    if (!visible && !pressed) return
    val latestVisible by rememberUpdatedState(visible)
    val latestInteraction by rememberUpdatedState(onInteraction)
    val latestFocus by rememberUpdatedState(onFocus)
    val latestMenu by rememberUpdatedState(onMenu)
    val latestWindow by rememberUpdatedState(window)
    val resizeLabel = stringResource(R.string.canvas_resize_window)
    val axisActions = if (resize) listOf(
        stringResource(R.string.canvas_widen_window) to Offset(1f, 0f),
        stringResource(R.string.canvas_narrow_window) to Offset(-1f, 0f),
        stringResource(R.string.canvas_taller_window) to Offset(0f, 1f),
        stringResource(R.string.canvas_shorter_window) to Offset(0f, -1f),
    ) else emptyList()
    val appearance = LocalDesktopChromeAppearance.current
    val pressure = animateFloatAsState(if (pressed) 1f else 0f, DesktopMotionStyle.PRESS.spec(appearance), label = "canvasHandlePress")
    val cursor = if (resize) {
        val context = LocalContext.current
        remember(context) { PointerIcon(AndroidCursor.getSystemIcon(context, AndroidCursor.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW)) }
    } else PointerIcon.Hand
    val ink = if (window.focused) OpalPalette.TextPrimary else OpalPalette.TextSecondary
    val halo = OpalPalette.BgElevated
    val gripInk = WindowCornerGrip.color(window.focused)
    fun showMenu() {
        val tile = state.tiles[identity] ?: return
        val r = CanvasGeometry.screenRect(tile, state.camera, viewport)
        latestMenu(latestWindow, Offset(r.center.x, r.top))
    }
    Canvas(
        Modifier.offset {
            val camera = state.camera
            val scale = viewport.basePx * camera.zoom
            IntOffset((box.left - camera.centerX * scale).roundToInt(), (box.top - camera.centerY * scale).roundToInt())
        }.size(with(density) { box.width.toDp() }, with(density) { box.height.toDp() })
            .onGloballyPositioned { geometry.layout = it }
            .pointerHoverIcon(cursor)
            .semantics {
                if (!visible) return@semantics
                if (resize) {
                    contentDescription = window.title + ", " + resizeLabel
                    val tile = state.tiles[identity]
                    if (tile != null) {
                        val range = CanvasGeometry.MIN_TILE_EDGE..CanvasGeometry.MAX_TILE_EDGE
                        progressBarRangeInfo = ProgressBarRangeInfo(tile.edge.coerceIn(range), range)
                        customActions = axisActions.map { (label, axis) ->
                            CustomAccessibilityAction(label) {
                                latestInteraction()
                                state.resizeTile(identity, axis.x * tile.width * .1f, axis.y * tile.height * .1f)
                                state.committedTiles[identity] != tile
                            }
                        }
                        setProgress { target ->
                            if (!target.isFinite()) return@setProgress false
                            latestInteraction()
                            val fraction = target.coerceIn(range) / tile.edge - 1f
                            state.resizeTile(identity, tile.width * fraction, tile.height * fraction)
                            true
                        }
                    }
                } else {
                    contentDescription = window.title
                    role = Role.Button
                    onClick { showMenu(); true }
                }
            }
            .pointerInput(window.windowId, identity, window.taskId, window.displayId, window.displayUniqueId, state, viewport, resize) {
                trackCanvasContacts(position = geometry::root) { start ->
                    if (!latestVisible) return@trackCanvasContacts null
                    val base = state.committedTiles[identity] ?: return@trackCanvasContacts null
                    val original = latestWindow
                    pressed = true
                    var started = false
                    val scale = viewport.basePx * state.camera.zoom
                    CanvasContact(drag = { point, delta ->
                        if (!started) {
                            latestInteraction()
                            state.grabCamera()
                            latestFocus(latestWindow)
                            started = true
                        }
                        if (scale > 0f && scale.isFinite()) {
                            if (resize) state.previewCorner(base, (point.x - start.x) / scale, (point.y - start.y) / scale)
                            else state.moveTile(identity, delta.x / scale, delta.y / scale)
                        }
                    }, tap = {
                        if (latestVisible) {
                            if (resize) latestFocus(latestWindow) else showMenu()
                        }
                    }, finish = {
                        if (resize) state.finishCorner(base, commit = false)
                        pressed = false
                    }, commit = { if (resize) state.finishCorner(base, commit = true) },
                        onConfirmedTap = { point, type, down, up ->
                            if (resize && latestVisible) {
                                val scene = BridgeClient.sceneFlow.value
                                val target = scene.visibleWindows.firstOrNull { original.sameCanvasContact(it) }
                                if (target != null) visualGeometry.canvasContentPoint(target, point, scene.visibleWindows)?.let {
                                    sendWindowGripTap(target, it.x, it.y, type, down, up)
                                }
                            }
                        })
                }
            },
    ) {
        if (!visible) return@Canvas
        val p = pressure.value
        if (resize) {
            WindowCornerGrip.draw(this, gripInk)
        } else {
            val radius = (1.6f + p * .4f).dp.toPx()
            val gap = (6f + p * .8f).dp.toPx()
            for (i in -1..1) {
                val at = center + Offset(i * gap, 4.dp.toPx())
                drawCircle(halo.copy(alpha = .72f), radius + .65.dp.toPx(), at)
                drawCircle(ink.copy(alpha = if (window.focused) .87f else .72f), radius, at)
            }
        }
    }
}

private fun CompositorWindow.sameCanvasContact(current: CompositorWindow): Boolean =
    isLive && current.isLive && taskVerified && current.taskVerified && windowId == current.windowId &&
        displayId == current.displayId && taskId == current.taskId && displayUniqueId == current.displayUniqueId &&
        surfaceGeneration == current.surfaceGeneration && contentWidth == current.contentWidth &&
        contentHeight == current.contentHeight && WorkspaceSnapshotPolicy.key(this) == WorkspaceSnapshotPolicy.key(current)

@Composable
internal fun CanvasMinimap(
    state: CanvasSessionState,
    tiles: List<CanvasTile>,
    focusKey: String?,
    viewport: CanvasViewport,
    width: Dp,
    height: Dp,
    onTapWorld: (Offset) -> Unit,
    onOpenSettings: () -> Unit,
    onBoundsChanged: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileBounds = remember(tiles) { CanvasMinimapProjection.tileBounds(tiles) }
    val latestBounds by rememberUpdatedState(tileBounds)
    val latestTap by rememberUpdatedState(onTapWorld)
    val reportBounds by rememberUpdatedState(onBoundsChanged)
    var grab by remember(state, viewport) { mutableStateOf<CanvasMapGrab?>(null) }
    val zoom by remember(state) { derivedStateOf { (state.camera.zoom * 100f).roundToInt() } }
    val percent = stringResource(R.string.canvas_zoom_percent, zoom)
    val menuLabel = stringResource(R.string.canvas_settings_title)
    val modeLabel = stringResource(if (state.attention == CanvasAttention.OVERVIEW) R.string.canvas_overview_hint else R.string.canvas_map_label)
    val accent = OpalPalette.AccentCyan
    val card = OpalPalette.ChipActiveFill
    val viewInk = OpalPalette.TextPrimary
    Box(modifier) {
        Column(
            Modifier.width(if (state.minimapVisible) width else minOf(width, 82.dp))
                .onGloballyPositioned { reportBounds(it.boundsInRoot()) }
                .desktopMenuGlass(OpalShapes.card, elevation = 4.dp, overWindow = true)
                .padding(horizontal = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.minimapVisible) {
                Canvas(
                    Modifier.fillMaxWidth().height(height).clipToBounds().pointerInput(state, viewport, width, height) {
                        trackCanvasContacts { down ->
                            state.grabCamera()
                            val mapped = CanvasMinimapProjection.fit(
                                CanvasMinimapProjection.visibleWorld(state.camera, viewport), latestBounds,
                                Size(size.width.toFloat(), size.height.toFloat()), 5.dp.toPx(),
                            ) ?: return@trackCanvasContacts null
                            val gesture = CanvasMapGrab(mapped, down, state.camera)
                            grab = gesture
                            CanvasContact(drag = { point, _ -> state.direct(gesture.cameraAt(point)) },
                                tap = { point -> latestTap(mapped.toWorld(point)) }, finish = { grab = null })
                        }
                    },
                ) {
                    val view = CanvasMinimapProjection.visibleWorld(state.camera, viewport)
                    val map = grab?.projection ?: CanvasMinimapProjection.fit(view, tileBounds, size, 5.dp.toPx()) ?: return@Canvas
                    for (tile in tiles) {
                        if (!tile.valid) continue
                        val r = tile.worldRect()
                        val a = map.toMap(r.topLeft)
                        val b = map.toMap(r.bottomRight)
                        val rectSize = Size((b.x - a.x).coerceAtLeast(1.dp.toPx()), (b.y - a.y).coerceAtLeast(1.dp.toPx()))
                        drawRoundRect(if (tile.key == focusKey) accent else card, a, rectSize, CornerRadius(1.5.dp.toPx()))
                    }
                    val a = map.toMap(view.topLeft)
                    val b = map.toMap(view.bottomRight)
                    drawRoundRect(if (grab != null) accent else viewInk.copy(alpha = .88f), a,
                        Size((b.x - a.x).coerceAtLeast(1f), (b.y - a.y).coerceAtLeast(1f)),
                        CornerRadius(2.dp.toPx()), style = Stroke(if (grab == null) 1.2.dp.toPx() else 1.7.dp.toPx()))
                }
            }
            Row(Modifier.fillMaxWidth().height(36.dp).clip(OpalShapes.control).desktopMotionClick(onClick = onOpenSettings)
                .semantics { contentDescription = listOf(menuLabel, modeLabel, percent).joinToString(", ") },
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                OpalGlyphIcon(ChromeGlyph.CANVAS, OpalPalette.TextSecondary, 13.dp)
                OpalText(percent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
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
    anchorInRoot: Rect?,
    topInsetDp: Float,
    bottomInsetDp: Float,
    modifier: Modifier = Modifier,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.fillMaxSize().zIndex(31f).onGloballyPositioned { origin = it.positionInRoot() }) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
        Layout(modifier = Modifier.fillMaxSize(), content = {
            Column(
                Modifier.fillMaxWidth().desktopPanelEntrance(TransformOrigin(1f, 0f), travelDp = 3f)
                    .desktopMenuGlass(OpalShapes.card, elevation = 8.dp, overWindow = true)
                    .verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                OpalText(stringResource(R.string.canvas_settings_title), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                CanvasSettingsRow(ChromeGlyph.EXPOSE, stringResource(R.string.canvas_bird_view), onFitAll)
                if (currentWindow != null) CanvasSettingsRow(ChromeGlyph.CANVAS, stringResource(R.string.canvas_focus_current), onFocusCurrent)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    CanvasZoomButton("−", stringResource(R.string.canvas_zoom_out), onZoomOut, Modifier.weight(1f))
                    CanvasZoomButton("+", stringResource(R.string.canvas_zoom_in), onZoomIn, Modifier.weight(1f))
                }
                OpalSwitchRow(stringResource(R.string.canvas_show_minimap), "", state.minimapVisible, { state.minimapVisible = it })
                OpalText(stringResource(R.string.canvas_settings_shortcut), Modifier.padding(4.dp),
                    fontSize = 11.sp, color = OpalPalette.TextSecondary)
            }
        }) { children, constraints ->
            val gap = 6.dp.roundToPx()
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val panelWidth = (w - gap * 2).coerceAtLeast(1).coerceAtMost(250.dp.roundToPx())
            val localAnchor = anchorInRoot?.translate(-origin)
            val slot = canvasMenuSlot(localAnchor, w, h, panelWidth,
                topInsetDp.dp.roundToPx(), bottomInsetDp.dp.roundToPx(), gap, 226.dp.roundToPx())
            val panel = children.single().measure(Constraints(minWidth = panelWidth, maxWidth = panelWidth, maxHeight = slot.availableHeight))
            layout(w, h) { panel.place(slot.left, slot.top(panel.height)) }
        }
    }
}

@Composable
private fun CanvasSettingsRow(glyph: ChromeGlyph, label: String, onTap: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(OpalShapes.control)
        .desktopMotionClick(onClick = onTap).padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        OpalGlyphIcon(glyph, OpalPalette.TextSecondary, 16.dp)
        OpalText(label, fontSize = 13.sp)
    }
}

@Composable
private fun CanvasZoomButton(symbol: String, label: String, onTap: () -> Unit, modifier: Modifier) {
    Box(modifier.heightIn(min = 42.dp).clip(OpalShapes.control).background(OpalPalette.ChipFill)
        .desktopMotionClick(onClick = onTap).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        OpalText(symbol, fontSize = 18.sp, fontWeight = FontWeight.Medium)
    }
}
