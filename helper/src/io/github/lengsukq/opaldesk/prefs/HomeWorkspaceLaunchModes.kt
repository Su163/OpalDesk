package io.github.lengsukq.opaldesk.prefs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Home selection is session-local and does not write a slot's saved startup mode. */
internal class HomeWorkspaceLaunchModes {
    private val _bySlot = MutableStateFlow<Map<Int, WorkspaceLaunchMode>>(emptyMap())
    val bySlot = _bySlot.asStateFlow()

    fun choose(slotId: Int, mode: WorkspaceLaunchMode?) {
        if (slotId !in 0 until ProfileConfigStore.SLOT_COUNT) return
        _bySlot.update { if (mode == null) it - slotId else it + (slotId to mode) }
    }

    fun selected(slotId: Int): WorkspaceLaunchMode? = _bySlot.value[slotId]
}

internal val homeWorkspaceLaunchModes = HomeWorkspaceLaunchModes()

internal fun homeModeForNextLaunch(): WorkspaceLaunchMode? =
    homeWorkspaceLaunchModes.selected(ProfileConfigStore.stateFlow.value.activeSlotId)

/** Physical fallbacks use the mode frozen on their launch token, never the latest Home selection. */
internal fun resolveExternalWorkspaceLaunchMode(
    rawExplicitMode: String?, targetDisplayId: Int, physicalToken: Long, newRemoteDesktop: Boolean,
    findPhysicalMode: (Int, Long) -> WorkspaceLaunchMode?,
    selectedAtEntry: () -> WorkspaceLaunchMode?,
): WorkspaceLaunchMode? = WorkspaceLaunchMode.parse(rawExplicitMode) ?: when {
    physicalToken > 0 -> findPhysicalMode(targetDisplayId, physicalToken)
    newRemoteDesktop -> selectedAtEntry()
    else -> null
}
