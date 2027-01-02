package io.github.lengsukq.opaldesk.daemon.platform;

import io.github.lengsukq.opaldesk.input.DisplayModeOutcome;
import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import static org.junit.Assert.*;

public class PhysicalModeVerifierTest {
    private static PhysicalModeVerifier.Sample mode(int id, String key, int w, int h, float hz) {
        return new PhysicalModeVerifier.Sample(id, key, w, h, hz);
    }
    private static final PhysicalModeVerifier.Sample OLD = mode(27, "monitor-A", 3840, 2160, 30);
    private static final PhysicalModeVerifier.Sample HD = mode(27, "monitor-A", 1920, 1080, 60);

    @Test public void oneTransientMatchingReadDoesNotConfirmTheOutput() {
        AtomicInteger reads = new AtomicInteger();
        PhysicalModeVerifier.Result r = PhysicalModeVerifier.apply(HD, 60,
                () -> reads.incrementAndGet() == 3 ? HD : OLD, () -> true, () -> {});
        assertEquals(PhysicalModeVerifier.State.NOT_OBSERVED, r.state);
        assertEquals(1, r.longestMatch);
        assertEquals(16, r.checks);
    }

    @Test public void firmwareAcknowledgesButStaysAt4k30() {
        AtomicInteger requests = new AtomicInteger(), waits = new AtomicInteger();
        PhysicalModeVerifier.Result result = PhysicalModeVerifier.apply(HD, 60, () -> OLD,
                () -> requests.incrementAndGet() == 1, waits::incrementAndGet);
        assertEquals(PhysicalModeVerifier.State.NOT_OBSERVED, result.state);
        assertSame(OLD, result.observed);
        assertEquals(16, result.checks);
        assertEquals(0, result.longestMatch);
        assertEquals(1, requests.get());
        assertEquals(15, waits.get());
    }

    @Test public void delayedPhysicalSwitchMustSettleAndTolerates5994() {
        PhysicalModeVerifier.Sample fractional = mode(27, "monitor-A", 1920, 1080, 59.94f);
        PhysicalModeVerifier.Sample[] sequence = { OLD, HD, OLD, fractional, fractional };
        AtomicInteger index = new AtomicInteger();
        assertEquals(PhysicalModeVerifier.State.CONFIRMED, PhysicalModeVerifier.apply(HD, 60,
                () -> sequence[index.getAndIncrement()], () -> true, () -> {}).state);
        assertEquals(5, index.get());
    }

    @Test public void fpsMismatchAndPrimaryNeverWrite() {
        BooleanSupplier forbidden = () -> { throw new AssertionError("Unexpected request"); };
        assertEquals(PhysicalModeVerifier.State.RATE_UNAVAILABLE,
                PhysicalModeVerifier.apply(OLD, 60, () -> OLD, forbidden, () -> {}).state);
        PhysicalModeVerifier.Sample phone = mode(0, "phone", 1080, 2400, 120);
        assertEquals(PhysicalModeVerifier.State.TARGET_LOST,
                PhysicalModeVerifier.apply(phone, 0, () -> phone, forbidden, () -> {}).state);
        assertTrue(DisplayModeOutcome.supportsRequestedRate(0, 30));
        assertTrue(DisplayModeOutcome.supportsRequestedRate(60, 59.94f));
        assertFalse(DisplayModeOutcome.supportsRequestedRate(60, 30));
    }

    @Test public void disconnectOrRecycledIdNeverConfirmsEvenIfItsModeMatches() {
        PhysicalModeVerifier.Sample newConnector = mode(27, "monitor-B", 1920, 1080, 60);
        for (PhysicalModeVerifier.Sample replacement : new PhysicalModeVerifier.Sample[]{null, newConnector,
                mode(23, "monitor-A", 1920, 1080, 60), mode(27, null, 1920, 1080, 60)}) {
            AtomicInteger reads = new AtomicInteger();
            assertEquals(PhysicalModeVerifier.State.TARGET_LOST, PhysicalModeVerifier.apply(HD, 60,
                    () -> reads.getAndIncrement() < 2 ? HD : replacement, () -> true, () -> {}).state);
        }
    }

    @Test public void rejectedBinderNeverReturnsPhysicalSuccessOrLogicalFallback() {
        assertEquals(PhysicalModeVerifier.State.REJECTED, PhysicalModeVerifier.apply(HD, 60, () -> OLD,
                () -> false, () -> { throw new AssertionError("No polling if rejected"); }).state);
        assertFalse(DisplayModeOutcome.applied(DisplayModeOutcome.UNCONFIRMED));
        assertTrue(DisplayModeOutcome.applied(DisplayModeOutcome.LOGICAL_SIZE));
        assertNotEquals(DisplayModeOutcome.PHYSICAL_CONFIRMED, DisplayModeOutcome.LOGICAL_SIZE);
    }
}
