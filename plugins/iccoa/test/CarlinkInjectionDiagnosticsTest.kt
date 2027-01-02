package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkInjectionDiagnosticsTest {
    @Test fun onlyAggregatedRouteAcceptanceAndFailureAreReported() {
        val d = CarlinkInjectionDiagnostics()
        assertNull(d.summary())
        d.record(0,true); d.record(1,false); d.record(3,true)
        d.record(2,false); d.record(5,true); d.skipped(); d.invalid()
        assertEquals("OPALDESK_ICCOA_INPUT_RESULT d1 dr0 u0 ur1 c1 cr0 m1 mr1 skip1 invalid1",d.summary())
        assertNull(d.summary())
        d.record(1,true)
        assertEquals("OPALDESK_ICCOA_INPUT_RESULT d1 dr0 u1 ur1 c1 cr0 m1 mr1 skip1 invalid1",d.summary())
    }
}
