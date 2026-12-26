package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionSession;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProjectionSessionsTest {
    static final class Session implements ProjectionSession {
        boolean closed,drained,failClose;int updates;
        public boolean isPlaying(){return !closed;}
        public ProjectionResources.Geometry projectionGeometry(){return closed?null:new ProjectionResources.Geometry(9,1280,720,160,30);}
        public boolean awaitDrained(long millis){return drained;}
        public void syncAudioUids(){updates++;}
        public void close(){if (failClose) throw new IllegalStateException("close"); closed=true;}
    }
    @Test public void constructionFailureReleasesReservationButStartFailureDrainsSession() throws Exception {
        var registry=new ProjectionSessions();
        var releases=new java.util.concurrent.atomic.AtomicInteger();
        AutoCloseable resource=()->releases.incrementAndGet();
        assertThrows(java.io.IOException.class,()->registry.launch("first",()->resource,r->{throw new java.io.IOException("factory");},s->"ok"));
        assertEquals(1,releases.get());assertFalse(registry.active());
        var session=new Session();
        assertThrows(java.io.IOException.class,()->registry.launch("second",()->resource,r->session,s->{throw new java.io.IOException("open");}));
        assertTrue(session.closed);assertTrue(registry.active());assertEquals(1,releases.get());
        assertNull(registry.launch("third",()->{throw new AssertionError("busy must not reserve");},r->new Session(),s->"ok"));
        assertFalse(registry.disconnect(1));session.drained=true;assertTrue(registry.disconnect(1));
        var next=new Session();
        assertEquals("ready",registry.launch("third",()->resource,r->next,s->"ready"));
        assertSame(next,registry.get("third",Session.class));
    }
    @Test public void aSessionThatEndsInsideOpenCannotAdvertiseSuccess() {
        var registry = new ProjectionSessions();
        var session = new Session();
        assertThrows(IllegalStateException.class, () -> registry.launch("one", () -> (AutoCloseable) () -> {},
                resource -> session, current -> {
                    assertTrue(registry.ended("one", current));
                    return "stale";
                }));
        assertTrue(session.closed);
        assertFalse(registry.active());
    }
    @Test public void sessionsAreProtocolNeutralAndStaleCallbacksCannotDetachReplacement(){
        var registry=new ProjectionSessions();var one=new Session();var two=new Session();
        assertTrue(registry.attach("moonlight",one));assertFalse(registry.attach("carplay",two));
        assertNull(registry.get("carplay",Session.class));assertEquals(9,registry.displayId());registry.syncAudioUids();assertEquals(1,one.updates);
        assertFalse(registry.disconnect(1));assertTrue(registry.active());assertFalse(registry.attach("carplay",two));
        one.drained=true;assertTrue(registry.disconnect(1));assertTrue(registry.attach("carplay",two));
        assertFalse(registry.ended("moonlight",one));assertFalse(registry.ended("carplay",one));assertSame(two,registry.get("carplay",Session.class));
        assertTrue(registry.ended("carplay",two));assertFalse(registry.active());
    }

    @Test public void closeFailureRetainsOwnerUntilSuccessfulRetry() {
        var registry = new ProjectionSessions();
        var session = new Session();
        assertTrue(registry.attach("car", session));
        session.failClose = true;
        assertFalse(registry.disconnect(1));
        assertFalse(registry.attach("next", new Session()));
        session.failClose = false;
        session.drained = true;
        assertTrue(registry.disconnect(1));
        assertFalse(registry.active());
    }

    private static final class Desktop implements AutoCloseable, ProjectionSessions.PhoneTrackpadScope {
        private final long token;
        Desktop(long token) { this.token = token; }
        public long phoneTrackpadToken(int displayId) { return displayId == 9 ? token : 0L; }
        public boolean phoneTrackpadHasFocus(long token, int id) { return this.token == token && id == 9; }
        public boolean injectPhoneTrackpad(long token, int id, long gesture, int action, float x, float y,
                float hScroll, float vScroll, int buttons, boolean focusAware, boolean sourceFocusLost) { return this.token == token && id == 9; }
        public void refreshAudioScope() {}
        public void close() {}
    }

    @Test public void phoneTrackpadRequiresPlayingOwnedProjectionAndRejectsReusedDisplay() throws Exception {
        var registry = new ProjectionSessions();
        var first = new Session();
        var firstDesktop = new Desktop(101L);
        var secondDesktop = new Desktop(102L);
        registry.launch("plugin/airplay", () -> firstDesktop, resource -> first, session -> "ready");
        assertEquals(101L, registry.snapshot().phoneTrackpadToken);
        assertSame(firstDesktop, registry.phoneTrackpad(101L, 9));
        assertTrue(registry.phoneTrackpadHasFocus(101L, 9));
        assertFalse(registry.phoneTrackpadHasFocus(101L, 10));
        assertFalse(registry.phoneTrackpadHasFocus(0L, 9));
        assertNull(registry.phoneTrackpad(101L, 10));
        assertNull(registry.phoneTrackpad(0L, 9));
        first.close();
        assertNull(registry.snapshot());
        assertNull(registry.phoneTrackpad(101L, 9));
        assertTrue(registry.ended("plugin/airplay", first));
        registry.launch("plugin/iccoa", () -> secondDesktop, resource -> new Session(), session -> "ready");
        assertNull(registry.phoneTrackpad(101L, 9));
        assertSame(secondDesktop, registry.phoneTrackpad(102L, 9));
        assertFalse(registry.phoneTrackpadHasFocus(101L, 9));
        assertTrue(registry.phoneTrackpadHasFocus(102L, 9));
    }

    @Test public void projectionWithoutOwnedInputScopeIsNotControllable() {
        var registry = new ProjectionSessions();
        assertTrue(registry.attach("video-only", new Session()));
        assertEquals(0L, registry.snapshot().phoneTrackpadToken);
        assertNull(registry.phoneTrackpad(101L, 9));
    }
}
