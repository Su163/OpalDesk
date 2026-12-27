package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.IntSize
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasVisualOcclusionTest {
    private val back = window(701, 2, WindowRect(100, 80, 500, 280))
    private val front = window(702, 3, WindowRect(0, 0, 20, 20))

    @Test fun ordinaryCroppedWindowUsesSourceMatrixAndSubtractsHeaderOnlyOnce() {
        val r = setup()
        // Source (150,45) now appears at (300,180); the old outer-frame projection was (250,149).
        r.update(front.windowId, node(295, 175, 20, 20))
        assertTrue(r.isOccluded(back, 150f, 69f, listOf(back, front), contentHeaderPx = 24))
        r.update(front.windowId, node(245, 144, 20, 20))
        assertFalse(r.isOccluded(back, 150f, 69f, listOf(back, front), contentHeaderPx = 24))
        // Native window chrome is genuinely outer-local, unlike native app content.
        assertTrue(r.isOccluded(back, 150f, 69f, listOf(back, front)))
    }

    @Test fun missingContentBlocksDuringCanvasPinAndTransformButNotOnUnchangedDesktop() {
        val r = WindowVisualGeometryRegistry()
        r.update(back.windowId, node(100, 80, 400, 200))
        r.canvasProjectionActive = true
        assertTrue(r.isOccluded(back, 150f, 69f, listOf(back), 24))
        r.canvasProjectionActive = false
        assertFalse(r.isOccluded(back, 150f, 69f, listOf(back), 24))
        assertTrue(r.isOccluded(back.copy(renderResolutionPinned = true), 150f, 69f, listOf(back), 24))
        r.update(back.windowId, node(120, 100, 400, 200, 1.5f))
        assertTrue(r.isOccluded(back, 150f, 69f, listOf(back), 24))
    }

    @Test fun visibleClipAndUnknownHigherWindowFailClosedOnlyInCanvas() {
        val r = setup()
        assertTrue(r.isOccluded(back, 5f, 69f, listOf(back), 24)) // Source lies outside the cropped tile.
        assertTrue(r.isOccluded(back, 150f, 69f, listOf(back, front), 24))
        r.canvasProjectionActive = false
        assertFalse(r.isOccluded(back, 150f, 69f, listOf(back, front), 24))
    }

    @Test fun tiedCanvasWindowsUseStablePlacementOrderNotDesktopFocusTiebreaker() {
        val r = setup()
        r.update(front.windowId, node(295, 175, 20, 20))
        val focused = back.copy(focused = true)
        val tied = front.copy(zOrder = back.zOrder, focused = false)
        val visible = listOf(focused, tied)
        assertTrue(r.isOccluded(focused, 150f, 69f, visible, 24))
        r.canvasProjectionActive = false
        assertFalse(r.isOccluded(focused, 150f, 69f, visible, 24))
    }

    @Test fun gripTapReadsActualLiveTopCropAtTapTimeAndRejectsHiddenOrUnavailablePixels() {
        val registry = WindowVisualGeometryRegistry().apply { canvasProjectionActive = true }
        registry.update(back.windowId, node(100, 80, 400, 200))
        var applied: Int? = 20
        val token = Any()
        registry.updateContent(back.windowId, node(110, 90, 380, 180)) { applied?.let { CanvasGripSurface(token, it) { false } } }
        val center = Offset(300f, 180f)
        fun assertRouted(expectedY: Float) {
            val hit = requireNotNull(registry.canvasGripHit(back, center, listOf(back)))
            // Final ordinary TextureView mapping must apply the live crop exactly once.
            val x = CompositorGeometry.mapViewToDisplayCoord(hit.local.x, hit.width, back.contentWidth)
            val y = mapViewYToDisplayY(hit.local.y, hit.height, back.contentHeight, hit.surface.cropPx)
            assertEquals(200f, x, .0001f)
            assertEquals(expectedY, y, .0001f)
        }
        assertRouted(110f)
        applied = 28 // A texture-only crop change need not cause a layout pass.
        assertRouted(114f)
        applied = 0
        assertRouted(100f)
        assertNull(registry.canvasGripHit(back, Offset(101f, 88f), listOf(back)))
        assertNull(registry.canvasGripHit(back, Offset(490f, 90f), listOf(back)))
        registry.update(front.windowId, node(295, 175, 20, 20))
        assertNull(registry.canvasGripHit(back, center, listOf(back, front)))
        applied = null // Frozen/transitioning or no current producer: no synthetic tap.
        assertNull(registry.canvasGripHit(back, center, listOf(back)))
    }

    private fun setup() = WindowVisualGeometryRegistry().apply {
        canvasProjectionActive = true
        update(back.windowId, node(100, 80, 400, 200))
        updateContent(back.windowId, node(0, 90, 400, 200, 2f))
    }

    private fun window(id: Int, z: Int, frame: WindowRect) = CompositorWindow(
        id, "pkg.$id", "Main", "Window $id", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, frame, frame.width, frame.height, 160,
        id, id, z, false, 0L, false,
    )

    /** LayoutCoordinates test double with an explicit source-to-root transform, no Android device. */
    private fun node(x: Int, y: Int, w: Int, h: Int, scale: Float = 1f): LayoutCoordinates {
        val unused = Proxy.newProxyInstance(LayoutCoordinates::class.java.classLoader,
            arrayOf(LayoutCoordinates::class.java)) { _, method, _ -> error("Unexpected coordinate call: ${method.name}") }
            as LayoutCoordinates
        val root = object : LayoutCoordinates by unused {
            override val parentLayoutCoordinates: LayoutCoordinates? = null
            override fun localBoundingBoxOf(sourceCoordinates: LayoutCoordinates, clipBounds: Boolean): Rect {
                val size = sourceCoordinates.size
                return Rect(sourceCoordinates.localToRoot(Offset.Zero),
                    sourceCoordinates.localToRoot(Offset(size.width.toFloat(), size.height.toFloat())))
            }
        }
        return object : LayoutCoordinates by unused {
            override val parentLayoutCoordinates: LayoutCoordinates = root
            override fun localPositionOf(sourceCoordinates: LayoutCoordinates, relativeToSource: Offset): Offset {
                check(sourceCoordinates === root)
                return (relativeToSource - Offset(x.toFloat(), y.toFloat())) / scale
            }
            override val size = IntSize(w, h)
            override val isAttached = true
            override fun localToRoot(relativeToLocal: Offset) = Offset(x.toFloat(), y.toFloat()) + relativeToLocal * scale
        }
    }
}
