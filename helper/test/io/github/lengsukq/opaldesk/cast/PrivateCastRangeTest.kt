package io.github.lengsukq.opaldesk.cast

import org.junit.Assert.*
import org.junit.Test

class PrivateCastRangeTest {
    @Test fun cidrUsesHostAddressesAndSingleHostOrPointToPointKeepsEndpoints() {
        assertEquals(listOf("192.168.2.5", "192.168.2.6"), PrivateCastRange.parse("192.168.2.6/30")!!.hosts())
        assertEquals(listOf("10.1.1.4", "10.1.1.5"), PrivateCastRange.parse("10.1.1.5/31")!!.hosts())
        assertEquals(listOf("172.31.1.1"), PrivateCastRange.parse("172.31.1.1/32")!!.hosts())
        assertEquals(30, PrivateCastRange.parse("10.1.1.5/27")!!.hosts().size)
    }

    @Test fun explicitRangesArePrivateNumericBoundedAndInclusive() {
        assertEquals(32, PrivateCastRange.parse("10.1.2.10 - 10.1.2.41")!!.hosts().size)
        for (invalid in listOf("192.168.1.50-192.168.1.1", "10.1.2.10-10.1.2.42", "192.168.1.3/24",
            "example.org", "8.8.8.8", "172.32.0.1", "172.15.255.255", "127.0.0.1", "169.254.1.1",
            "224.0.0.1", "10.0.0.02", "10.0.0.1:19878", "10.0.0.1/3a", "10.0.0.1/32/32")) {
            assertNull(invalid, PrivateCastRange.parse(invalid))
        }
    }

    @Test fun onlyPermanentlyPinnedAddressesAreSelectedForActiveDiscovery() {
        val allowed = PrivateCastRange.parse("10.1.1.8-10.1.1.11")!!.hosts().toSet()
        val pins = mutableMapOf("10.1.1.8" to "aa".repeat(32), "10.1.1.9" to "short",
            "10.1.1.12" to "bb".repeat(32))
        assertEquals(listOf("10.1.1.8"), CastRangePeerSelection.pairedTargets(allowed) { pins[it].orEmpty() })
        pins.remove("10.1.1.8")
        assertTrue(CastRangePeerSelection.pairedTargets(allowed) { pins[it].orEmpty() }.isEmpty())
    }
}
