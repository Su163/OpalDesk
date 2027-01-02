package io.github.lengsukq.opaldesk.external

import io.github.lengsukq.opaldesk.prefs.*
import org.junit.Assert.*
import org.junit.Test

class LocalCanvasViewportTest {
    private val spec = CustomResolutionSpec(1920, 1200)

    @Test fun physicalPanelIsNeverOverriddenButLogicalSizeAndInputAgree() {
        for ((w, h) in listOf(1920 to 1200, 2560 to 1600, 2400 to 1080, 1080 to 2400, 1768 to 2208)) {
            val fit = LocalCanvasViewport.fit(w, h, spec)
            assertEquals(1920, fit.width)
            assertEquals(1200, fit.height)
            assertEquals(w.toFloat(), fit.width * fit.scale + 2 * fit.left, .01f)
            assertEquals(h.toFloat(), fit.height * fit.scale + 2 * fit.top, .01f)
            assertTrue(fit.left >= -.001f && fit.top >= -.001f)
            assertTrue(kotlin.math.min(fit.left, fit.top) < .001f)
            val x = 1641f
            val y = 1132f
            val mapped = requireNotNull(fit.rendererPoint(x * fit.scale + fit.left, y * fit.scale + fit.top))
            assertEquals(x, mapped.first, .001f)
            assertEquals(y, mapped.second, .001f)
            assertNull(fit.rendererPoint(fit.left - 1f, fit.top))
            assertNull(fit.rendererPoint(fit.left, fit.top - 1f))
            assertNull(fit.rendererPoint(Float.NaN, fit.top))
            assertEquals(LocalCanvasViewport(w, h, 1f, 0f, 0f), LocalCanvasViewport.fit(w, h, null))
        }
    }

    @Test fun slotZeroRoundTripsWithoutGeneratingAnyLocalPhysicalOrRemoteDisplayRequest() {
        val local = ProfileConfigStore.defaultSlots()[0].copy(localCanvasResolution = spec)
        val slots = ProfileConfigStore.defaultSlots().map { if (it.id == 0) local else it }
        val decoded = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(ProfileStoreState(slots = slots)))!!
        assertEquals(spec, decoded.slots[0].localCanvasResolution)
        assertNull(decoded.slots[0].customResolution)
        assertNull(decoded.slots[1].localCanvasResolution)
        for (ch in ResolutionOutputChannel.entries) {
            assertEquals(SlotResolutionAction.NoOp, SlotResolutionPolicy.evaluate(
                SlotResolutionEvalInput(ch, decoded.slots[0], 1280, 720, 60)))
        }
        val legacy = ProfileConfigStore.fromJson("""{"version":4,"activeProfileId":0,"profiles":[{"id":0,"customResWidth":1920,"customResHeight":1200}]}""")!!
        assertNull(legacy.activeSavedSlot.localCanvasResolution)
        assertNull(LocalCanvasResolutionPrefs.parse(1, 1))
        assertNull(LocalCanvasResolutionPrefs.parse(1921, 1200))
    }

    @Test fun smartAutoAdaptResetsOnlyTheCurrentSlotAndKeepsItsExternalSavedPreset() {
        val old = ProfileConfigStore.stateFlow.value
        try {
            ProfileConfigStore.loadSlot(null, 0)
            val localRevision = ProfileConfigStore.stateFlow.value.loadRevision
            assertTrue(LocalCanvasResolutionPrefs.save(null, localRevision, spec))
            ProfileConfigStore.loadSlot(null, 1)
            val ext = ProfileConfigStore.persistSlotResolutionConfig(null, 1, CustomResolutionSpec(1280, 720, 60),
                autoCustomResolutionEnabled = true, externalNative1To1 = true)
            assertFalse(ProfileConfigStore.resetActiveResolutionToAuto(null, 0, localRevision))
            assertTrue(ProfileConfigStore.resetActiveResolutionToAuto(null, 1, ProfileConfigStore.stateFlow.value.loadRevision))
            var current = ProfileConfigStore.stateFlow.value
            assertFalse(current.activeSavedSlot.autoCustomResolutionEnabled)
            assertFalse(current.activeSavedSlot.externalNative1To1)
            assertEquals(ext.customResolution, current.activeSavedSlot.customResolution)
            assertEquals(spec, current.slots[0].localCanvasResolution)
            ProfileConfigStore.loadSlot(null, 0)
            assertTrue(ProfileConfigStore.resetActiveResolutionToAuto(null, 0, ProfileConfigStore.stateFlow.value.loadRevision))
            current = ProfileConfigStore.stateFlow.value
            assertNull(current.workingConfig.localCanvasResolution)
            assertNull(current.activeSavedSlot.localCanvasResolution)
            assertEquals(ext.customResolution, current.slots[1].customResolution)
        } finally {
            synchronized(ProfileConfigStore.lock) { ProfileConfigStore.publishImport(old) }
        }
    }

    @Test fun localApplyAndRestoreRespectStaleSlotOwnerAndKeepRemotePreset() {
        val old = ProfileConfigStore.stateFlow.value
        try {
            ProfileConfigStore.loadSlot(null, 0)
            val rev = ProfileConfigStore.stateFlow.value.loadRevision
            assertTrue(LocalCanvasResolutionPrefs.save(null, rev, spec))
            ProfileConfigStore.loadSlot(null, 1)
            assertFalse(LocalCanvasResolutionPrefs.save(null, rev, null))
            val external = ProfileConfigStore.persistSlotResolutionConfig(null, 1, CustomResolutionSpec(1280, 720, 60),
                autoCustomResolutionEnabled = true)
            assertEquals(1280, external.customResolution!!.width)
            ProfileConfigStore.loadSlot(null, 0)
            val current = ProfileConfigStore.stateFlow.value
            assertEquals(spec, current.activeSavedSlot.localCanvasResolution)
            assertTrue(LocalCanvasResolutionPrefs.save(null, current.loadRevision, null))
            assertNull(ProfileConfigStore.stateFlow.value.activeSavedSlot.localCanvasResolution)
            assertEquals(external.customResolution, ProfileConfigStore.stateFlow.value.slots[1].customResolution)
        } finally {
            synchronized(ProfileConfigStore.lock) { ProfileConfigStore.publishImport(old) }
        }
    }
}
