package io.github.lengsukq.opaldesk.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class DaemonStatusTailTest {
    @Test fun oldDaemonWithoutTailIsUnknownAndDoesNotRead() {
        assertEquals(BridgeProtocol.MouseRouteReason.UNKNOWN, readMouseRouteReasonTail(0) { error("must not read") })
    }

    @Test fun newDaemonTailReadsOneStableCode() {
        var calls = 0
        val code = readMouseRouteReasonTail(Int.SIZE_BYTES) {
            calls++
            BridgeProtocol.MouseRouteReason.COMPOSITE_SHUNT_ACTIVE
        }
        assertEquals(BridgeProtocol.MouseRouteReason.COMPOSITE_SHUNT_ACTIVE, code)
        assertEquals(1, calls)
    }
}
