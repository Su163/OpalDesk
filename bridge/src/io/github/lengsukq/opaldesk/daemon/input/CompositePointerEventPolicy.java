package io.github.lengsukq.opaldesk.daemon.input;

/**
 * Daemon-side validation of the helper's split decision. Keep in lockstep with
 * helper CompositePointerDispatchPolicy; the raw device source mask alone is not a decision.
 */
public final class CompositePointerEventPolicy {
    private static final int SOURCE_JOYSTICK = 0x01000010;
    private static final int SOURCE_GAMEPAD = 0x00000401;
    private static final int SOURCE_DPAD = 0x00000201;
    private static final int TOOL_TYPE_UNKNOWN = 0;
    private static final int ACTION_DOWN = 0;
    private static final int ACTION_UP = 1;
    private static final int ACTION_MOVE = 2;

    private CompositePointerEventPolicy() {}

    public static boolean isPureGamepadMotion(int actionMasked, int source, int pointerCount,
            int toolType, int buttonState, float relativeX, float relativeY) {
        if (actionMasked != ACTION_MOVE || pointerCount != 1 || toolType != TOOL_TYPE_UNKNOWN) return false;
        if (buttonState != 0 || relativeX != 0f || relativeY != 0f) return false;
        return hasGamepadSource(source);
    }

    public static boolean isPureGamepadKey(int action, int source, boolean gamepadButton) {
        return (action == ACTION_DOWN || action == ACTION_UP) && gamepadButton && hasGamepadSource(source);
    }

    /**
     * KeyEvent.isGamepadButton is API 31+, while OpalDesk supports API 30. The keycode set has
     * been stable since long before API 30: BUTTON_A..BUTTON_MODE (96–110), BUTTON_1..BUTTON_16
     * (188–203). Keep this independent of the host API level.
     */
    public static boolean isGamepadButtonCode(int keyCode) {
        return (keyCode >= 96 && keyCode <= 110) || (keyCode >= 188 && keyCode <= 203);
    }

    public static boolean isGamepadKeyCode(int keyCode) {
        return isGamepadButtonCode(keyCode) || (keyCode >= 19 && keyCode <= 23);
    }

    private static boolean hasGamepadSource(int source) {
        return (source & SOURCE_JOYSTICK) == SOURCE_JOYSTICK
                || (source & SOURCE_GAMEPAD) == SOURCE_GAMEPAD
                || (source & SOURCE_DPAD) == SOURCE_DPAD;
    }
}
