package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.compositor.MultitaskPreset
import io.github.lengsukq.opaldesk.external.CustomResolutionSpec
import io.github.lengsukq.opaldesk.prefs.*
import org.junit.Assert.*
import org.junit.Test

/** The three workspace features share a settings file but never own each other's values. */
class IntegratedProfileRoundTripTest {
    @Test fun localCanvasAndProjectionAudioSurviveIndependentLayoutEditsOnAnUpgradedProfile() {
        val store = ProfileConfigStore
        val before = store.stateFlow.value
        val legacy = """{"version":4,"activeProfileId":0,"profiles":[{"id":0},{"id":3}]}"""
        try {
            store.publishImport(requireNotNull(store.fromJson(legacy)))
            assertTrue(store.stateFlow.value.slots.none { it.displayPreferences.castAudioOnPhone })
            val canvas = CustomResolutionSpec(1920, 1200)
            store.loadSlot(null, 0)
            val localRevision = store.stateFlow.value.loadRevision
            assertTrue(LocalCanvasResolutionPrefs.save(null, localRevision, canvas))

            store.loadSlot(null, 3)
            val cast = store.stateFlow.value
            val grant = AudioSlotRevision(cast.activeSlotId, cast.loadRevision)
            assertTrue(store.persistCastAudioDestination(null, grant, true))
            val owned = store.stateFlow.value
            val previousLayout = owned.workingConfig.multitaskLayouts
            val updatedLayout = previousLayout.withSplit(MultitaskPreset.TWIN_LEFT, 612)
            store.publishImport(requireNotNull(owned.withMultitaskLayouts(3, previousLayout, updatedLayout)))

            store.loadSlot(null, 0)
            assertFalse(store.persistCastAudioDestination(null, grant, false))
            assertFalse(LocalCanvasResolutionPrefs.save(null, localRevision, null))
            val restored = requireNotNull(store.fromJson(store.toJson(store.stateFlow.value)))
            assertEquals(canvas, restored.activeSavedSlot.localCanvasResolution)
            assertNull(restored.activeSavedSlot.customResolution)
            assertFalse(restored.activeSavedSlot.displayPreferences.castAudioOnPhone)
            assertEquals(0, restored.activeSavedSlot.multitaskLayouts.splitFor(MultitaskPreset.TWIN_LEFT))
            assertEquals(listOf(3), restored.slots.filter { it.displayPreferences.castAudioOnPhone }.map { it.id })
            assertNull(restored.slots[3].localCanvasResolution)
            assertEquals(612, restored.slots[3].multitaskLayouts.splitFor(MultitaskPreset.TWIN_LEFT))
        } finally {
            synchronized(store.lock) { store.publishImport(before) }
        }
    }
}
