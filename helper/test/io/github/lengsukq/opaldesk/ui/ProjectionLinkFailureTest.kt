package io.github.lengsukq.opaldesk.ui

import org.junit.Assert.*
import org.junit.Test

class ProjectionLinkFailureTest {
    @Test fun onlyConfirmedPinProofFailureMentionsTheCode() {
        val cases = listOf("authentication", "iap2", "rfcomm_timeout", "rfcomm_connect", "ble_offer_timeout",
            "iccoa_bind", "iccoa_connect", "iccoa_timeout", "iccoa_interrupted", "iccoa_identity_changed",
            "iccoa_signature", "iccoa_rejected", "iccoa_protocol", "timeout_AUTHENTICATING")
        for (code in cases) {
            val chinese = requireNotNull(projectionLinkFailureMessage(code, true))
            val english = requireNotNull(projectionLinkFailureMessage(code, false))
            assertFalse(chinese.contains("验证码") || chinese.contains("忘记"))
            assertFalse(english.contains("code") || english.contains("forget"))
        }
        assertTrue(projectionLinkFailureMessage("iccoa_pin_proof", true)!!.contains("验证码"))
        assertTrue(projectionLinkFailureMessage("iccoa_pin_proof", false)!!.contains("code"))
    }

    @Test fun distinguishesRfcommFromAuthenticationAndPreservesOtherMessages() {
        assertTrue(projectionLinkFailureMessage("rfcomm_timeout", true)!!.contains("蓝牙连接超时"))
        assertTrue(projectionLinkFailureMessage("rfcomm_timeout", false)!!.contains("Bluetooth"))
        assertNull(projectionLinkFailureMessage("certificate_mismatch", true))
    }
}
