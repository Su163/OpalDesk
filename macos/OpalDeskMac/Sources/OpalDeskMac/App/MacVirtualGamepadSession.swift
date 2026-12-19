import AppKit
import Observation
import OpalDeskCore

@Observable @MainActor
final class MacVirtualGamepadSession {
    enum Phase: Equatable { case unavailable, ready, waiting, granted(UInt8), closing }
    private(set) var phase = Phase.unavailable
    @ObservationIgnored private var send: ((OpalCastFrame) -> Bool)?
    @ObservationIgnored private var timer: Task<Void, Never>?
    @ObservationIgnored private var nextProbe = UInt64.max
    @ObservationIgnored private var challenge: UInt64?
    @ObservationIgnored private var tick = 0
    @ObservationIgnored private var sequence: Int32 = 0
    @ObservationIgnored private var latest = VirtualGamepadSample()
    @ObservationIgnored private let isForeground: () -> Bool

    init(isForeground: @escaping () -> Bool = { NSApp?.isActive == true }) {
        self.isForeground = isForeground
    }

    func attach(send: @escaping (OpalCastFrame) -> Bool) {
        detach()
        self.send = send
        tick = 0
        if isForeground() { probe() }
        timer = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(250))
                guard !Task.isCancelled, let self else { return }
                self.heartbeat()
            }
        }
    }

    private func heartbeat() {
        guard isForeground() else { leave(); return }
        switch phase {
        case .granted: report(latest)
        case .unavailable, .ready:
            tick += 1
            if tick >= 10 { tick = 0; probe() }
        case .waiting, .closing: break
        }
    }

    private func probe() {
        let id = nextProbe
        nextProbe &-= 1
        if send?(OpalCastFrame(type: .ping, flags: OpalCastProtocol.virtualGamepadCapabilityFlag,
                              payload: PingPongPayload(pingId: id).encode())) == true {
            challenge = id
        }
    }

    func receive(_ frame: OpalCastFrame) -> Bool {
        if frame.type == .pong, (frame.flags == 0 || frame.flags == OpalCastProtocol.virtualGamepadCapabilityFlag),
           frame.payload.count == 8,
           let ping = try? PingPongPayload.decode(from: frame.payload), ping.pingId == challenge {
            challenge = nil
            if phase == .unavailable || phase == .ready {
                phase = frame.flags == OpalCastProtocol.virtualGamepadCapabilityFlag ? .ready : .unavailable
            }
            return true
        }
        guard frame.type == .virtualGamepadControl else { return false }
        let bytes = Array(frame.payload)
        guard bytes.count == 3, bytes[0] == 1, bytes[1] <= 3,
              bytes[1] == 2 ? (1...4).contains(bytes[2]) : bytes[2] == 0 else { return true }
        switch bytes[1] {
        case 0, 3:
            phase = .unavailable
        case 2 where phase == .waiting:
            latest = VirtualGamepadSample()
            sequence = 0
            phase = .granted(bytes[2])
            report(latest)
        default: break
        }
        return true
    }

    func request() {
        guard isForeground(), phase == .ready,
              send?(OpalCastFrame(type: .virtualGamepadControl, payload: Data([1, 1]))) == true else { return }
        phase = .waiting
    }

    func report(_ sample: VirtualGamepadSample) {
        guard case .granted = phase, sequence < .max else { return }
        latest = sample
        sequence += 1
        _ = send?(OpalCastFrame(type: .virtualGamepadState, payload: Self.encode(sequence, sample)))
    }

    nonisolated static func encode(_ sequence: Int32, _ sample: VirtualGamepadSample) -> Data {
        var packet = Data()
        func append<T: FixedWidthInteger>(_ value: T) {
            var little = value.littleEndian
            Swift.withUnsafeBytes(of: &little) { packet.append(contentsOf: $0) }
        }
        append(sequence)
        append(sample.buttons & 0x3fff)
        [sample.lx, sample.ly, sample.rx, sample.ry].forEach(append)
        packet.append(sample.lt)
        packet.append(sample.rt)
        return packet
    }

    func leave() {
        if case .granted = phase { report(VirtualGamepadSample()) }
        else if phase != .waiting { return }
        _ = send?(OpalCastFrame(type: .virtualGamepadControl, payload: Data([1, 2])))
        phase = .closing
    }

    func foregroundDidChange(_ active: Bool) {
        if !active { leave() }
    }

    func detach() {
        leave()
        timer?.cancel()
        timer = nil
        send = nil
        challenge = nil
        phase = .unavailable
    }
}
