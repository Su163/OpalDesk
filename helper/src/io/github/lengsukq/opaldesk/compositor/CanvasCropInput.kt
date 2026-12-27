package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.prefs.SavedCanvasCrop

/** An editor stroke belongs to this surface until the last pointer is up, even after a pinch. */
internal suspend fun PointerInputScope.editCanvasCrop(
    content: () -> Rect,
    read: () -> CanvasCropDraft,
    publish: (CanvasCropDraft) -> Unit,
    getRatio: () -> Float,
    shouldSnap: () -> Boolean,
    grabCamera: () -> Unit,
) {
    val handleRadius = 22.dp.toPx()
    val snapRadius = 5.dp.toPx()
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        grabCamera()
        // Camera is stationary and tile geometry is latched for the duration of this stroke.
        val tile = content()
        if (tile.width <= 0f || tile.height <= 0f) return@awaitEachGesture
        val before = read()
        val start = before.pose.sourceAt(tile.normalizedPoint(down.position))
        val width = tile.width * before.pose.scale
        val height = tile.height * before.pose.scale
        val handle = CanvasCropGeometry.hit(before.selection, start.x, start.y,
            handleRadius / width, handleRadius / height)
        val onImage = canStartCropStroke(tile, down.position, start, handle, handleRadius)
        val ratio = getRatio()
        val snap = shouldSnap()
        var moved = false
        var hadPair = false
        var pair: Pair<PointerId, PointerId>? = null
        var pinch: CanvasCropPinch? = null
        var completed = false

        fun oneFinger(position: Offset) {
            if (!onImage || hadPair) return
            if (!moved && (position - down.position).getDistance() < touchSlop) return
            moved = true
            val end = before.pose.sourceAt(tile.normalizedPoint(position))
            val candidate = CanvasCropGeometry.drag(before.selection, handle, start.x.coerceIn(0f, 1f),
                start.y.coerceIn(0f, 1f), end.x.coerceIn(0f, 1f), end.y.coerceIn(0f, 1f), ratio)
            val aligned = if (snap) snapDraggedCrop(candidate, handle, snapRadius / width,
                snapRadius / height, ratio, start) else candidate
            publish(before.withSelection(aligned))
        }

        try {
            while (true) {
                val event = awaitPointerEvent()
                if (event.motionEvent?.actionMasked == MotionEvent.ACTION_CANCEL || event.changes.any { it.isConsumed }) break
                val pressed = event.changes.filter { it.pressed }
                if (onImage && pair != null && pressed.size < 2) {
                    // Include a coalesced endpoint from POINTER_UP before releasing the pinch.
                    val ids = pair
                    val a = event.changes.firstOrNull { it.id == ids.first }
                    val b = event.changes.firstOrNull { it.id == ids.second }
                    if (a != null && b != null && event.motionEvent?.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                        pinch?.update(tile.normalizedPoint((a.position + b.position) * .5f),
                            (a.position - b.position).getDistance())?.let(publish)
                    }
                    pinch = null
                    pair = null
                }
                when {
                    pressed.isEmpty() -> {
                        val nativeUp = event.motionEvent?.actionMasked
                        completed = (nativeUp == MotionEvent.ACTION_UP || nativeUp == MotionEvent.ACTION_BUTTON_RELEASE ||
                            (nativeUp == null && event.type == PointerEventType.Release))
                        if (completed) event.changes.firstOrNull { it.id == down.id }?.let { oneFinger(it.position) }
                        event.changes.forEach { it.consume() }
                        break
                    }
                    pressed.size == 2 && onImage -> {
                        hadPair = true
                        val a = pressed[0]
                        val b = pressed[1]
                        val midpoint = tile.normalizedPoint((a.position + b.position) * .5f)
                        val span = (a.position - b.position).getDistance()
                        val samePair = pair?.let { (x, y) ->
                            (a.id == x && b.id == y) || (a.id == y && b.id == x)
                        } ?: false
                        if (!samePair && span >= touchSlop) {
                            pair = Pair(a.id, b.id)
                            pinch = CanvasCropPinch(read(), midpoint, span)
                        }
                        if (samePair && span >= 1f) pinch?.update(midpoint, span)?.let(publish)
                    }
                    pressed.size > 2 -> {
                        hadPair = true
                        pair = null
                        pinch = null
                    }
                    pressed.size == 1 -> oneFinger(pressed.single().position)
                }
                event.changes.forEach { it.consume() }
            }
        } finally {
            // On cancel, leave the draft exactly where it was before this stroke; never apply.
            if (!completed && read() != before) publish(before)
        }
    }
}

private fun Rect.normalizedPoint(point: Offset) = Offset((point.x - left) / width, (point.y - top) / height)

/** Enlarged native handles stay grabbable, but a letterbox or exposed matte cannot start a new frame. */
internal fun canStartCropStroke(tile: Rect, point: Offset, source: Offset, handle: Int, radius: Float): Boolean {
    if (!tile.inflate(radius).contains(point)) return false
    if (handle != CanvasCropGeometry.DRAW) return true
    return tile.contains(point) && source.x in 0f..1f && source.y in 0f..1f
}
