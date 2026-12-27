package io.github.lengsukq.opaldesk.daemon.input;

import java.util.Arrays;

/** Bounded, source-neutral diagnostics for native contacts; no coordinates or input contents. */
final class NativeContactDiagnostics {
    private static final long LOG_INTERVAL_MS = 5_000L;

    enum Outcome {
        NO_ACCEPTED_DOWN,
        TRANSPORT_CHANGED,
        TARGET_IDENTITY_CHANGED,
        DOWN_TIME_CHANGED,
        DEVICE_CHANGED,
        SIZE_CHANGED,
        DOWN_ACCEPTED,
        DOWN_REJECTED,
        CONTINUATION_REJECTED,
        TERMINAL_ACCEPTED,
        TERMINAL_REJECTED,
        CANCEL_ACCEPTED,
        CANCEL_REJECTED,
        CANCEL_TARGET_CHANGED
    }

    private final long[] lastLog = new long[Outcome.values().length];

    NativeContactDiagnostics() { Arrays.fill(lastLog, -1L); }

    /** Same checks as the original native continuation guard, now with distinct causes. */
    static Outcome continuationRejection(boolean hasAcceptedDown, boolean nativeTransport,
            boolean sameTarget, boolean sameDownTime, boolean sameDevice, boolean sameSize) {
        if (!hasAcceptedDown) return Outcome.NO_ACCEPTED_DOWN;
        if (!nativeTransport) return Outcome.TRANSPORT_CHANGED;
        if (!sameTarget) return Outcome.TARGET_IDENTITY_CHANGED;
        if (!sameDownTime) return Outcome.DOWN_TIME_CHANGED;
        if (!sameDevice) return Outcome.DEVICE_CHANGED;
        if (!sameSize) return Outcome.SIZE_CHANGED;
        return null;
    }

    // Independent buckets prevent repetitive MOVE drops from suppressing DOWN or CANCEL evidence.
    synchronized boolean shouldLog(Outcome outcome, long nowMs) {
        int index = outcome.ordinal();
        if (lastLog[index] >= 0 && nowMs - lastLog[index] < LOG_INTERVAL_MS) return false;
        lastLog[index] = nowMs;
        return true;
    }

    void record(Outcome outcome, int windowId, int displayId, int action, boolean cancelRequested, long nowMs) {
        if (!shouldLog(outcome, nowMs)) return;
        String line = "OPALDESK_NATIVE_CONTACT wid=" + windowId + " displayId=" + displayId
                + " action=" + action + " outcome=" + outcome + " cancelRequested=" + cancelRequested;
        if (outcome == Outcome.DOWN_ACCEPTED || outcome == Outcome.TERMINAL_ACCEPTED || outcome == Outcome.CANCEL_ACCEPTED) {
            System.out.println(line);
        } else {
            System.err.println(line);
        }
    }
}
