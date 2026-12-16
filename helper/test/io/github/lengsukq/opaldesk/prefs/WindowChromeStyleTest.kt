package io.github.lengsukq.opaldesk.prefs

import org.junit.Assert.*
import org.junit.Test

class WindowChromeStyleTest {
    @Test fun legacyProfileKeepsClassicAndUnknownValuesDoNotShowSetup() {
        val legacy = ProfileConfigStore.fromJson("""{"version":4,"profiles":[{"id":0,"name":"Legacy"}]}""")!!
        assertEquals(WindowChromeStyle.STANDARD, legacy.workingConfig.windowChromeStyle)
        assertEquals(WindowChromeStyle.STANDARD, WindowChromeStyle.fromSaved("FUTURE_STYLE"))
    }

    @Test fun newProfileChoiceRoundTripsAndDoesNotCopyToAnotherSlotOrSaveWorkingChanges() {
        val before = ProfileStoreState(loadRevision = 7).let {
            it.copy(workingConfig = it.workingConfig.copy(windowDpiScalePct = 160), hasUnsavedChanges = true)
        }
        val chosen = before.withWindowChromeStyle(0, 7, WindowChromeStyle.MINIMAL, true)!!
        assertEquals(WindowChromeStyle.MINIMAL, chosen.workingConfig.windowChromeStyle)
        assertEquals(160, chosen.workingConfig.windowDpiScalePct)
        assertEquals(100, chosen.slots[0].windowDpiScalePct)
        assertTrue(chosen.hasUnsavedChanges)
        assertNull(chosen.slots[1].windowChromeStyle)
        val disk = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(chosen))!!
        assertEquals(WindowChromeStyle.MINIMAL, disk.workingConfig.windowChromeStyle)
        assertNull(disk.slots[1].windowChromeStyle)
        assertNull(chosen.withWindowChromeStyle(0, 7, WindowChromeStyle.STANDARD, true))
    }

    @Test fun staleEntryCannotOverwriteNewSlotAndSkipPersistsClassic() {
        val slots = ProfileConfigStore.defaultSlots()
        val before = ProfileStoreState(1, slots, slots[1], loadRevision = 8)
        assertNull(before.withWindowChromeStyle(0, 7, WindowChromeStyle.MINIMAL, true))
        assertNull(before.withWindowChromeStyle(1, 7, WindowChromeStyle.MINIMAL, true))
        val skipped = before.withWindowChromeStyle(1, 8, WindowChromeStyle.STANDARD, true)!!
        val restored = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(skipped))!!
        assertEquals(WindowChromeStyle.STANDARD, restored.workingConfig.windowChromeStyle)
        assertNull(restored.slots[0].windowChromeStyle)
    }
}
