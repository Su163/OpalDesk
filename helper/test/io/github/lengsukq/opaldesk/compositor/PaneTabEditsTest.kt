package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneTabEditsTest {
    private val a = tabEntry("app.a")
    private val b = tabEntry("app.b")
    private val c = tabEntry("app.c")
    private val d = tabEntry("app.d")
    private val e = tabEntry("app.e")

    private fun group(vararg entries: PaneTabEntry, selected: PaneTabEntry? = null) =
        PaneTabGroup(entries.toList(), selected?.key)

    private fun state(
        primary: PaneTabGroup = PaneTabGroup(),
        secondary: PaneTabGroup = PaneTabGroup(),
        rail: List<PaneTabEntry> = emptyList(),
        pending: PaneTabPendingSwitch? = null,
        nextSwitchId: Long = 1L,
    ) = PaneTabState(primary, secondary, rail, pending, nextSwitchId)

    private fun assertAccepted(change: PaneTabChange, effects: List<PaneTabEffect> = emptyList()): PaneTabState {
        assertNull("unexpected refusal ${change.refusal}", change.refusal)
        assertTrue(change.accepted)
        assertEquals(effects, change.effects)
        assertTrue(change.state.violations().toString(), change.state.isValid)
        return change.state
    }

    private fun assertRefused(change: PaneTabChange, reason: PaneTabRefusal, before: PaneTabState) {
        assertEquals(reason, change.refusal)
        assertFalse(change.accepted)
        assertSame(before, change.state)
        assertTrue(change.effects.isEmpty())
    }

    @Test
    fun addTabAppendsAndNeverSelectsAutomatically() {
        var state = PaneTabState()
        state = assertAccepted(state.addTab(PaneTabSlot.PRIMARY, a))
        assertEquals(listOf(a), state.primary.tabs)
        assertNull(state.primary.selectedKey)
        state = assertAccepted(state.addTab(PaneTabSlot.PRIMARY, b))
        assertEquals(listOf(a, b), state.primary.tabs)
        assertNull(state.primary.selectedKey)
        assertTrue(state.secondary.isEmpty)
        state = assertAccepted(state.addTab(PaneTabSlot.SECONDARY, c))
        assertEquals(listOf(c), state.secondary.tabs)
        assertNull(state.secondary.selectedKey)
        assertTrue(state.secondary.selected == null)
        assertTrue(state.selectedEntries.isEmpty())
    }

    @Test
    fun addTabHonoursIndexBounds() {
        var state = assertAccepted(PaneTabState().addTab(PaneTabSlot.PRIMARY, a))
        state = assertAccepted(state.addTab(PaneTabSlot.PRIMARY, c))
        state = assertAccepted(state.addTab(PaneTabSlot.PRIMARY, b, atIndex = 1))
        assertEquals(listOf(a, b, c), state.primary.tabs)
        state = assertAccepted(state.addTab(PaneTabSlot.PRIMARY, d, atIndex = 0))
        assertEquals(listOf(d, a, b, c), state.primary.tabs)
        state = assertAccepted(state.addTab(PaneTabSlot.PRIMARY, e, atIndex = 4))
        assertEquals(listOf(d, a, b, c, e), state.primary.tabs)

        val f = tabEntry("app.f")
        assertRefused(state.addTab(PaneTabSlot.PRIMARY, f, atIndex = -1), PaneTabRefusal.INDEX_OUT_OF_RANGE, state)
        assertRefused(state.addTab(PaneTabSlot.PRIMARY, f, atIndex = 6), PaneTabRefusal.INDEX_OUT_OF_RANGE, state)
        assertFalse(state.contains(f.key))
    }

    @Test
    fun addTabRejectsInvalidDuplicateAndOutOfRangeEntries() {
        val base = state(
            primary = group(a, selected = a),
            secondary = group(b, selected = b),
            rail = listOf(c),
        )
        assertRefused(base.addTab(PaneTabSlot.PRIMARY, a), PaneTabRefusal.DUPLICATE_KEY, base)
        assertRefused(base.addTab(PaneTabSlot.PRIMARY, b), PaneTabRefusal.DUPLICATE_KEY, base)
        assertRefused(base.addTab(PaneTabSlot.PRIMARY, c), PaneTabRefusal.DUPLICATE_KEY, base)
        assertRefused(base.addTab(PaneTabSlot.PRIMARY, PaneTabEntry(pkg = "bad pkg")), PaneTabRefusal.INVALID_ENTRY, base)
        assertRefused(base.addTab(PaneTabSlot.PRIMARY, d, atIndex = -1), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
        assertRefused(base.addTab(PaneTabSlot.PRIMARY, d, atIndex = 2), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
        assertTrue(base.contains(c.key))
        assertFalse(base.contains(d.key))
    }

    @Test
    fun addTabCanonicalizesEntryBeforeStoring() {
        val raw = PaneTabEntry(
            pkg = "  app.work  ", userId = 10, profileType = "WORK", shortcutId = "pin-1",
            geometryInstanceSlot = 2, activityClass = "app.Main",
        )
        assertFalse(raw.isValid)
        val state = assertAccepted(PaneTabState().addTab(PaneTabSlot.PRIMARY, raw))
        val stored = state.primary.tabs.single()
        assertTrue(stored.isValid)
        assertEquals("app.work", stored.pkg)
        assertEquals("work", stored.profileType)
        assertEquals("pin-1", stored.shortcutId)
        assertEquals(2, stored.geometryInstanceSlot)
        assertEquals("app.Main", stored.activityClass)
        assertEquals(stored, PaneTabEntry.of("app.work", 10, "work", "pin-1", 2, "app.Main"))
        assertNotEquals(raw, stored)
    }

    @Test
    fun selectWhenReadyRecordsPendingIntentWithoutChangingSelection() {
        val base = state(primary = group(a, b, selected = a))
        val added = assertAccepted(base.addTab(PaneTabSlot.PRIMARY, c, selectWhenReady = true))
        assertEquals(listOf(a, b, c), added.primary.tabs)
        assertEquals(a.key, added.primary.selectedKey)
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key), added.pendingSwitch)
        assertEquals(2L, added.nextSwitchId)

        val committed = assertAccepted(added.commitSwitch(1L))
        assertEquals(c.key, committed.primary.selectedKey)
        assertNull(committed.pendingSwitch)
        assertEquals(2L, committed.nextSwitchId)
    }

    @Test
    fun selectWhenReadyOnAnEmptyGroupStillWaitsForCommit() {
        val added = assertAccepted(PaneTabState().addTab(PaneTabSlot.SECONDARY, b, selectWhenReady = true))
        assertNull(added.secondary.selectedKey)
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.SECONDARY, b.key), added.pendingSwitch)
        val cancelled = assertAccepted(added.cancelSwitch(1L))
        assertNull(cancelled.secondary.selectedKey)
        assertNull(cancelled.pendingSwitch)

        val committed = assertAccepted(added.commitSwitch(1L))
        assertEquals(b.key, committed.secondary.selectedKey)
        assertTrue(committed.isValid)
    }

    @Test
    fun addTabWithoutSelectFlagKeepsExistingPendingWhileSelectFlagSupersedesIt() {
        val base = state(
            primary = group(a, b, selected = a),
            pending = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 2L,
        )
        val plain = assertAccepted(base.addTab(PaneTabSlot.PRIMARY, c))
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key), plain.pendingSwitch)
        assertEquals(2L, plain.nextSwitchId)
        assertEquals(a.key, plain.primary.selectedKey)

        val replacing = assertAccepted(base.addTab(PaneTabSlot.PRIMARY, c, selectWhenReady = true))
        assertEquals(PaneTabPendingSwitch(2L, PaneTabSlot.PRIMARY, c.key), replacing.pendingSwitch)
        assertEquals(3L, replacing.nextSwitchId)
        assertEquals(a.key, replacing.primary.selectedKey)
        assertRefused(plain.commitSwitch(2L), PaneTabRefusal.STALE_SWITCH, plain)
    }

    @Test
    fun addToPreviewAppendsUngroupedEntriesInOrder() {
        var state = assertAccepted(PaneTabState().addToPreview(a))
        state = assertAccepted(state.addToPreview(c))
        state = assertAccepted(state.addToPreview(b, atIndex = 1))
        assertEquals(listOf(a.key, b.key, c.key), state.previewRail.map { it.key })
        assertTrue(state.primary.isEmpty)
        assertTrue(state.secondary.isEmpty)
        assertFalse(state.isEmpty)
        assertTrue(state.selectedEntries.isEmpty())
        assertTrue(state.isInPreview(a.key))
        assertNull(state.groupOf(a.key))

        val base = state
        assertRefused(base.addToPreview(a), PaneTabRefusal.DUPLICATE_KEY, base)
        assertRefused(base.addToPreview(PaneTabEntry(pkg = "bad pkg")), PaneTabRefusal.INVALID_ENTRY, base)
        assertRefused(base.addToPreview(d, atIndex = -1), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
        assertRefused(base.addToPreview(d, atIndex = 4), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
    }

    @Test
    fun addFromPreviewMovesIntoGroupWithoutAutoSelecting() {
        val base = state(primary = group(a, b, selected = a), rail = listOf(c, d))
        val appended = assertAccepted(base.addFromPreview(PaneTabSlot.PRIMARY, c.key))
        assertEquals(listOf(a, b, c), appended.primary.tabs)
        assertEquals(a.key, appended.primary.selectedKey)
        assertEquals(listOf(d), appended.previewRail)
        assertFalse(appended.isInPreview(c.key))
        assertEquals(PaneTabSlot.PRIMARY, appended.groupOf(c.key))
        assertEquals(listOf(a, b, c, d), appended.allEntries)

        val inserted = assertAccepted(base.addFromPreview(PaneTabSlot.PRIMARY, d.key, atIndex = 0))
        assertEquals(listOf(d, a, b), inserted.primary.tabs)
        assertEquals(listOf(c), inserted.previewRail)
        assertEquals(a.key, inserted.primary.selectedKey)

        val noSelection = state(rail = listOf(c))
        val added = assertAccepted(noSelection.addFromPreview(PaneTabSlot.PRIMARY, c.key))
        assertEquals(listOf(c), added.primary.tabs)
        assertNull(added.primary.selectedKey)
    }

    @Test
    fun addFromPreviewWithSelectWhenReadyWaitsForCommit() {
        val base = state(rail = listOf(c))
        val added = assertAccepted(base.addFromPreview(PaneTabSlot.PRIMARY, c.key, selectWhenReady = true))
        assertEquals(listOf(c), added.primary.tabs)
        assertNull(added.primary.selectedKey)
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key), added.pendingSwitch)
        val committed = assertAccepted(added.commitSwitch(1L))
        assertEquals(c.key, committed.primary.selectedKey)
        assertTrue(committed.previewRail.isEmpty())
    }

    @Test
    fun addFromPreviewRejectsKeysThatAreNotInTheRail() {
        val base = state(primary = group(a, b, selected = a), rail = listOf(c, d))
        assertRefused(base.addFromPreview(PaneTabSlot.PRIMARY, b.key), PaneTabRefusal.NOT_IN_PREVIEW, base)
        assertRefused(base.addFromPreview(PaneTabSlot.PRIMARY, "app.missing"), PaneTabRefusal.UNKNOWN_KEY, base)
        assertRefused(base.addFromPreview(PaneTabSlot.PRIMARY, c.key, atIndex = 3), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
        assertEquals(listOf(c, d), base.previewRail)
    }

    @Test
    fun reorderTabWithinGroupKeepsStableSelection() {
        val base = state(primary = group(a, b, c, selected = b))
        val last = assertAccepted(base.reorderTab(PaneTabSlot.PRIMARY, a.key, 2))
        assertEquals(listOf(b, c, a), last.primary.tabs)
        assertEquals(b.key, last.primary.selectedKey)
        assertEquals(b, last.selected(PaneTabSlot.PRIMARY))

        val first = assertAccepted(base.reorderTab(PaneTabSlot.PRIMARY, c.key, 0))
        assertEquals(listOf(c, a, b), first.primary.tabs)
        assertEquals(b.key, first.primary.selectedKey)

        assertEquals(base, assertAccepted(base.reorderTab(PaneTabSlot.PRIMARY, b.key, 1)))
    }

    @Test
    fun reorderTabRejectsInvalidIndexesAndForeignKeys() {
        val base = state(
            primary = group(a, b, selected = a),
            secondary = group(d, selected = d),
            rail = listOf(c, e),
        )
        assertRefused(base.reorderTab(PaneTabSlot.PRIMARY, a.key, -1), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
        assertRefused(base.reorderTab(PaneTabSlot.PRIMARY, a.key, 2), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
        assertRefused(base.reorderTab(PaneTabSlot.PRIMARY, "app.missing", 0), PaneTabRefusal.UNKNOWN_KEY, base)
        assertRefused(base.reorderTab(PaneTabSlot.PRIMARY, d.key, 0), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.reorderTab(PaneTabSlot.SECONDARY, a.key, 0), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.reorderTab(PaneTabSlot.PRIMARY, c.key, 0), PaneTabRefusal.NOT_IN_GROUP, base)
    }

    @Test
    fun reorderTabLeavesPendingSwitchIntact() {
        val base = state(
            primary = group(a, b, c, selected = a),
            pending = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key),
            nextSwitchId = 2L,
        )
        val reordered = assertAccepted(base.reorderTab(PaneTabSlot.PRIMARY, c.key, 0))
        assertEquals(listOf(c, a, b), reordered.primary.tabs)
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key), reordered.pendingSwitch)
        assertEquals(a.key, reordered.primary.selectedKey)
    }

    @Test
    fun moveTabMovesBetweenGroupsWithoutSelectingTheMovedTab() {
        val base = state(
            primary = group(a, b, c, selected = c),
            secondary = group(d, e, selected = d),
        )
        val inserted = assertAccepted(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, a.key, atIndex = 1))
        assertEquals(listOf(b, c), inserted.primary.tabs)
        assertEquals(listOf(d, a, e), inserted.secondary.tabs)
        assertEquals(c.key, inserted.primary.selectedKey)
        assertEquals(d.key, inserted.secondary.selectedKey)
        assertEquals(base.allEntries.map { it.key }.toSet(), inserted.allEntries.map { it.key }.toSet())

        val appended = assertAccepted(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, b.key))
        assertEquals(listOf(d, e, b), appended.secondary.tabs)
        assertEquals(d.key, appended.secondary.selectedKey)
    }

    @Test
    fun movingTheSelectedTabSelectsTheSuccessorOrPredecessorInTheSourceGroup() {
        val middle = state(
            primary = group(a, b, c, selected = b),
            secondary = group(d, selected = d),
        )
        val movedMiddle = assertAccepted(middle.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, b.key))
        assertEquals(listOf(a, c), movedMiddle.primary.tabs)
        assertEquals(c.key, movedMiddle.primary.selectedKey)
        assertEquals(d.key, movedMiddle.secondary.selectedKey)

        val last = state(
            primary = group(a, b, c, selected = c),
            secondary = group(d, selected = d),
        )
        val movedLast = assertAccepted(last.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, c.key))
        assertEquals(listOf(a, b), movedLast.primary.tabs)
        assertEquals(b.key, movedLast.primary.selectedKey)
        assertEquals(d.key, movedLast.secondary.selectedKey)
    }

    @Test
    fun movingTheOnlyTabLeavesAnEmptyGroupAndNoDestinationSelection() {
        val base = state(primary = group(a, selected = a))
        val moved = assertAccepted(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, a.key))
        assertTrue(moved.primary.isEmpty)
        assertNull(moved.primary.selectedKey)
        assertEquals(listOf(a), moved.secondary.tabs)
        assertNull(moved.secondary.selectedKey)
        assertTrue(moved.secondary.selected == null)
    }

    @Test
    fun moveTabRejectsSameSlotForeignKeysAndBadIndexes() {
        val base = state(
            primary = group(a, b, selected = a),
            secondary = group(d, selected = d),
            rail = listOf(c),
        )
        assertRefused(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.PRIMARY, a.key), PaneTabRefusal.SAME_SLOT, base)
        assertRefused(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, d.key), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, c.key), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, "app.missing"), PaneTabRefusal.UNKNOWN_KEY, base)
        assertRefused(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, b.key, atIndex = -1), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
        assertRefused(base.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, b.key, atIndex = 2), PaneTabRefusal.INDEX_OUT_OF_RANGE, base)
    }

    @Test
    fun moveTabReconcilesPendingSwitchWhenItsTargetLeavesOrBecomesSelected() {
        val targetMoved = state(
            primary = group(a, b, selected = a),
            pending = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 2L,
        )
        val movedTarget = assertAccepted(targetMoved.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, b.key))
        assertNull(movedTarget.pendingSwitch)
        assertNull(movedTarget.secondary.selectedKey)

        val selectedMoved = state(
            primary = group(a, b, c, selected = a),
            pending = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 2L,
        )
        val movedSelected = assertAccepted(selectedMoved.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, a.key))
        assertEquals(listOf(b, c), movedSelected.primary.tabs)
        assertEquals(b.key, movedSelected.primary.selectedKey)
        assertNull(movedSelected.pendingSwitch)

        val unrelated = state(
            primary = group(a, b, selected = a),
            secondary = group(d, selected = d),
            pending = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 2L,
        )
        val movedUnrelated = assertAccepted(unrelated.moveTab(PaneTabSlot.SECONDARY, PaneTabSlot.PRIMARY, d.key))
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key), movedUnrelated.pendingSwitch)
    }

    @Test
    fun moveTabToPreviewUngroupsWithoutClosingAndSelectsTheNeighbor() {
        val base = state(
            primary = group(a, b, c, selected = b),
            secondary = group(d, selected = d),
        )
        val change = base.moveTabToPreview(PaneTabSlot.PRIMARY, b.key)
        val parked = assertAccepted(change)
        assertEquals(listOf(a, c), parked.primary.tabs)
        assertEquals(c.key, parked.primary.selectedKey)
        assertEquals(listOf(b), parked.previewRail)
        assertEquals(listOf(a, c, d), parked.groupedEntries)
        assertEquals(base.allEntries.map { it.key }.toSet(), parked.allEntries.map { it.key }.toSet())
        assertTrue(parked.isInPreview(b.key))
        assertNull(parked.groupOf(b.key))

        val back = assertAccepted(parked.addFromPreview(PaneTabSlot.PRIMARY, b.key, atIndex = 1))
        assertEquals(listOf(a, b, c), back.primary.tabs)
        assertEquals(c.key, back.primary.selectedKey)
        assertTrue(back.previewRail.isEmpty())
    }

    @Test
    fun moveTabToPreviewKeepsSelectionWhenAnotherTabLeaves() {
        val base = state(primary = group(a, b, c, selected = b), rail = listOf(d))
        val parked = assertAccepted(base.moveTabToPreview(PaneTabSlot.PRIMARY, a.key))
        assertEquals(listOf(b, c), parked.primary.tabs)
        assertEquals(b.key, parked.primary.selectedKey)
        assertEquals(listOf(d, a), parked.previewRail)
    }

    @Test
    fun movingTheOnlyTabToPreviewLeavesAnEmptyGroupAndKeepsTheWindow() {
        val base = state(primary = group(a, selected = a))
        val parked = assertAccepted(base.moveTabToPreview(PaneTabSlot.PRIMARY, a.key))
        assertTrue(parked.primary.isEmpty)
        assertNull(parked.primary.selectedKey)
        assertEquals(listOf(a), parked.previewRail)
        assertTrue(parked.contains(a.key))
        assertTrue(parked.groupedEntries.isEmpty())
    }

    @Test
    fun moveTabToPreviewRejectsForeignKeysAndClearsStalePending() {
        val base = state(
            primary = group(a, b, c, selected = a),
            secondary = group(d, selected = d),
            rail = listOf(e),
            pending = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 2L,
        )
        assertRefused(base.moveTabToPreview(PaneTabSlot.PRIMARY, d.key), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.moveTabToPreview(PaneTabSlot.PRIMARY, e.key), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.moveTabToPreview(PaneTabSlot.PRIMARY, "app.missing"), PaneTabRefusal.UNKNOWN_KEY, base)

        val parkedTarget = assertAccepted(base.moveTabToPreview(PaneTabSlot.PRIMARY, b.key))
        assertNull(parkedTarget.pendingSwitch)

        val parkedSelected = assertAccepted(base.moveTabToPreview(PaneTabSlot.PRIMARY, a.key))
        assertEquals(b.key, parkedSelected.primary.selectedKey)
        assertNull(parkedSelected.pendingSwitch)
    }

    @Test
    fun closeTabRemovesOnlyThatTabAndEmitsTheExplicitCloseEffect() {
        val base = state(
            primary = group(a, b, c, selected = b),
            secondary = group(d, selected = d),
            rail = listOf(e),
        )
        val change = base.closeTab(PaneTabSlot.PRIMARY, a.key)
        val closed = assertAccepted(change, effects = listOf(PaneTabEffect.CloseWindow(a)))
        assertEquals(listOf(b, c), closed.primary.tabs)
        assertEquals(b.key, closed.primary.selectedKey)
        assertEquals(listOf(d), closed.secondary.tabs)
        assertEquals(listOf(e), closed.previewRail)
        assertFalse(closed.contains(a.key))
        assertFalse(closed.isInPreview(a.key))
        assertEquals(base.allEntries.map { it.key }.toSet() - a.key, closed.allEntries.map { it.key }.toSet())
    }

    @Test
    fun closingTheSelectedTabSelectsTheSuccessorThenThePredecessor() {
        val middle = state(primary = group(a, b, c, selected = b))
        val closedMiddle = assertAccepted(
            middle.closeTab(PaneTabSlot.PRIMARY, b.key),
            effects = listOf(PaneTabEffect.CloseWindow(b)),
        )
        assertEquals(listOf(a, c), closedMiddle.primary.tabs)
        assertEquals(c.key, closedMiddle.primary.selectedKey)

        val last = state(primary = group(a, b, c, selected = c))
        val closedLast = assertAccepted(
            last.closeTab(PaneTabSlot.PRIMARY, c.key),
            effects = listOf(PaneTabEffect.CloseWindow(c)),
        )
        assertEquals(listOf(a, b), closedLast.primary.tabs)
        assertEquals(b.key, closedLast.primary.selectedKey)

        val first = state(primary = group(a, b, c, selected = a))
        val closedFirst = assertAccepted(
            first.closeTab(PaneTabSlot.PRIMARY, a.key),
            effects = listOf(PaneTabEffect.CloseWindow(a)),
        )
        assertEquals(listOf(b, c), closedFirst.primary.tabs)
        assertEquals(b.key, closedFirst.primary.selectedKey)
    }

    @Test
    fun closingTheLastTabKeepsAnEmptyGroupAndClosingANonSelectedTabKeepsSelection() {
        val only = state(primary = group(a, selected = a), secondary = group(d, selected = d))
        val empty = assertAccepted(only.closeTab(PaneTabSlot.PRIMARY, a.key), effects = listOf(PaneTabEffect.CloseWindow(a)))
        assertTrue(empty.primary.isEmpty)
        assertNull(empty.primary.selectedKey)
        assertEquals(listOf(d), empty.secondary.tabs)
        assertEquals(d.key, empty.secondary.selectedKey)

        val base = state(primary = group(a, b, selected = b))
        val closed = assertAccepted(base.closeTab(PaneTabSlot.PRIMARY, a.key), effects = listOf(PaneTabEffect.CloseWindow(a)))
        assertEquals(listOf(b), closed.primary.tabs)
        assertEquals(b.key, closed.primary.selectedKey)
    }

    @Test
    fun closeTabRejectsForeignKeysAndClearsPendingWhenNeeded() {
        val base = state(
            primary = group(a, b, c, selected = a),
            secondary = group(d, selected = d),
            rail = listOf(e),
            pending = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key),
            nextSwitchId = 2L,
        )
        assertRefused(base.closeTab(PaneTabSlot.PRIMARY, d.key), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.closeTab(PaneTabSlot.PRIMARY, e.key), PaneTabRefusal.NOT_IN_GROUP, base)
        assertRefused(base.closeTab(PaneTabSlot.PRIMARY, "app.missing"), PaneTabRefusal.UNKNOWN_KEY, base)
        assertRefused(base.closeTab(PaneTabSlot.SECONDARY, a.key), PaneTabRefusal.NOT_IN_GROUP, base)

        val unrelated = assertAccepted(base.closeTab(PaneTabSlot.PRIMARY, b.key), effects = listOf(PaneTabEffect.CloseWindow(b)))
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key), unrelated.pendingSwitch)

        val targetClosed = assertAccepted(base.closeTab(PaneTabSlot.PRIMARY, c.key), effects = listOf(PaneTabEffect.CloseWindow(c)))
        assertNull(targetClosed.pendingSwitch)
        assertEquals(a.key, targetClosed.primary.selectedKey)

        val selectedClosed = assertAccepted(base.closeTab(PaneTabSlot.PRIMARY, a.key), effects = listOf(PaneTabEffect.CloseWindow(a)))
        assertEquals(b.key, selectedClosed.primary.selectedKey)
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key), selectedClosed.pendingSwitch)

        val pendingBecomesSelected = state(
            primary = group(a, b, c, selected = b),
            pending = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, c.key),
            nextSwitchId = 2L,
        )
        val neighborSelected = assertAccepted(
            pendingBecomesSelected.closeTab(PaneTabSlot.PRIMARY, b.key),
            effects = listOf(PaneTabEffect.CloseWindow(b)),
        )
        assertEquals(listOf(a, c), neighborSelected.primary.tabs)
        assertEquals(c.key, neighborSelected.primary.selectedKey)
        assertNull(neighborSelected.pendingSwitch)
    }

    @Test
    fun closeFromPreviewIsExplicitAndNeverTouchesGroupedTabs() {
        val base = state(primary = group(a, selected = a), rail = listOf(d, e))
        val closed = assertAccepted(
            base.closeFromPreview(e.key),
            effects = listOf(PaneTabEffect.CloseWindow(e)),
        )
        assertEquals(listOf(d), closed.previewRail)
        assertEquals(listOf(a), closed.primary.tabs)
        assertEquals(a.key, closed.primary.selectedKey)
        assertFalse(closed.contains(e.key))

        assertRefused(base.closeFromPreview(a.key), PaneTabRefusal.NOT_IN_PREVIEW, base)
        assertRefused(base.closeFromPreview("app.missing"), PaneTabRefusal.UNKNOWN_KEY, base)
    }

    @Test
    fun structuralEditsNeverEmitCloseEffectsAndKeepEveryWindowInstance() {
        val initial = state(
            primary = group(a, b, selected = a),
            secondary = group(c, selected = c),
            rail = listOf(d),
        )
        val originalKeys = initial.allEntries.map { it.key }.toSet()
        val edits = listOf(
            "add" to initial.addTab(PaneTabSlot.PRIMARY, e),
            "addToPreview" to initial.addToPreview(e),
            "reorder" to initial.reorderTab(PaneTabSlot.PRIMARY, b.key, 0),
            "moveTab" to initial.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, a.key),
            "moveToPreview" to initial.moveTabToPreview(PaneTabSlot.PRIMARY, a.key),
            "addFromPreview" to initial.addFromPreview(PaneTabSlot.PRIMARY, d.key),
            "requestSwitch" to initial.requestSwitch(PaneTabSlot.PRIMARY, b.key),
            "removeFromPreview" to initial.removeFromPreview(d.key),
        )
        for ((name, change) in edits) {
            assertNull(name, change.refusal)
            assertTrue(name, change.effects.isEmpty())
            assertTrue(name, change.state.isValid)
        }
        assertEquals(originalKeys + e.key, initial.addTab(PaneTabSlot.PRIMARY, e).state.allEntries.map { it.key }.toSet())
        assertEquals(originalKeys + e.key, initial.addToPreview(e).state.allEntries.map { it.key }.toSet())
        assertEquals(originalKeys, initial.reorderTab(PaneTabSlot.PRIMARY, b.key, 0).state.allEntries.map { it.key }.toSet())
        assertEquals(originalKeys, initial.moveTab(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY, a.key).state.allEntries.map { it.key }.toSet())
        assertEquals(originalKeys, initial.moveTabToPreview(PaneTabSlot.PRIMARY, a.key).state.allEntries.map { it.key }.toSet())
        assertEquals(originalKeys, initial.addFromPreview(PaneTabSlot.PRIMARY, d.key).state.allEntries.map { it.key }.toSet())
        assertEquals(originalKeys, initial.requestSwitch(PaneTabSlot.PRIMARY, b.key).state.allEntries.map { it.key }.toSet())
        assertEquals(originalKeys - d.key, initial.removeFromPreview(d.key).state.allEntries.map { it.key }.toSet())

        val closed = initial.closeTab(PaneTabSlot.PRIMARY, a.key)
        assertAccepted(closed, effects = listOf(PaneTabEffect.CloseWindow(a)))
        assertEquals(originalKeys - a.key, closed.state.allEntries.map { it.key }.toSet())
    }

    @Test
    fun emptyGroupsSurviveRoundTripThroughAllGroupingMoves() {
        var state = this.state(primary = group(a, selected = a))
        state = assertAccepted(state.moveTabToPreview(PaneTabSlot.PRIMARY, a.key))
        assertTrue(state.primary.isEmpty)
        assertNull(state.primary.selectedKey)
        assertFalse(state.isEmpty)

        state = assertAccepted(state.addFromPreview(PaneTabSlot.PRIMARY, a.key, selectWhenReady = true))
        assertNull(state.primary.selectedKey)
        state = assertAccepted(state.commitSwitch(state.pendingSwitch!!.requestId))
        assertEquals(a.key, state.primary.selectedKey)

        val closed = state.closeTab(PaneTabSlot.PRIMARY, a.key)
        state = assertAccepted(closed, effects = listOf(PaneTabEffect.CloseWindow(a)))
        assertTrue(state.primary.isEmpty)
        assertNull(state.primary.selectedKey)
        assertTrue(state.isEmpty)

        state = assertAccepted(state.addTab(PaneTabSlot.PRIMARY, b))
        assertEquals(listOf(b), state.primary.tabs)
        assertNull(state.primary.selectedKey)
    }
}
