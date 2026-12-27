package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import android.view.View
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher

/** A canvas modal owns Back/Escape; user-bound workstation shortcuts retain priority over zoom chords. */
internal fun dispatchCanvasAndWorkspaceShortcut(root: View?, event: KeyEvent): Boolean {
    val modalKey = event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE
    if (modalKey && CanvasShortcutBridge.handle(root, event)) return true
    if (WorkstationKeyDispatcher.handleGlobalShortcut(event)) return true
    if (WorkstationKeyDispatcher.handleActiveSpotlightKeyEvent(event)) return true
    return !modalKey && CanvasShortcutBridge.handle(root, event)
}
