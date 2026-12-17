package io.github.lengsukq.opalcast.net

import android.os.SystemClock
import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadPort
import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadState
import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadStatus
import java.nio.ByteBuffer
import java.security.SecureRandom

/** Uses one established permanently trusted session; it never reconnects on behalf of a panel. */
internal class CastTouchGamepadPort(
    private val clock: () -> Long = SystemClock::uptimeMillis,
    private val send: (Int, Int, ByteArray) -> Boolean,
) : TouchGamepadPort {
    private companion object {
        const val CONTROL = 0x36
        const val REPORT = 0x37
        const val CAPABILITY = 0x10
        const val VERSION: Byte = 1
    }
    private val random by lazy { SecureRandom() }
    private var trusted = false
    private var probe = byteArrayOf()
    private var probeAt = 0L
    private var seenAt = 0L
    private var phase: TouchGamepadStatus = TouchGamepadStatus.Unavailable
    private var sequence = 0
    private var releasePending = false

    @Synchronized fun setTrusted(value: Boolean) {
        trusted = value
        if (!value) {
            phase = TouchGamepadStatus.Unavailable
            probe = byteArrayOf()
            seenAt = 0
            releasePending = false
        }
    }

    @Synchronized override fun status(): TouchGamepadStatus {
        if (!trusted) return TouchGamepadStatus.Unavailable
        val now = clock()
        if (phase is TouchGamepadStatus.Active || phase == TouchGamepadStatus.Waiting) return phase
        if (now - probeAt >= 1_000L || probe.isEmpty()) {
            probe = ByteBuffer.allocate(8).putLong(random.nextLong() and Long.MAX_VALUE).array()
            probeAt = now
            send(OpalCastWireCodec.TYPE_PING, CAPABILITY, probe)
        }
        if (releasePending || seenAt == 0L || now - seenAt > 3_500L) return TouchGamepadStatus.Unavailable
        return if (phase == TouchGamepadStatus.Denied) phase else TouchGamepadStatus.Ready
    }

    @Synchronized fun onPong(flags: Int, payload: ByteArray) {
        if (trusted && flags == CAPABILITY && probe.size == 8 && payload.contentEquals(probe)) {
            seenAt = clock()
        }
    }

    @Synchronized override fun request() {
        if (status() !in setOf(TouchGamepadStatus.Ready, TouchGamepadStatus.Denied)) return
        if (send(CONTROL, 0, byteArrayOf(VERSION, 1))) {
            sequence = 0
            phase = TouchGamepadStatus.Waiting
        }
    }

    @Synchronized fun onControl(payload: ByteArray) {
        if (!trusted || payload.size != 3 || payload[0] != VERSION) return
        val slot = payload[2].toInt()
        when (payload[1].toInt()) {
            0 -> {
                phase = TouchGamepadStatus.Unavailable
                seenAt = 0
                releasePending = false
            }
            1 -> Unit // Must already be locally requested.
            2 -> if (phase == TouchGamepadStatus.Waiting && !releasePending && slot in 1..4) {
                phase = TouchGamepadStatus.Active(slot)
            }
            3 -> {
                releasePending = false
                if (phase == TouchGamepadStatus.Waiting) phase = TouchGamepadStatus.Denied
            }
        }
    }

    @Synchronized override fun sendState(state: TouchGamepadState): Boolean =
        trusted && phase is TouchGamepadStatus.Active && !releasePending &&
            sequence < Int.MAX_VALUE && send(REPORT, 0, state.encoded(++sequence))

    @Synchronized override fun leave() {
        if (!trusted) return
        if (phase is TouchGamepadStatus.Active || phase == TouchGamepadStatus.Waiting) {
            releasePending = true
            send(CONTROL, 0, byteArrayOf(VERSION, 2))
        }
        phase = TouchGamepadStatus.Unavailable
        seenAt = 0
    }
}
