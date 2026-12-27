package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class MultitaskPlacementGuardTest {
    private val slot = ProfileStoreState(activeSlotId = 2, loadRevision = 7)
    private val generation = 5L
    private fun window(id: Int) = CompositorWindow(id, "demo.$id", "Main", "App $id", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, WindowRect(0, 0, 400, 300), 400, 300, 160, id + 10, id + 20,
        id, id == 1, 0L, false, displayUniqueId = "display:$id")

    private fun layout(ids: List<Int>) = requireNotNull(MultitaskLayoutPolicy.plan(1000, 800, 1f, 0f, ids, 0,
        MultitaskPreset.LEFT))

    @Test fun switchingProfileReloadRendererOrViewportInvalidatesEvenIdenticalCellOrder() {
        val w = window(1)
        val scene = CompositorScene(windows = listOf(w))
        val owner = requireNotNull(MultitaskPlacementOwner.capture(generation, slot, scene, w, layout(listOf(1))))
        assertTrue(owner.ownsSource(generation, slot, scene))
        assertFalse(owner.ownsSource(generation + 1, slot, scene))
        assertFalse(owner.ownsSource(generation, slot.copy(activeSlotId = 8), scene))
        assertFalse(owner.ownsSource(generation, slot.copy(loadRevision = 8), scene))
        assertFalse(owner.ownsSource(generation, slot, scene.copy(canvasWidth = 500)))
        assertFalse(owner.ownsSource(generation, slot, scene.copy(canvasDpi = 500)))
        assertFalse(owner.ownsSource(generation, slot, scene.copy(chromeRendererGeneration = 9)))
    }

    @Test fun ordinarySwapChecksBothIdentitiesButAllowsUnrelatedWindowChurnAndDrawUpdates() {
        val (source, other) = window(1) to window(2)
        fun scene(vararg windows: CompositorWindow) = CompositorScene(windows = windows.toList())
        val plan = layout(listOf(1, 2))
        val before = scene(source, other)
        assertNull(MultitaskPlacementOwner.capture(generation, slot, before, source.copy(taskId = 888), plan))
        val owner = requireNotNull(MultitaskPlacementOwner.capture(generation, slot, before, source, plan))
        val refresh = scene(source.copy(hasSnapshot = true), other.copy(title = "Updated"), window(3))
        assertTrue(owner.ownsSource(generation, slot, refresh))
        assertTrue(owner.ownsDestination(2, refresh))
        assertFalse(owner.ownsDestination(3, refresh))
        for (replacement in listOf(other.copy(taskId = 111), other.copy(displayId = 112),
            other.copy(displayUniqueId = "new"), other.copy(taskVerified = false), other.copy(userId = 10), other.copy(state = BridgeProtocol.WinState.MINIMIZED))) {
            assertFalse(owner.ownsDestination(2, scene(source, replacement)))
        }
        assertFalse(owner.ownsDestination(2, scene(source)))
        assertFalse(owner.ownsSource(generation, slot, scene(source.copy(pkg = "different"), other)))
        assertFalse(owner.ownsDestination(0, before))
        assertFalse(owner.ownsDestination(MultitaskLayout.NEW_RAIL_TARGET, before))
    }

    @Test fun stackedDividerKeepsOwnerDuringDrawsButRejectsReusedCellIdentities() {
        val (upper, lower) = window(1) to window(2)
        val plan = requireNotNull(MultitaskLayoutPolicy.plan(1440, 3200, 3.5f, 28f,
            listOf(1, 2), 0, MultitaskPreset.STACKED))
        fun capture(vararg members: CompositorWindow) =
            MultitaskSplitMembers.capture(plan, members.associateBy { it.windowId })
        fun scene(vararg members: CompositorWindow) = CompositorScene(windows = members.toList())
        val expected = requireNotNull(capture(upper, lower))
        val drawnUpper = upper.copy(hasSnapshot = true, focused = false)
        val drawnLower = lower.copy(title = "Updated", focused = true)
        assertEquals(expected, capture(drawnUpper, drawnLower))
        assertTrue(expected.stillIn(scene(drawnUpper, drawnLower)))
        for (replacement in listOf(lower.copy(taskId = 888), lower.copy(pkg = "replacement"),
            lower.copy(displayId = 888), lower.copy(displayUniqueId = "display:new"), lower.copy(taskVerified = false),
            lower.copy(state = BridgeProtocol.WinState.MINIMIZED))) {
            assertFalse(expected.stillIn(scene(upper, replacement)))
            assertNotEquals(expected, capture(upper, replacement))
        }
        assertFalse(expected.stillIn(scene(upper)))
        assertNull(capture(upper))
        // A one-window stack has a real upper cell and an intentionally empty lower pane.
        val emptyLower = requireNotNull(MultitaskLayoutPolicy.plan(1440, 3200, 3.5f, 28f,
            listOf(1), 0, MultitaskPreset.STACKED))
        assertTrue(requireNotNull(MultitaskSplitMembers.capture(emptyLower, mapOf(1 to upper))).stillIn(scene(upper)))
    }

    @Test fun realEmptyMainAndNewRailAreDistinctSingleUseDestinations() {
        val empty = layout(emptyList())
        val scene = CompositorScene()
        val noWindows = requireNotNull(MultitaskPlacementOwner.capture(generation, slot, scene, null, empty))
        assertTrue(noWindows.ownsDestination(0, scene))
        assertFalse(noWindows.ownsDestination(0, scene.copy(windows = listOf(window(1)))))
        val app = InstalledAppEntry("demo.app", "Main", "Demo")
        val center = Offset((empty.main.left + empty.main.right) * .5f, (empty.main.top + empty.main.bottom) * .5f)
        val drag = MultitaskDrag(empty, -1, center, app, owner = noWindows)
        assertEquals(0, drag.releaseLaunch())
        assertNull(drag.releaseLaunch())
        val single = layout(listOf(1))
        val occupied = CompositorScene(windows = listOf(window(1)))
        val one = requireNotNull(MultitaskPlacementOwner.capture(generation, slot, occupied, null, single))
        assertNotNull(single.newAppRail)
        assertTrue(one.ownsDestination(MultitaskLayout.NEW_RAIL_TARGET, occupied))
        assertFalse(one.ownsDestination(0, occupied))
    }

    @Test fun cancelledBadgeReturnsToThePressedToolbarIconNotSomeOtherPane() {
        val plan = layout(listOf(1, 2))
        val press = Offset(155f, 23f)
        val drag = MultitaskDrag(plan, 2, press)
        drag.move(Offset(550f, 320f))
        assertEquals(press - Offset(40f, 12f), drag.badgeOrigin(80f, 24f, 45f, 1f))
    }
}
