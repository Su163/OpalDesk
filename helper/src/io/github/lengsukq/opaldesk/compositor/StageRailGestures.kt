package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import android.view.MotionEvent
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
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.ui.ShortcutPressDecision
import io.github.lengsukq.opaldesk.ui.ShortcutPressPolicy
import io.github.lengsukq.opaldesk.ui.confirmsChromePointerRelease
import kotlin.math.abs

/** Reject the transparent corners of a turned image, but keep the whole tile tappable.
 * Invert the actual Compose transform at DOWN only. Clipping still belongs to the scroll viewport. */
internal fun LayoutCoordinates.stagePreviewAt(point: Offset): StageArtHit? {
    if (!isAttached) return null
    val local = localPositionOf(findRootCoordinates(), point)
    if (!(local.x >= 0f && local.x < size.width && local.y >= 0f && local.y < size.height)) return null
    val visible = boundsInRoot()
    if (!visible.contains(point)) return null
    val centre = Offset(size.width * .5f, size.height * .5f)
    // Rotation is about the centre. Recover the touched texel's flat root position
    // so the carry can compensate the foreshortening as the preview opens.
    return StageArtHit(visible, localToRoot(centre) + (local - centre))
}

/** Only the visible preview at DOWN owns a drag. Never promote a swipe crossing into it later. */
internal class StageTilePress(
    private val down: Offset, preview: Rect?, touchSlop: Float, private val mouse: Boolean, mouseSlop: Float,
    private val edge: StageRailPosition? = null,
) {
    val ownsPreview = preview?.contains(down) == true
    private val slop = if (mouse) minOf(touchSlop, mouseSlop) else touchSlop

    fun classify(point: Offset, pressed: Boolean, consumed: Boolean, multiple: Boolean,
        held: Boolean = false): ShortcutPressDecision {
        val delta = point - down
        val distance = delta.getDistance()
        // Long press unlocks along-rail reordering, but cannot turn the caption into a drag handle.
        val reorder = held && ownsPreview
        if (edge != null && !mouse && pressed && distance >= slop && distance > 0 && !reorder && !canClaimTouch(delta, edge)) {
            // Yield to rail scrolling before Foundation's Main pass; never promote this gesture later.
            return ShortcutPressDecision.CANCEL
        }
        val result = ShortcutPressPolicy.classify(pressed, consumed, distance, slop, ownsPreview, multiple)
        // Foundation claims an axis-aligned swipe on the exact slop boundary. Do not lose
        // the preview's first drag event to its scroll parent when a MOVE lands on that pixel.
        return if (result == ShortcutPressDecision.WAIT && ownsPreview && distance >= slop && distance > 0f)
            ShortcutPressDecision.DRAG else result
    }
    private fun canClaimTouch(delta: Offset, edge: StageRailPosition): Boolean {
        val inward = when (edge) {
            StageRailPosition.TOP -> delta.y
            StageRailPosition.BOTTOM -> -delta.y
            StageRailPosition.LEFT -> delta.x
            StageRailPosition.RIGHT -> -delta.x
            StageRailPosition.AUTO -> return false
        }
        val along = if (edge == StageRailPosition.TOP || edge == StageRailPosition.BOTTOM) delta.x else delta.y
        return ownsPreview && inward > abs(along)
    }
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
    if (inward) {
        // The enclosing surface also includes the Dock and bars. Only the active work area
        // offers a merge, even if the pointer was last hovering a valid destination.
        val area = rail.workArea ?: return null
        val local = point - canvas.topLeft
        return StageRailDrop.Merge.takeIf { local.x >= area.left && local.x < area.right &&
            local.y >= area.top && local.y < area.bottom }
    }
    if (!bounds.contains(point)) return null
    val target = targets.entries.firstOrNull { (id, area) ->
        id != sourceId && id != StageTaskGroups.NEW_GROUP_TARGET && area.contains(point) && eligible(id)
    } ?: return null
    return StageRailDrop.Reorder(target.key)
}

internal enum class StageMousePress { PRIMARY, MENU, REJECT }

/** The gesture owns the primary mouse button only. A release of an auxiliary button
 * cannot become UP merely because Compose marked the pointer no longer pressed. */
internal object StageMouseButtons {
    fun start(mask: Int, action: Int?, actionButton: Int): StageMousePress {
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_BUTTON_RELEASE ||
            action == MotionEvent.ACTION_BUTTON_PRESS && actionButton != mask) return StageMousePress.REJECT
        return when (mask) {
            MotionEvent.BUTTON_PRIMARY -> StageMousePress.PRIMARY
            MotionEvent.BUTTON_SECONDARY -> StageMousePress.MENU
            else -> StageMousePress.REJECT
        }
    }

    fun continues(mask: Int, pressed: Boolean, action: Int?, actionButton: Int): Boolean {
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP &&
            actionButton != 0 && actionButton != MotionEvent.BUTTON_PRIMARY) return false
        if (action == MotionEvent.ACTION_BUTTON_RELEASE) return actionButton == MotionEvent.BUTTON_PRIMARY && mask == 0
        if (action == MotionEvent.ACTION_BUTTON_PRESS && actionButton != MotionEvent.BUTTON_PRIMARY) return false
        return mask == if (pressed) MotionEvent.BUTTON_PRIMARY else 0
    }
}

/** Native buttonState includes extra hardware buttons; Compose is the fallback for synthetic input. */
private fun PointerEvent.stageMouseMask(): Int = motionEvent?.buttonState ?: run {
    var mask = 0
    if (buttons.isPrimaryPressed) mask = mask or MotionEvent.BUTTON_PRIMARY
    if (buttons.isSecondaryPressed) mask = mask or MotionEvent.BUTTON_SECONDARY
    if (buttons.isTertiaryPressed) mask = mask or MotionEvent.BUTTON_TERTIARY
    if (buttons.isBackPressed) mask = mask or MotionEvent.BUTTON_BACK
    if (buttons.isForwardPressed) mask = mask or MotionEvent.BUTTON_FORWARD
    mask
}

internal fun confirmsStageRelease(
    type: PointerEventType, pressed: Boolean, previouslyPressed: Boolean, nativeAction: Int?, flags: Int,
): Boolean = confirmsChromePointerRelease(type, pressed, previouslyPressed, nativeAction, flags)

/**
 * One recognizer per tile. Before a preview drag is claimed, the scrollable parent gets
 * every MOVE; in particular even a cross-axis flick on the caption cannot reorder an app.
 */
@Composable
internal fun Modifier.stageTileGesture(
    id: Int, enabled: Boolean, editable: Boolean, edge: StageRailPosition, activeId: Int, slotRevision: Long?,
    canvas: Rect, scroll: ScrollState, carry: StageRailCarryState,
    origin: () -> Offset, pickupAt: (Offset) -> StageRailGrab?, onTap: () -> Unit, onMenu: (Offset) -> Unit,
    onStart: (StageRailGrab, Offset) -> Boolean, onDrag: (StageRailGrab, Offset) -> Unit,
    onDrop: (StageRailGrab, Offset) -> Unit, onCancel: (StageRailGrab) -> Unit,
    onMove: (Int) -> Unit, onBrowse: (Boolean) -> Unit,
): Modifier {
    if (!enabled) return this
    val canEdit by rememberUpdatedState(editable)
    val tap by rememberUpdatedState(onTap)
    val menu by rememberUpdatedState(onMenu)
    val pickup by rememberUpdatedState(pickupAt)
    val begin by rememberUpdatedState(onStart)
    val cancel by rememberUpdatedState(onCancel)
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    val move by rememberUpdatedState(onMove)
    val browse by rememberUpdatedState(onBrowse)
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (key.keyCode == KeyEvent.KEYCODE_ESCAPE && carry.draggingId == id) {
            if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) carry.current?.let { cancel(it.grab) }
            return@onPreviewKeyEvent true
        }
        val editor = key.keyCode == KeyEvent.KEYCODE_MENU || key.keyCode == KeyEvent.KEYCODE_F10 && key.isShiftPressed
        val activate = key.keyCode == KeyEvent.KEYCODE_ENTER || key.keyCode == KeyEvent.KEYCODE_SPACE ||
            key.keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        val horizontal = edge == StageRailPosition.TOP || edge == StageRailPosition.BOTTOM
        val direction = if (!key.isAltPressed) 0 else when (key.keyCode) {
            if (horizontal) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_UP -> -1
            if (horizontal) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN -> 1
            else -> 0
        }
        if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
            if (editor && canEdit) menu(origin()) else if (activate) tap() else if (direction != 0 && canEdit) move(direction)
        }
        activate || canEdit && (editor || direction != 0)
    }.pointerInput(id, edge, activeId, slotRevision, canvas, scroll, carry.epoch) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            if (scroll.isScrollInProgress || currentEvent.changes.size != 1) return@awaitEachGesture
            val buttons = currentEvent.buttons
            val start = origin() + down.position
            val mouse = down.type == PointerType.Mouse
            if (mouse) {
                val native = currentEvent.motionEvent
                when (StageMouseButtons.start(currentEvent.stageMouseMask(), native?.actionMasked, native?.actionButton ?: 0)) {
                    StageMousePress.REJECT -> return@awaitEachGesture
                    StageMousePress.MENU -> {
                        if (canEdit) { down.consume(); menu(start) }
                        return@awaitEachGesture
                    }
                    StageMousePress.PRIMARY -> Unit
                }
            } else {
                if (buttons.isSecondaryPressed && !canEdit) return@awaitEachGesture
                if (buttons.isSecondaryPressed) {
                    down.consume()
                    menu(start)
                    return@awaitEachGesture
                }
                if (buttons.isTertiaryPressed || buttons.isBackPressed || buttons.isForwardPressed) return@awaitEachGesture
            }
            val epochAtDown = carry.epoch
            val grab = if (canEdit) pickup(start) else null
            val press = StageTilePress(start, grab?.art?.visibleBounds, viewConfiguration.touchSlop,
                down.type == PointerType.Mouse, 4.dp.toPx(), edge)
            val initialScroll = scroll.value
            var moving = false
            var browsing = false
            val touch = !mouse
            val horizontal = edge == StageRailPosition.TOP || edge == StageRailPosition.BOTTOM
            fun along(delta: Offset) = if (horizontal) delta.x else delta.y
            fun across(delta: Offset) = if (horizontal) delta.y else delta.x
            val longPressMs = viewConfiguration.longPressTimeoutMillis
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val raw = event.motionEvent
                    if (carry.epoch != epochAtDown || raw != null && (raw.actionMasked == MotionEvent.ACTION_CANCEL ||
                        raw.flags and MotionEvent.FLAG_CANCELED != 0 || raw.pointerCount != 1)) break
                    val change = event.changes.singleOrNull() ?: break
                    if (mouse && !StageMouseButtons.continues(event.stageMouseMask(), change.pressed,
                            raw?.actionMasked, raw?.actionButton ?: 0)) break
                    if (change.id != down.id || change.isConsumed || event.type == PointerEventType.Scroll ||
                        !browsing && (scroll.isScrollInProgress || scroll.value != initialScroll)) break
                    val point = origin() + change.position
                    if (!point.x.isFinite() || !point.y.isFinite()) break
                    val released = confirmsStageRelease(event.type, change.pressed, change.previousPressed,
                        raw?.actionMasked, raw?.flags ?: 0)
                    if (browsing) {
                        change.consume()
                        if (!change.pressed) break
                        scroll.dispatchRawDelta(-along(change.position - change.previousPosition))
                        continue
                    }
                    if (moving) {
                        if (!canEdit || grab == null || carry.draggingId != id) break
                        change.consume()
                        if (change.pressed) drag(grab, point)
                        else {
                            if (released) drop(grab, point)
                            break
                        }
                        continue
                    }

                    val held = canEdit && touch && change.uptimeMillis - down.uptimeMillis >= longPressMs

                    // Turn a preview-origin along-axis touch into scroll, never a group edit.
                    // Caption/background scrolling and hardware wheel events retain native handling.
                    val delta = point - start
                    if (!held && touch && press.ownsPreview && change.pressed && scroll.maxValue > 0 &&
                        abs(along(delta)) >= viewConfiguration.touchSlop && abs(along(delta)) >= abs(across(delta))) {
                        browsing = true
                        browse(true)
                        change.consume()
                        val consumedSlop = viewConfiguration.touchSlop * kotlin.math.sign(along(delta))
                        scroll.dispatchRawDelta(consumedSlop - along(delta))
                        continue
                    }
                    when (press.classify(point, change.pressed, false, false, held)) {
                        ShortcutPressDecision.DRAG -> {
                            if (!canEdit || grab == null || !begin(grab, point)) break
                            change.consume()
                            moving = true
                            drag(grab, point)
                        }
                        ShortcutPressDecision.TAP -> {
                            change.consume()
                            if (released) {
                                if (held) menu(point) else tap()
                            }
                            break
                        }
                        ShortcutPressDecision.CANCEL -> break
                        ShortcutPressDecision.WAIT -> {
                            if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
                        }
                    }
                }
            } finally {
                if (browsing) browse(false)
                if (moving && grab != null) cancel(grab)
            }
        }
    }
}
