package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.prefs.AudioSlotRevision
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.persistCastAudioDestination
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.ui.CastDestinationContext
import org.junit.Assert.*
import org.junit.Test

class CastAudioDestinationTest {
    @Test fun codecDefaultsLegacySlotsToTheReceiverAndRoundTripsOnlyTheChosenSlot() {
        val legacy = requireNotNull(ProfileConfigStore.fromJson(
            """{"version":4,"activeProfileId":0,"profiles":[{"id":0},{"id":1}]}"""))
        assertTrue(legacy.slots.none { it.displayPreferences.castAudioOnPhone })
        val slots = ProfileConfigStore.defaultSlots().map { it.copy(
            displayPreferences = it.displayPreferences.copy(castAudioOnPhone = it.id == 3)) }
        val restored = requireNotNull(ProfileConfigStore.fromJson(ProfileConfigStore.toJson(
            ProfileStoreState(activeSlotId = 3, slots = slots, workingConfig = slots[3]))))
        assertTrue(restored.workingConfig.displayPreferences.castAudioOnPhone)
        assertEquals(listOf(3), restored.slots.filter { it.displayPreferences.castAudioOnPhone }.map { it.id })
    }

    @Test fun lateUiAcknowledgementsCannotChangeTheNewSlot() {
        val initial = ProfileConfigStore.stateFlow.value
        try {
            ProfileConfigStore.loadSlot(null, 2)
            val saved = ProfileConfigStore.workingConfig.displayPreferences.castAudioOnPhone
            val before = ProfileConfigStore.stateFlow.value.loadRevision
            assertFalse(ProfileConfigStore.persistCastAudioDestination(null, AudioSlotRevision(3, before), !saved))
            ProfileConfigStore.loadSlot(null, 3)
            ProfileConfigStore.loadSlot(null, 2)
            assertFalse(ProfileConfigStore.persistCastAudioDestination(null, AudioSlotRevision(2, before), !saved))
            assertEquals(saved, ProfileConfigStore.workingConfig.displayPreferences.castAudioOnPhone)
            val current = AudioSlotRevision(2, ProfileConfigStore.stateFlow.value.loadRevision)
            assertTrue(ProfileConfigStore.persistCastAudioDestination(null, current, !saved))
            assertEquals(!saved, ProfileConfigStore.stateFlow.value.activeSavedSlot.displayPreferences.castAudioOnPhone)
        } finally {
            ProfileConfigStore.publishImport(initial)
        }
    }

    @Test fun onlyNativeCastAndCarlinkExposeAnActiveTransportSwitch() {
        fun mode(native:Boolean=false, plugin:String?=null, projection:Boolean=false, game:Boolean=false, external:Boolean=false) =
            CastDestinationContext.resolve(native,plugin,projection,game,external)
        assertEquals(CastDestinationContext.OPALCAST, mode(native=true, external=true))
        assertEquals(CastDestinationContext.CARLINK, mode(plugin="iccoa", projection=true, external=true))
        for (plugin in listOf("airplay","carplay","other")) assertEquals(CastDestinationContext.SYSTEM_MANAGED,mode(plugin=plugin))
        assertEquals(CastDestinationContext.SYSTEM_MANAGED, mode(projection=true))
        assertEquals(CastDestinationContext.SYSTEM_MANAGED, mode(game=true))
        assertEquals(CastDestinationContext.SYSTEM_MANAGED, mode(external=true))
        assertEquals(CastDestinationContext.SLOT_PREFERENCE,mode())
    }
}
