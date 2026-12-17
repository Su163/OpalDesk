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
