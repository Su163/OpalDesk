package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/**
 * Pure UI-side policy for the dual-main pane tab bars.
 *
 * The persisted model in [PaneTabState] never reads the scene. This file adds the read-only
 * scene interpretation the bars need: which runtime window backs a tab, whether a switch target
 * is actually ready to be shown, which status marks to draw, and how model state is reconciled
 * with the current main panes without ever launching, waking or closing anything by itself.
 */

/** Readiness of one tab target, derived only from the current scene and rendered-surface facts. */
internal enum class PaneTabUiReadiness {
    NOT_LOADED,
    AMBIGUOUS,
    WAITING_DISPLAY,
    WAITING_TASK,
    WAITING_FRAME,
    READY,
}

/** Presentation facts for one tab chip. */
internal data class PaneTabMarks(
    val selected: Boolean = false,
    val pending: Boolean = false,
    val unloaded: Boolean = false,
    val hibernated: Boolean = false,
    val minimized: Boolean = false,
    val manualProtected: Boolean = false,
    val temporaryProtected: Boolean = false,
    val appProtected: Boolean = false,
) {
    val protected: Boolean get() = manualProtected || temporaryProtected || appProtected
    val sleeping: Boolean get() = hibernated || minimized
}

/** A window (or an unloaded preview entry) that can be added as a tab of one group. */
internal data class PaneTabCandidate(
    val entry: PaneTabEntry,
    val fromPreview: Boolean,
    val window: CompositorWindow?,
)

/** Runtime resolution of a tab identity; two matches are ambiguous and never guessed between. */
internal data class PaneTabResolution(val window: CompositorWindow?, val ambiguous: Boolean) {
    val loaded: Boolean get() = window != null
}

/** Next state after reconciling the persisted groups with the scene's main panes. */
internal data class PaneTabReconcile(
    val state: PaneTabState,
    val seeded: Set<PaneTabSlot>,
)

internal object PaneTabUiPolicy {
    fun other(slot: PaneTabSlot): PaneTabSlot =
        if (slot == PaneTabSlot.PRIMARY) PaneTabSlot.SECONDARY else PaneTabSlot.PRIMARY

    /** The single runtime twin of [entry]; ambiguity is reported, never resolved by a guess. */
    fun resolution(entry: PaneTabEntry, windows: List<CompositorWindow>): PaneTabResolution {
        val matches = windows.filter(entry::matches)
        return when (matches.size) {
            1 -> PaneTabResolution(matches[0], ambiguous = false)
            0 -> PaneTabResolution(null, ambiguous = false)
            else -> PaneTabResolution(null, ambiguous = true)
        }
    }

    /**
     * A target is committable only once the same identity has a real display, a verified task and
     * a rendered first frame. A hibernated/minimized window still waiting for its display or
     * surface stays in [WAITING_FRAME]; nothing is committed on a stale snapshot alone.
     */
    fun readiness(window: CompositorWindow?, rendered: Boolean, ambiguous: Boolean = false): PaneTabUiReadiness =
        when {
            ambiguous -> PaneTabUiReadiness.AMBIGUOUS
            window == null -> PaneTabUiReadiness.NOT_LOADED
            window.displayId <= 0 -> PaneTabUiReadiness.WAITING_DISPLAY
            !window.taskVerified -> PaneTabUiReadiness.WAITING_TASK
            !window.isLive -> PaneTabUiReadiness.WAITING_FRAME
            window.contentWidth <= 0 || window.contentHeight <= 0 -> PaneTabUiReadiness.WAITING_FRAME
            !rendered -> PaneTabUiReadiness.WAITING_FRAME
            else -> PaneTabUiReadiness.READY
        }

    /** Status marks come from scene fields only; an unloaded tab is never reported as protected. */
    fun marks(entry: PaneTabEntry, window: CompositorWindow?, selected: Boolean, pending: Boolean): PaneTabMarks =
        PaneTabMarks(
            selected = selected,
            pending = pending,
            unloaded = window == null,
            hibernated = window?.isHibernated == true,
            minimized = window?.isMinimized == true && window.isHibernated.not(),
            manualProtected = window?.manualProtected == true,
            temporaryProtected = window?.temporaryProtected == true,
            appProtected = window?.appProtected == true,
        )

    /** Display name: launcher label first, then the daemon title, then the package's leaf name. */
    fun title(entry: PaneTabEntry, window: CompositorWindow?, appLabels: Map<String, String>): String {
        val label = appLabels[entry.appKey]?.trim().orEmpty()
        if (label.isNotEmpty()) return label
        val title = window?.title?.trim().orEmpty()
        if (title.isNotEmpty()) return title
        return entry.pkg.substringAfterLast('.').ifBlank { entry.pkg }
    }

    /**
     * Reconciles persisted groups with the windows currently occupying the two main panes.
     *
     * 1. Each slot seeds exactly once from its current main window. Seeding is remembered in
     *    [seeded], so an explicitly emptied group is never silently refilled later.
     * 2. A reciprocal pane swap moves selection with the windows.
     * 3. A main window that is already a tab of its slot becomes the committed selection.
     * 4. With [adoptUngrouped], a stable main window that belongs to no group and no preview
     *    entry is adopted as that slot's selected tab (normal rail clicks keep working).
     *
     * Pending switches short-circuit steps 2-4 so a late reconciliation cannot overwrite an
     * explicit, in-flight request. Unloaded tabs are kept untouched.
     */
    fun reconcile(
        state: PaneTabState,
        mains: List<PaneTabEntry?>,
        seeded: Set<PaneTabSlot>,
        windows: List<CompositorWindow>,
        adoptUngrouped: Boolean,
    ): PaneTabReconcile {
        var next = state
        val nowSeeded = seeded.toMutableSet()

        fun select(slot: PaneTabSlot, key: String): Boolean {
            val group = next.group(slot)
            if (!group.contains(key) || group.selectedKey == key) return false
            val pending = next.pendingSwitch
            if (pending != null && (pending.slot == slot || pending.key == key)) return false
            next = next.withGroup(slot, group.copy(selectedKey = key))
            return true
        }

        for (slot in PaneTabSlot.entries) {
            if (slot in nowSeeded) continue
            val entry = mains.getOrNull(slot.ordinal) ?: continue
            when {
                next.group(slot).contains(entry.key) -> nowSeeded += slot
                next.isInPreview(entry.key) -> {
                    val moved = next.addFromPreview(slot, entry.key)
                    if (moved.accepted) {
                        next = moved.state
                        select(slot, entry.key)
                        nowSeeded += slot
                    }
                }
                // Owned by the other group: never create a duplicate identity.
                next.contains(entry.key) -> nowSeeded += slot
                else -> {
                    val added = next.addTab(slot, entry)
                    if (added.accepted) {
                        next = added.state
                        select(slot, entry.key)
                        nowSeeded += slot
                    }
                }
            }
        }
        if (next.pendingSwitch != null) return PaneTabReconcile(next, nowSeeded)

        val primaryMain = mains.getOrNull(PaneTabSlot.PRIMARY.ordinal)
        val secondaryMain = mains.getOrNull(PaneTabSlot.SECONDARY.ordinal)
        val primarySelected = next.primary.selected
        val secondarySelected = next.secondary.selected
        if (primaryMain != null && secondaryMain != null &&
            primarySelected != null && secondarySelected != null &&
            primaryMain.key == secondarySelected.key && secondaryMain.key == primarySelected.key
        ) {
            // A reciprocal pane swap moves the windows to the other physical slot, so the whole
            // groups (tabs + committed selections) follow them and both slots stay valid.
            next = next.copy(primary = next.secondary, secondary = next.primary)
        }

        for (slot in PaneTabSlot.entries) {
            val entry = mains.getOrNull(slot.ordinal) ?: continue
            select(slot, entry.key)
        }

        if (adoptUngrouped) {
            for (slot in PaneTabSlot.entries) {
                val entry = mains.getOrNull(slot.ordinal) ?: continue
                if (next.group(slot).contains(entry.key) || next.contains(entry.key)) continue
                val added = next.addTab(slot, entry)
                if (added.accepted) {
                    next = added.state
                    select(slot, entry.key)
                }
            }
        }
        return PaneTabReconcile(next, nowSeeded)
    }

    /**
     * Windows and unloaded preview entries that can still be grouped. [excludeIds] keeps the
     * other main pane's window out of this group's add menu.
     */
    fun candidates(
        state: PaneTabState,
        windows: List<CompositorWindow>,
        excludeIds: Set<Int> = emptySet(),
    ): List<PaneTabCandidate> {
        val out = mutableListOf<PaneTabCandidate>()
        val seen = hashSetOf<String>()
        for (entry in state.previewRail) {
            val window = entry.windowIn(windows)
            if (window != null && window.windowId in excludeIds) continue
            if (seen.add(entry.key)) out += PaneTabCandidate(entry, fromPreview = true, window = window)
        }
        for (window in windows) {
            if (window.windowId in excludeIds) continue
            val entry = PaneTabEntry.from(window) ?: continue
            if (state.contains(entry.key) || !seen.add(entry.key)) continue
            out += PaneTabCandidate(entry, fromPreview = false, window = window)
        }
        return out
    }

    /**
     * True when the other slot's committed selection (if its window is loaded) still occupies
     * that slot. A switch must never silently take over the other group's main pane.
     */
    fun otherSlotIntact(
        state: PaneTabState,
        slot: PaneTabSlot,
        mainIds: List<Int>,
        windows: List<CompositorWindow>,
    ): Boolean {
        val other = other(slot)
        val selected = state.group(other).selected ?: return true
        val window = selected.windowIn(windows) ?: return true
        return mainIds.getOrNull(other.ordinal) == window.windowId
    }

    /** Menu hints for one candidate: preview rail, background/hidden, or the ungrouped main. */
    fun candidateHint(candidate: PaneTabCandidate, mainIds: List<Int>, zh: Boolean): String = when {
        candidate.window == null -> if (zh) "未加载 · 不启动应用" else "Not loaded · will not launch"
        candidate.window.windowId in mainIds -> if (zh) "当前主窗" else "Current main"
        candidate.fromPreview -> if (zh) "来自预览栏" else "From preview rail"
        candidate.window.isMinimized || candidate.window.isHibernated -> if (zh) "后台/休眠" else "Background / hibernated"
        else -> if (zh) "已打开窗口" else "Open window"
    }
}
