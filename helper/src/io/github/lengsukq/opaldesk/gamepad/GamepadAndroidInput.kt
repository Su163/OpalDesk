package io.github.lengsukq.opaldesk.gamepad

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs

internal fun gamepadButton(code: Int): PadButton? = when (code) {
    KeyEvent.KEYCODE_BUTTON_A -> PadButton.A
    KeyEvent.KEYCODE_BUTTON_B -> PadButton.B
    KeyEvent.KEYCODE_BUTTON_X -> PadButton.X
    KeyEvent.KEYCODE_BUTTON_Y -> PadButton.Y
    KeyEvent.KEYCODE_BUTTON_L1 -> PadButton.L1
    KeyEvent.KEYCODE_BUTTON_R1 -> PadButton.R1
    KeyEvent.KEYCODE_BUTTON_L2 -> PadButton.L2
    KeyEvent.KEYCODE_BUTTON_R2 -> PadButton.R2
    KeyEvent.KEYCODE_BUTTON_THUMBL -> PadButton.L3
    KeyEvent.KEYCODE_BUTTON_THUMBR -> PadButton.R3
    KeyEvent.KEYCODE_BUTTON_SELECT -> PadButton.SELECT
    KeyEvent.KEYCODE_BUTTON_START -> PadButton.START
    KeyEvent.KEYCODE_DPAD_UP -> PadButton.UP
    KeyEvent.KEYCODE_DPAD_DOWN -> PadButton.DOWN
    KeyEvent.KEYCODE_DPAD_LEFT -> PadButton.LEFT
    KeyEvent.KEYCODE_DPAD_RIGHT -> PadButton.RIGHT
    else -> null
}

internal class GamepadAndroidAxes(private val device: InputDevice, private val source: Int) {
    private val left = stick(MotionEvent.AXIS_X, MotionEvent.AXIS_Y)
    private val right = stick(MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)
        ?: stick(MotionEvent.AXIS_RX, MotionEvent.AXIS_RY)
    private val hatX = range(MotionEvent.AXIS_HAT_X)
    private val hatY = range(MotionEvent.AXIS_HAT_Y)
    private val leftTrigger = range(MotionEvent.AXIS_LTRIGGER) ?: range(MotionEvent.AXIS_BRAKE)
    private val rightTrigger = range(MotionEvent.AXIS_RTRIGGER) ?: range(MotionEvent.AXIS_GAS)

    fun sample(event: MotionEvent) = PadAxes(
        left?.sample(event) ?: PadVector(), right?.sample(event) ?: PadVector(), left?.flat ?: 0f, right?.flat ?: 0f
    )

    fun analogButton(button: PadButton, event: MotionEvent, held: Boolean): Boolean {
        val threshold = if (held) .4f else .6f
        return when (button) {
            PadButton.UP -> signed(event, hatY) < -threshold
            PadButton.DOWN -> signed(event, hatY) > threshold
            PadButton.LEFT -> signed(event, hatX) < -threshold
            PadButton.RIGHT -> signed(event, hatX) > threshold
            PadButton.L2 -> trigger(event, leftTrigger) > threshold
            PadButton.R2 -> trigger(event, rightTrigger) > threshold
            else -> false
        }
    }

    fun hasAnalogMapping(profile: GamepadProfile) =
        profile.pointer != PadStick.OFF || profile.scroll != PadStick.OFF || ANALOG_BUTTONS.any { profile.action(it) != PadAction.NONE }

    private fun range(axis: Int) = device.getMotionRange(axis, source)
        ?: device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK)

    private fun stick(x: Int, y: Int): Stick? {
        val xr = range(x) ?: return null
        val yr = range(y) ?: return null
        return Stick(xr, yr)
    }

    private class Stick(val x: InputDevice.MotionRange, val y: InputDevice.MotionRange) {
        val flat = maxOf(normalizedFlat(x), normalizedFlat(y))
        fun sample(event: MotionEvent) = PadVector(signed(event, x), signed(event, y))
    }

    companion object {
        val ANALOG_BUTTONS = arrayOf(PadButton.UP, PadButton.DOWN, PadButton.LEFT, PadButton.RIGHT, PadButton.L2, PadButton.R2)

        private fun signed(event: MotionEvent, range: InputDevice.MotionRange?): Float {
            if (range == null) return 0f
            val value = event.getAxisValue(range.axis)
            val limit = if (value < 0) abs(range.min) else range.max
            return if (limit > 0f && value.isFinite()) (value / limit).coerceIn(-1f, 1f) else 0f
        }

        private fun normalizedFlat(range: InputDevice.MotionRange): Float =
            (range.flat / maxOf(.001f, minOf(abs(range.min), range.max))).coerceIn(0f, .85f)

        private fun trigger(event: MotionEvent, range: InputDevice.MotionRange?): Float =
            if (range != null && range.range > 0f)
                ((event.getAxisValue(range.axis) - range.min) / range.range).coerceIn(0f, 1f)
            else 0f
    }
}
