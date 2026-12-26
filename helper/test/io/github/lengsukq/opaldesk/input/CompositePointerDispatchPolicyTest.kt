package io.github.lengsukq.opaldesk.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositePointerDispatchPolicyTest {
    private val mouseJoystickKeyboard = 0x01000010 or 0x00002002 or 0x00000101

    @Test fun mouseHoverScrollAndDragNeverLookLikeJoystickAxisMotion() {
        assertFalse(CompositePointerDispatchPolicy.isPureGamepadMotion(2, mouseJoystickKeyboard, 1, 3, 0, 0f, 0f))
        assertFalse(CompositePointerDispatchPolicy.isPureGamepadMotion(7, mouseJoystickKeyboard, 1, 0, 0, 0f, 0f))
        assertFalse(CompositePointerDispatchPolicy.isPureGamepadMotion(2, mouseJoystickKeyboard, 1, 0, 1, 0f, 0f))
        assertFalse(CompositePointerDispatchPolicy.isPureGamepadMotion(2, mouseJoystickKeyboard, 1, 0, 0, 1f, 0f))
    }

    @Test fun unknownToolAxisAndHatMotionCanBeSplit() {
        assertTrue(CompositePointerDispatchPolicy.isPureGamepadMotion(2, mouseJoystickKeyboard, 1, 0, 0, 0f, 0f))
    }

    @Test fun onlyGamepadButtonEdgesWithGamepadSourceAreSplit() {
        assertTrue(CompositePointerDispatchPolicy.isPureGamepadKey(0, mouseJoystickKeyboard, true))
        assertTrue(CompositePointerDispatchPolicy.isPureGamepadKey(1, mouseJoystickKeyboard, true))
        assertFalse(CompositePointerDispatchPolicy.isPureGamepadKey(0, mouseJoystickKeyboard, false))
        assertFalse(CompositePointerDispatchPolicy.isPureGamepadKey(2, mouseJoystickKeyboard, true))
        assertFalse(CompositePointerDispatchPolicy.isPureGamepadKey(0, 0x00002002, true))
    }

    @Test fun gamepadButtonKeycodeSetDoesNotDependOnApi31Api() {
        assertTrue(CompositePointerDispatchPolicy.isGamepadButtonCode(96))   // BUTTON_A
        assertTrue(CompositePointerDispatchPolicy.isGamepadButtonCode(110))  // BUTTON_MODE
        assertTrue(CompositePointerDispatchPolicy.isGamepadButtonCode(188))  // BUTTON_1
        assertTrue(CompositePointerDispatchPolicy.isGamepadButtonCode(203))  // BUTTON_16
        assertFalse(CompositePointerDispatchPolicy.isGamepadButtonCode(95))
        assertFalse(CompositePointerDispatchPolicy.isGamepadButtonCode(111))
        assertFalse(CompositePointerDispatchPolicy.isGamepadButtonCode(187))
        assertFalse(CompositePointerDispatchPolicy.isGamepadButtonCode(204))
    }

    @Test fun dpadKeysBelongToTheGamepadRouteToo() {
        for (key in 19..23) assertTrue(CompositePointerDispatchPolicy.isGamepadKeyCode(key))
        assertTrue(CompositePointerDispatchPolicy.isPureGamepadKey(0, 0x00000201, true))
        assertTrue(CompositePointerDispatchPolicy.isPureGamepadKey(0, mouseJoystickKeyboard, true))
        assertFalse(CompositePointerDispatchPolicy.isPureGamepadKey(0, 0x00000101, true))
    }
}
