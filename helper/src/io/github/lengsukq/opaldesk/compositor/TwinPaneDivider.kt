package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.MultitaskLayoutBook
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.roundToInt

internal data class TwinPaneDivider(val area: WindowRect, val axis: MultitaskSplit) {
    val boundary get() = area.left + axis.height

    companion object {
        fun create(area: WindowRect, minimumWidth: Int, density: Float, requested: Int): TwinPaneDivider? {
            val width = area.width
            val minimum = maxOf(minimumWidth, (width * .2f).roundToInt())
            if (width <= minimum * 2) return null
            val ratio = MultitaskLayoutBook.splitOrAuto(requested)
            val half = width / 2
            val target = if (ratio == 0) half else (width * (ratio / 1000.0)).roundToInt()
            return TwinPaneDivider(area, MultitaskSplit(width, minimum, half,
                target.coerceIn(minimum, width - minimum), (6 * density).roundToInt()))
        }
    }
}
