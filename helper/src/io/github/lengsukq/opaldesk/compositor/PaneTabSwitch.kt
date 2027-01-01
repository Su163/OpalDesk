package io.github.lengsukq.opaldesk.compositor

/**
 * Selection switching is a two-step, stale-safe intent.
 *
 * [requestSwitch] records which tab the user asked for but never changes the committed
 * selection. The caller wakes or launches the target window, then calls [commitSwitch] with the
 * pending request id once that target is ready. A late confirmation for an older id is refused,
 * so it cannot overwrite a newer tap or committed selection. [cancelSwitch] leaves the current
 * selection untouched.
 */

/**
 * Starts (or supersedes) the pending switch for [slot]. The target must be a tab of that group;
 * tapping the already-selected tab cancels any pending switch instead. No selection changes and
 * no window is started here.
 */
internal fun PaneTabState.requestSwitch(slot: PaneTabSlot, key: String): PaneTabChange {
    val group = group(slot)
    if (!group.contains(key)) return rejected(if (contains(key)) PaneTabRefusal.NOT_IN_GROUP else PaneTabRefusal.UNKNOWN_KEY)
    if (group.selectedKey == key) return copy(pendingSwitch = null).applied()
    return withPendingSwitch(slot, key).applied()
}

/**
 * Commits the pending switch only when [requestId] is still the latest request and its target
 * still belongs to the requested group. Selection changes on this call alone; the pending intent
 * is cleared and `nextSwitchId` stays monotonic so later stale callbacks still mismatch.
 */
internal fun PaneTabState.commitSwitch(requestId: Long): PaneTabChange {
    val pending = pendingSwitch ?: return rejected(PaneTabRefusal.NO_PENDING_SWITCH)
    if (pending.requestId != requestId) return rejected(PaneTabRefusal.STALE_SWITCH)
    val group = group(pending.slot)
    if (!group.contains(pending.key) || group.selectedKey == pending.key) return rejected(PaneTabRefusal.STALE_SWITCH)
    val next = withGroup(pending.slot, group.copy(selectedKey = pending.key)).copy(pendingSwitch = null)
    return next.applied()
}

/**
 * Cancels the pending switch without changing the selection. Passing [requestId] only cancels
 * that exact request (a stale cancel cannot clear a newer intent); omitting it dismisses whatever
 * is currently pending. A null request id when nothing is pending is an accepted no-op.
 */
internal fun PaneTabState.cancelSwitch(requestId: Long? = null): PaneTabChange {
    val pending = pendingSwitch
    if (pending == null) return if (requestId == null) applied() else rejected(PaneTabRefusal.NO_PENDING_SWITCH)
    if (requestId != null && pending.requestId != requestId) return rejected(PaneTabRefusal.STALE_SWITCH)
    return copy(pendingSwitch = null).applied()
}

/** Registers a new pending switch; only the newest request id can ever be committed. */
internal fun PaneTabState.withPendingSwitch(slot: PaneTabSlot, key: String): PaneTabState =
    copy(pendingSwitch = PaneTabPendingSwitch(nextSwitchId, slot, key), nextSwitchId = nextSwitchId + 1)
