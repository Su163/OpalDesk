package io.github.lengsukq.opaldesk.daemon.input;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import static io.github.lengsukq.opaldesk.daemon.input.WiredMouseDiagnostics.Status;
import static org.junit.Assert.*;

public class WiredMouseDiagnosticsTest {
    @Test public void unchangedRoutingObservationIsNotLoggedButAChangedDisplayOrStateIs() {
        List<String> logs = new ArrayList<>();
        WiredMouseDiagnostics diagnostics = new WiredMouseDiagnostics(logs::add);
        diagnostics.target(135, 1, 0, Status.NO_RECORDED_BINDING);
        diagnostics.target(135, 1, 0, Status.NO_RECORDED_BINDING);
        diagnostics.target(136, 1, 0, Status.NO_RECORDED_BINDING);
        diagnostics.target(136, 1, 0, Status.DELEGATED_NATIVE);
        assertEquals(3, logs.size());
        assertTrue(logs.get(0).contains("recordedCount=0 state=NO_RECORDED_BINDING"));
        assertTrue(logs.get(1).contains("external=136"));
        assertTrue(logs.get(2).contains("state=DELEGATED_NATIVE"));
    }

    @Test public void anEmptyLegacyResultIsNotMisreportedAsPermissionDenialOrAsGlobalFailure() {
        assertEquals(Status.DELEGATED_NATIVE, WiredMouseDiagnostics.classify(1, true, true, false, 5, 0));
        assertEquals(Status.OUTER_TARGET_UNAVAILABLE, WiredMouseDiagnostics.classify(1, true, false, false, -1, 0));
        assertEquals(Status.NO_RECORDED_BINDING, WiredMouseDiagnostics.classify(1, true, false, false, 5, 0));
        assertEquals(Status.RECORDED_BINDING, WiredMouseDiagnostics.classify(1, true, false, false, 5, 1));
        assertEquals(Status.TARGET_PHONE, WiredMouseDiagnostics.classify(0, true, false, false, -1, 0));
    }

    @Test public void crossingLogDistinguishesSubmissionFromVerifiedReadback() {
        List<String> logs = new ArrayList<>();
        WiredMouseDiagnostics diagnostics = new WiredMouseDiagnostics(logs::add);
        diagnostics.crossing(5, 7, 5, 0);
        diagnostics.crossing(5, 7, 5, 0);
        diagnostics.crossing(5, 7, -1, 0);
        assertEquals(2, logs.size());
        assertTrue(logs.get(0).contains("resultDisplay=0 outcome=submitted"));
        assertTrue(logs.get(1).contains("resultDisplay=0 outcome=verified"));
    }

    @Test public void missingReadbackIsNotReportedAsUnboundOrAsSuccessfulAssociation() {
        assertEquals(" [id=7 src=0x2002 kbd=0 pointer=true portKey=true associated=? recordedTarget=5 owner=LEGACY]",
                WiredMouseDiagnostics.deviceFields(7, 0x2002, 0, true, true, null, 5, WiredMouseDiagnostics.Owner.LEGACY));
        assertEquals(" [id=9 src=0x101 kbd=2 pointer=false portKey=false associated=-1 recordedTarget=-1 owner=SYSTEM]",
                WiredMouseDiagnostics.deviceFields(9, 0x101, 2, false, false, -1, -1, WiredMouseDiagnostics.Owner.SYSTEM));
    }
}
