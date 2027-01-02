package io.github.lengsukq.opaldesk.adb

/** Only takes a current, marked attempt's identity summary, never an unscoped log tail. */
internal fun rootIdentityEvidence(source: String, currentSummary: String): String {
    val row = currentSummary.lineSequence().lastOrNull { it.startsWith("OPALDESK_ROOT_IDENTITY_REJECT ") }.orEmpty()
    val phase = Regex("""\bphase=(pre-exec|re-exec)\b""").find(row)?.groupValues?.get(1) ?: "unknown"
    val fields = Regex("""\bfailures=\[([A-Z_]+(?:, [A-Z_]+){0,15})?\]""")
        .find(row)?.groupValues?.get(1)?.takeIf { it.length <= 140 }?.ifEmpty { "none" } ?: "unknown"
    val frameworkUid = Regex("""\bframeworkShellUid=(true|false)\b""").find(row)?.groupValues?.get(1) ?: "unknown"
    return "BOOTSTRAP_IDENTITY source=$source phase=$phase failedFields=$fields frameworkShellUid=$frameworkUid"
}

/** Per-attempt counters and states only: no host, nonce, Binder identity or device name is logged. */
internal class BootstrapBinderObservation {
    private var samples = 0
    private var sawPrevious = false
    private var sawFresh = false
    private var sawIncompatible = false
    private var sawVerified = false

    fun observe(present: Boolean, previous: Boolean, stillCurrent: Boolean, connected: Boolean, restart: Boolean): Boolean {
        samples++
        if (present && previous) sawPrevious = true
        val verified = present && !previous && stillCurrent && connected && !restart
        if (present && !previous && stillCurrent) {
            sawFresh = true
            if (restart) sawIncompatible = true
            if (verified) sawVerified = true
        }
        return verified
    }

    fun summary(source: String, launchMarked: Boolean, hasTail: Boolean, elapsedMs: Long): String {
        val stage = when {
            sawVerified -> "verified"
            sawIncompatible -> "fresh_restart_required"
            sawFresh -> "fresh_not_ready"
            sawPrevious -> "previous_only"
            else -> "no_current_binder"
        }
        return "BOOTSTRAP_WAIT source=$source launchMarker=$launchMarked stage=$stage " +
            "samples=$samples elapsedMs=${elapsedMs.coerceAtLeast(0)} logEvidence=$hasTail"
    }
}
