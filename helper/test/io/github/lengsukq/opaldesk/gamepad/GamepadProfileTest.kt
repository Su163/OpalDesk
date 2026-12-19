package io.github.lengsukq.opaldesk.gamepad

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamepadProfileTest {
    @Test fun lockChordCannotBeRemappedOrPartiallyDelivered() {
        val custom = GamepadProfile(actions = mapOf(PadButton.L1 to PadAction.PRIMARY, PadButton.R1 to PadAction.BACK))
        assertTrue(PadButton.L1.isLockChord)
        assertTrue(PadButton.R1.isLockChord)
        assertEquals(PadAction.NONE, custom.action(PadButton.L1))
        assertEquals(PadAction.NONE, custom.action(PadButton.R1))
    }

    @Test fun pluginIsOptInAndHasDiscoverableDefaults() {
        val defaults = GamepadProfile()
        assertFalse(defaults.enabled)
        assertEquals(PadStick.LEFT, defaults.pointer)
        assertEquals(PadStick.RIGHT, defaults.scroll)
        assertEquals(PadAction.SECONDARY, defaults.action(PadButton.X))
        assertEquals(PadAction.PAUSE, defaults.action(PadButton.SELECT))
    }

    @Test fun mappingMayBeReplacedOrDisabledWithoutChangingOtherButtons() {
        val custom = GamepadProfile(actions = mapOf(PadButton.X to PadAction.NONE, PadButton.A to PadAction.ENTER))
        assertEquals(PadAction.NONE, custom.action(PadButton.X))
        assertEquals(PadAction.ENTER, custom.action(PadButton.A))
        assertEquals(PadAction.BACK, custom.action(PadButton.B))
    }

    @Test fun stickDeadZoneIsRadialAndRespectsReportedHardwareDrift() {
        val raw = PadAxes(left = PadVector(.12f, .12f), right = PadVector(.34f, 0f), leftFlat = .18f)
        assertFalse(raw.vector(PadStick.LEFT, .15f).active)
        assertTrue(raw.vector(PadStick.RIGHT, .15f).active)
        assertFalse(raw.vector(PadStick.OFF, 0f).active)
    }

    @Test fun invalidSamplesDoNotMoveAndFullDiagonalDoesNotExceedFullStraight() {
        assertFalse(PadVector(Float.NaN, 1f).shaped(.15f).active)
        assertFalse(PadVector(1f, Float.POSITIVE_INFINITY).shaped(.15f).active)
        val straight = PadVector(1f, 0f).shaped(.15f)
        val diagonal = PadVector(1f, -1f).shaped(.15f)
        assertEquals(straight.x, hypot(diagonal.x, diagonal.y), .0001f)
        assertEquals(diagonal.x, -diagonal.y, .0001f)
    }

    @Test fun lowDeflectionStaysPreciseAndTheCurveHasNoDeadZoneJump() {
        val low = PadVector(.17f, 0f).shaped(.15f).x
        val medium = PadVector(.60f, 0f).shaped(.15f).x
        assertTrue(low in 0f.. .02f)
        assertTrue(medium > low)
        assertTrue(medium < .60f)
    }
}
