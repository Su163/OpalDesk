package io.github.lengsukq.opaldesk.input

import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient.BindingCapability
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient.State
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BetaPeripheralCapabilityTest {
    private fun decode(vararg fields: Int): State = checkNotNull(
        BetaPeripheralLockClient.decodeConfiguration(State(), fields.size * Int.SIZE_BYTES, fields.iterator()::nextInt),
    )

    @Test
    fun legacyRepliesDoNotClaimSystemSupportOrBlockExistingControls() {
        val routing = decode(1, 0)
        assertTrue(routing.penExternal)
        assertFalse(routing.touchExternal)
        assertFalse(routing.globalSupported)
        assertEquals(BindingCapability.UNKNOWN, routing.bindingCapability)
        assertTrue(routing.canToggleBinding(global = false))
        assertFalse(routing.canToggleBinding(global = true))

        val global = decode(0, 1, 0, 0)
        assertTrue(global.globalSupported)
        assertEquals(BindingCapability.UNKNOWN, global.bindingCapability)
        assertTrue(global.canToggleBinding(global = true))
    }

    @Test
    fun unsupportedSystemBlocksBothEnablesButNotRelease() {
        val state = decode(1, 1, 0, 0, BridgeProtocol.BetaPeripheralState.CAPABILITY_UNSUPPORTED)
        assertEquals(BindingCapability.UNSUPPORTED, state.bindingCapability)
        assertFalse(state.canToggleBinding(global = false))
        assertFalse(state.canToggleBinding(global = true))

        val activeGlobal = state.copy(enabled = true, global = true)
        assertTrue(activeGlobal.canToggleBinding(global = true))
        assertFalse(activeGlobal.canToggleBinding(global = false))
        assertTrue(state.copy(enabled = true).canToggleBinding(global = false))
    }

    @Test
    fun availableApiIsNotAnAcknowledgedBindingAndCanStillBePending() {
        val state = decode(1, 1, 0, 0, BridgeProtocol.BetaPeripheralState.CAPABILITY_AVAILABLE)
        assertEquals(BindingCapability.AVAILABLE, state.bindingCapability)
        assertFalse(state.enabled)
        assertEquals(0, state.bound)
        assertTrue(state.canToggleBinding(global = false))
        assertTrue(state.canToggleBinding(global = true))
        assertFalse(state.copy(pending = true).canToggleBinding(global = true))
    }

    @Test
    fun unrecognizedProbeStatusRemainsUnknownAndMalformedRepliesAreRejected() {
        assertEquals(BindingCapability.UNKNOWN, decode(1, 1, 0, 0, 0).bindingCapability)
        assertEquals(BindingCapability.UNKNOWN, decode(1, 1, 0, 0, 99).bindingCapability)
        assertNull(BetaPeripheralLockClient.decodeConfiguration(State(), 3 * Int.SIZE_BYTES) { error("malformed response") })
        val fields = intArrayOf(1, 1, 0, -1, 0).iterator()
        assertNull(BetaPeripheralLockClient.decodeConfiguration(State(), 5 * Int.SIZE_BYTES, fields::nextInt))
    }
}
