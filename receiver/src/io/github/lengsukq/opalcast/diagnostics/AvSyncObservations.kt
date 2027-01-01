package io.github.lengsukq.opalcast.diagnostics

import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Bounded, process-local evidence retained even if the platform logcat tail is unavailable. */
internal class AvSyncHistory {
    companion object {
        private const val LIMIT = 20
        val recent = AvSyncHistory()
    }
    private val entries = ArrayDeque<String>()

    @Synchronized
    fun record(line: String) {
        if (entries.size == LIMIT) entries.removeFirst()
        entries.addLast(line)
    }

    @Synchronized
    fun snapshot(): List<String> = entries.toList()
}

internal class AvSyncObservations {
    companion object {
        private val nextSession = AtomicInteger()
        const val INTERVAL_MS = 15_000L
        const val UNKNOWN = -1L
    }

    private val session = nextSession.incrementAndGet()
    private val videoGeneration = AtomicInteger()
    private val audioGeneration = AtomicInteger()
    val audioQueueDrops = AtomicLong()
    @Volatile var receivedAudioPtsUs = UNKNOWN
    @Volatile var transport = "unknown"

    fun videoTrack(mime: String, codec: String, width: Int, height: Int, fps: Int) =
        VideoTrack(videoGeneration.incrementAndGet(), mime, safeCodecLabel(codec), width, height, fps)

    private fun safeCodecLabel(value: String) =
        value.take(96).map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("")

    inner class VideoTrack(
        private val epoch: Int,
        private val mime: String,
        private val codec: String,
        private val width: Int,
        private val height: Int,
        private val fps: Int,
    ) {
        @Volatile var receivedPtsUs = UNKNOWN
        @Volatile var submittedPtsUs = UNKNOWN
        val submitted = AtomicLong()
        var outputs = 0L
        var superseded = 0L
        var releasedPtsUs = UNKNOWN
        var frameworkCallback = "unsupported"
        @Volatile private var rendered = RenderObservation(UNKNOWN, UNKNOWN)
        private var lastSample = UNKNOWN

        // This records a framework Surface callback, not the television panel's physical scanout.
        fun onRendered(ptsUs: Long, nanoTime: Long) {
            val prior = rendered
            if (prior.nanoTime == UNKNOWN || nanoTime - prior.nanoTime >= 250_000_000L) {
                rendered = RenderObservation(ptsUs, nanoTime)
            }
        }

        fun sample(nowMs: Long): String? {
            if (!due(lastSample, nowMs)) return null
            lastSample = nowMs
            val frame = rendered
            return "OpalCastAvSync: side=video rxSeq=$session epoch=$epoch transport=$transport " +
                "mime=$mime codec=$codec size=${width}x${height} fps=$fps receiverUptimeMs=$nowMs " +
                "sourceClock=encoder_pts_us receivedPtsUs=$receivedPtsUs submittedPtsUs=$submittedPtsUs " +
                "surfaceReleasePtsUs=$releasedPtsUs submittedTotal=${submitted.get()} outputsTotal=$outputs " +
                "supersededTotal=$superseded callback=$frameworkCallback " +
                "surfaceCallbackPtsUs=${frame.ptsUs} surfaceCallbackLocalNs=${frame.nanoTime}"
        }
    }

    private data class RenderObservation(val ptsUs: Long, val nanoTime: Long)

    fun audioTrack(sampleRate: Int, channels: Int) =
        AudioTrack(audioGeneration.incrementAndGet(), sampleRate, channels)

    inner class AudioTrack(private val epoch: Int, private val sampleRate: Int, private val channels: Int) {
        var decodedPtsUs = UNKNOWN
        var writtenPtsUs = UNKNOWN
        var writtenBytes = 0L
        private var lastSample = UNKNOWN
        private var flushes = 0

        fun noteWrite(ptsUs: Long, bytes: Int) {
            if (bytes <= 0) return
            writtenPtsUs = ptsUs
            writtenBytes += bytes
        }

        fun noteFlush() {
            flushes++
            writtenBytes = 0L
            decodedPtsUs = UNKNOWN
            writtenPtsUs = UNKNOWN
        }

        fun shouldSample(nowMs: Long) = due(lastSample, nowMs)

        fun sample(nowMs: Long, queued: Int, playing: Boolean, head: Long, stampFrames: Long, stampNs: Long): String {
            lastSample = nowMs
            return "OpalCastAvSync: side=audio rxSeq=$session epoch=$epoch flushes=$flushes transport=$transport " +
                "sampleRate=$sampleRate channels=$channels receiverUptimeMs=$nowMs sourceClock=encoder_pts_us " +
                "receivedPtsUs=$receivedAudioPtsUs decodedPtsUs=$decodedPtsUs writtenPtsUs=$writtenPtsUs " +
                "aQueue=$queued dropsTotal=${audioQueueDrops.get()} playing=$playing framesWrittenSinceFlush=${writtenBytes / (channels * 2)} " +
                "playbackHeadFrames=$head audioTimestampFrames=$stampFrames audioTimestampLocalNs=$stampNs"
        }
    }

    private fun due(lastSample: Long, nowMs: Long) =
        lastSample == UNKNOWN || nowMs - lastSample >= INTERVAL_MS
}
