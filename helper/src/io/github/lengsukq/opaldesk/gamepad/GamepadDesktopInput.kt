package io.github.lengsukq.opaldesk.gamepad

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import io.github.lengsukq.opaldesk.input.GamepadBindingSuspension
import io.github.lengsukq.opaldesk.input.CompositePointerShunt
import io.github.lengsukq.opaldesk.input.InputLabPrefs
import io.github.lengsukq.opaldesk.input.InputLabFeature
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher

/** Only the desktop host constructs this adapter and supplies a currently owned render target. */
internal class GamepadDesktopInput(
    private val context: Context,
    private val target: () -> View?,
    private val ownsDesktop: () -> Boolean,
) : InputManager.InputDeviceListener, Choreographer.FrameCallback {
    private val manager = context.getSystemService(InputManager::class.java)
    private val frames by lazy { Choreographer.getInstance() }
    private val pointer = GamepadPointer(target)
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val hostDisplayId: Int get() = context.display?.displayId ?: Display.DEFAULT_DISPLAY
    private var grantProvider: () -> DesktopRenderGrant? = { null }
    private val remote = RemoteDesktopInput(context, target) { grantProvider() }
    private val lock = GamepadWindowLock(target, { grantProvider() },
        onBeforeChange = ::neutralize, onUnlock = ::neutralize,
        touchProfile = { if (physicalEnabled()) AppTouchProfiles.forWindow(context, it) else null })
    private fun physicalEnabled() = InputLabPrefs.active(context, InputLabFeature.PHYSICAL_GAMEPAD)
    private val onPolicyChanged = { if (!physicalEnabled()) resetPhysical() }
    private var chordMask = 0
    private var chordFired = false
    private var axesRequireNeutral = false
    private val holdChord = Runnable {
        if (chordMask == CHORD_BOTH && !paused && canRoute() && physicalEnabled() && profile == GamepadPreferences.profile.value) {
            chordFired = true
            lock.toggle()
        }
    }
    private val health = object : Runnable {
        override fun run() {
            if (!canRoute() || !physicalEnabled() || profile != GamepadPreferences.profile.value) {
                reset()
                return
            }
            if (lock.active) lock.validate()
            if (listening) handler.postDelayed(this, 120)
        }
    }

    fun withGrant(value: () -> DesktopRenderGrant?): GamepadDesktopInput = apply { grantProvider = value }
    private var profile: GamepadProfile? = null
    private var activeDevice = -1
    private var reader: GamepadAndroidAxes? = null
    private var readerSource = 0
    private var listening = false
    private var paused = false
    private var needsNeutral = true
    private var motion = PadVector()
    private var scroll = PadVector()
    private var tickPending = false
    private var lastFrame = 0L
    private var pressedMask = 0
    private var analogMask = 0
    private var digitalMask = 0

    fun motion(event: MotionEvent?): Boolean {
        if (event == null) return false
        if (CompositePointerShunt.interceptMotion(event, hostDisplayId)) return true
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.deviceId > 0) pointer.hide()
        if (event.actionMasked != MotionEvent.ACTION_MOVE || !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false
        val settings = accept(event.device) ?: return false
        if (paused) return false
        val axesReader = readerFor(event) ?: return false
        if (!lock.hasTouchProfile && !axesReader.hasAnalogMapping(settings)) return false
        val axes = axesReader.sample(event)
        motion = axes.vector(settings.pointer, settings.deadZone)
        scroll = axes.vector(settings.scroll, settings.deadZone)
        val previous = analogMask or digitalMask
        val oldMask = analogMask
        analogMask = GamepadAndroidAxes.ANALOG_BUTTONS.fold(0) { mask, button ->
            if (axesReader.analogButton(button, event, oldMask and bit(button) != 0)) mask or bit(button) else mask
        }
        axesRequireNeutral = motion.active || scroll.active || analogMask != 0
        releaseNeutralGate()
        if (lock.isPicking) return true
        if (lock.hasTouchProfile) {
            lock.touchAxes(axes, settings.deadZone, !needsNeutral)
            updateTouchEdges(previous)
            return true
        }
        if (!needsNeutral) {
            GamepadAndroidAxes.ANALOG_BUTTONS.forEach { if (settings.action(it) != PadAction.PAUSE) update(it, settings) }
            if (motion.active || scroll.active || hasAction(PadAction.PRIMARY, settings)) scheduleFrame() else cancelFrame()
        }
        return true
    }

    fun key(event: KeyEvent): Boolean {
        if (CompositePointerShunt.interceptKey(event, hostDisplayId)) return true
        if (canRoute() && remote.key(event)) return true
        val button = gamepadButton(event.keyCode) ?: return false
        val device = event.device ?: return false
        if (!event.isFromSource(InputDevice.SOURCE_GAMEPAD) && !event.isFromSource(InputDevice.SOURCE_DPAD)) return false
        val settings = accept(device) ?: return false
        val action = settings.action(button)
        if (button.isLockChord) return !paused && handleChord(button, event)
        if (lock.isPicking) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                digitalMask = digitalMask or bit(button)
                lock.pickerKey(button)
            } else if (event.action == KeyEvent.ACTION_UP) {
                digitalMask = digitalMask and bit(button).inv()
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_UP && needsNeutral) digitalMask = digitalMask and bit(button).inv()
        if (action == PadAction.PAUSE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                paused = !paused
                lock.close(notify = false)
                neutralize()
                if (paused) GamepadBindingSuspension.leave(this)
                else grantProvider()?.let { GamepadBindingSuspension.enter(this, it) }
                android.widget.Toast.makeText(
                    context,
                    if (context.resources.configuration.locales[0].language == "zh") {
                        if (paused) "手柄映射已暂停，再按一次恢复" else "手柄映射已恢复"
                    } else if (paused) "Gamepad mapping paused. Press again to resume." else "Gamepad mapping resumed.",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            return true
        }
        if (paused || (action == PadAction.NONE && !lock.hasTouchProfile)) return false
        val previous = analogMask or digitalMask
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) digitalMask = digitalMask or bit(button)
            KeyEvent.ACTION_UP -> digitalMask = digitalMask and bit(button).inv()
            else -> return false
        }
        releaseNeutralGate()
        if (lock.hasTouchProfile) updateTouchEdges(previous)
        else if (!needsNeutral) update(button, settings)
        return true
    }

    private fun updateTouchEdges(previous: Int) {
        if (needsNeutral) return
        val current = analogMask or digitalMask
        val changed = previous xor current
        PadButton.entries.forEach { button ->
            if (changed and bit(button) != 0) lock.touchButton(button, current and bit(button) != 0)
        }
    }

    /** Native touchscreen/mouse takes precedence; do not consume its Android event. */
    fun yieldTouchMapping(event: MotionEvent?) {
        if (lock.hasTouchProfile && event?.actionMasked == MotionEvent.ACTION_DOWN) lock.close()
    }

    fun reset() {
        remote.reset()
        resetPhysical()
    }

    private fun resetPhysical() {
        InputLabPrefs.unwatch(onPolicyChanged)
        lock.close(notify = false)
        neutralize()
        if (listening) {
            handler.removeCallbacks(holdChord)
            handler.removeCallbacks(health)
        }
        chordMask = 0
        chordFired = false
        GamepadBindingSuspension.leave(this)
        if (listening) manager?.unregisterInputDeviceListener(this)
        listening = false
        activeDevice = -1
        reader = null
        analogMask = 0
        digitalMask = 0
        paused = false
        needsNeutral = true
    }

    override fun onInputDeviceAdded(deviceId: Int) = Unit
    override fun onInputDeviceChanged(deviceId: Int) { if (deviceId == activeDevice) reset() }
    override fun onInputDeviceRemoved(deviceId: Int) { if (deviceId == activeDevice) reset() }

    override fun doFrame(frameTimeNanos: Long) {
        tickPending = false
        val expected = profile
        if (!canRoute() || !physicalEnabled() || expected == null || expected != GamepadPreferences.profile.value || paused) {
            reset()
            return
        }
        val elapsed = if (lastFrame != 0L) ((frameTimeNanos - lastFrame) / 1e9f).coerceIn(0f, .035f) else 1f / 60f
        lastFrame = frameTimeNanos
        val locked = lock.active
        if (locked && !lock.validate()) return
        if (lock.isPicking) return
        if (motion.active) {
            val precision = if (hasAction(PadAction.PRECISION, expected)) .26f else 1f
            val distance = pointer.speedScale * expected.speed * elapsed * precision
            val dx = motion.x * distance * if (expected.invertX) -1f else 1f
            val dy = motion.y * distance * if (expected.invertY) -1f else 1f
            if (locked) lock.move(dx, dy) else pointer.move(dx, dy)
        }
        if (scroll.active) {
            val x = scroll.x * elapsed * 22f
            val y = -scroll.y * elapsed * 22f
            if (locked) lock.scroll(x, y) else pointer.scroll(x, y)
        }
        if (motion.active || scroll.active || hasAction(PadAction.PRIMARY, expected)) scheduleFrame()
    }

    private fun accept(device: InputDevice?): GamepadProfile? {
        if (device == null || !device.isPhysicalGamepad()) return null
        val settings = GamepadPreferences.load(context)
        if (settings != profile) {
            val wasSelected = profile?.device
            reset()
            needsNeutral = wasSelected != null
            profile = settings
        }
        if (!settings.enabled || !physicalEnabled() || !canRoute() || device.descriptor != settings.device || settings.device.isBlank()) return null
        if (activeDevice != device.id) {
            if (activeDevice != -1) reset()
            activeDevice = device.id
        }
        if (!listening) {
            manager?.registerInputDeviceListener(this, handler)
            listening = true
            InputLabPrefs.watch(context, onPolicyChanged)
            handler.postDelayed(health, 120)
            if (!paused) grantProvider()?.let { GamepadBindingSuspension.enter(this, it) }
        }
        return settings
    }

    private fun readerFor(event: MotionEvent): GamepadAndroidAxes? {
        val device = event.device ?: return null
        if (reader == null || readerSource != event.source) {
            readerSource = event.source
            reader = GamepadAndroidAxes(device, event.source)
        }
        return reader
    }

    private fun update(button: PadButton, settings: GamepadProfile) {
        val bit = bit(button)
        val held = (analogMask or digitalMask) and bit != 0
        if (held == (pressedMask and bit != 0)) return
        val action = settings.action(button)
        val alreadyHeld = hasAction(action, settings)
        pressedMask = if (held) pressedMask or bit else pressedMask and bit.inv()
        when (action) {
            PadAction.PRIMARY -> if (alreadyHeld != hasAction(action, settings)) {
                if (lock.active) lock.primary(held) else pointer.primary(held)
                if (held) scheduleFrame()
            }
            PadAction.SECONDARY -> if (held && !alreadyHeld) {
                if (lock.active) lock.secondary() else pointer.secondary()
            }
            else -> if (held && !alreadyHeld) {
                if (lock.active || !executeGamepadDesktopAction(action, button, settings.launchPackages[button])) tapKey(action)
            }
        }
    }

    private fun tapKey(action: PadAction) {
        val code = when (action) {
            PadAction.BACK -> KeyEvent.KEYCODE_BACK
            PadAction.ENTER -> KeyEvent.KEYCODE_ENTER
            PadAction.ESCAPE -> KeyEvent.KEYCODE_ESCAPE
            PadAction.SPACE -> KeyEvent.KEYCODE_SPACE
            PadAction.TAB -> KeyEvent.KEYCODE_TAB
            PadAction.UP -> KeyEvent.KEYCODE_DPAD_UP
            PadAction.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
            PadAction.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
            PadAction.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
            else -> return
        }
        if (lock.active) {
            lock.key(code)
            return
        }
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0)
        if (WorkstationKeyDispatcher.forwardToFocusedWindow(down)) {
            WorkstationKeyDispatcher.forwardToFocusedWindow(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
        } else if (action == PadAction.BACK) {
            // No activity/app launch authority and no global Android Back: local overlay only.
            WorkstationKeyDispatcher.dismissActiveLocalOverlay()
        }
    }

    private fun canRoute(): Boolean = ownsDesktop() &&
        grantProvider()?.let(DesktopSessionCoordinator::isCurrent) == true && target()?.let { it.isAttachedToWindow && it.hasWindowFocus() && it.isShown } == true

    private fun handleChord(button: PadButton, event: KeyEvent): Boolean {
        val component = if (button == PadButton.L1) 1 else 2
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                val previous = chordMask
                chordMask = chordMask or component
                if (chordMask == CHORD_BOTH && previous != CHORD_BOTH && !chordFired) {
                    handler.postDelayed(holdChord, 450)
                }
            }
            KeyEvent.ACTION_UP -> {
                chordMask = chordMask and component.inv()
                handler.removeCallbacks(holdChord)
                if (chordMask == 0) chordFired = false
                releaseNeutralGate()
            }
        }
        return true // Permanently reserved while mapping is active; no constituent press leaks.
    }

    private fun neutralize() {
        needsNeutral = true
        clearOutput()
    }

    private fun releaseNeutralGate() {
        if (chordMask == 0 && !axesRequireNeutral && (analogMask or digitalMask) == 0) needsNeutral = false
    }

    private fun clearOutput() {
        cancelFrame()
        pointer.hide()
        pressedMask = 0
        motion = PadVector()
        scroll = PadVector()
    }

    private fun scheduleFrame() {
        if (tickPending) return
        tickPending = true
        frames.postFrameCallback(this)
    }

    private fun cancelFrame() {
        if (tickPending) frames.removeFrameCallback(this)
        tickPending = false
        lastFrame = 0L
    }

    private fun hasAction(action: PadAction, settings: GamepadProfile): Boolean =
        PadButton.entries.any { pressedMask and bit(it) != 0 && settings.action(it) == action }

    private fun bit(button: PadButton) = 1 shl button.ordinal

    private companion object { const val CHORD_BOTH = 3 }
}
