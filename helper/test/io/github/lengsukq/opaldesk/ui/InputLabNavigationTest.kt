package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.input.InputBindingAction
import io.github.lengsukq.opaldesk.input.InputLabFeature
import io.github.lengsukq.opaldesk.input.InputLabStatus
import org.junit.Assert.*
import org.junit.Test

class InputLabNavigationTest {
    @Test fun distinctFeatureDestinationsReturnThroughPack() {
        val features = InputLabPage.entries.filterNot { it == InputLabPage.PACK || it == InputLabPage.APP_TOUCH }
        assertEquals(InputLabFeature.entries.toSet(), features.mapNotNull { it.feature }.toSet())
        assertEquals(4, features.size)
        assertTrue(features.all { it.back() == InputLabPage.PACK })
        assertNull(InputLabPage.PACK.back())
        assertEquals(InputLabPage.PHYSICAL, InputLabPage.APP_TOUCH.back())
    }

    @Test fun unavailableOrStablePackCannotNavigateIntoConfiguration() {
        val gamepad = InputLabFeature.PHYSICAL_GAMEPAD
        val available = setOf(gamepad)
        assertFalse(InputLabStatus(false, true, emptySet(), available).canConfigure(gamepad))
        assertFalse(InputLabStatus(true, false, available, available).canConfigure(gamepad))
        val off = InputLabStatus(true, true, emptySet(), available)
        assertTrue(off.canConfigure(gamepad))
        assertFalse(off.active(gamepad))
        assertFalse(off.canConfigure(InputLabFeature.BLUETOOTH_REMOTE))
    }

    @Test fun packStatusDoesNotCollapseIncompatibleAndOff() {
        assertEquals(InputLabCatalogState.ABSENT, InputLabCatalogState.resolve(false, false, true, false))
        assertEquals(InputLabCatalogState.INCOMPATIBLE, InputLabCatalogState.resolve(true, false, true, false))
        assertEquals(InputLabCatalogState.CHANNEL_OFF, InputLabCatalogState.resolve(true, true, false, false))
        assertEquals(InputLabCatalogState.INSTALLED_OFF, InputLabCatalogState.resolve(true, true, true, false))
        assertEquals(InputLabCatalogState.INSTALLED, InputLabCatalogState.resolve(true, true, true, true))
    }

    @Test fun legacyRightBackAndBasicShortcutsRemainInTheOldEditor() {
        assertFalse(InputBindingAction.BACK.isAdvancedInputLabAction())
        assertEquals(setOf(InputBindingAction.LAUNCH_APP, InputBindingAction.MUTE_MEDIA),
            InputBindingAction.entries.filter { it.isAdvancedInputLabAction() }.toSet())
    }
}
