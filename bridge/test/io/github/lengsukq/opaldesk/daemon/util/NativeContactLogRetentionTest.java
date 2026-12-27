package io.github.lengsukq.opaldesk.daemon.util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

public class NativeContactLogRetentionTest {
    @Before public void clearBefore() { DaemonLogBuffer.clear(); }
    @After public void clearAfter() { DaemonLogBuffer.clear(); }

    @Test public void nativeContactAndDisplayDiagnosticsShareExistingBoundedReservation() {
        for (int i = 0; i < 60; i++) {
            DaemonLogBuffer.recordLine(false, "OPALDESK_DISPLAY_DIAG layout=" + i + " end");
            DaemonLogBuffer.recordLine(true, "OPALDESK_NATIVE_CONTACT wid=" + i
                    + " displayId=30 action=1 outcome=NO_ACCEPTED_DOWN cancelRequested=false");
        }
        for (int i = 0; i < DaemonLogBuffer.DEFAULT_MAX_LINES + 20; i++) {
            DaemonLogBuffer.recordLine(false, "noise-" + i);
        }
        String tail = DaemonLogBuffer.snapshotTail(400);
        assertEquals(400L, tail.lines().count());
        assertEquals(DaemonLogBuffer.MAX_DISPLAY_DIAGNOSTIC_LINES,
                tail.lines().filter(line -> line.startsWith("[DISPLAY_DIAG] ")).count());
        assertFalse(tail.contains("OPALDESK_NATIVE_CONTACT wid=9 "));
        assertTrue(tail.contains("OPALDESK_NATIVE_CONTACT wid=10 "));
        assertTrue(tail.contains("OPALDESK_NATIVE_CONTACT wid=59 "));
        assertTrue(tail.contains("layout=59 end"));
        assertTrue(tail.contains("noise-519"));
        assertTrue(tail.length() <= DaemonLogBuffer.MAX_SNAPSHOT_CHARS);
    }
}
