package io.github.lengsukq.opaldesk.prefs

import org.junit.Assert.*
import org.junit.Test

class WindowChromeSizesTest {
    private val classic = WindowChromeStyle.STANDARD
    private val minimal = WindowChromeStyle.MINIMAL

    @Test fun independentSizesSurviveStyleChangesSlotSwitchesAndReloadWithoutSavingOtherEdits() {
        val slots = ProfileConfigStore.defaultSlots()
        val start = ProfileStoreState(1, slots, slots[1].copy(targetFps = 57), hasUnsavedChanges = true, loadRevision = 9)
        val edited = start.withSlotAppearance(1, 9, false) {
            it.copy(windowChrome = classic, chromeSizes = it.chromeSizes.withHeight(classic, 47))
        }!!.withSlotAppearance(1, 9, false) {
            it.copy(windowChrome = minimal, chromeSizes = it.chromeSizes.withHeight(minimal, 16))
        }!!
        assertTrue(edited.hasUnsavedChanges)
        assertEquals(57, edited.workingConfig.targetFps)
        assertEquals(slots[1].targetFps, edited.activeSavedSlot.targetFps)
        val loaded = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(edited))!!
        assertEquals(WindowChromeSizes(47, 16), loaded.workingConfig.appearance.chromeSizes)
        assertEquals(WindowChromeSizes.defaults, loaded.slots[0].appearance.chromeSizes)
        val elsewhere = loaded.copy(activeSlotId = 0, workingConfig = loaded.slots[0], loadRevision = 10)
        assertNull(elsewhere.withSlotAppearance(1, 9, false) { it.copy(chromeSizes = WindowChromeSizes.defaults) })
        val resetClassic = loaded.withSlotAppearance(1, loaded.loadRevision, false) {
            it.copy(windowChrome = classic, chromeSizes = it.chromeSizes.withHeight(classic, WindowChromeSizes.defaults.classicDp))
        }!!
        val wire = ProfileConfigStore.toJson(resetClassic)
        assertFalse(wire.contains("\"slotClassicHeaderDp\""))
        assertTrue(wire.contains("\"slotMinimalHeaderDp\":16"))
        assertEquals(WindowChromeSizes(36, 16), ProfileConfigStore.fromJson(wire)!!.workingConfig.appearance.chromeSizes)
    }

    @Test fun legacySlotsDefaultAndInvalidHeightDoesNotCorruptOtherStyle() {
        val legacy = ProfileConfigStore.fromJson("""{"profiles":[{"id":0,"windowChromeStyle":"MINIMAL"}]}""")!!
        assertEquals(WindowChromeSizes(36, 20), legacy.workingConfig.appearance.chromeSizes)
        val damaged = ProfileConfigStore.fromJson("""{"profiles":[{"id":0,"slotClassicHeaderDp":999,"slotMinimalHeaderDp":15}]}""")!!
        assertEquals(WindowChromeSizes(36, 15), damaged.workingConfig.appearance.chromeSizes)
        assertEquals(WindowChromeSizes(52,14), WindowChromeSizes.defaults.withHeight(classic, 99).withHeight(minimal, -1))
    }

    @Test fun appearanceBackupIncludesBothStylesButNotAppBoundsAndAcceptsLegacyBackups() {
        val slot = ProfileConfigStore.defaultSlots()[2]
        val edited = slot.copy(appearance = slot.appearance.copy(windowChrome = minimal, chromeSizes = WindowChromeSizes(44, 28)))
        val key = BackupKey(BackupType.APPEARANCE, slot.id)
        val fields = BackupProfiles.collect(edited, WorkspaceMemoryState()).getValue(key)
        assertFalse(fields.containsKey("appWindowBounds"))
        val imported = BackupProfiles.apply(slot, key, BackupProfiles.decode(key, fields))
        assertEquals(edited.appearance, imported.appearance)
        assertEquals(WindowChromeSizes.defaults, BackupProfiles.decode(key, mapOf("windowChromeStyle" to "MINIMAL")).appearance.chromeSizes)
        assertThrows(IllegalArgumentException::class.java) {
            BackupProfiles.decode(key, fields + ("slotMinimalHeaderDp" to 400L))
        }
    }
}
