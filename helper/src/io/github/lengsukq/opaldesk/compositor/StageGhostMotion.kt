package io.github.lengsukq.opaldesk.compositor

import kotlin.math.abs
import kotlin.math.exp

internal data class StageGhostPose(
    val x: Float, val y: Float, val width: Float, val height: Float, val alpha: Float,
    val rotationX: Float = 0f, val rotationY: Float = 0f,
)

/** Integrate a critically damped spring from current position and velocity on every retarget. */
internal class StageGhostMotion(initial: StageGhostPose) {
    private class Axis(var value: Float) {
        private var velocity = 0f

        fun step(target: Float, seconds: Float, stiffness: Float, decay: Float) {
            val delta = value - target
            val slope = velocity + stiffness * delta
            value = target + (delta + slope * seconds) * decay
            velocity = (velocity - stiffness * slope * seconds) * decay
        }
    }
    private val left = Axis(initial.x)
    private val top = Axis(initial.y)
    private val width = Axis(initial.width)
    private val height = Axis(initial.height)
    private val opacity = Axis(initial.alpha)
    private val rotationX = Axis(initial.rotationX)
    private val rotationY = Axis(initial.rotationY)
    val pose get() = StageGhostPose(left.value, top.value, width.value.coerceAtLeast(1f),
        height.value.coerceAtLeast(1f), opacity.value.coerceIn(0f, 1f),
        rotationX.value, rotationY.value)

    fun advance(goal: StageGhostPose, seconds: Float, travelMs: Float): StageGhostPose {
        val elapsed = seconds.coerceIn(0f, MAX_FRAME_GAP_S)
        val rate = SPRING_OMEGA
        val decay = exp(-rate * elapsed)
        left.step(goal.x, elapsed, rate, decay)
        top.step(goal.y, elapsed, rate, decay)
        width.step(goal.width, elapsed, rate, decay)
        height.step(goal.height, elapsed, rate, decay)
        val opacityRate = rate * FADE_RATE_MULTIPLIER
        opacity.step(goal.alpha, elapsed, opacityRate, exp(-opacityRate * elapsed))
        rotationX.step(goal.rotationX, elapsed, rate, decay)
        rotationY.step(goal.rotationY, elapsed, rate, decay)
        return pose
    }

    companion object {
        private const val MAX_FRAME_GAP_S = .05f
        private const val SPRING_OMEGA = 26f
        private const val FADE_RATE_MULTIPLIER = 1.45f

        fun settled(pose: StageGhostPose, goal: StageGhostPose): Boolean =
            abs(pose.x - goal.x) < 2f && abs(pose.y - goal.y) < 2f &&
                abs(pose.width - goal.width) < 2f && abs(pose.height - goal.height) < 2f &&
                abs(pose.rotationX - goal.rotationX) < .2f && abs(pose.rotationY - goal.rotationY) < .2f
    }
}
