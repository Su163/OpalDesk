package io.github.lengsukq.opaldesk.ui

import android.view.MotionEvent
import androidx.compose.ui.input.pointer.PointerEventType

/** A real release is a contact transition, not merely the absence of a pressed pointer.
 * Callers still validate their own pointer identity, cardinality, ownership and target. */
internal fun confirmsChromePointerRelease(
    type: PointerEventType, pressed: Boolean, previouslyPressed: Boolean, nativeAction: Int?, flags: Int,
): Boolean = !pressed && previouslyPressed && type == PointerEventType.Release &&
    flags and MotionEvent.FLAG_CANCELED == 0 &&
    (nativeAction == null || nativeAction == MotionEvent.ACTION_UP || nativeAction == MotionEvent.ACTION_BUTTON_RELEASE)
