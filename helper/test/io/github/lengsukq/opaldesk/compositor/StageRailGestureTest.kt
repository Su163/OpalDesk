package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.lengsukq.opaldesk.prefs.StageModeConfig
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.ui.ShortcutPressDecision.*
import org.junit.Assert.*
import org.junit.Test

class StageRailGestureTest {
    private val preview = Rect(30f, 10f, 70f, 66f)
    private val caption = Offset(50f, 75f)
    private fun press(down: Offset, mouse: Boolean = false, handle: Rect? = preview) =
        StageTilePress(down, handle, touchSlop = 10f, mouse = mouse, mouseSlop = 3f)

    @Test fun captionIconAndBlankSpaceNeverDragEvenWhenCrossingIntoThePreview() {
        for (where in listOf(caption, Offset(10f, 74f), Offset(50f, 66f), Offset(23f, 50f))) {
            for (mouse in listOf(false, true)) {
                val touch = press(where, mouse)
                for (to in listOf(Offset(100f, 75f), Offset(0f, 75f), Offset(50f, 20f), Offset(50f, 160f))) {
                    assertEquals(CANCEL, touch.classify(to, true, false, false))
                }
                assertEquals(TAP, touch.classify(where, false, false, false))
            }
        }
    }

    @Test fun previewUsesDeviceSlopAndDoesNotNeedLongPress() {
        val finger = press(preview.center)
        val mouse = press(preview.center, mouse = true)
        val near = preview.center + Offset(5f, 0f)
        assertEquals(WAIT, finger.classify(near, true, false, false))
        assertEquals(TAP, finger.classify(near, false, false, false))
        assertEquals(DRAG, mouse.classify(near, true, false, false))
        assertEquals(DRAG, finger.classify(caption, true, false, false))
        assertEquals(DRAG, finger.classify(preview.center + Offset(-30f, 0f), true, false, false))
    }

    @Test fun unmeasuredHandleChildCancellationAndSecondPointerCannotDispatch() {
        val touch = press(preview.center)
        assertEquals(CANCEL, press(preview.center, handle = null).classify(caption, true, false, false))
        assertEquals(CANCEL, touch.classify(caption, true, true, false))
        assertEquals(CANCEL, touch.classify(caption, true, false, true))
        assertEquals(CANCEL, touch.classify(caption, false, false, false))
        assertEquals(CANCEL, touch.classify(preview.center, false, true, false))
    }

    private val groups = StageTaskGroups(listOf(
        StageTaskGroup(1, "Active", setOf(11)), StageTaskGroup(2, "From", setOf(12)),
        StageTaskGroup(3, "To", setOf(13))), activeId = 1)
    private val canvas = Rect(80f, 30f, 880f, 630f)
    private fun plan(edge: StageRailPosition) = StageRailPlan.resolve(800, 600, 1f, false,
        StageModeConfig(railPosition = edge), 0f, 0f, 0f, 0f)

    @Test fun releaseMustLandOnAnotherVisibleInactiveGroupNotTheAddButtonOrStaleTargets() {
        val rail = plan(StageRailPosition.TOP)
        val bar = Rect(100f, 40f, 800f, 140f)
        val targets = listOf(2, 3, 1, 4, StageTaskGroups.NEW_GROUP_TARGET).mapIndexed { i, id ->
            id to Rect(110f + i * 60f, 46f, 158f + i * 60f, 133f)
        }.toMap()
        fun release(point: Offset, from: Int = 2) = stageRailDrop(from, point, canvas, rail, bar, 24f, targets, groups)
        assertEquals(StageRailDrop.Reorder(3), release(targets.getValue(3).center))
        for ((id, rect) in targets) if (id != 3) assertNull(release(rect.center))
        assertNull(release(targets.getValue(3).center, 4))
        assertNull(release(Offset(159f, 77f)))
        assertNull(release(Offset(240f, 152f)))
        assertNull(release(Offset(30f, 400f)))
    }

    @Test fun onlyDeliberateInwardDropMergesFromEachRailEdge() {
        val bar = Rect(200f, 180f, 600f, 380f)
        val directions = mapOf(
            StageRailPosition.TOP to Offset(260f, 406f),
            StageRailPosition.BOTTOM to Offset(260f, 150f),
            StageRailPosition.LEFT to Offset(630f, 211f),
            StageRailPosition.RIGHT to Offset(170f, 211f),
        )
        for ((edge, point) in directions) {
            assertEquals(StageRailDrop.Merge, stageRailDrop(2, point, canvas, plan(edge), bar, 24f, emptyMap(), groups))
            assertNull(stageRailDrop(2, point, canvas, plan(edge), bar, 36f, emptyMap(), groups))
        }
    }
}
