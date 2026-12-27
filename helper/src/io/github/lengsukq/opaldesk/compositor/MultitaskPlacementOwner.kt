package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/** The same cell identity protects placement and divider commits. Titles, focus, frames and
 * snapshots are deliberately excluded so normal rendering does not restart a gesture. */
internal data class MultitaskCellIdentity(
    val id: Int, val app: String, val task: Int, val display: Int, val uniqueDisplay: String,
    val minimized: Boolean, val verified: Boolean,
) {
    constructor(w: CompositorWindow) : this(w.windowId, w.appKey, w.taskId, w.displayId,
        w.displayUniqueId, w.isMinimized, w.taskVerified)

    fun stillIn(scene: CompositorScene) = scene.windows.any {
        id == it.windowId && app == it.appKey && task == it.taskId && display == it.displayId &&
            uniqueDisplay == it.displayUniqueId && minimized == it.isMinimized && verified == it.taskVerified
    }
}

/** A layout may look identical after switching profiles or replacing a task. A gesture belongs
 * to the occupants at DOWN, not to whichever app inherits their rectangles before UP. */
internal class MultitaskPlacementOwner private constructor(
    private val generation: Long,
    private val slot: Int,
    private val revision: Long,
    private val viewport: Viewport,
    private val emptyMain: Boolean,
    private val newRail: Boolean,
    private val source: MultitaskCellIdentity?,
    private val destinations: Map<Int, MultitaskCellIdentity>,
) {
    private data class Viewport(val width: Int, val height: Int, val dpi: Int, val renderer: Long) {
        constructor(scene: CompositorScene) : this(scene.canvasWidth, scene.canvasHeight, scene.canvasDpi,
            scene.chromeRendererGeneration)
    }

    fun ownsSource(now: Long, profile: ProfileStoreState, scene: CompositorScene) =
        generation == now && slot == profile.activeSlotId && revision == profile.loadRevision &&
            viewport == Viewport(scene) && source?.stillIn(scene) != false

    fun ownsDestination(id: Int?, scene: CompositorScene) = when (id) {
        null -> true // Outside all cells or over the separate, stronger close target.
        0 -> emptyMain && scene.visibleWindows.isEmpty()
        MultitaskLayout.NEW_RAIL_TARGET -> newRail
        else -> destinations[id]?.stillIn(scene) == true
    }

    companion object {
        fun stillOccupiesCell(window: CompositorWindow, scene: CompositorScene) = MultitaskCellIdentity(window).stillIn(scene)

        fun capture(
            generation: Long, profile: ProfileStoreState, scene: CompositorScene,
            source: CompositorWindow?, layout: MultitaskLayout,
        ): MultitaskPlacementOwner? {
            val lifted = source?.let(::MultitaskCellIdentity)
            if (lifted?.stillIn(scene) == false) return null
            val destinations = scene.visibleWindows.filter { it.windowId in layout.slots }
                .associate { it.windowId to MultitaskCellIdentity(it) }
            return MultitaskPlacementOwner(generation, profile.activeSlotId, profile.loadRevision, Viewport(scene),
                layout.order.isEmpty(), layout.newAppRail != null, lifted, destinations)
        }
    }
}
