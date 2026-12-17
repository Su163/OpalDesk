package io.github.lengsukq.opaldesk.gamepad

import kotlin.math.hypot
import kotlin.math.pow

internal enum class PadStick { LEFT, RIGHT, OFF }

internal enum class PadAction(val en: String, val zh: String) {
    NONE("Unmapped", "不映射"),
    PRIMARY("Left mouse button", "鼠标左键"),
    SECONDARY("Native right click", "原生右键"),
    BACK("Back", "返回"),
    ENTER("Enter", "回车"),
    ESCAPE("Escape", "退出键"),
    SPACE("Space", "空格"),
    TAB("Tab", "制表键"),
    UP("Up arrow", "方向键上"),
    DOWN("Down arrow", "方向键下"),
    LEFT("Left arrow", "方向键左"),
    RIGHT("Right arrow", "方向键右"),
    PRECISION("Hold for precision", "按住精细移动"),
    PAUSE("Pause or resume mapping", "暂停或恢复映射"),
    SPLIT("Desktop: two-column split", "桌面：左右双分屏"),
    SNAP_LEFT("Desktop: snap left", "桌面：左半屏贴靠"),
    SNAP_RIGHT("Desktop: snap right", "桌面：右半屏贴靠"),
    MAXIMIZE("Desktop: maximize", "桌面：最大化 / 还原"),
    FULLSCREEN("Desktop: full screen", "桌面：全屏 / 退出全屏"),
    SWITCH_WINDOW("Desktop: switch window", "桌面：切换窗口"),
    SPOTLIGHT("Desktop: Spotlight", "桌面：全局搜索"),
    MUTE("Desktop: mute media", "桌面：媒体静音"),
    LAUNCH_APP("Desktop: launch app", "桌面：打开应用"),
}

internal enum class PadButton(val label: String, val defaultAction: PadAction) {
    A("A / ×", PadAction.PRIMARY), B("B / ○", PadAction.BACK),
    X("X / □", PadAction.SECONDARY), Y("Y / △", PadAction.NONE),
    L1("LB / L1", PadAction.NONE), R1("RB / R1", PadAction.NONE),
    L2("LT / L2", PadAction.NONE), R2("RT / R2", PadAction.NONE),
    L3("LS / L3", PadAction.PRECISION), R3("RS / R3", PadAction.NONE),
    SELECT("View / Select", PadAction.PAUSE), START("Menu / Start", PadAction.NONE),
    UP("↑", PadAction.NONE), DOWN("↓", PadAction.NONE),
    LEFT("←", PadAction.NONE), RIGHT("→", PadAction.NONE)
}

internal data class GamepadProfile(
    val enabled: Boolean = false,
    val device: String = "",
    val pointer: PadStick = PadStick.LEFT,
    val scroll: PadStick = PadStick.RIGHT,
    val deadZone: Float = .15f,
    val speed: Float = 1f,
    val invertX: Boolean = false,
    val invertY: Boolean = false,
    val actions: Map<PadButton, PadAction> = emptyMap(),
    val launchPackages: Map<PadButton, String> = emptyMap()
) {
    fun action(button: PadButton) = if (button.isLockChord) PadAction.NONE else actions[button] ?: button.defaultAction
}

internal data class PadVector(val x: Float = 0f, val y: Float = 0f) {
    fun shaped(deadZone: Float): PadVector {
        if (!x.isFinite() || !y.isFinite()) return PadVector()
        val magnitude = hypot(x, y)
        val inner = deadZone.coerceIn(0f, .85f)
        if (magnitude <= inner) return PadVector()
        val strength = ((magnitude.coerceAtMost(1f) - inner) / (1f - inner)).pow(1.7f)
        return PadVector(x * strength / magnitude, y * strength / magnitude)
    }

    val active get() = x != 0f || y != 0f
}

internal data class PadAxes(
    val left: PadVector = PadVector(),
    val right: PadVector = PadVector(),
    val leftFlat: Float = 0f,
    val rightFlat: Float = 0f,
) {
    fun vector(stick: PadStick, deadZone: Float): PadVector = when (stick) {
        PadStick.LEFT -> left.shaped(maxOf(deadZone, leftFlat))
        PadStick.RIGHT -> right.shaped(maxOf(deadZone, rightFlat))
        PadStick.OFF -> PadVector()
    }
}

internal val PadButton.isLockChord: Boolean get() = this == PadButton.L1 || this == PadButton.R1
