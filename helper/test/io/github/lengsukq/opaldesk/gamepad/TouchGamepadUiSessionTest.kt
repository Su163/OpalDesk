package io.github.lengsukq.opaldesk.gamepadpanel

import org.junit.Assert.*
import org.junit.Test

class TouchGamepadUiSessionTest {
    private class Port : TouchGamepadPort {
        var phase: TouchGamepadStatus = TouchGamepadStatus.Ready
        var leaves = 0
        var requests = 0
        val reports = mutableListOf<TouchGamepadState>()
        override fun status() = phase
        override fun request() { requests++; phase = TouchGamepadStatus.Waiting }
        override fun sendState(state: TouchGamepadState): Boolean { reports += state; return true }
        override fun leave() { leaves++; phase = TouchGamepadStatus.Ready }
    }

    @Test fun noInputIsSentBeforePositiveApprovalAndFirstReportIsNeutral() {
        val port = Port()
        val ui = TouchGamepadUiSession(port)
        val active = TouchGamepadStatus.Active(3)
        port.phase = active
        assertEquals(TouchGamepadStatus.Unavailable, ui.update())
        ui.send(TouchGamepadState(buttons = 1))
        assertTrue(port.reports.isEmpty())
        port.phase = TouchGamepadStatus.Ready
        ui.request()
        assertEquals(1, port.requests)
        assertEquals(TouchGamepadStatus.Waiting, ui.update())
        port.phase = active
        assertEquals(active, ui.update())
        val report = TouchGamepadState(lx = -9000, buttons = (1 shl 2) or (1 shl 5))
        ui.send(report)
        ui.close()
        assertEquals(listOf(TouchGamepadState(), report, TouchGamepadState()), port.reports)
        assertEquals(1, port.leaves)
        ui.send(report)
        assertEquals(3, port.reports.size)
    }

    @Test fun stickHasRadialDeadZoneAndClamping() {
        assertEquals(0 to 0, touchGamepadAxis(0.03f, -0.07f))
        assertEquals(32767 to 0, touchGamepadAxis(1.2f, 0f))
        assertEquals(0 to -32767, touchGamepadAxis(0f, -1f))
    }
}
