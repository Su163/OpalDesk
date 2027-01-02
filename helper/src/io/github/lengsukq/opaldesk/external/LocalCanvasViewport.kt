package io.github.lengsukq.opaldesk.external

import kotlin.math.min

/** A logical renderer, not a physical mode override. A single uniform transform owns both
 * composition and Android's inverse pointer mapping. Differing panel aspects retain bars. */
internal data class LocalCanvasViewport(
    val width: Int, val height: Int, val scale: Float, val left: Float, val top: Float,
) {
    companion object {
        fun fit(width: Int, height: Int, spec: CustomResolutionSpec?): LocalCanvasViewport {
            if (width <= 0 || height <= 0 || spec == null)
                return LocalCanvasViewport(width.coerceAtLeast(0), height.coerceAtLeast(0), 1f, 0f, 0f)
            val scale = min(width.toFloat() / spec.width, height.toFloat() / spec.height)
            return LocalCanvasViewport(spec.width, spec.height, scale,
                (width - spec.width * scale) / 2f, (height - spec.height * scale) / 2f)
        }
    }
}
