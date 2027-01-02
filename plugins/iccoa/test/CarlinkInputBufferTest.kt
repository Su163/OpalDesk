package io.github.lengsukq.opaldesk.extensions.iccoa

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class CarlinkInputBufferTest {
    private fun touch(action: Int, i: Int = 5, second: Int = -1, index: Int = 0) =
        CarlinkInput.Touch(CarlinkWireTouch(CarTouch(action,i,8,second,if(second < 0) -1 else 88,index),0,0))

    private fun read(buffer: CarlinkInputBuffer) = generateSequence { buffer.poll()?.command }.toList()

    @Test fun adjacentMovesCoalesceButDownUpAndPointerEdgesStayOrdered() {
        val buffer = CarlinkInputBuffer()
        val events = listOf(touch(0),touch(2,6),touch(2,7),touch(5,9,80,1),touch(2,10,81),touch(6,11,82,1),touch(2,12),touch(1,13))
        val results = events.mapIndexed { i,e -> buffer.push(e,i.toLong()) }
        assertEquals(InputEnqueue.COALESCED,results[2])
        assertEquals(events.filterIndexed { i,_ -> i != 1 },read(buffer))
    }

    @Test fun pressureCannotTurnLostUpIntoSyntheticTap() {
        val buffer = CarlinkInputBuffer(2)
        val down = touch(0)
        assertEquals(InputEnqueue.ACCEPTED,buffer.push(down,0))
        assertEquals(InputEnqueue.ACCEPTED,buffer.push(touch(2),1))
        assertEquals(InputEnqueue.OVERFLOW,buffer.push(touch(1),2))
        assertEquals(InputEnqueue.DROPPED,buffer.push(touch(1),3))
        assertEquals(listOf(CarlinkInput.Cancel),read(buffer))
        buffer.push(down,4); buffer.push(touch(1),5)
        assertEquals(listOf(down,touch(1)),read(buffer))
    }

    @Test fun fullQueueDropsKeysRatherThanEvictingTouchEdges() {
        val buffer = CarlinkInputBuffer(2)
        buffer.push(touch(0),0); buffer.push(touch(1),1)
        assertEquals(InputEnqueue.DROPPED,buffer.push(CarlinkInput.Key(4),2))
        assertEquals(listOf(touch(0),touch(1)),read(buffer))
    }

    @Test fun resetAndCancelRequireNewDown() {
        val buffer = CarlinkInputBuffer()
        buffer.push(touch(0),0); buffer.reset()
        assertEquals(InputEnqueue.DROPPED,buffer.push(touch(1),1))
        buffer.push(touch(0),2); buffer.push(CarlinkInput.Cancel,3)
        assertEquals(InputEnqueue.DROPPED,buffer.push(touch(2),4))
        assertEquals(listOf(touch(0),CarlinkInput.Cancel),read(buffer))
    }

    @Test fun diagnosticsAreBoundedAndNeverExposeContacts() {
        val done = CountDownLatch(2)
        val reports = mutableListOf<String>()
        CarlinkInputDelivery({done.countDown()}, {fail("delivery failed")}, {reports.add(it)}).use { delivery ->
            val video = IccoaVideoConfig("127.0.0.1",2560,1184)
            repeat(10) { delivery.observeBasis(it,1184,video) }
            delivery.observeBasis(99999,0,video)
            delivery.enqueue(touch(0,997)); delivery.enqueue(touch(1,997))
            assertTrue(done.await(2,TimeUnit.SECONDS))
            delivery.report()
            assertEquals(4,reports.count { it.startsWith("iccoa_basis") })
            val summary = reports.single { it.startsWith("iccoa_input") }
            assertTrue(summary.matches(Regex("iccoa_input d1 u1 m0 c0 bad0 coal0 drop0 wait[0-9]+ ms[0-9]+")))
            assertFalse(reports.any { it.contains("997") })
        }
    }
}
