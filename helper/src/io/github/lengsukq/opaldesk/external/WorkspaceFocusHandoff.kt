package io.github.lengsukq.opaldesk.external

import android.os.SystemClock
import android.view.MotionEvent
import io.github.lengsukq.opaldesk.BridgeClient

/** A platform focus transfer is not equivalent to leaving the phone control surface. */
internal class WorkspaceFocusHandoff {
    private enum class Phase { BLOCKED, PHONE, VERIFYING, OUTPUT }
    private data class Snapshot(val phase: Phase, val version: Long, val proofAt: Long)
    @Volatile private var state = Snapshot(Phase.BLOCKED, 0L, 0L)

    val phoneFocused: Boolean get() = state.phase == Phase.PHONE
    val version: Long get() = state.version

    /** Return true only when transitioning from the actual phone focus to a possible output focus. */
    fun windowFocusChanged(focused: Boolean, now: Long): Boolean {
        val previous = state
        if (focused) {
            if (previous.phase != Phase.PHONE) state = Snapshot(Phase.PHONE, previous.version + 1, now)
            return false
        }
        if (previous.phase != Phase.PHONE) return false
        state = Snapshot(Phase.VERIFYING, previous.version + 1, now)
        return true
    }

    fun canContinue(now: Long): Boolean {
        val current = state
        return current.phase == Phase.PHONE ||
            ((current.phase == Phase.VERIFYING || current.phase == Phase.OUTPUT) &&
                now - current.proofAt <= PROOF_TIMEOUT_MS)
    }

    fun awaitingProof(now: Long): Boolean = !phoneFocused && canContinue(now)

    fun acceptProof(version: Long, valid: Boolean, now: Long): Boolean {
        if (state.version != version || !awaitingProof(now)) return false
        if (!valid) { revoke(); return false }
        state = Snapshot(Phase.OUTPUT, version, now)
        return true
    }

    fun revoke() {
        val previous = state
        state = Snapshot(Phase.BLOCKED, previous.version + 1, 0L)
    }

    companion object {
        const val PROOF_TIMEOUT_MS = 1500L

        /** Only original admitted contact tails are allowed while WMS focuses the output. */
        fun packetAllowed(sourceFocusLost: Boolean, action: Int): Boolean =
            !sourceFocusLost || action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP ||
                action == MotionEvent.ACTION_CANCEL

        fun eventAllowed(sourceFocusLost: Boolean, action: Int, matchesContact: Boolean): Boolean =
            !sourceFocusLost || (matchesContact && packetAllowed(true, action))
    }
}

/** Main-thread proof heartbeat, bounded even if a Binder read stalls. */
internal class WorkspaceFocusProof(
    private val query: () -> Boolean,
    private val stillVisible: () -> Boolean,
    private val needsProof: () -> Boolean,
    private val cancelInput: () -> Unit,
) {
    val handoff = WorkspaceFocusHandoff()
    private val main = BridgeClient.mainHandler
    private val queryTask = Runnable { verify() }
    private val watchdog = Runnable {
        if (!handoff.phoneFocused && !handoff.canContinue(SystemClock.elapsedRealtime())) {
            if (stillVisible() && !needsProof()) retireAfterContact() else invalidate()
        }
    }

    fun update(focused: Boolean) {
        if (handoff.windowFocusChanged(focused, SystemClock.elapsedRealtime())) {
            scheduleQuery(INITIAL_QUERY_DELAY_MS)
            scheduleWatchdog()
        } else if (focused) stopChecks()
    }

    fun invalidate() {
        handoff.revoke()
        stopChecks()
        cancelInput()
    }

    private fun retireAfterContact() {
        // A completed transport no longer needs focus proof. Do not erase a subsequent
        // real, still-local DOWN waiting for Android to return the phone's focus.
        handoff.revoke()
        stopChecks()
    }

    private fun scheduleQuery(delayMs: Long) {
        main.removeCallbacks(queryTask)
        main.postDelayed(queryTask, delayMs)
    }

    private fun scheduleWatchdog() {
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WorkspaceFocusHandoff.PROOF_TIMEOUT_MS + 1)
    }

    private fun stopChecks() {
        main.removeCallbacks(queryTask)
        main.removeCallbacks(watchdog)
    }

    private fun verify() {
        if (!stillVisible()) { invalidate(); return }
        if (!needsProof()) { retireAfterContact(); return }
        if (!handoff.awaitingProof(SystemClock.elapsedRealtime())) { invalidate(); return }
        val version = handoff.version
        BridgeClient.ioExec.execute {
            val valid = runCatching { query() }.getOrDefault(false)
            main.post {
                if (handoff.version != version) return@post
                if (stillVisible() && !needsProof()) { retireAfterContact(); return@post }
                if (stillVisible() && handoff.acceptProof(version, valid, SystemClock.elapsedRealtime())) {
                    scheduleQuery(HEARTBEAT_MS)
                    scheduleWatchdog()
                } else invalidate()
            }
        }
    }

    private companion object {
        // The Activity's Window focus callback can arrive before the ActivityTaskManager update.
        const val INITIAL_QUERY_DELAY_MS = 120L
        const val HEARTBEAT_MS = 250L
    }
}
