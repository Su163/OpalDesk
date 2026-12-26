package io.github.lengsukq.opaldesk.external

import android.view.MotionEvent

/**
 * One physical left button may borrow the preview's absolute touch channel. Android still owns
 * the mouse and keyboard; never translate a different device, secondary button or wheel.
 */
internal class StandalonePreviewClick {
    enum class Step { PASS, CONSUME, FORWARD, CANCEL }

    private var device = -1
    private var downTime = 0L
    val held get() = device > 0

    fun reset() {
        device = -1
        downTime = 0L
    }

    fun belongsTo(id: Int) = held && device == id

    fun decide(action: Int, id: Int, started: Long, buttons: Int, eligible: Boolean,
        withinImage: Boolean, otherTouchHeld: Boolean): Step {
        if (!held) {
            if (action != MotionEvent.ACTION_DOWN || !eligible || id <= 0 || !withinImage ||
                buttons != MotionEvent.BUTTON_PRIMARY || otherTouchHeld) return Step.PASS
            device = id
            downTime = started
            return Step.FORWARD
        }
        if (id != device || started != downTime) return Step.CONSUME
        if (!eligible || !withinImage ||
            action == MotionEvent.ACTION_CANCEL ||
            buttons and MotionEvent.BUTTON_PRIMARY.inv() != 0 ||
            (action == MotionEvent.ACTION_MOVE && buttons != MotionEvent.BUTTON_PRIMARY)) {
            reset()
            return Step.CANCEL
        }
        if (action == MotionEvent.ACTION_UP) {
            reset()
            return Step.FORWARD
        }
        return if (action == MotionEvent.ACTION_MOVE) Step.FORWARD else Step.CONSUME
    }
}
