package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.DaemonVersionState
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class HostScreenBroadcastTest {
    @Test
    fun onlySameConnectedCompatibleBlackoutCanSubmitBroadcastHint() {
        val current = DaemonStatus(connected = true, protocolVersion = BridgeProtocol.PROTOCOL_VERSION,
            hostScreenOff = true)
        assertTrue(canReconcileHostScreenBroadcast(true, current))
        assertFalse(canReconcileHostScreenBroadcast(false, current))
        assertFalse(canReconcileHostScreenBroadcast(true, current.copy(connected = false)))
        assertFalse(canReconcileHostScreenBroadcast(true, current.copy(protocolVersion = 0)))
        assertFalse(canReconcileHostScreenBroadcast(true, current.copy(versionState = DaemonVersionState.RESTART_REQUIRED)))
        assertFalse(canReconcileHostScreenBroadcast(true, current.copy(hostScreenOff = false)))
    }
}
