package io.github.lengsukq.opaldesk.compositor

import java.util.WeakHashMap

/** UI-thread routes. Removing one window cannot uninstall a newer registration or affect another display. */
internal class CanvasInputOwners<K : Any, H : Any>(
    private val claimedStream: (H) -> CanvasTouchStream? = { null },
) {
    private val active = WeakHashMap<K, H>()
    private val interrupted = WeakHashMap<K, MutableMap<Int, Long>>()

    operator fun get(owner: K): H? = active[owner]

    fun install(owner: K, handler: H) {
        active.put(owner, handler)?.takeUnless { it === handler }?.let { retire(owner, it) }
    }

    fun remove(owner: K, handler: H) {
        if (active[owner] !== handler) return
        retire(owner, handler)
        active.remove(owner)
    }

    private fun retire(owner: K, handler: H) {
        val claimed = claimedStream(handler) ?: return
        interrupted.getOrPut(owner) { mutableMapOf() }[claimed.deviceId] = claimed.downTime
    }

    /** Drain the final MOVE/UP of an already-canceled native target; a fresh DOWN is never swallowed. */
    fun drain(owner: K, deviceId: Int, downTime: Long, down: Boolean, terminal: Boolean): Boolean {
        val devices = interrupted[owner] ?: return false
        val interruptedDown = devices[deviceId] ?: return false
        val matches = !down && interruptedDown == downTime
        if (down || (matches && terminal)) {
            devices.remove(deviceId)
            if (devices.isEmpty()) interrupted.remove(owner)
        }
        return matches
    }
}
