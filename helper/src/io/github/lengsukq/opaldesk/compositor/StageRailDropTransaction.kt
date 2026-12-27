package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/** Profile and renderer identity are independent of similarly named or numbered groups. */
internal data class StageRailScope(
    val slot: Int, val revision: Long?, val grant: DesktopRenderGrant?, val renderer: Long,
)

private data class StageRailMember(
    val appKey: String, val task: Int, val display: Int, val uniqueDisplay: String,
    val verified: Boolean, val minimized: Boolean,
) {
    constructor(window: CompositorWindow) : this(window.appKey, window.taskId, window.displayId,
        window.displayUniqueId, window.taskVerified, window.isMinimized)
}

private data class StageRailGroupOwner(val group: StageTaskGroup, val members: Map<Int, StageRailMember>) {
    fun matches(groups: StageTaskGroups, scene: CompositorScene): Boolean =
        groups.groups.any { it == group } && capture(group, scene) == this

    companion object {
        fun capture(group: StageTaskGroup, scene: CompositorScene): StageRailGroupOwner? {
            val windows = scene.windows.filter { it.windowId in group.windows }
            if (windows.size != group.windows.size || windows.map { it.windowId }.toSet() != group.windows) return null
            return StageRailGroupOwner(group, windows.associate { it.windowId to StageRailMember(it) })
        }
    }
}

/** The preview occupants, including a potential reorder destination, are fixed at DOWN.
 * Frame/animation/z-order changes alone are not ownership changes. Deferred members are
 * protected by the exact group snapshot; they need not have a VD allocated. */
internal class StageRailPickupOwner private constructor(
    private val sourceOwner: StageRailGroupOwner,
    private val activeOwner: StageRailGroupOwner,
    private val destinations: Map<Int, StageRailGroupOwner>,
    private val scope: StageRailScope,
) {
    val source: StageTaskGroup get() = sourceOwner.group
    val active: StageTaskGroup get() = activeOwner.group
    val revision: Long? get() = scope.revision

    fun matches(groups: StageTaskGroups?, current: StageRailScope, scene: CompositorScene,
        drop: StageRailDrop? = null): Boolean {
        if (groups == null || current != scope || groups.activeId != active.id ||
            !sourceOwner.matches(groups, scene) || !activeOwner.matches(groups, scene)) return false
        return when (drop) {
            is StageRailDrop.Reorder -> destinations[drop.targetId]?.matches(groups, scene) == true
            else -> true
        }
    }

    companion object {
        fun capture(source: StageTaskGroup, groups: StageTaskGroups, scope: StageRailScope,
            scene: CompositorScene): StageRailPickupOwner? {
            if (scope.revision == null || source.id == groups.activeId || source !in groups.groups) return null
            val lifted = StageRailGroupOwner.capture(source, scene) ?: return null
            val active = StageRailGroupOwner.capture(groups.active, scene) ?: return null
            val destinations = groups.groups.filter { it.id != source.id && it.id != groups.activeId && it.hasMembers }
                .mapNotNull { StageRailGroupOwner.capture(it, scene)?.let { owner -> it.id to owner } }.toMap()
            return StageRailPickupOwner(lifted, active, destinations, scope)
        }
    }
}

/** Invalidation survives focus loss followed by immediate regain, even after pointer UP. */
internal class StageRailLifetime {
    @Volatile var valid = true
        private set

    fun invalidate() { valid = false }
}

/** A release is neither a menu command nor a new drop inferred from current groups.
 * Admission is one-use; the same immutable owner is rechecked before asynchronous IPC. */
internal class StageRailDropRequest(
    val owner: StageRailPickupOwner, val drop: StageRailDrop, private val lifetime: StageRailLifetime,
) {
    private var consumed = false

    fun matches(groups: StageTaskGroups?, scope: StageRailScope, scene: CompositorScene): Boolean =
        lifetime.valid && owner.matches(groups, scope, scene, drop)

    fun consume(groups: StageTaskGroups?, scope: StageRailScope, scene: CompositorScene): Boolean {
        if (consumed) return false
        consumed = true
        return matches(groups, scope, scene)
    }
}
