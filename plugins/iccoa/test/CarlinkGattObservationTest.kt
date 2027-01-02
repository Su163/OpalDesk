package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CarlinkGattObservationTest {
    @Test fun summaryReportsEachTableWithoutAnyRawUuidOrDeviceName() {
        val lines = mutableListOf<String>()
        val evidence = CarlinkGattObservation { lines += it }
        evidence.selected(AdvertisementHint.SHORT)
        evidence.bond(CarlinkBond.BONDED)
        evidence.mtu(0, true)
        val gap = UUID.fromString("00001800-0000-1000-8000-00805f9b34fb")
        val gatt = UUID.fromString("00001801-0000-1000-8000-00805f9b34fb")
        val privateService = UUID.fromString("daafb120-aaa1-4fff-aaee-bbbbbbbbbbbb")
        evidence.table(CarlinkTableEvidence.summarize(listOf(gap, gatt, privateService), false,false,false))
        evidence.changed()
        evidence.table(CarlinkTableEvidence.summarize(listOf(gap, gatt), false,false,false))
        assertEquals(2, lines.size)
        assertEquals("ble_service_missing_a1_gfew_d13s13k0240",
            evidence.failure("ble_service_missing_a1_gfew"))
        assertFalse(lines.joinToString().contains(privateService.toString()))
        assertEquals("network_lost", evidence.failure("network_lost"))
    }

    @Test fun evenRepeatedChangesAndHugeTablesStayInTheHostContract() {
        val evidence = CarlinkGattObservation()
        evidence.selected(AdvertisementHint.BOTH)
        repeat(50) {
            evidence.changed()
            evidence.table(CarlinkTableEvidence(999, 31, 7))
        }
        val code = evidence.failure("ble_service_missing_a1_gmany")
        assertTrue(code.matches(Regex("[a-zA-Z_][a-zA-Z_0-9]{0,47}")))
        assertTrue(code.endsWith("zv7".repeat(4)))
    }
}
