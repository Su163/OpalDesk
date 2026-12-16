package io.github.lengsukq.opaldesk

import android.os.SystemClock
import io.github.lengsukq.opaldesk.prefs.HomeWorkspaceChoice
import java.util.UUID

/** Exported Activity intents carry no workspace data. Only a confirmed, process-local choice can replay. */
internal object HomeWorkspaceLaunch {
    const val EXTRA = "explicit_workspace_launch"
    private const val VALID_MS = 15_000L
    private data class Pending(val nonce: String, val choice: HomeWorkspaceChoice, val deadline: Long)
    private var pending: Pending? = null

    @Synchronized fun issue(choice: HomeWorkspaceChoice): String =
        UUID.randomUUID().toString().also { pending = Pending(it, choice, SystemClock.elapsedRealtime() + VALID_MS) }

    @Synchronized fun consume(nonce: String?): HomeWorkspaceChoice? {
        val request = pending ?: return null
        if (nonce == null || nonce != request.nonce) return null
        pending = null
        return request.choice.takeIf { SystemClock.elapsedRealtime() <= request.deadline }
    }
}
