package io.github.lengsukq.opaldesk.external

/** A queued pointer sample never gets permission retroactively after a focus transition. */
internal object PreviewFocusInputGate {
    enum class Decision { SEND, DROP_MOVE, REJECT }
    fun decide(enqueued: Long, current: Long, focused: Boolean, terminal: Boolean, move: Boolean): Decision {
        if (terminal || (enqueued == current && focused)) return Decision.SEND
        return if (move) Decision.DROP_MOVE else Decision.REJECT
    }
}
