package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.external.ExternalPointerSampleGate
import io.github.lengsukq.opaldesk.external.coordinateRegion
import io.github.lengsukq.opaldesk.external.sampledPointerMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalPointerCoordinateDiagnosticsTest {
    @Test fun sampledMotionNeverMistakesAbsoluteCoordinatesForRelativeData() {
        assertEquals("absolute", sampledPointerMotion(false, 150f, 70f, 0f, 0f))
        assertEquals("relative_xy", sampledPointerMotion(true, -2f, 0f, 0f, 0f))
        assertEquals("relative_axes", sampledPointerMotion(false, 150f, 70f, 0f, -2f))
        assertEquals("relative_zero", sampledPointerMotion(true, Float.NaN, 1f, 0f, 0f))
    }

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
