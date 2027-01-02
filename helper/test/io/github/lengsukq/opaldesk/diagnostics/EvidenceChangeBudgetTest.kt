package io.github.lengsukq.opaldesk.diagnostics

import org.junit.Assert.*
import org.junit.Test

class EvidenceChangeBudgetTest {
    @Test fun collapsesStableSamplesAndKeepsLastObservedChangeAfterBurst() {
        val journal = EvidenceChangeBudget()
        assertEquals(0, journal.record("wifi", 0L))
        assertNull(journal.record("wifi", 10L))
        assertEquals(0, journal.record("cell", 20L))
        assertEquals(0, journal.record("none", 30L))
        assertEquals(0, journal.record("cell", 40L))
        assertNull(journal.record("wifi", 50L))
        assertEquals(1, journal.record("wifi", 15_000L))
        assertNull(journal.record("wifi", 30_000L))
    }
}
