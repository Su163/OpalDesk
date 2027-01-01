package io.github.lengsukq.opaldesk.compositor

/**
 * Pure grouping operations for the dual-pane tab state.
 *
 * None of these methods starts, wakes, focuses or closes a real window. Only [closeTab] and
 * [closeFromPreview] emit [PaneTabEffect.CloseWindow]; every other edit merely moves durable
 * entries and returns the next immutable [PaneTabState]. Adding or moving a tab never changes
 * the selection of its destination group: the caller explicitly calls [requestSwitch] (or uses
 * `selectWhenReady`) and [commitSwitch] once the target window is confirmed ready.
 */

/**
 * Adds a brand-new tab to [slot]. Rejects an identity that already exists in either group or the
 * preview rail so one instance can never be represented twice. The current selection is kept;
 * pass `selectWhenReady = true` to register a pending switch that [commitSwitch] may later commit.
 */
internal fun PaneTabState.addTab(
    slot: PaneTabSlot,
    entry: PaneTabEntry,
    atIndex: Int? = null,
    selectWhenReady: Boolean = false,
): PaneTabChange {
    val canonical = entry.canonical()
    if (!canonical.isValid) return rejected(PaneTabRefusal.INVALID_ENTRY)
    if (contains(canonical.key)) return rejected(PaneTabRefusal.DUPLICATE_KEY)
    val group = group(slot)
    val index = atIndex ?: group.tabs.size
    if (index !in 0..group.tabs.size) return rejected(PaneTabRefusal.INDEX_OUT_OF_RANGE)
    var next = withGroup(slot, group.insertAt(canonical, index))
    if (selectWhenReady) next = next.withPendingSwitch(slot, canonical.key)
    return next.reconcilePending().applied()
}

/**
 * Adds an ungrouped preview window to [slot], removing it from the preview rail. Ordinary moves
 * keep the destination selection; `selectWhenReady` again only records pending intent.
 */
internal fun PaneTabState.addFromPreview(
    slot: PaneTabSlot,
    key: String,
    atIndex: Int? = null,
    selectWhenReady: Boolean = false,
): PaneTabChange {
    val railIndex = previewRail.indexOfFirst { it.key == key }
    if (railIndex < 0) {
        return rejected(if (contains(key)) PaneTabRefusal.NOT_IN_PREVIEW else PaneTabRefusal.UNKNOWN_KEY)
    }
    val group = group(slot)
    val index = atIndex ?: group.tabs.size
    if (index !in 0..group.tabs.size) return rejected(PaneTabRefusal.INDEX_OUT_OF_RANGE)
    val entry = previewRail[railIndex]
    val rail = previewRail.toMutableList().apply { removeAt(railIndex) }
    var next = copy(previewRail = rail).withGroup(slot, group.insertAt(entry, index))
    if (selectWhenReady) next = next.withPendingSwitch(slot, key)
    return next.reconcilePending().applied()
}

/** Adds a runtime window to the preview rail without grouping it; identity stays globally unique. */
internal fun PaneTabState.addToPreview(entry: PaneTabEntry, atIndex: Int? = null): PaneTabChange {
    val canonical = entry.canonical()
    if (!canonical.isValid) return rejected(PaneTabRefusal.INVALID_ENTRY)
    if (contains(canonical.key)) return rejected(PaneTabRefusal.DUPLICATE_KEY)
    val index = atIndex ?: previewRail.size
    if (index !in 0..previewRail.size) return rejected(PaneTabRefusal.INDEX_OUT_OF_RANGE)
    val rail = previewRail.toMutableList().apply { add(index, canonical) }
    return copy(previewRail = rail).reconcilePending().applied()
}

/**
 * Removes an entry from the preview rail without closing its window. This is the sync/refusal
 * path for a preview that is no longer shown; explicit closing is [closeFromPreview].
 */
internal fun PaneTabState.removeFromPreview(key: String): PaneTabChange {
    val index = previewRail.indexOfFirst { it.key == key }
    if (index < 0) return rejected(if (contains(key)) PaneTabRefusal.NOT_IN_PREVIEW else PaneTabRefusal.UNKNOWN_KEY)
    val rail = previewRail.toMutableList().apply { removeAt(index) }
    return copy(previewRail = rail).reconcilePending().applied()
}

/**
 * Explicit "close window" of one tab. Removal is the only structural change that drops an entry,
 * and it reports [PaneTabEffect.CloseWindow] so the caller can close the matching runtime window.
 * When the selected tab is closed, the group selects its adjacent tab: the successor at the same
 * index, otherwise the new last tab. An emptied group keeps its slot with no selection.
 */
internal fun PaneTabState.closeTab(slot: PaneTabSlot, key: String): PaneTabChange {
    val group = group(slot)
    val index = group.indexOf(key)
    if (index < 0) return rejected(if (contains(key)) PaneTabRefusal.NOT_IN_GROUP else PaneTabRefusal.UNKNOWN_KEY)
    val entry = group.tabs[index]
    val next = withGroup(slot, group.removing(key)).reconcilePending()
    return next.applied(listOf(PaneTabEffect.CloseWindow(entry)))
}

/** Explicit "close window" of an ungrouped preview entry; the caller performs the actual close. */
internal fun PaneTabState.closeFromPreview(key: String): PaneTabChange {
    val index = previewRail.indexOfFirst { it.key == key }
    if (index < 0) return rejected(if (contains(key)) PaneTabRefusal.NOT_IN_PREVIEW else PaneTabRefusal.UNKNOWN_KEY)
    val entry = previewRail[index]
    val rail = previewRail.toMutableList().apply { removeAt(index) }
    return copy(previewRail = rail).reconcilePending().applied(listOf(PaneTabEffect.CloseWindow(entry)))
}

/**
 * Moves [key] to its final [toIndex] inside [slot]. The selected key is stable across reorder;
 * reordering to the current index is accepted without changing anything.
 */
internal fun PaneTabState.reorderTab(slot: PaneTabSlot, key: String, toIndex: Int): PaneTabChange {
    val group = group(slot)
    val fromIndex = group.indexOf(key)
    if (fromIndex < 0) return rejected(if (contains(key)) PaneTabRefusal.NOT_IN_GROUP else PaneTabRefusal.UNKNOWN_KEY)
    if (toIndex !in group.tabs.indices) return rejected(PaneTabRefusal.INDEX_OUT_OF_RANGE)
    if (fromIndex == toIndex) return applied()
    val tabs = group.tabs.toMutableList()
    tabs.add(toIndex, tabs.removeAt(fromIndex))
    return withGroup(slot, group.copy(tabs = tabs)).reconcilePending().applied()
}

/**
 * Moves a tab to the other group's tab bar at the final index [atIndex] (append when null).
 * If the moved tab was its source group's selection, the source hands selection to the adjacent
 * tab. The destination keeps its committed selection and never implicitly activates the moved
 * tab; an empty destination stays unselected until an explicit switch is committed.
 */
internal fun PaneTabState.moveTab(
    from: PaneTabSlot,
    to: PaneTabSlot,
    key: String,
    atIndex: Int? = null,
): PaneTabChange {
    if (from == to) return rejected(PaneTabRefusal.SAME_SLOT)
    val source = group(from)
    val entry = source.tabs.firstOrNull { it.key == key }
        ?: return rejected(if (contains(key)) PaneTabRefusal.NOT_IN_GROUP else PaneTabRefusal.UNKNOWN_KEY)
    val destination = group(to)
    val index = atIndex ?: destination.tabs.size
    if (index !in 0..destination.tabs.size) return rejected(PaneTabRefusal.INDEX_OUT_OF_RANGE)
    val next = withGroup(from, source.removing(key))
        .withGroup(to, destination.insertAt(entry, index))
        .reconcilePending()
    return next.applied()
}

/**
 * Ungroups one tab back into the preview rail, keeping its window alive. The source group
 * selects the same adjacent tab as [moveTab] when the selected tab left; no close effect is sent.
 */
internal fun PaneTabState.moveTabToPreview(slot: PaneTabSlot, key: String): PaneTabChange {
    val group = group(slot)
    val entry = group.tabs.firstOrNull { it.key == key }
        ?: return rejected(if (contains(key)) PaneTabRefusal.NOT_IN_GROUP else PaneTabRefusal.UNKNOWN_KEY)
    if (previewRail.any { it.key == key }) return rejected(PaneTabRefusal.DUPLICATE_KEY)
    val next = withGroup(slot, group.removing(key))
        .let { it.copy(previewRail = it.previewRail + entry) }
        .reconcilePending()
    return next.applied()
}

private fun PaneTabGroup.insertAt(entry: PaneTabEntry, index: Int): PaneTabGroup {
    val updated = tabs.toMutableList().apply { add(index, entry) }
    val selected = selectedKey?.takeIf { key -> updated.any { it.key == key } }
    return PaneTabGroup(updated, selected)
}

/**
 * Removes one tab and computes the forced selection. A removed selected tab hands selection to
 * the successor at the same index (or the new last tab); a group that becomes empty has none.
 */
private fun PaneTabGroup.removing(key: String): PaneTabGroup {
    val index = indexOf(key)
    if (index < 0) return this
    val remaining = tabs.toMutableList().apply { removeAt(index) }
    val selected = when {
        selectedKey != key -> selectedKey?.takeIf { kept -> remaining.any { it.key == kept } }
        remaining.isEmpty() -> null
        index < remaining.size -> remaining[index].key
        else -> remaining.last().key
    }
    return PaneTabGroup(remaining, selected)
}
