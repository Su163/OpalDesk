package io.github.lengsukq.opaldesk.daemon.sink;

import java.util.Arrays;

/** A lost GOP is not a codec change. Old codec callbacks and pre-recovery output are never touchable. */
final class PreviewDecodeBoundary {
    private byte[] config;
    private long serial;
    private long epoch = -1, minimumPts = Long.MAX_VALUE;

    boolean acceptsConfig(byte[] next) { return Arrays.equals(config, next); }

    synchronized long startCodec(byte[] next) {
        config = next;
        epoch = -1;
        minimumPts = Long.MAX_VALUE;
        return ++serial;
    }

    synchronized void startGop(long nextEpoch, long keyPts) {
        if (epoch == nextEpoch) return;
        epoch = nextEpoch;
        minimumPts = keyPts;
    }

    synchronized boolean hasGop(long currentEpoch) { return currentEpoch == epoch; }
    synchronized long minimumPts(long currentEpoch) { return currentEpoch == epoch ? minimumPts : Long.MAX_VALUE; }
    synchronized boolean mayPresent(long callbackSerial, long currentEpoch, long pts) {
        return callbackSerial == serial && currentEpoch == epoch && pts >= minimumPts;
    }
}
