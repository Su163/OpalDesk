package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasInputWheelPolicyTest {
    private val v = CanvasViewport(20f, 40f, 1620f, 940f)
    private val initial = CanvasCamera(72f, -44f, 1.25f)
    private val cursor = Offset(250f, 180f)
    private val wheel = CanvasWheelSample(0f, 1f, touchpad = false, ctrl = false, shift = false)

    private fun run(sample: CanvasWheelSample = wheel, target: CanvasWheelTarget = CanvasWheelTarget.CANVAS,
        density: Float = 1f, legacy: Boolean = false): CanvasCamera? =
        CanvasWheelPolicy.resolve(sample, target, cursor, initial, v, density, .06f, legacy)

    @Test fun plainWheelAndTwoFingerScrollStayInsideApp() {
        assertNull(run(target = CanvasWheelTarget.NATIVE_CONTENT))
        assertNull(run(wheel.copy(touchpad = true), CanvasWheelTarget.NATIVE_CONTENT))
        assertNull(run(wheel.copy(horizontal = -3f, touchpad = true), CanvasWheelTarget.NATIVE_CONTENT))
    }

    @Test fun mouseOnEmptyCanvasZoomsAboutThePointerNotTheCenter() {
        val next = run()!!
        assertTrue(next.zoom > initial.zoom)
        val anchor = CanvasGeometry.screenToWorld(cursor, initial, v)
        val after = CanvasGeometry.worldToScreen(anchor, next, v)
        assertEquals(cursor.x, after.x, .001f)
        assertEquals(cursor.y, after.y, .001f)
    }

    @Test fun trackpadOrCompanionPansInScreenDpAtAnyZoom() {
        val sample = wheel.copy(touchpad = true, horizontal = 2f, vertical = 1f)
        for (density in listOf(1f, 2f, 3f)) {
            val moved = run(sample, density = density)!!
            assertEquals(initial.zoom, moved.zoom, 0f)
            val anchor = CanvasGeometry.screenToWorld(cursor, initial, v)
            val s = CanvasGeometry.worldToScreen(anchor, moved, v)
            assertEquals(-96f, (s.x - cursor.x) / density, .002f)
            assertEquals(48f, (s.y - cursor.y) / density, .002f)
        }
    }

    @Test fun modifiedNativeAndBackdropWheelsGiveIdenticalResult() {
        for (w in listOf(wheel.copy(ctrl = true), wheel.copy(shift = true), wheel.copy(shift = true, ctrl = true))) {
            assertEquals(run(w), run(w, CanvasWheelTarget.NATIVE_CONTENT))
        }
        assertEquals(run(), run(wheel.copy(touchpad = true, ctrl = true)))
    }

    @Test fun nativeHorizontalAndFirmwareRemappedShiftWheelKeepTheirDirection() {
        val nativeAxis = run(wheel.copy(horizontal = -2f, vertical = 0f))
        val shifted = run(wheel.copy(vertical = 2f, shift = true), CanvasWheelTarget.NATIVE_CONTENT)
        assertNotNull(nativeAxis)
        assertEquals(nativeAxis, shifted)
        assertEquals(shifted, run(wheel.copy(horizontal = -2f, vertical = 0f, shift = true)))
    }

    @Test fun optionalLegacyVerticalPanDoesNotChangeApplicationInput() {
        assertEquals(run(wheel.copy(touchpad = true)), run(legacy = true))
        assertNull(run(target = CanvasWheelTarget.NATIVE_CONTENT, legacy = true))
    }

    @Test fun unsupportedDeltasAreNotConsumedOrUsedToMoveTheCamera() {
        assertNull(run(wheel.copy(vertical = 0f)))
        assertNull(run(wheel.copy(horizontal = Float.NaN)))
        assertNull(run(wheel.copy(vertical = Float.POSITIVE_INFINITY)))
        assertNull(run(wheel.copy(ctrl = true, horizontal = 2f, vertical = 0f)))
        assertNull(run(density = 0f))
        assertTrue(run(wheel.copy(vertical = 1e36f))!!.valid)
    }
}
