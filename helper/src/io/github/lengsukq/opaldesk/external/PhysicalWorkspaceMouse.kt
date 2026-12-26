package io.github.lengsukq.opaldesk.external

import android.app.KeyguardManager
import android.content.Context
import android.hardware.input.InputManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.DesktopSessionMode
import io.github.lengsukq.opaldesk.protocol.DaemonStatus

/** The actual View must also have focus and receive real external mouse events. */
internal object PhysicalWorkspaceMousePolicy {
    fun matches(expected: ExternalTrackpadBridge.OwnershipSnapshot,
                current: ExternalTrackpadBridge.OwnershipSnapshot): Boolean =
        expected.owner != null && current.owner === expected.owner &&
            current.epoch == expected.epoch && current.session.mode == expected.session.mode &&
            current.session.displayId == expected.session.displayId &&
            expected.session.isPhysicalActive && !expected.session.isWirelessDisplay &&
            !expected.session.isRemoteCastDisplay && !current.session.isWirelessDisplay &&
            !current.session.isRemoteCastDisplay &&
            (!expected.session.isDirectExtended || (expected.sink != null && current.sink === expected.sink &&
                expected.sink.displayId == expected.session.displayId))

    fun needsFallback(status: DaemonStatus): Boolean =
        status.connected && status.boundMouseCount == 0 && !status.hostScreenOff
}

/** A physical phone pad uses the original in-process owner, never a recycled display ID. */
internal class PhysicalWorkspaceMouse(
    context: Context,
    private val expected: ExternalTrackpadBridge.OwnershipSnapshot,
    private val grant: DesktopRenderGrant,
    private val targetAlive: () -> Boolean,
    private val bounds: () -> PhoneOutputSize,
    cursor: () -> Offset,
    private val move: (Float, Float) -> Unit,
    private val primary: (Boolean) -> Unit,
    private val secondary: () -> Unit,
    private val scroll: (Float, Float) -> Unit,
    release: () -> Unit,
) : InputManager.InputDeviceListener {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val input = context.getSystemService(InputManager::class.java)
    private var listening = false

    private fun current() = targetAlive() && DesktopSessionCoordinator.isCurrent(grant) &&
        DesktopSessionCoordinator.current() == DesktopSessionMode.WIRED &&
        PhysicalWorkspaceMousePolicy.matches(expected, ExternalTrackpadBridge.ownershipFlow.value)

    private fun allowed() = listening && current() && WorkspacePeripheralAccess.followsWorkspace() &&
        PhysicalWorkspaceMousePolicy.needsFallback(BridgeClient.statusFlow.value) &&
        keyguard?.let { !it.isKeyguardLocked && !it.isDeviceLocked } == true

    private val pointer = object : AirMouseTarget {
        private var pressed = false
        override fun isAvailable() = allowed()
        override fun move(dx: Float, dy: Float) {
            if (allowed()) AirMouseDispatchScope.run { this@PhysicalWorkspaceMouse.move(dx,dy) }
        }
        override fun primary(down: Boolean) {
            if (allowed() && pressed != down) {
                pressed = down
                AirMouseDispatchScope.run { this@PhysicalWorkspaceMouse.primary(down) }
            }
        }
        override fun secondary() {
            if (allowed()) AirMouseDispatchScope.run(secondary = true) { this@PhysicalWorkspaceMouse.secondary() }
        }
        override fun scroll(h: Float, v: Float) {
            if (allowed()) AirMouseDispatchScope.run { this@PhysicalWorkspaceMouse.scroll(h,v) }
        }
        override fun cancel() {
            if (!pressed) return
            pressed = false
            if (current()) AirMouseDispatchScope.run { release() }
        }
    }
    val mouse = WorkspaceSurfaceMouse(pointer, bounds) { position ->
        val current = cursor()
        pointer.move(position.x - current.x, position.y - current.y)
    }

    fun start() {
        listening = input?.let {
            runCatching { it.registerInputDeviceListener(this, BridgeClient.mainHandler) }.isSuccess
        } == true
    }
    fun close() {
        try {
            if (listening) input?.unregisterInputDeviceListener(this)
        } finally {
            listening = false
            mouse.cancel()
        }
    }
    override fun onInputDeviceAdded(deviceId: Int) = mouse.cancelDevice(deviceId)
    override fun onInputDeviceRemoved(deviceId: Int) = mouse.cancelDevice(deviceId)
    override fun onInputDeviceChanged(deviceId: Int) = mouse.cancelDevice(deviceId)
}

@Composable
internal fun rememberPhysicalWorkspaceMouse(
    context: Context,
    ownership: ExternalTrackpadBridge.OwnershipSnapshot,
    grant: DesktopRenderGrant?,
    target: Any?,
    create: (DesktopRenderGrant) -> PhysicalWorkspaceMouse,
): WorkspaceSurfaceMouse? {
    val route = remember(context, ownership.epoch, ownership.sink, target, grant) {
        if (grant == null || target == null) null else create(grant)
    }
    DisposableEffect(route) {
        route?.start()
        onDispose { route?.close() }
    }
    return route?.mouse
}
