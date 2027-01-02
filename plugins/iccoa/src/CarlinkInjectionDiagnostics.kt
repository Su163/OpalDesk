package io.github.lengsukq.opaldesk.extensions.iccoa

/** Records SDK input-route acceptance, not proof the target application processed the event. */
internal class CarlinkInjectionDiagnostics {
    private class Counts { var accepted = 0; var rejected = 0 }
    private val down = Counts()
    private val up = Counts()
    private val cancel = Counts()
    private val move = Counts()
    private var skipped = 0
    private var invalid = 0
    private var changed = false

    private fun bump(value: Int) = (value+1).coerceAtMost(999999)

    @Synchronized fun record(action: Int, accepted: Boolean) {
        val bucket = when(action) {
            0 -> down
            1 -> up
            3 -> cancel
            2,5,6 -> move
            else -> return
        }
        if (accepted) bucket.accepted = bump(bucket.accepted)
        else bucket.rejected = bump(bucket.rejected)
        changed = true
    }

    @Synchronized fun skipped() { skipped=bump(skipped); changed=true }
    @Synchronized fun invalid() { invalid=bump(invalid); changed=true }

    @Synchronized fun summary(): String? {
        if (!changed) return null
        changed=false
        return "OPALDESK_ICCOA_INPUT_RESULT d${down.accepted} dr${down.rejected} u${up.accepted} ur${up.rejected} " +
            "c${cancel.accepted} cr${cancel.rejected} m${move.accepted} mr${move.rejected} skip$skipped invalid$invalid"
    }
}
