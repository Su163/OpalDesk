package io.github.lengsukq.opaldesk.gamepad

import android.content.Context
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import org.json.JSONObject

internal enum class TouchZoneKind { TAP, HOLD, STICK }
internal data class TouchZone(val x: Float, val y: Float, val radius: Float = .14f) {
    fun valid() = x.isFinite() && x in 0f..1f && y.isFinite() && y in 0f..1f &&
        radius.isFinite() && radius in .04f..0.30f
    fun point(axis: PadVector = PadVector()) =
        ((x + axis.x * radius).coerceIn(0f, 1f)) to ((y + axis.y * radius).coerceIn(0f, 1f))
}
internal data class TouchBinding(val kind: TouchZoneKind, val zone: TouchZone)
internal data class AppTouchProfile(
    val enabled: Boolean = false,
    val buttons: Map<PadButton, TouchBinding> = emptyMap(),
    val stick: PadStick = PadStick.LEFT,
    val stickZone: TouchZone? = null,
)

internal object AppTouchProfiles {
    private var storage: android.content.SharedPreferences? = null
    private val cache = mutableMapOf<String, AppTouchProfile>()
    private fun prefs(context: Context) = storage ?: context.applicationContext
        .getSharedPreferences("opal_app_touch_profiles", Context.MODE_PRIVATE).also { storage = it }

    @Synchronized fun get(context: Context, key: String): AppTouchProfile =
        cache.getOrPut(key) { decode(prefs(context).getString(key, null)) }

    @Synchronized fun save(context: Context, key: String, value: AppTouchProfile) {
        val normalized = value.copy(buttons = value.buttons.filter { (button, binding) ->
            !button.isLockChord && binding.kind != TouchZoneKind.STICK && binding.zone.valid()
        }, stickZone = value.stickZone?.takeIf(TouchZone::valid))
        val obj = JSONObject().put("v", 1).put("enabled", normalized.enabled)
            .put("stick", normalized.stick.name)
        normalized.stickZone?.let { obj.put("stickZone", json(it)) }
        val buttons = JSONObject()
        normalized.buttons.forEach { (button, binding) -> buttons.put(button.name,
            json(binding.zone).put("kind", binding.kind.name)) }
        obj.put("buttons", buttons)
        prefs(context).edit().putString(key, obj.toString()).apply()
        cache[key] = normalized
    }

    fun forWindow(context: Context, window: CompositorWindow): AppTouchProfile? =
        get(context, window.appKey).takeIf { it.enabled && (it.buttons.isNotEmpty() || it.stickZone != null) }

    private fun json(zone: TouchZone) = JSONObject().put("x", zone.x.toDouble())
        .put("y", zone.y.toDouble()).put("radius", zone.radius.toDouble())

    private fun zone(obj: JSONObject?) = obj?.let {
        TouchZone(it.optDouble("x").toFloat(), it.optDouble("y").toFloat(),
            it.optDouble("radius", .14).toFloat()).takeIf(TouchZone::valid)
    }

    private fun decode(raw: String?): AppTouchProfile = runCatching {
        if (raw == null || raw.length > 8192) return AppTouchProfile()
        val obj = JSONObject(raw)
        if (obj.optInt("v") != 1) return AppTouchProfile()
        val source = obj.optJSONObject("buttons")
        val buttons = PadButton.entries.filterNot { it.isLockChord }.mapNotNull { button ->
            val entry = source?.optJSONObject(button.name) ?: return@mapNotNull null
            val kind = TouchZoneKind.entries.firstOrNull { it != TouchZoneKind.STICK && it.name == entry.optString("kind") }
                ?: return@mapNotNull null
            val location = zone(entry) ?: return@mapNotNull null
            button to TouchBinding(kind, location)
        }.toMap()
        val stick = PadStick.entries.firstOrNull { it.name == obj.optString("stick") } ?: PadStick.LEFT
        AppTouchProfile(obj.optBoolean("enabled"), buttons, stick, zone(obj.optJSONObject("stickZone")))
    }.getOrDefault(AppTouchProfile())
}
