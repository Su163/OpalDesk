package io.github.lengsukq.opaldesk.compositor

import android.graphics.Matrix
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset

/** A currently visible native surface. Resolve again on UP; never send to a replaced texture. */
internal class CanvasGripSurface(val token: Any, val cropPx: Int, val send: (MotionEvent) -> Boolean)

internal class CanvasGripHit(
    val local: Offset, val width: Int, val height: Int, val inverse: CanvasInputInverse,
    val surface: CanvasGripSurface,
) {
    fun sameSurface(other: CanvasGripHit) = surface.token === other.surface.token &&
        surface.cropPx == other.surface.cropPx && width == other.width && height == other.height && inverse == other.inverse

    fun copyLocal(raw: MotionEvent): MotionEvent {
        val localEvent = MotionEvent.obtain(raw)
        val matrix = Matrix()
        matrix.setValues(floatArrayOf(inverse.xx, inverse.xy, 0f, inverse.yx, inverse.yy, 0f, 0f, 0f, 1f))
        localEvent.transform(matrix)
        // Anchor the complete transformed event (including history) to Compose's actual root hit.
        localEvent.offsetLocation(local.x - localEvent.x, local.y - localEvent.y)
        return localEvent
    }
}

internal class CanvasGripPending private constructor(
    private val start: Offset, private val original: CanvasGripHit, private val down: MotionEvent,
    private val resolve: (Offset) -> CanvasGripHit?,
) {
    companion object {
        fun capture(start: Offset, raw: MotionEvent, resolve: (Offset) -> CanvasGripHit?): CanvasGripPending? {
            if (raw.actionMasked != MotionEvent.ACTION_DOWN || raw.pointerCount != 1 || raw.source == 0 ||
                raw.flags and MotionEvent.FLAG_CANCELED != 0) return null
            val hit = resolve(start) ?: return null
            return CanvasGripPending(start, hit, hit.copyLocal(raw), resolve)
        }

        fun sameSingleTap(downTime: Long, upDownTime: Long, downEvent: Long, upEvent: Long,
            timeout: Long, deviceMatches: Boolean, pointerMatches: Boolean, sourceMatches: Boolean): Boolean =
            downTime == upDownTime && downEvent >= downTime && upEvent >= downEvent && upEvent - downEvent < timeout &&
                deviceMatches && pointerMatches && sourceMatches
    }

    fun release(at: Offset, raw: MotionEvent?, timeout: Long) {
        if (raw == null || raw.actionMasked != MotionEvent.ACTION_UP || raw.pointerCount != 1 ||
            raw.flags and MotionEvent.FLAG_CANCELED != 0 ||
            !sameSingleTap(down.downTime, raw.downTime, down.eventTime, raw.eventTime, timeout,
                down.deviceId == raw.deviceId, down.getPointerId(0) == raw.getPointerId(0),
                down.source == raw.source && down.getToolType(0) == raw.getToolType(0))) return
        val now = resolve(start) ?: return
        val end = resolve(at) ?: return
        if (!original.sameSurface(now) || !original.sameSurface(end) ||
            (original.local - now.local).getDistance() > .5f) return
        val up = end.copyLocal(raw)
        try {
            // The ordinary TextureView listener owns native vs compatibility transport, pressed
            // state, crop, and exact display/task verification. No synthesized IDs/timestamps.
            if (now.surface.send(down)) now.surface.send(up)
        } finally { up.recycle() }
    }

    fun close() = down.recycle()
}
