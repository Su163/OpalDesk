package io.github.lengsukq.opaldesk.daemon.audio;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class AacPipelineDiagnosticsTest {
    @Test
    public void summarizesStagesAtBoundedIntervalsAndResetsForNextInterval() {
        var diagnostics = new AacPipelineDiagnostics(true, 100);
        var logs = new ArrayList<String>();
        diagnostics.recordRead();
        diagnostics.recordRead();
        diagnostics.recordSuppressed();
        diagnostics.recordEncoderInput();
        diagnostics.recordFrameOffered();
        diagnostics.poll(5_099, logs::add);
        assertEquals(List.of(), logs);
        diagnostics.poll(5_100, logs::add);
        diagnostics.poll(5_101, logs::add);
        diagnostics.recordFrameOffered();
        diagnostics.poll(10_100, logs::add);
        assertEquals(List.of(
                "OPALDESK_AUDIO_AAC_PIPELINE split=true reads=2 dtx=1 fed=1 offered=1",
                "OPALDESK_AUDIO_AAC_PIPELINE split=true reads=0 dtx=0 fed=0 offered=1"), logs);
    }
}
