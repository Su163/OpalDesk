package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/** Legacy multitask sends no new Binder fields; a canvas refresh explicitly identifies its lease. */
internal enum class SurfaceFitOwner(val extension: String?) {
    MULTITASK(null),
    CANVAS(BridgeProtocol.Presentation.CANVAS_AREA),
    RETURN_FROM_CANVAS(BridgeProtocol.Presentation.CANVAS_RESTORE);

    fun accepts(w: CompositorWindow): Boolean {
        if (!w.isLive || !w.taskVerified || w.isMinimized || w.isFullscreen || w.stageFrame || w.renderResolutionPinned) return false
        return when (this) {
            MULTITASK -> w.multitaskFrame == true
            CANVAS -> w.canvasFrame == true && w.canvasResizeAllowed && w.multitaskFrame != true && !w.stageParked
            RETURN_FROM_CANVAS -> w.canvasFrame == false && w.multitaskFrame != true && !w.stageParked
        }
    }

    fun changed(before: CompositorWindow, after: CompositorWindow): Boolean =
        before.isLive && before.taskVerified && accepts(after) && MultitaskSurfaceRefreshPolicy.sameSurface(before, after) &&
            (before.contentWidth != after.contentWidth || before.contentHeight != after.contentHeight) &&
            (this != RETURN_FROM_CANVAS || before.canvasFrame == true)
}

/** A native fit may update the output surface after Android has cached its old display projection. */
internal object MultitaskSurfaceRefreshPolicy {
    fun sameSurface(a: CompositorWindow, b: CompositorWindow): Boolean =
        a.windowId == b.windowId && a.appKey == b.appKey && a.displayId > 0 &&
            a.displayId == b.displayId && a.taskId > 0 && a.taskId == b.taskId &&
            a.displayUniqueId.isNotEmpty() && a.displayUniqueId == b.displayUniqueId &&
            a.surfaceGeneration > 0L && a.surfaceGeneration == b.surfaceGeneration

    fun sameCommittedFit(a: CompositorWindow, b: CompositorWindow, owner: SurfaceFitOwner = SurfaceFitOwner.MULTITASK): Boolean =
        sameSurface(a, b) && owner.accepts(b) &&
            a.contentWidth == b.contentWidth && a.contentHeight == b.contentHeight && a.contentDpi == b.contentDpi

    fun needsRefresh(orientedTemplate: Boolean, before: CompositorWindow, after: CompositorWindow): Boolean =
        orientedTemplate && SurfaceFitOwner.MULTITASK.changed(before, after)
}
