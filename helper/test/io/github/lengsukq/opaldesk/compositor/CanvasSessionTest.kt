package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedCanvasAnchor
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop
import io.github.lengsukq.opaldesk.prefs.SavedCanvasTile
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasSessionTest {
    private val viewport = CanvasViewport(0f, 0f, 1000f, 800f)

    private fun window(id: Int, frame: WindowRect = WindowRect(100, 50, 500, 350),
        focused: Boolean = false, instance: Int = 0,
        contentWidth: Int = frame.width, contentHeight: Int = frame.height) = CompositorWindow(
        id, "pkg.$id", "Activity", "App $id", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, frame, contentWidth, contentHeight, 160,
        id, id, id, focused, 0L, false, geometryInstanceSlot = instance,
    )

    @Test fun seedUsesGridAndContentAspectRatherThanDesktopFrames() {
        val window = window(1, focused = true)
        val state = CanvasSessionState()
        state.seed(listOf(window))
        val key = WorkspaceSnapshotPolicy.key(window)
        val tile = state.tiles.getValue(key)
        assertEquals(0f, tile.centerX, .001f)
        assertEquals(0f, tile.centerY, .001f)
        assertEquals(785f, tile.width, .001f)
        assertEquals(588.75f, tile.height, .01f)
        assertEquals(CanvasCamera.origin(), state.camera)
    }

    @Test fun aNewWindowLandsOnTheNextFixedGridSlotWithoutMovingExistingTiles() {
        val first = window(1, focused = true)
        val second = window(2)
        val state = CanvasSessionState()
        state.seed(listOf(first))
        state.syncWindows(listOf(first, second), viewport)
        val firstKey = WorkspaceSnapshotPolicy.key(first)
        val secondKey = WorkspaceSnapshotPolicy.key(second)
        val firstTile = state.tiles.getValue(firstKey)
        val newTile = state.tiles.getValue(secondKey)
        assertEquals(0f, firstTile.centerX, .001f)
        assertEquals(940f, newTile.centerX, .001f)
        assertEquals(firstTile.centerY, newTile.centerY, .001f)
        assertEquals(785f, newTile.width, .001f)
    }

    @Test fun sourceAspectChangeResizesTheTileAroundItsCentreAndKeepsTheLongEdge() {
        val first = window(1, focused = true)
        val state = CanvasSessionState()
        state.seed(listOf(first))
        val key = WorkspaceSnapshotPolicy.key(first)
        val old = state.tiles.getValue(key)
        state.syncWindows(listOf(window(1, focused = true, contentWidth = 600, contentHeight = 500)), viewport)
        val next = state.tiles.getValue(key)
        assertEquals(old.centerX, next.centerX, .001f)
        assertEquals(old.centerY, next.centerY, .001f)
        assertEquals(old.edge, next.edge, .001f)
        assertTrue(next.height > old.height)
    }

    @Test fun movingATileDoesNotMoveTheCamera() {
        val state = CanvasSessionState()
        state.seed(listOf(window(1, focused = true)))
        val key = WorkspaceSnapshotPolicy.key(window(1))
        val camera = state.camera
        val before = state.tiles.getValue(key)
        state.moveTile(key, 120f, -40f)
        assertEquals(camera, state.camera)
        assertEquals(before.centerX + 120f, state.tiles.getValue(key).centerX, .001f)
        assertEquals(before.centerY - 40f, state.tiles.getValue(key).centerY, .001f)
    }

    @Test fun resizedViewportCommitsOnceAndSurvivesSceneAckRotationCropAndRestore() {
        val app = window(1)
        val state = CanvasSessionState().apply { seed(listOf(app)) }
        val key = WorkspaceSnapshotPolicy.key(app)
        val base = state.tiles.getValue(key)
        val scene = CompositorScene(windows = listOf(app))
        state.previewCorner(base, 108f, 0f)
        assertEquals(base.height, state.tiles.getValue(key).height, 0f)
        assertEquals(base.width + 108f, state.tiles.getValue(key).width, 0f)
        assertEquals(base.width, state.savedWorkspace(scene, viewport).tiles.single().width, 0f)
        state.finishCorner(base, false)
        assertEquals(base, state.tiles[key])
        state.previewCorner(base, 20000f, 0f)
        state.previewCorner(base, 108f, 0f)
        state.finishCorner(base, true)
        val resized = state.tiles.getValue(key)
        val rotated = app.copy(contentWidth = 700, contentHeight = 1000)
        state.syncWindows(listOf(rotated), viewport)
        assertEquals(resized, state.tiles[key])
        val crop = SavedCanvasCrop(.1f, .2f, .7f, .9f)
        state.setCrop(key, crop, .7f)
        assertEquals(resized, state.tiles[key])
        val saved = state.savedWorkspace(scene, viewport)
        assertEquals(true, saved.tiles.single().freeSize)
        val restored = CanvasSessionState().apply { restoreTiles(saved.tiles, listOf(app), viewport) }
        assertEquals(resized, restored.tiles[key])
        assertEquals(crop, restored.crops[key])
    }

    @Test fun focusedCameraDoesNotRetargetOrCancelAPreviewAndOnlyFinalResizeReleasesAnchor() {
        val app = window(1)
        val key = WorkspaceSnapshotPolicy.key(app)
        val state = CanvasSessionState().apply { seed(listOf(app)) }
        val base = state.tiles.getValue(key)
        fun target() = CanvasGeometry.anchorTarget(state.anchor, key, state.committedTiles.values.toList(), viewport, 18f)
        state.snapTo(CanvasGeometry.alignedTo(base, viewport, 18f)!!, CanvasAnchor.FOCUS, CanvasAttention.READING)
        state.markFocusAnchor(key)
        val before = target()
        state.previewCorner(base, 100f, -40f)
        assertEquals(before, target())
        assertTrue(state.tiles[key] != state.committedTiles[key])
        state.finishCorner(base, false)
        assertEquals(before, target())
        assertEquals(CanvasAnchor.FOCUS, state.anchor)
        state.previewCorner(base, -54f, 70f)
        state.finishCorner(base, true)
        assertEquals(CanvasAnchor.FREE, state.anchor)
        assertEquals(null, target())
        assertEquals(base.height + 70f, state.committedTiles.getValue(key).height, 0f)
    }

    @Test fun closingOrReplacingAWindowCannotCommitAStaleDrag() {
        val app = window(1)
        val state = CanvasSessionState().apply { seed(listOf(app)) }
        val key = WorkspaceSnapshotPolicy.key(app)
        val base = state.tiles.getValue(key)
        state.previewCorner(base, 160f, 0f)
        state.syncWindows(emptyList(), viewport)
        state.syncWindows(listOf(app.copy(displayId = 77, taskId = 88)), viewport)
        state.finishCorner(base, true)
        assertEquals(base, state.tiles[key])
        assertEquals(false, state.tiles.getValue(key).freeSize)
    }

    @Test fun cropChangesOnlyTheDisplayAspectAndPersistsWithTheTile() {
        val first = window(1, focused = true)
        val state = CanvasSessionState()
        state.seed(listOf(first))
        val key = WorkspaceSnapshotPolicy.key(first)
        val old = state.tiles.getValue(key)
        val crop = SavedCanvasCrop(.1f, .25f, .9f, .75f)
        state.setCrop(key, crop, first.contentWidth.toFloat() / first.contentHeight)
        val next = state.tiles.getValue(key)
        assertEquals(old.centerX, next.centerX, .001f)
        assertEquals(old.edge, next.edge, .001f)
        assertTrue(next.width / next.height > old.width / old.height)
        assertEquals(crop, state.crops[key])
        val saved = state.savedWorkspace(CompositorScene(windows = listOf(first)), viewport)
        assertEquals(crop, saved.tiles.single().crop)
        state.setCrop(key, null, first.contentWidth.toFloat() / first.contentHeight)
        assertNull(state.crops[key])
    }

    @Test fun resyncingAfterRotationKeepsTheCameraAndWorldCentres() {
        val first = window(1, focused = true)
        val state = CanvasSessionState()
        state.seed(listOf(first))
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
        state.seed(listOf(first))
        val key = WorkspaceSnapshotPolicy.key(first)
        state.moveTile(key, 100f, 50f)
        val scene = CompositorScene(canvasWidth = 1000, canvasHeight = 800, windows = listOf(first))
        val saved = state.savedWorkspace(scene, viewport)
        assertEquals(listOf(key), saved.zOrder)
        assertEquals(state.tiles.getValue(key).centerX, saved.tiles.single().centerX, .001f)
        assertEquals(CanvasAnchor.FREE.name, saved.anchor.name)
    }

    @Test fun restoreAdoptsTilesCameraAndOnlyOneReturnView() {
        val first = window(1, focused = true)
        val key = WorkspaceSnapshotPolicy.key(first)
        val state = CanvasSessionState()
        state.restoreTiles(listOf(SavedCanvasTile(key, 900f, 700f, 400f, 300f)), listOf(first), viewport)
        assertEquals(900f, state.tiles.getValue(key).centerX, .001f)
        state.adopt(CanvasCamera(900f, 700f, 2f), CanvasAnchor.FIT, CanvasAttention.READING, viewport)
        assertEquals(2f, state.camera.zoom, .001f)

        state.recordHistory("first")
        state.recordHistory("second")
        assertEquals(1, state.history.size)
        assertEquals("first", state.history.single().focusKey)
        assertEquals("first", state.popHistory(setOf("first"))?.focusKey)
        assertNull(state.popHistory(setOf("first")))
    }

    @Test fun returnViewStillRestoresTheCameraWhenItsFocusWindowDisappeared() {
        val state = CanvasSessionState()
        state.seed(listOf(window(1, focused = true)))
        state.recordHistory("gone")
        state.pruneHistory(emptySet())
        assertNull(state.history.single().focusKey)
        assertEquals(CanvasCamera.origin(), state.popHistory(emptySet())?.camera)
    }
    @Test fun cropEditIsTransientAndCancelRestoresExactCamera() {
        val window = window(1, focused = true)
        val scene = CompositorScene(windows = listOf(window))
        val state = CanvasSessionState()
        state.seed(listOf(window))
        val key = WorkspaceSnapshotPolicy.key(window)
        val crop = SavedCanvasCrop(.2f, .1f, .8f, .9f)
        state.setCrop(key, crop, 4f / 3f)
        val committedTile = state.tiles.getValue(key)
        val camera = CanvasCamera(-450f, 100f, .85f)
        state.snapTo(camera, CanvasAnchor.FREE, CanvasAttention.READING)
        val edit = state.beginCropEdit(key, window.windowId, 4f / 3f, key)!!
        assertEquals(crop, edit.initial)
        assertNull(state.renderingCrop(key))
        assertEquals(4f / 3f, state.renderingTile(key)!!.width / state.renderingTile(key)!!.height, .001f)
        assertEquals(committedTile, state.tiles[key])
        state.snapTo(CanvasCamera(100f, 200f, 2f), CanvasAnchor.FOCUS, CanvasAttention.READING)
        val duringEdit = state.savedWorkspace(scene, viewport)
        assertEquals(crop, duringEdit.tiles.single().crop)
        assertEquals(camera.centerX, duringEdit.camera.centerX, .001f)
        assertEquals(key, state.cancelCropEdit()!!.focusKey)
        assertEquals(camera, state.camera)
        assertEquals(CanvasAnchor.FREE, state.anchor)
        assertEquals(crop, state.renderingCrop(key))
        assertEquals(committedTile, state.renderingTile(key))
    }

    @Test fun applyCropCreatesReturnViewAtOriginalCameraAndRemovesEditingState() {
        val window = window(1)
        val state = CanvasSessionState()
        state.seed(listOf(window))
        val key = WorkspaceSnapshotPolicy.key(window)
        val initial = CanvasCamera(10f, -60f, 1.2f)
        state.snapTo(initial, CanvasAnchor.FREE, CanvasAttention.READING)
        state.beginCropEdit(key, window.windowId, 4f / 3f, key)!!
        state.snapTo(CanvasCamera(0f, 0f, 1f), CanvasAnchor.FOCUS, CanvasAttention.READING)
        val crop = SavedCanvasCrop(.1f, .1f, .5f, .7f)
        assertTrue(state.applyCropEdit(key, crop))
        assertNull(state.cropEdit)
        assertEquals(crop, state.renderingCrop(key))
        assertEquals(initial, state.popHistory(setOf(key))!!.camera)
    }

    @Test fun editingRemovedWindowCannotApplyStaleCrop() {
        val window = window(1)
        val state = CanvasSessionState()
        state.seed(listOf(window))
        val key = WorkspaceSnapshotPolicy.key(window)
        state.beginCropEdit(key, window.windowId, 4f / 3f, key)
        state.syncWindows(emptyList(), viewport)
        assertTrue(!state.applyCropEdit(key, SavedCanvasCrop(.1f, .1f, .5f, .7f)))
        state.cancelCropEdit()
        assertNull(state.cropEdit)
        assertTrue(state.crops.isEmpty())
    }
}
