package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.ui.ShortcutPressDecision
import io.github.lengsukq.opaldesk.ui.ShortcutPressPolicy

/** Only the visible preview at DOWN owns a drag. Never promote a swipe crossing into it later. */
internal class StageTilePress(
    private val down: Offset, preview: Rect?, touchSlop: Float, mouse: Boolean, mouseSlop: Float,
) {
    private val canDrag = preview?.contains(down) == true
    private val slop = if (mouse) minOf(touchSlop, mouseSlop) else touchSlop

    fun classify(point: Offset, pressed: Boolean, consumed: Boolean, multiple: Boolean) =
        ShortcutPressPolicy.classify(pressed, consumed, (point - down).getDistance(), slop, canDrag, multiple)
}

internal sealed interface StageRailDrop {
    data object Merge : StageRailDrop
    data class Reorder(val targetId: Int) : StageRailDrop
}

/** Positions and hit areas are all in root pixels, even on a padded external display. */
internal fun stageRailDrop(
    sourceId: Int, point: Offset, canvas: Rect, rail: StageRailPlan, bounds: Rect, margin: Float,
    targets: Map<Int, Rect>, groups: StageTaskGroups,
): StageRailDrop? {
    fun eligible(id: Int) = id != groups.activeId && groups.groups.any { it.id == id && it.hasMembers }
    if (!canvas.contains(point) || bounds.isEmpty || !eligible(sourceId)) return null
    val inward = when {
        rail.bottom -> point.y < bounds.top - margin
        rail.horizontal -> point.y > bounds.bottom + margin
        rail.right -> point.x < bounds.left - margin
        else -> point.x > bounds.right + margin
    }
    if (inward) return StageRailDrop.Merge
    if (!bounds.contains(point)) return null
    val target = targets.entries.firstOrNull { (id, area) ->
        id != sourceId && id != StageTaskGroups.NEW_GROUP_TARGET && area.contains(point) && eligible(id)
    } ?: return null
    return StageRailDrop.Reorder(target.key)
}

/**
 * One recognizer per tile. Before a preview drag is claimed, the scrollable parent gets
 * every MOVE; in particular even a cross-axis flick on the caption cannot reorder an app.
 */
@Composable
internal fun Modifier.stageTileGesture(
    id: Int, enabled: Boolean, edge: StageRailPosition, activeId: Int, canvas: Rect, scroll: ScrollState,
    origin: () -> Offset, preview: () -> Rect?, onTap: () -> Unit, onMenu: (Offset) -> Unit,
    onDrag: (Offset?) -> Unit, onDrop: (Offset) -> Unit,
): Modifier {
    if (!enabled) return this
    val tap by rememberUpdatedState(onTap)
    val menu by rememberUpdatedState(onMenu)
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        val editor = key.keyCode == KeyEvent.KEYCODE_MENU || key.keyCode == KeyEvent.KEYCODE_F10 && key.isShiftPressed
        val activate = key.keyCode == KeyEvent.KEYCODE_ENTER || key.keyCode == KeyEvent.KEYCODE_SPACE ||
            key.keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
            if (editor) menu(origin()) else if (activate) tap()
        }
        editor || activate
    }.pointerInput(id, edge, activeId, canvas, scroll) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            if (scroll.isScrollInProgress || currentEvent.changes.size != 1) return@awaitEachGesture
            val buttons = currentEvent.buttons
            val start = origin() + down.position
            if (buttons.isSecondaryPressed) {
                down.consume()
                menu(start)
                return@awaitEachGesture
            }
            if (buttons.isTertiaryPressed || buttons.isBackPressed || buttons.isForwardPressed) return@awaitEachGesture
            val press = StageTilePress(start, preview(), viewConfiguration.touchSlop, down.type == PointerType.Mouse, 4.dp.toPx())
            val initialScroll = scroll.value
            var point = start
            val decision = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: return@withTimeoutOrNull ShortcutPressDecision.CANCEL
                    if (event.type == PointerEventType.Scroll || scroll.isScrollInProgress || scroll.value != initialScroll)
                        return@withTimeoutOrNull ShortcutPressDecision.CANCEL
                    point = origin() + change.position
                    val next = press.classify(point, change.pressed, change.isConsumed, event.changes.size != 1)
                    if (next != ShortcutPressDecision.WAIT) {
                        if (next == ShortcutPressDecision.DRAG || next == ShortcutPressDecision.TAP) change.consume()
                        return@withTimeoutOrNull next
                    }
                    // Foundation can claim the same move after this child in the Main pass.
                    if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed })
                        return@withTimeoutOrNull ShortcutPressDecision.CANCEL
                }
                @Suppress("UNREACHABLE_CODE")
                ShortcutPressDecision.CANCEL
            }
            when (decision) {
                ShortcutPressDecision.TAP -> tap()
                null -> {
                    val held = currentEvent.changes.singleOrNull() ?: return@awaitEachGesture
                    if (held.id == down.id && held.pressed && !scroll.isScrollInProgress && scroll.value == initialScroll) {
                        held.consume()
                        menu(point)
                    }
                }
                ShortcutPressDecision.DRAG -> try {
                    drag(point)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed || event.type == PointerEventType.Scroll ||
                            scroll.isScrollInProgress || scroll.value != initialScroll) break
                        point = origin() + change.position
                        change.consume()
                        if (!change.pressed) {
                            if (event.type == PointerEventType.Release) drop(point)
                            break
                        }
                        drag(point)
                    }
                } finally {
                    // Pointer cancellation, edge rotation or removing a source must retire its ghost.
                    drag(null)
                }
                else -> Unit
            }
        }
    }
}
