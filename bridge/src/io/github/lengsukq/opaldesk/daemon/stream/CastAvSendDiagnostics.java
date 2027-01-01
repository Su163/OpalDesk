package io.github.lengsukq.opaldesk.daemon.stream;

/**
 * Passive outbound dispatch observations (lease-managed dispatch can discard a frame).
 * Wire PTS are source encoder timestamps, not receiver playback
 * timestamps. No clock-offset or A/V playout estimate is inferred from them.
 * Owned exclusively by the sender thread.
 */
final class CastAvSendDiagnostics {
    static final long INTERVAL_MS = 15_000L;
    private final int castSeq;
    private long lastSampleMs = Long.MIN_VALUE;
    private long videoPts = -1, audioPts = -1;
    private String videoTransport = "none", audioTransport = "none";
    private int codecId;

    CastAvSendDiagnostics(int castSeq) {
        this.castSeq = castSeq;
    }

    void observe(ClientSession.QueuedFrame frame, String route) {
        if (frame.type == OpalCastProtocol.TYPE_VIDEO_CONFIG && frame.payloadLength > 0) {
            codecId = frame.payload[0] & 0xff;
            videoPts = -1;
        } else if (frame.isVideo) {
            videoPts = frame.timestampUs;
            videoTransport = route;
        } else if (frame.isAudio) {
            audioPts = frame.timestampUs;
            audioTransport = route;
        }
    }

    boolean due(long nowMs) {
        return (videoPts >= 0 || audioPts >= 0)
                && (lastSampleMs == Long.MIN_VALUE || nowMs - lastSampleMs >= INTERVAL_MS);
    }

    String sample(long nowMs, int videoQueued, int audioQueued, long videoDrops, long audioDrops) {
        lastSampleMs = nowMs;
        return "OPALDESK_DISPLAY_DIAG avSync role=sender castSeq=" + castSeq
                + " codecId=" + codecId + " videoRoute=" + videoTransport + " audioRoute=" + audioTransport
                + " clock=source_encoder_pts_us dispatchedVideoPtsUs=" + videoPts + " dispatchedAudioPtsUs=" + audioPts
                + " senderNanoTimeMs=" + nowMs + " vQueue=" + videoQueued + " aQueue=" + audioQueued
                + " vDropsTotal=" + videoDrops + " aDropsTotal=" + audioDrops;
    }
}
