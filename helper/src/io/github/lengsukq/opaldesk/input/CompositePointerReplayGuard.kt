package io.github.lengsukq.opaldesk.input

internal data class CompositePointerReplayKey(
    val kind: Int,
    val action: Int,
    val source: Int,
    val deviceId: Int,
    val eventTime: Long,
    val downTime: Long,
    val metaState: Int,
    val keyCode: Int,
    val repeatCount: Int,
    val scanCode: Int,
    val x: Float,
    val y: Float,
    val buttonState: Int,
    val actionButton: Int,
    val pointerCount: Int,
    val toolType: Int,
    val axisHash: Long,
)

/** Bounded matching of daemon-reinjected copies; never fingerprints coordinates into diagnostics. */
internal class CompositePointerReplayGuard(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val ttlNanos: Long = DEFAULT_TTL_NANOS,
) {
    private val entries = LinkedHashMap<CompositePointerReplayKey, Long>()

    fun record(key: CompositePointerReplayKey, nowNanos: Long) {
        prune(nowNanos)
        entries.remove(key)
        entries[key] = nowNanos
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }

    fun consumeIfReplay(key: CompositePointerReplayKey, nowNanos: Long): Boolean {
        prune(nowNanos)
        val recordedAt = entries.remove(key) ?: return false
        return nowNanos - recordedAt <= ttlNanos
    }

    private fun prune(nowNanos: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) if (nowNanos - it.next().value > ttlNanos) it.remove()
    }

    companion object {
        const val DEFAULT_CAPACITY = 64
        const val DEFAULT_TTL_NANOS = 4_000_000_000L
    }
}
