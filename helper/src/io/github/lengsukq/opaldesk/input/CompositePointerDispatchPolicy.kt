package io.github.lengsukq.opaldesk.input

/**
 * Pure decision for the helper-side split. A mouse event may share the same device source mask
 * with a joystick, so action, tool type, pointer count, buttons and relative axes are all checked.
 */
internal object CompositePointerDispatchPolicy {
    private const val SOURCE_JOYSTICK = 0x01000010
    private const val SOURCE_GAMEPAD = 0x00000401
    private const val SOURCE_DPAD = 0x00000201
    private const val TOOL_TYPE_UNKNOWN = 0
    private const val ACTION_DOWN = 0
    private const val ACTION_UP = 1
    private const val ACTION_MOVE = 2

    fun isPureGamepadMotion(
        actionMasked: Int,
        source: Int,
        pointerCount: Int,
        toolType: Int,
        buttonState: Int,
        relativeX: Float,
        relativeY: Float,
    ): Boolean {
        if (actionMasked != ACTION_MOVE || pointerCount != 1 || toolType != TOOL_TYPE_UNKNOWN) return false
        if (buttonState != 0 || relativeX != 0f || relativeY != 0f) return false
        return hasGamepadSource(source)
    }

    fun isPureGamepadKey(action: Int, source: Int, gamepadButton: Boolean): Boolean =
        (action == ACTION_DOWN || action == ACTION_UP) && gamepadButton && hasGamepadSource(source)

    /**
     * KeyEvent.isGamepadButton is API 31+, while OpalDesk supports API 30. This is the same
     * stable AOSP keycode set: BUTTON_A..BUTTON_MODE (96–110), BUTTON_1..BUTTON_16 (188–203).
     */
    fun isGamepadButtonCode(keyCode: Int): Boolean =
        keyCode in 96..110 || keyCode in 188..203

    fun isGamepadKeyCode(keyCode: Int): Boolean =
        isGamepadButtonCode(keyCode) || keyCode in 19..23

    private fun hasGamepadSource(source: Int): Boolean =
        (source and SOURCE_JOYSTICK) == SOURCE_JOYSTICK ||
            (source and SOURCE_GAMEPAD) == SOURCE_GAMEPAD ||
            (source and SOURCE_DPAD) == SOURCE_DPAD
}
