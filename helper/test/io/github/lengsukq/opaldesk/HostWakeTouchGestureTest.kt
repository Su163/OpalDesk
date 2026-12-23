package io.github.lengsukq.opaldesk

import android.view.Display
import android.view.InputDevice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostWakeTouchGestureTest {
    @Test fun builtInFingerAndPenCanStillWakeThePhone() {
        assertTrue(HostWakeTouchGesture.accepts(Display.DEFAULT_DISPLAY, InputDevice.SOURCE_TOUCHSCREEN, false, false))
        assertTrue(HostWakeTouchGesture.accepts(Display.DEFAULT_DISPLAY, InputDevice.SOURCE_STYLUS, false, false))
    }

    @Test fun aRoutedExternalTouchDoesNotBecomeAPhoneGestureJustBecauseItReachedDisplayZero() {
        assertFalse(HostWakeTouchGesture.accepts(0, InputDevice.SOURCE_TOUCHSCREEN, true, false))
        assertFalse(HostWakeTouchGesture.accepts(0, InputDevice.SOURCE_TOUCHSCREEN, false, true))
        assertFalse(HostWakeTouchGesture.accepts(0, InputDevice.SOURCE_MOUSE, false, false))
        assertFalse(HostWakeTouchGesture.accepts(4, InputDevice.SOURCE_TOUCHSCREEN, false, false))
        assertFalse(HostWakeTouchGesture.accepts(null, InputDevice.SOURCE_TOUCHSCREEN, false, false))
    }
}
