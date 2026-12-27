package io.github.lengsukq.opaldesk.compositor

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * One critically damped spring for the whole camera. Center and log-zoom share a clock so a
 * retarget continues from the pose and velocity on screen instead of restarting a new tween.
 */
internal class CanvasCameraMotion(initial: CanvasCamera) {
    private class Axis(initial: Float, private val epsilon: Float) {
        var value = initial
            private set
        private var velocity = 0f
        var target = initial
            private set

        fun snap(next: Float) {
            value = next
            target = next
            velocity = 0f
        }

        fun retarget(next: Float) {
            target = next
        }

        fun advance(seconds: Float, rate: Float): Boolean {
            if (value == target && velocity == 0f) return false
            val error = value - target
            val slope = velocity + rate * error
            val decay = exp(-rate * seconds)
            val nextVelocity = (velocity - rate * slope * seconds) * decay
            val nextValue = target + (error + slope * seconds) * decay
            if (!nextValue.isFinite() || !nextVelocity.isFinite()) {
                snap(target)
                return false
            }
            value = nextValue
            velocity = nextVelocity
            if (abs(value - target) <= epsilon && abs(velocity) <= rate * epsilon) {
                snap(target)
                return false
            }
            return true
        }
    }

    private val centerX = Axis(initial.centerX, CENTER_EPSILON_WORLD)
    private val centerY = Axis(initial.centerY, CENTER_EPSILON_WORLD)
    private val logZoom = Axis(ln(initial.zoom.coerceAtLeast(CanvasGeometry.MIN_ZOOM)), ZOOM_LOG_EPSILON)
    var target = initial
        private set

    val pose: CanvasCamera
        get() = CanvasCamera(centerX.value, centerY.value, canvasZoomFromLog(logZoom.value))

    val isSettled: Boolean
        get() = !centerX.moving() && !centerY.moving() && !logZoom.moving()

    fun retarget(next: CanvasCamera) {
        if (!next.valid) return
        target = next
        centerX.retarget(next.centerX)
        centerY.retarget(next.centerY)
        logZoom.retarget(ln(next.zoom.coerceIn(CanvasGeometry.MIN_ZOOM, CanvasGeometry.MAX_ZOOM)))
    }

    fun snap(next: CanvasCamera) {
        if (!next.valid) return
        target = next
        centerX.snap(next.centerX)
        centerY.snap(next.centerY)
        logZoom.snap(ln(next.zoom.coerceIn(CanvasGeometry.MIN_ZOOM, CanvasGeometry.MAX_ZOOM)))
    }

    /** Returns whether any axis still needs another frame. */
    fun advance(seconds: Float, travelMs: Float): Boolean {
        val dt = seconds.coerceIn(0f, MAX_FRAME_GAP_S)
        if (dt <= 0f) return !isSettled
        val rate = SPRING_TIME_CONSTANT / (travelMs.coerceAtLeast(1f) / 1_000f)
        val movedX = centerX.advance(dt, rate)
        val movedY = centerY.advance(dt, rate)
        val movedZoom = logZoom.advance(dt, rate)
        return movedX || movedY || movedZoom || !isSettled
    }

    private fun Axis.moving() = value != target

    companion object {
        const val SPRING_TIME_CONSTANT = 6.25f
        const val MAX_FRAME_GAP_S = .08f
        const val CENTER_EPSILON_WORLD = .05f
        const val ZOOM_LOG_EPSILON = .001f
    }
}
