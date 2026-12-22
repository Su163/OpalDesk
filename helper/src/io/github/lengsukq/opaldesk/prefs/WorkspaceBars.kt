package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/** A null layout inherits the existing shared preferences; requesting independence snapshots them. */
data class WorkspaceBars(val position: DockPosition, val topVisible: Boolean) {
    fun withTopBar(visible: Boolean) = copy(
        position = if (visible && position == DockPosition.TOP) DockPosition.BOTTOM else position,
        topVisible = visible,
    )

    companion object {
        internal fun fromSaved(edge: Any?, top: Any?): WorkspaceBars? {
            val position = DockPosition.entries.firstOrNull { it.name == edge } ?: return null
            val visible = top as? Boolean ?: return null
            return WorkspaceBars(position, visible).withTopBar(visible)
        }
    }
}

internal enum class BarLayoutWrite { SAVED, DOCK_MOVED, EDGE_OCCUPIED, FAILED }

internal object WorkspaceBarsStore {
    @Composable
    fun dockConfig(context: Context): DockCustomizationConfig {
        val shared by DockCustomizationStore.observe(context).collectAsState()
        val layout = currentWorkspaceSlotAppearance().bars ?: return shared
        return if (shared.position == layout.position) shared else shared.copy(position = layout.position)
    }

    @Composable
    fun topBarVisible(): Boolean {
        val shared by AppPrefs.topBarVisibleFlow.collectAsState()
        return currentWorkspaceSlotAppearance().bars?.topVisible ?: shared
    }

    fun setIndependent(context: Context, owner: ProfileStoreState, enabled: Boolean): Boolean {
        val shared = WorkspaceBars(DockCustomizationStore.observe(context).value.position, AppPrefs.isTopBarVisible(context))
        return write(context, owner) { if (enabled) it ?: shared.withTopBar(shared.topVisible) else null }
    }

    fun setPosition(context: Context, edge: DockPosition, visibleTop: Boolean): BarLayoutWrite {
        ProfileConfigStore.hydrate(context)
        val owner = ProfileConfigStore.stateFlow.value
        val bars = owner.workingConfig.appearance.bars
        if (bars == null) {
            return if (DockCustomizationStore.setPositionIfAllowed(context, edge, visibleTop)) BarLayoutWrite.SAVED
                else BarLayoutWrite.EDGE_OCCUPIED
        }
        if (!DockCustomizationStore.isPositionAllowed(edge, visibleTop || bars.topVisible)) return BarLayoutWrite.EDGE_OCCUPIED
        return if (write(context, owner) { it?.copy(position = edge) }) BarLayoutWrite.SAVED else BarLayoutWrite.FAILED
    }

    fun setTopVisible(context: Context, visible: Boolean): BarLayoutWrite {
        ProfileConfigStore.hydrate(context)
        val owner = ProfileConfigStore.stateFlow.value
        val bars = owner.workingConfig.appearance.bars
        val moved = if (bars == null) {
            val migrate = visible && DockCustomizationStore.migrateOffTopIfNeeded(context)
            AppPrefs.setTopBarVisible(context, visible)
            migrate
        } else {
            if (!write(context, owner) { it?.withTopBar(visible) }) return BarLayoutWrite.FAILED
            visible && bars.position == DockPosition.TOP
        }
        return if (moved) BarLayoutWrite.DOCK_MOVED else BarLayoutWrite.SAVED
    }

    /** Resetting shared Dock styling must not also move another slot's shared Dock. */
    fun resetDock(context: Context): Boolean {
        ProfileConfigStore.hydrate(context)
        val owner = ProfileConfigStore.stateFlow.value
        val independent = owner.workingConfig.appearance.bars != null
        if (independent && !write(context, owner) { it?.copy(position = DockPosition.BOTTOM) }) return false
        DockCustomizationStore.reset(context, preservePosition = independent)
        return true
    }

    private fun write(context: Context, owner: ProfileStoreState, change: (WorkspaceBars?) -> WorkspaceBars?): Boolean =
        ProfileConfigStore.updateSlotAppearance(context, owner.activeSlotId, owner.loadRevision, false, { true }) {
            it.copy(bars = change(it.bars))
        }
}
