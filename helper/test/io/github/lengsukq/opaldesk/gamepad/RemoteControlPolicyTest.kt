package io.github.lengsukq.opaldesk.gamepad

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteControlPolicyTest {
    @Test fun navigationAndSelectionAreReserved() {
        assertEquals(PadButton.UP, remoteNavigationButton(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(PadButton.RIGHT, remoteNavigationButton(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(PadButton.A, remoteNavigationButton(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(PadButton.A, remoteNavigationButton(KeyEvent.KEYCODE_NUMPAD_ENTER))
        assertEquals(PadButton.B, remoteNavigationButton(KeyEvent.KEYCODE_BACK))
        assertEquals(PadButton.B, remoteNavigationButton(KeyEvent.KEYCODE_ESCAPE))
        assertFalse(RemoteKey.entries.any { remoteNavigationButton(it.code) != null })
    }

    @Test fun systemAndOrdinaryKeyboardKeysAreNotMappedByDefault() {
        assertNull(remoteNavigationButton(KeyEvent.KEYCODE_HOME))
        assertNull(remoteNavigationButton(KeyEvent.KEYCODE_POWER))
        assertNull(remoteNavigationButton(KeyEvent.KEYCODE_A))
        assertFalse(RemoteProfile().enabled)
        assertEquals(emptyMap<RemoteKey, RemoteShortcut>(), RemoteProfile().shortcuts)
    }
}
