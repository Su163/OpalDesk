package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkScanBookTest {
    private val id = "00:11:22:33:44:55"
    private val now = 100L

    private fun CarlinkScanBook.observe(id: String, name: String?, hint: AdvertisementHint, seen: Long = now): String? {
        if (!update(id, name, hint, seen, seen)) return null
        return label(id, seen, true)
    }

    @Test fun lateNameAndLateServiceProduceTheSameReceiver() {
        val nameFirst = CarlinkScanBook()
        assertNull(nameFirst.evidence(id, now))
        assertNull(nameFirst.observe(id, "", AdvertisementHint.NONE))
        assertEquals("BLE · Unit · 44:55", nameFirst.observe(id, "Unit", AdvertisementHint.NONE))
        assertEquals(AdvertisementHint.NONE, nameFirst.evidence(id, now))
        val complete = nameFirst.observe(id, null, AdvertisementHint.SHORT)
        assertEquals("ICCOA · Unit · 44:55", complete)
        assertEquals(AdvertisementHint.SHORT, nameFirst.evidence(id, now))
        val serviceFirst = CarlinkScanBook()
        assertNotNull(serviceFirst.observe(id, null, AdvertisementHint.SHORT))
        assertEquals(complete, serviceFirst.observe(id, "Unit", AdvertisementHint.NONE))
        assertNull(serviceFirst.observe(id, null, AdvertisementHint.NONE))
        assertNull(serviceFirst.observe(id, "Unit", AdvertisementHint.SHORT))
    }

    @Test fun parkingLotRetainsSpaceForReceiversAndPromotions() {
        val book = CarlinkScanBook()
        repeat(MAX_GENERIC_CANDIDATES) { assertNotNull(book.observe(it.toString(), "Device", AdvertisementHint.NONE)) }
        assertNull(book.observe(id, "Device", AdvertisementHint.NONE))
        for (n in MAX_GENERIC_CANDIDATES until MAX_CANDIDATES) {
            assertNotNull(book.observe(n.toString(), null, AdvertisementHint.SHORT))
        }
        assertNull(book.observe(id, null, AdvertisementHint.SHORT))
        assertTrue(book.observe("0", null, AdvertisementHint.LONG)!!.startsWith("ICCOA · Device"))
    }

    @Test fun protocolRowsLeadButGenericFallbackRemainsAvailable() {
        val book = CarlinkScanBook()
        assertTrue(book.update(id, "Unit", AdvertisementHint.NONE, now, now))
        assertNull(book.label(id, now, false))
        assertEquals("BLE · Unit · 44:55", book.label(id, now, true))
        assertTrue(book.update(id, "Unit", AdvertisementHint.BOTH, now+1, now+1))
        assertEquals("ICCOA · Unit · 44:55", book.label(id, now+1, false))
        assertNull(book.label(id, now+1, true))
    }

    @Test fun queuedOldFutureAndExpiredObservationsDoNotAuthorizeConnection() {
        val book = CarlinkScanBook()
        assertFalse(book.update(id, "Unit", AdvertisementHint.SHORT, 0, now))
        assertFalse(book.update(id, "Unit", AdvertisementHint.SHORT, now+1, now))
        assertTrue(book.update(id, "Unit", AdvertisementHint.SHORT, now, now))
        assertNull(book.evidence(id, now+CANDIDATE_MAX_AGE_MS+1))
        assertTrue(book.update(id, "Unit", AdvertisementHint.NONE, now+CANDIDATE_MAX_AGE_MS+1, now+CANDIDATE_MAX_AGE_MS+1))
        assertEquals(AdvertisementHint.NONE, book.evidence(id, now+CANDIDATE_MAX_AGE_MS+1))
        assertFalse(book.update(id, "Unit", AdvertisementHint.LONG, now, now+CANDIDATE_MAX_AGE_MS+1))
    }
}
