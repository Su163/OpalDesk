package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class DesktopTrackpadOwnerTest {
    @Test public void sameDisplayCannotReplayInputIntoAnotherRendererOrSession() {
        DesktopOwnership gate = new DesktopOwnership();
        AtomicInteger calls = new AtomicInteger();
        int display = 34;
        Object renderer = new Object();
        assertTrue(gate.reserveRemote(10, true));
        assertTrue(gate.expectRemoteDisplay(10, display));
        long first = gate.acquireRemoteRenderer(renderer, display);
        assertFalse(DesktopTrackpadOwner.withRenderer(gate, display, first, -first, () -> calls.incrementAndGet() > 0));
        assertTrue(gate.rendererReady(renderer, first, display));
        assertTrue(DesktopTrackpadOwner.withRenderer(gate, display, first, -first, () -> calls.incrementAndGet() > 0));
        assertTrue(gate.releaseConfirmed(renderer, first, () -> {}));
        gate.finishRemoteDisconnect(10);
        assertTrue(gate.reserveRemote(11, true));
        assertTrue(gate.expectRemoteDisplay(11, display));
        Object secondRenderer = new Object();
        long next = gate.acquireRemoteRenderer(secondRenderer, display);
        assertTrue(gate.rendererReady(secondRenderer, next, display));
        assertNotEquals(first, next);
        for (long wrong : new long[]{-first, first, 0L, Long.MIN_VALUE}) {
            assertFalse(DesktopTrackpadOwner.withRenderer(gate, display, next, wrong, () -> calls.incrementAndGet() > 0));
        }
        assertFalse(DesktopTrackpadOwner.withRenderer(gate, display + 1, next, -next, () -> calls.incrementAndGet() > 0));
        assertTrue(DesktopTrackpadOwner.withRenderer(gate, display, next, -next, () -> calls.incrementAndGet() > 0));
        assertEquals(2, calls.get());
    }
}
