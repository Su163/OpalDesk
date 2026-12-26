package io.github.lengsukq.opaldesk.diagnostics

import org.junit.Assert.*
import org.junit.Test

class LogRestoreEpochTest {
    @Test fun aQueuedOldReadCannotMergeAnyEntriesAfterExplicitClear() {
        val epoch = LogRestoreEpoch()
        val queuedRead = epoch.capture()
        val entries = mutableListOf("old-power", "old-display")
        epoch.invalidate()
        entries.clear()
        entries.add("new-power")
        assertFalse(epoch.commit(queuedRead) { entries.add("stale-power"); entries.add("stale-display") })
        assertEquals(listOf("new-power"), entries)
        assertTrue(epoch.commit(epoch.capture()) { entries.add("new-disk-tail") })
        assertEquals(listOf("new-power", "new-disk-tail"), entries)
    }
}
