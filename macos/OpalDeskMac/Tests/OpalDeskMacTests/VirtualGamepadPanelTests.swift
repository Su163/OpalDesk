import Foundation
import Testing
@testable import OpalDeskMac

@MainActor
struct VirtualGamepadPanelTests {
    @Test func layoutTypesShareExactStateVector() {
        let sample = VirtualGamepadSample(buttons: VirtualGamepadButton.left.mask,
                                          lx: -32767, rt: 255)
        #expect(Array(MacVirtualGamepadSession.encode(1, sample)) ==
            [1, 0, 0, 0, 0, 32, 1, 128, 0, 0, 0, 0, 0, 0, 0, 255])
        #expect(VirtualGamepadButton.south.mask == 1)
        #expect(VirtualGamepadButton.r3.mask == 1 << 9)
    }

    @Test func capRadialStickAndIgnoreNonfiniteInput() {
        let (x, y) = VirtualGamepadSample.stick(x: 10, y: -10)
        #expect(x == -y)
        #expect(abs(hypot(Double(x), Double(y)) - 32767) < 1)
        let (cx, cy) = VirtualGamepadSample.stick(x: .infinity, y: .nan)
        #expect(cx == 0 && cy == 0)
    }
}

import OpalDeskCore

@MainActor
struct MacVirtualGamepadLeaseTests {
    @Test func focusExitReleasesOnlyTheGrantedPeerAndRejectsLateGrant() throws {
        let playerOne = MacVirtualGamepadSession(isForeground: { true })
        let playerTwo = MacVirtualGamepadSession(isForeground: { true })
        var first: [OpalCastFrame] = []
        var second: [OpalCastFrame] = []
        playerOne.attach { first.append($0); return true }
        playerTwo.attach { second.append($0); return true }
        defer { playerOne.detach(); playerTwo.detach() }

        // Unsolicited grant and a PONG with no capability never activate.
        let firstProbe = try #require(first.last)
        #expect(firstProbe.flags == 0x10)
        #expect(!playerOne.receive(.init(type: .pong, flags: 0x40, payload: firstProbe.payload)))
        _ = playerOne.receive(.init(type: .virtualGamepadControl, payload: Data([1, 2, 1])))
        _ = playerOne.receive(.init(type: .pong, payload: firstProbe.payload))
        #expect(playerOne.phase == .unavailable)
        let secondProbe = try #require(second.last)
        _ = playerTwo.receive(.init(type: .pong, flags: secondProbe.flags, payload: secondProbe.payload))
        playerTwo.request()
        _ = playerTwo.receive(.init(type: .virtualGamepadControl, payload: Data([1, 2, 2])))
        #expect(playerTwo.phase == .granted(2))
        playerTwo.report(.init(buttons: VirtualGamepadButton.south.mask, lx: 3200))

        let untouchedCount = first.count
        playerTwo.foregroundDidChange(false)
        #expect(first.count == untouchedCount)
        #expect(second.suffix(2).map(\.type) == [.virtualGamepadState, .virtualGamepadControl])
        #expect(second.dropLast().last?.payload == MacVirtualGamepadSession.encode(3, .init()))
        #expect(second.last?.payload == Data([1, 2]))
        _ = playerTwo.receive(.init(type: .virtualGamepadControl, payload: Data([1, 2, 2])))
        #expect(playerTwo.phase == .closing)
    }
}
