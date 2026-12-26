package io.github.lengsukq.opaldesk.external

import kotlin.math.min
import kotlin.math.roundToInt

/** Coordinates in the *applied output*, never phone DP, a draft preset, or TV panel overscan. */
internal data class PhoneOutputSize(val width: Int, val height: Int) {
    /** Cap local memory/bandwidth, never the real output or the coordinate space. */
    fun localBuffer(): PhoneOutputSize {
        val longest = maxOf(width, height)
        if (longest <= MAX_LOCAL_EDGE) return this
        val scale = MAX_LOCAL_EDGE.toDouble() / longest
        return PhoneOutputSize((width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1))
    }

    private companion object { const val MAX_LOCAL_EDGE = 1920 }
}

internal data class PhoneOutputFrame(val size: PhoneOutputSize, val rotation: Int)

internal class PhonePreviewGeometry private constructor(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val output: PhoneOutputSize,
) {
    val scaleX get() = output.width / (right - left)
    val scaleY get() = output.height / (bottom - top)
    fun contains(x: Float, y: Float): Boolean =
        x.isFinite() && y.isFinite() && x >= left && y >= top && x < right && y < bottom

    companion object {
        /** Fit the whole stream; the black bars are outside both the image and the input viewport. */
        fun fit(viewWidth: Int, viewHeight: Int, output: PhoneOutputSize?): PhonePreviewGeometry? {
            if (output == null || output.width < 2 || output.height < 2 || viewWidth < 1 || viewHeight < 1) return null
            val scale = min(viewWidth.toDouble() / output.width, viewHeight.toDouble() / output.height)
            val w = output.width * scale
            val h = output.height * scale
            val x = (viewWidth - w) / 2.0
            val y = (viewHeight - h) / 2.0
            return PhonePreviewGeometry(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), output)
        }
    }
}
