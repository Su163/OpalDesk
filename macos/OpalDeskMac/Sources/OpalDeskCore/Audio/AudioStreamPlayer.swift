import AVFoundation
import AudioToolbox
import Foundation
import os

/// Real-time low-latency audio decoder and playback engine backed by `AVAudioEngine` + `AVAudioConverter`.
/// Decodes Android OpalCast AAC-LC (48kHz stereo) or PCM-16 audio streams with mute support
/// and bounded jitter-buffer overflow protection.
public final class AudioStreamPlayer: @unchecked Sendable {
    private static let maxScheduledBuffers = 8
    private static let aacFramesPerPacket: AVAudioFrameCount = 1024
    private static let minimumSampleRate: UInt32 = 8000

    private struct AtomicMetrics: Sendable {
        var isMuted: Bool = false
        var pendingBufferCount: Int = 0
        var playbackGeneration: UInt64 = 0
        var diagnostics = AudioPlaybackDiagnostics()
    }

    private let audioQueue = DispatchQueue(label: "io.github.lengsukq.opaldesk.mac.audio-decode", qos: .userInteractive)
    private let engine: AVAudioEngine
    private let routeReader: @Sendable (AVAudioOutputNode) -> AudioOutputRoute?
    private let playerNode = AVAudioPlayerNode()
    private let metrics = OSAllocatedUnfairLock(initialState: AtomicMetrics())

    // Queue-confined properties (accessed exclusively on `audioQueue`).
    private var isConfigured: Bool = false
    private var currentConfig: AudioConfigPayload?
    private var inputFormat: AVAudioFormat?
    private var outputFormat: AVAudioFormat?
    private var converter: AVAudioConverter?
    private var configChangeObserver: NSObjectProtocol?
    private var activeOutputRoute: AudioOutputRoute?
    private var lastArrivalNs: UInt64?
    private var diagnosticTimer: DispatchSourceTimer?
    private static let diagnosticInterval = DispatchTimeInterval.seconds(5)

    public convenience init() {
        self.init(engine: AVAudioEngine(), routeReader: AudioOutputRoute.read)
    }

    init(engine: AVAudioEngine, routeReader: @escaping @Sendable (AVAudioOutputNode) -> AudioOutputRoute?) {
        self.engine = engine
        self.routeReader = routeReader
        engine.attach(playerNode)
        configChangeObserver = NotificationCenter.default.addObserver(
            forName: .AVAudioEngineConfigurationChange,
            object: engine,
            queue: nil
        ) { [weak self] _ in
            guard let self else { return }
            self.audioQueue.async { [weak self] in
                self?.handleConfigurationChangeOnQueue()
            }
        }
    }

    deinit {
        diagnosticTimer?.cancel()
        if let observer = configChangeObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        // Never dispatch synchronously onto `audioQueue` in `deinit`: if the last strong
        // reference drops inside an `audioQueue` block, `audioQueue.sync` would deadlock.
        // At `deinit`, no other reference can touch `engine` or `playerNode`.
        playerNode.stop()
        if engine.isRunning {
            engine.stop()
        }
    }

    public var isMuted: Bool {
        metrics.withLock { $0.isMuted }
    }

    public func setMuted(_ muted: Bool) {
        metrics.withLock { $0.isMuted = muted }
        audioQueue.async { [weak self] in
            guard let self else { return }
            self.playerNode.volume = muted ? 0.0 : 1.0
        }
    }

    public func configure(_ config: AudioConfigPayload) {
        audioQueue.async { [weak self] in
            self?.configureOnQueue(config)
        }
    }

    public func enqueuePacket(_ payload: Data) {
        guard !payload.isEmpty else { return }
        let arrivalNs = DispatchTime.now().uptimeNanoseconds
        audioQueue.async { [weak self] in
            self?.decodeAndScheduleOnQueue(payload, arrivalNs: arrivalNs)
        }
    }

    public func stop() {
        audioQueue.async { [weak self] in
            guard let self else { return }
            self.stopOnQueue()
            self.diagnosticTimer?.cancel()
            self.diagnosticTimer = nil
            self.emitDiagnosticSummaryOnQueue()
            self.lastArrivalNs = nil
        }
    }

    // A queue-ordered, non-destructive snapshot also lets the offline integration test inspect playback.
    func diagnosticSnapshot() async -> AudioPlaybackDiagnostics {
        await withCheckedContinuation { continuation in
            audioQueue.async {
                continuation.resume(returning: self.metrics.withLock { $0.diagnostics })
            }
        }
    }

    /// Standalone synchronous converter builder (also used by unit tests to verify AAC-LC / PCM-16 decoding without opening audio hardware).
    public static func makeConverter(
        for config: AudioConfigPayload
    ) -> (inputFormat: AVAudioFormat, outputFormat: AVAudioFormat, converter: AVAudioConverter)? {
        guard config.codec == .aacLC || config.codec == .pcm16 else {
            OpalDeskLog.audio.warning("Unsupported OpalCast audio codec rawValue=\(config.codec.rawValue)")
            return nil
        }

        let ascInfo = config.codec == .aacLC ? AudioSpecificConfigInfo.parse(config.codecSpecificData) : nil
        let sampleRate = Double(ascInfo?.sampleRate ?? max(config.sampleRate, minimumSampleRate))
        let channels = AVAudioChannelCount(ascInfo?.channels ?? max(config.channels, 1))

        guard sampleRate >= 7350, sampleRate <= 192000, channels <= 8 else {
            OpalDeskLog.warn("audio", "Rejected unsupported audio format: rate=\(sampleRate), channels=\(channels)")
            return nil
        }

        guard let outputFormat = AVAudioFormat(
            commonFormat: .pcmFormatFloat32,
            sampleRate: sampleRate,
            channels: channels,
            interleaved: false
        ) else {
            OpalDeskLog.audio.error("Failed to create PCM Float32 output format (sr=\(sampleRate), ch=\(channels))")
            return nil
        }

        let esdsCookie: Data = (config.codec == .aacLC && !config.codecSpecificData.isEmpty)
            ? AudioSpecificConfigInfo.wrapInESDS(config.codecSpecificData)
            : Data()

        let inputFormat: AVAudioFormat?
        switch config.codec {
        case .aacLC:
            var asbd = AudioStreamBasicDescription(
                mSampleRate: sampleRate,
                mFormatID: kAudioFormatMPEG4AAC,
                mFormatFlags: UInt32(MPEG4ObjectID.AAC_LC.rawValue),
                mBytesPerPacket: 0,
                mFramesPerPacket: aacFramesPerPacket,
                mBytesPerFrame: 0,
                mChannelsPerFrame: channels,
                mBitsPerChannel: 0,
                mReserved: 0
            )
            let fmt = AVAudioFormat(streamDescription: &asbd)
            if !esdsCookie.isEmpty {
                fmt?.magicCookie = esdsCookie
            }
            inputFormat = fmt

        case .pcm16:
            inputFormat = AVAudioFormat(
                commonFormat: .pcmFormatInt16,
                sampleRate: sampleRate,
                channels: channels,
                interleaved: true
            )

        case .opus:
            return nil
        }

        guard let inFmt = inputFormat,
              let converter = AVAudioConverter(from: inFmt, to: outputFormat)
        else {
            OpalDeskLog.audio.error("Failed to create AVAudioConverter for codec rawValue=\(config.codec.rawValue)")
            return nil
        }

        if !esdsCookie.isEmpty {
            converter.magicCookie = esdsCookie
        }

        return (inFmt, outputFormat, converter)
    }

    public static func decodePacket(
        _ payload: Data,
        codec: OpalCastAudioCodec,
        inputFormat: AVAudioFormat,
        outputFormat: AVAudioFormat,
        converter: AVAudioConverter
    ) -> AVAudioPCMBuffer? {
        switch codec {
        case .pcm16:
            let bytesPerFrame = Int(inputFormat.streamDescription.pointee.mBytesPerFrame)
            guard bytesPerFrame > 0 else { return nil }
            let frameCount = AVAudioFrameCount(payload.count / bytesPerFrame)
            guard frameCount > 0,
                  let inputBuffer = AVAudioPCMBuffer(pcmFormat: inputFormat, frameCapacity: frameCount)
            else {
                return nil
            }
            inputBuffer.frameLength = frameCount
            if let dst = inputBuffer.int16ChannelData?[0] {
                payload.withUnsafeBytes { raw in
                    if let base = raw.baseAddress {
                        memcpy(dst, base, Int(frameCount) * bytesPerFrame)
                    }
                }
            }
            return convertSingleBuffer(inputBuffer, using: converter, outputFormat: outputFormat, frameCapacity: frameCount)

        case .aacLC:
            let compressed = AVAudioCompressedBuffer(
                format: inputFormat,
                packetCapacity: 1,
                maximumPacketSize: payload.count
            )
            compressed.byteLength = UInt32(payload.count)
            compressed.packetCount = 1
            payload.withUnsafeBytes { raw in
                if let base = raw.baseAddress {
                    memcpy(compressed.data, base, payload.count)
                }
            }
            compressed.packetDescriptions?.pointee = AudioStreamPacketDescription(
                mStartOffset: 0,
                mVariableFramesInPacket: 0,
                mDataByteSize: UInt32(payload.count)
            )
            return convertSingleBuffer(
                compressed,
                using: converter,
                outputFormat: outputFormat,
                frameCapacity: aacFramesPerPacket
            )

        case .opus:
            OpalDeskLog.audio.warning("Ignoring audio packet for unsupported codec: opus")
            return nil
        }
    }

    // MARK: - Private Decode & Playback Pipeline

    private static func convertSingleBuffer(
        _ inputBuffer: AVAudioBuffer,
        using converter: AVAudioConverter,
        outputFormat: AVAudioFormat,
        frameCapacity: AVAudioFrameCount
    ) -> AVAudioPCMBuffer? {
        guard let outputBuffer = AVAudioPCMBuffer(pcmFormat: outputFormat, frameCapacity: frameCapacity) else {
            return nil
        }
        var error: NSError?
        var supplied = false
        let status = converter.convert(to: outputBuffer, error: &error) { _, outStatus in
            if supplied {
                outStatus.pointee = .noDataNow
                return nil
            }
            supplied = true
            outStatus.pointee = .haveData
            return inputBuffer
        }
        if status == .error || error != nil {
            OpalDeskLog.audio.warning("AVAudioConverter failed: \(error?.localizedDescription ?? "status=\(status.rawValue)", privacy: .public)")
            return nil
        }
        guard outputBuffer.frameLength > 0 else {
            return nil
        }
        return outputBuffer
    }

    private func stopOnQueue() {
        invalidateScheduledBuffers()
        playerNode.stop()
        if engine.isRunning {
            engine.stop()
        }
        isConfigured = false
        currentConfig = nil
        activeOutputRoute = nil
        converter = nil
        inputFormat = nil
        outputFormat = nil
    }

    private func invalidateScheduledBuffers() {
        metrics.withLock {
            $0.playbackGeneration &+= 1
            $0.diagnostics.discardedOnReset += UInt64($0.pendingBufferCount)
            $0.pendingBufferCount = 0
        }
    }

    private func hasUsableOutput() -> Bool {
        let format = engine.outputNode.outputFormat(forBus: 0)
        return format.sampleRate.isFinite && format.sampleRate > 0 && format.channelCount > 0
    }

    private func beginDiagnosticsOnQueue() {
        guard diagnosticTimer == nil else { return }
        let timer = DispatchSource.makeTimerSource(queue: audioQueue)
        timer.schedule(deadline: .now() + Self.diagnosticInterval, repeating: Self.diagnosticInterval, leeway: .milliseconds(250))
        timer.setEventHandler { [weak self] in self?.emitDiagnosticSummaryOnQueue() }
        diagnosticTimer = timer
        timer.resume()
    }

    private func emitDiagnosticSummaryOnQueue() {
        let summary: String? = metrics.withLock {
            guard $0.diagnostics.hasActivity else { return nil }
            let summary = $0.diagnostics.summary(pending: $0.pendingBufferCount, muted: $0.isMuted)
            $0.diagnostics = AudioPlaybackDiagnostics(peakPending: $0.pendingBufferCount)
            return summary
        }
        if let summary { OpalDeskLog.info("audio", summary) }
    }

    private func configureOnQueue(_ config: AudioConfigPayload) {
        beginDiagnosticsOnQueue()
        // Hosts can retransmit the identical AUDIO_CONFIG during a video resize.
        // Do not tear down a healthy audio graph or invalidate pending buffers for it.
        if isConfigured && engine.isRunning && currentConfig == config {
            return
        }
        OpalDeskLog.info("audio", "Configuring playback: codec=\(config.codec.rawValue), rate=\(config.sampleRate), channels=\(config.channels)")
        stopOnQueue()

        guard let pipeline = Self.makeConverter(for: config) else {
            isConfigured = false
            return
        }

        currentConfig = config
        guard hasUsableOutput() else {
            OpalDeskLog.warn("audio", "Playback output unavailable; skipping audio initialization")
            return
        }
        engine.disconnectNodeOutput(playerNode)
        engine.connect(playerNode, to: engine.mainMixerNode, format: pipeline.outputFormat)

        let muted = metrics.withLock { $0.isMuted }
        playerNode.volume = muted ? 0.0 : 1.0

        do {
            engine.prepare()
            try engine.start()
            guard engine.isRunning else {
                OpalDeskLog.warn("audio", "Audio engine stopped during startup")
                return
            }
            playerNode.play()
        } catch {
            OpalDeskLog.error("audio", "Failed to start AVAudioEngine during configure: \(error.localizedDescription)")
            isConfigured = false
            return
        }

        currentConfig = config
        inputFormat = pipeline.inputFormat
        outputFormat = pipeline.outputFormat
        converter = pipeline.converter
        isConfigured = true
        activeOutputRoute = routeReader(engine.outputNode)
        OpalDeskLog.info("audio", "Playback initialized")
    }

    private func handleConfigurationChangeOnQueue() {
        guard currentConfig != nil else { return }
        metrics.withLock { $0.diagnostics.notifications += 1 }
        if !isConfigured, let config = currentConfig, hasUsableOutput() {
            metrics.withLock { $0.diagnostics.routeRebuilds += 1 }
            configureOnQueue(config)
            if !isConfigured { metrics.withLock { $0.diagnostics.routeRebuildFailures += 1 } }
            return
        }
        guard isConfigured, let outFmt = outputFormat else { return }

        // The system can deliver several notifications, including after our own graph reconfiguration.
        // Inspect the current route on this serial queue, instead of stopping healthy playback again.
        if AudioOutputRoute.canKeepPlayback(
            previous: activeOutputRoute, current: routeReader(engine.outputNode),
            engineRunning: engine.isRunning, playerPlaying: playerNode.isPlaying
        ) {
            metrics.withLock { $0.diagnostics.redundantNotifications += 1 }
            return
        }

        metrics.withLock { $0.diagnostics.routeRebuilds += 1 }
        OpalDeskLog.info("audio", "Playback audio route changed; reconnecting output graph")
        activeOutputRoute = nil
        invalidateScheduledBuffers()
        playerNode.stop()
        if engine.isRunning {
            engine.stop()
        }
        guard hasUsableOutput() else {
            OpalDeskLog.warn("audio", "Playback output unavailable after route change")
            metrics.withLock { $0.diagnostics.routeRebuildFailures += 1 }
            isConfigured = false
            return
        }

        engine.disconnectNodeOutput(playerNode)
        engine.connect(playerNode, to: engine.mainMixerNode, format: outFmt)
        let muted = metrics.withLock { $0.isMuted }
        playerNode.volume = muted ? 0.0 : 1.0

        do {
            engine.prepare()
            try engine.start()
            guard engine.isRunning else {
                metrics.withLock { $0.diagnostics.routeRebuildFailures += 1 }
                isConfigured = false
                return
            }
            playerNode.play()
            activeOutputRoute = routeReader(engine.outputNode)
        } catch {
            isConfigured = false
            metrics.withLock { $0.diagnostics.routeRebuildFailures += 1 }
            OpalDeskLog.error("audio", "Failed to restart AVAudioEngine after audio route change: \(error.localizedDescription)")
        }
    }

    private func decodeAndScheduleOnQueue(_ payload: Data, arrivalNs: UInt64) {
        let nowNs = DispatchTime.now().uptimeNanoseconds
        metrics.withLock {
            $0.diagnostics.recordArrival(arrivalNs, previous: lastArrivalNs, processingNs: nowNs)
        }
        lastArrivalNs = arrivalNs
        guard isConfigured,
              let config = currentConfig,
              let inFmt = inputFormat,
              let outFmt = outputFormat,
              let conv = converter
        else {
            metrics.withLock { $0.diagnostics.unconfiguredDropped += 1 }
            return
        }

        let (pending, muted) = metrics.withLock { ($0.pendingBufferCount, $0.isMuted) }

        // Short-circuit before AAC/PCM decode when muted so we avoid wasted CPU work.
        if muted {
            metrics.withLock { $0.diagnostics.mutedSkipped += 1 }
            return
        }

        // Overflow guard: drop excess packets when queue builds up so audio stays synced with live video.
        if pending >= Self.maxScheduledBuffers {
            metrics.withLock { $0.diagnostics.backlogDropped += 1 }
            return
        }

        guard let pcmBuffer = Self.decodePacket(
            payload,
            codec: config.codec,
            inputFormat: inFmt,
            outputFormat: outFmt,
            converter: conv
        ) else {
            metrics.withLock { $0.diagnostics.decodeFailed += 1 }
            return
        }

        if !engine.isRunning {
            guard hasUsableOutput() else {
                metrics.withLock { $0.diagnostics.outputDropped += 1 }
                return
            }
            do {
                try engine.start()
            } catch {
                metrics.withLock { $0.diagnostics.outputDropped += 1 }
                OpalDeskLog.audio.error("Failed to restart AVAudioEngine for playback: \(error.localizedDescription, privacy: .public)")
                return
            }
        }
        guard engine.isRunning else {
            metrics.withLock { $0.diagnostics.outputDropped += 1 }
            return
        }
        if !playerNode.isPlaying {
            playerNode.play()
        }

        let generation = metrics.withLock { s in
            s.pendingBufferCount += 1
            s.diagnostics.recordSchedule(pending: s.pendingBufferCount)
            return s.playbackGeneration
        }

        playerNode.scheduleBuffer(pcmBuffer, completionCallbackType: .dataPlayedBack) { [weak self] _ in
            self?.metrics.withLock { s in
                guard s.playbackGeneration == generation else { return }
                s.pendingBufferCount = max(0, s.pendingBufferCount - 1)
                s.diagnostics.recordCompletion(pending: s.pendingBufferCount, muted: s.isMuted)
            }
        }
    }
}
