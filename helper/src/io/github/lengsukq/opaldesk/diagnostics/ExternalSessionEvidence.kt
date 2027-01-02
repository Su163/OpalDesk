package io.github.lengsukq.opaldesk.diagnostics

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import kotlin.math.roundToInt

/** Emitted from existing background tray refreshes; no new radio, display or network requests. */
internal class ExternalSessionEvidence {
    private val gate = EvidenceChangeBudget()

    fun observe(context: Context) {
        val ext = ExternalTrackpadBridge.sessionFlow.value
        if (!ext.isActive) return
        val sample = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm?.let { manager -> manager.activeNetwork?.let(manager::getNetworkCapabilities) }
            "display=${ext.displayId} scene=${ext.mode} systemWireless=${ext.isWirelessDisplay} " +
                "remoteDisplay=${ext.isRemoteCastDisplay} stream=${BridgeClient.remoteStatusFlow.value.connected} " +
                "hostOffReported=${BridgeClient.statusFlow.value.hostScreenOff} net=${networkKinds(caps)} " +
                "canvas=${ext.widthPx}x${ext.heightPx} ${androidOutput(context, ext.displayId)}"
        }.getOrNull() ?: return
        val now = SystemClock.uptimeMillis()
        val omitted = gate.record(sample, now) ?: return
        OpalLogStore.i("DisplayDiag", "external_session_sample uptimeMs=$now $sample suppressed=$omitted")
    }

    companion object {
        /** Android's view of timing is not a measurement of the HDMI signal at the TV. */
        @Suppress("DEPRECATION")
        fun androidOutput(context: Context, displayId: Int): String = runCatching {
            val d = context.getSystemService(DisplayManager::class.java)?.getDisplay(displayId)
            if (d == null || !d.isValid) return@runCatching "androidMode=unavailable"
            val mode = d.mode
            val logical = Point().also(d::getRealSize)
            "androidMode=${mode.physicalWidth}x${mode.physicalHeight}@${mode.refreshRate.roundToInt()} " +
                "logical=${logical.x}x${logical.y} state=${d.state}"
        }.getOrDefault("androidMode=unavailable")

        fun networkKinds(caps: NetworkCapabilities?): String {
            caps ?: return "none_or_unknown"
            return listOf(
                NetworkCapabilities.TRANSPORT_WIFI to "wifi",
                NetworkCapabilities.TRANSPORT_CELLULAR to "cell",
                NetworkCapabilities.TRANSPORT_ETHERNET to "ethernet",
                NetworkCapabilities.TRANSPORT_VPN to "vpn",
            ).filter { caps.hasTransport(it.first) }.joinToString("+") { it.second }.ifEmpty { "other" }
        }
    }
}

/** Sample state changes only. An omitted state is checked again by the next ordinary refresh. */
internal class EvidenceChangeBudget {
    private var lastEmitted: String? = null
    private var windowStart: Long? = null
    private var used = 0
    private var omitted = 0

    fun record(sample: String, now: Long): Int? {
        if (sample == lastEmitted) return null
        val start = windowStart
        if (start == null || now < start || now - start >= 15_000L) {
            windowStart = now
            used = 0
        }
        if (used >= 4) { omitted = (omitted + 1).coerceAtMost(999); return null }
        used++
        lastEmitted = sample
        return omitted.also { omitted = 0 }
    }
}
