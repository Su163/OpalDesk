package io.github.lengsukq.opaldesk.daemon.input;

/**
 * Separates physical pointer qualification from the native association readback.
 *
 * <p>A mouse+joystick/gamepad node is still a legitimate pointer device. It only needs
 * per-event gamepad splitting before the whole device may be associated with an external
 * desktop. A keyboard-only or virtual node is never eligible for a pointer association.
 */
public final class PointerDeviceEligibility {
    public enum DeviceClass {
        NOT_POINTER,
        POINTER_ONLY,
        COMPOSITE_POINTER
    }

    // android.view.InputDevice.SOURCE_JOYSTICK / SOURCE_GAMEPAD, kept literal for JVM tests.
    public static final int SOURCE_JOYSTICK = 0x01000010;
    public static final int SOURCE_GAMEPAD = 0x00000401;

    private PointerDeviceEligibility() {}

    public static DeviceClass classify(boolean pointer, boolean virtual, int sources) {
        if (!pointer || virtual) return DeviceClass.NOT_POINTER;
        boolean joystick = (sources & SOURCE_JOYSTICK) == SOURCE_JOYSTICK;
        boolean gamepad = (sources & SOURCE_GAMEPAD) == SOURCE_GAMEPAD;
        return joystick || gamepad ? DeviceClass.COMPOSITE_POINTER : DeviceClass.POINTER_ONLY;
    }

    public static boolean isCompositePointer(boolean pointer, boolean virtual, int sources) {
        return classify(pointer, virtual, sources) == DeviceClass.COMPOSITE_POINTER;
    }
}
