package io.github.lengsukq.opaldesk.gamepadpanel

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Full controller state. Axes are positive right/down; triggers use 0..255. */
data class TouchGamepadState(
    val buttons: Int = 0,
    val lx: Int = 0, val ly: Int = 0, val rx: Int = 0, val ry: Int = 0,
    val lt: Int = 0, val rt: Int = 0,
) {
    fun encoded(sequence: Int): ByteArray {
        require(sequence > 0)
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(sequence)
            putShort((buttons and 0x3fff).toShort())
            listOf(lx, ly, rx, ry).forEach { putShort(it.coerceIn(-32767, 32767).toShort()) }
            put(lt.coerceIn(0, 255).toByte())
            put(rt.coerceIn(0, 255).toByte())
        }.array()
    }
}

internal fun touchGamepadAxis(x: Float, y: Float): Pair<Int, Int> {
    if (!x.isFinite() || !y.isFinite()) return 0 to 0
    val magnitude = hypot(x, y)
    if (magnitude <= 0.10f) return 0 to 0
    val scale = ((magnitude.coerceAtMost(1f) - .10f) / .90f * 32767f) / magnitude
    return (x * scale).roundToInt().coerceIn(-32767, 32767) to
        (y * scale).roundToInt().coerceIn(-32767, 32767)
}

sealed interface TouchGamepadStatus {
    data object Unavailable : TouchGamepadStatus
    data object Ready : TouchGamepadStatus
    data object Waiting : TouchGamepadStatus
    data object Denied : TouchGamepadStatus
    data class Active(val slot: Int) : TouchGamepadStatus { init { require(slot in 1..4) } }
}

/** Each instance belongs to an exact live authenticated or local desktop session. */
interface TouchGamepadPort {
    fun status(): TouchGamepadStatus
    fun request()
    fun sendState(state: TouchGamepadState): Boolean
    fun leave()
}

internal class TouchGamepadUiSession(private val port: TouchGamepadPort?) {
    private var granted: TouchGamepadStatus.Active? = null
    private var requestedHere = false

    fun request() {
        if (port?.status() !in setOf(TouchGamepadStatus.Ready, TouchGamepadStatus.Denied)) return
        requestedHere = true
        port?.request()
    }

    /** First report always neutral. Closing or rejection invalidates permission locally. */
    fun update(): TouchGamepadStatus {
        val current = port?.status() ?: TouchGamepadStatus.Unavailable
        if (current is TouchGamepadStatus.Active) {
            if (!requestedHere) return TouchGamepadStatus.Unavailable
            if (current != granted) {
                if (port?.sendState(TouchGamepadState()) != true) {
                    close()
                    return TouchGamepadStatus.Denied
                }
                granted = current
            }
        } else {
            if (granted != null) close()
            if (current == TouchGamepadStatus.Denied) requestedHere = false
        }
        return current
    }

    fun send(state: TouchGamepadState) {
        if (granted != null && port?.status() == granted && port?.sendState(state) != true) close()
    }

    fun close() {
        if (granted != null && port?.status() == granted) port?.sendState(TouchGamepadState())
        if (requestedHere) port?.leave()
        granted = null
        requestedHere = false
    }
}

data class TouchGamepadInvite(val sessionId: Int, val displayName: String)

interface TouchGamepadAdmin {
    fun pending(): List<TouchGamepadInvite>
    fun approve(invite: TouchGamepadInvite)
}
