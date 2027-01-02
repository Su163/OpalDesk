package io.github.lengsukq.opaldesk.extensions.iccoa

import io.github.lengsukq.opaldesk.extensions.iccoa.CarlinkScanCycle.Mode
import org.junit.Assert.*
import org.junit.Test

class CarlinkScanCycleTest {
    @Test fun legacyOnlyReceiverCanBeSelectedBeforeTheExtendedPass() {
        // Simulate a controller/receiver pair that omits the car in mixed/extended scan mode.
        val legacy = listOf("receiver" to "Carlink")
        val extended = listOf("speaker" to "Generic speaker")
        assertFalse(extended.any { it.first == "receiver" })

        val scan = Fixture(supportsExtended = true)
        scan.cycle.start()
        val current = scan.mode ?: error("scan not started")
        val firstResults = if (current == Mode.LEGACY) legacy else extended
        firstResults.forEach { (id, name) -> scan.advertise(current, id, name) }
        assertEquals("BLE · Carlink · eiver", scan.choices["receiver"])

        scan.cycle.close() // Manual selection also stops discovery.
        scan.delayed.single().invoke()
        assertEquals(listOf("start:LEGACY", "stop:LEGACY"), scan.events)
        assertFalse(scan.cycle.accepts(Mode.LEGACY))
    }

    @Test fun extendedOnlyReceiverIsStillDiscoverableWithoutDroppingOrDuplicatingLegacyResults() {
        val scan = Fixture(supportsExtended = true)
        scan.cycle.start()
        scan.advertise(Mode.LEGACY, "first", "Legacy receiver")
        val switch = scan.delayed.single()

        switch()
        switch()
        assertEquals(listOf("start:LEGACY", "stop:LEGACY", "start:EXTENDED"), scan.events)
        scan.advertise(Mode.LEGACY, "late", "Late legacy callback")
        assertFalse(scan.cycle.stopIfCurrent(Mode.LEGACY))

        scan.advertise(Mode.EXTENDED, "first", "Legacy receiver")
        assertEquals(1, scan.notifications)
        scan.advertise(Mode.EXTENDED, "second", "Extended receiver", hasService = true)
        assertEquals(setOf("first", "second"), scan.choices.keys)
        assertTrue(scan.choices.getValue("second").startsWith("ICCOA · "))
    }

    @Test fun legacyOnlyAdapterDoesNotRescan() {
        val scan = Fixture(supportsExtended = false)
        scan.cycle.start()
        assertEquals(Mode.LEGACY, scan.mode)
        assertTrue(scan.delayed.isEmpty())
        scan.cycle.close()
        scan.cycle.close()
        assertEquals(listOf("start:LEGACY", "stop:LEGACY"), scan.events)
    }

    @Test fun stoppingFailedExtendedPassRetainsPreviouslyDiscoveredCandidates() {
        val scan = Fixture(supportsExtended = true)
        scan.cycle.start()
        scan.advertise(Mode.LEGACY, "first", "Legacy receiver", hasService = true)
        scan.delayed.single().invoke()
        assertTrue(scan.cycle.stopIfCurrent(Mode.EXTENDED))
        assertFalse(scan.cycle.stopIfCurrent(Mode.EXTENDED))
        assertEquals(setOf("first"), scan.choices.keys)
        assertFalse(scan.cycle.accepts(Mode.EXTENDED))
        assertNull(scan.mode)
    }

    private class Fixture(supportsExtended: Boolean) {
        val events = mutableListOf<String>()
        val delayed = mutableListOf<() -> Unit>()
        val choices = mutableMapOf<String, String>()
        private val book = CarlinkScanBook()
        var mode: Mode? = null
            private set
        var notifications = 0
            private set
        val cycle = CarlinkScanCycle(supportsExtended,
            schedule = { millis, action ->
                assertEquals(CarlinkScanCycle.LEGACY_SCAN_MS, millis)
                delayed.add(action)
            },
            startScan = {
                check(mode == null)
                mode = it
                events.add("start:$it")
            },
            stopScan = {
                check(mode == it)
                mode = null
                events.add("stop:$it")
            },
        )

        fun advertise(mode: Mode, id: String, name: String, hasService: Boolean = false) {
            if (!cycle.accepts(mode)) return
            val hint = if (hasService) AdvertisementHint.SHORT else AdvertisementHint.NONE
            book.update(id, name, hint, 100, 100)
            book.label(id, 100, true)?.let {
                choices[id] = it
                notifications++
            }
        }
    }
}
