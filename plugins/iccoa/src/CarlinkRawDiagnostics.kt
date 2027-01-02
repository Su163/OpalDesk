package io.github.lengsukq.opaldesk.extensions.iccoa

import kotlin.math.hypot

/** Privacy-preserving counts; only the current gesture's origin lives transiently in memory. */
internal class CarlinkRawDiagnostics {
    private data class Press(val x: Int, val y: Int, val at: Long, var distance: Double = 0.0)
    private var press: Press? = null
    private var samples = 0
    private var rx = 0
    private var ry = 0
    private var vx = 0
    private var vy = 0
    private var clipped = 0
    private var short = 0
    private var moved = 0
    private var changed = false

    private fun bump(value: Int) = (value+1).coerceAtMost(999999)

    fun accept(wire: CarlinkWireTouch, video: IccoaVideoConfig, now: Long) {
        val event = wire.points
        val sourceWidth = wire.sourceWidth.takeIf { it > 0 } ?: video.width
        val sourceHeight = wire.sourceHeight.takeIf { it > 0 } ?: video.height
        fun sample(x: Int, y: Int) {
            samples = bump(samples)
            if (x >= sourceWidth) rx = bump(rx)
            if (y >= sourceHeight) ry = bump(ry)
            if (x >= video.width) vx = bump(vx)
            if (y >= video.height) vy = bump(vy)
            if (x >= sourceWidth || y >= sourceHeight) clipped = bump(clipped)
        }
        sample(event.x,event.y)
        if (event.x2 >= 0) sample(event.x2,event.y2)
        changed = true
        if (event.x2 >= 0 || event.action !in 0..2) {
            cancelGesture()
            return
        }
        if (event.action == 0) {
            press = Press(event.x,event.y,now)
            return
        }
        val start = press ?: return
        // Legacy declared-basis displacement without clamp, in encoded pixel units.
        val dx = (event.x-start.x).toDouble()*video.width/sourceWidth
        val dy = (event.y-start.y).toDouble()*video.height/sourceHeight
        start.distance = maxOf(start.distance,hypot(dx,dy))
        if (event.action == 1) {
            if (now-start.at in 0L..100_000_000L) {
                short = bump(short)
                if (start.distance > 20.0) moved = bump(moved)
            }
            cancelGesture()
        }
    }

    fun cancelGesture() { press = null }

    fun summary(): String? {
        if (!changed) return null
        changed = false
        return "iccoa_raw n$samples rx$rx ry$ry vx$vx vy$vy clip$clipped short$short moved$moved"
    }
}
