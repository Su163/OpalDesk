package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.audio.AudioCaptureControl;
import io.github.lengsukq.opaldesk.daemon.audio.AudioStreamCapturer;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources.PcmCapture;
import java.util.Collection;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProjectionPcmLeaseTest {
    @Test public void onlyTheScopedLeaseIsAnSdkCapture() {
        assertTrue(AudioCaptureControl.class.isAssignableFrom(AudioStreamCapturer.class));
        assertFalse(PcmCapture.class.isAssignableFrom(AudioStreamCapturer.class));
        assertTrue(PcmCapture.class.isAssignableFrom(ProjectionPcmLease.class));
    }

    static final class Capture implements AudioCaptureControl {
        public boolean setSplitMode(boolean split, Collection<Integer> uids) {
            throw new AssertionError("Projection must use the lease's checked start/refresh path");
        }
        int starts,stops,updates;boolean active,split;
        Collection<Integer> applied;
        public boolean start(boolean split,Collection<Integer> uids){starts++;active=true;this.split=split;applied=uids;return true;}
        public boolean isActive(){return active;}
        public boolean isSplitPolicyActive(){return active && split;}
        public void updateTargetUids(Collection<Integer> uids){updates++;applied=uids;}
        public void stop(){stops++;active=false;}
    }
    @Test public void retryBeforeRevokeButNeverAfter(){
        var capture=new Capture();var lease=new ProjectionPcmLease(capture,()->false,()->List.of(12345,12346));
        assertTrue(lease.start(true,List.of(12345)));lease.stop();assertFalse(lease.isActive());
        assertTrue(lease.start(true,List.of(12345)));lease.updateTargetUids(List.of(12346));
        lease.revoke();lease.revoke();lease.stop();assertFalse(lease.isActive());assertFalse(lease.isSplitPolicyActive());
        assertFalse(lease.start(false,null));lease.updateTargetUids(List.of(12347));
        assertEquals(2,capture.starts);assertEquals(2,capture.stops);assertEquals(1,capture.updates);
    }
    @Test public void grantCanNarrowLiveCaptureButNeverWidenRequestedUids() {
        var capture = new Capture();
        var all = new java.util.concurrent.atomic.AtomicBoolean(true);
        var targets = new java.util.concurrent.atomic.AtomicReference<>(List.of(12345, 12346));
        var lease = new ProjectionPcmLease(capture, all::get, targets::get);
        assertTrue(lease.start(false, null));
        assertFalse(capture.split);
        all.set(false);
        lease.refreshScope();
        assertTrue(capture.split);
        assertEquals(2, capture.applied.size());
        all.set(true);
        lease.refreshScope();
        assertFalse(capture.split);
        lease.updateTargetUids(List.of(12345, 55555));
        assertTrue(capture.split);
        assertEquals(java.util.Set.of(12345), capture.applied);
        targets.set(List.of(12346));
        lease.refreshScope();
        assertTrue(capture.applied.isEmpty());
        assertTrue(capture.split);
        lease.revoke();
        assertFalse(lease.start(false, null));
    }
    @Test public void videoOnlyHandshakeRequiresANewConnectionBeforeAacCanStart() {
        var capture = new Capture();
        var downlink = new java.util.concurrent.atomic.AtomicBoolean(false);
        var lease = new ProjectionPcmLease(capture, () -> false, () -> List.of(15432), downlink::get);
        assertFalse(lease.startGranted());
        assertFalse(lease.isActive());
        assertEquals(0, capture.starts);
        downlink.set(true);
        lease.refreshScope();
        assertFalse(lease.startGranted());
        assertFalse(lease.isActive());
        assertEquals(0, capture.starts);
        lease.revoke();
        // New connection: re-negotiate audio, same route and app grant.
        lease = new ProjectionPcmLease(capture, () -> false, () -> List.of(15432), downlink::get);
        assertTrue(lease.startGranted());
        assertTrue(lease.isActive());
        assertTrue(lease.isSplitPolicyActive());
        assertEquals(java.util.Set.of(15432), capture.applied);
        downlink.set(false);
        lease.refreshScope();
        lease.refreshScope();
        assertFalse(lease.isActive());
        assertEquals(2, capture.stops); // prior lease revoked and current capture suspended
        lease.stop(); // pause while local: later output change must not restart this session
        downlink.set(true);
        lease.refreshScope();
        assertFalse(lease.isActive());
        assertEquals(1, capture.starts);
    }

    @Test public void releasedOrPausedLeaseCannotResurrectAfterLocalRouteSwitch() {
        var capture = new Capture();
        var downlink = new java.util.concurrent.atomic.AtomicBoolean(true);
        var lease = new ProjectionPcmLease(capture, () -> false, () -> List.of(15432, 15433), downlink::get);
        assertTrue(lease.start(true, List.of(15432)));
        downlink.set(false);
        lease.refreshScope();
        lease.updateTargetUids(List.of(15433, 18888));
        downlink.set(true);
        lease.refreshScope();
        assertEquals(java.util.Set.of(15433), capture.applied);
        downlink.set(false);
        lease.refreshScope();
        lease.revoke();
        downlink.set(true);
        lease.refreshScope();
        assertFalse(lease.startGranted());
        assertEquals(2, capture.starts);
    }

    @Test public void failedPolicyReadStopsRatherThanFallingBackToDeviceAudio() {
        var capture = new Capture();
        var lease = new ProjectionPcmLease(capture, () -> false, () -> { throw new IllegalStateException(); });
        assertFalse(lease.start(false, null));
        assertFalse(capture.active);
        assertEquals(0, capture.starts);
    }
}
