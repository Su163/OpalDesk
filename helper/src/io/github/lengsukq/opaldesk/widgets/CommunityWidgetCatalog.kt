package io.github.lengsukq.opaldesk.widgets

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale
import io.github.lengsukq.opaldesk.prefs.DesktopAccent
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePack
import org.json.JSONObject
import java.util.Locale

internal data class CommunityWidgetRef(val packId: String, val componentId: String) {
    val dockId: String get() = "$DOCK_PREFIX$packId:$componentId"

    fun configJson(): String = JSONObject()
        .put("packId", packId).put("componentId", componentId).put("configVersion", 1).toString()

    companion object {
        private const val DOCK_PREFIX = "community:"
        private val packPattern = Regex("[a-z0-9]+(?:[.-][a-z0-9]+)*")
        private val widgetPattern = Regex("[a-z][a-z0-9_-]{0,47}")

        fun fromConfig(config: JSONObject): CommunityWidgetRef? =
            if (config.optInt("configVersion") == 1) checked(config.optString("packId"), config.optString("componentId"))
            else null

        fun fromDock(id: String): CommunityWidgetRef? {
            if (!id.startsWith(DOCK_PREFIX)) return null
            val parts = id.removePrefix(DOCK_PREFIX).split(':')
            return if (parts.size == 2) checked(parts[0], parts[1]) else null
        }

        private fun checked(pack: String, widget: String): CommunityWidgetRef? =
            if (pack.length in 3..100 && packPattern.matches(pack) && widgetPattern.matches(widget))
                CommunityWidgetRef(pack, widget)
            else null
    }
}

internal data class CommunityWidget(
    val ref: CommunityWidgetRef,
    val title: String,
    val placements: Set<String>,
    val bindings: List<String>,
    val action: String,
    val accent: DesktopAccent,
) {
    val canAddDesktop get() = "desktop" in placements
    val canAddDock get() = "dock" in placements && action == "none"
    val actionSlots get() = when (action) { "launch_app" -> 1; "launch_group" -> 2; else -> 0 }
}

@Composable
internal fun rememberCommunityWidgets(): Map<CommunityWidgetRef, CommunityWidget> {
    val language = AndroidPackLocale.current() ?: return emptyMap()
    val snapshot = language.packs.collectAsState().value
    return remember(snapshot) {
        snapshot.installed.filter { it.enabled }.flatMap { communityWidgets(it.pack) }.associateBy { it.ref }
    }
}

internal fun communityWidgets(pack: ResourcePack): List<CommunityWidget> {
    if (pack.metadata.type != "component") return emptyList()
    val components = pack.content.getJSONArray("components")
    return (0 until components.length()).map { index ->
        val value = components.getJSONObject(index)
        CommunityWidget(
            CommunityWidgetRef(pack.metadata.id, value.getString("id")),
            value.getString("title"),
            value.strings("placements").toSet(),
            value.strings("bindings"),
            value.getString("action"),
            DesktopAccent.valueOf(value.getString("accent").uppercase(Locale.ROOT)),
        )
    }
}

internal data class DockStackPage(val id: String, val builtin: DockWidgetType?, val component: CommunityWidget?) {
    val hasOwnTapActions get() = builtin?.hasOwnTapActions ?: true
    val accentColorHex get() = builtin?.accentColorHex ?: component?.accent?.dark ?: 0xFF8E9AA6L
}

internal fun resolveDockStack(ids: List<String>, widgets: Map<CommunityWidgetRef, CommunityWidget>): List<DockStackPage> =
    ids.distinct().mapNotNull { id ->
        val builtin = DockWidgetType.fromId(id)
        if (builtin != null) DockStackPage(id, builtin, null)
        else CommunityWidgetRef.fromDock(id)?.let { ref ->
            DockStackPage(id, null, widgets[ref]?.takeIf { it.canAddDock })
        }
    }

private fun JSONObject.strings(key: String): List<String> {
    val values = getJSONArray(key)
    return (0 until values.length()).map(values::getString)
}

internal fun configuredCommunityApps(
    config: JSONObject,
    widget: CommunityWidget,
    available: List<WidgetAppShortcut>,
): List<String> {
    if (config.optString("boundAction") != widget.action) return emptyList()
    val allowed = available.map { it.appKey }.toHashSet()
    val requested = config.optJSONArray("apps") ?: return emptyList()
    if (requested.length() != widget.actionSlots) return emptyList()
    val keys = (0 until requested.length()).map { requested.optString(it) }
    return if (keys.distinct().size == keys.size && allowed.containsAll(keys)) keys else emptyList()
}
