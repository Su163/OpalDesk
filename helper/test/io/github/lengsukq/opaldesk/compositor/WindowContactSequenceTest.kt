package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.*
import org.junit.Test

class WindowContactSequenceTest {
    private val first = WindowContactSequence.Target(10, "display-a", 42)
    private fun contact(time: Long) = WindowContactSequence.Contact(time, 5, 0x2002)

    @Test fun firstLiveClickAndDragKeepTheirSequence() {
        val state = WindowContactSequence()
        state.begin(contact(100L), first)
        assertTrue(state.accepts(contact(100L), first))
        assertTrue(state.accepts(contact(100L), first))
        state.finish()
        assertFalse(state.accepts(contact(100L), first))
        state.begin(contact(200L), first)
        assertTrue(state.accepts(contact(200L), first))
    }

    @Test fun restoreNeverReceivesOrphanRelease() {
        val state = WindowContactSequence()
        state.begin(contact(100L), null)
        assertFalse(state.accepts(contact(100L), first))
        state.begin(contact(200L), first)
        assertTrue(state.accepts(contact(200L), first))
    }

    @Test fun staleOrReplacedContactCannotCrossDisplayOrTask() {
        val state = WindowContactSequence()
        state.begin(contact(100L), first)
        assertFalse(state.accepts(contact(101L), first))
        assertFalse(state.accepts(contact(100L), first.copy(displayId = 11)))
        assertFalse(state.accepts(contact(100L), first.copy(uniqueId = "display-b")))
        assertFalse(state.accepts(contact(100L), first.copy(taskId = 43)))
        assertFalse(state.accepts(contact(100L), null))
    }
    @Test fun staleReleaseCannotDiscardCurrentContact() {
        val state = WindowContactSequence()
        val current = contact(200L)
        state.begin(current, first)
        assertFalse(state.accepts(contact(100L), first))
        assertFalse(state.accepts(current.copy(deviceId = 11), first))
        assertFalse(state.accepts(current.copy(source = 0x1002), first))
        assertTrue(state.accepts(current, first))
        assertFalse(state.accepts(current, first.copy(taskId = 99)))
        assertFalse(state.accepts(current, first))
    }

}
