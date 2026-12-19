package io.github.lengsukq.opaldesk.compositor

import android.view.Display
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.ExternalDisplayPolicy
import io.github.lengsukq.opaldesk.external.WirelessDisplayHelper
import io.github.lengsukq.opaldesk.openWindowImpl
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.writeDesktopGrant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only the ticket's renderer can create and display its independently owned task. */
internal class PhysicalSingleAppSession(
    val displayId: Int,
    private val app: InstalledAppEntry,
    private val isLaunchCurrent: () -> Boolean = { true },
) {
    private sealed interface Ownership {
        data object NotStarted : Ownership
        data class Open(val grant: DesktopRenderGrant, val id: Int) : Ownership
        data object Failed : Ownership
        data object Closed : Ownership
    }

    private var ownership: Ownership = Ownership.NotStarted // desktopControlExec only.
    private val _windowId = MutableStateFlow(0)
    val windowId = _windowId.asStateFlow()

    fun acceptsHost(reservation: Long, actualDisplayId: Int, remote: Boolean, wireless: Boolean): Boolean =
        reservation > 0 && !remote && !wireless &&
            (actualDisplayId == Display.DEFAULT_DISPLAY || actualDisplayId == displayId)

    fun acceptsTarget(target: WirelessDisplayHelper.InspectedDisplay?): Boolean =
        target?.display?.displayId == displayId && target.display.isValid &&
            ExternalDisplayPolicy.canShowWiredSingleApp(target.transport, target.displayType)

    fun ownsWindow(window: CompositorWindow, id: Int): Boolean =
        id > 0 && id == window.windowId && app.pkg == window.pkg && app.userId == window.userId &&
            app.activityClass == window.activityClass && window.independentTask

    fun displayFocus(window: CompositorWindow?): CompositorWindow? =
        window?.takeIf { it.taskVerified && it.isLive && !it.isMinimized && ownsWindow(it, _windowId.value) }

    fun open(grant: DesktopRenderGrant, width: Int, height: Int) {
        BridgeClient.desktopControlExec.execute {
            if (ownership != Ownership.NotStarted || !DesktopSessionCoordinator.isCurrent(grant) || !isLaunchCurrent()) return@execute
            val id = BridgeClient.openWindowImpl(app.pkg, app.activityClass, 0, 0, width, height,
                app.userId, independent = true, grant = grant)
            ownership = if (id > 0) Ownership.Open(grant, id) else Ownership.Failed
            _windowId.value = if (id > 0) id else -1
        }
    }

    /** Runs after renderer disposal and before daemon lease release on the control executor. */
    fun closeBeforeRelease(grant: DesktopRenderGrant) {
        val open = ownership as? Ownership.Open
        ownership = Ownership.Closed
        if (open == null || open.grant !== grant || BridgeClient.currentBinderFast() !== grant.daemon) return
        // OPEN_INDEPENDENT_WINDOW returned a newly allocated ID in this daemon lifetime.
        // The daemon also checks the actual task/unique display ownership before removing a task.
        val closed = BridgeClient.transact(grant.daemon, BridgeProtocol.Tx.WINDOW_ACTION, false, {
            it.writeDesktopGrant(grant)
            it.writeInt(open.id)
            it.writeInt(BridgeProtocol.WinAction.CLOSE)
        }) { it.readInt() != 0 }
        if (closed != true) OpalLogStore.w("ExternalSingleApp", "Window cleanup unconfirmed: wid=${open.id}")
    }
}
