package io.github.lengsukq.opaldesk.compositor

import kotlin.math.abs
import kotlin.math.exp

/**
 * one critically damped stage spring. Camera axes and the 0..1 magnification share
 * the same omega, so every programmatic flight has the same pickup and settling character.
 * A gesture snaps the displayed pose and a retarget preserves velocity for interruption.
 */
internal class CanvasCameraMotion(initial: CanvasCamera) {
    private class Axis(initial: Float) {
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

        fun advance(seconds: Float): Boolean {
            if (value == target && velocity == 0f) return false
            val error = value - target
            val slope = velocity + SPRING_OMEGA * error
            val decay = exp(-SPRING_OMEGA * seconds)
            val nextVelocity = (velocity - SPRING_OMEGA * slope * seconds) * decay
            val nextValue = target + (error + slope * seconds) * decay
            if (!nextValue.isFinite() || !nextVelocity.isFinite()) {
                snap(target)
                return false
            }
            value = nextValue
            velocity = nextVelocity
            if (abs(value - target) < SETTLE_DISTANCE && abs(velocity) < SETTLE_VELOCITY) {
                snap(target)
                return false
            }
            return true
        }
    }

    private val centerX = Axis(initial.centerX)
    private val centerY = Axis(initial.centerY)
    private val magnification = Axis(initial.zoom * MAGNIFICATION)
    var target = initial
        private set

    val pose: CanvasCamera
        get() = CanvasCamera(centerX.value, centerY.value, magnification.value / MAGNIFICATION)

    val isSettled: Boolean
        get() = centerX.value == centerX.target && centerY.value == centerY.target &&
            magnification.value == magnification.target

    fun retarget(next: CanvasCamera) {
        if (!next.valid) return
        target = next
        centerX.retarget(next.centerX)
        centerY.retarget(next.centerY)
        magnification.retarget(next.zoom.coerceIn(0.0001f, CanvasGeometry.MAX_ZOOM) * MAGNIFICATION)
    }

    fun snap(next: CanvasCamera) {
        if (!next.valid) return
        target = next
        centerX.snap(next.centerX)
        centerY.snap(next.centerY)
        magnification.snap(next.zoom.coerceIn(0.0001f, CanvasGeometry.MAX_ZOOM) * MAGNIFICATION)
    }

    /** Returns whether any axis still needs another frame. */
    fun advance(seconds: Float): Boolean {
        val dt = seconds.coerceIn(0f, MAX_FRAME_GAP_S)
        if (dt <= 0f) return !isSettled
        val movedX = centerX.advance(dt)
        val movedY = centerY.advance(dt)
        val movedZoom = magnification.advance(dt)
        return movedX || movedY || movedZoom || !isSettled
    }

    companion object {
        const val SPRING_OMEGA = 26f
        const val MAX_FRAME_GAP_S = .05f
        private const val MAGNIFICATION = 1000f
        private const val SETTLE_DISTANCE = .2f
        private const val SETTLE_VELOCITY = 3f
    }
}
