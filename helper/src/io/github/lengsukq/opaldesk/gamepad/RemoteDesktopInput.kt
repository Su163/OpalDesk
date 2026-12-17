package io.github.lengsukq.opaldesk.gamepad

import io.github.lengsukq.opaldesk.input.InputLabPrefs
import io.github.lengsukq.opaldesk.input.InputLabFeature
import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.input.DesktopShortcutApp
import io.github.lengsukq.opaldesk.input.InputBindingAction
import io.github.lengsukq.opaldesk.input.LocalInputBindingExecutor
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher

internal enum class RemoteKey(val code: Int, val zh: String, val en: String) {
    MENU(KeyEvent.KEYCODE_MENU, "菜单", "Menu"),
    PLAY(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "播放／暂停", "Play / pause"),
    RED(KeyEvent.KEYCODE_PROG_RED, "红键", "Red"),
    GREEN(KeyEvent.KEYCODE_PROG_GREEN, "绿键", "Green"),
    YELLOW(KeyEvent.KEYCODE_PROG_YELLOW, "黄键", "Yellow"),
    BLUE(KeyEvent.KEYCODE_PROG_BLUE, "蓝键", "Blue"),
}

internal data class RemoteShortcut(val action: InputBindingAction, val pkg: String? = null)
internal data class RemoteProfile(
    val device: String = "",
    val enabled: Boolean = false,
    val shortcuts: Map<RemoteKey, RemoteShortcut> = emptyMap(),
)

internal object RemoteControlPreferences {
    private const val STORE = "opal_remote_control"
    private var cached: RemoteProfile? = null

    fun load(context: Context): RemoteProfile = cached ?: read(context).also { cached = it }

    private fun read(context: Context): RemoteProfile {
        val prefs = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val device = prefs.getString("device", null).orEmpty()
        val mappings = RemoteKey.entries.mapNotNull { key ->
            val id = "$device:${key.name}"
            val action = InputBindingAction.fromId(prefs.getString(id, null)) ?: return@mapNotNull null
            val pkg = DesktopShortcutApp.parse(prefs.getString("$id.pkg", null))?.pkg
            if (action == InputBindingAction.LAUNCH_APP && pkg == null) return@mapNotNull null
            key to RemoteShortcut(action, pkg)
        }.toMap()
        return RemoteProfile(device, prefs.getBoolean("enabled", false), mappings)
    }

    fun select(context: Context, device: String): RemoteProfile {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putString("device", device)
            .putBoolean("enabled", false).apply()
        return read(context).also { cached = it }
    }

    fun save(context: Context, profile: RemoteProfile) {
        val editor = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit()
            .putString("device", profile.device).putBoolean("enabled", profile.enabled)
        RemoteKey.entries.forEach { key ->
            val id = "${profile.device}:${key.name}"
            val mapping = profile.shortcuts[key]
            editor.putString(id, mapping?.action?.actionId).putString("$id.pkg", mapping?.pkg)
        }
        editor.apply()
        cached = profile
    }
}

internal fun InputDevice.isRemoteCandidate(): Boolean =
    !isVirtual && !isPhysicalGamepad() && descriptor.isNotBlank() &&
        (supportsSource(InputDevice.SOURCE_DPAD) ||
            (supportsSource(InputDevice.SOURCE_KEYBOARD) && keyboardType == InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC))

internal class RemoteDesktopInput(
    private val context: Context,
    private val target: () -> View?,
    grant: () -> DesktopRenderGrant?,
) : InputManager.InputDeviceListener {
    private val input = context.getSystemService(InputManager::class.java)
    private val window = GamepadWindowLock(target, grant, onBeforeChange = {}, onUnlock = {})
    private var admittedDevice = -1
    private var admittedProfile: RemoteProfile? = null
    private val ownedKeys = mutableMapOf<Int, Long>()
    private val uiKeys = mutableMapOf<Int, KeyEvent>()
    private val retiredKeys = mutableMapOf<Int, Pair<Int, Long>>()
    private var listening = false
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private fun enabledByPolicy() = InputLabPrefs.active(context, InputLabFeature.BLUETOOTH_REMOTE)
    private val onPolicyChanged = { if (!enabledByPolicy()) reset() }
    private var heldBack = 0L
    private var longBack = false
    private val lockFromBack = Runnable {
        if (enabledByPolicy() && heldBack != 0L && admittedProfile == RemoteControlPreferences.load(context) &&
            target()?.hasWindowFocus() == true) {
            longBack = true
            window.toggle()
        }
    }

    fun reset() {
        InputLabPrefs.unwatch(onPolicyChanged)
        window.close(notify = false)
        if (listening) input?.unregisterInputDeviceListener(this)
        listening = false
        retiredKeys.clear()
        val device = admittedDevice
        if (device >= 0) {
            ownedKeys.forEach { (code, down) -> retiredKeys[code] = device to down }
            if (heldBack != 0L) retiredKeys[KeyEvent.KEYCODE_BACK] = device to heldBack
        }
        uiKeys.forEach { (code, down) ->
            retiredKeys[code] = down.deviceId to down.downTime
            val up = KeyEvent.changeAction(down, KeyEvent.ACTION_UP)
            target()?.dispatchKeyEvent(KeyEvent.changeFlags(up, up.flags or KeyEvent.FLAG_CANCELED))
        }
        clearBack()
        ownedKeys.clear()
        uiKeys.clear()
        admittedDevice = -1
        admittedProfile = null
    }

    override fun onInputDeviceAdded(deviceId: Int) = Unit
    override fun onInputDeviceChanged(deviceId: Int) { if (deviceId == admittedDevice) reset() }
    override fun onInputDeviceRemoved(deviceId: Int) { if (deviceId == admittedDevice) reset() }

    fun key(event: KeyEvent): Boolean {
        // A queued edge from a sequence already canceled by opt-out isn't a new native key.
        val retired = retiredKeys[event.keyCode]
        if (retired?.first == event.deviceId) {
            if (retired.second == event.downTime) {
                if (event.action == KeyEvent.ACTION_UP) retiredKeys.remove(event.keyCode)
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) retiredKeys.remove(event.keyCode)
        }
        if (!enabledByPolicy()) return false
        val device = event.device?.takeIf(InputDevice::isRemoteCandidate) ?: return false
        val profile = RemoteControlPreferences.load(context)
        if (admittedProfile != null && admittedProfile != profile) reset()
        if (!profile.enabled || device.descriptor != profile.device) return false
        if (admittedDevice != -1 && admittedDevice != device.id) reset()
        admittedDevice = device.id
        admittedProfile = profile
        if (!listening) {
            input?.registerInputDeviceListener(this, handler)
            listening = true
            InputLabPrefs.watch(context, onPolicyChanged)
        }

        val code = event.keyCode
        val pick = remoteNavigationButton(code)
        if (pick == PadButton.B) return back(event)
        val mapping = RemoteKey.entries.firstOrNull { it.code == code }?.let(profile.shortcuts::get)
        if (event.action == KeyEvent.ACTION_UP) {
            if (uiKeys.remove(code)?.downTime == event.downTime) {
                target()?.dispatchKeyEvent(event)
                return true
            }
            return ownedKeys.remove(code) == event.downTime || pick != null
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (event.repeatCount > 0 && ownedKeys[code] == event.downTime) return true

        if (window.isPicking && pick != null) {
            if (event.repeatCount == 0) window.pickerKey(pick)
            return consume(event)
        }
        if (window.active) {
            if (window.validate() && pick != null && event.repeatCount == 0) window.key(code)
            return consume(event) // Never forward an invalid/closed lock to a different target.
        }
        if (mapping != null) {
            if (event.repeatCount == 0) LocalInputBindingExecutor.execute(mapping.action.actionId,
                null, "remote_control", code, 0, launchPackage = mapping.pkg)
            return consume(event)
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (event.repeatCount == 0) window.toggle()
            return consume(event)
        }
        // Give editable Compose focus targets first refusal. An unconsumed navigation key
        // stays on the desktop; it never falls through to a background virtual app.
        if (pick != null) {
            if (target()?.dispatchKeyEvent(event) == true) {
                uiKeys[code] = event
                return true
            }
            if (pick == PadButton.A && event.repeatCount == 0) WorkstationKeyDispatcher.triggerSpotlightToggle()
            return consume(event)
        }
        return false
    }

    private fun back(event: KeyEvent): Boolean {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                clearBack()
                heldBack = event.downTime
                if (window.active) {
                    longBack = true
                    window.close()
                } else {
                    handler.postDelayed(lockFromBack, 550)
                }
            }
            KeyEvent.ACTION_UP -> {
                if (heldBack == event.downTime && !longBack && !event.isCanceled) {
                    WorkstationKeyDispatcher.handleDesktopBack()
                }
                clearBack()
            }
            else -> return false
        }
        return true
    }

    private fun clearBack() {
        if (heldBack != 0L) handler.removeCallbacks(lockFromBack)
        heldBack = 0L
        longBack = false
    }

    private fun consume(event: KeyEvent): Boolean {
        ownedKeys[event.keyCode] = event.downTime
        return true
    }
}

internal fun remoteNavigationButton(code: Int): PadButton? = when (code) {
    KeyEvent.KEYCODE_DPAD_UP -> PadButton.UP
    KeyEvent.KEYCODE_DPAD_DOWN -> PadButton.DOWN
    KeyEvent.KEYCODE_DPAD_LEFT -> PadButton.LEFT
    KeyEvent.KEYCODE_DPAD_RIGHT -> PadButton.RIGHT
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> PadButton.A
    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> PadButton.B
    else -> null
}
