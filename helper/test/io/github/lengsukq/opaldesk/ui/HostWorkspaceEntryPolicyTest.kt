package io.github.lengsukq.opaldesk.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostWorkspaceEntryPolicyTest {
    @Test fun selectorUsesTheReadyLocalEntryGate() {
        assertTrue(hostCanChooseWorkspaceMode(HostSessionStage.READY, true))
        for (stage in HostSessionStage.entries) {
            assertFalse(hostCanChooseWorkspaceMode(stage, false))
            if (stage != HostSessionStage.READY) assertFalse(hostCanChooseWorkspaceMode(stage, true))
        }
    }
}
