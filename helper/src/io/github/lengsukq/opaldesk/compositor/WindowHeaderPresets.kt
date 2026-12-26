package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.input.WindowPresetSizing
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect

internal enum class WindowSizeShortcut(val preset: Int, val label: Int, val icon: WindowMenuIcon) {
    PORTRAIT(WindowPresetSizing.PORTRAIT, R.string.window_size_portrait, WindowMenuIcon.PHONE),
    TABLET(WindowPresetSizing.TABLET, R.string.window_size_tablet, WindowMenuIcon.TABLET),
    DESKTOP(WindowPresetSizing.DESKTOP, R.string.window_size_desktop, WindowMenuIcon.DESKTOP),
}

/** The session owns the geometry. No profile code, app relaunch, global DPI or Cast reconfiguration. */
internal data class WindowPresetLayout(
    val window: CompositorWindow, val work: WindowRect, val headerPx: Int,
    val density: Float, val mode: WorkspaceMode,
) {
    val presentation: String get() = if (mode == WorkspaceMode.STAGE)
        BridgeProtocol.Presentation.STAGE_AREA else BridgeProtocol.Presentation.FLOATING

    fun frame(shortcut: WindowSizeShortcut): WindowRect? {
        val (w, h) = WindowPresetSizing.manualSize(shortcut.preset, work.width, work.height, headerPx, density) ?: return null
        val left = window.frame.left.coerceIn(work.left, work.right - w)
        val top = window.frame.top.coerceIn(work.top, work.bottom - h)
        return WindowRect(left, top, left + w, top + h)
    }

    fun selected(frame: WindowRect): Boolean =
        window.presentation == BridgeProtocol.Presentation.FLOATING && window.frame == frame

    companion object {
        fun forWindow(window: CompositorWindow, work: WindowRect, headerPx: Int, density: Float,
                      mode: WorkspaceMode, insideStage: Boolean): WindowPresetLayout? {
            if (!window.isLive || window.isMinimized || window.isFullscreen || window.multitaskFrame == true ||
                mode == WorkspaceMode.MULTITASK || (mode == WorkspaceMode.STAGE) != insideStage ||
                window.stageFrame != insideStage || work.width < WindowPresetSizing.MIN_EDGE_PX ||
                work.height < WindowPresetSizing.MIN_EDGE_PX || headerPx < 0 || headerPx >= work.height) return null
            return WindowPresetLayout(window, work, headerPx, density, mode)
        }
    }
}

/** Resolve checkmarks when opening. Resolve bounds again on click; never act on a new slot or task. */
internal fun windowSizeShortcutActions(
    label: (Int) -> String, current: () -> WindowPresetLayout?, ownerValid: () -> Boolean,
    apply: (WindowRect, String) -> Unit,
): List<WindowHeaderAction> {
    val opened = current()?.takeIf { ownerValid() } ?: return emptyList()
    return WindowSizeShortcut.entries.mapIndexed { index, shortcut ->
        val target = opened.frame(shortcut)
        WindowHeaderAction(label(shortcut.label), selected = target != null && opened.selected(target), enabled = target != null,
            dividerBefore = index == 0, icon = shortcut.icon) {
            val now = current()
            if (target != null && now != null && now.mode == opened.mode && ownerValid()) {
                val frame = now.frame(shortcut)
                if (frame != null && !now.selected(frame)) apply(frame, now.presentation)
            }
        }
    }
}
