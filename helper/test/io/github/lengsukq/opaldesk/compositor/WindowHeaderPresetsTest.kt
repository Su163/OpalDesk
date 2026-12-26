package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.bar.BarComponentRegistry
import io.github.lengsukq.opaldesk.bar.BarKind
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol.Presentation
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class WindowHeaderPresetsTest {
    private val desk = WindowRect(60, 32, 1836, 1000)
    private val stage = WindowRect(280, 60, 1740, 960)
    private val app = CompositorWindow(4, "example.app", ".Main", "Example", "LIVE", Presentation.FLOATING,
        WindowRect(320, 96, 800, 800), 1376, 960, 280, 3, 20, 1, true, 0, false)
    private val sizes = listOf(WindowMenuIcon.PHONE, WindowMenuIcon.TABLET, WindowMenuIcon.DESKTOP)
    private fun target(win: CompositorWindow = app, area: WindowRect = desk, header: Int = 36,
                       mode: WorkspaceMode = WorkspaceMode.DESKTOP, inside: Boolean = mode == WorkspaceMode.STAGE) =
        WindowPresetLayout.forWindow(win, area, header, 1.25f, mode, inside)
    private fun actions(layout: WindowPresetLayout, valid: () -> Boolean = { true },
                        apply: (WindowRect, String) -> Unit = { _, _ -> }) =
        windowSizeShortcutActions(Int::toString, { layout }, valid, apply)

    @Test fun bothCaptionMenusExposeExactlyThreeShortcutsThatDispatchOnlyToThisWindow() {
        val layout = target()!!
        val classic = WindowHeaderPolicy.resolve(BarComponentRegistry.default(BarKind.WINDOW), 500f, false, false)
        for (plan in listOf(classic, null)) {
            val writes = mutableListOf<Pair<WindowRect, String>>()
            val noop = { }
            val controls = WindowHeaderControls(noop, noop, noop, noop, null, noop, noop, noop, {}, noop) {
                actions(layout) { frame, pres -> writes += frame to pres }
            }
            val items = buildWindowHeaderActions(Int::toString, controls, plan, false, false, false)
            val shortcuts = items.filter { it.icon in sizes }
            assertEquals(sizes, shortcuts.map { it.icon })
            assertTrue(shortcuts.all { it.enabled && !it.selected })
            shortcuts.forEach { it.run() }
            assertEquals(WindowSizeShortcut.entries.map { layout.frame(it) to Presentation.FLOATING }, writes)
        }
    }

    @Test fun sizeExcludesActualCaptionAndOnlyMovesIfWorkAreaRequiresIt() {
        val expected = listOf(9.0 / 16, 4.0 / 3, 16.0 / 10)
        for (header in listOf(14, 36, 65)) {
            for (area in listOf(desk, stage)) {
                val layout = target(app.copy(stageFrame = area == stage), area, header,
                    if (area == stage) WorkspaceMode.STAGE else WorkspaceMode.DESKTOP)!!
                WindowSizeShortcut.entries.forEachIndexed { i, item ->
                    val rect = layout.frame(item)!!
                    assertEquals(expected[i], rect.width.toDouble() / (rect.height - header), .012)
                    assertEquals(app.frame.left.coerceAtMost(area.right - rect.width), rect.left)
                    assertEquals(app.frame.top.coerceAtMost(area.bottom - rect.height), rect.top)
                    assertTrue(rect.left >= area.left && rect.top >= area.top &&
                        rect.right <= area.right && rect.bottom <= area.bottom)
                }
            }
        }
    }

    @Test fun stageDoesNotWriteDesktopBoundsAndReselectingIsIdempotent() {
        var live = target(app.copy(stageFrame = true, renderResolutionPinned = true), stage, mode = WorkspaceMode.STAGE)!!
        val written = mutableListOf<String>()
        fun menu() = windowSizeShortcutActions(Int::toString, { live }, { true }) { frame, pres ->
            written += pres
            live = live.copy(window = live.window.copy(frame = frame))
        }
        menu()[1].run()
        val reopened = menu()
        assertEquals(listOf(false, true, false), reopened.map { it.selected })
        reopened[1].run()
        assertEquals(listOf(Presentation.STAGE_AREA), written)
    }

    @Test fun expiredMenuAndUnsupportedWorkspaceCannotDispatch() {
        var current = target()
        var valid = true
        var writes = 0
        val opened = windowSizeShortcutActions(Int::toString, { current }, { valid }) { _, _ -> writes++ }
        valid = false
        opened.first().run()
        valid = true
        current = target(app.copy(stageFrame = true), stage, mode = WorkspaceMode.STAGE)
        opened.first().run()
        current = null
        opened.first().run()
        assertEquals(0, writes)
        assertNull(target(app.copy(stageParked = true)))
        assertNull(target(app.copy(presentation = Presentation.FULLSCREEN)))
        assertNull(target(app.copy(multitaskFrame = true)))
        assertNull(target(app, mode = WorkspaceMode.MULTITASK))
        assertNull(target(app, mode = WorkspaceMode.STAGE, inside = false))
        assertNull(target(app.copy(stageFrame = true)))
    }

    @Test fun crampedAreasNeverClaimADistortedOrDuplicatePreset() {
        val narrow = target(area = WindowRect(0, 0, 315, 700))!!
        var writes = 0
        val list = actions(narrow) { _, _ -> writes++ }
        assertTrue(list[0].enabled)
        assertFalse(list[2].enabled)
        list[2].run()
        assertEquals(0, writes)
        assertNull(target(area = WindowRect(0, 0, 220, 700)))
        // Just enough height for a portrait content frame if optional launch margins are relaxed.
        val short = target(area = WindowRect(0, 0, 1200, 500))!!
        val restored = short.frame(WindowSizeShortcut.PORTRAIT)!!
        assertTrue(restored.height <= 500)
        assertEquals(9.0 / 16, restored.width.toDouble() / (restored.height - 36), .008)
    }
}
