package io.github.lengsukq.opaldesk.daemon.platform;

/** Reuse the normal IME probe; never query the platform or record editor/keyboard contents on pointer input. */
public final class RecentImeObservation {
    private static final long MAX_AGE_MS = 5_000L;
    private static volatile RecentImeObservation latest;
    private final long uptime;
    private final int clientDisplay;
    private final boolean shown;

    private RecentImeObservation(long now, int display, boolean visible) {
        uptime = now;
        clientDisplay = display;
        shown = visible;
    }

    static void remember(long now, int display, boolean visible) {
        latest = display >= 0 ? new RecentImeObservation(now, display, visible) : null;
    }

    /** IMMS client display, not necessarily the physical panel where its keyboard is rendered. */
    public static String describe(int target, long now) {
        RecentImeObservation value = latest;
        if (value == null || target < 0 || value.clientDisplay != target
                || now < value.uptime || now - value.uptime > MAX_AGE_MS) return "imeObserved=unknown";
        return "imeObserved=recent_sample serviceShown=" + value.shown + " imeClientDisplay=" + value.clientDisplay;
    }
}
