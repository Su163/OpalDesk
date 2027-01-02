package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import io.github.lengsukq.opaldesk.external.CustomResolutionPolicy
import io.github.lengsukq.opaldesk.external.CustomResolutionSpec

internal fun WorkspaceProfileConfig.withoutPhysicalOutput() = copy(
    autoCustomResolutionEnabled = false, customResolution = null, externalNative1To1 = false,
)

/** Local canvas dimensions are not an EDID mode and are never passed to display-mode IPC. */
internal object LocalCanvasResolutionPrefs {
    fun parse(width: Int, height: Int): CustomResolutionSpec? =
        CustomResolutionPolicy.sanitize(width, height)?.takeIf { it.width == width && it.height == height }

    /** Reject a delayed click from a replaced profile. Reset is explicit; invalid input is never reset. */
    fun save(context: Context?, revision: Long, spec: CustomResolutionSpec?): Boolean {
        val normalized = if (spec != null) parse(spec.width, spec.height) ?: return false else null
        return ProfileConfigStore.editActiveResolution(context, 0, revision) { it.copy(localCanvasResolution = normalized) }
    }
}

/** Saved and unsaved slot fields stay separate. Publish only after the atomic file write succeeds. */
internal fun ProfileConfigStore.editActiveResolution(context: Context?, slot: Int, revision: Long,
    edit: (WorkspaceProfileConfig) -> WorkspaceProfileConfig): Boolean {
    hydrate(context)
    synchronized(lock) {
        val state = stateFlow.value
        if (state.activeSlotId != slot || state.workingConfig.id != slot || state.loadRevision != revision) return false
        val slots = state.slots.map { if (it.id == slot) edit(it) else it }
        return try {
            persistSlotsLocked(context, state.copy(slots = slots, workingConfig = edit(state.workingConfig))) {
                check(stateFlow.value.activeSlotId == slot && stateFlow.value.loadRevision == revision)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
