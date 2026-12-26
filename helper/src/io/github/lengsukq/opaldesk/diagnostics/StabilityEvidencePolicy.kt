package io.github.lengsukq.opaldesk.diagnostics

/** Two independent budgets: texture churn cannot silence host focus/lifecycle evidence. */
internal enum class StabilityChannel(val burst: Int) {
    HOST(8), SURFACE(12),
}

internal class StabilityRateGate {
    private data class Bucket(var interval: Long = -1, var used: Int = 0, var dropped: Int = 0)
    private val buckets = StabilityChannel.entries.associateWith { Bucket() }

    /** Returns the number of suppressed records since the last allowed event, or null. */
    @Synchronized fun take(channel: StabilityChannel, uptimeMs: Long): Int? {
        val bucket = buckets.getValue(channel)
        val interval = uptimeMs.coerceAtLeast(0L) / 1_000L
        if (interval > bucket.interval) {
            bucket.interval = interval
            bucket.used = 0
        }
        if (bucket.used >= channel.burst) {
            bucket.dropped = (bucket.dropped + 1).coerceAtMost(1_000_000)
            return null
        }
        bucket.used++
        return bucket.dropped.also { bucket.dropped = 0 }
    }
}
