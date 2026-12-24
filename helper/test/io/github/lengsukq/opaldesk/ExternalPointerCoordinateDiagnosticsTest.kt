package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.external.ExternalPointerSampleGate
import io.github.lengsukq.opaldesk.external.coordinateRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalPointerCoordinateDiagnosticsTest {
    @Test
    fun diagnosticSamplesThrottleMotionAndEdgesIndependently() {
        val gate = ExternalPointerSampleGate()
        assertTrue(gate.allow(true, 0))
        assertTrue(gate.allow(false, 1))
        assertFalse(gate.allow(true, 2999))
        assertFalse(gate.allow(false, 3000))
        assertTrue(gate.allow(true, 3000))
        assertTrue(gate.allow(false, 3001))
    }

    @Test
    fun regionProvidesCoarseSpaceWithoutRawCoordinates() {
        assertEquals("low", coordinateRegion(10f, 900))
        assertEquals("middle", coordinateRegion(400f, 900))
        assertEquals("high", coordinateRegion(890f, 900))
        assertEquals("outside", coordinateRegion(900f, 900))
        assertEquals("outside", coordinateRegion(-1f, 900))
        assertEquals("unknown", coordinateRegion(Float.NaN, 900))
        assertEquals("unknown", coordinateRegion(0f, 0))
    }
}
