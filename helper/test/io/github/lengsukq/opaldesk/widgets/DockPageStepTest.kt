package io.github.lengsukq.opaldesk.widgets

import io.github.lengsukq.opaldesk.ui.DesktopWheelScrollPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class DockPageStepTest {
    @Test fun widgetCyclesFromCurrentPageAndOwnsOneWheelDirection() {
        var page = 0
        for (expected in listOf(1, 2, 0)) {
            page = DockPageStep.next(page, DockPageStep.direction(.2f, 1f), 3)
            assertEquals(expected, page)
        }
        assertEquals(2, DockPageStep.next(page, DockPageStep.direction(-1f, .1f), 3))
        assertEquals(0, DockPageStep.direction(Float.NaN, 1f))
        assertEquals(0, DockPageStep.direction(0f, .06f))
        assertEquals(0, DockPageStep.next(0, 1, 1))
    }

    @Test fun fourDockEdgesUseOneConventionalWheelStepInBothDirections() {
        // Top/bottom are horizontal; left/right retain native vertical semantics.
        for (horizontal in listOf(true, false)) for (rtl in listOf(false, true)) for (y in listOf(-1f, 1f)) {
            assertEquals(48f * y, DesktopWheelScrollPolicy.pixels(0f, y, horizontal, 48f, horizontal, rtl), 0f)
        }
    }
}
