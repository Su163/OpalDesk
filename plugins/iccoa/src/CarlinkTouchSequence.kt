package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject

/** Track raw contacts and a stable declared coordinate basis. Only an explicit UP can finish a tap. */
internal class CarlinkTouchSequence {
    private var last: CarlinkWireTouch? = null

    fun reset() { last = null }

    /** Legacy normalized result remains available for older adapter tests. */
    fun next(event: JSONObject, video: IccoaVideoConfig): CarTouch? = nextRaw(event,video)?.toVideo(video)

    fun nextRaw(event: JSONObject, video: IccoaVideoConfig): CarlinkWireTouch? {
        val prior = last
        last = null
        val action = event.optInt("action", -1)
        if (action !in 0..0xffff) return null
        val count = if (event.has("count")) event.optInt("count", -1) else 1
        if (count !in 0..2) return null
        if (action == 1 && count in 0..1 && prior != null && prior.points.x2 < 0) {
            // Some senders report remaining contacts, or clear the released contact slot.
            val missing = !event.has("x0") && !event.has("y0")
            val x = event.optDouble("x0", Double.NaN)
            val y = event.optDouble("y0", Double.NaN)
            if (count == 0 || missing || (x == 0.0 && y == 0.0) || (x == -1.0 && y == -1.0))
                return prior.copy(points=prior.points.copy(action=1,index=0))
        }
        val width = event.optInt("width",if (event.has("width")) -1 else 0)
        val height = event.optInt("height",if (event.has("height")) -1 else 0)
        if (width !in 0..CarlinkWireTouch.LIMIT || height !in 0..CarlinkWireTouch.LIMIT) return null
        val previous = prior.takeUnless { action == 0 }
        val effectiveWidth = basis(width,previous?.sourceWidth,video.width) ?: return null
        val effectiveHeight = basis(height,previous?.sourceHeight,video.height) ?: return null
        val wire = CarlinkWireTouch.parse(event,action,count,effectiveWidth,effectiveHeight) ?: return null
        val t = wire.points
        val two = t.x2 >= 0
        last = when (t.action) {
            0 -> if (!two) wire else return null
            1 -> if (prior != null && prior.points.x2 < 0 && !two) null else return null
            2 -> if (prior != null && (prior.points.x2 >= 0) == two) wire else return null
            3 -> return null // Caller cancels using the actual set of active pointers.
            5 -> if (prior != null && prior.points.x2 < 0 && two) wire else return null
            6 -> {
                if (prior == null || prior.points.x2 < 0 || !two) return null
                val remaining = if (t.index == 0) CarTouch(2,t.x2,t.y2,-1,-1,0)
                    else CarTouch(2,t.x,t.y,-1,-1,0)
                wire.copy(points=remaining)
            }
            else -> return null
        }
        return wire
    }

    /** Omitted fields inherit during a gesture. A conflicting explicit basis ends that gesture. */
    private fun basis(declared: Int, previous: Int?, negotiated: Int): Int? {
        if (previous == null) return declared
        if (declared == 0 || declared == (previous.takeIf { it > 0 } ?: negotiated)) return previous
        return null
    }
}

internal fun CarTouch.pressureFor(pointer: Int): Float =
    if (action == 1 || action == 3 || (action == 6 && index == pointer)) 0f else 1f
