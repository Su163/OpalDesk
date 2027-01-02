package io.github.lengsukq.opaldesk.ui

import android.view.Display
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.officialPluginState
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.plugins.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val customCarDimensions = setOf("resolution_width","resolution_height")
internal val carOutputFields = customCarDimensions + setOf("resolution_mode","resolution_dpi","fps","touch_basis")
internal fun invalidCarOutputField(id:String, text:String, zh:Boolean):String? {
    if (id !in customCarDimensions && id != "resolution_dpi") return null
    val v = text.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toIntOrNull()
    return when (id) {
        "resolution_width" -> if (v != null && v in 320..4096 && v % 2 == 0) null
            else if (zh) "宽度需为 320 至 4096 之间的偶数。" else "Enter an even width from 320 to 4096."
        "resolution_height" -> if (v != null && v in 240..2160 && v % 2 == 0) null
            else if (zh) "高度需为 240 至 2160 之间的偶数。" else "Enter an even height from 240 to 2160."
        else -> if (v != null && (v == 0 || v in 80..640)) null
            else if (zh) "DPI 可填 0（自动）或 80 至 640 的整数。" else "Enter 0 (auto) or a density from 80 to 640."
    }
}

/** Preserve physical-output controls except when a CarLink session owns projection. */
@Composable internal fun CarOutputSettingsEntry(): Boolean {
    val connection by ProjectionConnectionService.status.collectAsState()
    val active = connection.owns(Id.ICCOA)
    val version by produceState<Long?>(null,active) {
        value = withContext(Dispatchers.IO) { BridgeClient.officialPluginState()[Id.ICCOA].version }
    }
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    if (active || (version ?: 0) >= 2018) CarOutputSection(version ?: 0,zh,expandedInitially=active)
    return active
}

@Composable internal fun CarOutputSection(version: Long, zh: Boolean, expandedInitially:Boolean = false) {
    val status by CarTouchSession.status.collectAsState()
    val connection by ProjectionConnectionService.status.collectAsState()
    var expanded by rememberSaveable(version,expandedInitially) { mutableStateOf(expandedInitially) }
    val phone = LocalView.current.display?.displayId == Display.DEFAULT_DISPLAY
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        OpalButton(label = if (zh) "车机输出与触控" else "Car display & touch", compact=true,filled=false,
            onClick = { expanded = !expanded })
        if (!expanded) return@Column
        if (version < 2018) {
            CarHint(if (zh) "需要 ICCOA 插件 0.2.18 或更高版本。" else "Requires ICCOA plug-in 0.2.18 or later.")
            return@Column
        }
        status.geometry?.let { g ->
            val dpi = status.actualDpi.takeIf { it > 0 } ?: g.dpi
            val density = if (dpi > 0) "$dpi dpi" else if (zh) "自动密度" else "auto density"
            CarHint((if (zh) "本次车机输出：" else "Current output: ") + "${g.width}×${g.height} · ${g.fps} FPS · $density")
            if (connection.detail.contains("resolution_fallback")) CarHint(if (zh) "车机未提供所选尺寸，已使用其支持的档位。" else
                "Requested size not advertised. Using a supported receiver mode.")
            if (g.densityUnsupported) CarHint(if (zh) "引擎仍是旧版，本次使用默认 DPI。重新激活引擎并重连可启用自定义 DPI。" else
                "The running engine is older. Default DPI is in use. Reactivate it and reconnect for custom DPI.")
            if (status.legacyCalibrationStored && !status.calibrated) {
                CarHint(if (zh) "旧版本校准已保留；本版需要验证新的原始触控基准。" else "Previous calibration is retained for legacy versions. Verify the new raw touch basis.")
            }
            if (status.sourceWidth > 0 && status.sourceHeight > 0) {
                CarHint((if (zh) "车机报告的触控尺寸：" else "Reported touch dimensions: ") + "${status.sourceWidth}×${status.sourceHeight}")
            }
            val step = status.step
            if (step >= 0) {
                CarHint(if (zh) "请在车机屏幕点按靶心（${step+1}/5），不是在手机上点。" else "Tap the target on the car screen (${step+1}/5), not on the phone.")
                OpalButton(label=if (zh) "取消校准" else "Cancel calibration",compact=true,onClick={ CarTouchSession.stop(status.owner) })
            } else {
                val message = when (status.result) {
                    CarCalibrationResult.RETRY -> carCalibrationFailure(status.reason,zh)
                    CarCalibrationResult.CANCELLED -> if (zh) "已取消，原设置未改变。" else "Cancelled. Previous settings kept."
                    else -> if (!status.calibrated) "" else if (zh) "已验证触控校准" else "Touch calibration verified"
                }
                if (message.isNotEmpty()) CarHint(message)
                if (status.awaitingResult) {
                    CarHint(if (zh) "校准结果仍显示在车机上；请在手机上返回桌面或重试。" else "The result remains on the car display. Return to the desktop or try again on the phone.")
                    OpalButton(label=if (zh) "返回桌面" else "Return to desktop",compact=true,enabled=phone,
                        onClick={CarTouchSession.dismissResult(status.owner)})
                }
                CarHint(if (zh) (if (status.persistent) "驻车后校准；仅对这台车机和当前分辨率生效。" else "驻车后校准；没有持久配对身份，仅本次连接生效。")
                    else if (status.persistent) "Calibrate while parked. Saved for this receiver and output size only."
                    else "Calibrate while parked. Without a persistent pairing identity the result lasts for this session only.")
                OpalButton(label=if (status.result == CarCalibrationResult.RETRY) {
                    if (zh) "重新校准" else "Try calibration again"
                } else if (zh) "校准车机触控" else "Calibrate car touch",compact=true,enabled=phone && status.attached,
                    onClick={ CarTouchSession.start(status.owner) })
                if (status.calibrated) OpalButton(label=if (zh) "移除此校准" else "Remove this calibration",compact=true,filled=false,
                    enabled=phone,onClick={ CarTouchSession.reset(status.owner) })
            }
        }
        CarHint(if (zh) "当前协议只确认车机协商尺寸；不支持的尺寸不生效。流畅档降低帧率和码率，不拉伸画面。修改在断开并重新连接后生效。"
            else "Only the receiver-negotiated size is confirmed. Other sizes are not forced. Smooth reduces frame rate and bitrate without stretching. Reconnect to apply changes.")
        RegisteredPluginSettings("iccoa",version,false,true,zh,null,carOutputOnly=true)
    }
}

internal fun carCalibrationFailure(reason:CarCalibrationReason,zh:Boolean):String = when(reason) {
    CarCalibrationReason.CORNERS -> if (zh) "四角触点几何异常，未保存。请依次点按靶心。" else "Corner geometry is invalid. Calibration not saved. Tap each target."
    CarCalibrationReason.CORNER_RESIDUAL -> if (zh) "四点拟合误差过大，未保存。请重试。" else "Corner fit error is too large. Calibration not saved. Try again."
    CarCalibrationReason.VERIFICATION -> if (zh) "第五点验证未通过，未保存。请重试。" else "The fifth point did not verify. Calibration not saved. Try again."
    CarCalibrationReason.BASIS_CHANGED -> if (zh) "车机触控尺寸在校准期间发生变化，未保存。" else "Receiver touch dimensions changed; calibration not saved."
    else -> if (zh) "校准未通过，原设置未改变。请重试。" else "Calibration failed; previous settings kept. Try again."
}

@Composable private fun CarHint(text:String) {
    OpalText(text=text,fontSize=12.sp,color=OpalPalette.TextSecondary)
}
