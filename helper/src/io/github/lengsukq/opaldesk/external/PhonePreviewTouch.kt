package io.github.lengsukq.opaldesk.external

import android.graphics.Matrix
import android.graphics.RectF
import android.view.InputDevice
import android.view.MotionEvent

/** Each instance belongs to exactly one output lease. Never synthesize relative mouse clicks. */
internal data class PhonePreviewInputSample(val motion: MotionEvent,val generation: Long,
    val mouseEpoch: Long? = null)

internal class PhonePreviewTouch(private val queue: PreviewInputQueue<PhonePreviewInputSample>,
    private val focusGeneration: () -> Long) {
    private var last: MotionEvent? = null
    val hasContact: Boolean get() = last != null
    private var lastFit: PhonePreviewGeometry? = null
    private val inverse = Matrix()

    fun handle(event: MotionEvent, fit: PhonePreviewGeometry?, mouseEpoch: Long? = null) {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) { cancel(); return }
        if (action == MotionEvent.ACTION_DOWN) cancel()
        if (action != MotionEvent.ACTION_DOWN && last == null) return
        if (last?.let { it.deviceId != event.deviceId || it.downTime != event.downTime } == true) {
            cancel(); return
        }
        if (fit == null || action !in ACTIONS || event.pointerCount !in 1..MAX_POINTERS ||
            (0 until event.pointerCount).any { !fit.contains(event.getX(it),event.getY(it)) }) {
            cancel()
            return
        }
        val mapped = MotionEvent.obtainNoHistory(event)
        if (lastFit !== fit) {
            lastFit = fit
            inverse.setRectToRect(RectF(fit.left,fit.top,fit.right,fit.bottom),
                RectF(0f,0f,fit.output.width.toFloat(),fit.output.height.toFloat()),Matrix.ScaleToFit.FILL)
        }
        mapped.transform(inverse)
        mapped.source = InputDevice.SOURCE_TOUCHSCREEN
        last?.recycle()
        last = if (action == MotionEvent.ACTION_UP) null else MotionEvent.obtainNoHistory(mapped)
        queue.offer(PhonePreviewInputSample(mapped,focusGeneration(),mouseEpoch),action == MotionEvent.ACTION_MOVE)
    }

    fun cancel() {
        val old = last ?: return
        last = null
        old.action = MotionEvent.ACTION_CANCEL
        queue.offer(PhonePreviewInputSample(old,focusGeneration()),false)
    }

    fun close() {
        last?.recycle(); last = null
        queue.close() // The daemon's STOP cancels its *accepted* pointer set, not any pending samples.
    }

    private companion object {
        const val MAX_POINTERS = 10
        val ACTIONS = setOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_UP,MotionEvent.ACTION_UP)
    }
}
