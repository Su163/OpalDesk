package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopMouseCancelContactTest {
    private val contact = WindowContactSequence.Contact(100L, 7, 0x2002)

    @Test fun usesOriginalTargetOnlyOnce() {
        val pending = DesktopMouseCancelContact<String>()
        pending.begin(contact, "original window")
        assertEquals("original window", pending.take(contact))
        assertNull(pending.take(contact))
    }

    @Test fun ignoresAStaleContactWithoutClearingTheCurrentOne() {
        val pending = DesktopMouseCancelContact<String>()
        pending.begin(contact, "current window")
        assertNull(pending.take(contact.copy(downTime = 99L)))
        assertNull(pending.take(contact.copy(deviceId = 8)))
        assertNull(pending.take(contact.copy(source = 0x1002)))
        assertEquals("current window", pending.take(contact))
    }

    @Test fun wrongChildCannotRetireTheOriginalHostFallback() {
        val pending = DesktopMouseCancelContact<String>()
        pending.begin(contact, "admitted target")
        assertNull(pending.take(contact) { it == "wrong child target" })
        assertEquals("admitted target", pending.take(contact))
    }

    @Test fun aNewDownOrNormalTerminalPreventsReplayingTheOldCancel() {
        val pending = DesktopMouseCancelContact<String>()
        pending.begin(contact, "retired window")
        pending.clear()
        assertNull(pending.take(contact))
        pending.begin(contact, "already delivered")
        assertEquals("already delivered", pending.take(contact))
        assertNull(pending.take(contact))
    }
}
