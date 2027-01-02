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
        val store = ProfileConfigStore
        store.hydrate(context)
        synchronized(store.lock) {
            val state = store.stateFlow.value
            if (state.activeSlotId != 0 || state.loadRevision != revision) return false
            val slots = state.slots.map { if (it.isLocalOnlySlot) it.copy(localCanvasResolution = normalized) else it }
            store.persistSlotsLocked(context, state.copy(slots = slots,
                workingConfig = state.workingConfig.copy(localCanvasResolution = normalized))) {
                check(store.stateFlow.value.activeSlotId == 0 && store.stateFlow.value.loadRevision == revision)
            }
            return true
        }
    }
}
