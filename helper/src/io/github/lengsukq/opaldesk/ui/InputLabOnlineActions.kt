package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.daemon.plugin.InputLabCatalog
import io.github.lengsukq.opaldesk.input.InputLabOnline
import io.github.lengsukq.opaldesk.input.InputLabPrefs
import io.github.lengsukq.opaldesk.input.InputLabStatus
import io.github.lengsukq.opaldesk.plugins.PluginChannels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private sealed interface OnlineState {
    data object Checking : OnlineState
    data object Absent : OnlineState
    data object Unverified : OnlineState
    data object NetworkError : OnlineState
    data class Available(val offer: InputLabCatalog.Offer) : OnlineState
}

@Composable
internal fun InputLabOnlineActions(status: InputLabStatus, zh: Boolean, busy: Boolean,
    onBusy: (Boolean) -> Unit, onFeedback: (String) -> Unit) {
    val context = LocalContext.current
    val directory by PluginChannels.observe(context).collectAsState()
    val session = directory.session
    val scope = rememberCoroutineScope()
    var state by remember(session) { mutableStateOf<OnlineState>(OnlineState.Checking) }
    var retry by remember(session) { mutableIntStateOf(0) }
    var installing by remember { mutableStateOf(false) }
    val text = { cn: String, en: String -> if (zh) cn else en }
    LaunchedEffect(session, retry) {
        state = OnlineState.Checking
        state = try {
            OnlineState.Available(InputLabOnline.offer(context, session))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: InputLabOnline.NotPublished) {
            OnlineState.Absent
        } catch (_: InputLabOnline.Invalid) {
            OnlineState.Unverified
        } catch (_: Exception) {
            OnlineState.NetworkError
        }
    }

    val offer = (state as? OnlineState.Available)?.offer
    val canInstall = offer != null && offer.revision >= status.versionFloor &&
        (!status.installed || offer.revision > (status.installedVersion ?: 0))
    val summary = when (val current = state) {
        OnlineState.Checking -> text("正在检查 Beta 数据包…", "Checking for a Beta data pack…")
        OnlineState.Absent -> text("暂未发布在线包，仍可离线导入已有签名包。", "Online pack not published yet. Signed files can still be imported.")
        OnlineState.Unverified -> text("在线元数据签名无效或不兼容，未下载。", "Catalog signature invalid or incompatible; nothing downloaded.")
        OnlineState.NetworkError -> text("暂时无法读取 Beta 目录。", "The Beta catalog is unavailable.")
        is OnlineState.Available -> when {
            current.offer.revision < status.versionFloor -> text("在线版本过旧，已阻止降级。", "The online revision is older; downgrade blocked.")
            canInstall -> text("可用签名版本 v${current.offer.revision}", "Signed revision v${current.offer.revision} available")
            else -> text("已是当前可用版本。", "You are on the current revision.")
        }
    }
    OpalText(summary, fontSize = 12.sp, color = OpalPalette.TextSecondary)
    if (offer != null && canInstall) {
        OpalButton(
            if (installing) text("正在下载并验签…", "Downloading and verifying…")
            else if (status.installed) text("在线更新", "Update online") else text("在线安装", "Install online"),
            onClick = install@{
                if (busy || installing) return@install
                val ticket = InputLabPrefs.ticket(context, session) ?: return@install
                installing = true
                onBusy(true)
                onFeedback("")
                scope.launch {
                    try {
                        val pack = InputLabOnline.download(context, session, offer)
                        val ok = InputLabPrefs.install(context, pack, ticket)
                        if (InputLabOnline.isCurrent(context, session)) onFeedback(
                            if (ok) text("签名已验证，在线安装完成。", "Signature verified. Online installation complete.")
                            else text("未安装：数据包有变更、降级或不再兼容。", "Not installed: changed revision, downgrade, or incompatible pack."),
                        )
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: InputLabOnline.Stale) {
                        if (InputLabOnline.isCurrent(context, session)) {
                            onFeedback(text("在线版本已变更，刷新后再试。", "The online revision changed; refresh and try again."))
                            retry++
                        }
                    } catch (_: InputLabOnline.Invalid) {
                        if (InputLabOnline.isCurrent(context, session)) onFeedback(text("文件验签失败，保持现有安装。", "Download verification failed. Existing installation unchanged."))
                    } catch (_: Exception) {
                        if (InputLabOnline.isCurrent(context, session)) onFeedback(text("下载失败，保持现有安装，可重试或离线导入。", "Download failed. Retry or import a signed file; existing installation unchanged."))
                    } finally {
                        installing = false
                        onBusy(false)
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (state != OnlineState.Checking) OpalButton(
        text("检查更新", "Check for updates"), { retry++ },
        enabled = !busy, filled = false, compact = true,
    )
}
