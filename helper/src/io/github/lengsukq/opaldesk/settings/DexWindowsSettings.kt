package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.settingSearchHighlight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSegmentedRow
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.compositor.WorkspaceMode
import io.github.lengsukq.opaldesk.compositor.WorkspaceUiState
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.prefs.StageModePrefs
import io.github.lengsukq.opaldesk.prefs.StageBarVisibility
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.ui.HostWorkspaceModeSelector

@Composable
internal fun DexWindowsSettingsSection(
    bridge: BridgeClient,
    uiState: WorkspaceUiState,
    isZh: Boolean,
) {
    val ctx = LocalContext.current
    val status by bridge.statusFlow.collectAsState()
    val swapHeaderButtons by AppPrefs.swapWindowHeaderButtonsFlow.collectAsState()

    val canSwitch = status.connected && !uiState.stage.busy
    DexSettingsGroupCard(
        settingId = SettingId.CURRENT_MODE,
        title = SettingId.CURRENT_MODE.title(isZh),
        subtitle = when {
            !status.connected -> if (isZh) "连接引擎后可切换模式。" else "Connect the engine to switch modes."
            uiState.stage.busy -> if (isZh) "正在切换任务组，请稍候。" else "Wait for the current group change."
            else -> if (isZh) "只切换本次桌面，不改变槽位的默认启动模式。"
                else "Switch this session without changing the profile’s startup mode."
        },
    ) {
        HostWorkspaceModeSelector(
            selectedMode = WorkspaceLaunchMode.valueOf(uiState.workMode.name),
            modifier = Modifier.settingSearchHighlight(SettingId.STAGE).settingSearchHighlight(SettingId.MULTITASK),
            enabled = canSwitch,
            onSelect = { next ->
                if (status.connected && !uiState.stage.busy) uiState.switchWorkspace(WorkspaceMode.valueOf(next.name))
            },
        )
    }

    StageLayoutSettings(isZh, active = uiState.stageRequested)
    DexSettingsGroupCard(
        settingId = SettingId.WINDOWS,
        title = SettingId.WINDOWS.title(isZh),
        subtitle = if (!status.connected || status.restartRequired) {
            if (isZh) "引擎就绪后可修改窗口尺寸与方向。" else "Size and orientation are available once the engine is ready."
        } else "",
    ) {
        OpalText(SettingId.WINDOW_SIZE.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.WINDOW_SIZE), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = if (isZh) listOf("竖屏", "平板", "桌面") else listOf("Portrait", "Tablet", "Desktop"),
            selectedIndex = status.defaultWindowPreset,
            disabledIndices = if (status.connected && !status.restartRequired) emptySet() else setOf(0, 1, 2),
            onSelect = { bridge.updateDefaultWindowPresetAsync(it) },
        )
        OpalText(
            if (isZh) "竖屏 9:16 · 平板 4:3 · 桌面 16:10。仅用于没有窗口记忆的新应用，已记住的位置和大小优先。"
            else "Portrait 9:16 · Tablet 4:3 · Desktop 16:10. Applies to apps without saved bounds; remembered size and position take priority.",
            fontSize = 11.sp, color = OpalPalette.TextSecondary,
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.ORIENTATION),
            title = SettingId.ORIENTATION.title(isZh),
            subtitle = if (isZh) "应用请求横竖屏时自动调整浮动窗口；手动调整优先，不改变长期窗口记忆。" else "Adapt floating windows to app orientation requests; manual changes take priority and saved bounds stay intact.",
            checked = status.followAppOrientation,
            enabled = status.connected && !status.restartRequired,
            onCheckedChange = { bridge.updateFollowAppOrientationAsync(it) },
        )
        DexSettingsDivider()
        OpalText(
            if (isZh) "窗口记忆：自动保存单个应用的位置、大小和窗口模式。"
            else "Remember App Window: automatically saves each app's position, size and window mode.",
            modifier = Modifier.settingSearchHighlight(SettingId.WINDOW_MEMORY), fontSize = 11.sp, color = OpalPalette.TextSecondary,
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.SWAP_HEADER),
            title = SettingId.SWAP_HEADER.title(isZh),
            subtitle = "",
            checked = swapHeaderButtons,
            onCheckedChange = { AppPrefs.setSwapWindowHeaderButtons(ctx, it) },
        )
    }

    WindowResourceSettings(bridge, isZh)
    if (status.connected && status.windowCount > 0) {
        CloseWindowsAction(status.windowCount, isZh) { bridge.closeAllWindowsAsync(removeTasks = false) }
    }
}

@Composable
private fun StageLayoutSettings(isZh: Boolean, active: Boolean) {
    val ctx = LocalContext.current
    val profile by ProfileConfigStore.stateFlow.collectAsState()
    val slot = profile.activeSlotId + 1
    DexSettingsGroupCard(
        settingId = SettingId.STAGE_LAYOUT, title = SettingId.STAGE_LAYOUT.title(isZh),
        subtitle = if (isZh) "槽位 $slot · 顶栏、Dock 和任务组预览栏，仅台前调度生效"
            else "Profile $slot · Menu bar, Dock and group previews in Stage Manager only",
        initiallyExpanded = active,
    ) {
        val stagePrefs by remember(ctx) { StageModePrefs.observe(ctx) }.collectAsState(initial = StageModePrefs.current(ctx))
        val bars = listOf(StageBarVisibility.FOLLOW, StageBarVisibility.SHOW, StageBarVisibility.HIDE)
        OpalText(SettingId.STAGE_TOP.title(isZh), Modifier.settingSearchHighlight(SettingId.STAGE_TOP), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(options = if (isZh) listOf("跟随桌面", "显示", "隐藏") else listOf("Follow", "Show", "Hide"),
            selectedIndex = bars.indexOf(stagePrefs.top).coerceAtLeast(0), onSelect = { i -> StageModePrefs.update(ctx) { it.copy(top = bars[i]) } })
        OpalText(SettingId.STAGE_DOCK.title(isZh), Modifier.settingSearchHighlight(SettingId.STAGE_DOCK), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(options = if (isZh) listOf("自动隐藏", "始终显示") else listOf("Auto-hide", "Always show"),
            selectedIndex = if (stagePrefs.dock == StageBarVisibility.SHOW) 1 else 0,
            onSelect = { i -> StageModePrefs.update(ctx) { it.copy(dock = if (i == 1) StageBarVisibility.SHOW else StageBarVisibility.AUTO_HIDE) } })
        OpalText(SettingId.STAGE_RAIL.title(isZh), Modifier.settingSearchHighlight(SettingId.STAGE_RAIL), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(options = if (isZh) listOf("自动", "左", "右", "上", "下") else listOf("Auto", "Left", "Right", "Top", "Bottom"),
            selectedIndex = stagePrefs.railPosition.ordinal,
            onSelect = { i -> StageModePrefs.update(ctx) {
                it.copy(railPosition = StageRailPosition.entries[i])
            } })
        OpalText(if (isZh) "预览栏密度" else "Preview rail density", fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(options = if (isZh) listOf("标准", "紧凑", "图标") else listOf("Standard", "Compact", "Icons"),
            selectedIndex = stagePrefs.railDensity.ordinal, onSelect = { index ->
                StageModePrefs.update(ctx) { it.copy(railDensity = io.github.lengsukq.opaldesk.prefs.StageRailDensity.entries[index]) }
            })
        OpalSwitchRow(title = SettingId.STAGE_AUTO_HIDE.title(isZh),
            modifier = Modifier.settingSearchHighlight(SettingId.STAGE_AUTO_HIDE),
            subtitle = if (isZh) "扩大工作区，轻触边缘的把手显示预览栏" else "Expand the workspace and tap the edge handle to reveal groups",
            checked = stagePrefs.autoHideRail, onCheckedChange = { enabled -> StageModePrefs.update(ctx) { it.copy(autoHideRail = enabled) } })
    }
}

@Composable
private fun WindowResourceSettings(bridge: BridgeClient, isZh: Boolean) {
    val status by bridge.statusFlow.collectAsState()
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val working = profileState.workingConfig
    val effectiveQuota = status.maxVdCount.takeIf { it > 0 } ?: working.maxVdCount
    DexSettingsGroupCard(
        settingId = SettingId.RESOURCES, title = SettingId.RESOURCES.title(isZh),
        subtitle = if (isZh) "槽位 ${profileState.activeSlotId + 1} · 最多 $effectiveQuota 个活跃窗口，内存与资源调度"
            else "Profile ${profileState.activeSlotId + 1} · Up to $effectiveQuota active windows, memory & scheduling",
    ) {
        val scene by bridge.sceneFlow.collectAsState()
        OpalText(text = SettingId.WINDOW_QUOTA.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.WINDOW_QUOTA), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        val quotaOptions = listOf(4, 6, 8, 10)
        val quotaIdx = quotaOptions.indexOf(effectiveQuota).let { if (it >= 0) it else 1 }
        OpalSegmentedRow(
            options = quotaOptions.map { if (isZh) "$it 窗口" else "$it Wins" },
            selectedIndex = quotaIdx,
            onSelect = { idx ->
                val nextQuota = quotaOptions[idx]
                ProfileConfigStore.setWorkingMaxVdCount(nextQuota)
                bridge.updateCompositorConfigAsync(maxVdCount = nextQuota)
            },
        )
        OpalText(SettingId.RESOURCE_MODE.title(isZh), Modifier.settingSearchHighlight(SettingId.RESOURCE_MODE), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = if (isZh) listOf("自动", "性能优先", "省内存") else listOf("Auto", "Performance", "Memory"),
            selectedIndex = scene.resourceMode,
            disabledIndices = if (status.connected) emptySet() else setOf(0, 1, 2),
            onSelect = { mode -> if (status.connected) bridge.updateCompositorConfigAsync(resourceMode = mode) },
        )
        if (!status.connected) {
            OpalText(if (isZh) "连接引擎后可切换资源调度并查看内存状态。" else "Connect the engine to adjust scheduling and see memory usage.",
                fontSize = 11.sp, color = OpalPalette.TextSecondary)
            return@DexSettingsGroupCard
        }
        val pressure = scene.memoryPressure.coerceIn(0, 2)
        val pressureLabel = if (isZh) listOf("充足", "偏紧", "紧张")[pressure]
            else listOf("Normal", "Elevated", "High")[pressure]
        OpalText(text = if (isZh) "内存 · $pressureLabel    活跃窗口 ${scene.activeVdCount} / ${scene.softVdBudget}（软预算）"
            else "Memory · $pressureLabel    Active ${scene.activeVdCount} / ${scene.softVdBudget} (soft budget)",
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
        val sleeping = scene.windows.count { it.isMinimized && it.displayId <= 0 || it.isHibernated }
        OpalText(if (isZh) "深度休眠 $sleeping · 已回收 ${scene.reclaimedCount} 次 · 配额恢复 ${scene.quotaRecoveryCount} 次"
            else "Sleeping $sleeping · Reclaimed ${scene.reclaimedCount} · Quota recovery ${scene.quotaRecoveryCount}",
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
        if (scene.resourceProtected) OpalText(if (isZh) "重要业务运行中，已暂停额外回收" else "Active media/session protected; extra reclamation paused",
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
        OpalText(text = if (isZh) "仅对长时间最小化的窗口进行额外回收；性能优先关闭软预算。" else "Extra reclamation applies only to long-minimized windows. Performance disables the soft budget.",
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}

@Composable
private fun CloseWindowsAction(count: Int, isZh: Boolean, close: () -> Unit) {
    var confirming by remember(count) { mutableStateOf(false) }
    val action = if (isZh) "关闭全部窗口" else "Close all windows"
    DexSettingsGroupCard(
        title = if (isZh) "当前会话" else "Current session",
    ) {
        if (!confirming) {
            DexSettingsActionRow(
                title = action,
                subtitle = if (isZh) "$count 个运行中" else "$count open",
                actionLabel = if (isZh) "全部关闭" else "Close all",
                accent = OpalPalette.AccentAmber, onClick = { confirming = true },
            )
        } else {
            OpalText(if (isZh) "确认关闭当前 $count 个窗口？请先保存工作。" else "Close all $count windows? Save your work first.", fontSize = 13.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OpalButton(if (isZh) "取消" else "Cancel", onClick = { confirming = false }, compact = true, filled = false)
                Spacer(Modifier.width(8.dp))
                OpalButton(if (isZh) "确认关闭" else "Close all", onClick = {
                    confirming = false
                    close()
                }, compact = true, accent = OpalPalette.AccentDanger)
            }
        }
    }
}
