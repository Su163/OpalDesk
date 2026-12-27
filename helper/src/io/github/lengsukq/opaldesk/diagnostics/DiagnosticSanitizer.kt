package io.github.lengsukq.opaldesk.diagnostics

import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus

/**
 * Pure JVM-testable diagnostic log sanitizer and GZIP compressor.
 * Redacts local filesystem user directories, auth tokens, Sentry/GitHub secrets,
 * ADB pairing codes, and private LAN IP octets before uploading logs.
 */
object DiagnosticSanitizer {
    const val DEFAULT_MAX_HELPER_ENTRIES = 200
    const val DEFAULT_MAX_DAEMON_LINES = 200
    const val MAX_DISPLAY_DIAGNOSTICS = 100
    private const val MAX_CAST_ENDS = 8
    const val MAX_HOST_POWER_DIAGNOSTICS = 32
    const val MAX_STABILITY_DIAGNOSTICS = 64
    const val DEFAULT_MAX_GZIP_BYTES = 512 * 1024

    private val USER_HOME_PATH_REGEX = Regex("""(/(?:Users|home)/)([^/\s"'`]+)""")
    private val ANDROID_STORAGE_PATH_REGEX = Regex("""(/storage/emulated/)\d+""")
    private val ANDROID_DATA_USER_REGEX = Regex("""(/data/user/)\d+""")
    private val BEARER_TOKEN_REGEX = Regex("""(?i)\b(Bearer\s+)[A-Za-z0-9._~+/=-]{6,}""")
    private val SENTRY_TOKEN_REGEX = Regex("""\bsntry[a-zA-Z0-9_-]{8,}\b""")
    private val GITHUB_TOKEN_REGEX = Regex("""\b(?:gh[pousr]_[A-Za-z0-9_]{10,}|github_pat_[A-Za-z0-9_]{10,})\b""")
    private val KEY_VALUE_SECRET_REGEX = Regex(
        """(?i)\b(token|auth_?token|access_?token|secret|password|passwd|api_?key|authorization|pairing_?code)\b(\s*[:=]\s*)([^\s,;"'&}\]]+)""",
    )
    private val ADB_PAIR_COMMAND_REGEX = Regex("""(?i)\b(adb\s+pair\s+\S+\s+)(\d{6})\b""")
    private val LAN_IP_192_REGEX = Regex("""\b(192\.168)\.\d{1,3}\.\d{1,3}\b""")
    private val LAN_IP_10_REGEX = Regex("""\b(10)\.\d{1,3}\.\d{1,3}\.\d{1,3}\b""")
    private val LAN_IP_172_REGEX = Regex("""\b(172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b""")

    fun sanitizeText(raw: String): String {
        if (raw.isEmpty()) return raw
        var out = raw
        out = USER_HOME_PATH_REGEX.replace(out, "$1<redacted>")
        out = ANDROID_STORAGE_PATH_REGEX.replace(out, "$1<user>")
        out = ANDROID_DATA_USER_REGEX.replace(out, "$1<uid>")
        out = BEARER_TOKEN_REGEX.replace(out, "$1<redacted>")
        out = SENTRY_TOKEN_REGEX.replace(out, "<redacted_sentry_token>")
        out = GITHUB_TOKEN_REGEX.replace(out, "<redacted_gh_token>")
        out = ADB_PAIR_COMMAND_REGEX.replace(out, "$1<redacted_pin>")
        out = KEY_VALUE_SECRET_REGEX.replace(out) { m ->
            "${m.groupValues[1]}${m.groupValues[2]}<redacted>"
        }
        out = LAN_IP_192_REGEX.replace(out, "$1.*.*")
        out = LAN_IP_10_REGEX.replace(out, "$1.*.*.*")
        out = LAN_IP_172_REGEX.replace(out, "$1.*.*")
        return out
    }

    fun buildSanitizedReportText(
        appVersion: String,
        deviceSummary: String,
        reporterName: String,
        problemDescription: String,
        status: DaemonStatus,
        scene: CompositorScene,
        remote: RemoteStreamStatus,
        helperEntries: List<OpalLogEntry>,
        daemonLogText: String,
        generatedAtText: String,
        maxHelperEntries: Int = DEFAULT_MAX_HELPER_ENTRIES,
        maxDaemonLines: Int = DEFAULT_MAX_DAEMON_LINES,
        env: DiagnosticEnvironmentSnapshot = DiagnosticEnvironmentSnapshot(),
        usageScene: FeedbackUsageScene? = null,
        displayDiagnosticEntries: List<OpalLogEntry> = emptyList(),
    ): String {
        val ordinaryHelper = helperEntries.filterNot { it.tag == DisplayStabilityTrace.TAG }
        val recentHelper = if (ordinaryHelper.size > maxHelperEntries) {
            ordinaryHelper.takeLast(maxHelperEntries)
        } else {
            ordinaryHelper
        }
        val daemonLines = daemonLogText.lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .toList()
        val recentDaemon = selectDaemonLinesPreservingStartup(daemonLines, maxDaemonLines)
        val castEnds = daemonLines.filter(::isCastEnd).map { it.removePrefix("[DISPLAY_DIAG] ") }.distinct().takeLast(MAX_CAST_ENDS)
        val powerDaemon = latestHostPowerLines(daemonLines, MAX_HOST_POWER_DIAGNOSTICS).map(::unmarkDisplay)
        val powerHelper = preferLatest(
            helperEntries.filter { it.tag == "ScreenPower" },
            displayDiagnosticEntries.filter { it.tag == "ScreenPower" },
            MAX_HOST_POWER_DIAGNOSTICS,
            OpalLogEntry::formatLine,
        )
        val stability = preferLatest(helperEntries.filter { it.tag == DisplayStabilityTrace.TAG },
            displayDiagnosticEntries.filter { it.tag == DisplayStabilityTrace.TAG }, MAX_STABILITY_DIAGNOSTICS, OpalLogEntry::formatLine)
        val displayDaemon = daemonLines.filter { isDisplayDiagnosticLine(it) && !isCastEnd(it) && !isHostPowerDiagnosticLine(it) }
            .map { it.removePrefix("[DISPLAY_DIAG] ") }.distinct().takeLast(MAX_DISPLAY_DIAGNOSTICS)
        val displayHelper = (displayDiagnosticEntries + helperEntries).filter { it.tag == "DisplayDiag" }
            .distinctBy { it.formatLine() }.takeLast(MAX_DISPLAY_DIAGNOSTICS)
        val baseReport = OpalLogFilter.buildDiagnosticReport(
            appVersion = appVersion,
            deviceSummary = deviceSummary,
            status = status,
            scene = scene,
            remote = remote,
            helperEntries = recentHelper.filterNot { it.tag == "ScreenPower" || it.tag == DisplayStabilityTrace.TAG },
            daemonLogText = recentDaemon.filterNot(::isHostPowerDiagnosticLine).joinToString("\n"),
            generatedAtText = generatedAtText,
            env = env,
        )
        val header = buildString {
            appendLine("=== 用户反馈信息 ===")
            appendLine("用户名: ${reporterName.trim().ifEmpty { "(未填写)" }}")
            appendLine("问题描述: ${problemDescription.trim().ifEmpty { "(未填写)" }}")
            usageScene?.let { appendLine("使用场景: ${it.wireValue}") }
            appendLine()
        }
        val displayReport = buildString {
            if (powerHelper.isNotEmpty() || powerDaemon.isNotEmpty()) {
                appendLine()
                appendLine("=== Host screen power diagnostics (logical state, not panel measurement) ===")
                powerHelper.forEach { appendLine(it.formatLine()) }
                powerDaemon.forEach { appendLine(it) }
            }
            if (stability.isNotEmpty()) {
                appendLine()
                appendLine("=== Display stability transitions (first frame observations, no continuous sampling) ===")
                stability.forEach { appendLine(it.formatLine()) }
            }
            if (castEnds.isNotEmpty()) {
                appendLine()
                appendLine("=== 投屏断链（Host 观察；首帧指已编码，不代表接收端已显示）===")
                castEnds.forEach { appendLine(it) }
            }
            if (displayHelper.isNotEmpty() || displayDaemon.isNotEmpty()) {
                appendLine()
                appendLine("=== 显示配置专项诊断 (TaskInfo 非应用进程 Resources) ===")
                displayHelper.forEach { appendLine(it.formatLine()) }
                displayDaemon.forEach { appendLine(it) }
            }
        }
        return sanitizeText(header + baseReport + displayReport)
    }

    /** Match actual UTF-8 disk cost, including the terminating newline of each kept line. */
    internal fun selectHelperTailPreservingPower(lines: List<String>, maxLines: Int, maxBytes: Int): List<String> {
        // Stability evidence has its own strict retention cap even when unused ordinary-tail
        // space remains. Do not let older stability records consume that ordinary log budget.
        val cutoff = lines.indices.filter { isHelperTag(lines[it], DisplayStabilityTrace.TAG) }
            .takeLast(MAX_STABILITY_DIAGNOSTICS).firstOrNull() ?: 0
        val bounded = lines.filterIndexed { index, line ->
            index >= cutoff || !isHelperTag(line, DisplayStabilityTrace.TAG)
        }
        return boundedDiskTail(bounded, maxLines, maxBytes, listOf(
            DiskReservation(MAX_HOST_POWER_DIAGNOSTICS, maxBytes / 4, ::isHelperPowerLine),
            DiskReservation(MAX_STABILITY_DIAGNOSTICS, maxBytes / 8) { isHelperTag(it, DisplayStabilityTrace.TAG) },
        ))
    }

    internal fun selectDaemonDiskTail(lines: List<String>, maxLines: Int, maxBytes: Int): List<String> =
        boundedDiskTail(lines, maxLines, maxBytes, listOf(
            DiskReservation(MAX_HOST_POWER_DIAGNOSTICS, maxBytes / 6, ::isHostPowerDiagnosticLine),
            DiskReservation(MAX_CAST_ENDS, maxBytes / 6, ::isCastEnd),
            DiskReservation(4, maxBytes / 12, ::isStickyStartupLine),
            DiskReservation(12, maxBytes / 12, ::isStickyPrevCrashLine),
            DiskReservation(MAX_DISPLAY_DIAGNOSTICS, maxBytes / 6) {
                isDisplayDiagnosticLine(it) && !isHostPowerDiagnosticLine(it) && !isCastEnd(it)
            },
        ))

    private data class DiskReservation(val maxLines: Int, val maxBytes: Int, val matches: (String) -> Boolean)

    private fun boundedDiskTail(
        lines: List<String>, maxLines: Int, maxBytes: Int, reservations: List<DiskReservation>,
    ): List<String> {
        if (maxLines <= 0 || maxBytes <= 0) return emptyList()
        val costs = lines.map { it.toByteArray(Charsets.UTF_8).size + 1 }
        val selected = mutableSetOf<Int>()
        var remaining = maxBytes
        fun take(index: Int): Boolean {
            if (index in selected || selected.size >= maxLines || costs[index] > remaining) return false
            selected.add(index)
            remaining -= costs[index]
            return true
        }
        for (reserve in reservations) {
            var budget = reserve.maxBytes
            var count = 0
            val priorityOrder = lines.indices.reversed().sortedByDescending { lines[it].startsWith("[DISPLAY_DIAG] ") }
            for (index in priorityOrder) {
                if (count >= minOf(reserve.maxLines, maxLines / 3)) break
                if (costs[index] <= budget && reserve.matches(lines[index]) && take(index)) {
                    budget -= costs[index]
                    count++
                }
            }
        }
        for (index in lines.indices.reversed()) {
            if (selected.size >= maxLines || remaining == 0) break
            take(index)
        }
        return selected.sorted().map { lines[it] }
    }

    private fun unmarkDisplay(line: String): String = line.removePrefix("[DISPLAY_DIAG] ")

    private fun <T> preferLatest(
        fallback: List<T>, reserved: List<T>, limit: Int, key: (T) -> String,
    ): List<T> {
        val preferred = reserved.distinctBy(key).takeLast(limit)
        val keys = preferred.mapTo(hashSetOf(), key)
        return fallback.distinctBy(key).filterNot { key(it) in keys }.takeLast(limit - preferred.size) + preferred
    }

    private fun latestHostPowerLines(lines: List<String>, limit: Int): List<String> {
        val (reserved, fallback) = lines.filter(::isHostPowerDiagnosticLine).partition { it.startsWith("[DISPLAY_DIAG] ") }
        return preferLatest(fallback, reserved, limit, ::unmarkDisplay)
    }

    private fun isHelperPowerLine(line: String): Boolean = isHelperTag(line, "ScreenPower")

    private fun isHelperTag(line: String, tag: String): Boolean =
        line.indexOf(" ") == 12 && line.substring(13).let {
            it.isNotEmpty() && it[0] in "IWE" && it.startsWith("/$tag: ", 1)
        }

    internal fun selectDaemonLinesPreservingStartup(
        daemonLines: List<String>,
        maxDaemonLines: Int,
    ): List<String> {
        if (maxDaemonLines <= 0) return emptyList()
        if (daemonLines.size <= maxDaemonLines) return daemonLines
        val budgetCap = (maxDaemonLines / 4).coerceAtLeast(1)
        val stickyStartup = daemonLines.filter { isStickyStartupLine(it) }.take(minOf(4, budgetCap))
        val prevCrashBudget = (budgetCap - stickyStartup.size).coerceAtLeast(0)
        val stickyPrevCrash = if (prevCrashBudget > 0) {
            daemonLines.filter { isStickyPrevCrashLine(it) }.takeLast(prevCrashBudget)
        } else {
            emptyList()
        }
        val displayBudget = minOf(MAX_DISPLAY_DIAGNOSTICS, maxDaemonLines / 3)
        val castEnds = daemonLines.filter(::isCastEnd).takeLast(minOf(MAX_CAST_ENDS, displayBudget))
        val powerBudget = minOf(MAX_HOST_POWER_DIAGNOSTICS, displayBudget - castEnds.size)
        val stickyPower = latestHostPowerLines(daemonLines, powerBudget)
        val stickyDisplay = daemonLines.filter { isDisplayDiagnosticLine(it) && !isCastEnd(it) && !isHostPowerDiagnosticLine(it) }
            .takeLast(displayBudget - castEnds.size - stickyPower.size) + castEnds + stickyPower
        val sticky = (stickyStartup + stickyPrevCrash + stickyDisplay).distinct()
        if (sticky.isEmpty()) return daemonLines.takeLast(maxDaemonLines)
        val tailBudget = (maxDaemonLines - sticky.size).coerceAtLeast(0)
        val tail = if (tailBudget > 0) daemonLines.takeLast(tailBudget) else emptyList()
        val tailSet = tail.toHashSet()
        val missingSticky = sticky.filterNot { it in tailSet }
        if (missingSticky.isEmpty()) return daemonLines.takeLast(maxDaemonLines)
        val trimmedTail = daemonLines.takeLast((maxDaemonLines - missingSticky.size).coerceAtLeast(0))
        return missingSticky + trimmedTail
    }

    private fun isStickyStartupLine(line: String): Boolean =
        line.contains("[STARTUP]") || line.contains("OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED")

    private fun isCastEnd(line: String): Boolean =
        line.contains("/Daemon: OPALDESK_CAST_END ") || line.startsWith("[POSTMORTEM] OPALDESK_CAST_END ") ||
            line.startsWith("[PREV_CRASH] OPALDESK_CAST_END ")

    private val hostPowerPrefixes = listOf(
        "OPALDESK_HOST_SCREEN_REQUEST ", "OPALDESK_HOST_SCREEN_BACKEND ", "OPALDESK_HOST_SCREEN_POWER ",
        "OPALDESK_HOST_SCREEN_WAKE_FAILED ", "OPALDESK_HOST_DISPLAY_POWER_DISPATCH ",
        "OPALDESK_HOST_DISPLAY_POWER_ALREADY_ON ", "OPALDESK_HOST_DISPLAY_STATE ",
        "OPALDESK_HOST_SCREEN_BROADCAST ", "OPALDESK_HOST_DISPLAY_BROADCAST_STATE ",
        "OPALDESK_BLACKOUT_POLICY ", "OPALDESK_PSEUDO_BLACKOUT active=",
        "OPALDESK_WAKE_MONITOR_SKIP reason=", "OPALDESK_WAKE_MONITOR_SKIP no readable ",
    )

    internal fun isHostPowerDiagnosticLine(line: String): Boolean {
        val payload = line.substringAfter("/Daemon: ", "")
        return hostPowerPrefixes.any { payload.startsWith(it) }
    }

    internal fun isDisplayDiagnosticLine(line: String): Boolean =
        line.startsWith("[DISPLAY_DIAG] ") || isHostPowerDiagnosticLine(line) || isCastEnd(line) || line.contains("/Daemon: OPALDESK_DISPLAY_DIAG ") ||
            line.contains("/Daemon: OPALDESK_HOST_TASK_CONFIG") || line.contains("/Daemon: OPALDESK_TASK_INSET_") ||
            line.contains("/Daemon: OPALDESK_STATUS_INSET_") || line.contains("/Daemon: OPALDESK_VD_INSET_DIAG ") ||
            line.contains("/Daemon: OPALDESK_TASK_DISPLAY_EVENTS") || line.contains("/Daemon: OPALDESK_NATIVE_CONTACT ") ||
            line.contains("/Daemon: OPALDESK_DENSITY ")

    private fun isStickyPrevCrashLine(line: String): Boolean =
        line.contains("[PREV_CRASH]") && (
            line.contains("STARTED") ||
                line.contains("UNCAUGHT") ||
                line.contains("FATAL") ||
                line.contains("Exception") ||
                line.contains("Error")
            )

    fun gzipCompress(text: String, maxCompressedBytes: Int = DEFAULT_MAX_GZIP_BYTES): ByteArray =
        FeedbackTextSanitizer.gzipCompress(text, maxCompressedBytes)
}
