package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/**
 * Durable identity and launch metadata of one pane tab.
 *
 * [key] follows the workspace-memory identity already used by `WorkspaceSnapshotPolicy.key`:
 * the canonical app key from [AppProfileKey.format] (package, Android user, pinned shortcut)
 * plus the `#w<slot>` instance suffix. Including the shortcut keeps a pinned shortcut from
 * colliding with the plain launcher window of the same package. The normalized [profileType]
 * and [activityClass] describe how the tab launches; they never split an app identity.
 *
 * Window, task, display and frame fields are deliberately absent. An unloaded or restored tab
 * keeps its identity without a runtime window, and a re-created window is resolved by identity
 * rather than a stale `windowId`.
 */
internal data class PaneTabEntry(
    val pkg: String,
    val userId: Int = 0,
    val profileType: String = AppProfileKey.PROFILE_PRIMARY,
    val shortcutId: String = "",
    val geometryInstanceSlot: Int = 0,
    val activityClass: String = "",
) {
    /** Canonical app-profile key used for catalog and icon lookup. */
    val appKey: String get() = AppProfileKey.format(pkg, userId, shortcutId)

    /** Durable tab identity; equal to `WorkspaceSnapshotPolicy.key(window)` for the same window. */
    val key: String get() = tabKey(appKey, geometryInstanceSlot)

    /** Only the canonical form produced by [of]; every state and codec entry is canonical. */
    val isValid: Boolean get() =
        pkg == pkg.trim() && pkg.length in 1..MAX_PACKAGE_LENGTH && PACKAGE.matches(pkg) &&
            userId >= 0 &&
            profileType == AppProfileKey.normalizeProfileType(profileType, userId) &&
            (shortcutId.isEmpty() || AppProfileKey.isSupportedShortcutId(shortcutId)) &&
            geometryInstanceSlot in 0..MAX_INSTANCE_SLOT &&
            activityClass.length <= MAX_ACTIVITY_CLASS_LENGTH &&
            (activityClass.isEmpty() || ACTIVITY_CLASS.matches(activityClass))

    /** Trims the package and normalizes the descriptive profile label; structural errors stay invalid. */
    fun canonical(): PaneTabEntry = copy(
        pkg = pkg.trim(),
        profileType = AppProfileKey.normalizeProfileType(profileType, userId),
    )

    /**
     * Resolves the runtime twin by persistent identity only. Focus, z-order, frame, snapshot,
     * window/task/display ids and the descriptive profile label cannot change ownership.
     */
    fun matches(window: CompositorWindow): Boolean = key == window.paneTabKey()

    /**
     * The single live window for this tab. Two matches mean the daemon reported an ambiguous
     * identity, so nothing is connected rather than guessing a same-named window.
     */
    fun windowIn(windows: List<CompositorWindow>): CompositorWindow? = windows.filter(::matches).singleOrNull()

    /**
     * Converts to the persisted window record. When [template] is supplied, every geometry,
     * presentation and task field of that record is kept and only the identity fields are
     * refreshed. A plain [SavedLayoutWindow] has no shortcut/profile fields in R1, so use
     * [PaneTabCodec] when that launch metadata must survive persistence too.
     */
    fun toSavedWindow(template: SavedLayoutWindow? = null): SavedLayoutWindow {
        val base = template ?: SavedLayoutWindow(pkg = pkg)
        return base.copy(
            pkg = pkg,
            activityClass = activityClass,
            userId = userId,
            geometryInstanceSlot = geometryInstanceSlot,
        )
    }

    companion object {
        const val MAX_PACKAGE_LENGTH = 255
        const val MAX_ACTIVITY_CLASS_LENGTH = 512
        const val MAX_INSTANCE_SLOT = 9999

        private val PACKAGE = Regex("[A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)*")
        private val ACTIVITY_CLASS = Regex("[A-Za-z0-9_.$]+")

        /** Canonical entry, or null when any field would be unsafe to persist or match. */
        fun of(
            pkg: String,
            userId: Int = 0,
            profileType: String = AppProfileKey.PROFILE_PRIMARY,
            shortcutId: String = "",
            geometryInstanceSlot: Int = 0,
            activityClass: String = "",
        ): PaneTabEntry? = PaneTabEntry(
            pkg = pkg.trim(),
            userId = userId,
            profileType = AppProfileKey.normalizeProfileType(profileType, userId),
            shortcutId = shortcutId,
            geometryInstanceSlot = geometryInstanceSlot,
            activityClass = activityClass,
        ).takeIf { it.isValid }

        /** Runtime window to tab identity; window/task/display ids are intentionally dropped. */
        fun from(window: CompositorWindow): PaneTabEntry? = of(
            pkg = window.pkg,
            userId = window.userId,
            profileType = window.profileType,
            shortcutId = window.shortcutId,
            geometryInstanceSlot = window.geometryInstanceSlot,
            activityClass = window.activityClass,
        )

        /** Saved window record to tab identity; R1 saved records carry no shortcut id. */
        fun from(saved: SavedLayoutWindow): PaneTabEntry? = of(
            pkg = saved.pkg,
            userId = saved.userId,
            geometryInstanceSlot = saved.geometryInstanceSlot,
            activityClass = saved.activityClass,
        )
    }
}

/**
 * Runtime twin of [PaneTabEntry.key]. Mirrors `WorkspaceSnapshotPolicy.key` exactly so tabs,
 * snapshot restore and the live scene all compare the same persistent identity.
 */
internal fun CompositorWindow.paneTabKey(): String = tabKey(appKey, geometryInstanceSlot)

private fun tabKey(appKey: String, geometryInstanceSlot: Int): String =
    appKey + if (geometryInstanceSlot > 0) "#w$geometryInstanceSlot" else ""
