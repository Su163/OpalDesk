package io.github.lengsukq.opaldesk.compositor

/** Where a tab group sits on the canvas for the current dual-main preset. */
internal enum class PaneTabEdge { LEFT, RIGHT, TOP, BOTTOM }

internal enum class PaneTabAxis { HORIZONTAL, VERTICAL }

/** Resolved rendering slots of the two fixed tab groups for one supported preset. */
internal data class PaneTabLayoutCapability(
    val preset: MultitaskPreset,
    val axis: PaneTabAxis,
    val primaryEdge: PaneTabEdge,
    val secondaryEdge: PaneTabEdge,
) {
    val edges: Map<PaneTabSlot, PaneTabEdge>
        get() = linkedMapOf(PaneTabSlot.PRIMARY to primaryEdge, PaneTabSlot.SECONDARY to secondaryEdge)

    fun edge(slot: PaneTabSlot): PaneTabEdge = when (slot) {
        PaneTabSlot.PRIMARY -> primaryEdge
        PaneTabSlot.SECONDARY -> secondaryEdge
    }

    fun slotAt(edge: PaneTabEdge): PaneTabSlot? = when (edge) {
        primaryEdge -> PaneTabSlot.PRIMARY
        secondaryEdge -> PaneTabSlot.SECONDARY
        else -> null
    }
}

/**
 * Tab groups exist only for the dual-main layouts: TWIN / TWIN_LEFT (two side-by-side mains) and
 * STACKED / STACKED_RIGHT (two stacked mains). Custom grids, other multitask presets and free-form
 * windows keep their current interaction. A missing capability never discards state: the same
 * groups and selections stay alive until a supported layout returns.
 *
 * Rotation is a pure edge remap. [PaneTabSlot.PRIMARY] keeps the left/top position and
 * [PaneTabSlot.SECONDARY] the right/bottom position, so a twin → stacked rotation maps
 * left → top and right → bottom without rewriting either group.
 */
internal object PaneTabLayouts {
    val supportedPresets: Set<MultitaskPreset> = setOf(
        MultitaskPreset.TWIN,
        MultitaskPreset.TWIN_LEFT,
        MultitaskPreset.STACKED,
        MultitaskPreset.STACKED_RIGHT,
    )

    fun supports(preset: MultitaskPreset?): Boolean = preset in supportedPresets

    /** A planned layout hosts tabs only when its resolved preset is dual-main with two main slots. */
    fun supports(layout: MultitaskLayout?): Boolean =
        layout != null && supports(layout.preset) && layout.mainCapacity == 2

    fun capability(preset: MultitaskPreset?): PaneTabLayoutCapability? = when (preset) {
        MultitaskPreset.TWIN, MultitaskPreset.TWIN_LEFT ->
            PaneTabLayoutCapability(preset, PaneTabAxis.HORIZONTAL, PaneTabEdge.LEFT, PaneTabEdge.RIGHT)
        MultitaskPreset.STACKED, MultitaskPreset.STACKED_RIGHT ->
            PaneTabLayoutCapability(preset, PaneTabAxis.VERTICAL, PaneTabEdge.TOP, PaneTabEdge.BOTTOM)
        else -> null
    }

    fun capability(layout: MultitaskLayout?): PaneTabLayoutCapability? =
        layout?.takeIf(::supports)?.let { capability(it.preset) }

    fun edge(preset: MultitaskPreset?, slot: PaneTabSlot): PaneTabEdge? = capability(preset)?.edge(slot)

    /**
     * Edges of each slot before and after a rotation between two supported presets. Returns null
     * when either preset cannot host tabs; the caller keeps its state in that case.
     */
    fun rotation(
        from: MultitaskPreset?,
        to: MultitaskPreset?,
    ): Map<PaneTabSlot, Pair<PaneTabEdge, PaneTabEdge>>? {
        val before = capability(from) ?: return null
        val after = capability(to) ?: return null
        return linkedMapOf(
            PaneTabSlot.PRIMARY to (before.primaryEdge to after.primaryEdge),
            PaneTabSlot.SECONDARY to (before.secondaryEdge to after.secondaryEdge),
        )
    }
}
