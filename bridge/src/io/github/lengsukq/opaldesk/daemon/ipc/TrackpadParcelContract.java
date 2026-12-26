package io.github.lengsukq.opaldesk.daemon.ipc;

/** Optional suffix of TX_INJECT_REMOTE_TRACKPAD; unscoped legacy events cannot declare focus loss. */
final class TrackpadParcelContract {
    static final int TARGET_BYTES = Integer.BYTES + Long.BYTES;
    static final int SCOPED_BYTES = TARGET_BYTES + Long.BYTES;
    static final int FOCUS_BYTES = SCOPED_BYTES + Integer.BYTES;
    private TrackpadParcelContract() {}

    static boolean validSize(int bytes) {
        return bytes == 0 || bytes == TARGET_BYTES || bytes == SCOPED_BYTES || bytes == FOCUS_BYTES;
    }

    static boolean validScope(int bytes, long owner, int lost) {
        if (!validSize(bytes) || (lost != 0 && lost != 1)) return false;
        if (bytes < SCOPED_BYTES) return owner == 0L && lost == 0;
        return owner != 0L && owner != Long.MIN_VALUE && (bytes == FOCUS_BYTES || lost == 0);
    }
}
