package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneTabLayoutsTest {
    private val a = tabEntry("app.a")
    private val b = tabEntry("app.b")
    private val c = tabEntry("app.c")
    private val d = tabEntry("app.d")

    private fun layout(preset: MultitaskPreset, mainCapacity: Int = 2) = MultitaskLayout(
        toolbar = WindowRect(0, 0, 1200, 48),
        main = WindowRect(0, 48, 1200, 800),
        slots = emptyMap(),
        order = emptyList(),
        page = 0,
        pages = 1,
        horizontalRail = false,
        preset = preset,
        mainCapacity = mainCapacity,
    )

    @Test
    fun onlyTwinAndStackedPresetFamiliesSupportTabGroups() {
        val expected = setOf(
            MultitaskPreset.TWIN,
            MultitaskPreset.TWIN_LEFT,
            MultitaskPreset.STACKED,
            MultitaskPreset.STACKED_RIGHT,
        )
        assertEquals(expected, PaneTabLayouts.supportedPresets)
        for (preset in MultitaskPreset.entries) {
            assertEquals(preset.name, preset in expected, PaneTabLayouts.supports(preset))
            assertEquals(preset.name, if (preset in expected) preset else null, PaneTabLayouts.capability(preset)?.preset)
        }
        assertFalse(PaneTabLayouts.supports(null as MultitaskPreset?))
        assertNull(PaneTabLayouts.capability(null as MultitaskPreset?))
        assertNull(PaneTabLayouts.capability(MultitaskPreset.AUTO))
        assertNull(PaneTabLayouts.capability(MultitaskPreset.LEFT))
        assertNull(PaneTabLayouts.capability(MultitaskPreset.TOP))
        assertNull(PaneTabLayouts.capability(MultitaskPreset.DUAL))
        assertNull(PaneTabLayouts.capability(MultitaskPreset.GRID4))
        assertNull(PaneTabLayouts.capability(MultitaskPreset.GRID6_RIGHT))
        assertNull(PaneTabLayouts.capability(MultitaskPreset.MIXED4_LEFT))
        assertNull(PaneTabLayouts.capability(MultitaskPreset.MIXED5_RIGHT))
    }

    @Test
    fun twinPresetsMapPrimaryLeftAndSecondaryRight() {
        for (preset in listOf(MultitaskPreset.TWIN, MultitaskPreset.TWIN_LEFT)) {
            val capability = requireNotNull(PaneTabLayouts.capability(preset))
            assertEquals(preset, capability.preset)
            assertEquals(PaneTabAxis.HORIZONTAL, capability.axis)
            assertEquals(PaneTabEdge.LEFT, capability.primaryEdge)
            assertEquals(PaneTabEdge.RIGHT, capability.secondaryEdge)
            assertEquals(PaneTabEdge.LEFT, capability.edge(PaneTabSlot.PRIMARY))
            assertEquals(PaneTabEdge.RIGHT, capability.edge(PaneTabSlot.SECONDARY))
            assertEquals(PaneTabSlot.PRIMARY, capability.slotAt(PaneTabEdge.LEFT))
            assertEquals(PaneTabSlot.SECONDARY, capability.slotAt(PaneTabEdge.RIGHT))
            assertNull(capability.slotAt(PaneTabEdge.TOP))
            assertNull(capability.slotAt(PaneTabEdge.BOTTOM))
            assertEquals(
                mapOf(PaneTabSlot.PRIMARY to PaneTabEdge.LEFT, PaneTabSlot.SECONDARY to PaneTabEdge.RIGHT),
                capability.edges,
            )
            assertEquals(PaneTabEdge.LEFT, PaneTabLayouts.edge(preset, PaneTabSlot.PRIMARY))
            assertEquals(PaneTabEdge.RIGHT, PaneTabLayouts.edge(preset, PaneTabSlot.SECONDARY))
        }
    }

    @Test
    fun stackedPresetsMapPrimaryTopAndSecondaryBottom() {
        for (preset in listOf(MultitaskPreset.STACKED, MultitaskPreset.STACKED_RIGHT)) {
            val capability = requireNotNull(PaneTabLayouts.capability(preset))
            assertEquals(preset, capability.preset)
            assertEquals(PaneTabAxis.VERTICAL, capability.axis)
            assertEquals(PaneTabEdge.TOP, capability.primaryEdge)
            assertEquals(PaneTabEdge.BOTTOM, capability.secondaryEdge)
            assertEquals(PaneTabEdge.TOP, capability.edge(PaneTabSlot.PRIMARY))
            assertEquals(PaneTabEdge.BOTTOM, capability.edge(PaneTabSlot.SECONDARY))
            assertEquals(PaneTabSlot.PRIMARY, capability.slotAt(PaneTabEdge.TOP))
            assertEquals(PaneTabSlot.SECONDARY, capability.slotAt(PaneTabEdge.BOTTOM))
            assertNull(capability.slotAt(PaneTabEdge.LEFT))
            assertNull(capability.slotAt(PaneTabEdge.RIGHT))
            assertEquals(
                mapOf(PaneTabSlot.PRIMARY to PaneTabEdge.TOP, PaneTabSlot.SECONDARY to PaneTabEdge.BOTTOM),
                capability.edges,
            )
            assertEquals(PaneTabEdge.TOP, PaneTabLayouts.edge(preset, PaneTabSlot.PRIMARY))
            assertEquals(PaneTabEdge.BOTTOM, PaneTabLayouts.edge(preset, PaneTabSlot.SECONDARY))
        }
    }

    @Test
    fun rotationMapsLeftToTopAndRightToBottomWithoutReorderingSlots() {
        val rotation = requireNotNull(PaneTabLayouts.rotation(MultitaskPreset.TWIN, MultitaskPreset.STACKED))
        assertEquals(PaneTabEdge.LEFT to PaneTabEdge.TOP, rotation[PaneTabSlot.PRIMARY])
        assertEquals(PaneTabEdge.RIGHT to PaneTabEdge.BOTTOM, rotation[PaneTabSlot.SECONDARY])

        assertEquals(rotation, PaneTabLayouts.rotation(MultitaskPreset.TWIN_LEFT, MultitaskPreset.STACKED_RIGHT))
        assertEquals(rotation, PaneTabLayouts.rotation(MultitaskPreset.TWIN, MultitaskPreset.STACKED_RIGHT))
        assertEquals(rotation, PaneTabLayouts.rotation(MultitaskPreset.TWIN_LEFT, MultitaskPreset.STACKED))

        val reverse = requireNotNull(PaneTabLayouts.rotation(MultitaskPreset.STACKED, MultitaskPreset.TWIN))
        assertEquals(PaneTabEdge.TOP to PaneTabEdge.LEFT, reverse[PaneTabSlot.PRIMARY])
        assertEquals(PaneTabEdge.BOTTOM to PaneTabEdge.RIGHT, reverse[PaneTabSlot.SECONDARY])

        val sameAxis = requireNotNull(PaneTabLayouts.rotation(MultitaskPreset.TWIN, MultitaskPreset.TWIN_LEFT))
        assertEquals(PaneTabEdge.LEFT to PaneTabEdge.LEFT, sameAxis[PaneTabSlot.PRIMARY])
        assertEquals(PaneTabEdge.RIGHT to PaneTabEdge.RIGHT, sameAxis[PaneTabSlot.SECONDARY])
        val sameStacked = requireNotNull(PaneTabLayouts.rotation(MultitaskPreset.STACKED, MultitaskPreset.STACKED_RIGHT))
        assertEquals(PaneTabEdge.TOP to PaneTabEdge.TOP, sameStacked[PaneTabSlot.PRIMARY])
        assertEquals(PaneTabEdge.BOTTOM to PaneTabEdge.BOTTOM, sameStacked[PaneTabSlot.SECONDARY])

        assertNull(PaneTabLayouts.rotation(MultitaskPreset.TWIN, MultitaskPreset.GRID4))
        assertNull(PaneTabLayouts.rotation(MultitaskPreset.LEFT, MultitaskPreset.STACKED))
        assertNull(PaneTabLayouts.rotation(null, MultitaskPreset.TWIN))
        assertNull(PaneTabLayouts.rotation(MultitaskPreset.TWIN, null))
    }

    @Test
    fun stateIsUntouchedAcrossRotationAndUnavailableLayouts() {
        val state = PaneTabState(
            primary = PaneTabGroup(listOf(a, b), selectedKey = b.key),
            secondary = PaneTabGroup(listOf(c, d), selectedKey = c.key),
            pendingSwitch = PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, a.key),
            nextSwitchId = 2L,
        )
        val before = state.copy()

        // A twin → stacked rotation only changes the edge mapping; the same groups keep their ordinal.
        val horizontal = requireNotNull(PaneTabLayouts.capability(MultitaskPreset.TWIN))
        val vertical = requireNotNull(PaneTabLayouts.capability(MultitaskPreset.STACKED))
        assertEquals(PaneTabEdge.LEFT, horizontal.edge(PaneTabSlot.PRIMARY))
        assertEquals(PaneTabEdge.TOP, vertical.edge(PaneTabSlot.PRIMARY))
        assertEquals(PaneTabEdge.RIGHT, horizontal.edge(PaneTabSlot.SECONDARY))
        assertEquals(PaneTabEdge.BOTTOM, vertical.edge(PaneTabSlot.SECONDARY))
        assertEquals(before, state)
        assertEquals(listOf(a, b), state.primary.tabs)
        assertEquals(listOf(c, d), state.secondary.tabs)
        assertEquals(b.key, state.primary.selectedKey)
        assertEquals(c.key, state.secondary.selectedKey)

        // Unsupported layout: no capability, yet every record and selection stays available.
        assertNull(PaneTabLayouts.capability(MultitaskPreset.GRID4))
        assertNull(PaneTabLayouts.capability(layout(MultitaskPreset.LEFT)))
        assertEquals(before, state)
        assertNotNull(PaneTabLayouts.capability(MultitaskPreset.STACKED_RIGHT))
        assertEquals(PaneTabPendingSwitch(1L, PaneTabSlot.PRIMARY, a.key), state.pendingSwitch)
        assertTrue(state.isValid)
        assertEquals(listOf(b, c), state.selectedEntries)
    }

    @Test
    fun plannedLayoutCapabilityRequiresResolvedDualMainPresetWithTwoMainSlots() {
        for (preset in PaneTabLayouts.supportedPresets) {
            assertTrue(preset.name, PaneTabLayouts.supports(layout(preset)))
            val capability = PaneTabLayouts.capability(layout(preset))
            assertNotNull(preset.name, capability)
            assertEquals(preset, capability?.preset)
            assertEquals(PaneTabLayouts.capability(preset), capability)

            assertFalse(preset.name, PaneTabLayouts.supports(layout(preset, mainCapacity = 1)))
            assertNull(preset.name, PaneTabLayouts.capability(layout(preset, mainCapacity = 1)))
        }
        assertFalse(PaneTabLayouts.supports(null as MultitaskLayout?))
        assertNull(PaneTabLayouts.capability(null as MultitaskLayout?))
        for (preset in MultitaskPreset.entries.filterNot { it in PaneTabLayouts.supportedPresets }) {
            assertFalse(preset.name, PaneTabLayouts.supports(layout(preset)))
            assertNull(preset.name, PaneTabLayouts.capability(layout(preset)))
        }
    }
}
