package io.github.lengsukq.opaldesk.external

import org.junit.Assert.*
import org.junit.Test

class PreviewInputQueueTest {
    private class Fixture(capacity: Int = 24, accepted: (String) -> Boolean = { true }) {
        val workers = mutableListOf<Runnable>()
        val sent = mutableListOf<String>()
        val released = mutableListOf<String>()
        var failed = 0
        val q = PreviewInputQueue<String>({ workers.add(it) }, { sent.add(it); accepted(it) },
            { released.add(it) },{ failed++ },capacity)
    }

    @Test fun secondFingerAndPointerUpStayInOrderAcrossMoves() {
        val f = Fixture()
        val events = listOf("dn","m1","m2","p2","m3","m4","pu","m5","up")
        events.forEach { f.q.offer(it,it.startsWith("m")) }
        assertEquals(1,f.workers.size)
        f.workers.single().run()
        assertEquals(listOf("dn","m2","p2","m4","pu","m5","up"),f.sent)
        assertEquals(events.sorted(),f.released.sorted())
    }

    @Test fun teardownDropsAllUnsentSamplesAndNeverReplaysToANewLease() {
        val f = Fixture()
        f.q.offer("down",false); f.q.offer("move",true); f.q.close(); f.q.offer("up",false)
        f.workers.single().run()
        assertTrue(f.sent.isEmpty()); assertEquals(3,f.released.size); assertEquals(0,f.failed)
    }

    @Test fun aDisconnectedInputWorkerReleasesPendingContacts() {
        val f = Fixture(accepted = { throw IllegalStateException("display removed") })
        f.q.offer("d",false); f.q.offer("up",false)
        f.workers.single().run()
        assertEquals(listOf("d"),f.sent); assertEquals(1,f.failed); assertEquals(2,f.released.size)
        val dropped = mutableListOf<String>()
        var stopped = 0
        val noWorker = PreviewInputQueue<String>(
            { throw java.util.concurrent.RejectedExecutionException() }, { true }, { dropped.add(it) }, { stopped++ })
        noWorker.offer("down",false)
        assertEquals(listOf("down"),dropped); assertEquals(1,stopped)
    }

    @Test fun overflowOrRejectedEdgesFailClosed() {
        val overflow = Fixture(2)
        listOf("d","pd","pu","u").forEach { overflow.q.offer(it,false) }
        overflow.workers.single().run()
        assertEquals(1,overflow.failed); assertTrue(overflow.sent.isEmpty()); assertEquals(4,overflow.released.size)
        val reject = Fixture(accepted = { it != "pd" })
        listOf("d","pd","pu","u").forEach { reject.q.offer(it,false) }
        reject.workers.single().run()
        assertEquals(listOf("d","pd"),reject.sent)
        assertEquals(1,reject.failed); assertEquals(4,reject.released.size)
    }
}
