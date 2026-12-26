package io.github.lengsukq.opaldesk.daemon.platform;

import java.lang.reflect.InvocationTargetException;
import org.junit.Test;
import static org.junit.Assert.*;

public class RemoteImeEvidenceTest {
    @Test public void freshSingleClientObservationIsNotAWindowHitTest() {
        String client = "mCurClient=ClientState{a mSelfReportedDisplayId=22}\n";
        assertTrue(ImmsDumpInspector.parseDump(client + "mInputShown=false\n", 22).visibilityReported);
        RecentImeObservation.remember(100, 22, true);
        assertEquals("imeObserved=recent_sample serviceShown=true imeClientDisplay=22", RecentImeObservation.describe(22, 101));
        assertEquals("imeObserved=unknown", RecentImeObservation.describe(0, 101));
        assertEquals("imeObserved=unknown", RecentImeObservation.describe(22, 8000));
        RecentImeObservation.remember(102, -1, false);
        assertEquals("imeObserved=unknown", RecentImeObservation.describe(22, 103));
    }

    @Test public void sparseOrAmbiguousPlatformDumpDoesNotClaimHiddenKeyboard() {
        String client = "mCurClient=ClientState{a mSelfReportedDisplayId=22}\n";
        assertFalse(ImmsDumpInspector.parseDump("mInputShown=false", 22).visibilityReported);
        assertFalse(ImmsDumpInspector.parseDump(client, 22).visibilityReported);
        assertFalse(ImmsDumpInspector.parseDump(client + client + "mInputShown=false", 22).visibilityReported);
        var mixed = ImmsDumpInspector.parseDump(client + "mInputShown=true\nmInputShown=false", 22);
        assertFalse(mixed.visibilityReported);
        assertTrue(mixed.inputShown); // input decisions retain the previous any-shown behavior
    }

    @Test public void securityDenialNeverTriesLegacyAndOptionalReadbackIsBounded() {
        assertTrue(AndroidImePolicyHelper.policyAccessDenied(new SecurityException()));
        assertTrue(AndroidImePolicyHelper.policyAccessDenied(new InvocationTargetException(new SecurityException())));
        assertFalse(AndroidImePolicyHelper.policyAccessDenied(new NoSuchMethodException()));
        ImePolicyDenials d = new ImePolicyDenials();
        assertTrue(d.take(4, 1, 1));
        assertFalse(d.take(4, 1, 2));
        assertFalse(d.take(5, 1, 3));
        assertTrue(d.take(5, 1, 3001));
        assertFalse(d.take(4, 1, 6001));
        assertTrue(d.take(4, 1, 31000));
    }
}
