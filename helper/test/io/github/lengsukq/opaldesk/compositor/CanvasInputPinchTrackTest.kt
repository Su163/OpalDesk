package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasInputPinchTrackTest {
    private val v = CanvasViewport(0f, 0f, 1200f, 800f)
    private val c = CanvasCamera(80f, -40f, .85f)
    private val s = CanvasTouchStream(7, 44881L)
    private val a = Offset(300f, 150f)
    private val b = Offset(420f, 210f)
    private val pair = CanvasPinchPair.of(4, a, 6, b)!!

    @Test fun nativeTargetIsCancelledOnlyOnceAndOnlyForTheObservedDown() {
        val t = CanvasPinchTrack()
        assertFalse(t.take(s, pair))
        t.down(s, false)
        assertFalse(t.take(s, pair))
        t.down(s, true)
        assertFalse(t.take(CanvasTouchStream(7, 44882L), pair))
        assertFalse(t.take(CanvasTouchStream(8, 44881L), pair))
        assertTrue(t.take(s, pair))
        assertFalse(t.take(s, pair))
        t.end(CanvasTouchStream(17, 44881L))
        assertEquals(s, t.claim)
        t.end(s)
        assertNull(t.claim)
        assertFalse(t.take(s, pair))
    }

    @Test fun bothFingersMustStartInsideTheUnobscuredCanvasToCancelAnApp() {
        val inside: (Offset) -> Boolean = { it.x >= 100f }
        assertNotNull(CanvasPinchPair.of(4, a, 6, b, inside))
        assertNull(CanvasPinchPair.of(4, a, 6, Offset(50f, 10f), inside))
        assertNull(CanvasPinchPair.of(4, Offset(50f, 10f), 6, b, inside))
    }

    @Test fun twoFingersMaintainTheSameWorldAnchorDuringZoomAndTranslation() {
        val t = CanvasPinchTrack()
        t.down(s, true)
        assertTrue(t.take(s, pair))
        val moved = CanvasPinchPair.of(6, Offset(660f, 420f), 4, Offset(420f, 300f))!!
        val n = t.move(moved, c, v, 8f, .06f)!!
        assertEquals(c.zoom * 2f, n.zoom, .0001f)
        val world = CanvasGeometry.screenToWorld(pair.center, c, v)
        val cursor = CanvasGeometry.worldToScreen(world, n, v)
        assertEquals(moved.center.x, cursor.x, .001f)
        assertEquals(moved.center.y, cursor.y, .001f)
    }

    @Test fun thirdFingerOrNewPairRebasesRatherThanJumpingOrReturningToApp() {
        val t = CanvasPinchTrack()
        t.down(s, true)
        t.take(s, pair)
        assertNull(t.move(null, c, v, 8f, .06f))
        val replacement = CanvasPinchPair.of(4, a, 9, Offset(33f, 77f))!!
        assertNull(t.move(replacement, c, v, 8f, .06f))
        assertNotNull(t.move(replacement, c, v, 8f, .06f))
        t.rebase(null)
        assertNull(t.move(pair, c, v, 8f, .06f))
        assertEquals(s, t.claim)
    }

    @Test fun switchedIdsAndDegenerateSpansNeverMoveOrCorruptCamera() {
        assertNull(CanvasPinchPair.of(1, a, 1, b))
        assertNull(CanvasPinchPair.of(1, Offset(Float.NaN, 0f), 2, b))
        val t = CanvasPinchTrack()
        t.down(s, true)
        t.take(s, pair)
        val short = CanvasPinchPair.of(4, a, 6, a + Offset(1f, 0f))
        assertNull(t.move(short, c, v, 8f, .06f))
        assertNull(t.move(pair, c, v, 8f, .06f))
        assertNull(t.move(CanvasPinchPair.of(0, a, 6, b), c, v, 8f, .06f))
    }

    @Test fun rootsAreIsolatedAndStaleDisposalCannotUnregisterReplacement() {
        class Handler(val claim: CanvasTouchStream?)
        val owners = CanvasInputOwners<Any, Handler> { it.claim }
        val phone = Any(); val external = Any()
        val old = Handler(s); val fresh = Handler(null); val other = Handler(null)
        owners.install(phone, old); owners.install(external, other)
        owners.install(phone, fresh); owners.remove(phone, old)
        assertSame(fresh, owners[phone])
        assertSame(other, owners[external])
        assertFalse(owners.drain(external, s.deviceId, s.downTime, false, false))
        assertFalse(owners.drain(phone, s.deviceId + 1, s.downTime, false, false))
        assertTrue(owners.drain(phone, s.deviceId, s.downTime, false, false))
        assertTrue(owners.drain(phone, s.deviceId, s.downTime, false, true))
        assertFalse(owners.drain(phone, s.deviceId, s.downTime, false, true))
    }

    @Test fun newPhysicalDownCanRecoverEvenIfAndroidNeverDeliveredTheOldUp() {
        val owners = CanvasInputOwners<Any, CanvasTouchStream> { it }
        val aRoot = Any()
        owners.install(aRoot, s)
        owners.remove(aRoot, s)
        assertFalse(owners.drain(aRoot, s.deviceId, s.downTime + 1, true, false))
        assertFalse(owners.drain(aRoot, s.deviceId, s.downTime, false, true))
    }
}
