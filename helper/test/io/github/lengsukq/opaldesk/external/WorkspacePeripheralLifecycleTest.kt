package io.github.lengsukq.opaldesk.external

import android.view.MotionEvent
import io.github.lengsukq.opaldesk.input.KeySequenceId
import org.junit.Assert.*
import org.junit.Test

class WorkspacePeripheralLifecycleTest {
    @Test fun rejectedDownSuppressesTailsAndFreshDownWorks() {
        val gate = AirMouseContactAdmission(scoped = true)
        assertTrue(gate.allows(MotionEvent.ACTION_DOWN))
        assertTrue(gate.complete(MotionEvent.ACTION_DOWN, false))
        assertFalse(gate.allows(MotionEvent.ACTION_MOVE))
        assertFalse(gate.allows(MotionEvent.ACTION_UP))
        assertTrue(gate.allows(MotionEvent.ACTION_CANCEL))
        assertFalse(gate.complete(MotionEvent.ACTION_CANCEL, false))
        assertTrue(gate.allows(MotionEvent.ACTION_DOWN))
        assertFalse(gate.complete(MotionEvent.ACTION_DOWN, true))
        assertTrue(gate.allows(MotionEvent.ACTION_MOVE))
        assertTrue(gate.allows(MotionEvent.ACTION_UP))
        assertFalse(gate.complete(MotionEvent.ACTION_UP, true))
        assertFalse(gate.allows(MotionEvent.ACTION_MOVE))
    }

    @Test fun lostContactCancelsBeforePendingIndependentDown() {
        val queue = AirMousePacketQueue()
        val gate = AirMouseContactAdmission(scoped = true)
        gate.complete(MotionEvent.ACTION_DOWN, true)
        val failed = AirMousePacket(MotionEvent.ACTION_MOVE, 5f, 6f)
        assertTrue(gate.complete(failed.action, false))
        queue.offer(AirMousePacket(MotionEvent.ACTION_UP, 5f, 6f))
        queue.offer(AirMousePacket(MotionEvent.ACTION_DOWN, 8f, 9f))
        queue.cancelBeforePending(failed)
        assertEquals(MotionEvent.ACTION_CANCEL, queue.poll()!!.action)
        assertFalse(gate.allows(queue.poll()!!.action))
        assertTrue(gate.allows(queue.poll()!!.action))
        gate.complete(MotionEvent.ACTION_DOWN, true)
        assertTrue(gate.allows(MotionEvent.ACTION_MOVE))
    }

    @Test fun legacyAirMouseTailsStillReachOriginalContractAndRejectionIsReported() {
        val gate = AirMouseContactAdmission(scoped = false)
        assertTrue(gate.allows(MotionEvent.ACTION_UP))
        assertTrue(gate.complete(MotionEvent.ACTION_DOWN, false))
        assertTrue(gate.allows(MotionEvent.ACTION_MOVE))
    }

    @Test fun standbyOrRevokeDiscardsContact() {
        val gate = AirMouseContactAdmission(scoped = true)
        gate.complete(MotionEvent.ACTION_DOWN, true)
        gate.reset()
        assertFalse(gate.allows(MotionEvent.ACTION_MOVE))
        assertFalse(gate.allows(MotionEvent.ACTION_UP))
        assertTrue(gate.allows(MotionEvent.ACTION_DOWN))
    }

    @Test fun releasedOrReplacedGrantStandbyAndLockedScreenCannotAdmitNewEvents() {
        data class Grant(val displayId: Int)
        val bound = Grant(7)
        fun allows(current: Any? = bound, visible: Boolean = true, listening: Boolean = true,
                   follows: Boolean = true, unlocked: Boolean = true) =
            workspaceGrantAllows(bound,current,visible,listening,follows,unlocked)
        assertTrue(allows())
        assertFalse(allows(current = Grant(7))) // Equal display id is not the same authority.
        assertFalse(allows(current = null)) // Released/standby renderer has no active grant.
        assertFalse(allows(visible = false))
        assertFalse(allows(listening = false))
        assertFalse(allows(follows = false))
        assertFalse(allows(unlocked = false))
    }

    @Test fun unplugClearsOnlyOwningMouseAndReusedIdNeedsNewDownTime() {
        val mouse = WorkspaceMouseContact()
        mouse.begin(9, 110)
        assertFalse(mouse.permits(10))
        assertFalse(mouse.clearDevice(10))
        assertTrue(mouse.matches(9, 110))
        assertTrue(mouse.clearDevice(9))
        assertFalse(mouse.active)
        assertTrue(mouse.permits(10))
        mouse.begin(9, 220)
        assertFalse(mouse.matches(9, 110))
        assertTrue(mouse.matches(9, 220))
    }

    @Test fun keyboardUnplugDrainsOnlyMatchingDeviceAndRequiresFreshDown() {
        val keys = WorkspaceHeldKeys<String>()
        val a = KeySequenceId(9, 29, 30)
        val b = KeySequenceId(9, 30, 48)
        val other = KeySequenceId(10, 29, 30)
        keys.remember(a, 20, "a")
        keys.remember(b, 21, "b")
        keys.remember(other, 22, "other")
        assertEquals(setOf("a", "b"), keys.drain(9).toSet())
        assertFalse(keys.matches(a, 20))
        assertTrue(keys.matches(other, 22))
        keys.remember(a, 30, "new")
        assertNull(keys.value(a, 20))
        assertEquals("new", keys.value(a, 30))
        assertEquals(setOf("new", "other"), keys.drain().toSet())
        assertFalse(keys.matches(other, 22))
    }
}
