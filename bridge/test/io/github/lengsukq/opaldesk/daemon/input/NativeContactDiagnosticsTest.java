package io.github.lengsukq.opaldesk.daemon.input;

import org.junit.Test;
import static org.junit.Assert.*;
import static io.github.lengsukq.opaldesk.daemon.input.NativeContactDiagnostics.Outcome.*;

public class NativeContactDiagnosticsTest {
    @Test public void continuationRejectionReportsTheFirstFailedGuard() {
        assertEquals(NO_ACCEPTED_DOWN, NativeContactDiagnostics.continuationRejection(false, false, false, false, false, false));
        assertEquals(TRANSPORT_CHANGED, NativeContactDiagnostics.continuationRejection(true, false, false, false, false, false));
        assertEquals(TARGET_IDENTITY_CHANGED, NativeContactDiagnostics.continuationRejection(true, true, false, false, false, false));
        assertEquals(DOWN_TIME_CHANGED, NativeContactDiagnostics.continuationRejection(true, true, true, false, false, false));
        assertEquals(DEVICE_CHANGED, NativeContactDiagnostics.continuationRejection(true, true, true, true, false, false));
        assertEquals(SIZE_CHANGED, NativeContactDiagnostics.continuationRejection(true, true, true, true, true, false));
        assertNull(NativeContactDiagnostics.continuationRejection(true, true, true, true, true, true));
    }

    @Test public void noCombinationCanLoosenTheOriginalGuard() {
        for (int mask = 0; mask < 64; mask++) {
            boolean present = (mask & 1) != 0, raw = (mask & 2) != 0, target = (mask & 4) != 0;
            boolean time = (mask & 8) != 0, device = (mask & 16) != 0, size = (mask & 32) != 0;
            boolean originalRejected = !(present && raw && target && time && device && size);
            assertEquals("mask=" + mask, originalRejected,
                    NativeContactDiagnostics.continuationRejection(present, raw, target, time, device, size) != null);
        }
    }

    @Test public void repeatedMotionDropsCannotSuppressDistinctEdgeAndCleanupEvidence() {
        NativeContactDiagnostics diagnostics = new NativeContactDiagnostics();
        assertTrue(diagnostics.shouldLog(NO_ACCEPTED_DOWN, 0L));
        assertFalse(diagnostics.shouldLog(NO_ACCEPTED_DOWN, 0L));
        assertFalse(diagnostics.shouldLog(NO_ACCEPTED_DOWN, 4999L));
        assertTrue(diagnostics.shouldLog(DOWN_REJECTED, 4999L));
        assertTrue(diagnostics.shouldLog(DOWN_ACCEPTED, 4999L));
        assertTrue(diagnostics.shouldLog(TERMINAL_REJECTED, 4999L));
        assertTrue(diagnostics.shouldLog(CANCEL_REJECTED, 4999L));
        assertTrue(diagnostics.shouldLog(CANCEL_TARGET_CHANGED, 4999L));
        assertTrue(diagnostics.shouldLog(NO_ACCEPTED_DOWN, 5000L));
        assertFalse(diagnostics.shouldLog(CANCEL_REJECTED, 5000L));
    }
}
