package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostWorkspaceEntryPolicyTest {
    @Test fun quickLaunchIsOneExplicitActionPerModeRegardlessOfSlotDefault() {
        val expected = listOf(WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.STAGE, WorkspaceLaunchMode.MULTITASK)
        val buttons = HostWorkspaceEntry.entries
        assertEquals(expected, buttons.map { it.mode })
        assertEquals(3, buttons.map { it.launchGlyph }.distinct().size)
        for (default in expected) {
            val opened = mutableListOf<WorkspaceLaunchMode>()
            buttons.forEach { button ->
                button.launch { name ->
                    opened += WorkspaceLaunchMode.resolve(WorkspaceLaunchMode.parse(name), default, false)
                }
            }
            assertEquals(expected, opened)
            assertEquals(default, WorkspaceLaunchMode.resolve(null, default, false))
        }
    }

    @Test fun keepThreeEqualTargetsOnPhonesAndReserveCopySpaceOnWideScreens() {
        for (available in listOf(204f, 242f, 304f, 360f, 520f, 640f, 1024f)) {
            for (scale in listOf(1f, 1.4f, 2f)) {
                val row = hostWorkspaceRowWidth(available, scale)
                assertTrue((row - 16f) / 3 >= 48f)
                if (!hostHeroSideBySide(available, scale)) assertEquals(available, row, .001f)
                else assertTrue(available - row - 24f >= 200f * scale)
            }
        }
    }

    @Test fun selectorUsesTheReadyLocalEntryGate() {
        assertTrue(hostCanChooseWorkspaceMode(HostSessionStage.READY, true))
        for (stage in HostSessionStage.entries) {
            assertFalse(hostCanChooseWorkspaceMode(stage, false))
            if (stage != HostSessionStage.READY) assertFalse(hostCanChooseWorkspaceMode(stage, true))
        }
    }
}
