package io.github.lengsukq.opaldesk.external

import android.app.KeyguardManager
import android.content.Context
import android.hardware.input.InputManager
import android.view.ViewConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.DesktopSessionMode
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import kotlin.math.hypot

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

/** A tap can change Android's focused display on DOWN. Submit its complete pair together on UP. */
internal class PhysicalMousePress(private val dragThreshold: Float) {
    enum class Move { FOLLOW, HOLD, BEGIN_DRAG }
    enum class Finish { NONE, TAP, DRAG_UP }
    private enum class Phase { IDLE, WAITING, DRAGGING }
    private var phase = Phase.IDLE

    fun begin() { phase = Phase.WAITING }

    fun move(dx: Float, dy: Float): Move = when {
        phase != Phase.WAITING -> Move.FOLLOW
        hypot(dx, dy) < dragThreshold -> Move.HOLD
        else -> {
            phase = Phase.DRAGGING
            Move.BEGIN_DRAG
        }
    }

    fun finish(): Finish {
        val result = when (phase) {
            Phase.IDLE -> Finish.NONE
            Phase.WAITING -> Finish.TAP
            Phase.DRAGGING -> Finish.DRAG_UP
        }
        phase = Phase.IDLE
        return result
    }

    /** A pending tap has never been injected, so cancel must not synthesize a click. */
    fun cancel(): Boolean {
        val release = phase == Phase.DRAGGING
        phase = Phase.IDLE
        return release
    }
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
    tap: () -> Unit,
    private val secondary: () -> Unit,
    private val scroll: (Float, Float) -> Unit,
    release: () -> Unit,
) : InputManager.InputDeviceListener {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val input = context.getSystemService(InputManager::class.java)
    private var listening = false
    private val press = PhysicalMousePress(ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(1f))

    private fun current() = targetAlive() && DesktopSessionCoordinator.isCurrent(grant) &&
        DesktopSessionCoordinator.current() == DesktopSessionMode.WIRED &&
        PhysicalWorkspaceMousePolicy.matches(expected, ExternalTrackpadBridge.ownershipFlow.value)

    private fun allowed() = listening && current() && WorkspacePeripheralAccess.followsWorkspace() &&
        PhysicalWorkspaceMousePolicy.needsFallback(BridgeClient.statusFlow.value) &&
        keyguard?.let { !it.isKeyguardLocked && !it.isDeviceLocked } == true

    private val pointer = object : AirMouseTarget {
        override fun isAvailable() = allowed()
        override fun move(dx: Float, dy: Float) {
            if (!allowed()) return
            val decision = press.move(dx,dy)
            if (decision == PhysicalMousePress.Move.HOLD) return
            AirMouseDispatchScope.run {
                if (decision == PhysicalMousePress.Move.BEGIN_DRAG) this@PhysicalWorkspaceMouse.primary(true)
                this@PhysicalWorkspaceMouse.move(dx,dy)
            }
        }
        override fun primary(down: Boolean) {
            if (!allowed()) { cancel(); return }
            if (down) { press.begin(); return }
            AirMouseDispatchScope.run {
                when (press.finish()) {
                    PhysicalMousePress.Finish.TAP -> tap()
                    PhysicalMousePress.Finish.DRAG_UP -> this@PhysicalWorkspaceMouse.primary(false)
                    PhysicalMousePress.Finish.NONE -> Unit
                }
            }
        }
        override fun secondary() {
            if (allowed()) AirMouseDispatchScope.run(secondary = true) { this@PhysicalWorkspaceMouse.secondary() }
        }
        override fun scroll(h: Float, v: Float) {
            if (allowed()) AirMouseDispatchScope.run { this@PhysicalWorkspaceMouse.scroll(h,v) }
        }
        override fun cancel() {
            if (!press.cancel()) return
            if (current()) AirMouseDispatchScope.run { release() }
        }
    }
    val mouse = WorkspaceSurfaceMouse(pointer, bounds, moveTo = { position ->
        val current = cursor()
        pointer.move(position.x - current.x, position.y - current.y)
    })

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
