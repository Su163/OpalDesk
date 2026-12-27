package io.github.lengsukq.opaldesk.daemon.platform;

import android.view.Display;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** One blackout's advisory broadcast evidence. Owned by the helper's screenTransitionLock.
 * Observation workers can only mark the particular dispatch whose evidence they captured.
 */
final class HostScreenBroadcastReconciler {
    private static final long MAX_HINT_AGE_MS = 5000L;
    private static final long LOG_INTERVAL_MS = 1000L;
    private long startedUptime = -1L;
    private long nextLogUptime;
    private long nextDetailLogUptime;
    private AtomicBoolean committedOffSeen = new AtomicBoolean();

    void beginBlackout(long now) {
        startedUptime = now;
    }

    boolean isCurrent(long received, long now) {
        return startedUptime >= 0 && received > startedUptime && received <= now && now - received <= MAX_HINT_AGE_MS;
    }

    void resetObservation() {
        committedOffSeen = new AtomicBoolean();
    }

    Supplier<String> observationProbe(Object displayManager, boolean logicalOff) {
        AtomicBoolean observed = committedOffSeen;
        return () -> {
            LogicalHostDisplayPower.Snapshot sample = LogicalHostDisplayPower.readSnapshot(displayManager);
            if (logicalOff && sample.committed(Display.STATE_OFF)) observed.set(true);
            return sample.describe();
        };
    }

    boolean reconcileLogical(Object displayManager, long now) {
        LogicalHostDisplayPower.Snapshot state = LogicalHostDisplayPower.readSnapshot(displayManager);
        LogicalHostDisplayPower.BroadcastReconciliation result = LogicalHostDisplayPower.reconcileBroadcast(
                displayManager, state, committedOffSeen.get());
        if (result == LogicalHostDisplayPower.BroadcastReconciliation.OFF_OBSERVED) committedOffSeen.set(true);
        if (now >= nextDetailLogUptime) {
            nextDetailLogUptime = now + LOG_INTERVAL_MS;
            System.out.println("OPALDESK_HOST_DISPLAY_BROADCAST_STATE " + state.describe() + " result=" + result);
        }
        return result == LogicalHostDisplayPower.BroadcastReconciliation.RECONCILED;
    }

    void report(long now, boolean userPresent, String result) {
        if (!"reconciled".equals(result) && now < nextLogUptime) return;
        nextLogUptime = now + LOG_INTERVAL_MS;
        System.out.println("OPALDESK_HOST_SCREEN_BROADCAST source="
                + (userPresent ? "user_present" : "screen_on") + " result=" + result);
    }
}
