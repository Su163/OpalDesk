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
        race.failed(IOException())
        assertFalse(race.finished)
        val incoming = Socket()
        race.connected(incoming)
        assertSame(incoming, race.await(0, MILLISECONDS))
        assertFalse(incoming.closed)
    }

    @Test fun twoExplicitFailuresCompleteWithoutWaitingForTimeout() {
        val race = RfcommRace<Socket>()
        repeat(2) { race.failed(IOException()) }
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
}
