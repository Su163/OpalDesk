package io.github.lengsukq.opaldesk.daemon.platform;

import org.junit.Test;

import static io.github.lengsukq.opaldesk.daemon.platform.PointerVisibilityRequest.Result.*;
import static org.junit.Assert.*;

public class PointerVisibilityRequestTest {
    public static class Supported {
        int calls;
        boolean visible;
        public void setPointerIconVisible(boolean visible) { calls++; this.visible = visible; }
    }

    public static class Denied {
        public void setPointerIconVisible(boolean visible) { throw new SecurityException("denied"); }
    }

    public static class Broken {
        public void setPointerIconVisible(boolean visible) { throw new IllegalStateException("service died"); }
    }

    public static class Rejected {
        public boolean setPointerIconVisible(boolean visible) { return false; }
    }

    @Test public void submittedMeansOnlyThatTheExistingShowCallReturned() {
        Supported service = new Supported();
        assertEquals(SUBMITTED, PointerVisibilityRequest.show(service));
        assertEquals(1, service.calls);
        assertTrue(service.visible);
    }

    @Test public void absentServiceAndAbsentApiAreDistinct() {
        assertEquals(NO_SERVICE, PointerVisibilityRequest.show(null));
        assertEquals(API_UNAVAILABLE, PointerVisibilityRequest.show(new Object()));
    }

    @Test public void failureAndDenialDoNotInterruptFocusRestoration() {
        assertEquals(DENIED, PointerVisibilityRequest.show(new Denied()));
        assertEquals(CALL_FAILED, PointerVisibilityRequest.show(new Broken()));
        assertEquals(CALL_FAILED, PointerVisibilityRequest.show(new Rejected()));
    }
}
