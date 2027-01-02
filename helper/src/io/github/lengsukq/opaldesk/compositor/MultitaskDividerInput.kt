package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import io.github.lengsukq.opaldesk.ui.confirmsChromePointerRelease
import kotlin.math.abs

/** The divider in a stacked layout is horizontal: only a predominantly vertical drag
 * claims it. Once rejected, this sequence cannot become a click or be handed to another finger. */
internal enum class MultitaskDividerIntent { WAIT, RESIZE, PASS;
    companion object {
        fun at(displacement: Offset, slop: Float, horizontalMotion: Boolean = false): MultitaskDividerIntent {
            if (!displacement.x.isFinite() || !displacement.y.isFinite()) return PASS
            val x = abs(displacement.x)
            val y = abs(displacement.y)
            return when {
                maxOf(x, y) <= slop -> WAIT
                (if (horizontalMotion) x > y else y > x) -> RESIZE
                else -> PASS
            }
        }
    }
}

internal fun acceptsMultitaskDividerContact(nativeAction: Int?, flags: Int, pointerCount: Int): Boolean =
    pointerCount == 1 && nativeAction != MotionEvent.ACTION_CANCEL && flags and MotionEvent.FLAG_CANCELED == 0

internal fun confirmsMultitaskDividerRelease(
    type: PointerEventType, pressed: Boolean, previouslyPressed: Boolean, nativeAction: Int?, flags: Int,
): Boolean = confirmsChromePointerRelease(type, pressed, previouslyPressed, nativeAction, flags)

private fun PointerEvent.isDividerContact(id: PointerId, mouse: Boolean): Boolean {
    val change = changes.singleOrNull() ?: return false
    val raw = motionEvent
    if (!acceptsMultitaskDividerContact(raw?.actionMasked, raw?.flags ?: 0, raw?.pointerCount ?: 1)) return false
    return change.id == id && !change.isConsumed && type != PointerEventType.Scroll &&
        (!mouse || ((!change.pressed || buttons.isPrimaryPressed) &&
            !buttons.isSecondaryPressed && !buttons.isTertiaryPressed && !buttons.isBackPressed && !buttons.isForwardPressed))
}

/** Own only the handle, never either application's surface. Preview is draw-only; the final
 * UP of the same primary pointer is the only path to a persisted ratio. */
internal suspend fun PointerInputScope.trackMultitaskDivider(
    input: MultitaskSplitInput, commit: (Int) -> Boolean = input::commit,
) {
    awaitEachGesture {
        val pass = PointerEventPass.Initial
        val down = awaitFirstDown(requireUnconsumed = false, pass = pass)
        val mouse = down.type == PointerType.Mouse
        if (!currentEvent.isDividerContact(down.id, mouse)) {
            currentEvent.changes.forEach { it.consume() }
            return@awaitEachGesture
        }
        val slop = if (mouse) viewConfiguration.touchSlop * .5f else viewConfiguration.touchSlop
        var owner: MultitaskSplitDrag? = null
        val horizontal = input.layout.twinDivider != null
        fun axis(p: Offset) = if (horizontal) p.x else p.y
        var previous = axis(down.position)
        try {
            while (true) {
                val event = awaitPointerEvent(pass)
                if (!event.isDividerContact(down.id, mouse)) {
                    event.changes.forEach { it.consume() }
                    break
                }
                val change = event.changes.single()
                val raw = event.motionEvent
                val released = confirmsMultitaskDividerRelease(event.type, change.pressed,
                    change.previousPressed, raw?.actionMasked, raw?.flags ?: 0)
                // A lost contact is not necessarily a release. Consume such a terminal event
                // even before claiming a resize, so it cannot toggle tools or complete a double tap.
                if (!change.pressed && !released) {
                    change.consume()
                    break
                }
                if (!change.position.x.isFinite() || !change.position.y.isFinite()) {
                    change.consume()
                    break
                }
                if (owner == null) {
                    if (!change.pressed) break // Plain taps are handled by the standard tap detector.
                    when (MultitaskDividerIntent.at(change.position - down.position, slop, horizontal)) {
                        MultitaskDividerIntent.WAIT -> continue
                        MultitaskDividerIntent.PASS -> { change.consume(); break }
                        MultitaskDividerIntent.RESIZE -> {
                            if (input.ui.memory.busy || input.ui.memory.switching || input.ui.memory.exiting) break
                            owner = input.state.beginSplit(input.layout) ?: break
                        }
                    }
                }
                val active = owner
                if (input.state.splitDrag !== active) break
                val now = axis(change.position)
                active.move(now - previous)
                previous = now
                change.consume()
                if (released) {
                    input.state.endSplit(active, commit = true)?.let(commit)
                    break
                }
            }
        } finally {
            input.state.endSplit(owner, commit = false)
        }
    }
}
