package io.github.lengsukq.opaldesk.daemon.stream;

import org.junit.Test;
import static org.junit.Assert.*;

public class CastAvSendDiagnosticsTest {
    @Test
    public void samplesOnlyAtBoundedIntervalsAndLabelsSourcePtsAndDispatchRoute() {
        CastAvSendDiagnostics diag = new CastAvSendDiagnostics(6);
        assertFalse(diag.due(100));
        diag.observe(new ClientSession.QueuedFrame(OpalCastProtocol.TYPE_VIDEO_CONFIG,
                0, 1, new byte[]{2}, 1, null), "lease-managed");
        assertFalse(diag.due(100));
        diag.observe(new ClientSession.QueuedFrame(OpalCastProtocol.TYPE_VIDEO_FRAME,
                0, 2_000_000L, new byte[1], 1, null), "lease-managed");
        diag.observe(new ClientSession.QueuedFrame(OpalCastProtocol.TYPE_AUDIO_FRAME,
                0, 2_002_000L, new byte[1], 1, null), "reliable");
        assertTrue(diag.due(100));
        String line = diag.sample(100, 5, 2, 3, 1);
        assertTrue(line.contains("codecId=2 videoRoute=lease-managed audioRoute=reliable"));
        assertTrue(line.contains("clock=source_encoder_pts_us dispatchedVideoPtsUs=2000000 dispatchedAudioPtsUs=2002000"));
        assertTrue(line.contains("vQueue=5 aQueue=2 vDropsTotal=3 aDropsTotal=1"));
        assertFalse(diag.due(15_099));
        assertTrue(diag.due(15_100));
    }
}
