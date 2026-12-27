package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import android.view.View
import java.util.WeakHashMap

/** A chord belongs to the input root and the key's originating device until its key-up. */
internal class CanvasShortcutRoutes<K : Any> {
    private data class Chord(val device: Int, val key: Int)
    private class Entry(var action: ((Int) -> Boolean)?) {
        val claimed = mutableSetOf<Chord>()
    }

    private val roots = WeakHashMap<K, Entry>()

    fun install(root: K, handler: (Int) -> Boolean) {
        roots.getOrPut(root) { Entry(null) }.action = handler
    }

    fun remove(root: K, handler: (Int) -> Boolean) {
        val entry = roots[root] ?: return
        if (entry.action !== handler) return
        entry.action = null
        if (entry.claimed.isEmpty()) roots.remove(root)
    }

    fun event(root: K, device: Int, key: Int, down: Boolean, repeat: Boolean, eligible: Boolean): Boolean {
        val entry = roots[root] ?: return false
        val chord = Chord(device, key)
        if (!down) {
            val consumed = entry.claimed.remove(chord)
            if (entry.claimed.isEmpty() && entry.action == null) roots.remove(root)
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

    fun install(root: View, handler: (Int) -> Boolean) = routes.install(root, handler)
    fun remove(root: View, handler: (Int) -> Boolean) = routes.remove(root, handler)
    fun handle(host: View?, event: KeyEvent): Boolean {
        val root = host?.rootView ?: return false
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        val modalKey = event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE
        val supported = when (event.keyCode) {
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_0 -> true
            else -> false
        }
        return routes.event(root, event.deviceId, event.keyCode,
            event.action == KeyEvent.ACTION_DOWN, event.repeatCount != 0,
            modalKey || (supported && event.isCtrlPressed && event.isAltPressed))
    }
}
