package io.github.lengsukq.opaldesk.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasWorkspaceMemoryTest {
    private val window = SavedLayoutWindow("org.test.canvas", activityClass = ".Home")
    private val key = window.geometryMemoryKey

    private fun snapshot(anchor: SavedCanvasAnchor = SavedCanvasAnchor.FOCUS): WorkspaceSnapshot =
        requireNotNull(WorkspaceSnapshot(
            WorkspaceLaunchMode.CANVAS,
            windows = listOf(window),
            focusKey = key,
            savedAtMs = 7,
            canvas = SavedCanvasWorkspace(
                tiles = listOf(SavedCanvasTile(key, 500f, 400f, 640f, 360f,
                    SavedCanvasCrop(.1f, .2f, .9f, .8f), freeSize = true)),
                zOrder = listOf(key),
                camera = SavedCanvasCamera(620f, 430f, 1.35f),
                anchor = anchor,
            ),
        ).checked())

    @Test fun canvasRecordsRoundTripAndStayOutOfTheOldArrays() {
        val canvas = snapshot()
        val desktop = requireNotNull(WorkspaceSnapshot(WorkspaceLaunchMode.DESKTOP, listOf(window), savedAtMs = 3).checked())
        var state = WorkspaceMemoryState(templates = listOf(
            SavedTaskLayoutPreset("layout_canvas", "Canvas view", 9L, listOf(window), 0, canvas),
        ))
        state = state.change(WorkspaceMemoryKey(1, WorkspaceLaunchMode.CANVAS)) {
            it.copy(policy = WorkspaceMemoryPolicy.CONTINUE, snapshot = canvas)
        }
        state = state.change(WorkspaceMemoryKey(0, WorkspaceLaunchMode.DESKTOP)) {
            it.copy(policy = WorkspaceMemoryPolicy.CONTINUE, snapshot = desktop)
        }
        val raw = WorkspaceMemoryCodec.encode(state)
        assertTrue(raw.contains("\"freeSize\":true"))
        val legacy = requireNotNull(WorkspaceMemoryCodec.decode(raw.replace(",\"freeSize\":true", "")))
        assertFalse(legacy.entry(1, WorkspaceLaunchMode.CANVAS).snapshot!!.canvas!!.tiles.single().freeSize)
        val root = requireNotNull(ProfileConfigCodec.MiniJson.parseObject(raw))
        val plain = root["records"] as List<*>
        assertTrue(plain.none { (it as Map<*, *>)["mode"] == "CANVAS" })
        val canvasRecords = root["canvasRecords"] as List<*>
        assertTrue(canvasRecords.any { (it as Map<*, *>)["mode"] == "CANVAS" })
        assertTrue((root["canvasTemplates"] as List<*>).size == 1)
        val decoded = requireNotNull(WorkspaceMemoryCodec.decode(raw))
        assertEquals(state, decoded)
        assertEquals(canvas, decoded.entry(1, WorkspaceLaunchMode.CANVAS).snapshot)
    }

    @Test fun filesWithoutCanvasArraysStillDecode() {
        var state = WorkspaceMemoryState()
        state = state.change(WorkspaceMemoryKey(0, WorkspaceLaunchMode.DESKTOP)) {
            it.copy(policy = WorkspaceMemoryPolicy.CONTINUE,
                snapshot = requireNotNull(WorkspaceSnapshot(WorkspaceLaunchMode.DESKTOP, listOf(window)).checked()))
        }
        val modern = WorkspaceMemoryCodec.encode(state)
        val legacy = modern.replace(",\"canvasRecords\":[]", "").replace(",\"canvasTemplates\":[]", "")
        assertEquals(state, WorkspaceMemoryCodec.decode(legacy))
        assertEquals(state, WorkspaceMemoryCodec.decode(modern))
    }

    @Test fun invalidTilesAreDroppedAndAnchorFallsBackWithoutFocus() {
        val missing = "missing-window"
        val clean = requireNotNull(WorkspaceSnapshot(
            WorkspaceLaunchMode.CANVAS, listOf(window), focusKey = null, savedAtMs = 1,
            canvas = SavedCanvasWorkspace(
                tiles = listOf(
                    SavedCanvasTile(key, 500f, 400f, 640f, 360f),
                    SavedCanvasTile(missing, 0f, 0f, 10f, 10f),
                    SavedCanvasTile(key, Float.NaN, 400f, 640f, 360f),
                ),
                zOrder = listOf(missing, key), anchor = SavedCanvasAnchor.FOCUS,
            ),
        ).checked())
        assertEquals(listOf(key), clean.canvas?.tiles?.map { it.key })
        assertEquals(listOf(key), clean.canvas?.zOrder)
        assertEquals(SavedCanvasAnchor.FREE, clean.canvas?.anchor)
    }

    @Test fun aCanvasBlockIsRejectedOnAnotherModeAndTheTileCapIsBounded() {
        val canvas = SavedCanvasWorkspace(tiles = listOf(SavedCanvasTile(key, 0f, 0f, 100f, 100f)))
        assertNull(WorkspaceSnapshot(WorkspaceLaunchMode.DESKTOP, listOf(window), canvas = canvas).checked())
        val tooMany = SavedCanvasWorkspace(tiles = List(CanvasWorkspaceCodec.MAX_TILES + 1) {
            SavedCanvasTile("extra-$it", 0f, 0f, 100f, 100f)
        })
        val sanitized = requireNotNull(WorkspaceSnapshot(WorkspaceLaunchMode.CANVAS, listOf(window),
            canvas = tooMany).checked())
        assertNull(sanitized.canvas)
        assertNotNull(sanitized.windows.single())
    }

    @Test fun snapshotWithoutCanvasTilesCanStillSeedFromWindowGeometry() {
        val checked = requireNotNull(WorkspaceSnapshot(WorkspaceLaunchMode.CANVAS, listOf(window)).checked())
        assertNull(checked.canvas)
        assertFalse(checked.windows.isEmpty())
        assertEquals(0, SavedCanvasWorkspace().tiles.size)
    }

    @Test fun invalidCropFallsBackToTheCompleteWindow() {
        val canvas = SavedCanvasWorkspace(tiles = listOf(
            SavedCanvasTile(key, 500f, 400f, 640f, 360f, SavedCanvasCrop(.8f, .2f, .2f, .8f)),
        ))
        val checked = requireNotNull(WorkspaceSnapshot(WorkspaceLaunchMode.CANVAS, listOf(window),
            canvas = canvas).checked())
        assertNull(checked.canvas?.tiles?.single()?.crop)
    }
}
