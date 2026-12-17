package io.github.lengsukq.opaldesk.ui

import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.gamepad.GamepadPreferences
import io.github.lengsukq.opaldesk.gamepad.GamepadPreview
import io.github.lengsukq.opaldesk.gamepad.GamepadProfile
import io.github.lengsukq.opaldesk.gamepad.PadAction
import io.github.lengsukq.opaldesk.gamepad.PadButton
import io.github.lengsukq.opaldesk.gamepad.PadStick
import io.github.lengsukq.opaldesk.gamepad.PadVector
import io.github.lengsukq.opaldesk.gamepad.isPhysicalGamepad
import io.github.lengsukq.opaldesk.gamepad.isLockChord

@Composable
internal fun GamepadPluginCard(isZh: Boolean) {
    val context = LocalContext.current
    val initial = remember(context) { GamepadPreferences.load(context) }
    val profile by GamepadPreferences.profile.collectAsState(initial)
    var expanded by remember { mutableStateOf(false) }
    fun copy(next: GamepadProfile) { GamepadPreferences.save(context, next) }
    Column(
        Modifier.fillMaxWidth().workspaceGlass(OpalShapes.card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                OpalText(if (isZh) "手柄映射 · 实验性" else "Gamepad mapping · Experimental",
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                OpalText(if (isZh) "安卓主机内置 · 本机和有线外接桌面" else "Built into Android Host · local and wired desktops",
                    color = OpalPalette.TextSecondary, fontSize = 12.sp)
            }
            OpalButton(if (expanded) (if (isZh) "收起" else "Close") else (if (isZh) "配置" else "Configure"),
                { expanded = !expanded }, filled = false, compact = true)
        }
        if (expanded) GamepadPluginEditor(profile, isZh, ::copy)
    }
}

@Composable
private fun GamepadPluginEditor(profile: GamepadProfile, isZh: Boolean, save: (GamepadProfile) -> Unit) {
    val devices = rememberInputDevices(InputDevice::isPhysicalGamepad)
    val chosen = devices.firstOrNull { it.descriptor == profile.device }
    var editing by remember { mutableStateOf<PadButton?>(null) }
    var chooseApp by remember { mutableStateOf<PadButton?>(null) }
    val preview = remember { Any() }
    DisposableEffect(preview, chosen?.descriptor) {
        GamepadPreview.start(preview, chosen?.descriptor.orEmpty())
        onDispose { GamepadPreview.stop(preview) }
    }
    OpalSwitchRow(
        if (isZh) "启用手柄映射" else "Enable gamepad mapping",
        if (isZh) "只在 OpalDesk 桌面有焦点时生效。默认 View / Select 键暂停或恢复。" else
            "Active only on the focused OpalDesk desktop. View / Select pauses or resumes by default.",
        profile.enabled, { save(profile.copy(enabled = it)) },
        enabled = chosen != null || profile.enabled,
    )
    OpalText(if (isZh) "选择已连接的手柄" else "Choose a connected controller", fontWeight = FontWeight.Medium)
    if (devices.isEmpty()) OpalText(if (isZh) "请通过系统蓝牙配对或 USB 连接手柄。" else "Pair a Bluetooth controller or plug one in over USB.",
        color = OpalPalette.TextSecondary, fontSize = 12.sp)
    devices.forEach { device ->
        val selected = device.descriptor == profile.device
        OpalButton(device.name + if (selected) (if (isZh) " · 已选择" else " · Selected") else "",
            { save(profile.copy(device = device.descriptor)) }, filled = selected, compact = true)
    }
    if (chosen != null) GamepadStickPreview(profile, isZh)
    GamepadStickPicker(if (isZh) "鼠标移动" else "Move pointer", profile.pointer, isZh) { stick ->
        save(profile.copy(pointer = stick, scroll = if (stick == profile.scroll) PadStick.OFF else profile.scroll))
    }
    GamepadStickPicker(if (isZh) "鼠标滚轮" else "Scroll", profile.scroll, isZh) { stick ->
        save(profile.copy(scroll = stick, pointer = if (stick == profile.pointer) PadStick.OFF else profile.pointer))
    }
    GamepadNumberRow(if (isZh) "灵敏度" else "Sensitivity", "${(profile.speed * 100).toInt()}%", isZh) {
        save(profile.copy(speed = (profile.speed + .1f * it).coerceIn(.3f, 2f)))
    }
    GamepadNumberRow(if (isZh) "摇杆死区" else "Stick dead zone", "${(profile.deadZone * 100).toInt()}%", isZh) {
        save(profile.copy(deadZone = (profile.deadZone + .05f * it).coerceIn(.05f, .35f)))
    }
    OpalSwitchRow(if (isZh) "反转横轴" else "Invert horizontal axis", "", profile.invertX,
        { save(profile.copy(invertX = it)) })
    OpalSwitchRow(if (isZh) "反转纵轴" else "Invert vertical axis", "", profile.invertY,
        { save(profile.copy(invertY = it)) })
    OpalText(if (isZh) "按键映射" else "Button mappings", fontWeight = FontWeight.Medium)
    OpalText(if (isZh) "长按 LB + RB 选择窗口或解除锁定，两键不参与普通映射。窗口锁定期间，桌面级快捷操作不会执行。" else
        "Hold LB + RB to choose or unlock a window. Both buttons are reserved. Desktop shortcuts do not run while locked.",
        color = OpalPalette.TextSecondary, fontSize = 12.sp)
    val last = GamepadPreview.lastButton?.takeUnless { it.isLockChord }
    if (last != null) OpalButton(if (isZh) "配置刚按下的 ${last.label}" else "Edit last pressed: ${last.label}",
        { editing = last }, compact = true)
    PadButton.entries.filterNot { it.isLockChord }.forEach { button ->
        val action = profile.action(button)
        val app = profile.launchPackages[button].takeIf { action == PadAction.LAUNCH_APP }
        OpalButton("${button.label} · ${if (isZh) action.zh else action.en}${app?.let { " · $it" }.orEmpty()}",
            { editing = if (editing == button) null else button; chooseApp = null },
            filled = editing == button, compact = true)
        if (editing == button) PadAction.entries.forEach { choice ->
            OpalButton(if (isZh) choice.zh else choice.en, {
                if (choice == PadAction.LAUNCH_APP) chooseApp = button
                else {
                    save(profile.copy(actions = profile.actions + (button to choice), launchPackages = profile.launchPackages - button))
                    editing = null
                }
            }, filled = choice == action, compact = true)
        }
        if (chooseApp == button && editing == button) DesktopShortcutAppPicker(isZh) { pkg ->
            save(profile.copy(actions = profile.actions + (button to PadAction.LAUNCH_APP),
                launchPackages = profile.launchPackages + (button to pkg)))
            chooseApp = null
            editing = null
        }
    }
    OpalButton(if (isZh) "恢复默认映射" else "Reset mappings",
        { save(GamepadProfile(enabled = profile.enabled, device = profile.device)); editing = null }, filled = false)
}

@Composable
private fun GamepadStickPicker(label: String, current: PadStick, isZh: Boolean, select: (PadStick) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OpalText(label, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            PadStick.entries.forEach { stick ->
                val text = when (stick) {
                    PadStick.LEFT -> if (isZh) "左摇杆" else "Left stick"
                    PadStick.RIGHT -> if (isZh) "右摇杆" else "Right stick"
                    PadStick.OFF -> if (isZh) "关闭" else "Off"
                }
                OpalButton(text, { select(stick) }, filled = current == stick, compact = true)
            }
        }
    }
}

@Composable
private fun GamepadNumberRow(label: String, value: String, isZh: Boolean, step: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OpalText("$label · $value", modifier = Modifier.weight(1f), fontSize = 13.sp)
        OpalButton(if (isZh) "减小" else "Less", { step(-1) }, filled = false, compact = true)
        OpalButton(if (isZh) "增大" else "More", { step(1) }, filled = false, compact = true)
    }
}

@Composable
private fun GamepadStickPreview(profile: GamepadProfile, isZh: Boolean) {
    val axes = GamepadPreview.axes
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OpalText(if (isZh) "实时试杆 · 此处不会操作桌面" else "Live stick preview · no desktop input sent", fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StickDot(axes.vector(PadStick.LEFT, profile.deadZone))
            StickDot(axes.vector(PadStick.RIGHT, profile.deadZone))
        }
    }
}

@Composable
private fun StickDot(stick: PadVector) {
    val border = OpalPalette.BorderSubtle
    val accent: Color = OpalPalette.AccentBlue
    Canvas(Modifier.size(48.dp)) {
        val r = size.minDimension / 2f
        drawCircle(border, r - 1.dp.toPx(), style = Stroke(1.dp.toPx()))
        drawCircle(accent, 4.dp.toPx(), center + Offset(stick.x * (r - 5.dp.toPx()), stick.y * (r - 5.dp.toPx())))
    }
}

@Composable
internal fun rememberInputDevices(filter: (InputDevice) -> Boolean): List<InputDevice> {
    val context = LocalContext.current
    val input = remember(context) { context.getSystemService(InputManager::class.java) }
    fun devices() = (input?.inputDeviceIds ?: intArrayOf()).asSequence().mapNotNull { input?.getInputDevice(it) }
        .filter(filter).sortedBy { it.name }.toList()
    var snapshot by remember(input) { mutableStateOf(devices()) }
    DisposableEffect(input) {
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) { snapshot = devices() }
            override fun onInputDeviceRemoved(deviceId: Int) { snapshot = devices() }
            override fun onInputDeviceChanged(deviceId: Int) { snapshot = devices() }
        }
        input?.registerInputDeviceListener(listener, Handler(Looper.getMainLooper()))
        onDispose { input?.unregisterInputDeviceListener(listener) }
    }
    return snapshot
}
