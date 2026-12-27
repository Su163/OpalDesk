package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.lengsukq.opaldesk.prefs.SavedCanvasAnchor
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCamera
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop
import io.github.lengsukq.opaldesk.prefs.SavedCanvasTile
import io.github.lengsukq.opaldesk.prefs.SavedCanvasWorkspace
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import kotlin.math.min

internal enum class CanvasAnchor { FREE, FOCUS, FIT }

/** One level of navigation for the "原布局" return view. */
internal data class CanvasHistoryEntry(
    val camera: CanvasCamera,
    val anchor: CanvasAnchor,
    val attention: CanvasAttention,
    val focusKey: String?,
)

/** Transient edit state is never written into the saved layout before Apply. */
internal data class CanvasCropEdit(
    val key: String,
    val windowId: Int,
    val fullTile: CanvasTile,
    val sourceAspect: Float,
    val previousView: CanvasHistoryEntry,
    val initial: SavedCanvasCrop,
)

/**
 * Unbounded board placement: a tile's display size is owned by the Canvas, not copied
 * from the window frame. The scene frame only contributes the source aspect ratio and identity.
 */
@Stable
internal class CanvasSessionState {
    var camera by mutableStateOf(CanvasCamera.origin())
        private set
    var anchor by mutableStateOf(CanvasAnchor.FREE)
        private set
    var focusAnchorKey by mutableStateOf<String?>(null)
        private set
    val destination: CanvasCamera get() = motion.target
    var attention by mutableStateOf(CanvasAttention.READING)
        private set
    var navigating by mutableStateOf(false)
        private set
    var history by mutableStateOf<List<CanvasHistoryEntry>>(emptyList())
        private set
    var minimapExpanded by mutableStateOf(true)
    var minimapVisible by mutableStateOf(true)
    var settingsOpen by mutableStateOf(false)
    var inputHeld by mutableStateOf(false)
    var cropEdit by mutableStateOf<CanvasCropEdit?>(null)
        private set
    val cropEditing: Boolean get() = cropEdit != null
    var cropPreviewPose by mutableStateOf(CanvasCropPreviewPose())
        private set
    var hasSeed by mutableStateOf(false)
        private set
    var minimumZoom by mutableStateOf(CanvasGeometry.MIN_ZOOM)
        private set
    var committedTiles by mutableStateOf<Map<String, CanvasTile>>(emptyMap())
        private set
    private var cornerPreview by mutableStateOf<CanvasTile?>(null)
    private var cornerBase: CanvasTile? = null
    val tiles: Map<String, CanvasTile> by derivedStateOf {
        val draft = cornerPreview
        if (draft == null || committedTiles[draft.key] !== cornerBase) committedTiles
        else committedTiles + (draft.key to draft)
    }
    var crops by mutableStateOf<Map<String, SavedCanvasCrop>>(emptyMap())
        private set
    private var motion = CanvasCameraMotion(camera)
    private var afterFlight: CanvasAttention? = null

    fun seed(windows: List<CompositorWindow>) {
        clearCropEdit()
        val ordered = windows.sortedWith(compareBy<CompositorWindow> { it.zOrder }.thenBy { it.windowId })
        cancelCorner()
        committedTiles = ordered.mapIndexed { place, window ->
            val key = WorkspaceSnapshotPolicy.key(window)
            key to CanvasGeometry.tileAt(place, window.contentAspect(), key)
        }.toMap()
        crops = emptyMap()
        camera = CanvasCamera.origin()
        hasSeed = true
        anchor = CanvasAnchor.FREE
        focusAnchorKey = null
        attention = CanvasAttention.READING
        history = emptyList()
        afterFlight = null
        navigating = false
        minimumZoom = CanvasGeometry.MIN_ZOOM
        motion.snap(camera)
    }

    /** Adopt saved tile positions, adding windows that appeared after the snapshot without losing them. */
    fun restoreTiles(saved: List<SavedCanvasTile>, windows: List<CompositorWindow>, viewport: CanvasViewport) {
        val byKey = windows.associateBy { WorkspaceSnapshotPolicy.key(it) }
        cancelCorner()
        committedTiles = saved.asSequence().filter { it.key in byKey }.associate { savedTile ->
            savedTile.key to CanvasTile(savedTile.key, savedTile.centerX, savedTile.centerY,
                savedTile.width, savedTile.height, savedTile.freeSize)
        }
        crops = saved.asSequence().filter { it.key in byKey && it.crop?.valid == true }
            .associate { it.key to it.crop!! }
        hasSeed = true
        syncWindows(windows, viewport)
    }

    /**
     * Three-column grid slots. Existing tiles keep their saved centre and
     * display size. Only unedited tiles follow the app aspect after rotation or relaunch.
     */
    fun syncWindows(windows: List<CompositorWindow>, viewport: CanvasViewport) {
        if (!hasSeed) return
        val byKey = windows.associateBy { WorkspaceSnapshotPolicy.key(it) }
        val next = committedTiles.filterKeys { it in byKey }.toMutableMap()
        val nextCrops = crops.filterKeys { it in byKey }
        for ((key, window) in byKey) {
            val aspect = nextCrops[key]?.aspectRatio(window.contentAspect()) ?: window.contentAspect()
            val old = next[key]
            if (old != null) {
                if (old.freeSize) continue
                val resized = CanvasGeometry.tileWithAspect(old, aspect)
                if (resized != old) next[key] = resized
                continue
            }
            val center = CanvasGeometry.firstFreeGridCenter(next.values)
            val (width, height) = CanvasGeometry.tileSize(CanvasGeometry.DEFAULT_TILE_EDGE, aspect)
            next[key] = CanvasTile(key, center.x, center.y, width, height)
        }
        if (next != committedTiles) committedTiles = next
        if (nextCrops != crops) crops = nextCrops
    }

    fun moveTile(key: String, worldDx: Float, worldDy: Float) {
        val tile = tiles[key] ?: return
        if (!worldDx.isFinite() || !worldDy.isFinite()) return
        anchor = CanvasAnchor.FREE
        focusAnchorKey = null
        committedTiles = committedTiles + (key to tile.movedBy(worldDx, worldDy))
    }

    /** A drag previews from DOWN, never the previous bounded sample. Only a genuine UP is durable. */
    fun previewCorner(base: CanvasTile, dx: Float, dy: Float) {
        if (committedTiles[base.key] !== base || cropEditing) return
        cornerBase = base
        cornerPreview = CanvasGeometry.resizeFromDrag(base, dx, dy)
    }

    fun finishCorner(base: CanvasTile, commit: Boolean) {
        if (cornerBase !== base) return
        val draft = cornerPreview
        cancelCorner()
        if (commit && draft != null && draft != base && committedTiles[base.key] === base) {
            anchor = CanvasAnchor.FREE
            focusAnchorKey = null
            committedTiles = committedTiles + (base.key to draft)
        }
    }

    private fun cancelCorner() {
        cornerPreview = null
        cornerBase = null
    }

    fun resizeTile(key: String, worldDx: Float, worldDy: Float) {
        val base = committedTiles[key] ?: return
        previewCorner(base, worldDx, worldDy)
        finishCorner(base, commit = true)
    }

    /** Legacy tiles follow the selection; an explicitly sized viewport fits the selected source. */
    fun setCrop(key: String, crop: SavedCanvasCrop?, sourceAspect: Float) {
        val tile = committedTiles[key] ?: return
        if (crop != null && !crop.valid) return
        if (!tile.freeSize) {
            val aspect = crop?.aspectRatio(sourceAspect) ?: sourceAspect
            val next = CanvasGeometry.tileWithAspect(tile, aspect)
            if (next != tile) committedTiles = committedTiles + (key to next)
        }
        crops = if (crop == null) crops - key else crops + (key to crop)
    }

    fun renderingTile(key: String): CanvasTile? =
        cropEdit?.takeIf { it.key == key }?.fullTile ?: tiles[key]

    fun renderingCrop(key: String): SavedCanvasCrop? =
        if (cropEdit?.key == key) null else crops[key]

    fun beginCropEdit(key: String, windowId: Int, sourceAspect: Float, focusKey: String?): CanvasCropEdit? {
        if (cropEdit != null || !sourceAspect.isFinite() || sourceAspect <= 0f) return null
        val tile = tiles[key] ?: return null
        val edit = CanvasCropEdit(
            key, windowId, CanvasGeometry.tileWithAspect(tile, sourceAspect), sourceAspect,
            CanvasHistoryEntry(camera, anchor, attention, if (anchor == CanvasAnchor.FOCUS) focusAnchorKey ?: focusKey else focusKey),
            crops[key] ?: SavedCanvasCrop(.1f, .15f, .9f, .85f),
        )
        cropPreviewPose = CanvasCropPreviewPose()
        cropEdit = edit
        return edit
    }

    fun updateCropPreview(key: String, pose: CanvasCropPreviewPose) {
        if (cropEdit?.key == key && pose.scale.isFinite() && pose.scale > 0f &&
            pose.offsetX.isFinite() && pose.offsetY.isFinite()) cropPreviewPose = pose
    }

    /** Cancel only transient state. The previous tile and crop have remained committed. */
    fun cancelCropEdit(animate: Boolean = false): CanvasHistoryEntry? {
        val view = cropEdit?.previousView ?: return null
        clearCropEdit()
        markFocusAnchor(view.focusKey)
        if (animate) animateTo(view.camera, view.anchor, view.attention)
        else snapTo(view.camera, view.anchor, view.attention)
        return view
    }

    fun applyCropEdit(key: String, draft: SavedCanvasCrop): Boolean {
        val edit = cropEdit?.takeIf { it.key == key } ?: return false
        if (!draft.valid || key !in tiles) return false
        if (history.isEmpty()) history = listOf(edit.previousView)
        setCrop(key, draft, edit.sourceAspect)
        clearCropEdit()
        return true
    }

    private fun clearCropEdit() {
        cropEdit = null
        cropPreviewPose = CanvasCropPreviewPose()
    }

    /** Restore prefers the saved camera; a FOCUS/FIT anchor is resolved after the viewport exists. */
    fun adopt(camera: CanvasCamera, anchor: CanvasAnchor, attention: CanvasAttention, viewport: CanvasViewport) {
        clearCropEdit()
        hasSeed = true
        this.attention = attention
        afterFlight = null
        navigating = false
        history = emptyList()
        this.anchor = anchor
        focusAnchorKey = null
        val usable = camera.takeIf { it.valid } ?: CanvasCamera.origin()
        minimumZoom = min(CanvasGeometry.MIN_ZOOM, usable.zoom.coerceAtLeast(.0001f))
        motion.snap(usable)
        this.camera = usable
    }

    fun markFocusAnchor(key: String?) {
        focusAnchorKey = key
    }

    fun direct(next: CanvasCamera, keepAnchor: Boolean = false) {
        if (!next.valid) return
        motion.snap(next)
        camera = next
        navigating = false
        afterFlight = null
        if (!keepAnchor) {
            anchor = CanvasAnchor.FREE
            focusAnchorKey = null
        }
        attention = CanvasGeometry.attentionAfterZoom(attention, next.zoom)
    }

    fun snapTo(next: CanvasCamera, newAnchor: CanvasAnchor, nextAttention: CanvasAttention) {
        if (!next.valid) return
        motion.snap(next)
        camera = next
        navigating = false
        afterFlight = null
        anchor = newAnchor
        if (newAnchor != CanvasAnchor.FOCUS) focusAnchorKey = null
        attention = nextAttention
    }

    fun animateTo(next: CanvasCamera, newAnchor: CanvasAnchor, nextAttention: CanvasAttention? = null) {
        if (!next.valid) return
        anchor = newAnchor
        if (newAnchor != CanvasAnchor.FOCUS) focusAnchorKey = null
        afterFlight = nextAttention
        motion.retarget(next)
        navigating = true
    }

    /** Returns true while another frame is required. */
    fun advance(seconds: Float): Boolean {
        if (!navigating) return false
        val moving = motion.advance(seconds)
        camera = motion.pose
        if (moving) return true
        navigating = false
        attention = afterFlight ?: CanvasGeometry.attentionAfterZoom(attention, camera.zoom)
        afterFlight = null
        return false
    }

    /** A new user gesture takes over at the displayed pose instead of finishing the old flight. */
    fun grabCamera() {
        if (!navigating) return
        motion.snap(camera)
        navigating = false
        afterFlight = null
        anchor = CanvasAnchor.FREE
        focusAnchorKey = null
    }

    /** Used when system/app animations are disabled; the destination is the same target. */
    fun completeMotionNow() {
        if (!navigating) return
        motion.snap(motion.target)
        camera = motion.pose
        navigating = false
        attention = afterFlight ?: CanvasGeometry.attentionAfterZoom(attention, camera.zoom)
        afterFlight = null
    }

    fun allowZoomOutTo(zoom: Float) {
        if (!zoom.isFinite() || zoom <= 0f) return
        minimumZoom = min(CanvasGeometry.MIN_ZOOM, zoom)
    }

    /** Keep only the view from before the most recent reading/navigation action. */
    fun recordHistory(focusKey: String?) {
        if (history.isNotEmpty()) return
        history = listOf(CanvasHistoryEntry(camera, anchor, attention,
            if (anchor == CanvasAnchor.FOCUS) focusAnchorKey ?: focusKey else focusKey))
    }

    fun pruneHistory(validKeys: Set<String>) {
        val entry = history.lastOrNull() ?: return
        val focus = entry.focusKey?.takeIf { it in validKeys }
        if (focus != entry.focusKey) history = listOf(entry.copy(focusKey = focus))
    }

    fun popHistory(validKeys: Set<String>): CanvasHistoryEntry? {
        val entry = history.lastOrNull() ?: return null
        history = history.dropLast(1)
        return entry.copy(focusKey = entry.focusKey?.takeIf { it in validKeys })
    }

    fun clearHistory() {
        history = emptyList()
    }

    fun reset() {
        hasSeed = false
        inputHeld = false
        clearCropEdit()
        cancelCorner()
        committedTiles = emptyMap()
        crops = emptyMap()
        history = emptyList()
        afterFlight = null
        navigating = false
        anchor = CanvasAnchor.FREE
        focusAnchorKey = null
        attention = CanvasAttention.READING
        minimumZoom = CanvasGeometry.MIN_ZOOM
        camera = CanvasCamera.origin()
        motion.snap(camera)
        minimapExpanded = true
        minimapVisible = true
        settingsOpen = false
    }

    fun hasHistory(): Boolean = history.isNotEmpty()
}

private fun CompositorWindow.contentAspect(): Float =
    contentWidth.coerceAtLeast(1).toFloat() / contentHeight.coerceAtLeast(1).toFloat()

internal fun CanvasSessionState.savedWorkspace(scene: CompositorScene, viewport: CanvasViewport): SavedCanvasWorkspace {
    val windows = scene.windows
    val savedTiles = windows.mapNotNull { window ->
        val key = WorkspaceSnapshotPolicy.key(window)
        val tile = committedTiles[key] ?: CanvasGeometry.tileAt(0, window.contentAspect(), key)
            .copy(centerX = camera.centerX, centerY = camera.centerY)
        SavedCanvasTile(tile.key, tile.centerX, tile.centerY, tile.width, tile.height, crops[key], tile.freeSize)
    }
    val zOrder = windows.sortedWith(compareBy<CompositorWindow> { it.zOrder }.thenBy { it.windowId })
        .map { WorkspaceSnapshotPolicy.key(it) }
    val committedView = cropEdit?.previousView
    val committedCamera = committedView?.camera ?: camera
    val savedAnchor = when (committedView?.anchor ?: anchor) {
        CanvasAnchor.FREE -> SavedCanvasAnchor.FREE
        CanvasAnchor.FOCUS -> if (scene.focusedWindow != null) SavedCanvasAnchor.FOCUS else SavedCanvasAnchor.FREE
        CanvasAnchor.FIT -> SavedCanvasAnchor.FIT
    }
    return SavedCanvasWorkspace(
        tiles = savedTiles,
        zOrder = zOrder,
        camera = SavedCanvasCamera(committedCamera.centerX, committedCamera.centerY, committedCamera.zoom),
        anchor = savedAnchor,
    )
}
