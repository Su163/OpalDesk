package io.github.lengsukq.opaldesk.guide

import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import android.content.Context
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.update.AppUpdateLogic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class OpalGuideAnnouncement(
    val badge: String,
    val title: String,
    val body: String,
)

data class OpalGuideItem(
    val badge: String,
    val accent: String,
    val title: String,
    val body: String,
    val action: String = "",
    val actionLabel: String = "",
)

data class OpalGuideSection(
    val id: String,
    val title: String,
    val items: List<OpalGuideItem>,
)

data class OpalGuideLink(
    val label: String,
    val url: String,
    val action: String,
)

data class OpalGuideDocument(
    val schemaVersion: Int,
    val updatedAt: String,
    val headline: String,
    val subtitle: String,
    val announcement: OpalGuideAnnouncement?,
    val sections: List<OpalGuideSection>,
    val links: List<OpalGuideLink>,
)

data class OpalGuideUiState(
    val document: OpalGuideDocument = OpalGuidePolicy.DEFAULT_GUIDE,
    val fromRemote: Boolean = false,
    val refreshing: Boolean = false,
    val lastError: String = "",
)

/**
 * Pure-JVM testable parser, host allowlist, multi-route fetch strategy, and built-in offline
 * fallback for OpalDesk's hot-updateable in-desktop Feature Guide (`site/guide.json`).
 */
object OpalGuidePolicy {
    const val GITHUB_REPO_URL = "https://github.com/lengsukq/OpalDesk"
    const val GITHUB_PAGES_HOME_URL = "https://lengsukq.github.io/OpalDesk/"
    const val GITHUB_PAGES_GUIDE_URL = GitHubDownloadRoutes.GUIDE_PAGES
    const val RAW_GITHUB_GUIDE_URL = GitHubDownloadRoutes.GUIDE_RAW

    const val ACTION_OPEN_SHORTCUTS = "open_shortcuts"
    const val ACTION_OPEN_DPI = "open_dpi"
    const val ACTION_OPEN_TILING = "open_tiling"
    const val ACTION_OPEN_DOCK_SETTINGS = "open_dock_settings"
    const val ACTION_OPEN_CONTROL_CENTER = "open_control_center"
    const val ACTION_OPEN_CONSOLE = "open_console"
    const val ACTION_JOIN_QQ = "join_qq"
    const val ACTION_OPEN_URL = "open_url"

    private const val MAX_SECTIONS = 6
    private const val MAX_ITEMS_PER_SECTION = 16
    private const val MAX_LINKS = 6

    private val ALLOWED_EXTERNAL_HOSTS = setOf(
        "github.com",
        "lengsukq.github.io",
    )

    val DEFAULT_GUIDE: OpalGuideDocument = OpalGuideDocument(
        schemaVersion = 1,
        updatedAt = "2026-12-25",
        headline = "OpalDesk 使用指南",
        subtitle = "设置桌面、连接另一块屏幕、排查投屏和输入问题",
        announcement = OpalGuideAnnouncement(
            badge = "桌面外观",
            title = "同一部手机，外屏和车机可用不同布局",
            body = "选中相应槽位，在 DeX 设置搜「窗口栏大小」，可分别调整经典或极简样式。「顶栏与 Dock 栏 → 显示与位置」还可单独记住此槽位的 Dock 位置与顶栏显隐。",
        ),
        sections = listOf(
            OpalGuideSection(
                id = "features",
                title = "日常操作",
                items = listOf(
                    OpalGuideItem(
                        badge = "窗口",
                        accent = "blue",
                        title = "拖动、放大或调整极简窗口",
                        body = "在支持的 DeX 或台前调度槽位中选「极简模式」。拖顶部横条移动，双击放大或还原，拖右下角缩放。按住横条 1.2 秒不动打开窗口设置。",
                        action = ACTION_OPEN_DOCK_SETTINGS,
                        actionLabel = "顶栏与 Dock",
                    ),
                    OpalGuideItem(
                        badge = "应用大小",
                        accent = "cyan",
                        title = "窗口栏太大，还是应用里的字太小？",
                        body = "窗口栏大小只调标题、按钮和横条。要改应用内容，从窗口标题栏或菜单打开应用显示设置，调百分比后松手保存。若应用没有切换单双栏，可重新加载该应用。",
                        action = ACTION_OPEN_DPI,
                        actionLabel = "显示设置",
                    ),
                    OpalGuideItem(
                        badge = "桌面与启动",
                        accent = "emerald",
                        title = "按 Home 直接进入指定桌面",
                        body = "手机「设置 → 桌面与启动 → 默认桌面应用」中申请系统默认桌面角色。自动进入可跟随槽位或指定模式；引擎未就绪时仍可从启动页打开本机应用。",
                        action = ACTION_OPEN_CONSOLE,
                        actionLabel = "打开控制台",
                    ),
                    OpalGuideItem(
                        badge = "迁移",
                        accent = "blue",
                        title = "只导出或导入需要的配置",
                        body = "手机「设置 → 备份与恢复」中选择类别和槽位。导入前先看预览：所选设置和同编号槽位布局会被替换，按应用配置合并，模板只新增。备份不含应用或信任凭据。",
                        action = ACTION_OPEN_CONSOLE,
                        actionLabel = "打开控制台",
                    ),
                    OpalGuideItem(
                        badge = "外接屏",
                        accent = "amber",
                        title = "只把一个应用放到另一块屏幕",
                        body = "有线：在手机「显示 → 外接显示器」选择「显示单应用」。Android OpalCast：在设备工作区选择「单应用全屏」；它不需要应用小窗的悬浮窗权限。两者都不是主屏镜像。",
                        action = ACTION_OPEN_CONSOLE,
                        actionLabel = "打开控制台",
                    ),
                    OpalGuideItem(
                        badge = "扩展",
                        accent = "cyan",
                        title = "投屏插件和输入实验室怎么选？",
                        body = "普通局域网投屏不用插件。手机「插件」可单独装 Moonlight、IPv6、CarPlay、ICCOA CarLink 和 AirPlay，后面三项是实验功能。输入实验室需要主程序和插件渠道均为内测，再在其页面下载签名数据包。",
                        action = ACTION_OPEN_CONSOLE,
                        actionLabel = "打开控制台",
                    ),
                ),
            ),
            OpalGuideSection(
                id = "tips",
                title = "实用技巧与排障",
                items = listOf(
                    OpalGuideItem(
                        badge = "息屏",
                        accent = "amber",
                        title = "想关手机屏幕，又要继续操作桌面？",
                        body = "优先用投屏工具栏的息屏。伪息屏只是遮住手机画面，不能用于镜像。实验室「锁屏时尝试保留投屏连接」不等于解锁应用；若显示系统锁屏，仍需在手机上解锁。",
                        action = ACTION_OPEN_CONSOLE,
                        actionLabel = "打开控制台",
                    ),
                    OpalGuideItem(
                        badge = "外接屏",
                        accent = "blue",
                        title = "选了 3:2，外屏为什么还有黑边？",
                        body = "逻辑画布和物理输出不是同一个尺寸。若画布为 1920×1280、显示器实际接收 1920×1080，等比显示可能有黑边。先核对两个尺寸和显示器支持的模式，不要靠改窗口栏或应用 DPI 消除黑边。",
                        action = ACTION_OPEN_CONSOLE,
                        actionLabel = "打开控制台",
                    ),
                    OpalGuideItem(
                        badge = "键鼠",
                        accent = "emerald",
                        title = "为什么右键变成返回？",
                        body = "在 DeX 设置搜索「键鼠映射」，编辑右键返回规则。只想在办公软件中保留右键菜单，就在「不使用此映射的应用」勾选该应用并保存；全局不需要才关闭该规则。",
                        action = ACTION_OPEN_SHORTCUTS,
                        actionLabel = "查看快捷键",
                    ),
                    OpalGuideItem(
                        badge = "连接",
                        accent = "cyan",
                        title = "连接一下就断开时怎么排查？",
                        body = "核对主机与接收端版本、设备身份和网络。手机启用 VPN 或代理时，确认局域网仍可直连。若仍失败，从两端导出同一时间段的日志，注明连接方式、出错时间和是否已经出现首帧。",
                        action = ACTION_OPEN_CONSOLE,
                        actionLabel = "打开控制台",
                    ),
                ),
            ),
        ),
        links = listOf(
            OpalGuideLink("完整使用手册", "$GITHUB_REPO_URL/blob/main/docs/USER_GUIDE.md", ACTION_OPEN_URL),
            OpalGuideLink("项目官网", GITHUB_PAGES_HOME_URL, ACTION_OPEN_URL),
            OpalGuideLink("加入 QQ 频道", "", ACTION_JOIN_QQ),
        ),
    )

    fun buildFetchUrls(preferredRoute: DownloadRoute): List<String> = GitHubDownloadRoutes.guideUrls(preferredRoute)

    fun isAllowedFetchUrl(url: String): Boolean = GitHubDownloadRoutes.isGuideUrl(url)

    fun isAllowedExternalLinkUrl(url: String): Boolean {
        val uri = parseHttpsUri(url) ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return host in ALLOWED_EXTERNAL_HOSTS && uri.rawUserInfo == null && uri.port in setOf(-1, 443)
    }

    fun formatSourceLabel(fromRemote: Boolean, updatedAt: String, refreshing: Boolean): String = when {
        refreshing -> "同步云端…"
        fromRemote && updatedAt.isNotBlank() -> "云端最新 · $updatedAt"
        fromRemote -> "云端已同步"
        else -> "离线内置版"
    }

    fun parseGuideJson(rawJson: String): OpalGuideDocument? {
        if (rawJson.isBlank() || rawJson.length > 128_000) return null
        val root = try {
            AppUpdateLogic.JsonLite.parse(rawJson) as? Map<*, *>
        } catch (_: Throwable) {
            null
        } ?: return null

        val schemaVersion = (root["schemaVersion"] as? Number)?.toInt() ?: 1
        val headline = cleanText(root["headline"], 64).ifEmpty { DEFAULT_GUIDE.headline }
        val subtitle = cleanText(root["subtitle"], 120).ifEmpty { DEFAULT_GUIDE.subtitle }
        val updatedAt = cleanText(root["updatedAt"], 32)

        val annMap = root["announcement"] as? Map<*, *>
        val announcement = if (annMap != null) {
            val aTitle = cleanText(annMap["title"], 96)
            val aBody = cleanText(annMap["body"], 400)
            if (aTitle.isNotEmpty() || aBody.isNotEmpty()) {
                OpalGuideAnnouncement(
                    badge = cleanText(annMap["badge"], 28).ifEmpty { "公告" },
                    title = aTitle,
                    body = aBody,
                )
            } else {
                null
            }
        } else {
            null
        }

        val rawSections = root["sections"] as? List<*> ?: return null
        val sections = ArrayList<OpalGuideSection>()
        for (secAny in rawSections) {
            if (sections.size >= MAX_SECTIONS) break
            val secMap = secAny as? Map<*, *> ?: continue
            val secTitle = cleanText(secMap["title"], 32)
            val rawItems = secMap["items"] as? List<*> ?: continue
            val items = ArrayList<OpalGuideItem>()
            for (itemAny in rawItems) {
                if (items.size >= MAX_ITEMS_PER_SECTION) break
                val itemMap = itemAny as? Map<*, *> ?: continue
                val iTitle = cleanText(itemMap["title"], 64)
                val iBody = cleanText(itemMap["body"], 360)
                if (iTitle.isEmpty() || iBody.isEmpty()) continue
                items.add(
                    OpalGuideItem(
                        badge = cleanText(itemMap["badge"], 24),
                        accent = cleanText(itemMap["accent"], 16).lowercase(Locale.US),
                        title = iTitle,
                        body = iBody,
                        action = cleanText(itemMap["action"], 32),
                        actionLabel = cleanText(itemMap["actionLabel"], 24),
                    ),
                )
            }
            if (secTitle.isNotEmpty() && items.isNotEmpty()) {
                val secId = cleanText(secMap["id"], 32).ifEmpty { "sec_${sections.size}" }
                sections.add(OpalGuideSection(id = secId, title = secTitle, items = items))
            }
        }
        if (sections.isEmpty()) return null

        val rawLinks = root["links"] as? List<*>
        val links = ArrayList<OpalGuideLink>()
        if (rawLinks != null) {
            for (linkAny in rawLinks) {
                if (links.size >= MAX_LINKS) break
                val lm = linkAny as? Map<*, *> ?: continue
                val label = cleanText(lm["label"], 28)
                val action = cleanText(lm["action"], 32).ifEmpty { ACTION_OPEN_URL }
                val url = cleanText(lm["url"], 240)
                if (label.isEmpty()) continue
                if (action == ACTION_OPEN_URL && !isAllowedExternalLinkUrl(url)) continue
                links.add(OpalGuideLink(label = label, url = url, action = action))
            }
        }

        return OpalGuideDocument(
            schemaVersion = schemaVersion,
            updatedAt = updatedAt,
            headline = headline,
            subtitle = subtitle,
            announcement = announcement,
            sections = sections,
            links = links.ifEmpty { DEFAULT_GUIDE.links },
        )
    }

    private fun parseHttpsUri(raw: String): URI? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }
        return if ("https".equals(uri.scheme, ignoreCase = true)) uri else null
    }

    private fun cleanText(raw: Any?, maxLen: Int): String =
        (raw as? String)?.trim()?.take(maxLen).orEmpty()
}

/**
 * Runtime hot-update store for OpalDesk's built-in Feature Guide.
 * Immediately renders cached/bundled content (0ms) and refreshes asynchronously in the background.
 */
object OpalGuideStore {
    private const val CACHE_FILENAME = "opaldesk_guide_cache_v1.json"
    private const val REFRESH_TTL_MS = 30L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 7_000

    private val ioExec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OpalGuideFetch").apply { isDaemon = true }
    }
    private val cacheHydrated = AtomicBoolean(false)
    private val refreshInFlight = AtomicBoolean(false)

    @Volatile
    private var lastSuccessFetchMs = 0L

    private val _stateFlow = MutableStateFlow(OpalGuideUiState())
    val stateFlow: StateFlow<OpalGuideUiState> = _stateFlow.asStateFlow()

    fun hydrateCache(ctx: Context?) {
        val appCtx = ctx?.applicationContext ?: return
        if (!cacheHydrated.compareAndSet(false, true)) return
        ioExec.execute {
            val file = File(appCtx.filesDir, CACHE_FILENAME)
            if (!file.isFile) return@execute
            val parsed = runCatching {
                val raw = file.readText(StandardCharsets.UTF_8)
                OpalGuidePolicy.parseGuideJson(raw)
            }.getOrNull() ?: return@execute
            val cur = _stateFlow.value
            if (!cur.fromRemote) {
                _stateFlow.value = cur.copy(document = parsed, fromRemote = true)
            }
        }
    }

    fun refreshIfStale(ctx: Context?, force: Boolean = false) {
        val appCtx = ctx?.applicationContext ?: return
        hydrateCache(appCtx)
        val now = System.currentTimeMillis()
        if (!force && lastSuccessFetchMs > 0L && (now - lastSuccessFetchMs) < REFRESH_TTL_MS) {
            return
        }
        if (!refreshInFlight.compareAndSet(false, true)) return
        _stateFlow.value = _stateFlow.value.copy(refreshing = true, lastError = "")

        ioExec.execute {
            try {
                val route = DownloadRoute.fromIndex(AppPrefs.getUpdateDownloadRoute(appCtx))
                val candidates = OpalGuidePolicy.buildFetchUrls(route)
                var fetchedRaw: String? = null
                var fetchedDoc: OpalGuideDocument? = null
                var lastErr = ""

                for (urlStr in candidates) {
                    if (!OpalGuidePolicy.isAllowedFetchUrl(urlStr)) continue
                    val attempt = fetchUrlText(urlStr)
                    if (attempt.isSuccess) {
                        val raw = attempt.getOrNull().orEmpty()
                        val parsed = OpalGuidePolicy.parseGuideJson(raw)
                        if (parsed != null) {
                            fetchedRaw = raw
                            fetchedDoc = parsed
                            break
                        } else {
                            lastErr = "指南格式解析失败"
                        }
                    } else {
                        lastErr = attempt.exceptionOrNull()?.message ?: "网络连接超时"
                    }
                }

                if (fetchedDoc != null && fetchedRaw != null) {
                    lastSuccessFetchMs = System.currentTimeMillis()
                    runCatching {
                        val tmp = File(appCtx.filesDir, "$CACHE_FILENAME.tmp")
                        val dst = File(appCtx.filesDir, CACHE_FILENAME)
                        tmp.writeText(fetchedRaw, StandardCharsets.UTF_8)
                        if (!tmp.renameTo(dst)) {
                            dst.writeText(fetchedRaw, StandardCharsets.UTF_8)
                            tmp.delete()
                        }
                    }
                    _stateFlow.value = OpalGuideUiState(
                        document = fetchedDoc,
                        fromRemote = true,
                        refreshing = false,
                        lastError = "",
                    )
                    OpalLogStore.i("Guide", "Synced remote guide (updatedAt=${fetchedDoc.updatedAt})")
                } else {
                    _stateFlow.value = _stateFlow.value.copy(
                        refreshing = false,
                        lastError = if (force) "暂未连上云端指南（当前展示离线版）" else "",
                    )
                    if (force && lastErr.isNotBlank()) {
                        OpalLogStore.w("Guide", "Remote guide refresh failed: $lastErr")
                    }
                }
            } finally {
                refreshInFlight.set(false)
            }
        }
    }

    private fun fetchUrlText(urlStr: String): Result<String> = runCatching {
        val conn = GitHubDownloadRoutes.openPublic(urlStr).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "OpalDesk-Android")
        }
        try {
            val code = conn.responseCode
            if (code != 200) {
                throw IllegalStateException("HTTP $code")
            }
            if (!OpalGuidePolicy.isAllowedFetchUrl(conn.url.toString())) {
                throw SecurityException("Disallowed redirect host")
            }
            val maxBytes = 128_000
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(4096)
            conn.inputStream.use { input ->
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IllegalStateException("Guide payload too large")
                    }
                    out.write(buf, 0, read)
                }
            }
            out.toString(StandardCharsets.UTF_8.name())
        } finally {
            conn.disconnect()
        }
    }
}
