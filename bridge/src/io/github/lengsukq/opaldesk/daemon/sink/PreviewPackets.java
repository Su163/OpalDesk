package io.github.lengsukq.opaldesk.daemon.sink;

import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Single encoder producer / single optional decoder. Never retain a network-owned buffer. */
final class PreviewPackets {
    private static final int CAPACITY = 5;
    static final int MAX_FRAME_BYTES = 2 * 1024 * 1024;
    static final int MAX_CSD_BYTES = 64 * 1024;

    static final class Frame {
        byte[] data = new byte[0];
        byte[] config;
        int size;
        boolean key;
        long pts, epoch;
    }

    private final ConcurrentLinkedQueue<Frame> free = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Frame> queued = new ConcurrentLinkedQueue<>();
    private byte[] config;
    private boolean waitKey = true;
    private volatile long epoch;

    PreviewPackets() {
        for (int index = 0; index < CAPACITY; index++) free.offer(new Frame());
    }

    /** Only called by the encoder's drain thread. A skipped reference requires a fresh random-access frame. */
    boolean offer(byte[] source, int length, byte[] csd, boolean key, long pts) {
        if (source == null || length <= 0 || length > source.length || length > MAX_FRAME_BYTES
                || csd == null || csd.length == 0 || csd.length > MAX_CSD_BYTES) {
            loseSync();
            return false;
        }
        if (csd != config && !Arrays.equals(csd, config)) loseSync();
        // Encoder CSD arrays are immutable snapshots; packets are copied before handing the original to the network.
        config = csd;
        if (waitKey && !key) return false;
        Frame packet = free.poll();
        if (packet == null) {
            loseSync();
            if (!key || (packet = free.poll()) == null) return false;
        }
        if (packet.data.length < length) packet.data = new byte[length];
        System.arraycopy(source, 0, packet.data, 0, length);
        packet.config = config;
        packet.key = key;
        packet.size = length;
        packet.pts = pts;
        packet.epoch = epoch;
        queued.offer(packet);
        waitKey = false;
        return true;
    }

    private void loseSync() {
        if (waitKey) return;
        epoch++;
        waitKey = true;
        Frame discarded;
        while ((discarded = queued.poll()) != null) recycle(discarded);
    }

    Frame poll() { return queued.poll(); }
    void recycle(Frame packet) { free.offer(packet); }
    long epoch() { return epoch; }
}
