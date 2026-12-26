package io.github.lengsukq.opaldesk.daemon.sink;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.SystemClock;
import android.view.Surface;

import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

/** Bounded, hardware-buffer-only preview for physical outputs without an encoder. API capability gated. */
public final class PhysicalPhonePreview implements PhoneOutputPreview, Runnable {
    private static final int PREVIEW_FPS = 15;
    private static final long FRAME_PERIOD_NS = 1_000_000_000L / PREVIEW_FPS;
    private final PhysicalDisplayCapture capture;
    private final Surface surface;
    private final BooleanSupplier allowed;
    private final Thread worker = new Thread(this, "OpalPhysicalPreview");
    private final RectF destination = new RectF();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private volatile boolean active = true;
    private volatile boolean presented;
    private volatile long presentedAt;

    private PhysicalPhonePreview(PhysicalDisplayCapture capture, Surface surface, BooleanSupplier allowed) {
        this.capture = capture;
        this.surface = surface;
        this.allowed = allowed;
        worker.setDaemon(true);
    }

    /** Owner must revalidate display id + unique id, geometry, epoch, lock state and foreground permission. */
    public static PhoneOutputPreview start(Surface surface, int displayId, int width, int height, BooleanSupplier allowed) {
        if (Build.VERSION.SDK_INT < 34 || displayId <= 0 || surface == null || allowed == null ||
                !surface.isValid() || !allowed.getAsBoolean()) return null;
        try {
            var preview = new PhysicalPhonePreview(new PhysicalDisplayCapture(displayId, width, height), surface, allowed);
            preview.worker.start();
            return preview;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            System.err.println("OPALDESK_PHONE_PREVIEW_CAPTURE_UNAVAILABLE " + failure.getClass().getSimpleName());
            return null;
        }
    }

    @Override public void run() {
        try {
            while (active && surface.isValid() && allowed.getAsBoolean()) {
                long start = SystemClock.elapsedRealtimeNanos();
                Bitmap bitmap = capture.next();
                if (bitmap == null) break;
                try {
                    if (!allowed.getAsBoolean() || !present(bitmap)) break;
                } finally { bitmap.recycle(); }
                long span = SystemClock.elapsedRealtimeNanos() - start;
                if (span < FRAME_PERIOD_NS) LockSupport.parkNanos(FRAME_PERIOD_NS - span);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            System.err.println("OPALDESK_PHONE_PREVIEW_CAPTURE_STOP " + failure.getClass().getSimpleName());
        } finally { close(); }
    }

    private boolean present(Bitmap bitmap) {
        if (!active || !surface.isValid()) return false;
        // Acquiring the GPU buffer can block during Surface teardown; never hold a session/control lock.
        Canvas canvas = surface.lockHardwareCanvas();
        boolean permitted = false;
        try {
            permitted = allowed.getAsBoolean();
        } finally {
            synchronized (this) {
                try {
                    canvas.drawColor(Color.BLACK);
                    if (active && permitted) {
                        fit(bitmap.getWidth(), bitmap.getHeight(), canvas.getWidth(), canvas.getHeight());
                        canvas.drawBitmap(bitmap, null, destination, paint);
                    }
                } finally { surface.unlockCanvasAndPost(canvas); }
                presentedAt = SystemClock.uptimeMillis();
                presented = active && permitted;
            }
        }
        return presented;
    }

    private void fit(int w, int h, int hostWidth, int hostHeight) {
        float scale = Math.min(hostWidth / (float) w, hostHeight / (float) h);
        float x = (hostWidth - w * scale) * 0.5f, y = (hostHeight - h * scale) * 0.5f;
        destination.set(x, y, hostWidth - x, hostHeight - y);
    }

    @Override public boolean isAlive() { return active; }
    @Override public boolean hasFrame() {
        return active && presented && SystemClock.uptimeMillis() - presentedAt <= 500L;
    }
    @Override public synchronized void close() {
        active = false;
        presented = false;
        LockSupport.unpark(worker);
    }
}
