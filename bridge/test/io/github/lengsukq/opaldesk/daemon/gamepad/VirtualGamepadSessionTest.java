package io.github.lengsukq.opaldesk.daemon.gamepad;

import org.junit.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public class VirtualGamepadSessionTest {
    private final AtomicLong now = new AtomicLong(10);
    private final Backend backend = new Backend();
    private final VirtualGamepadSession session = new VirtualGamepadSession(backend, now::get);
    private final VirtualGamepadSession.Target target = new VirtualGamepadSession.Target(2, 77, 9, "opal-77", 129);

    @Test public void oneGrantCannotBeUsedByDifferentPeerOrConnection() {
        assertTrue(session.begin(target));
        String secret = session.approve(7, "peer-A");
        assertNotNull(secret);
        assertEquals(0, session.join(8, "peer-A", secret));
        assertEquals(0, session.join(7, "peer-B", secret));
        assertEquals(1, session.join(7, "peer-A", secret));
        assertEquals(0, session.join(7, "peer-A", secret));
        assertNull(session.approve(8, "peer-A"));
        assertFalse(session.report(7, "peer-B", payload(1, 0)));
        assertTrue(session.report(7, "peer-A", payload(1, 0)));
    }

    @Test public void independentlyOrderedDevicesDoNotReleaseEachOther() {
        assertTrue(session.begin(target));
        assertEquals(1, allow(1, "alpha"));
        assertEquals(2, allow(2, "beta"));
        assertEquals(2, backend.opened.size());
        assertNotSame(backend.opened.get(0), backend.opened.get(1));
        assertFalse(session.report(1, "alpha", payload(1, 1)));
        assertTrue(session.report(1, "alpha", payload(1, 0)));
        assertTrue(session.report(2, "beta", payload(1, 0)));
        assertTrue(session.report(1, "alpha", payload(3, 1)));
        assertFalse(session.report(1, "alpha", payload(2, 0)));
        assertTrue(session.report(2, "beta", payload(2, 2)));
        session.leave(1);
        assertTrue(backend.opened.get(0).closed);
        assertFalse(backend.opened.get(1).closed);
        assertEquals(1, backend.opened.get(0).events.get(0).buttons);
        assertEquals(2, backend.opened.get(1).events.get(0).buttons);
        assertEquals(1, allow(8, "gamma"));
        assertFalse(session.report(1, "alpha", payload(4, 0)));
        assertTrue(session.report(8, "gamma", payload(1, 0)));
    }

    @Test public void leaseExpirationTargetReplacementAndUnboundDevicesFailClosed() {
        assertTrue(session.begin(target));
        assertEquals(1, allow(5, "a"));
        assertTrue(session.report(5, "a", payload(1, 0)));
        assertTrue(session.report(5, "a", payload(2, 1)));
        now.addAndGet(VirtualGamepadSession.IDLE_MILLIS);
        session.tick();
        assertTrue(backend.opened.get(0).closed);
        assertFalse(session.report(5, "a", payload(3, 0)));
        assertEquals(1, allow(6, "b"));
        backend.current = false;
        assertFalse(session.report(6, "b", payload(1, 0)));
        assertTrue(backend.opened.get(1).closed);
        backend.current = true;
        backend.allowBound = false;
        assertTrue(session.begin(target));
        assertEquals(0, allow(7, "c"));
        assertTrue(backend.opened.get(2).closed);
    }

    @Test public void boundedSlotsAndFloodEviction() {
        assertTrue(session.begin(target));
        for (int n = 1; n <= VirtualGamepadSession.MAX_PLAYERS; ++n) assertEquals(n, allow(n, "p" + n));
        assertNull(session.approve(9, "extra"));
        for (int n = 1; n <= 160; ++n) assertTrue(session.report(1, "p1", payload(n, 0)));
        assertFalse(session.report(1, "p1", payload(161, 1)));
        assertTrue(backend.opened.get(0).closed);
        assertFalse(backend.opened.get(1).closed);
    }

    @Test public void pendingNativeRegistrationCannotBlockFirstPlayerOrSurviveDisconnect() throws Exception {
        CountDownLatch opening = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        Device a = new Device(), b = new Device();
        VirtualGamepadSession round = new VirtualGamepadSession(new VirtualGamepadSession.Backend() {
            public boolean targetStillCurrent(VirtualGamepadSession.Target target) { return true; }
            public VirtualGamepadSession.Device open(VirtualGamepadSession.Target target, int slot) throws java.io.IOException {
                if (slot == 1) return a;
                opening.countDown();
                try {
                    if (!resume.await(2, TimeUnit.SECONDS)) throw new java.io.IOException("test exceeded deadline");
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new java.io.IOException(e); }
                return b;
            }
        }, now::get);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            assertTrue(round.begin(target));
            assertEquals(1, round.join(1, "a", round.approve(1, "a")));
            assertTrue(round.report(1, "a", payload(1, 0)));
            Future<Integer> second = workers.submit(() -> round.join(2, "b", round.approve(2, "b")));
            assertTrue(opening.await(1, TimeUnit.SECONDS));
            assertTrue(workers.submit(() -> round.report(1, "a", payload(2, 1))).get(1, TimeUnit.SECONDS));
            round.leave(2);
            resume.countDown();
            assertEquals(Integer.valueOf(0), second.get(1, TimeUnit.SECONDS));
            assertTrue(b.closed);
            assertFalse(a.closed);
        } finally {
            resume.countDown();
            workers.shutdownNow();
            round.close();
        }
    }

    @Test public void wireRejectsOutOfRangeAndNormalizesOpposedDpad() {
        byte[] invalid = payload(1, 0);
        invalid[7] = (byte)0x80;
        assertNull(VirtualGamepadReport.decode(invalid));
        assertNull(VirtualGamepadReport.decode(payload(1, 0x8000)));
        assertNull(VirtualGamepadReport.decode(payload(0, 0)));
        assertNull(VirtualGamepadReport.decode(new byte[17]));
        assertTrue(VirtualGamepadReport.decode(payload(1, VirtualGamepadReport.DPAD_LEFT
                | VirtualGamepadReport.DPAD_RIGHT)).isNeutral());
    }

    private int allow(int sid, String peer) { return session.join(sid, peer, session.approve(sid, peer)); }
    private static byte[] payload(int seq, int buttons) {
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(seq).putShort((short)buttons).array();
    }

    private static final class Device implements VirtualGamepadSession.Device {
        boolean bound = true, closed;
        final ArrayList<VirtualGamepadReport> events = new ArrayList<>();
        public boolean submit(VirtualGamepadReport report) { return !closed && events.add(report); }
        public boolean isBound() { return bound && !closed; }
        public void close() { closed = true; }
    }

    private static final class Backend implements VirtualGamepadSession.Backend {
        boolean current = true, allowBound = true;
        final List<Device> opened = new ArrayList<>();
        public boolean targetStillCurrent(VirtualGamepadSession.Target target) { return current; }
        public VirtualGamepadSession.Device open(VirtualGamepadSession.Target target, int slot) {
            Device d = new Device();
            d.bound = allowBound;
            opened.add(d);
            return d;
        }
    }
}
