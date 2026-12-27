package io.github.lengsukq.opaldesk.compositor

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Stage perspective constants and projection geometry. */
internal object StagePerspective {
    const val SIDE_YAW_DEGREES = 28f
    const val HORIZONTAL_PITCH_DEGREES = 34f
    const val SIDE_EDGE_RATIO = 11f / 12f
    const val HORIZONTAL_EDGE_RATIO = .84f

    fun edgeRatio(angleDegrees: Float, maxDegrees: Float, edgeRatioAtMax: Float): Float {
        val progress = (abs(angleDegrees) / maxDegrees.coerceAtLeast(.01f)).coerceIn(0f, 1f)
        return 1f - (1f - edgeRatioAtMax) * progress
    }

    /**
     * Keeps the screen-plane projected size at `cos(angle) * edgeRatio` while preserving the
     * same horizon. At zero angle Compose's finite default is preferable to division by zero.
     */
    fun cameraDistance(axis: Float, angleDegrees: Float, maxDegrees: Float, edgeRatioAtMax: Float): Float {
        val angle = abs(angleDegrees).coerceAtMost(maxDegrees)
        val ratio = edgeRatio(angle, maxDegrees, edgeRatioAtMax)
        val fallback = axis * 6f
        if (axis <= 0f || angle < .001f || 1f - ratio < .0001f) return fallback
        val radians = Math.toRadians(angle.toDouble())
        return (axis * sin(radians) * ratio / (1f - ratio)).toFloat()
    }

    fun projectedEdge(axis: Float, angleDegrees: Float, maxDegrees: Float, edgeRatioAtMax: Float): Float {
        val angle = abs(angleDegrees).coerceAtMost(maxDegrees)
        val ratio = edgeRatio(angle, maxDegrees, edgeRatioAtMax)
        return axis * cos(Math.toRadians(angle.toDouble())).toFloat() * ratio
    }
}
