package io.github.lengsukq.opaldesk.daemon.input;

import org.junit.Test;

import static org.junit.Assert.*;

public class CompositePointerEventPolicyTest {
    private static final int JOYSTICK_MOUSE =
            0x01000010 | 0x00002002 | 0x00000101;

    @Test public void mouseHoverScrollAndDragAreNeverSplitAsJoystickMotion() {
        assertFalse(CompositePointerEventPolicy.isPureGamepadMotion(2, JOYSTICK_MOUSE,
                1, 3, 0, 0f, 0f));
        assertFalse(CompositePointerEventPolicy.isPureGamepadMotion(7, JOYSTICK_MOUSE,
                1, 0, 0, 0f, 0f));
        assertFalse(CompositePointerEventPolicy.isPureGamepadMotion(2, JOYSTICK_MOUSE,
                1, 0, 1, 0f, 0f));
        assertFalse(CompositePointerEventPolicy.isPureGamepadMotion(2, JOYSTICK_MOUSE,
                1, 0, 0, 1f, 0f));
    }

    @Test public void axisAndHatMovementWithoutMouseToolIdentityMayBeSplit() {
        assertTrue(CompositePointerEventPolicy.isPureGamepadMotion(2, JOYSTICK_MOUSE,
                1, 0, 0, 0f, 0f));
    }

    @Test public void onlyGamepadButtonKeysWithGamepadSourceQualify() {
        assertTrue(CompositePointerEventPolicy.isPureGamepadKey(0, JOYSTICK_MOUSE, true));
        assertTrue(CompositePointerEventPolicy.isPureGamepadKey(1, JOYSTICK_MOUSE, true));
        assertFalse(CompositePointerEventPolicy.isPureGamepadKey(0, JOYSTICK_MOUSE, false));
        assertFalse(CompositePointerEventPolicy.isPureGamepadKey(2, JOYSTICK_MOUSE, true));
        assertFalse(CompositePointerEventPolicy.isPureGamepadKey(0, 0x00002002, true));
    }

    @Test public void gamepadButtonKeycodeSetDoesNotDependOnApi31Api() {
        assertTrue(CompositePointerEventPolicy.isGamepadButtonCode(96));   // BUTTON_A
        assertTrue(CompositePointerEventPolicy.isGamepadButtonCode(110));  // BUTTON_MODE
        assertTrue(CompositePointerEventPolicy.isGamepadButtonCode(188));  // BUTTON_1
        assertTrue(CompositePointerEventPolicy.isGamepadButtonCode(203));  // BUTTON_16
        assertFalse(CompositePointerEventPolicy.isGamepadButtonCode(95));
        assertFalse(CompositePointerEventPolicy.isGamepadButtonCode(111));
        assertFalse(CompositePointerEventPolicy.isGamepadButtonCode(187));
        assertFalse(CompositePointerEventPolicy.isGamepadButtonCode(204));
    }

    @Test public void dpadKeysBelongToTheGamepadRouteToo() {
        for (int key : new int[]{19, 20, 21, 22, 23}) {
            assertTrue(CompositePointerEventPolicy.isGamepadKeyCode(key));
        }
        assertTrue(CompositePointerEventPolicy.isPureGamepadKey(0, 0x00000201, true));
        assertTrue(CompositePointerEventPolicy.isPureGamepadKey(0, JOYSTICK_MOUSE, true));
        assertFalse(CompositePointerEventPolicy.isPureGamepadKey(0, 0x00000101, true));
    }
}
