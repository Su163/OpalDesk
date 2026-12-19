package io.github.lengsukq.opaldesk.net;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import android.widget.TextView;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Camera-only QR reader. No Play Services, network, or native library. */
@SuppressWarnings("deprecation")
public final class Ipv6QrScanActivity extends Activity implements SurfaceHolder.Callback {
    public static final String EXTRA_RESULT = "opal_ipv6_qr_result";
    public static final String EXTRA_HINT = "opal_ipv6_qr_hint";
    public static final String EXTRA_ERROR = "opal_ipv6_qr_error";
    public static final String EXTRA_REVERSE = "opal_reverse_pairing";
    private boolean reverseMode;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private SurfaceView preview;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private volatile int generation;
    // Only the camera looper opens, configures, reads and releases this instance.
    private Camera camera;
    private boolean resumed, surfaceReady, pending, delivered;
    private TextView hint;
    private int dp(float n) { return (int)(getResources().getDisplayMetrics().density * n + 0.5f); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        reverseMode = getIntent().getBooleanExtra(EXTRA_REVERSE, false);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        cameraThread = new HandlerThread("OpalQrCamera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
        preview = new SurfaceView(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        preview.getHolder().addCallback(this);
        hint = new TextView(this);
        hint.setText(getIntent().getStringExtra(EXTRA_HINT));
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(20), dp(16), dp(20), dp(16));
        hint.setBackgroundColor(0xcc111827);
        root.addView(hint, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        TextView close = new TextView(this);
        close.setText("×");
        close.setTextSize(30);
        close.setTextColor(Color.WHITE);
        close.setGravity(Gravity.CENTER);
        close.setBackgroundColor(0xaa111827);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.TOP | Gravity.END);
        cp.setMargins(dp(12), dp(12), dp(12), dp(12));
        root.addView(close, cp);
        close.setContentDescription("Close");
        close.setOnClickListener(v -> finish());
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 91);
        }
    }

    @Override protected void onResume() { super.onResume(); resumed = true; openIfReady(); }
    @Override protected void onPause() { resumed = false; stopCapture(); super.onPause(); }
    @Override protected void onDestroy() {
        stopCapture();
        cameraHandler.post(decoder::shutdownNow);
        cameraThread.quitSafely();
        super.onDestroy();
    }
    @Override public void surfaceCreated(SurfaceHolder holder) { surfaceReady = true; openIfReady(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
    @Override public void surfaceDestroyed(SurfaceHolder holder) { surfaceReady = false; stopCapture(); }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 91) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) openIfReady();
            else showError();
        }
    }

    private void openIfReady() {
        if (!resumed || !surfaceReady || delivered || pending) return;
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        pending = true;
        int attempt = ++generation;
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        SurfaceHolder holder = preview.getHolder();
        cameraHandler.post(() -> openCamera(attempt, holder, rotation));
    }

    private void stopCapture() {
        ++generation;
        pending = false;
        cameraHandler.post(this::releaseCamera);
    }

    private void openCamera(int attempt, SurfaceHolder holder, int rotation) {
        if (attempt != generation || !holder.getSurface().isValid()) return;
        try {
            int id = -1;
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (id < 0) id = i;
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) { id = i; break; }
            }
            if (id < 0) { failCapture(attempt); return; }
            Camera.getCameraInfo(id, info);
            Camera c = Camera.open(id);
            camera = c;
            if (attempt != generation) { releaseCamera(); return; }
            Camera.Parameters params = c.getParameters();
            Camera.Size best = null;
            if (params.getSupportedPreviewSizes() != null) for (Camera.Size size : params.getSupportedPreviewSizes()) {
                if (best == null || Math.abs(size.width * size.height - 1280 * 720) <
                        Math.abs(best.width * best.height - 1280 * 720)) best = size;
            }
            if (best != null) params.setPreviewSize(best.width, best.height);
            if (params.getSupportedFocusModes() != null && params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            params.setPreviewFormat(android.graphics.ImageFormat.NV21);
            c.setParameters(params);
            int degrees = rotation == Surface.ROTATION_90 ? 90 : rotation == Surface.ROTATION_180 ? 180 : rotation == Surface.ROTATION_270 ? 270 : 0;
            int orientation = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
                    ? (360 - (info.orientation + degrees) % 360) % 360
                    : (info.orientation - degrees + 360) % 360;
            c.setDisplayOrientation(orientation);
            if (attempt != generation || !holder.getSurface().isValid()) {
                releaseCamera();
                return;
            }
            c.setPreviewDisplay(holder);
            c.startPreview();
            Camera.Size size = c.getParameters().getPreviewSize();
            arm(c, attempt, size.width, size.height);
        } catch (Exception error) { failCapture(attempt); }
    }

    private void arm(Camera c, int attempt, int width, int height) {
        if (attempt != generation || camera != c) return;
        try {
            c.setOneShotPreviewCallback((data, source) -> {
                if (attempt != generation || camera != c) return;
                if (data == null) {
                    cameraHandler.postDelayed(() -> arm(c, attempt, width, height), 100L);
                    return;
                }
                decoder.execute(() -> {
                    String found = null;
                    try {
                        PlanarYUVLuminanceSource luminance = new PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false);
                        String raw = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(luminance))).getText();
                        if (reverseMode ? isReverseQr(raw) : Ipv6PairingLink.parse(raw) != null) found = raw;
                    } catch (Exception ignored) {}
                    final String result = found;
                    runOnUiThread(() -> {
                        if (attempt != generation || delivered || !resumed) return;
                        if (result != null) {
                            delivered = true;
                            stopCapture();
                            setResult(RESULT_OK, new Intent().putExtra(EXTRA_RESULT, result));
                            finish();
                        } else cameraHandler.postDelayed(() -> arm(c, attempt, width, height), 100L);
                    });
                });
            });
        } catch (RuntimeException failure) { failCapture(attempt); }
    }

    private void failCapture(int attempt) {
        releaseCamera();
        runOnUiThread(() -> {
            if (attempt != generation) return;
            pending = false;
            showError();
        });
    }

    private void releaseCamera() {
        Camera c = camera; camera = null;
        if (c != null) {
            try { c.setPreviewCallback(null); } catch (Exception ignored) {}
            try { c.stopPreview(); } catch (Exception ignored) {}
            try { c.release(); } catch (Exception ignored) {}
        }
    }
    public static boolean isReverseQr(String raw) {
        return raw != null && raw.matches("opalcast://approve/[0-9a-f]{32}");
    }
    private void showError() { hint.setText(getIntent().getStringExtra(EXTRA_ERROR)); }
}
