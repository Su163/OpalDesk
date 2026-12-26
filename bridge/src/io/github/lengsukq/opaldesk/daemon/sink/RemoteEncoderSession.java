package io.github.lengsukq.opaldesk.daemon.sink;

import android.media.MediaCodec;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicReference;

/** A single, immutable-geometry output generation; attached previews die with that encoder. */
final class RemoteEncoderSession {
    final MediaCodec codec;
    final Surface inputSurface;
    final VideoCodec codecId;
    final int width;
    final int height;
    volatile int dpi;
    final float fps;
    final int displayMode;
    final int rotation;
    volatile boolean running = true;
    final AtomicReference<EncodedPhonePreview> phonePreview = new AtomicReference<>();
    final PreviewKeyframeBudget previewKeyframes = new PreviewKeyframeBudget();
    Thread drainThread;
    byte[] lastCsd;
    volatile boolean av1ConfigReplayRequested;

    RemoteEncoderSession(
            MediaCodec codec, Surface inputSurface, VideoCodec codecId,
            int width, int height, int dpi, float fps, int displayMode, int rotation) {
        this.codec = codec;
        this.inputSurface = inputSurface;
        this.codecId = codecId;
        this.width = width;
        this.height = height;
        this.dpi = dpi;
        this.fps = fps;
        this.displayMode = displayMode;
        this.rotation = rotation;
    }
}
