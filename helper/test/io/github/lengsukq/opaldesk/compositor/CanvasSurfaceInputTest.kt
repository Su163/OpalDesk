package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasSurfaceInputTest {
    private val width = 664
    private val height = 1182

    private fun assertPoint(actual: Offset, expected: Offset) {
        assertEquals(expected.x, actual.x, 0.002f)
        assertEquals(expected.y, actual.y, 0.002f)
    }

    private fun CanvasInputInverse.map(delta: Offset) =
        Offset(xx * delta.x + xy * delta.y, yx * delta.x + yy * delta.y)

    @Test fun reducedCentreSamplesHitAllFourOriginalAppQuadrants() {
        val origin = Offset(317f, 61f)
        val rootX = Offset(width * .70f, 0f)
        val rootY = Offset(0f, height * .66f)
        val inverse = CanvasInputInverse.from(width, height, origin, origin + rootX, origin + rootY)!!
        for (x in listOf(.25f, .75f)) for (y in listOf(.25f, .75f)) {
            assertPoint(inverse.map(rootX * x + rootY * y), Offset(width * x, height * y))
        }
    }

    @Test fun zoomedAndClippedTileUsesFullUnclippedAxesNotViewportOrOrigin() {
        val origin = Offset(-770f, -395f)
        val endX = origin + Offset(width * 2.5f, 0f)
        val endY = origin + Offset(0f, height * 1.8f)
        val inverse = CanvasInputInverse.from(width, height, origin, endX, endY)!!
        val point = (endX - origin) * .94f + (endY - origin) * .89f
        assertPoint(inverse.map(point), Offset(width * .94f, height * .89f))
    }

    @Test fun translatedIdentityDoesNotReapplyOriginOrAppTopCrop() {
        val origin = Offset(127.5f, -63.25f)
        val inverse = CanvasInputInverse.from(width, height, origin,
            origin + Offset(width.toFloat(), 0f), origin + Offset(0f, height.toFloat()))!!
        assertPoint(inverse.map(Offset(0f, 0f)), Offset.Zero)
        assertPoint(inverse.map(Offset(100f, 250f)), Offset(100f, 250f))
    }

    @Test fun nonOrthogonalOrReflectedLayersRoundTripTwoPointerPositionsIndependently() {
        val origin = Offset(-27f, 94f)
        val right = Offset(-1.5f * width, .25f * width)
        val down = Offset(.3125f * height, 1.25f * height)
        val inverse = CanvasInputInverse.from(width, height, origin, origin + right, origin + down)!!
        for (p in listOf(Offset(.12f, .4f), Offset(.76f, .84f))) {
            assertPoint(inverse.map(right * p.x + down * p.y), Offset(p.x * width, p.y * height))
        }
    }

    @Test fun newTouchInAnExpandedHitSlopOrLetterboxMustNotSelectTheNearestAppEdge() {
        assertTrue(CanvasInputInverse.inside(0f, 0f, width, height))
        assertTrue(CanvasInputInverse.inside(width - .01f, height - .01f, width, height))
        assertFalse(CanvasInputInverse.inside(-.1f, 12f, width, height))
        assertFalse(CanvasInputInverse.inside(10f, height + .01f, width, height))
        assertFalse(CanvasInputInverse.inside(width.toFloat(), 50f, width, height))
        assertFalse(CanvasInputInverse.inside(Float.NaN, 40f, width, height))
    }

    @Test fun directAndroidViewSiblingNeverBypassesCanvasTransformOrFrozenPixels() {
        val gate = CanvasDispatchGate()
        val event = Any()
        val sibling = Any()
        assertFalse(gate.allows(event, true, false))
        assertTrue(gate.withOwner(event) {
            assertFalse(gate.allows(sibling, true, false))
            assertFalse(gate.allows(sibling, false, true))
            assertFalse(gate.allows(event, false, false))
            assertTrue(gate.allows(event, false, true))
            gate.allows(event, true, false)
        })
        assertFalse(gate.allows(event, true, false))
    }

    @Test fun nestedAndFailedDispatchNeverGrantOwnershipToALaterPointer() {
        val gate = CanvasDispatchGate()
        val first = Any()
        val next = Any()
        gate.withOwner(first) {
            runCatching { gate.withOwner(next) {
                assertFalse(gate.allows(first, true, false))
                assertTrue(gate.allows(next, true, false))
                throw IllegalStateException("aborted dispatch")
            } }
            assertFalse(gate.allows(next, true, false))
            gate.allows(first, true, false)
        }.also { assertTrue(it) }
        assertFalse(gate.allows(first, true, true))
        assertFalse(gate.allows(next, true, true))
    }

    @Test fun invalidOrCollapsedGeometryNeverInventsATopLeftTap() {
        val zero = Offset.Zero
        val line = Offset(100f, 200f)
        assertNull(CanvasInputInverse.from(0, height, zero, line, line))
        assertNull(CanvasInputInverse.from(width, height, zero, zero, line))
        assertNull(CanvasInputInverse.from(width, height, zero, line, line * 2f))
        assertNull(CanvasInputInverse.from(width, height, Offset.Unspecified, line, line))
        assertNull(CanvasInputInverse.from(width, height, zero, Offset.Infinite, line))
    }
}
