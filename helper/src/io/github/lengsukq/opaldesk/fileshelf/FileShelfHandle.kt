package io.github.lengsukq.opaldesk.fileshelf

import android.view.MotionEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import io.github.lengsukq.opaldesk.ui.confirmsChromePointerRelease

/** A targeted share grants another app URI access. Fail closed if the host cannot prove a native UP. */
internal fun confirmsFileShelfRelease(type: PointerEventType, pressed: Boolean, previousPressed: Boolean,
    nativeAction: Int?, flags: Int, pointerCount: Int, buttons: Int, releasedButton: Int): Boolean {
    if (pointerCount != 1 || buttons != 0 ||
        !confirmsChromePointerRelease(type, pressed, previousPressed, nativeAction, flags)) return false
    return nativeAction == MotionEvent.ACTION_UP ||
        nativeAction == MotionEvent.ACTION_BUTTON_RELEASE && releasedButton == MotionEvent.BUTTON_PRIMARY
}

/** A drop may finish only on the original primary pointer's own UP, not the previous MOVE. */
internal suspend fun PointerInputScope.trackFileShelfHandle(
    begin: (Offset) -> FileShelfDropGuard.Gesture?,
    move: (FileShelfDropGuard.Gesture, Offset) -> Unit,
    release: (FileShelfDropGuard.Gesture, Offset) -> Unit,
    cancel: (FileShelfDropGuard.Gesture) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        val mouse = down.type == PointerType.Mouse
        val initial = currentEvent.motionEvent ?: return@awaitEachGesture
        if (currentEvent.changes.size != 1 || initial.pointerCount != 1 || !down.position.x.isFinite() ||
            !down.position.y.isFinite() || initial.flags and MotionEvent.FLAG_CANCELED != 0 ||
            initial.actionMasked != MotionEvent.ACTION_DOWN || initial.buttonState and MotionEvent.BUTTON_PRIMARY.inv() != 0 ||
            mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        var gesture: FileShelfDropGuard.Gesture? = null
        try {
            while (true) {
                val event = awaitPointerEvent()
                val raw = event.motionEvent ?: break
                if (raw.flags and MotionEvent.FLAG_CANCELED != 0 || raw.pointerCount != 1 ||
                    raw.actionMasked == MotionEvent.ACTION_CANCEL || raw.buttonState and MotionEvent.BUTTON_PRIMARY.inv() != 0) break
                val change = event.changes.singleOrNull() ?: break
                if (change.id != down.id || change.isConsumed || event.type == PointerEventType.Scroll ||
                    !change.position.x.isFinite() || !change.position.y.isFinite()) break
                if (event.buttons.isSecondaryPressed || event.buttons.isTertiaryPressed || event.buttons.isBackPressed ||
                    event.buttons.isForwardPressed || mouse && change.pressed && !event.buttons.isPrimaryPressed) break
                if (!change.pressed) {
                    val claimed = gesture ?: break
                    change.consume()
                    if (!confirmsFileShelfRelease(event.type, change.pressed, change.previousPressed, raw.actionMasked,
                            raw.flags, raw.pointerCount, raw.buttonState, raw.actionButton)) break
                    release(claimed, change.position)
                    gesture = null
                    break
                }
                if (gesture == null) {
                    if ((change.position - down.position).getDistance() <= viewConfiguration.touchSlop) continue
                    gesture = begin(change.position) ?: break
                }
                change.consume()
                move(gesture, change.position)
            }
        } finally {
            gesture?.let(cancel)
        }
    }
}
