package io.github.lengsukq.opaldesk.daemon.audio;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** In-memory counts only; never retains sound, app identifiers or transport addresses. */
final class AacPipelineDiagnostics {
    private static final long REPORT_INTERVAL_MS = 5_000L;
    private final boolean split;
    private long nextReportMs;
    private long reads;
    private long suppressed;
    private long encoderInputs;
    private final AtomicLong framesOffered = new AtomicLong();

    AacPipelineDiagnostics(boolean split, long nowMs) {
        this.split = split;
        this.nextReportMs = nowMs + REPORT_INTERVAL_MS;
    }

    void recordRead() { reads++; }
    void recordSuppressed() { suppressed++; }
    void recordEncoderInput() { encoderInputs++; }
    void recordFrameOffered() { framesOffered.incrementAndGet(); }

    void poll(long nowMs) {
        if (nowMs >= nextReportMs) poll(nowMs, System.out::println);
    }

    // One capture worker owns the interval counters; only the drain worker shares framesOffered.
    void poll(long nowMs, Consumer<String> log) {
        if (nowMs < nextReportMs) return;
        nextReportMs = nowMs + REPORT_INTERVAL_MS;
        log.accept("OPALDESK_AUDIO_AAC_PIPELINE split=" + split
                + " reads=" + reads + " dtx=" + suppressed
                + " fed=" + encoderInputs + " offered=" + framesOffered.getAndSet(0));
        reads = 0;
        suppressed = 0;
        encoderInputs = 0;
    }
}
