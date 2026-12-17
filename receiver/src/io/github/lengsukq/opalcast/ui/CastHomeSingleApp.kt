package io.github.lengsukq.opalcast.ui

import android.widget.Toast
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opaldesk.l10n.packString

internal fun CastHomeActivity.openSingleAppPicker(
    host: String, port: Int, label: String, usbTetherFingerprint: String? = null,
) {
    if (!canOpenSingleApp()) return
    val route = CastSingleAppRoute.select(this, host, port, requireUsbTether = usbTetherFingerprint != null)
        ?.takeIf { usbTetherFingerprint == null || it.fingerprint == usbTetherFingerprint }
    if (route == null) {
        showSingleAppUsbUnavailable()
        return
    }
    showAppPicker(RemoteAppPickerDialog(this, host, port, label, fullscreenRoute = route, onFullscreenApp = { entry, token ->
        when {
            !canOpenSingleApp() -> false
            !route.isAvailable(this, host, port) -> {
                showSingleAppUsbUnavailable()
                false
            }
            else -> launchSingleApp(host, port, label, route, entry, token)
        }
    }))
}

private fun CastHomeActivity.launchSingleApp(
    host: String, port: Int, label: String, route: CastSingleAppRoute,
    entry: OpalCastClient.RemoteAppEntry, token: String,
): Boolean {
    val app = CastSingleAppTarget.create(entry.pkg, entry.cls, entry.userId, entry.label)
    if (app == null) {
        Toast.makeText(this, packString(R.string.cast_single_app_invalid), Toast.LENGTH_SHORT).show()
        return false
    }
    startSingleAppViewer(CastSingleAppLaunch.intent(this, host, port, label, app, route, token))
    return true
}

private fun CastHomeActivity.showSingleAppUsbUnavailable() {
    Toast.makeText(this, packString(R.string.cast_single_app_usb_unavailable), Toast.LENGTH_SHORT).show()
}
