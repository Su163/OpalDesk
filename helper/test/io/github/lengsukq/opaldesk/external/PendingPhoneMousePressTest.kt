package io.github.lengsukq.opaldesk.external

import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test

class PendingPhoneMousePressTest {
    private val grant = Any()
    private val geometry = PendingPhoneMousePress.Geometry(500, 500, PhoneOutputSize(1920, 1080))
    private val initial = Offset(30f, 40f)
    private val moved = Offset(80f, 90f)

    private fun press() = PendingPhoneMousePress().apply { begin(29, 1000L, 1000L, grant, geometry, initial) }

    private fun PendingPhoneMousePress.event(action: Int, device: Int = 29, down: Long = 1000L,
            buttons: Int = MotionEvent.BUTTON_PRIMARY, pos: Offset? = moved, owner: Any? = grant,
            view: PendingPhoneMousePress.Geometry = geometry, now: Long = 1040L): Boolean =
        observe(action, device, down, buttons, pos, owner, view, now)

    @Test fun actualFocusReturnsAfterDownBeforeUpAndSingleReplayKeepsOriginalAnchor() {
        val pending = press()
        assertTrue(pending.event(MotionEvent.ACTION_BUTTON_PRESS))
        assertTrue(pending.active)
        // QA: physical focus arrives at +51ms, release at +154ms.
        val accepted = pending.take(grant, geometry, 1051L)!!
        assertEquals(29, accepted.deviceId)
        assertEquals(1000L, accepted.downTime)
        assertEquals(initial, accepted.down)
        assertEquals(initial, accepted.latest)
        assertFalse(pending.active)
        assertNull(pending.take(grant, geometry, 1060L))
        pending.begin(29, 2000L, 2000L, grant, geometry, moved)
        assertEquals(2000L, pending.take(grant, geometry, 2051L)?.downTime)
    }

    @Test fun movementBeforePhoneFocusDoesNotReplaceTheDownOrigin() {
        val pending = press()
        assertTrue(pending.event(MotionEvent.ACTION_MOVE))
        val accepted = pending.take(grant, geometry, 1051L)!!
        assertEquals(initial, accepted.down)
        assertEquals(moved, accepted.latest)
    }

    @Test fun physicalReleaseOrCancellationBeforeFocusCannotBecomeClick() {
        for (action in listOf(MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_BUTTON_RELEASE)) {
            val pending = press()
            assertFalse(pending.event(action, buttons = 0))
            assertNull(pending.take(grant, geometry, 1051L))
        }
    }

    @Test fun changedDeviceOrButtonChordAndReusedDownTimeCannotReplay() {
        val another = press()
        assertFalse(another.event(MotionEvent.ACTION_MOVE, device = 30))
        assertFalse(another.active)
        val chord = press()
        assertFalse(chord.event(MotionEvent.ACTION_BUTTON_PRESS,
            buttons = MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY))
        assertFalse(chord.active)
        val stale = press()
        assertFalse(stale.event(MotionEvent.ACTION_MOVE, down = 1050L))
        assertFalse(stale.active)
    }

    @Test fun lossOfAuthorityObscuredOrOutOfBoundsAndResizeDropPending() {
        assertNull(press().take(Any(), geometry, 1051L))
        assertNull(press().take(null, geometry, 1051L))
        assertNull(press().take(grant, geometry.copy(width = 499), 1051L))
        val outside = press()
        assertFalse(outside.event(MotionEvent.ACTION_MOVE, pos = null))
        assertFalse(outside.active)
        assertNull(press().take(grant, geometry, 1301L))
    }

    @Test fun waitWindowStartsAtActualDownNotAtLateDeliveryAndFreshDownCanRecover() {
        val pending = PendingPhoneMousePress()
        assertFalse(pending.begin(29,1000L,1301L,grant,geometry,initial))
        assertFalse(pending.begin(29,1500L,1400L,grant,geometry,initial))
        assertFalse(pending.begin(29,1000L,1100L,grant,geometry,initial,eventTime = 1200L))
        assertTrue(pending.begin(29,1000L,1250L,grant,geometry,initial,eventTime = 1001L))
        pending.expire(1301L)
        assertFalse(pending.active)
        assertTrue(pending.begin(29,1400L,1400L,grant,geometry,moved))
        assertEquals(1400L,pending.take(grant,geometry,1451L)?.downTime)
    }

    @Test fun deviceRemovalOrSurfaceExitInvalidatesThePendingPress() {
        val matching = press()
        matching.clearDevice(29)
        assertFalse(matching.active)
        val unrelated = press()
        unrelated.clearDevice(30)
        assertTrue(unrelated.active)
        unrelated.clear()
        assertNull(unrelated.take(grant, geometry, 1051L))
    }
}
