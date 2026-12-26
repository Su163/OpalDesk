package io.github.lengsukq.opaldesk.daemon.sink;

/** Idle encoder ≠ stale picture. Interactivity stops when a new AU is waiting too long for display. */
final class PreviewFreshness {
    private static final long UNSET = Long.MIN_VALUE, MAX_LAG_MS = 500;
    private long latest = UNSET, displayed = UNSET, pendingSince = UNSET, farBehindSince = UNSET;

    synchronized void offered(long pts, long now) {
        latest = pts;
        update(now, false);
    }

    synchronized void presented(long pts, long now) {
        boolean advanced = displayed == UNSET || pts > displayed;
        if (advanced) displayed = pts;
        update(now, advanced);
    }

    private void update(long now, boolean advanced) {
        if (displayed == UNSET || latest <= displayed) {
            pendingSince = farBehindSince = UNSET;
            return;
        }
        if (pendingSince == UNSET || advanced) pendingSince = now;
        if (latest - displayed <= MAX_LAG_MS * 1000L) farBehindSince = UNSET;
        else if (farBehindSince == UNSET) farBehindSince = now;
    }

    synchronized boolean current(long now) {
        return displayed != UNSET && withinBudget(pendingSince, now) && withinBudget(farBehindSince, now);
    }

    private static boolean withinBudget(long since, long now) { return since == UNSET || now - since <= MAX_LAG_MS; }
}
