package io.github.lengsukq.opaldesk.cast

import org.junit.Assert.*
import org.junit.Test

class CastPeerAddressBookTest {
    private fun store(data: MutableMap<String, String>) = CastPeerAddressBook(data::get) { key, value ->
        if (value == null) data.remove(key) else data[key] = value
    }

    @Test fun confirmedHistorySurvivesReopenAndKeepsFiveDistinctDestinations() {
        val data = mutableMapOf<String, String>()
        val book = store(data)
        for (n in 1..6) book.record("192.168.1.$n")
        book.record("192.168.1.2:19878")
        assertEquals(listOf(2, 6, 5, 4, 3).map { "192.168.1.$it:19878" }, store(data).recent())
        book.record("192.168.1.2:4388")
        assertEquals("192.168.1.2:4388", store(data).recent().first())
    }

    @Test fun rejectsTokensMalformedIpsAndPairingLinksWithoutOverwritingExistingAddress() {
        val data = mutableMapOf<String, String>()
        val book = store(data)
        book.record("192.168.4.2:4141")
        val before = data.toMap()
        for (invalid in listOf("my-password", "https://user:password@host/path", "10.0.0.1?auth=x",
            "opalcast://[fd00::1]:19878/pair?invite=token", "010.4.3.2", "255.1.1.1", "300.0.0.1", "[fd00:::1]", "fd00::1%wrong%scope")) {
            book.record(invalid)
        }
        assertEquals(before, data)
        assertEquals("[fe80:0:0:0:0:0:0:1%wlan0]:1234", book.record("[fe80::1%wlan0]:1234").first())
    }

    @Test fun remembersOnlyValidatedSubmittedRangeAndCanForgetEachPreferenceSeparately() {
        val data = mutableMapOf<String, String>()
        val b = store(data)
        b.record("10.1.3.1")
        b.setRange(" 10.1.2.16/28 ")
        b.setRange("0.0.0.0/0")
        assertEquals("10.1.2.16/28", store(data).range())
        b.clear()
        assertTrue(store(data).recent().isEmpty())
        assertEquals("10.1.2.16/28", store(data).range())
        b.setRange("")
        assertTrue(store(data).range().isEmpty())
    }
}
