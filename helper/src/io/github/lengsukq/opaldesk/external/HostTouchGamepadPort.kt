package io.github.lengsukq.opaldesk.external

import android.content.Context
import android.os.Parcel
import android.os.SystemClock
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.gamepadpanel.*
import io.github.lengsukq.opaldesk.input.InputLabPrefs
import io.github.lengsukq.opaldesk.input.InputLabFeature
import io.github.lengsukq.opaldesk.writeDesktopGrant
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import org.json.JSONArray
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.RejectedExecutionException

/** Pins the panel to its starting grant and focused live game window. */
internal class HostTouchGamepadPort private constructor(
    private val context: Context,
    private val grant: DesktopRenderGrant,
    private val windowId: Int,
) : TouchGamepadPort, TouchGamepadAdmin {
    companion object {
        private const val STATUS = 0
        private const val BEGIN = 1
        private const val JOIN = 2
        private const val PENDING = 3
        private const val APPROVE = 4
        private const val STATE = 5
        private const val RELEASE = 6
        private const val END = 7
        private val entropy = java.security.SecureRandom()

        fun forFocusedWindow(context: Context): HostTouchGamepadPort? {
            if (!InputLabPrefs.active(context, InputLabFeature.VIRTUAL_GAMEPAD)) return null
            val grant = DesktopSessionCoordinator.commandGrant() ?: return null
            val window = BridgeClient.sceneFlow.value.focusedWindow
                ?.takeIf { it.isLive && !it.isMinimized && it.taskVerified } ?: return null
            return HostTouchGamepadPort(context.applicationContext, grant, window.windowId)
        }
    }

    private val worker = ThreadPoolExecutor(1, 1, 1L, TimeUnit.SECONDS, ArrayBlockingQueue(64)) {
        Thread(it, "OpalTouchGamepad").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    @Volatile private var phase: TouchGamepadStatus = TouchGamepadStatus.Ready
    @Volatile private var stopped = false
    @Volatile private var invites = emptyList<TouchGamepadInvite>()
    private var nextRefresh = 0L
    private var sequence = 0
    private var roundNonce = 0L

    private fun permitted() = InputLabPrefs.active(context, InputLabFeature.VIRTUAL_GAMEPAD)
    private val onPolicyChanged = { if (!permitted()) leave() }
    init { InputLabPrefs.watch(context, onPolicyChanged) }

    override fun status(): TouchGamepadStatus {
        if (stopped || !permitted() || !DesktopSessionCoordinator.isCurrent(grant)) return TouchGamepadStatus.Unavailable
        val now = SystemClock.uptimeMillis()
        if (phase is TouchGamepadStatus.Active && now >= nextRefresh) {
            nextRefresh = now + 700
            execute { refreshInvites() }
        }
        return phase
    }

    override fun request() {
        if (stopped || phase !in setOf(TouchGamepadStatus.Ready, TouchGamepadStatus.Denied)) return
        phase = TouchGamepadStatus.Waiting
        if (!execute {
            val pack = InputLabPrefs.activePolicy(context, InputLabFeature.VIRTUAL_GAMEPAD) ?: return@execute
            if (stopped) return@execute
            roundNonce = (entropy.nextLong() and Long.MAX_VALUE).coerceAtLeast(1)
            sequence = 0
            val begun = number(BEGIN) { writeInt(windowId); writeByteArray(pack) } == 1
            val slot = if (begun) number(JOIN) else 0
            if (slot !in 1..4 && begun) number(END)
            if (!stopped) phase = if (slot in 1..4) TouchGamepadStatus.Active(slot) else TouchGamepadStatus.Denied
        }) phase = TouchGamepadStatus.Denied
    }

    override fun sendState(state: TouchGamepadState): Boolean =
        !stopped && permitted() && phase is TouchGamepadStatus.Active && execute {
            if (stopped || !permitted() || phase !is TouchGamepadStatus.Active) return@execute
            if (number(STATE) { writeByteArray(state.encoded(++sequence)) } != 1) {
                number(RELEASE)
                number(END)
                phase = TouchGamepadStatus.Denied
            }
        }

    override fun pending(): List<TouchGamepadInvite> = if (phase is TouchGamepadStatus.Active) invites else emptyList()

    override fun approve(invite: TouchGamepadInvite) {
        if (stopped || phase !is TouchGamepadStatus.Active || invite !in invites) return
        execute {
            if (!stopped && permitted() && phase is TouchGamepadStatus.Active) {
                number(APPROVE) { writeInt(invite.sessionId) }
                refreshInvites()
            }
        }
    }

    override fun leave() {
        if (stopped) return
        stopped = true
        InputLabPrefs.unwatch(onPolicyChanged)
        invites = emptyList()
        worker.queue.clear()
        worker.execute {
            number(RELEASE)
            number(END)
        }
        worker.shutdown()
    }

    private fun execute(action: () -> Unit): Boolean = try {
        worker.execute(action)
        true
    } catch (_: RejectedExecutionException) { false }

    private fun refreshInvites() {
        if (stopped) return
        if (number(STATUS) != 1) {
            phase = TouchGamepadStatus.Denied
            invites = emptyList()
            return
        }
        val json = call(PENDING, {}) { if (it.readInt() == 1) it.readString() else null }
        invites = runCatching {
            val list = JSONArray(json ?: "[]")
            (0 until minOf(list.length(), 8)).mapNotNull { index ->
                val item = list.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optInt("sessionId", -1)
                val name = item.optString("name").take(160)
                if (id > 0 && name.isNotBlank()) TouchGamepadInvite(id, name) else null
            }
        }.getOrDefault(emptyList())
    }

    private fun number(op: Int, write: Parcel.() -> Unit = {}): Int = call(op, write) { it.readInt() } ?: 0

    private fun <T> call(op: Int, write: Parcel.() -> Unit, read: (Parcel) -> T): T? {
        if (!DesktopSessionCoordinator.isCurrent(grant)) return null
        return BridgeClient.transact(grant.daemon, BridgeProtocol.Tx.VIRTUAL_GAMEPAD, false, {
            it.writeDesktopGrant(grant)
            it.writeInt(op)
            it.writeLong(roundNonce)
            write(it)
        }, read)
    }
}
