import Testing
@testable import OpalDeskCore

struct RemoteStorageNavigationPathTests {
    @Test(arguments: ["/", "/sdcard/", "///storage/emulated/0/"])
    func storageRootNeverOffersASecondSyntheticRoot(_ path: String) {
        let location = RemoteStorageNavigationPath(path)
        #expect(location.directory == "/sdcard")
        #expect(location.current.path == "/sdcard")
        #expect(location.ancestors.isEmpty)
        #expect(location.parent == nil)
    }

    @Test(arguments: ["/sdcard/Download/工作区/安装包", "/storage/emulated/0/Download/工作区/安装包/"])
    func deepPathCanJumpToEveryAncestor(_ path: String) {
        let location = RemoteStorageNavigationPath(path)
        #expect(location.ancestors.map(\.path) == ["/sdcard", "/sdcard/Download", "/sdcard/Download/工作区"])
        #expect(location.current.title == "安装包")
        #expect(location.parent?.path == "/sdcard/Download/工作区")
        #expect(RemoteStorageNavigationPath(location.ancestors[1].path).directory == "/sdcard/Download")
    }

    @Test func aliasMatchesAWholePathSegmentOnly() {
        let location = RemoteStorageNavigationPath("/storage/emulated/00/Download")
        #expect(location.directory == "/storage/emulated/00/Download")
    }
}
