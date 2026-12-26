package io.github.lengsukq.opaldesk.daemon.sink;

import android.os.Build;
import android.os.SystemClock;
import android.view.Surface;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** One producer at a time: a static encoder need not emit an access unit even when an IDR was requested. */
public final class PhonePreviewFallback implements PhoneOutputPreview, Runnable {
    static final long FIRST_FRAME_MS = 1900, RELEASE_DEADLINE_MS = 900;
    enum Next { KEEP, WAIT, SWITCH }
    private final Surface surface;
    private final int display, width, height;
    private final BooleanSupplier allowed;
    private final EncodedPhonePreview encoded;
    private final Thread startup = new Thread(this, "OpalPhonePreviewFirstFrame");
    private volatile PhoneOutputPreview producer;
    private volatile boolean closed, seekingFirst = true;

    private PhonePreviewFallback(Surface surface, int display, int width, int height, BooleanSupplier allowed,
            EncodedPhonePreview encoded) {
        this.surface = surface;
        this.display = display;
        this.width = width;
        this.height = height;
        this.allowed = allowed;
        this.encoded = encoded;
        producer = encoded;
        startup.setDaemon(true);
    }

    /** `allowed` must check the exact display identity, geometry, output epoch and authorization, including keyguard. */
    public static PhoneOutputPreview open(Surface surface, int displayId, int width, int height,
            BooleanSupplier allowed, Supplier<PhoneOutputPreview> startEncoded) {
        if (displayId <= 0 || width <= 0 || height <= 0 || surface == null || !surface.isValid()
                || allowed == null || startEncoded == null || !allowed.getAsBoolean()) return null;
        PhoneOutputPreview first = startEncoded.get();
        if (Build.VERSION.SDK_INT < 34) return first;
        if (first == null) return PhysicalPhonePreview.start(surface, displayId, width, height, allowed);
        if (!(first instanceof EncodedPhonePreview)) return first; // Cannot prove a foreign producer is detached.
        var choice = new PhonePreviewFallback(surface, displayId, width, height, allowed, (EncodedPhonePreview) first);
        try { choice.startup.start(); return choice; }
        catch (RuntimeException | OutOfMemoryError failure) { choice.close(); return null; }
    }

    static Next choose(boolean everPresented, boolean isAlive, long elapsed) {
        if (everPresented) return Next.KEEP;
        return !isAlive || elapsed >= FIRST_FRAME_MS ? Next.SWITCH : Next.WAIT;
    }

    private boolean current() { return !closed && surface.isValid() && allowed.getAsBoolean(); }

    @Override public void run() {
        long began = SystemClock.uptimeMillis();
        try {
            while (current()) {
                Next next = choose(encoded.everPresented(), encoded.isAlive(), SystemClock.uptimeMillis() - began);
                if (next == Next.KEEP) { seekingFirst = false; return; } // Later stalls are handed to lease watchdog.
                if (next == Next.SWITCH) break;
                LockSupport.parkNanos(35_000_000L);
            }
            if (!current()) { close(); return; }
            encoded.close();
            if (!encoded.awaitSurfaceRelease(RELEASE_DEADLINE_MS) || encoded.everPresented() || !current()) {
                close(); return;
            }
            // Captures only this existing non-primary DisplayContent; no VirtualDisplay/sound/network/encoder setup.
            PhoneOutputPreview next = PhysicalPhonePreview.start(surface, display, width, height, this::current);
            if (next == null) { close(); return; }
            synchronized (this) {
                if (!closed) {
                    producer = next;
                    seekingFirst = false;
                    System.err.println("OPALDESK_PHONE_PREVIEW_SAME_DISPLAY_FALLBACK");
                    return;
                }
            }
            next.close();
        } catch (RuntimeException | LinkageError failure) { close(); }
    }

    @Override public boolean isAlive() { return !closed && (seekingFirst || producer.isAlive()); }
    @Override public boolean hasFrame() { return !closed && producer.hasFrame(); }
    @Override public void close() {
        PhoneOutputPreview lease;
        synchronized (this) { closed = true; lease = producer; }
        lease.close();
        LockSupport.unpark(startup);
    }
}
