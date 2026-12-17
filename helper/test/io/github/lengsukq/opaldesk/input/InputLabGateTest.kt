package io.github.lengsukq.opaldesk.input

import org.junit.Assert.*
import org.junit.Test

class InputLabGateTest {
    @Test fun optionalFeaturesNeedInstalledBetaAndTheirOwnOptIn() {
        val supported = InputLabFeature.entries.toSet()
        val physical = InputLabFeature.PHYSICAL_GAMEPAD
        val remote = InputLabFeature.BLUETOOTH_REMOTE
        val installed = InputLabStatus(true, true, setOf(physical), supported)
        assertTrue(installed.active(physical))
        assertFalse(installed.active(remote))
        assertFalse(installed.copy(betaSelected = false).active(physical))
        assertFalse(installed.copy(installed = false).active(physical))
        assertFalse(installed.copy(supported = setOf(remote)).active(physical))
        assertFalse(installed.copy(features = emptySet()).active(physical))
    }

    @Test fun legacyWpsExceptionAndSideBackStayAvailableWithoutInputLab() {
        val wps = "cn.wps.moffice_eng"
        val back = InputBindingRule.defaultRules().first { it.id == "default_mouse_right_back" }
            .copy(rightClickPassthroughPackages = listOf(wps))
        val side = InputBindingRule.defaultRules().first { it.id == "default_mouse_back" }
        val newRule = back.copy(id = "lab-launch", actionId = InputBindingAction.LAUNCH_APP.actionId)
        val retained = InputLabPrefs.allowedActions(listOf(back, side, newRule))
        assertEquals(listOf(back, side), retained)
        assertEquals(listOf(wps), retained.first().rightClickPassthroughPackages)
        assertTrue(retained.all { it.enabled })
    }
}
