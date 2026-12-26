package io.github.lengsukq.opaldesk.daemon.sink;

import android.hardware.HardwareBuffer;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class PhonePreviewFramesTest {
    private final PreviewPackets queue = new PreviewPackets();
    private static final byte[] CSD = { 0, 0, 1, 0x67, 3 };
    private static final byte[] FRAME = { 10, 11, 12, 42 };

    @Test public void firstDecodedUnitRequiresConfigAndKeyAndOwnsAnExactCopy() {
        byte[] networkLease = FRAME.clone();
        assertFalse(queue.offer(networkLease, 3, null, true, 1));
        assertFalse(queue.offer(networkLease, 3, CSD, false, 2));
        assertTrue(queue.offer(networkLease, 3, CSD, true, 3));
        Arrays.fill(networkLease, (byte) 0);
        PreviewPackets.Frame first = queue.poll();
        assertArrayEquals(new byte[]{10,11,12}, Arrays.copyOf(first.data, first.size));
        assertEquals(3, first.pts);
        assertArrayEquals(CSD, first.config);
    }

    @Test public void boundedOverflowSkipsDependenciesUntilARealKeyframe() {
        int submitted = 0;
        while (queue.offer(FRAME, 4, CSD, submitted == 0, submitted)) {
            assertTrue(++submitted < 20);
        }
        assertNull(queue.poll());
        assertFalse(queue.offer(FRAME, 4, CSD, false, 9));
        assertTrue(queue.offer(FRAME, 4, CSD, true, 10));
        assertEquals(1L, queue.poll().epoch);
    }

    @Test public void invalidInputDiscardsPriorEpochNotTheOutboundFrame() {
        assertTrue(queue.offer(FRAME, 4, CSD, true, 0));
        PreviewPackets.Frame held = queue.poll();
        assertFalse(queue.offer(FRAME, Integer.MAX_VALUE, CSD, false, 1));
        assertNotEquals(held.epoch, queue.epoch());
        assertFalse(queue.offer(FRAME, 4, CSD, false, 2));
        assertTrue(queue.offer(FRAME, 4, CSD, true, 3));
        assertEquals(4, held.size);
        queue.recycle(held);
        assertNotNull(queue.poll());
    }

    @Test public void configChangeResynchronizesButIdenticalConfigDoesNot() {
        assertTrue(queue.offer(FRAME, 4, CSD, true, 0));
        assertTrue(queue.offer(FRAME, 4, CSD.clone(), false, 1));
        long firstEpoch = queue.epoch();
        byte[] change = {0,0,1,0x67,4};
        assertFalse(queue.offer(FRAME, 4, change, false, 2));
        assertNull(queue.poll());
        assertTrue(queue.offer(FRAME, 4, change, true, 3));
        assertNotEquals(firstEpoch, queue.poll().epoch);
    }

    @Test public void rejectsUnboundedInputOrInvalidGeometry() {
        assertFalse(queue.offer(FRAME, 0, CSD, true, 0));
        assertFalse(queue.offer(FRAME, 1, new byte[PreviewPackets.MAX_CSD_BYTES + 1], true, 0));
        assertThrows(IllegalArgumentException.class, () -> PhysicalDisplayCapture.sampleScale(0, 1280));
        assertThrows(IllegalArgumentException.class, () -> PhysicalDisplayCapture.sampleScale(1920, Integer.MAX_VALUE));
    }

    @Test public void physicalPreviewUniformlyScalesOnlyLargeSources() {
        assertEquals(1f, PhysicalDisplayCapture.sampleScale(1920, 1280), 0f);
        assertEquals(.5f, PhysicalDisplayCapture.sampleScale(3840, 2160), 0f);
        assertEquals(.5f, PhysicalDisplayCapture.sampleScale(2160, 3840), 0f);
    }

    @Test public void physicalProjectionFailsClosedOnProtectedOrWrongTargetGeometry() {
        assertTrue(PhysicalDisplayCapture.acceptsBuffer(false, 0, 1920,1280,1920,1280));
        assertFalse(PhysicalDisplayCapture.acceptsBuffer(true, 0, 1920,1280,1920,1280));
        assertFalse(PhysicalDisplayCapture.acceptsBuffer(false, HardwareBuffer.USAGE_PROTECTED_CONTENT, 1920,1280,1920,1280));
        assertFalse(PhysicalDisplayCapture.acceptsBuffer(false, 0, 1280,1920,1920,1280));
    }

    @Test public void decoderReceivesTheSameParameterSetsAndKeyframeFlagsAsTheReceiver() {
        byte[] annexB = {0,0,0,1,0x67,43,0,0,0,1,0x68,17};
        assertTrue(queue.offer(FRAME, 4, annexB, true, 500));
        var key = queue.poll();
        assertArrayEquals(annexB, key.config);
        assertEquals(android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME, PhonePreviewDecoder.inputFlags(key));
        queue.recycle(key);
        assertTrue(queue.offer(FRAME, 4, annexB, false, 515));
        assertEquals(0, PhonePreviewDecoder.inputFlags(queue.poll()));
    }

    @Test public void firstFrameMustReachSurfaceToOpenInput() {
        var age = new PreviewFreshness();
        age.offered(20, 100);
        assertFalse(age.current(100));
        age.presented(20, 130);
        assertTrue(age.current(130));
    }

    @Test public void toleratesStaticRepeatButBlocksAStuckDecoder() {
        var age = new PreviewFreshness();
        age.offered(0, 0);
        age.presented(0, 20);
        age.offered(5_000_000, 5000);
        assertTrue(age.current(5010));
        assertFalse(age.current(5501));
        age.presented(5_000_000, 5520);
        assertTrue(age.current(5521));
        // A valid live encoder need not emit ANY units for a static screen.
        assertTrue(age.current(95_520));
        age.offered(5_001_000, 95_521); // Even a small-PTS update must actually reach the Surface.
        assertFalse(age.current(96_022));
    }

    @Test public void highRateColdStartKeepsTheWarmCodecAndAcceptsOnlyNewGop() {
        for (int fps : new int[]{120, 185}) {
            var packets = new PreviewPackets();
            var codec = new PreviewDecodeBoundary();
            assertTrue(packets.offer(FRAME, FRAME.length, CSD, true, 0));
            var cold = packets.poll();
            long serial = codec.startCodec(cold.config);
            // Real hardware configuration may last >120ms at up to 185 frames/s.
            for (int i = 1; i <= fps / 5; i++) packets.offer(FRAME, FRAME.length, CSD, false, 1_000_000L*i/fps);
            assertNotEquals(cold.epoch, packets.epoch());
            packets.recycle(cold);
            assertNull(packets.poll());
            assertFalse(codec.mayPresent(serial, packets.epoch(), 0));
            assertTrue(packets.offer(FRAME, FRAME.length, CSD.clone(), true, 245_000));
            var key = packets.poll();
            assertTrue(codec.acceptsConfig(key.config)); // No second configure after slow startup.
            codec.startGop(key.epoch, key.pts);
            assertFalse(codec.mayPresent(serial, key.epoch, key.pts-1));
            assertTrue(codec.mayPresent(serial, key.epoch, key.pts));
            assertTrue(packets.offer(FRAME, FRAME.length, CSD, false, 260_000));
            assertFalse(codec.acceptsConfig(new byte[]{2,3}));
            long replacement = codec.startCodec(new byte[]{2,3});
            codec.startGop(key.epoch+1, 999_000);
            assertFalse(codec.mayPresent(serial, key.epoch+1, 999_000));
            assertTrue(codec.mayPresent(replacement, key.epoch+1, 999_000));
        }
    }

    @Test public void rapidTabOpensAndRepeatedGopLossCannotFloodEncoderWithIdrs() {
        var budget = new PreviewKeyframeBudget();
        assertTrue(budget.tryAcquire(123));
        for (int t=124; t<2123; t++) assertFalse(budget.tryAcquire(t));
        assertTrue(budget.tryAcquire(2123));
    }
    @Test public void fallbackIsLimitedToMissingFirstImageAndNeverRescuesAStaleLiveLease() {
        long wait = PhonePreviewFallback.FIRST_FRAME_MS;
        assertEquals(PhonePreviewFallback.Next.WAIT, PhonePreviewFallback.choose(false,true,wait-1));
        assertEquals(PhonePreviewFallback.Next.SWITCH, PhonePreviewFallback.choose(false,true,wait));
        assertEquals(PhonePreviewFallback.Next.SWITCH, PhonePreviewFallback.choose(false,false,5));
        assertEquals(PhonePreviewFallback.Next.KEEP, PhonePreviewFallback.choose(true,false,wait*5));
    }
}
