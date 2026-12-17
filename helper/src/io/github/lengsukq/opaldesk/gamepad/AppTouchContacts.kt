package io.github.lengsukq.opaldesk.gamepad

import android.view.MotionEvent

/** Exactly one stick and one button; stable pointer IDs across the same downTime. */
internal class AppTouchContacts {
    internal data class Contact(val owner: Any, val id: Int, val point: Pair<Float, Float>)
    internal data class Packet(val action: Int, val downTime: Long, val points: List<Contact>)
    private val active = mutableListOf<Contact>()
    private var startedAt = 0L
    val isActive: Boolean get() = active.isNotEmpty()

    fun start(owner: Any, stick: Boolean, point: Pair<Float, Float>, now: Long): Packet? {
        val id = if (stick) 0 else 1
        if (active.any { it.id == id }) return null
        if (active.isEmpty()) startedAt = now
        active.add(Contact(owner, id, point))
        val action = if (active.size == 1) MotionEvent.ACTION_DOWN else
            MotionEvent.ACTION_POINTER_DOWN or (active.lastIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        return packet(action)
    }

    fun move(owner: Any, point: Pair<Float, Float>): Packet? {
        val index = active.indexOfFirst { it.owner == owner }
        if (index < 0 || active[index].point == point) return null
        active[index] = active[index].copy(point = point)
        return packet(MotionEvent.ACTION_MOVE)
    }

    fun end(owner: Any): Packet? {
        val index = active.indexOfFirst { it.owner == owner }
        if (index < 0) return null
        val action = if (active.size == 1) MotionEvent.ACTION_UP else
            MotionEvent.ACTION_POINTER_UP or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        return packet(action).also { active.removeAt(index) }
    }

    fun cancel(): Packet? = if (!isActive) null else packet(MotionEvent.ACTION_CANCEL).also { active.clear() }

    private fun packet(action: Int) = Packet(action, startedAt, active.toList())
}
