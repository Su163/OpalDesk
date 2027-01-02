package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.diagnostics.AnrExitDiagnostics
import io.github.lengsukq.opaldesk.diagnostics.AnrExitSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnrExitCorrelationTest {
    private val older = AnrExitSnapshot("broadcast_timeout", "foreground", 100, "", 500, 100, 100, "")
    private val newer = older.copy(timestampMs = 700, category = "input_timeout_no_focus")
    private val exits = listOf(newer, older)

    @Test fun aBackfilledEventGetsItsOwnExitNotTheMostRecentOne() {
        assertEquals(older, AnrExitDiagnostics.matchReportedExit("HistoricalAppExitInfo", 500, exits))
        assertEquals(newer, AnrExitDiagnostics.matchReportedExit("AppExitInfo", 700, exits))
    }

    @Test fun liveUnknownOrAmbiguousEventsRemainUnattributed() {
        assertNull(AnrExitDiagnostics.matchReportedExit("ANR", 500, exits))
        assertNull(AnrExitDiagnostics.matchReportedExit("AppExitInfo", null, exits))
        assertNull(AnrExitDiagnostics.matchReportedExit("AppExitInfo", 499, exits))
        assertNull(AnrExitDiagnostics.matchReportedExit("AppExitInfo", 500, listOf(older, older.copy(processScope = "other"))))
    }
}
