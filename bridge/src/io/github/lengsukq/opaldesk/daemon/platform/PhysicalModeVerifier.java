package io.github.lengsukq.opaldesk.daemon.platform;

import io.github.lengsukq.opaldesk.input.DisplayModeOutcome;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** A preferred mode is only a vote. Verify the active physical mode, not a logical viewport. */
final class PhysicalModeVerifier {
    private static final int SAMPLES = 16;
    private static final int STABLE_SAMPLES = 2;

    enum State { CONFIRMED, REJECTED, RATE_UNAVAILABLE, TARGET_LOST, NOT_OBSERVED }

    static final class Sample {
        final int displayId, width, height;
        final String identity; // Used only for equality; never printed.
        final float hz;

        Sample(int displayId, String identity, int width, int height, float hz) {
            this.displayId = displayId;
            this.identity = identity;
            this.width = width;
            this.height = height;
            this.hz = hz;
        }

        boolean sameTarget(Sample other) {
            return displayId > 0 && identity != null && !identity.isEmpty() && other != null
                    && displayId == other.displayId && identity.equals(other.identity);
        }

        boolean sameMode(Sample other) {
            return width == other.width && height == other.height && DisplayModeOutcome.supportsRequestedRate(hz, other.hz);
        }

        String modeLabel() { return width + "x" + height + "@" + hz; }
    }

    static final class Result {
        final State state;
        final Sample observed;
        final int checks, longestMatch;

        Result(State state, Sample observed) {
            this(state, observed, 0, 0);
        }

        Result(State state, Sample observed, int checks, int longestMatch) {
            this.state = state;
            this.observed = observed;
            this.checks = checks;
            this.longestMatch = longestMatch;
        }
    }

    static Result apply(Sample target, float requestedHz, Supplier<Sample> readActive, BooleanSupplier request, Runnable waitForUpdate) {
        if (!DisplayModeOutcome.supportsRequestedRate(requestedHz, target.hz)) return new Result(State.RATE_UNAVAILABLE, null);
        Sample active = readActive.get();
        if (!target.sameTarget(active)) return new Result(State.TARGET_LOST, null);
        if (!request.getAsBoolean()) return new Result(State.REJECTED, active);
        int matches = 0, longestMatch = 0;
        for (int i = 0; i < SAMPLES; i++) {
            if (i > 0) waitForUpdate.run();
            active = readActive.get();
            if (!target.sameTarget(active)) return new Result(State.TARGET_LOST, null, i + 1, longestMatch);
            matches = target.sameMode(active) ? matches + 1 : 0;
            longestMatch = Math.max(matches, longestMatch);
            if (matches >= STABLE_SAMPLES) return new Result(State.CONFIRMED, active, i + 1, longestMatch);
        }
        return new Result(State.NOT_OBSERVED, active, SAMPLES, longestMatch);
    }

    private PhysicalModeVerifier() {}
}
