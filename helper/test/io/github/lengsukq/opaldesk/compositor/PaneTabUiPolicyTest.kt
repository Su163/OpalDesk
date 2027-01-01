package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneTabUiPolicyTest {
    private val a = tabEntry("app.a")
    private val b = tabEntry("app.b")
    private val c = tabEntry("app.c")
    private val d = tabEntry("app.d")
    private val x = tabEntry("app.x")

    private fun win(
        id: Int,
        entry: PaneTabEntry,
        focused: Boolean = false,
        state: String = BridgeProtocol.WinState.LIVE,
    ): CompositorWindow = testWindow(
        windowId = id,
        pkg = entry.pkg,
        userId = entry.userId,
        geometryInstanceSlot = entry.geometryInstanceSlot,
        shortcutId = entry.shortcutId,
        profileType = entry.profileType,
        activityClass = entry.activityClass,
        focused = focused,
    ).copy(state = state)

    private fun groups(
        primary: List<PaneTabEntry> = emptyList(),
        primarySelected: PaneTabEntry? = null,
        secondary: List<PaneTabEntry> = emptyList(),
        secondarySelected: PaneTabEntry? = null,
        preview: List<PaneTabEntry> = emptyList(),
    ) = PaneTabState(
        primary = PaneTabGroup(primary, primarySelected?.key),
        secondary = PaneTabGroup(secondary, secondarySelected?.key),
        previewRail = preview,
    )

    private fun reconcile(
        state: PaneTabState,
        mains: List<PaneTabEntry?>,
        seeded: Set<PaneTabSlot> = setOf(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY),
        windows: List<CompositorWindow> = emptyList(),
        adopt: Boolean = false,
    ) = PaneTabUiPolicy.reconcile(state, mains, seeded, windows, adopt)

    // --- readiness --------------------------------------------------------------------------

    @Test
    fun readinessRequiresIdentityDisplayTaskLiveContentAndRenderedFrame() {
        val window = win(1, a)
        assertEquals(PaneTabUiReadiness.NOT_LOADED, PaneTabUiPolicy.readiness(null, rendered = true))
        assertEquals(PaneTabUiReadiness.AMBIGUOUS, PaneTabUiPolicy.readiness(window, rendered = true, ambiguous = true))
        assertEquals(PaneTabUiReadiness.WAITING_DISPLAY, PaneTabUiPolicy.readiness(window.copy(displayId = 0), rendered = true))
        assertEquals(PaneTabUiReadiness.WAITING_TASK, PaneTabUiPolicy.readiness(window.copy(taskId = 0, taskVerified = false), rendered = true))
        assertEquals(PaneTabUiReadiness.WAITING_FRAME, PaneTabUiPolicy.readiness(window.copy(state = BridgeProtocol.WinState.HIBERNATED), rendered = true))
        assertEquals(PaneTabUiReadiness.WAITING_FRAME, PaneTabUiPolicy.readiness(window.copy(state = BridgeProtocol.WinState.MINIMIZED), rendered = true))
        assertEquals(PaneTabUiReadiness.WAITING_FRAME, PaneTabUiPolicy.readiness(window.copy(contentWidth = 0), rendered = true))
        assertEquals(PaneTabUiReadiness.WAITING_FRAME, PaneTabUiPolicy.readiness(window, rendered = false))
        assertEquals(PaneTabUiReadiness.READY, PaneTabUiPolicy.readiness(window, rendered = true))
    }

    @Test
    fun readinessDoesNotTreatASnapshotOrStaleSnapshotAsFirstFrame() {
        val hibernated = win(1, a, state = BridgeProtocol.WinState.HIBERNATED).copy(hasSnapshot = true)
        assertEquals(PaneTabUiReadiness.WAITING_FRAME, PaneTabUiPolicy.readiness(hibernated, rendered = true))
        assertEquals(PaneTabUiReadiness.READY, PaneTabUiPolicy.readiness(hibernated.copy(state = BridgeProtocol.WinState.LIVE), rendered = true))
    }

    @Test
    fun resolutionIsIdentityBasedAndReportsAmbiguityInsteadOfGuessing() {
        assertEquals(PaneTabUiResolutionMatcher.NONE, matcher(PaneTabUiPolicy.resolution(a, listOf(win(1, b)))))
        val one = PaneTabUiPolicy.resolution(a, listOf(win(1, b), win(2, a)))
        assertEquals(2, one.window?.windowId)
        assertFalse(one.ambiguous)
        val two = PaneTabUiPolicy.resolution(a, listOf(win(1, a), win(2, a)))
        assertNull(two.window)
        assertTrue(two.ambiguous)
    }

    private enum class PaneTabUiResolutionMatcher { NONE, LOADED, AMBIGUOUS }
    private fun matcher(resolution: PaneTabResolution): PaneTabUiResolutionMatcher = when {
        resolution.ambiguous -> PaneTabUiResolutionMatcher.AMBIGUOUS
        resolution.window != null -> PaneTabUiResolutionMatcher.LOADED
        else -> PaneTabUiResolutionMatcher.NONE
    }

    // --- marks and titles ------------------------------------------------------------------

    @Test
    fun marksReadOnlySceneRetentionFields() {
        val protectedWindow = win(1, a).copy(manualProtected = true, temporaryProtected = false, appProtected = null)
        val marks = PaneTabUiPolicy.marks(a, protectedWindow, selected = true, pending = false)
        assertTrue(marks.selected)
        assertTrue(marks.protected)
        assertTrue(marks.manualProtected)
        assertFalse(marks.unloaded)
        assertFalse(marks.sleeping)

        val sleepy = PaneTabUiPolicy.marks(a, win(1, a, state = BridgeProtocol.WinState.HIBERNATED), false, false)
        assertTrue(sleepy.hibernated && sleepy.sleeping)
        assertFalse(sleepy.protected)

        val minimized = PaneTabUiPolicy.marks(a, win(1, a, state = BridgeProtocol.WinState.MINIMIZED).copy(temporaryProtected = true), false, true)
        assertTrue(minimized.minimized && minimized.sleeping)
        assertTrue(minimized.temporaryProtected && minimized.protected)
        assertTrue(minimized.pending)

        val unloaded = PaneTabUiPolicy.marks(a, null, false, false)
        assertTrue(unloaded.unloaded)
        assertFalse(unloaded.protected)
        assertFalse(unloaded.sleeping)
    }

    @Test
    fun titlePrefersLabelThenWindowTitleThenPackageLeaf() {
        assertEquals("Alpha", PaneTabUiPolicy.title(a, win(1, a).copy(title = "MainActivity"), mapOf(a.appKey to "Alpha")))
        assertEquals("MainActivity", PaneTabUiPolicy.title(a, win(1, a).copy(title = "MainActivity"), emptyMap()))
        assertEquals("a", PaneTabUiPolicy.title(a, null, emptyMap()))
    }

    // --- seeding ---------------------------------------------------------------------------

    @Test
    fun seedsBothSlotsOnceFromTheCurrentMainWindowsAndLeavesOtherWindowsUngrouped() {
        val previewWindow = win(3, x)
        val windows = listOf(win(1, a), win(2, c), previewWindow)
        val result = reconcile(PaneTabState(), listOf(a, c), seeded = emptySet(), windows = windows, adopt = true)
        assertEquals(listOf(a), result.state.primary.tabs)
        assertEquals(a.key, result.state.primary.selectedKey)
        assertEquals(listOf(c), result.state.secondary.tabs)
        assertEquals(c.key, result.state.secondary.selectedKey)
        assertTrue(result.state.previewRail.isEmpty())
        assertFalse(result.state.contains(x.key))
        assertEquals(setOf(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY), result.seeded)
        assertTrue(result.state.isValid)
    }

    @Test
    fun seedingSkipsAnEmptySlotUntilItsMainWindowExists() {
        val secondWindow = win(2, c)
        val first = reconcile(PaneTabState(), listOf(a, null), seeded = emptySet(), windows = listOf(win(1, a)))
        assertEquals(listOf(a), first.state.primary.tabs)
        assertTrue(first.state.secondary.isEmpty)
        assertEquals(setOf(PaneTabSlot.PRIMARY), first.seeded)

        val second = reconcile(first.state, listOf(a, c), seeded = first.seeded, windows = listOf(win(1, a), secondWindow))
        assertEquals(listOf(c), second.state.secondary.tabs)
        assertEquals(c.key, second.state.secondary.selectedKey)
        assertEquals(setOf(PaneTabSlot.PRIMARY, PaneTabSlot.SECONDARY), second.seeded)
        assertTrue(second.state.isValid)
    }

    @Test
    fun aSeededSlotIsNeverRefilledAfterItsTabsWereExplicitlyMovedToPreview() {
        // The user moved the only primary tab into the preview rail: it stays ungrouped and the
        // already-seeded primary slot does not adopt the window back.
        val before = groups(primary = emptyList(), secondary = listOf(c), secondarySelected = c, preview = listOf(a))
        val windows = listOf(win(1, a), win(2, c))
        val result = reconcile(before, listOf(a, c), windows = windows, adopt = true)
        assertTrue(result.state.primary.isEmpty)
        assertTrue(result.state.isInPreview(a.key))
        assertEquals(listOf(c), result.state.secondary.tabs)
        assertTrue(result.state.isValid)
    }

    @Test
    fun seedingUsesAPreviewEntryWhenTheMainWindowAlreadyLivesInThePreviewRail() {
        val before = groups(preview = listOf(a))
        val result = reconcile(before, listOf(a, null), seeded = emptySet(), windows = listOf(win(1, a)))
        assertEquals(listOf(a), result.state.primary.tabs)
        assertEquals(a.key, result.state.primary.selectedKey)
        assertTrue(result.state.previewRail.isEmpty())
        assertTrue(result.state.isValid)
    }

    @Test
    fun seedingNeverCreatesADuplicateOfAnIdentityOwnedByTheOtherGroup() {
        val before = groups(secondary = listOf(a), secondarySelected = a)
        val result = reconcile(before, listOf(a, null), seeded = emptySet(), windows = listOf(win(1, a)))
        assertTrue(result.state.primary.isEmpty)
        assertEquals(listOf(a), result.state.secondary.tabs)
        assertTrue(result.state.isValid)
    }

    // --- reconciliation --------------------------------------------------------------------

    @Test
    fun selectionFollowsTheMainWindowWhenItIsAlreadyOneOfTheGroupsTabs() {
        val before = groups(primary = listOf(a, b), primarySelected = a, secondary = listOf(c), secondarySelected = c)
        val result = reconcile(before, listOf(b, c), windows = listOf(win(1, a), win(2, b), win(3, c)))
        assertEquals(b.key, result.state.primary.selectedKey)
        assertEquals(c.key, result.state.secondary.selectedKey)
        assertTrue(result.state.isValid)
    }

    @Test
    fun unloadedTabsSurviveReconciliationUntouched() {
        val before = groups(primary = listOf(a, d), primarySelected = a, secondary = listOf(c), secondarySelected = c)
        val result = reconcile(before, listOf(a, c), windows = listOf(win(1, a), win(2, c)))
        assertEquals(listOf(a, d), result.state.primary.tabs)
        assertFalse(result.state.loadedKeys(listOf(win(1, a), win(2, c))).contains(d.key))
        assertTrue(result.state.unloadedKeys(listOf(win(1, a), win(2, c))).contains(d.key))
        assertTrue(result.state.isValid)
    }

    @Test
    fun reciprocalPaneSwapMovesWholeGroupsWithTheirWindows() {
        val before = groups(
            primary = listOf(a, b), primarySelected = a,
            secondary = listOf(c, d), secondarySelected = c,
        )
        val windows = listOf(win(1, a), win(2, b), win(3, c), win(4, d))
        val result = reconcile(before, listOf(c, a), windows = windows)
        assertEquals(listOf(c, d), result.state.primary.tabs)
        assertEquals(c.key, result.state.primary.selectedKey)
        assertEquals(listOf(a, b), result.state.secondary.tabs)
        assertEquals(a.key, result.state.secondary.selectedKey)
        assertTrue(result.state.isValid)
    }

    @Test
    fun aStableUngroupedMainWindowIsAdoptedOnlyWhenAllowed() {
        val before = groups(primary = listOf(a, b), primarySelected = a, secondary = listOf(c), secondarySelected = c)
        val windows = listOf(win(1, a), win(2, b), win(3, c), win(4, x))

        val suppressed = reconcile(before, listOf(x, c), windows = windows, adopt = false)
        assertEquals(listOf(a, b), suppressed.state.primary.tabs)
        assertEquals(a.key, suppressed.state.primary.selectedKey)

        val adopted = reconcile(before, listOf(x, c), windows = windows, adopt = true)
        assertEquals(listOf(a, b, x), adopted.state.primary.tabs)
        assertEquals(x.key, adopted.state.primary.selectedKey)
        assertEquals(c.key, adopted.state.secondary.selectedKey)
        assertTrue(adopted.state.isValid)
    }

    @Test
    fun aPendingSwitchIsNeverOverwrittenOrAdoptedOver() {
        val pendingState = groups(primary = listOf(a, b), primarySelected = a, secondary = listOf(c), secondarySelected = c)
            .let { it.requestSwitch(PaneTabSlot.PRIMARY, b.key).state }
        val windows = listOf(win(1, a), win(2, b), win(3, c), win(4, x))
        // Even though b is already the visible main window, only commitSwitch may change selection.
        val result = reconcile(pendingState, listOf(b, c), windows = windows, adopt = true)
        assertSame(pendingState, result.state)
        assertEquals(a.key, result.state.primary.selectedKey)
        assertEquals(b.key, result.state.pendingSwitch?.key)
        assertFalse(result.state.contains(x.key))
        assertTrue(result.state.isValid)
    }

    @Test
    fun pendingSwitchForAnotherSlotStillBlocksReconciliation() {
        val pendingState = groups(primary = listOf(a), primarySelected = a, secondary = listOf(c, d), secondarySelected = c)
            .let { it.requestSwitch(PaneTabSlot.SECONDARY, d.key).state }
        val result = reconcile(pendingState, listOf(a, b), windows = listOf(win(1, a), win(2, b), win(3, c), win(4, d)), adopt = true)
        assertSame(pendingState, result.state)
        assertEquals(d.key, result.state.pendingSwitch?.key)
    }

    @Test
    fun aWindowInThePreviewRailIsNotAdoptedIntoAGroup() {
        val before = groups(primary = listOf(b), primarySelected = b, secondary = listOf(c), secondarySelected = c, preview = listOf(a))
        val result = reconcile(before, listOf(a, c), windows = listOf(win(1, a), win(2, b), win(3, c)), adopt = true)
        assertEquals(listOf(b), result.state.primary.tabs)
        assertTrue(result.state.isInPreview(a.key))
        assertTrue(result.state.isValid)
    }

    // --- candidates ------------------------------------------------------------------------

    @Test
    fun candidatesOfferPreviewEntriesUnloadedEntriesAndUngroupedWindowsWithoutDuplicates() {
        val before = groups(
            primary = listOf(a), primarySelected = a,
            secondary = listOf(c), secondarySelected = c,
            preview = listOf(b, d),
        )
        val windows = listOf(win(1, a), win(2, b), win(3, c), win(4, x))
        val candidates = PaneTabUiPolicy.candidates(before, windows, excludeIds = setOf(1))
        val keys = candidates.map { it.entry.key }
        assertEquals(keys.distinct(), keys)
        assertTrue(candidates.any { it.entry.key == b.key && it.fromPreview && it.window?.windowId == 2 })
        assertTrue(candidates.any { it.entry.key == d.key && it.fromPreview && it.window == null })
        assertTrue(candidates.any { it.entry.key == x.key && !it.fromPreview })
        assertFalse(candidates.any { it.entry.key == a.key })
        assertFalse(candidates.any { it.entry.key == c.key })
    }

    @Test
    fun candidatesExcludeTheOtherMainPanesWindow() {
        val before = groups(primary = listOf(a), primarySelected = a, secondary = listOf(c), secondarySelected = c)
        val windows = listOf(win(1, a), win(2, c), win(3, x))
        val forPrimary = PaneTabUiPolicy.candidates(before, windows, excludeIds = setOf(2))
        assertFalse(forPrimary.any { it.entry.key == c.key })
        assertTrue(forPrimary.any { it.entry.key == x.key })
    }

    // --- other slot ------------------------------------------------------------------------

    @Test
    fun otherSlotIsIntactOnlyWhenItsLoadedSelectionStillOccupiesIt() {
        val state = groups(primary = listOf(a, b), primarySelected = a, secondary = listOf(c), secondarySelected = c)
        val windows = listOf(win(1, a), win(2, b), win(3, c))
        assertTrue(PaneTabUiPolicy.otherSlotIntact(state, PaneTabSlot.PRIMARY, listOf(1, 3), windows))
        assertFalse(PaneTabUiPolicy.otherSlotIntact(state, PaneTabSlot.PRIMARY, listOf(1, 2), windows))
        val unloadedState = groups(primary = listOf(a), primarySelected = a, secondary = listOf(d), secondarySelected = d)
        assertTrue(PaneTabUiPolicy.otherSlotIntact(unloadedState, PaneTabSlot.PRIMARY, listOf(1), windows))
        assertEquals(PaneTabSlot.SECONDARY, PaneTabUiPolicy.other(PaneTabSlot.PRIMARY))
    }
}
