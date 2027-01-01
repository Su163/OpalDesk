package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.changeWindowRetentionSync
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.prefs.WindowProtectionPrefs
import io.github.lengsukq.opaldesk.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class RetentionFilter { ALL, PROTECTED, SLEEPING }

/**
 * Read-mostly management surface. All actions are commands to the daemon; the list derives its
 * labels only from confirmed scene facts, and an unknown field is never shown as "unprotected".
 */
@Composable
internal fun WindowResourceManagerDialog(onDismiss: () -> Unit) {
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    fun text(cn: String, en: String) = if (zh) cn else en
    val scene by BridgeClient.sceneFlow.collectAsState()
    val status by BridgeClient.statusFlow.collectAsState()
    val context = LocalContext.current
    var filter by remember { mutableStateOf(RetentionFilter.ALL) }
    var pendingWindow by remember { mutableStateOf<Int?>(null) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val known = scene.retentionKnown == true
    val visible = scene.windows.filter { w ->
        when (filter) {
            RetentionFilter.ALL -> true
            RetentionFilter.PROTECTED -> w.manualProtected == true || w.appProtected == true
            RetentionFilter.SLEEPING -> w.isHibernated || (w.isMinimized && w.displayId <= 0)
        }
    }
    fun run(window: CompositorWindow, command: Int) {
        if (pendingWindow != null) return
        pendingWindow = window.windowId
        message = ""
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                BridgeClient.changeWindowRetentionSync(window.windowId, window.surfaceGeneration, command).also {
                    if (it) {
                        when (command) {
                            BridgeProtocol.RetentionCommand.SET_LONG_TERM ->
                                WindowProtectionPrefs.setLongTerm(context, window.userId, window.pkg, true)
                            BridgeProtocol.RetentionCommand.CLEAR_LONG_TERM ->
                                WindowProtectionPrefs.setLongTerm(context, window.userId, window.pkg, false)
                        }
                        BridgeClient.refreshSceneSnapshot()
                    }
                }
            }
            pendingWindow = null
            if (!ok) message = text("守护进程未确认此操作，请刷新后再试。", "The daemon did not confirm that change. Refresh and retry.")
        }
    }
    OpalPortalDialog("window-resource-manager", onDismissRequest = onDismiss) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().heightIn(max = 700.dp)
            .liquidGlassSurface(OpalShapes.panel, fill = OpalPalette.LiquidPopoverFill,
                rim = OpalPalette.LiquidGlassRim, elevation = 24.dp)
            .desktopVerticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    OpalText(text("后台窗口与保护", "Background windows & protection"), fontSize = 17.sp)
                    OpalText(text("名额、保护和回收都由守护进程确认", "Capacity, protection and reclaim are confirmed by the daemon"),
                        color = OpalPalette.TextSecondary, fontSize = 12.sp)
                }
                OpalButton(text("关闭", "Close"), onDismiss, compact = true, filled = false)
            }
            if (!known) {
                OpalText(text("当前守护进程不提供 R2 保护信息。请先重启引擎，不能把未知状态当作未保护。",
                    "This daemon does not provide R2 protection facts. Restart the engine; unknown is not unprotected."),
                    color = OpalPalette.AccentAmber, fontSize = 12.sp)
                return@Column
            }
            val pressure = when {
                scene.memorySampleKnown != true -> text("未知", "Unknown")
                scene.memoryPressure >= 2 -> text("紧张", "High")
                scene.memoryPressure == 1 -> text("偏紧", "Elevated")
                else -> text("充足", "Normal")
            }
            val mode = listOf(text("自动", "Auto"), text("性能优先", "Performance"), text("省内存", "Memory"))
                .getOrElse(scene.resourceMode.coerceIn(0, 2)) { "?" }
            OpalText(
                text("占用 ${scene.activeVdCount}/${scene.maxVdCount} · 软预算 ${scene.softVdBudget} · 压力 $pressure · $mode",
                    "Used ${scene.activeVdCount}/${scene.maxVdCount} · soft ${scene.softVdBudget} · pressure $pressure · $mode"),
                color = OpalPalette.TextSecondary, fontSize = 12.sp)
            if (scene.resourceProtected) OpalText(
                text("设备活动已暂停额外的自动回收；这不等于某个窗口受到保护。",
                    "Device activity pauses extra automatic reclaim; it does not protect a particular window."),
                color = OpalPalette.AccentAmber, fontSize = 12.sp)
            OpalSegmentedRow(
                options = listOf(text("全部", "All"), text("已保护", "Protected"), text("已休眠", "Sleeping")),
                selectedIndex = filter.ordinal,
                onSelect = { filter = RetentionFilter.entries[it] })
            if (visible.isEmpty()) OpalText(
                text("没有符合条件的窗口。", "No windows match this filter."),
                color = OpalPalette.TextSecondary, fontSize = 12.sp)
            visible.forEach { window ->
                val appBoundElsewhere = scene.windows.any {
                    it.windowId != window.windowId && it.userId == window.userId &&
                        it.pkg == window.pkg && it.appProtected == true
                }
                RetentionWindowRow(window, ::text, enabled = pendingWindow == null && status.engineReady,
                    appBoundElsewhere = appBoundElsewhere,
                    onTemporary = { run(window, if (window.temporaryProtected == true)
                        BridgeProtocol.RetentionCommand.CLEAR_TEMPORARY
                    else BridgeProtocol.RetentionCommand.SET_TEMPORARY) },
                    onLongTerm = { run(window, if (window.appProtected == true)
                        BridgeProtocol.RetentionCommand.CLEAR_LONG_TERM
                    else BridgeProtocol.RetentionCommand.SET_LONG_TERM) })
            }
            if (message.isNotBlank()) OpalText(message, color = OpalPalette.AccentDanger, fontSize = 12.sp)
            OpalText(
                text("休眠会释放虚拟屏，未保存内容可能丢失。保护不能阻止系统终止应用；置顶和手柄锁定不是保护。",
                    "Hibernation releases the virtual display and unsaved content may be lost. Protection cannot stop the system from killing an app; pinning or controller lock is not protection."),
                color = OpalPalette.TextSecondary, fontSize = 11.sp)
        }
    }
}

@Composable
private fun RetentionWindowRow(
    window: CompositorWindow, text: (String, String) -> String, enabled: Boolean,
    appBoundElsewhere: Boolean,
    onTemporary: () -> Unit, onLongTerm: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OpalText(window.title.ifBlank { window.pkg }, Modifier.weight(1f), fontSize = 13.sp)
            OpalText(
                when {
                    window.isHibernated -> text("已休眠", "Hibernated")
                    window.isMinimized -> text("后台保留", "Background")
                    window.displayId > 0 -> text("占用名额", "Uses a slot")
                    else -> text("未占名额", "No slot")
                }, color = OpalPalette.TextSecondary, fontSize = 11.sp)
        }
        val parts = buildList {
            if (window.zoneId.isNotBlank()) add(window.zoneId)
            if (window.temporaryProtected == true) add(text("临时保护", "Temporary protection"))
            if (window.appProtected == true) add(text("长期保护", "Long-term protection"))
            if (window.dynamicRetained) add(text("自动优先保留", "Auto-retained"))
            if (window.reclaimReason.isNotBlank()) add(retainReasonLabel(window.reclaimReason, text))
        }
        if (parts.isNotEmpty()) OpalText(parts.joinToString(" · "), color = OpalPalette.TextSecondary, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (window.temporaryProtected != null) OpalButton(
                if (window.temporaryProtected == true) text("取消临时保护", "Unprotect temporarily")
                else text("临时保护", "Protect temporarily"),
                onTemporary, enabled = enabled && window.displayId > 0, compact = true, filled = window.temporaryProtected != true)
            if (window.appProtected != null) OpalButton(
                when {
                    window.appProtected == true -> text("取消长期保护", "Stop long-term protection")
                    appBoundElsewhere -> text("另一实例已长期保护", "Another instance is protected")
                    else -> text("长期保护此应用", "Protect this app long-term")
                },
                onLongTerm, enabled = enabled && window.displayId > 0 && !appBoundElsewhere,
                compact = true, filled = window.appProtected != true)
        }
    }
}

internal fun retainReasonLabel(code: String, text: (String, String) -> String): String = when (code) {
    "SOFT_PRESSURE" -> text("内存压力回收", "Reclaimed under memory pressure")
    "IDLE_30S", "IDLE_45S" -> text("后台空闲回收", "Reclaimed while idle")
    "HARD_LIMIT" -> text("满额回收", "Reclaimed for a new window")
    "USER_CONFIRMED" -> text("经用户确认休眠", "Hibernated after confirmation")
    else -> code
}

/**
 * One protection vocabulary for the window/tab menu and the resource manager. Rows are absent
 * when the connected daemon cannot report protection facts; no optimistic "protected" state.
 */
@Composable
internal fun RetentionMenuRows(window: CompositorWindow?, enabled: Boolean) {
    if (window == null || window.temporaryProtected == null || window.appProtected == null) return
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    fun text(cn: String, en: String) = if (zh) cn else en
    val context = LocalContext.current
    val scene by BridgeClient.sceneFlow.collectAsState()
    val appBoundElsewhere = scene.windows.any {
        it.windowId != window.windowId && it.userId == window.userId &&
            it.pkg == window.pkg && it.appProtected == true
    }
    val scope = rememberCoroutineScope()
    var pending by remember(window.windowId, window.protectionSource, window.appProtected) { mutableStateOf(false) }
    fun run(command: Int) {
        if (pending || !enabled) return
        pending = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                BridgeClient.changeWindowRetentionSync(window.windowId, window.surfaceGeneration, command).also {
                    if (it) {
                        when (command) {
                            BridgeProtocol.RetentionCommand.SET_LONG_TERM ->
                                WindowProtectionPrefs.setLongTerm(context, window.userId, window.pkg, true)
                            BridgeProtocol.RetentionCommand.CLEAR_LONG_TERM ->
                                WindowProtectionPrefs.setLongTerm(context, window.userId, window.pkg, false)
                        }
                        BridgeClient.refreshSceneSnapshot()
                    }
                }
            }
            pending = false
            if (!ok) Toast.makeText(context, text("守护进程未确认此操作", "The daemon did not confirm that change"), Toast.LENGTH_SHORT).show()
        }
    }
    ContextMenuRow(
        if (window.temporaryProtected == true) text("取消临时保护", "Stop temporary protection")
        else text("临时保护此窗口", "Protect this window until it closes"),
        textColor = if (window.temporaryProtected == true) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
        enabled = enabled && !pending && window.displayId > 0,
    ) {
        run(if (window.temporaryProtected == true) BridgeProtocol.RetentionCommand.CLEAR_TEMPORARY
        else BridgeProtocol.RetentionCommand.SET_TEMPORARY)
    }
    ContextMenuRow(
        if (window.appProtected == true) text("取消长期保护", "Stop long-term protection")
        else if (appBoundElsewhere) text("此应用已长期保护另一实例", "This app protects another instance")
        else text("长期保护此应用", "Protect this app long-term"),
        textColor = if (window.appProtected == true) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
        enabled = enabled && !pending && window.displayId > 0 && !(appBoundElsewhere && window.appProtected != true),
    ) {
        run(if (window.appProtected == true) BridgeProtocol.RetentionCommand.CLEAR_LONG_TERM
        else BridgeProtocol.RetentionCommand.SET_LONG_TERM)
    }
}

/**
 * Re-applies the host's long-term policy after a daemon restart or a later launch. The daemon
 * still verifies that the target is a real window and may reject/replace the binding.
 */
@Composable
internal fun WindowProtectionReapplier() {
    val scene by BridgeClient.sceneFlow.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val attempted = remember { mutableSetOf<String>() }
    LaunchedEffect(scene.seq, scene.protectionRevision) {
        val grant = DesktopSessionCoordinator.commandGrant() ?: return@LaunchedEffect
        val candidates = scene.windows.filter { w ->
            w.appProtected == false && w.displayId > 0 && w.surfaceGeneration > 0 &&
                WindowProtectionPrefs.isLongTerm(context, w.userId, w.pkg) &&
                attempted.add("${w.windowId}:${w.surfaceGeneration}")
        }
        for (window in candidates) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    BridgeClient.changeWindowRetentionSync(window.windowId, window.surfaceGeneration,
                        BridgeProtocol.RetentionCommand.SET_LONG_TERM, grant)
                }
                if (ok) withContext(Dispatchers.IO) { BridgeClient.refreshSceneSnapshot() }
                else attempted.remove("${window.windowId}:${window.surfaceGeneration}")
            }
        }
    }
}
