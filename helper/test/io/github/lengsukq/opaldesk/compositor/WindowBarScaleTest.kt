package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.bar.BarComponentRegistry
import io.github.lengsukq.opaldesk.bar.BarKind
import io.github.lengsukq.opaldesk.prefs.WindowChromeSizes
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.ui.WindowBarScale
import org.junit.Assert.*
import org.junit.Test

class WindowBarScaleTest {
    @Test fun bothStylesNormalizeToTheirOwnDefaultAndPreserveCompactHitWidths() {
        val cases = listOf(
            Triple(WindowChromeStyle.STANDARD, 28, 78), Triple(WindowChromeStyle.STANDARD, 36, 100),
            Triple(WindowChromeStyle.STANDARD, 52, 144), Triple(WindowChromeStyle.MINIMAL, 14, 70),
            Triple(WindowChromeStyle.MINIMAL, 20, 100), Triple(WindowChromeStyle.MINIMAL, 32, 160),
        )
        for ((style, height, percent) in cases) {
            val scale = WindowBarScale.forHeight(style, height)
            assertEquals(percent, scale.percent)
            val expected = height.toFloat() / WindowChromeSizes.defaults.height(style)
            assertEquals(12.5f * expected, scale.drawingDp(12.5f).value, .001f)
            assertEquals(48f * expected, scale.gripWidth.value, .001f)
            assertEquals(4f * expected, scale.gripThickness.value, .001f)
            assertEquals(112f * maxOf(1f, expected), scale.gripHitWidth.value, .001f)
            val touch = scale.localTouchBounds(DpSize(48.dp, 48.dp), height.dp)
            assertEquals(48f, touch.width.value * expected, .001f)
            assertEquals(minOf(height, 48).toFloat(), touch.height.value * expected, .001f)
            for (target in listOf(22f, 24f, 26f, 28f)) {
                assertEquals(target * maxOf(1f, expected), scale.hitUnits(target) * scale.factor, .001f)
            }
        }
    }

    @Test fun scaleFollowsOnlyTheGeometryActuallyAcknowledgedAtThisDisplayDensity() {
        for (dpi in listOf(1f, 1.5f, 2.375f, 3.5f)) {
            val density = Density(dpi)
            for (style in WindowChromeStyle.entries) {
                for (height in WindowChromeSizes.range(style)) {
                    val sizes = WindowChromeSizes.defaults.withHeight(style, height)
                    val scene = CompositorScene(compactHeaderPx = windowChromeRequestPx(style, true, density, sizes),
                        chromeRendererGeneration = 7L)
                    val bar = workspaceWindowChrome(true, style == WindowChromeStyle.MINIMAL, scene, 7L)
                    assertEquals(WindowBarScale.forHeight(style, height), bar.contentScale(density))
                    val late = workspaceWindowChrome(true, style == WindowChromeStyle.MINIMAL, scene, 6L)
                    assertEquals(WindowBarScale.Default, late.contentScale(density))
                }
            }
        }
    }

    @Test fun largerControlsAdmitFewerCommandsWithoutLosingAnyFromTheOverflowMenu() {
        val layout = BarComponentRegistry.default(BarKind.WINDOW)
        val commands = WindowHeaderCommand.entries.toSet()
        val largest = WindowBarScale.forHeight(WindowChromeStyle.STANDARD, 52)
        val default = WindowHeaderPolicy.resolve(layout, 310f, true, true)
        val enlarged = WindowHeaderPolicy.resolve(layout, 310f, true, true, largest)
        assertTrue("dpi" in default.layout.visibleItems())
        assertFalse("dpi" in enlarged.layout.visibleItems())
        assertTrue(WindowHeaderCommand.DPI in enlarged.overflowCommands(commands))
        val matching = WindowHeaderPolicy.resolve(layout, 310f * largest.factor, true, true, largest)
        assertEquals(default.layout, matching.layout)
        assertEquals(default.titleWidthDp, matching.titleWidthDp, .001f)
        for (size in WindowChromeSizes.range(WindowChromeStyle.STANDARD)) {
            val scale = WindowBarScale.forHeight(WindowChromeStyle.STANDARD, size)
            for (width in listOf(95f, 140f, 220f, 310f)) {
                val plan = WindowHeaderPolicy.resolve(layout, width, true, true, scale)
                val shown = plan.layout.visibleItems()
                assertEquals(1, shown.count { it == "more" })
                assertEquals(commands, commands.filter { it.id in shown }.toSet() + plan.overflowCommands(commands))
                val reserved = (commands.filter { it.id in shown }.sumOf { scale.hitUnits(it.widthDp).toDouble() } +
                    scale.hitUnits(26f) + scale.hitUnits(18f) + 2f * WindowHeaderPolicy.HORIZONTAL_PADDING_DP) * scale.factor
                assertTrue("width=$width size=$size reserved=$reserved", reserved <= width + .001f)
            }
        }
    }
}
