package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasChromeInteractionTest {
    private fun assertPoint(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, .002f)
        assertEquals(expected.y, actual.y, .002f)
    }

    private fun squareMap() = checkNotNull(CanvasMinimapProjection.fit(
        Rect(-500f, -500f, 500f, 500f), null, Size(108f, 108f), 4f,
    ))

    @Test fun negativeOriginDrawAndHitUseOneOffsetIncludingPadding() {
        val map = squareMap()
        val corners = listOf(Offset(-500f, -500f) to Offset(4f, 4f), Offset.Zero to Offset(54f, 54f),
            Offset(500f, 500f) to Offset(104f, 104f))
        for ((world, screen) in corners) {
            assertPoint(screen, map.toMap(world))
            assertPoint(world, map.toWorld(screen))
        }
    }

    @Test fun positiveOriginWithDistantTileAndNonSquareMapFitsBoth() {
        val view = Rect(900f, 200f, 1100f, 400f)
        val tiles = listOf(CanvasTile("near", 1000f, 300f, 100f, 100f),
            CanvasTile("far", 1400f, 300f, 200f, 200f), CanvasTile("invalid", -9999f, 0f, 0f, 0f))
        val bounds = CanvasMinimapProjection.tileBounds(tiles)
        assertEquals(Rect(950f, 200f, 1500f, 400f), bounds)
        val map = checkNotNull(CanvasMinimapProjection.fit(view, bounds, Size(218f, 108f), 9f))
        assertPoint(Offset(9f, 20.666668f), map.toMap(view.topLeft))
        assertPoint(Offset(209f, 87.33334f), map.toMap(checkNotNull(bounds).bottomRight))
        val hit = Offset(1392f, 321f)
        assertPoint(hit, map.toWorld(map.toMap(hit)))
    }

    @Test fun changingViewportOffsetDoesNotIntroduceWorldDrift() {
        val camera = CanvasCamera(270f, -170f, 2f)
        val viewport = CanvasViewport(100f, 45f, 1100f, 545f)
        val visible = CanvasMinimapProjection.visibleWorld(camera, viewport)
        assertEquals(Rect(-230f, -420f, 770f, 80f), visible)
        assertEquals(visible, CanvasMinimapProjection.visibleWorld(camera, CanvasViewport(0f, 0f, 1000f, 500f)))
        assertNull(CanvasMinimapProjection.fit(visible, null, Size(10f, 50f), 5f))
        assertNull(CanvasMinimapProjection.tileBounds(emptyList()))
    }

    @Test fun offCentreGrabKeepsCameraOffsetAndFrozenScale() {
        val original = CanvasCamera(120f, -760f, .48f)
        val down = Offset(13f, 91f)
        val grab = CanvasMapGrab(squareMap(), down, original)
        assertEquals(original, grab.cameraAt(down))
        val next = grab.cameraAt(down + Offset(7f, -3f))
        assertEquals(190f, next.centerX, .002f)
        assertEquals(-790f, next.centerY, .002f)
        assertEquals(original.zoom, next.zoom, 0f)
        assertEquals(original, grab.cameraAt(down))
    }

    @Test fun cancellationIsNeverAClickAndCannotBeRevivedByALateRelease() {
        val origin = Offset(4f, 1f)
        val owner = CanvasContact({ _, _ -> error("unexpected drag") }, { error("unexpected click") }, {})
        val drag = CanvasContactDrag(origin, 8f)
        drag.advance(origin + Offset(2f, 0f), owner.drag)
        drag.end(null, owner)
        drag.end(origin, owner)
        drag.advance(origin + Offset(80f, 30f), owner.drag)
        assertFalse(drag.dragging)
    }

    @Test fun releaseOnlyDragReportsWholeDisplacementAndNeverSelects() {
        val origin = Offset(4f, -6f)
        val deltas = mutableListOf<Offset>()
        val owner = CanvasContact({ _, delta -> deltas.add(delta) }, { error("drag must not select") }, {})
        val drag = CanvasContactDrag(origin, 8f)
        drag.advance(origin + Offset(4f, 0f), owner.drag)
        drag.end(origin + Offset(10f, 1f), owner)
        drag.end(null, owner)
        assertTrue(drag.dragging)
        assertEquals(listOf(Offset(10f, 1f)), deltas)
    }

    @Test fun draggingConsumesTailPositionAndClickUsesConfirmedUpPositionOnly() {
        val origin = Offset(8f, 16f)
        val deltas = mutableListOf<Offset>()
        val clicks = mutableListOf<Offset>()
        val owner = CanvasContact({ _, delta -> deltas.add(delta) }, { clicks.add(it) }, {})
        val drag = CanvasContactDrag(origin, 8f)
        drag.advance(origin + Offset(0f, 12f), owner.drag)
        drag.end(origin + Offset(0f, 17f), owner)
        assertEquals(listOf(Offset(0f, 12f), Offset(0f, 5f)), deltas)
        assertTrue(clicks.isEmpty())
        val tap = CanvasContactDrag(origin, 8f)
        tap.end(origin + Offset(1f, 0f), owner)
        tap.end(origin + Offset(2f, 3f), owner)
        assertEquals(listOf(origin + Offset(1f, 0f)), clicks)
    }

    @Test fun coveredWindowsExposeNoControlsButSmallIndependentTileStillHasResize() {
        val body = Rect(-100f, 10f, 80f, 110f)
        val top = CanvasChromeGeometry.handles(listOf(CanvasChromeSurface(7, body),
            CanvasChromeSurface(2, body), CanvasChromeSurface(12, Rect(150f, 200f, 180f, 250f))), 1f)
        assertFalse(top[0].titleVisible)
        assertFalse(top[0].resizeVisible)
        assertTrue(top[1].titleVisible)
        assertTrue(top[1].resizeVisible)
        assertNull(top[2].titleArea)
        assertEquals(26f, top[2].resizeArea.width, 0f)
        assertEquals(Rect(154f, 224f, 180f, 250f), top[2].resizeArea)
    }

    @Test fun partialOcclusionHidesOnlyTheCoveredHandle() {
        val surfaces = listOf(CanvasChromeSurface(7, Rect(0f, 0f, 120f, 100f)),
            CanvasChromeSurface(1, Rect(102f, 88f, 160f, 150f)))
        val back = CanvasChromeGeometry.handles(surfaces, 1f).first()
        assertTrue(back.titleVisible)
        assertFalse(back.resizeVisible)
        // A captured control still has a location to deliver UP even while its paint and fresh hit target are hidden.
        assertEquals(Rect(94f, 74f, 120f, 100f), back.resizeArea)
    }

    @Test fun gripTracksBottomEndAndDoesNotGrowWithWorldZoomOrLeakOutsideTinyWindows() {
        for (extent in listOf(104f, 400f, 1000f)) {
            val body = Rect(-extent, 30f, extent, 430f)
            val grip = CanvasChromeGeometry.handles(listOf(CanvasChromeSurface(5, body)), 2f).single().resizeArea
            assertEquals(Rect(extent - 52f, 378f, extent, 430f), grip)
        }
        val tiny = Rect(4f, 8f, 13f, 17f)
        assertEquals(tiny, CanvasChromeGeometry.handles(listOf(CanvasChromeSurface(5, tiny)), 2f).single().resizeArea)
    }

    @Test fun onlyConfirmedDragReleaseCommitsOnceIncludingFinalMotionSample() {
        val deltas = mutableListOf<Offset>()
        var commits = 0
        val owner = CanvasContact({ _, d -> deltas += d }, {}, {}, commit = { commits++ })
        CanvasContactDrag(Offset.Zero, 1f).apply {
            advance(Offset(15f, 2f), owner.drag)
            end(null, owner)
            end(Offset(25f, 3f), owner)
        }
        assertEquals(0, commits)
        CanvasContactDrag(Offset.Zero, 1f).apply {
            end(Offset(25f, 0f), owner)
            end(null, owner)
        }
        assertEquals(1, commits)
        assertEquals(listOf(Offset(15f, 2f), Offset(25f, 0f)), deltas)
    }

    @Test fun sortedHitStackUsesCompositorPinPriorityAndIdTiebreak() {
        fun window(id: Int, z: Int) = CompositorWindow(
            id, "pkg.$id", "Activity", "App $id", BridgeProtocol.WinState.LIVE,
            BridgeProtocol.Presentation.FLOATING, WindowRect(0, 0, 300, 200), 300, 200, 160,
            id, id, z, false, 0L, false,
        )
        val windows = listOf(window(7, 8), window(20, 1), window(3, 8))
        assertEquals(listOf(20, 3, 7), canvasWindowsBackToFront(windows, emptySet()).map { it.windowId })
        assertEquals(listOf(3, 7, 20), canvasWindowsBackToFront(windows, setOf(20)).map { it.windowId })
    }

    @Test fun settingsBindsToMeasuredCardOrUsesScrollableSafeBounds() {
        fun slot(anchor: Rect, height: Int = 500) = canvasMenuSlot(anchor, 360, height, 230, 20, 60, 6, 200)
        val below = slot(Rect(240f, 32f, 350f, 90f))
        assertEquals(120, below.left)
        assertEquals(96, below.top(200))
        val above = slot(Rect(240f, 400f, 350f, 418f))
        assertTrue(above.fromBottom)
        assertEquals(194, above.top(200))
        val short = slot(Rect(108f, 40f, 148f, 70f), 152)
        assertEquals(6, short.left)
        assertEquals(26, short.top(50))
        assertEquals(60, short.availableHeight)
    }
}
