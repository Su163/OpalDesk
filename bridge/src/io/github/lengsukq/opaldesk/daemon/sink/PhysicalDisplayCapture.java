package io.github.lengsukq.opaldesk.daemon.sink;

import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.hardware.HardwareBuffer;

import java.lang.reflect.Method;

/**
 * Optional WMS capture of a specific DisplayContent. WMS rejects an invalid id; unlike
 * AUTO_MIRROR this API has no "fall back to display 0" semantics. No permission exemptions.
 */
final class PhysicalDisplayCapture {
    private final Object wm, args;
    private final Method capture, newListener, awaitBuffer, pixels, colors, containsSecure;
    private final int displayId, expectedWidth, expectedHeight;

    PhysicalDisplayCapture(int displayId, int width, int height) throws ReflectiveOperationException {
        if (displayId <= 0) throw new IllegalArgumentException("An independent display is required");
        this.displayId = displayId;
        float scale = sampleScale(width, height);
        expectedWidth = Math.round(width * scale);
        expectedHeight = Math.round(height * scale);

        Class<?> screen = Class.forName("android.window.ScreenCapture");
        Class<?> builderClass = Class.forName("android.window.ScreenCapture$CaptureArgs$Builder");
        Class<?> argsClass = Class.forName("android.window.ScreenCapture$CaptureArgs");
        Class<?> listener = Class.forName("android.window.ScreenCapture$ScreenCaptureListener");
        Class<?> sync = Class.forName("android.window.ScreenCapture$SynchronousScreenCaptureListener");
        Class<?> result = Class.forName("android.window.ScreenCapture$ScreenshotHardwareBuffer");
        Object builder = builderClass.getConstructor().newInstance();
        builderClass.getMethod("setCaptureSecureLayers", boolean.class).invoke(builder, false);
        builderClass.getMethod("setAllowProtected", boolean.class).invoke(builder, false);
        builderClass.getMethod("setFrameScale", float.class).invoke(builder, scale);
        args = builderClass.getMethod("build").invoke(builder);
        wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null);
        capture = Class.forName("android.view.IWindowManager").getMethod("captureDisplay", int.class, argsClass, listener);
        newListener = screen.getMethod("createSyncCaptureListener");
        awaitBuffer = sync.getMethod("getBuffer");
        pixels = result.getMethod("getHardwareBuffer");
        colors = result.getMethod("getColorSpace");
        containsSecure = result.getMethod("containsSecureLayers");

    }

    /** Only the preview sample budget changes. Never modify the external output or its logical coordinates. */
    static float sampleScale(int width, int height) {
        if (width <= 0 || height <= 0 || width > 16_384 || height > 16_384) {
            throw new IllegalArgumentException("Invalid display dimensions");
        }
        return Math.min(1f, 1920f / Math.max(width, height));
    }

    static boolean acceptsBuffer(boolean containsSecureLayers, long usage,
            int width, int height, int expectedWidth, int expectedHeight) {
        return !containsSecureLayers && (usage & HardwareBuffer.USAGE_PROTECTED_CONTENT) == 0
                && width > 0 && height > 0
                && Math.abs((long) width - expectedWidth) <= 1 && Math.abs((long) height - expectedHeight) <= 1;
    }

    Bitmap next() throws ReflectiveOperationException {
        // Framework's synchronous listener has its own bounded fence/latch timeout. One request in flight.
        Object listener = newListener.invoke(null);
        capture.invoke(wm, displayId, args, listener);
        Object screenshot = awaitBuffer.invoke(listener);
        if (screenshot == null) return null;
        try (HardwareBuffer buffer = (HardwareBuffer) pixels.invoke(screenshot)) {
            if (buffer == null || !acceptsBuffer((boolean) containsSecure.invoke(screenshot),
                    buffer.getUsage(), buffer.getWidth(), buffer.getHeight(), expectedWidth, expectedHeight)) return null;
            // wrapHardwareBuffer takes a reference; no software bitmap, readPixels, JPEG or file.
            return Bitmap.wrapHardwareBuffer(buffer, (ColorSpace) colors.invoke(screenshot));
        }
    }
}
