package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class WorkspaceWindowMenuOwnerTest {
    private val desktop = WorkspaceWindowMenuContext(12L, 2, 4L, 7L, WorkspaceMode.DESKTOP, null)
    private val canvas = desktop.copy(mode = WorkspaceMode.CANVAS)
    private val full = CompositorWindow(
        7, "demo.app", ".Main", "App", BridgeProtocol.WinState.LIVE, BridgeProtocol.Presentation.FULLSCREEN,
        WindowRect(0, 0, 800, 600), 800, 600, 160, 2, 10, 3, true, 0L, false, displayUniqueId = "display:2",
    )
    private val floating = full.copy(presentation = BridgeProtocol.Presentation.FLOATING)
    private fun scene(vararg windows: CompositorWindow) = CompositorScene(windows = windows.toList())

    @Test fun fullscreenMenuFollowsRenderedOwnerNotAnyVisibleWindowWithTheSameId() {
        val owner = WorkspaceWindowMenuOwner(desktop, full, WorkspaceWindowMenuSurface.FULLSCREEN)
        assertTrue(owner.matches(desktop, scene(full.copy(title = "New title", focused = false))))
        for (replacement in listOf(floating, full.copy(taskId = 20), full.copy(pkg = "replacement.app"),
            full.copy(userId = 10), full.copy(displayId = 3), full.copy(displayUniqueId = "replacement:2"),
            full.copy(state = BridgeProtocol.WinState.MINIMIZED), full.copy(stageParked = true))) {
            assertFalse(owner.matches(desktop, scene(replacement)))
        }
        assertFalse(owner.matches(desktop, scene()))
        val another = full.copy(windowId = 9, taskId = 19, zOrder = 1)
        assertFalse(owner.matches(desktop, scene(full, another)))
        assertFalse(WorkspaceWindowMenuOwner(desktop, floating, WorkspaceWindowMenuSurface.FULLSCREEN)
            .matches(desktop, scene(full)))
    }

    @Test fun fullscreenMenuRemainsValidInOtherModesButNotAfterGroupOrSlotReplacement() {
        for (mode in WorkspaceMode.entries) {
            val original = desktop.copy(mode = mode, stageGroupId = 31.takeIf { mode == WorkspaceMode.STAGE })
            val scene = scene(full)
            val owner = WorkspaceWindowMenuOwner(original, full, WorkspaceWindowMenuSurface.FULLSCREEN)
            assertTrue(owner.matches(original, scene))
            for (changed in listOf(original.copy(rendererGeneration = 13L), original.copy(rendererGeneration = null),
                original.copy(slot = 1), original.copy(profileRevision = 5L), original.copy(modeRevision = 8L),
                original.copy(stageGroupId = 99))) {
                assertFalse(owner.matches(changed, scene))
            }
        }
        val grantless = desktop.copy(rendererGeneration = null)
        assertFalse(WorkspaceWindowMenuOwner(grantless, full, WorkspaceWindowMenuSurface.FULLSCREEN)
            .matches(grantless, scene(full)))
    }

    @Test fun canvasMenuSurvivesVisualResizeButCannotOperateOnReplacedWindowOrFullscreen() {
        val owner = WorkspaceWindowMenuOwner(canvas, floating, WorkspaceWindowMenuSurface.CANVAS)
        assertTrue(owner.matches(canvas, scene(floating.copy(title = "Refreshed", contentWidth = 640,
            frame = WindowRect(8, 12, 648, 740)))))
        assertFalse(owner.matches(desktop, scene(floating)))
        assertFalse(owner.matches(canvas.copy(profileRevision = 5L), scene(floating)))
        assertFalse(owner.matches(canvas, scene(floating.copy(taskId = 12))))
        assertFalse(owner.matches(canvas, scene(floating.copy(displayUniqueId = "display:new"))))
        assertFalse(owner.matches(canvas, scene(full)))
        assertFalse(owner.matches(canvas, scene(floating, full.copy(windowId = 8))))
    }

    @Test fun activationRechecksLatestFullscreenOwnerEvenIfOldWindowIsStillVisible() {
        var latest = scene(full)
        val owner = WorkspaceWindowMenuOwner(desktop, full, WorkspaceWindowMenuSurface.FULLSCREEN)
        var rotations = 0
        val request = WindowHeaderMenuRequest(full.windowId, Offset.Zero,
            listOf(WindowHeaderAction("Rotate") { rotations++ }), valid = { owner.matches(desktop, latest) })
        val invocation = WindowMenuInvocation(request)
        fun visible() = request.hasVisibleOwner(false) { id -> latest.visibleWindows.any { it.windowId == id } }
        assertTrue(visible())
        latest = scene(floating)
        assertFalse(visible())
        invocation.activate(0, ::visible) {}
        latest = scene(full)
        invocation.activate(0, ::visible) {}
        assertEquals(0, rotations)
    }
}
