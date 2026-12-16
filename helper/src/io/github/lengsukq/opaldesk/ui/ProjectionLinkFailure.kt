package io.github.lengsukq.opaldesk.ui

private val RFCOMM_STATUS = Regex(
    "(rfcomm_(?:inbound_timeout|dial_timeout|timeout|connect))(?:_([sc])_(bt[0-9]{1,3}|permission|io|other))?_p([ulsf])"
)

/** Old plugins use "iap2" and "authentication" for several phases, not just credential errors. */
internal fun projectionLinkFailureMessage(code: String, zh: Boolean): String? {
    vehicleBluetoothFailureMessage(code, zh)?.let { return it }
    fun text(cn: String, en: String) = if (zh) cn else en
    if (code.startsWith("iccoa_rejected_")) {
        val result = code.removePrefix("iccoa_rejected_").toIntOrNull()
        if (result != null && result in 1..255 && code == "iccoa_rejected_$result") {
            return text("已接通车机，但车机拒绝了验证（返回值 $result）。若重开配对页仍失败，可用手机系统自带的车联功能对照。",
                "The receiver was reached but rejected authentication (result $result). If retrying from pairing mode still fails, try your phone’s built-in car connection for comparison.")
        }
    }
    val rfcomm = RFCOMM_STATUS.matchEntire(code)
    if (rfcomm?.groupValues?.get(3) == "permission") {
        return text("手机系统拒绝了蓝牙连接操作。请检查 OpalDesk 的「附近设备」权限后重试。",
            "Android refused a Bluetooth connection operation. Check OpalDesk’s Nearby devices permission and retry.")
    }
    if (rfcomm?.groupValues?.get(4) == "s") {
        return text("车机已探测到 CarPlay，但没有建立蓝牙数据通道。请确认车机已开启无线 CarPlay，再在车机上选择本机。",
            "The receiver probed for CarPlay but did not establish a Bluetooth data link. Check wireless CarPlay is enabled and select this phone on the receiver.")
    }
    return when (rfcomm?.groupValues?.get(1) ?: code) {
        "rfcomm_timeout" -> text("车机蓝牙连接超时。请在车机打开无线 CarPlay 配对页后重试。",
            "The Bluetooth link timed out. Open wireless CarPlay pairing on the receiver and retry.")
        "rfcomm_inbound_timeout" -> packText("ui.projection_link_failure.no_callback_after_the_bluetooth.e8b55494", "No callback after the Bluetooth dial failed. Retry and select this phone on the receiver’s wireless CarPlay screen.", "手机未能主动连上车机，也未收到回连。请重试，并在车机无线 CarPlay 列表中点选这台手机。", zh)
        "rfcomm_dial_timeout" -> text("手机无法监听车机回连，主动连接也已超时。请确认系统蓝牙配对后重新连接。",
            "Bluetooth listening was unavailable and the dial timed out. Verify system pairing and retry.")
        "rfcomm_connect" -> text("无法建立蓝牙连接。请检查系统蓝牙配对和车机的无线 CarPlay 模式。",
            "Could not establish Bluetooth. Check system pairing and the receiver’s wireless CarPlay mode.")
        "iap2" -> text("未完成 CarPlay 连接。请检查蓝牙配对和车机的无线 CarPlay 模式。",
            "CarPlay connection incomplete. Check Bluetooth pairing and wireless CarPlay mode.")
        "ble_connect_timeout" -> text("蓝牙连接超时。请在车机打开 ICCOA 配对页，核对设备名称，优先选择带 ICCOA 标记的车机。",
            "Bluetooth timed out. Open ICCOA pairing, check the receiver name and look for an ICCOA label.")
        "iccoa_bind" -> packText("ui.projection_link_failure.could_not_bind_a_local.7c55715b", "Could not bind a local channel. Close other projection sessions and retry.", "无法在车机网络上建立本地通道。请关闭其他投屏连接后重试。", zh)
        "iccoa_connect" -> text("无法连接车机服务。请确认手机已连接车机网络，车机已开启 ICCOA。",
            "Could not reach the receiver. Check its network connection and ICCOA mode.")
        "iccoa_timeout" -> packText("ui.projection_link_failure.the_handshake_timed_out_check.5a444ffa", "The handshake timed out. Check the receiver network and retry.", "车机握手超时，请检查车机网络后重试。", zh)
        "iccoa_interrupted" -> packText("ui.projection_link_failure.the_connection_dropped_during_the.1733d2ef", "The connection dropped during the handshake. Check the receiver network and retry.", "握手期间车机连接中断，请检查车机网络后重试。", zh)
        "iccoa_pin_proof" -> text("配对校验未通过。请核对车机当前显示的六位验证码后重试。",
            "Pairing verification failed. Check the current six-digit code on the receiver and retry.")
        "iccoa_identity_changed", "iccoa_signature" -> packText("ui.projection_link_failure.connection_blocked_verify_the_receiv.59fa4511", "Connection blocked. Verify the receiver’s identity before retrying.", "车机身份验证未通过，已阻止连接。请先核实车机身份。", zh)
        "iccoa_rejected" -> text("车机拒绝了配对请求。请在车机上确认是否允许连接。",
            "The receiver rejected pairing. Check whether it allows connections.")
        "iccoa_protocol" -> text("车机响应格式异常，请确认已选择 ICCOA 模式。",
            "Unexpected receiver response. Check that ICCOA mode is selected.")
        "authentication" -> text("未完成车机握手。请检查车机网络和配对状态后重试。",
            "Handshake incomplete. Check the receiver network and pairing status, then retry.")
        "timeout_AUTHENTICATING" -> text("等待车机验证超时，请检查连接后重试。",
            "Authentication timed out. Check the connection and retry.")
        else -> null
    }
}
