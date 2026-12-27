package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.lengsukq.opaldesk.prefs.SavedCanvasAnchor
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCamera
import io.github.lengsukq.opaldesk.prefs.SavedCanvasTile
import io.github.lengsukq.opaldesk.prefs.SavedCanvasWorkspace
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import kotlin.math.abs

internal enum class CanvasAnchor { FREE, FOCUS, FIT }

internal data class CanvasHistoryEntry(
    val camera: CanvasCamera,
    val anchor: CanvasAnchor,
    val attention: CanvasAttention,
    val focusKey: String?,
)

internal const val CANVAS_FOCUS_TRAVEL_MS = 340
internal const val CANVAS_FIT_TRAVEL_MS = 420
internal const val CANVAS_ZOOM_TRAVEL_MS = 220
internal const val CANVAS_MAX_HISTORY = 8

/**
 * Camera, attention and history are UI-session state. Tile rectangles are derived from the
 * committed scene frames, so there is no second copy of window geometry to drift out of sync.
 */
@Stable
internal class CanvasSessionState {
    var camera by mutableStateOf(CanvasCamera(500f, 500f, 1f))
        private set
    var anchor by mutableStateOf(CanvasAnchor.FREE)
        private set
    var attention by mutableStateOf(CanvasAttention.READING)
        private set
    var navigating by mutableStateOf(false)
        private set
    var history by mutableStateOf<List<CanvasHistoryEntry>>(emptyList())
        private set
    var minimapExpanded by mutableStateOf(true)
    var inputHeld by mutableStateOf(false)
    var hasSeed by mutableStateOf(false)
        private set
    var tiles by mutableStateOf<Map<String, CanvasTile>>(emptyMap())
        private set
    private var motion = CanvasCameraMotion(camera)
    private var travelMs = CANVAS_FOCUS_TRAVEL_MS.toFloat()
    private var afterFlight: CanvasAttention? = null

    fun seed(windows: List<CompositorWindow>, viewport: CanvasViewport) {
        tiles = windows.sortedWith(compareBy<CompositorWindow> { it.zOrder }.thenBy { it.windowId })
            .associate { window ->
                val key = WorkspaceSnapshotPolicy.key(window)
                key to viewport.tileFromFrame(key, window.frame)
            }
        val camera = CanvasCamera.identity(viewport)
        hasSeed = true
        anchor = CanvasAnchor.FREE
        attention = CanvasAttention.READING
        history = emptyList()
        afterFlight = null
        navigating = false
        motion.snap(camera)
        this.camera = camera
    }

    /** Adopt saved tile positions, then add windows that appeared after the snapshot without losing them. */
    fun restoreTiles(saved: List<SavedCanvasTile>, windows: List<CompositorWindow>, viewport: CanvasViewport) {
        val byKey = windows.associateBy { WorkspaceSnapshotPolicy.key(it) }
        tiles = saved.asSequence().filter { it.key in byKey }.associate { savedTile ->
            savedTile.key to CanvasTile(savedTile.key, savedTile.centerX, savedTile.centerY,
                savedTile.width, savedTile.height)
        }
        hasSeed = true
        syncWindows(windows, viewport)
    }

    /**
     * Frame dims are the source of tile size; the world center belongs to Canvas so leaving
     * the mode can keep the ordinary desktop geometry untouched. New windows land next to
     * the focused tile (or at the camera center when nothing is focused).
     */
    fun syncWindows(windows: List<CompositorWindow>, viewport: CanvasViewport) {
        if (!hasSeed) return
        val byKey = windows.associateBy { WorkspaceSnapshotPolicy.key(it) }
        val next = tiles.filterKeys { it in byKey }.toMutableMap()
        val focusedKey = windows.firstOrNull { it.focused }?.let { WorkspaceSnapshotPolicy.key(it) }
        for ((key, window) in byKey) {
            val frameTile = viewport.tileFromFrame(key, window.frame)
            val old = next[key]
            if (old != null) {
                if (abs(old.width - frameTile.width) > .01f || abs(old.height - frameTile.height) > .01f) {
                    next[key] = old.copy(width = frameTile.width, height = frameTile.height)
                }
                continue
            }
            val anchor = focusedKey?.let(next::get)
            val preferredCenter = if (anchor != null) {
                androidx.compose.ui.geometry.Offset(
                    anchor.right + CanvasGeometry.TILE_GAP + frameTile.width * .5f,
                    anchor.centerY,
                )
            } else {
                androidx.compose.ui.geometry.Offset(camera.centerX, camera.centerY)
            }
            val preferred = frameTile.copy(centerX = preferredCenter.x, centerY = preferredCenter.y)
            next[key] = CanvasGeometry.placeWithoutOverlap(preferred, next.values.toList())
        }
        if (next != tiles) tiles = next
    }

    fun moveTile(key: String, worldDx: Float, worldDy: Float) {
        val tile = tiles[key] ?: return
        if (!worldDx.isFinite() || !worldDy.isFinite()) return
        tiles = tiles + (key to tile.movedBy(worldDx, worldDy))
    }

    /** Restore prefers the saved camera; a FOCUS/FIT anchor is resolved after the viewport exists. */
    fun adopt(camera: CanvasCamera, anchor: CanvasAnchor, attention: CanvasAttention, viewport: CanvasViewport) {
        hasSeed = true
        this.attention = attention
        afterFlight = null
        navigating = false
        history = emptyList()
        this.anchor = anchor
        val usable = camera.takeIf { it.valid } ?: CanvasCamera.identity(viewport)
        motion.snap(usable)
        this.camera = usable
    }

    fun direct(next: CanvasCamera, keepAnchor: Boolean = false) {
        if (!next.valid) return
        motion.snap(next)
        camera = next
        navigating = false
        afterFlight = null
        if (!keepAnchor) anchor = CanvasAnchor.FREE
        attention = CanvasGeometry.attentionAfterZoom(attention, next.zoom)
    }

    fun snapTo(next: CanvasCamera, newAnchor: CanvasAnchor, nextAttention: CanvasAttention) {
        if (!next.valid) return
        motion.snap(next)
        camera = next
        navigating = false
        afterFlight = null
        anchor = newAnchor
        attention = nextAttention
    }

    fun animateTo(next: CanvasCamera, newAnchor: CanvasAnchor, travel: Int, nextAttention: CanvasAttention? = null) {
        if (!next.valid) return
        anchor = newAnchor
        travelMs = travel.coerceAtLeast(1).toFloat()
        afterFlight = nextAttention
        motion.retarget(next)
        navigating = true
    }

    /** Returns true while another frame is required. */
    fun advance(seconds: Float): Boolean {
        if (!navigating) return false
        val moving = motion.advance(seconds, travelMs)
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

    fun recordHistory(focusKey: String?) {
        val entry = CanvasHistoryEntry(camera, anchor, attention, focusKey)
        val last = history.lastOrNull()
        if (last != null && last.camera == entry.camera && last.focusKey == entry.focusKey) return
        history = (history + entry).takeLast(CANVAS_MAX_HISTORY)
    }

    fun pruneHistory(validKeys: Set<String>) {
        val next = history.filter { entry -> entry.focusKey?.let { it in validKeys } ?: true }
        if (next.size != history.size) history = next
    }

    fun popHistory(validKeys: Set<String>): CanvasHistoryEntry? {
        var entry: CanvasHistoryEntry? = null
        var remaining = history
        while (remaining.isNotEmpty()) {
            val candidate = remaining.last()
            remaining = remaining.dropLast(1)
            if (candidate.focusKey != null && candidate.focusKey !in validKeys) continue
            entry = candidate
            break
        }
        history = remaining
        return entry
    }

    fun clearHistory() {
        history = emptyList()
    }

    fun reset() {
        hasSeed = false
        inputHeld = false
        tiles = emptyMap()
        history = emptyList()
        afterFlight = null
        navigating = false
        anchor = CanvasAnchor.FREE
        attention = CanvasAttention.READING
        camera = CanvasCamera(500f, 500f, 1f)
        motion.snap(camera)
        minimapExpanded = true
    }

    fun hasHistory(): Boolean = history.isNotEmpty()
}

internal fun CanvasSessionState.savedWorkspace(scene: CompositorScene, viewport: CanvasViewport): SavedCanvasWorkspace {
    val windows = scene.windows
    val savedTiles = windows.mapNotNull { window ->
        val key = WorkspaceSnapshotPolicy.key(window)
        val tile = tiles[key] ?: viewport.tileFromFrame(key, window.frame)
        SavedCanvasTile(tile.key, tile.centerX, tile.centerY, tile.width, tile.height)
    }
    val zOrder = windows.sortedWith(compareBy<CompositorWindow> { it.zOrder }.thenBy { it.windowId })
        .map { WorkspaceSnapshotPolicy.key(it) }
    val savedAnchor = when (anchor) {
        CanvasAnchor.FREE -> SavedCanvasAnchor.FREE
        CanvasAnchor.FOCUS -> if (scene.focusedWindow != null) SavedCanvasAnchor.FOCUS else SavedCanvasAnchor.FREE
        CanvasAnchor.FIT -> SavedCanvasAnchor.FIT
    }
    return SavedCanvasWorkspace(
        tiles = savedTiles,
        zOrder = zOrder,
        camera = SavedCanvasCamera(camera.centerX, camera.centerY, camera.zoom),
        anchor = savedAnchor,
    )
}
