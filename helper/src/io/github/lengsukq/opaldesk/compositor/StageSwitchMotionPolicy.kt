package io.github.lengsukq.opaldesk.compositor

/** Workbench-only animation/readback policy. Animation never owns the window transaction. */
internal object StageSwitchMotionPolicy {
    fun enabled(speed: Int, systemScale: Float): Boolean = speed > 0 && systemScale != 0f

    // A slow optional GPU copy must not impose a visible pause before group switching.
    fun captureBudgetMs(enabled: Boolean, memoryPressure: Int): Long =
        if (enabled && memoryPressure < 2) 48L else 0L

    fun readyForHandoff(busy: Boolean, visible: Boolean, live: Boolean, rendered: Boolean): Boolean =
        !busy && visible && live && rendered
}
