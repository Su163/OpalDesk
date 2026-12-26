package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import android.os.Parcel

internal data class InputConfigAck(val backendStatus: Int, val configured: Int?)
internal fun Parcel.readInputConfigAck(): InputConfigAck =
    InputConfigAck(readInt(), if (dataAvail() >= Int.SIZE_BYTES) readInt() else null)

private val recentInputConfig = mutableMapOf<String, Pair<String, Long>>()
private const val REPEATED_CONFIG_INTERVAL_MS = 5_000L

/** Slot numbers only: user-written slot names may contain sensitive data. */
internal fun logInputModeRequest(source: String, slot: Int, mode: Int, ack: InputConfigAck?, readback: Int? = null) {
    val line = "input_config source=$source slot=$slot request=$mode ack=${ack?.backendStatus ?: "unavailable"} readback=${ack?.configured ?: readback ?: "unknown"}"
    val now = System.nanoTime() / 1_000_000L
    synchronized(recentInputConfig) {
        val previous = recentInputConfig[source]
        if (previous?.first == line && now - previous.second < REPEATED_CONFIG_INTERVAL_MS) return
        recentInputConfig[source] = line to now
    }
    OpalLogStore.i("DisplayDiag", line)
}
