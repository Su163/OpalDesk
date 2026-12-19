package io.github.lengsukq.opaldesk.gamepad

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.compositor.FixedBufferTextureView
import io.github.lengsukq.opaldesk.compositor.LiveWindowPreviewRegistry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.injectNativeWindowMotionOneway

internal data class PadWindowIdentity(val id: Int, val display: Int, val task: Int, val unique: String) {
    fun matches(window: CompositorWindow): Boolean = window.isLive && window.taskVerified &&
        window.windowId == id && window.displayId == display && window.taskId == task &&
        unique.isNotBlank() && window.displayUniqueId == unique
}

private fun CompositorWindow.padIdentity() = PadWindowIdentity(windowId, displayId, taskId, displayUniqueId)

internal class GamepadWindowLock(
    private val anchor: () -> View?,
    private val grantProvider: () -> DesktopRenderGrant?,
    private val onBeforeChange: () -> Unit,
    private val onUnlock: () -> Unit,
    private val touchProfile: (CompositorWindow) -> AppTouchProfile? = { null },
) {
    private class Capture(
        val grant: DesktopRenderGrant,
        val id: PadWindowIdentity,
        val texture: FixedBufferTextureView,
        val label: String,
        val appKey: String,
        val touch: AppTouchProfile?,
    ) {
        var x = texture.width / 2f
        var y = texture.height / 2f
        var downTime = 0L
        var sawFocus = false
        val contacts = AppTouchContacts()
        var touchStickReady = false
        var layoutListener: View.OnLayoutChangeListener? = null
        val initialWidth = texture.width
        val initialHeight = texture.height
        val initialCropTop = texture.lastAppliedCropPx
    }

    private val cursor = GamepadCursorOverlay()
    @Volatile private var capture: Capture? = null
    private var picker = false
    private var pickerChoices = emptyList<Capture>()
    private var pickerIndex = 0
    private var pickerRows = emptyList<TextView>()
    val isPicking: Boolean get() = picker
    private var popup: PopupWindow? = null

    val hasTouchProfile: Boolean get() = capture?.touch != null

    val active: Boolean get() = capture != null || picker

    fun toggle() {
        if (active) {
            close()
            return
        }
        val owner = grantProvider()?.takeIf(DesktopSessionCoordinator::isCurrent) ?: return
        val view = anchor() ?: return
        val choices = BridgeClient.sceneFlow.value.visibleWindows.mapNotNull { window ->
            val texture = textureFor(window, owner, view) ?: return@mapNotNull null
            Capture(owner, window.padIdentity(), texture, window.title.ifBlank { window.pkg }, window.appKey,
                touchProfile(window)).apply {
                sawFocus = window.focused
            }
        }
        if (choices.isEmpty()) {
            announce(view, "没有可锁定的已打开窗口", "No available window to lock")
            return
        }
        onBeforeChange()
        picker = true
        pickerChoices = choices
        pickerIndex = 0
        showPicker(view, choices)
    }

    fun close(notify: Boolean = true) {
        if (!active) return
        val previous = capture
        capture = null
        picker = false
        pickerChoices = emptyList()
        pickerRows = emptyList()
        // The fresh window supplies the Binder's expected display size and exact task identity.
        // Retain the original view transform and contact signature: if display size changed,
        // the daemon recognizes this rejected terminal as that same contact and cancels it.
        if (previous != null) {
            previous.layoutListener?.let(previous.texture::removeOnLayoutChangeListener)
            val touchCancel = previous.contacts.cancel()
            matchingWindow(previous, true)?.let {
                if (touchCancel != null) sendTouch(previous, it, touchCancel)
                else if (previous.downTime != 0L) send(previous, it, MotionEvent.ACTION_CANCEL)
            }
        }
        cursor.hide()
        popup?.dismiss()
        popup = null
        if (notify) onUnlock()
    }

    /** Called before every action, and once per frame even while an idle lock is visible. */
    fun validate(): Boolean {
        if (picker) {
            if (grantProvider()?.let(DesktopSessionCoordinator::isCurrent) == true) return true
            close()
            return false
        }
        val locked = capture ?: return false
        val window = matchingWindow(locked, false)
        if (window == null) {
            close()
            return false
        }
        locked.sawFocus = locked.sawFocus || window.focused
        return true
    }

    fun move(dx: Float, dy: Float) = withTarget { lock, window ->
        val nextX = (lock.x + dx).coerceIn(0f, (lock.texture.width - 1).toFloat())
        val nextY = (lock.y + dy).coerceIn(0f, (lock.texture.height - 1).toFloat())
        if (nextX != lock.x || nextY != lock.y) {
            lock.x = nextX
            lock.y = nextY
            cursor.show(lock.texture, nextX, nextY)
            send(lock, window, if (lock.downTime == 0L) MotionEvent.ACTION_HOVER_MOVE else MotionEvent.ACTION_MOVE)
        }
    }

    fun primary(pressed: Boolean) = withTarget { lock, window ->
        if (pressed && lock.downTime == 0L) {
            lock.downTime = SystemClock.uptimeMillis()
            send(lock, window, MotionEvent.ACTION_DOWN)
        } else if (!pressed && lock.downTime != 0L) {
            send(lock, window, MotionEvent.ACTION_UP)
            lock.downTime = 0L
        }
    }

    fun secondary() = withTarget { lock, window ->
        if (lock.downTime != 0L) return@withTarget
        lock.downTime = SystemClock.uptimeMillis()
        send(lock, window, MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_SECONDARY)
        send(lock, window, MotionEvent.ACTION_UP, MotionEvent.BUTTON_SECONDARY)
        lock.downTime = 0L
    }

    fun scroll(horizontal: Float, vertical: Float) = withTarget { lock, window ->
        send(lock, window, MotionEvent.ACTION_SCROLL, horizontal = horizontal, vertical = vertical)
    }

    fun key(code: Int) = withTarget { _, window ->
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            BridgeClient.injectGuardedWindowKeyAsync(window, action, code, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0)
        }
    }

    fun touchButton(button: PadButton, held: Boolean) = withTarget { lock, window ->
        val binding = lock.touch?.buttons?.get(button) ?: return@withTarget
        if (!held) {
            lock.contacts.end(button)?.let { sendTouch(lock, window, it) }
        } else {
            val down = lock.contacts.start(button, false, binding.zone.point(), SystemClock.uptimeMillis()) ?: return@withTarget
            sendTouch(lock, window, down)
            if (binding.kind == TouchZoneKind.TAP) lock.contacts.end(button)?.let { sendTouch(lock, window, it) }
        }
    }

    fun touchAxes(axes: PadAxes, deadZone: Float, ready: Boolean) = withTarget { lock, window ->
        val profile = lock.touch ?: return@withTarget
        val zone = profile.stickZone ?: return@withTarget
        val vector = axes.vector(profile.stick, deadZone)
        if (!vector.active) {
            lock.touchStickReady = true
            lock.contacts.end(STICK_OWNER)?.let { sendTouch(lock, window, it) }
        } else if (ready && lock.touchStickReady) {
            lock.contacts.start(STICK_OWNER, true, zone.point(), SystemClock.uptimeMillis())?.let { sendTouch(lock, window, it) }
            lock.contacts.move(STICK_OWNER, zone.point(vector))?.let { sendTouch(lock, window, it) }
        }
    }

    private fun sendTouch(lock: Capture, window: CompositorWindow, packet: AppTouchContacts.Packet) {
        val fingers = packet.points.map { point ->
            MotionEvent.PointerProperties().apply { id = point.id; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }.toTypedArray()
        val masked = packet.action and MotionEvent.ACTION_MASK
        val indices = packet.action shr MotionEvent.ACTION_POINTER_INDEX_SHIFT
        val coords = packet.points.mapIndexed { index, contact ->
            MotionEvent.PointerCoords().apply {
                x = contact.point.first * (lock.initialWidth - 1)
                y = contact.point.second * (lock.initialHeight - 1)
                pressure = if (masked == MotionEvent.ACTION_CANCEL || masked == MotionEvent.ACTION_UP ||
                    (masked == MotionEvent.ACTION_POINTER_UP && indices == index)) 0f else 1f
            }
        }.toTypedArray()
        val event = MotionEvent.obtain(packet.downTime, SystemClock.uptimeMillis(), packet.action, fingers.size,
            fingers, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            BridgeClient.injectNativeWindowMotionOneway(window, event, lock.initialWidth, lock.initialHeight,
                lock.initialCropTop, expectedGrant = lock.grant, requireFocused = true,
                stillAllowed = { capture === lock && touchProfile(window) == lock.touch })
        } finally {
            event.recycle()
        }
    }

    private inline fun withTarget(action: (Capture, CompositorWindow) -> Unit) {
        if (!validate()) return
        val current = capture ?: return
        val window = matchingWindow(current, false) ?: return
        action(current, window)
    }

    private fun matchingWindow(lock: Capture, cancellation: Boolean): CompositorWindow? {
        // Check reference identity, not just generation: the daemon binder can also be replaced.
        if (grantProvider() !== lock.grant || !DesktopSessionCoordinator.isCurrent(lock.grant)) return null
        val scene = BridgeClient.sceneFlow.value
        val window = scene.windows.firstOrNull(lock.id::matches) ?: return null
        if (window.appKey != lock.appKey) return null
        if (cancellation) return window
        if (lock.touch != null && (scene.focusedWindow?.windowId != window.windowId ||
                touchProfile(window) != lock.touch)) return null
        if (window.isMinimized || window !in scene.visibleWindows || (lock.sawFocus &&
                scene.focusedWindow?.windowId != window.windowId)) return null
        val view = anchor() ?: return null
        if (textureFor(window, lock.grant, view) !== lock.texture ||
            lock.texture.width != lock.initialWidth || lock.texture.height != lock.initialHeight ||
            lock.texture.lastAppliedCropPx != lock.initialCropTop) return null
        return window
    }

    private fun textureFor(window: CompositorWindow, grant: DesktopRenderGrant, view: View): FixedBufferTextureView? {
        if (!window.padIdentity().matches(window) || window.isMinimized) return null
        return LiveWindowPreviewRegistry.gamepadTexture(window.windowId, grant.generation)?.takeIf { texture ->
            texture.width > 1 && texture.height > 1 && texture.windowToken == view.windowToken &&
                generateSequence(texture.parent) { it.parent }.any { it === view }
        }
    }

    private fun send(
        lock: Capture,
        window: CompositorWindow,
        action: Int,
        button: Int = MotionEvent.BUTTON_PRIMARY,
        horizontal: Float = 0f,
        vertical: Float = 0f,
    ) {
        val property = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val point = MotionEvent.PointerCoords().apply {
            x = lock.x.coerceIn(0f, (lock.initialWidth - 1).toFloat())
            y = lock.y.coerceIn(0f, (lock.initialHeight - 1).toFloat())
            pressure = if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) 1f else 0f
            setAxisValue(MotionEvent.AXIS_HSCROLL, horizontal)
            setAxisValue(MotionEvent.AXIS_VSCROLL, vertical)
        }
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(lock.downTime.takeIf { it > 0L } ?: now, now, action, 1,
            arrayOf(property), arrayOf(point), 0, if (point.pressure > 0f) button else 0,
            1f, 1f, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, InputDevice.SOURCE_MOUSE, 0)
        try {
            BridgeClient.injectNativeWindowMotionOneway(
                window, event, lock.initialWidth, lock.initialHeight, lock.initialCropTop,
                expectedGrant = lock.grant,
            )
        } finally {
            event.recycle()
        }
    }

    private fun showPicker(view: View, choices: List<Capture>) {
        val zh = isZh(view)
        val panel = panel(view)
        panel.addView(row(view, if (zh) "手柄 · 选择要锁定的窗口" else "Gamepad · Choose a window"))
        pickerRows = choices.mapIndexed { index, candidate ->
            row(view, candidate.label) {
                pickerIndex = index
                choose()
            }.also(panel::addView)
        }
        highlightSelection()
        panel.addView(row(view, if (zh) "取消" else "Cancel") { close() })
        show(view, panel)
    }

    fun pickerKey(button: PadButton) {
        if (!picker) return
        when (button) {
            PadButton.UP, PadButton.DOWN -> {
                val delta = if (button == PadButton.UP) -1 else 1
                pickerIndex = (pickerIndex + delta).coerceIn(0, pickerChoices.lastIndex)
                highlightSelection()
            }
            PadButton.A -> choose()
            PadButton.B -> close()
            else -> Unit
        }
    }

    private fun choose() {
        val candidate = pickerChoices.getOrNull(pickerIndex)
        val view = anchor()
        if (!picker || candidate == null || view == null || matchingWindow(candidate, false) == null) {
            close()
            return
        }
        picker = false
        capture = candidate
        pickerChoices = emptyList()
        pickerRows = emptyList()
        if (candidate.touch == null) {
            cursor.show(candidate.texture, candidate.x, candidate.y)
        } else {
            candidate.layoutListener = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, previousRight, ob ->
                if (capture === candidate && (r - l != previousRight - ol || b - t != ob - ot)) close()
            }.also(candidate.texture::addOnLayoutChangeListener)
        }
        popup?.dismiss()
        showLocked(view, candidate.label, candidate.touch != null)
    }

    private fun highlightSelection() {
        pickerRows.forEachIndexed { index, row ->
            row.setBackgroundColor(if (index == pickerIndex) Color.rgb(54, 69, 95) else Color.TRANSPARENT)
        }
    }

    private fun showLocked(view: View, title: String, touch: Boolean) {
        val zh = isZh(view)
        val panel = panel(view)
        val tag = if (touch) if (zh) " · 触点映射" else " · Touch mapping" else ""
        panel.addView(row(view, (if (zh) "手柄已锁定： " else "Gamepad locked: ") + title + tag))
        panel.addView(row(view, if (zh) "解除锁定 · 或长按 LB + RB" else "Unlock · or hold LB + RB") { close() })
        show(view, panel)
    }

    private fun show(view: View, content: LinearLayout) {
        val scroller = ScrollView(view.context).apply { addView(content) }
        popup = PopupWindow(scroller, minOf(view.width - view.dp(32), view.dp(290)).coerceAtLeast(1),
            ViewGroup.LayoutParams.WRAP_CONTENT, false).also {
            it.elevation = view.dp(10).toFloat()
            it.isOutsideTouchable = false
            it.showAtLocation(view, Gravity.TOP or Gravity.END, view.dp(16), view.dp(30))
        }
    }

    private fun panel(view: View) = LinearLayout(view.context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(view.dp(14), view.dp(8), view.dp(14), view.dp(8))
        background = GradientDrawable().apply {
            cornerRadius = view.dp(18).toFloat()
            setColor(Color.rgb(28, 35, 50))
        }
    }

    private fun row(view: View, label: String, onClick: (() -> Unit)? = null) = TextView(view.context).apply {
        text = label
        textSize = 14f
        setTextColor(if (onClick == null) Color.WHITE else Color.rgb(183, 222, 255))
        minHeight = view.dp(44)
        gravity = Gravity.CENTER_VERTICAL
        if (onClick != null) setOnClickListener { onClick() }
    }

    private fun isZh(view: View) = view.resources.configuration.locales[0].language == "zh"
    private fun announce(view: View, zh: String, en: String) {
        android.widget.Toast.makeText(view.context, if (isZh(view)) zh else en, android.widget.Toast.LENGTH_SHORT).show()
        view.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
    }

    private companion object { val STICK_OWNER = Any() }

    private fun View.dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
