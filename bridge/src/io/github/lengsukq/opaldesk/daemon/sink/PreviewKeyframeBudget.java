package io.github.lengsukq.opaldesk.daemon.sink;

/** Preview retries and tab hopping may not continuously request I-frames from the real receiver's encoder. */
final class PreviewKeyframeBudget {
    private static final long MIN_REQUEST_MS = 2000;
    private long next;

    synchronized boolean tryAcquire(long nowMs) {
        if (nowMs < next) return false;
        next = nowMs + MIN_REQUEST_MS;
        return true;
    }
}
