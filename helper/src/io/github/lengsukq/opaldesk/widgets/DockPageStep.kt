package io.github.lengsukq.opaldesk.widgets

import kotlin.math.abs

internal object DockPageStep {
    fun direction(x: Float, y: Float): Int {
        if (!x.isFinite() || !y.isFinite()) return 0
        val axis = if (abs(x) > abs(y)) x else y
        return when { axis > 0.1f -> 1; axis < -0.1f -> -1; else -> 0 }
    }
    fun next(current: Int, step: Int, count: Int): Int =
        if (count < 2) 0 else Math.floorMod(current.coerceIn(0, count - 1) + step.coerceIn(-1, 1), count)
}
