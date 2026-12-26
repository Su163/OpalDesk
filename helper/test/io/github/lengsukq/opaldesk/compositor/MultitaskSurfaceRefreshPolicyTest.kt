package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class MultitaskSurfaceRefreshPolicyTest {
    private val landscape = CompositorWindow(1, "test.app", "", "App", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, WindowRect(0, 0, 416, 260),
        416, 260, 420, 7, 50, 0, true, 0, false,
        taskVerified = true, displayUniqueId = "virtual-test", multitaskFrame = true, surfaceGeneration = 3L)
    private val portrait = landscape.copy(contentWidth = 360, contentHeight = 640)

    @Test fun orientationFitRequiresActualNewCommittedBufferAndKeepsLegacyAndPinnedPathsUnchanged() {
        assertTrue(MultitaskSurfaceRefreshPolicy.needsRefresh(true, landscape, portrait))
        assertTrue(MultitaskSurfaceRefreshPolicy.needsRefresh(true, portrait, landscape))
        assertFalse(MultitaskSurfaceRefreshPolicy.needsRefresh(false, landscape, portrait))
        assertFalse(MultitaskSurfaceRefreshPolicy.needsRefresh(true, landscape, landscape.copy(contentDpi = 200)))
        assertFalse(MultitaskSurfaceRefreshPolicy.needsRefresh(true, landscape, portrait.copy(renderResolutionPinned = true)))
        assertFalse(MultitaskSurfaceRefreshPolicy.needsRefresh(true, landscape, portrait.copy(multitaskFrame = false)))
    }

    @Test fun delayedRefreshNeverTargetsReplacedTaskDisplaySurfaceOrNewSize() {
        val changed = listOf(
            portrait.copy(taskId = 51), portrait.copy(displayId = 8),
            portrait.copy(displayUniqueId = "new"), portrait.copy(surfaceGeneration = 4L),
            portrait.copy(surfaceGeneration = 0L), portrait.copy(taskVerified = false),
            portrait.copy(state = BridgeProtocol.WinState.MINIMIZED),
            portrait.copy(multitaskFrame = false),
        )
        for (window in changed) {
            assertFalse(MultitaskSurfaceRefreshPolicy.needsRefresh(true, landscape, window))
            assertFalse(MultitaskSurfaceRefreshPolicy.sameCommittedFit(portrait, window))
        }
        assertFalse(MultitaskSurfaceRefreshPolicy.sameCommittedFit(portrait, landscape))
        assertFalse(MultitaskSurfaceRefreshPolicy.sameCommittedFit(portrait, portrait.copy(contentDpi = 200)))
        assertTrue(MultitaskSurfaceRefreshPolicy.sameCommittedFit(portrait, portrait))
    }
}
