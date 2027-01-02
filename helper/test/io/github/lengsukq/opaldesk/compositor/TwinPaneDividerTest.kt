package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.MultitaskLayoutBook
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import org.junit.Assert.*
import org.junit.Test

class TwinPaneDividerTest {
    private fun plan(preset: MultitaskPreset, ratio: Int, count: Int = 3,
        width: Int = 1920, height: Int = 1080) = requireNotNull(MultitaskLayoutPolicy.plan(
        width, height, 1f, 0f, (1..count).toList(), 0, preset, splitPermille = ratio))

    @Test fun defaultIsEqualAndEachTwinVariantResizesTheRealNativePanesWithoutMovingTheRail() {
        for (preset in listOf(MultitaskPreset.TWIN, MultitaskPreset.TWIN_LEFT)) {
            val auto = plan(preset, 0)
            val changed = plan(preset, 600)
            val a = changed.slots.getValue(1)
            val b = changed.slots.getValue(2)
            assertTrue(kotlin.math.abs(auto.slots.getValue(1).width - auto.slots.getValue(2).width) <= 1)
            assertEquals(auto.slots[3], changed.slots[3])
            assertEquals(a.right, b.left)
            assertEquals(.6f, a.width.toFloat() / (a.width + b.width), .002f)
            assertEquals(a.right, changed.twinDivider!!.boundary)
            assertEquals(a, changed.nativeReference)
            assertEquals(2, changed.dropTarget(1, Offset(b.left + 1f, b.top + 1f)))
        }
    }

    @Test fun collapseToOneAndSmallScreensNeverExposeADeadDividerOrChangeLegacyGrid() {
        val oneMain = plan(MultitaskPreset.TWIN, 700, 1)
        assertNull(oneMain.twinDivider)
        assertEquals(plan(MultitaskPreset.TWIN, 700, 2).slots[2], oneMain.newAppRail)
        assertNull(plan(MultitaskPreset.TWIN, 700, width = 480).twinDivider)
        assertNull(plan(MultitaskPreset.GRID4, 700).twinDivider)
        val fallback = plan(MultitaskPreset.STACKED, 600, width = 1920, height = 330)
        assertNull(fallback.twinDivider)
        val constrained = plan(MultitaskPreset.TWIN, 200, 2, 670, 600)
        assertTrue(constrained.slots.getValue(1).width >= MultitaskGridPlanner.MAIN_MIN_PX)
        val split = plan(MultitaskPreset.TWIN, 0)
        val drag = MultitaskSplitDrag(split)
        drag.move(100f)
        assertNotNull(drag.result())
        assertEquals(0, split.splitPermille)
        assertEquals(MultitaskDividerIntent.RESIZE, MultitaskDividerIntent.at(Offset(100f, 2f), 5f, true))
        assertEquals(MultitaskDividerIntent.PASS, MultitaskDividerIntent.at(Offset(2f, 100f), 5f, true))
    }

    @Test fun ratiosSurviveSlotRoundTripWithoutMixingStackedOrMirroredPresets() {
        val book = MultitaskLayoutBook().withSplit(MultitaskPreset.TWIN, 619)
            .withSplit(MultitaskPreset.TWIN_LEFT, 302).withSplit(MultitaskPreset.STACKED, 670)
        val slots = ProfileConfigStore.defaultSlots().map { if (it.id == 2) it.copy(multitaskLayouts = book) else it }
        val stored = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(ProfileStoreState(slots = slots)))!!
        val saved = stored.slots[2].multitaskLayouts
        assertEquals(619, saved.splitFor(MultitaskPreset.TWIN))
        assertEquals(302, saved.splitFor(MultitaskPreset.TWIN_LEFT))
        assertEquals(670, saved.splitFor(MultitaskPreset.STACKED))
        assertEquals(0, stored.slots[0].multitaskLayouts.splitFor(MultitaskPreset.TWIN))
    }
}
