package io.github.lengsukq.opaldesk.external

import android.app.KeyguardManager
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.hardware.input.InputManager
import android.os.IBinder
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.input.KeySequenceId
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher

/** Keeps a DOWN's origin until UP, per device; stale tails cannot acquire a new owner. */
internal class WorkspaceHeldKeys<T> {
    private data class Held<T>(val downTime: Long, val value: T)
    private val held = mutableMapOf<KeySequenceId, Held<T>>()

    fun remember(id: KeySequenceId, downTime: Long, value: T) {
        held[id] = Held(downTime, value)
    }

    fun value(id: KeySequenceId, downTime: Long): T? = held[id]?.takeIf { it.downTime == downTime }?.value
    fun matches(id: KeySequenceId, downTime: Long): Boolean = held[id]?.downTime == downTime
    fun remove(id: KeySequenceId): T? = held.remove(id)?.value

    fun drain(deviceId: Int? = null): List<T> {
        val entries = held.entries.filter { deviceId == null || it.key.deviceId == deviceId }
            .map { it.key to it.value.value }
        entries.forEach { held.remove(it.first) }
        return entries.map { it.second }
    }
}

/** Both live scene identity and the helper's foreground grant are required for new input. */
internal fun workspaceGrantAllows(bound: Any?, current: Any?, visible: Boolean, listening: Boolean,
                                 follows: Boolean, unlocked: Boolean): Boolean =
    bound != null && bound === current && visible && listening && follows && unlocked

/** A phone control surface has no system-wide input hook. Tokens expire with the actual renderer. */
internal class RemoteWorkspaceInput(
    context: Context,
    val scene: WorkspaceScene,
    private val binder: IBinder,
    cursor: () -> Offset,
    updateCursor: (Offset) -> Unit,
) {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val inputManager = context.getSystemService(InputManager::class.java)
    @Volatile private var visible = false
    @Volatile private var listening = false
    @Volatile private var boundGrant: DesktopRenderGrant? = null

    private data class KeyDown(val event: KeyEvent, val grant: DesktopRenderGrant)
    private val held = WorkspaceHeldKeys<KeyDown>()
    private val activityContext = context
    private var screenOffListening = false
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) setVisible(false)
        }
    }

    private val deviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) { releaseDevice(id) } // Device IDs may be reused.
        override fun onInputDeviceChanged(id: Int) { releaseDevice(id) }
        override fun onInputDeviceRemoved(id: Int) { releaseDevice(id) }
    }

    private fun current(): Boolean = BridgeClient.isCurrentBinderFast(binder) &&
        WorkspaceScene.from(BridgeClient.remoteStatusFlow.value) == scene

    private fun unlocked(): Boolean =
        keyguard?.let { !it.isKeyguardLocked && !it.isDeviceLocked } == true

    private fun baseAllowed(): Boolean =
        workspaceGrantAllows(boundGrant, currentGrant(), visible, listening,
            WorkspacePeripheralAccess.followsWorkspace(), unlocked())

    private val focus: WorkspaceFocusProof = WorkspaceFocusProof(::queryOutputFocus, ::baseAllowed, ::needsFocusProof, ::cancelInput)

    private fun needsFocusProof(): Boolean = pointer.hasPendingContact()

    private fun queryOutputFocus(): Boolean = baseAllowed() &&
        BridgeClient.transact(binder, BridgeProtocol.Tx.CHECK_REMOTE_WORKSPACE_FOCUS, oneway = false,
            writeArgs = { parcel -> parcel.writeInt(scene.displayId); parcel.writeLong(scene.owner) }
        ) { it.readInt() == 1 } == true

    private fun allowed(): Boolean = baseAllowed() && focus.handoff.canContinue(SystemClock.elapsedRealtime())

    private fun size(): PhoneOutputSize = BridgeClient.remoteStatusFlow.value.let { PhoneOutputSize(it.width, it.height) }

    private val pointer: AirMouseRemoteTarget = AirMouseRemoteTarget(scene.displayId, binder, ::current,
        bounds = { size().let { it.width to it.height } }, cursor = cursor, updateCursor = updateCursor,
        sceneOwner = scene.owner, maySubmit = ::allowed,
        sourceFocusLost = { !focus.handoff.phoneFocused })
    val mouse = WorkspaceSurfaceMouse(pointer, ::size, retainsOutputFocus = true,
        reportWindowFocus = ::updateFocus,
        pendingAuthority = { boundGrant?.takeIf { baseAllowed() && it === currentGrant() } },
        moveTo = pointer::moveTo)

    fun setVisible(value: Boolean, windowFocused: Boolean = false) {
        visible = value
        subscribeScreenOff(value)
        if (value && !listening && inputManager != null) {
            listening = runCatching {
                inputManager.registerInputDeviceListener(deviceListener, BridgeClient.mainHandler)
            }.isSuccess
        } else if (!value && listening) {
            listening = false
            runCatching { inputManager?.unregisterInputDeviceListener(deviceListener) }
        }
        val next = if (value && listening) currentGrant() else null
        if (boundGrant !== next) {
            focus.invalidate()
            boundGrant = next
        }
        updateFocus(windowFocused)
    }

    private fun updateFocus(windowFocused: Boolean) {
        if (!baseAllowed()) focus.invalidate()
        else {
            if (!windowFocused) held.drain().forEach(::release)
            focus.update(windowFocused)
        }
    }

    private fun subscribeScreenOff(value: Boolean) {
        if (value && !screenOffListening) {
            screenOffListening = runCatching {
                activityContext.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
            }.isSuccess
        } else if (!value && screenOffListening) {
            screenOffListening = false
            runCatching { activityContext.unregisterReceiver(screenOff) }
        }
    }

    private fun cancelInput() {
        mouse.cancel()
        held.drain().forEach(::release)
    }

    private fun releaseDevice(id: Int) {
        if (!visible || !listening) return
        mouse.cancelDevice(id)
        held.drain(id).forEach(::release)
    }

    private fun release(down: KeyDown) {
        // Release only the original grant. Replacement/closed grants handle their own teardown.
        if (currentGrant() !== down.grant) return
        val up = KeyEvent.changeFlags(KeyEvent.changeTimeRepeat(
            KeyEvent.changeAction(down.event, KeyEvent.ACTION_UP), android.os.SystemClock.uptimeMillis(), 0),
            down.event.flags or KeyEvent.FLAG_CANCELED)
        // The existing dispatcher releases the original window/task or shortcut owner, not
        // whichever application has focus now. No new DOWN or shortcut is executed here.
        WorkstationKeyDispatcher.handleGlobalShortcut(up)
    }

    private fun currentGrant(): DesktopRenderGrant? {
        val grant = DesktopSessionCoordinator.commandGrant() ?: return null
        return grant.takeIf {
            current() && it.daemon === binder && DesktopSessionCoordinator.isCurrent(it) &&
                it.remoteDisplayId == scene.displayId && (scene.owner > 0L || it.generation == -scene.owner)
        }
    }

    fun canForwardKey(): Boolean = baseAllowed() && focus.handoff.phoneFocused

    fun forwardKey(event: KeyEvent, imeSwitch: Boolean): Boolean {
        if (!canForwardKey()) {
            held.drain().forEach(::release)
            if (!baseAllowed()) focus.invalidate()
            return false
        }
        if (!WorkstationKeyDispatcher.isForwardableKey(event.keyCode)) return false
        val id = KeySequenceId(event.deviceId, event.keyCode, event.scanCode)
        val tail = event.action == KeyEvent.ACTION_UP || event.repeatCount > 0
        if (tail) {
            val down = held.value(id, event.downTime) ?: return false
            if (down.grant !== currentGrant()) {
                held.remove(id)
                return true // The old renderer consumed DOWN; do not pass its tail to the phone's UI.
            }
            if (event.action == KeyEvent.ACTION_UP) held.remove(id)
            return WorkstationKeyDispatcher.handleGlobalShortcut(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN || event.flags and KeyEvent.FLAG_CANCELED != 0) return false
        // An Android duplicate DOWN must not execute the shortcut or inject twice.
        if (held.matches(id, event.downTime)) return true
        held.remove(id)?.let(::release)
        val grant = currentGrant() ?: return false
        val consumed = WorkstationKeyDispatcher.handleGlobalShortcut(event) ||
            WorkstationKeyDispatcher.forwardToFocusedWindow(event, imeSwitch)
        if (consumed) held.remember(id, event.downTime, KeyDown(KeyEvent(event), grant))
        return consumed
    }
}
