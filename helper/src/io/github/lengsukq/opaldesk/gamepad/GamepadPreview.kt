package io.github.lengsukq.opaldesk.gamepad

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Input-only preview. Events captured here never submit desktop actions. */
internal object GamepadPreview {
    var axes by mutableStateOf(PadAxes())
        private set
    var lastButton by mutableStateOf<PadButton?>(null)
        private set
    var buttonRevision by mutableStateOf(0)
        private set
    private var acceptDevice: String? = null
    private var owner: Any? = null
    private var reader: GamepadAndroidAxes? = null
    private var deviceId = -1
    private var source = 0
    private var hatsDown = emptySet<PadButton>()

    fun start(token: Any, descriptor: String) {
        owner = token
        acceptDevice = descriptor.takeIf { it.isNotBlank() }
        axes = PadAxes()
        lastButton = null
        reader = null
        hatsDown = emptySet()
    }

    fun stop(token: Any) {
        if (owner !== token) return
        owner = null
        acceptDevice = null
        axes = PadAxes()
        lastButton = null
        reader = null
        hatsDown = emptySet()
    }

    fun motion(event: MotionEvent): Boolean {
        val device = event.device ?: return false
        if (acceptDevice != device.descriptor || !device.isPhysicalGamepad() ||
            !event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.actionMasked != MotionEvent.ACTION_MOVE) return false
        if (reader == null || deviceId != device.id || source != event.source) {
            deviceId = device.id
            source = event.source
            reader = GamepadAndroidAxes(device, source)
        }
        val sample = reader ?: return true
        axes = sample.sample(event)
        val before = hatsDown
        hatsDown = GamepadAndroidAxes.ANALOG_BUTTONS.filterTo(linkedSetOf()) { sample.analogButton(it, event, it in before) }
        hatsDown.firstOrNull { it !in before }?.let(::learned)
        return true
    }

    fun key(event: KeyEvent): Boolean {
        val device = event.device ?: return false
        val button = gamepadButton(event.keyCode) ?: return false
        if (acceptDevice != device.descriptor || !device.isPhysicalGamepad() ||
            (!event.isFromSource(InputDevice.SOURCE_GAMEPAD) && !event.isFromSource(InputDevice.SOURCE_DPAD))) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            learned(button)
        }
        return true
    }

    private fun learned(button: PadButton) {
        lastButton = button
        buttonRevision++
    }
}
