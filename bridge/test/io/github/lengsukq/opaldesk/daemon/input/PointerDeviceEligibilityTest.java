package io.github.lengsukq.opaldesk.daemon.input;

import android.view.InputDevice;

import org.junit.Test;

import static org.junit.Assert.*;

public class PointerDeviceEligibilityTest {
    @Test public void keyboardAndVirtualNodesAreNeverPointerCandidates() {
        assertEquals(PointerDeviceEligibility.DeviceClass.NOT_POINTER,
                PointerDeviceEligibility.classify(false, false, InputDevice.SOURCE_KEYBOARD));
        assertEquals(PointerDeviceEligibility.DeviceClass.NOT_POINTER,
                PointerDeviceEligibility.classify(true, true, InputDevice.SOURCE_MOUSE));
    }

    @Test public void mouseOnlyAndKeyboardMouseCompositesStayPointerOnly() {
        assertEquals(PointerDeviceEligibility.DeviceClass.POINTER_ONLY,
                PointerDeviceEligibility.classify(true, false, InputDevice.SOURCE_MOUSE));
        assertEquals(PointerDeviceEligibility.DeviceClass.POINTER_ONLY,
                PointerDeviceEligibility.classify(true, false,
                        InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_KEYBOARD));
    }

    @Test public void mousePlusJoystickOrGamepadIsComposite() {
        assertEquals(PointerDeviceEligibility.DeviceClass.COMPOSITE_POINTER,
                PointerDeviceEligibility.classify(true, false,
                        InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_JOYSTICK | InputDevice.SOURCE_KEYBOARD));
        assertTrue(PointerDeviceEligibility.isCompositePointer(true, false,
                InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_GAMEPAD));
        assertFalse(PointerDeviceEligibility.isCompositePointer(true, false, InputDevice.SOURCE_MOUSE));
    }
}
