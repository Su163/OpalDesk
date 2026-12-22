import XCTest
@testable import OpalDeskMac

final class CastSettingSearchTests: XCTestCase {
    func testFrameRateDoesNotReturnEveryDisplaySetting() {
        XCTAssertEqual(CastSetting.results(for: "帧率"), [.fps])
        XCTAssertEqual(CastSetting.results(for: " FPS  "), [.fps])
    }

    func testOtherControlsAreActuallyIndexed() {
        XCTAssertEqual(CastSetting.results(for: "floating toolbar"), [.toolbar])
        XCTAssertEqual(CastSetting.results(for: "配对"), [.trust])
        XCTAssertTrue(CastSetting.results(for: "not-a-real-setting").isEmpty)
    }
}
