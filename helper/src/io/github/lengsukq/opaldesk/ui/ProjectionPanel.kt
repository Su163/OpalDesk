package io.github.lengsukq.opaldesk.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionConnectionService as Connection

@Composable
internal fun ProjectionPanel(id:Id,version:Long,zh:Boolean) {
    val context = LocalContext.current
    val status by Connection.status.collectAsState()
    val airplay = id == Id.CARPLAY
    var wiredRequest by remember { mutableStateOf(false) }
    var denial by remember { mutableStateOf(false) }
    var pin by remember(status.state) { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        denial = it.isEmpty() || it.values.any { value -> !value }
        if (!denial) Connection.start(context,id,version,wiredRequest)
    }
    fun text(cn:String,en:String) = if (zh) cn else en
    if (!status.active) {
        if (denial) OpalText(text("请允许查找附近设备与连接本地网络。","Allow nearby devices and local network access."))
        if (status.id == id && status.state == State.FAILED) {
            val reason = projectionLinkFailureMessage(status.detail, zh) ?: when(status.detail) {
                "bluetooth" -> text("请开启蓝牙并允许附近设备权限。","Enable Bluetooth and allow nearby devices.")
                "ble_scan", "timeout_SCANNING" -> text("请打开车机互联配对页，确认蓝牙已开启后重新查找。","Open the receiver pairing page, enable Bluetooth and scan again.")
                "ble_connect", "timeout_JOINING" -> text("连接中断或超时，请检查车机配对模式和系统网络请求。","Link failed or timed out. Check pairing mode and network prompts.")
                "usb_mismatch" -> packText("ui.projection_panel.usb_accessory_detected_switch_the.710f293d", "USB accessory detected. Switch the receiver to ICCOA CarLink mode.", "检测到 USB 配件，但没有唯一匹配的 ICCOA CarLink 配件。请在车机切换互联模式。", zh)
                "usb_permission", "usb_timeout" -> text("未获得 USB 访问授权，请重新插线并允许访问。","Reconnect the cable and allow USB access.")
                "usb_open", "usb_accessory", "usb_mux" -> packText("ui.projection_panel.usb_data_channel_failed_check.a2029f7e", "USB data channel failed. Check the cable and receiver port.", "USB 数据通道建立失败。请检查数据线和车机互联端口。", zh)
                "usb_not_found" -> packText("ui.projection_panel.start_usb_projection_on_the.3455bae4", "Start USB projection on the head unit and reconnect the cable.", "未识别到车机，请在车机开启 USB 互联并重新插线。", zh)
                "p2p_setup" -> packText("ui.projection_panel.could_not_join_the_wi.c3bdba23", "Could not join the Wi-Fi Direct group.", "无法加入 Wi-Fi Direct 群组，请检查 Wi-Fi 和车机热点模式。", zh)
                "network_lost" -> packText("ui.projection_panel.the_receiver_network_is_unavailable.e9b17d0e", "The receiver network is unavailable.", "车机网络连接失败或已中断。", zh)
                "certificate_required" -> text("请检查高级设置中的证书指纹，或更新 CarPlay 插件后使用首次信任。","Check the advanced certificate pin or update the CarPlay plugin for first-use trust.")
                "certificate_changed" -> text("车机证书已变化，连接已阻止。请核实设备身份，确认车机确实重置后再忘记配对。","Receiver certificate changed. Connection blocked. Verify the device before forgetting its identity.")
                "certificate_mismatch" -> text("车机证书与高级设置中的可信指纹不匹配，连接已阻止。","The certificate does not match the configured trusted pin. Connection blocked.")
                "certificate_algorithm" -> text("车机签名算法暂不支持，或与高级设置不匹配。","Unsupported or mismatched accessory signature profile.")
                "certificate_peer" -> packText("ui.projection_panel.invalid_receiver_bluetooth_mac_in.957e881d", "Invalid receiver Bluetooth MAC in advanced settings.", "高级设置中的车机蓝牙 MAC 格式无效。", zh)
                "bond_required" -> text("请先通过系统蓝牙与车机配对。","Pair with the receiver in Bluetooth settings first.")
                "timeout_PAIRING" -> text("配对或首次信任确认超时，请重新连接。","Pairing or first-use confirmation timed out. Reconnect to try again.")
                "wired_address" -> packText("ui.projection_panel.enter_the_wired_receiver_address.999228de", "Enter the wired receiver address in settings.", "请在设置中填写 USB 网络上的车机 IP。", zh)
                "usb_network" -> text("未找到唯一匹配的 USB 网络及车机地址。请确认系统已识别 USB 网络，或在高级设置填写车机 IP。","No unique matching USB network and receiver address. Check the USB network or enter the receiver IP in advanced settings.")
                "airplay" -> text("AirPlay 连接失败，请检查端口、配对码和已保存的身份。","Check the AirPlay port, pairing code and saved identity.")
                "plugin_api" -> packText("ui.projection_panel.import_the_matching_plugin_version.10881642", "Import the matching plugin version.", "插件版本不匹配，请导入当前批次的插件。", zh)
                "saved_pair" -> text("已保存的身份不可用，请在车机列表中忘记配对后重试。","Forget the receiver and pair again.")
                "peer_closed" -> packText("ui.projection_panel.the_receiver_ended_projection.6d0bd6fd", "The receiver ended projection.", "车机已结束投屏。", zh)
                "desktop_closed" -> text("桌面已断开，请检查引擎和其他投屏会话。","Desktop disconnected. Check the engine and active sessions.")
                else -> packText("ui.projection_panel.connection_ended.19497a58", "Connection ended", "连接未完成", zh) + " · " + status.detail
            }
            OpalText(reason,color=OpalPalette.AccentDanger)
        }
        if (airplay) OpalText(text("请先在系统蓝牙中配对车机。新版插件支持自动读取证书并确认首次信任；手动证书指纹在高级设置中。","Pair the receiver in Bluetooth settings. The updated plugin reads its certificate automatically and requests first-use confirmation; manual pins are in advanced settings."))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OpalButton(label=packText("ui.projection_panel.scan.bd6501bd", "Scan", "查找车机", zh),compact=true,onClick={
                wiredRequest = false
                permission.launch(projectionPermissions())
            })
            OpalButton(label=if (airplay) packText("ui.projection_panel.usb_network.9a16b794", "USB network", "USB 网络", zh) else packText("ui.projection_panel.usb.69a4967d", "USB", "USB 连接", zh),
                compact=true,filled=false,onClick={
                    wiredRequest = true
                    if (airplay && Build.VERSION.SDK_INT >= 37)
                        permission.launch(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"))
                    else Connection.start(context,id,version,true)
                })
        }
        return
    }
    if (status.id != id) return
    val trustToken = status.detail.takeIf { airplay && status.state == State.PAIRING &&
        (it.matches(Regex("trust:[0-9a-f]{64}")) || it.matches(Regex("trust:[0-9a-f]{32}:[0-9a-f]{64}:.{1,48}"))) }
    val message = when(status.state) {
        State.SCANNING -> if (airplay) packText("ui.projection_panel.select_a_nearby_head_unit.5b7708cb", "Select a nearby head unit", "选择附近的车机", zh)
            else packText("ui.projection_panel.select_your_receiver_iccoa_labels.9c1885e8", "Select your receiver. ICCOA labels are service hints only; check the device name.", "选择车机。ICCOA 标记仅表示发现服务，请核对设备名称。", zh)
        State.PAIRING -> if (trustToken != null) text("首次信任车机","First-use receiver trust")
            else if (airplay) text("输入车机配对码（4 至 16 位）","Enter the receiver code (4–16 digits)")
            else text("输入车机显示的六位验证码","Enter the six-digit code")
        State.JOINING -> packText("ui.projection_panel.connecting.358e2480", "Connecting", "正在连接", zh)
        State.AUTHENTICATING -> text("正在验证配对","Authenticating")
        State.NEGOTIATING -> packText("ui.projection_panel.negotiating_display.2c76740a", "Negotiating display", "正在协商显示参数", zh)
        State.STREAMING -> packText("ui.projection_panel.streaming.6c8379f8", "Streaming", "正在投屏", zh)
        State.PAUSED -> packText("ui.projection_panel.paused.ffc61f25", "Paused", "已暂停", zh)
        else -> ""
    }
    if (airplay && status.state == State.JOINING && status.detail == "RFCOMM") {
        OpalText(packText("ui.projection_panel.connecting_bluetooth_if_the_receiver.8c6d2697", "Connecting Bluetooth. If the receiver initiates the link, select this phone on its wireless CarPlay screen.", "正在连接蓝牙。若车机需要主动连接，请在无线 CarPlay 列表中点选这台手机。", zh))
    } else {
        OpalText(listOf(message,if (trustToken == null) status.detail else "").filter { it.isNotEmpty() }.joinToString(" · "))
    }
    OpalButton(label=text("断开连接","Disconnect"),compact=true,filled=false,onClick={ Connection.stop() })
    if (status.state == State.SCANNING) projectionCandidates(status.devices, airplay).forEach { (device,name) ->
        key(device) {
            var known by remember { mutableStateOf(Connection.remembered(device)) }
            var confirm by remember { mutableStateOf(false) }
            OpalButton(label=if (known) "✓ $name" else name,compact=true,filled=false,
                onClick={ Connection.select(device) })
            if (known) OpalButton(label=if (confirm) text("确认忘记配对","Confirm forget") else text("忘记配对","Forget"),
                compact=true,filled=false,onClick={
                    if (!confirm) confirm=true else { Connection.forget(device); known=false }
                })
        }
    }
    if (trustToken != null) {
        var accepted by remember(trustToken) { mutableStateOf(false) }
        OpalText(text("车机已证明持有证书对应的私钥，但尚未验证厂商证书链。仅在驻车且确认是自己的车机时继续。若无法确认身份，请断开连接。","The receiver proved possession of the certificate key, but its manufacturer chain is unverified. Continue only while parked and after confirming it is your own receiver. Disconnect if unsure."))
        val fields = trustToken.split(':',limit=4)
        if (fields.size == 4) OpalText(fields[3])
        OpalText((if (fields.size == 4) fields[2] else fields[1]).chunked(16).joinToString("\n"),color=OpalPalette.TextSecondary)
        OpalButton(label=text("确认首次信任（实验性）","Confirm first-use trust (experimental)"),compact=true,
            enabled=!accepted,onClick={ accepted=true; Connection.pair(trustToken) })
    } else if (status.state == State.PAIRING) {
        val digits = if (airplay) 4..16 else 6..6
        OpalTextInput(pin,{ pin=it.filter { c -> c in '0'..'9' }.take(digits.last) },"PIN",Modifier.fillMaxWidth(),password=true)
        OpalButton(label=text("配对","Pair"),compact=true,enabled=pin.length in digits,onClick={ Connection.pair(pin); pin="" })
    }
}

/** A visual hint only: never select, pair or trust a device by its label. */
internal fun projectionCandidates(devices: Map<String, String>, airplay: Boolean) =
    if (airplay) devices.entries.toList() else devices.entries.sortedByDescending { it.value.startsWith("ICCOA · ") }
