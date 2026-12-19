package io.github.lengsukq.opaldesk.gamepad

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamepadWindowIdentityTest {
    private val original = CompositorWindow(
        windowId = 3, pkg = "com.example", activityClass = "", title = "One",
        state = BridgeProtocol.WinState.LIVE, presentation = BridgeProtocol.Presentation.FLOATING,
        frame = WindowRect(0, 0, 800, 600), contentWidth = 800, contentHeight = 600, contentDpi = 200,
        displayId = 7, taskId = 22, zOrder = 1, focused = true, snapshotVersion = 0, hasSnapshot = false,
        taskVerified = true, displayUniqueId = "opal-7-unique",
    )
    private val pinned = PadWindowIdentity(3, 7, 22, "opal-7-unique")

    @Test fun resizedDisplayCanReceiveCancelButNeverDifferentTaskOrDisplay() {
        assertTrue(pinned.matches(original.copy(contentWidth = 640, contentHeight = 480)))
        assertFalse(pinned.matches(original.copy(windowId = 4)))
        assertFalse(pinned.matches(original.copy(displayId = 8)))
        assertFalse(pinned.matches(original.copy(taskId = 23)))
        assertFalse(pinned.matches(original.copy(displayUniqueId = "opal-7-reused")))
        assertFalse(pinned.matches(original.copy(taskVerified = false)))
        assertFalse(pinned.matches(original.copy(state = BridgeProtocol.WinState.MINIMIZED)))
    }
}
