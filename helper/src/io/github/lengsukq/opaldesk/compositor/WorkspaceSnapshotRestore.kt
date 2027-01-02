package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.*
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

/** Sequential reservations. The lease, never a package lookup or a "normal" launch, is the authority. */
internal suspend fun WorkspaceMemorySession.replayMissing(
    lease: WorkspaceReplay.Lease,
    entries: List<SavedLayoutWindow>,
    frame: (SavedLayoutWindow) -> WindowRect?,
    current: () -> Boolean,
    canvasSnapshot: WorkspaceSnapshot? = null,
    confirmed: (SavedLayoutWindow, Int, WindowRect) -> Unit,
): Boolean {
    var complete = true
    for (entry in entries) {
        if (!current()) return false
        if (!WorkspaceSnapshotPolicy.launchable(entry)) continue
        val occupied = lease.initial.windows.filter { WorkspaceReplay.sameSlot(it, entry) }
        if (occupied.isNotEmpty()) {
            if (occupied.size != 1 || !StageSlotPolicy.matchesInstance(occupied.first(), entry)) complete = false
            continue
        }
        val useDesktopBase = mode == WorkspaceLaunchMode.CANVAS && usesDesktopReplayBase(canvasSnapshot, entry)
        val rect = if (useDesktopBase) DAEMON_DESKTOP_BASE else frame(entry)?.takeUnless { it.isEmpty } ?: return false
        val presentation = if (useDesktopBase) BridgeProtocol.Presentation.FLOATING else when (mode) {
            WorkspaceLaunchMode.STAGE -> BridgeProtocol.Presentation.STAGE_AREA
            WorkspaceLaunchMode.MULTITASK -> BridgeProtocol.Presentation.MULTITASK_AREA
            WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.CANVAS -> entry.presentation
        }
        val result = WorkspaceReplay.create(lease, entry.copy(presentation = presentation), rect, current)
        val id = result.windowId
        if (id <= 0) {
            complete = false
            if (result.reason in setOf("changed", "unavailable", "budget", "inactive")) break
            continue
        }
        var accepted = false
        try {
            accepted = WorkspaceReplay.awaitConfirmed(lease, id, current)
            if (accepted && current()) confirmed(entry, id, rect) else complete = false
        } finally {
            if (!accepted) withContext(NonCancellable) { WorkspaceReplay.discard(lease, id) }
        }
    }
    return complete && current()
}

private fun WorkspaceMemorySession.multiPlan(snapshot: WorkspaceSnapshot, owner: WorkspaceBinding,
    density: Float, ids: List<Int>, page: Int, focus: Int? = null) =
    MultitaskLayoutPolicy.plan(owner.width, owner.height, density, ui.windowTopInsetDp, ids, page,
        MultitaskPreset.entries.firstOrNull { it.name == snapshot.preset } ?: MultitaskPreset.AUTO, focus,
        custom = MultitaskGrid.fromKey(snapshot.preset), splitPermille = snapshot.splitPermille,
        toolbarHidden = ProfileConfigStore.stateFlow.value.takeIf { it.activeSlotId == owner.slot }
            ?.workingConfig?.multitaskLayouts?.toolbarHidden == true,
        toolbarAutoHide = ProfileConfigStore.stateFlow.value.takeIf { it.activeSlotId == owner.slot }
            ?.workingConfig?.multitaskLayouts?.toolbarAutoHide == true,
        vdCapacity = BridgeClient.sceneFlow.value.let { minOf(it.maxVdCount, it.softVdBudget) })

/**
 * Replay v4 requires a nonempty creation rectangle. A 1×1 request is below the daemon's minimum
 * explicit window size, so its regular allocation chooses this instance's remembered DeX geometry
 * (including snaps), or the current desktop preset. FLOATING replay leaves that choice intact.
 * No actual 1×1 virtual display is created. A canvas lease is acquired only after task confirmation.
 */
internal val DAEMON_DESKTOP_BASE = WindowRect(0, 0, 1, 1)

internal fun usesDesktopReplayBase(snapshot: WorkspaceSnapshot?, entry: SavedLayoutWindow): Boolean =
    snapshot?.canvas?.tiles?.any { it.key == entry.geometryMemoryKey && it.freeSize } == true

private fun canvasReplayFrame(snapshot: WorkspaceSnapshot, entry: SavedLayoutWindow, scene: CompositorScene): WindowRect {
    val viewport = CanvasViewport.of(scene.canvasWidth, scene.canvasHeight)
    val saved = snapshot.canvas?.tiles?.firstOrNull { it.key == entry.geometryMemoryKey }
    if (saved != null) {
        // The daemon owns a launched window's size and expects an on-screen creation frame.
        // Canvas keeps the tile's world center separately, so center the launch rect here
        // instead of asking the window manager to create a task off-screen.
        val width = (saved.width * viewport.basePx).roundToInt()
            .coerceIn(1, scene.canvasWidth.coerceAtLeast(1))
        val height = (saved.height * viewport.basePx).roundToInt()
            .coerceIn(1, scene.canvasHeight.coerceAtLeast(1))
        val left = ((scene.canvasWidth - width) / 2).coerceAtLeast(0)
        val top = ((scene.canvasHeight - height) / 2).coerceAtLeast(0)
        return WindowRect(left, top, left + width, top + height)
    }
    return WorkspaceSnapshotPolicy.desktopFrame(entry, scene)
}

private fun WorkspaceMemorySession.restoreMulti(snapshot: WorkspaceSnapshot, owner: WorkspaceBinding,
    density: Float, scene: CompositorScene, warm: Boolean) {
    val state = ui.multitask
    val ids = WorkspaceSnapshotPolicy.restoreOrder(snapshot, scene)
    fun id(key: String?) = scene.windows.singleOrNull { WorkspaceSnapshotPolicy.key(it) == key && it.windowId in ids }?.windowId
    val focus = if (warm) scene.focusedWindow?.windowId else id(snapshot.focusKey)
    val page = WorkspaceSnapshotPolicy.anchoredPage(snapshot, id(snapshot.pageAnchor)) {
        multiPlan(snapshot, owner, density, ids, it, focus)
    }
    val plan = multiPlan(snapshot, owner, density, ids, page, focus) ?: return
    state.order = ids
    state.applyPreset(plan.custom?.key() ?: snapshot.preset?.takeIf(MultitaskLayoutBook::isBuiltin) ?: MultitaskPreset.AUTO.name)
    state.paneTabs = snapshot.paneTabs
        ?.let { PaneTabCodec.decode("{\"paneTabs\":$it}") }
        ?.copy(pendingSwitch = null) ?: PaneTabState()
    if (state.requestedPreset.isStacked || state.requestedPreset.isTwin) state.restoredSplitPermille = snapshot.splitPermille
    state.page = plan.page
    state.lastMainFocus = plan.primary
    // Preserve both primaries even when the last-created task in the daemon is a rail app.
    state.restoredMain = if (warm) null else plan.primary
}

/** Bind surviving tasks to fresh IDs without applying a transition or resurrecting missing apps. */
private fun WorkspaceMemorySession.bindStage(snapshot: SavedStageWorkspace?, scene: CompositorScene, warm: Boolean) {
    val stage = ui.stage
    val area = stage.workArea ?: return
    val surviving = scene.windows.map { it.windowId }.toSet()
    val prior = stage.groups
    if (warm && prior != null && prior.coversScene(surviving, scene.visibleWindows.mapTo(mutableSetOf()) { it.windowId })) return
    val plan = StageSlotPolicy.prepare(snapshot ?: SavedStageWorkspace(), scene, area, prior,
        preserveDormant = true) { "Group $it" }
    val groups = plan.groups
    val visible = scene.visibleWindows.map { it.windowId }.toSet()
    val activeId = if (warm) groups.groups.firstOrNull { scene.focusedWindow?.windowId in it.windows }?.id
        ?: groups.activeId else groups.activeId
    val rebound = if (!warm) groups else groups.copy(activeId = activeId, groups = groups.groups.map { group ->
        // What is actually on screen wins over the snapshot, including manually added extras.
        group.copy(windows = if (group.id == activeId) group.windows + visible else group.windows - visible,
            deferred = emptyList())
    }.filter { it.hasMembers || it.id == activeId })
    stage.clearTransientRequests()
    stage.groups = rebound
    stage.savedLayouts.clear()
    stage.layoutStamps.clear()
    stage.layoutFailures.clear()
    stage.managedWindows.clear()
    stage.managedWindows.addAll(scene.windows.filter { it.stageFrame || it.stageParked }.map { it.windowId })
    rebound.groups.forEach { group ->
        val frames = scene.windows.filter { it.windowId in group.windows }.associate { it.windowId to it.frame }
        stage.savedLayouts[group.id] = StageSavedLayout(area, frames,
            scene.focusedWindow?.windowId?.takeIf { it in group.windows } ?: plan.layouts[group.id]?.focusId, true)
    }
    stage.layoutStamps[activeId] = StageLayoutStamp(area, visible intersect rebound.active.windows)
}

/** Explicit templates may reposition only exact, still-live instances. No automatic traffic on warm attach. */
private suspend fun applyDesktopTemplate(snapshot: WorkspaceSnapshot, initial: CompositorScene,
    owner: WorkspaceBinding, current: () -> Boolean): Boolean {
    for (entry in WorkspaceSnapshotPolicy.requests(snapshot)) {
        val original = initial.windows.singleOrNull { StageSlotPolicy.matchesInstance(it, entry) } ?: continue
        if (!original.isLive || original.isMinimized || original.isFullscreen || !original.taskVerified) continue
        val scene = owner.fresh() ?: return false
        val win = scene.windows.singleOrNull { StageSlotPolicy.matchesInstance(it, entry) } ?: return false
        if (!current() || win.windowId != original.windowId || win.taskId != original.taskId ||
            win.displayId != original.displayId || !win.taskVerified || !win.isLive || win.isMinimized ||
            win.stageFrame || win.multitaskFrame == true || win.isFullscreen) return false
        if (win.canvasFrame == true) return false
        val frame = WorkspaceSnapshotPolicy.desktopFrame(entry, scene)
        if (frame == win.frame && entry.presentation == win.presentation) continue
        val ok = withContext(Dispatchers.IO) {
            BridgeClient.updateWindowFrameSync(win.windowId, frame.left, frame.top, frame.right, frame.bottom,
                entry.presentation, owner.grant)
        }
        if (!ok) return false
    }
    return current()
}

private suspend fun applyCanvasTemplate(snapshot: WorkspaceSnapshot, initial: CompositorScene,
    owner: WorkspaceBinding, current: () -> Boolean): Boolean {
    for (entry in WorkspaceSnapshotPolicy.requests(snapshot)) {
        val original = initial.windows.singleOrNull { StageSlotPolicy.matchesInstance(it, entry) } ?: continue
        if (!original.isLive || original.isMinimized || original.isFullscreen || !original.taskVerified) continue
        val scene = owner.fresh() ?: return false
        val win = scene.windows.singleOrNull { StageSlotPolicy.matchesInstance(it, entry) } ?: return false
        if (!current() || win.windowId != original.windowId || win.taskId != original.taskId ||
            win.displayId != original.displayId || !win.taskVerified || !win.isLive || win.isMinimized ||
            win.stageFrame || win.multitaskFrame == true || win.isFullscreen) return false
        // User-sized canvases own a *temporary* native frame. Never resize the underlying
        // DeX window here: adopting the saved tile reconciles the canvas lease after replay.
        if (win.canvasFrame == true || usesDesktopReplayBase(snapshot, entry)) continue
        val frame = canvasReplayFrame(snapshot, entry, scene)
        if (frame == win.frame && win.presentation == BridgeProtocol.Presentation.FLOATING) continue
        val ok = withContext(Dispatchers.IO) {
            BridgeClient.updateWindowFrameSync(win.windowId, frame.left, frame.top, frame.right, frame.bottom,
                BridgeProtocol.Presentation.FLOATING, owner.grant)
        }
        if (!ok) return false
    }
    return current()
}

/**
 * Adopt the saved camera after the scene (and possibly its window frames) has been restored.
 * The anchor is re-evaluated here so a layout saved in one orientation does not stay fitted
 * to a screen size that no longer exists.
 */
private fun WorkspaceMemorySession.adoptCanvasLayout(snapshot: WorkspaceSnapshot?, scene: CompositorScene,
    owner: WorkspaceBinding, density: Float) {
    val viewport = CanvasViewport.of(owner.width, owner.height)
    val state = ui.canvas
    val saved = snapshot?.canvas
    if (saved == null || saved.tiles.isEmpty()) {
        // Rotation/fold recreates the binding and re-enters the warm branch without a snapshot.
        // Keep the live world/camera in that case; only a genuinely new session is seeded.
        if (!state.hasSeed) state.seed(scene.windows)
        else state.syncWindows(scene.windows, viewport)
        return
    }
    state.restoreSavedView(saved, snapshot.focusKey, scene, viewport, density)
}

/** Visual replay only: this path cannot focus a task, start an application, or inject input. */
internal fun CanvasSessionState.restoreSavedView(saved: io.github.lengsukq.opaldesk.prefs.SavedCanvasWorkspace,
    legacyInputFocus: String?, scene: CompositorScene, viewport: CanvasViewport, density: Float) {
    val state = this
    state.restoreTiles(saved.tiles, scene.windows, viewport)
    val visibleKeys = scene.visibleWindows.mapTo(hashSetOf()) { WorkspaceSnapshotPolicy.key(it) }
    val focusKey = (saved.visualFocusKey ?: legacyInputFocus)?.takeIf { it in visibleKeys }
    val anchor = when (saved.anchor) {
        SavedCanvasAnchor.FOCUS -> if (focusKey != null) CanvasAnchor.FOCUS else CanvasAnchor.FREE
        SavedCanvasAnchor.FIT -> CanvasAnchor.FIT
        SavedCanvasAnchor.FREE -> CanvasAnchor.FREE
    }
    val camera = CanvasCamera(saved.camera.centerX, saved.camera.centerY, saved.camera.zoom)
        .takeIf { it.valid } ?: CanvasCamera.origin()
    val attention = if (camera.zoom <= CanvasGeometry.OVERVIEW_ENTER_ZOOM) CanvasAttention.OVERVIEW
        else CanvasAttention.READING
    state.adopt(camera, anchor, attention, viewport)
    val visible = state.tiles.filterKeys { it in visibleKeys }.values.toList()
    when (anchor) {
        CanvasAnchor.FOCUS -> {
            val tile = focusKey?.let(state.tiles::get)
            val target = tile?.let { CanvasGeometry.alignedTo(it, viewport, CanvasGeometry.FIT_PADDING_PX * density) }
            if (target != null) {
                state.markFocusAnchor(focusKey)
                state.snapTo(target, CanvasAnchor.FOCUS, CanvasAttention.READING)
            } else state.snapTo(camera, CanvasAnchor.FREE, attention)
        }
        CanvasAnchor.FIT -> {
            val target = CanvasGeometry.fit(visible, viewport, CanvasGeometry.FIT_PADDING_PX * density)
            if (target != null) {
                state.allowZoomOutTo(target.zoom)
                state.snapTo(target, CanvasAnchor.FIT,
                    CanvasGeometry.attentionAfterZoom(CanvasAttention.READING, target.zoom))
            }
            else state.snapTo(camera, CanvasAnchor.FREE, attention)
        }
        CanvasAnchor.FREE -> Unit
    }
}

internal suspend fun WorkspaceMemorySession.applySnapshot(owner: WorkspaceBinding, lease: WorkspaceReplay.Lease,
    snapshot: WorkspaceSnapshot?, manual: Boolean, density: Float, current: () -> Boolean): Boolean {
    val initial = lease.initial
    if (!current()) return false
    if (!manual && initial.windows.isNotEmpty()) {
        // Do not run any window command, not even focus, when reconnecting to a live workspace.
        freeze(initial)
        if (ui.stageRequested) bindStage(snapshot?.stage, initial, warm = true)
        if (ui.multitaskRequested) {
            // Adopt native transient ownership in place. Without this, the first touch after
            // renderer recreation would restore and resize every live app unnecessarily.
            val state = ui.multitask
            val adopted = initial.windows.filter { it.multitaskFrame == true && !it.stageFrame }.associate { w ->
                val fit = MultitaskFit(w.windowId, w.appKey, w.frame, owner.grant.generation)
                val prior = state.originals[w.windowId]?.takeIf { it.fit.ownedBy(w, owner.grant.generation) }
                w.windowId to (prior ?: MultitaskOriginal(fit, w.frame, w.presentation, hasDesktopFrame = false))
            }
            state.originals = adopted
            if (snapshot != null && state.order.isEmpty()) restoreMulti(snapshot, owner, density, initial, warm = true)
        }
        if (ui.canvasRequested) adoptCanvasLayout(snapshot, initial, owner, density)
        return true
    }
    if (snapshot == null) return !manual
    if (mode != snapshot.mode || !lease.canCreate) return false
    val entries = WorkspaceSnapshotPolicy.requests(snapshot)
    val budget = minOf(initial.softVdBudget, initial.maxVdCount) - initial.activeVdCount
    val expected = initial.visibleWindows.size + entries.count { entry ->
        initial.windows.none { WorkspaceReplay.sameSlot(it, entry) }
    }.coerceAtMost(budget.coerceAtLeast(0))
    val multi = if (ui.multitaskRequested)
        multiPlan(snapshot, owner, density, (1..expected).toList(), snapshot.page) else null
    val area = ui.stage.workArea
    val focus = snapshot.stage?.let { stage -> stage.groups.firstOrNull { it.id == stage.activeGroupId }?.focusAppKey }
    var focusId: Int? = null
    var complete = replayMissing(lease, entries, frame = { entry ->
        when (snapshot.mode) {
            WorkspaceLaunchMode.STAGE -> area?.let { StageSlotPolicy.frame(entry, it) }
            WorkspaceLaunchMode.MULTITASK -> {
                // Requests are in saved pane order. Do not briefly launch a lower-pane app
                // at the pinned video's aspect before restoring its actual fit.
                val index = entries.indexOf(entry) + 1
                when {
                    multi?.split != null && index > 1 -> multi.slots[2] ?: multi.main
                    multi != null && (multi.custom != null || multi.preset.isMixed) -> multitaskReplayFrame(multi, index)
                    else -> multi?.main
                }
            }
            WorkspaceLaunchMode.DESKTOP -> WorkspaceSnapshotPolicy.desktopFrame(entry, initial)
            WorkspaceLaunchMode.CANVAS -> canvasReplayFrame(snapshot, entry, initial)
        }
    }, current = current, canvasSnapshot = snapshot) { entry, id, rect ->
        if (entry.geometryMemoryKey == snapshot.focusKey || StageSlotPolicy.key(entry) == focus ||
            snapshot.focusKey == null && focus == null && (focusId == null || !ui.multitaskRequested)) focusId = id
        if (ui.stageRequested) ui.stage.managedWindows.add(id)
        if (ui.multitaskRequested) {
            val fit = MultitaskFit(id, StageSlotPolicy.key(entry), rect, owner.grant.generation)
            ui.multitask.originals += id to MultitaskOriginal(fit, rect, BridgeProtocol.Presentation.FLOATING, hasDesktopFrame = false)
        }
    }
    if (!current()) return false
    val scene = owner.fresh() ?: return false
    if (!current()) return false
    if (snapshot.mode != WorkspaceLaunchMode.STAGE)
        dormant[key()] = snapshot.windows.filterNot(WorkspaceSnapshotPolicy::launchable)
    when (snapshot.mode) {
        WorkspaceLaunchMode.DESKTOP -> if (manual && initial.windows.isNotEmpty() &&
            !applyDesktopTemplate(snapshot, initial, owner, current)) complete = false
        WorkspaceLaunchMode.MULTITASK -> restoreMulti(snapshot, owner, density, scene, warm = false)
        WorkspaceLaunchMode.STAGE -> {
            if (manual && initial.windows.isNotEmpty()) {
                // Existing Stage transition owns park/unpark and rollback. Missing entries were
                // already reserved against the original scene; never launch a second time here.
                ui.stage.slotRestore = snapshot.stage
                val done = withTimeoutOrNull(6_000L) {
                    while (current() && (ui.stage.slotRestore != null || ui.stage.busy)) delay(32)
                    current() && ui.stage.failedSlotRevision == null
                } == true
                if (!done) complete = false
            } else bindStage(snapshot.stage, scene, warm = false)
        }
        WorkspaceLaunchMode.CANVAS -> {
            if (manual && initial.windows.isNotEmpty() && !applyCanvasTemplate(snapshot, initial, owner, current)) {
                complete = false
            }
            adoptCanvasLayout(snapshot, owner.fresh() ?: scene, owner, density)
        }
    }
    if (current() && initial.windows.isEmpty()) focusId?.let { WorkspaceReplay.focus(lease, it) }
    return complete && current()
}
