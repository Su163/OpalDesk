package io.github.lengsukq.opaldesk.daemon.gamepad;

import org.junit.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class VirtualGamepadRoundNonceTest {
    @Test public void noOldLocalStateOrEndCanReachReplacementRoundOnSameDesktop() {
        VirtualGamepadGateway gate = new VirtualGamepadGateway();
        AtomicInteger submitted = new AtomicInteger();
        VirtualGamepadSession.Target target = new VirtualGamepadSession.Target(3, 4, 5, "qa", 10);
        gate.install(new VirtualGamepadSession(new VirtualGamepadSession.Backend() {
            public boolean targetStillCurrent(VirtualGamepadSession.Target current) { return current == target; }
            public VirtualGamepadSession.Device open(VirtualGamepadSession.Target t, int slot) {
                return new VirtualGamepadSession.Device() {
                    private boolean closed;
                    public boolean isBound() { return !closed; }
                    public boolean submit(VirtualGamepadReport report) { submitted.incrementAndGet(); return !closed; }
                    public void close() { closed = true; }
                };
            }
        }, () -> 100L), () -> 100L);
        assertTrue(gate.begin(target, 1000));
        assertFalse(gate.begin(target, 1001));
        assertTrue(gate.end(10, 1000));
        assertTrue(gate.begin(target, 1001));
        assertNull(gate.requests(10, 1000));
        assertEquals(0, gate.joinLocal(10, 1000));
        assertEquals(0, gate.approve(10, 1000, 9));
        assertEquals(1, gate.joinLocal(10, 1001));
        assertTrue(gate.localReport(10, 1001, report(1, 0)));
        assertFalse(gate.localReport(10, 1000, report(9000, 1)));
        assertFalse(gate.leaveLocal(10, 1000));
        assertFalse(gate.end(10, 1000));
        assertFalse(gate.end(11, 1001));
        assertTrue(gate.localReport(10, 1001, report(2, 1)));
        assertEquals(1, submitted.get());
        assertTrue(gate.end(10, 1001));
    }

    private static byte[] report(int seq, int buttons) {
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(seq).putShort((short)buttons).array();
    }
}
