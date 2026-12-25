package io.github.lengsukq.opaldesk

import org.junit.Assert.assertEquals
import org.junit.Test

class HostScreenPowerSourceTest {
    @Test fun keyOriginIsCoarseAndUnknownNeverPretendsToBeInternal() {
        assertEquals(HostScreenPowerSource.KEY_UNKNOWN, HostScreenPowerSource.keyDevice(false, false, false))
        assertEquals(HostScreenPowerSource.KEY_INTERNAL, HostScreenPowerSource.keyDevice(true, false, false))
        assertEquals(HostScreenPowerSource.KEY_EXTERNAL, HostScreenPowerSource.keyDevice(true, true, false))
        assertEquals(HostScreenPowerSource.KEY_VIRTUAL, HostScreenPowerSource.keyDevice(true, false, true))
        assertEquals(HostScreenPowerSource.KEY_VIRTUAL, HostScreenPowerSource.keyDevice(true, true, true))
    }
}
