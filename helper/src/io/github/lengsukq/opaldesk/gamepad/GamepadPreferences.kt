package io.github.lengsukq.opaldesk.gamepad

import android.content.Context
import android.view.InputDevice
import io.github.lengsukq.opaldesk.input.DesktopShortcutApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object GamepadPreferences {
    private val state = MutableStateFlow(GamepadProfile())
    val profile = state.asStateFlow()
    private var initialized = false

    fun load(context: Context): GamepadProfile {
        if (initialized) return state.value
        val storage = context.applicationContext.getSharedPreferences("opal_gamepad", Context.MODE_PRIVATE)
        val defaults = GamepadProfile()
        state.value = GamepadProfile(
            enabled = storage.getBoolean("enabled", defaults.enabled),
            device = storage.getString("device", "").orEmpty(),
            pointer = enumOr(storage.getString("pointer", null), defaults.pointer),
            scroll = enumOr(storage.getString("scroll", null), defaults.scroll),
            deadZone = storage.getFloat("deadZone", defaults.deadZone).takeIf { it.isFinite() }?.coerceIn(.05f, .35f) ?: defaults.deadZone,
            speed = storage.getFloat("speed", defaults.speed).takeIf { it.isFinite() }?.coerceIn(.3f, 2f) ?: defaults.speed,
            invertX = storage.getBoolean("invertX", false),
            invertY = storage.getBoolean("invertY", false),
            actions = PadButton.entries.associateWith { enumOr(storage.getString(it.name, null), it.defaultAction) },
            launchPackages = PadButton.entries.mapNotNull { button ->
                DesktopShortcutApp.parse(storage.getString("app_${button.name}", null))?.let { button to it.pkg }
            }.toMap()
        )
        initialized = true
        return state.value
    }

    fun save(context: Context, next: GamepadProfile) {
        context.applicationContext.getSharedPreferences("opal_gamepad", Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", next.enabled).putString("device", next.device)
            .putString("pointer", next.pointer.name).putString("scroll", next.scroll.name)
            .putFloat("deadZone", next.deadZone).putFloat("speed", next.speed)
            .putBoolean("invertX", next.invertX).putBoolean("invertY", next.invertY)
            .also { editor -> PadButton.entries.forEach {
                editor.putString(it.name, next.action(it).name)
                editor.putString("app_${it.name}", next.launchPackages[it].takeIf { _ -> next.action(it) == PadAction.LAUNCH_APP })
            } }
            .apply()
        state.value = next
        initialized = true
    }

    private inline fun <reified T : Enum<T>> enumOr(value: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == value } ?: fallback
}

internal fun InputDevice.isPhysicalGamepad(): Boolean =
    !isVirtual && (supportsSource(InputDevice.SOURCE_GAMEPAD) || supportsSource(InputDevice.SOURCE_JOYSTICK))
