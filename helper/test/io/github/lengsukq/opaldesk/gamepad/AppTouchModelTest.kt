package io.github.lengsukq.opaldesk.gamepad

import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import org.junit.Assert.*
import org.junit.Test

class AppTouchModelTest {
    @Test fun sameAppInClonedProfileHasDifferentIdentity() {
        assertNotEquals(AppProfileKey.format("com.example.game", 0), AppProfileKey.format("com.example.game", 999))
    }

    @Test fun normalizedAxesRespectZoneAndWindowBoundaries() {
        val point = TouchZone(.95f, .05f, .15f)
        assertEquals(.95f to .05f, point.point())
        assertEquals(1f to 0f, point.point(PadVector(1f, -1f)))
        assertFalse(TouchZone(Float.NaN, .4f).valid())
        assertFalse(TouchZone(.4f, .4f, .51f).valid())
    }

    @Test fun profilesAreDisabledByDefaultAndDoNotSendTouches() {
        assertFalse(AppTouchProfile().enabled)
        assertTrue(AppTouchProfile().buttons.isEmpty())
        assertNull(AppTouchProfile().stickZone)
    }
}
