package io.github.lengsukq.opaldesk.compositor

/** A contact must start and finish on the same live display, never on a restored replacement. */
internal class WindowContactSequence {
    data class Target(val displayId: Int, val uniqueId: String, val taskId: Int)
    data class Contact(val downTime: Long, val deviceId: Int, val source: Int)

    private var target: Target? = null
    private var contact: Contact? = null

    fun begin(origin: Contact, liveTarget: Target?) {
        contact = origin
        target = liveTarget
    }

    fun accepts(origin: Contact, liveTarget: Target?): Boolean {
        // A delayed terminal from another contact must not discard the current
        // sequence; it still needs to reach the same app as its accepted DOWN.
        if (origin != contact) return false
        if (target == null || target != liveTarget) {
            finish()
            return false
        }
        return true
    }

    fun finish() {
        target = null
        contact = null
    }
}
