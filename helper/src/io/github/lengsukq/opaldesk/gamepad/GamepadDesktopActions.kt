package io.github.lengsukq.opaldesk.gamepad

import io.github.lengsukq.opaldesk.input.InputBindingAction
import io.github.lengsukq.opaldesk.input.LocalInputBindingExecutor

internal fun executeGamepadDesktopAction(action: PadAction, key: PadButton, appPackage: String?): Boolean {
    val rule = when (action) {
        PadAction.SPLIT -> InputBindingAction.TILE_2_SPLIT
        PadAction.SNAP_LEFT -> InputBindingAction.SNAP_LEFT
        PadAction.SNAP_RIGHT -> InputBindingAction.SNAP_RIGHT
        PadAction.MAXIMIZE -> InputBindingAction.TOGGLE_MAXIMIZE
        PadAction.FULLSCREEN -> InputBindingAction.TOGGLE_FULLSCREEN
        PadAction.SWITCH_WINDOW -> InputBindingAction.SWITCH_WINDOW
        PadAction.SPOTLIGHT -> InputBindingAction.SPOTLIGHT
        PadAction.MUTE -> InputBindingAction.MUTE_MEDIA
        PadAction.LAUNCH_APP -> InputBindingAction.LAUNCH_APP
        else -> return false
    }
    return LocalInputBindingExecutor.execute(rule.actionId, null, "gamepad", key.ordinal + 1, 0, launchPackage = appPackage)
}
