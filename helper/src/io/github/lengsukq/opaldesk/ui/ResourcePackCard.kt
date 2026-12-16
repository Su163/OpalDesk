package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.resourcepacks.InstalledResourcePack
import io.github.lengsukq.opaldesk.resourcepacks.AndroidResourcePacks
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.lengsukq.opaldesk.widgets.CommunityTheme
import io.github.lengsukq.opaldesk.widgets.CommunityPackPreview

@Composable
internal fun ResourcePackCard(
    local: InstalledResourcePack?,
    browse: BrowsePack?,
    busy: Boolean,
    zh: Boolean,
    onInstall: () -> Unit,
    onEnable: () -> Unit,
    onRollback: () -> Unit,
    onUninstall: () -> Unit,
) {
    val context = LocalContext.current
    val meta = local?.pack?.metadata ?: browse?.entry?.metadata ?: return
    var expanded by remember(meta.id) { mutableStateOf(false) }
    var confirm by remember(meta.id) { mutableStateOf(false) }
    val update = browse?.entry?.metadata?.versionCode?.let { it > meta.versionCode } == true
    val peek by produceState<ResourcePack?>(null, meta.id, expanded, local) {
        value = null
        if (!expanded || browse?.bundled != true || local != null) return@produceState
        value = withContext(Dispatchers.IO) {
            try { AndroidResourcePacks.previewSample(context, "android-host", meta.id) }
            catch (canceled: CancellationException) { throw canceled }
            catch (_: Exception) { null }
        }
    }
    OpalGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OpalText(meta.title, fontSize = 15.sp)
            OpalText(meta.publisher + " · v" + meta.versionCode + " · " +
                if (browse?.bundled == true) (if (zh) "内置样例" else "Bundled sample")
                else (if (zh) "已验证签名" else "Verified signature"),
                color = OpalPalette.TextSecondary, fontSize = 11.sp)
            if (meta.description.isNotBlank()) OpalText(meta.description, fontSize = 12.sp,
                color = OpalPalette.TextSecondary)
            OpalText(capabilityLabel(meta.type, zh), fontSize = 11.sp, color = OpalPalette.TextMuted)
            if (browse != null && (local == null || update)) {
                OpalButton(if (update) (if (zh) "验证并更新" else "Verify & update") else
                    (if (zh) "验证并安装" else "Verify & install"), onInstall, enabled = !busy, compact = true)
            }
            if (local == null) {
                if (browse?.bundled == true) {
                    OpalButton(if (zh) "预览" else "Preview", { expanded = !expanded }, compact = true, filled = false)
                    if (expanded) peek?.let { CommunityPackPreview(it, zh) }
                }
                return@Column
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OpalButton(if (zh) "详情" else "Details", { expanded = !expanded }, compact = true, filled = false)
                OpalButton(if (local.enabled) (if (zh) "停用" else "Disable") else (if (zh) "启用" else "Enable"),
                    onEnable, enabled = !busy, compact = true, filled = false)
            }
            if (expanded) {
                CommunityPackPreview(local.pack, zh)
                if (local.enabled && meta.type == "theme") {
                    OpalButton(if (zh) "应用外观" else "Apply appearance",
                        { CommunityTheme.select(context, meta.id) }, compact = true, enabled = !busy)
                    OpalButton(if (zh) "使用原有外观" else "Use my own appearance",
                        { CommunityTheme.select(context, null) }, compact = true, enabled = !busy, filled = false)
                }
                if (local.canRollback) OpalButton(if (zh) "恢复上一已验证版本" else "Restore last verified version",
                    onRollback, enabled = !busy, compact = true, filled = false)
                OpalButton(if (zh) "卸载资源…" else "Uninstall resource…", { confirm = true },
                    enabled = !busy, compact = true, filled = false, accent = OpalPalette.AccentDanger)
            }
            if (confirm) {
                OpalText(if (zh) "卸载只移除资源；语言排序和桌面位置保留。" else
                    "Uninstall removes only the resource. Language order and widget positions are kept.",
                    color = OpalPalette.TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpalButton(if (zh) "确认卸载" else "Uninstall", { confirm = false; onUninstall() },
                        enabled = !busy, compact = true, accent = OpalPalette.AccentDanger)
                    OpalButton(if (zh) "取消" else "Cancel", { confirm = false }, compact = true, filled = false)
                }
            }
        }
    }
}

private fun capabilityLabel(type: String, zh: Boolean): String = when (type) {
    "language" -> if (zh) "仅翻译文字 · 安装后在语言顺序中选择" else "Text only · Select it in Language order after installing"
    "theme" -> if (zh) "仅外观 · 不改变工具位置或权限" else "Appearance only · No changes to tool positions or permissions"
    else -> if (zh) "由系统渲染 · 不运行第三方代码 · 不读取通知和剪贴板" else
        "Rendered by OpalDesk · No third-party code, notifications or clipboard access"
}
