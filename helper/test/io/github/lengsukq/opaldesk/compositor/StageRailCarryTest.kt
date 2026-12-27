package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.lengsukq.opaldesk.prefs.StageModeConfig
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class StageRailCarryTest {
    private val active = StageTaskGroup(1, "main", setOf(11))
    private val source = StageTaskGroup(2, "card", setOf(12))
    private val groups = StageTaskGroups(listOf(active, source), active.id)
    private val scope = StageRailScope(2, 19L, null, 42L)
    private fun member(id: Int) = CompositorWindow(id, "pkg$id", "", "", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, WindowRect(100, 100, 400, 400),
        300, 300, 240, id + 100, id + 200, id, id == 11, 1L, true,
        displayUniqueId = "display$id", stageParked = id != 11)
    private val scene = CompositorScene(windows = listOf(member(11), member(12)), chromeRendererGeneration = 42L)
    private val owner = StageRailPickupOwner.capture(source, groups, scope, scene)!!
    private val origin = Offset(117f, 63f)
    private val bounds = Rect(121f, 65f, 211f, 137f)
    private fun grab(epoch: Int = 0, down: Offset = Offset(125f, 72f), flat: Offset = down) =
        StageRailGrab(owner, epoch, down, origin, StageArtHit(bounds, flat), 0f)

    @Test fun everyGrabOffsetStaysUnderThePointerRatherThanRecentering() {
        for (down in listOf(Offset(125f, 72f), Offset(201f, 70f), Offset(128f, 129f), Offset(205f, 131f))) {
            val grab = grab(down = down)
            assertEquals(origin, grab.topLeft(down, 0f))
            val moved = down + Offset(15f, -8f)
            assertEquals(moved, grab.topLeft(moved, 0f) + (down - origin))
            assertEquals(moved, grab.topLeft(moved, 1f) + (down - origin))
        }
    }

    @Test fun correctingForeshorteningKeepsTheSameTexelOnFullUnfold() {
        val down = Offset(127f, 79f)
        val flat = Offset(121f, 76f)
        val grab = grab(down = down, flat = flat)
        val pointer = Offset(442f, 200f)
        assertEquals(origin, grab.topLeft(down, 0f))
        assertEquals(pointer, grab.topLeft(pointer, 1f) + flat - origin)
    }

    @Test fun unfoldingIsContinuousInwardOnlyOnAllFourEdges() {
        val grab = grab()
        val inward = mapOf(StageRailPosition.LEFT to Offset(1f, 0f),
            StageRailPosition.RIGHT to Offset(-1f, 0f), StageRailPosition.TOP to Offset(0f, 1f),
            StageRailPosition.BOTTOM to Offset(0f, -1f))
        for ((edge, axis) in inward) {
            fun value(distance: Float) = grab.unfolded(grab.down + axis * distance, edge, 80f)
            assertEquals(0f, value(-10f), 0f)
            assertEquals(0f, grab.unfolded(grab.down + Offset(axis.y, axis.x) * 100f, edge, 80f), 0f)
            assertEquals(.5f, value(40f), .0001f)
            assertEquals(1f, value(80f), 0f)
            assertTrue((1..80).all { value(it.toFloat()) >= value(it - 1f) })
            assertEquals(1f, value(200f), 0f)
        }
    }

    @Test fun oneGenuineReleaseCommitsOnceAndOnlyToItsFreshDestination() {
        val s = StageRailCarryState()
        val grab = grab()
        val performed = mutableListOf<StageRailDrop>()
        assertTrue(s.begin(grab, grab.down))
        s.move(grab, Offset(135f, 77f), StageRailDrop.Merge)
        val there = StageRailDrop.Reorder(3)
        s.finish(grab, Offset(140f, 79f), there, true) { performed += it }
        s.finish(grab, grab.down, StageRailDrop.Merge, false) { performed += it }
        assertEquals(listOf(there), performed)
        assertFalse(s.begin(grab, grab.down))
        assertNull(s.current)
    }

    @Test fun missOrCancelCannotCommitThePreviouslyHoveredTarget() {
        val s = StageRailCarryState()
        val grab = grab()
        assertTrue(s.begin(grab, grab.down))
        val carry = s.current!!
        s.move(grab, Offset(400f, 200f), StageRailDrop.Merge)
        s.finish(grab, grab.down, null, true) { fail("invalid release") }
        assertTrue(carry.returning)
        assertNull(carry.target)
        assertNull(s.draggingId)
        s.finish(grab, grab.down, StageRailDrop.Merge, true) { fail("cancelled gesture") }
        // A new DOWN can interrupt the decorative return, even for the same group ID.
        val next = this.grab()
        assertTrue(s.begin(next, next.down))
        s.returned(carry)
        s.cancel(grab, false)
        assertSame(next, s.current!!.grab)
    }

    @Test fun lossOfOwnerForbidsBothADeferredPickupAndALateRelease() {
        val s = StageRailCarryState()
        val before = grab(s.epoch)
        s.invalidate()
        assertFalse(s.begin(before, before.down))
        val current = grab(s.epoch)
        assertTrue(s.begin(current, current.down))
        s.invalidate()
        s.move(current, current.down, StageRailDrop.Merge)
        s.finish(current, current.down, StageRailDrop.Merge, false) { fail("old owner") }
        assertNull(s.current)
        assertFalse(owner.matches(groups, scope.copy(revision = 20L), scene))
        assertFalse(owner.matches(groups.copy(activeId = source.id), scope, scene))
        assertFalse(owner.matches(groups.copy(groups = listOf(active, source.copy(windows = setOf(74)))), scope, scene))
        assertTrue(owner.matches(groups.copy(hiddenByStage = setOf(12)), scope, scene))
    }

    @Test fun lowMemoryOrReducedMotionReturnsImmediatelyWithoutCommitting() {
        val s = StageRailCarryState()
        val grab = grab()
        s.begin(grab, grab.down)
        s.move(grab, grab.down, StageRailDrop.Merge)
        s.cancel(grab, animateReturn = false)
        assertNull(s.current)
        s.finish(grab, grab.down, StageRailDrop.Merge, true) { fail("late release") }
    }

    @Test fun onlyGenuineTouchMouseOrSyntheticAccessibilityReleaseIsTerminal() {
        fun accepted(action: Int?, cancelled: Boolean = false) = confirmsStageRelease(PointerEventType.Release,
            pressed = false, previouslyPressed = true, nativeAction = action,
            flags = if (cancelled) MotionEvent.FLAG_CANCELED else 0)
        for (action in listOf(null, MotionEvent.ACTION_UP, MotionEvent.ACTION_BUTTON_RELEASE)) {
            assertTrue(accepted(action))
            assertFalse(accepted(action, cancelled = true))
        }
        assertFalse(accepted(MotionEvent.ACTION_CANCEL))
        assertFalse(accepted(MotionEvent.ACTION_POINTER_UP))
        assertFalse(confirmsStageRelease(PointerEventType.Exit, false, true, null, 0))
        assertFalse(confirmsStageRelease(PointerEventType.Release, false, false, null, 0))
    }

    @Test fun workspaceIsNotTheWholeScreenOrTheDock() {
        val plan = StageRailPlan.resolve(800, 600, 1f, false, StageModeConfig(railPosition = StageRailPosition.LEFT),
            left = 0f, right = 0f, top = 36f, bottom = 56f)
        val canvas = Rect(110f, 70f, 910f, 670f)
        val rail = Rect(110f, 200f, 225f, 500f)
        fun dropAt(local: Offset) = stageRailDrop(2, canvas.topLeft + local, canvas, plan, rail, 24f, emptyMap(), groups)
        assertNull(dropAt(Offset(500f, 10f)))
        assertNull(dropAt(Offset(500f, 570f)))
        assertEquals(StageRailDrop.Merge, dropAt(Offset(500f, 300f)))
    }
}
