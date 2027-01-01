package io.github.lengsukq.opaldesk.external

import org.junit.Assert.*
import org.junit.Test

class WirelessAvRouteObservationTest {
    @Test fun logsOnlyClassifiedSystemWirelessTransitionsWithoutNamesOrAssumedPlayout() {
        val empty = ExternalDesktopSession()
        val wireless = ExternalDesktopSession(
            mode = ExternalDesktopMode.PRESENTATION, displayId = 2,
            displayName = "private-name", widthPx = 1920, heightPx = 1080, refreshRateHz = 60,
            isWirelessDisplay = true,
        )
        val active = wirelessAvRouteObservation(empty, wireless)!!
        assertTrue(active.contains("system_wireless_classified phase=active"))
        assertTrue(active.contains("mediaClock=system_unobservable playout=unmeasured"))
        assertFalse(active.contains("private-name"))
        assertNull(wirelessAvRouteObservation(wireless, wireless.copy(displayName = "new-name")))
        assertNull(wirelessAvRouteObservation(empty, wireless.copy(isRemoteCastDisplay = true)))
        assertNull(wirelessAvRouteObservation(empty, wireless.copy(isWirelessDisplay = false)))
        assertTrue(wirelessAvRouteObservation(wireless, empty)!!.contains("phase=ended"))
    }
}
