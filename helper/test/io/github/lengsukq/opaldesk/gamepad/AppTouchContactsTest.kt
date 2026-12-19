package io.github.lengsukq.opaldesk.gamepad

import android.view.MotionEvent
import junit.framework.TestCase.*

class AppTouchContactsTest {
    @org.junit.Test fun stickThenButtonUsesOneDownTimeAndPreservesTheRemainingPointer() {
        val contacts = AppTouchContacts()
        val center = .2f to .5f
        val buttonAt = .8f to .7f
        val down = contacts.start("stick", true, center, 101)!!
        assertEquals(MotionEvent.ACTION_DOWN, down.action)
        assertEquals(listOf(0), down.points.map { it.id })
        val second = contacts.start(PadButton.A, false, buttonAt, 102)!!
        assertEquals(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), second.action)
        assertEquals(101L, second.downTime)
        assertNull(contacts.start(PadButton.B, false, center, 103))
        val moved = contacts.move("stick", .3f to .5f)!!
        assertEquals(listOf(.3f to .5f, buttonAt), moved.points.map { it.point })
        val lifted = contacts.end(PadButton.A)!!
        assertEquals(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), lifted.action)
        assertEquals(listOf(0, 1), lifted.points.map { it.id })
        val cancel = contacts.cancel()!!
        assertEquals(MotionEvent.ACTION_CANCEL, cancel.action)
        assertEquals(101L, cancel.downTime)
        assertEquals(listOf(0), cancel.points.map { it.id })
        assertNull(contacts.cancel())
    }

    @org.junit.Test fun buttonThenStickCanLiftAtIndexZeroAndBothContactsCanCancel() {
        val contacts = AppTouchContacts()
        val p = .5f to .5f
        contacts.start(PadButton.A, false, p, 12)
        contacts.start("stick", true, p, 13)
        assertEquals(listOf(1, 0), contacts.cancel()!!.points.map { it.id })
        contacts.start(PadButton.A, false, p, 14)
        contacts.start("stick", true, p, 15)
        val up = contacts.end(PadButton.A)!!
        assertEquals(MotionEvent.ACTION_POINTER_UP, up.action)
        assertEquals(listOf(1, 0), up.points.map { it.id })
        val last = contacts.end("stick")!!
        assertEquals(MotionEvent.ACTION_UP, last.action)
        assertEquals(14L, last.downTime)
        assertFalse(contacts.isActive)
    }
}
