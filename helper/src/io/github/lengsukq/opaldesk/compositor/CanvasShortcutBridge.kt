package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import android.view.View
import java.util.WeakHashMap

/** A chord belongs to the input root and the key's originating device until its key-up. */
internal class CanvasShortcutRoutes<K : Any> {
    private data class Chord(val device: Int, val key: Int)
    private class PendingBack(val downTime: Long, val key: Int, var completed: Boolean = false)
    private class Entry(var action: ((Int) -> Boolean)?, var modalOpen: (() -> Boolean)? = null) {
        val claimed = mutableSetOf<Chord>()
        val backs = mutableMapOf<Int, PendingBack>()
    }

    private val roots = WeakHashMap<K, Entry>()

    fun install(root: K, handler: (Int) -> Boolean) = install(root, handler) { false }

    fun install(root: K, handler: (Int) -> Boolean, modalOpen: () -> Boolean) {
        val entry = roots.getOrPut(root) { Entry(null) }
        entry.action = handler
        entry.modalOpen = modalOpen
    }

    fun remove(root: K, handler: (Int) -> Boolean) {
        val entry = roots[root] ?: return
        if (entry.action !== handler) return
        entry.action = null
        entry.modalOpen = null
        removeIfIdle(root, entry)
    }

    private fun removeIfIdle(root: K, entry: Entry) {
        if (entry.action == null && entry.claimed.isEmpty() && entry.backs.isEmpty()) roots.remove(root)
    }

    /**
     * Android predictive Back calls the Window callback before delivering a canceled KEY_UP.
     * Keep the overlay/focus in place until commit instead of dismissing on KEY_DOWN.
     */
    fun backKey(root: K, device: Int, downTime: Long, key: Int, down: Boolean, repeat: Boolean, canceled: Boolean): Boolean {
        val entry = roots[root] ?: return false
        val pending = entry.backs[device]
        if (down) {
            if (repeat) return pending?.downTime == downTime
            entry.backs.remove(device)
            if (entry.modalOpen?.invoke() != true) {
                removeIfIdle(root, entry)
                return false
            }
            entry.backs[device] = PendingBack(downTime, key)
            return true
        }
        if (pending?.downTime != downTime) return false
        entry.backs.remove(device)
        if (!canceled && !pending.completed && entry.modalOpen?.invoke() == true) entry.action?.invoke(pending.key)
        removeIfIdle(root, entry)
        return true
    }

    /** Also supports committed system gestures without a KeyEvent; no timer suppresses a later Back. */
    fun systemBack(root: K, key: Int): Boolean {
        val entry = roots[root] ?: return false
        val pending = entry.backs.values
        // A callback may be duplicated before the canceled KEY_UP drains the claim.
        // Never forward a second Back to the live app while the same root owns that tail.
        if (pending.isNotEmpty()) {
            val shouldCommit = pending.any { !it.completed }
            pending.forEach { it.completed = true }
            if (shouldCommit && entry.modalOpen?.invoke() == true) entry.action?.invoke(key)
            return true
        }
        return entry.modalOpen?.invoke() == true && entry.action?.invoke(key) == true
    }

    fun event(root: K, device: Int, key: Int, down: Boolean, repeat: Boolean, eligible: Boolean): Boolean {
        val entry = roots[root] ?: return false
        val chord = Chord(device, key)
        if (!down) {
            val consumed = entry.claimed.remove(chord)
            removeIfIdle(root, entry)
            return consumed
        }
        if (repeat) return chord in entry.claimed
        entry.claimed.remove(chord)
        if (!eligible || entry.action?.invoke(key) != true) return false
        entry.claimed.add(chord)
        return true
    }
}

internal object CanvasShortcutBridge {
    private val routes = CanvasShortcutRoutes<View>()

    fun install(root: View, handler: (Int) -> Boolean, modalOpen: () -> Boolean) = routes.install(root, handler, modalOpen)
    fun remove(root: View, handler: (Int) -> Boolean) = routes.remove(root, handler)
    fun systemBack(host: View?): Boolean = host?.rootView?.let { routes.systemBack(it, KeyEvent.KEYCODE_BACK) } == true

    fun handle(host: View?, event: KeyEvent): Boolean {
        val root = host?.rootView ?: return false
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            return routes.backKey(root, event.deviceId, event.downTime, event.keyCode,
                event.action == KeyEvent.ACTION_DOWN, event.repeatCount != 0, event.isCanceled)
        }
        val modalKey = event.keyCode == KeyEvent.KEYCODE_ESCAPE
        val supported = when (event.keyCode) {
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_0 -> true
            else -> false
        }
        return routes.event(root, event.deviceId, event.keyCode,
            event.action == KeyEvent.ACTION_DOWN, event.repeatCount != 0,
            modalKey || (supported && event.isCtrlPressed && event.isAltPressed))
    }
}
