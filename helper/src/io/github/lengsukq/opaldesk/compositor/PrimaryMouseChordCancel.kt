package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent
import io.github.lengsukq.opaldesk.input.extractMouseButtonCode
import io.github.lengsukq.opaldesk.input.isPrimaryMouseChord

/**
 * A mouse button pressed or released during a primary contact is a chord, not a new gesture.
 * Cancel the active view contact and consume the auxiliary edge so no mapped binding runs.
 */
internal fun cancelPrimaryMouseChord(
    event: MotionEvent?,
    dispatchCancel: (MotionEvent) -> Boolean,
): Boolean {
    if (event == null) return false
    val action = event.actionMasked
    if (action != MotionEvent.ACTION_BUTTON_PRESS && action != MotionEvent.ACTION_BUTTON_RELEASE) return false
    val button = extractMouseButtonCode(event.actionButton, event.buttonState)
    if (!isPrimaryMouseChord(event.buttonState, button)) return false
    if (action == MotionEvent.ACTION_BUTTON_PRESS) {
        val cancel = MotionEvent.obtain(event)
        try {
            cancel.action = MotionEvent.ACTION_CANCEL
            dispatchCancel(cancel)
        } finally {
            cancel.recycle()
        }
    }
    return true
}
