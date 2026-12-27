package io.github.lengsukq.opaldesk.fileshelf

import io.github.lengsukq.opaldesk.protocol.CompositorWindow

/** Only the recipient last painted for this particular gesture may receive its files. */
internal class FileShelfDropGuard {
    class Gesture internal constructor(val files: Set<String>) {
        internal var hovered: CompositorWindow? = null
        internal var painted: CompositorWindow? = null
    }

    private var active: Gesture? = null

    fun begin(files: Set<String>): Gesture? {
        if (active != null || files.isEmpty()) return null
        return Gesture(files.toSet()).also { active = it }
    }

    fun hover(gesture: Gesture, candidate: CompositorWindow?) {
        if (active !== gesture) return
        if (!sameWindow(gesture.hovered, candidate)) gesture.painted = null
        gesture.hovered = candidate
    }

    /** Draw callbacks are per frame; no Compose state is written during draw. */
    fun painted(gesture: Gesture, window: CompositorWindow) {
        if (active === gesture && sameWindow(gesture.hovered, window)) gesture.painted = window
    }

    fun release(gesture: Gesture, underPointer: CompositorWindow?): CompositorWindow? {
        if (active !== gesture) return null
        active = null
        return underPointer?.takeIf { sameWindow(gesture.painted, it) && sameWindow(gesture.hovered, it) }
    }

    fun cancel(gesture: Gesture) {
        if (active === gesture) active = null
    }

    fun owns(gesture: Gesture) = active === gesture

    companion object {
        fun sameWindow(a: CompositorWindow?, b: CompositorWindow?) =
            a != null && b != null && a.windowId == b.windowId && a.pkg == b.pkg && a.userId == b.userId &&
                a.taskId == b.taskId && a.displayId == b.displayId && a.displayUniqueId == b.displayUniqueId
    }
}
