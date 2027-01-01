package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.MiniJson

/**
 * Durable JSON for [PaneTabState].
 *
 * Shape: `{"paneTabs":{"groups":[{"tabs":[...]},{"tabs":[...]}],"rail":[...],
 * "selection":[primaryKeyOrNull, secondaryKeyOrNull]}}`. Both group objects are always present,
 * even when empty, so an emptied group keeps its slot. Only durable layout is written: groups,
 * preview rail and selection. [PaneTabState.pendingSwitch] / [PaneTabState.nextSwitchId] are
 * session-only intent and are never persisted or replayed after a restore.
 *
 * Decoding is deliberately lenient for restored workspaces: missing `tabs` mean an empty group,
 * missing `rail` means no previews, missing or unknown `selection` means nothing is committed,
 * and duplicate/invalid entries are dropped first-wins so one instance never appears twice.
 * A payload that is absent or not shaped like pane tabs returns null; callers then keep the
 * legacy layout untouched instead of inventing groups.
 */
internal object PaneTabCodec {
    const val FIELD = "paneTabs"
    const val MAX_BYTES = 2 * 1024 * 1024

    fun encode(state: PaneTabState): String = "{\"$FIELD\":${encodeValue(state)}}"

    /** Value half of the field only (no `paneTabs` wrapper), for building a snapshot field directly. */
    fun encodeValue(state: PaneTabState): String = buildString {
        append("{\"groups\":[")
        appendGroup(state.primary)
        append(',')
        appendGroup(state.secondary)
        append("],\"rail\":[")
        state.previewRail.forEachIndexed { index, entry ->
            if (index > 0) append(',')
            appendEntry(entry)
        }
        append("],\"selection\":[")
        appendSelected(state.primary.selectedKey)
        append(',')
        appendSelected(state.secondary.selectedKey)
        append("]}")
    }

    /**
     * Decodes a persisted payload. Accepts the wrapper produced by [encode] as well as a bare
     * `{groups, rail, selection}` object, so snapshot codecs can embed either form.
     */
    fun decode(raw: String?): PaneTabState? {
        if (raw.isNullOrBlank() || raw.length > MAX_BYTES) return null
        return runCatching { decodePayload(raw) }.getOrNull()
    }

    /** Convenience for restore: an absent or malformed payload is an empty workspace, not a guess. */
    fun decodeOrEmpty(raw: String?): PaneTabState = decode(raw) ?: PaneTabState()

    private fun decodePayload(raw: String): PaneTabState? {
        val root = MiniJson.parseObject(raw) ?: return null
        val payload: Map<*, *> = when {
            root.containsKey(FIELD) -> root[FIELD] as? Map<*, *> ?: return null
            root.containsKey("groups") || root.containsKey("rail") || root.containsKey("selection") -> root
            else -> return null
        }
        val decoder = Decoder()
        val rawGroups = (payload["groups"] as? List<*>).orEmpty()
        val primary = decoder.group(rawGroups.getOrNull(0))
        val secondary = decoder.group(rawGroups.getOrNull(1))
        val rail = decoder.entries(payload["rail"])
        val selection = payload["selection"] as? List<*>
        return PaneTabState(
            primary = primary.copy(selectedKey = decoder.selection(0, selection, primary, rawGroups.getOrNull(0))),
            secondary = secondary.copy(selectedKey = decoder.selection(1, selection, secondary, rawGroups.getOrNull(1))),
            previewRail = rail,
        )
    }

    private fun StringBuilder.appendGroup(group: PaneTabGroup) {
        append("{\"tabs\":[")
        group.tabs.forEachIndexed { index, entry ->
            if (index > 0) append(',')
            appendEntry(entry)
        }
        append("]}")
    }

    private fun StringBuilder.appendEntry(entry: PaneTabEntry) {
        append("{\"pkg\":").append(MiniJson.quote(entry.pkg))
        if (entry.userId != 0) append(",\"userId\":").append(entry.userId)
        if (entry.profileType.isNotEmpty()) append(",\"profileType\":").append(MiniJson.quote(entry.profileType))
        if (entry.shortcutId.isNotEmpty()) append(",\"shortcutId\":").append(MiniJson.quote(entry.shortcutId))
        if (entry.geometryInstanceSlot != 0) {
            append(",\"geometryInstanceSlot\":").append(entry.geometryInstanceSlot)
        }
        if (entry.activityClass.isNotEmpty()) append(",\"activityClass\":").append(MiniJson.quote(entry.activityClass))
        append('}')
    }

    private fun StringBuilder.appendSelected(key: String?) {
        if (key == null) append("null") else append(MiniJson.quote(key))
    }

    /** First occurrence of a key wins across primary, secondary and rail. */
    private class Decoder {
        private val seen = hashSetOf<String>()

        fun entries(raw: Any?): List<PaneTabEntry> = (raw as? List<*>).orEmpty().mapNotNull(::entry)

        fun group(raw: Any?): PaneTabGroup {
            val map = raw as? Map<*, *> ?: return PaneTabGroup()
            return PaneTabGroup(tabs = entries(map["tabs"]))
        }

        fun selection(index: Int, selection: List<*>?, group: PaneTabGroup, rawGroup: Any?): String? {
            val raw = if (selection != null && index < selection.size) {
                selection[index]
            } else {
                (rawGroup as? Map<*, *>)?.get("selected")
            }
            return (raw as? String)?.takeIf { key -> group.tabs.any { it.key == key } }
        }

        private fun entry(raw: Any?): PaneTabEntry? {
            val map = raw as? Map<*, *> ?: return null
            val pkg = map["pkg"] as? String ?: return null
            val userId = readInt(map, "userId", 0) ?: return null
            val profileType = readString(map, "profileType", "") ?: return null
            val shortcutId = readString(map, "shortcutId", "") ?: return null
            val slot = readInt(map, "geometryInstanceSlot", 0) ?: return null
            val activityClass = readString(map, "activityClass", "") ?: return null
            val entry = PaneTabEntry.of(
                pkg = pkg,
                userId = userId,
                profileType = profileType,
                shortcutId = shortcutId,
                geometryInstanceSlot = slot,
                activityClass = activityClass,
            ) ?: return null
            return entry.takeIf { seen.add(it.key) }
        }

        private fun readInt(map: Map<*, *>, name: String, fallback: Int): Int? {
            if (!map.containsKey(name) || map[name] == null) return fallback
            return when (val raw = map[name]) {
                is Int -> raw
                is Long -> raw.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
                is Double -> raw.takeIf {
                    it.isFinite() && it == Math.rint(it) && it in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()
                }?.toInt()
                else -> null
            }
        }

        private fun readString(map: Map<*, *>, name: String, fallback: String): String? {
            if (!map.containsKey(name) || map[name] == null) return fallback
            return map[name] as? String
        }
    }
}
