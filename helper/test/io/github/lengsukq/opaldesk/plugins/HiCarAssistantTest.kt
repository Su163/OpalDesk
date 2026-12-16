package io.github.lengsukq.opaldesk.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HiCarAssistantTest {
    private val ready = HiCarEnvironment(HiCarClient.AVAILABLE, launcher = true, protectedEvents = true,
        bluetooth = true, wifi = true, usbAccessory = true)

    @Test fun noThirdPartyOrUnverifiedClientHandoff() {
        for (mode in listOf(false, true)) {
            for (client in listOf(HiCarClient.NOT_FOUND, HiCarClient.NOT_SYSTEM)) {
                assertEquals(HiCarTarget.PHONE_SETTINGS, ready.copy(client = client).next(mode))
            }
            assertEquals(HiCarTarget.CLIENT_SETTINGS, ready.copy(client = HiCarClient.DISABLED).next(mode))
            assertEquals(HiCarTarget.PHONE_SETTINGS, ready.copy(launcher = false).next(mode))
        }
    }

    @Test fun wirelessChecksBluetoothThenWifiAndWiredSkipsBoth() {
        val off = ready.copy(bluetooth = false, wifi = false)
        assertEquals(HiCarTarget.BLUETOOTH, off.next(false))
        assertEquals(HiCarTarget.WIFI, off.copy(bluetooth = true).next(false))
        assertEquals(HiCarTarget.SYSTEM_CLIENT, ready.next(false))
        assertEquals(HiCarTarget.SYSTEM_CLIENT, off.next(true))
        assertEquals(HiCarTarget.SYSTEM_CLIENT, off.copy(usbAccessory = false).next(true))
    }

    @Test fun unavailableRadioStatusDoesNotBlockTheSystemPrompt() {
        val unknown = ready.copy(bluetooth = null, wifi = null)
        assertEquals(HiCarTarget.SYSTEM_CLIENT, unknown.next(false))
        assertEquals(HiCarTarget.WIFI, unknown.copy(wifi = false).next(false))
    }

    @Test fun wirelessHintRequiresCompleteServiceDataNotANameOrPartialUuid() {
        val hint = byteArrayOf(1, 1, 1, 3, 41, 52, 63, 4, 7, 16, 99)
        org.junit.Assert.assertTrue(matchesHiCarHint(hint))
        org.junit.Assert.assertFalse(matchesHiCarHint(null))
        org.junit.Assert.assertFalse(matchesHiCarHint(hint.copyOf(10)))
        org.junit.Assert.assertFalse(matchesHiCarHint(hint.copyOf(12)))
        for (index in listOf(0, 1, 2, 3, 7, 9)) {
            org.junit.Assert.assertFalse(matchesHiCarHint(hint.clone().also { it[index] = 0 }))
        }
    }

    @Test fun protectedEventsDoNotAcceptStickyUnrelatedOrWrongIdentitySignals() {
        assertNull(hiCarEvent("android.hardware.usb.action.USB_ACCESSORY_ATTACHED", null, false))
        assertNull(hiCarEvent("com.huawei.hicar.ACTION_CARD_UPDATE", HICAR_PACKAGE, false))
        assertNull(hiCarEvent(HICAR_STARTED, HICAR_PACKAGE, true))
        assertNull(hiCarEvent(HICAR_STARTED, "third.party", false))
        assertNull(hiCarEvent(HICAR_STOPPED, "third.party", false))
        assertEquals(HiCarEvent.STARTED, hiCarEvent(HICAR_STARTED, HICAR_PACKAGE, false))
        assertEquals(HiCarEvent.STOPPED, hiCarEvent(HICAR_STOPPED, null, false))
    }
}
