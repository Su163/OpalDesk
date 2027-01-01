package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.diagnostics.AvSyncHistory
import io.github.lengsukq.opalcast.diagnostics.AvSyncObservations
import io.github.lengsukq.opalcast.diagnostics.ReceiverDiagnosticLogs
import org.junit.Assert.*
import org.junit.Test

class AvSyncObservationsTest {
    @Test fun videoSeparatesSourcePtsAndFrameworkCallbackAndResetsEpoch() {
        val obs = AvSyncObservations()
        val video = obs.videoTrack("video/hevc", "decoder.vendor", 1920, 1080, 60)
        video.receivedPtsUs = 1000L
        video.submittedPtsUs = 1000L
        video.submitted.incrementAndGet()
        video.outputs++
        video.releasedPtsUs = 1000L
        assertTrue(video.sample(0L)!!.contains("surfaceCallbackPtsUs=-1 surfaceCallbackLocalNs=-1"))
        video.onRendered(1000, 20_000_000)
        assertNull(video.sample(14_999L))
        val sample = video.sample(15_000L)!!
        assertTrue(sample.contains("surfaceReleasePtsUs=1000"))
        assertTrue(sample.contains("surfaceCallbackPtsUs=1000 surfaceCallbackLocalNs=20000000"))
        assertTrue(obs.videoTrack("video/avc", "decoder.vendor", 1280, 720, 30)
            .sample(15_001L)!!.contains("epoch=2"))
    }

    @Test fun audioWriteCountsPartialOutputAndFlushResetsWithoutClaimingMeasuredAvOffset() {
        val obs = AvSyncObservations()
        val audio = obs.audioTrack(48000, 2)
        audio.decodedPtsUs = 500_000L
        audio.noteWrite(500_000L, 1600)
        val line = audio.sample(0L, 2, true, 350, 349, 1_000_000L)
        assertTrue(line.contains("framesWrittenSinceFlush=400 playbackHeadFrames=350"))
        assertTrue(line.contains("audioTimestampFrames=349 audioTimestampLocalNs=1000000"))
        assertFalse(audio.shouldSample(14_999L))
        assertTrue(audio.shouldSample(15_000L))
        audio.noteFlush()
        assertTrue(audio.sample(15_000L, 0, false, 0, -1, -1)
            .contains("framesWrittenSinceFlush=0 playbackHeadFrames=0"))
        assertFalse(line.contains("offset", ignoreCase = true))
    }

    @Test fun boundedHistoryRetainedInManualFeedbackWithNoLogcatOrFullTail() {
        val history = AvSyncHistory()
        repeat(25) { history.record("sample=$it") }
        val entries = history.snapshot()
        assertEquals(20, entries.size)
        assertEquals("sample=5", entries.first())
        val empty = ReceiverDiagnosticLogs.combine(emptyList(), listOf("ended"), entries)
        assertEquals(listOf("ended") + entries, empty)
        val full = ReceiverDiagnosticLogs.combine(List(200) { "noise" }, listOf("ended"), entries)
        assertEquals(200, full.size)
        assertEquals(listOf("ended") + entries, full.takeLast(21))
    }
}
