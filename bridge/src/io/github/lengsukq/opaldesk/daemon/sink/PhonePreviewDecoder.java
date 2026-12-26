package io.github.lengsukq.opaldesk.daemon.sink;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.function.LongConsumer;

/** Surface-only, non-secure hardware decoder. Optional preview must never negotiate a different cast codec. */
final class PhonePreviewDecoder implements AutoCloseable {
    private static final long MIN_RENDER_NS = 1_000_000_000L / 30;
    private final MediaCodec codec;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private final int width, height;
    private int newest = -1;
    private boolean sawOutput;
    private long nextRenderNs, newestPts;

    private PhonePreviewDecoder(MediaCodec codec, int width, int height) {
        this.codec = codec;
        this.width = width;
        this.height = height;
    }

    static PhonePreviewDecoder open(VideoCodec kind, int width, int height, Surface surface,
            byte[] csd, LongConsumer reachedSurface) throws IOException {
        String mime = kind == VideoCodec.HEVC ? MediaFormat.MIMETYPE_VIDEO_HEVC :
                kind == VideoCodec.AV1 ? MediaFormat.MIMETYPE_VIDEO_AV1 : MediaFormat.MIMETYPE_VIDEO_AVC;
        int candidates = 0;
        for (MediaCodecInfo candidate : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (candidate.isEncoder() || candidate.isAlias() || !candidate.isHardwareAccelerated()) continue;
            MediaCodec codec = null;
            try {
                MediaCodecInfo.CodecCapabilities caps = candidate.getCapabilitiesForType(mime);
                if (caps.isFeatureRequired(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)
                        || caps.getVideoCapabilities() == null
                        || !caps.getVideoCapabilities().isSizeSupported(width, height)) continue;
                candidates++;
                MediaFormat format = MediaFormat.createVideoFormat(mime, width, height);
                // Use the exact config blob the real receiver accepts (including the complete AVC SPS/PPS or HEVC VPS/SPS/PPS sequence).
                format.setByteBuffer("csd-0", ByteBuffer.wrap(csd));
                if (caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
                    format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                }
                codec = MediaCodec.createByCodecName(candidate.getName());
                codec.configure(format, surface, null, 0);
                codec.setOnFrameRenderedListener((c, pts, nanos) -> { if (pts != Long.MAX_VALUE) reachedSurface.accept(pts); },
                        new Handler(Looper.getMainLooper()));
                codec.start();
                System.err.println("OPALDESK_PHONE_PREVIEW_DECODER_READY codec=" + kind + " size=" + width + "x" + height);
                return new PhonePreviewDecoder(codec, width, height);
            } catch (IOException | RuntimeException unavailable) {
                if (codec != null) try { codec.release(); } catch (RuntimeException ignored) { }
            }
        }
        throw new IOException(candidates == 0 ? "no_hardware_decoder_for_format" : "hardware_decoder_surface_setup_failed");
    }

    static int inputFlags(PreviewPackets.Frame frame) {
        return frame.key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
    }

    boolean feed(PreviewPackets.Frame frame) throws IOException {
        int index = codec.dequeueInputBuffer(0);
        if (index < 0) return false;
        ByteBuffer input = codec.getInputBuffer(index);
        if (input == null || input.capacity() < frame.size) throw new IOException("Preview input capacity");
        input.clear();
        input.put(frame.data, 0, frame.size);
        codec.queueInputBuffer(index, 0, frame.size, frame.pts, inputFlags(frame));
        return true;
    }

    /** Keep the newest decoded output between display intervals. Compressed dependencies are never sampled. */
    boolean displayDue(long now, long minimumPts) throws IOException {
        if (newest >= 0 && newestPts < minimumPts) {
            codec.releaseOutputBuffer(newest, false);
            newest = -1;
        }
        for (int i = 0; i < 16; i++) {
            int index = codec.dequeueOutputBuffer(info, 0);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat f = codec.getOutputFormat();
                if (visible(f, "crop-left", "crop-right", MediaFormat.KEY_WIDTH) != width
                        || visible(f, "crop-top", "crop-bottom", MediaFormat.KEY_HEIGHT) != height) {
                    throw new IOException("Preview visible geometry differs from output");
                }
                continue;
            }
            if (index < 0) break;
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) throw new IOException("Preview decoder ended");
            // Surface codecs may signal a real frame with zero readable byte count.
            if (!sawOutput) {
                sawOutput = true;
                System.err.println("OPALDESK_PHONE_PREVIEW_DECODER_OUTPUT");
            }
            if (info.presentationTimeUs < minimumPts || (info.flags &
                    (MediaCodec.BUFFER_FLAG_CODEC_CONFIG | MediaCodec.BUFFER_FLAG_DECODE_ONLY)) != 0) {
                codec.releaseOutputBuffer(index, false);
                continue;
            }
            if (newest >= 0) codec.releaseOutputBuffer(newest, false);
            newest = index;
            newestPts = info.presentationTimeUs;
        }
        return newest >= 0 && now >= nextRenderNs;
    }

    private static int visible(MediaFormat format, String first, String last, String size) {
        return format.containsKey(first) && format.containsKey(last)
                ? format.getInteger(last) - format.getInteger(first) + 1 : format.getInteger(size);
    }

    void render(long now) {
        codec.releaseOutputBuffer(newest, true);
        newest = -1;
        nextRenderNs = now + MIN_RENDER_NS;
    }

    boolean releaseSurface() {
        try { codec.stop(); } catch (RuntimeException ignored) { }
        try { codec.release(); return true; } catch (RuntimeException ignored) { return false; }
    }

    @Override public void close() { releaseSurface(); }
}
