package io.github.lengsukq.opaldesk.daemon.compositor;

import java.util.Locale;

/** An immutable admission observation. Only numeric IDs, monotonic durations and fixed codes may be logged. */
public final class DesktopHandoff {
    public enum Outcome {
        READY(""), TIMEOUT("desktop_handoff_timeout"), SUPERSEDED("desktop_handoff_superseded"),
        CURRENT_CLOSED("desktop_handoff_current_closed"), PROCESS_CLEANUP("desktop_handoff_process_cleanup"),
        INTERRUPTED("desktop_handoff_interrupted");

        private final String code;
        Outcome(String code) { this.code = code; }
        public String closeCode() { return code; }
    }

    /** Transport shutdown may overlap resource cleanup. Do not put them on a single timeline. */
    public enum Transport { OPEN, DRAIN_QUEUE, CLOSE_UDP, CLOSE_STREAM, CLOSED }
    public enum Cleanup { NONE, DISPATCH, INPUT, DEVICES, HOST_STATE, RESOURCES, GLOBAL_STATE, FINISHED }

    public final Outcome outcome;
    public final long waitedMs;
    public final int blockerId;
    private final Transport transport;
    private final Cleanup cleanup;
    private final boolean setupPending;
    private final long transportStageMs;
    private final long cleanupStageMs;

    DesktopHandoff(Outcome outcome, long waitedMs, int blockerId, Transport transport, Cleanup cleanup,
                   boolean setupPending, long transportStageMs, long cleanupStageMs) {
        this.outcome = outcome;
        this.waitedMs = waitedMs;
        this.blockerId = blockerId;
        this.transport = transport;
        this.cleanup = cleanup;
        this.setupPending = setupPending;
        this.transportStageMs = transportStageMs;
        this.cleanupStageMs = cleanupStageMs;
    }

    public String diagnosticFields() {
        String wait = " handoffWaitMs=" + waitedMs;
        if (blockerId < 0) return wait;
        return wait + " blockingSid=" + blockerId + " blockingTransport=" + transport.name().toLowerCase(Locale.ROOT)
                + " transportStageMs=" + transportStageMs + " blockingCleanup=" + cleanup.name().toLowerCase(Locale.ROOT)
                + " cleanupStageMs=" + cleanupStageMs + " blockingSetupPending=" + setupPending;
    }
}
