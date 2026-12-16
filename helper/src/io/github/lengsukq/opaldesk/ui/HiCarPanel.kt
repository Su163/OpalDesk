package io.github.lengsukq.opaldesk.ui

import android.view.Display
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.plugins.HiCarClient
import io.github.lengsukq.opaldesk.plugins.HiCarEnvironment
import io.github.lengsukq.opaldesk.plugins.HiCarEvent
import io.github.lengsukq.opaldesk.plugins.HiCarSystem
import io.github.lengsukq.opaldesk.plugins.HiCarTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only instantiated for a verified, installed hicar.system_link panel on the phone. */
@Composable
internal fun HiCarPanel(connected: Boolean, zh: Boolean, values: Map<String, String>) {
    if (!connected || LocalView.current.display?.displayId != Display.DEFAULT_DISPLAY ||
        LocalActivityResultRegistryOwner.current == null) {
        OpalText(if (zh) "请在手机主屏打开连接助手。" else "Open this assistant on your phone.", fontSize = 12.sp)
        return
    }
    val context = LocalContext.current
    val host = remember(context) { HiCarSystem(context) }
    val wired = values["link_mode"] == "usb"
    val watch = values["observe_events"] == "true"
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val resumed = lifecycle == Lifecycle.State.RESUMED
    var refresh by remember { mutableIntStateOf(0) }
    var failed by remember(wired) { mutableStateOf(false) }
    var state by remember(host, wired) { mutableStateOf<HiCarEnvironment?>(null) }
    LaunchedEffect(host, wired, resumed, refresh) {
        if (resumed) state = withContext(Dispatchers.IO) { host.inspect(wired) }
    }
    val environment = state
    if (environment == null) {
        OpalText(if (zh) "正在检查手机环境…" else "Checking this phone…", fontSize = 12.sp)
        return
    }
    // Keep the observer across the handoff, not beyond closing this panel or disabling it.
    val observe = watch && environment.protectedEvents
    var event by remember(host, observe) { mutableStateOf<HiCarEvent?>(null) }
    var listening by remember(host, observe) { mutableStateOf(false) }
    DisposableEffect(host, observe) {
        val subscription = if (observe) host.observe { event = it } else null
        listening = subscription != null
        onDispose { subscription?.close() }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HiCarCard(environment, wired, zh, watch, listening, event, failed, resumed,
            open = { failed = !host.open(it) },
            refresh = { failed = false; refresh++ })
        if (!wired && environment.bluetooth != false) HiCarNearbyCheck(zh, resumed)
    }
}

@Composable
internal fun HiCarCard(
    environment: HiCarEnvironment, wired: Boolean, zh: Boolean,
    watch: Boolean, listening: Boolean, event: HiCarEvent?,
    failed: Boolean, enabled: Boolean, open: (HiCarTarget) -> Unit, refresh: () -> Unit,
) {
    fun t(cn: String, en: String) = if (zh) cn else en
    fun radio(ready: Boolean?) = when (ready) {
        true -> t("已开启", "On")
        false -> t("未开启", "Off")
        null -> t("需手动检查", "Check manually")
    }
    val available = environment.client == HiCarClient.AVAILABLE
    val accent = if (available) OpalPalette.AccentBlue else OpalPalette.AccentAmber
    val shape = RoundedCornerShape(18.dp)
    val next = environment.next(wired)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.12f), OpalPalette.ChipFill)))
            .border(0.75.dp, OpalPalette.BorderHairline, shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HiCarGlyph(wired, accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OpalText(when (environment.client) {
                    HiCarClient.NOT_FOUND -> t("未检测到系统 HiCar", "System HiCar not found")
                    HiCarClient.NOT_SYSTEM -> t("未能验证系统组件", "System app not verified")
                    HiCarClient.DISABLED -> t("系统 HiCar 已停用", "System HiCar disabled")
                    HiCarClient.AVAILABLE -> t("已检测到系统 HiCar", "System HiCar detected")
                }, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                OpalText(if (wired) {
                    when (environment.usbAccessory) {
                        true -> t("发现 USB 配件，类型未确认", "USB accessory detected, type unknown")
                        false -> t("未发现可见的 USB 配件", "No USB accessory visible")
                        null -> t("无法读取 USB 配件状态", "USB accessory status unknown")
                    }
                } else t("蓝牙 ${radio(environment.bluetooth)} · WLAN ${radio(environment.wifi)}",
                         "Bluetooth: ${radio(environment.bluetooth)} · Wi-Fi: ${radio(environment.wifi)}"),
                    fontSize = 11.5.sp, color = OpalPalette.TextSecondary)
            }
        }
        val instruction = when (environment.client) {
            HiCarClient.NOT_FOUND -> t("在手机设置中搜索「HiCar」。如果手机未提供这项功能，助手无法代替它连接车机。",
                "Search for HiCar in phone settings. The assistant cannot replace a missing HiCar service.")
            HiCarClient.NOT_SYSTEM -> t("为保护配对信息，不会打开非系统应用。请从手机设置核对 HiCar 来源。",
                "Only the system app can be opened. Check the source of HiCar in phone settings.")
            HiCarClient.DISABLED -> t("在应用信息中启用 HiCar 后，返回这里重新检查。",
                "Enable HiCar in App info, then return here to check again.")
            HiCarClient.AVAILABLE -> if (wired)
                t("先打开车机上的 HiCar，再用数据线连接车机的数据接口，在手机的系统弹窗中确认。仅充电线不支持。",
                  "Open HiCar on the head unit, use a data cable and data port, then accept the system prompt on your phone.")
            else t("开启蓝牙和 WLAN，在车机打开 HiCar。靠近车机，只在手机系统弹窗中输入车机连接码。",
                   "Turn on Bluetooth and Wi-Fi. Open HiCar on the head unit, then enter the code only in your phone’s system prompt.")
        }
        OpalText(instruction, fontSize = 12.5.sp, lineHeight = 18.sp, color = OpalPalette.TextSecondary)
        if (watch) {
            val receipt = when {
                !listening -> t("无法验证系统通知，请以车机显示为准。", "Protected events unavailable. Check the head unit.")
                event == HiCarEvent.STARTED -> t("最近通知：系统 HiCar 已启动", "Last event: system HiCar started")
                event == HiCarEvent.STOPPED -> t("最近通知：系统 HiCar 已结束", "Last event: system HiCar stopped")
                else -> t("尚未收到启停通知，请以车机显示为准。", "No event received yet. Check the head unit.")
            }
            OpalText(receipt, fontSize = 12.sp, color = OpalPalette.TextSecondary)
        }
        if (failed) OpalText(t("无法打开该页面，请手动前往手机设置。", "Unable to open this page. Use phone settings."),
            color = OpalPalette.AccentAmber, fontSize = 12.sp)
        val label = when (next) {
            HiCarTarget.PHONE_SETTINGS -> t("打开手机设置", "Phone settings")
            HiCarTarget.CLIENT_SETTINGS -> t("打开应用信息", "App info")
            HiCarTarget.BLUETOOTH -> t("打开蓝牙设置", "Bluetooth settings")
            HiCarTarget.WIFI -> t("打开 WLAN 设置", "Wi-Fi settings")
            HiCarTarget.SYSTEM_CLIENT -> t("打开系统 HiCar", "Open system HiCar")
        }
        OpalButton(label, { open(next) }, Modifier.fillMaxWidth(), enabled = enabled)
        OpalButton(t("重新检查", "Check again"), refresh, Modifier.fillMaxWidth(), compact = true,
            filled = false, enabled = enabled)
    }
}

@Composable
private fun HiCarGlyph(wired: Boolean, color: Color) {
    Canvas(Modifier.size(46.dp, 32.dp)) {
        val u = size.width / 46f
        val stroke = Stroke(1.7f * u, cap = StrokeCap.Round)
        fun line(x: Float, y: Float, endX: Float, endY: Float) =
            drawLine(color, Offset(x*u, y*u), Offset(endX*u, endY*u), stroke.width, StrokeCap.Round)
        fun screen(x: Float, y: Float, w: Float, h: Float) = drawRoundRect(
            color, Offset(x*u, y*u), Size(w*u, h*u), CornerRadius(3*u), style = stroke)
        screen(1f, 6f, 11f, 20f)
        line(5f, 23f, 8f, 23f)
        screen(25f, 8f, 20f, 14f)
        line(31f, 25f, 39f, 25f)
        if (wired) {
            line(12f, 16f, 25f, 16f)
            line(21f, 14f, 21f, 18f)
        } else {
            drawCircle(color, 1.2f*u, Offset(15.5f*u, 16f*u))
            for (r in listOf(3f*u, 6f*u)) drawArc(color, -50f, 100f, false,
                Offset(16f*u - r, 16f*u - r), Size(2*r, 2*r), style = stroke)
        }
    }
}
