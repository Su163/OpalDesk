package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneTabStateTest {
    private val a = tabEntry("app.a")
    private val b = tabEntry("app.b")
    private val c = tabEntry("app.c")
    private val d = tabEntry("app.d")

    @Test
    fun emptyStateIsValidAndEmpty() {
        val state = PaneTabState()
        assertTrue(state.violations().toString(), state.isValid)
        assertTrue(state.isEmpty)
        assertTrue(state.primary.isEmpty)
        assertTrue(state.secondary.isEmpty)
        assertTrue(state.previewRail.isEmpty())
        assertTrue(state.groupedEntries.isEmpty())
        assertTrue(state.allEntries.isEmpty())
        assertTrue(state.selectedEntries.isEmpty())
        assertNull(state.selected(PaneTabSlot.PRIMARY))
        assertNull(state.selected(PaneTabSlot.SECONDARY))
        assertNull(state.pendingSwitch)
        assertEquals(1L, state.nextSwitchId)
        assertFalse(state.contains(a.key))
        assertNull(state.entry(a.key))
        assertNull(state.groupOf(a.key))
        assertFalse(state.isInPreview(a.key))
    }

    @Test
    fun nonEmptyGroupWithoutCommittedSelectionIsValidWhileSwitchIsPending() {
        val state = PaneTabState(
            primary = PaneTabGroup(listOf(a, b)),
            pendingSwitch = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 2L,
        )
        assertTrue(state.violations().toString(), state.isValid)
        assertNull(state.selected(PaneTabSlot.PRIMARY))
        assertTrue(state.selectedEntries.isEmpty())
        assertEquals(listOf(a, b), state.group(PaneTabSlot.PRIMARY).tabs)
    }

    @Test
    fun membershipAndSelectionQueriesShareOneGlobalNamespace() {
        val state = PaneTabState(
            primary = PaneTabGroup(listOf(a, b), selectedKey = b.key),
            secondary = PaneTabGroup(listOf(c), selectedKey = c.key),
            previewRail = listOf(d),
        )
        assertTrue(state.violations().toString(), state.isValid)
        assertEquals(b, state.selected(PaneTabSlot.PRIMARY))
        assertEquals(c, state.selected(PaneTabSlot.SECONDARY))
        assertEquals(listOf(b, c), state.selectedEntries)
        assertEquals(PaneTabSlot.PRIMARY, state.groupOf(a.key))
        assertEquals(PaneTabSlot.PRIMARY, state.groupOf(b.key))
        assertEquals(PaneTabSlot.SECONDARY, state.groupOf(c.key))
        assertNull(state.groupOf(d.key))
        assertTrue(state.isInPreview(d.key))
        assertFalse(state.isInPreview(a.key))
        assertEquals(d, state.entry(d.key))
        assertEquals(a, state.entry(a.key))
        assertNull(state.entry("app.missing"))
        assertEquals(listOf(a, b, c), state.groupedEntries)
        assertEquals(listOf(a, b, c, d), state.allEntries)
        assertEquals(1, state.group(PaneTabSlot.PRIMARY).indexOf(b.key))
        assertEquals(-1, state.group(PaneTabSlot.PRIMARY).indexOf(d.key))
        assertEquals(b, state.group(PaneTabSlot.PRIMARY).selected)
        assertEquals(a, state.group(PaneTabSlot.PRIMARY).tabs[0])
        assertFalse(state.contains("app.missing"))
    }

    @Test
    fun violationsDetectInvalidEntriesAndGlobalDuplicates() {
        val bad = PaneTabEntry(pkg = "bad pkg")
        val invalid = PaneTabState(primary = PaneTabGroup(listOf(bad)))
        assertEquals(listOf(PaneTabViolation.INVALID_ENTRY), invalid.violations())
        assertFalse(invalid.isValid)

        val duplicate = PaneTabState(
            primary = PaneTabGroup(listOf(a, b, a), selectedKey = a.key),
            secondary = PaneTabGroup(listOf(b), selectedKey = b.key),
            previewRail = listOf(a, b, c),
        )
        val violations = duplicate.violations()
        assertFalse(duplicate.isValid)
        assertEquals(4, violations.count { it == PaneTabViolation.DUPLICATE_KEY })
        assertFalse(violations.contains(PaneTabViolation.INVALID_ENTRY))
        assertFalse(violations.contains(PaneTabViolation.SELECTION_NOT_IN_GROUP))
        assertFalse(violations.contains(PaneTabViolation.SELECTION_IN_EMPTY_GROUP))
    }

    @Test
    fun violationsDetectSelectionProblems() {
        val emptySelected = PaneTabState(primary = PaneTabGroup(selectedKey = a.key))
        assertTrue(emptySelected.violations().contains(PaneTabViolation.SELECTION_IN_EMPTY_GROUP))

        val missing = PaneTabState(primary = PaneTabGroup(listOf(a), selectedKey = b.key))
        assertTrue(missing.violations().contains(PaneTabViolation.SELECTION_NOT_IN_GROUP))

        val wrongGroup = PaneTabState(
            primary = PaneTabGroup(listOf(a)),
            secondary = PaneTabGroup(listOf(b), selectedKey = a.key),
        )
        assertTrue(wrongGroup.violations().contains(PaneTabViolation.SELECTION_NOT_IN_GROUP))
    }

    @Test
    fun violationsDetectPendingSwitchProblems() {
        val missingTarget = PaneTabState(
            primary = PaneTabGroup(listOf(a)),
            pendingSwitch = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 2L,
        )
        assertTrue(missingTarget.violations().contains(PaneTabViolation.PENDING_TARGET_MISSING))

        val targetSelected = PaneTabState(
            primary = PaneTabGroup(listOf(a), selectedKey = a.key),
            pendingSwitch = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, a.key),
            nextSwitchId = 2L,
        )
        assertTrue(targetSelected.violations().contains(PaneTabViolation.PENDING_TARGET_SELECTED))

        val nonLatestSequence = PaneTabState(
            primary = PaneTabGroup(listOf(a, b)),
            pendingSwitch = PaneTabPendingSwitch(2L, PaneTabSlot.PRIMARY, b.key),
            nextSwitchId = 2L,
        )
        assertTrue(nonLatestSequence.violations().contains(PaneTabViolation.INVALID_SWITCH_SEQUENCE))

        val zeroSequence = PaneTabState(nextSwitchId = 0L)
        assertTrue(zeroSequence.violations().contains(PaneTabViolation.INVALID_SWITCH_SEQUENCE))
    }

    @Test
    fun loadedKeysUsePersistentIdentityAndNeverWindowIds() {
        val plain = tabEntry("app.multi")
        val secondInstance = tabEntry("app.multi", geometryInstanceSlot = 1)
        val work = tabEntry("app.work", userId = 10)
        val shortcut = tabEntry("app.shortcut", shortcutId = "pin")
        val state = PaneTabState(
            primary = PaneTabGroup(listOf(plain, secondInstance), selectedKey = plain.key),
            secondary = PaneTabGroup(listOf(work), selectedKey = work.key),
            previewRail = listOf(shortcut),
        )
        val live = listOf(
            testWindow(101, "app.multi", geometryInstanceSlot = 1),
            testWindow(202, "app.work", userId = 10),
            testWindow(303, "app.shortcut", shortcutId = "pin"),
            testWindow(404, "app.multi"),
            testWindow(606, "app.other"),
        )
        assertEquals(setOf(plain.key, secondInstance.key, work.key, shortcut.key), state.loadedKeys(live))
        assertTrue(state.unloadedKeys(live).isEmpty())

        val renumbered = live.map { it.copy(windowId = it.windowId + 5000, taskId = it.taskId + 7, displayId = it.displayId + 9) }
        assertEquals(setOf(plain.key, secondInstance.key, work.key, shortcut.key), state.loadedKeys(renumbered))

        val strangers = listOf(
            testWindow(1, "app.multi", geometryInstanceSlot = 2),
            testWindow(2, "app.work", userId = 11),
            testWindow(3, "app.shortcut", shortcutId = "other"),
        )
        assertTrue(state.loadedKeys(strangers).isEmpty())
        assertEquals(state.allEntries.map { it.key }.toSet(), state.unloadedKeys(strangers))
    }

    @Test
    fun ambiguousRuntimeIdentityLeavesTheTabUnloadedInsteadOfGuessing() {
        val entry = tabEntry("app.multi", geometryInstanceSlot = 1)
        val state = PaneTabState(primary = PaneTabGroup(listOf(entry), selectedKey = entry.key))
        val first = testWindow(10, "app.multi", geometryInstanceSlot = 1)
        val duplicate = testWindow(20, "app.multi", geometryInstanceSlot = 1)
        assertEquals(setOf(entry.key), state.loadedKeys(listOf(first)))
        assertTrue(state.loadedKeys(listOf(first, duplicate)).isEmpty())
        assertEquals(setOf(entry.key), state.unloadedKeys(listOf(first, duplicate)))
        assertEquals(listOf(entry), state.primary.tabs)
        assertEquals(entry.key, state.primary.selectedKey)
    }
}
