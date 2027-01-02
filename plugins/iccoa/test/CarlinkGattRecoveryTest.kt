package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

/** Fake radio callbacks drive the same table resolver and state machine as the Android entry. */
class CarlinkGattRecoveryTest {
    private data class Ch(val handle: Int, val write: Boolean = false, val notify: Boolean = false)
    private val writer = Ch(11, write = true)
    private val reader = Ch(12, notify = true)
    private val complete = CarlinkGattEndpoints(writer, reader)
    private val empty = emptyList<CarlinkGattEndpoints<Ch>>()
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val errors = mutableListOf<String>()
    private val prompts = mutableListOf<Int>()
    private var opens = 0
    private var queries = 0
    private val setup: CarlinkGattSetup = CarlinkGattSetup(
        { delay, fn -> timers += delay to fn }, { open() }, { queries++ }, { errors += it },
        { CarlinkBond.NONE })

    private fun open() {
        opens++
        setup.connecting()
        setup.connected { false }
        timers.last().second() // Receiver has settled; discovery is now allowed.
    }

    private fun table(rows: List<CarlinkGattEndpoints<Ch>>, hint: Boolean? = true, count: Int = rows.size) {
        when (val observed = resolveCarlinkGatt(hint, count, rows, Ch::write, Ch::notify)) {
            is CarlinkGattTable.Missing -> setup.servicesReady(observed.reason, observed.mayRetry)
            is CarlinkGattTable.Complete -> if (setup.servicesReady()) {
                setup.notificationsEnabled<String>(false, null, { fail("unexpected descriptor write") },
                    { prompts += observed.client.handle })
            }
        }
    }

    @Test fun partialFirstTableRecoversWithoutDoublePromptingOrReopening() {
        open()
        table(listOf(CarlinkGattEndpoints(writer, null)))
        assertEquals(1500L, timers.last().first)
        val pending = timers.last().second
        table(listOf(complete)) // A duplicate callback is not a new request.
        assertTrue(prompts.isEmpty())
        setup.databaseChanged()
        pending()
        assertEquals(2, queries)
        table(listOf(complete))
        table(listOf(complete))
        timers.toList().forEach { it.second() }
        assertEquals(listOf(writer.handle), prompts)
        assertEquals(1, opens)
        assertTrue(errors.isEmpty())
    }

    @Test fun twiceMissingAdvertisedServiceUsesOneNewLinkThenAcceptsCorrectChannel() {
        open()
        table(empty, count = 2)
        timers.last().second()
        table(empty, count = 2)
        assertEquals(5000L, timers.last().first)
        assertTrue(prompts.isEmpty())
        timers.last().second()
        table(listOf(complete))
        assertEquals(2, opens)
        assertEquals(3, queries)
        assertEquals(listOf(writer.handle), prompts)
        assertTrue(errors.isEmpty())
    }

    @Test fun advertisementWithoutBootstrapFailsBoundedlyAndNeverPrompts() {
        open()
        repeat(2) {
            table(empty, count = 4)
            timers.last().second()
        }
        table(empty, count = 4)
        timers.toList().forEach { it.second() }
        setup.databaseChanged()
        assertEquals(2, opens)
        assertEquals(3, queries)
        assertEquals(listOf("ble_service_missing_a1_gfew"), errors)
        assertTrue(prompts.isEmpty())
    }

    @Test fun noHintOrMatchingServiceFailsImmediatelyRegardlessOfBluetoothName() {
        open()
        table(empty, hint = false, count = 5)
        timers.toList().forEach { it.second() }
        assertEquals(listOf("ble_service_missing_a0_gfew"), errors)
        assertEquals(1, queries)
        assertTrue(prompts.isEmpty())
    }

    @Test fun characteristicHalvesFromDifferentServicesNeverMakeAPair() {
        val rows = listOf(CarlinkGattEndpoints(writer, null), CarlinkGattEndpoints(null, reader))
        assertTrue(resolveCarlinkGatt(true, 2, rows, Ch::write, Ch::notify) is CarlinkGattTable.Missing)
        val later = CarlinkGattEndpoints(Ch(21, write = true), Ch(22, notify = true))
        val valid = resolveCarlinkGatt(false, 3, rows + later, Ch::write, Ch::notify)
        assertEquals(CarlinkGattTable.Complete(later.client!!, later.server!!), valid)
    }

    @Test fun incapableCharacteristicsNeverEnablePairing() {
        val invalid = listOf(CarlinkGattEndpoints(reader, writer), CarlinkGattEndpoints(writer, Ch(13)))
        assertTrue(resolveCarlinkGatt(true, 2, invalid, Ch::write, Ch::notify) is CarlinkGattTable.Missing)
    }

    @Test fun disconnectionCancelsPendingServiceRetry() {
        open()
        table(empty)
        setup.linkFailed("ble_link_19")
        timers.toList().forEach { it.second() }
        assertEquals(listOf("ble_link_19"), errors)
        assertEquals(1, queries)
        assertTrue(prompts.isEmpty())
    }

    @Test fun errorStatusNeverTreatedAsAnIncompleteSuccessfulTable() {
        open()
        assertFalse(setup.servicesReady("ble_service_status_133"))
        timers.toList().forEach { it.second() }
        assertEquals(listOf("ble_service_status_133"), errors)
        assertEquals(1, queries)
    }

    @Test fun alreadyReopenedForTransportNeverOpensAThirdClient() {
        setup.connecting()
        setup.linkFailed("ble_link_133")
        timers.last().second()
        table(empty)
        timers.last().second()
        table(empty)
        timers.last().second()
        table(listOf(complete))
        // open() was called once for the reconnect (the initial client was started above).
        assertEquals(1, opens)
        assertEquals(3, queries)
        assertEquals(listOf(writer.handle), prompts)
    }
}
