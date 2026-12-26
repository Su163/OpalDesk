package io.github.lengsukq.opaldesk.daemon.sink;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** A real AVC encoder + hardware decoder, separate synthetic display and Surface consumer; no network/socket. */
final class EncodedPhonePreviewSmoke {
    private static final int WIDTH = 960, HEIGHT = 640;

    static void run(DisplayManager displays, Handler main) throws Exception {
        if (!hasHardwareAvc()) {
            System.out.println("SKIP encoded hardware Surface test: emulator advertises no hardware AVC decoder");
            return;
        }
        var outbound = new AtomicInteger();
        var error = new AtomicReference<String>();
        RemoteStreamSink sink = createSink(outbound, error);
        VirtualDisplay vd = null;
        try (PreviewTextureProbe phone = PreviewTextureProbe.open(WIDTH, HEIGHT)) {
            var decoded = phone.frames;
            sink.setRepeatPreviousFrameAfterUs(250_000); // Test encoder only: deterministic static frame repeats.
            Surface encoder = sink.startOrReconfigure(WIDTH, HEIGHT, 160, 60f, 3500,
                    RemoteStreamSink.CODEC_PREF_H264, 0, 0);
            if (encoder == null) throw new AssertionError("Fixture output encoder unavailable: "+error.get());
            vd = displays.createVirtualDisplay("OpalPreview-TEST-encoder", WIDTH, HEIGHT, 160, encoder,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                            | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION | (1<<8) | (1<<10) | (1<<14) | (1<<16));
            if (vd == null) throw new AssertionError("No isolated encoded display");
            PhonePreviewFramesSmoke.showFixture(vd.getDisplay().getDisplayId(), false, true);
            if (sink.startPhonePreview(phone.surface, () -> false) != null) throw new AssertionError("Denied grant accepted");
            try (PhoneOutputPreview preview = sink.startPhonePreview(phone.surface, () -> true)) {
                if (preview == null) throw new AssertionError("No encoded preview");
                long end = SystemClock.uptimeMillis()+8_000;
                while (SystemClock.uptimeMillis()<end && preview.isAlive() && (!preview.hasFrame() || decoded.get()==0)) {
                    SystemClock.sleep(20);
                }
                if (!preview.hasFrame() || decoded.get()==0 || outbound.get()==0) {
                    throw new AssertionError("No real decoded AVC output: outbound="+outbound+" local="+decoded+" error="+error);
                }
            }
            int before=outbound.get();
            long end=SystemClock.uptimeMillis()+2500;
            while (outbound.get()==before && SystemClock.uptimeMillis()<end) SystemClock.sleep(20);
            if (outbound.get()<=before || sink.getInputSurface()!=encoder || error.get()!=null) {
                throw new AssertionError("Local detach disturbed primary output: "+error);
            }
            System.out.println("PASS encoded AVC frame reached real phone Surface, original encoder/receiver survives local detach");
        } finally {
            if (vd != null) vd.release();
            sink.stop();
        }
    }

    private static RemoteStreamSink createSink(AtomicInteger outbound, AtomicReference<String> error) {
        return new RemoteStreamSink(2, new RemoteStreamSink.FrameListener() {
            public void onVideoConfig(VideoCodec c,int w,int h,int dpi,int r,int fps,int m,byte[] cfg,long ts) { }
            public void onVideoFrame(byte[] bytes,int len,boolean key,boolean inline,long pts,Consumer<byte[]> release) {
                outbound.incrementAndGet();
                release.accept(bytes);
            }
            public void onEncoderError(String reason) { error.set(reason); }
        });
    }

    private static boolean hasHardwareAvc() {
        for (MediaCodecInfo c : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (c.isEncoder() || c.isAlias() || !c.isHardwareAccelerated()) continue;
            for (String type:c.getSupportedTypes()) if ("video/avc".equalsIgnoreCase(type)) return true;
        }
        return false;
    }
}
