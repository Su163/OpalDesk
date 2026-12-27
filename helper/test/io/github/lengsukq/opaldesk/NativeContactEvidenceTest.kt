package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.diagnostics.DiagnosticSanitizer
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

class NativeContactEvidenceTest {
    private fun native(wid: Int) =
        "09:00:01.000 E/Daemon: OPALDESK_NATIVE_CONTACT wid=$wid displayId=30 action=1 outcome=NO_ACCEPTED_DOWN cancelRequested=false"

    @Test fun diskAndFeedbackRetainNativeContactWithinSharedDisplayBudget() {
        val evidence = (0 until 60).flatMap { index ->
            listOf("09:00:00.000 I/Daemon: OPALDESK_DISPLAY_DIAG layout=$index", native(index))
        } + ("[DISPLAY_DIAG] " + native(60) + " token=fixture-secret lanIp=192.168.31.46")
        val source = evidence + List(520) { "09:01:00.000 I/Daemon: ordinary-noise=$it" }
        val kept = DiagnosticSanitizer.selectDaemonDiskTail(source, 350, 128 * 1024)
        assertEquals(DiagnosticSanitizer.MAX_DISPLAY_DIAGNOSTICS, kept.count(DiagnosticSanitizer::isDisplayDiagnosticLine))
        assertTrue(kept.size <= 350)
        assertTrue(kept.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 } <= 128 * 1024)
        assertFalse(native(0) in kept)
        assertTrue(native(59) in kept)
        assertTrue(source.last() in kept)
        val report = DiagnosticSanitizer.buildSanitizedReportText(
            appVersion = "fixture", deviceSummary = "fixture", reporterName = "", problemDescription = "",
            status = DaemonStatus(), scene = CompositorScene(), remote = RemoteStreamStatus(),
            helperEntries = emptyList(), daemonLogText = kept.joinToString("\n"), generatedAtText = "now",
        )
        val uploaded = GZIPInputStream(ByteArrayInputStream(DiagnosticSanitizer.gzipCompress(report)))
            .bufferedReader().use { it.readText() }
        val reserved = uploaded.substringAfter("=== 显示配置专项诊断")
        assertTrue(native(59) in reserved)
        assertTrue(native(60) in reserved)
        assertTrue("token=<redacted>" in reserved)
        assertTrue("lanIp=192.168.*.*" in reserved)
        assertFalse("fixture-secret" in uploaded)
        assertFalse("192.168.31.46" in uploaded)
    }

    @Test fun uploadWatermarkDiscardsOnlyPreviouslySubmittedNativeContactEvidence() {
        val previous = native(10)
        val current = native(11)
        val previousTail = "09:00:02.000 I/Daemon: uploaded-tail"
        val newTail = "09:00:03.000 I/Daemon: new"
        val raw = listOf("[DISPLAY_DIAG] $previous", current, previousTail, newTail).joinToString("\n")
        val retained = OpalLogStore.stripUploadedDaemonPrefix(raw, listOf(previousTail), setOf(previous))
        assertEquals("$current\n$newTail", retained)
    }
}
