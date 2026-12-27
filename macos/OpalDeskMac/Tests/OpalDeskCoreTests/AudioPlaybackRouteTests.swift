import AVFoundation
import Foundation
import os
import Testing
@testable import OpalDeskCore

@Suite("Audio playback route stability")
struct AudioPlaybackRouteTests {
    private func route(device: UInt32 = 1, rate: Double = 48_000, channels: UInt32 = 2) -> AudioOutputRoute {
        AudioOutputRoute(
            deviceID: device, sampleRate: rate, channelCount: channels,
            formatID: kAudioFormatLinearPCM, formatFlags: kAudioFormatFlagIsFloat, channelLayoutTag: 0
        )
    }

    @Test("Only a known, identical device and format with healthy playback may skip rebuilding")
    func routeIdentity() {
        let current = route()
        #expect(AudioOutputRoute.canKeepPlayback(previous: current, current: current, engineRunning: true, playerPlaying: true))
        for changed in [route(device: 2), route(rate: 44_100), route(channels: 1)] {
            #expect(!AudioOutputRoute.canKeepPlayback(previous: current, current: changed, engineRunning: true, playerPlaying: true))
        }
        #expect(!AudioOutputRoute.canKeepPlayback(previous: nil, current: current, engineRunning: true, playerPlaying: true))
        #expect(!AudioOutputRoute.canKeepPlayback(previous: current, current: nil, engineRunning: true, playerPlaying: true))
        #expect(!AudioOutputRoute.canKeepPlayback(previous: current, current: current, engineRunning: false, playerPlaying: true))
        #expect(!AudioOutputRoute.canKeepPlayback(previous: current, current: current, engineRunning: true, playerPlaying: false))
    }

    @Test("Diagnostic counters retain only bounded scalar timing and queue activity")
    func playbackDiagnostics() {
        var counters = AudioPlaybackDiagnostics()
        counters.recordArrival(100_000_000, previous: nil, processingNs: 101_000_000)
        counters.recordArrival(124_000_000, previous: 100_000_000, processingNs: 130_000_000)
        counters.recordSchedule(pending: 1)
        counters.recordSchedule(pending: 2)
        counters.recordCompletion(pending: 1, muted: false)
        counters.recordCompletion(pending: 0, muted: false)
        counters.recordCompletion(pending: 0, muted: true)
        #expect(counters.received == 2)
        #expect(counters.maxArrivalGapNs == 24_000_000)
        #expect(counters.maxDecodeQueueWaitNs == 6_000_000)
        #expect(counters.peakPending == 2)
        #expect(counters.queueEmptyTransitions == 1)
        #expect(counters.summary(pending: 0, muted: false).contains("maxArrivalGapMs=24"))
        #expect(!AudioPlaybackDiagnostics().hasActivity)
    }

    @Test("Real AVAudioEngine offline PCM playback survives duplicate route notifications, and real identity changes rebuild")
    func offlinePlaybackAndRouteChanges() async throws {
        let engine = AVAudioEngine()
        let format = try #require(AVAudioFormat(standardFormatWithSampleRate: 48_000, channels: 2))
        try engine.enableManualRenderingMode(.offline, format: format, maximumFrameCount: 1024)
        let observedRoute = OSAllocatedUnfairLock(initialState: route())
        // Offline rendering has no physical output device; inject a route identity while still
        // exercising the actual decoder, queue, observer, player node and AVAudioEngine graph.
        let player = AudioStreamPlayer(engine: engine, routeReader: { _ in observedRoute.withLock { $0 } })
        let cfg = AudioConfigPayload(codec: .pcm16, sampleRate: 48_000, channels: 2, codecSpecificData: Data())
        player.configure(cfg)
        let packet = makeTestTone()
        for _ in 0..<4 { player.enqueuePacket(packet) }

        let before = await player.diagnosticSnapshot()
        #expect(before.scheduled == 4)
        #expect(engine.isRunning)
        for _ in 0..<3 { NotificationCenter.default.post(name: .AVAudioEngineConfigurationChange, object: engine) }
        let duplicate = await player.diagnosticSnapshot()
        #expect(duplicate.redundantNotifications >= before.redundantNotifications + 3)
        #expect(duplicate.routeRebuilds == before.routeRebuilds)
        #expect(duplicate.discardedOnReset == before.discardedOnReset)

        let buffer = try #require(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 1024))
        #expect(try engine.renderOffline(1024, to: buffer) == .success)
        let channel = try #require(buffer.floatChannelData?[0])
        #expect((0..<Int(buffer.frameLength)).contains { abs(channel[$0]) > 0.001 })

        observedRoute.withLock { $0 = route(device: 2) }
        NotificationCenter.default.post(name: .AVAudioEngineConfigurationChange, object: engine)
        let changed = await player.diagnosticSnapshot()
        #expect(changed.routeRebuilds == duplicate.routeRebuilds + 1)
        #expect(changed.routeRebuildFailures == duplicate.routeRebuildFailures)
        player.enqueuePacket(packet)
        let recovered = await player.diagnosticSnapshot()
        #expect(recovered.scheduled == changed.scheduled + 1)
        #expect(engine.isRunning)
        player.stop()
        _ = await player.diagnosticSnapshot()
        #expect(!engine.isRunning)
    }

    private func makeTestTone() -> Data {
        var bytes = Data()
        for index in 0..<1024 {
            var sample = Int16(sin(2 * Double.pi * 440 * Double(index) / 48_000) * 1000).littleEndian
            withUnsafeBytes(of: &sample) { raw in
                bytes.append(contentsOf: raw)
                bytes.append(contentsOf: raw)
            }
        }
        return bytes
    }
}
