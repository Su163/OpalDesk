package io.github.lengsukq.opaldesk.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.plugins.HiCarScan
import io.github.lengsukq.opaldesk.plugins.hiCarScanPermission
import io.github.lengsukq.opaldesk.plugins.inspectHiCarSignal

/** The scan is opt-in, runs only while resumed, and cannot start a projection session. */
@Composable
internal fun HiCarNearbyCheck(zh: Boolean, resumed: Boolean) {
    val context = LocalContext.current
    var pending by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<HiCarScan?>(null) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pending = true else result = HiCarScan.PERMISSION
    }
    LaunchedEffect(resumed, pending) {
        if (resumed && pending) {
            pending = false
            scanning = true
        } else if (!resumed) {
            scanning = false
            result = null
        }
    }
    LaunchedEffect(scanning, resumed) {
        if (scanning && resumed) {
            result = inspectHiCarSignal(context)
            scanning = false
        }
    }
    fun t(cn: String, en: String) = if (zh) cn else en
    val detail = when (result) {
        HiCarScan.FOUND -> t("发现疑似 HiCar 信号。请在系统提示中核对车机，这不代表已配对。",
            "Possible HiCar signal found. Verify the receiver in the system prompt. This is not a pairing confirmation.")
        HiCarScan.TIMED_OUT -> t("未发现匹配信号。请在车机打开 HiCar 后靠近重试，部分车型的广播格式不同。",
            "No matching signal. Open HiCar on the head unit and try closer. Some receivers use a different format.")
        HiCarScan.LOCATION_OFF -> t("此版本的安卓需要开启定位才能扫描蓝牙。", "This Android version needs Location on for Bluetooth scans.")
        HiCarScan.PERMISSION -> t("未获得扫描权限，不影响系统配对。", "Scan permission unavailable. System pairing is unaffected.")
        HiCarScan.BUSY -> t("系统未能启动扫描，请稍后重试。", "Scan could not start. Try again later.")
        HiCarScan.UNAVAILABLE -> t("请检查蓝牙是否开启及是否支持低功耗扫描。", "Check Bluetooth and low-energy scanning support.")
        null -> if (Build.VERSION.SDK_INT >= 31)
            t("仅检查附近信号，不保存设备信息。", "Checks nearby signals without saving device details.")
        else t("安卓 11 扫描蓝牙需要位置权限，不记录位置或设备信息。",
            "Android 11 requires location access for scanning. No location or device data is saved.")
    }
    OpalText(detail, fontSize = 11.5.sp, lineHeight = 16.sp, color = OpalPalette.TextSecondary)
    OpalButton(
        label = if (scanning) t("停止检查", "Stop scan") else t("检查附近车机信号", "Check nearby signal"),
        modifier = Modifier.fillMaxWidth(), compact = true, filled = false, enabled = resumed && !pending,
        onClick = {
            result = null
            when {
                scanning -> scanning = false
                context.checkSelfPermission(hiCarScanPermission) == PackageManager.PERMISSION_GRANTED -> scanning = true
                else -> try { request.launch(hiCarScanPermission) }
                        catch (_: RuntimeException) { result = HiCarScan.PERMISSION }
            }
        },
    )
}
