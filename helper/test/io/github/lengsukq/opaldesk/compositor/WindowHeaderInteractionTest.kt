package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.bar.BarComponentRegistry
import io.github.lengsukq.opaldesk.bar.BarKind
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol.Presentation
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class WindowHeaderInteractionTest {
    private fun action(icon: WindowMenuIcon, enabled: Boolean = true, selected: Boolean = false) =
        WindowHeaderAction(icon.name, selected, icon = icon, enabled = enabled) {}

    @Test fun positionUsesMeasuredContentInsteadOfCountingRows() {
        val viewport = WindowMenuViewport(800, 620, 1f, 42f, 1f)
        val anchor = Offset(730f, 580f)
        val shortMenu = viewport.position(anchor, 112)
        val wrappedMenu = viewport.position(anchor, 197)
        assertEquals(85, shortMenu.y - wrappedMenu.y)
        assertEquals(shortMenu.x, wrappedMenu.x)
        assertTrue(wrappedMenu.x + viewport.menuWidth <= 790)
        assertTrue(wrappedMenu.y >= 48)
    }

    @Test fun viewportFitsLargeTextShortScreensAndCornersWithoutScalingAppGeometry() {
        val regular = WindowMenuViewport(800, 600, 1f, 34f, 1f)
        val large = WindowMenuViewport(800, 600, 1f, 34f, 1.3f)
        assertTrue(large.menuWidth > regular.menuWidth)
        for ((w, h) in listOf(1 to 1, 128 to 70, 400 to 240, 780 to 360, 1920 to 1080)) {
            for (density in listOf(1f, 1.5f, 2.625f)) {
                val v = WindowMenuViewport(w, h, density, 36f, 1.3f)
                for (anchor in listOf(Offset.Zero, Offset(w.toFloat(), h.toFloat()), Offset(Float.NaN, Float.NaN))) {
                    val p = v.position(anchor, v.heightLimit)
                    assertTrue(v.menuWidth in 1..w && v.heightLimit in 1..h)
                    assertTrue(p.x >= 0 && p.x + v.menuWidth <= w)
                    assertTrue(p.y >= 0 && p.y + v.heightLimit <= h)
                }
            }
        }
    }

    @Test fun keyboardTraversesEnabledRowsAndStartsOnANondestructiveChoice() {
        val navigation = WindowMenuNavigation(listOf(
            action(WindowMenuIcon.CLOSE), action(WindowMenuIcon.PHONE, enabled = false),
            action(WindowMenuIcon.TABLET), action(WindowMenuIcon.DESKTOP, selected = true),
        ))
        assertEquals(3, navigation.initial)
        assertEquals(3, navigation.step(null, backwards = false))
        assertEquals(3, navigation.step(0, backwards = true))
        assertEquals(2, navigation.step(0, backwards = false))
        assertEquals(0, navigation.step(3, backwards = false))
        assertEquals(0, navigation.first)
        assertEquals(3, navigation.last)
        val ordinary = WindowMenuNavigation(listOf(action(WindowMenuIcon.MINIMIZE), action(WindowMenuIcon.RELOAD),
            action(WindowMenuIcon.BACK), action(WindowMenuIcon.CLOSE)))
        assertEquals(2, ordinary.initial)
        val unavailable = WindowMenuNavigation(listOf(action(WindowMenuIcon.BACK, enabled = false)))
        assertNull(unavailable.initial)
        assertNull(unavailable.step(0, backwards = false))
    }

    @Test fun rapidPointerAndKeyboardCallbacksCanOnlyCommitTheSameMenuOnce() {
        var running = 0
        var dismissed = 0
        val actions = listOf(action(WindowMenuIcon.TABLET, enabled = false), WindowHeaderAction("Phone") { running++ })
        val menu = WindowMenuInvocation(WindowHeaderMenuRequest(7, Offset.Zero, actions))
        val dismiss = { dismissed++; Unit }
        menu.activate(0, { true }, dismiss)
        menu.activate(10, { true }, dismiss)
        assertEquals(0, dismissed)
        menu.activate(1, { true }) { dismiss(); menu.activate(1, { true }, dismiss) }
        menu.activate(1, { true }, dismiss)
        assertEquals(1, dismissed)
        assertEquals(1, running)
    }

    @Test fun staleMenuCannotDispatchAfterWindowOrOverlayIsReplaced() {
        var ran = false
        var dismissed = 0
        val menu = WindowMenuInvocation(WindowHeaderMenuRequest(4, Offset.Zero,
            listOf(WindowHeaderAction("Close", icon = WindowMenuIcon.CLOSE) { ran = true })))
        menu.activate(0, { false }) { dismissed++ }
        menu.activate(0, { true }) { dismissed++ }
        assertFalse(ran)
        assertEquals(1, dismissed)
        val app = CompositorWindow(4, "example.app", ".Main", "Example", "LIVE", Presentation.FLOATING,
            WindowRect(10, 10, 410, 400), 400, 370, 160, 3, 20, 1, true, 0, false, displayUniqueId = "vd-a")
        assertTrue(sameWindowHeaderOwner(app, app.copy(title = "New title", focused = false)))
        listOf(app.copy(taskId = 21), app.copy(displayId = 8), app.copy(displayUniqueId = "vd-b"),
            app.copy(windowId = 5), app.copy(userId = 10), app.copy(pkg = "example.other"), app.copy(stageParked = true),
            app.copy(presentation = Presentation.FULLSCREEN)).forEach { assertFalse(sameWindowHeaderOwner(app, it)) }
    }

    @Test fun closeIsLastAndSeparatedAndExistingSnapStateOnlyAppliesOnDesktop() {
        val noOp = {}
        val controls = WindowHeaderControls(noOp, noOp, noOp, noOp, null, noOp, noOp, noOp, {}, noOp) { emptyList() }
        val collapsedClose = WindowHeaderLayoutPlan(BarComponentRegistry.default(BarKind.WINDOW)
            .remove(WindowHeaderCommand.CLOSE.id), 0f)
        for (plan in listOf(collapsedClose, null)) {
            fun items(stage: Boolean) = buildWindowHeaderActions(Int::toString, controls, plan, true, false, stage,
                currentPresentation = Presentation.SNAP_RIGHT)
            val choices = items(false)
            assertEquals(listOf(WindowMenuIcon.PIN, WindowMenuIcon.SNAP_RIGHT), choices.filter { it.selected }.map { it.icon })
            assertEquals(1, choices.count { it.icon == WindowMenuIcon.CLOSE })
            assertEquals(WindowMenuIcon.CLOSE, choices.last().icon)
            assertTrue(choices.last().dividerBefore)
            assertFalse(items(true).any { it.selected && it.icon == WindowMenuIcon.SNAP_RIGHT })
        }
    }
}
