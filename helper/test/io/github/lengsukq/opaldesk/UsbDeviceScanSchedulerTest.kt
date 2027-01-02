package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.cast.UsbDeviceScanScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class UsbDeviceScanSchedulerTest {
    private class Queue : Executor {
        val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { tasks.addLast(command) }
        fun runNext() = tasks.removeFirst().run()
    }

    @Test fun slowSystemUsbReadDoesNotBlockCallerOrEnqueueAnotherPoll() {
        val worker = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val posted = CountDownLatch(1)
        val callbacks = Queue()
        val outputs = mutableListOf<Int>()
        try {
            val scheduler = UsbDeviceScanScheduler(worker) { task -> callbacks.execute(task); posted.countDown() }
            scheduler.poll({
                started.countDown()
                check(unblock.await(3, TimeUnit.SECONDS))
                42
            }) { outputs += it.getOrThrow() }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            repeat(10) { scheduler.poll({ error("duplicate poll") }) { error("duplicate result") } }
            assertTrue(outputs.isEmpty())
            unblock.countDown()
            assertTrue(posted.await(2, TimeUnit.SECONDS))
            assertEquals(1, callbacks.tasks.size)
            callbacks.runNext()
            assertEquals(listOf(42), outputs)
        } finally {
            unblock.countDown()
            worker.shutdownNow()
        }
    }

    @Test fun disabledOrPermissionChangedGenerationCannotLaunchFromStaleSnapshot() {
        val worker = Queue()
        val main = Queue()
        val scheduler = UsbDeviceScanScheduler(worker, main)
        var delivered = false
        scheduler.poll({ true }) { delivered = true }
        worker.runNext()
        scheduler.invalidate()
        main.runNext()
        assertFalse(delivered)
        scheduler.poll({ throw IOException("test probe failure") }) { delivered = it.isFailure }
        worker.runNext()
        main.runNext()
        assertTrue(delivered)
    }
}
