package io.github.lengsukq.opaldesk.daemon.compositor;

import org.junit.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import static io.github.lengsukq.opaldesk.daemon.compositor.DesktopHandoff.Outcome.*;
import static org.junit.Assert.*;

public class DesktopHandoffTest {
    private final DesktopOwnership gate = new DesktopOwnership();

    @Test public void delayedCleanupSnapshotDoesNotStealTheDisplay() {
        assertTrue(gate.reserveRemote(31));
        gate.finishRemoteSetup(31);
        assertTrue(gate.reserveRemote(32));
        gate.observeTransport(31, DesktopHandoff.Transport.CLOSED);
        gate.observeCleanup(31, DesktopHandoff.Cleanup.RESOURCES);
        DesktopHandoff result = gate.awaitDesktopHandoff(32, 0);
        assertEquals(TIMEOUT, result.outcome);
        assertEquals(31, result.blockerId);
        assertTrue(result.diagnosticFields().contains("blockingTransport=closed"));
        assertTrue(result.diagnosticFields().contains("blockingCleanup=resources"));
        assertTrue(result.diagnosticFields().contains("blockingSetupPending=false"));
        assertEquals(TIMEOUT, gate.awaitDesktopHandoff(32, 0).outcome);
        gate.finishRemoteDisconnect(31);
        assertEquals(READY, gate.awaitDesktopHandoff(32, 0).outcome);
    }

    @Test public void selfCloseWakesBlockedWaiterWithoutReleasingOlderOwner() throws Exception {
        gate.reserveRemote(40);
        gate.reserveRemote(41);
        FutureTask<DesktopHandoff> wait = new FutureTask<>(() -> gate.awaitDesktopHandoff(41, 15000));
        Thread thread = new Thread(wait); thread.start();
        try {
            gate.observeTransport(41, DesktopHandoff.Transport.DRAIN_QUEUE);
            assertEquals(CURRENT_CLOSED, wait.get(2, TimeUnit.SECONDS).outcome);
            gate.finishRemoteDisconnect(41);
            gate.finishRemoteSetup(41);
            assertFalse(gate.mayLaunchPhysical());
        } finally { thread.interrupt(); thread.join(1000); }
    }

    @Test public void newestDesktopWinsButStillWaitsForPreviousTeardown() {
        gate.reserveRemote(50); gate.reserveRemote(51); gate.reserveRemote(52);
        DesktopHandoff intermediate = gate.awaitDesktopHandoff(51, 0);
        assertEquals(SUPERSEDED, intermediate.outcome);
        assertEquals(52, intermediate.blockerId);
        assertEquals(50, gate.awaitDesktopHandoff(52, 0).blockerId);
        gate.finishRemoteDisconnect(50);
        assertTrue(gate.awaitDesktopHandoff(52, 0).diagnosticFields().contains("blockingSetupPending=true"));
        gate.finishRemoteSetup(50);
        assertEquals(51, gate.awaitDesktopHandoff(52, 0).blockerId);
        gate.finishRemoteSetup(51); gate.finishRemoteDisconnect(51);
        assertEquals(READY, gate.awaitDesktopHandoff(52, 100).outcome);
    }

    @Test public void interruptionIsNotTimeoutAndPreservesInterrupt() throws Exception {
        gate.reserveRemote(60); gate.reserveRemote(61);
        FutureTask<Boolean> wait = new FutureTask<>(() -> {
            Thread.currentThread().interrupt();
            return gate.awaitDesktopHandoff(61, 15000).outcome == INTERRUPTED && Thread.currentThread().isInterrupted();
        });
        Thread thread = new Thread(wait); thread.start();
        assertTrue(wait.get(2, TimeUnit.SECONDS));
    }

    @Test public void processCleanupIsDistinctAndStandaloneDoesNotBlockDesktop() throws Exception {
        gate.reserveRemote(70, false); gate.reserveRemote(71);
        assertEquals(READY, gate.awaitDesktopHandoff(71, 0).outcome);
        assertEquals(CURRENT_CLOSED, gate.awaitDesktopHandoff(999, 0).outcome);
        CountDownLatch running = new CountDownLatch(1), release = new CountDownLatch(1);
        FutureTask<Boolean> cleaning = new FutureTask<>(() -> gate.cleanupDeadHelper(() -> {
            running.countDown();
            try { release.await(3, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        Thread thread = new Thread(cleaning); thread.start();
        try {
            assertTrue(running.await(2, TimeUnit.SECONDS));
            assertEquals(PROCESS_CLEANUP, gate.awaitDesktopHandoff(71, 1000).outcome);
        } finally { release.countDown(); assertTrue(cleaning.get(2, TimeUnit.SECONDS)); }
    }
}
