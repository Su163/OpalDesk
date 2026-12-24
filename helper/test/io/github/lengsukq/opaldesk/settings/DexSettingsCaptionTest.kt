package io.github.lengsukq.opaldesk.settings

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.bar.*
import io.github.lengsukq.opaldesk.compositor.*
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.ui.WindowBarScale
import org.junit.Assert.*
import org.junit.Test

class DexSettingsCaptionTest {
    private val calls = mutableListOf<String>()
    private val controls = CaptionControls({ calls.add("close") }, { calls.add("minimize") },
        { calls.add("fill") }, { calls.add("back") })

    @Test fun minimalMenuDispatchesOnlyLocalWindowActionsAndCanRestore() {
        val actions = settingsCaptionActions(null, true, controls, { calls.add("edit") }, Int::toString)
        assertEquals(listOf(WindowMenuIcon.BACK, WindowMenuIcon.MINIMIZE, WindowMenuIcon.RESTORE,
            WindowMenuIcon.CONTROL_CENTER, WindowMenuIcon.CLOSE), actions.map { it.icon })
        actions.forEach { it.run() }
        assertEquals(listOf("back", "minimize", "fill", "edit", "close"), calls)
    }

    @Test fun compactAndReorderedClassicCaptionsKeepEveryOmittedControlAccessible() {
        for (swapped in listOf(false, true)) for (size in listOf(28, 36, 52)) {
            for (width in listOf(95f, 180f, 310f, 600f)) {
                val layout = BarComponentRegistry.default(BarKind.WINDOW, swapped).setItemVisible(BarComponentId.MINIMIZE, false)
                val plan = WindowHeaderPolicy.resolve(layout, width, false, true,
                    WindowBarScale.forHeight(WindowChromeStyle.STANDARD, size))
                val actions = settingsCaptionActions(plan, false, controls, {}, Int::toString)
                val visible = plan.layout.visibleItems()
                for (command in listOf(WindowHeaderCommand.BACK, WindowHeaderCommand.MINIMIZE, WindowHeaderCommand.CLOSE))
                    assertEquals(command.id !in visible, actions.any { it.icon == command.icon })
                assertTrue(actions.any { it.icon == WindowMenuIcon.MAXIMIZE })
                assertTrue(actions.any { it.icon == WindowMenuIcon.CONTROL_CENTER })
                assertFalse(actions.any { it.icon == WindowMenuIcon.DPI })
            }
        }
    }

    @Test fun settingsMenuNeverBorrowsAnAppWindowIdOrOutlivesItsSlot() {
        var mounted = true
        val settings = WindowHeaderMenuRequest(null, Offset.Zero, emptyList(), { mounted })
        val app = settings.copy(windowId = 42)
        assertTrue(settings.hasVisibleOwner(true) { error("Settings has no daemon window") })
        assertFalse(settings.hasVisibleOwner(false) { true })
        assertFalse(app.hasVisibleOwner(true) { false })
        assertTrue(app.hasVisibleOwner(false) { it == 42 })
        mounted = false
        assertFalse(settings.hasVisibleOwner(true) { true })
        assertFalse(app.hasVisibleOwner(true) { true })
    }
}
