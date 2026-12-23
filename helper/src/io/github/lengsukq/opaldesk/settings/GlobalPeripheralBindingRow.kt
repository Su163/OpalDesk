package io.github.lengsukq.opaldesk.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient.BindingCapability
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient.GlobalTarget
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.ui.packText

@Composable
internal fun GlobalPeripheralBindingRow(
    state: BetaPeripheralLockClient.State,
    connected: Boolean,
    zh: Boolean,
    modifier: Modifier = Modifier,
) {
    val explanation = when {
        state.recovery > 0 -> if (zh) "有外设尚未确认恢复，建议重新连接外设或重启引擎。" else "Restoration is unverified. Reconnect the device or restart the engine."
        connected && state.bindingCapability == BindingCapability.UNSUPPORTED ->
            "${stringResource(R.string.peripheral_binding_unsupported)} ${stringResource(R.string.peripheral_binding_mouse_hint)}"
        state.failed -> packText("ui.dex_settings_sections_secondary.could_not_change_bindings_check.371f3db3", "Could not change bindings. Check engine version and system support.", "无法切换绑定，请检查引擎版本和系统支持。", zh)
        !connected -> packText("ui.dex_settings_sections_secondary.connect_the_engine_to_use.b0fe39ad", "Connect the engine to use this on a wired desktop.", "连接引擎后可使用，仅适用于有线外接桌面。", zh)
        !state.globalSupported -> packText("ui.dex_settings_sections_secondary.reactivate_opaldesk_to_update_the.2f6ca6b1", "Reactivate OpalDesk to update the engine.", "当前引擎不支持，请重新激活以更新引擎。", zh)
        state.enabled && !state.global -> packText("ui.dex_settings_sections_secondary.turn_off_native_peripheral_routing.e9e694db", "Turn off Native Peripheral Routing in Labs first.", "请先在实验室关闭原生外设路由。", zh)
        state.global && state.transitioning > 0 -> packText("ui.dex_settings_sections_secondary.switching_arg1_verified.68cf58e5", "Switching · {arg1} verified", "正在切换 · 已验证 {arg1} 个", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(state.bound)))
        state.global && state.globalTarget == GlobalTarget.WAITING -> packText("ui.dex_settings_sections_secondary.waiting_for_a_wired_desktop.d05fe1e8", "Waiting for a wired desktop. Exiting the desktop releases bindings.", "等待有线外接桌面；退出桌面后自动解除绑定。", zh)
        state.global && state.globalTarget == GlobalTarget.SYSTEM_CONFLICT -> packText("ui.dex_settings_sections_secondary.arg1_verified_some_devices_are.b63a7e9f", "{arg1} verified · Some devices are unverified or already bound", "已验证 {arg1} 个 · 有外设无法验证或已由系统绑定", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(state.bound)))
        state.global && state.globalTarget == GlobalTarget.UNSUPPORTED_DISPLAY -> packText("ui.dex_settings_sections_secondary.could_not_verify_the_physical.12f3a1c3", "Could not verify the physical display. No binding was applied.", "当前外接屏无法验证物理身份，未应用绑定。", zh)
        state.global && state.unsupported > 0 -> packText("ui.dex_settings_sections_secondary.arg1_verified_arg2_failed_or.65b2a26b", "{arg1} verified · {arg2} failed or retrying", "已验证 {arg1} 个 · {arg2} 个失败或重试中", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(state.bound), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(state.unsupported)))
        state.global -> packText("ui.dex_settings_sections_secondary.arg1_verified_peripheral_bindings.dec4700f", "{arg1} verified peripheral bindings", "已验证绑定 {arg1} 个外设", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(state.bound)))
        else -> packText("ui.dex_settings_sections_secondary.routes_supported_external_keyboards_.e5e1970f", "Routes supported external keyboards, pointers, touch, and pens to the wired desktop. Releases on exit. System shortcuts and gamepads are unchanged.", "将支持的外接键鼠、触控和笔切到有线桌面。关闭或退出时解除；不接管系统快捷键，手柄保持原路由。", zh)
    }
    OpalSwitchRow(
        modifier = modifier,
        title = SettingId.GLOBAL_PERIPHERAL_BINDING.title(zh),
        subtitle = explanation,
        checked = state.global,
        enabled = connected && state.canToggleBinding(global = true),
        onCheckedChange = { BetaPeripheralLockClient.setEnabled(it, global = true) },
    )
}
