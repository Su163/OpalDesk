package io.github.lengsukq.opaldesk.extensions.carplay

import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import org.junit.Assert.*
import org.junit.Test

class RfcommRaceTest {
    private class Socket : AutoCloseable {
        var closed = false
        override fun close() { closed = true }
    }

    @Test fun oneFailedRouteDoesNotAbortTheOther() {
        val race = RfcommRace<Socket>()
        race.outgoingFailed(IOException())
        assertFalse(race.finished)
        val incoming = Socket()
        race.connected(incoming)
        assertSame(incoming, race.await(0, MILLISECONDS))
        assertFalse(incoming.closed)
    }

    @Test fun twoExplicitFailuresCompleteWithoutWaitingForTimeout() {
        val race = RfcommRace<Socket>()
        race.outgoingFailed(IOException())
        race.incomingFailed(IOException())
        assertTrue(race.finished)
        assertThrows(ExecutionException::class.java) { race.await(0, MILLISECONDS) }
    }

    @Test fun timeoutClosesLateSocket() {
        val race = RfcommRace<Socket>()
        assertThrows(TimeoutException::class.java) { race.await(0, MILLISECONDS) }
        val late = Socket()
        race.connected(late)
        assertTrue(late.closed)
    }

    @Test fun simultaneousConnectionsKeepOnlyFirst() {
        val race = RfcommRace<Socket>()
        val first = Socket()
        val other = Socket()
        race.connected(first)
        race.connected(other)
        assertSame(first, race.await(0, MILLISECONDS))
        assertFalse(first.closed)
        assertTrue(other.closed)
    }

    @Test fun aBorrowedDiscoveryIsCancelledBeforeDialling() {
        val race = RfcommRace<Socket>()
        val socket = Socket()
        val events = mutableListOf<String>()
        race.dial(socket, { events.add("cancel") }, { events.add("connect") })
        assertEquals(listOf("cancel", "connect"), events)
        assertSame(socket, race.await(0, MILLISECONDS))
    }

    @Test fun optionalScanPermissionDoesNotReplaceTheSecureSocketCheck() {
        val race = RfcommRace<Socket>()
        val socket = Socket()
        var attempts = 0
        race.dial(socket, { throw SecurityException() }, { attempts++ })
        assertEquals(1, attempts)
        assertSame(socket, race.await(0, MILLISECONDS))
    }

    @Test fun incomingWhileCancellingInquiryPreventsCompetingDial() {
        val race = RfcommRace<Socket>()
        val incoming = Socket()
        race.dial(Socket(), { race.connected(incoming) }, { fail("inbound won") })
        assertSame(incoming, race.await(0, MILLISECONDS))
    }

    @Test fun failedDialClosesSocketWhileKeepingTheListener() {
        val race = RfcommRace<Socket>()
        val socket = Socket()
        race.dial(socket, {}, { throw IOException("private") })
        assertTrue(socket.closed)
        assertFalse(race.finished)
        val incoming = Socket()
        race.connected(incoming)
        assertSame(incoming, race.await(0, MILLISECONDS))
    }

    @Test fun timeoutReportsOnlyTheUnfinishedRouteAndDoesNotLeakErrors() {
        fun timeout(race: RfcommRace<Socket>) =
            assertThrows(RfcommTimeout::class.java) { race.await(0, MILLISECONDS) }.code
        assertEquals("rfcomm_timeout", timeout(RfcommRace()))
        assertEquals("rfcomm_inbound_timeout", timeout(RfcommRace<Socket>().apply {
            repeat(2) { outgoingFailed(IOException("private")) }
        }))
        assertEquals("rfcomm_dial_timeout", timeout(RfcommRace<Socket>().apply {
            incomingFailed(IOException("private"))
        }))
    }
}
