package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.diagnostics.DiagnosticSanitizer
import io.github.lengsukq.opaldesk.diagnostics.OpalLogEntry
import io.github.lengsukq.opaldesk.diagnostics.OpalLogLevel
import io.github.lengsukq.opaldesk.diagnostics.StabilityChannel
import io.github.lengsukq.opaldesk.diagnostics.StabilityRateGate
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import org.junit.Assert.*
import org.junit.Test

class StabilityEvidenceTest {
    @Test fun surfaceChurnCannotConsumeFocusBudget() {
        val gate = StabilityRateGate()
        repeat(StabilityChannel.SURFACE.burst) { assertEquals(0, gate.take(StabilityChannel.SURFACE, 100L)) }
        repeat(400) { assertNull(gate.take(StabilityChannel.SURFACE, 101L)) }
        repeat(StabilityChannel.HOST.burst) { assertEquals(0, gate.take(StabilityChannel.HOST, 102L)) }
        assertNull(gate.take(StabilityChannel.HOST, 999L))
        assertEquals(400, gate.take(StabilityChannel.SURFACE, 1000L))
        assertEquals(1, gate.take(StabilityChannel.HOST, 1000L))
        assertEquals(0, gate.take(StabilityChannel.HOST, 1001L))
    }

    @Test fun olderConcurrentClockReadCannotRefillNewerWindow() {
        val gate = StabilityRateGate()
        repeat(StabilityChannel.SURFACE.burst) { assertEquals(0, gate.take(StabilityChannel.SURFACE, 1001L)) }
        assertNull(gate.take(StabilityChannel.SURFACE, 999L))
        assertNull(gate.take(StabilityChannel.SURFACE, 1002L))
        assertEquals(2, gate.take(StabilityChannel.SURFACE, 2000L))
    }

    private fun transition(index: Int) =
        OpalLogEntry(index.toLong(), index.toLong(), "09:20:00.000", OpalLogLevel.INFO, "StabilityDiag",
            "run=test t=$index source=TEXTURE phase=FIRST_FRAME display=4 wid=1 holder=3 thread=main elapsed=-1 queue=-1 result=UNKNOWN omitted=0")
    private fun power() = "09:00:00.000 I/ScreenPower: request on=false"
    @Test fun boundedDiskPreservesBothStabilityAndPowerDuringOrdinaryFlood() {
        val records = (1..96).map { transition(it).formatLine() }
        val noise = List(420) { "09:21:00.000 I/Other: $it " + "界".repeat(400) }
        val kept = DiagnosticSanitizer.selectHelperTailPreservingPower(listOf(power()) + records + noise, 350, 192 * 1024)
        assertTrue(power() in kept)
        assertTrue(records.last() in kept)
        assertTrue(noise.last() in kept)
        assertEquals(64, kept.count { "/StabilityDiag:" in it })
        assertTrue(kept.size <= 350)
        assertTrue(kept.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 } <= 192 * 1024)
    }

    @Test fun manualReportPrefersLatestReservedTransitionsAndDoesNotDuplicate() {
        val ordinary = (1..128).map(::transition)
        val normal = (1..200).map { n ->
            OpalLogEntry(n.toLong(), n.toLong(), "09:19:00.000", OpalLogLevel.INFO, "Ordinary", "normal-$n")
        }
        val reserved = ordinary.takeLast(64)
        val report = DiagnosticSanitizer.buildSanitizedReportText(
            appVersion = "fixture", deviceSummary = "fixture", reporterName = "", problemDescription = "",
            status = DaemonStatus(), scene = CompositorScene(), remote = RemoteStreamStatus(),
            helperEntries = normal + ordinary, daemonLogText = "", generatedAtText = "now",
            displayDiagnosticEntries = reserved,
        )
        val newest = ordinary.last().formatLine()
        assertTrue("Display stability transitions" in report)
        assertEquals(report.indexOf(newest), report.lastIndexOf(newest))
        assertTrue(newest in report)
        assertFalse(ordinary.first().formatLine() in report)
        assertEquals(64, report.lineSequence().count { "/StabilityDiag:" in it })
        assertEquals(200, report.lineSequence().count { "/Ordinary:" in it })
    }
}
