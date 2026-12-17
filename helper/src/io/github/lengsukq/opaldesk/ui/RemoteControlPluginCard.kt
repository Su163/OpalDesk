package io.github.lengsukq.opaldesk.ui

import android.view.InputDevice
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.gamepad.RemoteControlPreferences
import io.github.lengsukq.opaldesk.gamepad.RemoteKey
import io.github.lengsukq.opaldesk.gamepad.RemoteShortcut
import io.github.lengsukq.opaldesk.gamepad.isRemoteCandidate
import io.github.lengsukq.opaldesk.input.InputBindingAction

@Composable
internal fun RemoteControlPluginCard(isZh: Boolean) {
    val context = LocalContext.current
    var profile by remember(context) { mutableStateOf(RemoteControlPreferences.load(context)) }
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RemoteKey?>(null) }
    var choosingApp by remember { mutableStateOf(false) }
    val devices = rememberInputDevices(InputDevice::isRemoteCandidate)
    fun bind(key: RemoteKey, action: RemoteShortcut?) {
        profile = profile.copy(shortcuts = if (action == null) profile.shortcuts - key else profile.shortcuts + (key to action))
        RemoteControlPreferences.save(context, profile)
        editing = null
        choosingApp = false
    }
    Column(Modifier.fillMaxWidth().workspaceGlass(OpalShapes.card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OpalText(if (isZh) "遥控器控制 · 实验性" else "Remote control · Experimental",
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        OpalText(if (isZh) "蓝牙／USB · 本机和有线外接桌面" else "Bluetooth / USB · local and wired desktops",
            color = OpalPalette.TextSecondary, fontSize = 12.sp)
        OpalButton(if (expanded) { if (isZh) "收起" else "Close" } else { if (isZh) "配置" else "Configure" },
            { expanded = !expanded }, filled = false, compact = true)
        if (!expanded) return@Column
        val chosen = devices.any { it.descriptor == profile.device }
        OpalSwitchRow(if (isZh) "启用遥控器" else "Enable remote control",
            if (isZh) "只接管所选设备送到 OpalDesk 的按键。" else "Only keys delivered to OpalDesk from the selected device are handled.",
            profile.enabled, {
                profile = profile.copy(enabled = it)
                RemoteControlPreferences.save(context, profile)
            }, enabled = chosen || profile.enabled)
        if (devices.isEmpty()) OpalText(if (isZh) "请在 Android 设置中配对，或插入 USB 接收器。" else "Pair in Android settings or connect the USB receiver.")
        devices.forEach { device ->
            OpalButton(device.name, {
                if (device.descriptor != profile.device) profile = RemoteControlPreferences.select(context, device.descriptor)
                editing = null
                choosingApp = false
            }, filled = device.descriptor == profile.device, compact = true)
        }
        OpalText(if (isZh) "方向键切换焦点，确认键打开。长按返回键选择窗口，按返回解除锁定。" else
            "Use arrows to move focus and OK to select. Hold Back to choose a window; press Back to unlock it.",
            color = OpalPalette.TextSecondary, fontSize = 12.sp)
        if (profile.device.isBlank()) return@Column
        for (key in RemoteKey.entries) {
            val binding = profile.shortcuts[key]
            val action = binding?.action?.displayName(isZh) ?: if (isZh) "默认" else "Default"
            OpalButton("${if (isZh) key.zh else key.en} · $action", {
                editing = if (editing == key) null else key
                choosingApp = false
            }, filled = editing == key, compact = true)
            if (editing != key) continue
            OpalButton(if (isZh) "恢复默认" else "Restore default", { bind(key, null) }, compact = true)
            InputBindingAction.entries.forEach { choice ->
                OpalButton(choice.displayName(isZh), {
                    if (choice == InputBindingAction.LAUNCH_APP) choosingApp = true
                    else bind(key, RemoteShortcut(choice))
                }, filled = binding?.action == choice, compact = true)
            }
            if (choosingApp) DesktopShortcutAppPicker(isZh) { pkg ->
                bind(key, RemoteShortcut(InputBindingAction.LAUNCH_APP, pkg))
            }
        }
    }
}
