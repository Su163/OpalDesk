package io.github.lengsukq.opaldesk.settings

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.compositor.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A local window has no daemon ID. Reuse the compositor's press classifier, retaining local movement only. */
@Composable
internal fun settingsCaptionGestures(
    minimal: Boolean, coords: () -> LayoutCoordinates?, onLayout: (LayoutCoordinates) -> Unit,
    onHoldFeedback: (Boolean) -> Unit, onDrag: (Offset) -> Unit, onFill: () -> Unit, onMenu: (Offset) -> Unit,
): Modifier {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val drag by rememberUpdatedState(onDrag)
    val fill by rememberUpdatedState(onFill)
    val menu by rememberUpdatedState(onMenu)
    return Modifier.onGloballyPositioned(onLayout).pointerInput(minimal) {
        val history = MinimalHeaderTapHistory()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val secondary = currentEvent.buttons.isSecondaryPressed
            if (currentEvent.changes.size != 1 || !minimalGripContains(down.position, size) ||
                down.type == PointerType.Mouse && !secondary && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val position = { point: Offset -> coords()?.takeIf { it.isAttached }?.localToRoot(point) ?: Offset.Unspecified }
            val start = position(down.position)
            if (!start.x.isFinite() || !start.y.isFinite()) return@awaitEachGesture
            down.consume()
            var holding = false
            var completed = false
            val clock = if (minimal && !secondary) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                delay(HOLD_FEEDBACK_MS)
                holding = true
                onHoldFeedback(true)
                delay(WINDOW_SETTINGS_HOLD_MS - HOLD_FEEDBACK_MS)
                completed = true
                onHoldFeedback(false)
                menu(start)
                if (down.type != PointerType.Mouse) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            } else null
            try {
                val slop = if (down.type == PointerType.Mouse) 3.dp.toPx() else viewConfiguration.touchSlop
                val result = awaitMinimalHeaderPress(down, start, slop, secondary, position,
                    held = { holding }, completed = { completed }, onMenu = { menu(it) })
                clock?.cancel()
                onHoldFeedback(false)
                when (result) {
                    is MinimalHeaderPress.Tap -> if (history.add(result.time, result.point, viewConfiguration.touchSlop * 2)) fill()
                    is MinimalHeaderPress.Drag -> {
                        history.clear()
                        var previous = start
                        var event = result.firstMove
                        while (true) {
                            val change = event.changes.singleOrNull()?.takeIf { it.id == down.id && !it.isConsumed } ?: break
                            val point = position(change.position)
                            if (!point.x.isFinite() || !point.y.isFinite()) break
                            change.consume()
                            if (!change.pressed) break
                            drag(point - previous)
                            previous = point
                            event = awaitPointerEvent()
                        }
                    }
                    MinimalHeaderPress.Cancelled -> history.clear()
                }
            } finally {
                clock?.cancel()
                onHoldFeedback(false)
            }
        }
    }
}
