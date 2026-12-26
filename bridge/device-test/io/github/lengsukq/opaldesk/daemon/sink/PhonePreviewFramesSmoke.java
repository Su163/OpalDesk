package io.github.lengsukq.opaldesk.daemon.sink;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Explicit opt-in shell test for a disposable emulator. Only its synthetic displays and test package are used. */
public final class PhonePreviewFramesSmoke {
    private static final int WIDTH = 480, HEIGHT = 320;

    public static void main(String[] args) throws Exception {
        if (!"goldfish".equals(android.os.Build.HARDWARE) && !android.os.Build.HARDWARE.contains("ranchu")) {
            throw new IllegalStateException("Disposable emulator required");
        }
        Looper.prepareMainLooper();
        AndroidServices services = AndroidServices.createForDaemon();
        Context ctx = services.context;
        Handler main = new Handler(Looper.getMainLooper());
        ImageReader source = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 3);
        source.setOnImageAvailableListener(r -> {
            try (Image ignored = r.acquireLatestImage()) { }
        }, main);
        VirtualDisplay vd = services.displayManager.createVirtualDisplay("OpalPreview-TEST-3x2",
                WIDTH, HEIGHT, 160, source.getSurface(), DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                        | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                        | (1<<8) | (1<<10) | (1<<14) | (1<<16)); // destroy fixture on removal, trusted, own focus, do not steal top focus
        if (vd == null || vd.getDisplay().getDisplayId() <= 0) throw new IllegalStateException("No test display");
        main.postDelayed(() -> new Thread(() -> {
            int status = 1;
            try { run(vd); vd.release(); EncodedPhonePreviewSmoke.run(services.displayManager, main); status = 0; }
            catch (Throwable failure) { failure.printStackTrace(); }
            final int result = status;
            main.post(() -> {
                try { vd.release(); source.close(); }
                finally { System.exit(result); }
            });
        }).start(), 800L);
        Looper.loop();
    }

    static void showFixture(int id, boolean secure) throws Exception { showFixture(id, secure, false); }

    static void showFixture(int id, boolean secure, boolean animate) throws Exception {
        String component = "io.github.lengsukq.opaldesk.qa.phonepreview/.PatternActivity";
        if (id <= 0) throw new AssertionError("No independent test display");
        Process p = new ProcessBuilder("/system/bin/am","start","--display",String.valueOf(id),
                "-f","0x20000000","-n",component,"--ez","secure",String.valueOf(secure),
                "--ez","animate",String.valueOf(animate)).redirectErrorStream(true).start();
        if (!p.waitFor(5,java.util.concurrent.TimeUnit.SECONDS) || p.exitValue()!=0) throw new AssertionError("Fixture launch failed");
    }

    private static void run(VirtualDisplay vd) throws Exception {
        int id = vd.getDisplay().getDisplayId();
        showFixture(id, false);
        verifyStaticFallback(id);
        AtomicBoolean allowed = new AtomicBoolean(true);
        try (ImageReader output = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 3)) {
            if (PhysicalPhonePreview.start(output.getSurface(), 0, WIDTH, HEIGHT, allowed::get) != null) {
                throw new AssertionError("Accepted primary output");
            }
            try (PhoneOutputPreview lease = PhysicalPhonePreview.start(output.getSurface(), id,
                    WIDTH, HEIGHT, allowed::get)) {
                if (lease == null) throw new AssertionError("WMS specified-display capture unavailable");
                awaitPattern(output, lease, true);
                System.out.println("PASS non-default 480x320: left green / right magenta, actual local Surface");
                // A real secure window must not be copied. A closed lease (explicit rejection) is also correct.
                showFixture(id, true);
                SystemClock.sleep(500);
                try (Image stale = output.acquireLatestImage()) { }
                if (lease.isAlive()) awaitPattern(output, lease, false);
                System.out.println("PASS secure window not reproduced on output");
                allowed.set(false);
                long stopBy = SystemClock.uptimeMillis() + 3000;
                while (lease.isAlive() && SystemClock.uptimeMillis() < stopBy) {
                    try (Image unused = output.acquireLatestImage()) { }
                    SystemClock.sleep(15);
                }
                if (lease.isAlive() || lease.hasFrame()) throw new AssertionError("Revocation failed");
                System.out.println("PASS source revocation; display 0 rejected");
            }
        }
    }

    private static void verifyStaticFallback(int id) throws Exception {
        // A lease to an unchanged screen can receive zero AUs indefinitely. No debug input or Display0 capture.
        try (ImageReader output = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 3)) {
            var encoderOwner = new AtomicReference<EncodedPhonePreview>();
            try (PhoneOutputPreview lease = PhonePreviewFallback.open(output.getSurface(), id, WIDTH, HEIGHT,
                    () -> true, () -> EncodedPhonePreview.start(encoderOwner, VideoCodec.H264, WIDTH, HEIGHT,
                            output.getSurface(), () -> true, () -> true))) {
                if (lease == null || lease.hasFrame()) throw new AssertionError("Unseen static image reported ready");
                awaitPattern(output, lease, true);
                if (encoderOwner.get()!=null) throw new AssertionError("Fallback overlapped the encoded lease");
                System.out.println("PASS no AU: expired decoder lease detached, same display paints verified 3:2 pixels");
            }
        }
    }

    private static void awaitPattern(ImageReader output, PhoneOutputPreview preview, boolean visible) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 5000;
        int seen = 0;
        int left = 0, right = 0;
        while (SystemClock.uptimeMillis() < deadline) {
            try (Image image = output.acquireLatestImage()) {
                if (image != null) {
                    left = sample(image, WIDTH / 4, HEIGHT / 2);
                    right = sample(image, WIDTH * 3 / 4, HEIGHT / 2);
                    boolean pattern = Color.green(left) > 170 && Color.red(left) < 70 &&
                            Color.red(right) > 170 && Color.blue(right) > 170 && Color.green(right) < 70;
                    seen++;
                    if (visible == pattern && preview.hasFrame()) return;
                }
            }
            if (!preview.isAlive()) {
                if (!visible) return;
                throw new AssertionError("Preview rejected fixture; frames=" + seen);
            }
            SystemClock.sleep(15);
        }
        throw new AssertionError("Missing expected fixture pixels; frames=" + seen + " samples="
                + Integer.toHexString(left) + "/" + Integer.toHexString(right));
    }

    private static int sample(Image image, int x, int y) {
        Image.Plane p = image.getPlanes()[0];
        ByteBuffer bytes = p.getBuffer();
        int i = y * p.getRowStride() + x * p.getPixelStride();
        return Color.rgb(bytes.get(i) & 255, bytes.get(i+1) & 255, bytes.get(i+2) & 255);
    }
}
