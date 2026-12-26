package io.github.lengsukq.opaldesk.external

import android.view.MotionEvent
import io.github.lengsukq.opaldesk.external.StandalonePreviewClick.Step
import org.junit.Assert.*
import org.junit.Test

class StandalonePreviewClickTest {
    private val mouse = StandalonePreviewClick()
    private fun step(action: Int, id: Int = 7, time: Long = 30L, buttons: Int = MotionEvent.BUTTON_PRIMARY,
        eligible: Boolean = true, inside: Boolean = true, touch: Boolean = false) =
        mouse.decide(action,id,time,buttons,eligible,inside,touch)

    @Test fun leftDragIsOneContactAndUpDoesNotNeedPressedButtonBit() {
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_DOWN))
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_MOVE))
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_UP,buttons = 0))
        assertFalse(mouse.held)
        assertEquals(Step.PASS,step(MotionEvent.ACTION_UP,buttons = 0))
    }

    @Test fun anotherDeviceOrGestureCannotReleaseTheCurrentHold() {
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_DOWN))
        assertEquals(Step.CONSUME,step(MotionEvent.ACTION_UP,id = 8))
        assertEquals(Step.CONSUME,step(MotionEvent.ACTION_UP,time = 20L))
        assertTrue(mouse.belongsTo(7))
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_UP))
    }

    @Test fun refusesUnownedDisplayBlackBarsOtherTouchesAndNonPrimaryButtons() {
        assertEquals(Step.PASS,step(MotionEvent.ACTION_DOWN,eligible = false))
        assertEquals(Step.PASS,step(MotionEvent.ACTION_DOWN,inside = false))
        assertEquals(Step.PASS,step(MotionEvent.ACTION_DOWN,touch = true))
        assertEquals(Step.PASS,step(MotionEvent.ACTION_DOWN,buttons = MotionEvent.BUTTON_SECONDARY))
        assertEquals(Step.PASS,step(MotionEvent.ACTION_SCROLL))
        assertFalse(mouse.held)
    }

    @Test fun dragLeavingImageOrLosingLeaseCancelsInsteadOfReleasingAsClick() {
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_DOWN))
        assertEquals(Step.CANCEL,step(MotionEvent.ACTION_MOVE,inside = false))
        assertEquals(Step.PASS,step(MotionEvent.ACTION_MOVE,inside = true))
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_DOWN))
        assertEquals(Step.CANCEL,step(MotionEvent.ACTION_UP,eligible = false))
        assertFalse(mouse.held)
    }

    @Test fun unplugOrChordCannotCompleteAgainstNewLease() {
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_DOWN))
        assertEquals(Step.CANCEL,step(MotionEvent.ACTION_MOVE,buttons = MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY))
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_DOWN))
        mouse.reset()
        assertEquals(Step.PASS,step(MotionEvent.ACTION_UP))
        assertEquals(Step.FORWARD,step(MotionEvent.ACTION_DOWN,id = 8,time = 65L))
        assertFalse(mouse.belongsTo(7))
    }
}
