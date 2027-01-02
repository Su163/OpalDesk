package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject
import kotlin.math.roundToInt

/** Unscaled receiver coordinates; the optional host calibration decides the basis before clipping. */
internal data class CarlinkWireTouch(val points: CarTouch, val sourceWidth: Int, val sourceHeight: Int) {
    fun toVideo(video: IccoaVideoConfig): CarTouch {
        val width = sourceWidth.takeIf { it > 0 } ?: video.width
        val height = sourceHeight.takeIf { it > 0 } ?: video.height
        fun scale(value: Int, source: Int, target: Int) =
            if (value < 0) -1 else (value.toLong() * target / source).toInt().coerceIn(0,target-1)
        return points.copy(x=scale(points.x,width,video.width), y=scale(points.y,height,video.height),
            x2=scale(points.x2,width,video.width), y2=scale(points.y2,height,video.height))
    }

    companion object {
        const val LIMIT = 8192

        fun parse(event: JSONObject, action: Int, count: Int, width: Int, height: Int): CarlinkWireTouch? {
            if (count !in 1..2 || width !in 0..LIMIT || height !in 0..LIMIT) return null
            val kind = action and 255
            val index = action ushr 8 and 255
            if (kind !in setOf(0,1,2,3,5,6)) return null
            if (kind in setOf(5,6)) {
                if (count != 2 || index >= count) return null
            } else if (index != 0) return null
            fun coordinate(name: String): Int? {
                val n = event.optDouble(name,Double.NaN)
                if (!n.isFinite() || n < 0.0 || n >= LIMIT) return null
                return n.roundToInt().takeIf { it in 0 until LIMIT }
            }
            val points = CarTouch(kind,coordinate("x0") ?: return null,coordinate("y0") ?: return null,
                if (count == 2) coordinate("x1") ?: return null else -1,
                if (count == 2) coordinate("y1") ?: return null else -1,index)
            return CarlinkWireTouch(points,width,height)
        }
    }
}
