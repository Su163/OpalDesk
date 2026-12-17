import Foundation

public extension OpalCastProtocol {
    /// 0x20 and 0x40 are reserved for UDP media progress/fences.
    static let virtualGamepadCapabilityFlag: UInt8 = 0x10
}

extension CompanionConnectionManager {
    public struct VirtualGamepadRoute: Equatable, Sendable {
        public let fingerprint: String
        public let generation: UInt64

        public func matches(fingerprint: String, generation: UInt64) -> Bool {
            self.fingerprint == fingerprint && self.generation == generation
        }
    }

    /// A narrowly scoped dashboard companion route; does not use the model's external Cast router.
    public func captureVirtualGamepadRoute(_ fingerprint: String) -> VirtualGamepadRoute? {
        let id = FingerprintUtil.normalize(fingerprint)
        return state.withLock { s in
            let route = VirtualGamepadRoute(fingerprint: id, generation: s.activeGeneration)
            return validateVirtualGamepadRoute(route, s) ? route : nil
        }
    }

    /// Only one local dashboard may own a controller on an exact companion connection.
    public func observeVirtualGamepad(_ route: VirtualGamepadRoute,
                                     _ receiver: @escaping @Sendable (OpalCastFrame) -> Void) -> UUID? {
        state.withLock { s in
            guard validateVirtualGamepadRoute(route, s), s.virtualGamepadObservers.isEmpty else { return nil }
            let id = UUID()
            s.virtualGamepadObservers[id] = receiver
            return id
        }
    }

    public func removeVirtualGamepadObserver(_ id: UUID) {
        state.withLock { _ = $0.virtualGamepadObservers.removeValue(forKey: id) }
    }

    public func sendVirtualGamepad(_ frame: OpalCastFrame, on route: VirtualGamepadRoute) -> Bool {
        guard frame.type == .virtualGamepadControl || frame.type == .virtualGamepadState ||
            (frame.type == .ping && frame.flags == OpalCastProtocol.virtualGamepadCapabilityFlag && frame.payload.count == 8),
            let session = transport as? OpalCastSession else { return false }
        return state.withLock { s in
            guard validateVirtualGamepadRoute(route, s), let generation = session.connectedGeneration else { return false }
            return session.sendDeviceFrame(frame, generation: generation)
        }
    }

    func deliverCompanionVirtualGamepadFrame(_ frame: OpalCastFrame, generation: UInt64) {
        let receivers = state.withLock { s -> [@Sendable (OpalCastFrame) -> Void] in
            guard let id = s.activeTarget?.certFingerprint,
                  validateVirtualGamepadRoute(.init(fingerprint: id, generation: generation), s) else { return [] }
            return Array(s.virtualGamepadObservers.values)
        }
        for receiver in receivers { receiver(frame) }
    }

    private func validateVirtualGamepadRoute(_ route: VirtualGamepadRoute, _ s: MutableState) -> Bool {
        guard s.isAuthenticated, s.connectionState.isConnected,
              s.permanentGamepadAuthGeneration == route.generation,
              let target = s.activeTarget, route.matches(fingerprint: target.certFingerprint, generation: s.activeGeneration),
              s.deviceManagementFingerprint == route.fingerprint, !target.authToken.isEmpty,
              case .tlsPinned(let expected) = target.endpoint.security,
              FingerprintUtil.isValidFullHex(route.fingerprint),
              FingerprintUtil.normalize(expected) == route.fingerprint,
              FingerprintUtil.normalize(transport.verifiedPeerFingerprint ?? "") == route.fingerprint,
              transport.currentState == .connected else { return false }
        return true
    }
}
