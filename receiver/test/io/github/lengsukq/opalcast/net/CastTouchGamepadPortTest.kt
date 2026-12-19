package io.github.lengsukq.opalcast.net

import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadState
import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadStatus
import org.junit.Assert.*
import org.junit.Test

class CastTouchGamepadPortTest {
    private data class Wire(val type: Int, val flags: Int, val data: ByteArray)

    @Test fun onlyAuthenticatedMatchingProbeAndExplicitRequestCanActivate() {
        val writes = mutableListOf<Wire>()
        val port = CastTouchGamepadPort(clock = { 2000L }) { type, flags, data ->
            writes += Wire(type, flags, data)
            true
        }
        port.request()
        assertTrue(writes.isEmpty())
        port.setTrusted(true)
        assertEquals(TouchGamepadStatus.Unavailable, port.status())
        val probe = writes.single()
        assertEquals(OpalCastWireCodec.TYPE_PING, probe.type)
        assertEquals(0x10, probe.flags)
        port.onPong(0x40, probe.data) // UDP fence is not a gamepad capability.
        assertEquals(TouchGamepadStatus.Unavailable, port.status())
        port.onPong(0x10, ByteArray(7))
        assertEquals(TouchGamepadStatus.Unavailable, port.status())
        port.onPong(0, probe.data)
        assertEquals(TouchGamepadStatus.Unavailable, port.status())
        port.onPong(0x10, probe.data)
        assertEquals(TouchGamepadStatus.Ready, port.status())

        port.onControl(byteArrayOf(1, 2, 2))
        assertFalse(port.sendState(TouchGamepadState(buttons = 1)))
        port.request()
        assertEquals(TouchGamepadStatus.Waiting, port.status())
        assertArrayEquals(byteArrayOf(1, 1), writes.last().data)
        port.onControl(byteArrayOf(1, 2, 2))
        assertEquals(TouchGamepadStatus.Active(2), port.status())

        assertTrue(port.sendState(TouchGamepadState()))
        assertEquals(0x37, writes.last().type)
        assertEquals(1, writes.last().data[0].toInt())
        port.leave()
        assertArrayEquals(byteArrayOf(1, 2), writes.last().data)
        assertFalse(port.sendState(TouchGamepadState(buttons = 4)))
        port.onControl(byteArrayOf(1, 2, 2))
        assertEquals(TouchGamepadStatus.Unavailable, port.status())
    }

    @Test fun reportUsesV1LittleEndianAndMasksReservedBits() {
        val state = TouchGamepadState(buttons = -1, lx = -40000, ly = 42, rx = 40000, ry = -43, lt = -1, rt = 999)
        assertArrayEquals(byteArrayOf(4, 3, 2, 1, -1, 63, 1, -128, 42, 0, -1, 127, -43, -1, 0, -1),
            state.encoded(0x01020304))
    }
}
