package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.lengsukq.opaldesk.prefs.StageRailPosition

/** Geometry captured on DOWN, before the scroll viewport or live thumbnail can change. */
internal data class StageArtHit(val visibleBounds: Rect, val flatPoint: Offset)

/** Reference identity is intentional: a late UP must never finish a later pickup of the same group. */
internal class StageRailGrab(
    val owner: StageRailPickupOwner,
    val epoch: Int,
    val down: Offset,
    val tileOrigin: Offset,
    val art: StageArtHit,
    val initialLift: Float,
) {
    val groupId: Int get() = owner.source.id
    private var pickedUp = false

    fun claim(): Boolean {
        if (pickedUp) return false
        pickedUp = true
        return true
    }

    fun topLeft(pointer: Offset, unfolded: Float): Offset =
        tileOrigin + (pointer - down) + (down - art.flatPoint) * unfolded.coerceIn(0f, 1f)

    fun unfolded(pointer: Offset, edge: StageRailPosition, travel: Float): Float {
        if (travel <= 0f || !travel.isFinite()) return 0f
        val delta = pointer - down
        val inward = when (edge) {
            StageRailPosition.TOP -> delta.y
            StageRailPosition.BOTTOM -> -delta.y
            StageRailPosition.LEFT -> delta.x
            StageRailPosition.RIGHT -> -delta.x
            StageRailPosition.AUTO -> 0f
        }
        val t = (inward / travel).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

@Stable
internal class StageRailCarry(val grab: StageRailGrab, position: Offset) {
    var pointer by mutableStateOf(position)
    var target by mutableStateOf<StageRailDrop?>(null)
    var returning by mutableStateOf(false)
}

/** Local presentation state only. Hover/animation never issue a group mutation or touch a surface. */
@Stable
internal class StageRailCarryState {
    var epoch by mutableIntStateOf(0)
        private set
    var current by mutableStateOf<StageRailCarry?>(null)
        private set
    var lifetime = StageRailLifetime()
        private set
    val draggingId: Int? get() = current?.takeUnless { it.returning }?.grab?.groupId

    fun begin(grab: StageRailGrab, pointer: Offset): Boolean {
        if (epoch != grab.epoch || draggingId != null || !grab.claim()) return false
        current = StageRailCarry(grab, pointer)
        return true
    }

    fun move(grab: StageRailGrab, pointer: Offset, target: StageRailDrop?) {
        val carry = active(grab) ?: return
        carry.pointer = pointer
        carry.target = target
    }

    /** Resolve the release again; neither the last hover nor an animation can commit a drop. */
    fun finish(grab: StageRailGrab, pointer: Offset, target: StageRailDrop?, animateReturn: Boolean,
        commit: (StageRailDrop) -> Unit) {
        val carry = active(grab) ?: return
        if (target == null) {
            carry.pointer = pointer
            cancel(grab, animateReturn)
        } else {
            current = null
            commit(target)
        }
    }

    fun cancel(grab: StageRailGrab, animateReturn: Boolean) {
        val carry = active(grab) ?: return
        carry.target = null
        if (animateReturn) carry.returning = true else current = null
    }

    fun returned(carry: StageRailCarry) {
        if (current === carry && carry.returning) current = null
    }

    /** Invalidate even a pressed but not-yet-dragged tile. No resume/thaw of historical input. */
    fun invalidate() {
        lifetime.invalidate()
        lifetime = StageRailLifetime()
        invalidateGesture()
    }

    /** Busy/animation may change because a released transaction was just admitted. */
    fun invalidateGesture() {
        current = null
        epoch++
    }

    private fun active(grab: StageRailGrab) =
        current?.takeIf { !it.returning && it.grab === grab && grab.epoch == epoch }
}
