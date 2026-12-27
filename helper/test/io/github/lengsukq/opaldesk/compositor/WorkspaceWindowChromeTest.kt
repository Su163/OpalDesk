package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import io.github.lengsukq.opaldesk.prefs.WindowChromeSizes
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import org.junit.Assert.*
import org.junit.Test

class WorkspaceWindowChromeTest {
    @Test fun onlyDesktopAndUsableStageRequestCompactHeightAtActualDensity() {
        val density = Density(2.375f)
        for (mode in WorkspaceMode.entries) {
            val allowed = supportsMinimalWindowChrome(mode, hasStageArea = true)
            assertEquals(if (supportsMinimalWindowChrome(mode, hasStageArea = true)) 48 else 0,
                windowChromeRequestPx(WindowChromeStyle.MINIMAL, allowed, density))
        }
        assertFalse(supportsMinimalWindowChrome(WorkspaceMode.STAGE, hasStageArea = false))
        assertFalse(supportsMinimalWindowChrome(WorkspaceMode.CANVAS, hasStageArea = true))
        assertEquals(0, windowChromeRequestPx(WindowChromeStyle.STANDARD, true, density))
        assertEquals(0, windowChromeRequestPx(null, true, density))
    }

    @Test fun compactRequiresCurrentRendererAndArrivesWithMatchingAppBufferScene() {
        val density = Density(1f)
        val compact = CompositorScene(chromeRendererGeneration = 47L, compactHeaderPx = 20)
        assertEquals(20, workspaceWindowChrome(true, true, compact, 47L).captionPx(density))
        val old = workspaceWindowChrome(true, true, compact, 48L)
        assertTrue(old.minimal)
        assertEquals(36, old.captionPx(density))
        assertFalse(workspaceWindowChrome(false, true, compact, 47L).minimal)
        val restored = workspaceWindowChrome(true, false, compact.copy(compactHeaderPx = 0), 47L)
        assertFalse(restored.minimal)
        assertEquals(36, restored.captionPx(density))
    }

    @Test fun customClassicAndMinimalUseSameAcknowledgedGeometryWithoutChangingControlStyle() {
        val density = Density(2f)
        val sizes = WindowChromeSizes(32, 32)
        for (style in WindowChromeStyle.entries) {
            assertEquals(64, windowChromeRequestPx(style, true, density, sizes))
            assertEquals(48, windowChromeRequestPx(style, true, density, sizes, 48))
            assertEquals(0, windowChromeRequestPx(style, false, density, sizes))
            val scene = CompositorScene(chromeRendererGeneration = 8L, compactHeaderPx = 64)
            val bar = workspaceWindowChrome(true, style == WindowChromeStyle.MINIMAL, scene, 8L)
            assertEquals(style == WindowChromeStyle.MINIMAL, bar.minimal)
            assertEquals(64, bar.captionPx(density))
            assertEquals(72, workspaceWindowChrome(true, bar.minimal, scene, 7L).captionPx(density))
        }
    }

    @Test fun compactGripDoesNotClaimApplicationInputBelowItsMeasuredRow() {
        val size = IntSize(112, 20)
        assertTrue(minimalGripContains(Offset(56f, 19.9f), size))
        assertFalse(minimalGripContains(Offset(56f, 20f), size))
        assertFalse(minimalGripContains(Offset(56f, -.1f), size))
        assertFalse(minimalGripContains(Offset(-.1f, 10f), size))
        assertFalse(minimalGripContains(Offset(Float.NaN, 10f), size))
        assertEquals(1_200L, WINDOW_SETTINGS_HOLD_MS)
        assertTrue(HOLD_FEEDBACK_MS in 1..<WINDOW_SETTINGS_HOLD_MS)
    }
}
