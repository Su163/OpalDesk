package io.github.lengsukq.opaldesk.cast

import java.util.concurrent.Executor

/** Owned by the main thread. Slow platform USB IPC gets one worker slot, never a queue of ticks. */
internal class UsbDeviceScanScheduler(private val worker: Executor, private val main: Executor) {
    private var inFlight = false
    private var generation = 0L

    fun invalidate() { generation++ }

    fun <T> poll(read: () -> T, deliver: (Result<T>) -> Unit) {
        if (inFlight) return
        inFlight = true
        val scheduledGeneration = generation
        worker.execute {
            val snapshot = try {
                Result.success(read())
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            main.execute {
                inFlight = false
                if (scheduledGeneration == generation) deliver(snapshot)
            }
        }
    }
}
