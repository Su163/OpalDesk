package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedCanvasAnchor
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCamera
import io.github.lengsukq.opaldesk.prefs.SavedCanvasTile
import io.github.lengsukq.opaldesk.prefs.SavedCanvasWorkspace
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasSessionTest {
    private val viewport = CanvasViewport(0f, 0f, 1000f, 800f)

    private fun window(id: Int, frame: WindowRect = WindowRect(100, 50, 500, 350),
        focused: Boolean = false, instance: Int = 0) = CompositorWindow(
        id, "pkg.$id", "Activity", "App $id", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, frame, frame.width, frame.height, 160,
        id, id, id, focused, 0L, false, geometryInstanceSlot = instance,
    )

    @Test fun seedMapsTheCurrentFramesOneToOne() {
        val window = window(1, focused = true)
        val state = CanvasSessionState()
        state.seed(listOf(window), viewport)
        val key = WorkspaceSnapshotPolicy.key(window)
        val tile = state.tiles.getValue(key)
        assertEquals(375f, tile.centerX, .001f)
        assertEquals(250f, tile.centerY, .001f)
        assertEquals(500f, tile.width, .001f)
        assertEquals(375f, tile.height, .001f)
        val rect = CanvasGeometry.screenRect(tile, state.camera, viewport)
        assertEquals(100f, rect.left, .01f)
        assertEquals(50f, rect.top, .01f)
        assertEquals(500f, rect.right, .01f)
        assertEquals(350f, rect.bottom, .01f)
    }

    @Test fun aNewWindowLandsBesideFocusWithoutMovingExistingTiles() {
        val first = window(1, focused = true)
        val second = window(2)
        val state = CanvasSessionState()
        state.seed(listOf(first), viewport)
        state.syncWindows(listOf(first, second), viewport)
        val firstKey = WorkspaceSnapshotPolicy.key(first)
        val secondKey = WorkspaceSnapshotPolicy.key(second)
        val firstTile = state.tiles.getValue(firstKey)
        val newTile = state.tiles.getValue(secondKey)
        assertTrue(newTile.left > firstTile.right)
        assertTrue(newTile.centerY == firstTile.centerY)
        assertTrue(newTile.centerX > firstTile.centerX)
        assertTrue(newTile.centerX.isFinite())
    }

    @Test fun frameResizeChangesTileSizeButNotItsWorldCenter() {
        val first = window(1, focused = true)
        val state = CanvasSessionState()
        state.seed(listOf(first), viewport)
        val key = WorkspaceSnapshotPolicy.key(first)
        val old = state.tiles.getValue(key)
        state.syncWindows(listOf(first.copy(frame = WindowRect(100, 50, 700, 550))), viewport)
        val next = state.tiles.getValue(key)
        assertEquals(old.centerX, next.centerX, .001f)
        assertEquals(old.centerY, next.centerY, .001f)
        assertTrue(next.width > old.width)
        assertTrue(next.height > old.height)
    }

    @Test fun movingATileDoesNotMoveTheCamera() {
        val state = CanvasSessionState()
        state.seed(listOf(window(1, focused = true)), viewport)
        val key = WorkspaceSnapshotPolicy.key(window(1))
        val camera = state.camera
        val before = state.tiles.getValue(key)
        state.moveTile(key, 120f, -40f)
        assertEquals(camera, state.camera)
        assertEquals(before.centerX + 120f, state.tiles.getValue(key).centerX, .001f)
        assertEquals(before.centerY - 40f, state.tiles.getValue(key).centerY, .001f)
    }

    @Test fun resyncingAfterRotationKeepsTheCameraAndWorldCenters() {
        val first = window(1, focused = true)
        val state = CanvasSessionState()
        state.seed(listOf(first), viewport)
        val key = WorkspaceSnapshotPolicy.key(first)
        val center = state.tiles.getValue(key).centerX
        val target = CanvasCamera(center, 500f, 1.4f)
        state.snapTo(target, CanvasAnchor.FIT, CanvasAttention.READING)
        val rotated = CanvasViewport(0f, 0f, 800f, 1000f)
        state.syncWindows(listOf(first), rotated)
        assertEquals(target, state.camera)
        assertEquals(CanvasAnchor.FIT, state.anchor)
        assertEquals(center, state.tiles.getValue(key).centerX, .001f)
    }

    @Test fun savedWorkspaceKeepsTileWorldPositionsRatherThanDesktopFrames() {
        val first = window(1, focused = true)
        val state = CanvasSessionState()
        state.seed(listOf(first), viewport)
        val key = WorkspaceSnapshotPolicy.key(first)
        state.moveTile(key, 100f, 50f)
        val scene = CompositorScene(canvasWidth = 1000, canvasHeight = 800, windows = listOf(first))
        val saved = state.savedWorkspace(scene, viewport)
        assertEquals(listOf(key), saved.zOrder)
        assertEquals(state.tiles.getValue(key).centerX, saved.tiles.single().centerX, .001f)
        assertEquals(CanvasAnchor.FREE.name, saved.anchor.name)
    }

    @Test fun restoreAdoptsTilesCameraAndHistoryRules() {
        val first = window(1, focused = true)
        val key = WorkspaceSnapshotPolicy.key(first)
        val state = CanvasSessionState()
        state.restoreTiles(listOf(SavedCanvasTile(key, 900f, 700f, 400f, 300f)), listOf(first), viewport)
        assertEquals(900f, state.tiles.getValue(key).centerX, .001f)
        state.adopt(CanvasCamera(900f, 700f, 2f), CanvasAnchor.FIT, CanvasAttention.READING, viewport)
        assertEquals(2f, state.camera.zoom, .001f)

        for (i in 0 until 12) {
            state.recordHistory("focus-$i")
        }
        assertEquals(CANVAS_MAX_HISTORY, state.history.size)
        assertEquals("focus-11", state.history.last().focusKey)
        state.pruneHistory(setOf("focus-11", "focus-12"))
        assertEquals(1, state.history.size)
        assertEquals("focus-11", state.popHistory(setOf("focus-11"))?.focusKey)
        assertNull(state.popHistory(setOf("focus-11")))
    }

    @Test fun invalidHistoryFocusIsSkippedWithoutLosingTheCameraEntry() {
        val state = CanvasSessionState()
        state.seed(listOf(window(1, focused = true)), viewport)
        state.recordHistory("gone")
        state.recordHistory("alive")
        val entry = state.popHistory(setOf("alive"))
        assertNotNull(entry)
        assertEquals("alive", entry?.focusKey)
        assertNull(state.popHistory(setOf("alive")))
    }
}
