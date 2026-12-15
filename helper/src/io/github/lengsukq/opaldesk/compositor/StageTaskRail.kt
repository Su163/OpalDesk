package io.github.lengsukq.opaldesk.compositor

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.zIndex
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import io.github.lengsukq.opaldesk.ui.desktopVerticalScroll
import io.github.lengsukq.opaldesk.ui.desktopHorizontalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import androidx.compose.runtime.rememberCoroutineScope
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.prefs.WorkspaceSnapshot
import kotlinx.coroutines.launch
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.ui.*

/** Task rail owns visual gestures, measured anchors and preview rendering only. */
@Composable
internal fun StageTaskRail(ui: WorkspaceUiState, scene: CompositorScene, connected: Boolean,
    showPanel: Boolean, rail: StageRailPlan, canvasW: Int, canvasH: Int, modifier: Modifier = Modifier) {
    val towardRight = rail.right
    val autoHideRail = rail.overlay
    val ctx = LocalContext.current
    val templateScope = rememberCoroutineScope()
    val language by AppPrefs.languagePrefFlow.collectAsState()
    val zh = io.github.lengsukq.opaldesk.settings.isDexSettingsZh(language)
    fun label(zhText: String, en: String) = if (zh) zhText else en
    var menuAnchor by remember { mutableStateOf(Offset.Zero) }
    var draggingId by remember { mutableStateOf<Int?>(null) }
    var dragPosition by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val appearance = LocalDesktopChromeAppearance.current
    val currentState by rememberUpdatedState(ui.stage.groups)
    val currentBusy by rememberUpdatedState(ui.stage.busy)
    val state = ui.stage.groups
    val busy = ui.stage.busy
    // The rail belongs to the desktop, not to the popover stack.
    val inactive = state?.groups.orEmpty().filter { it.id != state?.activeId && it.hasMembers }
    val railVisible = connected && ui.stageRequested && showPanel && state != null
    val railTopInsetDp = rail.safe.top / density.density
    val railBottomInsetDp = (canvasH - rail.safe.bottom) / density.density
    val railSideInsetDp = rail.safe.left / density.density
    val railRightInsetDp = (canvasW - rail.safe.right) / density.density
    DisposableEffect(railVisible, rail.edge) {
        onDispose {
            ui.stage.dropTargets.clear()
            ui.stage.hoverId = null
            ui.stage.railBounds = null
            ui.stage.menuGroupId = null
            draggingId = null
        }
    }
    if (!railVisible) { LaunchedEffect(Unit) { ui.stage.menuGroupId = null; draggingId = null }; return }
    val tileWidth = (rail.widthDp - 12f).coerceAtLeast(48f).dp
    val tileHeight = (rail.heightDp - 12f).coerceAtLeast(48f).dp
    val originRef = remember { mutableStateOf(Offset.Zero) }
    val reveal = ui.stage.railRevealed || ui.showAppDrawer || ui.stage.catalogDragging || draggingId != null || ui.stage.hoverId != null || ui.stage.menuGroupId != null
    val activeOverlaps = scene.visibleWindows.any { rail.overlaps(it.frame, density.density) }
    // A window may intentionally occupy the rail area. Keep a small edge handle
    // available rather than intercepting input over the application.
    val collapsed = (autoHideRail || activeOverlaps) && !reveal
    // Sample the already-mounted textures rather than allocating a second VD/Surface.
    // Bound readbacks across all groups; stop sampling when the rail is hidden.
    val livePreviews = remember { mutableStateMapOf<Int, android.graphics.Bitmap>() }
    val previewGroups = inactive.associate { group ->
        group.id to scene.windows.filter { it.windowId in group.windows }.sortedByDescending { it.zOrder }
    }
    val previewIds = previewGroups.flatMap { (groupId, members) ->
        members.take(3).filter { it.stageParked && it.isLive }.map { groupId to it.windowId }
    }
    val currentMemoryPressure by rememberUpdatedState(scene.memoryPressure)
    val paused = busy || ui.stage.ghosts.isNotEmpty() || draggingId != null || ui.stage.catalogDragging
    LaunchedEffect(previewIds, collapsed, paused) {
        livePreviews.keys.retainAll(previewIds.map { it.second }.toSet())
        if (collapsed || paused || previewIds.isEmpty()) return@LaunchedEffect
        var cursor = 0
        var lastSlowLog = -30_000L
        while (true) {
            // Passive readback is asynchronous; keep the existing sampling and
            // memory-pressure budgets without blocking the UI thread.
            if (currentMemoryPressure >= 2) {
                kotlinx.coroutines.delay(600L)
                continue
            }
            val started = android.os.SystemClock.uptimeMillis()
            run {
                // Clipped groups have no visible drop rectangle. Do not read their GPU textures.
                for (step in previewIds.indices) {
                    val (group, id) = previewIds[cursor % previewIds.size]
                    cursor = (cursor + 1) % previewIds.size
                    val bounds = ui.stage.dropTargets[group] ?: continue
                    if (bounds.isEmpty || !LiveWindowPreviewRegistry.hasRenderedSurface(id)) continue
                    LiveWindowPreviewRegistry.capturePassivePreview(id, 192)?.let { livePreviews[id] = it }
                    break
                }
            }
            val elapsed = android.os.SystemClock.uptimeMillis() - started
            if (elapsed >= 32L && started - lastSlowLog >= 30_000L) {
                lastSlowLog = started
                io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.w("StagePreview", "slow_readback elapsedMs=$elapsed")
            }
            kotlinx.coroutines.delay(StagePreviewSamplingPolicy.nextDelayMs(previewIds.size, elapsed))
        }
    }
    val slide by animateFloatAsState(if (collapsed) 0f else 1f, DesktopMotionStyle.RAIL_REVEAL.spec(appearance), label = "stageRailReveal")
    val railAnimatingOut by remember { derivedStateOf { slide > .01f } }
    LaunchedEffect(collapsed) {
        if (collapsed) { ui.stage.dropTargets.clear(); ui.stage.railBounds = null; ui.stage.menuGroupId = null }
    }
    LaunchedEffect(inactive.map { it.id }) {
        ui.stage.dropTargets.keys.retainAll(inactive.map { it.id }.toSet() + StageTaskGroups.NEW_GROUP_TARGET)
    }
    Box(modifier.fillMaxSize().onGloballyPositioned { originRef.value = it.positionInRoot() }) {
        val railAlignment = when {
            rail.bottom -> Alignment.BottomCenter
            rail.horizontal -> Alignment.TopCenter
            rail.right -> Alignment.CenterEnd
            else -> Alignment.CenterStart
        }
        val railContainer = Modifier.align(railAlignment).padding(
            top = (railTopInsetDp + 6f).dp, bottom = (railBottomInsetDp + 6f).dp,
            start = (railSideInsetDp + 6f).dp, end = (railRightInsetDp + 6f).dp)
        if (collapsed) {
            StageRailHandle(rail, label("展开预览栏", "Show previews"), false,
                railContainer.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) if (awaitPointerEvent().type == PointerEventType.Enter) ui.stage.railRevealed = true
                    }
                }) { ui.stage.railRevealed = true }
        }
        val railContent: @Composable () -> Unit = {
            inactive.forEach { group ->
                key(group.id) {
                    val members = previewGroups.getValue(group.id)
                    val hovered = ui.stage.hoverId == group.id || (draggingId != null && draggingId != group.id && ui.stage.dropTargets[group.id]?.contains(dragPosition) == true)
                    var origin by remember { mutableStateOf(Offset.Zero) }
                    val name = members.singleOrNull()?.takeIf { group.deferred.isEmpty() }?.let { app ->
                        ui.allApps.firstOrNull { it.appKey == app.appKey }?.label ?: app.title.ifBlank { group.name }
                    } ?: group.name
                    fun activate() {
                        if (collapsed || currentBusy) return
                        ui.stage.menuGroupId = null
                        ui.stage.railRevealed = false
                        ui.stage.switchRequest = StageGroupSwitchRequest(group.id)
                    }
                    fun showMenu(anchor: Offset) {
                        if (collapsed || currentBusy) return
                        ui.stage.menuGroupId = if (ui.stage.menuGroupId == group.id) null else group.id
                        menuAnchor = anchor
                    }
                    val tile = Modifier.size(tileWidth, tileHeight)
                        .onGloballyPositioned {
                            origin = it.positionInRoot()
                            if (!collapsed) ui.stage.dropTargets[group.id] = it.boundsInRoot()
                        }
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                            contentDescription = name
                            onClick { activate(); true }
                            onLongClick { showMenu(origin); true }
                        }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .onTapOrContextAction(group.id, onPrimaryTap = ::activate, onContextAction = ::showMenu)
                        .pointerInput(group.id, collapsed, rail.edge, canvasW, canvasH) {
                            if (collapsed) return@pointerInput
                            detectDragGestures(
                                onDragStart = { local ->
                                    if (!currentBusy) { draggingId = group.id; dragPosition = origin + local; ui.stage.menuGroupId = null }
                                },
                                onDrag = { change, delta ->
                                    if (draggingId == group.id) { change.consume(); dragPosition += delta }
                                },
                                onDragCancel = { draggingId = null },
                                onDragEnd = {
                                    if (draggingId == group.id) {
                                        val latest = currentState
                                        val bounds = ui.stage.railBounds
                                        val position = dragPosition
                                        if (latest != null && bounds != null && !currentBusy) {
                                            val margin = 24.dp.toPx()
                                            val inward = when {
                                                rail.bottom -> position.y < bounds.top - margin
                                                rail.horizontal -> position.y > bounds.bottom + margin
                                                towardRight -> position.x < bounds.left - margin
                                                else -> position.x > bounds.right + margin
                                            }
                                            val insideCanvas = position.x in 0f..canvasW.toFloat() && position.y in 0f..canvasH.toFloat()
                                            if (inward && insideCanvas) {
                                                ui.stage.mergeRequest = group.id
                                            } else if (bounds.contains(position)) {
                                                val target = ui.stage.dropTargets.entries.firstOrNull { it.key != group.id && it.key != StageTaskGroups.NEW_GROUP_TARGET && it.value.contains(position) }?.key
                                                if (target != null) ui.stage.groups = latest.reorderTo(group.id, target)
                                            }
                                        }
                                    }
                                    draggingId = null
                                }
                            )
                        }
                    StagePreviewTile(group, name, members, livePreviews,
                        highlighted = hovered || ui.stage.menuGroupId == group.id || ui.stage.switchRequest?.groupId == group.id,
                        dragging = draggingId == group.id, modifier = tile)
                }
            }
        }
        if (!collapsed || railAnimatingOut) {
            val track = railContainer.graphicsLayer {
                alpha = slide
                val distance = (1f - slide) * (rail.depthDp + 12f).dp.toPx()
                if (rail.horizontal) translationY = if (rail.bottom) distance else -distance
                else translationX = if (towardRight) distance else -distance
            }.stageRailGlass(scene.memoryPressure >= 2)
                .onGloballyPositioned { if (!collapsed) ui.stage.railBounds = it.boundsInRoot() }
            val showCollapse = (autoHideRail || activeOverlaps) && reveal && !ui.showAppDrawer && !ui.stage.catalogDragging
            val actions: @Composable () -> Unit = {
                if (inactive.isNotEmpty()) {
                    val divider = if (rail.horizontal) Modifier.size(1.dp, 32.dp) else Modifier.size(32.dp, 1.dp)
                    Box(divider.background(OpalPalette.DividerColor))
                }
                StageNewGroup(label("新建任务组", "New task group"),
                    title = if (inactive.isEmpty()) label("新建组", "New group") else null,
                    emphasized = ui.stage.hoverId == StageTaskGroups.NEW_GROUP_TARGET,
                    enabled = !collapsed && !busy && state.groups.size < 16,
                    modifier = (if (inactive.isEmpty()) Modifier.size(tileWidth, tileHeight) else Modifier.size(48.dp))
                        .onGloballyPositioned {
                            if (!collapsed && state.groups.size < 16) ui.stage.dropTargets[StageTaskGroups.NEW_GROUP_TARGET] = it.boundsInRoot()
                            else ui.stage.dropTargets.remove(StageTaskGroups.NEW_GROUP_TARGET)
                        }) { ui.openStageAppPicker(newGroup = true) }
                if (showCollapse) {
                    StageRailHandle(rail, label("收起预览栏", "Hide previews"), true, Modifier) {
                        ui.stage.railRevealed = false
                    }
                }
            }
            // Reserve the add button outside the scrolling viewport. A short list hugs its
            // contents; overflow keeps normal trackpad, wheel and touchscreen navigation.
            val scroll = rememberScrollState()
            if (rail.horizontal) {
                Row(track.height(rail.heightDp.dp).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (inactive.isNotEmpty()) {
                        Row(Modifier.weight(1f, fill = false).desktopHorizontalScroll(scroll),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) { railContent() }
                    }
                    actions()
                }
            } else {
                Column(track.width(rail.widthDp.dp).padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (inactive.isNotEmpty()) {
                        Column(Modifier.weight(1f, fill = false).desktopVerticalScroll(scroll),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) { railContent() }
                    }
                    actions()
                }
            }
        }
        // A true anchored context menu, outside the rail's narrow layout and scroll bounds.
        val editingGroup = state.groups.firstOrNull { it.id == ui.stage.menuGroupId }
        if (editingGroup != null && !collapsed) {
            val members = scene.windows.filter { it.windowId in editingGroup.windows }
            Box(Modifier.fillMaxSize().zIndex(3f).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null
            ) { ui.stage.menuGroupId = null })
            val menuWidth = minOf(310.dp, with(density) { (canvasW - 20.dp.toPx()).coerceAtLeast(1f).toDp() })
            val menuHeight = minOf(340.dp, with(density) {
                (canvasH - (railTopInsetDp + railBottomInsetDp + 20f).dp.toPx()).coerceAtLeast(1f).toDp()
            })
            var measuredHeight by remember(editingGroup.id, canvasW, canvasH) { mutableIntStateOf(0) }
            val anchor = menuAnchor - originRef.value
            val (x, y) = CompositorGeometry.computeAnchoredMenuPosition(
                anchor.x.roundToInt(), anchor.y.roundToInt(),
                with(density) { menuWidth.roundToPx() }, measuredHeight.takeIf { it > 0 } ?: with(density) { menuHeight.roundToPx() },
                canvasW, canvasH - with(density) { railBottomInsetDp.dp.roundToPx() }, density.density, railTopInsetDp,
            )
            StageGroupEditor(
                group = editingGroup, appCount = members.size + editingGroup.deferred.size,
                busy = busy, canMerge = !StageCatalogDropPolicy.conflicts(editingGroup, state.active, scene.windows.associate { it.windowId to it.appKey }),
                canSave = editingGroup.hasMembers, width = menuWidth, maxHeight = menuHeight,
                onRename = { name -> ui.stage.groups = state.rename(editingGroup.id, name); ui.stage.menuGroupId = null },
                onMerge = { ui.stage.mergeRequest = editingGroup.id; ui.stage.menuGroupId = null },
                onSave = {
                    // Capture the logical group, including deferred apps, never the rail's parked thumbnail frame.
                    val slot = ProfileConfigStore.stateFlow.value.activeSlotId
                    val stage = captureStageSlot(ui, scene, ctx)
                    val group = stage?.groups?.firstOrNull { it.id == editingGroup.id }
                    val snapshot = if (stage != null && group != null) WorkspaceSnapshot(WorkspaceLaunchMode.STAGE,
                        stage = stage.copy(groups = listOf(group), activeGroupId = group.id)) else null
                    templateScope.launch { saveWorkspaceTemplate(ctx, slot, snapshot, editingGroup.name) }
                    ui.stage.menuGroupId = null
                },
                onDismiss = { ui.stage.menuGroupId = null },
                modifier = Modifier.offset { IntOffset(x, y) }.zIndex(4f).onGloballyPositioned { measuredHeight = it.size.height },
            )
        }
        val dragged = draggingId?.let { id -> state.groups.firstOrNull { it.id == id } }
        if (dragged != null) {
            val win = scene.windows.filter { it.windowId in dragged.windows }.maxByOrNull { it.zOrder }
            val bmp = win?.let { livePreviews[it.windowId] ?: LiveWindowPreviewRegistry.getCachedPreview(it.windowId) }
            val width = 96.dp
            val height = 64.dp
            Box(Modifier.offset {
                val local = dragPosition - originRef.value
                IntOffset((local.x - width.toPx()/2f).roundToInt(), (local.y - height.toPx()/2f).roundToInt())
            }.size(width, height).zIndex(2f)
                .clip(OpalShapes.compact).background(OpalPalette.GlassPopover)
                .border(1.dp, OpalPalette.AccentBlue, OpalShapes.compact), contentAlignment = Alignment.Center) {
                if (bmp != null && !bmp.isRecycled) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize().clip(OpalShapes.compact), contentScale = ContentScale.Fit)
                else OpalText(dragged.name, fontSize = 10.sp, modifier = Modifier.padding(5.dp))
            }
        }
    }
}
