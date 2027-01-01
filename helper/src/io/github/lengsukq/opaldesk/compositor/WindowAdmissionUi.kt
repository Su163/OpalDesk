package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.changeWindowRetentionSync
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

internal data class WindowAdmissionPrompt(
    val id: Long,
    val label: String,
    val pkg: String,
    /** This closure is session-only, like the confirmation; it is never persisted. */
    val continueLaunch: () -> Unit,
)

/**
 * Only a user launch reaches this gate. Automatic restores have no prompt path. It is in-memory
 * and deliberately has no queue: a new launch while a choice is open is ignored, matching the
 * single confirmation rule rather than stacking instructions against a stale scene.
 */
internal object WindowAdmissionGate {
    private val sequence = AtomicLong(0L)
    var prompt by mutableStateOf<WindowAdmissionPrompt?>(null)
        private set
    var error by mutableStateOf("")
        private set

    fun canPrompt() = prompt == null

    fun show(label: String, pkg: String, continueLaunch: () -> Unit): Boolean {
        if (prompt != null) return false
        error = ""
        prompt = WindowAdmissionPrompt(sequence.incrementAndGet(), label.ifBlank { pkg }, pkg, continueLaunch)
        return true
    }

    fun clearError() { error = "" }
    fun fail(message: String) { error = message; prompt = prompt?.copy() }
    fun cancel() { prompt = null; error = "" }
    fun confirmed() { prompt = null; error = "" }
}

/** True when a callback is allowed to hibernate this exact window after the user picks it. */
internal fun isYieldCandidate(window: CompositorWindow?): Boolean =
    window != null && window.displayId > 0 && window.isMinimized && !window.isHibernated &&
        !window.stageParked && window.manualProtected == true

/**
 * A user open normally goes straight to the daemon, which can reclaim an ordinary background
 * window. This policy only decides whether the *user* must be asked: known hard capacity would be
 * exceeded and no unlocked minimized window remains. Unknown/old daemon fields never pop a dialog.
 */
internal fun needsQuotaChoice(scene: CompositorScene): Boolean {
    if (scene.retentionKnown != true) return false
    if (scene.maxVdCount <= 0 || scene.activeVdCount < scene.maxVdCount) return false
    return scene.windows.none { w ->
        w.displayId > 0 && w.isMinimized && !w.isHibernated && w.manualProtected == false
    }
}

@Composable
internal fun WindowAdmissionDialogHost() {
    val current = WindowAdmissionGate.prompt ?: return
    val scene by BridgeClient.sceneFlow.collectAsState()
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    fun text(cn: String, en: String) = if (zh) cn else en
    val candidates = scene.windows.filter(::isYieldCandidate)
    var selected by remember(current.id) { mutableStateOf<Int?>(null) }
    var busy by remember(current.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val effectiveSelected = selected?.takeIf { id -> candidates.any { it.windowId == id } }
        ?: candidates.firstOrNull()?.windowId
    OpalPortalDialog("window-admission-${current.id}", dismissible = !busy,
        onDismissRequest = { if (!busy) WindowAdmissionGate.cancel() }) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 620.dp)
            .liquidGlassSurface(OpalShapes.panel, fill = OpalPalette.LiquidPopoverFill,
                rim = OpalPalette.LiquidGlassRim, elevation = 24.dp)
            .desktopVerticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OpalText(text("需要腾出一个后台窗口", "A background window is needed"), fontSize = 17.sp)
            OpalText(text("准备打开 ${current.label}。这台设备的虚拟屏名额已满，而且剩下的后台窗口都受保护。",
                "To open ${current.label}, capacity is full and every remaining background window is protected."),
                color = OpalPalette.TextSecondary, fontSize = 12.sp)
            if (candidates.isEmpty()) {
                OpalText(text("没有可安全让位的窗口。请先关闭一个窗口或稍后重试；没有窗口会被释放。",
                    "No safe window can yield. Close a window or try again later; nothing has been released."),
                    color = OpalPalette.AccentAmber, fontSize = 12.sp)
            } else {
                OpalText(text("只有你明确选定并确认的一个窗口会休眠，长期保护偏好不会因此取消。",
                    "Only the one window you select and confirm will hibernate. Its long-term preference is kept."),
                    color = OpalPalette.TextSecondary, fontSize = 12.sp)
                candidates.forEach { w ->
                    val active = effectiveSelected == w.windowId
                    Box(Modifier.fillMaxWidth().padding(vertical = 2.dp)
                        .clip(OpalShapes.compact)
                        .background(if (active) OpalPalette.ChipActiveFill else OpalPalette.ChipFill)
                        .desktopMotionClick {
                            if (!busy) selected = w.windowId
                        }.padding(10.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            OpalText(w.title.ifBlank { w.pkg }, fontSize = 13.sp)
                            OpalText(text("已受保护 · 虚拟屏 ${w.displayId} · 未保存内容可能丢失",
                                "Protected · display ${w.displayId} · unsaved content may be lost"),
                                color = OpalPalette.TextSecondary, fontSize = 11.sp)
                        }
                    }
                }
                OpalText(text("未保存内容可能丢失。应用自己决定能否恢复文档、网页和草稿。",
                    "Unsaved content may be lost. The app decides whether documents, pages and drafts can be restored."),
                    color = OpalPalette.AccentAmber, fontSize = 11.sp)
            }
            if (WindowAdmissionGate.error.isNotBlank()) OpalText(WindowAdmissionGate.error,
                color = OpalPalette.AccentDanger, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(Modifier.weight(1f))
                OpalButton(text("取消", "Cancel"), onClick = { if (!busy) WindowAdmissionGate.cancel() },
                    enabled = !busy, filled = false, compact = true)
                OpalButton(
                    text("让所选窗口休眠并继续", "Hibernate selected window and continue"),
                    enabled = !busy && effectiveSelected != null, compact = true,
                    onClick = {
                        val victimId = effectiveSelected ?: return@OpalButton
                        val grant = DesktopSessionCoordinator.commandGrant() ?: run {
                            WindowAdmissionGate.fail(text("当前工作区没有可验证的会话，未释放窗口。",
                                "This workspace has no verified session; no window was released."))
                            return@OpalButton
                        }
                        busy = true
                        scope.launch {
                            val before = BridgeClient.sceneFlow.value
                            val victim = before.windows.firstOrNull { it.windowId == victimId && isYieldCandidate(it) }
                            if (victim == null) {
                                WindowAdmissionGate.fail(text("所选窗口已经改变，未释放任何窗口。请取消后重新打开。",
                                    "The selected window changed; nothing was released. Cancel and open again."))
                                busy = false
                                return@launch
                            }
                            val alreadyFreed = before.activeVdCount < before.maxVdCount
                            val ok = alreadyFreed || withContext(Dispatchers.IO) {
                                BridgeClient.changeWindowRetentionSync(victim.windowId, victim.surfaceGeneration,
                                    BridgeProtocol.RetentionCommand.RELEASE_AFTER_CONSENT, grant).also {
                                    if (it) BridgeClient.refreshSceneSnapshot()
                                }
                            }
                            busy = false
                            if (ok) {
                                val launch = WindowAdmissionGate.prompt?.continueLaunch
                                WindowAdmissionGate.confirmed()
                                launch?.invoke()
                            } else {
                                WindowAdmissionGate.fail(text("守护进程未确认释放，未打开新窗口，也没有继续释放其他窗口。",
                                    "The daemon did not confirm the release. No new window opened and no further window was released."))
                            }
                        }
                    })
            }
        }
    }
}
