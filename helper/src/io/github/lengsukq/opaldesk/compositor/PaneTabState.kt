package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/** The two tab groups of a dual-main layout. PRIMARY is left in TWIN and top in STACKED. */
internal enum class PaneTabSlot { PRIMARY, SECONDARY }

/** One group: ordered tabs and the durable key of its selected tab, when one is committed. */
internal data class PaneTabGroup(
    val tabs: List<PaneTabEntry> = emptyList(),
    val selectedKey: String? = null,
) {
    val isEmpty: Boolean get() = tabs.isEmpty()
    val selected: PaneTabEntry? get() = selectedKey?.let { key -> tabs.firstOrNull { it.key == key } }
    fun contains(key: String): Boolean = tabs.any { it.key == key }
    fun indexOf(key: String): Int = tabs.indexOfFirst { it.key == key }
}

/**
 * A requested tab switch waiting for the caller to confirm the target is ready. The request id
 * guards against a late daemon confirmation overwriting a newer tap.
 */
internal data class PaneTabPendingSwitch(val requestId: Long, val slot: PaneTabSlot, val key: String)

/** Only an explicit close may ask the caller to close a real window. */
internal sealed interface PaneTabEffect {
    data class CloseWindow(val entry: PaneTabEntry) : PaneTabEffect
}

/** Why a pure operation left the state untouched. */
internal enum class PaneTabRefusal {
    INVALID_ENTRY,
    DUPLICATE_KEY,
    UNKNOWN_KEY,
    NOT_IN_GROUP,
    NOT_IN_PREVIEW,
    SAME_SLOT,
    INDEX_OUT_OF_RANGE,
    NO_PENDING_SWITCH,
    STALE_SWITCH,
}

/** Result of a pure operation: the next state, any explicit effect, or a refusal without mutation. */
internal data class PaneTabChange(
    val state: PaneTabState,
    val effects: List<PaneTabEffect> = emptyList(),
    val refusal: PaneTabRefusal? = null,
) {
    val accepted: Boolean get() = refusal == null
}

/** Invariant violations; only states decoded from untrusted or hand-built data should have any. */
internal enum class PaneTabViolation {
    INVALID_ENTRY,
    DUPLICATE_KEY,
    SELECTION_IN_EMPTY_GROUP,
    SELECTION_NOT_IN_GROUP,
    INVALID_SWITCH_SEQUENCE,
    PENDING_TARGET_MISSING,
    PENDING_TARGET_SELECTED,
}

/**
 * Immutable dual-group tab state, cheap to hold in Compose `mutableStateOf` and safe to persist
 * through [PaneTabCodec].
 *
 * Two fixed slot groups keep their ordinal across rotation: [PaneTabSlot.PRIMARY] is the left
 * group in the horizontal twin layouts and the top group in the stacked layouts;
 * [PaneTabSlot.SECONDARY] is right / bottom (see [PaneTabLayouts]). [previewRail] holds
 * ungroupped windows and shares one global identity namespace with both groups.
 *
 * [pendingSwitch] and [nextSwitchId] are session-only intent. They are never persisted: a restore
 * must not replay a switch or launch an unselected tab. All edits are pure operations returning
 * [PaneTabChange]; the model never opens, wakes, closes or focuses a real window by itself.
 */
internal data class PaneTabState(
    val primary: PaneTabGroup = PaneTabGroup(),
    val secondary: PaneTabGroup = PaneTabGroup(),
    val previewRail: List<PaneTabEntry> = emptyList(),
    val pendingSwitch: PaneTabPendingSwitch? = null,
    val nextSwitchId: Long = 1L,
) {
    fun group(slot: PaneTabSlot): PaneTabGroup = when (slot) {
        PaneTabSlot.PRIMARY -> primary
        PaneTabSlot.SECONDARY -> secondary
    }

    fun withGroup(slot: PaneTabSlot, group: PaneTabGroup): PaneTabState = when (slot) {
        PaneTabSlot.PRIMARY -> copy(primary = group)
        PaneTabSlot.SECONDARY -> copy(secondary = group)
    }

    fun selected(slot: PaneTabSlot): PaneTabEntry? = group(slot).selected

    /** Selected pages in slot order; a restored workspace requests only these. */
    val selectedEntries: List<PaneTabEntry> get() = listOfNotNull(primary.selected, secondary.selected)

    val groupedEntries: List<PaneTabEntry> get() = primary.tabs + secondary.tabs
    val allEntries: List<PaneTabEntry> get() = primary.tabs + secondary.tabs + previewRail
    val isEmpty: Boolean get() = primary.isEmpty && secondary.isEmpty && previewRail.isEmpty()

    fun contains(key: String): Boolean = allEntries.any { it.key == key }

    fun groupOf(key: String): PaneTabSlot? = PaneTabSlot.entries.firstOrNull { group(it).contains(key) }

    fun entry(key: String): PaneTabEntry? = allEntries.firstOrNull { it.key == key }

    fun isInPreview(key: String): Boolean = previewRail.any { it.key == key }

    /**
     * Keys backed by exactly one runtime window. Everything else is unloaded and stays in the
     * model untouched: scene reconciliation must never prune tabs just because no window exists.
     */
    fun loadedKeys(windows: List<CompositorWindow>): Set<String> =
        allEntries.asSequence().filter { it.windowIn(windows) != null }.mapTo(linkedSetOf()) { it.key }

    fun unloadedKeys(windows: List<CompositorWindow>): Set<String> =
        allEntries.asSequence().filter { it.windowIn(windows) == null }.mapTo(linkedSetOf()) { it.key }

    /**
     * Pure invariant check. A non-empty group may legitimately have no committed selection yet
     * (a tab was just added and its switch is still pending); a non-null selection must exist.
     */
    fun violations(): List<PaneTabViolation> = buildList {
        val seen = hashSetOf<String>()
        fun inspect(entries: List<PaneTabEntry>) {
            for (entry in entries) {
                if (!entry.isValid) add(PaneTabViolation.INVALID_ENTRY)
                if (!seen.add(entry.key)) add(PaneTabViolation.DUPLICATE_KEY)
            }
        }
        inspect(primary.tabs)
        inspect(secondary.tabs)
        inspect(previewRail)
        for (group in listOf(primary, secondary)) {
            val selected = group.selectedKey ?: continue
            if (group.tabs.isEmpty()) add(PaneTabViolation.SELECTION_IN_EMPTY_GROUP)
            else if (group.tabs.none { it.key == selected }) add(PaneTabViolation.SELECTION_NOT_IN_GROUP)
        }
        if (nextSwitchId < 1L) add(PaneTabViolation.INVALID_SWITCH_SEQUENCE)
        val pending = pendingSwitch
        if (pending != null) {
            if (pending.requestId < 1L || pending.requestId != nextSwitchId - 1) {
                add(PaneTabViolation.INVALID_SWITCH_SEQUENCE)
            }
            val target = group(pending.slot)
            if (target.tabs.none { it.key == pending.key }) add(PaneTabViolation.PENDING_TARGET_MISSING)
            else if (target.selectedKey == pending.key) add(PaneTabViolation.PENDING_TARGET_SELECTED)
        }
    }

    val isValid: Boolean get() = violations().isEmpty()
}

/** Drops a pending switch whose target was removed, moved away or has become the selection. */
internal fun PaneTabState.reconcilePending(): PaneTabState {
    val pending = pendingSwitch ?: return this
    val target = group(pending.slot)
    val stillWanted = target.contains(pending.key) && target.selectedKey != pending.key
    return if (stillWanted) this else copy(pendingSwitch = null)
}

internal fun PaneTabState.applied(effects: List<PaneTabEffect> = emptyList()): PaneTabChange =
    PaneTabChange(this, effects = effects)

internal fun PaneTabState.rejected(refusal: PaneTabRefusal): PaneTabChange = PaneTabChange(this, refusal = refusal)
