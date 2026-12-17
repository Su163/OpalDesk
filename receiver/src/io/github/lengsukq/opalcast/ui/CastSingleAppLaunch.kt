package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.net.UsbTetherDiscovery
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs
import io.github.lengsukq.opaldesk.net.UsbAdbForwardRoutes
import java.util.UUID

internal data class CastSingleAppTarget private constructor(
    val packageName: String,
    val activityName: String,
    val userId: Int,
    val label: String,
) {
    val role: String get() = OpalCastClient.SESSION_ROLE_STANDALONE_APP

    companion object {
        private val packagePart = Regex("[A-Za-z][A-Za-z0-9_]*")
        private val activityPart = Regex("[A-Za-z0-9_\$]+")

        fun create(pkg: String, activity: String, userId: Int, label: String): CastSingleAppTarget? {
            if (pkg.length !in 1..255 || pkg.split('.').any { !packagePart.matches(it) } || userId < 0) return null
            if (activity.length > 512 || activity.isNotEmpty() &&
                activity.removePrefix(".").split('.').any { !activityPart.matches(it) }) return null
            return CastSingleAppTarget(pkg, activity, userId, label.take(120).ifBlank { pkg })
        }
    }
}

/** Catalog approval can be used once, only by an in-process, exact-endpoint foreground launch. */
internal object CastSingleAppLaunch {
    private const val EXTRA_TICKET = "io.github.lengsukq.opalcast.SINGLE_APP_TICKET"
    private const val MAX_LIFETIME_MS = 30_000L

    internal data class Request(val target: CastSingleAppTarget, private var token: String) {
        fun takeHandoverToken(): String = token.also { token = "" }
    }

    private data class Pending(val id: String, val host: String, val port: Int, val expiry: Long, val request: Request)

    private var pending: Pending? = null

    fun requested(intent: Intent): Boolean = intent.hasExtra(EXTRA_TICKET)

    @Synchronized
    fun intent(activity: Activity, host: String, port: Int, peerLabel: String, app: CastSingleAppTarget, token: String): Intent {
        val id = UUID.randomUUID().toString()
        pending = Pending(id, host, port, SystemClock.elapsedRealtime() + MAX_LIFETIME_MS, Request(app, token))
        return Intent(activity, CastViewerActivity::class.java)
            .putExtra(CastViewerActivity.EXTRA_HOST, host)
            .putExtra(CastViewerActivity.EXTRA_PORT, port)
            .putExtra(CastViewerActivity.EXTRA_LABEL, peerLabel)
            .putExtra(EXTRA_TICKET, id)
    }

    @Synchronized
    fun take(intent: Intent, host: String, port: Int): Request? {
        val launch = pending ?: return null
        if (SystemClock.elapsedRealtime() > launch.expiry) {
            pending = null
            return null
        }
        if (launch.id != intent.getStringExtra(EXTRA_TICKET) || launch.host != host || launch.port != port) return null
        pending = null
        return launch.request
    }

    fun supportsWirelessRoute(context: Context, host: String): Boolean =
        !UsbAdbForwardRoutes.isRoute(host) &&
            !(ReceiverPrefs.isUsbTetherEnabled(context) && UsbTetherDiscovery.resolveBoundNetworkForHost(host) != null)
}
