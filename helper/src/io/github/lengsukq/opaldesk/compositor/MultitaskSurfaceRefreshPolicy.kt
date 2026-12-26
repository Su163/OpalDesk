package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/** A native fit may update the output surface after Android has cached its old display projection. */
internal object MultitaskSurfaceRefreshPolicy {
    fun sameSurface(a: CompositorWindow, b: CompositorWindow): Boolean =
        a.windowId == b.windowId && a.appKey == b.appKey && a.displayId > 0 &&
            a.displayId == b.displayId && a.taskId > 0 && a.taskId == b.taskId &&
            a.displayUniqueId.isNotEmpty() && a.displayUniqueId == b.displayUniqueId &&
            a.surfaceGeneration > 0L && a.surfaceGeneration == b.surfaceGeneration

    private fun eligible(window: CompositorWindow): Boolean =
        window.isLive && window.taskVerified && !window.isMinimized && !window.isFullscreen &&
            window.multitaskFrame == true && !window.stageFrame && !window.renderResolutionPinned

    fun sameCommittedFit(a: CompositorWindow, b: CompositorWindow): Boolean =
        sameSurface(a, b) && eligible(b) &&
            a.contentWidth == b.contentWidth && a.contentHeight == b.contentHeight && a.contentDpi == b.contentDpi

    fun needsRefresh(orientedTemplate: Boolean, before: CompositorWindow, after: CompositorWindow): Boolean =
        orientedTemplate && before.isLive && before.taskVerified && eligible(after) &&
            sameSurface(before, after) &&
            (before.contentWidth != after.contentWidth || before.contentHeight != after.contentHeight)
}
