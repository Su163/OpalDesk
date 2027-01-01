package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.diagnostics.DiagnosticSanitizer
import io.github.lengsukq.opaldesk.diagnostics.DiagnosticEnvironmentSnapshot
import io.github.lengsukq.opaldesk.diagnostics.FeedbackKind
import io.github.lengsukq.opaldesk.diagnostics.FeedbackQuotaStorage
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRateLimiter
import io.github.lengsukq.opaldesk.diagnostics.ManualReportPayload
import io.github.lengsukq.opaldesk.diagnostics.ManualReportSubmitGuard
import io.github.lengsukq.opaldesk.diagnostics.OpalLogEntry
import io.github.lengsukq.opaldesk.diagnostics.OpalLogLevel
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.diagnostics.ReportVersionCheckPolicy
import io.github.lengsukq.opaldesk.diagnostics.ReportVersionDecision
import io.github.lengsukq.opaldesk.diagnostics.SentryEnvelopeTransport
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

class SentryFeedbackTest {

    private class InMemoryQuotaStorage(
        private val id: String = "inst-uuid-1234",
    ) : FeedbackQuotaStorage {
        private var date: String = ""
        private var count: Int = 0

        override fun getOrCreateInstallationId(): String = id
        override fun getLastReportDate(): String = date
        override fun getDailyReportCount(): Int = count
        override fun saveDailyReportState(dateYyyyMmDd: String, count: Int) {
            this.date = dateYyyyMmDd
            this.count = count
        }
    }

    @Test
    fun uploadWatermarkPreservesNewReservedDisplayDiagnostic() {
        val oldDisplay = "09:00:00.000 I/Daemon: OPALDESK_DISPLAY_DIAG old"
        val newDisplay = "[DISPLAY_DIAG] 09:00:01.000 I/Daemon: OPALDESK_DISPLAY_DIAG new"
        val oldNormal = "09:00:00.000 I/Daemon: previously uploaded"
        val newNormal = "09:00:02.000 I/Daemon: new normal"
        val raw = listOf("[DISPLAY_DIAG] $oldDisplay", newDisplay, oldNormal, newNormal).joinToString("\n")
        val result = io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.stripUploadedDaemonPrefix(
            raw, listOf(oldNormal), setOf(oldDisplay),
        )
        assertEquals("$newDisplay\n$newNormal", result)
    }

    @Test
    fun optInGzipRetainsCastClosureAcrossNoiseAndClearsTheAlreadyUploadedTrace() {
        val old = "09:00:00.000 I/Daemon: OPALDESK_CAST_END sid=31 role=desktop reason=peer_closed"
        val latest = "09:00:01.000 I/Daemon: OPALDESK_CAST_END sid=32 role=desktop sink=3 authFrameUs=12340 " +
            "encoderStarted=true displayAttached=true desktopReady=false firstEncodedFrame=true reason=send_socket_error"
        val overlappingTail = "09:00:02.000 I/Daemon: uploaded-tail"
        val source = buildList {
            add("[DISPLAY_DIAG] $old")
            add("[DISPLAY_DIAG] $latest")
            add(overlappingTail)
            repeat(210) { add("09:01:00.000 I/Daemon: OPALDESK_DISPLAY_DIAG display-noise=$it") }
            repeat(210) { add("09:02:00.000 I/Daemon: ordinary-noise=$it") }
        }.joinToString("\n")
        val retained = io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.stripUploadedDaemonPrefix(
            source, listOf(overlappingTail), setOf(old),
        )
        val report = DiagnosticSanitizer.buildSanitizedReportText(
            appVersion = "1.0.45", deviceSummary = "fixture", reporterName = "", problemDescription = "",
            status = DaemonStatus(), scene = CompositorScene(), remote = RemoteStreamStatus(),
            helperEntries = emptyList(), daemonLogText = retained, generatedAtText = "now",
        )
        val attached = GZIPInputStream(ByteArrayInputStream(DiagnosticSanitizer.gzipCompress(report)))
            .bufferedReader().use { it.readText() }
        val castSection = attached.substringAfter("=== 投屏断链").substringBefore("=== 显示配置专项诊断")
        assertTrue(castSection.contains(latest))
        assertFalse(attached.contains(old))
        assertFalse(castSection.contains("display-noise"))
    }

    @Test
    fun wiredMouseRetestRemainsInTheOptInReport() {
        val notes = "external=5 crossing=active selectedId=7 verifiedDisplay=0"
        val failedBinding = "14:45:00.000 I/Daemon: OPALDESK_DISPLAY_DIAG wired_mouse_target state=NO_RECORDED_BINDING"
        val verifiedRoute = "14:46:00.000 I/Daemon: OPALDESK_DISPLAY_DIAG wired_mouse_snapshot [id=7 associated=0 owner=CROSSING]"
        val report = DiagnosticSanitizer.buildSanitizedReportText(
            appVersion = "1.0.45",
            deviceSummary = "Synthetic test",
            reporterName = "",
            problemDescription = "Wired mouse retest",
            status = DaemonStatus(),
            scene = CompositorScene(),
            remote = RemoteStreamStatus(),
            helperEntries = emptyList(),
            daemonLogText = listOf(failedBinding, verifiedRoute).plus(List(250) { "noise-$it" }).joinToString("\n"),
            generatedAtText = "2026-12-21 14:48:00",
            env = DiagnosticEnvironmentSnapshot(wiredMouseSummary = notes),
        )
        assertTrue(report.contains(notes))
        assertTrue(report.contains(failedBinding))
        assertTrue(report.contains(verifiedRoute))
    }

    @Test
    fun sanitizerPreservesDisplayDiagnosticsAfterOrdinaryLogFlood() {
        val lines = buildList {
            add("[DISPLAY_DIAG] 09:00:00.000 I/Daemon: OPALDESK_DISPLAY_DIAG stage=before_launch dpi=420")
            add("09:00:01.000 I/Daemon: OPALDESK_HOST_TASK_CONFIG reason=reopened dpi=420")
            for (i in 1..300) add("09:01:00.000 I/Daemon: noise-$i")
        }
        val selected = DiagnosticSanitizer.selectDaemonLinesPreservingStartup(lines, 200)
        assertEquals(200, selected.size)
        assertTrue(selected.any { it.contains("stage=before_launch") })
        assertTrue(selected.any { it.contains("reason=reopened") })
        assertTrue(selected.last().contains("noise-300"))
    }

    @Test
    fun feedbackKeepsFirstFrameAndInsetSamplesPastTheOrdinaryTail() {
        val firstFrame = OpalLogEntry(
            seq = 1L,
            timestampMs = 0L,
            timeText = "09:00:00.000",
            level = OpalLogLevel.INFO,
            tag = "DisplayDiag",
            message = "surface=first_frame wid=9 requestedCropPx=0 appliedCropPx=0",
        )
        val daemonLines = buildList {
            add("09:00:00.000 I/Daemon: OPALDESK_STATUS_INSET_FALLBACK displayId=4 reason=provider_api_missing")
            add("09:00:00.001 I/Daemon: OPALDESK_VD_INSET_DIAG displayId=5 source=provider_view status=1")
            add("09:00:00.002 I/Daemon: OPALDESK_DISPLAY_DIAG stage=launch_route route=reparent_attempt display=4")
            add("09:00:00.003 I/Daemon: OPALDESK_DISPLAY_DIAG stage=user_reload display=4 forceStopRequested=true")
            add("[DISPLAY_DIAG] 09:00:00.004 I/Daemon: OPALDESK_DISPLAY_DIAG avSync role=sender dispatchedVideoPtsUs=2000000")
            for (i in 1..350) add("09:01:00.000 I/Daemon: noise-$i")
        }
        val report = DiagnosticSanitizer.buildSanitizedReportText(
            appVersion = "1.0.43-r3", deviceSummary = "fixture", reporterName = "",
            problemDescription = "", status = DaemonStatus(), scene = CompositorScene(),
            remote = RemoteStreamStatus(), helperEntries = emptyList(),
            daemonLogText = daemonLines.joinToString("\n"), generatedAtText = "now",
            displayDiagnosticEntries = listOf(firstFrame),
        )
        val diagnostics = report.substringAfter("=== 显示配置专项诊断 (TaskInfo 非应用进程 Resources) ===")
        assertTrue(diagnostics.contains("surface=first_frame wid=9"))
        assertTrue(diagnostics.contains("reason=provider_api_missing"))
        assertTrue(diagnostics.contains("source=provider_view status=1"))
        assertTrue(diagnostics.contains("stage=launch_route route=reparent_attempt"))
        assertTrue(diagnostics.contains("stage=user_reload display=4 forceStopRequested=true"))
        assertTrue(diagnostics.contains("avSync role=sender dispatchedVideoPtsUs=2000000"))
        assertFalse(diagnostics.contains("noise-350"))
    }

    @Test
    fun powerObservationSurvivesIndependentLayoutFloodAndIsExportedOnce() {
        val request = "09:00:00.000 I/Daemon: OPALDESK_HOST_SCREEN_REQUEST on=false source=PHYSICAL_OFF_REQUEST"
        val off = "09:00:01.000 I/Daemon: OPALDESK_HOST_DISPLAY_STATE phase=after_off elapsedMs=1000 state=1 committedState=1"
        val wake = "09:00:46.000 I/Daemon: OPALDESK_HOST_SCREEN_REQUEST on=true source=HELPER_COMMAND"
        val hint = "09:00:40.000 I/Daemon: OPALDESK_HOST_SCREEN_BROADCAST source=screen_on result=logical_not_reconciled"
        val detail = "09:00:40.000 I/Daemon: OPALDESK_HOST_DISPLAY_BROADCAST_STATE state=1 committedState=1 result=OFF_OBSERVED"
        val lines = listOf("[DISPLAY_DIAG] $request", off, hint, detail, wake, request) +
            List(500) { "09:01:00.000 I/Daemon: OPALDESK_DISPLAY_DIAG layout=$it" }
        val selected = DiagnosticSanitizer.selectDaemonLinesPreservingStartup(lines, 200)
        assertEquals(200, selected.size)
        assertTrue(selected.contains(off))
        assertTrue(selected.contains(wake))
        val helperPower = OpalLogEntry(1, 0, "09:00:46.000", OpalLogLevel.INFO, "ScreenPower",
            "request on=true source=LOCAL_TOUCH_GESTURE")
        val report = DiagnosticSanitizer.buildSanitizedReportText(
            appVersion = "1.0.46-r6", deviceSummary = "fixture", reporterName = "", problemDescription = "",
            status = DaemonStatus(), scene = CompositorScene(), remote = RemoteStreamStatus(),
            helperEntries = listOf(helperPower), daemonLogText = lines.joinToString("\n"), generatedAtText = "now",
            displayDiagnosticEntries = listOf(helperPower),
        )
        assertTrue(report.contains("logical state, not panel measurement"))
        for (evidence in listOf(request, off, hint, detail, wake, helperPower.formatLine())) {
            assertTrue(report.contains(evidence))
            assertEquals(report.indexOf(evidence), report.lastIndexOf(evidence))
        }
        val newPower = "09:00:50.000 I/Daemon: OPALDESK_HOST_DISPLAY_STATE phase=after_restore state=2"
        val remaining = OpalLogStore.stripUploadedDaemonPrefix(
            listOf("[DISPLAY_DIAG] $request", "[DISPLAY_DIAG] $newPower").joinToString("\n"),
            emptyList(), setOf(request),
        )
        assertEquals("[DISPLAY_DIAG] $newPower", remaining)
    }

    @Test
    fun previousActivationWakeInputRemainsPowerEvidence() {
        val prior = "[DISPLAY_DIAG] [PREVIOUS_SESSION] I/Daemon: OPALDESK_DOUBLE_TAP_WAKE_TRIGGERED origin=internal_kernel uptimeMs=32000"
        val current = "09:00:02.000 I/Daemon: OPALDESK_HOST_SCREEN_BACKEND on=true route=DISPLAY_MANAGER"
        val noise = List(450) { "09:01:00.000 I/Daemon: layout=$it" }
        assertTrue(DiagnosticSanitizer.isHostPowerDiagnosticLine(prior))
        val kept = DiagnosticSanitizer.selectDaemonDiskTail(listOf(prior, current) + noise, 350, 128 * 1024)
        assertTrue(prior in kept && current in kept)
    }

    @Test
    fun helperDiskTailKeepsLatestPowerAcrossRestartsWithoutExceedingLimit() {
        val request = "09:00:00.000 I/ScreenPower: request on=false"
        val wake = "09:00:46.000 W/ScreenPower: request on=true"
        val noise = List(450) { "09:01:00.000 I/DisplayDiag: layout=$it" }
        val kept = DiagnosticSanitizer.selectHelperTailPreservingPower(listOf(request, wake) + noise, 350, 192 * 1024)
        assertEquals(350, kept.size)
        assertEquals(listOf(request, wake), kept.take(2))
        assertEquals(noise.last(), kept.last())
        assertEquals(1, kept.count { it == wake })
    }

    @Test
    fun utf8DiskBudgetRetainsRecentPowerAndCastAndNormalTail() {
        val power = "09:00:00.000 I/ScreenPower: request on=false"
        val daemonPower = "09:00:00.000 I/Daemon: OPALDESK_HOST_SCREEN_REQUEST on=false"
        val cast = "09:00:01.000 I/Daemon: OPALDESK_CAST_END sid=1 reason=peer_closed"
        val noise = List(350) { "09:01:00.000 I/Daemon: layout=$it " + "界".repeat(900) }
        fun bytes(lines: List<String>) = lines.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 }
        val helper = DiagnosticSanitizer.selectHelperTailPreservingPower(listOf(power) + noise, 350, 192 * 1024)
        val daemon = DiagnosticSanitizer.selectDaemonDiskTail(listOf(daemonPower, cast) + noise, 350, 128 * 1024)
        assertTrue(bytes(helper) <= 192 * 1024)
        assertTrue(bytes(daemon) <= 128 * 1024)
        assertTrue(power in helper && noise.last() in helper)
        assertTrue(daemonPower in daemon && cast in daemon && noise.last() in daemon)
        assertTrue(DiagnosticSanitizer.selectDaemonDiskTail(listOf("界".repeat(100)), 350, 20).isEmpty())
        assertTrue(DiagnosticSanitizer.selectHelperTailPreservingPower(listOf("界".repeat(100)), 350, 20).isEmpty())
    }

    @Test
    fun startupAndCrashEvidenceSurviveHeavyMarkedDisplayAndOrdinaryLogFlood() {
        val startup = "09:00:00.000 I/Daemon: [STARTUP] OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED"
        val crash = "[PREV_CRASH] FATAL previous daemon exception"
        val power = "[DISPLAY_DIAG] 09:00:01.000 I/Daemon: OPALDESK_HOST_DISPLAY_STATE state=1"
        val cast = "[DISPLAY_DIAG] 09:00:02.000 I/Daemon: OPALDESK_CAST_END sid=1"
        val display = List(100) { "[DISPLAY_DIAG] 09:00:03.000 I/Daemon: OPALDESK_DISPLAY_DIAG layout=$it" }
        val ordinary = List(400) { "09:01:00.000 I/Daemon: normal=$it " + "界".repeat(100) }
        val kept = DiagnosticSanitizer.selectDaemonDiskTail(
            listOf(startup, crash, power, cast) + display + ordinary, 350, 128 * 1024,
        )
        for (line in listOf(startup, crash, power, cast, display.last(), ordinary.last())) assertTrue(line in kept)
        assertTrue(kept.size <= 350)
        assertTrue(kept.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 } <= 128 * 1024)
    }

    @Test
    fun powerDiagnosticsPreferLatestReservedEntriesOverOlderOverlappingTail() {
        val ordinary = (1..64).map { n ->
            OpalLogEntry(n.toLong(), n.toLong(), "09:00:00.000", OpalLogLevel.INFO, "ScreenPower", "helper-sample=$n end=true")
        }
        fun daemon(n: Int) = "09:00:00.000 I/Daemon: OPALDESK_HOST_DISPLAY_STATE sample=$n end=true"
        val lines = (33..64).map { "[DISPLAY_DIAG] ${daemon(it)}" } + (1..48).map(::daemon)
        val report = DiagnosticSanitizer.buildSanitizedReportText(
            appVersion = "1.0.46-r6", deviceSummary = "fixture", reporterName = "", problemDescription = "",
            status = DaemonStatus(), scene = CompositorScene(), remote = RemoteStreamStatus(),
            helperEntries = ordinary, daemonLogText = lines.joinToString("\n"), generatedAtText = "now",
            displayDiagnosticEntries = ordinary.takeLast(32),
        )
        assertTrue(ordinary.last().formatLine() in report)
        assertTrue(daemon(64) in report)
        assertTrue(daemon(33) in report)
        assertFalse(daemon(32) in report)
        assertFalse(ordinary[31].formatLine() in report)
        val kept = DiagnosticSanitizer.selectDaemonDiskTail(lines + List(200) { "noise-$it" }, 60, 24 * 1024)
        assertTrue("[DISPLAY_DIAG] ${daemon(64)}" in kept)
    }

    @Test
    fun rateLimiterEnforcesFivePerDayAndResetsNextNaturalDay() {
        var currentDay = "2026-11-24"
        val storage = InMemoryQuotaStorage("anon-device-001")
        val limiter = FeedbackRateLimiter(
            storage = storage,
            maxDailyReports = 5,
            dateProvider = { currentDay },
        )

        assertEquals("anon-device-001", limiter.installationId())
        assertEquals(5, limiter.currentQuota().remaining)
        assertEquals("今日剩余 5/5 次", limiter.currentQuota().remainingLabel())
        assertTrue(limiter.canUpload())

        repeat(4) { limiter.recordConfirmedUpload() }
        assertEquals(1, limiter.currentQuota().remaining)
        assertFalse(limiter.currentQuota().isExhausted)

        val fifth = limiter.recordConfirmedUpload()
        assertEquals(5, fifth.usedToday)
        assertEquals(0, fifth.remaining)
        assertTrue(fifth.isExhausted)
        assertFalse(limiter.canUpload())
        assertEquals("今日反馈与日志上传次数已达上限（5/5），请明天再试", limiter.limitReachedMessage())

        currentDay = "2026-11-25"
        val nextDay = limiter.currentQuota()
        assertEquals(0, nextDay.usedToday)
        assertEquals(5, nextDay.remaining)
        assertTrue(limiter.canUpload())
    }

    @Test
    fun sanitizerRedactsPathsCredentialsPairingCodesAndLanIpsAndCompressesGzip() {
        val sampleHeader = listOf("Bea", "rer ", "abc123456.def789012").joinToString("")
        val sampleVendorId = listOf("snt", "ryh_", "fixtureValue12345").joinToString("")
        val sampleKv = listOf("tok", "en=fixtureVal123 ", "pass", "word=fixtureVal999").joinToString("")
        val raw = listOf(
            "file=/Users/alice/Documents/demo.txt",
            "android=/storage/emulated/0/Download/a.apk /data/user/0/io.github.lengsukq.opaldesk/files",
            "auth=$sampleHeader",
            "vendor=$sampleVendorId",
            "adb pair 192.168.31.63:37123 654321",
            sampleKv,
            "lan=10.0.111.100 local=127.0.0.1",
        ).joinToString("\n")

        val clean = DiagnosticSanitizer.sanitizeText(raw)
        assertFalse(clean.contains("alice"))
        assertFalse(clean.contains("abc123456"))
        assertFalse(clean.contains("fixtureValue12345"))
        assertFalse(clean.contains("654321"))
        assertFalse(clean.contains("fixtureVal123"))
        assertFalse(clean.contains("fixtureVal999"))
        assertFalse(clean.contains("192.168.31.63"))
        assertFalse(clean.contains("10.0.111.100"))
        assertTrue(clean.contains("/Users/<redacted>/Documents/demo.txt"))
        assertTrue(clean.contains("/storage/emulated/<user>/Download/a.apk"))
        assertTrue(clean.contains("127.0.0.1"))

        val gz = DiagnosticSanitizer.gzipCompress(clean)
        val gunzipped = GZIPInputStream(ByteArrayInputStream(gz))
            .bufferedReader(StandardCharsets.UTF_8)
            .use { it.readText() }
        assertEquals(clean, gunzipped)
    }

    @Test
    fun envelopeIncludesInstallationIdTagUsernameIssueLogsAndNoScreenshot() {
        val dsn = "https://examplekey@example.invalid/42"
        val parsed = SentryEnvelopeTransport.parseDsn(dsn)
        assertNotNull(parsed)
        assertEquals("https://example.invalid/api/42/envelope/", parsed!!.envelopeEndpointUrl)
        assertEquals("examplekey", parsed.publicKey)

        val reportText = DiagnosticSanitizer.buildSanitizedReportText(
            appVersion = "1.0.9",
            deviceSummary = "Xiaomi 15 · Android 16 (API 36)",
            reporterName = "leo",
            problemDescription = "外接屏拖动窗口偶发黑屏",
            status = DaemonStatus(connected = true, daemonUid = 2000),
            scene = CompositorScene(),
            remote = RemoteStreamStatus(),
            helperEntries = listOf(
                OpalLogEntry(1L, 1700000000000L, "12:00:00.001", OpalLogLevel.ERROR, "Surface", "frame drop"),
            ),
            daemonLogText = "12:00:00.010 E/Daemon: VD timeout",
            generatedAtText = "2026-11-24 12:00:01",
        )
        val gzBytes = DiagnosticSanitizer.gzipCompress(reportText)
        val payload = ManualReportPayload(
            eventId = "a1b2c3d4e5f64789a0b1c2d3e4f56789",
            installationId = "inst-9999-xxxx",
            reporterName = "leo",
            problemDescription = "外接屏拖动窗口偶发黑屏",
            appVersion = "1.0.9",
            appVersionCode = 10009,
            environment = "production",
            deviceManufacturer = "Xiaomi",
            deviceModel = "24129PN74C",
            androidVersion = "16",
            androidApiLevel = 36,
            daemonConnected = true,
            helperLogCount = 1,
            daemonLogCount = 1,
            attachmentFilename = "opaldesk_diag_20261124_120001.log.gz",
            compressedLogBytes = gzBytes,
            usageScene = io.github.lengsukq.opaldesk.diagnostics.FeedbackUsageScene.CAST_WINDOWS,
        )

        val envelopeStr = String(
            SentryEnvelopeTransport.buildEnvelopeBytes(dsn, payload),
            StandardCharsets.ISO_8859_1,
        )
        assertTrue(envelopeStr.contains("\"installation_id\":\"inst-9999-xxxx\""))
        assertTrue(envelopeStr.contains("\"feedback_code\":\"A1B2C3D4\""))
        assertTrue(envelopeStr.contains("\"username\":\"leo\""))
        assertTrue(envelopeStr.contains("\"report_source\":\"manual_user_report\""))
        assertTrue(envelopeStr.contains("\"usage_scene\":\"cast_windows\""))
        assertTrue(envelopeStr.contains("\"screenshot_attached\":false"))
        assertTrue(envelopeStr.contains("\"filename\":\"opaldesk_diag_20261124_120001.log.gz\""))
        assertTrue(envelopeStr.contains("\"content_type\":\"application/gzip\""))
        assertFalse(envelopeStr.contains("image/png"))

        assertEquals(
            "a1b2c3d4e5f64789a0b1c2d3e4f56789",
            SentryEnvelopeTransport.extractEventId("""{"id":"a1b2c3d4e5f64789a0b1c2d3e4f56789"}"""),
        )
        assertEquals("A1B2C3D4", SentryEnvelopeTransport.formatShortCode("a1b2c3d4e5f64789a0b1c2d3e4f56789"))
    }

    @Test
    fun manualReportSubmitGuardBlocksDuplicateClickUntilDescriptionChanges() {
        assertTrue(
            ManualReportSubmitGuard.isSubmitAllowed(
                submitting = false,
                quotaExhausted = false,
                sentryConfigured = true,
                lastUploadSucceeded = false,
                currentDescription = "触控异常",
                lastSubmittedDescription = null,
            ),
        )
        assertFalse(
            ManualReportSubmitGuard.isSubmitAllowed(
                submitting = false,
                quotaExhausted = false,
                sentryConfigured = true,
                lastUploadSucceeded = true,
                currentDescription = " 触控异常 ",
                lastSubmittedDescription = "触控异常",
            ),
        )
        assertTrue(
            ManualReportSubmitGuard.isSubmitAllowed(
                submitting = false,
                quotaExhausted = false,
                sentryConfigured = true,
                lastUploadSucceeded = true,
                currentDescription = "另一个新问题",
                lastSubmittedDescription = "触控异常",
            ),
        )
        assertTrue(
            ManualReportSubmitGuard.isSubmitAllowed(
                submitting = false,
                quotaExhausted = false,
                sentryConfigured = true,
                lastUploadSucceeded = true,
                currentDescription = "触控异常",
                lastSubmittedDescription = "触控异常",
                currentKind = FeedbackKind.FEATURE,
                lastSubmittedKind = FeedbackKind.BUG,
            ),
        )
    }

    @Test
    fun featureRequestEnvelopeUsesInfoLevelIsolatedFingerprintAndOmitsAttachmentWhenLogsExcluded() {
        val dsn = "https://examplekey@example.invalid/42"
        val payload = ManualReportPayload(
            eventId = "f1e2d3c4b5a64789a0b1c2d3e4f56789",
            installationId = "inst-feature-01",
            reporterName = "leo",
            problemDescription = "希望增加 Dock 自动隐藏选项",
            appVersion = "1.0.18",
            appVersionCode = 10018,
            environment = "production",
            deviceManufacturer = "Xiaomi",
            deviceModel = "24129PN74C",
            androidVersion = "17",
            androidApiLevel = 37,
            daemonConnected = false,
            helperLogCount = 12,
            daemonLogCount = 34,
            attachmentFilename = "",
            compressedLogBytes = ByteArray(0),
            kind = FeedbackKind.FEATURE,
            includeLogs = false,
        )
        val envelopeStr = String(
            SentryEnvelopeTransport.buildEnvelopeBytes(dsn, payload),
            StandardCharsets.UTF_8,
        )
        assertTrue(envelopeStr.contains("\"level\":\"info\""))
        assertTrue(envelopeStr.contains("\"feedback_kind\":\"feature\""))
        assertTrue(envelopeStr.contains("\"report_source\":\"manual_user_report\""))
        assertTrue(envelopeStr.contains("\"fingerprint\":[\"opaldesk-feature\",\"f1e2d3c4b5a64789a0b1c2d3e4f56789\"]"))
        assertTrue(envelopeStr.contains("[Feature Request] 希望增加 Dock 自动隐藏选项"))
        assertTrue(envelopeStr.contains("\"logs_attached\":false"))
        assertTrue(envelopeStr.contains("\"helper_log_count\":0"))
        assertFalse(envelopeStr.contains("\"type\":\"attachment\""))
    }

    @Test
    fun sanitizerPreservesStickyDaemonStartupLineWhenTruncatingLongDaemonLogs() {
        val lines = buildList {
            add("09:00:00.000 I/Daemon: [STARTUP] OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED uid=2000 api=37 injector=IIM_TARGET uhidRw=true")
            for (i in 1..260) {
                add("09:01:00.000 I/Daemon: runtime-event-$i")
            }
        }
        val selected = DiagnosticSanitizer.selectDaemonLinesPreservingStartup(lines, maxDaemonLines = 50)
        assertEquals(50, selected.size)
        assertTrue(selected.first().contains("[STARTUP] OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED"))
        assertTrue(selected.last().contains("runtime-event-260"))
    }

    @Test
    fun reportVersionCheckPolicyPromptsOptionalUpdateAndAllowsProceedingAnyway() {
        val now = 1_700_000_000_000L
        assertTrue(
            ReportVersionCheckPolicy.shouldTriggerPreCheck(
                hasKnownUpdate = false,
                isChecking = false,
                upToDateCheckedAtMs = null,
                nowMs = now,
            ),
        )
        assertFalse(
            ReportVersionCheckPolicy.shouldTriggerPreCheck(
                hasKnownUpdate = false,
                isChecking = false,
                upToDateCheckedAtMs = now - 60_000L,
                nowMs = now,
            ),
        )
        assertTrue(
            ReportVersionCheckPolicy.shouldTriggerPreCheck(
                hasKnownUpdate = false,
                isChecking = false,
                upToDateCheckedAtMs = now - ReportVersionCheckPolicy.PRE_CHECK_FRESH_MS - 1L,
                nowMs = now,
            ),
        )
        assertFalse(
            ReportVersionCheckPolicy.shouldTriggerPreCheck(
                hasKnownUpdate = true,
                isChecking = false,
                upToDateCheckedAtMs = null,
                nowMs = now,
            ),
        )

        assertEquals(
            ReportVersionDecision.WAIT_FOR_CHECK,
            ReportVersionCheckPolicy.decideOnSubmit(
                hasKnownUpdate = false,
                isChecking = true,
                confirmedOutdatedUpload = false,
            ),
        )
        assertEquals(
            ReportVersionDecision.PROMPT_UPDATE_OPTIONAL,
            ReportVersionCheckPolicy.decideOnSubmit(
                hasKnownUpdate = true,
                isChecking = false,
                confirmedOutdatedUpload = false,
            ),
        )
        assertEquals(
            ReportVersionDecision.PROCEED_UPLOAD,
            ReportVersionCheckPolicy.decideOnSubmit(
                hasKnownUpdate = true,
                isChecking = false,
                confirmedOutdatedUpload = true,
            ),
        )
        assertEquals(
            ReportVersionDecision.PROCEED_UPLOAD,
            ReportVersionCheckPolicy.decideOnSubmit(
                hasKnownUpdate = false,
                isChecking = false,
                confirmedOutdatedUpload = false,
            ),
        )
    }

    @Test
    fun sanitizerPreservesStickyPreviousCrashExceptionsWhenTrimmingDaemonLogs() {
        val lines = buildList {
            add("09:00:00.000 I/Daemon: [STARTUP] OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED uid=2000 api=31")
            add("[PREV_CRASH] OPALDESK_UNCAUGHT_EXCEPTION thread=main: java.lang.SecurityException: denied")
            for (i in 1..240) {
                add("09:01:00.000 I/Daemon: live-line-$i")
            }
        }
        val selected = DiagnosticSanitizer.selectDaemonLinesPreservingStartup(lines, maxDaemonLines = 40)
        assertEquals(40, selected.size)
        assertTrue(selected.any { it.contains("[STARTUP]") })
        assertTrue(selected.any { it.contains("[PREV_CRASH] OPALDESK_UNCAUGHT_EXCEPTION") })
        assertTrue(selected.last().contains("live-line-240"))
    }
}
