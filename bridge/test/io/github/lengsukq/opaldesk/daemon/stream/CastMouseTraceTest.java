package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import org.junit.Test;
import static org.junit.Assert.*;

public class CastMouseTraceTest {
    @Test public void preservesSelectedPairAcrossOtherButtonsAndSuppressesRepeatedFailures() {
        CastMouseTrace trace = new CastMouseTrace();
        assertTrue(trace.sample(1, true, true, 100));
        assertFalse(trace.sample(2, true, true, 110));
        assertFalse(trace.sample(2, false, true, 120));
        assertTrue(trace.sample(1, false, true, 130));
        assertTrue(trace.sample(1, true, false, 140));
        assertFalse(trace.sample(1, true, false, 150));
        assertFalse(trace.sample(1, false, null, 160));
        assertTrue(trace.sample(1, true, null, 5200));
        assertTrue(trace.sample(1, false, null, 5210));
    }

    @Test public void formatsOnlyCoarseRegionsAndObservedTransport() {
        assertEquals("unknown", CastMouseTrace.band(Float.NaN, 800));
        assertEquals("unknown", CastMouseTrace.band(0f, 0));
        assertEquals("upper", CastMouseTrace.band(20, 300));
        assertEquals("middle", CastMouseTrace.band(150, 300));
        assertEquals("lower", CastMouseTrace.band(201, 300));
        assertEquals("system", CastMouseTrace.transport(InputContract.INJECT_STATUS_SYSTEM));
        assertEquals("uhid", CastMouseTrace.transport(InputContract.INJECT_STATUS_UHID));
        assertEquals("blocked", CastMouseTrace.transport(InputContract.INJECT_STATUS_BLOCKED));
        assertEquals("not_observed", CastMouseTrace.transport(0));
    }

    @Test public void onlyEstablishedUntrustedVirtualSurfacesTriggerImeHint() {
        ActiveRemoteSession s = new ActiveRemoteSession(1, 1, false, false, "", "", 0, "");
        s.displayId = 42;
        assertFalse(s.hasUntrustedImeSurface());
        s.setupComplete = true;
        assertTrue(s.hasUntrustedImeSurface());
        s.vdTrusted = true;
        assertFalse(s.hasUntrustedImeSurface());
        s.vdTrusted = false;
        s.displayMode = OpalCastProtocol.DISPLAY_MODE_MIRROR;
        assertFalse(s.hasUntrustedImeSurface());
        s.displayMode = OpalCastProtocol.DISPLAY_MODE_DEX;
        s.closed = true;
        assertFalse(s.hasUntrustedImeSurface());
    }
}
