package io.github.lengsukq.opaldesk.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.Display
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.compositor.openConsoleSectionAction
import io.github.lengsukq.opaldesk.gamepadpanel.TouchGamepadDialog
import io.github.lengsukq.opaldesk.daemon.plugin.InputLabPack
import io.github.lengsukq.opaldesk.input.InputLabFeature
import io.github.lengsukq.opaldesk.input.InputLabPrefs
import io.github.lengsukq.opaldesk.input.InputLabStatus
import io.github.lengsukq.opaldesk.plugins.PluginChannels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val INPUT_LAB_SECTION = "tab4_input_lab"

private fun label(zh: Boolean, cn: String, en: String) = if (zh) cn else en
private fun InputLabPage.title(zh: Boolean): String = when (this) {
    InputLabPage.PACK -> label(zh, "输入实验室", "Input Lab")
    InputLabPage.PHYSICAL -> label(zh, "实体手柄", "Physical gamepad")
    InputLabPage.APP_TOUCH -> label(zh, "按应用设置触点", "Per-app touch points")
    InputLabPage.VIRTUAL -> label(zh, "虚拟手柄", "Virtual gamepad")
    InputLabPage.ADVANCED -> label(zh, "高级键鼠动作", "Advanced key & mouse")
    InputLabPage.REMOTE -> label(zh, "蓝牙／USB 遥控器", "Bluetooth / USB remote")
}

private fun InputLabPage.description(zh: Boolean): String = when (this) {
    InputLabPage.PACK -> label(zh,
        "Beta 签名数据包。提供输入预设与功能许可；输入执行仍由宿主负责。",
        "Signed Beta data pack with input presets and feature access. The host still executes input.")
    InputLabPage.PHYSICAL -> label(zh, "选择手柄、设置摇杆和按键映射。", "Choose a controller and map its sticks and buttons.")
    InputLabPage.APP_TOUCH -> label(zh, "在应用画布上安排点按、按住和摇杆区域。", "Arrange tap, hold and joystick zones on an app canvas.")
    InputLabPage.VIRTUAL -> label(zh, "手机屏幕手柄、经典布局与获准的多人输入。", "Touch controller, classic layout, and approved multiplayer input.")
    InputLabPage.ADVANCED -> label(zh,
        "本机桌面快捷打开应用、媒体静音。基础键鼠映射不受影响。",
        "Launch apps or mute media on the local desktop. Existing basic mappings are unaffected.")
    InputLabPage.REMOTE -> label(zh, "方向键导航、窗口锁定、遥控器快捷动作。", "D-pad navigation, window lock, and remote shortcuts.")
}

private fun InputLabPage.glyph() = when (this) {
    InputLabPage.PACK -> ChromeGlyph.CONTROL_CENTER
    InputLabPage.PHYSICAL, InputLabPage.APP_TOUCH -> ChromeGlyph.TILE_LEFT
    InputLabPage.VIRTUAL -> ChromeGlyph.EXTERNAL_MONITOR
    InputLabPage.ADVANCED -> ChromeGlyph.KEYBOARD
    InputLabPage.REMOTE -> ChromeGlyph.WIFI
}

private fun InputLabStatus.catalogState() = InputLabCatalogState.resolve(
    hasPackage = hasPackage,
    verified = installed,
    betaSelected = betaSelected,
    active = InputLabFeature.entries.any(::active),
)

private fun InputLabCatalogState.title(zh: Boolean) = when (this) {
    InputLabCatalogState.ABSENT -> label(zh, "未安装", "Not installed")
    InputLabCatalogState.INCOMPATIBLE -> label(zh, "不兼容或签名无效", "Incompatible or invalid signature")
    InputLabCatalogState.CHANNEL_OFF -> label(zh, "已安装 · 未使用 Beta", "Installed · Beta channel off")
    InputLabCatalogState.INSTALLED_OFF -> label(zh, "已安装 · 功能未启用", "Installed · Features off")
    InputLabCatalogState.INSTALLED -> label(zh, "已安装", "Installed")
}

@Composable
internal fun observeInputLabStatus(): InputLabStatus {
    val context = LocalContext.current
    val revision by InputLabPrefs.changes.collectAsState()
    return remember(context, revision) { InputLabPrefs.status(context) }
}

@Composable
internal fun InputLabCatalogRow(
    status: InputLabStatus,
    isZh: Boolean,
    navController: ConsoleNavigationController?,
    open: () -> Unit,
) {
    val state = status.catalogState()
    val version = status.installedVersion?.let { " · v$it" }.orEmpty()
    MacGlassSectionCard(
        Modifier.fillMaxWidth().consoleSearchAnchor(navController, INPUT_LAB_SECTION),
        contentPadding = PaddingValues(4.dp),
    ) {
        SettingsLink(ChromeGlyph.CONTROL_CENTER, InputLabPage.PACK.title(isZh),
            "Beta · ${state.title(isZh)}$version", open)
    }
}

@Composable
internal fun InputLabDetails(
    page: InputLabPage,
    status: InputLabStatus,
    connected: Boolean,
    isZh: Boolean,
    back: () -> Unit,
    navigate: (InputLabPage) -> Unit,
) {
    val context = LocalContext.current
    val header = remember { BringIntoViewRequester() }
    LaunchedEffect(page) {
        withFrameNanos { }
        header.bringIntoView()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(header), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SettingsLink(ChromeGlyph.BACK,
                if (page == InputLabPage.PACK) label(isZh, "返回扩展中心", "Back to Extension Center")
                else label(isZh, "返回输入实验室", "Back to Input Lab"), onClick = back)
            OpalText(page.title(isZh), modifier = Modifier.semantics { heading() },
                fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            OpalText(page.description(isZh), fontSize = 13.sp, color = OpalPalette.TextSecondary)
        }
        if (page == InputLabPage.PACK) {
            InputLabPackageActions(status, isZh)
            InputLabPage.entries.filter { it.feature != null && it != InputLabPage.APP_TOUCH }.forEach { featurePage ->
                val feature = checkNotNull(featurePage.feature)
                val canOpen = status.canConfigure(feature)
                val featureStatus = when {
                    !status.installed || !status.betaSelected -> label(isZh, "需先安装并选择 Beta", "Requires the installed Beta pack")
                    feature !in status.supported -> label(isZh, "当前包不包含此功能", "Not included in this pack")
                    status.active(feature) -> label(isZh, "已启用", "Enabled")
                    else -> label(isZh, "未启用", "Off")
                }
                MacGlassSectionCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(4.dp)) {
                    if (canOpen) SettingsLink(featurePage.glyph(), featurePage.title(isZh), featureStatus) {
                        if (InputLabPrefs.status(context).canConfigure(feature)) {
                            navigate(featurePage)
                        }
                    } else Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        OpalText(featurePage.title(isZh), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        OpalText(featureStatus, fontSize = 12.sp, color = OpalPalette.TextSecondary)
                    }
                }
            }
        } else {
            if (page == InputLabPage.APP_TOUCH) {
                if (status.active(InputLabFeature.PHYSICAL_GAMEPAD)) AppTouchEditor(isZh)
                else OpalText(label(isZh, "请先在输入实验室启用实体手柄。", "Enable physical gamepad in Input Lab first."))
            } else {
                if (page == InputLabPage.PHYSICAL && status.active(InputLabFeature.PHYSICAL_GAMEPAD)) {
                    SettingsLink(ChromeGlyph.TILE_LEFT, InputLabPage.APP_TOUCH.title(isZh)) { navigate(InputLabPage.APP_TOUCH) }
                }
                InputLabFeaturePanel(page, status, connected, isZh)
            }
        }
    }
}

@Composable
private fun InputLabPackageActions(status: InputLabStatus, isZh: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val onPhone = LocalView.current.display?.displayId == Display.DEFAULT_DISPLAY
    val allowsPicker = onPhone && LocalActivityResultRegistryOwner.current != null
    var busy by remember { mutableStateOf(false) }
    var removeConfirmation by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var pickerTicket by remember { mutableStateOf<InputLabPrefs.InstallTicket?>(null) }
    val launcher = if (allowsPicker) rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val ticket = pickerTicket
        pickerTicket = null
        if (uri != null && !busy && ticket != null) {
            busy = true
            feedback = ""
            scope.launch {
                try {
                    val bytes = withContext(Dispatchers.IO) { readInputLabFile(context, uri) }
                    val result = bytes != null && InputLabPrefs.install(context, bytes, ticket)
                    feedback = if (result) label(isZh, "签名已验证，数据包已安装。请按需启用功能。", "Signature verified. Pack installed; enable only the features you want.")
                    else label(isZh, "未安装：文件无效、签名不匹配，或与当前版本不兼容。",
                        "Not installed: invalid file, signature mismatch, or incompatible version.")
                } finally { busy = false }
            }
        }
    } else null
    val state = status.catalogState()
    MacGlassSectionCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(13.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OpalStatusBadge(state.title(isZh), if (state == InputLabCatalogState.INSTALLED) OpalPalette.AccentEmerald else OpalPalette.AccentBlue)
            status.installedVersion?.let {
                OpalText(label(isZh, "已验证版本 v$it", "Verified version v$it"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
            }
            if (!status.betaSelected) OpalText(label(isZh,
                "先在官方插件中心选择 Beta 渠道，再安装或启用。返回后可切换渠道。",
                "Choose the Beta channel in Official plugins before installing or enabling features."),
                fontSize = 12.sp, color = OpalPalette.TextSecondary)
            if (status.betaSelected) InputLabOnlineActions(status, isZh, busy,
                onBusy = { busy = it }, onFeedback = { feedback = it })
            if (!allowsPicker) OpalText(label(isZh, "请在手机主屏导入或卸载数据包。",
                "Import or uninstall the pack on the phone screen."), fontSize = 12.sp, color = OpalPalette.TextSecondary)
            if (launcher != null) {
                OpalButton(
                    if (status.hasPackage) label(isZh, "导入签名更新包", "Import signed update")
                    else label(isZh, "导入签名 Beta 包", "Import signed Beta pack"),
                    onClick = {
                        if (!busy && InputLabPrefs.status(context).betaSelected) {
                            pickerTicket = InputLabPrefs.ticket(context, PluginChannels.current(context))
                            if (pickerTicket != null) runCatching { launcher.launch(arrayOf("*/*")) }.onFailure {
                                pickerTicket = null
                                feedback = label(isZh, "无法打开文件选择器。", "Unable to open the file picker.")
                            }
                        }
                    }, enabled = status.betaSelected && !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (!onPhone) OpalButton(label(isZh, "在手机上打开", "Open on phone"),
                onClick = { openConsoleSectionAction(context, true, null, 4, INPUT_LAB_SECTION) },
                filled = false, modifier = Modifier.fillMaxWidth())
            if (busy) OpalText(label(isZh, "正在检查签名…", "Verifying signature…"), fontSize = 12.sp)
            if (feedback.isNotBlank()) OpalText(feedback, fontSize = 12.sp, color = OpalPalette.TextSecondary)
            if (status.hasPackage && allowsPicker) {
                OpalButton(label(isZh, "卸载数据包", "Uninstall pack"), { removeConfirmation = true },
                    enabled = !busy, filled = false, modifier = Modifier.fillMaxWidth())
                if (removeConfirmation) {
                    OpalText(label(isZh,
                        "卸载会立即暂停实验功能，保留基础键鼠映射。",
                        "This immediately disables experimental features and keeps basic mappings."), fontSize = 12.sp)
                    OpalButton(label(isZh, "确认卸载", "Confirm uninstall"), {
                        if (!busy && InputLabPrefs.status(context).hasPackage) InputLabPrefs.uninstall(context)
                        removeConfirmation = false
                        feedback = label(isZh, "已卸载数据包。", "Pack uninstalled.")
                    }, modifier = Modifier.fillMaxWidth())
                    OpalButton(label(isZh, "取消", "Cancel"), { removeConfirmation = false },
                        filled = false, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

private fun readInputLabFile(context: Context, uri: Uri): ByteArray? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        val bytes = ByteArray(InputLabPack.MAX_BYTES + 1)
        var offset = 0
        while (offset < bytes.size) {
            val count = stream.read(bytes, offset, bytes.size - offset)
            if (count < 0) break
            if (count == 0) return@use null
            offset += count
        }
        if (offset in 1..InputLabPack.MAX_BYTES) bytes.copyOf(offset) else null
    }
}.getOrNull()

@Composable
private fun InputLabFeaturePanel(page: InputLabPage, status: InputLabStatus, connected: Boolean, isZh: Boolean) {
    val context = LocalContext.current
    val feature = page.feature ?: return
    val canEnable = status.canConfigure(feature)
    MacGlassSectionCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(13.dp)) {
        OpalSwitchRow(label(isZh, "在输入实验室启用", "Enable in Input Lab"),
            if (canEnable) "" else label(isZh, "此功能当前不可用。", "This feature is currently unavailable."),
            status.active(feature),
            { InputLabPrefs.setEnabled(context, feature, it) },
            enabled = canEnable)
    }
    if (!status.active(feature)) return
    when (page) {
        InputLabPage.PHYSICAL -> GamepadMappingSettings(isZh)
        InputLabPage.REMOTE -> RemoteControlSettings(isZh)
        InputLabPage.ADVANCED -> if (connected) InputBindingsSection(compact = false, advancedOnly = true)
            else OpalText(label(isZh, "请先连接 OpalDesk 引擎。", "Connect the OpalDesk engine first."), fontSize = 13.sp)
        InputLabPage.VIRTUAL -> MacGlassSectionCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(13.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OpalText(label(isZh,
                    "在投屏或外接屏工作区选中游戏窗口，再从手机触控板顶栏打开「手柄」。其他设备通过可信连接申请独立玩家位。",
                    "Focus a game window in a cast or external-display desktop, then open Gamepad from the phone trackpad toolbar. Other trusted devices can request their own player slots."),
                    fontSize = 13.sp, color = OpalPalette.TextSecondary)
                val activity = context.ownerActivity()
                if (activity != null) OpalButton(label(isZh, "预览手柄布局", "Preview controller layouts"), {
                    if (InputLabPrefs.status(context).active(feature)) {
                        TouchGamepadDialog(activity, null, InputLabPrefs.classicLayout(context)).show()
                    }
                }, filled = false, modifier = Modifier.fillMaxWidth())
            }
        }
        InputLabPage.PACK, InputLabPage.APP_TOUCH -> Unit
    }
}

private tailrec fun Context.ownerActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.ownerActivity()
    else -> null
}
