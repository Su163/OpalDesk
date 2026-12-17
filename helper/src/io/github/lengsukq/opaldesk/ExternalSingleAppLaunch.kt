package io.github.lengsukq.opaldesk

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.widget.Toast
import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry
import io.github.lengsukq.opaldesk.compositor.PhysicalSingleAppSession
import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchState
import io.github.lengsukq.opaldesk.external.ExternalDisplayTransport
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge

internal fun physicalSingleAppForLaunch(intent: Intent?): PhysicalSingleAppSession? {
    val displayId = intent?.getIntExtra(ExternalDesktopActivity.EXTRA_TARGET_DISPLAY_ID, -1) ?: return null
    val token = intent.getStringExtra(ExternalDesktopActivity.EXTRA_PHYSICAL_LAUNCH_TOKEN)?.toLongOrNull() ?: return null
    return ExternalAutoLaunchState.tracker.singleAppForLaunch(displayId, token)?.let {
        PhysicalSingleAppSession(displayId, it) {
            ExternalAutoLaunchState.tracker.isLaunchTokenActive(displayId, token)
        }
    }
}

internal fun validateWiredSingleAppSelection(
    ctx: Context, displayId: Int, transport: ExternalDisplayTransport, userInitiated: Boolean, app: InstalledAppEntry,
): Boolean {
    val target = findExternalDisplay(ctx, ctx.getSystemService(DisplayManager::class.java), displayId)
    val session = PhysicalSingleAppSession(displayId, app)
    val valid = userInitiated && displayId > 0 && transport == ExternalDisplayTransport.WIRED &&
        app.userId >= 0 && app.pkg.isNotBlank() && app.pkg != ctx.packageName && app.activityClass.isNotBlank() &&
        session.acceptsTarget(target)
    val error = when {
        !valid -> R.string.display_single_app_unavailable
        ExternalTrackpadBridge.sessionFlow.value.isPhysicalActive -> R.string.display_single_app_busy
        else -> return true
    }
    Toast.makeText(ctx, error, Toast.LENGTH_LONG).show()
    return false
}

internal fun externalRendererAllowsFocusedInput(
    request: io.github.lengsukq.opaldesk.compositor.WorkspaceLaunchRequest?,
): Boolean =
    request?.singleApp?.let { it.displayFocus(BridgeClient.sceneFlow.value.focusedWindow) != null } ?: true

internal fun dispatchPhysicalSingleAppKey(
    session: PhysicalSingleAppSession,
    event: android.view.KeyEvent,
    imeVisible: Boolean,
    hostDispatch: () -> Boolean,
): Boolean {
    if (imeVisible && hostDispatch()) return true
    val window = session.displayFocus(BridgeClient.sceneFlow.value.focusedWindow) ?: return hostDispatch()
    // Do not run desktop/global shortcuts while a single-app renderer is active.
    BridgeClient.injectGuardedWindowKeyAsync(window, event.action, event.keyCode,
        event.metaState, event.deviceId, event.scanCode, event.repeatCount)
    return true
}
