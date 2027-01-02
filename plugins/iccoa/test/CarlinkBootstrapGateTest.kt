package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkBootstrapGateTest {
    @Test fun onlyUnsubmittedTableCanRebuildAndNoDuplicateOffer() {
        val gate = CarlinkBootstrapGate()
        assertFalse(gate.acceptOffer())
        assertEquals(CarlinkBootstrapGate.OnChange.REBUILD, gate.changed())
        assertTrue(gate.submit())
        assertTrue(gate.submitted())
        assertEquals(CarlinkBootstrapGate.OnChange.STOP, gate.changed())
        assertFalse(gate.submit())
        assertFalse(gate.acceptOffer())
        val completed = CarlinkBootstrapGate()
        assertTrue(completed.submit())
        assertTrue(completed.acceptOffer())
        assertTrue(completed.received())
        assertEquals(CarlinkBootstrapGate.OnChange.NETWORK_OWNED, completed.changed())
        assertFalse(completed.acceptOffer())
        assertFalse(completed.submit())
    }
}
