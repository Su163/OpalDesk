package io.github.lengsukq.opaldesk.external

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.SessionPeripheralPrefs
import io.github.lengsukq.opaldesk.protocol.DaemonVersionState

/** Local preference is never sufficient authority. Callers must additionally own the visible output. */
internal object WorkspacePeripheralAccess {
    fun followsWorkspace(): Boolean {
        val status = BridgeClient.statusFlow.value
        val binding = BetaPeripheralLockClient.state.value
        return canFollow(SessionPeripheralPrefs.enabled.value, AppPrefs.mouseTargetFlow.value,
            status.connected && status.versionState == DaemonVersionState.MATCH,
            ExternalInputRescue.session.value != null, MouseCrossingController.state.value.selectedId != null,
            binding.enabled || binding.pending || binding.recovery != 0)
    }

    internal fun canFollow(enabled: Boolean, target: Int, currentDaemon: Boolean,
        rescue: Boolean, crossing: Boolean, explicitBinding: Boolean): Boolean =
        enabled && target == AppPrefs.MOUSE_TARGET_EXTERNAL && currentDaemon && !rescue && !crossing && !explicitBinding

    internal fun externalSource(id: Int, virtual: Boolean, external: Boolean, name: String,
        sources: Int): Boolean {
        if (id <= 0 || virtual || !external || name.startsWith("OpalDesk", ignoreCase = true)) return false
        return (sources and InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD &&
            (sources and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK
    }

    private fun isEligibleDevice(device: InputDevice?): Boolean = device != null &&
        externalSource(device.id, device.isVirtual, device.isExternal, device.name, device.sources)

    fun isExternalMouse(event: MotionEvent): Boolean =
        event.pointerCount == 1 && event.isFromSource(InputDevice.SOURCE_MOUSE) &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE && isEligibleDevice(event.device)

    fun isExternalKeyboard(event: KeyEvent): Boolean = event.isFromSource(InputDevice.SOURCE_KEYBOARD) &&
        isEligibleDevice(event.device) && event.device?.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
}
