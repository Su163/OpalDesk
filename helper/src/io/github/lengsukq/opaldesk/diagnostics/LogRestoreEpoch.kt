package io.github.lengsukq.opaldesk.diagnostics

/** Invalidates outstanding asynchronous disk restoration without holding a lock across I/O. */
internal class LogRestoreEpoch {
    private var generation = 0L

    @Synchronized fun capture(): Long = generation

    @Synchronized fun invalidate() { generation++ }

    @Synchronized fun commit(expected: Long, restore: () -> Unit): Boolean {
        if (generation != expected) return false
        restore()
        return true
    }
}
