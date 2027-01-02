package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.diagnostics.BootSessionEvidence
import io.github.lengsukq.opaldesk.diagnostics.DiagnosticEnvironmentSnapshot
import io.github.lengsukq.opaldesk.diagnostics.OpalLogFilter
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BootSessionEvidenceTest {
    @Test fun installProcessRestartActualBootAndCounterResetAreDistinct() {
        val first = BootSessionEvidence.compare(null, 9)
        assertEquals("no_baseline", first.transition)
        val restart = BootSessionEvidence.compare(first.current, 9)
        assertEquals("same", restart.transition)
        assertFalse(restart.current!!.sawEarlierBoot)
        val boot = BootSessionEvidence.compare(first.current, 10)
        assertEquals("advanced", boot.transition)
        assertTrue(BootSessionEvidence.compare(boot.current, 10).current!!.sawEarlierBoot)
        val reset = BootSessionEvidence.compare(boot.current, 2)
        assertEquals("counter_reset", reset.transition)
        assertFalse(reset.current!!.sawEarlierBoot)
        assertNull(BootSessionEvidence.compare(first.current, -1).current)
    }

    @Test fun manualReportKeepsBootEvidenceEvenAfterTheLogRingIsCleared() {
        val env = DiagnosticEnvironmentSnapshot(bootSessionSummary = "sinceLastAppStart=advanced sawEarlierBoot=true")
        val report = OpalLogFilter.buildDiagnosticReport("1", "test", DaemonStatus(), CompositorScene(),
            RemoteStreamStatus(), emptyList(), "", "now", env)
        assertTrue(report.contains("系统启动观察: sinceLastAppStart=advanced sawEarlierBoot=true"))
    }
}
