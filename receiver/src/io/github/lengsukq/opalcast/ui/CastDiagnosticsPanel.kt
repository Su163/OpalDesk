package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.lengsukq.opalcast.BuildConfig
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.diagnostics.ReceiverFeedback
import io.github.lengsukq.opaldesk.diagnostics.FeedbackInbox
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRecord
import io.github.lengsukq.opaldesk.diagnostics.FeedbackReplyDetailActivity
import io.github.lengsukq.opaldesk.diagnostics.FeedbackKind
import io.github.lengsukq.opaldesk.diagnostics.showDeveloperReply

/** Receiver diagnostics use the same grouped console hierarchy as the host, without host-only engine metrics. */
internal fun buildCastDiagnosticsPanel(activity: Activity, pal: OpalCastPalette): LinearLayout {
    val zh = activity.resources.configuration.locale.language == "zh"
    fun tr(cn: String, en: String) = if (zh) cn else en
    fun dp(n: Int) = OpalCastTheme.dp(activity, n)
    fun label(value: String, size: Float = 12f) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(pal.inkSecondary)
    }
    fun LinearLayout.addBlock(view: View, space: Int = 10) {
        addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(space)
        })
    }
    fun TextView.setPanelPadding(inset: Int) {
        setPadding(dp(inset), dp(inset), dp(inset), dp(inset))
    }
    fun copy(value: String) {
        (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.setPrimaryClip(ClipData.newPlainText("OpalCast", value))
        Toast.makeText(activity, tr("已复制", "Copied"), Toast.LENGTH_SHORT).show()
    }
    fun input(hintText: String) = EditText(activity).apply {
        hint = hintText
        setSingleLine(true)
        minHeight = dp(48)
        textSize = 14f
        setTextColor(pal.inkPrimary)
        setHintTextColor(pal.inkMuted)
        background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 16, pal.border, 0.8f)
        setPadding(dp(12), dp(8), dp(12), dp(8))
    }
    fun card(title: String, subtitle: String = "") = buildCastSectionCard(activity, pal, title, subtitle)
    fun action(title: String, primary: Boolean = false, callback: () -> Unit) =
        OpalCastTheme.buildPillButton(activity, title, if (primary) pal.accentSoft else pal.chipBg,
            if (primary) pal.accent else pal.inkPrimary, if (primary) pal.accentBorder else pal.border,
            bold = primary, onClick = callback)
    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun appendCard(view: View) {
        root.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
    }
    val buildLabel = listOf("OpalCast ${BuildConfig.VERSION_NAME}", BuildConfig.OPAL_BUILD_BATCH)
        .filter { it.isNotBlank() }.joinToString("  ·  ")
    val overview = card(tr("帮助我们改进 OpalCast", "Help improve OpalCast"), buildLabel).apply {
        background = OpalCastTheme.floatingBarSurface(activity, pal, 26)
    }
    val quota = label(activity.getString(R.string.feedback_quota, ReceiverFeedback.remaining(activity))).apply {
        setTextColor(pal.accent)
        background = OpalCastTheme.roundedDrawable(activity, pal.accentSoft, 14, pal.accentBorder, 0.8f)
        setPanelPadding(10)
    }
    overview.addBlock(quota)
    val history = card(tr("反馈追踪", "Feedback tracking"), tr("通过反馈码查询处理状态及开发者回复", "Check status and developer replies by feedback code"))
    val historyList = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val code = input(tr("输入 8 位反馈码", "Enter 8-character feedback code"))
    val status = label("", 13f).apply {
        visibility = View.GONE
        setLinkTextColor(pal.accent)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 16, pal.border, 0.8f)
        setPanelPadding(12)
    }
    var localRecords = emptyList<FeedbackRecord>()
    fun lookup(value: String) {
        status.visibility = View.VISIBLE
        status.text = tr("查询中…", "Checking…")
        fun display(item: ReceiverFeedback.FeedbackStatus?) {
            if (activity.isDestroyed || activity.isFinishing) return
            if (item == null) {
                status.text = tr("未找到记录或查询失败", "Not found or unavailable")
            } else {
                val state = when (item.status) {
                    "open" -> tr("排查中", "Investigating")
                    "fixed_pending_release" -> tr("已修复 · 待发布", "Fixed · awaiting release")
                    "fixed_in_version" -> tr("已修复", "Fixed")
                    "resolved" -> tr("已处理", "Resolved")
                    "ignored" -> tr("已归档", "Archived")
                    else -> tr("状态未知", "Unknown status")
                }
                val header = listOf("#$value", state, item.fixedVersion).filter { it.isNotBlank() }.joinToString("\n")
                if (item.reply.isBlank()) status.text = header else status.showDeveloperReply(item.reply, "$header\n")
            }
        }
        val local = localRecords.firstOrNull { it.owned && it.shortCode.equals(value.removePrefix("#"), true) }
        if (local == null) {
            ReceiverFeedback.lookup(value, ::display)
        } else {
            FeedbackInbox.refresh(force = true) { result ->
                val fresh = localRecords.firstOrNull { it.eventId == local.eventId }
                display(fresh?.takeIf { result.success && it.lastCheckedAtMs > local.lastCheckedAtMs }?.let {
                    ReceiverFeedback.FeedbackStatus(it.status.wireValue, it.fixedVersion, it.replyNote)
                })
            }
        }
    }
    fun refreshHistory() {
        quota.text = activity.getString(R.string.feedback_quota, ReceiverFeedback.remaining(activity))
        historyList.removeAllViews()
        val records = ReceiverFeedback.history(activity)
        if (records.isEmpty()) historyList.addBlock(label(tr("暂无反馈记录", "No feedback yet"), 13f).apply {
            setPanelPadding(12)
            background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 16, pal.border, 0.8f)
        })
        records.forEach { record ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPanelPadding(10)
                background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 16, pal.border, 0.8f)
            }
            row.addView(label("#$record", 14f).apply {
                typeface = Typeface.MONOSPACE
                setTextColor(pal.inkPrimary)
            })
            val actions = mutableListOf<View>()
            val local = localRecords.firstOrNull { it.owned && it.shortCode == record && it.replyNote.isNotBlank() }
            if (local != null) {
                val title = if (local.replyUnread) tr("新回复", "New reply") else tr("回复", "Reply")
                actions.add(action(title, primary = local.replyUnread) {
                    activity.startActivity(FeedbackReplyDetailActivity.intent(activity, local))
                })
            }
            actions.add(action(tr("查询", "Check")) { lookup(record) })
            actions.add(action(tr("复制编号", "Copy code")) { copy(record) })
            row.addView(OpalCastTheme.buildActionStrip(activity, *actions.toTypedArray()))
            historyList.addBlock(row, 6)
        }
    }
    overview.addBlock(OpalCastTheme.buildActionStrip(activity,
        action(activity.getString(R.string.feedback_bug), true) { showReceiverFeedback(activity, FeedbackKind.BUG, ::refreshHistory) },
        action(activity.getString(R.string.feedback_feature)) { showReceiverFeedback(activity, FeedbackKind.FEATURE, ::refreshHistory) },
    ))
    appendCard(overview)
    history.observeFeedback { records ->
        localRecords = records
        refreshHistory()
    }
    if (android.os.Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) {
        history.addView(action(tr("开启回复通知", "Enable reply notifications")) {
            activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4120)
        })
    }
    history.addBlock(code)
    history.addView(action(tr("查询反馈", "Find feedback")) { lookup(code.text.toString().trim()) })
    history.addBlock(status)
    history.addBlock(historyList, 2)
    refreshHistory()

    val live = card(tr("实时诊断日志", "Diagnostic logs"), tr("仅显示本应用经过脱敏的近期日志", "Recent sanitized logs from this app only"))
    var entries = emptyList<String>()
    val search = input(tr("搜索日志", "Search logs"))
    val output = label("", 12f).apply {
        setTextIsSelectable(true)
        setTextColor(pal.inkPrimary)
        setLineSpacing(dp(3).toFloat(), 1f)
        setPanelPadding(12)
        background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 18, pal.border, 0.8f)
    }
    val count = label("", 12f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    var refreshed = false
    var loading = false
    fun render() {
        val query = search.text.toString().trim()
        val matched = entries.filter { it.contains(query, ignoreCase = true) }
        count.text = when {
            loading -> tr("正在读取日志…", "Reading logs…")
            !refreshed -> tr("尚未读取", "Not loaded")
            query.isBlank() -> tr("${entries.size} 条 · 最新在前", "${entries.size} entries · newest first")
            else -> tr("匹配 ${matched.size} / ${entries.size} 条", "${matched.size} / ${entries.size} matching")
        }
        output.typeface = if (matched.isEmpty()) Typeface.DEFAULT else Typeface.MONOSPACE
        output.text = when {
            !refreshed -> tr("点击刷新加载日志", "Tap refresh to load logs")
            entries.isEmpty() -> tr("暂无可显示的日志", "No logs available")
            matched.isEmpty() -> tr("未找到匹配日志", "No matching logs")
            else -> matched.asReversed().joinToString("\n\n")
        }
    }
    fun report() = "OpalCast ${BuildConfig.VERSION_NAME} ${BuildConfig.OPAL_BUILD_BATCH}\n" + entries.joinToString("\n")
    val refresh = action(tr("刷新", "Refresh"), true) {
        if (loading) return@action
        loading = true
        render()
        ReceiverFeedback.refreshLogs { lines ->
            if (!activity.isFinishing && !activity.isDestroyed) {
                entries = lines
                refreshed = true
                loading = false
                render()
            }
        }
    }
    live.addBlock(OpalCastTheme.buildActionStrip(activity, refresh,
        action(tr("复制", "Copy")) { copy(report()) },
        action(tr("分享", "Share")) {
            activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, report())
            }, tr("分享诊断日志", "Share diagnostic logs")))
        },
    ))
    live.addBlock(search, 4)
    live.addBlock(count, 8)
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = render()
        override fun afterTextChanged(s: Editable?) = Unit
    })
    live.addBlock(output, 6)
    render()
    appendCard(live)
    appendCard(history)
    return root
}

private fun View.observeFeedback(observer: (List<FeedbackRecord>) -> Unit) {
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        private var stop: (() -> Unit)? = null

        override fun onViewAttachedToWindow(view: View) {
            stop = FeedbackInbox.observe(observer)
        }

        override fun onViewDetachedFromWindow(view: View) {
            stop?.invoke()
            stop = null
        }
    })
}

internal fun buildFeedbackUnreadBanner(activity: Activity, pal: OpalCastPalette): TextView {
    val zh = activity.resources.configuration.locale.language == "zh"
    return TextView(activity).apply {
        val pad = OpalCastTheme.dp(activity, 14)
        setPadding(pad, pad, pad, pad)
        setTextColor(pal.accent)
        background = OpalCastTheme.roundedDrawable(activity, pal.accentSoft, 16, pal.border, 0.8f)
        visibility = View.GONE
        observeFeedback { records ->
            val unread = records.filter { it.owned && it.replyUnread }
            val next = unread.firstOrNull()
            visibility = if (next == null) View.GONE else View.VISIBLE
            if (next != null) {
                text = if (zh) "反馈有新回复（${unread.size}） · 查看详情" else "Unread feedback replies: ${unread.size} · View"
                setOnClickListener { activity.startActivity(FeedbackReplyDetailActivity.intent(activity, next)) }
            }
        }
    }
}
