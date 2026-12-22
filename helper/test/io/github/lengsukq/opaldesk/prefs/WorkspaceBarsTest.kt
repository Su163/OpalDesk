package io.github.lengsukq.opaldesk.prefs

import org.junit.Assert.*
import org.junit.Test

class WorkspaceBarsTest {
    private val monitorBars = WorkspaceBars(DockPosition.BOTTOM, true)
    private val carBars = WorkspaceBars(DockPosition.LEFT, false)
    private fun switch(state: ProfileStoreState, slot: Int) =
        state.copy(activeSlotId = slot, workingConfig = state.slots[slot], loadRevision = state.loadRevision + 1)
    private fun edit(state: ProfileStoreState, bars: WorkspaceBars?) =
        requireNotNull(state.withSlotAppearance(state.activeSlotId, state.loadRevision, false) { it.copy(bars = bars) })

    @Test fun externalAndCastRestoreDifferentBarsEvenWithNoWindows() {
        val monitor = ProfileConfigStore.resolveDisplayTarget(true, false, externalDisplayName = "Screen")
        val car = ProfileConfigStore.resolveDisplayTarget(false, true, remotePeerName = "Car receiver")
        val initial = ProfileStoreState()
        val monitorId = ProfileConfigStore.resolveSlotIdForTarget(monitor, initial)
        val carId = ProfileConfigStore.resolveSlotIdForTarget(car, initial)
        assertNotEquals(monitorId, carId)
        val first = edit(switch(initial, monitorId), monitorBars)
        val second = edit(switch(first, carId), carBars)
        val cold = requireNotNull(ProfileConfigStore.fromJson(ProfileConfigStore.toJson(second)))
        assertEquals(monitorBars, cold.slots[monitorId].appearance.bars)
        assertEquals(carBars, cold.slots[carId].appearance.bars)
        assertNull(cold.slots[0].appearance.bars)
        assertTrue(cold.slots.all { it.savedLayout.isEmpty() })
        assertEquals(carBars, cold.workingConfig.appearance.bars)
    }

    @Test fun projectionOutputDoesNotBorrowHdmiOrPhoneBarsWhenNativeCastIsDisconnected() {
        val monitor = DisplayTargetIdentity("ext:monitor", "Monitor", 1)
        val state = ProfileStoreState()
        val stream = io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus(desktopDisplayId = 72, projectionTrackpadToken = 15)
        fun target(id: Int, status: io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus = stream) =
            status.projectionProfileTarget(monitor, id, "carlink", state.slots)
        assertEquals(monitor, target(0))
        assertEquals(monitor, target(72, stream.copy(projectionTrackpadToken = 0)))
        assertEquals(DisplayTargetIdentity("projection:carlink", "carlink", 3), target(72))
        assertEquals(target(72), target(93, stream.copy(desktopDisplayId = 93, projectionTrackpadToken = 24)))
        val oldBinding = state.slots.map { if (it.id == 2) it.copy(boundTargets = listOf(monitor.key)) else it }
        val preserved = stream.projectionProfileTarget(monitor, 72, "carlink", oldBinding)
        assertEquals(2, preserved.defaultSlotId)
        val rebound = state.copy(slots = oldBinding.map { if (it.id == 4) it.copy(boundTargets = listOf(preserved.key)) else it })
        assertEquals(4, ProfileConfigStore.resolveSlotIdForTarget(preserved, rebound))
    }

    @Test fun turningMemoryOffClearsOnlyThisSlotAndRejectsStaleEditors() {
        val external = edit(switch(ProfileStoreState(), 1), monitorBars)
        val car = edit(switch(external, 3), carBars)
        assertNull(car.withSlotAppearance(1, external.loadRevision, false) { it.copy(bars = null) })
        val dirty = car.copy(workingConfig = car.workingConfig.copy(windowDpiScalePct = 160), hasUnsavedChanges = true)
        val shared = edit(dirty, null)
        assertNull(shared.workingConfig.appearance.bars)
        assertNull(shared.slots[3].appearance.bars)
        assertEquals(monitorBars, shared.slots[1].appearance.bars)
        assertEquals(100, shared.slots[3].windowDpiScalePct)
        assertEquals(160, shared.workingConfig.windowDpiScalePct)
        assertTrue(shared.hasUnsavedChanges)
        assertFalse(ProfileConfigStore.toJson(shared).substringAfter("\"id\":3,").substringBefore("\"id\":4,").contains("slotDockEdge"))
    }

    @Test fun oldOrIncompleteSettingsDoNotInventAnOverride() {
        val old = requireNotNull(ProfileConfigStore.fromJson("""{"version":4,"profiles":[{"id":0}]}"""))
        assertNull(old.workingConfig.appearance.bars)
        listOf(null to true, "LEFT" to null, "future" to true, 123 to false, "LEFT" to "false").forEach {
            assertNull(WorkspaceBars.fromSaved(it.first, it.second))
        }
        assertEquals(carBars, WorkspaceBars.fromSaved("LEFT", false))
        assertEquals(monitorBars, WorkspaceBars.fromSaved("TOP", true))
    }

    @Test fun stageVisibilityAndDockEdgeConflictsRetainTheirUsualPrecedence() {
        val topDock = WorkspaceBars(DockPosition.TOP, false)
        assertEquals(monitorBars, topDock.withTopBar(true))
        assertEquals(DockPosition.LEFT, carBars.withTopBar(true).position)
        assertFalse(StageModeConfig().topVisible(true, carBars.topVisible))
        assertTrue(StageModeConfig(top = StageBarVisibility.SHOW).topVisible(true, carBars.topVisible))
        assertFalse(StageModeConfig(top = StageBarVisibility.HIDE).topVisible(true, monitorBars.topVisible))
        assertEquals(DockPosition.BOTTOM, DockCustomizationStore.resolveEffectivePosition(carBars.position, true, false))
    }

    @Test fun selectiveAppearanceBackupIsIndependentOfWindowMemoryAndBindings() {
        val sourceSlot = edit(switch(ProfileStoreState(), 3), carBars).workingConfig.copy(boundTargets = listOf("cast:private"))
        val key = BackupKey(BackupType.APPEARANCE, 3)
        val fields = BackupProfiles.collect(sourceSlot, WorkspaceMemoryState()).getValue(key)
        assertEquals("LEFT", fields["slotDockEdge"])
        assertEquals(false, fields["slotTopVisible"])
        assertFalse(fields.containsKey("boundTargets"))
        val decoded = BackupProfiles.decode(key, fields)
        val dest = sourceSlot.copy(appearance = WorkspaceSlotAppearance(), maxVdCount = 2, boundTargets = listOf("cast:other"))
        val applied = BackupProfiles.apply(dest, key, decoded)
        assertEquals(carBars, applied.appearance.bars)
        assertEquals(dest.boundTargets, applied.boundTargets)
        assertEquals(2, applied.maxVdCount)
    }
}
