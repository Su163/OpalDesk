package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneTabSwitchTest {
    private val a = tabEntry("app.a")
    private val b = tabEntry("app.b")
    private val c = tabEntry("app.c")
    private val d = tabEntry("app.d")
    private val e = tabEntry("app.e")

    private fun primaryGroup(vararg entries: PaneTabEntry, selected: PaneTabEntry?) =
        PaneTabGroup(entries.toList(), selected?.key)

    private fun assertAccepted(change: PaneTabChange): PaneTabState {
        assertNull("unexpected refusal ${change.refusal}", change.refusal)
        assertTrue(change.accepted)
        assertTrue(change.effects.isEmpty())
        assertTrue(change.state.violations().toString(), change.state.isValid)
        return change.state
    }

    private fun assertRefused(change: PaneTabChange, reason: PaneTabRefusal, before: PaneTabState) {
        assertEquals(reason, change.refusal)
        assertSame(before, change.state)
        assertTrue(change.effects.isEmpty())
    }

    @Test
    fun requestSwitchRecordsIntentButLeavesSelectionCommittedToTheOldTab() {
        val base = PaneTabState(primary = primaryGroup(a, b, selected = a))
        val pending = assertAccepted(base.requestSwitch(PaneTabSlot.PRIMARY, b.key))
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key), pending.pendingSwitch)
        assertEquals(a.key, pending.primary.selectedKey)
        assertEquals(listOf(a), pending.selectedEntries)
        assertEquals(2L, pending.nextSwitchId)
        assertEquals(base.allEntries, pending.allEntries)
    }

    @Test
    fun commitSwitchOnlyAppliesTheLatestRequest() {
        var state = PaneTabState(primary = primaryGroup(a, b, c, selected = a))
        state = assertAccepted(state.requestSwitch(PaneTabSlot.PRIMARY, b.key))
        state = assertAccepted(state.requestSwitch(PaneTabSlot.PRIMARY, c.key))
        assertEquals(PaneTabPendingSwitch(2L, PaneTabSlot.PRIMARY, c.key), state.pendingSwitch)
        assertEquals(a.key, state.primary.selectedKey)

        assertRefused(state.commitSwitch(1L), PaneTabRefusal.STALE_SWITCH, state)
        val committed = assertAccepted(state.commitSwitch(2L))
        assertEquals(c.key, committed.primary.selectedKey)
        assertNull(committed.pendingSwitch)
        assertEquals(3L, committed.nextSwitchId)
        assertEquals(PaneTabRefusal.NO_PENDING_SWITCH, committed.commitSwitch(1L).refusal)
        assertEquals(c.key, committed.primary.selectedKey)
    }

    @Test
    fun cancelSwitchLeavesSelectionUntouchedAndRejectsStaleRequests() {
        val base = PaneTabState(primary = primaryGroup(a, b, selected = a))
        val pending = assertAccepted(base.requestSwitch(PaneTabSlot.PRIMARY, b.key))
        assertEquals(a.key, pending.primary.selectedKey)

        assertRefused(pending.cancelSwitch(99L), PaneTabRefusal.STALE_SWITCH, pending)
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key), pending.pendingSwitch)

        val cancelled = assertAccepted(pending.cancelSwitch(1L))
        assertNull(cancelled.pendingSwitch)
        assertEquals(a.key, cancelled.primary.selectedKey)
        assertEquals(pending.allEntries, cancelled.allEntries)
        assertEquals(PaneTabRefusal.NO_PENDING_SWITCH, cancelled.commitSwitch(1L).refusal)

        val clearedWithoutId = assertAccepted(pending.cancelSwitch())
        assertNull(clearedWithoutId.pendingSwitch)
        assertEquals(a.key, clearedWithoutId.primary.selectedKey)

        assertEquals(base, assertAccepted(base.cancelSwitch()))
        assertEquals(PaneTabRefusal.NO_PENDING_SWITCH, base.cancelSwitch(1L).refusal)
    }

    @Test
    fun requestingTheAlreadySelectedTabCancelsPendingWithoutChangingSelection() {
        val pending = PaneTabState(
            primary = primaryGroup(a, b, selected = a),
            pendingSwitch = PaneTabPendingSwitch(3L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 4L,
        )
        val result = assertAccepted(pending.requestSwitch(PaneTabSlot.PRIMARY, a.key))
        assertNull(result.pendingSwitch)
        assertEquals(a.key, result.primary.selectedKey)
        assertEquals(4L, result.nextSwitchId)

        val selected = PaneTabState(primary = primaryGroup(a, b, selected = a))
        assertEquals(selected, assertAccepted(selected.requestSwitch(PaneTabSlot.PRIMARY, a.key)))
        assertEquals(1L, selected.nextSwitchId)
    }

    @Test
    fun requestSwitchRejectsUnknownForeignAndPreviewKeys() {
        val base = PaneTabState(
            primary = primaryGroup(a, selected = a),
            secondary = PaneTabGroup(listOf(b), selectedKey = b.key),
            previewRail = listOf(c),
        )
        assertRefused(base.requestSwitch(PaneTabSlot.PRIMARY, "app.missing"), PaneTabRefusal.UNKNOWN_KEY, base)
        assertRefused(base.requestSwitch(PaneTabSlot.PRIMARY, b.key), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.requestSwitch(PaneTabSlot.PRIMARY, c.key), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.requestSwitch(PaneTabSlot.SECONDARY, a.key), PaneTabRefusal.NOT_IN_GROUP, base)
    }

    @Test
    fun commitWithoutPendingIsRefusedWithoutMutation() {
        val base = PaneTabState(primary = primaryGroup(a, b, selected = a))
        assertRefused(base.commitSwitch(1L), PaneTabRefusal.NO_PENDING_SWITCH, base)
        assertRefused(base.commitSwitch(0L), PaneTabRefusal.NO_PENDING_SWITCH, base)
        val pending = assertAccepted(base.requestSwitch(PaneTabSlot.PRIMARY, b.key))
        assertRefused(pending.commitSwitch(0L), PaneTabRefusal.STALE_SWITCH, pending)
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key), pending.pendingSwitch)
    }

    @Test
    fun committingOneGroupNeverTouchesTheOtherGroup() {
        val base = PaneTabState(
            primary = PaneTabGroup(listOf(a, b), selectedKey = a.key),
            secondary = PaneTabGroup(listOf(c, d), selectedKey = c.key),
        )
        val pending = assertAccepted(base.requestSwitch(PaneTabSlot.SECONDARY, d.key))
        assertEquals(a.key, pending.primary.selectedKey)
        assertEquals(c.key, pending.secondary.selectedKey)

        val committed = assertAccepted(pending.commitSwitch(1L))
        assertEquals(a.key, committed.primary.selectedKey)
        assertEquals(d.key, committed.secondary.selectedKey)
        assertEquals(listOf(a.key, d.key), committed.selectedEntries.map { it.key })
        assertEquals(listOf(a, b), committed.primary.tabs)
        assertEquals(listOf(c, d), committed.secondary.tabs)
    }

    @Test
    fun structuralEditsInvalidatePendingSwitchWhenItsTargetMovesOrDisappears() {
        val base = PaneTabState(
            primary = PaneTabGroup(listOf(a, b, c), selectedKey = a.key),
            secondary = PaneTabGroup(listOf(d), selectedKey = d.key),
        )
        val pending = assertAccepted(base.requestSwitch(PaneTabSlot.PRIMARY, c.key))
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key), pending.pendingSwitch)

        val moved = assertAccepted(pending.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, c.key))
        assertNull(moved.pendingSwitch)
        assertEquals(PaneTabRefusal.NO_PENDING_SWITCH, moved.commitSwitch(1L).refusal)

        val parked = assertAccepted(pending.moveTabToPreview(PaneTabSlot.PRIMARY, c.key))
        assertNull(parked.pendingSwitch)
        assertEquals(PaneTabRefusal.NO_PENDING_SWITCH, parked.commitSwitch(1L).refusal)

        val closedChange = pending.closeTab(PaneTabSlot.PRIMARY, c.key)
        assertNull(closedChange.refusal)
        assertEquals(listOf(PaneTabEffect.CloseWindow(c)), closedChange.effects)
        assertTrue(closedChange.state.isValid)
        val closed = closedChange.state
        assertNull(closed.pendingSwitch)
        assertEquals(PaneTabRefusal.NO_PENDING_SWITCH, closed.commitSwitch(1L).refusal)
    }

    @Test
    fun pendingSwitchClearsWhenTheTargetBecomesTheForcedNeighborSelection() {
        val neighbor = PaneTabState(
            primary = PaneTabGroup(listOf(a, c, b), selectedKey = a.key),
            pendingSwitch = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key),
            nextSwitchId = 2L,
        )
        val closedChange = neighbor.closeTab(PaneTabSlot.PRIMARY, a.key)
        assertNull(closedChange.refusal)
        assertEquals(listOf(PaneTabEffect.CloseWindow(a)), closedChange.effects)
        val closed = closedChange.state
        assertTrue(closed.isValid)
        assertEquals(listOf(c, b), closed.primary.tabs)
        assertEquals(c.key, closed.primary.selectedKey)
        assertNull(closed.pendingSwitch)

        val moved = PaneTabState(
            primary = PaneTabGroup(listOf(a, c, b), selectedKey = a.key),
            pendingSwitch = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key),
            nextSwitchId = 2L,
        )
        val parked = assertAccepted(moved.moveTabToPreview(PaneTabSlot.PRIMARY, a.key))
        assertEquals(c.key, parked.primary.selectedKey)
        assertNull(parked.pendingSwitch)
    }

    @Test
    fun reorderAndUnrelatedAddsKeepThePendingIntentCommitTable() {
        val pending = PaneTabState(
            primary = primaryGroup(a, b, c, selected = a),
            pendingSwitch = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key),
            nextSwitchId = 2L,
        )
        val reordered = assertAccepted(pending.reorderTab(PaneTabSlot.PRIMARY, c.key, 0))
        assertEquals(listOf(c, a, b), reordered.primary.tabs)
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key), reordered.pendingSwitch)
        assertEquals(a.key, reordered.primary.selectedKey)

        val added = assertAccepted(reordered.addTab(PaneTabSlot.PRIMARY, e))
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key), added.pendingSwitch)
        assertEquals(2L, added.nextSwitchId)

        val committed = assertAccepted(added.commitSwitch(1L))
        assertEquals(c.key, committed.primary.selectedKey)
        assertNull(committed.pendingSwitch)
        assertEquals(listOf(c, a, b, e), committed.primary.tabs)
    }

    @Test
    fun aLateConfirmationCannotOverwriteANewerCommitOrClearItsPendingIntent() {
        var state = PaneTabState(primary = primaryGroup(a, b, c, selected = a))
        state = assertAccepted(state.requestSwitch(PaneTabSlot.PRIMARY, b.key))
        state = assertAccepted(state.requestSwitch(PaneTabSlot.PRIMARY, c.key))

        assertRefused(state.cancelSwitch(1L), PaneTabRefusal.STALE_SWITCH, state)
        assertEquals(PaneTabPendingSwitch(2L, PaneTabSlot.PRIMARY, c.key), state.pendingSwitch)

        val committed = assertAccepted(state.commitSwitch(2L))
        assertEquals(c.key, committed.primary.selectedKey)
        assertRefused(committed.commitSwitch(1L), PaneTabRefusal.NO_PENDING_SWITCH, committed)
        assertRefused(committed.cancelSwitch(1L), PaneTabRefusal.NO_PENDING_SWITCH, committed)
        assertEquals(c.key, committed.primary.selectedKey)
    }

    @Test
    fun switchingToAnUnloadedTabIsPureAndDoesNotStartAWindow() {
        val base = PaneTabState(primary = primaryGroup(a, b, selected = a))
        val pending = assertAccepted(base.requestSwitch(PaneTabSlot.PRIMARY, b.key))
        val committed = assertAccepted(pending.commitSwitch(1L))
        assertEquals(b.key, committed.primary.selectedKey)
        assertTrue(committed.allEntries.map { it.key }.containsAll(listOf(a.key, b.key)))
        assertTrue(committed.unloadedKeys(emptyList()).containsAll(setOf(a.key, b.key)))
    }
}
