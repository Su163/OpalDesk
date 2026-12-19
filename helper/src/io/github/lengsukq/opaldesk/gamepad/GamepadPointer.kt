package io.github.lengsukq.opaldesk.gamepad

import android.view.View
import io.github.lengsukq.opaldesk.external.ExternalPointerDispatcher

/** Private synthetic cursor and gesture owner; independent of the phone trackpad and physical mouse. */
internal class GamepadPointer(private val view: () -> View?) {
    private var target: View? = null
    private val cursor = GamepadCursorOverlay()
    private var pointer: ExternalPointerDispatcher? = null
    private val resize = View.OnLayoutChangeListener { v, l, t, r, b, oldL, oldT, oldR, oldB ->
        if (r - l != oldR - oldL || b - t != oldB - oldT) {
            pointer?.hideCursor()
            pointer?.updateDefaultBounds(v.width, v.height)
            cursor.hide()
        }
    }

    val speedScale: Float get() = (target ?: view())?.width?.times(1.15f)?.coerceIn(520f, 2100f) ?: 820f

    fun move(dx: Float, dy: Float) { onTarget { it.moveCursorBy(dx, dy) } }
    fun primary(pressed: Boolean) {
        if (pressed) onTarget { it.setPrimaryButton(true) }
        else if (target === view()) pointer?.setPrimaryButton(false) else hide()
    }
    fun secondary() { onTarget { it.tapAirSecondary() } }
    fun scroll(h: Float, v: Float) { onTarget { it.scrollAtCursor(h, v) } }

    fun hide() {
        pointer?.hideCursor()
        cursor.hide()
        target?.removeOnLayoutChangeListener(resize)
        pointer = null
        target = null
    }

    private inline fun onTarget(action: (ExternalPointerDispatcher) -> Unit) {
        val current = view()?.takeIf { it.width > 0 && it.height > 0 && it.isAttachedToWindow } ?: return
        if (current !== target) {
            hide()
            val dispatcher = ExternalPointerDispatcher(current.width, current.height, { current },
                onCursorChanged = { x, y -> cursor.show(current, x, y) }, mousePrimary = true)
            dispatcher.seedCursor(current.width / 2f, current.height / 2f)
            cursor.show(current, current.width / 2f, current.height / 2f)
            current.addOnLayoutChangeListener(resize)
            target = current
            pointer = dispatcher
        }
        pointer?.let(action)
    }

}
