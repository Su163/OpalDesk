package io.github.lengsukq.opaldesk.daemon.sink;

import android.os.SystemClock;
import android.view.Surface;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

/** Playback lease for exactly one encoder generation. Capture and input grants are checked by the caller. */
final class EncodedPhonePreview implements PhoneOutputPreview, Runnable {
    private final AtomicReference<EncodedPhonePreview> owner;
    private final PreviewDecodeBoundary boundary = new PreviewDecodeBoundary();
    private final CountDownLatch released = new CountDownLatch(1);
    private volatile boolean surfaceReleased;
    private final PreviewFreshness freshness = new PreviewFreshness();
    private final PreviewPackets frames = new PreviewPackets();
    private final Thread worker = new Thread(this, "OpalPhonePreviewDecode");
    private final VideoCodec kind;
    private final int width, height;
    private final Surface surface;
    private final BooleanSupplier allowed, requestKeyframe;
    private volatile boolean active = true;
    private volatile long visibleEpoch = -1;

    private EncodedPhonePreview(AtomicReference<EncodedPhonePreview> owner, VideoCodec kind, int width,
            int height, Surface surface, BooleanSupplier allowed, BooleanSupplier requestKeyframe) {
        this.owner = owner;
        this.kind = kind;
        this.width = width;
        this.height = height;
        this.surface = surface;
        this.allowed = allowed;
        this.requestKeyframe = requestKeyframe;
        worker.setDaemon(true);
    }

    static PhoneOutputPreview start(AtomicReference<EncodedPhonePreview> owner, VideoCodec kind, int width,
            int height, Surface surface, BooleanSupplier allowed, BooleanSupplier requestKeyframe) {
        if (surface == null || !surface.isValid() || width <= 0 || height <= 0 || !allowed.getAsBoolean()) return null;
        var preview = new EncodedPhonePreview(owner, kind, width, height, surface, allowed, requestKeyframe);
        if (!owner.compareAndSet(null, preview)) return null;
        try {
            preview.worker.start();
            return preview;
        } catch (RuntimeException | OutOfMemoryError failure) {
            preview.close();
            return null;
        }
    }

    // No decoder, Binder, Surface or permission call on the shared encoder's drain thread.
    void offer(byte[] data, int length, byte[] csd, boolean key, long pts) {
        if (!active) return;
        try {
            if (frames.offer(data, length, csd, key, pts)) {
                freshness.offered(pts, SystemClock.uptimeMillis());
                LockSupport.unpark(worker);
            }
        } catch (RuntimeException | OutOfMemoryError failure) {
            // Never report a failure from the optional preview as a transport/encoder failure.
            invalidate();
        }
    }

    @Override public void run() {
        PhonePreviewDecoder decoder = null;
        PreviewPackets.Frame pending = null;
        long requestedEpoch = -1, nextScopeCheckMs = 0, nextKeyAttemptMs = 0;
        try {
            while (active && surface.isValid()) {
                long nowMs = SystemClock.uptimeMillis();
                if (nowMs >= nextScopeCheckMs) {
                    if (!allowed.getAsBoolean()) break;
                    nextScopeCheckMs = nowMs + 250L;
                }
                long epoch = frames.epoch();
                if (requestedEpoch != epoch && !boundary.hasGop(epoch) && nowMs >= nextKeyAttemptMs) {
                    if (requestKeyframe.getAsBoolean()) requestedEpoch = epoch;
                    nextKeyAttemptMs = nowMs + 250L;
                }
                if (pending == null) pending = frames.poll();
                if (pending != null && pending.epoch == frames.epoch()
                        && (decoder == null || !boundary.acceptsConfig(pending.config))) {
                    if (!allowed.getAsBoolean()) break;
                    long serial = boundary.startCodec(pending.config);
                    if (decoder != null && !decoder.releaseSurface()) throw new IOException("decoder_surface_release_unconfirmed");
                    decoder = PhonePreviewDecoder.open(kind, width, height, surface, pending.config,
                            pts -> frameReachedSurface(serial, pts));
                }
                // Opening a codec can take 100ms+. Drop stale units but retain the warm decoder for the next IDR.
                if (pending != null && pending.epoch != frames.epoch()) {
                    frames.recycle(pending);
                    pending = null;
                    continue;
                }
                boolean fed = pending != null && decoder.feed(pending);
                if (fed) boundary.startGop(pending.epoch, pending.pts);
                if (fed) {
                    frames.recycle(pending);
                    pending = null;
                }
                long now = System.nanoTime();
                long outputEpoch = frames.epoch();
                if (decoder != null && decoder.displayDue(now, boundary.minimumPts(outputEpoch))) {
                    // Do not hold the preview monitor while calling the session/authority owner.
                    if (!allowed.getAsBoolean()) break;
                    synchronized (this) {
                        if (active && frames.epoch() == outputEpoch) decoder.render(now);
                    }
                }
                if (!fed) LockSupport.parkNanos(decoder == null ? 80_000_000L : 8_000_000L);
            }
        } catch (IOException | RuntimeException | LinkageError failure) {
            String reason = failure instanceof IOException ? failure.getMessage() : failure.getClass().getSimpleName();
            System.err.println("OPALDESK_PHONE_PREVIEW_DECODE_UNAVAILABLE reason=" + reason);
        } finally {
            invalidate();
            try { surfaceReleased = decoder == null || decoder.releaseSurface(); }
            finally { released.countDown(); }
        }
    }

    boolean everPresented() { return visibleEpoch >= 0; }
    boolean awaitSurfaceRelease(long millis) {
        try { return released.await(millis, TimeUnit.MILLISECONDS) && surfaceReleased; }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
    }

    private void frameReachedSurface(long serial, long pts) {
        long epoch = frames.epoch();
        if (active && boundary.mayPresent(serial, epoch, pts)) {
            if (visibleEpoch < 0) System.err.println("OPALDESK_PHONE_PREVIEW_DECODER_FIRST_FRAME");
            freshness.presented(pts, SystemClock.uptimeMillis());
            visibleEpoch = epoch;
        }
    }

    @Override public boolean isAlive() { return active; }
    @Override public boolean hasFrame() {
        return active && visibleEpoch == frames.epoch() && freshness.current(SystemClock.uptimeMillis());
    }
    @Override public synchronized void close() { invalidate(); }
    void invalidate() {
        active = false;
        owner.compareAndSet(this, null);
        LockSupport.unpark(worker);
    }
}
