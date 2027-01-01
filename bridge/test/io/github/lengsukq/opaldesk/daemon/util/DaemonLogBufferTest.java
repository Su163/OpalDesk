package io.github.lengsukq.opaldesk.daemon.util;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DaemonLogBufferTest {
    @Test
    public void avSyncObservationsRetainLatestEightThroughLayoutAndLogFlood() {
        for (int i = 1; i <= 10; i++) {
            DaemonLogBuffer.recordLine(false, "OPALDESK_DISPLAY_DIAG avSync sample=" + i + " end");
        }
        for (int i = 0; i < 600; i++) {
            DaemonLogBuffer.recordLine(false, "OPALDESK_DISPLAY_DIAG layout=" + i);
            DaemonLogBuffer.recordLine(false, "noise=" + i);
        }
        String snapshot = DaemonLogBuffer.snapshotTail(200);
        assertFalse(snapshot.contains("avSync sample=2 end"));
        for (int i = 3; i <= 10; i++) assertTrue(snapshot.contains("avSync sample=" + i + " end"));
    }

    @Before
    public void resetBuffer() {
        DaemonLogBuffer.clear();
    }

    @Test
    public void displayDiagnosticsSurviveOrdinaryRingOverflowAndRemainBounded() {
        for (int i = 0; i < 120; i++) {
            DaemonLogBuffer.recordLine(false, "OPALDESK_DISPLAY_DIAG sample=" + i + " end");
        }
        for (int i = 0; i < DaemonLogBuffer.DEFAULT_MAX_LINES + 20; i++) {
            DaemonLogBuffer.recordLine(false, "ordinary-noise-" + i);
        }
        String tail = DaemonLogBuffer.snapshotTail(400);
        assertEquals(400, tail.split("\n").length);
        assertTrue(tail.contains("sample=20 end"));
        assertTrue(tail.contains("sample=119 end"));
        assertFalse(tail.contains("sample=19 end"));
        assertTrue(tail.contains("ordinary-noise-519"));
        assertTrue(tail.length() <= DaemonLogBuffer.MAX_SNAPSHOT_CHARS);
        DaemonLogBuffer.clear();
        assertEquals("", DaemonLogBuffer.snapshotTail(400));
    }

    @Test
    public void castEndRingRetainsLatestEightEvenWithDisplayAndOrdinaryChurn() {
        for (int sid = 1; sid <= 12; sid++) {
            DaemonLogBuffer.recordLine(false, DaemonLogBuffer.CAST_END_MARKER + "sid=" + sid + " reason=peer_closed");
        }
        for (int n = 0; n <= DaemonLogBuffer.MAX_DISPLAY_DIAGNOSTIC_LINES; n++) {
            DaemonLogBuffer.recordLine(false, "OPALDESK_DISPLAY_DIAG layout=" + n);
        }
        for (int n = 0; n <= DaemonLogBuffer.DEFAULT_MAX_LINES; n++) DaemonLogBuffer.recordLine(false, "noise-" + n);
        String snapshot = DaemonLogBuffer.snapshotTail(300);
        assertEquals(300, snapshot.split("\n").length);
        assertFalse(snapshot.contains("CAST_END sid=4 "));
        for (int sid = 5; sid <= 12; sid++) assertTrue(snapshot.contains("CAST_END sid=" + sid + " "));
        assertTrue(snapshot.length() <= DaemonLogBuffer.MAX_SNAPSHOT_CHARS);
        DaemonLogBuffer.clear();
        assertEquals("", DaemonLogBuffer.snapshotTail(300));
    }

    @Test
    public void statusInsetPathAndProviderSampleSurviveOrdinaryTailOverflow() {
        DaemonLogBuffer.recordLine(false, "OPALDESK_STATUS_INSET_FALLBACK displayId=4 reason=provider_api_missing");
        DaemonLogBuffer.recordLine(false, "OPALDESK_TASK_INSET_SUBMITTED displayId=4 taskId=7 width=526");
        DaemonLogBuffer.recordLine(false, "OPALDESK_VD_INSET_DIAG displayId=8 source=provider_view status=1");
        for (int i = 0; i < DaemonLogBuffer.DEFAULT_MAX_LINES + 1; i++) {
            DaemonLogBuffer.recordLine(false, "noise-" + i);
        }
        String tail = DaemonLogBuffer.snapshotTail(200);
        assertTrue(tail.contains("reason=provider_api_missing"));
        assertTrue(tail.contains("taskId=7 width=526"));
        assertTrue(tail.contains("source=provider_view status=1"));
    }

    @Test
    public void powerRequestsAndPassiveSamplesSurviveDisplayAndOrdinaryLogFlood() {
        String request = "OPALDESK_HOST_SCREEN_REQUEST on=false source=PHYSICAL_OFF_REQUEST";
        String backend = "OPALDESK_HOST_SCREEN_BACKEND on=false route=DISPLAY_MANAGER accepted=true";
        String sampled = "OPALDESK_HOST_DISPLAY_STATE phase=after_off elapsedMs=1000 state=1 committedState=1";
        String restored = "OPALDESK_HOST_SCREEN_REQUEST on=true source=HELPER_COMMAND";
        String hint = "OPALDESK_HOST_SCREEN_BROADCAST source=screen_on result=logical_not_reconciled";
        String detail = "OPALDESK_HOST_DISPLAY_BROADCAST_STATE state=1 committedState=1 result=OFF_OBSERVED";
        String trigger = "OPALDESK_DOUBLE_TAP_WAKE_TRIGGERED origin=internal_kernel uptimeMs=5000";
        for (String line : new String[]{request, backend, sampled, trigger, restored, hint, detail}) {
            DaemonLogBuffer.recordLine(false, line);
        }
        for (int i = 0; i < 2 * DaemonLogBuffer.DEFAULT_MAX_LINES; i++) {
            DaemonLogBuffer.recordLine(false, "OPALDESK_DISPLAY_DIAG sample=" + i);
            DaemonLogBuffer.recordLine(false, "ordinary-" + i);
        }
        String snapshot = DaemonLogBuffer.snapshotTail(200);
        assertTrue(snapshot.contains(request));
        assertTrue(snapshot.contains(backend));
        assertTrue(snapshot.contains(sampled));
        assertTrue(snapshot.contains(trigger));
        assertTrue(snapshot.contains(restored));
        assertTrue(snapshot.contains(hint));
        assertTrue(snapshot.contains(detail));
        assertEquals(200, snapshot.split("\\n").length);
        assertEquals(snapshot.indexOf(request), snapshot.lastIndexOf(request));
        assertTrue(snapshot.contains("ordinary-999"));
        assertTrue(snapshot.contains("sample=999"));
        DaemonLogBuffer.clear();
        assertEquals("", DaemonLogBuffer.snapshotTail(200));
    }

    @Test
    public void cleanActivationReplacementRetainsOnlyBoundedPriorPowerEvidence() throws Exception {
        File prior = File.createTempFile("opal-power-", ".log");
        try {
            List<String> lines = new java.util.ArrayList<>();
            lines.add("unrelated previous process payload");
            for (int i = 0; i < 14; i++) {
                lines.add("OPALDESK_HOST_SCREEN_REQUEST on=true uptimeMs=" + i + " source=HELPER_COMMAND");
            }
            lines.add(DaemonLogBuffer.CLEAN_SHUTDOWN_MARKER);
            Files.write(prior.toPath(), lines, StandardCharsets.UTF_8);
            assertEquals(0, DaemonLogBuffer.loadPreviousAbnormalLogFile(prior, 20));
            DaemonLogBuffer.recordLine(false, "OPALDESK_HOST_DISPLAY_STATE phase=after_off state=1");
            String snapshot = DaemonLogBuffer.snapshotTail(200);
            assertTrue(snapshot.contains("[PREVIOUS_SESSION] I/Daemon: OPALDESK_HOST_SCREEN_REQUEST on=true uptimeMs=13 "));
            assertTrue(snapshot.contains("phase=after_off state=1"));
            assertFalse(snapshot.contains("unrelated previous process payload"));
            assertFalse(snapshot.contains("uptimeMs=5 "));
            assertEquals(8L, snapshot.lines().filter(line -> line.contains("[PREVIOUS_SESSION]")).count());
        } finally {
            Files.deleteIfExists(prior.toPath());
        }
    }

    @Test
    public void onlyBoundedRecentPowerDiagnosticsAreRetained() {
        for (int i = 0; i < 40; i++) {
            DaemonLogBuffer.recordLine(false, "OPALDESK_HOST_DISPLAY_STATE elapsedMs=" + i + " final=true");
        }
        for (int i = 0; i < 600; i++) DaemonLogBuffer.recordLine(false, "layout-" + i);
        String snapshot = DaemonLogBuffer.snapshotTail(200);
        assertFalse(snapshot.contains("elapsedMs=7 final"));
        assertTrue(snapshot.contains("elapsedMs=8 final"));
        assertTrue(snapshot.contains("elapsedMs=39 final"));
        assertEquals(32L, snapshot.lines().filter(line -> line.contains("OPALDESK_HOST_DISPLAY_STATE")).count());
    }

    @Test
    public void largePowerEvidenceCannotConsumeCastAndDisplayReservation() {
        String longPayload = "x".repeat(1200);
        for (int i = 0; i < 32; i++) {
            DaemonLogBuffer.recordLine(false, "OPALDESK_HOST_DISPLAY_STATE sample=" + i + " " + longPayload);
        }
        for (int i = 0; i < 8; i++) DaemonLogBuffer.recordLine(false, DaemonLogBuffer.CAST_END_MARKER + "sid=" + i + " " + longPayload);
        for (int i = 0; i < 600; i++) DaemonLogBuffer.recordLine(false, "OPALDESK_DISPLAY_DIAG latest-layout=" + i);
        for (int i = 0; i < 600; i++) DaemonLogBuffer.recordLine(false, "noise-" + i);
        String snapshot = DaemonLogBuffer.snapshotTail(300);
        for (int i = 0; i < 8; i++) assertTrue(snapshot.contains("CAST_END sid=" + i + " "));
        assertTrue(snapshot.contains("latest-layout=599"));
        assertTrue(snapshot.contains("HOST_DISPLAY_STATE sample=31 "));
        assertTrue(snapshot.length() <= DaemonLogBuffer.MAX_SNAPSHOT_CHARS);
    }

    @Test
    public void displayDiagnosticsDoNotDuplicateWhenStillInNormalTail() {
        DaemonLogBuffer.recordLine(false, "OPALDESK_DISPLAY_DIAG sample=unique");
        DaemonLogBuffer.recordLine(false, "normal-tail");
        String tail = DaemonLogBuffer.snapshotTail(400);
        assertEquals(2, tail.split("\n").length);
        assertTrue(tail.contains("sample=unique"));
        assertEquals(tail.indexOf("sample=unique"), tail.lastIndexOf("sample=unique"));
    }

    @Test
    public void recordLineRespectsBoundedCapacityAndTailOrdering() {
        int total = DaemonLogBuffer.DEFAULT_MAX_LINES + 35;
        for (int i = 0; i < total; i++) {
            DaemonLogBuffer.recordLine(i % 2 == 1, "event-" + i);
        }

        assertEquals(DaemonLogBuffer.DEFAULT_MAX_LINES, DaemonLogBuffer.size());
        String tail5 = DaemonLogBuffer.snapshotTail(5);
        String[] lines = tail5.split("\n");
        assertEquals(5, lines.length);
        assertTrue(lines[0].contains("event-" + (total - 5)));
        assertTrue(lines[4].contains("event-" + (total - 1)));
        assertFalse(tail5.contains("event-0\n"));
    }

    @Test
    public void teePrintStreamMirrorsToDelegateAndCapturesUtf8Lines() {
        ByteArrayOutputStream rawOut = new ByteArrayOutputStream();
        PrintStream delegate = new PrintStream(rawOut, true, StandardCharsets.UTF_8);
        PrintStream tee = DaemonLogBuffer.createTeePrintStream(delegate, true);

        tee.println("OPALDESK_VD_CREATE_FAIL 中文测试");
        tee.print("partial-");
        tee.println("line");
        tee.flush();

        String delegated = rawOut.toString(StandardCharsets.UTF_8);
        assertTrue(delegated.contains("OPALDESK_VD_CREATE_FAIL 中文测试"));
        assertTrue(delegated.contains("partial-line"));

        String buffered = DaemonLogBuffer.snapshotTail(10);
        assertTrue(buffered.contains("E/Daemon: OPALDESK_VD_CREATE_FAIL 中文测试"));
        assertTrue(buffered.contains("E/Daemon: partial-line"));
    }

    @Test
    public void stickyHeaderSurvivesRingOverflowWithoutDuplicatingWhenStillPresent() {
        String banner = "OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED uid=2000 api=37 injector=IIM_TARGET uhidRw=true";
        DaemonLogBuffer.recordStickyHeader(banner);
        DaemonLogBuffer.recordLine(false, banner);
        DaemonLogBuffer.recordLine(false, "normal-line-1");

        // While startup line is still inside the tail slice, it should appear once (no duplicate).
        String initial = DaemonLogBuffer.snapshotTail(10);
        assertEquals(2, initial.split("\n").length);
        assertTrue(initial.contains(banner));
        assertFalse(initial.contains("[STARTUP]"));

        // After flooding past ring capacity, snapshotTail must prepend the sticky [STARTUP] line.
        int overflow = DaemonLogBuffer.DEFAULT_MAX_LINES + 60;
        for (int i = 0; i < overflow; i++) {
            DaemonLogBuffer.recordLine(false, "noise-" + i);
        }
        String afterFlood = DaemonLogBuffer.snapshotTail(20);
        String[] lines = afterFlood.split("\n");
        assertEquals(20, lines.length);
        assertTrue(lines[0].contains("[STARTUP] " + banner));
        assertTrue(lines[lines.length - 1].contains("noise-" + (overflow - 1)));
    }

    @Test
    public void previousAbnormalTailSkipsCleanStopAndRetainsCrashContext() throws Exception {
        List<String> cleanLog = Arrays.asList(
                "OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED uid=2000 api=31",
                "OPALDESK_VD_CREATED name=OpalWin-1 displayId=2",
                DaemonLogBuffer.CLEAN_SHUTDOWN_MARKER + " reason=ctl_stop"
        );
        assertTrue(DaemonLogBuffer.extractPreviousAbnormalTail(cleanLog, 20).isEmpty());

        List<String> crashedLog = Arrays.asList(
                "OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED uid=2000 api=31",
                "OPALDESK_VD_CREATED name=OpalWin-1 displayId=2",
                "OPALDESK_UNCAUGHT_EXCEPTION thread=main: java.lang.SecurityException: denied",
                "OPALDESK_UNCAUGHT_END"
        );
        List<String> extracted = DaemonLogBuffer.extractPreviousAbnormalTail(crashedLog, 10);
        assertEquals(4, extracted.size());
        assertTrue(extracted.get(0).contains("[PREV_CRASH] OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED"));
        assertTrue(extracted.get(2).contains("OPALDESK_UNCAUGHT_EXCEPTION"));

        File tmpDir = Files.createTempDirectory("opaldesk-logbuf").toFile();
        tmpDir.deleteOnExit();
        File prevFile = new File(tmpDir, "opaldesk.prev.log");
        Files.write(prevFile.toPath(), crashedLog, StandardCharsets.UTF_8);
        prevFile.deleteOnExit();

        int loaded = DaemonLogBuffer.loadPreviousAbnormalLogFile(prevFile, 20);
        assertEquals(4, loaded);
        DaemonLogBuffer.recordLine(false, "OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED uid=2000 api=31");
        String snap = DaemonLogBuffer.snapshotTail(40);
        assertTrue(snap.contains("[PREV_CRASH] OPALDESK_UNCAUGHT_EXCEPTION"));
        assertTrue(snap.contains("OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED uid=2000 api=31"));

        // Symlinked log files must be refused fail-closed.
        DaemonLogBuffer.clear();
        File linkFile = new File(tmpDir, "sym.prev.log");
        linkFile.deleteOnExit();
        Files.createSymbolicLink(linkFile.toPath(), prevFile.toPath());
        assertEquals(0, DaemonLogBuffer.loadPreviousAbnormalLogFile(linkFile, 20));
    }

    @Test
    public void oversizedPrevLogReadsBoundedTailWithoutDroppingCrashEnd() throws Exception {
        File tmpDir = Files.createTempDirectory("opaldesk-logbuf-big").toFile();
        tmpDir.deleteOnExit();
        File bigPrev = new File(tmpDir, "big.prev.log");
        bigPrev.deleteOnExit();

        StringBuilder sb = new StringBuilder(640 * 1024);
        sb.append("OPALDESK_UNIVERSAL_COMPOSITOR_DAEMON_STARTED uid=2000 api=36\n");
        for (int i = 0; i < 8000; i++) {
            sb.append("09:00:00.000 I/Daemon: padding-line-").append(i)
                    .append(" xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\n");
        }
        sb.append("OPALDESK_UNCAUGHT_EXCEPTION thread=main: java.lang.IllegalStateException: tail-boom\n");
        sb.append("OPALDESK_UNCAUGHT_END\n");
        Files.write(bigPrev.toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
        assertTrue(bigPrev.length() > 512L * 1024L);

        int loaded = DaemonLogBuffer.loadPreviousAbnormalLogFile(bigPrev, 16);
        assertEquals(16, loaded);
        String snap = DaemonLogBuffer.snapshotTail(30);
        assertTrue(snap.contains("[PREV_CRASH] OPALDESK_UNCAUGHT_EXCEPTION"));
        assertTrue(snap.contains("[PREV_CRASH] OPALDESK_UNCAUGHT_END"));
        assertFalse(snap.contains("padding-line-0 "));
    }
}
