import AVFoundation
import AudioToolbox
import CoreAudio

/// A route can be treated as unchanged only when the actual output device and its format are known.
/// A format alone cannot distinguish two speakers or headphones with identical capabilities.
struct AudioOutputRoute: Equatable {
    let deviceID: AudioDeviceID
    let sampleRate: Double
    let channelCount: AVAudioChannelCount
    let formatID: AudioFormatID
    let formatFlags: AudioFormatFlags
    let channelLayoutTag: AudioChannelLayoutTag

    static func read(from node: AVAudioOutputNode) -> Self? {
        guard let unit = node.audioUnit else { return nil }
        var device = AudioDeviceID(kAudioObjectUnknown)
        var size = UInt32(MemoryLayout<AudioDeviceID>.size)
        guard AudioUnitGetProperty(unit, kAudioOutputUnitProperty_CurrentDevice, kAudioUnitScope_Global, 0, &device, &size) == noErr,
              size == MemoryLayout<AudioDeviceID>.size, device != kAudioObjectUnknown else {
            return nil
        }

        let format = node.outputFormat(forBus: 0)
        guard format.sampleRate.isFinite, format.sampleRate > 0, format.channelCount > 0 else { return nil }
        let description = format.streamDescription.pointee
        return Self(
            deviceID: device,
            sampleRate: format.sampleRate,
            channelCount: format.channelCount,
            formatID: description.mFormatID,
            formatFlags: description.mFormatFlags,
            channelLayoutTag: format.channelLayout?.layoutTag ?? 0
        )
    }

    static func canKeepPlayback(
        previous: Self?, current: Self?, engineRunning: Bool, playerPlaying: Bool
    ) -> Bool {
        guard engineRunning, playerPlaying, let previous, let current else { return false }
        return previous == current
    }
}
