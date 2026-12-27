package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasGeometryTest {
    private val viewport = CanvasViewport(0f, 0f, 1000f, 800f)
    private val identity = CanvasCamera.origin()

    @Test fun screenAndWorldRoundTripAtEveryZoom() {
        val screen = Offset(237f, 511f)
        for (zoom in listOf(.06f, .5f, 1f, 2.5f, 5f)) {
            val camera = identity.copy(zoom = zoom)
            val world = CanvasGeometry.screenToWorld(screen, camera, viewport)
            val back = CanvasGeometry.worldToScreen(world, camera, viewport)
            assertEquals(screen.x, back.x, .001f)
            assertEquals(screen.y, back.y, .001f)
        }
    }

    @Test fun pointerCenteredZoomKeepsTheWorldUnderTheFinger() {
        val finger = Offset(712f, 233f)
        val before = CanvasGeometry.screenToWorld(finger, identity, viewport)
        val after = CanvasGeometry.zoomAt(finger, 1.75f, identity, viewport)
        val moved = CanvasGeometry.screenToWorld(finger, after, viewport)
        assertEquals(before.x, moved.x, .001f)
        assertEquals(before.y, moved.y, .001f)
        assertEquals(1.75f, after.zoom, .0001f)
    }

    @Test fun zoomIsClampedAndNonFiniteZoomIsIgnored() {
        val camera = CanvasGeometry.zoomAt(viewport.center, 50f, identity, viewport)
        assertEquals(CanvasGeometry.MAX_ZOOM, camera.zoom, 0f)
        val low = CanvasGeometry.zoomAt(viewport.center, .0001f, identity, viewport)
        assertEquals(CanvasGeometry.MIN_ZOOM, low.zoom, 0f)
        assertEquals(identity, CanvasGeometry.zoomAt(viewport.center, Float.NaN, identity, viewport))
    }

    @Test fun screenDragMovesContentByTheSamePixelDistance() {
        val world = Offset(420f, 360f)
        val before = CanvasGeometry.worldToScreen(world, identity, viewport)
        val moved = CanvasGeometry.panBy(identity, 55f, -31f, viewport)
        val after = CanvasGeometry.worldToScreen(world, moved, viewport)
        assertEquals(before.x + 55f, after.x, .001f)
        assertEquals(before.y - 31f, after.y, .001f)
    }

    @Test fun fitFramesEveryTileIncludingSafeAreaPadding() {
        val tiles = listOf(
            CanvasTile("a", 0f, 0f, 600f, 400f),
            CanvasTile("b", 1600f, 900f, 500f, 300f),
        )
        val fitted = assertNotNull(CanvasGeometry.fit(tiles, viewport))
        val camera = CanvasGeometry.fit(tiles, viewport)!!
        assertTrue(camera.zoom <= 1f)
        for (tile in tiles) {
            val rect = CanvasGeometry.screenRect(tile, camera, viewport)
            assertTrue(rect.left >= CanvasGeometry.FIT_PADDING_PX - .01f)
            assertTrue(rect.top >= CanvasGeometry.FIT_PADDING_PX - .01f)
            assertTrue(rect.right <= viewport.width - CanvasGeometry.FIT_PADDING_PX + .01f)
            assertTrue(rect.bottom <= viewport.height - CanvasGeometry.FIT_PADDING_PX + .01f)
        }
        assertNull(CanvasGeometry.fit(emptyList(), viewport))
        assertNotNull(fitted)
    }

    @Test fun alignmentCentersTheTileWithFitFractions() {
        val small = CanvasTile("small", 4000f, -300f, 300f, 200f)
        val aligned = CanvasGeometry.alignedTo(small, viewport)!!
        assertEquals(small.centerX, aligned.centerX, .001f)
        assertEquals(small.centerY, aligned.centerY, .001f)
        assertTrue(aligned.zoom > 1f)

        val large = CanvasTile("large", 30f, 40f, 4000f, 2400f)
        val fit = CanvasGeometry.alignedTo(large, viewport)!!
        val rect = CanvasGeometry.screenRect(large, fit, viewport)
        assertTrue(rect.left >= 0f && rect.top >= 0f && rect.right <= viewport.width && rect.bottom <= viewport.height)
    }

    @Test fun attentionUsesHysteresis() {
        assertEquals(CanvasAttention.READING, CanvasGeometry.attentionAfterZoom(CanvasAttention.READING, .70f))
        assertEquals(CanvasAttention.READING, CanvasGeometry.attentionAfterZoom(CanvasAttention.READING, .47f))
        assertEquals(CanvasAttention.OVERVIEW, CanvasGeometry.attentionAfterZoom(CanvasAttention.READING, .46f))
        assertEquals(CanvasAttention.OVERVIEW, CanvasGeometry.attentionAfterZoom(CanvasAttention.OVERVIEW, .53f))
        assertEquals(CanvasAttention.OVERVIEW, CanvasGeometry.attentionAfterZoom(CanvasAttention.OVERVIEW, .54f - .001f))
        assertEquals(CanvasAttention.READING, CanvasGeometry.attentionAfterZoom(CanvasAttention.OVERVIEW, .54f))
    }

    @Test fun placementUsesTheFixedThreeColumnProjectGrid() {
        assertEquals(Offset(0f, 0f), CanvasGeometry.gridCenter(0))
        assertEquals(Offset(940f, 0f), CanvasGeometry.gridCenter(1))
        assertEquals(Offset(-940f, 940f), CanvasGeometry.gridCenter(2))
        val first = CanvasGeometry.tileAt(0, 1.6f, "a")
        assertEquals(0f, first.centerX, .001f)
        assertEquals(CanvasGeometry.DEFAULT_TILE_EDGE, first.width, .001f)
        assertEquals("a", first.key)
    }

    @Test fun resizingKeepsTheOppositeCornerFixedAndClampsTheEdge() {
        val tile = CanvasTile("a", 0f, 0f, 600f, 400f)
        val grown = CanvasGeometry.resizeFromDrag(tile, 30f, 20f)
        assertTrue(grown.width > tile.width)
        assertEquals(tile.left, grown.left, .001f)
        assertEquals(tile.top, grown.top, .001f)
        val huge = CanvasGeometry.resizeFromDrag(tile, 100_000f, 100_000f)
        assertEquals(CanvasGeometry.MAX_TILE_EDGE, huge.edge, .001f)
        val tiny = CanvasGeometry.resizeFromDrag(tile, -100_000f, -100_000f)
        assertEquals(CanvasGeometry.MIN_TILE_EDGE, tiny.edge, .001f)
    }

    @Test fun freeResizeTracksEachAxisOneForOneAndKeepsThinLegacyTileOnUntouchedAxis() {
        val tile = CanvasTile("t", 30f, 20f, 620f, 280f)
        for ((dx, dy) in listOf(110f to 0f, 0f to 75f, -20f to 15f)) {
            val result = CanvasGeometry.resizeFromDrag(tile, dx, dy)
            assertEquals(tile.width + dx, result.width, .001f)
            assertEquals(tile.height + dy, result.height, .001f)
            assertEquals(tile.left, result.left, .001f)
            assertEquals(tile.top, result.top, .001f)
            assertTrue(result.freeSize)
        }
        val clamped = CanvasGeometry.resizeFromDrag(tile, 9999f, -9999f)
        assertEquals(1450f, clamped.width, .001f)
        assertEquals(240f, clamped.height, .001f)
        val thin = tile.copy(height = 84f)
        assertEquals(thin.height, CanvasGeometry.resizeFromDrag(thin, 77f, 0f).height, 0f)
        assertEquals(thin, CanvasGeometry.resizeFromDrag(thin, Float.NaN, 1f))
    }

    @Test fun usableViewportKeepsMappingInsideItsOwnCenter() {
        val inset = CanvasViewport.of(1000, 800, left = 120f, top = 80f, right = 880f, bottom = 700f)
        val camera = CanvasCamera.origin()
        val screen = Offset(500f, 400f)
        val world = CanvasGeometry.screenToWorld(screen, camera, inset)
        val back = CanvasGeometry.worldToScreen(world, camera, inset)
        assertEquals(screen.x, back.x, .001f)
        assertEquals(screen.y, back.y, .001f)
        assertTrue(inset.width < 1000f && inset.height < 800f)
    }

    @Test fun degenerateViewportStillProducesFiniteMapping() {
        val empty = CanvasViewport.of(0, 0)
        val camera = CanvasCamera.origin()
        val mapped = CanvasGeometry.worldToScreen(Offset.Zero, camera, empty)
        assertTrue(mapped.x.isFinite() && mapped.y.isFinite())
        assertEquals(0f, mapped.x, 1f)
    }
}
