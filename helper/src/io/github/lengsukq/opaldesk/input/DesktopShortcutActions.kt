package io.github.lengsukq.opaldesk.input

import android.media.AudioManager
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.openWindowImpl

/** Host-only action arguments are limited to a primary-profile Android launcher package. */
internal class DesktopShortcutApp private constructor(val pkg: String) {
    companion object {
        private val name = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
        fun parse(raw: String?): DesktopShortcutApp? = raw?.trim()?.takeIf {
            it.length <= 255 && name.matches(it)
        }?.let(::DesktopShortcutApp)
    }
}

internal fun runDesktopShortcut(action: InputBindingAction, launchPackage: String?): Boolean {
    val grant = DesktopSessionCoordinator.commandGrant() ?: return false
    if (!DesktopSessionCoordinator.isCurrent(grant) ||
        io.github.lengsukq.opaldesk.compositor.remoteCastInputDesktop()) return false
    val context = BridgeClient.appContext ?: return false
    return when (action) {
        InputBindingAction.MUTE_MEDIA -> {
            val audio = context.getSystemService(AudioManager::class.java) ?: return false
            runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0) }.isSuccess
        }
        InputBindingAction.LAUNCH_APP -> {
            val app = DesktopShortcutApp.parse(launchPackage)?.takeIf { it.pkg != context.packageName } ?: return false
            BridgeClient.ioExec.execute {
                if (!DesktopSessionCoordinator.isCurrent(grant)) return@execute
                val component = context.packageManager.getLaunchIntentForPackage(app.pkg)?.component
                    ?.takeIf { it.packageName == app.pkg } ?: return@execute
                BridgeClient.openWindowImpl(app.pkg, component.className, 0, 0, 0, 0, userId = 0, grant = grant)
            }
            true
        }
        else -> false
    }
}

internal object GamepadBindingSuspension {
    private var lease: DesktopRenderGrant? = null
    private var owner: Any? = null

    fun enter(token: Any, grant: DesktopRenderGrant) {
        owner = token
        lease = grant
    }

    fun leave(token: Any) {
        if (owner !== token) return
        lease = null
        owner = null
    }

    fun active(): Boolean = lease?.let(DesktopSessionCoordinator::isCurrent) == true

    fun available(rules: List<InputBindingRule>): List<InputBindingRule> =
        if (active()) emptyList() else InputLabPrefs.allowedActions(rules)
}
