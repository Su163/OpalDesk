package io.github.lengsukq.opaldesk.cast

import io.github.lengsukq.opaldesk.window.CastDockEdge
import org.junit.Assert.*
import org.junit.Test

class PeerHandlePresentationTest {
    @Test fun onlyAnIdleUnengagedHandleCanDim() {
        assertTrue(peerHandleCanFade(true, false, false, false))
        assertFalse(peerHandleCanFade(false, false, false, false))
        assertFalse(peerHandleCanFade(true, true, false, false))
        assertFalse(peerHandleCanFade(true, false, true, false))
        assertFalse(peerHandleCanFade(true, false, false, true))
    }

    @Test fun allDockEdgesHaveDistinctLabelsAndFloatingDoesNotAdvertiseAnEdge() {
        assertNull(peerHandleEdgeLabel(null))
        assertEquals(CastDockEdge.entries.size, CastDockEdge.entries.mapNotNull(::peerHandleEdgeLabel).toSet().size)
    }
}
