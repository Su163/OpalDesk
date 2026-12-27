package io.github.lengsukq.opaldesk.fileshelf

import android.view.MotionEvent
import androidx.compose.ui.input.pointer.PointerEventType
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class FileShelfDropGuardTest {
    private val first = CompositorWindow(7, "local.qa", "App", "A", "LIVE", "NORMAL",
        WindowRect(0, 0, 200, 300), 200, 300, 160, 9, 17, 3, true, 0, false,
        displayUniqueId = "display-A")
    private val second = first.copy(windowId = 8, pkg = "local.other", title = "B")

    @Test fun requiresActualPaintAndMatchingReleaseTarget() {
        val guard = FileShelfDropGuard()
        var drag = guard.begin(setOf("1"))!!
        guard.hover(drag, first)
        assertNull(guard.release(drag, first))
        drag = guard.begin(setOf("1"))!!
        guard.hover(drag, first)
        guard.painted(drag, first)
        assertNull(guard.release(drag, second))
        assertNull(guard.release(drag, first))
    }

    @Test fun aChangedHoverMustPaintAgainAndMayBeExplicitlySelected() {
        val guard = FileShelfDropGuard()
        val drag = guard.begin(setOf("1", "2"))!!
        guard.hover(drag, first)
        guard.painted(drag, first)
        guard.hover(drag, second)
        guard.painted(drag, first)
        assertNull(guard.release(drag, second))
        val next = guard.begin(setOf("1"))!!
        guard.hover(next, first)
        guard.painted(next, first)
        guard.hover(next, second)
        guard.painted(next, second)
        assertEquals(second, guard.release(next, second))
    }

    @Test fun reusedWindowsDisplaysTasksOrUsersCannotInheritARecipient() {
        for (replacement in listOf(first.copy(windowId = 8), first.copy(pkg = "new.app"),
            first.copy(userId = 10), first.copy(displayId = 10), first.copy(taskId = 18),
            first.copy(displayUniqueId = "new-display"))) {
            val guard = FileShelfDropGuard()
            val drag = guard.begin(setOf("f"))!!
            guard.hover(drag, first)
            guard.painted(drag, first)
            assertNull(guard.release(drag, replacement))
        }
    }

    @Test fun cancelAndTrailingOldCallbacksCannotAffectTheNextGesture() {
        val guard = FileShelfDropGuard()
        assertNull(guard.begin(emptySet()))
        val old = guard.begin(setOf("1"))!!
        assertNull(guard.begin(setOf("2")))
        guard.hover(old, first)
        guard.painted(old, first)
        guard.cancel(old)
        val fresh = guard.begin(setOf("2"))!!
        guard.cancel(old)
        guard.hover(old, first)
        guard.painted(old, first)
        assertNull(guard.release(old, first))
        assertTrue(guard.owns(fresh))
        guard.hover(fresh, second)
        guard.painted(fresh, second)
        val relaid = second.copy(frame = WindowRect(10, 10, 350, 410), title = "Changed title")
        assertEquals(relaid, guard.release(fresh, relaid))
        assertNull(guard.release(fresh, relaid))
    }

    @Test fun onlyAnUncanceledNativeTerminalEventCanShare() {
        fun up(type: PointerEventType = PointerEventType.Release, wasDown: Boolean = true, down: Boolean = false,
            action: Int? = MotionEvent.ACTION_UP, flags: Int = 0, pointers: Int = 1, buttons: Int = 0,
            released: Int = 0) = confirmsFileShelfRelease(type, down, wasDown, action, flags, pointers, buttons, released)
        assertTrue(up())
        assertTrue(up(action = MotionEvent.ACTION_BUTTON_RELEASE, released = MotionEvent.BUTTON_PRIMARY))
        assertFalse(up(flags = MotionEvent.FLAG_CANCELED))
        assertFalse(up(action = MotionEvent.ACTION_CANCEL))
        assertFalse(up(action = MotionEvent.ACTION_POINTER_UP))
        assertFalse(up(action = null))
        assertFalse(up(type = PointerEventType.Exit))
        assertFalse(up(wasDown = false))
        assertFalse(up(down = true))
        assertFalse(up(pointers = 2))
        assertFalse(up(buttons = MotionEvent.BUTTON_BACK))
        assertFalse(up(action = MotionEvent.ACTION_BUTTON_RELEASE, released = MotionEvent.BUTTON_SECONDARY))
    }

    @Test fun returnInsideShelfOrOcclusionDoesNotSend() {
        val guard = FileShelfDropGuard()
        val drag = guard.begin(setOf("1"))!!
        guard.hover(drag, first)
        guard.painted(drag, first)
        guard.hover(drag, null)
        assertNull(guard.release(drag, first))
    }
}
