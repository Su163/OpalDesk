package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.MiniJson
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.arr
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.bool
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.int
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.long
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.obj
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.str
import io.github.lengsukq.opaldesk.compositor.PaneTabCodec

/** The file and each entry are bounded. An invalid record is never an implicit request to launch an app. */
internal object WorkspaceMemoryCodec {
    const val MAX_BYTES = 2 * 1024 * 1024

    private fun StringBuilder.field(key: String, value: String?) {
        if (value != null) append(",\"").append(key).append("\":").append(MiniJson.quote(value))
    }

    private fun StringBuilder.snapshot(value: WorkspaceSnapshot) {
        append("{\"mode\":").append(MiniJson.quote(value.mode.name))
        append(",\"savedAt\":").append(value.savedAtMs)
        field("focus", value.focusKey)
        if (value.stage != null) {
            append(",\"stage\":")
            StageWorkspaceCodec.append(this, value.stage)
        } else {
            append(",\"windows\":")
            ProfileConfigCodec.appendSavedLayoutJsonArray(this, value.windows)
        }
        if (value.mode == WorkspaceLaunchMode.MULTITASK) {
            val grid = MultitaskGrid.fromKey(value.preset)
            field("preset", grid?.legacyKey() ?: value.preset)
            if (grid != null && grid.key() != grid.legacyKey()) field("orientedPreset", grid.key())
            if (value.splitPermille != 0) append(",\"splitPermille\":").append(value.splitPermille)
            field("anchor", value.pageAnchor)
            append(",\"page\":").append(value.page)
            append(",\"order\":").append(value.order.joinToString(",", "[", "]") { MiniJson.quote(it) })
            value.paneTabs?.let { append(",\"paneTabs\":").append(it) }
        }
        value.canvas?.let { canvas ->
            append(",\"canvas\":{\"tiles\":[")
            canvas.tiles.forEachIndexed { index, tile ->
                if (index > 0) append(',')
                append("{\"key\":").append(MiniJson.quote(tile.key))
                append(",\"cx\":").append(tile.centerX)
                append(",\"cy\":").append(tile.centerY)
                append(",\"w\":").append(tile.width)
                append(",\"h\":").append(tile.height)
                if (tile.freeSize) append(",\"freeSize\":true")
                tile.crop?.let { crop ->
                    append(",\"crop\":[").append(crop.left).append(',').append(crop.top)
                        .append(',').append(crop.right).append(',').append(crop.bottom).append(']')
                }
                append('}')
            }
            append("],\"order\":").append(canvas.zOrder.joinToString(",", "[", "]") { MiniJson.quote(it) })
            append(",\"cameraX\":").append(canvas.camera.centerX)
            append(",\"cameraY\":").append(canvas.camera.centerY)
            append(",\"zoom\":").append(canvas.camera.zoom)
            canvas.viewportAspect?.let { append(",\"viewportAspect\":").append(it) }
            field("visualFocus", canvas.visualFocusKey)
            field("anchor", canvas.anchor.name)
            append('}')
        }
        append('}')
    }

    fun encode(state: WorkspaceMemoryState): String = buildString {
        val plainRecords = state.records.entries.filter { it.key.mode != WorkspaceLaunchMode.CANVAS }
        val canvasRecords = state.records.entries.filter { it.key.mode == WorkspaceLaunchMode.CANVAS }
        val plainTemplates = state.templates.filter { it.snapshot.mode != WorkspaceLaunchMode.CANVAS }
        val canvasTemplates = state.templates.filter { it.snapshot.mode == WorkspaceLaunchMode.CANVAS }
        append("{\"version\":1,\"records\":[")
        plainRecords.forEachIndexed { index, (key, item) ->
            if (index > 0) append(',')
            appendRecord(key, item)
        }
        append("],\"templates\":[")
        plainTemplates.forEachIndexed { index, item ->
            if (index > 0) append(',')
            appendTemplate(item)
        }
        append("],\"canvasRecords\":[")
        canvasRecords.forEachIndexed { index, (key, item) ->
            if (index > 0) append(',')
            appendRecord(key, item)
        }
        append("],\"canvasTemplates\":[")
        canvasTemplates.forEachIndexed { index, item ->
            if (index > 0) append(',')
            appendTemplate(item)
        }
        append("]}")
    }

    private fun StringBuilder.appendRecord(key: WorkspaceMemoryKey, item: WorkspaceMemoryEntry) {
        append("{\"slot\":").append(key.slotId)
        field("mode", key.mode.name)
        field("policy", item.policy.name)
        field("templateId", item.templateId)
        if (item.cleared) append(",\"cleared\":true")
        if (item.skipOnce) append(",\"skipOnce\":true")
        item.snapshot?.let { append(",\"last\":"); snapshot(it) }
        item.draft?.let { append(",\"draft\":"); snapshot(it) }
        append('}')
    }

    private fun StringBuilder.appendTemplate(item: SavedTaskLayoutPreset) {
        append("{\"id\":").append(MiniJson.quote(item.id))
        field("name", item.name)
        append(",\"createdAt\":").append(item.createdAtMs)
        item.sourceSlot?.let { append(",\"sourceSlot\":").append(it) }
        append(",\"snapshot\":")
        snapshot(item.snapshot)
        append('}')
    }

    private fun Map<*, *>.snapshot(name: String): WorkspaceSnapshot? {
        if (!containsKey(name)) return null
        val obj = requireNotNull(obj(name))
        val mode = requireNotNull(WorkspaceLaunchMode.parse(obj.str("mode", "")))
        val raw = obj.arr("windows").orEmpty()
        require(raw.size <= StageWorkspaceCodec.MAX_WINDOWS)
        val windows = ProfileConfigCodec.parseSavedLayoutJsonArray(raw)
        require(raw.size == windows.size)
        val stageMap = obj.obj("stage")
        val stage = StageWorkspaceCodec.parse(stageMap)
        if (stageMap != null) {
            val groups = requireNotNull(stageMap.arr("groups"))
            require(groups.size == stage?.groups?.size)
            require(groups.sumOf { requireNotNull((it as? Map<*, *>)?.arr("windows")).size } == stage?.windowCount)
        }
        val canvas = obj.canvas()
        val paneTabs = (obj["paneTabs"] as? Map<*, *>)?.let { raw ->
            // Re-quote through the validated codec input, never concatenate persisted text into
            // another JSON document without a parse boundary.
            val keys = listOf("groups", "rail", "selection")
            if (keys.none { raw.containsKey(it) }) null else buildString {
                append('{')
                var first = true
                fun put(name: String, value: Any?) {
                    if (!first) append(',')
                    first = false
                    append(MiniJson.quote(name)).append(':').append(stringifyJson(value))
                }
                put("groups", raw["groups"])
                put("rail", raw["rail"])
                put("selection", raw["selection"])
                append('}')
            }.let { PaneTabCodec.decode("{\"paneTabs\":$it}")?.let(PaneTabCodec::encodeValue) }
        }
        return requireNotNull(WorkspaceSnapshot(
            mode, windows, stage, MultitaskGrid.preferredStoredGrid(obj["preset"] as? String,
                obj["orientedPreset"] as? String)?.key() ?: (obj["preset"] as? String),
            obj.arr("order").orEmpty().map { it as String },
            obj["focus"] as? String, obj.int("page", 0), obj["anchor"] as? String, obj.long("savedAt", 0),
            splitPermille = obj.int("splitPermille", 0),
            canvas = canvas,
            paneTabs = paneTabs,
        ).checked())
    }

    private fun stringifyJson(value: Any?): String = when (value) {
        null -> "null"
        is Boolean -> value.toString()
        is Number -> value.toString()
        is String -> MiniJson.quote(value)
        is List<*> -> value.joinToString(",", "[", "]") { stringifyJson(it) }
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) ->
            MiniJson.quote(k.toString()) + ":" + stringifyJson(v)
        }
        else -> "null"
    }

    private fun Map<*, *>.canvas(): SavedCanvasWorkspace? {
        val canvasMap = obj("canvas") ?: return null
        val rawTiles = canvasMap.arr("tiles").orEmpty()
        require(rawTiles.size <= CanvasWorkspaceCodec.MAX_TILES * 2)
        val tiles = rawTiles.mapNotNull { item ->
            val row = item as? Map<*, *> ?: return@mapNotNull null
            val key = row.str("key", "")
            if (key.isEmpty()) return@mapNotNull null
            SavedCanvasTile(
                key,
                (row["cx"] as? Number)?.toFloat() ?: Float.NaN,
                (row["cy"] as? Number)?.toFloat() ?: Float.NaN,
                (row["w"] as? Number)?.toFloat() ?: Float.NaN,
                (row["h"] as? Number)?.toFloat() ?: Float.NaN,
                (row["crop"] as? List<*>)?.takeIf { it.size == 4 }?.let { values ->
                    SavedCanvasCrop(
                        (values[0] as? Number)?.toFloat() ?: Float.NaN,
                        (values[1] as? Number)?.toFloat() ?: Float.NaN,
                        (values[2] as? Number)?.toFloat() ?: Float.NaN,
                        (values[3] as? Number)?.toFloat() ?: Float.NaN,
                    )
                },
                freeSize = row["freeSize"] == true,
            )
        }
        val defaults = SavedCanvasCamera()
        val camera = SavedCanvasCamera(
            (canvasMap["cameraX"] as? Number)?.toFloat() ?: defaults.centerX,
            (canvasMap["cameraY"] as? Number)?.toFloat() ?: defaults.centerY,
            (canvasMap["zoom"] as? Number)?.toFloat() ?: defaults.zoom,
        )
        val anchor = SavedCanvasAnchor.entries.firstOrNull { it.name == canvasMap.str("anchor", "") }
            ?: SavedCanvasAnchor.FREE
        return SavedCanvasWorkspace(
            tiles = tiles,
            zOrder = canvasMap.arr("order").orEmpty().mapNotNull { it as? String },
            camera = camera,
            anchor = anchor,
            viewportAspect = (canvasMap["viewportAspect"] as? Number)?.toFloat(),
            visualFocusKey = canvasMap["visualFocus"] as? String,
        )
    }

    private fun templateFromRow(item: Any?): SavedTaskLayoutPreset {
        val row = item as Map<*, *>
        val id = row.str("id", "")
        val name = row.str("name", "")
        require(id.length in 1..128 && name.length in 1..TaskLayoutPresetCodec.MAX_NAME_LEN)
        val slot = row.int("sourceSlot", -1).takeIf { s -> s in 0 until ProfileConfigStore.SLOT_COUNT }
        val snapshot = requireNotNull(row.snapshot("snapshot"))
        return SavedTaskLayoutPreset(id, name, row.long("createdAt", 0), snapshot.members, slot, snapshot)
    }

    private fun recordFromRow(result: WorkspaceMemoryState, item: Any?): WorkspaceMemoryState {
        val row = item as Map<*, *>
        val mode = requireNotNull(WorkspaceLaunchMode.parse(row.str("mode", "")))
        val slot = requireNotNull(row["slot"] as? Long)
        require(slot >= 0 && slot < ProfileConfigStore.SLOT_COUNT)
        require(!row.containsKey("skipOnce") || row["skipOnce"] is Boolean)
        require(!row.containsKey("cleared") || row["cleared"] is Boolean)
        val key = WorkspaceMemoryKey(slot.toInt(), mode)
        require(key !in result.records)
        return result.change(key) {
            WorkspaceMemoryEntry(
                policy = WorkspaceMemoryPolicy.valueOf(row.str("policy", "")),
                snapshot = row.snapshot("last"),
                cleared = row.bool("cleared", false),
                draft = row.snapshot("draft"),
                skipOnce = row.bool("skipOnce", false),
                templateId = row["templateId"] as? String,
            )
        }
    }

    fun decode(raw: String): WorkspaceMemoryState? = runCatching {
        require(raw.length in 1..MAX_BYTES && StageTemplateJson(raw).valid())
        val root = requireNotNull(MiniJson.parseObject(raw))
        require(root["version"] == 1L)
        val presets = requireNotNull(root.arr("templates"))
        val canvasPresets = root.arr("canvasTemplates").orEmpty()
        require(presets.size + canvasPresets.size <= TaskLayoutPresetCodec.MAX_PRESETS)
        val templates = (presets + canvasPresets).map(::templateFromRow)
        require(templates.distinctBy { it.id }.size == templates.size)
        val records = requireNotNull(root.arr("records"))
        val canvasRecords = root.arr("canvasRecords").orEmpty()
        require(records.size <= ProfileConfigStore.SLOT_COUNT * WorkspaceLaunchMode.entries.size)
        require(canvasRecords.size <= ProfileConfigStore.SLOT_COUNT * WorkspaceLaunchMode.entries.size)
        var result = WorkspaceMemoryState(templates = templates)
        for (item in records) result = recordFromRow(result, item)
        for (item in canvasRecords) result = recordFromRow(result, item)
        result
    }.getOrNull()
}
