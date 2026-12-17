package io.github.lengsukq.opaldesk.window

import kotlin.math.roundToInt

/** Android logical dp mapped through the aspect-fit rectangle on the receiving canvas. */
internal object CastReceiverDensity {
    val allowedDpi = 80..640
    private const val BASELINE_DPI = 160
    private const val UNKNOWN_METRICS_DPI = 240

    fun forCanvas(
        encodedWidthPx: Int, encodedHeightPx: Int, canvasWidthPx: Int, canvasHeightPx: Int, receiverDensity: Float,
    ): Int {
        if (minOf(encodedWidthPx, encodedHeightPx, canvasWidthPx, canvasHeightPx) <= 0 ||
            !receiverDensity.isFinite() || receiverDensity <= 0f
        ) return UNKNOWN_METRICS_DPI
        val encodedPixelsPerDp = receiverDensity.toDouble() * maxOf(
            encodedWidthPx.toDouble() / canvasWidthPx,
            encodedHeightPx.toDouble() / canvasHeightPx,
        )
        return (encodedPixelsPerDp * BASELINE_DPI).roundToInt().coerceIn(allowedDpi)
    }

    fun floatingSpec(windowWidthPx: Int, windowHeightPx: Int, receiverDensity: Float): Triple<Int, Int, Int> {
        val layoutDensity = receiverDensity.takeIf { it.isFinite() && it > 0f } ?: 1f
        val chromePx = (40 * layoutDensity).roundToInt() + layoutDensity.roundToInt().coerceAtLeast(1)
        val canvasHeightPx = windowHeightPx - chromePx
        val aspect = windowWidthPx.coerceAtLeast(1).toDouble() / canvasHeightPx.coerceAtLeast(1)
        val longEdgePx = 1440
        fun alignShortEdge(value: Double): Int = (value.roundToInt().coerceIn(544, longEdgePx) and 7.inv())
        val (encodedW, encodedH) = if (aspect >= 1) {
            longEdgePx to alignShortEdge(longEdgePx / aspect)
        } else {
            alignShortEdge(longEdgePx * aspect) to longEdgePx
        }
        return Triple(encodedW, encodedH, forCanvas(encodedW, encodedH, windowWidthPx, canvasHeightPx, receiverDensity))
    }

    /** HELLO has already advertised the initial geometry for this connection. */
    fun resizeUpdates(
        helloWidthPx: Int, helloHeightPx: Int, helloDpi: Int,
        send: (Int, Int, Int) -> Unit,
    ): (Int, Int, Int) -> Unit {
        var previous = Triple(helloWidthPx, helloHeightPx, helloDpi)
        return { width, height, dpi ->
            val next = Triple(width, height, dpi)
            if (previous != next) {
                previous = next
                send(width, height, dpi)
            }
        }
    }

    fun wireDpi(dpi: Int): Int = if (dpi <= 0) 0 else dpi.coerceIn(allowedDpi)
}
